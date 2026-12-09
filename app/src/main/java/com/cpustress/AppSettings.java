package com.cpustress;

import android.content.Context;

/** 设置项（SharedPreferences "cpustress-settings"）。 */
public final class AppSettings {

    private static final String PREFS = "cpustress-settings";

    public static boolean keepScreenOn = true;
    public static boolean sustainedPerf = true;
    public static boolean rootGpu = false;  // 默认关：检测到 root 才允许打开

    private AppSettings() {
    }

    public static void load(Context context) {
        final android.content.SharedPreferences p =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        keepScreenOn = p.getBoolean("keepScreenOn", true);
        sustainedPerf = p.getBoolean("sustainedPerf", true);
        rootGpu = p.getBoolean("rootGpu", true);
    }

    private static void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("keepScreenOn", keepScreenOn)
                .putBoolean("sustainedPerf", sustainedPerf)
                .putBoolean("rootGpu", rootGpu)
                .apply();
    }

    public static void setKeepScreenOn(Context context, boolean value) {
        keepScreenOn = value;
        save(context);
    }

    public static void setSustainedPerf(Context context, boolean value) {
        sustainedPerf = value;
        save(context);
    }

    public static void setRootGpu(Context context, boolean value) {
        rootGpu = value;
        save(context);
    }
}
