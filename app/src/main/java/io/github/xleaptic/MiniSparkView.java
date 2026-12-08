package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * Lightweight inline mini-visualizations embedded inside Summary and Body cards:
 * gives every metric card Apple Health's unmistakable visual signature.
 */
final class MiniSparkView extends View {
    enum Kind { HEART_RANGE, SLEEP_STAGES, STEPS_BARS, SPO2_DOTS, HRV_CURVE, STRESS_BAND, TEMP_DELTA, WEIGHT_SPARK }

    private final Kind kind;
    private final List<Sample> samples;
    private final ThemeTokens t;
    private final int accent;
    private final Double refValue;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    MiniSparkView(Context ctx, ThemeTokens t, Kind kind, List<Sample> samples, int accent, Double refValue) {
        super(ctx);
        this.t = t;
        this.kind = kind;
        this.samples = samples;
        this.accent = accent;
        this.refValue = refValue;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (samples == null || samples.isEmpty()) {
            drawEmptyPlaceholder(c, w, h);
            return;
        }
        switch (kind) {
            case HEART_RANGE: drawHeartRange(c, w, h); break;
            case SLEEP_STAGES: drawSleepStages(c, w, h); break;
            case STEPS_BARS: drawStepsBars(c, w, h); break;
            case SPO2_DOTS: drawSpo2Dots(c, w, h); break;
            case HRV_CURVE:
            case WEIGHT_SPARK: drawSmoothCurve(c, w, h); break;
            case STRESS_BAND: drawStressBand(c, w, h); break;
            case TEMP_DELTA: drawTempDelta(c, w, h); break;
        }
    }

    private void drawEmptyPlaceholder(Canvas c, float w, float h) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ThemeTokens.withAlpha(t.inkSubtle, t.dark ? 45 : 35));
        int cols = 10;
        float gap = dp(4);
        float bw = Math.max(dp(2.5f), (w - gap * (cols - 1)) / cols);
        for (int i = 0; i < cols; i++) {
            float bh = dp(4 + (i % 3) * 3);
            float x = i * (bw + gap);
            c.drawRoundRect(new RectF(x, h - bh, x + bw, h), bw / 2f, bw / 2f, paint);
        }
    }

    private void drawHeartRange(Canvas c, float w, float h) {
        int buckets = 12;
        float[] minB = new float[buckets];
        float[] maxB = new float[buckets];
        boolean[] has = new boolean[buckets];
        float gMin = Float.MAX_VALUE, gMax = -Float.MAX_VALUE;

        ZoneId zone = ZoneId.systemDefault();
        for (Sample s : samples) {
            int hour = Instant.ofEpochMilli(s.startMillis).atZone(zone).getHour();
            int b = Math.min(buckets - 1, hour / 2);
            float v = (float) s.value;
            if (!has[b]) { minB[b] = maxB[b] = v; has[b] = true; }
            else { minB[b] = Math.min(minB[b], v); maxB[b] = Math.max(maxB[b], v); }
            gMin = Math.min(gMin, v); gMax = Math.max(gMax, v);
        }
        float pad = Math.max(6f, (gMax - gMin) * 0.15f);
        gMin -= pad; gMax += pad;
        float span = Math.max(1f, gMax - gMin);

        // Resting HR dashed line if available
        if (refValue != null) {
            float ry = h - (float) ((refValue - gMin) / span) * (h - dp(4)) - dp(2);
            ry = Math.max(dp(2), Math.min(h - dp(2), ry));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(0.8f));
            paint.setColor(ThemeTokens.withAlpha(t.inkMuted, 90));
            paint.setPathEffect(new DashPathEffect(new float[]{dp(2), dp(2)}, 0));
            c.drawLine(0, ry, w, ry, paint);
            paint.setPathEffect(null);
        }

        paint.setStyle(Paint.Style.FILL);
        float slot = w / buckets;
        float bw = Math.min(dp(5.5f), slot * 0.56f);
        for (int i = 0; i < buckets; i++) {
            float cx = slot * (i + 0.5f);
            if (!has[i]) {
                paint.setColor(ThemeTokens.withAlpha(accent, 34));
                c.drawCircle(cx, h - dp(4), dp(1.5f), paint);
                continue;
            }
            float yTop = h - ((maxB[i] - gMin) / span) * (h - dp(6)) - dp(3);
            float yBot = h - ((minB[i] - gMin) / span) * (h - dp(6)) - dp(3);
            if (yBot - yTop < bw) {
                float mid = (yTop + yBot) / 2f;
                yTop = mid - bw / 2f;
                yBot = mid + bw / 2f;
            }
            paint.setColor(accent);
            c.drawRoundRect(new RectF(cx - bw / 2f, yTop, cx + bw / 2f, yBot), bw / 2f, bw / 2f, paint);
        }
    }

    private void drawSleepStages(Canvas c, float w, float h) {
        long minT = Long.MAX_VALUE, maxT = Long.MIN_VALUE;
        for (Sample s : samples) {
            int st = (int) s.value;
            if (st < 2 || st > 5) continue;
            minT = Math.min(minT, s.startMillis);
            maxT = Math.max(maxT, Math.max(s.startMillis + 60_000L, s.endMillis));
        }
        if (maxT <= minT) { drawEmptyPlaceholder(c, w, h); return; }
        long span = maxT - minT;
        paint.setStyle(Paint.Style.FILL);
        float bandH = Math.min(dp(6), h / 5.2f);
        for (Sample s : samples) {
            int st = (int) s.value;
            if (st < 2 || st > 5) continue;
            int row = st == 5 ? 0 : st == 4 ? 1 : st == 2 ? 2 : 3;
            float cy = (row + 0.5f) * (h / 4f);
            float x1 = w * (s.startMillis - minT) / (float) span;
            float x2 = w * (Math.max(s.startMillis + 60_000L, s.endMillis) - minT) / (float) span;
            paint.setColor(st == 5 ? t.orange : st == 4 ? t.cyan : st == 2 ? t.blue : t.indigo);
            c.drawRoundRect(new RectF(x1, cy - bandH / 2f, Math.max(x1 + dp(2.5f), x2), cy + bandH / 2f),
                    dp(2.5f), dp(2.5f), paint);
        }
    }

    private void drawStepsBars(Canvas c, float w, float h) {
        int buckets = 12;
        float[] vals = new float[buckets];
        float maxV = 1f;
        ZoneId zone = ZoneId.systemDefault();
        for (Sample s : samples) {
            int hour = Instant.ofEpochMilli(s.startMillis).atZone(zone).getHour();
            int b = Math.min(buckets - 1, hour / 2);
            vals[b] += Math.max(0f, (float) s.value);
            maxV = Math.max(maxV, vals[b]);
        }
        paint.setStyle(Paint.Style.FILL);
        float slot = w / buckets;
        float bw = Math.min(dp(6), slot * 0.6f);
        for (int i = 0; i < buckets; i++) {
            float cx = slot * (i + 0.5f);
            float ratio = vals[i] / maxV;
            float bh = vals[i] > 0 ? Math.max(dp(3), ratio * (h - dp(2))) : dp(2);
            paint.setColor(vals[i] > 0 ? accent : ThemeTokens.withAlpha(accent, 42));
            c.drawRoundRect(new RectF(cx - bw / 2f, h - bh, cx + bw / 2f, h), bw / 2f, bw / 2f, paint);
        }
    }

    private void drawSpo2Dots(Canvas c, float w, float h) {
        // Shaded 95-100% healthy zone
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ThemeTokens.withAlpha(t.green, t.dark ? 28 : 22));
        c.drawRoundRect(new RectF(0, 0, w, h * 0.55f), dp(4), dp(4), paint);

        int n = Math.min(12, samples.size());
        float step = n <= 1 ? 0 : (w - dp(8)) / (n - 1);
        paint.setColor(accent);
        for (int i = 0; i < n; i++) {
            int idx = samples.size() == 1 ? 0 : (int) Math.round(i * (samples.size() - 1.0) / Math.max(1, n - 1));
            float v = (float) Math.max(90, Math.min(100, samples.get(idx).value));
            float x = dp(4) + i * step;
            float y = h - ((v - 90f) / 10f) * (h - dp(6)) - dp(3);
            c.drawCircle(x, y, dp(2.6f), paint);
        }
    }

    private void drawSmoothCurve(Canvas c, float w, float h) {
        int n = samples.size();
        float minV = Float.MAX_VALUE, maxV = -Float.MAX_VALUE;
        for (Sample s : samples) {
            minV = Math.min(minV, (float) s.value);
            maxV = Math.max(maxV, (float) s.value);
        }
        float pad = Math.max(1f, (maxV - minV) * 0.2f);
        minV -= pad; maxV += pad;
        float span = Math.max(0.01f, maxV - minV);

        if (n == 1) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accent);
            c.drawCircle(w / 2f, h / 2f, dp(3.5f), paint);
            return;
        }
        path.reset();
        float prevX = 0, prevY = 0;
        for (int i = 0; i < n; i++) {
            float x = dp(2) + (w - dp(4)) * i / (float) (n - 1);
            float y = h - dp(3) - ((float) (samples.get(i).value - minV) / span) * (h - dp(6));
            if (i == 0) path.moveTo(x, y);
            else {
                float cx = (prevX + x) / 2f;
                path.cubicTo(cx, prevY, cx, y, x, y);
            }
            prevX = x; prevY = y;
        }
        Path fill = new Path(path);
        fill.lineTo(prevX, h);
        fill.lineTo(dp(2), h);
        fill.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, 0, h,
                ThemeTokens.withAlpha(accent, t.dark ? 82 : 56),
                ThemeTokens.withAlpha(accent, 0), Shader.TileMode.CLAMP));
        c.drawPath(fill, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(accent);
        c.drawPath(path, paint);
    }

    private void drawStressBand(Canvas c, float w, float h) {
        int[] counts = new int[4]; // <30 relax, <60 normal, <80 med, >=80 high
        for (Sample s : samples) {
            double v = s.value;
            if (v < 30) counts[0]++;
            else if (v < 60) counts[1]++;
            else if (v < 80) counts[2]++;
            else counts[3]++;
        }
        int total = Math.max(1, samples.size());
        int[] cols = {t.green, t.blue, t.orange, t.red};
        float barH = dp(6);
        float y = (h - barH) / 2f;
        float x = 0;
        float gap = dp(2);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) {
            if (counts[i] == 0) continue;
            float segW = Math.max(dp(4), (w - gap * 3) * (counts[i] / (float) total));
            paint.setColor(cols[i]);
            c.drawRoundRect(new RectF(x, y, Math.min(w, x + segW), y + barH), barH / 2f, barH / 2f, paint);
            x += segW + gap;
        }
    }

    private void drawTempDelta(Canvas c, float w, float h) {
        double base = refValue != null ? refValue : 36.5;
        float midY = h / 2f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(ThemeTokens.withAlpha(t.inkSubtle, 110));
        c.drawLine(0, midY, w, midY, paint);

        int n = Math.min(10, samples.size());
        float slot = w / Math.max(1, n);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < n; i++) {
            int idx = n == 1 ? 0 : (int) Math.round(i * (samples.size() - 1.0) / (n - 1));
            float delta = (float) (samples.get(idx).value - base);
            float norm = Math.max(-1f, Math.min(1f, delta / 1.2f));
            float x = slot * (i + 0.5f);
            float y = midY - norm * (h * 0.42f);
            paint.setColor(delta >= 0 ? t.orange : t.cyan);
            float bw = dp(3.5f);
            c.drawRoundRect(new RectF(x - bw / 2f, Math.min(midY, y), x + bw / 2f, Math.max(midY, y)),
                    bw / 2f, bw / 2f, paint);
            c.drawCircle(x, y, dp(2.6f), paint);
        }
    }
}
