package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Three concentric, round-capped daily activity rings with a short closing animation. */
final class ActivityRingsView extends View {
    static final int[] COLORS = {0xffff9f0a, 0xffff375f, 0xff30d158};
    private final float[] targets, values = new float[3];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private ValueAnimator animator;
    private final String description;
    private final boolean animate;

    ActivityRingsView(Context context, float[] progress, String description) {
        this(context, progress, description, true);
    }
    ActivityRingsView(Context context, float[] progress, String description, boolean animate) {
        super(context); targets = progress.clone(); this.description = description; this.animate = animate;
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        setContentDescription(description);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            System.arraycopy(targets, 0, values, 0, 3); invalidate(); return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f); animator.setDuration(900);
        animator.setInterpolator(new PathInterpolator(.22f, 1f, .36f, 1f));
        animator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            for (int i = 0; i < 3; i++) values[i] = targets[i] * fraction;
            invalidate();
        }); animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float size = Math.min(getWidth(), getHeight());
        float stroke = Math.max(2 * density, size * .085f), gap = stroke * .38f;
        float inset = stroke * .72f;
        for (int i = 0; i < 3; i++) {
            float offset = inset + i * (stroke + gap);
            arc.set(offset, offset, getWidth() - offset, getHeight() - offset);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND); paint.clearShadowLayer();
            paint.setColor(Color.argb(45, Color.red(COLORS[i]), Color.green(COLORS[i]), Color.blue(COLORS[i])));
            canvas.drawArc(arc, 0, 360, false, paint);
            if (values[i] <= 0) continue;
            paint.setColor(COLORS[i]);
            if (animate) paint.setShadowLayer(stroke * .22f, 0, stroke * .12f, COLORS[i] & 0x55ffffff);
            canvas.drawArc(arc, -90, values[i] * 360f, false, paint);
            paint.clearShadowLayer(); paint.setStrokeWidth(Math.max(density, stroke * .12f)); paint.setColor(0x45ffffff);
            canvas.drawArc(arc, -90, values[i] * 360f, false, paint);
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
}
