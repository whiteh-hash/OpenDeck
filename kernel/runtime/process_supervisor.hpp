#pragma once

#include <sys/types.h>
#include <utility>
#include <vector>
#include <string>

namespace opendeck::runtime {

class ProcessSupervisor final {
public:
    // Starts argv[0] directly (never through a host shell), in a new process group.
    // The child inherits the current environment. Throws when fork/exec fails.
    static pid_t spawn(const std::vector<std::string>& argv);

    // Like spawn(), but the child runs with the current environment extended
    // (and overridden) by `environment`. Used to give the PRoot process its
    // loader/library locations before it enters the guest.
    static pid_t spawn_with_environment(const std::vector<std::string>& argv,
                                        const std::vector<std::pair<std::string, std::string>>& environment);

    // Like spawn_with_environment(), but the child's stdin/stdout/stderr are
    // connected to a freshly allocated pseudo-terminal. The parent keeps the
    // returned master side: it owns the fd and must close it. Returns the
    // child pid together with the master fd.
    static std::pair<pid_t, int> spawn_with_pty(const std::vector<std::string>& argv,
                                                 const std::vector<std::pair<std::string, std::string>>& environment);

    // Reads up to buffer.size() bytes from the pty master fd.
    // Returns the byte count (0 means EOF); throws on hard errors.
    static int pty_read(int master_fd, std::vector<char>& buffer);

    // Writes buffer to the pty master fd; returns the byte count written.
    static int pty_write(int master_fd, const std::vector<char>& buffer);

    // Closes a master fd previously returned by spawn_with_pty().
    static void pty_close(int master_fd);

    // Waits for the child and returns its exit code, or 128 + signal number.
    static int wait_for_exit(pid_t pid);

    // Signals only the process group created for this child.
    static bool signal_group(pid_t pid, int signal_number);
};

} // namespace opendeck::runtime
