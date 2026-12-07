package io.github.xleaptic;

import android.view.View;
import android.widget.LinearLayout;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;

final class Dashboard {
    static final String[] FIELDS = {Sample.HEART_RATE, Sample.HRV, Sample.SLEEP, Sample.STEPS,
            Sample.SPO2, Sample.PRESSURE, Sample.TEMPERATURE};
    static final String[] LABELS = {"心率", "心率变异性", "睡眠", "步数", "血氧", "压力", "温度"};
    static final String[] UNITS = {"bpm", "ms", "", "步", "%", "", "°C"};
    private static final FitnessIconView.Kind[] ICONS = {FitnessIconView.Kind.HEART, FitnessIconView.Kind.HRV,
            FitnessIconView.Kind.SLEEP, FitnessIconView.Kind.STEPS, FitnessIconView.Kind.OXYGEN,
            FitnessIconView.Kind.STRESS, FitnessIconView.Kind.TEMPERATURE};
    private static final int[] COLORS = {Ui.PINK, Ui.GREEN, Ui.BLUE, Ui.ORANGE, Ui.CYAN, Ui.PURPLE, Ui.ORANGE};
    interface WorkoutLauncher { void open(View anchor); }
    final Ui ui;
    private final WorkoutLauncher workout;
    private final Supplier<DayLog> currentDay;
    private final Supplier<Sample> latestTemperature;
    private final Runnable syncAll;
    private final BooleanSupplier syncReady;
    private final Supplier<String> syncStatus;
    private final ActivityRingsPanel activityRings;
    private final BodyStore bodyStore;
    private final Runnable refresh;
    Dashboard(Ui ui, WorkoutLauncher workout, Supplier<DayLog> currentDay, Supplier<Sample> latestTemperature,
              Runnable syncAll, BooleanSupplier syncReady, Supplier<String> syncStatus,
              BodyStore bodyStore, Supplier<BodyMetrics> currentBody, Runnable refresh) {
        this.ui = ui; this.workout = workout; this.currentDay = currentDay; this.latestTemperature = latestTemperature;
        this.syncAll = syncAll; this.syncReady = syncReady; this.syncStatus = syncStatus;
        this.bodyStore = bodyStore; this.refresh = refresh;
        this.activityRings = new ActivityRingsPanel(ui, bodyStore, currentBody);
    }

    void show(LinearLayout p, DayLog day) {
        p.setClipChildren(false); p.setClipToPadding(false);
        activityRings.show(p, day, refresh);

        LinearLayout pair = ui.row(); pair.setClipChildren(false); pair.setClipToPadding(false);
        pair.addView(stepsCard(day), new LinearLayout.LayoutParams(0, ui.dp(174), 1));
        ui.gap(pair, 18); pair.addView(workoutCard(), new LinearLayout.LayoutParams(0, ui.dp(174), 1));
        p.addView(pair); ui.gap(p, 18);

        ui.section(p, "健康指标");
        int[] order = {0, 4, 6, 5, 1, 2};
        for (int position = 0; position < order.length; position += 2) {
            LinearLayout metrics = ui.row(); metrics.setClipChildren(false); metrics.setClipToPadding(false); p.addView(metrics);
            ui.flex(metrics, tile(day, order[position])); ui.gap(metrics, 18);
            ui.flex(metrics, tile(day, order[position + 1])); ui.gap(p, 18);
        }
        ui.gap(p, 4); syncEntry(p);
    }

    private View workoutCard() {
        boolean active = WorkoutStore.hasActive(ui.ctx);
        LinearLayout start = ui.accentCard(); ui.pad(start, 16, 16);
        start.setElevation(ui.dp(12)); start.setTranslationZ(ui.dp(4));
        LinearLayout heading = ui.row();
        heading.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.WORKOUT, Ui.PINK), ui.dp(42), ui.dp(42));
        ui.flex(heading, new View(ui.ctx)); heading.addView(ui.text("›", 27, Ui.INK, true));
        start.addView(heading); ui.gap(start, 12);
        start.addView(ui.display(active ? "运动进行中" : "开始运动", 22, Ui.INK)); ui.gap(start, 7);
        start.addView(ui.text(active ? "查看计时与运动控制" : "记录时长、步数\n与运动心率", 12, Ui.MUTED, false));
        ui.floatingClick(start, () -> workout.open(start)); return start;
    }

    private View stepsCard(DayLog day) {
        LinearLayout steps = ui.floatingCard(); ui.pad(steps, 16, 16);
        LinearLayout heading = ui.row();
        heading.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.STEPS, Ui.ORANGE), ui.dp(32), ui.dp(32));
        ui.gap(heading, 8); heading.addView(ui.text("步数", 15, Ui.INK, true));
        ui.flex(heading, new View(ui.ctx)); heading.addView(ui.text("›", 22, Ui.CYAN, false)); steps.addView(heading);
        ui.gap(steps, 10);
        if (day.steps() == null) {
            steps.addView(ui.text("暂无数据", 25, Ui.INK, true));
            steps.addView(ui.text("同步后显示趋势", 12, Ui.MUTED, false));
        } else {
            steps.addView(ui.text(day.steps() + " 步", 28, Ui.INK, true));
            double distance = ActivityMath.distanceKm(day.steps(), bodyStore.height());
            steps.addView(ui.text(String.format(Locale.CHINA, "%.2f 公里 · 估算", distance), 12, Ui.INK, true));
            steps.addView(ui.text("当日累计", 11, Ui.CYAN, false));
        }
        ui.floatingClick(steps, () -> GlassDetailDialog.show(ui, steps, "步数",
                content -> MetricDetail.show(ui, content, day, 3))); return steps;
    }

    private void syncEntry(LinearLayout p) {
        LinearLayout sync = ui.floatingCard();
        LinearLayout row = ui.row();
        row.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.SYNC, Ui.GREEN), ui.dp(44), ui.dp(44));
        ui.gap(row, 12);
        LinearLayout labels = ui.col();
        labels.addView(ui.text("同步今天数据", 18, Ui.INK, true)); ui.gap(labels, 5);
        labels.addView(ui.text("心率、血氧、温度、压力、HRV、睡眠和步数\n多天补拉请前往设备设置 · " + syncStatus.get(),
                12, Ui.MUTED, false));
        ui.flex(row, labels); row.addView(ui.text("›", 27, Ui.GREEN, false)); sync.addView(row);
        sync.setContentDescription("同步今天数据。" + syncStatus.get());
        ui.floatingClick(sync, syncAll); ui.enable(sync, syncReady.getAsBoolean());
        p.addView(sync, new LinearLayout.LayoutParams(-1, -2));
    }

    private View tile(DayLog day, int i) {
        Sample latest = latestTemperature.get();
        LinearLayout c = ui.floatingCard(); ui.pad(c, 16, 16); c.setMinimumHeight(ui.dp(118));
        String value = "—";
        if (i == 2 && day.sleepingSeconds() != null) {
            long m = day.sleepingSeconds() / 60; value = m / 60 + "h " + m % 60 + "m";
        } else if (i == 3 && day.steps() != null) value = String.valueOf(day.steps());
        else if (day.mean(FIELDS[i]) != null) value = number(day.mean(FIELDS[i]));
        boolean recentTemperature = i == 6 && "—".equals(value) && latest != null;
        if (recentTemperature) value = number(latest.value);
        LinearLayout label = ui.row();
        FitnessIconView icon = new FitnessIconView(ui.ctx, ICONS[i], COLORS[i]);
        label.addView(icon, ui.dp(28), ui.dp(28)); ui.gap(label, 8);
        label.addView(ui.text(LABELS[i], 14, Ui.MUTED, true)); c.addView(label); ui.gap(c, 12);
        LinearLayout valueRow = ui.row(); valueRow.addView(ui.text(value, 23, Ui.INK, true));
        ui.flex(valueRow, new View(ui.ctx)); valueRow.addView(ui.text("›", 22, Ui.MUTED, false)); c.addView(valueRow);
        if (!"—".equals(value) && !UNITS[i].isEmpty() && i != 3) c.addView(ui.text(UNITS[i], 11, Ui.MUTED, false));
        if (recentTemperature) c.addView(ui.text("最近 · " + Instant.ofEpochMilli(latest.startMillis)
                .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 10, Ui.MUTED, false));
        ui.floatingClick(c, () -> GlassDetailDialog.show(ui, c, LABELS[i],
                content -> MetricDetail.show(ui, content, currentDay.get(), i, latestTemperature.get()))); return c;
    }

    static String number(double d) {
        return d == Math.rint(d) ? String.valueOf(Math.round(d)) : String.format(Locale.ROOT, "%.1f", d);
    }
    static String stage(double v) {
        switch ((int) v) { case 2: return "浅睡"; case 3: return "深睡"; case 4: return "REM";
            case 5: return "清醒"; default: return "未分期"; }
    }

}
