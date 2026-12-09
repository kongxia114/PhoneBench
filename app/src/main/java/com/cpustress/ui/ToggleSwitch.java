package com.cpustress.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** 自绘开关（圆角轨道 + 圆形滑块），替代系统 Switch。 */
public class ToggleSwitch extends View {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(ToggleSwitch view, boolean checked);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private boolean checked = false;
    private float progress = 0f;   // 0 = 关，1 = 开
    private ValueAnimator animator;
    private OnCheckedChangeListener listener;

    public ToggleSwitch(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
        trackPaint.setStyle(Paint.Style.FILL);
        knobPaint.setStyle(Paint.Style.FILL);
        knobPaint.setColor(0xFFFFFFFF);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean value) {
        setChecked(value, true);
    }

    public void setChecked(boolean value, boolean animate) {
        if (checked == value) {
            return;
        }
        checked = value;
        if (animator != null) {
            animator.cancel();
        }
        final float target = value ? 1f : 0f;
        if (!animate) {
            progress = target;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(progress, target);
        animator.setDuration(140);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        this.listener = l;
    }

    @Override
    public boolean performClick() {
        toggle();
        return super.performClick();
    }

    private void toggle() {
        setChecked(!checked);
        if (listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveSize(Ui.dp(getContext(), 46), widthMeasureSpec);
        int h = resolveSize(Ui.dp(getContext(), 26), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        final float radius = h / 2f;

        int off = Theme.track;
        int on = Theme.accent;
        int color = blend(off, on, progress);
        trackPaint.setColor(color);
        trackPaint.setAlpha(isEnabled() ? 255 : 90);
        trackRect.set(0, 0, w, h);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        final float knobRadius = radius - Ui.dp(getContext(), 3);
        final float minX = radius;
        final float maxX = w - radius;
        final float cx = minX + (maxX - minX) * progress;
        knobPaint.setAlpha(isEnabled() ? 255 : 110);
        canvas.drawCircle(cx, h / 2f, knobRadius, knobPaint);
    }

    private static int blend(int from, int to, float ratio) {
        int a = (int) (((from >>> 24) & 0xFF) * (1 - ratio) + ((to >>> 24) & 0xFF) * ratio);
        int r = (int) (((from >> 16) & 0xFF) * (1 - ratio) + ((to >> 16) & 0xFF) * ratio);
        int g = (int) (((from >> 8) & 0xFF) * (1 - ratio) + ((to >> 8) & 0xFF) * ratio);
        int b = (int) ((from & 0xFF) * (1 - ratio) + (to & 0xFF) * ratio);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
