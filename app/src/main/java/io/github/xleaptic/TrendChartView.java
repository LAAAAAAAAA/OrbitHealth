package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A compact time-series chart with touch scrubbing and no external chart dependency. */
final class TrendChartView extends View {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private final List<Sample> data = new ArrayList<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String unit;
    private final boolean fullDay, sleep, timeOnly;
    private final LocalDate date;
    private final long rangeStart, rangeEnd;
    private float progress = 1f, minValue, maxValue, left, top, width, height;
    private long minTime, maxTime;
    private int selected = -1;

    TrendChartView(Context context, List<Sample> samples, LocalDate date, String unit, boolean fullDay, boolean sleep) {
        this(context, samples, date, unit, fullDay, sleep, false, -1, -1);
    }

    /** A workout chart whose horizontal axis is exactly the session's start and end. */
    TrendChartView(Context context, List<Sample> samples, String unit, long rangeStart, long rangeEnd) {
        this(context, samples, null, unit, false, false, true, rangeStart, rangeEnd);
    }

    private TrendChartView(Context context, List<Sample> samples, LocalDate date, String unit,
                           boolean fullDay, boolean sleep, boolean timeOnly, long rangeStart, long rangeEnd) {
        super(context);
        this.data.addAll(samples); this.data.sort(Comparator.comparingLong(s -> s.startMillis));
        this.date = date; this.unit = unit; this.fullDay = fullDay; this.sleep = sleep;
        this.timeOnly = timeOnly; this.rangeStart = rangeStart; this.rangeEnd = rangeEnd;
        line.setStrokeWidth(dp(2.5f)); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
        text.setColor(Ui.MUTED); text.setTextSize(dp(11));
        setContentDescription("时间趋势图，共 " + data.size() + " 条记录");
        if (ValueAnimator.areAnimatorsEnabled() && !data.isEmpty()) {
            progress = 0;
            ValueAnimator animator = ValueAnimator.ofFloat(0, 1);
            animator.setDuration(360); animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); }); animator.start();
        }
    }

    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        left = dp(12); top = dp(30); width = getWidth() - dp(46); height = getHeight() - dp(78);
        text.setColor(Ui.MUTED); text.setTextAlign(Paint.Align.LEFT);
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG); grid.setColor(Ui.LINE); grid.setStrokeWidth(dp(.7f));
        for (int i = 0; i <= 3; i++) {
            float y = top + height * i / 3;
            canvas.drawLine(left, y, left + width, y, grid);
        }
        if (data.isEmpty()) {
            text.setTextAlign(Paint.Align.CENTER); text.setTextSize(dp(14));
            canvas.drawText("暂无趋势数据", getWidth() / 2f, top + height / 2, text);
            text.setTextSize(dp(11));
            if (rangeEnd > rangeStart) {
                drawTimeLabels(canvas, label(rangeStart), label(rangeStart + (rangeEnd - rangeStart) / 2), label(rangeEnd));
            } else drawTimeLabels(canvas, "00:00", "12:00", "24:00");
            return;
        }
        minValue = maxValue = (float) data.get(0).value;
        minTime = maxTime = data.get(0).startMillis;
        for (Sample sample : data) {
            minValue = Math.min(minValue, (float) sample.value); maxValue = Math.max(maxValue, (float) sample.value);
            minTime = Math.min(minTime, sample.startMillis); maxTime = Math.max(maxTime, sample.startMillis);
        }
        float padding = Math.max(1f, (maxValue - minValue) * .12f);
        minValue -= padding; maxValue += padding;
        if (rangeEnd > rangeStart) {
            minTime = rangeStart; maxTime = rangeEnd;
        } else if (fullDay) {
            minTime = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            maxTime = date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1;
        } else if (minTime == maxTime) { minTime -= 30 * 60_000L; maxTime += 30 * 60_000L; }

        if (sleep) {
            drawSleep(canvas);
            drawTimeLabels(canvas, label(minTime), label(minTime + (maxTime - minTime) / 2), label(maxTime));
            if (selected >= 0) drawSelection(canvas, data.get(selected));
            return;
        }

        Path path = new Path();
        for (int i = 0; i < data.size(); i++) {
            float x = x(data.get(i).startMillis), y = y(data.get(i).value);
            if (i == 0) path.moveTo(x, y); else if (sleep) { path.lineTo(x, y(data.get(i - 1).value)); path.lineTo(x, y); }
            else path.lineTo(x, y);
        }
        int saved = canvas.save();
        canvas.clipRect(0, 0, getWidth() * progress, getHeight());
        line.setStyle(Paint.Style.FILL);
        Path fill = new Path(path); fill.lineTo(x(data.get(data.size() - 1).startMillis), top + height);
        fill.lineTo(x(data.get(0).startMillis), top + height); fill.close();
        line.setShader(new LinearGradient(0, top, 0, top + height, sleep ? 0x35e8a13a : 0x35f26b21,
                0x00f7f5ee, Shader.TileMode.CLAMP)); canvas.drawPath(fill, line);
        line.setShader(null); line.setStyle(Paint.Style.STROKE); line.setColor(sleep ? Ui.BLUE : Ui.CYAN);
        canvas.drawPath(path, line); line.setStyle(Paint.Style.FILL);
        if (data.size() == 1) {
            Sample sample = data.get(0);
            canvas.drawCircle(x(sample.startMillis), y(sample.value), dp(4.5f), line);
        }
        canvas.restoreToCount(saved);

        text.setTextAlign(Paint.Align.LEFT); text.setColor(Ui.MUTED);
        canvas.drawText(Dashboard.number(maxValue - padding), left + width + dp(6), top + dp(4), text);
        canvas.drawText(Dashboard.number(minValue + padding), left + width + dp(6), top + height, text);
        String start = label(minTime), middle = label(minTime + (maxTime - minTime) / 2), end = label(maxTime);
        drawTimeLabels(canvas, start, middle, end);
        if (selected >= 0) drawSelection(canvas, data.get(selected));
    }

    private void drawTimeLabels(Canvas canvas, String start, String middle, String end) {
        float y = top + height + dp(24); text.setColor(Ui.MUTED);
        text.setTextAlign(Paint.Align.LEFT); canvas.drawText(start, left, y, text);
        text.setTextAlign(Paint.Align.CENTER); canvas.drawText(middle, left + width / 2, y, text);
        text.setTextAlign(Paint.Align.RIGHT); canvas.drawText(end, left + width, y, text);
    }
    private String label(long time) {
        return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(fullDay || timeOnly ? TIME : DATE_TIME);
    }
    private float x(long time) { return left + width * (time - minTime) / Math.max(1f, maxTime - minTime); }
    private float y(double value) { return top + height * (1f - (float) ((value - minValue) / Math.max(.001f, maxValue - minValue))); }
    private float sleepY(int stage) {
        int row = stage == 5 ? 0 : stage == 4 ? 1 : stage == 2 ? 2 : 3;
        return top + height * (row + .5f) / 4f;
    }
    private int sleepColor(int stage) {
        if (stage == 5) return Ui.ORANGE;
        if (stage == 4) return Ui.CYAN;
        if (stage == 2) return Ui.BLUE;
        return Ui.PURPLE;
    }
    private void drawSleep(Canvas canvas) {
        int saved = canvas.save(); canvas.clipRect(0, 0, getWidth() * progress, getHeight());
        Paint bands = new Paint(Paint.ANTI_ALIAS_FLAG);
        float bandHeight = Math.min(dp(18), height / 6f);
        for (Sample sample : data) {
            int stage = (int) sample.value;
            if (stage < 2 || stage > 5) continue;
            float start = x(sample.startMillis), end = x(Math.max(sample.startMillis + 60_000L, sample.endMillis));
            float center = sleepY(stage); bands.setColor(sleepColor(stage));
            canvas.drawRoundRect(new RectF(start, center - bandHeight / 2, Math.max(start + dp(2), end),
                    center + bandHeight / 2), dp(5), dp(5), bands);
        }
        canvas.restoreToCount(saved);
    }
    private void drawSelection(Canvas canvas, Sample sample) {
        float x = x(sample.startMillis), y = sleep ? sleepY((int) sample.value) : y(sample.value);
        line.setColor(Ui.INK); line.setStrokeWidth(dp(1));
        line.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(4)}, 0));
        canvas.drawLine(x, top, x, top + height, line); line.setPathEffect(null);
        canvas.drawCircle(x, y, dp(6), line); line.setColor(sleep ? Ui.BLUE : Ui.CYAN); canvas.drawCircle(x, y, dp(3.5f), line);
        text.setColor(Ui.INK); text.setTextAlign(x > left + width * .68f ? Paint.Align.RIGHT : Paint.Align.LEFT);
        String value = sleep ? Dashboard.stage(sample.value) : Dashboard.number(sample.value) + (unit.isEmpty() ? "" : " " + unit);
        canvas.drawText(value + " · " + Instant.ofEpochMilli(sample.startMillis).atZone(ZoneId.systemDefault()).format(TIME),
                x + (x > left + width * .68f ? -dp(8) : dp(8)), top - dp(10), text);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (data.isEmpty()) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float target = event.getX(); int nearest = 0; float distance = Float.MAX_VALUE;
            for (int i = 0; i < data.size(); i++) {
                float current = Math.abs(x(data.get(i).startMillis) - target);
                if (current < distance) { distance = current; nearest = i; }
            }
            selected = nearest; invalidate(); return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) { performClick(); return true; }
        return true;
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
