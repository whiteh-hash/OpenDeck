#include "process_supervisor.hpp"

#include <cerrno>
#include <cstring>
#include <stdexcept>
#include <system_error>
#include <vector>

#include <fcntl.h>
#include <stdlib.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>

extern char** environ;

namespace opendeck::runtime {
namespace {

void prepare_argv(const std::vector<std::string>& arguments, std::vector<char*>& argv) {
    if (arguments.empty() || arguments.front().empty()) {
        throw std::invalid_argument("process argv must not be empty");
    }
    argv.reserve(arguments.size() + 1);
    for (const auto& argument : arguments) {
        if (argument.find('\0') != std::string::npos) {
            throw std::invalid_argument("process argument contains a NUL byte");
        }
        argv.push_back(const_cast<char*>(argument.c_str()));
    }
    argv.push_back(nullptr);
}

// Builds the child environment: current environment plus overrides.
// Later assignments win; duplicates for the same key are filtered.
std::vector<char*> build_environment(const std::vector<std::pair<std::string, std::string>>& overrides,
                                     std::vector<std::string>& storage) {
    std::vector<std::pair<std::string, std::string>> merged;
    if (environ != nullptr) {
        for (char** cursor = environ; *cursor != nullptr; ++cursor) {
            const char* separator = std::strchr(*cursor, '=');
            if (separator == nullptr || separator == *cursor) continue;
            merged.emplace_back(std::string(*cursor, separator - *cursor), std::string(separator + 1));
        }
    }
    for (const auto& override : overrides) {
        if (override.first.empty() || override.first.find('=') != std::string::npos
                || override.first.find('\0') != std::string::npos) {
            throw std::invalid_argument("invalid environment variable name: " + override.first);
        }
        if (override.second.find('\0') != std::string::npos) {
            throw std::invalid_argument("invalid environment value for " + override.first);
        }
        bool replaced = false;
        for (auto& existing : merged) {
            if (existing.first == override.first) {
                existing.second = override.second;
                replaced = true;
                break;
            }
        }
        if (!replaced) merged.emplace_back(override.first, override.second);
    }
    storage.clear();
    storage.reserve(merged.size());
    std::vector<char*> envp;
    envp.reserve(merged.size() + 1);
    for (const auto& item : merged) {
        storage.push_back(item.first + "=" + item.second);
        envp.push_back(const_cast<char*>(storage.back().c_str()));
    }
    envp.push_back(nullptr);
    return envp;
}

void drain_exec_error_pipe(int read_end, pid_t pid) {
    int child_error = 0;
    ssize_t received;
    do {
        received = ::read(read_end, &child_error, sizeof(child_error));
    } while (received < 0 && errno == EINTR);
    ::close(read_end);
    if (received > 0) {
        int status = 0;
        while (::waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        throw std::system_error(child_error, std::generic_category(), "exec");
    }
    if (received < 0) {
        const int error = errno;
        (void)::kill(-pid, SIGKILL);
        int status = 0;
        while (::waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        throw std::system_error(error, std::generic_category(), "read exec status");
    }
}

} // namespace

pid_t ProcessSupervisor::spawn(const std::vector<std::string>& argv) {
    return spawn_with_environment(argv, {});
}

pid_t ProcessSupervisor::spawn_with_environment(const std::vector<std::string>& argv,
                                                const std::vector<std::pair<std::string, std::string>>& environment) {
    std::vector<char*> prepared;
    prepare_argv(argv, prepared);

    std::vector<std::string> storage;
    std::vector<char*> envp = build_environment(environment, storage);

    int error_pipe[2];
    if (::pipe2(error_pipe, O_CLOEXEC) != 0) {
        throw std::system_error(errno, std::generic_category(), "pipe2");
    }

    const pid_t pid = ::fork();
    if (pid < 0) {
        const int error = errno;
        ::close(error_pipe[0]);
        ::close(error_pipe[1]);
        throw std::system_error(error, std::generic_category(), "fork");
    }

    if (pid == 0) {
        ::close(error_pipe[0]);
        ::setpgid(0, 0);
        ::execve(prepared[0], prepared.data(), envp.data());
        const int error = errno;
        const ssize_t error_bytes = ::write(error_pipe[1], &error, sizeof(error));
        (void)error_bytes;
        _exit(127);
    }

    ::close(error_pipe[1]);
    (void)::setpgid(pid, pid);
    drain_exec_error_pipe(error_pipe[0], pid);
    return pid;
}

std::pair<pid_t, int> ProcessSupervisor::spawn_with_pty(const std::vector<std::string>& argv,
                                                         const std::vector<std::pair<std::string, std::string>>& environment) {
    std::vector<char*> prepared;
    prepare_argv(argv, prepared);

    std::vector<std::string> storage;
    std::vector<char*> envp = build_environment(environment, storage);

    const int master_fd = ::posix_openpt(O_RDWR | O_NOCTTY);
    if (master_fd < 0) {
        throw std::system_error(errno, std::generic_category(), "posix_openpt");
    }
    // grantpt/unlockpt are required before the slave side can be opened:
    // without unlockpt() the child's open(slave) fails with EIO.
    if (::grantpt(master_fd) != 0) {
        const int error = errno;
        ::close(master_fd);
        throw std::system_error(error, std::generic_category(), "grantpt");
    }
    if (::unlockpt(master_fd) != 0) {
        const int error = errno;
        ::close(master_fd);
        throw std::system_error(error, std::generic_category(), "unlockpt");
    }
    char slave_name[64]{};
    if (::ptsname_r(master_fd, slave_name, sizeof(slave_name)) != 0) {
        const int error = errno;
        ::close(master_fd);
        throw std::system_error(error, std::generic_category(), "ptsname_r");
    }

    int error_pipe[2];
    if (::pipe2(error_pipe, O_CLOEXEC) != 0) {
        const int error = errno;
        ::close(master_fd);
        throw std::system_error(error, std::generic_category(), "pipe2");
    }

    const pid_t pid = ::fork();
    if (pid < 0) {
        const int error = errno;
        ::close(master_fd);
        ::close(error_pipe[0]);
        ::close(error_pipe[1]);
        throw std::system_error(error, std::generic_category(), "fork");
    }

    if (pid == 0) {
        ::close(error_pipe[0]);
        ::close(master_fd);
        if (::setsid() < 0) _exit(126);
        const int slave_fd = ::open(slave_name, O_RDWR);
        if (slave_fd < 0) _exit(126);
        (void)::ioctl(slave_fd, TIOCSCTTY, 0);
        ::dup2(slave_fd, 0);
        ::dup2(slave_fd, 1);
        ::dup2(slave_fd, 2);
        if (slave_fd > 2) ::close(slave_fd);
        ::execve(prepared[0], prepared.data(), envp.data());
        const int error = errno;
        const ssize_t error_bytes = ::write(error_pipe[1], &error, sizeof(error));
        (void)error_bytes;
        _exit(127);
    }

    ::close(error_pipe[1]);
    // No parent-side setpgid: it races with the child's setsid() (child becomes
    // group leader first, then setsid() fails with EPERM). After setsid() the
    // child already leads its own session and process group.
    try {
        drain_exec_error_pipe(error_pipe[0], pid);
    } catch (...) {
        ::close(master_fd);
        throw;
    }
    return std::make_pair(pid, master_fd);
}

int ProcessSupervisor::pty_read(int master_fd, std::vector<char>& buffer) {
    if (master_fd < 0 || buffer.empty()) {
        throw std::invalid_argument("invalid pty read request");
    }
    ssize_t count;
    do {
        count = ::read(master_fd, buffer.data(), buffer.size());
    } while (count < 0 && errno == EINTR);
    if (count >= 0) return static_cast<int>(count);
    // On a pty master, EIO is the standard end-of-stream signal: the slave side
    // has been closed (session finished). Report it as EOF, not as an error.
    if (errno == EIO) return 0;
    throw std::system_error(errno, std::generic_category(), "read pty");
}

int ProcessSupervisor::pty_write(int master_fd, const std::vector<char>& buffer) {
    if (master_fd < 0 || buffer.empty()) {
        throw std::invalid_argument("invalid pty write request");
    }
    ssize_t written = 0;
    while (written < static_cast<ssize_t>(buffer.size())) {
        const ssize_t count = ::write(master_fd, buffer.data() + written, buffer.size() - written);
        if (count > 0) {
            written += count;
            continue;
        }
        if (count < 0 && errno == EINTR) continue;
        throw std::system_error(errno, std::generic_category(), "write pty");
    }
    return static_cast<int>(written);
}

void ProcessSupervisor::pty_close(int master_fd) {
    if (master_fd >= 0) (void)::close(master_fd);
}

int ProcessSupervisor::wait_for_exit(pid_t pid) {
    if (pid <= 0) throw std::invalid_argument("pid must be positive");
    int status = 0;
    pid_t result;
    do {
        result = ::waitpid(pid, &status, 0);
    } while (result < 0 && errno == EINTR);
    if (result < 0) {
        throw std::system_error(errno, std::generic_category(), "waitpid");
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    throw std::runtime_error("child process ended in an unexpected state");
}

bool ProcessSupervisor::signal_group(pid_t pid, int signal_number) {
    if (pid <= 0 || signal_number <= 0) {
        throw std::invalid_argument("invalid process group or signal");
    }
    if (::kill(-pid, signal_number) == 0) return true;
    if (errno == ESRCH) return false;
    throw std::system_error(errno, std::generic_category(), "kill process group");
}

} // namespace opendeck::runtime
