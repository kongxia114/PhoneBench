package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.cpustress.R;

/**
 * 设置入口按钮：用 Lucide 的 "settings" 图标（res/drawable/ic_settings.xml），
 * 运行时按主题 tint，按下时降低不透明度。不再手绘齿轮。
 */
public class GearButton extends View {

    private final Drawable icon;

    public GearButton(Context context) {
        super(context);
        icon = context.getDrawable(R.drawable.ic_settings);
        setClickable(true);
        setFocusable(true);
        setContentDescription("设置");
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int size = Ui.dp(getContext(), 44);
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (icon == null) {
            return;
        }
        final int pad = Ui.dp(getContext(), 9);
        icon.setBounds(pad, pad, getWidth() - pad, getHeight() - pad);
        icon.setTint(Theme.text);
        icon.setAlpha(isPressed() ? 140 : 255);
        icon.draw(canvas);
    }
}
