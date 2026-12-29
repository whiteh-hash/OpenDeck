#include "proot_command.hpp"

#include <filesystem>
#include <regex>
#include <stdexcept>
#include <string>

#include <unistd.h>

namespace fs = std::filesystem;

namespace opendeck::runtime {
namespace {

std::string canonical_existing(const std::string& value, const char* label) {
    if (value.empty()) {
        throw std::invalid_argument(std::string(label) + " must not be empty");
    }
    std::error_code error;
    const fs::path resolved = fs::canonical(fs::path(value), error);
    if (error) {
        throw std::runtime_error(std::string(label) + " does not exist: " + value);
    }
    return resolved.string();
}

bool safe_guest_path(const std::string& value) {
    if (value.empty() || value.front() != '/' || value.find(':') != std::string::npos) {
        return false;
    }
    const fs::path path(value);
    if (path.lexically_normal() != path) {
        return false;
    }
    for (const auto& part : path) {
        if (part == "..") return false;
    }
    return true;
}

void validate_environment(const std::map<std::string, std::string>& environment) {
    static const std::regex key_pattern("[A-Za-z_][A-Za-z0-9_]*");
    for (const auto& item : environment) {
        if (!std::regex_match(item.first, key_pattern)) {
            throw std::invalid_argument("invalid environment variable name: " + item.first);
        }
        if (item.second.find('\0') != std::string::npos ||
            item.second.find('\n') != std::string::npos ||
            item.second.find('\r') != std::string::npos) {
            throw std::invalid_argument("invalid value for environment variable: " + item.first);
        }
    }
}

} // namespace

std::vector<std::string> ProotCommandBuilder::build(const RuntimeSpec& spec) {
    const std::string proot = canonical_existing(spec.proot_executable, "PRoot executable");
    if (!fs::is_regular_file(proot) || ::access(proot.c_str(), X_OK) != 0) {
        throw std::runtime_error("PRoot executable is not an executable regular file");
    }

    const std::string rootfs = canonical_existing(spec.rootfs_path, "rootfs");
    if (!fs::is_directory(rootfs)) {
        throw std::runtime_error("rootfs path is not a directory");
    }
    if (!fs::exists(fs::path(rootfs) / "bin/sh")) {
        throw std::runtime_error("rootfs is missing /bin/sh");
    }
    if (!fs::exists(fs::path(rootfs) / "usr/bin/env") &&
        !fs::exists(fs::path(rootfs) / "bin/env")) {
        throw std::runtime_error("rootfs is missing env (coreutils)");
    }

    if (!safe_guest_path(spec.working_directory)) {
        throw std::invalid_argument("working directory must be a normalized absolute guest path");
    }
    if (spec.command.empty() || spec.command.front().empty()) {
        throw std::invalid_argument("guest command must not be empty");
    }
    for (const auto& argument : spec.command) {
        if (argument.find('\0') != std::string::npos) {
            throw std::invalid_argument("guest command contains a NUL byte");
        }
    }
    validate_environment(spec.environment);

    std::vector<std::string> argv;
    argv.reserve(12 + spec.bind_mounts.size() * 2 + spec.environment.size() + spec.command.size());
    argv.push_back(proot);
    argv.emplace_back("-r");
    argv.push_back(rootfs);
    argv.emplace_back("-w");
    argv.push_back(spec.working_directory);

    for (const auto& mount : spec.bind_mounts) {
        const std::string host = canonical_existing(mount.host_path, "bind source");
        if (host.find(':') != std::string::npos) {
            throw std::invalid_argument("bind source path cannot contain ':'");
        }
        if (!safe_guest_path(mount.guest_path)) {
            throw std::invalid_argument("bind target must be a normalized absolute guest path");
        }
        argv.emplace_back("-b");
        argv.push_back(host + ":" + mount.guest_path);
    }

    argv.emplace_back("--");
    const fs::path env_path = fs::exists(fs::path(rootfs) / "usr/bin/env")
        ? fs::path("/usr/bin/env") : fs::path("/bin/env");
    argv.push_back(env_path.string());
    argv.emplace_back("-i");
    for (const auto& item : spec.environment) {
        argv.push_back(item.first + "=" + item.second);
    }
    argv.insert(argv.end(), spec.command.begin(), spec.command.end());
    return argv;
}

} // namespace opendeck::runtime
