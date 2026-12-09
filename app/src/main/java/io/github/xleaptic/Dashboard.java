package io.github.xleaptic;

import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Orbit Health 2.0 Summary Dashboard:
 * 7-day mini rings strip -> Activity Rings Pro -> Offline Highlights Carousel ->
 * Apple Health-style rich inline-chart metric cards.
 */
final class Dashboard {
    static final String[] FIELDS = {Sample.HEART_RATE, Sample.HRV, Sample.SLEEP, Sample.STEPS,
            Sample.SPO2, Sample.PRESSURE, Sample.TEMPERATURE};
    static final String[] LABELS = {"心率", "心率变异性", "睡眠", "步数", "血氧", "压力", "温度"};
    static final String[] UNITS = {"bpm", "ms", "", "步", "%", "", "°C"};
    static final FitnessIconView.Kind[] ICONS = {
            FitnessIconView.Kind.HEART, FitnessIconView.Kind.HRV, FitnessIconView.Kind.SLEEP,
            FitnessIconView.Kind.STEPS, FitnessIconView.Kind.OXYGEN, FitnessIconView.Kind.STRESS,
            FitnessIconView.Kind.TEMPERATURE};

    interface WorkoutLauncher { void open(View anchor); }

    final Ui ui;
    private final WorkoutLauncher workout;
    private final Supplier<DayLog> currentDay;
    private final Supplier<Sample> latestTemperature;
    private final RingStore ringStore;
    private final Supplier<String> ringAddress;
    private final BodyStore bodyStore;
    private final Supplier<BodyMetrics> currentBody;
    private final Supplier<List<DayLog>> recent7Days;
    private final Supplier<Map<LocalDate, float[]>> weekRings;
    private final Supplier<List<BodyMetrics>> recentBodies;
    private final Consumer<LocalDate> selectDate;
    private final Runnable openDevices;
    private final Runnable openBody;
    private final Runnable refresh;
    private final ActivityRingsPanel activityRings;
    private final WorkoutStore workoutStore;

    Dashboard(Ui ui, WorkoutLauncher workout, Supplier<DayLog> currentDay,
              Supplier<Sample> latestTemperature, RingStore ringStore, Supplier<String> ringAddress,
              BodyStore bodyStore, Supplier<BodyMetrics> currentBody,
              Supplier<List<DayLog>> recent7Days, Supplier<Map<LocalDate, float[]>> weekRings,
              Supplier<List<BodyMetrics>> recentBodies, Consumer<LocalDate> selectDate,
              Runnable openDevices, Runnable openBody, Runnable refresh) {
        this.ui = ui;
        this.workout = workout;
        this.currentDay = currentDay;
        this.latestTemperature = latestTemperature;
        this.ringStore = ringStore;
        this.ringAddress = ringAddress;
        this.bodyStore = bodyStore;
        this.currentBody = currentBody;
        this.recent7Days = recent7Days;
        this.weekRings = weekRings;
        this.recentBodies = recentBodies;
        this.selectDate = selectDate;
        this.openDevices = openDevices;
        this.openBody = openBody;
        this.refresh = refresh;
        this.activityRings = new ActivityRingsPanel(ui, bodyStore, currentBody);
        this.workoutStore = new WorkoutStore(ui.ctx);
    }

    static int metricColor(ThemeTokens t, int index) {
        switch (index) {
            case 0: return t.red;
            case 1: return t.green;
            case 2: return t.indigo;
            case 3: return t.orange;
            case 4: return t.cyan;
            case 5: return t.purple;
            case 6: return t.orange;
            default: return t.blue;
        }
    }

    /** Explicit widths avoid MATCH_PARENT measurement ambiguities inside HorizontalScrollView. */
    static int highlightCardWidthPx(int screenWidthPx, int horizontalInsetPx, int highlightCount) {
        int available = Math.max(1, screenWidthPx - Math.max(0, horizontalInsetPx));
        if (highlightCount <= 1) return available;
        return Math.min(available, Math.round(screenWidthPx * 0.78f));
    }

    void show(LinearLayout p, DayLog day) {
        p.setClipChildren(false);
        p.setClipToPadding(false);

        boolean ringBound = ringAddress.get() != null && !ringAddress.get().isEmpty();

        // 1) 7-day mini activity rings strip
        WeekStripView strip = new WeekStripView(ui, day.date, LocalDate.now(), weekRings.get(), selectDate);
        p.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        ui.gap(p, 12);

        // Welcome onboarding banner when no ring is added yet
        if (!ringBound) {
            p.addView(onboardingCard());
            ui.gap(p, 12);
        }

        // 2) Activity Rings Pro Hero Card
        List<DayLog> recent = recent7Days.get();
        activityRings.show(p, day, recent, ringBound, refresh);

        // 3) Offline Highlights Carousel (Apple Health Highlights)
        List<InsightsEngine.Highlight> highlights = InsightsEngine.highlights(
                day, recent, activityRings.stepGoal(), recentBodies.get());
        if (!highlights.isEmpty()) {
            showHighlights(p, highlights);
        }

        // 4) Pinned Vitals — Apple Health asymmetric editorial grid
        ui.section(p, "置顶体征");

        // Wide Heart Rate card with inline range capsules
        p.addView(heartWideCard(day));
        ui.gap(p, 12);

        // Wide Sleep card with inline 4-layer hypnogram
        p.addView(sleepWideCard(day));
        ui.gap(p, 12);

        // 2-col: Steps (with 24h mini bar chart) + Workout Launcher
        LinearLayout pair1 = ui.row();
        pair1.setClipChildren(false);
        pair1.addView(stepsCard(day), new LinearLayout.LayoutParams(0, ui.dp(158), 1));
        ui.gap(pair1, 12);
        pair1.addView(workoutCard(), new LinearLayout.LayoutParams(0, ui.dp(158), 1));
        p.addView(pair1);
        ui.gap(p, 12);

        // 2-col: SpO2 + HRV
        LinearLayout pair2 = ui.row();
        pair2.setClipChildren(false);
        pair2.addView(spo2Card(day), new LinearLayout.LayoutParams(0, ui.dp(146), 1));
        ui.gap(pair2, 12);
        pair2.addView(hrvCard(day, recent), new LinearLayout.LayoutParams(0, ui.dp(146), 1));
        p.addView(pair2);
        ui.gap(p, 12);

        // 2-col: Stress + Temperature
        LinearLayout pair3 = ui.row();
        pair3.setClipChildren(false);
        pair3.addView(stressCard(day), new LinearLayout.LayoutParams(0, ui.dp(146), 1));
        ui.gap(pair3, 12);
        pair3.addView(temperatureCard(day, recent), new LinearLayout.LayoutParams(0, ui.dp(146), 1));
        p.addView(pair3);
    }

    private View onboardingCard() {
        LinearLayout card = ui.accentCard();
        LinearLayout row = ui.row();
        row.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.RING, ui.t.cyan), ui.dp(42), ui.dp(42));
        ui.gap(row, 12);
        LinearLayout info = ui.col();
        info.addView(ui.display("连接你的星环戒指", 17, ui.t.ink));
        ui.gap(info, 3);
        info.addView(ui.text("绑定后自动记录心率、睡眠分期、血氧、HRV 与全天步数", 12, ui.t.inkMuted, false));
        ui.flex(row, info);
        ui.gap(row, 8);
        row.addView(ui.pill("去添加 ›", ui.t.cyan));
        card.addView(row);
        ui.floatingClick(card, openDevices);
        return card;
    }

    private void showHighlights(LinearLayout p, List<InsightsEngine.Highlight> highlights) {
        HorizontalScrollView hsv = new HorizontalScrollView(ui.ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.setClipChildren(false);
        hsv.setFillViewport(false);
        LinearLayout row = ui.row();
        int screenW = ui.ctx.getResources().getDisplayMetrics().widthPixels;
        int cardW = highlightCardWidthPx(screenW, ui.dp(32), highlights.size());
        for (int i = 0; i < highlights.size(); i++) {
            final InsightsEngine.Highlight hl = highlights.get(i);
            LinearLayout card = ui.card();
            int accent = hl.metricIndex >= 0 ? metricColor(ui.t, hl.metricIndex) : ui.t.teal;

            LinearLayout top = ui.row();
            top.addView(ui.text("✦ 今日亮点 · " + hl.category, 11, accent, true));
            ui.flex(top, new View(ui.ctx));
            top.addView(ui.text("›", 15, ui.t.inkSubtle, false));
            card.addView(top);
            ui.gap(card, 6);

            LinearLayout body = ui.row();
            LinearLayout textCol = ui.col();
            TextView title = ui.text(hl.headline, 14, ui.t.ink, true);
            title.setMaxLines(2);
            textCol.addView(title);
            ui.gap(textCol, 4);
            textCol.addView(ui.text(hl.detail, 11, ui.t.inkMuted, false));
            ui.flex(body, textCol);
            ui.gap(body, 12);

            // Compact dual comparison bar graphic
            LinearLayout bars = ui.col();
            bars.setGravity(Gravity.CENTER_VERTICAL);
            View b1 = new View(ui.ctx);
            b1.setBackground(ui.shape(accent, 999));
            bars.addView(b1, Math.max(ui.dp(12), Math.round(ui.dp(56) * hl.primaryBar)), ui.dp(8));
            ui.gap(bars, 6);
            View b2 = new View(ui.ctx);
            b2.setBackground(ui.shape(ui.t.bgSurface2, 999));
            bars.addView(b2, Math.max(ui.dp(12), Math.round(ui.dp(56) * hl.secondaryBar)), ui.dp(8));
            body.addView(bars, ui.dp(58), -2);
            card.addView(body);

            ui.floatingClick(card, () -> {
                if (hl.metricIndex >= 0) openMetricDetail(card, hl.metricIndex);
                else openBody.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, -2);
            if (i + 1 < highlights.size()) lp.rightMargin = ui.dp(10);
            row.addView(card, lp);
        }
        hsv.addView(row, new HorizontalScrollView.LayoutParams(-2, -2));
        p.addView(hsv, new LinearLayout.LayoutParams(-1, -2));
    }

    private View heartWideCard(DayLog day) {
        List<Sample> hr = day.get(Sample.HEART_RATE);
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.HEART, "心率", ui.t.red, latestTimeLabel(hr)));
        ui.gap(c, 8);

        LinearLayout body = ui.row();
        body.setGravity(Gravity.BOTTOM);
        LinearLayout left = ui.col();
        if (hr.isEmpty()) {
            left.addView(ui.metricValue("暂无数据", "", 24, ui.t.inkMuted));
            ui.gap(left, 3);
            left.addView(ui.text("佩戴戒指或点此 40 秒即测", 11, ui.t.inkSubtle, false));
        } else {
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (Sample s : hr) { min = Math.min(min, s.value); max = Math.max(max, s.value); }
            String range = Math.round(min) == Math.round(max)
                    ? String.valueOf(Math.round(min)) : Math.round(min) + "–" + Math.round(max);
            left.addView(ui.metricValue(range, "bpm", 28, ui.t.ink));
            ui.gap(left, 3);
            Double mean = day.mean(Sample.HEART_RATE);
            Double sleepHr = day.sleepingHeartRate(hr);
            String sub = "均值 " + (mean == null ? "—" : Math.round(mean))
                    + (sleepHr == null ? "" : " · 睡眠均值 " + Math.round(sleepHr));
            left.addView(ui.text(sub, 11, ui.t.inkMuted, false));
        }
        ui.flex(body, left);
        ui.gap(body, 12);

        Double sleepHr = day.sleepingHeartRate(hr);
        body.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.HEART_RANGE, hr, ui.t.red, sleepHr),
                ui.dp(124), ui.dp(46));
        c.addView(body);
        ui.floatingClick(c, () -> openMetricDetail(c, 0));
        return c;
    }

    private View sleepWideCard(DayLog day) {
        List<Sample> sleep = day.get(Sample.SLEEP);
        Long totalSec = day.sleepingSeconds();
        String wakeLabel = "";
        if (!sleep.isEmpty()) {
            long endMs = sleep.get(sleep.size() - 1).endMillis;
            wakeLabel = Instant.ofEpochMilli(endMs).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("HH:mm")) + " 醒来";
        }
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.SLEEP, "睡眠", ui.t.indigo, wakeLabel));
        ui.gap(c, 8);

        LinearLayout body = ui.row();
        body.setGravity(Gravity.BOTTOM);
        LinearLayout left = ui.col();
        if (totalSec == null || totalSec == 0) {
            left.addView(ui.metricValue("暂无数据", "", 24, ui.t.inkMuted));
            ui.gap(left, 3);
            left.addView(ui.text("夜间佩戴戒指自动分期", 11, ui.t.inkSubtle, false));
        } else {
            long m = totalSec / 60;
            left.addView(ui.tnum((m / 60) + "小时" + (m % 60) + "分", 26, ui.t.ink, true));
            ui.gap(left, 3);
            long deep = stageMinutes(sleep, 3), rem = stageMinutes(sleep, 4);
            left.addView(ui.text("深睡 " + formatShortMin(deep) + " · REM " + formatShortMin(rem),
                    11, ui.t.inkMuted, false));
        }
        ui.flex(body, left);
        ui.gap(body, 12);

        body.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.SLEEP_STAGES, sleep, ui.t.indigo, null),
                ui.dp(124), ui.dp(44));
        c.addView(body);
        ui.floatingClick(c, () -> openMetricDetail(c, 2));
        return c;
    }

    private View stepsCard(DayLog day) {
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.STEPS, "步数", ui.t.orange, ""));
        ui.gap(c, 6);
        if (day.steps() == null) {
            c.addView(ui.metricValue("—", "步", 24, ui.t.inkMuted));
            c.addView(ui.text("同步后显示", 11, ui.t.inkSubtle, false));
        } else {
            c.addView(ui.tnum(String.format(Locale.CHINA, "%,d", day.steps()), 24, ui.t.ink, true));
            double km = ActivityMath.distanceKm(day.steps(), bodyStore.height());
            c.addView(ui.text(String.format(Locale.CHINA, "%.2f km · 估算", km), 11, ui.t.inkMuted, false));
        }
        ui.flex(c, new View(ui.ctx));
        c.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.STEPS_BARS,
                day.get(Sample.STEPS), ui.t.orange, null), new LinearLayout.LayoutParams(-1, ui.dp(34)));
        ui.floatingClick(c, () -> openMetricDetail(c, 3));
        return c;
    }

    private View workoutCard() {
        boolean active = WorkoutStore.hasActive(ui.ctx);
        LinearLayout c = ui.accentCard();
        c.addView(cardHeader(FitnessIconView.Kind.WORKOUT, active ? "运动中" : "运动", ui.t.red, ""));
        ui.gap(c, 8);
        c.addView(ui.display(active ? "查看实况" : "开始运动", 21, ui.t.ink));
        ui.gap(c, 5);
        List<WorkoutStore.Record> records = workoutStore.records();
        String sub;
        if (active) {
            WorkoutStore.Active a = workoutStore.active();
            sub = a == null ? "连续心率监测中" : a.type + " · " + WorkoutMath.duration(a.elapsed(System.currentTimeMillis()));
        } else if (!records.isEmpty()) {
            WorkoutStore.Record last = records.get(0);
            sub = "上次：" + last.type + " " + Math.max(1, last.duration / 60_000L) + " 分钟\n支持连续戒指心率";
        } else {
            sub = "记录时长、步数\n与连续戒指心率";
        }
        c.addView(ui.text(sub, 11, ui.t.inkMuted, false));
        ui.floatingClick(c, () -> workout.open(c));
        return c;
    }

    private View spo2Card(DayLog day) {
        List<Sample> list = day.get(Sample.SPO2);
        Double mean = day.mean(Sample.SPO2);
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.OXYGEN, "血氧", ui.t.cyan, ""));
        ui.gap(c, 6);
        c.addView(ui.metricValue(mean == null ? "—" : number(mean), "%", 24, mean == null ? ui.t.inkMuted : ui.t.ink));
        String status = mean == null ? "支持 40 秒即测" : (mean >= 95 ? "正常区间" : "偏低 · 关注");
        c.addView(ui.text(status, 11, mean != null && mean < 95 ? ui.t.orange : ui.t.inkMuted, false));
        ui.flex(c, new View(ui.ctx));
        c.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.SPO2_DOTS, list, ui.t.cyan, null),
                new LinearLayout.LayoutParams(-1, ui.dp(28)));
        ui.floatingClick(c, () -> openMetricDetail(c, 4));
        return c;
    }

    private View hrvCard(DayLog day, List<DayLog> recent) {
        List<Sample> list = day.get(Sample.HRV);
        Double mean = day.mean(Sample.HRV);
        Double base = InsightsEngine.baselineMean(day.date, recent, Sample.HRV);
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.HRV, "HRV", ui.t.green, ""));
        ui.gap(c, 6);
        c.addView(ui.metricValue(mean == null ? "—" : number(mean), "ms", 24, mean == null ? ui.t.inkMuted : ui.t.ink));
        String sub = "心率变异性";
        int subColor = ui.t.inkMuted;
        if (mean != null && base != null) {
            long diff = Math.round(mean - base);
            sub = diff >= 0 ? "↑ 较7日 +" + diff + " ms" : "↓ 较7日 " + diff + " ms";
            subColor = diff >= 0 ? ui.t.green : ui.t.orange;
        }
        c.addView(ui.text(sub, 11, subColor, diffBold(mean, base)));
        ui.flex(c, new View(ui.ctx));
        c.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.HRV_CURVE, list, ui.t.green, base),
                new LinearLayout.LayoutParams(-1, ui.dp(28)));
        ui.floatingClick(c, () -> openMetricDetail(c, 1));
        return c;
    }

    private View stressCard(DayLog day) {
        List<Sample> list = day.get(Sample.PRESSURE);
        Double mean = day.mean(Sample.PRESSURE);
        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.STRESS, "压力", ui.t.purple, ""));
        ui.gap(c, 6);
        String level = mean == null ? "" : stressLabel(mean);
        c.addView(ui.metricValue(mean == null ? "—" : number(mean), level, 24, mean == null ? ui.t.inkMuted : ui.t.ink));
        c.addView(ui.text(list.isEmpty() ? "暂无记录" : list.size() + " 次采样", 11, ui.t.inkMuted, false));
        ui.flex(c, new View(ui.ctx));
        c.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.STRESS_BAND, list, ui.t.purple, null),
                new LinearLayout.LayoutParams(-1, ui.dp(20)));
        ui.floatingClick(c, () -> openMetricDetail(c, 5));
        return c;
    }

    private View temperatureCard(DayLog day, List<DayLog> recent) {
        List<Sample> list = day.get(Sample.TEMPERATURE);
        Double mean = day.mean(Sample.TEMPERATURE);
        Sample latest = latestTemperature.get();
        boolean fallbackRecent = mean == null && latest != null;
        Double shown = fallbackRecent ? Double.valueOf(latest.value) : mean;
        Double base = InsightsEngine.baselineMean(day.date, recent, Sample.TEMPERATURE);

        LinearLayout c = ui.card();
        c.addView(cardHeader(FitnessIconView.Kind.TEMPERATURE, "温度", ui.t.orange, ""));
        ui.gap(c, 6);
        if (shown != null && base != null && !fallbackRecent) {
            double delta = shown - base;
            c.addView(ui.metricValue(String.format(Locale.ROOT, "%+.1f", delta), "°C", 24, ui.t.ink));
            c.addView(ui.text(number(shown) + " °C · 相对基线", 11, ui.t.inkMuted, false));
        } else {
            c.addView(ui.metricValue(shown == null ? "—" : number(shown), "°C", 24,
                    shown == null ? ui.t.inkMuted : ui.t.ink));
            String sub = fallbackRecent
                    ? "最近 · " + Instant.ofEpochMilli(latest.startMillis).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("M/d HH:mm"))
                    : "支持 40 秒即测";
            c.addView(ui.text(sub, 11, ui.t.inkMuted, false));
        }
        ui.flex(c, new View(ui.ctx));
        c.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.TEMP_DELTA, list, ui.t.orange, base),
                new LinearLayout.LayoutParams(-1, ui.dp(26)));
        ui.floatingClick(c, () -> openMetricDetail(c, 6));
        return c;
    }

    private LinearLayout cardHeader(FitnessIconView.Kind icon, String label, int color, String trailing) {
        LinearLayout row = ui.row();
        row.addView(FitnessIconView.glyph(ui.ctx, icon, color, true), ui.dp(17), ui.dp(17));
        ui.gap(row, 6);
        row.addView(ui.text(label, 13, color, true));
        ui.flex(row, new View(ui.ctx));
        if (trailing != null && !trailing.isEmpty()) {
            row.addView(ui.text(trailing + " ›", 11, ui.t.inkSubtle, false));
        } else {
            row.addView(ui.text("›", 15, ui.t.inkSubtle, false));
        }
        return row;
    }

    private void openMetricDetail(View anchor, int metricIndex) {
        ui.hapticTick(anchor);
        GlassDetailDialog.show(ui, anchor, LABELS[metricIndex],
                content -> MetricDetail.show(ui, content, currentDay.get(), metricIndex,
                        latestTemperature.get(), ringStore, ringAddress.get(), activityRings.stepGoal()));
    }

    private static boolean diffBold(Double a, Double b) { return a != null && b != null; }

    private static String latestTimeLabel(List<Sample> list) {
        if (list == null || list.isEmpty()) return "";
        long ts = list.get(list.size() - 1).startMillis;
        return Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    private static long stageMinutes(List<Sample> sleep, int stage) {
        long sec = 0;
        for (Sample s : sleep) if ((int) s.value == stage) sec += Math.max(0, (s.endMillis - s.startMillis) / 1000L);
        return sec / 60L;
    }

    private static String formatShortMin(long min) {
        if (min <= 0) return "0m";
        return min >= 60 ? (min / 60) + "h" + (min % 60) + "m" : min + "m";
    }

    static String stressLabel(double v) {
        if (v < 30) return "放松";
        if (v < 60) return "正常";
        if (v < 80) return "中等";
        return "偏高";
    }

    static String number(double d) {
        return d == Math.rint(d) ? String.valueOf(Math.round(d)) : String.format(Locale.ROOT, "%.1f", d);
    }

    static String stage(double v) {
        switch ((int) v) {
            case 2: return "浅睡";
            case 3: return "深睡";
            case 4: return "REM";
            case 5: return "清醒";
            default: return "未分期";
        }
    }
}
