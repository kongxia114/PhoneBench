// GPU 压力/跑分引擎：EGL pbuffer + GLES3 离屏渲染。
//
// 为什么用离屏（offscreen）：不依赖窗口尺寸和 vsync，压的是 GPU 着色器算力本身；
// 分辨率固定 1024x1024，分数可横向比较。每帧 glFinish() 保证真的算完再计时。
//
// 负载：全屏三角形 + 128 次迭代的向量 ALU 循环（sin/fma 混合），纯 fragment 密集。
// 指标：
//   fps      = 帧数 / 时间
//   gflops   = 像素数 * 每像素估算 FLOPs * fps / 1e9  （估算值）
//   score    = fps * 像素数 / 1e6 = MPix/s（跑分口径）
#pragma once

#include <atomic>
#include <chrono>
#include <mutex>
#include <string>
#include <thread>

namespace cst {

enum GpuMode : int {
  kGpuStress = 0,  // 持续压，直到 Stop
  kGpuBench = 1    // 固定帧数，跑完自动结束
};

struct GpuSnapshot {
  bool available = false;
  bool running = false;
  bool done = false;
  GpuMode mode = kGpuStress;
  int size = 0;
  long long frames = 0;
  double elapsedSec = 0.0;
  double fps = 0.0;
  double gflops = 0.0;
  double score = 0.0;      // MPix/s
  double utilPercent = -1; // 系统 GPU 占用，-1 = 读不到
  std::string utilSource = "none";  // "kgsl" / "root" / "none"
};

// 是否允许在有 su 的机器上用 root 读 kgsl（默认开）。
void SetGpuRootEnabled(bool enabled);

// 是否存在 su（root 环境）。结果缓存，避免反复 fork。
bool IsRootAvailable();

class GpuEngine {
 public:
  static GpuEngine& Instance();

  bool Start(GpuMode mode, std::string* error);
  void Stop();
  bool IsRunning() const { return running_.load(std::memory_order_relaxed); }

  GpuSnapshot TakeSnapshot() const;
  std::string SnapshotJson() const;

 private:
  GpuEngine() = default;
  ~GpuEngine();
  GpuEngine(const GpuEngine&) = delete;
  GpuEngine& operator=(const GpuEngine&) = delete;

  void WorkerMain();
  void Publish(bool running, bool done, long long frames, double elapsed);

  std::thread worker_;
  std::atomic<bool> stop_{false};
  std::atomic<bool> running_{false};
  std::atomic<bool> inited_{false};
  std::atomic<bool> failed_{false};
  std::atomic<long long> frames_{0};

  mutable std::mutex mutex_;
  std::string error_;
  bool available_ = false;
  bool done_ = false;
  GpuMode mode_ = kGpuStress;
  int size_ = 0;
  double elapsed_ = 0.0;
  double fps_ = 0.0;
  double gflops_ = 0.0;
  double score_ = 0.0;
  double util_ = -1.0;  // kgsl GPU 占用；-1 表示读不到
  std::string utilSource_ = "none";
};

}  // namespace cst
