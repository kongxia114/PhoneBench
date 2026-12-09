# CPU Stress Test — Visual Studio Android (C++) 开发环境

<img src="docs/icon.png" width="96" alt="app icon" />

面向 **CPU 性能测试** 的 Android 原生（C++）工程骨架：C++ 原生库用 Visual Studio 2026 编译，
Gradle 负责打 APK，VS 里可以直接 F5 部署到设备（若已连接）。

```
D:\开发工程\CPU stress test\
├─ CpuStressTest.sln              ← 用 VS 打开这个
├─ CpuStressTest.androidproj      ← 打包工程（Gradle 类型，F5 部署入口）
├─ native\
│  ├─ CpuStressTest.Native.vcxproj    ← C++ 原生库（libcpustress.so）
│  ├─ AndroidNdkR27.props             ← NDK r27c 适配（重要，见第 3 节）
│  ├─ src\                            ← stress_engine.h/.cpp、jni_bridge.cpp
│  ├─ bin\<平台>\<配置>\               ← 原生库输出（编译生成）
│  └─ obj\                            ← 编译中间产物
├─ app\                          ← Gradle 模块
│  ├─ build.gradle
│  └─ src\main\
│     ├─ AndroidManifest.xml
│     ├─ java\com\cpustress\      ← MainActivity / NativeBridge
│     ├─ res\                     ← 布局与字符串
│     └─ jniLibs\<abi>\libcpustress.so   ← 原生库副本（编译后自动复制）
├─ build\vs\<平台>\<配置>\CpuStressTest.apk   ← VS 打出来的 APK
├─ gradle\wrapper\ + gradlew.bat  ← Gradle 9.6.0 wrapper
├─ build.ps1                      ← 一键编译（.so + APK）
├─ deploy.ps1                     ← adb 安装 + 启动
├─ check-env.ps1                  ← 环境自检（重启后先跑一次）
└─ README.md                      ← 本文
```

---

## 1. 已安装的工具链

| 组件 | 版本 / 路径 |
| --- | --- |
| Visual Studio | Community 2026 18.12.1（`C:\Program Files\Microsoft Visual Studio\18\Community`） |
| 工作负载 | "使用 C++ 进行移动开发"（NativeMobile，界面里标注"不受支持"）+ "使用 C++ 的桌面开发" |
| Android SDK | `C:\Program Files (x86)\Android\android-sdk`（platform-tools 37.0.1、build-tools 37.0.0、platform android-36） |
| Android NDK | `C:\Program Files (x86)\Android\AndroidNDK\android-ndk-r27c`（clang 18.0.3） |
| JDK | `C:\Program Files\Android\openjdk\jdk-21.0.8`（VS 自带 OpenJDK 21） |
| Gradle | 9.6.0（wrapper 已固定，本机已有缓存） |
| Android Gradle Plugin | 9.5.3 |

> 系统 PATH 上的 `java` 是 JDK 25，Gradle 9.6 跑不起来。所以：
> `gradle.properties` 里固定了 `org.gradle.java.home`，并在注册表
> `HKCU\SOFTWARE\Microsoft\VisualStudio\SecondaryInstaller\VC@JavaHome` 里写入了 JDK 21，
> 让 VS 的打包任务也用 JDK 21（不写的话 VS 会用自带的 JDK 1.7，报 UnsupportedClassVersionError）。

---

## 2. 当前状态：已验证可以编译出 APK

| 验证项 | 结果 |
| --- | --- |
| 原生库 ARM64 / x86 / x86_64 | ✅ 都能编译出 `libcpustress.so`，导出了全部 JNI 符号 |
| Gradle 打包（debug / release） | ✅ `app-debug.apk` / `app-release.apk`（release 用 debug 签名，方便直接装） |
| VS 里生成整个解决方案 | ✅ `Debug|ARM64`、`Release|ARM64`、`Debug|x64` 均成功，APK 输出到 `build\vs\...` |
| 真机运行 | ✅ Xiaomi 24129PN74CN（骁龙 8 Elite / Android 17）：空闲 2%、8 线程压测 100%、温度 42→60℃ |

实机截图见 `docs\screenshots\`（深色汇总、深色每核格子、浅色每核格子）。

---

## 3. 关键修正：VS 的 Android 属性 vs NDK r27c（踩过的坑）

VS 2026 的 `Application Type\Android\3.0` 属性仍按 **NDK r21 时代的目录结构** 写死路径，
而 r27c 把 libc++ 头文件和运行时库都移到了 `sysroot` 下。不做修正会遇到：

| 现象 | 原因 | 修正位置 |
| --- | --- | --- |
| `<cstdio> tried including <stdio.h> but didn't find libc++'s <stdio.h>` | `-isystem` 里 C 标准库排在 libc++ 头文件前面，且 `sources\cxx-stl` 已不存在 | `AndroidNdkR27.props` 的 `<ISystem>` |
| `ld.lld: cannot open crtbegin_so.o` / `unable to find -llog -landroid` | 少了 API 级别子目录 `sysroot\usr\lib\<triple>\<api>` | `AndroidNdkR27.props` 的 `<AdditionalLibraryDirectories>` |
| `undefined symbol: fmaf` | VS 默认只链 `-llog -landroid` | vcxproj 的 `<AdditionalOptions>-lm` |
| 打包时报 MSB3030：找不到 `gdbserver`、`libc++_static.a` | recipe 里写死了 r21 的 gdbserver / STL 路径 | props 里把 `GdbServerPath`、`StlAdditionalDependencies` 置空 |
| VS 打包任务调 `assembleARM8Debug` 失败 | VS 期望工程有 arm7/arm8 等产品风味 | 在 androidproj 里覆盖 `AssembleParameter` 为 `assembleDebug/Release` |
| APK 找不到（`apk\app-debug.apk`） | VS 按 `apk\<风味>\<配置>\` 找文件 | androidproj 里指定 `GradleOutputDir` + `ApkFileName` |
| `Your project path contains non-ASCII characters` | 路径含中文（`D:\开发工程`） | `gradle.properties` 加 `android.overridePathCheck=true` |

**新增原生工程时必须 import `native\AndroidNdkR27.props`**（放在 `Microsoft.Cpp.props` 之后），
否则上面这些错误会重来。原生 API 级别设为 `android-29`（与 minSdk 一致；r27c 最高支持 35）。

另外两个容易踩的点（已在工程里处理好）：

- **OutDir 必须在 `Microsoft.Cpp.props` 之前设置**：`Link/OutputFile` 等元数据在属性表求值时
  就展开了 `$(OutDir)`，晚设置会导致 .so 被写到 obj 目录。所以 `OutDir/IntDir` 写在 vcxproj 的
  `Globals` 里，并用 `$(MSBuildProjectDirectory)` 保证是绝对路径（否则打包工程按相对路径找不到 recipe）。
- **Debug/Release 不能共用输出目录**：共用时 MSBuild 会误判"已最新"，Release 构建拿到 Debug 的 .so。

---

## 4. 日常开发流程

### 方式 C：GitHub Actions（不依赖本机 VS，出 APK 最快）

仓库：`https://github.com/kongxia114/CPU-stress-test`（private，`main` 分支）
工作流：`.github/workflows/android.yml`

每次 push 到 `main`（或在 Actions 页面手动 `Run workflow`）会自动：

1. Temurin JDK 21
2. 用 runner 自带的 Android SDK，`sdkmanager` 装 `platforms;android-36`、`build-tools;37.0.0`、`ndk;27.2.12479018`
3. **用 NDK 的 clang++ 编 `native/src/*.cpp`**，生成 `jniLibs/arm64-v8a`、`jniLibs/x86_64` 的 `libcpustress.so`
4. `./gradlew :app:assembleDebug` + `assembleRelease`
5. 把两个 APK 作为 artifact `cpustress-apk` 上传

下载：仓库 → Actions → 对应 run → 页面底部 **Artifacts → cpustress-apk**。

### 方式 D：发 Release（`.github/workflows/release.yml`）

- 打 tag 即发版：`git tag v1.6 && git push origin v1.6`
- 或在 Actions 页面手动 `Run workflow`，填 tag 名
- 会跑 release + debug 两个 APK，并用 `softprops/action-gh-release` 建 Release、附上两个 APK

签名：本机与 CI 共用 `keystore/cpustress.jks`（`cpustress` / `cpustress`），
所以 GitHub 下载的包可以直接覆盖安装；更换签名会触发
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`，需先卸载旧包。

> 原生库链接必须带 `-static-libstdc++`：CI 的 clang++ 默认链 `libc++_shared.so`，
> APK 里没带就会一启动就 `dlopen failed`。工作流里有一步 `Verify no shared libc++ dependency`
> 专门拦这个坑。

> 还要带 `-Wl,-z,max-page-size=16384`：Android 15+ 的 16KB 页设备要求 ELF LOAD 段按 16KB
> 对齐，否则系统会提示"应用不符合 16 KB 对齐要求"。本机 VS 工程的 `AdditionalOptions`
> 和两个 workflow 里都已加上。

### 图标

`tools/make_icon.py`（Pillow）生成各密度 PNG：深色底 + 微弱网格 + 青色 CPU 芯片 + 绿色上升折线；
自适应图标另写了 `res/drawable/ic_launcher_background.xml`、`ic_launcher_foreground.xml`、
`ic_launcher_monochrome.xml` 与 `res/mipmap-anydpi-v26/ic_launcher(.round).xml`。
改配色后重跑脚本即可：

```powershell
python tools/make_icon.py
```

为了让同一份代码在本机（VS/Windows）和 CI（Linux）都能编，做了两处可移植处理：

- `gradle.properties` **不再写死** `org.gradle.java.home`（本机由 `build.ps1` / VS 提供 JDK 21）
- `app/build.gradle` 的 `ndkPath` 只在 `C:/Program Files (x86)/Android/AndroidNDK/android-ndk-r27c`
  存在时才设置；CI 上交给 AGP 用 `ndkVersion` 自己找

> 本机 `git push` 需要走代理（这台机器 `github.com:443` 直连不通，`api.github.com` 通）：
> `git -c http.proxy=http://127.0.0.1:7890 -c https.proxy=http://127.0.0.1:7890 push`

### 方式 A：在 Visual Studio 里

1. 打开 `CpuStressTest.sln`。
2. 配置选 **Debug | ARM64**（真机）或 **Debug | x64**（x86_64 模拟器）。
3. `Ctrl+Shift+B`：先编译 `CpuStressTest.Native`（生成 .so 并自动复制到 jniLibs），
   再由 `CpuStressTest.Packaging` 调 Gradle 打 APK。
4. 连上设备/模拟器后 `F5` 部署启动（LaunchActivity = `com.cpustress.MainActivity`）。

首次打开时 VS 要索引 NDK 头文件，IntelliSense 可能停顿几十秒。

### 方式 B：命令行

```powershell
.\check-env.ps1                 # 环境自检（重启后先跑一次）
.\build.ps1                     # Debug：ARM64 + x64 原生库，然后打 debug APK
.\build.ps1 -Config Release     # Release
.\deploy.ps1                    # adb install + 启动
.\build.ps1 -SkipApk -Abis ARM64   # 只编原生库
```

> 脚本里固定用 JDK 21 和 VS 的 MSBuild，不依赖 PATH。

### 调试入口（方便截图 / 自动化验证）

```powershell
# 直接进每核格子视图并开始压测
adb shell am start -n com.cpustress/.MainActivity --ez grid true --ez run true
# 强制浅色主题
adb shell am start -n com.cpustress/.MainActivity --ez light true
```

三个 extra：`grid`（每核格子）、`run`（自动开始）、`light`（切浅色）。
注意 MIUI/HyperOS 上 `adb shell input tap` 可能被"USB 调试（安全设置）"限制掉，
用这几个 extra 就不依赖模拟点击。

---

## 5. 这个工程已经做了什么

首页 6 个入口：**CPU 压力 / GPU 压力 / CPU+GPU 混合压力 / CPU 跑分 / GPU 跑分 / CPU+GPU 综合跑分**。
点进去是测试页（曲线 + 参数 + 状态 + 运行日志 + 开始/暂停）。

- **GPU 压力（离屏）**：`gpu_engine.cpp` 用 EGL pbuffer + GLES3，固定 1024×1024 FBO 离屏渲染，
  全屏三角形 + 128 次迭代的 ALU 循环，每帧 `glFinish()` 后计时；不依赖窗口尺寸和 vsync。
  指标：fps、估算 GFLOPS、分数（MPix/s）。
- **GPU 曲线**：优先读 `/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage`（或 `gpubusy` 差分）画真实占用率；
  读不到时（**本机 HyperOS 一律 Permission denied**，`devfreq`/`/sys/kernel/gpu` 也没有）
  自动退化为帧率曲线，界面上会注明「GPU 利用率 不可读」。
- **跑分口径**（自定，不对外可比）：CPU 分 = Gop/s × 1000；GPU 分 = fps × 像素 / 1e6（MPix/s）；
  综合分 = 两者相加。CPU 跑分固定每线程 20 亿 op（约 1.6~2 s），GPU 跑分固定 600 帧（约 1.7 s）。
  实机参考（骁龙 8 Elite，8 线程）：CPU 分数 ≈ 10093、GPU 分数 ≈ 378、综合 ≈ 9265。
- **屏幕常亮**：`FLAG_KEEP_SCREEN_ON` + 根 View `setKeepScreenOn(true)`，压力测试期间不会自动灭屏。
- **持续性能模式**：测试进行中调用 `Window.setSustainedPerformanceMode(true)`，减少温控降频抖动。
- **游戏模式**：`GameManager.getGameMode()` 只读展示（标准/性能/省电/不支持）。Android 没有给
  第三方应用开启系统游戏模式的公开权限（`MANAGE_GAME_MODE` 是系统权限），所以只能读；
  想要系统接管，把本应用加进小米「游戏加速」/其他厂商的游戏空间即可。
- **开源许可页面**：设置 → 关于 → 开源许可，列出 Lucide（ISC，含完整文本）、NDK libc++（Apache-2.0 with LLVM Exception）、Android SDK，并说明本应用不含第三方广告/统计/网络 SDK。
- **返回手势**：Android 13+ 走 OnBackInvokedCallback（manifest 已开 enableOnBackInvokedCallback），旧版本走 onBackPressed；层级为「开源许可 → 设置 → 首页」，测试页返回会先停测试，首页需连续两次返回才退出（会 Toast 提示）。
- **设置页**（仅首页右上角齿轮，图标取自 Lucide `settings`，ISC License）：
  - 外观：**跟随系统**开关（默认开，跟随系统深/浅色）；关掉后才能手动选深色/浅色
  - 测试：屏幕常亮、持续性能模式
  - **root 读取 GPU 状态**：默认关，且启动时先做 root 环境检测——没有 su 时开关置灰点不动，
    旁边有「root 环境检测」区块显示状态并提供「检测」按钮重新探测
  - 关于：版本、当前 GPU 数据源（kgsl 直读 / root / 不可读）
- **root 读取的实现**：直读失败且开关打开、且存在 su 时，用
  `timeout 3 su -c 'cat /sys/class/kgsl/...'` 读取（timeout 防止权限弹窗卡住采样线程），
  读到了 GPU 曲线就画真实占用率（0–100%），否则退化为帧率曲线。

原生层是可扩展的压测框架，UI 只做最小闭环（选线程数/模式 → 开始 → 实时读数）。

- **整数吞吐**：移位+异或链，每次记 3 个 op（ALU 吞吐）。
- **浮点吞吐**：8 路独立 FMA 累加，每次 FMA 记 2 FLOP（FPU 峰值算力，单位 GFLOP/s）。
- **内存带宽**：每线程 4 MB 缓冲区做"读-累加-异或-回写"，按 8 字节/op 估算 GB/s。
- **圆周率 π（SuperPI 风格）**：Machin 公式 + 定点大数（base 1e9 limb 数组），分单线程/多线程两个模式：
  - **π 单线程**：和 SuperPI 一样逐回次计算，看每轮耗时是否稳定（稳定性测试，只压 1 个核）
  - **π 多线程**：N 个线程同时各算一份 π，既压满多核，又能横向比较各线程耗时并校验结果一致（哈希比对）
  两种模式都按回次输出耗时：
  单线程串行计算，和 SuperPI 一样按位数分档，每档跑若干「回次」用于稳定性验证；
  日志只输出每回次耗时与总/最快/平均时间（不输出数字本身），可选「自动阶梯 1.6 → 13 万位」或固定位数。
  实机（骁龙 8 Elite）：1.6 万位 0.26 s/回、3.2 万位 1.33 s/回、6.5 万位 8.6 s/回。
- **国际象棋（N 皇后）**：位棋盘回溯求解 13 皇后，每线程负责不同的起始列，
  一个搜索节点记 1 op。13 皇后一轮约 4.75M 节点 / 73712 个解，跑完自动重开，
  是四种模式里最接近 PC 上"国际象棋压力测试"的负载；运行中每个线程每秒左右打一行日志
  （节点数 / 速率 / 已找到解数），UI 每 500ms drain 一次显示在"运行日志"卡片里。
  日志只存在内存环形缓冲中，不落盘；退出时 `onDestroy` 会停线程、清日志缓冲、清缓存目录。
- **统计口径**：所有线程用同一起跑线（barrier），`elapsed` 从统一起点算；
  单线程速率 = 该线程 op 数 / elapsed，所以"均衡度 = min/max"能直接看出调度是否均匀。
- **快照**：`snapshotJson()` 每 500 ms 取一次，工作线程只做原子计数，不抢全局锁。
- **设备信息**：`cpuInfoJson()` 读 `/proc/cpuinfo` 与 `/sys/.../cpufreq/cpuinfo_max_freq`；
  SoC 名称在 Java 侧优先用 `Build.SOC_MANUFACTURER + Build.SOC_MODEL`（API 31+），
  因为很多高通机型 `/proc/cpuinfo` 的 Hardware 只有 `qcom`。
- **系统实时状态**：`systemStatsJson()` 按可用性逐级降级取数据 ——
  1. `/proc/stat` jiffies 差分（最准，但 **Android 8 起 SELinux 禁止普通应用读**，
     实机确认 `Permission denied`）；
  2. `cpufreq/stats/time_in_state` 各频率档 ticks 差分，算"本窗口内该核待在最高频档的比例"
     （**当前用的就是这个**：纯空闲≈0%，压测满载≈100%）；
  3. `scaling_cur_freq` 瞬时比例（首帧兜底）；
  4. 都不行则 `util_available=false`，界面显示 `--` 并提示原因。
  频率/温度分别读 `scaling_cur_freq`、`thermal_zone*/temp`；温度取"每核热区"（如 `CPU-0-0-1`、
  `cpu0`、`core1`）的**平均值**，没有每核热区时退到 `soc`/`tsens` 类热区的平均值；读不到返回 -1
  （显示 `--`）。取平均而不是取最大，避免单个瞬时热点把整机温度显示得过高。

  > 也试过 `cpuidle/state*/time`：息屏/挂起时计数会冻结（同一状态 2 秒窗口算出 23%、
  > 10 秒窗口算出 100%），不可用；`/proc/loadavg` 同样被拒。所以最后选了频率驻留这个估算口径。

  > 排查数据问题：**长按图表** 会把原生返回的原始 JSON + 所有 thermal_zone 的 `type/temp`
  > 显示在"测试状态"下方，温度口径不对时可直接对表。

### 界面（按草图重做，全部自绘，不用系统控件外观）

| 文件 | 作用 |
| --- | --- |
| `MainActivity.java` | 用代码搭整个页面：设备卡 / 图表卡 / 测试卡 / 状态卡 / 开始·暂停 |
| `ui/Theme.java` | 深色·浅色两套调色板 + 折线配色，`recreate()` 生效 |
| `ui/CpuChartView.java` | Canvas 画的图：网格、汇总单线（带淡色填充）；开"以内核数量显示"后变成每核一个格子（8 核 = 2 列 × 4 行），每格自带 4×4 网格、曲线和百分比；保留最近 60 秒 |
| `ui/ToggleSwitch.java` | 自绘开关（轨道 + 滑块 + 动画），控制"以内核数量显示" |
| `ui/ModeSelector.java` | 自绘下拉行，弹出层也是圆角卡片 |
| `ui/StepperView.java` | 自绘数值步进（线程数 `−` / `+`） |
| `ui/FlatButton.java` | 自绘圆角按钮，支持禁用/按下态 |
| `ui/Ui.java` | dp 换算、圆角背景、文本与卡片工具 |

界面文案目前写在 `MainActivity` 的代码里（没有 XML 布局），想调文案/间距直接改 Java。

窗口是 edge-to-edge（targetSdk 36 强制），状态栏/手势条的 inset 由 `ScrollView` 的
`setOnApplyWindowInsetsListener` 动态加 padding，窗口底色跟随主题，所以顶部不会压到状态栏。

后续加测试项（NEON/SVE 峰值、缓存与内存延迟、多核扩展性曲线、降频影响等）：

1. `stress_engine.h` 加 `StressMode`；
2. `stress_engine.cpp` 的 `WorkerMain` switch 里加 kernel，并在 `TakeSnapshot` 里换算指标；
3. `MainActivity` 里的 `MODE_NAMES` / `MODE_SHORT` 各加一项（顺序要和 mode 值一致）；
4. `MainActivity.formatStatus()` 加显示。

---

## 6. 新增/修改时的注意事项

**新增 ABI**：vcxproj 已支持 ARM / ARM64 / x86 / x64。编译后 .so 自动复制到
`app\src\main\jniLibs\<abi>\`；再去 `app\build.gradle` 的 `abiFilters` 里加上对应 ABI
（当前是 `arm64-v8a` 和 `x86_64`）。

**新增 JNI 方法**：Java 侧 `com.cpustress.NativeBridge` 声明 native，
C++ 侧导出名必须是 `Java_com_cpustress_NativeBridge_<方法名>`。

**签名**：release 复用 debug 签名，方便直接安装；正式发布请替换 `signingConfig`。

**SDK 路径**：`local.properties` 里的 `sdk.dir` 指向 VS 装的 SDK。换机器/重装后改这里即可。

---

## 7. 重启后的检查清单

1. `.\check-env.ps1` —— 全部 `[ OK ]`。
2. `adb devices` 能看到设备（或先启动模拟器）。
3. VS 打开 `.sln`，选 `Debug | ARM64`，`Ctrl+Shift+B` 编译一次。
4. `.\build.ps1` 打 APK，`.\deploy.ps1` 装到手机跑一轮。

若 `check-env.ps1` 报 NDK/SDK 缺失，说明 VS 安装还没跑完：打开 Visual Studio Installer →
修改 → 勾选"使用 C++ 进行移动开发"（截图里那一项），装完再重启。

---

## 8. 常见问题

**VS 打不开 .sln / 双击没反应 / 显示成文件夹视图**

- `.sln` 第一行必须是 `Microsoft Visual Studio Solution File, Format Version 12.00`，
  前面不能有空行（本工程已修正）。
- 正确入口：VS 菜单「文件 → 打开 → 项目/解决方案」→ 选 `CpuStressTest.sln`；
  不要用「打开文件夹」，那是文件夹视图，不会加载工程、也不能 F5。
- 也可以用命令行强制打开：`& "C:\Program Files\Microsoft Visual Studio\18\Community\Common7\IDE\devenv.exe" "D:\开发工程\CPU stress test\CpuStressTest.sln"`

**编译报 MSB3030：找不到 `...\native\bin\<平台>\<配置>\libcpustress.so`**

增量编译的记录和磁盘上的文件对不上（比如手工删过 bin / jniLibs）。菜单「生成 → 重新生成解决方案」
（等价于 `msbuild CpuStressTest.sln /t:Rebuild`）即可恢复。

## 9. 已知限制

- VS 2026 把"使用 C++ 进行移动开发"标为**不受支持**：工具链可用（本工程已全程验证），
  但微软不再修 bug，未来版本可能移除。要长期维护可迁移到官方 NDK + CMake
  （`externalNativeBuild`），原生 C++ 代码可以原样复用。
- 本机没有 Android 模拟器（没有 AVD，也没有 `emulator.exe`）。真机调试需开 USB 调试；
  要用模拟器得先 `sdkmanager` 装 `emulator` 和一个 system-image。
- 原生断点调试依赖 VS 的 Android 调试器。编译/打包链路已验证，
  首次实机 F5 若调试器起不来，可先用 `.\deploy.ps1` + `adb logcat` 定位。
- APK 里会打进 `jniLibs` 里当前存在的所有 ABI（构建过哪些平台就有哪些），
  想让某个配置只出自己的 ABI，就调整 `abiFilters`。

## 界面与手势

- **页面切换**：微信式整页左右推入（新页从屏幕外右侧覆盖、旧页原地不动，260ms 减速曲线，带阴影）；
  进入/返回/手势返回统一走同一套动画，系统关闭动画时直接瞬切。
- **按压反馈**：首页卡片与设置条目使用系统 RippleDrawable 水波纹（跟随触点的白色高光），
  叠加轻微的 0.98 缩放下沉。
- **返回手势**：Android 13+ 走 OnBackInvokedCallback，旧版本走 onBackPressed；
  层级为「开源许可 → 设置 → 首页」，测试页返回会先停测试；首页需连续两次返回才退出（带 Toast 提示）。
  返回事件有 450ms 去抖且动画期间忽略重复事件，避免动画被打断。
- **主题切换**：原地重建视图（不 recreate Activity）+ 220ms 淡入；「跟随系统」开关会先播完自身动画再重建。
- **root 环境检测**：点击「检测」后显示转圈动画（最短 650ms）再给出结果，检测期间按钮禁用。
