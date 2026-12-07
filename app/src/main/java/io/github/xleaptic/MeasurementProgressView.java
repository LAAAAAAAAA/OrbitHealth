package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Warm, lightly raised progress indicator driven by the real sampling duration. */
final class MeasurementProgressView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF(), fill = new RectF(), highlight = new RectF();
    private final float density = getResources().getDisplayMetrics().density;
    private ValueAnimator animator;
    private float progress;
    private LinearGradient gradient;

    MeasurementProgressView(Context context) {
        super(context);
        setContentDescription("测量进度 0%");
    }

    void start(long durationMillis) {
        cancel();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMillis);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> setProgress((float) animation.getAnimatedValue()));
        animator.start();
    }

    void complete() { cancel(); setProgress(1f); }
    void reset() { cancel(); setProgress(0f); }
    void cancel() {
        if (animator != null) animator.cancel();
        animator = null;
    }

    private void setProgress(float value) {
        progress = Math.max(0f, Math.min(1f, value));
        setContentDescription("测量进度 " + Math.round(progress * 100) + "%");
        invalidate();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = Math.round(16 * density);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        gradient = new LinearGradient(0, 0, Math.max(1, w), 0,
                new int[]{0xffff9f0a, 0xffff6d5a, 0xffff375f}, null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float depth = 2 * density, radius = (h - depth) / 2f;
        track.set(0, depth, w, h);
        paint.setShader(null); paint.setColor(0xff09090a);
        canvas.drawRoundRect(track, radius, radius, paint);
        track.set(0, 0, w, h - depth);
        paint.setColor(0xff2c2c2e);
        canvas.drawRoundRect(track, radius, radius, paint);
        paint.setColor(0x80ffffff);
        highlight.set(density, density, w - density, 2 * density);
        canvas.drawRoundRect(highlight, density, density, paint);
        if (progress <= 0) return;
        float fillWidth = Math.max(h - depth, w * progress);
        fill.set(0, depth, fillWidth, h);
        paint.setColor(0x55b95018);
        canvas.drawRoundRect(fill, radius, radius, paint);
        fill.set(0, 0, fillWidth, h - depth);
        paint.setShader(gradient);
        canvas.drawRoundRect(fill, radius, radius, paint);
        paint.setShader(null); paint.setColor(0x80ffffff);
        highlight.set(2 * density, density, Math.max(3 * density, fillWidth - 2 * density), 2 * density);
        canvas.drawRoundRect(highlight, density, density, paint);
    }

    @Override protected void onDetachedFromWindow() {
        cancel();
        super.onDetachedFromWindow();
    }
}
