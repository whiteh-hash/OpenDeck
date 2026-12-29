#pragma once

#include <sys/types.h>
#include <vector>
#include <string>

namespace opendeck::runtime {

class ProcessSupervisor final {
public:
    // Starts argv[0] directly (never through a host shell), in a new process group.
    // Throws when fork/exec fails. The caller owns the returned child PID.
    static pid_t spawn(const std::vector<std::string>& argv);

    // Waits for the child and returns its exit code, or 128 + signal number.
    static int wait_for_exit(pid_t pid);

    // Signals only the process group created for this child.
    static bool signal_group(pid_t pid, int signal_number);
};

} // namespace opendeck::runtime
