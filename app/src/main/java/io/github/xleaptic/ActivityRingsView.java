package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.view.View;

/**
 * Hardware-accelerated Apple Watch-style concentric activity rings:
 * - Vivid SweepGradient arcs (Steps Orange->Gold, Calories Crimson->Rose, Exercise Emerald->Lime)
 * - Staggered spring-out entrance animation
 * - Overlap shadow cap when progress exceeds 100%
 */
final class ActivityRingsView extends View {
    static final int[] COLORS = {0xffff9f0a, 0xffff375f, 0xff30d158};
    private static final int[] END_COLORS = {0xffffd60a, 0xffff6482, 0xff7ef29d};
    private static final int[] LIGHT_COLORS = {0xffff6b00, 0xffff2d55, 0xff28cd41};
    private static final int[] LIGHT_END = {0xffffa800, 0xffff5c7c, 0xff5ce670};

    private final float[] targets;
    private final float[] values = new float[3];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final Matrix matrix = new Matrix();
    private final boolean animate;
    private final boolean dark;
    private ValueAnimator animator;

    ActivityRingsView(Context context, float[] progress, String description) {
        this(context, progress, description, true);
    }

    ActivityRingsView(Context context, float[] progress, String description, boolean animate) {
        super(context);
        this.targets = new float[3];
        if (progress != null) {
            System.arraycopy(progress, 0, this.targets, 0, Math.min(3, progress.length));
        }
        this.animate = animate;
        this.dark = ThemeTokens.resolveDark(context);
        if (description != null && !description.isEmpty()) setContentDescription(description);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            System.arraycopy(targets, 0, values, 0, 3);
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(920);
        animator.setInterpolator(Ui.SPRING_OUT);
        animator.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            for (int i = 0; i < 3; i++) {
                float delay = i * 0.08f;
                float local = Math.max(0f, Math.min(1f, (t - delay) / (1f - delay)));
                values[i] = targets[i] * local;
            }
            invalidate();
        });
        animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        if (size <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        boolean mini = size < 56 * density;
        float stroke = mini ? Math.max(1.8f * density, size * 0.095f) : Math.max(3f * density, size * 0.092f);
        float gap = stroke * (mini ? 0.34f : 0.30f);
        float inset = stroke * 0.65f;
        float cx = w / 2f, cy = h / 2f;

        int[] starts = dark ? COLORS : LIGHT_COLORS;
        int[] ends = dark ? END_COLORS : LIGHT_END;

        for (int i = 0; i < 3; i++) {
            float offset = inset + i * (stroke + gap);
            float radius = size / 2f - offset;
            if (radius <= 0) continue;
            arc.set(cx - radius, cy - radius, cx + radius, cy + radius);

            // Track
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Color.argb(dark ? 48 : 36, Color.red(starts[i]), Color.green(starts[i]), Color.blue(starts[i])));
            canvas.drawArc(arc, 0, 360, false, paint);

            float p = values[i];
            if (p <= 0.002f) continue;

            float sweep = Math.min(360f, p * 360f);
            paint.setAlpha(255);
            if (!mini) {
                int mid = Color.rgb(
                        (Color.red(starts[i]) + Color.red(ends[i])) / 2,
                        (Color.green(starts[i]) + Color.green(ends[i])) / 2,
                        (Color.blue(starts[i]) + Color.blue(ends[i])) / 2);
                SweepGradient shader = new SweepGradient(cx, cy, new int[]{starts[i], mid, ends[i]},
                        new float[]{0f, 0.55f, 1f});
                matrix.reset();
                matrix.setRotate(-90f, cx, cy);
                shader.setLocalMatrix(matrix);
                paint.setShader(shader);
            } else {
                paint.setColor(starts[i]);
            }
            canvas.drawArc(arc, -90f, sweep, false, paint);

            // Overlap depth cap when ring closes (>= 100%)
            if (!mini && p >= 0.98f) {
                float tipAngleDeg = -90f + (p * 360f) % 360f;
                double rad = Math.toRadians(tipAngleDeg);
                float tipX = cx + (float) Math.cos(rad) * radius;
                float tipY = cy + (float) Math.sin(rad) * radius;

                // Soft dark shadow behind cap
                double backRad = Math.toRadians(tipAngleDeg - 7f);
                capShadow.setStyle(Paint.Style.FILL);
                capShadow.setColor(dark ? 0x55000000 : 0x26000000);
                canvas.drawCircle(cx + (float) Math.cos(backRad) * radius,
                        cy + (float) Math.sin(backRad) * radius, stroke * 0.52f, capShadow);

                // Luminous cap highlight
                capShadow.setColor(ends[i]);
                canvas.drawCircle(tipX, tipY, stroke * 0.50f, capShadow);
            }
        }
        paint.setShader(null);
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
}
