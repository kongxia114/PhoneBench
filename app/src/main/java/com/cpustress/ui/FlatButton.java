package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** 自绘圆角按钮（不用系统 Button 的外观）。 */
public class FlatButton extends View {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private String text = "";
    private int fillColor = 0;
    private int strokeColor = 0;
    private int textColor = 0xFF000000;
    private float radiusPx = 0f;
    private float padHorizontalPx = 0f;

    public FlatButton(Context context) {
        this(context, "");
    }

    public FlatButton(Context context, String text) {
        super(context);
        this.text = text;
        setClickable(true);
        setFocusable(true);
        radiusPx = Ui.dp(context, 10);
        padHorizontalPx = Ui.dp(context, 18);
        textPaint.setTextSize(Ui.dp(context, 14));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Ui.dp(context, 1));
        setMinimumHeight(Ui.dp(context, 44));
    }

    public void setText(String value) {
        this.text = value;
        requestLayout();
        invalidate();
    }

    public String getText() {
        return text;
    }

    public void setColors(int fill, int stroke, int label) {
        this.fillColor = fill;
        this.strokeColor = stroke;
        this.textColor = label;
        invalidate();
    }

    public void setRadiusDp(float dp) {
        radiusPx = Ui.dp(getContext(), dp);
        invalidate();
    }

    /** 文字大小（sp）。 */
    public void setTextSizeCompat(float sp) {
        textPaint.setTextSize(Ui.dp(getContext(), sp));
        requestLayout();
        invalidate();
    }

    /** 左右内边距（dp）。 */
    public void setPaddingDp(int dp) {
        padHorizontalPx = Ui.dp(getContext(), dp);
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float textWidth = textPaint.measureText(text);
        int desiredW = (int) (textWidth + padHorizontalPx * 2);
        int desiredH = Ui.dp(getContext(), 44);
        int w = resolveSize(desiredW, widthMeasureSpec);
        int h = resolveSize(desiredH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float inset = Ui.dp(getContext(), 0.5f);
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);
        int fill = fillColor;
        if (!isEnabled()) {
            fill = blend(fill, Theme.background, 0.55f);
        } else if (isPressed()) {
            fill = blend(fill, 0xFF000000, 0.18f);
        }
        fillPaint.setColor(fill);
        canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint);
        if (strokeColor != 0) {
            strokePaint.setColor(isEnabled() ? strokeColor : blend(strokeColor, Theme.background, 0.6f));
            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint);
        }
        textPaint.setColor(isEnabled() ? textColor : blend(textColor, Theme.background, 0.55f));
        final float baseline = getHeight() / 2f - (textPaint.descent() + textPaint.ascent()) / 2f;
        canvas.drawText(text, getWidth() / 2f, baseline, textPaint);
    }

    private static int blend(int from, int to, float ratio) {
        final float r = ratio;
        int a = (int) (((from >>> 24) & 0xFF) * (1 - r) + ((to >>> 24) & 0xFF) * r);
        int rr = (int) (((from >> 16) & 0xFF) * (1 - r) + ((to >> 16) & 0xFF) * r);
        int gg = (int) (((from >> 8) & 0xFF) * (1 - r) + ((to >> 8) & 0xFF) * r);
        int bb = (int) ((from & 0xFF) * (1 - r) + (to & 0xFF) * r);
        return (a << 24) | (rr << 16) | (gg << 8) | bb;
    }
}
