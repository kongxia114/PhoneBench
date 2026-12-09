#include "gpu_engine.h"

#include <EGL/egl.h>
#include <GLES3/gl3.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "stress_engine.h"

namespace cst {
namespace {

constexpr int kSize = 1024;            // 离屏分辨率 1024x1024
constexpr int kBenchFrames = 600;      // 跑分跑 600 帧（约 2 秒）
constexpr double kFlopsPerPixel = 128.0 * 12.0;  // 估算：着色器 128 次迭代，每次约 12 FLOPs

const char* kVertexShader = R"(#version 300 es
out vec2 vUv;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";

const char* kFragmentShader = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform float uTime;
out vec4 fragColor;
void main() {
  vec3 v = vec3(vUv, 0.5 + 0.5 * sin(uTime));
  for (int i = 0; i < 128; ++i) {
    v = v * 1.01 + 0.02 * sin(v.yzx * 1.7 + uTime + float(i) * 0.01);
  }
  fragColor = vec4(v, 1.0);
}
)";

// ---------------------------------------------------------------- GPU 占用（kgsl）

bool ReadSmallFile(const char* path, std::string* out) {
  std::FILE* f = std::fopen(path, "rb");
  if (f == nullptr) return false;
  char buf[128];
  const size_t n = std::fread(buf, 1, sizeof(buf) - 1, f);
  std::fclose(f);
  if (n == 0) return false;
  buf[n] = '\0';
  *out = buf;
  return true;
}

// 从 /sys/class/kgsl/kgsl-3d0 读系统 GPU 占用百分比。
//   优先 gpu_busy_percentage；否则用 gpubusy（"busy total" 计数）差分。
// 读不到（SELinux 拒绝）返回 -1，UI 会退化为显示帧率曲线。
double ReadKgslBusyPercent() {
  static bool probed = false;
  static int mode = 0;  // 1 = percentage, 2 = gpubusy, -1 = 不可用
  static unsigned long long prevBusy = 0;
  static unsigned long long prevTotal = 0;

  if (!probed) {
    probed = true;
    std::string text;
    if (ReadSmallFile("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", &text)) {
      mode = 1;
    } else if (ReadSmallFile("/sys/class/kgsl/kgsl-3d0/gpubusy", &text)) {
      mode = 2;
    } else {
      mode = -1;
    }
  }
  if (mode == -1) return -1.0;

  std::string text;
  if (mode == 1) {
    if (!ReadSmallFile("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", &text)) {
      mode = -1;
      return -1.0;
    }
    return std::min(100.0, std::max(0.0, std::atof(text.c_str())));
  }

  if (!ReadSmallFile("/sys/class/kgsl/kgsl-3d0/gpubusy", &text)) {
    mode = -1;
    return -1.0;
  }
  unsigned long long busy = 0;
  unsigned long long total = 0;
  if (std::sscanf(text.c_str(), "%llu %llu", &busy, &total) != 2) {
    mode = -1;
    return -1.0;
  }
  if (prevTotal == 0 || total <= prevTotal) {
    prevBusy = busy;
    prevTotal = total;
    return -1.0;
  }
  const double dBusy = static_cast<double>(busy - prevBusy);
  const double dTotal = static_cast<double>(total - prevTotal);
  prevBusy = busy;
  prevTotal = total;
  if (dTotal <= 0.0) return -1.0;
  return std::min(100.0, std::max(0.0, 100.0 * dBusy / dTotal));
}

GLuint Compile(GLenum type, const char* src, std::string* error) {  GLuint shader = glCreateShader(type);
  glShaderSource(shader, 1, &src, nullptr);
  glCompileShader(shader);
  GLint ok = 0;
  glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
  if (ok == GL_FALSE) {
    char log[512];
    glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
    if (error != nullptr) *error = std::string("shader compile: ") + log;
    glDeleteShader(shader);
    return 0;
  }
  return shader;
}

}  // namespace

GpuEngine& GpuEngine::Instance() {
  static GpuEngine engine;
  return engine;
}

GpuEngine::~GpuEngine() { Stop(); }

bool GpuEngine::Start(GpuMode mode, std::string* error) {
  if (running_.load(std::memory_order_relaxed)) {
    if (error != nullptr) *error = "GPU 测试已在运行";
    return false;
  }
  // 上一次的线程若还挂着，先回收
  if (worker_.joinable()) {
    stop_.store(true, std::memory_order_relaxed);
    worker_.join();
  }

  {
    std::lock_guard<std::mutex> lock(mutex_);
    mode_ = mode;
    done_ = false;
    error_.clear();
    frames_ = 0;
    elapsed_ = 0.0;
    fps_ = 0.0;
    gflops_ = 0.0;
    score_ = 0.0;
  }
  stop_.store(false, std::memory_order_relaxed);
  running_.store(true, std::memory_order_relaxed);
  inited_.store(false, std::memory_order_relaxed);
  failed_.store(false, std::memory_order_relaxed);

  LogLine("GPU 开始：%s，离屏 %dx%d，%d 帧/轮",
          mode == kGpuBench ? "跑分" : "压力测试", kSize, kSize, kBenchFrames);
  worker_ = std::thread(&GpuEngine::WorkerMain, this);

  // 等 EGL/着色器就绪（最多 5 秒），失败要能及时报错
  const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(5);
  while (!inited_.load(std::memory_order_acquire) &&
         std::chrono::steady_clock::now() < deadline) {
    if (failed_.load(std::memory_order_relaxed)) break;
    std::this_thread::sleep_for(std::chrono::milliseconds(10));
  }
  if (failed_.load(std::memory_order_relaxed)) {
    stop_.store(true, std::memory_order_relaxed);
    running_.store(false, std::memory_order_relaxed);
    if (worker_.joinable()) worker_.join();
    std::lock_guard<std::mutex> lock(mutex_);
    if (error != nullptr) {
      *error = error_.empty() ? "GPU 初始化失败" : error_;
    }
    return false;
  }
  return true;
}

void GpuEngine::Stop() {
  stop_.store(true, std::memory_order_relaxed);
  if (worker_.joinable()) worker_.join();
  running_.store(false, std::memory_order_relaxed);
}

void GpuEngine::Publish(bool running, bool done, long long frames, double elapsed) {
  frames_.store(frames, std::memory_order_relaxed);
  const double util = ReadKgslBusyPercent();
  std::lock_guard<std::mutex> lock(mutex_);
  if (util >= 0.0) util_ = util;
  done_ = done;
  const double seconds = elapsed > 0.0 ? elapsed : 0.0;
  const double fps = seconds > 0.0 ? static_cast<double>(frames) / seconds : 0.0;
  const double pixels = static_cast<double>(kSize) * kSize;
  fps_ = fps;
  elapsed_ = seconds;
  score_ = fps * pixels / 1e6;
  gflops_ = pixels * kFlopsPerPixel * fps / 1e9;
  (void)running;
}

void GpuEngine::WorkerMain() {
  EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
  if (display == EGL_NO_DISPLAY) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglGetDisplay 失败";
    failed_.store(true);
    return;
  }
  EGLint major = 0, minor = 0;
  if (eglInitialize(display, &major, &minor) != EGL_TRUE) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglInitialize 失败";
    failed_.store(true);
    return;
  }

  const EGLint configAttribs[] = {
      EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
      EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
      EGL_NONE};
  EGLConfig config = nullptr;
  EGLint numConfigs = 0;
  if (eglChooseConfig(display, configAttribs, &config, 1, &numConfigs) != EGL_TRUE ||
      numConfigs == 0) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglChooseConfig 失败";
    failed_.store(true);
    return;
  }

  const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
  EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, contextAttribs);
  if (context == EGL_NO_CONTEXT) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglCreateContext 失败";
    failed_.store(true);
    return;
  }
  const EGLint surfaceAttribs[] = {EGL_WIDTH, kSize, EGL_HEIGHT, kSize, EGL_NONE};
  EGLSurface surface = eglCreatePbufferSurface(display, config, surfaceAttribs);
  if (surface == EGL_NO_SURFACE) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglCreatePbufferSurface 失败";
    failed_.store(true);
    eglDestroyContext(display, context);
    return;
  }
  if (eglMakeCurrent(display, surface, surface, context) != EGL_TRUE) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "eglMakeCurrent 失败";
    failed_.store(true);
    eglDestroySurface(display, surface);
    eglDestroyContext(display, context);
    return;
  }

  // 离屏目标：FBO + 纹理
  GLuint texture = 0;
  glGenTextures(1, &texture);
  glBindTexture(GL_TEXTURE_2D, texture);
  glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, kSize, kSize, 0, GL_RGBA,
               GL_UNSIGNED_BYTE, nullptr);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);

  GLuint fbo = 0;
  glGenFramebuffers(1, &fbo);
  glBindFramebuffer(GL_FRAMEBUFFER, fbo);
  glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
  if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = "FBO 不完整";
    failed_.store(true);
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroySurface(display, surface);
    eglDestroyContext(display, context);
    return;
  }

  std::string shaderError;
  GLuint vs = Compile(GL_VERTEX_SHADER, kVertexShader, &shaderError);
  GLuint fs = Compile(GL_FRAGMENT_SHADER, kFragmentShader, &shaderError);
  GLuint program = 0;
  if (vs != 0 && fs != 0) {
    program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    GLint linked = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (linked == GL_FALSE) {
      char log[512];
      glGetProgramInfoLog(program, sizeof(log), nullptr, log);
      shaderError = std::string("program link: ") + log;
      glDeleteProgram(program);
      program = 0;
    }
  }
  if (program == 0) {
    std::lock_guard<std::mutex> lock(mutex_);
    error_ = shaderError.empty() ? "着色器创建失败" : shaderError;
    failed_.store(true);
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroySurface(display, surface);
    eglDestroyContext(display, context);
    return;
  }

  glUseProgram(program);
  glViewport(0, 0, kSize, kSize);
  const GLint timeLoc = glGetUniformLocation(program, "uTime");
  GLuint vao = 0;
  glGenVertexArrays(1, &vao);
  glBindVertexArray(vao);

  {
    std::lock_guard<std::mutex> lock(mutex_);
    size_ = kSize;
  }
  available_ = true;
  inited_.store(true, std::memory_order_release);

  const auto start = std::chrono::steady_clock::now();
  auto lastPublish = start;
  long long frames = 0;
  bool done = false;

  while (!stop_.load(std::memory_order_relaxed)) {
    glUniform1f(timeLoc, static_cast<float>(frames) * 0.05f);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glFinish();  // 强制算完再计时，避免管线掩盖真实耗时
    ++frames;

    const auto now = std::chrono::steady_clock::now();
    if (now - lastPublish > std::chrono::milliseconds(400)) {
      Publish(true, false, frames, std::chrono::duration<double>(now - start).count());
      lastPublish = now;
    }
    if (mode_ == kGpuBench && frames >= kBenchFrames) {
      done = true;
      break;
    }
  }

  const auto end = std::chrono::steady_clock::now();
  const double elapsed = std::chrono::duration<double>(end - start).count();
  Publish(false, done, frames, elapsed);
  {
    std::lock_guard<std::mutex> lock(mutex_);
    done_ = done;
  }
  if (done) {
    LogLine("GPU 跑分完成：%lld 帧，%.2f s，%.1f fps，分数 %.0f", frames, elapsed,
            frames / (elapsed > 0 ? elapsed : 1.0), score_);
  } else {
    LogLine("GPU 测试已停止：%lld 帧", frames);
  }

  glDeleteVertexArrays(1, &vao);
  glDeleteProgram(program);
  glDeleteFramebuffers(1, &fbo);
  glDeleteTextures(1, &texture);
  eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
  eglDestroySurface(display, surface);
  eglDestroyContext(display, context);
  eglTerminate(display);

  running_.store(false, std::memory_order_relaxed);
}

GpuSnapshot GpuEngine::TakeSnapshot() const {
  std::lock_guard<std::mutex> lock(mutex_);
  GpuSnapshot s;
  s.available = available_;
  s.running = running_.load(std::memory_order_relaxed);
  s.done = done_;
  s.mode = mode_;
  s.size = size_;
  s.frames = frames_.load(std::memory_order_relaxed);
  s.elapsedSec = elapsed_;
  s.fps = fps_;
  s.gflops = gflops_;
  s.score = score_;
  s.utilPercent = util_;
  return s;
}

std::string GpuEngine::SnapshotJson() const {
  const GpuSnapshot s = TakeSnapshot();
  char buf[512];
  std::snprintf(buf, sizeof(buf),
                "{\"gpu_available\":%s,\"gpu_running\":%s,\"gpu_done\":%s,"
                "\"gpu_mode\":\"%s\",\"gpu_size\":%d,\"gpu_frames\":%lld,"
                "\"gpu_elapsed_sec\":%.3f,\"gpu_fps\":%.2f,\"gpu_gflops\":%.2f,"
                "\"gpu_score\":%.1f,\"gpu_util\":%.1f,\"gpu_util_available\":%s}",
                s.available ? "true" : "false", s.running ? "true" : "false",
                s.done ? "true" : "false", s.mode == kGpuBench ? "bench" : "stress",
                s.size, s.frames, s.elapsedSec, s.fps, s.gflops, s.score,
                s.utilPercent, s.utilPercent >= 0.0 ? "true" : "false");
  return std::string(buf);
}

}  // namespace cst
