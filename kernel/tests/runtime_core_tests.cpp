#include "process_supervisor.hpp"
#include "proot_command.hpp"

#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <signal.h>
#include <unistd.h>

using namespace opendeck::runtime;
namespace fs = std::filesystem;

static void require(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

static void write_file(const fs::path& path, const std::string& value) {
    fs::create_directories(path.parent_path());
    std::ofstream output(path);
    output << value;
    output.close();
    if (!output) throw std::runtime_error("failed to create test file");
}

static void test_proot_argv_and_validation() {
    const fs::path temp = fs::temp_directory_path() / ("opendeck-runtime-" + std::to_string(::getpid()));
    fs::remove_all(temp);
    fs::create_directories(temp / "rootfs/bin");
    fs::create_directories(temp / "rootfs/usr/bin");
    fs::create_directories(temp / "shared");
    write_file(temp / "rootfs/bin/sh", "");
    write_file(temp / "rootfs/usr/bin/env", "");
    write_file(temp / "proot", "#!/bin/sh\nexit 0\n");
    ::chmod((temp / "proot").c_str(), 0755);

    RuntimeSpec spec;
    spec.proot_executable = (temp / "proot").string();
    spec.rootfs_path = (temp / "rootfs").string();
    spec.bind_mounts.push_back({(temp / "shared").string(), "/mnt/shared"});
    spec.command = {"/bin/bash", "--login", "-c", "printf '%s' safe"};

    const auto argv = ProotCommandBuilder::build(spec);
    require(argv.front() == fs::canonical(temp / "proot").string(), "argv[0] must be the canonical PRoot path");
    require(argv[1] == "-r", "rootfs option missing");
    require(argv[3] == "-w", "working-directory option missing");
    require(argv[5] == "-b", "bind option missing");
    require(argv[6].find(":/mnt/shared") != std::string::npos, "bind target missing");
    require(argv[7] == "--", "PRoot command separator missing");
    require(argv[8] == "/usr/bin/env", "guest env executable missing");
    require(argv[9] == "-i", "environment must be cleared before setting guest variables");
    require(argv[17] == "-c", "guest command option must remain a distinct argument");
    require(argv[18] == "printf '%s' safe", "guest command text must remain a single argument");

    spec.working_directory = "/root/../../outside";
    bool rejected = false;
    try { (void)ProotCommandBuilder::build(spec); }
    catch (const std::invalid_argument&) { rejected = true; }
    require(rejected, "path traversal in guest working directory must be rejected");

    spec.working_directory = "/root";
    spec.environment["BAD=KEY"] = "value";
    rejected = false;
    try { (void)ProotCommandBuilder::build(spec); }
    catch (const std::invalid_argument&) { rejected = true; }
    require(rejected, "invalid environment variable names must be rejected");

    fs::remove_all(temp);
}

static void test_process_exit_code() {
    const pid_t pid = ProcessSupervisor::spawn({"/bin/sh", "-c", "exit 23"});
    require(ProcessSupervisor::wait_for_exit(pid) == 23, "child exit code must be preserved");
}

static void test_exec_failure_is_reported() {
    bool rejected = false;
    try { (void)ProcessSupervisor::spawn({"/opendeck/test/nonexistent-executable"}); }
    catch (const std::system_error&) { rejected = true; }
    require(rejected, "exec failure must be reported to the parent");
}

static void test_process_group_signal() {
    const pid_t pid = ProcessSupervisor::spawn({"/bin/sh", "-c", "sleep 10"});
    require(ProcessSupervisor::signal_group(pid, SIGTERM), "session process group should accept SIGTERM");
    require(ProcessSupervisor::wait_for_exit(pid) == 128 + SIGTERM, "signal exit status must be reported");
}

int main() {
    try {
        test_proot_argv_and_validation();
        test_process_exit_code();
        test_exec_failure_is_reported();
        test_process_group_signal();
        std::cout << "OpenDeck runtime core tests: PASS\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "OpenDeck runtime core tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
