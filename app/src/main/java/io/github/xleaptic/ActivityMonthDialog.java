package io.github.xleaptic;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/** Month calendar with monthly achievement summary, mini rings, and instant day preview bar. */
final class ActivityMonthDialog {
    private final Activity activity;
    private final Ui ui;
    private final String ring;
    private final RingStore db;
    private final BodyStore bodies;
    private final WorkoutStore workouts;
    private final ExecutorService storage;
    private final Consumer<LocalDate> select;
    private final ActivityGoals.Values goals;
    private final Map<LocalDate, float[]> progress = new HashMap<>();
    private final Map<LocalDate, long[]> rawStats = new HashMap<>(); // [steps, cal, exerciseMin]
    private YearMonth month;
    private LocalDate selected;
    private int request;
    private boolean loading = true;
    private int fullClosedDays;
    private long monthSteps;

    static void show(Activity activity, Ui ui, View anchor, String ring, LocalDate selected,
                     RingStore db, BodyStore bodies, ExecutorService storage, Consumer<LocalDate> select) {
        ActivityMonthDialog dialog = new ActivityMonthDialog(activity, ui, ring, selected, db, bodies, storage, select);
        GlassDetailDialog.show(ui, anchor, "月度活动日历", dialog::render);
        dialog.load();
    }

    private ActivityMonthDialog(Activity activity, Ui ui, String ring, LocalDate selected, RingStore db,
                                BodyStore bodies, ExecutorService storage, Consumer<LocalDate> select) {
        this.activity = activity; this.ui = ui; this.ring = ring; this.selected = selected;
        this.month = YearMonth.from(selected); this.db = db; this.bodies = bodies; this.storage = storage;
        this.select = select; workouts = new WorkoutStore(activity); goals = new ActivityGoals(activity).get();
    }

    private void render(LinearLayout content) {
        content.removeAllViews();

        // Month navigation bar
        LinearLayout header = ui.row();
        Button previous = ui.button("‹", false, () -> move(-1));
        Button next = ui.button("›", false, () -> move(1));
        previous.setContentDescription("上个月"); next.setContentDescription("下个月");
        previous.setPadding(0, 0, 0, 0); next.setPadding(0, 0, 0, 0);
        header.addView(previous, ui.dp(40), ui.dp(40));
        TextView title = ui.display(month.format(DateTimeFormatter.ofPattern("yyyy年 M月")), 20, ui.t.ink);
        title.setGravity(Gravity.CENTER);
        ui.flex(header, title);
        header.addView(next, ui.dp(40), ui.dp(40));
        ui.enable(next, month.isBefore(YearMonth.now()));
        content.addView(header);
        ui.gap(content, 12);

        // Monthly achievement summary bar
        LinearLayout summaryRow = ui.row();
        summaryRow.addView(statTile("三环全闭合", loading ? "…" : fullClosedDays + " 天", ui.t.green),
                new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(summaryRow, 8);
        summaryRow.addView(statTile("本月总步数", loading ? "…" : String.format(Locale.CHINA, "%,d", monthSteps), ui.t.orange),
                new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(summaryRow);
        ui.gap(content, 12);

        // Calendar grid card
        LinearLayout calCard = ui.card();
        ui.pad(calCard, 8, 12);
        calCard.addView(weekdays());
        int first = month.atDay(1).getDayOfWeek().getValue() - 1;
        int cells = first + month.lengthOfMonth();
        int rows = (cells + 6) / 7;
        for (int rowIndex = 0; rowIndex < rows; rowIndex++) {
            LinearLayout row = ui.row();
            ui.gap(calCard, 4);
            for (int column = 0; column < 7; column++) {
                int index = rowIndex * 7 + column, day = index - first + 1;
                View cell = day < 1 || day > month.lengthOfMonth() ? new View(activity)
                        : dayCell(month.atDay(day));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ui.dp(64), 1);
                size.setMargins(ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1));
                row.addView(cell, size);
            }
            calCard.addView(row);
        }
        ui.gap(calCard, 10);
        LinearLayout legend = ui.row();
        legend.setGravity(Gravity.CENTER);
        legend.addView(ui.text("● 步数   ", 11, ui.t.orange, true));
        legend.addView(ui.text("● 热量   ", 11, ui.t.red, true));
        legend.addView(ui.text("● 锻炼", 11, ui.t.green, true));
        calCard.addView(legend);
        content.addView(calCard);

        // Quick preview card for currently selected day in this month
        if (YearMonth.from(selected).equals(month) && !loading) {
            ui.gap(content, 12);
            long[] st = rawStats.get(selected);
            LinearLayout preview = ui.card();
            LinearLayout top = ui.row();
            top.addView(ui.display(selected.format(DateTimeFormatter.ofPattern("M月d日")), 17, ui.t.ink));
            ui.flex(top, new View(activity));
            TextView go = ui.pill("查看当天详情 ›", ui.t.blue);
            go.setOnClickListener(v -> {
                ui.hapticTick(v);
                select.accept(selected);
                GlassDetailDialog.closeActive();
            });
            top.addView(go);
            preview.addView(top);
            ui.gap(preview, 8);
            String desc = st == null ? "当日暂无记录"
                    : String.format(Locale.CHINA, "步数 %,d 步  ·  热量 %d kcal  ·  锻炼 %d 分钟",
                    st[0], st[1], st[2]);
            preview.addView(ui.text(desc, 13, ui.t.inkMuted, false));
            content.addView(preview);
        }
    }

    private LinearLayout statTile(String label, String value, int color) {
        LinearLayout box = ui.card();
        ui.pad(box, 12, 10);
        box.addView(ui.text(label, 11, ui.t.inkMuted, true));
        ui.gap(box, 3);
        box.addView(ui.tnum(value, 18, color, true));
        return box;
    }

    private View weekdays() {
        LinearLayout row = ui.row();
        for (String name : new String[]{"一", "二", "三", "四", "五", "六", "日"}) {
            TextView label = ui.text(name, 11, ui.t.inkSubtle, true);
            label.setGravity(Gravity.CENTER);
            row.addView(label, new LinearLayout.LayoutParams(0, ui.dp(22), 1));
        }
        return row;
    }

    private View dayCell(LocalDate date) {
        LinearLayout cell = ui.col();
        cell.setGravity(Gravity.CENTER);
        boolean future = date.isAfter(LocalDate.now());
        boolean chosen = date.equals(selected);
        cell.setBackground(ui.shape(chosen ? ui.t.tint(ui.t.red) : Color.TRANSPARENT, 12));
        TextView number = ui.tnum(String.valueOf(date.getDayOfMonth()), 11,
                chosen ? ui.t.red : future ? ui.t.inkSubtle : ui.t.ink, chosen);
        number.setGravity(Gravity.CENTER);
        cell.addView(number);
        ui.gap(cell, 2);
        float[] values = progress.get(date);
        if (values == null) values = new float[3];
        ActivityRingsView rings = new ActivityRingsView(activity, values, "", false);
        rings.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(rings, ui.dp(34), ui.dp(34));
        cell.setAlpha(future ? 0.25f : loading ? 0.55f : 1f);
        cell.setContentDescription(date.toString() + (loading ? "，正在读取" : "，查看当天活动"));
        if (!future) {
            cell.setOnClickListener(v -> {
                ui.hapticTick(v);
                if (date.equals(selected)) {
                    select.accept(date);
                    GlassDetailDialog.closeActive();
                } else {
                    selected = date;
                    GlassDetailDialog.refresh();
                }
            });
        }
        return cell;
    }

    private void move(int offset) {
        month = month.plusMonths(offset);
        loading = true;
        progress.clear();
        rawStats.clear();
        request++;
        GlassDetailDialog.refresh();
        load();
    }

    private void load() {
        final YearMonth requested = month;
        final int id = ++request;
        final long now = System.currentTimeMillis();
        final ZoneId zone = ZoneId.systemDefault();
        storage.execute(() -> {
            Map<LocalDate, float[]> result = new HashMap<>();
            Map<LocalDate, long[]> stats = new HashMap<>();
            int closed = 0;
            long totalSteps = 0;
            try {
                List<DayLog> logs = db.readRange(ring, requested.atDay(1), requested.atEndOfMonth());
                List<WorkoutStore.Record> records = workouts.records();
                WorkoutStore.Active active = workouts.active();
                for (DayLog day : logs) {
                    LocalDate date = day.date;
                    long steps = day.steps() == null ? 0 : day.steps();
                    totalSteps += steps;
                    BodyMetrics body = bodies.forDay(date);
                    int calories = ActivityMath.dailyActiveCalories(steps, bodies.height(),
                            body == null ? null : body.weightKg, records, active, date, now, zone);
                    long exercise = ActivityMath.exerciseMillis(records, active, date, now, zone) / 60_000L;
                    float p0 = ActivityMath.progress(steps, goals.steps);
                    float p1 = ActivityMath.progress(calories, goals.calories);
                    float p2 = ActivityMath.progress(exercise, goals.exercise);
                    if (steps >= goals.steps && calories >= goals.calories && exercise >= goals.exercise) closed++;
                    result.put(date, new float[]{p0, p1, p2});
                    stats.put(date, new long[]{steps, calories, exercise});
                }
            } catch (RuntimeException ignored) { }
            final int fClosed = closed;
            final long fSteps = totalSteps;
            activity.runOnUiThread(() -> {
                if (id != request || !requested.equals(month)) return;
                progress.clear(); progress.putAll(result);
                rawStats.clear(); rawStats.putAll(stats);
                fullClosedDays = fClosed;
                monthSteps = fSteps;
                loading = false;
                GlassDetailDialog.refresh();
            });
        });
    }
}
