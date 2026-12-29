#pragma once

#include <map>
#include <string>
#include <vector>

namespace opendeck::runtime {

struct BindMount {
    std::string host_path;
    std::string guest_path;
};

struct RuntimeSpec {
    std::string proot_executable;
    std::string rootfs_path;
    std::string working_directory = "/root";
    std::map<std::string, std::string> environment{
        {"HOME", "/root"},
        {"LANG", "C.UTF-8"},
        {"PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"},
        {"TERM", "xterm-256color"},
        {"TMPDIR", "/tmp"}
    };
    std::vector<BindMount> bind_mounts;
    std::vector<std::string> command{"/bin/bash", "--login"};
};

class ProotCommandBuilder final {
public:
    // Returns argv including argv[0]. Throws std::invalid_argument or
    // std::runtime_error when paths or the rootfs contract are invalid.
    static std::vector<std::string> build(const RuntimeSpec& spec);
};

} // namespace opendeck::runtime
