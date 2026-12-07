package io.github.xleaptic;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** A compact report document with a folded corner and a one-time arrival bounce. */
final class ReportPaperView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ObjectAnimator arrival;

    ReportPaperView(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float paperWidth = Math.min(dp(126), getWidth() * .42f);
        float paperHeight = Math.min(dp(158), getHeight() - dp(30));
        if (paperWidth <= 0 || paperHeight <= 0) return;
        float left = (getWidth() - paperWidth) / 2f, top = (getHeight() - paperHeight) / 2f;
        float right = left + paperWidth, bottom = top + paperHeight, fold = dp(26);

        paint.setShader(null);
        paint.setColor(0x66000000); paint.setShadowLayer(dp(18), 0, dp(12), 0x9a000000);
        canvas.drawRoundRect(new RectF(left, top, right, bottom), dp(12), dp(12), paint);
        paint.clearShadowLayer(); paint.setColor(0xfff7f5ef);
        canvas.drawRoundRect(new RectF(left, top, right, bottom), dp(12), dp(12), paint);

        Path corner = new Path();
        corner.moveTo(right - fold, top); corner.lineTo(right, top + fold); corner.lineTo(right - fold, top + fold);
        corner.close(); paint.setColor(0xffdce7e5); canvas.drawPath(corner, paint);
        paint.setStrokeWidth(dp(1)); paint.setStyle(Paint.Style.STROKE); paint.setColor(0xffc7d4d1);
        canvas.drawPath(corner, paint); paint.setStyle(Paint.Style.FILL);

        paint.setColor(0xffff375f);
        canvas.drawRoundRect(new RectF(left + dp(17), top + dp(22), left + dp(42), top + dp(27)), dp(3), dp(3), paint);
        paint.setColor(0xff25282d); paint.setTextSize(dp(24)); paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.LEFT); canvas.drawText("AI", left + dp(16), top + dp(61), paint);

        float lineLeft = left + dp(17), lineRight = right - dp(17);
        float y = top + dp(82);
        paint.setColor(0xffc8ccca);
        for (int i = 0; i < 4; i++) {
            float end = i == 3 ? lineLeft + (lineRight - lineLeft) * .58f : lineRight;
            canvas.drawRoundRect(new RectF(lineLeft, y, end, y + dp(4)), dp(2), dp(2), paint);
            y += dp(13);
        }
        paint.setColor(0xff30d158);
        canvas.drawCircle(right - dp(22), bottom - dp(20), dp(5), paint);
    }

    void celebrate() {
        if (!ValueAnimator.areAnimatorsEnabled()) { setAlpha(1f); return; }
        if (arrival != null) arrival.cancel();
        PropertyValuesHolder alpha = PropertyValuesHolder.ofFloat(ALPHA, 0f, 1f, 1f, 1f, 1f);
        PropertyValuesHolder jump = PropertyValuesHolder.ofFloat(TRANSLATION_Y,
                dp(20), -dp(20), 0f, -dp(7), 0f);
        PropertyValuesHolder scaleX = PropertyValuesHolder.ofFloat(SCALE_X, .78f, 1.045f, .99f, 1.015f, 1f);
        PropertyValuesHolder scaleY = PropertyValuesHolder.ofFloat(SCALE_Y, .78f, 1.045f, .99f, 1.015f, 1f);
        arrival = ObjectAnimator.ofPropertyValuesHolder(this, alpha, jump, scaleX, scaleY);
        arrival.setDuration(900); arrival.setInterpolator(new DecelerateInterpolator()); arrival.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (arrival != null) arrival.cancel();
        super.onDetachedFromWindow();
    }
}
