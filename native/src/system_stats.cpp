#include "system_stats.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace cst {
namespace {

constexpr int kMaxCores = 16;
constexpr int kMaxBuckets = 24;
constexpr const char* kCpuRoot = "/sys/devices/system/cpu";

struct CoreTimes {
  unsigned long long idle = 0;
  unsigned long long total = 0;
};

// 某个核（或某个 policy）的频率档累计 ticks
struct FreqSample {
  int count = 0;
  unsigned long long freq[kMaxBuckets] = {0};
  unsigned long long ticks[kMaxBuckets] = {0};
  bool valid = false;
};

CoreTimes g_prevTimes[kMaxCores];
bool g_hasPrevTimes = false;

FreqSample g_prevFreq[kMaxCores];
bool g_hasPrevFreq = false;

int g_coreCount = 0;
std::string g_freqDir[kMaxCores];  // 每核的 cpufreq 目录缓存
bool g_freqDirCached = false;

// ---------------------------------------------------------------- 基础 IO

bool ReadWholeFile(const char* path, std::string* out) {
  std::FILE* f = std::fopen(path, "rb");
  if (f == nullptr) return false;
  char buf[256];
  size_t n = 0;
  out->clear();
  while ((n = std::fread(buf, 1, sizeof(buf), f)) > 0) out->append(buf, n);
  std::fclose(f);
  return true;
}

std::string Trim(const std::string& s) {
  size_t b = 0;
  size_t e = s.size();
  while (b < e && (s[b] == ' ' || s[b] == '\t' || s[b] == '\n' || s[b] == '\r')) ++b;
  while (e > b && (s[e - 1] == ' ' || s[e - 1] == '\t' || s[e - 1] == '\n' || s[e - 1] == '\r')) --e;
  return s.substr(b, e - b);
}

bool ReadIntFile(const std::string& path, long long* value) {
  std::string text;
  if (!ReadWholeFile(path.c_str(), &text)) return false;
  text = Trim(text);
  if (text.empty()) return false;
  *value = std::atoll(text.c_str());
  return *value > 0;
}

// ---------------------------------------------------------------- 核数

int CountCpuList(const std::string& list) {
  int count = 0;
  size_t pos = 0;
  while (pos < list.size()) {
    const size_t comma = list.find(',', pos);
    const std::string token =
        list.substr(pos, comma == std::string::npos ? std::string::npos : comma - pos);
    const size_t dash = token.find('-');
    if (dash != std::string::npos) {
      const int from = std::atoi(token.substr(0, dash).c_str());
      const int to = std::atoi(token.substr(dash + 1).c_str());
      if (to >= from) count += to - from + 1;
    } else if (!token.empty()) {
      count += 1;
    }
    if (comma == std::string::npos) break;
    pos = comma + 1;
  }
  return count;
}

int DetectCoreCount() {
  std::string list;
  if (ReadWholeFile("/sys/devices/system/cpu/present", &list)) {
    const int n = CountCpuList(Trim(list));
    if (n > 0) return std::min(n, kMaxCores);
  }
  if (ReadWholeFile("/sys/devices/system/cpu/online", &list)) {
    const int n = CountCpuList(Trim(list));
    if (n > 0) return std::min(n, kMaxCores);
  }
  int n = 0;
  for (int i = 0; i < kMaxCores; ++i) {
    char path[160];
    std::snprintf(path, sizeof(path), "%s/cpu%d/topology/core_id", kCpuRoot, i);
    std::string ignored;
    if (ReadWholeFile(path, &ignored)) ++n;
  }
  return n > 0 ? n : 8;
}

// ---------------------------------------------------------------- 频率目录

std::string FreqDirForCpu(int cpu) {
  char perCpu[160];
  std::snprintf(perCpu, sizeof(perCpu), "%s/cpu%d/cpufreq", kCpuRoot, cpu);
  std::string probe = std::string(perCpu) + "/scaling_cur_freq";
  std::string ignored;
  if (ReadWholeFile(probe.c_str(), &ignored)) return perCpu;

  // 内核只暴露 policyN 时，靠 affected_cpus 找归属
  for (int policy = 0; policy < kMaxCores; ++policy) {
    char base[160];
    std::snprintf(base, sizeof(base), "%s/cpufreq/policy%d", kCpuRoot, policy);
    std::string affected;
    if (!ReadWholeFile((std::string(base) + "/affected_cpus").c_str(), &affected)) continue;
    affected = Trim(affected);
    size_t pos = 0;
    while (pos < affected.size()) {
      while (pos < affected.size() && (affected[pos] == ' ' || affected[pos] == '\t')) ++pos;
      size_t end = pos;
      while (end < affected.size() && affected[end] != ' ' && affected[end] != '\t') ++end;
      if (end > pos && std::atoi(affected.substr(pos, end - pos).c_str()) == cpu) {
        return base;
      }
      pos = end;
    }
  }
  return std::string();
}

long long ReadFreqKhz(const std::string& dir, const char* file) {
  if (dir.empty()) return 0;
  long long value = 0;
  if (!ReadIntFile(dir + "/" + file, &value)) return 0;
  return value;
}

FreqSample ReadFreqSample(const std::string& dir) {
  FreqSample out;
  if (dir.empty()) return out;
  std::string text;
  if (!ReadWholeFile((dir + "/stats/time_in_state").c_str(), &text)) return out;

  size_t pos = 0;
  while (pos < text.size() && out.count < kMaxBuckets) {
    size_t eol = text.find('\n', pos);
    if (eol == std::string::npos) eol = text.size();
    const std::string line = Trim(text.substr(pos, eol - pos));
    pos = eol + 1;
    if (line.empty()) continue;

    unsigned long long freq = 0;
    unsigned long long ticks = 0;
    if (std::sscanf(line.c_str(), "%llu %llu", &freq, &ticks) != 2) continue;
    if (freq < 1000) continue;  // 表头 / 异常行
    out.freq[out.count] = freq;
    out.ticks[out.count] = ticks;
    ++out.count;
  }
  out.valid = out.count > 0;
  return out;
}

// ---------------------------------------------------------------- /proc/stat

bool ReadCpuTimes(CoreTimes* cur, int expectedCores) {
  std::string text;
  if (!ReadWholeFile("/proc/stat", &text) || text.empty()) return false;

  int cores = 0;
  size_t pos = 0;
  while (pos < text.size()) {
    size_t eol = text.find('\n', pos);
    if (eol == std::string::npos) eol = text.size();
    const std::string line = text.substr(pos, eol - pos);
    pos = eol + 1;

    if (line.compare(0, 3, "cpu") != 0) continue;
    if (line.size() > 3 && line[3] == ' ') continue;  // 汇总行

    unsigned long long user = 0, nice = 0, system = 0, idle = 0, iowait = 0;
    unsigned long long irq = 0, softirq = 0, steal = 0;
    const int got = std::sscanf(line.c_str(), "cpu%*d %llu %llu %llu %llu %llu %llu %llu %llu",
                                &user, &nice, &system, &idle, &iowait, &irq, &softirq, &steal);
    if (got < 4) continue;
    if (cores >= kMaxCores) break;

    CoreTimes t;
    t.idle = idle + iowait;
    t.total = user + nice + system + t.idle + irq + softirq + steal;
    cur[cores++] = t;
  }
  return cores > 0 && (expectedCores <= 0 || cores == expectedCores);
}

// ---------------------------------------------------------------- 频率驻留

// 本窗口内该核"待在最高档"的比例。返回 -1 表示样本不足。
// minKhz：该核最低频，用于判断"只在最低档 = 空闲"。
double Residency(const FreqSample& cur, const FreqSample& prev, int minKhz) {
  if (!cur.valid || !prev.valid) return -1.0;

  double total = 0.0;
  double highTicks = 0.0;
  double windowMax = 0.0;

  for (int i = 0; i < cur.count; ++i) {
    unsigned long long prevTicks = 0;
    bool matched = false;
    for (int j = 0; j < prev.count; ++j) {
      if (prev.freq[j] == cur.freq[i]) {
        prevTicks = prev.ticks[j];
        matched = true;
        break;
      }
    }
    if (!matched) continue;  // 新出现的档位，跳过本窗口
    if (cur.ticks[i] <= prevTicks) continue;
    const double delta = static_cast<double>(cur.ticks[i] - prevTicks);
    total += delta;
    windowMax = std::max(windowMax, static_cast<double>(cur.freq[i]));
  }

  if (total <= 0.0) return 0.0;
  // 只在最低档附近 → 空闲
  if (windowMax <= static_cast<double>(minKhz) * 1.08) return 0.0;

  const double threshold = windowMax * 0.85;
  for (int i = 0; i < cur.count; ++i) {
    unsigned long long prevTicks = 0;
    for (int j = 0; j < prev.count; ++j) {
      if (prev.freq[j] == cur.freq[i]) {
        prevTicks = prev.ticks[j];
        break;
      }
    }
    if (cur.ticks[i] <= prevTicks) continue;
    if (static_cast<double>(cur.freq[i]) >= threshold) {
      highTicks += static_cast<double>(cur.ticks[i] - prevTicks);
    }
  }
  return std::min(100.0, std::max(0.0, 100.0 * highTicks / total));
}

// ---------------------------------------------------------------- 温度

bool IsDigitChar(char c) { return c >= '0' && c <= '9'; }

// 温度：优先取"每核热区"（如 CPU-0-0-1、cpu0、core1）的平均值；
// 没有每核热区时退到 soc/ap/tsens 类热区的平均值；都没有返回 -1。
// 取平均而不是取最大，避免某个瞬时热点把整机温度拉高。
double ReadCpuTemp() {
  double coreSum = 0.0;
  int coreCount = 0;
  double socSum = 0.0;
  int socCount = 0;
  double anySum = 0.0;
  int anyCount = 0;

  for (int zone = 0; zone < 64; ++zone) {
    char path[128];
    std::snprintf(path, sizeof(path), "/sys/class/thermal/thermal_zone%d/temp", zone);
    std::string tempText;
    if (!ReadWholeFile(path, &tempText)) continue;
    const double raw = std::atof(Trim(tempText).c_str());
    if (raw <= 0.0) continue;
    const double celsius = raw > 1000.0 ? raw / 1000.0 : raw;
    if (celsius < -20.0 || celsius > 150.0) continue;

    char typePath[128];
    std::snprintf(typePath, sizeof(typePath), "/sys/class/thermal/thermal_zone%d/type", zone);
    std::string type;
    ReadWholeFile(typePath, &type);
    type = Trim(type);
    if (type.empty()) continue;

    std::string lower = type;
    for (char& c : lower) {
      if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    }
    // 排除明显不是 CPU 的热区
    if (lower.find("gpu") != std::string::npos || lower.find("battery") != std::string::npos ||
        lower.find("charger") != std::string::npos || lower.find("usb") != std::string::npos ||
        lower.find("pa-") != std::string::npos || lower.find("display") != std::string::npos) {
      continue;
    }

    bool coreLike = lower.find("core") != std::string::npos;
    if (!coreLike) {
      // "cpu" 后面跳过 - _ 空格，若紧跟数字则认为是每核热区（cpu0 / cpu-0-0-1）
      size_t pos = lower.find("cpu");
      if (pos != std::string::npos) {
        size_t q = pos + 3;
        while (q < lower.size() && (lower[q] == '-' || lower[q] == '_' || lower[q] == ' ')) ++q;
        if (q < lower.size() && IsDigitChar(lower[q])) coreLike = true;
      }
    }

    if (coreLike) {
      coreSum += celsius;
      ++coreCount;
      anySum += celsius;
      ++anyCount;
    } else if (lower.find("soc") != std::string::npos || lower.find("tsens") != std::string::npos ||
               lower == "ap" || lower.find("ap-") != std::string::npos) {
      socSum += celsius;
      ++socCount;
      anySum += celsius;
      ++anyCount;
    }
  }

  if (coreCount > 0) return coreSum / coreCount;
  if (socCount > 0) return socSum / socCount;
  if (anyCount > 0) return anySum / anyCount;
  return -1.0;
}

}  // namespace

std::string SystemStatsJson() {
  if (!g_freqDirCached) {
    g_coreCount = DetectCoreCount();
    for (int cpu = 0; cpu < g_coreCount; ++cpu) {
      g_freqDir[cpu] = FreqDirForCpu(cpu);
    }
    g_freqDirCached = true;
  }
  const int cores = g_coreCount;

  int freqKhz[kMaxCores] = {0};
  int maxKhz[kMaxCores] = {0};
  int minKhz[kMaxCores] = {0};
  double util[kMaxCores] = {0};
  bool utilKnown[kMaxCores] = {false};
  bool anyFreq = false;

  for (int cpu = 0; cpu < cores; ++cpu) {
    const std::string& dir = g_freqDir[cpu];
    freqKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "scaling_cur_freq"));
    if (freqKhz[cpu] <= 0) {
      freqKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "cpuinfo_cur_freq"));
    }
    maxKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "cpuinfo_max_freq"));
    if (maxKhz[cpu] <= 0) maxKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "scaling_max_freq"));
    minKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "cpuinfo_min_freq"));
    if (minKhz[cpu] <= 0) minKhz[cpu] = static_cast<int>(ReadFreqKhz(dir, "scaling_min_freq"));
    if (freqKhz[cpu] > 0) anyFreq = true;
  }

  // 利用率：优先 /proc/stat（个别设备/有权限时），否则用频率驻留估算
  const char* source = "none";
  bool available = false;

  CoreTimes curTimes[kMaxCores];
  if (ReadCpuTimes(curTimes, cores) && g_hasPrevTimes) {
    double sum = 0.0;
    for (int cpu = 0; cpu < cores; ++cpu) {
      const unsigned long long dTotal = curTimes[cpu].total - g_prevTimes[cpu].total;
      const unsigned long long dIdle = curTimes[cpu].idle - g_prevTimes[cpu].idle;
      const double busy = dTotal == 0
                              ? 0.0
                              : 100.0 * static_cast<double>(dTotal - std::min(dIdle, dTotal)) /
                                    static_cast<double>(dTotal);
      util[cpu] = std::min(100.0, std::max(0.0, busy));
      utilKnown[cpu] = true;
      sum += util[cpu];
    }
    if (sum > 0.0) {
      source = "procstat";
      available = true;
    }
  }
  if (ReadCpuTimes(curTimes, cores)) {
    for (int cpu = 0; cpu < cores; ++cpu) g_prevTimes[cpu] = curTimes[cpu];
    g_hasPrevTimes = true;
  }

  if (!available) {
    bool anyResidency = false;
    for (int cpu = 0; cpu < cores; ++cpu) {
      const FreqSample cur = ReadFreqSample(g_freqDir[cpu]);
      const double value = Residency(cur, g_prevFreq[cpu], minKhz[cpu]);
      if (value >= 0.0) {
        util[cpu] = value;
        utilKnown[cpu] = true;
        anyResidency = true;
      }
      if (cur.valid) g_prevFreq[cpu] = cur;
    }
    g_hasPrevFreq = g_hasPrevFreq || anyResidency;
    if (anyResidency) {
      source = "freq_residency";
      available = true;
    } else {
      // 还没有上一次样本（首帧），用瞬时频率粗算一版，避免第一秒全是 0
      bool instant = false;
      for (int cpu = 0; cpu < cores; ++cpu) {
        const int maxF = maxKhz[cpu];
        const int minF = minKhz[cpu];
        if (freqKhz[cpu] > 0 && maxF > minF) {
          util[cpu] = std::min(100.0, std::max(0.0,
                    100.0 * (freqKhz[cpu] - minF) / static_cast<double>(maxF - minF)));
          utilKnown[cpu] = true;
          instant = true;
        }
      }
      if (instant) {
        source = "freq_instant";
        available = true;
      }
    }
  }

  double utilTotal = 0.0;
  int known = 0;
  for (int cpu = 0; cpu < cores; ++cpu) {
    if (utilKnown[cpu]) {
      utilTotal += util[cpu];
      ++known;
    }
  }
  utilTotal = known > 0 ? utilTotal / known : 0.0;

  char buf[160];
  std::string out;
  out.reserve(256 + cores * 48);
  std::snprintf(buf, sizeof(buf),
                "{\"cores\":%d,\"util_available\":%s,\"util_source\":\"%s\",\"util_total\":%.1f,"
                "\"freq_ok\":%s,\"util_per_core\":[",
                cores, available ? "true" : "false", source, utilTotal, anyFreq ? "true" : "false");
  out.append(buf);

  for (int cpu = 0; cpu < cores; ++cpu) {
    if (cpu != 0) out.push_back(',');
    std::snprintf(buf, sizeof(buf), "%.1f", util[cpu]);
    out.append(buf);
  }
  out.append("],\"freq_mhz\":[");
  for (int cpu = 0; cpu < cores; ++cpu) {
    if (cpu != 0) out.push_back(',');
    std::snprintf(buf, sizeof(buf), "%d", freqKhz[cpu] / 1000);
    out.append(buf);
  }
  out.append("],\"max_mhz\":[");
  for (int cpu = 0; cpu < cores; ++cpu) {
    if (cpu != 0) out.push_back(',');
    std::snprintf(buf, sizeof(buf), "%d", maxKhz[cpu] / 1000);
    out.append(buf);
  }
  std::snprintf(buf, sizeof(buf), "],\"temp_c\":%.1f}", ReadCpuTemp());
  out.append(buf);
  return out;
}

}  // namespace cst
