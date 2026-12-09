package com.cpustress.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 少量 UI 工具方法：dp 换算、圆角背景、文本控件。 */
public final class Ui {

    private Ui() {
    }

    public static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable rounded(int fill, int strokeColor, int strokeWidthPx,
                                           float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            d.setStroke(strokeWidthPx, strokeColor);
        }
        return d;
    }

    /**
     * 系统水波纹背景：内容用圆角卡片画，mask 把波纹限制在圆角范围内。
     * 按下时从触点扩散出一圈高光（Ripple），就是 Android 原生的白色发亮反馈。
     */
    public static android.graphics.drawable.RippleDrawable ripple(Context context, int fill,
                                                                  int strokeColor,
                                                                  int strokeWidthPx,
                                                                  float radiusPx,
                                                                  int rippleColor) {
        GradientDrawable content = rounded(fill, strokeColor, strokeWidthPx, radiusPx);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(radiusPx);
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static TextView text(Context context, CharSequence value, float sp, int color,
                                boolean monospace) {
        TextView tv = new TextView(context);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (monospace) {
            tv.setTypeface(Typeface.MONOSPACE);
        }
        tv.setLineSpacing(dp(context, 3), 1f);
        return tv;
    }

    /** 圆角卡片容器（纵向排列）。 */
    public static LinearLayout card(Context context) {
        int pad = dp(context, 16);
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, pad, pad, pad);
        layout.setBackground(rounded(Theme.card, Theme.cardStroke, dp(context, 1),
                dp(context, 14)));
        return layout;
    }

    public static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return layout;
    }

    public static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    public static LinearLayout.LayoutParams lpWeight(float weight) {
        LinearLayout.LayoutParams p =
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        return p;
    }

    public static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, Context context,
                                                    float left, float top, float right,
                                                    float bottom) {
        p.setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom));
        return p;
    }

    /** 小号标签（灰）。 */
    public static TextView label(Context context, CharSequence value) {
        return text(context, value, 11.5f, Theme.textDim, false);
    }

    /** 数值（大号等宽）。 */
    public static TextView value(Context context, CharSequence value, int color) {
        TextView tv = text(context, value, 17f, color, true);
        return tv;
    }
}
