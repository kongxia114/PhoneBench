<div align="center">

<img src="docs/icon.png" width="104" alt="CPU Stress Test" />

# 手机性能测试

**Android 平台的手机性能测试工具** — CPU / GPU 压力测试、跑分与稳定性验证，C++ 原生计算内核 + 全自绘界面

![version](https://img.shields.io/badge/version-3.0-3b8fd8)
![minSdk](https://img.shields.io/badge/minSdk-29-informational)
![abi](https://img.shields.io/badge/abi-arm64--v8a%20%7C%20x86__64-informational)
![platform](https://img.shields.io/badge/compile%2Ftarget-36-informational)

</div>

---

## 简介

面向稳定性验证与整机性能观察的压测工具。核心负载全部由 C++ 原生层实现（不依赖 Java 计算），
界面为纯自绘 View（不使用 AndroidX / Material），因此包体小、无第三方 UI 依赖、无网络权限。

- 6 种测试入口：CPU 压力 / GPU 压力 / CPU+GPU 混合压力 / CPU 跑分 / GPU 跑分 / 综合跑分
- CPU 内核 6 种：整数吞吐、浮点 FMA、内存带宽、N 皇后、圆周率 π（单线程）、圆周率 π（多线程）
- GPU 采用离屏渲染压测，不依赖窗口尺寸与 vsync

## 截图

| 空载（深色） | 压测中（多核网格） | 浅色主题 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/dark-running.png" width="240" /> | <img src="docs/screenshots/dark-grid-running.png" width="240" /> | <img src="docs/screenshots/light-grid-idle.png" width="240" /> |

## 下载

前往 [Releases](https://github.com/kongxia114/CPU-stress-test/releases) 下载最新 APK：

| 文件 | 说明 |
| --- | --- |
| `app-release.apk` | 正式包（未启用代码混淆；原生库静态链接 libc++） |
| `app-debug.apk` | 调试包，与正式包共用签名，可直接覆盖安装 |

最低支持 Android 10（API 29），当前构建目标 API 36；ABI 为 `arm64-v8a` 与 `x86_64`。

## 测试能力

### 压力测试

| 入口 | 负载 | 输出 |
| --- | --- | --- |
| CPU 压力测试 | 整数吞吐 / 浮点 FMA / 内存带宽 / N 皇后 / π 单线程 / π 多线程，线程数可调 | CPU 占用率曲线、频率、温度、吞吐 |
| GPU 压力测试 | 离屏 EGL pbuffer + GLES3，固定 1024×1024 FBO，128 次迭代 ALU 着色器 | fps、估算 GFLOPS、GPU 曲线 |
| 混合压力 | CPU 浮点 + GPU 同时满载 | 散热与降频表现 |

### 跑分

| 入口 | 口径 |
| --- | --- |
| CPU 跑分 | 固定工作量（每线程 20 亿次运算），分数 = 吞吐 Gop/s × 1000 |
| GPU 跑分 | 固定 600 帧离屏渲染，分数 = fps × 像素数 / 10⁶（MPix/s） |
| 综合跑分 | CPU 段与 GPU 段串联执行，分数为两者之和 |

> 分数为自定义口径，用于同机型横向对比或版本间回归，**不可**直接与其他跑分软件比较。

### 圆周率计算

- **单线程（SuperPI 语义）**：按位数档位逐回次计算，输出每回次耗时与最快/平均，用于稳定性观察
- **多线程**：N 个线程同时各算一份相同结果，除耗时外还比对全串哈希，可发现计算错误或单核掉队

## 测量口径与已知限制

| 指标 | 实现 | 限制 |
| --- | --- | --- |
| CPU 使用率 | 读取 `cpuidle` / 频率驻留时间，按「处于最高频档的比例」估算 | Android 8 起 `/proc/stat` 对普通应用关闭，无法读取真实占用；数值为估算 |
| CPU 频率 | `cpufreq` 节点 | 部分机型对应用隐藏，显示 `--` |
| CPU 温度 | 取与核心相关的 thermal zone 平均值 | 不同厂商 zone 命名不同，仅识别 `cpu-*` / `core*` 类节点 |
| GPU 利用率 | 读取 `/sys/class/kgsl/kgsl-3d0`（`gpu_busy_percentage` 或 `gpubusy` 差分） | HyperOS 等系统默认仅 root 可读；读不到时自动退化为帧率曲线 |
| GPU 温度 | 未提供 | kgsl 温度节点同样受权限限制 |

其他限制：

- **系统游戏模式**：Android 未向第三方应用开放开启权限（`MANAGE_GAME_MODE` 为系统权限），仅能只读展示当前模式；如需系统接管调度，请将本应用加入厂商游戏空间 / 游戏加速。
- **root 读取 GPU 状态**：默认关闭，启动时检测 `su`；未检测到 root 时开关置灰不可用。开启后通过 `timeout 3 su -c ...` 读取，避免授权弹窗阻塞采样线程。
- 测试期间默认保持屏幕常亮并开启持续性能模式，均可在设置中关闭。

## 构建

### 环境要求

| 组件 | 版本 |
| --- | --- |
| JDK | 21 |
| Android SDK | compileSdk / targetSdk 36 |
| Android NDK | r27c（27.2.12479018） |
| Gradle | 9.6（`gradlew` 已固定） |
| Android Gradle Plugin | 9.5.3 |
| Visual Studio（可选） | 2026，需「使用 C++ 进行移动开发」工作负载 |

### 构建步骤

1. 编译原生库（产出 `libcpustress.so` 并自动复制到 `app/src/main/jniLibs/<abi>/`）

   ```powershell
   msbuild native\CpuStressTest.Native.vcxproj /p:Configuration=Release /p:Platform=ARM64
   msbuild native\CpuStressTest.Native.vcxproj /p:Configuration=Release /p:Platform=x64
   ```

2. 打包 APK

   ```bash
   ./gradlew :app:assembleDebug        # 或 :app:assembleRelease
   ```

   - 也可直接打开 `CpuStressTest.sln`，用 Visual Studio 的 Android 打包目标一键构建 / F5 部署
   - `build.ps1` 为「原生 + APK」一键脚本，`deploy.ps1` 负责 `adb install` 并拉起应用

3. 安装

   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

> 原生库以静态方式链接 libc++（`-static-libstdc++`），并以 16 KB 页对齐
> （`-Wl,-z,max-page-size=16384`）；CI 额外启用 `-Wl,--no-undefined`，任何未定义符号都会在链接阶段报错。

## 项目结构

```text
CpuStressTest.sln                 Visual Studio 解决方案（C++ 项目 + Android 打包项目）
native/
  CpuStressTest.Native.vcxproj    原生库工程（libcpustress.so）
  AndroidNdkR27.props             NDK r27c 与 VS Android 工具链的适配
  src/
    stress_engine.{h,cpp}         CPU 压力 / 跑分内核（含棋类求解）
    pi_engine.{h,cpp}             π 计算：Machin 公式 + 定点大数
    gpu_engine.{h,cpp}            GPU 离屏压测（EGL pbuffer + FBO + 计时）
    system_stats.cpp              频率、温度、占用率采集
    jni_bridge.cpp                JNI 导出
app/
  src/main/java/com/cpustress/    界面与逻辑（自绘 UI）
  src/main/res/                   图标与矢量资源
  src/main/jniLibs/<abi>/         原生库副本（构建生成）
.github/workflows/                android.yml（CI 构建）/ release.yml（tag 发布）
docs/                             图标与截图
```

## 持续集成

| 工作流 | 触发 | 行为 |
| --- | --- | --- |
| `android` | push / pull request | 用 NDK 直接编译原生库并构建 APK，上传构建产物 |
| `release` | 推送 `v*` tag 或手动触发 | 构建两个 APK，创建 GitHub Release 并附上安装包 |

发布包使用仓库内固定 keystore 签名，保证不同版本之间可直接覆盖安装。

## 第三方组件

| 组件 | 用途 | 许可 |
| --- | --- | --- |
| [Lucide](https://lucide.dev) | 设置入口图标 | ISC |
| Android NDK libc++ | C++ 运行库（静态链接） | Apache-2.0 with LLVM Exception |
| Android SDK | 平台 API | Apache-2.0 |

应用内「设置 → 关于 → 开源许可」提供完整许可文本与说明。本应用不包含广告、统计或网络 SDK，也未申请网络权限。

## 许可

本仓库为私有项目，未附带开源许可证（All rights reserved）。
如需引用第三方许可内容，请遵循上表所列条款。
