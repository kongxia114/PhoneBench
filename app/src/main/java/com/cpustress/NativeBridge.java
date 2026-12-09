package com.cpustress;

/**
 * 原生库入口：CPU 压力测试的全部计算逻辑都在 native/src 里的 C++ 代码中。
 * 新增 native 方法时，记得在 native/src/jni_bridge.cpp 里按
 * Java_com_cpustress_NativeBridge_<方法名> 的规则导出。
 */
public final class NativeBridge {

    static {
        System.loadLibrary("cpustress");
    }

    public static final int MODE_INTEGER = 0;
    public static final int MODE_FLOAT = 1;
    public static final int MODE_MEMORY = 2;
    public static final int MODE_CHESS = 3;

    private NativeBridge() {
    }

    /** 启动压力测试；threads 会被限制在 1..256，返回是否启动成功。 */
    public static native boolean startNative(int threads, int mode);

    /** 停止压力测试并等待工作线程退出。 */
    public static native void stopNative();

    public static native boolean isRunningNative();

    /** 当前统计快照（JSON，字段见 stress_engine.cpp 的 SnapshotJson）。 */
    public static native String snapshotJson();

    /** 设备 CPU 信息（JSON）。 */
    public static native String cpuInfoJson();

    /**
     * 系统实时状态（JSON）：{"cores":8,"util_total":37.5,"util_per_core":[..],
     * "freq_mhz":[..],"temp_c":46.2}。temp_c &lt; 0 表示读不到温度。
     * 首次调用没有历史数据，利用率返回 0，之后按两次采样的差分计算。
     */
    public static native String systemStatsJson();

    /**
     * 取走并清空原生层的运行日志（每行以 \n 分隔，可能为空串）。
     * 日志只存在内存里，进程结束即消失，不会在设备上留文件。
     */
    public static native String drainLog();

    public static native void clearLog();

    // ---------------------------------------------------------------- GPU（离屏 EGL）

    /** GPU 压力模式：0 = 持续压，1 = 固定帧数跑分。 */
    public static native boolean gpuStart(int mode);

    public static native void gpuStop();

    public static native boolean gpuIsRunning();

    /**
     * GPU 快照 JSON：gpu_available / gpu_running / gpu_done / gpu_frames /
     * gpu_fps / gpu_gflops / gpu_score（MPix/s）。
     */
    public static native String gpuSnapshotJson();

    /** 是否允许用 root（su）读取 /sys/class/kgsl 的 GPU 占用，设置页可关。 */
    public static native void setGpuRootEnabled(boolean enabled);

    /** 设备上是否存在 su（root 环境检测，结果在原生层缓存）。 */
    public static native boolean rootAvailable();

    /** 圆周率模式的位数：0 = 自动阶梯（1.6→13 万位），>0 = 固定位数。 */
    public static native void setPiDigits(int digits);
}
