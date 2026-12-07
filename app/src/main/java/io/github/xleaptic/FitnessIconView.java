package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Small, original line symbols drawn in the visual spirit of Apple Fitness. */
final class FitnessIconView extends View {
    enum Kind { ACTIVITY, WORKOUT, SYNC, ASSISTANT, STEPS, HEART, OXYGEN, TEMPERATURE,
        STRESS, HRV, SLEEP, BODY, BODY_FAT, BMI, MUSCLE, WATER, VISCERAL, BMR, RING, TARGET, FULLSCREEN }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Kind kind;
    private final int color;

    FitnessIconView(Context context, Kind kind, int color) {
        super(context); this.kind = kind; this.color = color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        paint.setShader(null); paint.setStyle(Paint.Style.FILL);
        paint.setColor((color & 0x00ffffff) | 0x2e000000);
        canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, paint);
        canvas.save(); canvas.scale(w / 24f, h / 24f);
        paint.setColor(color); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.7f);
        paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
            case ACTIVITY: rings(canvas); break;
            case WORKOUT: workout(canvas); break;
            case SYNC: sync(canvas); break;
            case ASSISTANT: assistant(canvas); break;
            case STEPS: steps(canvas); break;
            case HEART: heart(canvas); break;
            case OXYGEN: case WATER: drop(canvas); break;
            case TEMPERATURE: thermometer(canvas); break;
            case STRESS: stress(canvas); break;
            case HRV: pulse(canvas); break;
            case SLEEP: sleep(canvas); break;
            case BODY: scale(canvas); break;
            case BODY_FAT: percent(canvas); break;
            case BMI: gauge(canvas); break;
            case MUSCLE: dumbbell(canvas); break;
            case VISCERAL: visceral(canvas); break;
            case BMR: flame(canvas); break;
            case RING: ring(canvas); break;
            case TARGET: target(canvas); break;
            case FULLSCREEN: fullscreen(canvas); break;
        }
        canvas.restore();
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2) { c.drawLine(x1, y1, x2, y2, paint); }
    private void circle(Canvas c, float x, float y, float r) { c.drawCircle(x, y, r, paint); }
    private void dot(Canvas c, float x, float y, float r) {
        paint.setStyle(Paint.Style.FILL); c.drawCircle(x, y, r, paint); paint.setStyle(Paint.Style.STROKE);
    }
    private void strokePath(Canvas c) { c.drawPath(path, paint); path.reset(); }

    private void rings(Canvas c) {
        c.drawArc(new RectF(3, 3, 21, 21), -90, 300, false, paint);
        c.drawArc(new RectF(6, 6, 18, 18), -90, 245, false, paint);
        c.drawArc(new RectF(9, 9, 15, 15), -90, 190, false, paint);
    }
    private void workout(Canvas c) {
        dot(c, 15, 4, 1.8f);
        path.moveTo(11, 8); path.lineTo(8, 13); path.lineTo(4, 14);
        path.moveTo(10, 10); path.lineTo(15, 12); path.lineTo(19, 9);
        path.moveTo(9, 13); path.lineTo(14, 17); path.lineTo(13, 21);
        path.moveTo(9, 13); path.lineTo(6, 18); path.lineTo(3, 21); strokePath(c);
    }
    private void sync(Canvas c) {
        c.drawArc(new RectF(4, 4, 20, 20), -75, 205, false, paint);
        path.moveTo(17, 3); path.lineTo(20, 4); path.lineTo(20, 8); strokePath(c);
        c.drawArc(new RectF(4, 4, 20, 20), 105, 205, false, paint);
        path.moveTo(7, 21); path.lineTo(4, 20); path.lineTo(4, 16); strokePath(c);
    }
    private void assistant(Canvas c) {
        path.moveTo(12, 3); path.cubicTo(12, 8, 8, 12, 3, 12);
        path.cubicTo(8, 12, 12, 16, 12, 21); path.cubicTo(12, 16, 16, 12, 21, 12);
        path.cubicTo(16, 12, 12, 8, 12, 3); path.close(); strokePath(c);
        path.moveTo(19, 3); path.lineTo(19, 7); path.moveTo(17, 5); path.lineTo(21, 5); strokePath(c);
    }
    private void steps(Canvas c) {
        c.save(); c.rotate(-18, 8, 8);
        c.drawRoundRect(new RectF(5.5f, 4, 10.5f, 12), 2.4f, 2.4f, paint); c.restore();
        c.save(); c.rotate(-18, 16, 16);
        c.drawRoundRect(new RectF(13.5f, 12, 18.5f, 20), 2.4f, 2.4f, paint); c.restore();
        dot(c, 7, 3, .8f); dot(c, 17, 11, .8f);
    }
    private void heart(Canvas c) {
        path.moveTo(12, 20); path.cubicTo(10, 18, 4, 14, 4, 9);
        path.cubicTo(4, 4, 10, 3, 12, 7); path.cubicTo(14, 3, 20, 4, 20, 9);
        path.cubicTo(20, 14, 14, 18, 12, 20); path.close(); strokePath(c);
    }
    private void drop(Canvas c) {
        path.moveTo(12, 3); path.cubicTo(10, 7, 6, 11, 6, 15);
        path.cubicTo(6, 22, 18, 22, 18, 15); path.cubicTo(18, 11, 14, 7, 12, 3); path.close(); strokePath(c);
        path.moveTo(9, 16); path.cubicTo(9, 18, 11, 19, 13, 18); strokePath(c);
    }
    private void thermometer(Canvas c) {
        c.drawRoundRect(new RectF(9, 3, 15, 17), 3, 3, paint);
        circle(c, 12, 17, 4); line(c, 12, 8, 12, 17); dot(c, 12, 17, 1.8f);
    }
    private void stress(Canvas c) {
        path.moveTo(13, 3); path.lineTo(6, 13); path.lineTo(11, 13);
        path.lineTo(10, 21); path.lineTo(18, 10); path.lineTo(13, 10); path.close(); strokePath(c);
    }
    private void pulse(Canvas c) {
        path.moveTo(3, 13); path.lineTo(7, 13); path.lineTo(9, 7);
        path.lineTo(13, 18); path.lineTo(16, 10); path.lineTo(18, 13); path.lineTo(21, 13); strokePath(c);
    }
    private void sleep(Canvas c) {
        path.moveTo(19, 15); path.cubicTo(14, 16, 9, 12, 9, 7);
        path.cubicTo(9, 5, 10, 4, 11, 3); path.cubicTo(5, 4, 3, 9, 5, 14);
        path.cubicTo(7, 20, 15, 22, 19, 15); path.close(); strokePath(c);
    }
    private void scale(Canvas c) {
        c.drawRoundRect(new RectF(4, 3, 20, 21), 4, 4, paint);
        c.drawRoundRect(new RectF(8, 6, 16, 10), 1.5f, 1.5f, paint);
        line(c, 8, 16, 9, 17); line(c, 16, 16, 15, 17);
    }
    private void percent(Canvas c) {
        circle(c, 7, 7, 2.5f); circle(c, 17, 17, 2.5f); line(c, 6, 19, 18, 5);
    }
    private void gauge(Canvas c) {
        c.drawArc(new RectF(4, 5, 20, 21), 180, 180, false, paint);
        line(c, 12, 15, 17, 10); dot(c, 12, 15, 1.3f);
    }
    private void dumbbell(Canvas c) {
        line(c, 7, 12, 17, 12);
        c.drawRoundRect(new RectF(3, 8, 6, 16), 1, 1, paint);
        c.drawRoundRect(new RectF(7, 6, 10, 18), 1, 1, paint);
        c.drawRoundRect(new RectF(14, 6, 17, 18), 1, 1, paint);
        c.drawRoundRect(new RectF(18, 8, 21, 16), 1, 1, paint);
    }
    private void visceral(Canvas c) { circle(c, 12, 12, 8); circle(c, 12, 12, 4); dot(c, 12, 12, 1.2f); }
    private void flame(Canvas c) {
        path.moveTo(12, 3); path.cubicTo(14, 8, 19, 9, 18, 15);
        path.cubicTo(17, 22, 7, 22, 6, 15); path.cubicTo(5, 11, 9, 8, 10, 5);
        path.cubicTo(11, 9, 10, 12, 12, 13); path.cubicTo(15, 10, 13, 6, 12, 3); path.close(); strokePath(c);
    }
    private void ring(Canvas c) { circle(c, 12, 12, 8); circle(c, 12, 12, 4); line(c, 8, 5, 10, 4); }
    private void target(Canvas c) { circle(c, 12, 12, 8); circle(c, 12, 12, 4); dot(c, 12, 12, 1.4f); }
    private void fullscreen(Canvas c) {
        path.moveTo(4, 9); path.lineTo(4, 4); path.lineTo(9, 4);
        path.moveTo(15, 4); path.lineTo(20, 4); path.lineTo(20, 9);
        path.moveTo(20, 15); path.lineTo(20, 20); path.lineTo(15, 20);
        path.moveTo(9, 20); path.lineTo(4, 20); path.lineTo(4, 15); strokePath(c);
    }
}
