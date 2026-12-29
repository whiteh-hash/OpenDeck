#include "process_supervisor.hpp"
#include "proot_command.hpp"

#include <cassert>
#include <cerrno>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

using namespace opendeck::runtime;
namespace fs = std::filesystem;

static void write_file(const fs::path& path, const std::string& value) {
    fs::create_directories(path.parent_path());
    std::ofstream output(path);
    output << value;
    output.close();
    if (!output) throw std::runtime_error("failed to create test file");
}

static void test_proot_argv() {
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
    assert(argv.front() == fs::canonical(temp / "proot").string());
    assert(argv[1] == "-r");
    assert(argv[3] == "-w");
    assert(argv[5] == "-b");
    assert(argv[6].find(":/mnt/shared") != std::string::npos);
    assert(argv[7] == "--");
    assert(argv[8] == "/usr/bin/env");
    assert(argv[9] == "-i");
    assert(argv.back() == "safe");

    spec.working_directory = "/root/../../outside";
    bool rejected = false;
    try { (void)ProotCommandBuilder::build(spec); }
    catch (const std::invalid_argument&) { rejected = true; }
    assert(rejected);

    spec.working_directory = "/root";
    spec.environment["BAD=KEY"] = "value";
    rejected = false;
    try { (void)ProotCommandBuilder::build(spec); }
    catch (const std::invalid_argument&) { rejected = true; }
    assert(rejected);
    fs::remove_all(temp);
}

static void test_process_exit_code() {
    const pid_t pid = ProcessSupervisor::spawn({"/bin/sh", "-c", "exit 23"});
    assert(ProcessSupervisor::wait_for_exit(pid) == 23);
}

static void test_process_group_signal() {
    const pid_t pid = ProcessSupervisor::spawn({"/bin/sh", "-c", "sleep 10"});
    assert(ProcessSupervisor::signal_group(pid, SIGTERM));
    assert(ProcessSupervisor::wait_for_exit(pid) == 128 + SIGTERM);
}

int main() {
    test_proot_argv();
    test_process_exit_code();
    test_process_group_signal();
    std::cout << "OpenDeck runtime core tests: PASS\n";
    return 0;
}
