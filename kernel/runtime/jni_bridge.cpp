#include "process_supervisor.hpp"

#include <jni.h>
#include <exception>
#include <string>
#include <utility>
#include <vector>

namespace {
void throw_java(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) env->ThrowNew(type, message);
}

std::vector<std::string> to_strings(JNIEnv* env, jobjectArray input) {
    std::vector<std::string> values;
    if (input == nullptr) return values;
    const jsize count = env->GetArrayLength(input);
    values.reserve(static_cast<std::size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(input, i));
        if (value == nullptr) {
            throw_java(env, "Process argument is null");
            return {};
        }
        const char* chars = env->GetStringUTFChars(value, nullptr);
        if (chars == nullptr) return {};
        values.emplace_back(chars);
        env->ReleaseStringUTFChars(value, chars);
        env->DeleteLocalRef(value);
    }
    return values;
}

std::vector<std::pair<std::string, std::string>> to_environment(JNIEnv* env, jobjectArray input) {
    std::vector<std::pair<std::string, std::string>> values;
    if (input == nullptr) return values;
    const jsize count = env->GetArrayLength(input);
    values.reserve(static_cast<std::size_t>(count) / 2);
    for (jsize i = 0; i + 1 < count; i += 2) {
        auto key = static_cast<jstring>(env->GetObjectArrayElement(input, i));
        auto value = static_cast<jstring>(env->GetObjectArrayElement(input, i + 1));
        if (key == nullptr || value == nullptr) {
            throw_java(env, "Environment entry is null");
            return {};
        }
        const char* key_chars = env->GetStringUTFChars(key, nullptr);
        const char* value_chars = env->GetStringUTFChars(value, nullptr);
        if (key_chars == nullptr || value_chars == nullptr) return {};
        values.emplace_back(key_chars, value_chars);
        env->ReleaseStringUTFChars(key, key_chars);
        env->ReleaseStringUTFChars(value, value_chars);
        env->DeleteLocalRef(key);
        env->DeleteLocalRef(value);
    }
    return values;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_opendeck_app_NativeRuntime_nativeSpawn(JNIEnv* env, jclass, jobjectArray input) {
    std::vector<std::string> args = to_strings(env, input);
    if (env->ExceptionCheck()) return -1;
    if (args.empty()) {
        throw_java(env, "Process argv is empty");
        return -1;
    }
    try {
        return static_cast<jlong>(opendeck::runtime::ProcessSupervisor::spawn(args));
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_opendeck_app_NativeRuntime_nativeSpawnWithEnvironment(JNIEnv* env, jclass, jobjectArray input, jobjectArray environment) {
    std::vector<std::string> args = to_strings(env, input);
    std::vector<std::pair<std::string, std::string>> env_values = to_environment(env, environment);
    if (env->ExceptionCheck()) return -1;
    if (args.empty()) {
        throw_java(env, "Process argv is empty");
        return -1;
    }
    try {
        return static_cast<jlong>(opendeck::runtime::ProcessSupervisor::spawn_with_environment(args, env_values));
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_opendeck_app_NativeRuntime_nativeSpawnPty(JNIEnv* env, jclass, jobjectArray input, jobjectArray environment, jintArray master_out) {
    std::vector<std::string> args = to_strings(env, input);
    std::vector<std::pair<std::string, std::string>> env_values = to_environment(env, environment);
    if (env->ExceptionCheck()) return -1;
    if (args.empty()) {
        throw_java(env, "Process argv is empty");
        return -1;
    }
    if (master_out == nullptr || env->GetArrayLength(master_out) < 1) {
        throw_java(env, "master fd output array is missing");
        return -1;
    }
    try {
        const auto spawned = opendeck::runtime::ProcessSupervisor::spawn_with_pty(args, env_values);
        jint fd = static_cast<jint>(spawned.second);
        env->SetIntArrayRegion(master_out, 0, 1, &fd);
        return static_cast<jlong>(spawned.first);
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_opendeck_app_NativeRuntime_nativePtyRead(JNIEnv* env, jclass, jint master_fd, jbyteArray buffer) {
    if (buffer == nullptr) {
        throw_java(env, "pty read buffer is null");
        return -1;
    }
    const jsize capacity = env->GetArrayLength(buffer);
    if (capacity <= 0) return 0;
    std::vector<char> scratch(static_cast<std::size_t>(capacity));
    try {
        const int count = opendeck::runtime::ProcessSupervisor::pty_read(master_fd, scratch);
        if (count > 0) {
            env->SetByteArrayRegion(buffer, 0, count, reinterpret_cast<const jbyte*>(scratch.data()));
        }
        return count;
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_opendeck_app_NativeRuntime_nativePtyWrite(JNIEnv* env, jclass, jint master_fd, jbyteArray buffer, jint length) {
    if (buffer == nullptr || length < 0) {
        throw_java(env, "invalid pty write request");
        return -1;
    }
    const jsize capacity = env->GetArrayLength(buffer);
    if (length > capacity) {
        throw_java(env, "pty write length exceeds buffer");
        return -1;
    }
    if (length == 0) return 0;
    std::vector<char> scratch(static_cast<std::size_t>(length));
    env->GetByteArrayRegion(buffer, 0, length, reinterpret_cast<jbyte*>(scratch.data()));
    if (env->ExceptionCheck()) return -1;
    try {
        return opendeck::runtime::ProcessSupervisor::pty_write(master_fd, scratch);
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_opendeck_app_NativeRuntime_nativePtyClose(JNIEnv*, jclass, jint master_fd) {
    opendeck::runtime::ProcessSupervisor::pty_close(master_fd);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_opendeck_app_NativeRuntime_nativeWait(JNIEnv* env, jclass, jlong pid) {
    try {
        return static_cast<jint>(opendeck::runtime::ProcessSupervisor::wait_for_exit(static_cast<pid_t>(pid)));
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_opendeck_app_NativeRuntime_nativeSignal(JNIEnv* env, jclass, jlong pid, jint signal_number) {
    try {
        (void)opendeck::runtime::ProcessSupervisor::signal_group(static_cast<pid_t>(pid), signal_number);
    } catch (const std::exception& error) {
        throw_java(env, error.what());
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_opendeck_app_NativeRuntime_nativeHasPtySupport(JNIEnv*, jclass) {
    return JNI_TRUE;
}
