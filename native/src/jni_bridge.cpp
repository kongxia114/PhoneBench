// JNI 桥：Java 层 com.cpustress.NativeBridge 的原生实现。
#include <jni.h>

#include <string>

#include "stress_engine.h"
#include "system_stats.h"

namespace {

jstring ToJavaString(JNIEnv* env, const std::string& value) {
  return env->NewStringUTF(value.c_str());
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_startNative(
    JNIEnv* env, jclass /*clazz*/, jint threadCount, jint mode) {
  std::string error;
  const bool ok = cst::StressEngine::Instance().Start(
      static_cast<int>(threadCount), static_cast<cst::StressMode>(static_cast<int>(mode)), &error);
  if (!ok && !error.empty()) {
    jclass exceptionClass = env->FindClass("java/lang/IllegalStateException");
    if (exceptionClass != nullptr) env->ThrowNew(exceptionClass, error.c_str());
  }
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_stopNative(JNIEnv* /*env*/,
                                                                 jclass /*clazz*/) {
  cst::StressEngine::Instance().Stop();
}

JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_isRunningNative(JNIEnv* /*env*/,
                                                                          jclass /*clazz*/) {
  return cst::StressEngine::Instance().IsRunning() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_snapshotJson(JNIEnv* env,
                                                                      jclass /*clazz*/) {
  return ToJavaString(env, cst::StressEngine::Instance().SnapshotJson());
}

JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_cpuInfoJson(JNIEnv* env,
                                                                     jclass /*clazz*/) {
  return ToJavaString(env, cst::CpuInfoJson());
}

JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_systemStatsJson(JNIEnv* env,
                                                                         jclass /*clazz*/) {
  return ToJavaString(env, cst::SystemStatsJson());
}

// 取走并清空运行日志（引擎内部只保留内存环形缓冲，不落盘）
JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_drainLog(JNIEnv* env,
                                                                  jclass /*clazz*/) {
  return ToJavaString(env, cst::DrainLog());
}

JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_clearLog(JNIEnv* /*env*/,
                                                              jclass /*clazz*/) {
  cst::ClearLog();
}

jint JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) { return JNI_VERSION_1_6; }

}  // extern "C"
