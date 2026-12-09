package com.cpustress;

import android.app.Activity;
import android.app.GameManager;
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
import com.cpustress.ui.GearButton;
import com.cpustress.ui.ModeSelector;
import com.cpustress.ui.StepperView;
import com.cpustress.ui.Theme;
import com.cpustress.ui.ToggleSwitch;
import com.cpustress.ui.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * 主界面：首页 6 个入口（CPU/GPU 压力、混合压力、CPU/GPU/综合跑分），
 * 点进去是测试页（曲线 + 参数 + 状态 + 日志 + 开始/暂停）。
 * 界面全部由代码构建、控件全部自绘（见 com.cpustress.ui）。
 */
public class MainActivity extends Activity {

    private static final long TICK_MS = 500L;

    // 首页 6 个入口
    private static final int TEST_CPU_STRESS = 0;
    private static final int TEST_GPU_STRESS = 1;
    private static final int TEST_MIX_STRESS = 2;
    private static final int TEST_CPU_BENCH = 3;
    private static final int TEST_GPU_BENCH = 4;
    private static final int TEST_MIX_BENCH = 5;

    private static final String[] TEST_TITLES = {
            "CPU 压力测试", "GPU 压力测试", "CPU + GPU 混合压力",
            "CPU 跑分", "GPU 跑分", "CPU + GPU 综合跑分"
    };
    private static final String[] TEST_SUBTITLES = {
            "整数 / 浮点 / 内存带宽 / 国际象棋，可调线程数",
            "离屏 1024² 着色器满载，看 fps 与估算 GFLOPS",
            "CPU 浮点 + GPU 同时满载，测整机散热与降频",
            "固定工作量，输出 CPU 分数与耗时",
            "固定 600 帧离屏渲染，输出 GPU 分数",
            "CPU + GPU 依次跑分，输出综合分"
    };

    private static final String[] MODE_NAMES = {
            "整数吞吐 (ALU)", "浮点 FMA (FPU)", "内存带宽 (MEM)", "国际象棋 (N 皇后)", "圆周率 π 单线程", "圆周率 π 多线程"
    };
    private static final String[] MODE_SHORT = {"整数", "浮点", "内存带宽", "国际象棋", "π 单线程", "π 多线程"};

    // 圆周率位数选项（0 = 自动阶梯）
    private static final String[] PI_DIGIT_NAMES = {
            "自动阶梯 1.6 → 13 万位", "1.6 万位", "3.2 万位", "6.5 万位", "13 万位", "26 万位"
    };
    private static final int[] PI_DIGITS = {0, 16000, 32000, 65000, 130000, 260000};
    private static final int PI_MODE_INDEX = 4;        // 单线程 π 在选择器里的位置
    private static final int PI_MULTI_MODE_INDEX = 5;  // 多线程 π
    private static final int PI_MODE_NATIVE = 5;       // 原生 StressMode.kModePi
    private static final int PI_MULTI_MODE_NATIVE = 6; // 原生 StressMode.kModePiMulti

    private static final int GPU_STRESS = 0;
    private static final int GPU_BENCH = 1;
    private static final int CPU_BENCH_MODE = 4;

    private final Handler handler = new Handler(Looper.getMainLooper());

    // 页面
    private View homeRoot;
    private View testRoot;
    private View settingsRoot;
    private View licensesRoot;
    private FlatButton backButton;
    private TextView testTitleView;
    private TextView settingsGpuSource;
    private ToggleSwitch rootToggle;
    private TextView rootStatusView;
    private android.widget.ProgressBar rootSpinner;
    private FlatButton rootCheckButton;
    private boolean rootDetected = false;
    private ToggleSwitch followSwitch;
    private FlatButton themeDarkBtn;
    private FlatButton themeLightBtn;
    private TextView themeNote;
    private View rootView;
    private boolean pageAnimating = false;
    private boolean rootChecking = false;

    // 测试页控件
    private CpuChartView chart;
    private ToggleSwitch perCoreSwitch;
    private ModeSelector modeSelector;
    private ModeSelector piDigitsSelector;
    private StepperView threadStepper;
    private FlatButton startButton;
    private FlatButton pauseButton;
    private TextView statusView;
    private TextView logView;
    private ScrollView logScroll;
    private final StringBuilder logText = new StringBuilder();
    private TextView debugView;
    private TextView utilValue;
    private TextView freqValue;
    private TextView tempValue;
    private TextView utilHint;
    private LinearLayout gpuCard;
    private CpuChartView gpuChart;
    private LinearLayout testCard;
    private TextView gpuFpsValue;
    private TextView gpuFlopsValue;
    private TextView gpuScoreValue;

    // 首页设备卡
    private TextView deviceNameValue;
    private TextView androidValue;
    private TextView cpuNameValue;
    private TextView coreValue;

    private int cores = 1;
    private int testType = TEST_CPU_STRESS;
    private boolean debugOn = false;
    private int mixStage = 0;          // 0 空闲 / 1 CPU 跑分 / 2 GPU 跑分
    private double cpuScore = 0;
    private double gpuScore = 0;
    private boolean finished = false;
    /** 主题切换会 recreate()，用它把用户带回设置页而不是首页。 */
    private static boolean pendingSettings = false;
    /** recreate() 后的首帧不做页面进入动画，避免切主题时"抖一下"。 */
    private static boolean skipPageAnimation = false;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            sampleSystem();
            refreshStatus();
            appendLog(NativeBridge.drainLog());
            updateBenchFlow();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Theme.load(this);
        AppSettings.load(this);
        try {
            NativeBridge.setGpuRootEnabled(AppSettings.rootGpu);
        } catch (Throwable ignored) {
            // 库未加载时忽略
        }
        // 压力测试期间不允许系统自动灭屏（设置页可关）
        applyKeepScreenOn();
        applyWindowTheme();

        cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        setContentView(buildRoot());
        fillDeviceInfo();

        // Android 13+ 用 OnBackInvokedCallback（配合 manifest 的 enableOnBackInvokedCallback）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }

        if (pendingSettings) {
            pendingSettings = false;
            showSettings();
        } else {
            showHome();
        }
        handler.post(ticker);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        updateButtons(NativeBridge.isRunningNative() || NativeBridge.gpuIsRunning());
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

    // ---------------------------------------------------------------- 窗口

    private void applyWindowTheme() {
        final Window window = getWindow();
        final View decor = window.getDecorView();
        decor.setBackgroundColor(Theme.background);
        // 窗口底也刷成主题色，recreate() 切主题时不会先闪一下旧颜色
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Theme.background));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                final int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(Theme.dark ? 0 : mask, mask);
            }
        } else {
            int flags = Theme.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            decor.setSystemUiVisibility(flags);
            window.setStatusBarColor(Theme.background);
            window.setNavigationBarColor(Theme.background);
        }
    }

    /** 测试进行中开启"持续性能模式"，让系统不要因为温控随便降频。 */
    private void setSustainedPerformance(boolean on) {
        try {
            getWindow().setSustainedPerformanceMode(on);
        } catch (Throwable ignored) {
            // 部分设备不支持，忽略
        }
    }

    // ---------------------------------------------------------------- 根布局

    private View buildRoot() {
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(Theme.background);

        homeRoot = buildHomeScreen();
        testRoot = buildTestScreen();
        settingsRoot = buildSettingsScreen();
        licensesRoot = buildLicensesScreen();

        root.addView(homeRoot, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(testRoot, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(settingsRoot, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(licensesRoot, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        // 避开状态栏 / 手势条
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(0, bars.top, 0, bars.bottom);
                return insets;
            });
        }
        root.setKeepScreenOn(true);
        return root;
    }

    // ---------------------------------------------------------------- 页面切换动画

    private static final long PAGE_ANIM_MS = 260L;

    /** 系统「动画时长」为 0 时直接瞬切（尊重开发者选项里的关闭动画）。 */
    private float animScale() {
        try {
            final float scale = android.animation.ValueAnimator.getDurationScale();
            return scale <= 0f ? 0f : scale;
        } catch (Throwable ignored) {
            return 1f;
        }
    }

    private View currentPage() {
        final View[] pages = {homeRoot, testRoot, settingsRoot, licensesRoot};
        for (View page : pages) {
            if (page != null && page.getVisibility() == View.VISIBLE) {
                return page;
            }
        }
        return null;
    }

    /**
     * 页面切换：进入时新页从右侧轻推入并淡入、旧页向左退场；返回时方向相反。
     * 手势返回也走这里，所以滑动返回能看到同样的过渡。
     */
    private void showPage(View target, boolean forward) {
        if (target == null) {
            return;
        }
        if (skipPageAnimation) {
            skipPageAnimation = false;
            pageAnimating = false;
            final View[] pages = {homeRoot, testRoot, settingsRoot, licensesRoot};
            for (View page : pages) {
                if (page != null && page != target) {
                    page.animate().cancel();
                    page.setVisibility(View.GONE);
                    page.setTranslationX(0f);
                    page.setAlpha(1f);
                }
            }
            target.setVisibility(View.VISIBLE);
            target.setTranslationX(0f);
            target.setAlpha(1f);
            return;
        }
        final View current = currentPage();
        if (current == target) {
            return;
        }
        final float scale = animScale();
        target.setVisibility(View.VISIBLE);

        if (scale <= 0f) {
            if (current != null) {
                current.animate().cancel();
                current.setVisibility(View.GONE);
                current.setTranslationX(0f);
                current.setAlpha(1f);
            }
            return;
        }

        final float width = getResources().getDisplayMetrics().widthPixels;
        final long duration = (long) (PAGE_ANIM_MS * scale);
        pageAnimating = true;

        // 首页刚出现时不做位移，避免启动瞬间"从右边滑进来"
        if (current == null) {
            pageAnimating = false;
            target.animate().cancel();
            target.setTranslationX(0f);
            target.setAlpha(1f);
            return;
        }

        // 微信式整页推入：新页从屏幕外的右侧整页滑进来，旧页原地不动（不视差、不淡入）；
        // 返回时当前页整页向右滑出、下面一页原地露出。这是最接近系统返回的观感。
        final float pageWidth = width <= 0 ? 1080f : width;
        final android.view.animation.Interpolator ease =
                new android.view.animation.DecelerateInterpolator(1.6f);

        target.animate().cancel();
        target.setAlpha(1f);
        current.animate().cancel();
        current.setAlpha(1f);
        current.setTranslationX(0f);

        if (forward) {
            target.setTranslationX(pageWidth);
            target.setElevation(Ui.dp(this, 10));
            target.animate()
                    .translationX(0f)
                    .setDuration(duration)
                    .setInterpolator(ease)
                    .withEndAction(() -> target.setElevation(0f))
                    .start();
            target.postDelayed(() -> {
                pageAnimating = false;
                current.setVisibility(View.GONE);
                current.setTranslationX(0f);
                current.setAlpha(1f);
            }, duration + 24);
        } else {
            target.setTranslationX(0f);
            target.setElevation(0f);
            current.setElevation(Ui.dp(this, 10));
            current.animate()
                    .translationX(pageWidth)
                    .setDuration(duration)
                    .setInterpolator(ease)
                    .withEndAction(() -> {
                        pageAnimating = false;
                        current.setVisibility(View.GONE);
                        current.setTranslationX(0f);
                        current.setAlpha(1f);
                        current.setElevation(0f);
                    })
                    .start();
        }
    }

    /** 按下时的缩放 + 微透明反馈，抬起/取消时带一点回弹。 */
    private void attachPressFeedback(View view) {
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.animate().scaleX(0.98f).scaleY(0.98f).alpha(1f)
                            .setDuration(90)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(220)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                            .start();
                    break;
                default:
                    break;
            }
            return false;  // 不拦截触摸，点击事件照常派发
        });
    }

    private void showHome() {
        showPage(homeRoot, false);
    }

    private void showLicenses() {
        showPage(licensesRoot, true);
    }

    private void showSettings() {
        showSettings(true);
    }

    private void showSettings(boolean forward) {
        showPage(settingsRoot, forward);
    }

    private void showTest(int type) {
        testType = type;
        if (testTitleView != null) testTitleView.setText(TEST_TITLES[type]);

        final boolean gpuType = type == TEST_GPU_STRESS || type == TEST_MIX_STRESS
                || type == TEST_GPU_BENCH || type == TEST_MIX_BENCH;
        final boolean cpuOnly = type == TEST_CPU_STRESS;
        final boolean gpuOnly = type == TEST_GPU_STRESS || type == TEST_GPU_BENCH;
        if (gpuCard != null) gpuCard.setVisibility(gpuType ? View.VISIBLE : View.GONE);
        if (testCard != null) testCard.setVisibility(gpuOnly ? View.GONE : View.VISIBLE);
        if (modeSelector != null) {
            modeSelector.setVisibility(cpuOnly ? View.VISIBLE : View.GONE);
        }
        if (threadStepper != null) {
            threadStepper.setVisibility(type == TEST_GPU_STRESS || type == TEST_GPU_BENCH
                    ? View.GONE : View.VISIBLE);
        }
        if (modeSelector != null) {
            updatePiSelectorVisibility();
        }
        showPage(testRoot, true);
        refreshStatus();
    }

    // ---------------------------------------------------------------- 首页

    private View buildHomeScreen() {
        final int pad = Ui.dp(this, 16);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 24));

        // 标题
        LinearLayout header = Ui.row(this);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.addView(Ui.text(this, "CPU / GPU 压力测试", 19f, Theme.text, false));
        titleBox.addView(Ui.text(this, "v" + appVersion() + " · 6 种测试模式", 11f,
                Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 3, 0, 0));
        header.addView(titleBox, Ui.lpWeight(1f));

        GearButton settingsButton = new GearButton(this);
        settingsButton.setOnClickListener(v -> showSettings());
        header.addView(settingsButton);
        content.addView(header);

        // 6 个入口：两列三行
        for (int row = 0; row < 3; row++) {
            LinearLayout line = Ui.row(this);
            line.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams lineLp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            for (int col = 0; col < 2; col++) {
                final int index = row * 2 + col;
                View tile = buildEntryTile(index);
                LinearLayout.LayoutParams lp = Ui.lpWeight(1f);
                lp.height = Ui.dp(this, 150);  // 固定高度，保证两列/三行严格对齐
                if (col == 1) {
                    lp.setMargins(Ui.dp(this, 12), 0, 0, 0);
                }
                line.addView(tile, lp);
            }
            content.addView(line, Ui.margins(lineLp, this, 0, 12, 0, 0));
        }

        content.addView(buildDeviceCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        scroll.setBackgroundColor(Theme.background);  // 不透明底，切换页时不会透出上一页
        return scroll;
    }

    private View buildEntryTile(int index) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        tile.setBackground(Ui.ripple(this, Theme.card, Theme.cardStroke, Ui.dp(this, 1),
                Ui.dp(this, 14), Theme.dark ? 0x26FFFFFF : 0x1A000000));
        tile.setClickable(true);
        tile.setFocusable(true);

        TextView title = Ui.text(this, TEST_TITLES[index], 14.5f, Theme.text, false);
        title.setMaxLines(2);
        TextView sub = Ui.text(this, TEST_SUBTITLES[index], 10.5f, Theme.textDim, false);
        sub.setMaxLines(2);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setLineSpacing(Ui.dp(this, 2), 1f);
        TextView arrow = Ui.text(this, "›", 18f, Theme.accent, false);
        arrow.setGravity(Gravity.END);

        tile.addView(title);
        tile.addView(sub, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 6, 0, 0));
        // 弹性空白：把箭头压到卡片底部，六个卡片视觉一致
        View spacer = new View(this);
        tile.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        tile.addView(arrow, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        attachPressFeedback(tile);
        tile.setOnClickListener(v -> {
            if (NativeBridge.isRunningNative() || NativeBridge.gpuIsRunning()) {
                Toast.makeText(this, "先停止当前测试", Toast.LENGTH_SHORT).show();
                return;
            }
            clearLogView();
            showTest(index);
        });
        return tile;
    }

    private View buildDeviceCard() {
        LinearLayout card = Ui.card(this);

        LinearLayout firstRow = Ui.row(this);
        deviceNameValue = Ui.text(this, "--", 15f, Theme.text, false);
        androidValue = Ui.text(this, "--", 15f, Theme.text, false);
        firstRow.addView(labeledBlock("设备名称", deviceNameValue), Ui.lpWeight(1f));
        firstRow.addView(labeledBlock("安卓版本", androidValue), Ui.lpWeight(0.75f));
        card.addView(firstRow);

        cpuNameValue = Ui.text(this, "--", 14f, Theme.text, false);
        cpuNameValue.setMaxLines(2);
        card.addView(labeledBlock("CPU 名称", cpuNameValue),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        coreValue = Ui.text(this, "--", 12f, Theme.textDim, true);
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

    // ---------------------------------------------------------------- 测试页

    private View buildTestScreen() {
        final int pad = Ui.dp(this, 16);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 24));

        // 顶栏：返回 + 标题 + 主题
        LinearLayout bar = Ui.row(this);
        backButton = new FlatButton(this, "‹ 返回");
        backButton.setTextSizeCompat(12.5f);
        backButton.setColors(Theme.track, Theme.cardStroke, Theme.text);
        backButton.setPaddingDp(10);
        backButton.setOnClickListener(v -> {
            stopAll();
            showHome();
        });
        bar.addView(backButton);

        testTitleView = Ui.text(this, TEST_TITLES[0], 16f, Theme.text, false);
        bar.addView(testTitleView, Ui.margins(Ui.lpWeight(1f), this, 12, 0, 8, 0));
        content.addView(bar);

        content.addView(buildChartCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(buildGpuCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(buildTestCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(buildStatusCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(buildLogCard(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(buildActions(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 16, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        scroll.setBackgroundColor(Theme.background);  // 不透明底，切换页时不会透出上一页
        scroll.setVisibility(View.GONE);
        return scroll;
    }

    // ---------------------------------------------------------------- 设置页

    private View buildSettingsScreen() {
        final int pad = Ui.dp(this, 16);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 24));

        LinearLayout bar = Ui.row(this);
        FlatButton back = new FlatButton(this, "‹ 返回");
        back.setTextSizeCompat(12.5f);
        back.setColors(Theme.track, Theme.cardStroke, Theme.text);
        back.setPaddingDp(10);
        back.setOnClickListener(v -> showHome());
        bar.addView(back);
        bar.addView(Ui.text(this, "设置", 16f, Theme.text, false),
                Ui.margins(Ui.lpWeight(1f), this, 12, 0, 0, 0));
        content.addView(bar);

        // 外观：跟随系统（默认开）+ 手动深色/浅色
        LinearLayout look = Ui.card(this);
        look.addView(Ui.label(this, "外观"));
        look.addView(switchRow("跟随系统", "浅色 / 深色跟随系统设置（默认开启）",
                Theme.followsSystem(), (view, checked) -> {
                    followSwitch = view;
                    applyThemeMode(checked ? Theme.MODE_SYSTEM
                            : (Theme.dark ? Theme.MODE_DARK : Theme.MODE_LIGHT));
                }), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        final boolean manual = !Theme.followsSystem();
        LinearLayout themeRow = Ui.row(this);
        themeRow.addView(Ui.text(this, "主题", 14f, manual ? Theme.text : Theme.textDim, false),
                Ui.lpWeight(1f));

        FlatButton dark = new FlatButton(this, "深色");
        themeDarkBtn = dark;
        dark.setTextSizeCompat(13f);
        dark.setColors(Theme.dark && manual ? Theme.accent : Theme.track,
                Theme.dark && manual ? 0 : Theme.cardStroke,
                Theme.dark && manual ? Theme.background : Theme.text);
        dark.setEnabled(manual);
        dark.setOnClickListener(v -> applyThemeMode(Theme.MODE_DARK));
        FlatButton light = new FlatButton(this, "浅色");
        themeLightBtn = light;
        light.setTextSizeCompat(13f);
        light.setColors(!Theme.dark && manual ? Theme.accent : Theme.track,
                !Theme.dark && manual ? 0 : Theme.cardStroke,
                !Theme.dark && manual ? Theme.background : Theme.text);
        light.setEnabled(manual);
        light.setOnClickListener(v -> applyThemeMode(Theme.MODE_LIGHT));
        themeRow.addView(dark, Ui.margins(Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 0, 8, 0));
        themeRow.addView(light);
        look.addView(themeRow, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 14, 0, 0));
        themeNote = Ui.text(this, manual ? "" : "跟随系统时，手动切换不可用",
                10.5f, Theme.textDim, false);
        look.addView(themeNote, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        content.addView(look, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        // 测试相关开关
        LinearLayout test = Ui.card(this);
        test.addView(Ui.label(this, "测试"));
        test.addView(switchRow("屏幕常亮", "测试期间禁止系统自动灭屏",
                AppSettings.keepScreenOn, (view, checked) -> {
                    AppSettings.setKeepScreenOn(this, checked);
                    applyKeepScreenOn();
                }), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        test.addView(switchRow("持续性能模式", "让系统尽量不因温控降频",
                AppSettings.sustainedPerf, (view, checked) ->
                        AppSettings.setSustainedPerf(this, checked)),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 14, 0, 0));
        test.addView(buildRootRow(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 14, 0, 0));
        test.addView(buildRootDetectBlock(), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        content.addView(test, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        // 关于
        LinearLayout about = Ui.card(this);
        about.addView(Ui.label(this, "关于"));
        about.addView(Ui.text(this, "版本 v" + appVersion(), 13f, Theme.text, false),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        settingsGpuSource = Ui.text(this, "GPU 数据源：检测中…", 11.5f, Theme.textDim, true);
        about.addView(settingsGpuSource, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        about.addView(Ui.text(this,
                "/sys/class/kgsl/kgsl-3d0 默认只对 root 开放，没 root 时本应用读不到，"
                        + "会自动退化为帧率曲线。\n把应用加入厂商「游戏加速」可让系统接管调度。",
                11f, Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 10, 0, 0));
        // 从首页底部移过来的说明（简化版）
        about.addView(Ui.text(this,
                "GPU 测试为离屏渲染（EGL pbuffer + GLES3，1024×1024 FBO），不依赖窗口尺寸与 vsync；"
                        + "压测期间保持屏幕常亮并开启持续性能模式。",
                11f, Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 10, 0, 0));
        about.addView(linkRow("开源许可", this::showLicenses),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 14, 0, 0));
        content.addView(about, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        scroll.setBackgroundColor(Theme.background);  // 不透明底，切换页时不会透出上一页
        scroll.setVisibility(View.GONE);
        detectRootAsync();
        return scroll;
    }

    /** root 读取开关：未检测到 root 时禁用（点不动），默认关。 */
    private View buildRootRow() {
        LinearLayout row = Ui.row(this);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, "root 读取 GPU 状态", 14f, Theme.text, false));
        TextView sub = Ui.text(this,
                "有 su 时用 root 读 /sys/class/kgsl 的 GPU 占用；无 root 自动改用帧率曲线",
                10.5f, Theme.textDim, false);
        sub.setLineSpacing(Ui.dp(this, 2), 1f);
        texts.addView(sub, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 3, 0, 0));
        row.addView(texts, Ui.lpWeight(1f));

        rootToggle = new ToggleSwitch(this);
        rootToggle.setChecked(AppSettings.rootGpu && rootDetected, false);
        rootToggle.setEnabled(rootDetected);
        rootToggle.setOnCheckedChangeListener((view, checked) -> {
            if (!rootDetected) {
                view.setChecked(false, false);
                return;
            }
            AppSettings.setRootGpu(this, checked);
            try {
                NativeBridge.setGpuRootEnabled(checked);
            } catch (Throwable ignored) {
                // 库未加载时忽略
            }
        });
        row.addView(rootToggle, Ui.margins(Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 12, 0, 0, 0));
        return row;
    }

    /** root 环境检测块：状态文字 + 「检测」按钮。 */
    private View buildRootDetectBlock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        box.setBackground(Ui.rounded(Theme.panel, Theme.cardStroke, Ui.dp(this, 1),
                Ui.dp(this, 10)));

        rootSpinner = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleSmall);
        rootSpinner.setIndeterminate(true);
        try {
            rootSpinner.getIndeterminateDrawable().setTint(Theme.accent);
        } catch (Throwable ignored) {
            // 个别 ROM 不支持 tint，保持默认颜色
        }
        rootSpinner.setVisibility(View.GONE);
        final LinearLayout.LayoutParams spinnerLp = Ui.lp(Ui.dp(this, 18), Ui.dp(this, 18));
        spinnerLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        box.addView(rootSpinner, spinnerLp);

        rootStatusView = Ui.text(this, "root 环境检测：检测中…", 11.5f, Theme.textDim, true);
        box.addView(rootStatusView, Ui.lpWeight(1f));

        rootCheckButton = new FlatButton(this, "检测");
        rootCheckButton.setTextSizeCompat(12f);
        rootCheckButton.setColors(Theme.track, Theme.cardStroke, Theme.text);
        rootCheckButton.setPaddingDp(12);
        rootCheckButton.setOnClickListener(v -> detectRootAsync());
        box.addView(rootCheckButton, Ui.margins(Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 10, 0, 0, 0));
        return box;
    }

    /** 后台跑一次 su 检测，回来后更新开关可用性与状态文字。 */
    private void detectRootAsync() {
        if (rootChecking) {
            return;
        }
        rootChecking = true;
        final long startedAt = android.os.SystemClock.elapsedRealtime();
        if (rootStatusView != null) {
            rootStatusView.setTextColor(Theme.textDim);
            rootStatusView.setText("root 环境检测：检测中…");
        }
        if (rootCheckButton != null) {
            rootCheckButton.setEnabled(false);
        }
        if (rootSpinner != null) {
            rootSpinner.setVisibility(View.VISIBLE);
        }
        new Thread(() -> {
            boolean available = false;
            try {
                available = NativeBridge.rootAvailable();
            } catch (Throwable ignored) {
                // 库未加载
            }
            final boolean result = available;
            // 探测通常几十毫秒结束，强制让转圈至少显示 650ms，否则用户看不到任何反馈
            final long elapsed = android.os.SystemClock.elapsedRealtime() - startedAt;
            final long remain = Math.max(0L, 650L - elapsed);
            handler.postDelayed(() -> {
                rootChecking = false;
                rootDetected = result;
                if (rootStatusView != null) {
                    rootStatusView.setTextColor(result ? Theme.good : Theme.textDim);
                    rootStatusView.setText(result
                            ? "root 环境检测：已检测到 su，可开启 root 读取"
                            : "root 环境检测：未检测到 su，该功能不可用");
                }
                if (rootSpinner != null) {
                    rootSpinner.setVisibility(View.GONE);
                }
                if (rootCheckButton != null) {
                    rootCheckButton.setEnabled(true);
                }
                if (rootToggle != null) {
                    rootToggle.setEnabled(result);
                    if (!result) {
                        rootToggle.setChecked(false, false);
                        AppSettings.setRootGpu(this, false);
                        try {
                            NativeBridge.setGpuRootEnabled(false);
                        } catch (Throwable ignored) {
                            // 库未加载
                        }
                    }
                }
            }, remain);
        }).start();
    }

    /**
     * 切主题时原地重建视图，而不是 recreate() 整个 Activity —— 后者会闪一下、看起来像"抖"。
     * 重建后回到原来的页面（测试页会恢复当前测试类型），正在跑的测试不受影响。
     */
    /**
     * 主题变更统一入口：颜色真的变了才重建视图，并让新界面淡入（避免硬切）；
     * 只是切换「跟随系统」但当前配色没变时，只更新控件状态，不动视图。
     */
    private final Runnable themeRebuildTask = this::rebuildUiForTheme;

    private void applyThemeMode(int mode) {
        final boolean wasDark = Theme.dark;
        Theme.setMode(this, mode);
        if (Theme.dark == wasDark) {
            updateThemeControls();
            return;
        }
        // 先把开关自身的 140ms 滑块动画放完，再重建，避免"开关动画消失"
        handler.removeCallbacks(themeRebuildTask);
        handler.postDelayed(themeRebuildTask, 160);
    }

    private void updateThemeControls() {
        final boolean manual = !Theme.followsSystem();
        if (followSwitch != null) {
            followSwitch.setChecked(!manual, false);
        }
        if (themeDarkBtn != null) {
            themeDarkBtn.setEnabled(manual);
            themeDarkBtn.setColors(Theme.dark && manual ? Theme.accent : Theme.track,
                    Theme.dark && manual ? 0 : Theme.cardStroke,
                    Theme.dark && manual ? Theme.background : Theme.text);
        }
        if (themeLightBtn != null) {
            themeLightBtn.setEnabled(manual);
            themeLightBtn.setColors(!Theme.dark && manual ? Theme.accent : Theme.track,
                    !Theme.dark && manual ? 0 : Theme.cardStroke,
                    !Theme.dark && manual ? Theme.background : Theme.text);
        }
        if (themeNote != null) {
            themeNote.setText(manual ? "" : "跟随系统时，手动切换不可用");
        }
    }

    private void rebuildUiForTheme() {
        final boolean onLicenses = isVisible(licensesRoot);
        final boolean onSettings = isVisible(settingsRoot);
        final boolean onTest = isVisible(testRoot);
        final int type = testType;
        skipPageAnimation = true;
        setContentView(buildRoot());
        fillDeviceInfo();
        if (onLicenses) {
            showLicenses();
        } else if (onSettings) {
            showSettings(false);
        } else if (onTest) {
            showTest(type);
        } else {
            showHome();
        }
        refreshStatus();
        // 主题颜色变了：整体淡入，替代硬切
        if (rootView != null) {
            rootView.setAlpha(0.55f);
            rootView.animate().cancel();
            rootView.animate().alpha(1f).setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    /** 关于卡片里的可点击条目（右对齐 ›）。 */
    private View linkRow(String title, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setClickable(true);
        row.setFocusable(true);
        row.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        row.setBackground(Ui.ripple(this, 0x00000000, 0, 0, Ui.dp(this, 10),
                Theme.dark ? 0x26FFFFFF : 0x1A000000));
        row.addView(Ui.text(this, title, 14f, Theme.text, false), Ui.lpWeight(1f));
        row.addView(Ui.text(this, "›", 18f, Theme.accent, false));
        attachPressFeedback(row);
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    // ---------------------------------------------------------------- 开源许可

    private View buildLicensesScreen() {
        final int pad = Ui.dp(this, 16);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 24));

        LinearLayout bar = Ui.row(this);
        FlatButton back = new FlatButton(this, "‹ 返回");
        back.setTextSizeCompat(12.5f);
        back.setColors(Theme.track, Theme.cardStroke, Theme.text);
        back.setPaddingDp(10);
        back.setOnClickListener(v -> showSettings(false));
        bar.addView(back);
        bar.addView(Ui.text(this, "开源许可", 16f, Theme.text, false),
                Ui.margins(Ui.lpWeight(1f), this, 12, 0, 0, 0));
        content.addView(bar);

        // Lucide
        LinearLayout lucide = Ui.card(this);
        lucide.addView(Ui.label(this, "图标"));
        lucide.addView(Ui.text(this, "Lucide Icons", 14f, Theme.text, false),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        lucide.addView(Ui.text(this,
                "ISC License · 设置页齿轮图标（settings）\nhttps://lucide.dev",
                11.5f, Theme.textDim, true), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 4, 0, 0));
        lucide.addView(Ui.text(this,
                "Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of "
                        + "Feather (MIT). All other copyright (c) for Lucide are held by Lucide "
                        + "Contributors 2022-2024.\n\n"
                        + "Permission to use, copy, modify, and/or distribute this software for any "
                        + "purpose with or without fee is hereby granted, provided that the above "
                        + "copyright notice and this permission notice appear in all copies.\n\n"
                        + "THE SOFTWARE IS PROVIDED \"AS IS\" AND THE AUTHOR DISCLAIMS ALL WARRANTIES "
                        + "WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF "
                        + "MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR "
                        + "ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES "
                        + "WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN "
                        + "ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF "
                        + "OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.",
                10.5f, Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 10, 0, 0));
        content.addView(lucide, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        // 运行时 / 平台
        LinearLayout runtime = Ui.card(this);
        runtime.addView(Ui.label(this, "运行时与平台"));
        runtime.addView(Ui.text(this, "Android NDK · libc++", 13.5f, Theme.text, false),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        runtime.addView(Ui.text(this,
                "Apache License 2.0 with LLVM Exception（静态链接进 libcpustress.so）",
                11.5f, Theme.textDim, true), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 4, 0, 0));
        runtime.addView(Ui.text(this, "Android SDK / 平台 API", 13.5f, Theme.text, false),
                Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));
        runtime.addView(Ui.text(this,
                "Android Open Source Project（Apache License 2.0）",
                11.5f, Theme.textDim, true), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 4, 0, 0));
        content.addView(runtime, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        // 说明
        LinearLayout notes = Ui.card(this);
        notes.addView(Ui.label(this, "说明"));
        notes.addView(Ui.text(this,
                "本应用不包含第三方广告、统计或网络 SDK，也未申请网络权限。\n"
                        + "圆周率计算为自行实现的 Machin 公式 + 定点大数（base 1e9），"
                        + "未使用 GMP / MPFR 等大数库。\n"
                        + "GPU 压测通过 EGL pbuffer + GLES3 离屏渲染，未使用第三方图形库。",
                11.5f, Theme.textDim, false), Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        content.addView(notes, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        scroll.setBackgroundColor(Theme.background);  // 不透明底，切换页时不会透出上一页
        scroll.setVisibility(View.GONE);
        return scroll;
    }

    // ---------------------------------------------------------------- 返回手势

    private long lastBackAt = 0;
    private long lastBackHandledAt = 0;
    private static final long BACK_EXIT_WINDOW_MS = 2000L;
    private static final long BACK_DEBOUNCE_MS = 450L;

    private static boolean isVisible(View view) {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    /** 统一返回：许可 → 设置 → 首页；测试页返回时顺带停测试；首页需滑两下才退出。 */
    private void handleBack() {
        // Android 13+ 的 OnBackInvokedCallback 与老 onBackPressed 可能同帧各触发一次，
        // 不去抖会出现"返回动画走到一半就跳走"。
        final long nowMs = android.os.SystemClock.elapsedRealtime();
        if (nowMs - lastBackHandledAt < BACK_DEBOUNCE_MS) {
            return;
        }
        if (pageAnimating) {
            return;  // 上一次切页动画还没走完，别再触发，否则会"滑一半就跳走"
        }
        lastBackHandledAt = nowMs;
        if (isVisible(licensesRoot)) {
            showSettings(false);
            return;
        }
        if (isVisible(settingsRoot)) {
            showHome();
            return;
        }
        if (isVisible(testRoot)) {
            stopAll();
            showHome();
            return;
        }
        final long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBackAt <= BACK_EXIT_WINDOW_MS) {
            finish();
            return;
        }
        lastBackAt = now;
        Toast.makeText(this, "再滑一次返回退出", Toast.LENGTH_SHORT).show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBack();
    }

    private View switchRow(String title, String subtitle, boolean checked,
                           ToggleSwitch.OnCheckedChangeListener listener) {
        LinearLayout row = Ui.row(this);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, title, 14f, Theme.text, false));
        TextView sub = Ui.text(this, subtitle, 10.5f, Theme.textDim, false);
        sub.setLineSpacing(Ui.dp(this, 2), 1f);
        texts.addView(sub, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 3, 0, 0));
        row.addView(texts, Ui.lpWeight(1f));

        ToggleSwitch toggle = new ToggleSwitch(this);
        toggle.setChecked(checked, false);
        toggle.setOnCheckedChangeListener(listener);
        row.addView(toggle, Ui.margins(Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 12, 0, 0, 0));
        return row;
    }

    private void applyKeepScreenOn() {
        if (AppSettings.keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private View buildChartCard() {
        LinearLayout card = Ui.card(this);

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "CPU 使用率", 13f, Theme.textDim, false), Ui.lpWeight(1f));
        header.addView(Ui.text(this, "以内核数量显示", 12f, Theme.textDim, false));
        perCoreSwitch = new ToggleSwitch(this);
        perCoreSwitch.setOnCheckedChangeListener((view, checked) -> applyChartMode(checked));
        header.addView(perCoreSwitch, Ui.margins(Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 10, 0, 0, 0));
        card.addView(header);

        chart = new CpuChartView(this);
        chart.setCoreCount(cores);
        chart.setOnLongClickListener(v -> {
            toggleDebug();
            return true;
        });
        card.addView(chart, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                chartHeight(false)), this, 0, 10, 0, 0));

        LinearLayout footer = Ui.row(this);
        utilValue = Ui.value(this, "--", Theme.text);
        freqValue = Ui.value(this, "--", Theme.text);
        tempValue = Ui.value(this, "--", Theme.text);
        footer.addView(statBlock("利用率", utilValue), Ui.lpWeight(1f));
        footer.addView(statBlock("速度", freqValue), Ui.lpWeight(1f));
        footer.addView(statBlock("CPU 温度", tempValue), Ui.lpWeight(1f));
        card.addView(footer, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        utilHint = Ui.text(this, "", 10.5f, Theme.textDim, false);
        card.addView(utilHint, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));
        return card;
    }

    private View buildGpuCard() {
        gpuCard = Ui.card(this);
        gpuCard.addView(Ui.text(this, "GPU（离屏 1024×1024）", 13f, Theme.textDim, false));

        LinearLayout row = Ui.row(this);
        gpuFpsValue = Ui.value(this, "--", Theme.text);
        gpuFlopsValue = Ui.value(this, "--", Theme.text);
        gpuScoreValue = Ui.value(this, "--", Theme.accent);
        row.addView(statBlock("FPS", gpuFpsValue), Ui.lpWeight(1f));
        row.addView(statBlock("估算 GFLOPS", gpuFlopsValue), Ui.lpWeight(1.2f));
        row.addView(statBlock("分数", gpuScoreValue), Ui.lpWeight(1f));
        gpuCard.addView(row, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 12, 0, 0));

        // GPU 曲线：能读 kgsl 就画使用率，读不到（HyperOS 常见）就画帧率
        gpuChart = new CpuChartView(this);
        gpuChart.setScale(600f, " fps");
        gpuChart.setLabel("GPU 帧率");
        gpuCard.addView(gpuChart, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 130)), this, 0, 12, 0, 0));
        gpuCard.setVisibility(View.GONE);
        return gpuCard;
    }

    private void updatePiSelectorVisibility() {
        if (piDigitsSelector == null || modeSelector == null) {
            return;
        }
        final int idx = modeSelector.getSelectedIndex();
        final boolean pi = idx == PI_MODE_INDEX || idx == PI_MULTI_MODE_INDEX;
        piDigitsSelector.setVisibility(pi ? View.VISIBLE : View.GONE);
        // 单线程 π 固定 1 线程，隐藏；多线程 π 和其它模式显示线程数
        if (threadStepper != null) {
            threadStepper.setVisibility(idx == PI_MODE_INDEX ? View.GONE : View.VISIBLE);
        }
    }

    private View buildTestCard() {
        testCard = Ui.card(this);

        modeSelector = new ModeSelector(this, "CPU 测试类型", MODE_NAMES);
        modeSelector.setOnModeChangedListener(index -> updatePiSelectorVisibility());
        testCard.addView(modeSelector, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // 只在"圆周率 π 计算"模式下出现的位数选择
        piDigitsSelector = new ModeSelector(this, "圆周率位数", PI_DIGIT_NAMES);
        piDigitsSelector.setVisibility(View.GONE);
        testCard.addView(piDigitsSelector, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(Theme.divider);
        testCard.addView(divider, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 1)), this, 0, 6, 0, 6));

        threadStepper = new StepperView(this, "线程数", cores, 1, Math.max(cores * 2, cores));
        testCard.addView(threadStepper, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return testCard;
    }

    private View buildStatusCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.label(this, "测试状态"));
        statusView = Ui.text(this, "就绪：点“开始”运行。", 12f, Theme.text, true);
        statusView.setMinHeight(Ui.dp(this, 96));
        card.addView(statusView, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 8, 0, 0));

        debugView = Ui.text(this, "", 9f, Theme.textDim, true);
        debugView.setTextIsSelectable(true);
        debugView.setVisibility(View.GONE);
        card.addView(debugView, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 10, 0, 0));
        return card;
    }

    private View buildLogCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.label(this, "运行日志"));
        logView = Ui.text(this, "（暂无日志）", 10f, Theme.textDim, true);
        logScroll = new ScrollView(this);
        logScroll.addView(logView);
        card.addView(logScroll, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 118)), this, 0, 8, 0, 0));
        return card;
    }

    private View buildActions() {
        LinearLayout row = Ui.row(this);
        startButton = new FlatButton(this, "开始");
        startButton.setColors(Theme.accent, 0, Theme.background);
        startButton.setTextSizeCompat(15f);
        pauseButton = new FlatButton(this, "暂停");
        pauseButton.setColors(Theme.card, Theme.cardStroke, Theme.text);
        pauseButton.setTextSizeCompat(15f);
        startButton.setOnClickListener(v -> startTest());
        pauseButton.setOnClickListener(v -> stopTest());
        row.addView(startButton, Ui.lpWeight(1f));
        row.addView(pauseButton, Ui.margins(Ui.lpWeight(1f), this, 12, 0, 0, 0));
        return row;
    }

    private LinearLayout statBlock(String label, TextView value) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(Ui.label(this, label));
        block.addView(value, Ui.margins(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT), this, 0, 3, 0, 0));
        return block;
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

    // ---------------------------------------------------------------- 启动/停止

    private void startTest() {
        clearLogView();
        NativeBridge.clearLog();
        finished = false;
        cpuScore = 0;
        gpuScore = 0;
        mixStage = 0;
        final int threads = threadStepper != null ? threadStepper.getValue() : cores;
        final int cpuMode = modeSelector != null ? modeSelector.getSelectedIndex() : 0;
        try {
            switch (testType) {
                case TEST_CPU_STRESS: {
                    if (cpuMode == PI_MODE_INDEX || cpuMode == PI_MULTI_MODE_INDEX) {
                        final int idx = piDigitsSelector != null
                                ? piDigitsSelector.getSelectedIndex() : 0;
                        final int digits = PI_DIGITS[Math.max(0, Math.min(PI_DIGITS.length - 1, idx))];
                        NativeBridge.setPiDigits(digits);
                        if (cpuMode == PI_MODE_INDEX) {
                            NativeBridge.startNative(1, PI_MODE_NATIVE);
                        } else {
                            NativeBridge.startNative(threads, PI_MULTI_MODE_NATIVE);
                        }
                    } else {
                        NativeBridge.startNative(threads, cpuMode);
                    }
                    break;
                }
                case TEST_GPU_STRESS:
                    NativeBridge.gpuStart(GPU_STRESS);
                    break;
                case TEST_MIX_STRESS:
                    NativeBridge.startNative(threads, NativeBridge.MODE_FLOAT);
                    NativeBridge.gpuStart(GPU_STRESS);
                    break;
                case TEST_CPU_BENCH:
                    NativeBridge.startNative(threads, CPU_BENCH_MODE);
                    break;
                case TEST_GPU_BENCH:
                    NativeBridge.gpuStart(GPU_BENCH);
                    break;
                case TEST_MIX_BENCH:
                    mixStage = 1;
                    NativeBridge.startNative(threads, CPU_BENCH_MODE);
                    break;
                default:
                    break;
            }
        } catch (IllegalStateException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        setSustainedPerformance(AppSettings.sustainedPerf);
        updateButtons(true);
        refreshStatus();
    }

    private void stopTest() {
        stopAll();
        updateButtons(false);
        setSustainedPerformance(false);
        refreshStatus();
    }

    private void stopAll() {
        try {
            NativeBridge.stopNative();
            NativeBridge.gpuStop();
        } catch (Throwable ignored) {
            // 库未加载等情况忽略
        }
        mixStage = 0;
    }

    private void updateButtons(boolean running) {
        if (startButton == null) return;
        startButton.setEnabled(!running);
        pauseButton.setEnabled(running);
    }

    // ---------------------------------------------------------------- 跑分流程

    /** 跑分结束后自动解锁按钮；综合跑分则串联 CPU→GPU 两段。 */
    private void updateBenchFlow() {
        if (!isBenchType(testType)) {
            return;
        }
        if (testType != TEST_MIX_BENCH) {
            if (!finished && benchDone()) {
                finished = true;
                stopAll();
                updateButtons(false);
                setSustainedPerformance(false);
            }
            return;
        }
        if (mixStage == 1 && !NativeBridge.isRunningNative()) {
            // CPU 段结束 → 记录分数并启动 GPU 段
            cpuScore = lastCpuScore();
            mixStage = 2;
            LogLineSafe("CPU 段完成，分数 " + (long) cpuScore + "，开始 GPU 段");
            try {
                NativeBridge.gpuStart(GPU_BENCH);
            } catch (IllegalStateException e) {
                Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
                mixStage = 0;
                stopAll();
                updateButtons(false);
            }
        } else if (mixStage == 2 && !NativeBridge.gpuIsRunning()) {
            gpuScore = lastGpuScore();
            mixStage = 0;
            finished = true;
            LogLineSafe("综合跑分完成：CPU " + (long) cpuScore + " + GPU " + (long) gpuScore
                    + " = " + (long) (cpuScore + gpuScore));
            stopAll();
            updateButtons(false);
            setSustainedPerformance(false);
        }
    }

    private boolean isBenchType(int type) {
        return type == TEST_CPU_BENCH || type == TEST_GPU_BENCH || type == TEST_MIX_BENCH;
    }

    private boolean benchDone() {
        try {
            if (testType == TEST_CPU_BENCH) {
                return new JSONObject(NativeBridge.snapshotJson()).optBoolean("done", false);
            }
            if (testType == TEST_GPU_BENCH) {
                return new JSONObject(NativeBridge.gpuSnapshotJson()).optBoolean("gpu_done", false);
            }
        } catch (Exception ignored) {
            // 解析失败按未完成处理
        }
        return false;
    }

    private double lastCpuScore() {
        try {
            JSONObject s = new JSONObject(NativeBridge.snapshotJson());
            return s.optDouble("total_ops_per_sec", 0) / 1e9 * 1000.0;
        } catch (Exception e) {
            return 0;
        }
    }

    private double lastGpuScore() {
        try {
            JSONObject s = new JSONObject(NativeBridge.gpuSnapshotJson());
            return s.optDouble("gpu_score", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private void LogLineSafe(String text) {
        appendLog(text + "\n");
    }

    // ---------------------------------------------------------------- 数据刷新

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
            if (!hw.isEmpty()) hardware = hw;
            JSONArray khz = info.optJSONArray("max_khz");
            if (khz != null && khz.length() > 0) {
                int max = 0;
                for (int i = 0; i < khz.length(); i++) max = Math.max(max, khz.optInt(i, 0));
                if (max > 0) {
                    maxFreq = max >= 1000000
                            ? String.format(Locale.US, "%.2f GHz", max / 1e6)
                            : (max / 1000) + " MHz";
                }
            }
        } catch (Exception ignored) {
            // 用 Build.HARDWARE 兜底
        }

        String socManufacturer = "";
        String socModel = "";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            socManufacturer = safe(Build.SOC_MANUFACTURER);
            socModel = safe(Build.SOC_MODEL);
        }
        String cpuName = hardware;
        if (!socModel.isEmpty()) cpuName = socName(socManufacturer, socModel);

        cpuNameValue.setText(cpuName);
        coreValue.setText(String.format(Locale.US, "核心 %d · 最高 %s · %s · 游戏模式 %s",
                cores, maxFreq, abi, gameModeText()));
    }

    private String gameModeText() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "未知";
        try {
            final GameManager gm = getSystemService(GameManager.class);
            if (gm == null) return "未知";
            switch (gm.getGameMode()) {
                case GameManager.GAME_MODE_PERFORMANCE: return "性能";
                case GameManager.GAME_MODE_BATTERY: return "省电";
                case GameManager.GAME_MODE_UNSUPPORTED: return "不支持";
                default: return "标准";
            }
        } catch (Throwable t) {
            return "未知";
        }
    }

    private String socName(String manufacturer, String model) {
        final String vendor = "qti".equalsIgnoreCase(manufacturer) || "qualcomm".equalsIgnoreCase(manufacturer)
                ? "Qualcomm" : manufacturer;
        final String code = model.toUpperCase(Locale.US);
        String marketing = null;
        if (code.startsWith("SM8750")) marketing = "骁龙 8 Elite";
        else if (code.startsWith("SM8650")) marketing = "骁龙 8 Gen 3";
        else if (code.startsWith("SM8550")) marketing = "骁龙 8 Gen 2";
        else if (code.startsWith("SM8475")) marketing = "骁龙 8+ Gen 1";
        else if (code.startsWith("SM8450")) marketing = "骁龙 8 Gen 1";
        else if (code.startsWith("SM7675")) marketing = "骁龙 7+ Gen 3";
        else if (code.startsWith("MT6991")) marketing = "天玑 9400";
        else if (code.startsWith("MT6989")) marketing = "天玑 9300";
        if (marketing != null) {
            return (vendor.isEmpty() ? "" : vendor + " ") + marketing + "（" + model + "）";
        }
        return (vendor.isEmpty() ? "" : vendor + " ") + model;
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
                    for (int i = 0; i < cores; i++) values[i] = (float) perCore.optDouble(i, 0.0);
                }
                chart.pushSample(values);
                utilValue.setText(String.format(Locale.US, "%.0f%%",
                        stats.optDouble("util_total", 0.0)));
            } else {
                utilValue.setText("--");
            }

            JSONArray freq = stats.optJSONArray("freq_mhz");
            if (freq != null && freq.length() > 0) {
                int sum = 0, count = 0;
                for (int i = 0; i < freq.length(); i++) {
                    int mhz = freq.optInt(i, 0);
                    if (mhz > 0) { sum += mhz; count++; }
                }
                freqValue.setText(count > 0
                        ? (sum / count >= 1000
                        ? String.format(Locale.US, "%.2f GHz", (sum / count) / 1000.0)
                        : (sum / count) + " MHz")
                        : "--");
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
            // 保持上一帧
        }
        if (debugOn) refreshDebug();
    }

    private void refreshStatus() {
        try {
            final JSONObject cpu = new JSONObject(NativeBridge.snapshotJson());
            final JSONObject gpu = new JSONObject(NativeBridge.gpuSnapshotJson());
            if (gpuFpsValue != null) {
                gpuFpsValue.setText(String.format(Locale.US, "%.1f", gpu.optDouble("gpu_fps", 0)));
                gpuFlopsValue.setText(String.format(Locale.US, "%.1f",
                        gpu.optDouble("gpu_gflops", 0)));
                gpuScoreValue.setText(String.format(Locale.US, "%.0f",
                        gpu.optDouble("gpu_score", 0)));
            }
            if (gpuChart != null) {
                final boolean hasUtil = gpu.optBoolean("gpu_util_available", false);
                if (hasUtil) {
                    gpuChart.setLabel("GPU 使用率");
                    gpuChart.setScale(100f, "%");
                    gpuChart.pushSample(new float[]{(float) gpu.optDouble("gpu_util", 0)});
                } else {
                    gpuChart.setLabel("GPU 帧率");
                    gpuChart.setScale(600f, " fps");
                    gpuChart.pushSample(new float[]{(float) gpu.optDouble("gpu_fps", 0)});
                }
            }
            if (settingsGpuSource != null) {
                final String src = gpu.optString("gpu_util_source", "none");
                if ("root".equals(src)) {
                    settingsGpuSource.setText("GPU 数据源：kgsl（root 读取成功）");
                } else if ("kgsl".equals(src)) {
                    settingsGpuSource.setText("GPU 数据源：kgsl（直读）");
                } else {
                    settingsGpuSource.setText("GPU 数据源：不可读（改用帧率曲线）");
                }
            }
            statusView.setText(formatStatus(cpu, gpu));
        } catch (Exception e) {
            if (statusView != null) statusView.setText("状态读取失败：" + e.getMessage());
        }
    }

    private String formatStatus(JSONObject cpu, JSONObject gpu) {
        final StringBuilder sb = new StringBuilder(512);
        final boolean cpuRunning = cpu.optBoolean("running", false);
        final boolean gpuRunning = gpu.optBoolean("gpu_running", false);
        final boolean anyRunning = cpuRunning || gpuRunning;

        sb.append(anyRunning ? "● " : (finished ? "✓ " : "○ "))
                .append(anyRunning ? "运行中" : (finished ? "已完成" : "空闲"))
                .append("    ").append(TEST_TITLES[testType]).append('\n');

        if (testType == TEST_CPU_STRESS || testType == TEST_MIX_STRESS
                || testType == TEST_CPU_BENCH || testType == TEST_MIX_BENCH) {
            final String mode = cpu.optString("mode", "integer");
            sb.append("CPU  ").append(modeLabel(mode))
                    .append("  ").append(cpu.optInt("threads", 0)).append(" 线程")
                    .append("   ").append(String.format(Locale.US, "%.1f s",
                            cpu.optDouble("elapsed_sec", 0))).append('\n');
            if ("chess".equals(mode)) {
                sb.append("节点/秒  ").append(opsText(cpu.optDouble("total_ops_per_sec", 0)))
                        .append("   解数 ").append(formatCount(cpu.optLong("solutions", 0))).append('\n');
            } else if ("pi".equals(mode) || "pi_multi".equals(mode)) {
                sb.append(String.format(Locale.US, "计算速度 %.2f 万位/秒（Machin 公式，多线程合计）%n",
                        cpu.optDouble("total_ops_per_sec", 0) / 10000.0));
            } else {
                sb.append("CPU 吞吐 ").append(opsText(cpu.optDouble("total_ops_per_sec", 0))).append('\n');
            }
            if ("float".equals(mode)) {
                sb.append(String.format(Locale.US, "浮点算力 %.2f GFLOP/s%n",
                        cpu.optDouble("gflops", 0)));
            } else if ("memory".equals(mode)) {
                sb.append(String.format(Locale.US, "内存带宽 %.2f GB/s%n",
                        cpu.optDouble("gbps", 0)));
            }
            if (testType == TEST_CPU_BENCH || testType == TEST_MIX_BENCH) {
                final double score = cpu.optDouble("total_ops_per_sec", 0) / 1e9 * 1000.0;
                sb.append("CPU 分数 ").append(String.format(Locale.US, "%.0f", score)).append('\n');
            }
        }

        if (testType == TEST_GPU_STRESS || testType == TEST_MIX_STRESS
                || testType == TEST_GPU_BENCH || testType == TEST_MIX_BENCH) {
            sb.append("GPU  ").append(String.format(Locale.US, "%.1f fps", gpu.optDouble("gpu_fps", 0)))
                    .append("   估算 ").append(String.format(Locale.US, "%.1f GFLOPS",
                            gpu.optDouble("gpu_gflops", 0)))
                    .append("   ").append(gpu.optLong("gpu_frames", 0)).append(" 帧").append('\n');
            if (gpu.optBoolean("gpu_util_available", false)) {
                sb.append(String.format(Locale.US, "GPU 利用率 %.1f%%（kgsl）%n",
                        gpu.optDouble("gpu_util", 0)));
            } else {
                sb.append("GPU 利用率 不可读（HyperOS 拒绝 /sys/class/kgsl）\n");
            }
            sb.append("GPU 分数 ").append(String.format(Locale.US, "%.0f",
                    gpu.optDouble("gpu_score", 0))).append('\n');
        }

        if (testType == TEST_MIX_BENCH) {
            final double total = cpuScore + gpuScore;
            sb.append("综合分 ").append(String.format(Locale.US, "%.0f", total))
                    .append("（CPU ").append(String.format(Locale.US, "%.0f", cpuScore))
                    .append(" + GPU ").append(String.format(Locale.US, "%.0f", gpuScore))
                    .append("）");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 日志

    private void appendLog(String chunk) {
        if (chunk == null || chunk.isEmpty() || logView == null) return;
        logText.append(chunk);
        if (logText.length() > 12000) {
            final int cut = logText.indexOf("\n", logText.length() - 12000);
            if (cut > 0) logText.delete(0, cut + 1);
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

    // ---------------------------------------------------------------- 清理

    private void cleanupOnExit() {
        try {
            NativeBridge.stopNative();
            NativeBridge.gpuStop();
            NativeBridge.clearLog();
        } catch (Throwable ignored) {
            // 库未加载
        }
        deleteChildren(getCacheDir());
        deleteChildren(getExternalCacheDir());
    }

    private static void deleteChildren(java.io.File dir) {
        if (dir == null || !dir.isDirectory()) return;
        final java.io.File[] children = dir.listFiles();
        if (children == null) return;
        for (java.io.File child : children) {
            if (child.isDirectory()) deleteChildren(child);
            //noinspection ResultOfMethodCallIgnored
            child.delete();
        }
    }

    // ---------------------------------------------------------------- 调试

    private void toggleDebug() {
        debugOn = !debugOn;
        if (debugView != null) {
            debugView.setVisibility(debugOn ? View.VISIBLE : View.GONE);
        }
        if (debugOn) refreshDebug();
    }

    private void refreshDebug() {
        if (debugView == null) return;
        try {
            debugView.setText("stats: " + NativeBridge.systemStatsJson()
                    + "\n\ncpu: " + NativeBridge.cpuInfoJson()
                    + "\n\ngpu: " + NativeBridge.gpuSnapshotJson());
        } catch (Throwable t) {
            debugView.setText("debug error: " + t);
        }
    }

    // ---------------------------------------------------------------- 小工具

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static String modeLabel(String mode) {
        if ("float".equals(mode)) return MODE_SHORT[1];
        if ("memory".equals(mode)) return MODE_SHORT[2];
        if ("chess".equals(mode)) return MODE_SHORT[3];
        if ("pi".equals(mode)) return MODE_SHORT[4];
        if ("pi_multi".equals(mode)) return MODE_SHORT[5];
        if ("bench".equals(mode)) return "跑分";
        return MODE_SHORT[0];
    }

    private static String formatCount(long value) {
        if (value >= 1_000_000_000L) return String.format(Locale.US, "%.2f G", value / 1e9);
        if (value >= 1_000_000L) return String.format(Locale.US, "%.2f M", value / 1e6);
        if (value >= 1_000L) return String.format(Locale.US, "%.1f K", value / 1e3);
        return String.valueOf(value);
    }

    private static String opsText(double ops) {
        if (ops >= 1e9) return String.format(Locale.US, "%.2f Gop/s", ops / 1e9);
        if (ops >= 1e6) return String.format(Locale.US, "%.1f Mop/s", ops / 1e6);
        return String.format(Locale.US, "%.0f op/s", ops);
    }
}
