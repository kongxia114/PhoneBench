#include "pi_engine.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <vector>

namespace cst {
namespace {

constexpr unsigned kBase = 1000000000u;
constexpr int kBaseDigits = 9;

std::atomic<int> g_piDigits{0};

bool IsZero(const std::vector<unsigned>& v) {
  for (unsigned x : v) {
    if (x != 0) return false;
  }
  return true;
}

void MulSmall(std::vector<unsigned>& v, unsigned m) {
  unsigned long long carry = 0;
  for (unsigned& x : v) {
    const unsigned long long cur = static_cast<unsigned long long>(x) * m + carry;
    x = static_cast<unsigned>(cur % kBase);
    carry = cur / kBase;
  }
}

void DivSmall(std::vector<unsigned>& v, unsigned d) {
  unsigned long long rem = 0;
  for (size_t i = v.size(); i-- > 0;) {
    const unsigned long long cur = v[i] + rem * kBase;
    v[i] = static_cast<unsigned>(cur / d);
    rem = cur % d;
  }
}

void AddSigned(std::vector<unsigned>& acc, const std::vector<unsigned>& value, bool subtract) {
  if (!subtract) {
    unsigned long long carry = 0;
    for (size_t i = 0; i < acc.size(); ++i) {
      const unsigned long long cur = static_cast<unsigned long long>(acc[i]) + value[i] + carry;
      acc[i] = static_cast<unsigned>(cur % kBase);
      carry = cur / kBase;
    }
    return;
  }
  long long borrow = 0;
  for (size_t i = 0; i < acc.size(); ++i) {
    long long cur = static_cast<long long>(acc[i]) - value[i] - borrow;
    if (cur < 0) {
      cur += kBase;
      borrow = 1;
    } else {
      borrow = 0;
    }
    acc[i] = static_cast<unsigned>(cur);
  }
}

// atan(1/x) * kBase^limbs，逐项累加；term 每次除以 x²，交替加减。
bool AtanInv(unsigned x, std::vector<unsigned>& sum, const std::atomic<bool>* stop) {
  const size_t limbs = sum.size();
  std::vector<unsigned> term(limbs, 0);
  std::vector<unsigned> tmp(limbs, 0);
  term[limbs - 1] = 1;  // kBase^(limbs-1)，再除以 x 得到 1/x 的定点表示
  DivSmall(term, x);

  const unsigned x2 = x * x;
  unsigned long long k = 0;
  while (!IsZero(term)) {
    if (stop != nullptr && (k & 0x3F) == 0 && stop->load(std::memory_order_relaxed)) {
      return false;
    }
    tmp = term;
    DivSmall(tmp, static_cast<unsigned>(2 * k + 1));
    AddSigned(sum, tmp, (k & 1) != 0);
    DivSmall(term, x2);
    ++k;
  }
  return true;
}

}  // namespace

void SetPiDigits(int digits) {
  if (digits < 0) digits = 0;
  if (digits > 500000) digits = 500000;
  g_piDigits.store(digits, std::memory_order_relaxed);
}

int GetPiDigits() { return g_piDigits.load(std::memory_order_relaxed); }

PiResult ComputePi(int digits, const std::atomic<bool>* stop) {
  PiResult result;
  result.digits = digits;
  if (digits < 100) digits = 100;

  const int limbs = digits / kBaseDigits + 4;  // 多留几位防累计误差
  const auto start = std::chrono::steady_clock::now();

  std::vector<unsigned> a(static_cast<size_t>(limbs), 0);
  std::vector<unsigned> b(static_cast<size_t>(limbs), 0);
  if (!AtanInv(5, a, stop)) {
    result.aborted = true;
    return result;
  }
  if (!AtanInv(239, b, stop)) {
    result.aborted = true;
    return result;
  }

  MulSmall(a, 16);
  MulSmall(b, 4);
  AddSigned(a, b, true);  // a = 16·atan(1/5) − 4·atan(1/239)

  // 输出：整数部分 + 小数（每 limb 9 位）
  char buf[32];
  std::string out;
  out.reserve(static_cast<size_t>(digits) + 4);
  std::snprintf(buf, sizeof(buf), "%u.", a[limbs - 1]);
  out.append(buf);
  const int decimals = digits;
  int produced = 0;
  for (int i = limbs - 2; i >= 0 && produced < decimals; --i) {
    std::snprintf(buf, sizeof(buf), "%09u", a[static_cast<size_t>(i)]);
    const int take = std::min(kBaseDigits, decimals - produced);
    out.append(buf, static_cast<size_t>(take));
    produced += take;
  }

  const auto end = std::chrono::steady_clock::now();
  result.seconds = std::chrono::duration<double>(end - start).count();
  result.prefix = out.substr(0, std::min<size_t>(out.size(), 20));
  result.ok = out.size() > 2 && out.rfind("3.14", 0) == 0;

  unsigned long long hash = 1469598103934665603ULL;
  for (unsigned char ch : out) {
    hash ^= ch;
    hash *= 1099511628211ULL;
  }
  result.hash = hash;
  return result;
}

}  // namespace cst
