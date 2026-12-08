package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Horizontal multi-zone health ruler (BMI, body fat, visceral fat, muscle, water)
 * and stacked composition proportion bar (Muscle / Fat / Water).
 */
final class RangeGaugeView extends View {
    private final ThemeTokens t;
    private final float fraction; // 0..1
    private final int[] colors;
    private final String[] labels;
    private final int pinAccent;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    RangeGaugeView(Context ctx, ThemeTokens t, float fraction, int[] colors, int pinAccent, String[] labels) {
        super(ctx);
        this.t = t;
        this.fraction = Math.max(0.03f, Math.min(0.97f, fraction));
        this.colors = colors;
        this.pinAccent = pinAccent;
        this.labels = labels;
        text.setTextSize(dp(10));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean hasLabels = labels != null && labels.length > 0;
        float barH = dp(hasLabels ? 7f : 4.5f);
        float barY = hasLabels ? dp(8f) : (h - barH) / 2f;
        float padX = dp(6f);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(padX, 0, w - padX, 0, colors, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(padX, barY, w - padX, barY + barH), barH / 2f, barH / 2f, paint);
        paint.setShader(null);

        // Indicator pin
        float px = padX + (w - padX * 2) * fraction;
        float py = barY + barH / 2f;
        float rOuter = dp(hasLabels ? 6.5f : 4.5f);
        paint.setColor(t.bgSurface);
        c.drawCircle(px, py, rOuter + dp(1.5f), paint);
        paint.setColor(pinAccent);
        c.drawCircle(px, py, rOuter, paint);
        paint.setColor(0xffffffff);
        c.drawCircle(px, py, rOuter * 0.45f, paint);

        if (hasLabels) {
            float ty = barY + barH + dp(14);
            for (int i = 0; i < labels.length; i++) {
                float x;
                if (i == 0) { text.setTextAlign(Paint.Align.LEFT); x = padX; }
                else if (i == labels.length - 1) { text.setTextAlign(Paint.Align.RIGHT); x = w - padX; }
                else {
                    text.setTextAlign(Paint.Align.CENTER);
                    x = padX + (w - padX * 2) * (i / (float) (labels.length - 1));
                }
                text.setColor(t.inkSubtle);
                c.drawText(labels[i], x, ty, text);
            }
        }
    }

    /** Stacked proportional composition bar (e.g. Muscle / Fat / Water). */
    static final class StackedBar extends View {
        private final float[] weights;
        private final int[] colors;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        StackedBar(Context ctx, float[] weights, int[] colors) {
            super(ctx);
            this.weights = weights;
            this.colors = colors;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float sum = 0f;
            int nonZero = 0;
            for (float v : weights) if (v > 0) { sum += v; nonZero++; }
            if (sum <= 0) return;

            float gap = dp(3);
            float avail = w - gap * Math.max(0, nonZero - 1);
            float x = 0;
            float r = h / 2f;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < weights.length; i++) {
                if (weights[i] <= 0) continue;
                float sw = Math.max(h, avail * (weights[i] / sum));
                paint.setColor(colors[i % colors.length]);
                c.drawRoundRect(new RectF(x, 0, Math.min(w, x + sw), h), r, r, paint);
                x += sw + gap;
            }
        }
    }
}
