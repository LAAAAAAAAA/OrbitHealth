package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Original vector symbols in the visual spirit of Apple Health / SF Symbols. */
public final class FitnessIconView extends View {
    public enum Kind {
        ACTIVITY, WORKOUT, SYNC, ASSISTANT, STEPS, HEART, OXYGEN, TEMPERATURE,
        STRESS, HRV, SLEEP, BODY, BODY_FAT, BMI, MUSCLE, WATER, VISCERAL, BMR,
        RING, TARGET, FULLSCREEN, CALENDAR, SETTINGS, LOCK, PROFILE, ALARM,
        GESTURE, THEME, CHECK, WALK, RUN, BIKE, YOGA, STRENGTH, PRIVACY
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Kind kind;
    private final int color;
    private final boolean badgeCircle;
    private final boolean filled;

    public FitnessIconView(Context context, Kind kind, int color) {
        this(context, kind, color, true, false);
    }

    public static FitnessIconView glyph(Context context, Kind kind, int color, boolean filled) {
        return new FitnessIconView(context, kind, color, false, filled);
    }

    private FitnessIconView(Context context, Kind kind, int color, boolean badgeCircle, boolean filled) {
        super(context);
        this.kind = kind;
        this.color = color;
        this.badgeCircle = badgeCircle;
        this.filled = filled;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        paint.setShader(null);
        if (badgeCircle) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((color & 0x00ffffff) | 0x24000000);
            canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, paint);
        }
        canvas.save();
        if (badgeCircle) {
            float inset = Math.min(w, h) * 0.14f;
            canvas.translate(inset, inset);
            canvas.scale((w - inset * 2) / 24f, (h - inset * 2) / 24f);
        } else {
            canvas.scale(w / 24f, h / 24f);
        }
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(filled ? 2.15f : 1.85f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        switch (kind) {
            case ACTIVITY: rings(canvas); break;
            case WORKOUT: case RUN: workout(canvas); break;
            case WALK: walk(canvas); break;
            case BIKE: bike(canvas); break;
            case YOGA: yoga(canvas); break;
            case STRENGTH: case MUSCLE: dumbbell(canvas); break;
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
            case VISCERAL: visceral(canvas); break;
            case BMR: flame(canvas); break;
            case RING: ring(canvas); break;
            case TARGET: target(canvas); break;
            case FULLSCREEN: fullscreen(canvas); break;
            case CALENDAR: calendar(canvas); break;
            case SETTINGS: settings(canvas); break;
            case LOCK: case PRIVACY: lock(canvas); break;
            case PROFILE: profile(canvas); break;
            case ALARM: alarm(canvas); break;
            case GESTURE: gesture(canvas); break;
            case THEME: theme(canvas); break;
            case CHECK: check(canvas); break;
        }
        canvas.restore();
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2) { c.drawLine(x1, y1, x2, y2, paint); }
    private void circle(Canvas c, float x, float y, float r) { c.drawCircle(x, y, r, paint); }
    private void dot(Canvas c, float x, float y, float r) {
        Paint.Style old = paint.getStyle();
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, r, paint);
        paint.setStyle(old);
    }
    private void strokePath(Canvas c) {
        if (filled) {
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.STROKE);
        } else {
            c.drawPath(path, paint);
        }
        path.reset();
    }

    private void rings(Canvas c) {
        c.drawArc(new RectF(3, 3, 21, 21), -90, 310, false, paint);
        c.drawArc(new RectF(6.5f, 6.5f, 17.5f, 17.5f), -90, 250, false, paint);
        c.drawArc(new RectF(10, 10, 14, 14), -90, 200, false, paint);
    }
    private void workout(Canvas c) {
        dot(c, 15.5f, 4.5f, 1.8f);
        path.moveTo(11, 8.5f); path.lineTo(8.5f, 13); path.lineTo(4.5f, 14);
        path.moveTo(10.5f, 10); path.lineTo(15, 12); path.lineTo(19, 9.5f);
        path.moveTo(9, 13); path.lineTo(14, 16.5f); path.lineTo(13, 20.5f);
        path.moveTo(9, 13); path.lineTo(6.5f, 18); path.lineTo(4, 20.5f);
        c.drawPath(path, paint); path.reset();
    }
    private void walk(Canvas c) {
        dot(c, 13, 4.5f, 1.8f);
        path.moveTo(12, 8); path.lineTo(11, 14); path.lineTo(8, 20.5f);
        path.moveTo(11.5f, 13.5f); path.lineTo(15.5f, 20.5f);
        path.moveTo(12, 9.5f); path.lineTo(8, 12.5f);
        path.moveTo(12, 9.5f); path.lineTo(16, 12);
        c.drawPath(path, paint); path.reset();
    }
    private void bike(Canvas c) {
        circle(c, 6.5f, 16.5f, 3.5f);
        circle(c, 17.5f, 16.5f, 3.5f);
        path.moveTo(6.5f, 16.5f); path.lineTo(11, 10.5f); path.lineTo(16, 10.5f); path.lineTo(17.5f, 16.5f);
        path.moveTo(11, 10.5f); path.lineTo(12.5f, 16.5f);
        path.moveTo(14.5f, 7.5f); path.lineTo(17.5f, 7.5f);
        c.drawPath(path, paint); path.reset();
    }
    private void yoga(Canvas c) {
        dot(c, 12, 5, 1.8f);
        path.moveTo(12, 8.5f); path.lineTo(12, 15);
        path.moveTo(6, 11); path.lineTo(12, 9.5f); path.lineTo(18, 11);
        path.moveTo(6.5f, 18.5f); path.lineTo(12, 15); path.lineTo(17.5f, 18.5f);
        c.drawPath(path, paint); path.reset();
    }
    private void sync(Canvas c) {
        c.drawArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), -70, 195, false, paint);
        path.moveTo(16.5f, 3.5f); path.lineTo(19.5f, 4.8f); path.lineTo(19.2f, 8.2f);
        c.drawPath(path, paint); path.reset();
        c.drawArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), 110, 195, false, paint);
        path.moveTo(7.5f, 20.5f); path.lineTo(4.5f, 19.2f); path.lineTo(4.8f, 15.8f);
        c.drawPath(path, paint); path.reset();
    }
    private void assistant(Canvas c) {
        path.moveTo(12, 3); path.cubicTo(12, 8.2f, 8.2f, 12, 3, 12);
        path.cubicTo(8.2f, 12, 12, 15.8f, 12, 21);
        path.cubicTo(12, 15.8f, 15.8f, 12, 21, 12);
        path.cubicTo(15.8f, 12, 12, 8.2f, 12, 3); path.close(); strokePath(c);
        line(c, 19, 3.5f, 19, 7); line(c, 17.2f, 5.2f, 20.8f, 5.2f);
    }
    private void steps(Canvas c) {
        c.save(); c.rotate(-16, 8, 8.5f);
        c.drawRoundRect(new RectF(5.8f, 4.5f, 10.2f, 12.2f), 2.2f, 2.2f, paint); c.restore();
        c.save(); c.rotate(-16, 16, 15.5f);
        c.drawRoundRect(new RectF(13.8f, 11.8f, 18.2f, 19.5f), 2.2f, 2.2f, paint); c.restore();
        dot(c, 7.2f, 3.2f, 0.9f); dot(c, 16.8f, 10.5f, 0.9f);
    }
    private void heart(Canvas c) {
        path.moveTo(12, 20); path.cubicTo(9.5f, 17.8f, 4, 13.8f, 4, 9);
        path.cubicTo(4, 4.5f, 9.8f, 3.5f, 12, 7.2f);
        path.cubicTo(14.2f, 3.5f, 20, 4.5f, 20, 9);
        path.cubicTo(20, 13.8f, 14.5f, 17.8f, 12, 20); path.close(); strokePath(c);
    }
    private void drop(Canvas c) {
        path.moveTo(12, 3.5f); path.cubicTo(10, 7.5f, 6, 11.2f, 6, 15);
        path.cubicTo(6, 21.5f, 18, 21.5f, 18, 15);
        path.cubicTo(18, 11.2f, 14, 7.5f, 12, 3.5f); path.close(); strokePath(c);
        if (!filled) {
            path.moveTo(9.2f, 15.8f); path.cubicTo(9.5f, 17.5f, 11, 18.2f, 12.8f, 17.8f);
            c.drawPath(path, paint); path.reset();
        }
    }
    private void thermometer(Canvas c) {
        c.drawRoundRect(new RectF(9.5f, 3.5f, 14.5f, 16.5f), 2.5f, 2.5f, paint);
        circle(c, 12, 17, 3.6f); line(c, 12, 8.5f, 12, 17); dot(c, 12, 17, 1.6f);
    }
    private void stress(Canvas c) {
        path.moveTo(13, 3); path.lineTo(6.5f, 13); path.lineTo(11.5f, 13);
        path.lineTo(10.5f, 21); path.lineTo(17.5f, 10.5f); path.lineTo(12.5f, 10.5f); path.close(); strokePath(c);
    }
    private void pulse(Canvas c) {
        path.moveTo(3, 13); path.lineTo(7, 13); path.lineTo(9.5f, 6.5f);
        path.lineTo(13, 18); path.lineTo(16, 10); path.lineTo(18, 13); path.lineTo(21, 13);
        c.drawPath(path, paint); path.reset();
    }
    private void sleep(Canvas c) {
        path.moveTo(19, 15); path.cubicTo(14, 16, 9, 12, 9, 7);
        path.cubicTo(9, 5, 10, 4, 11, 3); path.cubicTo(5, 4, 3, 9, 5, 14);
        path.cubicTo(7, 20, 15, 22, 19, 15); path.close(); strokePath(c);
    }
    private void scale(Canvas c) {
        c.drawRoundRect(new RectF(4, 3.5f, 20, 20.5f), 4, 4, paint);
        c.drawRoundRect(new RectF(8, 6.5f, 16, 10.5f), 1.6f, 1.6f, paint);
        line(c, 12, 10.5f, 13.8f, 8);
        dot(c, 8.5f, 16.5f, 0.9f); dot(c, 15.5f, 16.5f, 0.9f);
    }
    private void percent(Canvas c) {
        circle(c, 7.2f, 7.2f, 2.3f); circle(c, 16.8f, 16.8f, 2.3f); line(c, 6, 18.5f, 18, 5.5f);
    }
    private void gauge(Canvas c) {
        c.drawArc(new RectF(4, 6, 20, 22), 180, 180, false, paint);
        line(c, 12, 15, 16.5f, 10.5f); dot(c, 12, 15, 1.3f);
    }
    private void dumbbell(Canvas c) {
        line(c, 7, 12, 17, 12);
        c.drawRoundRect(new RectF(3.5f, 8.5f, 6.2f, 15.5f), 1, 1, paint);
        c.drawRoundRect(new RectF(7, 6.5f, 9.8f, 17.5f), 1, 1, paint);
        c.drawRoundRect(new RectF(14.2f, 6.5f, 17, 17.5f), 1, 1, paint);
        c.drawRoundRect(new RectF(17.8f, 8.5f, 20.5f, 15.5f), 1, 1, paint);
    }
    private void visceral(Canvas c) { circle(c, 12, 12, 8); circle(c, 12, 12, 4); dot(c, 12, 12, 1.2f); }
    private void flame(Canvas c) {
        path.moveTo(12, 3); path.cubicTo(14, 8, 19, 9, 18, 15);
        path.cubicTo(17, 21.5f, 7, 21.5f, 6, 15); path.cubicTo(5, 11, 9, 8, 10, 5);
        path.cubicTo(11, 9, 10, 12, 12, 13); path.cubicTo(15, 10, 13, 6, 12, 3); path.close(); strokePath(c);
    }
    private void ring(Canvas c) {
        circle(c, 12, 12.5f, 7.5f);
        circle(c, 12, 12.5f, 4.2f);
        line(c, 9.5f, 4.5f, 14.5f, 4.5f);
    }
    private void target(Canvas c) { circle(c, 12, 12, 8); circle(c, 12, 12, 4.2f); dot(c, 12, 12, 1.4f); }
    private void fullscreen(Canvas c) {
        path.moveTo(4, 9); path.lineTo(4, 4); path.lineTo(9, 4);
        path.moveTo(15, 4); path.lineTo(20, 4); path.lineTo(20, 9);
        path.moveTo(20, 15); path.lineTo(20, 20); path.lineTo(15, 20);
        path.moveTo(9, 20); path.lineTo(4, 20); path.lineTo(4, 15);
        c.drawPath(path, paint); path.reset();
    }
    private void calendar(Canvas c) {
        c.drawRoundRect(new RectF(4, 5.5f, 20, 20), 3, 3, paint);
        line(c, 4, 10, 20, 10);
        line(c, 8.5f, 3.5f, 8.5f, 7);
        line(c, 15.5f, 3.5f, 15.5f, 7);
        dot(c, 9, 14, 1f); dot(c, 12, 14, 1f); dot(c, 15, 14, 1f);
        dot(c, 9, 17, 1f); dot(c, 12, 17, 1f);
    }
    private void settings(Canvas c) {
        circle(c, 12, 12, 3.2f);
        circle(c, 12, 12, 7.2f);
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3.0;
            line(c, (float) (12 + Math.cos(a) * 7.2), (float) (12 + Math.sin(a) * 7.2),
                    (float) (12 + Math.cos(a) * 9.5), (float) (12 + Math.sin(a) * 9.5));
        }
    }
    private void lock(Canvas c) {
        c.drawRoundRect(new RectF(5.5f, 10.5f, 18.5f, 20), 3, 3, paint);
        c.drawArc(new RectF(8, 4.5f, 16, 13.5f), 180, 180, false, paint);
        dot(c, 12, 15.2f, 1.3f);
    }
    private void profile(Canvas c) {
        circle(c, 12, 8.5f, 3.5f);
        c.drawArc(new RectF(5, 14, 19, 24), 195, 150, false, paint);
    }
    private void alarm(Canvas c) {
        circle(c, 12, 13, 7);
        line(c, 12, 9.5f, 12, 13); line(c, 12, 13, 14.8f, 14.5f);
        line(c, 5.5f, 5, 8.5f, 7); line(c, 18.5f, 5, 15.5f, 7);
    }
    private void gesture(Canvas c) {
        circle(c, 12, 12, 3.5f);
        c.drawArc(new RectF(5, 5, 19, 19), -45, 90, false, paint);
        c.drawArc(new RectF(5, 5, 19, 19), 135, 90, false, paint);
    }
    private void theme(Canvas c) {
        circle(c, 12, 12, 7.5f);
        path.moveTo(12, 4.5f); path.arcTo(new RectF(4.5f, 4.5f, 19.5f, 19.5f), -90, 180); path.close();
        Paint.Style old = paint.getStyle();
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(path, paint);
        paint.setStyle(old);
        path.reset();
    }
    private void check(Canvas c) {
        path.moveTo(5.5f, 12.5f); path.lineTo(10, 17); path.lineTo(18.5f, 7.5f);
        c.drawPath(path, paint); path.reset();
    }
}
