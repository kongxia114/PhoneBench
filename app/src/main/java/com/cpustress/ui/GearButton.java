package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 自绘齿轮按钮（设置入口），替代系统的设置图标。 */
public class GearButton extends View {

    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint toothPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tooth = new RectF();
    private int color;

    public GearButton(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Ui.dp(context, 1.8f));
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        toothPaint.setStyle(Paint.Style.FILL);
        color = Theme.text;
        setContentDescription("设置");
    }

    public void setColor(int color) {
        this.color = color;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int size = Ui.dp(getContext(), 44);
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float cx = getWidth() / 2f;
        final float cy = getHeight() / 2f;
        final float unit = Math.min(getWidth(), getHeight());
        final float radius = unit * 0.30f;
        final int alpha = isPressed() ? 160 : 255;

        strokePaint.setColor(color);
        strokePaint.setAlpha(alpha);
        toothPaint.setColor(color);
        toothPaint.setAlpha(alpha);

        // 8 个齿
        final float toothW = unit * 0.10f;
        final float toothH = unit * 0.10f;
        for (int i = 0; i < 8; i++) {
            canvas.save();
            canvas.rotate(i * 45f, cx, cy);
            tooth.set(cx - toothW / 2f, cy - radius - toothH * 0.85f,
                    cx + toothW / 2f, cy - radius + toothH * 0.15f);
            canvas.drawRoundRect(tooth, toothW * 0.35f, toothW * 0.35f, toothPaint);
            canvas.restore();
        }

        canvas.drawCircle(cx, cy, radius, strokePaint);
        canvas.drawCircle(cx, cy, radius * 0.34f, strokePaint);
    }
}
