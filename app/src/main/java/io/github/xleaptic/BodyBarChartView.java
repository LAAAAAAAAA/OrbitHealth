package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/** Daily averages within one month, drawn as separate bars with empty days left blank. */
final class BodyBarChartView extends View {
    private final List<Sample> data;
    private final YearMonth month;
    private final String unit;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float left, top, width, height, min, max;
    private int selected = -1;

    BodyBarChartView(Context context, List<Sample> data, YearMonth month, String unit) {
        super(context); this.data = data; this.month = month; this.unit = unit;
        text.setColor(Ui.MUTED); text.setTextSize(dp(11));
        setContentDescription(month + " 每日均值柱状图，共 " + data.size() + " 天有数据");
    }
    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        left = dp(12); top = dp(32); width = getWidth() - dp(48); height = getHeight() - dp(80);
        text.setColor(Ui.MUTED); text.setTextAlign(Paint.Align.LEFT);
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG); grid.setColor(Ui.LINE); grid.setStrokeWidth(dp(.7f));
        for (int i = 0; i <= 3; i++) {
            float y = top + height * i / 3; canvas.drawLine(left, y, left + width, y, grid);
        }
        if (data.isEmpty()) {
            text.setTextAlign(Paint.Align.CENTER); text.setTextSize(dp(14));
            canvas.drawText("本月暂无数据", getWidth() / 2f, top + height / 2, text);
            text.setTextSize(dp(11)); labels(canvas); return;
        }
        min = max = (float) data.get(0).value;
        for (Sample item : data) { min = Math.min(min, (float) item.value); max = Math.max(max, (float) item.value); }
        float padding = Math.max(1f, (max - min) * .15f); min -= padding; max += padding;
        paint.setColor(Ui.CYAN);
        float slot = width / month.lengthOfMonth();
        for (Sample item : data) {
            int day = day(item); float center = left + slot * (day - .5f);
            float barWidth = Math.max(dp(3), Math.min(dp(18), slot * .58f));
            float y = y(item.value);
            canvas.drawRoundRect(new RectF(center - barWidth / 2, y, center + barWidth / 2, top + height),
                    barWidth / 2, barWidth / 2, paint);
        }
        text.setTextAlign(Paint.Align.LEFT); canvas.drawText(Dashboard.number(max - padding), left + width + dp(5), top + dp(4), text);
        canvas.drawText(Dashboard.number(min + padding), left + width + dp(5), top + height, text);
        labels(canvas);
        if (selected >= 0 && selected < data.size()) {
            Sample item = data.get(selected); int day = day(item); float x = left + slot * (day - .5f), y = y(item.value);
            paint.setColor(Ui.INK); canvas.drawCircle(x, y, dp(5), paint);
            text.setColor(Ui.INK); text.setTextAlign(x > left + width * .65f ? Paint.Align.RIGHT : Paint.Align.LEFT);
            canvas.drawText(month.getMonthValue() + "月" + day + "日 · " + Dashboard.number(item.value)
                    + (unit.isEmpty() ? "" : " " + unit), x + (x > left + width * .65f ? -dp(7) : dp(7)), top - dp(10), text);
        }
    }
    private void labels(Canvas canvas) {
        float y = top + height + dp(24); text.setColor(Ui.MUTED);
        text.setTextAlign(Paint.Align.LEFT); canvas.drawText("1日", left, y, text);
        text.setTextAlign(Paint.Align.CENTER); canvas.drawText("15日", left + width / 2, y, text);
        text.setTextAlign(Paint.Align.RIGHT); canvas.drawText(month.lengthOfMonth() + "日", left + width, y, text);
    }
    private float y(double value) { return top + height * (1f - (float) ((value - min) / Math.max(.001f, max - min))); }
    private static int day(Sample item) {
        return java.time.Instant.ofEpochMilli(item.startMillis).atZone(java.time.ZoneId.systemDefault()).getDayOfMonth();
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (data.isEmpty()) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            int nearest = 0; float distance = Float.MAX_VALUE;
            for (int i = 0; i < data.size(); i++) {
                float x = left + width / month.lengthOfMonth() * (day(data.get(i)) - .5f);
                if (Math.abs(x - event.getX()) < distance) { distance = Math.abs(x - event.getX()); nearest = i; }
            }
            selected = nearest; invalidate(); return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) { performClick(); return true; }
        return true;
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
