// CPU stress test - 原生压力引擎（CPU 性能测试基础框架）
//
// 设计目标：
//   * 无异常、无动态分配（工作线程启动后），方便在 -fno-exceptions 下编译
//   * 每个线程独立计数，取快照不加全局锁竞争（只锁结构体拷贝）
//   * 计数单位统一为 "op"：整数=一次 64 位运算；浮点=一次 FMA（记 2 FLOP）；
//     内存=处理一个 8 字节字；国际象棋=N 皇后求解的一个搜索节点
#pragma once

#include <atomic>
#include <chrono>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace cst {

enum StressMode : int {
  kModeInteger = 0,  // 整数吞吐
  kModeFloat = 1,    // 浮点 (FMA) 吞吐
  kModeMemory = 2,   // 内存读写带宽
  kModeChess = 3,    // 国际象棋：N 皇后搜索（重负载、可出日志）
  kModeCpuBench = 4, // CPU 跑分：固定工作量，跑完自动结束
  kModePi = 5,       // 圆周率计算（SuperPI 风格，单线程）
  kModePiMulti = 6,  // 圆周率计算（多线程版，压满多核）
  kModeCount = 7
};

const char* ModeKey(StressMode mode);    // "integer" / "float" / "memory" / "chess" / "bench"
const char* ModeLabel(StressMode mode);  // 中文标签

struct Snapshot {
  bool running = false;
  bool done = false;  // 跑分模式下：固定工作量已跑完
  StressMode mode = kModeInteger;
  int threadCount = 0;
  double elapsedSec = 0.0;
  double totalOpsPerSec = 0.0;
  double gflops = 0.0;  // 浮点模式下 = FLOP/s
  double gbps = 0.0;    // 内存模式下 = GB/s（按 8 字节/op 估算）
  double minThreadOpsPerSec = 0.0;
  double maxThreadOpsPerSec = 0.0;
  long long totalOps = 0;
  long long solutions = 0;  // 国际象棋模式下：已找到的 N 皇后解数
  std::vector<double> perThreadOpsPerSec;
};

class StressEngine {
 public:
  static StressEngine& Instance();

  // 启动压力测试；threadCount 会被限制在 [1, 256]。失败时返回 false 并写 error。
  bool Start(int threadCount, StressMode mode, std::string* error);
  void Stop();
  bool IsRunning() const { return running_.load(std::memory_order_relaxed); }

  Snapshot TakeSnapshot() const;
  std::string SnapshotJson() const;

 private:
  StressEngine() = default;
  ~StressEngine();
  StressEngine(const StressEngine&) = delete;
  StressEngine& operator=(const StressEngine&) = delete;

  void WorkerMain(int index, int mode, long long iterationsPerChunk);
  void ChessWorker(int index, int threads);
  void PiWorker();
  void PiMultiWorker();

  mutable std::mutex mutex_;  // 保护线程表与启动/停止
  std::vector<std::thread> workers_;
  std::unique_ptr<std::atomic<long long>[]> ops_;
  std::atomic<bool> stop_{false};
  std::atomic<bool> running_{false};
  std::atomic<int> ready_{0};  // 起跑线：所有线程就绪后一起开跑
  std::atomic<bool> go_{false};
  std::atomic<long long> solutions_{0};
  std::atomic<bool> benchDone_{false};
  std::atomic<int> benchWorkersDone_{0};
  std::chrono::steady_clock::time_point startTime_{};
  std::chrono::steady_clock::time_point stopTime_{};
  int threadCount_ = 0;
  StressMode mode_ = kModeInteger;
};

// 设备 CPU 信息（内核/ABI/核数/最高频率），返回 JSON。
std::string CpuInfoJson();

// 运行日志：工作线程往里写，UI 主动 drain（取走并清空）。
// 日志只存在内存里的环形缓冲，进程结束自动消失，不落盘、不需要清理文件。
void ClearLog();
std::string DrainLog();
void LogLine(const char* fmt, ...);

}  // namespace cst
