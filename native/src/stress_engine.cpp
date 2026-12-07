#include "stress_engine.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <utility>

namespace cst {
namespace {

constexpr size_t kMemBufferBytes = 4u * 1024u * 1024u;  // 每线程 4 MB
constexpr long long kIntRoundsPerChunk = 1 << 18;        // 每次 3*2^18 个整数 op
constexpr long long kFmaPerChunk = 1 << 16;              // 每次 8*2^16 个 FMA

volatile unsigned long long g_sink_u64 = 0;
volatile float g_sink_f32 = 0.0f;

// 整数吞吐：移位 + 异或链，每次 3 个 op（3 条 ALU 指令）。
unsigned long long IntChunk(unsigned long long seed, long long rounds, long long* ops) {
  unsigned long long x = seed;
  for (long long i = 0; i < rounds; ++i) {
    x ^= x << 13;
    x ^= x >> 7;
    x ^= x << 17;
  }
  *ops += rounds * 3;
  return x;
}

// 浮点吞吐：8 路独立 FMA 累加，每个 FMA 记 2 FLOP。
float FloatChunk(float seed, long long rounds, long long* flops) {
  float a0 = seed + 1.0f, a1 = seed + 2.0f, a2 = seed + 3.0f, a3 = seed + 4.0f;
  float a4 = seed + 5.0f, a5 = seed + 6.0f, a6 = seed + 7.0f, a7 = seed + 8.0f;
  const float k = 1.0000001f;
  const float c = 0.5f;
  for (long long i = 0; i < rounds; ++i) {
    a0 = __builtin_fmaf(a0, k, c);
    a1 = __builtin_fmaf(a1, k, c);
    a2 = __builtin_fmaf(a2, k, c);
    a3 = __builtin_fmaf(a3, k, c);
    a4 = __builtin_fmaf(a4, k, c);
    a5 = __builtin_fmaf(a5, k, c);
    a6 = __builtin_fmaf(a6, k, c);
    a7 = __builtin_fmaf(a7, k, c);
  }
  *flops += rounds * 8 * 2;
  return a0 + a1 + a2 + a3 + a4 + a5 + a6 + a7;
}

// 内存带宽：按 8 字节字做"读-累加-异或-回写"，每个字记 1 op。
unsigned long long MemChunk(unsigned char* buf, size_t bytes, long long* ops) {
  unsigned long long acc = 0;
  for (size_t i = 0; i + 8 <= bytes; i += 8) {
    unsigned long long v;
    std::memcpy(&v, buf + i, 8);
    acc += v;
    v ^= acc;
    std::memcpy(buf + i, &v, 8);
  }
  *ops += static_cast<long long>(bytes / 8);
  return acc;
}

int ClampThreads(int threads) {
  if (threads < 1) threads = 1;
  if (threads > 256) threads = 256;
  return threads;
}

bool ReadFileToString(const char* path, std::string* out) {
  std::FILE* f = std::fopen(path, "rb");
  if (f == nullptr) return false;
  char buf[512];
  size_t n = 0;
  out->clear();
  while ((n = std::fread(buf, 1, sizeof(buf), f)) > 0) out->append(buf, n);
  std::fclose(f);
  return true;
}

// 从 /proc/cpuinfo 里取某个键的第一条值。
bool ReadProcCpuInfoValue(const char* key, std::string* out) {
  std::string text;
  if (!ReadFileToString("/proc/cpuinfo", &text)) return false;
  const std::string needle = std::string(key) + "\t:";
  size_t pos = text.find(needle);
  if (pos == std::string::npos) {
    const std::string alt = std::string(key) + ":";
    pos = text.find(alt);
    if (pos == std::string::npos) return false;
    pos += alt.size();
  } else {
    pos += needle.size();
  }
  size_t end = text.find('\n', pos);
  if (end == std::string::npos) end = text.size();
  const char* begin = text.c_str() + pos;
  const char* stop = text.c_str() + end;
  while (begin < stop && (*begin == ' ' || *begin == '\t')) ++begin;
  while (stop > begin && (stop[-1] == ' ' || stop[-1] == '\r')) --stop;
  out->assign(begin, stop);
  return true;
}

// 追加 JSON 字符串（做最小转义）。
void AppendJsonEscaped(std::string* out, const std::string& value) {
  out->push_back('"');
  for (char c : value) {
    const unsigned char u = static_cast<unsigned char>(c);
    if (c == '"' || c == '\\') {
      out->push_back('\\');
      out->push_back(c);
    } else if (u < 0x20) {
      char tmp[8];
      std::snprintf(tmp, sizeof(tmp), "\\u%04x", u);
      out->append(tmp);
    } else {
      out->push_back(c);
    }
  }
  out->push_back('"');
}

}  // namespace

const char* ModeKey(StressMode mode) {
  switch (mode) {
    case kModeFloat: return "float";
    case kModeMemory: return "memory";
    default: return "integer";
  }
}

const char* ModeLabel(StressMode mode) {
  switch (mode) {
    case kModeFloat: return "浮点 FMA";
    case kModeMemory: return "内存带宽";
    default: return "整数";
  }
}

StressEngine& StressEngine::Instance() {
  static StressEngine engine;
  return engine;
}

StressEngine::~StressEngine() { Stop(); }

bool StressEngine::Start(int threadCount, StressMode mode, std::string* error) {
  std::lock_guard<std::mutex> lock(mutex_);
  if (running_.load(std::memory_order_relaxed)) {
    if (error != nullptr) *error = "压力测试已在运行";
    return false;
  }
  if (mode < kModeInteger || mode >= kModeCount) mode = kModeInteger;

  const int threads = ClampThreads(threadCount);
  ops_.reset(new std::atomic<long long>[static_cast<size_t>(threads)]);
  for (int i = 0; i < threads; ++i) {
    ops_[static_cast<size_t>(i)].store(0, std::memory_order_relaxed);
  }

  threadCount_ = threads;
  mode_ = mode;
  stop_.store(false, std::memory_order_relaxed);
  running_.store(true, std::memory_order_relaxed);
  ready_.store(0, std::memory_order_relaxed);
  go_.store(false, std::memory_order_relaxed);
  startTime_ = std::chrono::steady_clock::now();
  stopTime_ = startTime_;

  workers_.reserve(static_cast<size_t>(threads));
  for (int i = 0; i < threads; ++i) {
    workers_.emplace_back(&StressEngine::WorkerMain, this, i, static_cast<int>(mode), 0);
  }

  // 等所有线程就位，再一起开跑，保证各线程统计窗口一致。
  const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(3);
  while (ready_.load(std::memory_order_acquire) < threads) {
    if (std::chrono::steady_clock::now() > deadline) break;
    std::this_thread::yield();
  }
  go_.store(true, std::memory_order_release);
  startTime_ = std::chrono::steady_clock::now();
  return true;
}

void StressEngine::Stop() {
  std::lock_guard<std::mutex> lock(mutex_);
  if (!running_.load(std::memory_order_relaxed) && workers_.empty()) return;
  stop_.store(true, std::memory_order_relaxed);
  for (auto& t : workers_) {
    if (t.joinable()) t.join();
  }
  workers_.clear();
  stopTime_ = std::chrono::steady_clock::now();
  running_.store(false, std::memory_order_relaxed);
}

void StressEngine::WorkerMain(int index, int mode, long long /*iterationsPerChunk*/) {
  std::unique_ptr<unsigned char[]> memBuf;
  if (mode == kModeMemory) {
    memBuf.reset(new unsigned char[kMemBufferBytes]);
    std::memset(memBuf.get(), 0x5A, kMemBufferBytes);
  }

  ready_.fetch_add(1, std::memory_order_release);
  while (!go_.load(std::memory_order_acquire)) {
    if (stop_.load(std::memory_order_relaxed)) return;
    std::this_thread::yield();
  }

  unsigned long long seed = 0x9E3779B97F4A7C15ull * static_cast<unsigned long long>(index + 1);
  float fseed = 1.0f + 0.001f * static_cast<float>(index);
  long long totalOps = 0;
  std::atomic<long long>& counter = ops_[static_cast<size_t>(index)];

  while (!stop_.load(std::memory_order_relaxed)) {
    long long chunkOps = 0;
    switch (mode) {
      case kModeFloat: {
        const float r = FloatChunk(fseed, kFmaPerChunk, &chunkOps);
        g_sink_f32 = static_cast<float>(g_sink_f32 + r);
        break;
      }
      case kModeMemory: {
        const unsigned long long r = MemChunk(memBuf.get(), kMemBufferBytes, &chunkOps);
        g_sink_u64 = g_sink_u64 + r;
        break;
      }
      default: {
        seed = IntChunk(seed, kIntRoundsPerChunk, &chunkOps);
        g_sink_u64 = g_sink_u64 + seed;
        break;
      }
    }
    totalOps += chunkOps;
    counter.store(totalOps, std::memory_order_relaxed);
  }
}

Snapshot StressEngine::TakeSnapshot() const {
  std::lock_guard<std::mutex> lock(mutex_);
  Snapshot s;
  s.running = running_.load(std::memory_order_relaxed);
  s.mode = mode_;
  s.threadCount = threadCount_;
  if (threadCount_ <= 0) return s;

  const auto end = s.running ? std::chrono::steady_clock::now() : stopTime_;
  const double elapsed =
      std::chrono::duration<double>(end - startTime_).count();
  s.elapsedSec = elapsed > 0.0 ? elapsed : 0.0;

  s.perThreadOpsPerSec.reserve(static_cast<size_t>(threadCount_));
  double minRate = 0.0;
  double maxRate = 0.0;
  for (int i = 0; i < threadCount_; ++i) {
    const long long ops = ops_[static_cast<size_t>(i)].load(std::memory_order_relaxed);
    s.totalOps += ops;
    const double rate = s.elapsedSec > 0.0 ? static_cast<double>(ops) / s.elapsedSec : 0.0;
    s.perThreadOpsPerSec.push_back(rate);
    if (i == 0 || rate < minRate) minRate = rate;
    if (i == 0 || rate > maxRate) maxRate = rate;
  }
  s.minThreadOpsPerSec = minRate;
  s.maxThreadOpsPerSec = maxRate;
  s.totalOpsPerSec = s.elapsedSec > 0.0 ? static_cast<double>(s.totalOps) / s.elapsedSec : 0.0;
  if (mode_ == kModeFloat) s.gflops = s.totalOpsPerSec / 1e9;
  if (mode_ == kModeMemory) s.gbps = s.totalOpsPerSec * 8.0 / 1e9;
  return s;
}

std::string StressEngine::SnapshotJson() const {
  const Snapshot s = TakeSnapshot();
  char buf[512];
  std::string out;
  out.reserve(512 + s.perThreadOpsPerSec.size() * 24);
  out.append("{");
  out.append("\"running\":");
  out.append(s.running ? "true" : "false");
  out.append(",\"mode\":");
  AppendJsonEscaped(&out, ModeKey(s.mode));
  std::snprintf(buf, sizeof(buf),
                ",\"threads\":%d,\"elapsed_sec\":%.3f,\"total_ops\":%lld,"
                "\"total_ops_per_sec\":%.3f,\"gflops\":%.4f,\"gbps\":%.4f,"
                "\"min_thread_ops_per_sec\":%.3f,\"max_thread_ops_per_sec\":%.3f,\"per_thread_ops_per_sec\":[",
                s.threadCount, s.elapsedSec, s.totalOps, s.totalOpsPerSec, s.gflops, s.gbps,
                s.minThreadOpsPerSec, s.maxThreadOpsPerSec);
  out.append(buf);
  for (size_t i = 0; i < s.perThreadOpsPerSec.size(); ++i) {
    if (i != 0) out.push_back(',');
    std::snprintf(buf, sizeof(buf), "%.3f", s.perThreadOpsPerSec[i]);
    out.append(buf);
  }
  out.append("]}");
  return out;
}

std::string CpuInfoJson() {
  std::string hardware;
  std::string model;
  if (!ReadProcCpuInfoValue("Hardware", &hardware) || hardware.empty()) {
    ReadProcCpuInfoValue("model name", &hardware);
  }
  if (!ReadProcCpuInfoValue("model name", &model)) model.clear();

  int processors = 0;
  {
    std::string text;
    if (ReadFileToString("/proc/cpuinfo", &text)) {
      size_t pos = 0;
      while ((pos = text.find("processor", pos)) != std::string::npos) {
        ++processors;
        pos += 9;
      }
    }
  }

  std::string present;
  ReadFileToString("/sys/devices/system/cpu/present", &present);
  while (!present.empty() && (present.back() == '\n' || present.back() == '\r' || present.back() == ' ')) {
    present.pop_back();
  }

  std::string out = "{";
  out.append("\"hardware\":");
  AppendJsonEscaped(&out, hardware);
  out.append(",\"model\":");
  AppendJsonEscaped(&out, model);
  char buf[128];
  std::snprintf(buf, sizeof(buf), ",\"processors\":%d", processors);
  out.append(buf);
  out.append(",\"present\":");
  AppendJsonEscaped(&out, present);
  out.append(",\"max_khz\":[");

  bool first = true;
  for (int cpu = 0; cpu < 32; ++cpu) {
    char path[128];
    std::snprintf(path, sizeof(path),
                  "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", cpu);
    std::string value;
    if (!ReadFileToString(path, &value)) break;
    if (!first) out.push_back(',');
    first = false;
    // 去掉换行
    while (!value.empty() && (value.back() == '\n' || value.back() == '\r')) value.pop_back();
    out.append(value.empty() ? "0" : value);
  }
  out.append("]}");
  return out;
}

}  // namespace cst
