package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/** 自绘下拉选择行（测试类型），弹出层也是自绘圆角卡片。 */
public class ModeSelector extends View {

    public interface OnModeChangedListener {
        void onModeChanged(int index);
    }

    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chevron = new Path();

    private final String label;
    private final String[] items;
    private int index = 0;
    private OnModeChangedListener listener;
    private PopupWindow popup;

    public ModeSelector(Context context, String label, String[] items) {
        super(context);
        this.label = label;
        this.items = items;
        setClickable(true);
        setFocusable(true);

        labelPaint.setTextSize(Ui.dp(context, 13));
        labelPaint.setColor(Theme.textDim);
        valuePaint.setTextSize(Ui.dp(context, 15));
        valuePaint.setColor(Theme.text);
        valuePaint.setTextAlign(Paint.Align.RIGHT);
        valuePaint.setFakeBoldText(true);
        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeWidth(Ui.dp(context, 1.6f));
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setColor(Theme.textDim);
    }

    public int getSelectedIndex() {
        return index;
    }

    public void setSelectedIndex(int value) {
        index = Math.max(0, Math.min(items.length - 1, value));
        invalidate();
    }

    public void setOnModeChangedListener(OnModeChangedListener l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = resolveSize(Ui.dp(getContext(), 48), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        final float baseline = h / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f;

        labelPaint.setColor(Theme.textDim);
        canvas.drawText(label, Ui.dp(getContext(), 2), baseline, labelPaint);

        final float chevronSize = Ui.dp(getContext(), 7);
        final float chevronX = w - Ui.dp(getContext(), 4);
        chevron.reset();
        chevron.moveTo(chevronX - chevronSize, h / 2f - chevronSize * 0.35f);
        chevron.lineTo(chevronX, h / 2f + chevronSize * 0.5f);
        chevron.lineTo(chevronX - chevronSize * 2, h / 2f - chevronSize * 0.35f);
        canvas.drawPath(chevron, chevronPaint);

        valuePaint.setColor(Theme.text);
        valuePaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(items[index], chevronX - Ui.dp(getContext(), 14), baseline, valuePaint);
    }

    @Override
    public boolean performClick() {
        showPopup();
        return super.performClick();
    }

    private void showPopup() {
        if (popup != null && popup.isShowing()) {
            popup.dismiss();
            return;
        }
        final Context context = getContext();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(context, 6), Ui.dp(context, 6), Ui.dp(context, 6),
                Ui.dp(context, 6));
        GradientDrawable bg = Ui.rounded(Theme.card, Theme.cardStroke, Ui.dp(context, 1),
                Ui.dp(context, 12));
        content.setBackground(bg);

        for (int i = 0; i < items.length; i++) {
            final int position = i;
            TextView row = Ui.text(context, items[i], 14f,
                    i == index ? Theme.accent : Theme.text, false);
            row.setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14),
                    Ui.dp(context, 12));
            if (i == index) {
                row.setBackground(Ui.rounded(Theme.accentSoft, 0, 0, Ui.dp(context, 8)));
            }
            row.setOnClickListener(v -> {
                index = position;
                invalidate();
                if (listener != null) {
                    listener.onModeChanged(index);
                }
                popup.dismiss();
            });
            content.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        popup = new PopupWindow(content, getWidth(), LinearLayout.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        popup.showAsDropDown(this, 0, Ui.dp(context, 4));
        content.setGravity(Gravity.NO_GRAVITY);
    }
}
