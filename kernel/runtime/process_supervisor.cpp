#include "process_supervisor.hpp"

#include <cerrno>
#include <cstring>
#include <stdexcept>
#include <system_error>
#include <vector>

#include <fcntl.h>
#include <signal.h>
#include <sys/wait.h>
#include <unistd.h>

namespace opendeck::runtime {

pid_t ProcessSupervisor::spawn(const std::vector<std::string>& arguments) {
    if (arguments.empty() || arguments.front().empty()) {
        throw std::invalid_argument("process argv must not be empty");
    }

    std::vector<char*> argv;
    argv.reserve(arguments.size() + 1);
    for (const auto& argument : arguments) {
        if (argument.find('\0') != std::string::npos) {
            throw std::invalid_argument("process argument contains a NUL byte");
        }
        argv.push_back(const_cast<char*>(argument.c_str()));
    }
    argv.push_back(nullptr);

    int error_pipe[2];
    if (::pipe(error_pipe) != 0) {
        throw std::system_error(errno, std::generic_category(), "pipe");
    }
    const int flags = ::fcntl(error_pipe[1], F_GETFD);
    if (flags < 0 || ::fcntl(error_pipe[1], F_SETFD, flags | FD_CLOEXEC) != 0) {
        const int error = errno;
        ::close(error_pipe[0]);
        ::close(error_pipe[1]);
        throw std::system_error(error, std::generic_category(), "fcntl(FD_CLOEXEC)");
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
        ::execv(argv[0], argv.data());
        const int error = errno;
        const ssize_t error_bytes = ::write(error_pipe[1], &error, sizeof(error));
        (void)error_bytes;
        _exit(127);
    }

    ::close(error_pipe[1]);
    (void)::setpgid(pid, pid);

    int child_error = 0;
    ssize_t received;
    do {
        received = ::read(error_pipe[0], &child_error, sizeof(child_error));
    } while (received < 0 && errno == EINTR);
    ::close(error_pipe[0]);

    if (received > 0) {
        int status = 0;
        while (::waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        throw std::system_error(child_error, std::generic_category(), "execv");
    }
    if (received < 0) {
        const int error = errno;
        (void)::kill(-pid, SIGKILL);
        int status = 0;
        while (::waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        throw std::system_error(error, std::generic_category(), "read exec status");
    }
    return pid;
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
