package com.cpustress;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.cpustress.ui.CpuChartView;
import com.cpustress.ui.FlatButton;
import com.cpustress.ui.ModeSelector;
import com.cpustress.ui.StepperView;
import com.cpustress.ui.Theme;
import com.cpustress.ui.ToggleSwitch;
import com.cpustress.ui.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * CPU 性能测试主界面：设备信息 + 任务管理器风格折线图 + 测试类型 + 状态 + 开始/暂停。
 * 界面全部由代码构建、控件全部自绘（见 com.cpustress.ui），不依赖原生控件外观。
 */
public class MainActivity extends Activity {

    private static final long TICK_MS = 500L;
    private static final String[] MODE_NAMES = {
            "整数吞吐 (ALU)", "浮点 FMA (FPU)", "内存带宽 (MEM)", "国际象棋 (N 皇后)"
    };
    private static final String[] MODE_SHORT = {"整数", "浮点", "内存带宽", "国际象棋"};

    private final Handler handler = new Handler(Looper.getMainLooper());

    private CpuChartView chart;
    private ToggleSwitch perCoreSwitch;
    private ModeSelector modeSelector;
    private StepperView threadStepper;
    private FlatButton startButton;
    private FlatButton pauseButton;

    private TextView deviceNameValue;
    private TextView androidValue;
    private TextView cpuNameValue;
    private TextView coreValue;
    private TextView utilValue;
    private TextView freqValue;
    private TextView tempValue;
    private TextView utilHint;
    private TextView statusView;
    private TextView debugView;
    private TextView logView;
    private ScrollView logScroll;
    private final StringBuilder logText = new StringBuilder();

    private int cores = 1;
    private boolean debugOn = false;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            sampleSystem();
            refreshStatus();
            appendLog(NativeBridge.drainLog());
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Theme.load(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyWindowTheme();

        cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        setContentView(buildScreen());
        fillDeviceInfo();

        startButton.setOnClickListener(v -> startStress());
        pauseButton.setOnClickListener(v -> pauseStress());
        updateButtons(false);

        // 调试用：
        //   adb shell am start -n com.cpustress/.MainActivity --ez grid true --ez run true --ei mode 3
        // --ez grid 每核格子，--ez run 自动开始，--ei mode 预设测试类型（0..3，3=国际象棋）
        final int presetMode = getIntent().getIntExtra("mode", -1);
        if (presetMode >= 0 && presetMode < MODE_NAMES.length) {
            modeSelector.setSelectedIndex(presetMode);
        }
        if (getIntent().getBooleanExtra("grid", false)) {
            perCoreSwitch.setChecked(true, false);
            applyChartMode(true);
        }
        if (getIntent().getBooleanExtra("light", false) && Theme.dark) {
            Theme.toggle(this);
            recreate();
            return;
        }
        if (getIntent().getBooleanExtra("run", false)) {
            startButton.post(this::startStress);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        if (NativeBridge.isRunningNative()) {
            updateButtons(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(ticker);
        cleanupOnExit();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 界面构建

    /**
     * targetSdk 35+ 强制 edge-to-edge，内容会画到状态栏/导航栏底下。
     * 这里把窗口底色设成主题背景，并按深/浅色切换状态栏图标的明暗。
     */
    private void applyWindowTheme() {
        final Window window = getWindow();
        final View decor = window.getDecorView();
        decor.setBackgroundColor(Theme.background);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                final int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(Theme.dark ? 0 : mask, mask);
            }
        } else {
            int flags = Theme.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
            window.setStatusBarColor(Theme.background);
            window.setNavigationBarColor(Theme.background);
        }
    }

    private View buildScreen() {
        final int pad = Ui.dp(this, 16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 20));
        root.setBackgroundColor(Theme.background);

        root.addView(buildHeader());
        root.addView(buildDeviceCard());
        root.addView(buildChartCard());
        root.addView(buildTestCard());
        root.addView(buildStatusCard());
        root.addView(buildLogCard());
        root.addView(buildActions());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.background);
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        // 避开状态栏 / 手势条（edge-to-edge 下必须自己加 inset）
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), bottom);
            return insets;
        });
        scroll.requestApplyInsets();
        return scroll;
    }

    private View buildHeader() {
        LinearLayout row = Ui.row(this);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.addView(Ui.text(this, "CPU 压力测试", 15f, Theme.textDim, false));
        titleBox.addView(Ui.text(this, "v" + appVersion() + " · 4 种压力模式", 10.5f,
                Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 2, 0, 0));
        row.addView(titleBox, Ui.lpWeight(1f));

        FlatButton themeButton = new FlatButton(this, "深色 / 浅色 切换");
        themeButton.setTextSizeCompat(12.5f);
        themeButton.setColors(Theme.track, Theme.cardStroke, Theme.text);
        themeButton.setPaddingDp(12);
        themeButton.setOnClickListener(v -> {
            Theme.toggle(this);
            recreate();
        });
        row.addView(themeButton);
        return row;
    }

    /** 应用版本号（来自 AndroidManifest / build.gradle 的 versionName）。 */
    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private View buildDeviceCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams cardLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(Ui.margins(cardLp, this, 0, 12, 0, 0));

        LinearLayout firstRow = Ui.row(this);
        deviceNameValue = Ui.text(this, "--", 15f, Theme.text, false);
        androidValue = Ui.text(this, "--", 15f, Theme.text, false);
        firstRow.addView(labeledBlock("设备名称", deviceNameValue), Ui.lpWeight(1f));
        firstRow.addView(labeledBlock("安卓版本", androidValue), Ui.lpWeight(0.7f));
        card.addView(firstRow);

        cpuNameValue = Ui.text(this, "--", 14f, Theme.text, false);
        cpuNameValue.setMaxLines(2);
        LinearLayout cpuBlock = labeledBlock("CPU 名称", cpuNameValue);
        card.addView(cpuBlock, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        coreValue = Ui.text(this, "--", 12.5f, Theme.textDim, true);
        card.addView(coreValue, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        return card;
    }

    private LinearLayout labeledBlock(String label, TextView value) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(Ui.label(this, label));
        block.addView(value, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 4, 0, 0));
        return block;
    }

    private View buildChartCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams cardLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(Ui.margins(cardLp, this, 0, 12, 0, 0));

        LinearLayout header = Ui.row(this);
        TextView label = Ui.text(this, "以内核数量显示", 13f, Theme.textDim, false);
        header.addView(label, Ui.lpWeight(1f));
        perCoreSwitch = new ToggleSwitch(this);
        perCoreSwitch.setOnCheckedChangeListener((view, checked) -> applyChartMode(checked));
        header.addView(perCoreSwitch);
        card.addView(header);

        chart = new CpuChartView(this);
        chart.setCoreCount(cores);
        chart.setOnLongClickListener(v -> {
            toggleDebug();
            return true;
        });
        card.addView(chart, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                chartHeight(false)), this, 0, 12, 0, 0));

        LinearLayout footer = Ui.row(this);
        utilValue = Ui.value(this, "--", Theme.text);
        freqValue = Ui.value(this, "--", Theme.text);
        tempValue = Ui.value(this, "--", Theme.text);
        footer.addView(statBlock("利用率", utilValue), Ui.lpWeight(1f));
        footer.addView(statBlock("速度", freqValue), Ui.lpWeight(1f));
        footer.addView(statBlock("CPU 温度", tempValue), Ui.lpWeight(1f));
        card.addView(footer, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 14, 0, 0));

        utilHint = Ui.text(this, "", 10.5f, Theme.textDim, false);
        card.addView(utilHint, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        return card;
    }

    /** 图表高度：汇总固定 178dp；每核格子按行数撑开（8 核 = 2 列 × 4 行）。 */
    private int chartHeight(boolean grid) {
        if (!grid) {
            return Ui.dp(this, 178);
        }
        final int cols = cores <= 8 ? 2 : (cores <= 12 ? 3 : 4);
        final int rows = (cores + cols - 1) / cols;
        return Ui.dp(this, rows * 82 + (rows - 1) * 6 + 2);
    }

    private void applyChartMode(boolean grid) {
        chart.setGridMode(grid);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) chart.getLayoutParams();
        lp.height = chartHeight(grid);
        chart.setLayoutParams(lp);
    }

    private LinearLayout statBlock(String label, TextView value) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(Ui.label(this, label));
        block.addView(value, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 3, 0, 0));
        return block;
    }

    private View buildTestCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams cardLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(Ui.margins(cardLp, this, 0, 12, 0, 0));

        modeSelector = new ModeSelector(this, "测试类型", MODE_NAMES);
        card.addView(modeSelector, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(Theme.divider);
        card.addView(divider, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 1)), this, 0, 6, 0, 6));

        threadStepper = new StepperView(this, "线程数", cores, 1, Math.max(cores * 2, cores));
        card.addView(threadStepper, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private View buildStatusCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams cardLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(Ui.margins(cardLp, this, 0, 12, 0, 0));

        card.addView(Ui.label(this, "测试状态"));
        statusView = Ui.text(this, "空闲：点“开始”运行压力测试。", 12.5f, Theme.text, true);
        statusView.setMinHeight(Ui.dp(this, 96));
        card.addView(statusView, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));

        // 长按图表可切换：把原生返回的原始 JSON 显示在这里，方便排查数据问题
        debugView = Ui.text(this, "", 9.5f, Theme.textDim, true);
        debugView.setTextIsSelectable(true);
        debugView.setVisibility(View.GONE);
        card.addView(debugView, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 10, 0, 0));
        return card;
    }

    private void toggleDebug() {
        debugOn = !debugOn;
        debugView.setVisibility(debugOn ? View.VISIBLE : View.GONE);
        if (debugOn) {
            refreshDebug();
        }
    }

    private void refreshDebug() {
        if (debugView == null) {
            return;
        }
        try {
            debugView.setText("stats: " + NativeBridge.systemStatsJson()
                    + "\n\ncpu: " + NativeBridge.cpuInfoJson()
                    + "\n\nthermal: " + dumpThermalZones());
        } catch (Throwable t) {
            debugView.setText("debug error: " + t);
        }
    }

    /** 列出所有 thermal_zone 的 type / temp，排查温度取错热区时用。 */
    private String dumpThermalZones() {
        final StringBuilder sb = new StringBuilder();
        for (int zone = 0; zone < 40; zone++) {
            final java.io.File dir = new java.io.File("/sys/class/thermal/thermal_zone" + zone);
            if (!dir.exists()) {
                continue;
            }
            sb.append('\n').append("z").append(zone).append(' ')
                    .append(readFile(new java.io.File(dir, "type"))).append(" = ")
                    .append(readFile(new java.io.File(dir, "temp")));
        }
        return sb.length() == 0 ? "(none)" : sb.toString();
    }

    private static String readFile(java.io.File file) {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.FileReader(file))) {
            final String line = reader.readLine();
            return line == null ? "?" : line.trim();
        } catch (Exception e) {
            return "?";
        }
    }

    /** 运行日志卡：原生层把日志写进内存缓冲，这里每 500ms drain 一次追加显示。 */
    private View buildLogCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams cardLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(Ui.margins(cardLp, this, 0, 12, 0, 0));

        card.addView(Ui.label(this, "运行日志"));
        logView = Ui.text(this, "（暂无日志）", 10.5f, Theme.textDim, true);
        logScroll = new ScrollView(this);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.addView(logView);
        card.addView(logScroll, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 118)), this, 0, 8, 0, 0));
        return card;
    }

    private void appendLog(String chunk) {
        if (chunk == null || chunk.isEmpty() || logView == null) {
            return;
        }
        logText.append(chunk);
        if (logText.length() > 12000) {
            final int cut = logText.indexOf("\n", logText.length() - 12000);
            if (cut > 0) {
                logText.delete(0, cut + 1);
            }
        }
        logView.setTextColor(Theme.text);
        logView.setText(logText);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void clearLogView() {
        logText.setLength(0);
        if (logView != null) {
            logView.setTextColor(Theme.textDim);
            logView.setText("（暂无日志）");
        }
    }

    /** 退出时清理：停线程 + 清日志缓冲 + 清缓存目录里的残留文件。 */
    private void cleanupOnExit() {
        try {
            NativeBridge.stopNative();
        } catch (Throwable ignored) {
            // 库未加载时忽略
        }
        try {
            NativeBridge.clearLog();
        } catch (Throwable ignored) {
            // 同上
        }
        deleteChildren(getCacheDir());
        deleteChildren(getExternalCacheDir());
    }

    private static void deleteChildren(java.io.File dir) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        final java.io.File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (java.io.File child : children) {
            if (child.isDirectory()) {
                deleteChildren(child);
            }
            //noinspection ResultOfMethodCallIgnored
            child.delete();
        }
    }

    private View buildActions() {        LinearLayout row = Ui.row(this);
        LinearLayout.LayoutParams rowLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        row.setLayoutParams(Ui.margins(rowLp, this, 0, 16, 0, 0));

        startButton = new FlatButton(this, "开始");
        startButton.setColors(Theme.accent, 0, Theme.background);
        startButton.setTextSizeCompat(15f);
        pauseButton = new FlatButton(this, "暂停");
        pauseButton.setColors(Theme.card, Theme.cardStroke, Theme.text);
        pauseButton.setTextSizeCompat(15f);

        row.addView(startButton, Ui.lpWeight(1f));
        row.addView(pauseButton, Ui.margins(Ui.lpWeight(1f), this, 12, 0, 0, 0));
        return row;
    }

    // ---------------------------------------------------------------- 数据

    private void fillDeviceInfo() {
        final String device = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        deviceNameValue.setText(device);
        androidValue.setText(Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);

        String hardware = Build.HARDWARE;
        String maxFreq = "--";
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "--";
        try {
            JSONObject info = new JSONObject(NativeBridge.cpuInfoJson());
            final String hw = info.optString("hardware", "").trim();
            if (!hw.isEmpty()) {
                hardware = hw;
            }
            JSONArray khz = info.optJSONArray("max_khz");
            if (khz != null && khz.length() > 0) {
                int max = 0;
                for (int i = 0; i < khz.length(); i++) {
                    max = Math.max(max, khz.optInt(i, 0));
                }
                if (max > 0) {
                    maxFreq = max >= 1000000
                            ? String.format(Locale.US, "%.2f GHz", max / 1e6)
                            : (max / 1000) + " MHz";
                }
            }
        } catch (Exception ignored) {
            // 读不到就用 Build.HARDWARE 兜底
        }

        // SoC 名称：API 31+ 有 SOC_MANUFACTURER / SOC_MODEL（如 "Qualcomm Snapdragon 8 Elite"），
        // 比 /proc/cpuinfo 的 Hardware（很多高通机只给 "qcom"）有用得多。
        String socManufacturer = "";
        String socModel = "";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            socManufacturer = safe(Build.SOC_MANUFACTURER);
            socModel = safe(Build.SOC_MODEL);
        }
        String cpuName = hardware;
        if (!socModel.isEmpty()) {
            cpuName = socName(socManufacturer, socModel);
        }

        cpuNameValue.setText(cpuName);
        coreValue.setText(String.format(Locale.US, "核心 %d · 最高 %s · %s", cores, maxFreq, abi));
    }

    /**
     * SoC 展示名：Build.SOC_MODEL 在很多机型上是内部代号（如 SM8750 / MT6991），
     * 这里给常见型号补一个市场名，查不到就原样显示。
     */
    private static String socName(String manufacturer, String model) {
        final String vendor = "qti".equalsIgnoreCase(manufacturer) || "qualcomm".equalsIgnoreCase(manufacturer)
                ? "Qualcomm" : manufacturer;
        final String code = model.toUpperCase(Locale.US);
        String marketing = null;
        if (code.startsWith("SM8750")) {
            marketing = "骁龙 8 Elite";
        } else if (code.startsWith("SM8650")) {
            marketing = "骁龙 8 Gen 3";
        } else if (code.startsWith("SM8550")) {
            marketing = "骁龙 8 Gen 2";
        } else if (code.startsWith("SM8475")) {
            marketing = "骁龙 8+ Gen 1";
        } else if (code.startsWith("SM8450")) {
            marketing = "骁龙 8 Gen 1";
        } else if (code.startsWith("SM7675")) {
            marketing = "骁龙 7+ Gen 3";
        } else if (code.startsWith("MT6991")) {
            marketing = "天玑 9400";
        } else if (code.startsWith("MT6989")) {
            marketing = "天玑 9300";
        }
        if (marketing != null) {
            return (vendor.isEmpty() ? "" : vendor + " ") + marketing + "（" + model + "）";
        }
        return (vendor.isEmpty() ? "" : vendor + " ") + model;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private void sampleSystem() {
        try {
            JSONObject stats = new JSONObject(NativeBridge.systemStatsJson());
            final boolean utilOk = stats.optBoolean("util_available", false);
            final String source = stats.optString("util_source", "none");

            if (utilOk) {
                JSONArray perCore = stats.optJSONArray("util_per_core");
                float[] values = new float[cores];
                if (perCore != null) {
                    for (int i = 0; i < cores; i++) {
                        values[i] = (float) perCore.optDouble(i, 0.0);
                    }
                }
                chart.pushSample(values);
                utilValue.setText(String.format(Locale.US, "%.0f%%",
                        stats.optDouble("util_total", 0.0)));
            } else {
                utilValue.setText("--");
            }

            JSONArray freq = stats.optJSONArray("freq_mhz");
            if (freq != null && freq.length() > 0) {
                int sum = 0;
                int count = 0;
                for (int i = 0; i < freq.length(); i++) {
                    int mhz = freq.optInt(i, 0);
                    if (mhz > 0) {
                        sum += mhz;
                        count++;
                    }
                }
                if (count > 0) {
                    int avg = sum / count;
                    freqValue.setText(avg >= 1000
                            ? String.format(Locale.US, "%.2f GHz", avg / 1000.0)
                            : avg + " MHz");
                } else {
                    freqValue.setText("--");
                }
            } else {
                freqValue.setText("--");
            }

            double temp = stats.optDouble("temp_c", -1);
            tempValue.setText(temp > 0 ? String.format(Locale.US, "%.1f ℃", temp) : "--");

            if (!utilOk) {
                utilHint.setText("系统限制：读不到 CPU 利用率（Android 8+ 封了 /proc/stat）");
            } else if ("freq_residency".equals(source)) {
                utilHint.setText("利用率按频率驻留估算（Android 8+ 已限制 /proc/stat）");
            } else if ("freq_instant".equals(source)) {
                utilHint.setText("利用率按瞬时频率估算（Android 8+ 已限制 /proc/stat）");
            } else {
                utilHint.setText("");
            }
        } catch (Exception ignored) {
            // 采样失败时保持上一帧
        }
        if (debugOn) {
            refreshDebug();
        }
    }

    private void startStress() {
        final int threads = threadStepper.getValue();
        final int mode = modeSelector.getSelectedIndex();
        try {
            if (!NativeBridge.startNative(threads, mode)) {
                Toast.makeText(this, "启动失败", Toast.LENGTH_SHORT).show();
                return;
            }
        } catch (IllegalStateException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        updateButtons(true);
        clearLogView();
        refreshStatus();
    }

    private void pauseStress() {
        NativeBridge.stopNative();
        updateButtons(false);
        refreshStatus();
    }

    private void updateButtons(boolean running) {
        startButton.setEnabled(!running);
        pauseButton.setEnabled(running);
    }

    private void refreshStatus() {
        final boolean running = NativeBridge.isRunningNative();
        final String raw = NativeBridge.snapshotJson();
        try {
            statusView.setText(formatStatus(new JSONObject(raw), running));
        } catch (Exception e) {
            statusView.setText(raw);
        }
    }

    private String formatStatus(JSONObject s, boolean running) {
        final StringBuilder sb = new StringBuilder(512);
        try {
            final String mode = s.optString("mode", "integer");
            final int jsonThreads = s.optInt("threads", 0);
            final int threads = jsonThreads > 0 ? jsonThreads : threadStepper.getValue();
            final double elapsed = s.optDouble("elapsed_sec", 0.0);
            final double ops = s.optDouble("total_ops_per_sec", 0.0);
            final double gflops = s.optDouble("gflops", 0.0);
            final double gbps = s.optDouble("gbps", 0.0);
            final double min = s.optDouble("min_thread_ops_per_sec", 0.0);
            final double max = s.optDouble("max_thread_ops_per_sec", 0.0);

            final String state = running ? "运行中" : (elapsed > 0.05 ? "已暂停" : "空闲");
            sb.append(running ? "●" : "○").append(' ')
                    .append(state)
                    .append("    ").append(modeLabel(mode))
                    .append("    线程 ").append(threads).append('\n');
            sb.append("运行时长  ").append(String.format(Locale.US, "%.1f s", elapsed)).append('\n');
            sb.append("总吞吐    ").append(opsText(ops)).append('\n');
            if ("float".equals(mode)) {
                sb.append("浮点算力  ").append(String.format(Locale.US, "%.3f GFLOP/s", gflops)).append('\n');
            } else if ("memory".equals(mode)) {
                sb.append("内存带宽  ").append(String.format(Locale.US, "%.2f GB/s", gbps)).append('\n');
            } else if ("chess".equals(mode)) {
                sb.append("解数      ").append(formatCount(s.optLong("solutions", 0))).append('\n');
            }
            sb.append("单线程    ").append(opsText(min)).append(" ~ ").append(opsText(max)).append('\n');
            sb.append("均衡度    ").append(String.format(Locale.US, "%.0f%%",
                    max > 0 ? min / max * 100.0 : 0.0)).append('\n');

            JSONArray perThread = s.optJSONArray("per_thread_ops_per_sec");
            if (perThread != null && perThread.length() > 0) {
                sb.append("各线程    ");
                for (int i = 0; i < perThread.length(); i++) {
                    if (i > 0) sb.append(" / ");
                    sb.append(String.format(Locale.US, "%.0f", perThread.optDouble(i, 0.0) / 1e6));
                }
                sb.append(" Mop/s");
            }
        } catch (Exception e) {
            sb.append("统计解析失败：").append(e.getMessage());
        }
        return sb.toString();
    }

    private static String modeLabel(String mode) {
        if ("float".equals(mode)) return MODE_SHORT[1];
        if ("memory".equals(mode)) return MODE_SHORT[2];
        if ("chess".equals(mode)) return MODE_SHORT[3];
        return MODE_SHORT[0];
    }

    /** 大数字紧凑显示：1.2G / 292.2M / 12.3K。 */
    private static String formatCount(long value) {
        if (value >= 1_000_000_000L) {
            return String.format(Locale.US, "%.2f G", value / 1e9);
        }
        if (value >= 1_000_000L) {
            return String.format(Locale.US, "%.2f M", value / 1e6);
        }
        if (value >= 1_000L) {
            return String.format(Locale.US, "%.1f K", value / 1e3);
        }
        return String.valueOf(value);
    }

    private static String opsText(double ops) {
        if (ops >= 1e9) {
            return String.format(Locale.US, "%.2f Gop/s", ops / 1e9);
        }
        if (ops >= 1e6) {
            return String.format(Locale.US, "%.1f Mop/s", ops / 1e6);
        }
        return String.format(Locale.US, "%.0f op/s", ops);
    }
}
