package io.github.xleaptic;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewPropertyAnimator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** A short, skippable product reveal. Health data continues loading behind this view. */
final class LaunchIntroView extends FrameLayout {
    interface Done { void done(); }

    private static final long DURATION = 2500L;
    private static final long EXIT_DURATION = 160L;
    private final ImageView ring;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF orbit = new RectF();
    private ValueAnimator entrance;
    private ViewPropertyAnimator exit;
    private Done done;
    private float progress, lineProgress;
    private boolean finished;

    LaunchIntroView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        setFocusable(true);
        setContentDescription("星环健康启动画面。点击跳过动画。");
        ring = new ImageView(context);
        ring.setImageResource(R.drawable.ring_intro);
        ring.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ring.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ring.setCameraDistance(12000 * getResources().getDisplayMetrics().density);
        int size = dp(360);
        LayoutParams ringParams = new LayoutParams(size, size, Gravity.CENTER);
        ringParams.bottomMargin = dp(78);
        addView(ring, ringParams);
        setOnClickListener(v -> finishIntro());
    }

    void start(Done callback) {
        done = callback;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishImmediately();
            return;
        }
        ring.setAlpha(0f);
        ring.setScaleX(.7f); ring.setScaleY(.7f);
        ring.setRotationX(11f); ring.setRotationY(-34f); ring.setRotation(-10f);
        ring.setTranslationY(dp(28));
        entrance = ValueAnimator.ofFloat(0f, 1f);
        entrance.setDuration(DURATION);
        entrance.setInterpolator(new PathInterpolator(.22f, .61f, .36f, 1f));
        entrance.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            float reveal = clamp(progress / .62f);
            float smooth = reveal * reveal * (3f - 2f * reveal);
            ring.setAlpha(clamp(progress / .22f));
            float scale = .7f + .3f * smooth;
            ring.setScaleX(scale); ring.setScaleY(scale);
            ring.setRotationY(-34f + 55f * smooth);
            ring.setRotationX(11f * (1f - smooth));
            ring.setRotation(-10f + 10f * smooth);
            ring.setTranslationY(dp(28) * (1f - smooth));
            lineProgress = clamp((progress - .28f) / .58f);
            invalidate();
        });
        entrance.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (!finished) finishIntro();
            }
        });
        entrance.start();
    }

    void finishIntro() {
        if (finished) return;
        finished = true;
        if (entrance != null) entrance.cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) { finishImmediately(); return; }
        exit = animate().scaleX(1.025f).scaleY(1.025f)
                .setDuration(EXIT_DURATION).withEndAction(this::finishImmediately);
    }

    private void finishImmediately() {
        if (entrance != null) entrance.cancel();
        if (done != null) {
            Done callback = done; done = null; callback.done();
        }
    }

    void close() {
        finished = true;
        if (entrance != null) entrance.cancel();
        if (exit != null) exit.cancel();
        done = null;
    }

    @Override protected void onDetachedFromWindow() {
        close();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f - dp(39);
        float glowAlpha = clamp(progress / .5f);
        paint.setShader(new RadialGradient(cx, cy, w * .56f,
                new int[]{Color.argb((int) (40 * glowAlpha), 78, 155, 170),
                        Color.argb((int) (15 * glowAlpha), 48, 71, 89), Color.TRANSPARENT},
                new float[]{0f, .48f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, w * .56f, paint);
        paint.setShader(null);

        float arcAlpha = clamp((progress - .12f) / .4f);
        orbit.set(cx - w * .45f, cy - w * .235f, cx + w * .45f, cy + w * .235f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.argb((int) (54 * arcAlpha), 112, 217, 219));
        canvas.save();
        canvas.rotate(-17, cx, cy);
        canvas.drawArc(orbit, 196 + progress * 95, 218, false, paint);
        paint.setColor(Color.argb((int) (120 * arcAlpha), 214, 248, 245));
        paint.setStrokeWidth(dp(1.5f));
        canvas.drawArc(orbit, 198 + progress * 95, 38, false, paint);
        canvas.restore();

        for (int i = 0; i < 3; i++) {
            double angle = Math.toRadians(202 + progress * 95 + i * 13);
            float px = (float) (cx + orbit.width() / 2 * Math.cos(angle));
            float py = (float) (cy + orbit.height() / 2 * Math.sin(angle));
            float radius = dp(i == 0 ? 3 : 1.5f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) ((i == 0 ? 180 : 70) * arcAlpha), 170, 241, 235));
            canvas.drawCircle(px, py, radius, paint);
        }

        float textAlpha = clamp((progress - .3f) / .28f);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setLetterSpacing(.2f);
        paint.setTextSize(sp(25));
        paint.setColor(Color.argb((int) (245 * textAlpha), 245, 247, 247));
        canvas.drawText("ORBIT", cx, h * .76f, paint);
        paint.setLetterSpacing(.32f);
        paint.setTextSize(sp(10));
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setColor(Color.argb((int) (145 * textAlpha), 160, 206, 207));
        canvas.drawText("H E A L T H", cx, h * .76f + dp(28), paint);
        paint.setLetterSpacing(.08f);
        paint.setTextSize(sp(9));
        paint.setColor(Color.argb((int) (100 * textAlpha), 160, 165, 170));
        canvas.drawText("PERSONAL HEALTH INTELLIGENCE", cx, h * .76f + dp(56), paint);

        float lineY = h * .76f + dp(84), lineW = dp(96);
        paint.setStrokeWidth(dp(1));
        paint.setColor(Color.argb((int) (32 * textAlpha), 255, 255, 255));
        canvas.drawLine(cx - lineW / 2, lineY, cx + lineW / 2, lineY, paint);
        if (lineProgress > 0) {
            paint.setShader(new LinearGradient(cx - lineW / 2, lineY, cx + lineW / 2, lineY,
                    Color.TRANSPARENT, Color.argb((int) (220 * textAlpha), 110, 224, 218), Shader.TileMode.CLAMP));
            canvas.drawLine(cx - lineW / 2, lineY, cx - lineW / 2 + lineW * lineProgress, lineY, paint);
            paint.setShader(null);
        }
    }

    private float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }
    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + .5f); }
    private float sp(float value) { return value * getResources().getDisplayMetrics().scaledDensity; }
}
