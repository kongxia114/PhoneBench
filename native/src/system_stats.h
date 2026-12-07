// 系统状态采样：CPU 利用率（总/每核）、当前频率、温度。
//
// 背景（实测于 Xiaomi 24129P74CN / Android 17）：
//   * /proc/stat  —— Android 8 起 SELinux 禁止普通应用读，Permission denied
//   * cpuidle time —— 计数在息屏/挂起时冻结，2 秒窗口能给出 23%，10 秒窗口给出 100%，不可用
//   * /proc/loadavg —— 同样被拒
// 因此利用率采用"频率驻留"估算：从 cpufreq/stats/time_in_state 取各频率档的累计 ticks，
// 算本窗口内每个核在"最高频档"上的驻留比例。
//   - 纯空闲：核只待在最低档 → 0%
//   - 压测满载：核被推到当前（可能已被降频的）最高档 → 接近 100%
// 这个指标和"是否满载"高度相关，正是压测要看的趋势；它不是内核意义上的精确占用率。
//
// 频率、温度直接读 sysfs（应用可读）。
#pragma once

#include <string>

namespace cst {

// JSON:
// {"cores":8,"util_available":true,"util_source":"freq_residency",
//  "util_total":73.4,"util_per_core":[..],"freq_mhz":[..],"max_mhz":[..],"temp_c":46.2}
// temp_c < 0 表示读不到。
std::string SystemStatsJson();

}  // namespace cst
