cmake_minimum_required(VERSION 3.22)
project(OpenDeckRuntime LANGUAGES CXX)
option(OPENDECK_BUILD_TESTS "Build host-side runtime tests" ON)

if(ANDROID)
    add_library(opendeck_runtime SHARED
        runtime/proot_command.cpp
        runtime/process_supervisor.cpp
        runtime/jni_bridge.cpp
    )
else()
    add_library(opendeck_runtime STATIC
        runtime/proot_command.cpp
        runtime/process_supervisor.cpp
    )
endif()

target_include_directories(opendeck_runtime PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/runtime)
target_compile_features(opendeck_runtime PUBLIC cxx_std_17)
set_target_properties(opendeck_runtime PROPERTIES CXX_EXTENSIONS OFF POSITION_INDEPENDENT_CODE ON)

if(ANDROID)
    target_compile_definitions(opendeck_runtime PRIVATE OPENDECK_ANDROID_NDK=1)
    find_library(android-log log)
    target_link_libraries(opendeck_runtime PRIVATE ${android-log})
endif()

if(OPENDECK_BUILD_TESTS AND NOT ANDROID)
    enable_testing()
    add_executable(opendeck_runtime_tests tests/runtime_core_tests.cpp)
    target_link_libraries(opendeck_runtime_tests PRIVATE opendeck_runtime)
    target_compile_features(opendeck_runtime_tests PRIVATE cxx_std_17)
    add_test(NAME opendeck_runtime_core COMMAND opendeck_runtime_tests)
endif()
