#include "stress_engine.h"

#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>

#include "pi_engine.h"

namespace cst {
namespace {

constexpr size_t kMemBufferBytes = 4u * 1024u * 1024u;  // 每线程 4 MB
constexpr long long kIntRoundsPerChunk = 1 << 18;        // 每次 3*2^18 个整数 op
constexpr long long kFmaPerChunk = 1 << 16;              // 每次 8*2^16 个 FMA
constexpr int kChessN = 13;                              // 13 皇后（搜索量足够压满）
constexpr int kLogCapacity = 400;

volatile unsigned long long g_sink_u64 = 0;
volatile float g_sink_f32 = 0.0f;

std::mutex g_logMutex;
std::deque<std::string> g_logs;

constexpr long long kBenchOpsPerThread = 2000000000LL;  // CPU 跑分：每线程 20 亿 op（约 2 秒）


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

// ---------------------------------------------------------------- 国际象棋（N 皇后）

struct ChessWork {
  long long nodes = 0;
  long long solutions = 0;
  int guard = 0;
};

// 位棋盘回溯：cols / d1 / d2 分别表示列、两条对角线已被占用的掩码。
// 每个搜索节点记 1 个 op，和 PC 上"国际象棋压力测试"看节点数的口径一致。
void QueenRec(int n, int row, unsigned cols, unsigned d1, unsigned d2, ChessWork* work,
              const std::atomic<bool>* stop, bool* aborted) {
  if (row == n) {
    ++work->solutions;
    ++work->nodes;
    return;
  }
  if (((work->guard++) & 0x1FFF) == 0 && stop->load(std::memory_order_relaxed)) {
    *aborted = true;
    return;
  }
  const unsigned full = (1u << n) - 1u;
  unsigned mask = ~(cols | d1 | d2) & full;
  while (mask != 0) {
    const unsigned bit = mask & (~mask + 1u);
    mask ^= bit;
    ++work->nodes;
    QueenRec(n, row + 1, cols | bit, (d1 | bit) << 1, (d2 | bit) >> 1, work, stop, aborted);
    if (*aborted) return;
  }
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

void LogLine(const char* fmt, ...) {
  char buf[256];
  va_list args;
  va_start(args, fmt);
  std::vsnprintf(buf, sizeof(buf), fmt, args);
  va_end(args);
  std::lock_guard<std::mutex> lock(g_logMutex);
  if (static_cast<int>(g_logs.size()) >= kLogCapacity) {
    g_logs.pop_front();
  }
  g_logs.emplace_back(buf);
}

const char* ModeKey(StressMode mode) {
  switch (mode) {
    case kModeFloat: return "float";
    case kModeMemory: return "memory";
    case kModeChess: return "chess";
    case kModeCpuBench: return "bench";
    case kModePi: return "pi";
    case kModePiMulti: return "pi_multi";
    default: return "integer";
  }
}

const char* ModeLabel(StressMode mode) {
  switch (mode) {
    case kModeFloat: return "浮点 FMA";
    case kModeMemory: return "内存带宽";
    case kModeChess: return "国际象棋 N 皇后";
    case kModeCpuBench: return "CPU 跑分";
    case kModePi: return "圆周率 π 计算";
    case kModePiMulti: return "圆周率 π 多线程";
    default: return "整数";
  }
}

void ClearLog() {
  std::lock_guard<std::mutex> lock(g_logMutex);
  g_logs.clear();
}

std::string DrainLog() {
  std::lock_guard<std::mutex> lock(g_logMutex);
  if (g_logs.empty()) return std::string();
  std::string out;
  for (const std::string& line : g_logs) {
    out += line;
    out.push_back('\n');
  }
  g_logs.clear();
  return out;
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

  // 上一轮（可能是跑分自然结束）的线程先回收，否则 std::thread 会析构时 terminate
  for (auto& t : workers_) {
    if (t.joinable()) t.join();
  }
  workers_.clear();

  int threads = ClampThreads(threadCount);
  if (mode == kModePi) threads = 1;  // 单线程版固定 1 线程（SuperPI 语义）
  ops_.reset(new std::atomic<long long>[static_cast<size_t>(threads)]);
  for (int i = 0; i < threads; ++i) {
    ops_[static_cast<size_t>(i)].store(0, std::memory_order_relaxed);
  }

  threadCount_ = threads;
  mode_ = mode;
  solutions_.store(0, std::memory_order_relaxed);
  benchDone_.store(false, std::memory_order_relaxed);
  benchWorkersDone_.store(0, std::memory_order_relaxed);
  stop_.store(false, std::memory_order_relaxed);
  running_.store(true, std::memory_order_relaxed);
  ready_.store(0, std::memory_order_relaxed);
  go_.store(false, std::memory_order_relaxed);
  startTime_ = std::chrono::steady_clock::now();
  stopTime_ = startTime_;

  ClearLog();
  LogLine("开始测试：%s，线程 %d", ModeLabel(mode), threads);
  if (mode == kModeChess) {
    LogLine("棋盘 %dx%d，搜索节点计数（每节点 1 op），完成一轮会自动重跑", kChessN, kChessN);
  } else if (mode == kModeCpuBench) {
    LogLine("跑分固定工作量：每线程 %lld 百万 op，跑完自动结束",
            kBenchOpsPerThread / 1000000LL);
  }

  workers_.reserve(static_cast<size_t>(threads));
  for (int i = 0; i < threads; ++i) {
    if (mode == kModeChess) {
      workers_.emplace_back(&StressEngine::ChessWorker, this, i, threads);
    } else if (mode == kModePi) {
      workers_.emplace_back(&StressEngine::PiWorker, this);
    } else if (mode == kModePiMulti) {
      workers_.emplace_back(&StressEngine::PiMultiWorker, this);
    } else {
      workers_.emplace_back(&StressEngine::WorkerMain, this, i, static_cast<int>(mode), 0);
    }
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
  // 跑分自然结束时不要覆盖结束时间，否则 elapsed 被拉长、分数会变小
  if (!benchDone_.load(std::memory_order_relaxed)) {
    stopTime_ = std::chrono::steady_clock::now();
  }
  running_.store(false, std::memory_order_relaxed);
  LogLine("已停止测试");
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

    // 跑分模式：跑满固定工作量后退出；所有线程跑完才算这一轮结束
    if (mode == kModeCpuBench && totalOps >= kBenchOpsPerThread) {
      break;
    }
  }

  if (mode == kModeCpuBench) {
    const int done = benchWorkersDone_.fetch_add(1, std::memory_order_acq_rel) + 1;
    if (done >= threadCount_) {
      stopTime_ = std::chrono::steady_clock::now();
      const double seconds = std::chrono::duration<double>(stopTime_ - startTime_).count();
      benchDone_.store(true, std::memory_order_relaxed);
      running_.store(false, std::memory_order_relaxed);
      LogLine("CPU 跑分完成：%.2f s", seconds > 0.0 ? seconds : 0.0);
    }
  }
}

void StressEngine::ChessWorker(int index, int threads) {
  ready_.fetch_add(1, std::memory_order_release);
  while (!go_.load(std::memory_order_acquire)) {
    if (stop_.load(std::memory_order_relaxed)) return;
    std::this_thread::yield();
  }

  std::atomic<long long>& counter = ops_[static_cast<size_t>(index)];
  long long totalNodes = 0;
  long long localSolutions = 0;
  const auto start = std::chrono::steady_clock::now();
  auto lastLog = start;

  while (!stop_.load(std::memory_order_relaxed)) {
    ChessWork work;
    bool aborted = false;
    // 每个线程只解自己负责的起始列，避免重复劳动
    for (int col = index; col < kChessN && !aborted; col += threads) {
      const unsigned bit = 1u << col;
      ++work.nodes;
      QueenRec(kChessN, 1, bit, bit << 1, bit >> 1, &work, &stop_, &aborted);
    }
    totalNodes += work.nodes;
    localSolutions += work.solutions;
    solutions_.fetch_add(work.solutions, std::memory_order_relaxed);
    counter.store(totalNodes, std::memory_order_relaxed);

    const auto now = std::chrono::steady_clock::now();
    if (now - lastLog > std::chrono::milliseconds(1200)) {
      const double secs = std::chrono::duration<double>(now - start).count();
      const double mrate = secs > 0.0 ? (static_cast<double>(totalNodes) / secs) / 1e6 : 0.0;
      LogLine("T%-2d %7.1fM  节点 %6.1fM/s  解 %6.2fM", index,
              static_cast<double>(totalNodes) / 1e6, mrate,
              static_cast<double>(localSolutions) / 1e6);
      lastLog = now;
    }
    if (aborted) break;
  }
}

void StressEngine::PiWorker() {
  ready_.fetch_add(1, std::memory_order_release);
  while (!go_.load(std::memory_order_acquire)) {
    if (stop_.load(std::memory_order_relaxed)) return;
    std::this_thread::yield();
  }

  std::atomic<long long>& counter = ops_[0];
  long long totalDigits = 0;
  struct Ladder { int digits; int rounds; };
  const Ladder ladder[] = {{16000, 5}, {32000, 5}, {65000, 3}, {130000, 2}};
  const int ladderCount = static_cast<int>(sizeof(ladder) / sizeof(ladder[0]));

  auto runRounds = [&](int digits, int rounds) {
    if (stop_.load(std::memory_order_relaxed)) return;
    LogLine("%.1f 万位 计算开始（%d 回次，单线程）", digits / 10000.0, rounds);
    double total = 0.0;
    double best = 1e18;
    int done = 0;
    for (int r = 1; r <= rounds; ++r) {
      if (stop_.load(std::memory_order_relaxed)) break;
      const PiResult res = ComputePi(digits, &stop_);
      if (res.aborted) break;
      ++done;
      total += res.seconds;
      if (res.seconds < best) best = res.seconds;
      totalDigits += digits;
      counter.store(totalDigits, std::memory_order_relaxed);
      LogLine("  %2d/%d 回次完成：%6.2f s（%.2f 万位/秒）%s", r, rounds, res.seconds,
              res.seconds > 0 ? (digits / res.seconds / 10000.0) : 0.0,
              res.ok ? "" : "  [结果校验失败]");
    }
    if (done > 0) {
      LogLine("%.1f 万位 完成：总 %.2f s，最快 %.2f s，平均 %.2f s（%d 回次）",
              digits / 10000.0, total, best, total / done, done);
    }
  };

  while (!stop_.load(std::memory_order_relaxed)) {
    const int fixed = GetPiDigits();
    if (fixed > 0) {
      const int rounds = fixed <= 32000 ? 5 : (fixed <= 65000 ? 3 : 2);
      runRounds(fixed, rounds);
      continue;
    }
    for (int i = 0; i < ladderCount && !stop_.load(std::memory_order_relaxed); ++i) {
      runRounds(ladder[i].digits, ladder[i].rounds);
    }
  }
}

void StressEngine::PiMultiWorker() {
  ready_.fetch_add(1, std::memory_order_release);
  while (!go_.load(std::memory_order_acquire)) {
    if (stop_.load(std::memory_order_relaxed)) return;
    std::this_thread::yield();
  }

  const int threads = threadCount_ > 0 ? threadCount_ : 1;
  std::atomic<long long>& counter = ops_[0];
  long long totalDigits = 0;
  struct Ladder { int digits; int rounds; };
  const Ladder ladder[] = {{16000, 5}, {32000, 5}, {65000, 3}, {130000, 1}};
  const int ladderCount = static_cast<int>(sizeof(ladder) / sizeof(ladder[0]));

  auto runRounds = [&](int digits, int rounds) {
    if (stop_.load(std::memory_order_relaxed)) return;
    LogLine("%.1f 万位 计算开始（%d 回次 × %d 线程）", digits / 10000.0, rounds, threads);
    double wallTotal = 0.0;
    int done = 0;
    for (int r = 1; r <= rounds; ++r) {
      if (stop_.load(std::memory_order_relaxed)) break;
      std::vector<double> times(static_cast<size_t>(threads), 0.0);
      std::vector<unsigned long long> hashes(static_cast<size_t>(threads), 0);
      std::vector<char> okFlags(static_cast<size_t>(threads), 0);
      const auto wallStart = std::chrono::steady_clock::now();
      std::vector<std::thread> pool;
      pool.reserve(static_cast<size_t>(threads));
      for (int t = 0; t < threads; ++t) {
        pool.emplace_back([&, t]() {
          const PiResult res = ComputePi(digits, &stop_);
          times[static_cast<size_t>(t)] = res.aborted ? 0.0 : res.seconds;
          hashes[static_cast<size_t>(t)] = res.hash;
          okFlags[static_cast<size_t>(t)] = res.ok ? 1 : 0;
        });
      }
      for (auto& th : pool) th.join();
      if (stop_.load(std::memory_order_relaxed)) break;
      const double wall = std::chrono::duration<double>(
                              std::chrono::steady_clock::now() - wallStart).count();
      wallTotal += wall;
      ++done;
      double fastest = 1e18, slowest = 0.0, sum = 0.0;
      int counted = 0;
      bool sameResult = true, allOk = true;
      for (int t = 0; t < threads; ++t) {
        const double v = times[static_cast<size_t>(t)];
        if (v <= 0.0) { allOk = false; continue; }
        fastest = std::min(fastest, v);
        slowest = std::max(slowest, v);
        sum += v;
        ++counted;
        if (hashes[static_cast<size_t>(t)] != hashes[0]) sameResult = false;
        if (okFlags[static_cast<size_t>(t)] == 0) allOk = false;
      }
      totalDigits += static_cast<long long>(digits) * counted;
      counter.store(totalDigits, std::memory_order_relaxed);
      LogLine("  %2d/%d 回次：墙钟 %6.2f s，单线程 %5.2f~%5.2f s，平均 %5.2f s%s%s", r,
              rounds, wall, counted > 0 ? fastest : 0.0, slowest,
              counted > 0 ? sum / counted : 0.0, sameResult ? "，结果一致" : "，结果不一致!",
              allOk ? "" : "，有线程失败");
    }
    if (done > 0) {
      LogLine("%.1f 万位 完成：总墙钟 %.2f s（%d 回次 × %d 线程）", digits / 10000.0,
              wallTotal, done, threads);
    }
  };

  while (!stop_.load(std::memory_order_relaxed)) {
    const int fixed = GetPiDigits();
    if (fixed > 0) {
      const int rounds = fixed <= 32000 ? 5 : (fixed <= 65000 ? 3 : 2);
      runRounds(fixed, rounds);
      continue;
    }
    for (int i = 0; i < ladderCount && !stop_.load(std::memory_order_relaxed); ++i) {
      runRounds(ladder[i].digits, ladder[i].rounds);
    }
  }
}

Snapshot StressEngine::TakeSnapshot() const {
  std::lock_guard<std::mutex> lock(mutex_);
  Snapshot s;
  s.running = running_.load(std::memory_order_relaxed);
  s.done = benchDone_.load(std::memory_order_relaxed);
  s.mode = mode_;
  s.threadCount = threadCount_;
  s.solutions = solutions_.load(std::memory_order_relaxed);
  if (threadCount_ <= 0) return s;

  const auto end = s.running ? std::chrono::steady_clock::now() : stopTime_;
  const double elapsed = std::chrono::duration<double>(end - startTime_).count();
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
  out.append(",\"done\":");
  out.append(s.done ? "true" : "false");
  out.append(",\"mode\":");
  AppendJsonEscaped(&out, ModeKey(s.mode));
  std::snprintf(buf, sizeof(buf),
                ",\"threads\":%d,\"elapsed_sec\":%.3f,\"total_ops\":%lld,"
                "\"total_ops_per_sec\":%.3f,\"gflops\":%.4f,\"gbps\":%.4f,"
                "\"solutions\":%lld,"
                "\"min_thread_ops_per_sec\":%.3f,\"max_thread_ops_per_sec\":%.3f,\"per_thread_ops_per_sec\":[",
                s.threadCount, s.elapsedSec, s.totalOps, s.totalOpsPerSec, s.gflops, s.gbps,
                s.solutions, s.minThreadOpsPerSec, s.maxThreadOpsPerSec);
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
    while (!value.empty() && (value.back() == '\n' || value.back() == '\r')) value.pop_back();
    out.append(value.empty() ? "0" : value);
  }
  out.append("]}");
  return out;
}

}  // namespace cst
