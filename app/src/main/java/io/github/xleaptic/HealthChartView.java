package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Apple Health-inspired multi-mode interactive Canvas chart engine.
 * Supports range capsules (HR/SpO2), 4-layer sleep hypnogram with stage connectors,
 * rounded bar charts (Steps/Stress/Monthly Body), smooth Bezier curves with baseline bands (HRV/Weight),
 * zero-centered temperature deviation lollipops, and 5-zone workout heart-rate charts.
 */
final class HealthChartView extends View {
    enum Mode {
        RANGE_CAPSULE,
        SLEEP_HYPNOGRAM,
        BAR,
        STRESS_BAR,
        SPO2_CAPSULE,
        SMOOTH_AREA,
        TEMP_DEVIATION,
        WORKOUT_ZONES
    }

    static final class Bucket {
        final float xNorm;          // 0..1 normalized horizontal position
        final float xEndNorm;       // for sleep segments (start..end)
        final double min;
        final double max;
        final double value;         // primary value (mean, total, stage 2..5, or reading)
        final String timeLabel;     // e.g. "14:00–15:00" or "12月5日"
        final String valueLabel;    // formatted display readout for scrub header
        final boolean breakBefore;  // workout discontinuity: never interpolate across a data gap

        Bucket(float xNorm, double value, String timeLabel, String valueLabel) {
            this(xNorm, xNorm, value, value, value, timeLabel, valueLabel, false);
        }

        Bucket(float xNorm, double value, String timeLabel, String valueLabel, boolean breakBefore) {
            this(xNorm, xNorm, value, value, value, timeLabel, valueLabel, breakBefore);
        }

        Bucket(float xNorm, float xEndNorm, double min, double max, double value,
               String timeLabel, String valueLabel) {
            this(xNorm, xEndNorm, min, max, value, timeLabel, valueLabel, false);
        }

        private Bucket(float xNorm, float xEndNorm, double min, double max, double value,
                       String timeLabel, String valueLabel, boolean breakBefore) {
            this.xNorm = xNorm;
            this.xEndNorm = xEndNorm;
            this.min = min;
            this.max = max;
            this.value = value;
            this.timeLabel = timeLabel;
            this.valueLabel = valueLabel;
            this.breakBefore = breakBefore;
        }
    }

    interface OnScrubListener {
        /** Called with the hovered bucket during touch, or null when finger lifts. */
        void onScrub(Bucket bucket);
    }

    private final ThemeTokens t;
    private final Mode mode;
    private final int accent;
    private final String unit;
    private final List<Bucket> buckets = new ArrayList<>();
    private final String[] xLabels;
    private final Double refLine;       // e.g. resting HR, daily step goal, or temp baseline
    private final String refLineLabel;
    private final Double bandLow;       // e.g. HRV baseline low or SpO2 95%
    private final Double bandHigh;      // e.g. HRV baseline high or SpO2 100%
    private final int maxHeartRate;     // for WORKOUT_ZONES 5-zone shading
    private final OnScrubListener scrubListener;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private float progress = 1f;
    private float left, top, plotW, plotH;
    private float minY, maxY;
    private int selected = -1;
    private ValueAnimator animator;

    HealthChartView(Context ctx, ThemeTokens t, Mode mode, int accent, String unit,
                    List<Bucket> data, String[] xLabels,
                    Double refLine, String refLineLabel,
                    Double bandLow, Double bandHigh, int maxHeartRate,
                    OnScrubListener scrubListener) {
        super(ctx);
        this.t = t;
        this.mode = mode;
        this.accent = accent;
        this.unit = unit == null ? "" : unit;
        if (data != null) this.buckets.addAll(data);
        this.xLabels = xLabels != null && xLabels.length >= 2 ? xLabels : new String[]{"00:00", "12:00", "24:00"};
        this.refLine = refLine;
        this.refLineLabel = refLineLabel;
        this.bandLow = bandLow;
        this.bandHigh = bandHigh;
        this.maxHeartRate = maxHeartRate;
        this.scrubListener = scrubListener;

        gridPaint.setColor(t.divider);
        gridPaint.setStrokeWidth(dp(0.75f));
        textPaint.setColor(t.inkSubtle);
        textPaint.setTextSize(dp(10.5f));
        textPaint.setFontFeatureSettings("tnum");

        setContentDescription("健康趋势图，共 " + this.buckets.size() + " 项数据");
        if (ValueAnimator.areAnimatorsEnabled() && !this.buckets.isEmpty()) {
            progress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(420);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        left = dp(8);
        top = dp(18);
        plotW = w - dp(48);
        plotH = h - dp(46);

        // Horizontal subtle grid lines
        for (int i = 0; i <= 3; i++) {
            float y = top + plotH * i / 3f;
            c.drawLine(left, y, left + plotW, y, gridPaint);
        }

        if (buckets.isEmpty()) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(t.inkMuted);
            textPaint.setTextSize(dp(13.5f));
            c.drawText("该时间段暂无数据", left + plotW / 2f, top + plotH / 2f, textPaint);
            textPaint.setTextSize(dp(10.5f));
            drawXLabels(c);
            return;
        }

        if (mode == Mode.SLEEP_HYPNOGRAM) {
            drawSleepHypnogram(c);
            drawXLabels(c);
            if (selected >= 0 && selected < buckets.size()) drawScrubOverlay(c, buckets.get(selected));
            return;
        }

        computeYBounds();

        // Optional background zone bands
        if (mode == Mode.WORKOUT_ZONES && maxHeartRate > 0) {
            drawWorkoutZoneBands(c);
        } else if (bandLow != null && bandHigh != null) {
            float yHigh = mapY(bandHigh);
            float yLow = mapY(bandLow);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            int bandColor = mode == Mode.SPO2_CAPSULE ? t.green : accent;
            paint.setColor(ThemeTokens.withAlpha(bandColor, t.dark ? 26 : 20));
            c.drawRoundRect(new RectF(left, Math.max(top, yHigh), left + plotW, Math.min(top + plotH, yLow)),
                    dp(6), dp(6), paint);
        }

        // Optional reference dashed line (resting HR, daily goal, or zero baseline)
        if (refLine != null) {
            float ry = mapY(refLine);
            if (ry >= top && ry <= top + plotH) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1f));
                paint.setColor(ThemeTokens.withAlpha(mode == Mode.TEMP_DEVIATION ? t.inkMuted : t.cyan, 145));
                paint.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(3)}, 0));
                c.drawLine(left, ry, left + plotW, ry, paint);
                paint.setPathEffect(null);
                if (refLineLabel != null && !refLineLabel.isEmpty()) {
                    textPaint.setTextAlign(Paint.Align.LEFT);
                    textPaint.setColor(mode == Mode.TEMP_DEVIATION ? t.inkMuted : t.cyan);
                    c.drawText(refLineLabel, left + dp(4), Math.max(top + dp(11), ry - dp(4)), textPaint);
                }
            }
        }

        int saved = c.save();
        c.clipRect(0, 0, getWidth() * progress, getHeight());
        switch (mode) {
            case RANGE_CAPSULE:
            case SPO2_CAPSULE:
                drawRangeCapsules(c);
                break;
            case BAR:
            case STRESS_BAR:
                drawBars(c);
                break;
            case TEMP_DEVIATION:
                drawTempDeviation(c);
                break;
            case SMOOTH_AREA:
            case WORKOUT_ZONES:
                drawSmoothArea(c);
                break;
            default:
                break;
        }
        c.restoreToCount(saved);

        drawYLabels(c);
        drawXLabels(c);
        if (selected >= 0 && selected < buckets.size()) {
            drawScrubOverlay(c, buckets.get(selected));
        }
    }

    private void computeYBounds() {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (Bucket b : buckets) {
            lo = Math.min(lo, b.min);
            hi = Math.max(hi, b.max);
        }
        if (mode == Mode.BAR || mode == Mode.STRESS_BAR) {
            lo = 0;
            if (refLine != null) hi = Math.max(hi, refLine * 1.08);
            hi = Math.max(hi * 1.12, mode == Mode.STRESS_BAR ? 100 : 10);
        } else if (mode == Mode.SPO2_CAPSULE) {
            lo = Math.min(90, lo - 2);
            hi = 100;
        } else if (mode == Mode.TEMP_DEVIATION && refLine != null) {
            double maxDev = Math.max(0.6, Math.max(Math.abs(hi - refLine), Math.abs(lo - refLine)) * 1.25);
            lo = refLine - maxDev;
            hi = refLine + maxDev;
        } else {
            if (refLine != null) { lo = Math.min(lo, refLine); hi = Math.max(hi, refLine); }
            if (bandLow != null) lo = Math.min(lo, bandLow);
            if (bandHigh != null) hi = Math.max(hi, bandHigh);
            double pad = Math.max(mode == Mode.RANGE_CAPSULE ? 6.0 : 1.0, (hi - lo) * 0.16);
            lo -= pad;
            hi += pad;
        }
        minY = (float) lo;
        maxY = (float) hi;
    }

    private float mapX(float norm) {
        return left + dp(8) + (plotW - dp(16)) * Math.max(0f, Math.min(1f, norm));
    }

    private float mapY(double val) {
        float span = Math.max(0.001f, maxY - minY);
        return top + plotH * (1f - (float) ((val - minY) / span));
    }

    private float minBucketSpacing() {
        float minDx = Float.MAX_VALUE;
        for (int i = 1; i < buckets.size(); i++) {
            float dx = Math.abs(mapX(buckets.get(i).xNorm) - mapX(buckets.get(i - 1).xNorm));
            if (dx > 0.5f && dx < minDx) minDx = dx;
        }
        return minDx;
    }

    private void drawRangeCapsules(Canvas c) {
        int n = Math.max(1, buckets.size());
        float maxW = Math.min(dp(11f), (plotW / Math.max(8, n)) * 0.56f);
        float minDx = minBucketSpacing();
        if (minDx < Float.MAX_VALUE) maxW = Math.min(maxW, minDx * 0.60f);
        float bw = Math.max(dp(4.5f), maxW);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            float cx = mapX(b.xNorm);
            float yTop = mapY(b.max);
            float yBot = mapY(b.min);
            if (yBot - yTop < bw) {
                float mid = (yTop + yBot) / 2f;
                yTop = mid - bw / 2f;
                yBot = mid + bw / 2f;
            }
            boolean dimmed = selected >= 0 && selected != i;
            paint.setColor(dimmed ? ThemeTokens.withAlpha(accent, t.dark ? 95 : 80) : accent);
            c.drawRoundRect(new RectF(cx - bw / 2f, yTop, cx + bw / 2f, yBot), bw / 2f, bw / 2f, paint);
        }
    }

    private void drawBars(Canvas c) {
        int n = Math.max(1, buckets.size());
        float maxW = Math.min(dp(18f), (plotW / Math.max(7, n)) * 0.58f);
        float minDx = minBucketSpacing();
        if (minDx < Float.MAX_VALUE) maxW = Math.min(maxW, minDx * 0.62f);
        float bw = Math.max(dp(4f), maxW);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            float cx = mapX(b.xNorm);
            float yTop = mapY(b.value);
            float yBot = top + plotH;
            int col = mode == Mode.STRESS_BAR ? stressColor(b.value) : accent;
            boolean dimmed = selected >= 0 && selected != i;
            paint.setColor(dimmed ? ThemeTokens.withAlpha(col, t.dark ? 90 : 75) : col);
            float r = Math.min(bw / 2f, dp(6));
            c.drawRoundRect(new RectF(cx - bw / 2f, Math.min(yTop, yBot - dp(3)), cx + bw / 2f, yBot), r, r, paint);
        }
    }

    private int stressColor(double v) {
        if (v < 30) return t.green;
        if (v < 60) return t.blue;
        if (v < 80) return t.orange;
        return t.red;
    }

    private void drawTempDeviation(Canvas c) {
        double base = refLine != null ? refLine : 36.5;
        float midY = mapY(base);
        float bw = Math.max(dp(4.5f), Math.min(dp(10f), (plotW / Math.max(8, buckets.size())) * 0.45f));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            float cx = mapX(b.xNorm);
            float y = mapY(b.value);
            int col = b.value >= base ? t.orange : t.cyan;
            boolean dimmed = selected >= 0 && selected != i;
            paint.setColor(dimmed ? ThemeTokens.withAlpha(col, 95) : col);
            c.drawRoundRect(new RectF(cx - bw / 2f, Math.min(midY, y), cx + bw / 2f, Math.max(midY, y)),
                    bw / 2f, bw / 2f, paint);
            c.drawCircle(cx, y, dp(4f), paint);
        }
    }

    private void drawSmoothArea(Canvas c) {
        if (buckets.size() == 1) {
            Bucket b = buckets.get(0);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(accent);
            c.drawCircle(mapX(b.xNorm), mapY(b.value), dp(5.5f), paint);
            return;
        }
        path.reset();
        boolean hasBreaks = false;
        for (Bucket bucket : buckets) if (bucket.breakBefore) { hasBreaks = true; break; }
        float prevX = 0, prevY = 0;
        for (int i = 0; i < buckets.size(); i++) {
            float x = mapX(buckets.get(i).xNorm);
            float y = mapY(buckets.get(i).value);
            if (i == 0 || (mode == Mode.WORKOUT_ZONES && buckets.get(i).breakBefore)) path.moveTo(x, y);
            else {
                float cx = (prevX + x) / 2f;
                path.cubicTo(cx, prevY, cx, y, x, y);
            }
            prevX = x; prevY = y;
        }
        if (!hasBreaks) {
            Path fill = new Path(path);
            fill.lineTo(prevX, top + plotH);
            fill.lineTo(mapX(buckets.get(0).xNorm), top + plotH);
            fill.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, top, 0, top + plotH,
                    ThemeTokens.withAlpha(accent, t.dark ? 88 : 58),
                    ThemeTokens.withAlpha(accent, 0), Shader.TileMode.CLAMP));
            c.drawPath(fill, paint);
            paint.setShader(null);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.6f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(accent);
        c.drawPath(path, paint);

        if (buckets.size() <= 14) {
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < buckets.size(); i++) {
                float x = mapX(buckets.get(i).xNorm);
                float y = mapY(buckets.get(i).value);
                paint.setColor(t.bgSurface);
                c.drawCircle(x, y, dp(4f), paint);
                paint.setColor(accent);
                c.drawCircle(x, y, dp(2.7f), paint);
            }
        }
    }

    private void drawWorkoutZoneBands(Canvas c) {
        int[] zoneColors = {t.cyan, t.green, t.orange, t.red, t.purple};
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        for (int i = 0; i < WorkoutMath.ZONE_LOW.length; i++) {
            double lo = maxHeartRate * WorkoutMath.ZONE_LOW[i] / 100.0;
            double hi = maxHeartRate * (i == 4 ? 1.05 : WorkoutMath.ZONE_HIGH[i] / 100.0);
            float yTop = Math.max(top, mapY(hi));
            float yBot = Math.min(top + plotH, mapY(lo));
            if (yBot > yTop) {
                paint.setColor(ThemeTokens.withAlpha(zoneColors[i], t.dark ? 22 : 16));
                c.drawRect(left, yTop, left + plotW, yBot, paint);
            }
        }
    }

    private float sleepRowY(int stage) {
        int row = stage == 5 ? 0 : stage == 4 ? 1 : stage == 2 ? 2 : 3;
        return top + plotH * (row + 0.5f) / 4f;
    }

    private int sleepStageColor(int stage) {
        if (stage == 5) return t.orange;
        if (stage == 4) return t.cyan;
        if (stage == 2) return t.blue;
        return t.indigo;
    }

    private void drawSleepHypnogram(Canvas c) {
        String[] stageLabels = {"清醒", "REM", "浅睡", "深睡"};
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(t.inkSubtle);
        for (int r = 0; r < 4; r++) {
            float cy = top + plotH * (r + 0.5f) / 4f;
            c.drawText(stageLabels[r], left + plotW + dp(6), cy + dp(4), textPaint);
        }

        int saved = c.save();
        c.clipRect(0, 0, getWidth() * progress, getHeight());
        float bandH = Math.min(dp(18), plotH / 5.4f);

        // Translucent vertical transition connectors between adjacent sleep stages
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i + 1 < buckets.size(); i++) {
            Bucket a = buckets.get(i), b = buckets.get(i + 1);
            int stA = (int) a.value, stB = (int) b.value;
            if (stA == stB || stA < 2 || stB < 2) continue;
            float x = mapX(a.xEndNorm);
            if (Math.abs(mapX(b.xNorm) - x) > dp(14)) continue;
            float y1 = sleepRowY(stA), y2 = sleepRowY(stB);
            paint.setShader(new LinearGradient(x, Math.min(y1, y2), x, Math.max(y1, y2),
                    ThemeTokens.withAlpha(sleepStageColor(y1 < y2 ? stA : stB), t.dark ? 90 : 70),
                    ThemeTokens.withAlpha(sleepStageColor(y1 < y2 ? stB : stA), t.dark ? 90 : 70),
                    Shader.TileMode.CLAMP));
            c.drawRect(x - dp(1.2f), Math.min(y1, y2), x + dp(1.2f), Math.max(y1, y2), paint);
        }
        paint.setShader(null);

        // Stage bars
        for (int i = 0; i < buckets.size(); i++) {
            Bucket b = buckets.get(i);
            int st = (int) b.value;
            if (st < 2 || st > 5) continue;
            float x1 = mapX(b.xNorm);
            float x2 = Math.max(x1 + dp(3.5f), mapX(b.xEndNorm));
            float cy = sleepRowY(st);
            int col = sleepStageColor(st);
            boolean dimmed = selected >= 0 && selected != i;
            paint.setColor(dimmed ? ThemeTokens.withAlpha(col, 95) : col);
            c.drawRoundRect(new RectF(x1, cy - bandH / 2f, x2, cy + bandH / 2f), dp(5), dp(5), paint);
        }
        c.restoreToCount(saved);
    }

    private void drawYLabels(Canvas c) {
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(t.inkSubtle);
        float rx = left + plotW + dp(6);
        for (int i = 0; i <= 3; i++) {
            float y = top + plotH * i / 3f;
            double v = maxY - (maxY - minY) * (i / 3.0);
            String label;
            if (mode == Mode.TEMP_DEVIATION && refLine != null) {
                double delta = v - refLine;
                label = Math.abs(delta) < 0.05 ? "0" : String.format(Locale.ROOT, "%+.1f", delta);
            } else if (v >= 1000) {
                label = String.format(Locale.ROOT, "%.1fk", v / 1000.0);
            } else if (maxY - minY >= 15f || mode == Mode.BAR || mode == Mode.STRESS_BAR || mode == Mode.RANGE_CAPSULE) {
                label = String.valueOf(Math.round(v));
            } else {
                label = Dashboard.number(Math.round(v * 10.0) / 10.0);
            }
            c.drawText(label, rx, y + dp(3.5f), textPaint);
        }
    }

    private void drawXLabels(Canvas c) {
        float y = top + plotH + dp(20);
        textPaint.setColor(t.inkSubtle);
        if (xLabels.length == 2) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            c.drawText(xLabels[0], left, y, textPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            c.drawText(xLabels[1], left + plotW, y, textPaint);
        } else {
            textPaint.setTextAlign(Paint.Align.LEFT);
            c.drawText(xLabels[0], left, y, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
            c.drawText(xLabels[xLabels.length / 2], left + plotW / 2f, y, textPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            c.drawText(xLabels[xLabels.length - 1], left + plotW, y, textPaint);
        }
    }

    private void drawScrubOverlay(Canvas c, Bucket b) {
        float cx = mode == Mode.SLEEP_HYPNOGRAM ? mapX((b.xNorm + b.xEndNorm) / 2f) : mapX(b.xNorm);
        float cy = mode == Mode.SLEEP_HYPNOGRAM ? sleepRowY((int) b.value) : mapY(b.max);

        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(t.ink);
        paint.setPathEffect(new DashPathEffect(new float[]{dp(3), dp(3)}, 0));
        c.drawLine(cx, top, cx, top + plotH, paint);
        paint.setPathEffect(null);

        paint.setStyle(Paint.Style.FILL);
        int dotCol = mode == Mode.SLEEP_HYPNOGRAM ? sleepStageColor((int) b.value)
                : mode == Mode.STRESS_BAR ? stressColor(b.value) : accent;
        paint.setColor(ThemeTokens.withAlpha(dotCol, 70));
        c.drawCircle(cx, cy, dp(9f), paint);
        paint.setColor(0xffffffff);
        c.drawCircle(cx, cy, dp(5.2f), paint);
        paint.setColor(dotCol);
        c.drawCircle(cx, cy, dp(3.4f), paint);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (buckets.isEmpty()) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            float tx = event.getX();
            int nearest = 0;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < buckets.size(); i++) {
                Bucket b = buckets.get(i);
                float bx = mode == Mode.SLEEP_HYPNOGRAM ? mapX((b.xNorm + b.xEndNorm) / 2f) : mapX(b.xNorm);
                float d = Math.abs(bx - tx);
                if (d < bestDist) { bestDist = d; nearest = i; }
            }
            if (nearest != selected) {
                selected = nearest;
                if (ThemeTokens.hapticsEnabled(getContext())) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                if (scrubListener != null) scrubListener.onScrub(buckets.get(selected));
                invalidate();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            selected = -1;
            if (scrubListener != null) scrubListener.onScrub(null);
            invalidate();
            if (action == MotionEvent.ACTION_UP) performClick();
            return true;
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
}
