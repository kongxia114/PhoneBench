// 圆周率计算（SuperPI 风格）：Machin 公式 + 定点大数
//   π = 16·atan(1/5) − 4·atan(1/239)
// 用 base 1e9 的 limb 数组做定点运算，O(N²) 复杂度，几十万位以内可接受。
// 单线程计算（和 SuperPI 一致），主线程可随时通过 stop 标志中断。
#pragma once

#include <atomic>
#include <string>

namespace cst {

struct PiResult {
  bool ok = false;
  bool aborted = false;
  int digits = 0;
  double seconds = 0.0;
  std::string prefix;          // 前 20 位，用于自检
  unsigned long long hash = 0; // 全串 FNV-1a，用于跨线程比对结果一致性
};

// 计算 digits 位十进制圆周率；stop 非空时每若干项检查一次中断。
PiResult ComputePi(int digits, const std::atomic<bool>* stop);

// 位数设置：0 = 自动阶梯（1.6万/3.2万/6.5万），>0 = 固定位数。
void SetPiDigits(int digits);
int GetPiDigits();

}  // namespace cst
