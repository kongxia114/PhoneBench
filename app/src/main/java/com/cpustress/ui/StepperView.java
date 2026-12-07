package com.cpustress.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** 自绘数值步进行：标签 + 数值 + [−] [+]。用于线程数。 */
public class StepperView extends View {

    public interface OnValueChangedListener {
        void onValueChanged(int value);
    }

    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint symbolPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF minusRect = new RectF();
    private final RectF plusRect = new RectF();

    private final String label;
    private int value;
    private final int min;
    private final int max;
    private OnValueChangedListener listener;

    public StepperView(Context context, String label, int value, int min, int max) {
        super(context);
        this.label = label;
        this.value = value;
        this.min = min;
        this.max = Math.max(min, max);
        setClickable(true);
        labelPaint.setTextSize(Ui.dp(context, 13));
        labelPaint.setColor(Theme.textDim);
        valuePaint.setTextSize(Ui.dp(context, 15));
        valuePaint.setColor(Theme.text);
        valuePaint.setFakeBoldText(true);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(Theme.track);
        boxStrokePaint.setStyle(Paint.Style.STROKE);
        boxStrokePaint.setStrokeWidth(Ui.dp(context, 1));
        boxStrokePaint.setColor(Theme.cardStroke);
        symbolPaint.setTextSize(Ui.dp(context, 16));
        symbolPaint.setColor(Theme.text);
        symbolPaint.setTextAlign(Paint.Align.CENTER);
    }

    public int getValue() {
        return value;
    }

    public void setValue(int v) {
        value = Math.max(min, Math.min(max, v));
        invalidate();
    }

    public void setOnValueChangedListener(OnValueChangedListener l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = resolveSize(Ui.dp(getContext(), 48), heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        final float size = Ui.dp(getContext(), 28);
        final float right = w - Ui.dp(getContext(), 2);
        final float top = (h - size) / 2f;
        plusRect.set(right - size, top, right, top + size);
        minusRect.set(right - size * 2 - Ui.dp(getContext(), 8), top,
                right - size - Ui.dp(getContext(), 8), top + size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float h = getHeight();
        final float baseline = h / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f;

        labelPaint.setColor(Theme.textDim);
        canvas.drawText(label, Ui.dp(getContext(), 2), baseline, labelPaint);

        final float radius = Ui.dp(getContext(), 8);
        boxPaint.setColor(Theme.track);
        canvas.drawRoundRect(minusRect, radius, radius, boxPaint);
        canvas.drawRoundRect(plusRect, radius, radius, boxPaint);
        boxStrokePaint.setColor(Theme.cardStroke);
        canvas.drawRoundRect(minusRect, radius, radius, boxStrokePaint);
        canvas.drawRoundRect(plusRect, radius, radius, boxStrokePaint);

        final float symbolBaseline = h / 2f - (symbolPaint.descent() + symbolPaint.ascent()) / 2f;
        symbolPaint.setColor(value > min ? Theme.text : Theme.textDim);
        canvas.drawText("\u2212", minusRect.centerX(), symbolBaseline, symbolPaint);
        symbolPaint.setColor(value < max ? Theme.text : Theme.textDim);
        canvas.drawText("+", plusRect.centerX(), symbolBaseline, symbolPaint);

        valuePaint.setColor(Theme.text);
        canvas.drawText(String.valueOf(value), minusRect.left - Ui.dp(getContext(), 20),
                baseline, valuePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            final float x = event.getX();
            final float y = event.getY();
            if (minusRect.contains(x, y) && value > min) {
                value--;
                invalidate();
                notifyChanged();
                performClick();
                return true;
            }
            if (plusRect.contains(x, y) && value < max) {
                value++;
                invalidate();
                notifyChanged();
                performClick();
                return true;
            }
        }
        return true;
    }

    private void notifyChanged() {
        if (listener != null) {
            listener.onValueChanged(value);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
