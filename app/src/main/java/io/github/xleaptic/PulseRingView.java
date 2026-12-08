package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Reusable Apple-style circular pulse & progress halo for:
 * 1) 40-second manual sensor measurement (HR / SpO2 / Temperature)
 * 2) Xiaomi Scale 2 radar weighing animation
 * 3) Workout 3-2-1 countdown ring
 */
final class PulseRingView extends View {
    private final ThemeTokens t;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private int accent;
    private float progress = 0f; // 0..1
    private boolean pulsing = false;
    private float pulsePhase = 0f;
    private String primaryLabel = "—";
    private String secondaryLabel = "";
    private ValueAnimator pulseAnim;

    PulseRingView(Context ctx, ThemeTokens t, int accent) {
        super(ctx);
        this.t = t;
        this.accent = accent;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        text.setFontFeatureSettings("tnum");
        subText.setTextAlign(Paint.Align.CENTER);
        subText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    void setAccent(int color) { this.accent = color; invalidate(); }

    void setProgress(float p) {
        this.progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    void setLabels(String primary, String secondary) {
        this.primaryLabel = primary == null ? "" : primary;
        this.secondaryLabel = secondary == null ? "" : secondary;
        invalidate();
    }

    void setPulsing(boolean on) {
        if (this.pulsing == on) return;
        this.pulsing = on;
        if (pulseAnim != null) { pulseAnim.cancel(); pulseAnim = null; }
        if (on && ValueAnimator.areAnimatorsEnabled()) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f);
            pulseAnim.setDuration(1700);
            pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnim.setInterpolator(new LinearInterpolator());
            pulseAnim.addUpdateListener(a -> {
                pulsePhase = (float) a.getAnimatedValue();
                invalidate();
            });
            pulseAnim.start();
        } else {
            pulsePhase = 0f;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        if (size <= 0) return;
        float cx = w / 2f, cy = h / 2f;

        // Concentric breathing radar wave when pulsing
        if (pulsing) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2f));
            for (int i = 0; i < 2; i++) {
                float phase = (pulsePhase + i * 0.5f) % 1f;
                float r = size * (0.32f + phase * 0.17f);
                int alpha = Math.round((1f - phase) * (t.dark ? 110 : 85));
                paint.setColor(ThemeTokens.withAlpha(accent, alpha));
                c.drawCircle(cx, cy, r, paint);
            }
        }

        // Soft inner ambient disc
        float stroke = Math.max(dp(5.5f), size * 0.068f);
        float ringR = size * 0.37f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ThemeTokens.withAlpha(accent, t.dark ? 24 : 18));
        c.drawCircle(cx, cy, ringR - stroke * 0.5f, paint);

        // Track arc
        arc.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(ThemeTokens.withAlpha(accent, t.dark ? 55 : 42));
        c.drawArc(arc, 0, 360, false, paint);

        // Active progress arc
        if (progress > 0.002f) {
            paint.setColor(accent);
            c.drawArc(arc, -90f, progress * 360f, false, paint);
        }

        // Primary and secondary centered labels
        float primarySize = Math.min(dp(34), size * (primaryLabel.length() > 4 ? 0.165f : 0.22f));
        text.setTextSize(primarySize);
        text.setColor(t.ink);
        float baseline = cy + (secondaryLabel.isEmpty() ? primarySize * 0.34f : primarySize * 0.12f);
        c.drawText(primaryLabel, cx, baseline, text);

        if (!secondaryLabel.isEmpty()) {
            subText.setTextSize(Math.min(dp(12), size * 0.095f));
            subText.setColor(accent);
            c.drawText(secondaryLabel, cx, baseline + dp(16), subText);
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (pulseAnim != null) { pulseAnim.cancel(); pulseAnim = null; }
        super.onDetachedFromWindow();
    }
}
