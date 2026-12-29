#include "process_supervisor.hpp"

#include <jni.h>
#include <exception>
#include <string>
#include <vector>

namespace {
void throw_java(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) env->ThrowNew(type, message);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_opendeck_app_NativeRuntime_nativeSpawn(JNIEnv* env, jclass, jobjectArray input) {
    if (input == nullptr || env->GetArrayLength(input) == 0) {
        throw_java(env, "Process argv is empty");
        return -1;
    }
    std::vector<std::string> args;
    const jsize count = env->GetArrayLength(input);
    args.reserve(static_cast<std::size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(input, i));
        if (value == nullptr) {
            throw_java(env, "Process argv contains null");
            return -1;
        }
        const char* chars = env->GetStringUTFChars(value, nullptr);
        if (chars == nullptr) return -1;
        args.emplace_back(chars);
        env->ReleaseStringUTFChars(value, chars);
        env->DeleteLocalRef(value);
    }
    try {
        return static_cast<jlong>(opendeck::runtime::ProcessSupervisor::spawn(args));
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return -1;
    }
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
    return JNI_FALSE;
}
