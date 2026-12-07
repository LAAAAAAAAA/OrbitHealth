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
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/** Month calendar with a compact steps/calories/exercise ring for every day. */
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
    private YearMonth month;
    private LocalDate selected;
    private int request;
    private boolean loading = true;

    static void show(Activity activity, Ui ui, View anchor, String ring, LocalDate selected,
                     RingStore db, BodyStore bodies, ExecutorService storage, Consumer<LocalDate> select) {
        ActivityMonthDialog dialog = new ActivityMonthDialog(activity, ui, ring, selected, db, bodies, storage, select);
        GlassDetailDialog.show(ui, anchor, "月度活动", dialog::render);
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
        LinearLayout header = ui.row();
        Button previous = ui.button("‹", false, () -> move(-1));
        Button next = ui.button("›", false, () -> move(1));
        previous.setContentDescription("上个月"); next.setContentDescription("下个月");
        header.addView(previous, ui.dp(42), ui.dp(42));
        TextView title = ui.text(month.format(java.time.format.DateTimeFormatter.ofPattern("yyyy年M月")),
                21, Ui.INK, true); title.setGravity(Gravity.CENTER);
        ui.flex(header, title); header.addView(next, ui.dp(42), ui.dp(42));
        ui.enable(next, month.isBefore(YearMonth.now())); content.addView(header); ui.gap(content, 8);
        content.addView(ui.text("点击日期查看当天详情；三环依次表示步数、活动热量和锻炼。",
                12, Ui.MUTED, false)); ui.gap(content, 14);
        content.addView(weekdays());
        if (loading) {
            TextView loadingLabel = ui.text("正在读取本月记录…", 13, Ui.MUTED, false);
            loadingLabel.setGravity(Gravity.CENTER); ui.gap(content, 16); content.addView(loadingLabel);
        }
        int first = month.atDay(1).getDayOfWeek().getValue() - 1;
        int cells = first + month.lengthOfMonth();
        int rows = (cells + 6) / 7;
        for (int rowIndex = 0; rowIndex < rows; rowIndex++) {
            LinearLayout row = ui.row(); ui.gap(content, 5);
            for (int column = 0; column < 7; column++) {
                int index = rowIndex * 7 + column, day = index - first + 1;
                View cell = day < 1 || day > month.lengthOfMonth() ? new View(activity)
                        : day(month.atDay(day));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ui.dp(72), 1);
                size.setMargins(ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1)); row.addView(cell, size);
            }
            content.addView(row);
        }
        LinearLayout legend = ui.row(); legend.setGravity(Gravity.CENTER); ui.gap(content, 14);
        legend.addView(ui.text("● 步数    ", 11, Ui.ORANGE, true));
        legend.addView(ui.text("● 热量    ", 11, Ui.PINK, true));
        legend.addView(ui.text("● 锻炼", 11, Ui.GREEN, true)); content.addView(legend);
    }

    private View weekdays() {
        LinearLayout row = ui.row();
        for (String name : new String[]{"一", "二", "三", "四", "五", "六", "日"}) {
            TextView label = ui.text(name, 11, Ui.MUTED, true); label.setGravity(Gravity.CENTER);
            row.addView(label, new LinearLayout.LayoutParams(0, ui.dp(24), 1));
        }
        return row;
    }

    private View day(LocalDate date) {
        LinearLayout cell = ui.col(); cell.setGravity(Gravity.CENTER);
        boolean future = date.isAfter(LocalDate.now()), chosen = date.equals(selected);
        cell.setBackground(ui.shape(chosen ? Ui.SURFACE_2 : Color.TRANSPARENT, 13));
        TextView number = ui.text(String.valueOf(date.getDayOfMonth()), 11,
                chosen ? Ui.GREEN : future ? Ui.MUTED : Ui.INK, chosen); number.setGravity(Gravity.CENTER);
        cell.addView(number);
        float[] values = progress.get(date); if (values == null) values = new float[3];
        ActivityRingsView rings = new ActivityRingsView(activity, values, "", false);
        rings.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(rings, ui.dp(38), ui.dp(38));
        cell.setAlpha(future ? .25f : loading ? .55f : 1f);
        cell.setContentDescription(date.toString() + (loading ? "，正在读取" : "，查看当天活动"));
        if (!future) cell.setOnClickListener(v -> { selected = date; select.accept(date); GlassDetailDialog.closeActive(); });
        return cell;
    }

    private void move(int offset) {
        month = month.plusMonths(offset); loading = true; progress.clear(); request++;
        GlassDetailDialog.refresh(); load();
    }

    private void load() {
        final YearMonth requested = month; final int id = ++request;
        final long now = System.currentTimeMillis(); final ZoneId zone = ZoneId.systemDefault();
        storage.execute(() -> {
            Map<LocalDate, float[]> result = new HashMap<>();
            try {
                for (int dayNumber = 1; dayNumber <= requested.lengthOfMonth(); dayNumber++) {
                    LocalDate date = requested.atDay(dayNumber);
                    DayLog day = db.read(ring, date); long steps = day.steps() == null ? 0 : day.steps();
                    BodyMetrics body = bodies.forDay(date);
                    int calories = ActivityMath.activeCalories(steps, bodies.height(),
                            body == null ? null : body.weightKg);
                    long exercise = ActivityMath.exerciseMillis(workouts.records(), workouts.active(), date, now, zone) / 60_000L;
                    result.put(date, new float[]{ActivityMath.progress(steps, goals.steps),
                            ActivityMath.progress(calories, goals.calories),
                            ActivityMath.progress(exercise, goals.exercise)});
                }
            } catch (RuntimeException ignored) { }
            activity.runOnUiThread(() -> {
                if (id != request || !requested.equals(month)) return;
                progress.clear(); progress.putAll(result); loading = false; GlassDetailDialog.refresh();
            });
        });
    }
}
