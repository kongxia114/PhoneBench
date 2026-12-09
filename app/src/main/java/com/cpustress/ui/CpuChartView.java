package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.Locale;

/**
 * CPU 使用率图，两种形态：
 *   - 汇总：任务管理器风格的单条折线（带淡色面积填充）
 *   - 以内核数量显示：每核一个小格子（"8 个格子"），各自一条折线 + 百分比
 * 全部 Canvas 手绘。
 */
public class CpuChartView extends View {

    private static final int CAPACITY = 120;

    private final ArrayList<float[]> samples = new ArrayList<>(CAPACITY);
    private final Paint panelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final RectF cell = new RectF();

    private boolean gridMode = false;
    private int expectedCores = 8;
    private int[] palette = Theme.series();

    private String labelText = "CPU 使用率";
    private String unit = "%";
    private float maxValue = 100f;

    public CpuChartView(Context context) {
        super(context);
        panelPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Ui.dp(context, 1));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Ui.dp(context, 1));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        labelPaint.setTextSize(Ui.dp(context, 10f));
        valuePaint.setTextSize(Ui.dp(context, 11f));
        valuePaint.setFakeBoldText(true);
        valuePaint.setTextAlign(Paint.Align.RIGHT);
    }

    public void setGridMode(boolean value) {
        gridMode = value;
        invalidate();
    }

    /** 左下角标注文字（默认 "CPU 使用率"）。 */
    public void setLabel(String text) {
        labelText = text == null ? "" : text;
        invalidate();
    }

    /** 单位与满量程（默认 100 / "%"）。帧率曲线可设 600 / " fps"。 */
    public void setScale(float max, String unitText) {
        maxValue = max > 0f ? max : 100f;
        unit = unitText == null ? "" : unitText;
        invalidate();
    }

    public void setCoreCount(int cores) {
        expectedCores = Math.max(1, Math.min(16, cores));
        invalidate();
    }

    public void pushSample(float[] perCoreValues) {
        samples.add(perCoreValues.clone());
        while (samples.size() > CAPACITY) {
            samples.remove(0);
        }
        invalidate();
    }

    public void clear() {
        samples.clear();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (gridMode) {
            drawGrid(canvas);
        } else {
            drawAggregate(canvas);
        }
    }

    // ------------------------------------------------------------ 汇总视图

    private void drawAggregate(Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        rect.set(0, 0, w, h);
        panelPaint.setColor(Theme.panel);
        canvas.drawRoundRect(rect, Ui.dp(getContext(), 10), Ui.dp(getContext(), 10), panelPaint);

        final float pad = Ui.dp(getContext(), 12);
        final float left = pad;
        final float right = w - pad;
        final float top = pad;
        final float bottom = h - pad - Ui.dp(getContext(), 16);
        if (right <= left || bottom <= top) {
            return;
        }

        gridPaint.setColor(Theme.divider);
        for (int i = 1; i < 4; i++) {
            final float y = top + (bottom - top) * i / 4f;
            canvas.drawLine(left, y, right, y, gridPaint);
        }
        final int n = samples.size();
        final float xStep = (right - left) / (float) (CAPACITY - 1);
        for (int i = 1; i < 6; i++) {
            final float x = right - (CAPACITY - 1 - i * 20) * xStep;
            if (x > left) {
                canvas.drawLine(x, top, x, bottom, gridPaint);
            }
        }

        if (n == 0) {
            return;
        }
        final float yScale = (bottom - top) / maxValue;

        path.reset();
        for (int i = 0; i < n; i++) {
            final float[] sample = samples.get(i);
            float sum = 0f;
            for (float v : sample) {
                sum += clamp(v, maxValue);
            }
            final float value = sample.length > 0 ? sum / sample.length : 0f;
            final float x = right - (n - 1 - i) * xStep;
            final float y = bottom - value * yScale;
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }

        linePaint.setColor(Theme.accent);
        linePaint.setStrokeWidth(Ui.dp(getContext(), 1.8f));
        canvas.drawPath(path, linePaint);

        final Path area = new Path(path);
        area.lineTo(right, bottom);
        area.lineTo(right - (n - 1) * xStep, bottom);
        area.close();
        fillPaint.setColor(Theme.accentSoft);
        canvas.drawPath(area, fillPaint);

        final float[] latest = samples.get(n - 1);
        float sum = 0f;
        for (float v : latest) {
            sum += clamp(v, maxValue);
        }
        final float current = latest.length > 0 ? sum / latest.length : 0f;
        valuePaint.setColor(Theme.accent);
        canvas.drawText(String.format(Locale.US, "%.0f", current) + unit,
                right - Ui.dp(getContext(), 4), top + Ui.dp(getContext(), 13), valuePaint);

        labelPaint.setColor(Theme.textDim);
        canvas.drawText(labelText, left + Ui.dp(getContext(), 2), h - Ui.dp(getContext(), 4),
                labelPaint);
    }

    // ------------------------------------------------------------ 每核格子视图

    private void drawGrid(Canvas canvas) {
        final int cores = expectedCores;
        final int cols = cores <= 8 ? 2 : (cores <= 12 ? 3 : 4);
        final int rows = (cores + cols - 1) / cols;

        final float gap = Ui.dp(getContext(), 6);
        final float cellW = (getWidth() - gap * (cols - 1)) / cols;
        final float cellH = (getHeight() - gap * (rows - 1)) / rows;
        if (cellW <= 0 || cellH <= 0) {
            return;
        }

        final int n = samples.size();
        final float inset = Ui.dp(getContext(), 7);
        final float labelH = Ui.dp(getContext(), 14);

        for (int core = 0; core < cores; core++) {
            final int col = core % cols;
            final int row = core / cols;
            final float left = col * (cellW + gap);
            final float top = row * (cellH + gap);
            cell.set(left, top, left + cellW, top + cellH);

            panelPaint.setColor(Theme.panel);
            canvas.drawRoundRect(cell, Ui.dp(getContext(), 8), Ui.dp(getContext(), 8), panelPaint);
            borderPaint.setColor(Theme.divider);
            canvas.drawRoundRect(cell, Ui.dp(getContext(), 8), Ui.dp(getContext(), 8), borderPaint);

            final float lastValue = n > 0 && core < samples.get(n - 1).length
                    ? clamp(samples.get(n - 1)[core], maxValue) : 0f;

            // 标题行：左边 "CPU n"，右边百分比；太窄时百分比另起一行，避免叠字
            final String label = "CPU " + core;
            final String percent = String.format(Locale.US, "%.0f", lastValue) + unit;
            final float labelWidth = labelPaint.measureText(label);
            final float percentWidth = valuePaint.measureText(percent);
            final boolean stacked = labelWidth + percentWidth + Ui.dp(getContext(), 12) > cellW;

            labelPaint.setColor(Theme.textDim);
            canvas.drawText(label, left + inset, top + Ui.dp(getContext(), 13), labelPaint);

            valuePaint.setColor(Theme.accent);
            final float percentBaseline = stacked
                    ? top + Ui.dp(getContext(), 26)
                    : top + Ui.dp(getContext(), 13);
            canvas.drawText(percent, left + cellW - inset, percentBaseline, valuePaint);

            if (n == 0) {
                continue;
            }

            final float headerHeight = stacked ? Ui.dp(getContext(), 28) : Ui.dp(getContext(), 14);
            final float plotLeft = left + inset;
            final float plotRight = left + cellW - inset;
            final float plotTop = top + headerHeight + Ui.dp(getContext(), 2);
            final float plotBottom = top + cellH - Ui.dp(getContext(), 6);

            // 格子内部的网格（4×4），让每核曲线也能看出百分比刻度
            gridPaint.setColor(Theme.divider);
            for (int g = 1; g <= 3; g++) {
                final float y = plotTop + (plotBottom - plotTop) * g / 4f;
                canvas.drawLine(plotLeft, y, plotRight, y, gridPaint);
            }
            for (int g = 1; g <= 3; g++) {
                final float x = plotLeft + (plotRight - plotLeft) * g / 4f;
                canvas.drawLine(x, plotTop, x, plotBottom, gridPaint);
            }
            if (plotRight <= plotLeft || plotBottom <= plotTop) {
                continue;
            }
            final float xStep = (plotRight - plotLeft) / (float) (CAPACITY - 1);
            final float yScale = (plotBottom - plotTop) / maxValue;

            path.reset();
            for (int i = 0; i < n; i++) {
                final float[] sample = samples.get(i);
                final float value = core < sample.length ? clamp(sample[core], maxValue) : 0f;
                final float x = plotRight - (n - 1 - i) * xStep;
                final float y = plotBottom - value * yScale;
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            linePaint.setColor(palette[core % palette.length]);
            linePaint.setStrokeWidth(Ui.dp(getContext(), 1.5f));
            canvas.drawPath(path, linePaint);
        }
    }

    private static float clamp(float value, float max) {
        if (value < 0f) return 0f;
        if (value > max) return max;
        return value;
    }
}
