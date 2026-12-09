// JNI 桥：Java 层 com.cpustress.NativeBridge 的原生实现。
#include <jni.h>

#include <string>

#include "gpu_engine.h"
#include "pi_engine.h"
#include "stress_engine.h"
#include "system_stats.h"

namespace {

jstring ToJavaString(JNIEnv* env, const std::string& value) {
  return env->NewStringUTF(value.c_str());
}

void ThrowIllegalState(JNIEnv* env, const std::string& message) {
  jclass exceptionClass = env->FindClass("java/lang/IllegalStateException");
  if (exceptionClass != nullptr) env->ThrowNew(exceptionClass, message.c_str());
}

}  // namespace

extern "C" {

// ---------------------------------------------------------------- CPU 压力/跑分

JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_startNative(
    JNIEnv* env, jclass /*clazz*/, jint threadCount, jint mode) {
  std::string error;
  const bool ok = cst::StressEngine::Instance().Start(
      static_cast<int>(threadCount), static_cast<cst::StressMode>(static_cast<int>(mode)), &error);
  if (!ok && !error.empty()) {
    ThrowIllegalState(env, error);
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

// ---------------------------------------------------------------- GPU 压力/跑分

JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_gpuStart(JNIEnv* env, jclass /*clazz*/,
                                                                   jint mode) {
  std::string error;
  const bool ok = cst::GpuEngine::Instance().Start(
      static_cast<cst::GpuMode>(static_cast<int>(mode)), &error);
  if (!ok && !error.empty()) {
    ThrowIllegalState(env, error);
  }
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_gpuStop(JNIEnv* /*env*/, jclass /*clazz*/) {
  cst::GpuEngine::Instance().Stop();
}

JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_gpuIsRunning(JNIEnv* /*env*/,
                                                                       jclass /*clazz*/) {
  return cst::GpuEngine::Instance().IsRunning() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_gpuSnapshotJson(JNIEnv* env,
                                                                         jclass /*clazz*/) {
  return ToJavaString(env, cst::GpuEngine::Instance().SnapshotJson());
}

// 圆周率模式的位数：0 = 自动阶梯，>0 = 固定位数
JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_setPiDigits(JNIEnv* /*env*/,
                                                                  jclass /*clazz*/,
                                                                  jint digits) {
  cst::SetPiDigits(static_cast<int>(digits));
}

// 是否存在 su（用于设置页的 root 环境检测）
JNIEXPORT jboolean JNICALL Java_com_cpustress_NativeBridge_rootAvailable(JNIEnv* /*env*/,
                                                                        jclass /*clazz*/) {
  return cst::IsRootAvailable() ? JNI_TRUE : JNI_FALSE;
}

// 是否允许有 su 的机器用 root 读 kgsl（设置页开关）
JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_setGpuRootEnabled(JNIEnv* /*env*/,
                                                                        jclass /*clazz*/,
                                                                        jboolean enabled) {
  cst::SetGpuRootEnabled(enabled == JNI_TRUE);
}

// ---------------------------------------------------------------- 日志

JNIEXPORT jstring JNICALL Java_com_cpustress_NativeBridge_drainLog(JNIEnv* env, jclass /*clazz*/) {
  return ToJavaString(env, cst::DrainLog());
}

JNIEXPORT void JNICALL Java_com_cpustress_NativeBridge_clearLog(JNIEnv* /*env*/,
                                                               jclass /*clazz*/) {
  cst::ClearLog();
}

jint JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) { return JNI_VERSION_1_6; }

}  // extern "C"
