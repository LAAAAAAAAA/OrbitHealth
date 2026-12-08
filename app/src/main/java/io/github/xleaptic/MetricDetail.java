package io.github.xleaptic;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Apple Health-grade Metric Detail 2.5:
 * - Unified Day / Week / Month / 6M scale selector + ‹ period stepper ›
 * - Live touch-scrubbing hero readout
 * - Metric-specific HealthChartView + Heart Rate / Sleep / Stress / SpO2 breakdown cards
 * - Period-over-period comparison insight + recent timestamped samples timeline
 */
final class MetricDetail {
    private static final String[] RANGES = {"日", "周", "月", "6月"};
    private static final int[] RANGE_DAYS = {1, 7, 30, 180};
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M月d日");

    private MetricDetail() { }

    static void show(Ui ui, LinearLayout p, DayLog day, int index) {
        show(ui, p, day, index, null, null, "", 8000);
    }

    static void show(Ui ui, LinearLayout p, DayLog day, int index, Sample latestTemperature) {
        show(ui, p, day, index, latestTemperature, null, "", 8000);
    }

    static void show(Ui ui, LinearLayout p, DayLog day, int index, Sample latestTemperature,
                     RingStore ringStore, String ringAddress, int stepGoal) {
        final int[] state = {0, 0}; // [rangeIdx, altMode]
        final LocalDate[] anchor = {day.date};
        render(ui, p, day, anchor, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
    }

    private static void render(Ui ui, LinearLayout p, DayLog initialDay, LocalDate[] anchorHolder,
                               int index, Sample latestTemperature, RingStore ringStore,
                               String ringAddress, int stepGoal, int[] state) {
        p.removeAllViews();
        int rangeIdx = state[0];
        boolean altMode = state[1] == 1;
        int accent = Dashboard.metricColor(ui.t, index);
        LocalDate endDate = anchorHolder[0];
        LocalDate today = LocalDate.now();
        int spanDays = RANGE_DAYS[rangeIdx];

        // 1) Range selector: 日 / 周 / 月 / 6月
        if (ringStore != null) {
            LinearLayout seg = ui.segmentedControl(RANGES, rangeIdx, next -> {
                state[0] = next;
                render(ui, p, initialDay, anchorHolder, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
            });
            p.addView(seg);
            ui.gap(p, 8);

            // Time-window stepper bar: ‹ M月d日 – M月d日 ›
            LinearLayout nav = ui.row();
            nav.setGravity(Gravity.CENTER_VERTICAL);
            Button prev = ui.button("‹", false, () -> {
                anchorHolder[0] = endDate.minusDays(spanDays);
                render(ui, p, initialDay, anchorHolder, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
            });
            prev.setPadding(0, 0, 0, 0);
            prev.setMinHeight(ui.dp(34)); prev.setMinimumHeight(ui.dp(34));
            prev.setContentDescription("上一周期");
            nav.addView(prev, ui.dp(36), ui.dp(34));

            String windowText = spanDays == 1
                    ? endDate.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
                    : endDate.minusDays(spanDays - 1L).format(MD) + " – " + endDate.format(MD);
            TextView rangeTitle = ui.tnum(windowText, 13, ui.t.ink, true);
            rangeTitle.setGravity(Gravity.CENTER);
            ui.flex(nav, rangeTitle);

            Button next = ui.button("›", false, () -> {
                LocalDate candidate = endDate.plusDays(spanDays);
                anchorHolder[0] = candidate.isAfter(today) ? today : candidate;
                render(ui, p, initialDay, anchorHolder, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
            });
            next.setPadding(0, 0, 0, 0);
            next.setMinHeight(ui.dp(34)); next.setMinimumHeight(ui.dp(34));
            next.setContentDescription("下一周期");
            ui.enable(next, endDate.isBefore(today));
            nav.addView(next, ui.dp(36), ui.dp(34));
            p.addView(nav);
            ui.gap(p, 10);
        }

        // Load active day & range logs
        DayLog activeDay = resolveDay(initialDay, endDate, ringStore, ringAddress, ui);
        List<DayLog> rangeLogs = loadLogs(activeDay, spanDays, ringStore, ringAddress);
        Double baseline = computeBaseline(activeDay, index, ringStore, ringAddress);
        Sample effectiveLatestTemp = endDate.equals(initialDay.date) ? latestTemperature : null;

        ChartBundle bundle = buildChart(activeDay, rangeLogs, index, rangeIdx, altMode,
                effectiveLatestTemp, baseline, stepGoal);

        // 2) Hero Chart Card with Live Scrub Header
        LinearLayout hero = ui.heroCard();

        LinearLayout metaRow = ui.row();
        final TextView kicker = ui.eyebrow(bundle.defaultKicker, accent);
        ui.flex(metaRow, kicker);
        final TextView scrubBadge = ui.pill("触摸搓动中", accent);
        scrubBadge.setVisibility(View.INVISIBLE);
        metaRow.addView(scrubBadge);
        hero.addView(metaRow);
        ui.gap(hero, 4);

        final TextView bigValue = ui.metricValue(bundle.defaultValue, bundle.defaultUnit, 34, ui.t.ink);
        hero.addView(bigValue);
        ui.gap(hero, 3);
        final TextView subLabel = ui.text(bundle.defaultSubtitle, 12, ui.t.inkMuted, false);
        hero.addView(subLabel);

        if ((index == 3 && rangeIdx == 0) || (index == 6 && baseline != null)) {
            ui.gap(hero, 8);
            LinearLayout toggleRow = ui.row();
            String labelA = index == 3 ? "分时段柱状" : "相对基线";
            String labelB = index == 3 ? "累计曲线" : "绝对温度";
            toggleRow.addView(modeChip(ui, labelA, !altMode, accent, () -> {
                state[1] = 0;
                render(ui, p, initialDay, anchorHolder, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
            }));
            ui.gap(toggleRow, 8);
            toggleRow.addView(modeChip(ui, labelB, altMode, accent, () -> {
                state[1] = 1;
                render(ui, p, initialDay, anchorHolder, index, latestTemperature, ringStore, ringAddress, stepGoal, state);
            }));
            hero.addView(toggleRow);
        }

        ui.gap(hero, 10);

        HealthChartView chart = new HealthChartView(
                ui.ctx, ui.t, bundle.mode, accent, Dashboard.UNITS[index],
                bundle.buckets, bundle.xLabels,
                bundle.refLine, bundle.refLabel,
                bundle.bandLow, bundle.bandHigh, 0,
                bucket -> {
                    if (bucket == null) {
                        kicker.setText(bundle.defaultKicker);
                        bigValue.setText(ui.metricValue(bundle.defaultValue, bundle.defaultUnit, 34, ui.t.ink).getText());
                        subLabel.setText(bundle.defaultSubtitle);
                        scrubBadge.setVisibility(View.INVISIBLE);
                    } else {
                        kicker.setText("选中 · " + bucket.timeLabel);
                        bigValue.setText(ui.metricValue(bucket.valueLabel, "", 34, accent).getText());
                        subLabel.setText(Dashboard.LABELS[index] + " · 左右滑动查看其他时段");
                        scrubBadge.setVisibility(View.VISIBLE);
                    }
                });
        hero.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(228)));
        p.addView(hero);
        ui.gap(p, 12);

        // 3) 3-column summary stats row
        LinearLayout stats = ui.row();
        for (int i = 0; i < bundle.statKeys.length; i++) {
            LinearLayout box = ui.card();
            ui.pad(box, 12, 12);
            box.addView(ui.text(bundle.statKeys[i], 11, ui.t.inkMuted, true));
            ui.gap(box, 4);
            box.addView(ui.tnum(bundle.statVals[i], 17, i == 0 ? accent : ui.t.ink, true));
            stats.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
            if (i + 1 < bundle.statKeys.length) ui.gap(stats, 8);
        }
        p.addView(stats);

        // 4) Period-over-period comparison card (for Week / Month views)
        if (ringStore != null && rangeIdx >= 1 && rangeIdx <= 2) {
            View compareCard = buildPeriodComparisonCard(ui, rangeLogs, ringStore, ringAddress,
                    endDate.minusDays(spanDays), spanDays, index, accent);
            if (compareCard != null) {
                ui.gap(p, 12);
                p.addView(compareCard);
            }
        }

        // 5) Metric-specific breakdown cards (Day view)
        if (rangeIdx == 0) {
            if (index == 2 && !activeDay.get(Sample.SLEEP).isEmpty()) {
                ui.gap(p, 12);
                p.addView(sleepBreakdownCard(ui, activeDay, activeDay.get(Sample.SLEEP)));
            } else if (index == 0 && !activeDay.get(Sample.HEART_RATE).isEmpty()) {
                ui.gap(p, 12);
                p.addView(heartBreakdownCard(ui, activeDay.get(Sample.HEART_RATE)));
            } else if (index == 5 && !activeDay.get(Sample.PRESSURE).isEmpty()) {
                ui.gap(p, 12);
                p.addView(stressBreakdownCard(ui, activeDay.get(Sample.PRESSURE)));
            } else if (index == 4 && !activeDay.get(Sample.SPO2).isEmpty()) {
                ui.gap(p, 12);
                p.addView(spo2BreakdownCard(ui, activeDay.get(Sample.SPO2)));
            }
        }

        // 6) 40-second manual measurement panel for HR / SpO2 / Temperature on today
        if (rangeIdx == 0 && endDate.equals(today)) {
            MeasurementPanel.attach(ui, p, index, activeDay);
        }

        // 7) Recent timestamped raw samples list (Day view, non-sleep)
        if (rangeIdx == 0 && index != 2) {
            List<Sample> rawList = index == 3 ? activeDay.get(Sample.STEPS) : activeDay.get(Dashboard.FIELDS[index]);
            if (!rawList.isEmpty()) {
                ui.gap(p, 12);
                p.addView(recentSamplesCard(ui, rawList, index, accent));
            }
        }

        // 8) About this metric card
        ui.gap(p, 12);
        LinearLayout about = ui.card();
        about.addView(ui.text("关于" + Dashboard.LABELS[index], 14, ui.t.ink, true));
        ui.gap(about, 5);
        about.addView(ui.text(aboutText(index), 12, ui.t.inkMuted, false));
        p.addView(about);
    }

    private static DayLog resolveDay(DayLog initial, LocalDate target, RingStore store, String ring, Ui ui) {
        if (target.equals(initial.date) || store == null) return initial;
        DayLog loaded = store.read(ring, target);
        WorkoutStore ws = new WorkoutStore(ui.ctx);
        return loaded.excludingWorkoutHeartRate(ws.records(), ws.active(), System.currentTimeMillis());
    }

    private static View buildPeriodComparisonCard(Ui ui, List<DayLog> currentLogs, RingStore store,
                                                  String ring, LocalDate prevEnd, int spanDays,
                                                  int index, int accent) {
        List<DayLog> prevLogs = store.readRange(ring, prevEnd.minusDays(spanDays - 1L), prevEnd);
        Double curAvg = periodAverage(currentLogs, index);
        Double prevAvg = periodAverage(prevLogs, index);
        if (curAvg == null || prevAvg == null || prevAvg <= 0) return null;

        double diff = curAvg - prevAvg;
        String unit = index == 2 ? "分钟" : index == 3 ? "步/天" : Dashboard.UNITS[index];
        String diffVal;
        if (index == 2) {
            long dm = Math.round(diff * 60.0);
            diffVal = dm == 0 ? "基本持平" : (dm > 0 ? "多 " + dm : "少 " + (-dm)) + " 分钟";
        } else if (index == 3) {
            long ds = Math.round(diff);
            diffVal = Math.abs(ds) < 50 ? "基本持平" : (ds > 0 ? "多 " : "少 ") + String.format(Locale.CHINA, "%,d 步/天", Math.abs(ds));
        } else {
            diffVal = Math.abs(diff) < 0.2 ? "基本持平"
                    : (diff > 0 ? "高 " : "低 ") + Dashboard.number(Math.abs(diff)) + (unit.isEmpty() ? "" : " " + unit);
        }

        LinearLayout card = ui.card();
        LinearLayout top = ui.row();
        top.addView(ui.text("✦ 周期对比洞察", 12, accent, true));
        ui.flex(top, new View(ui.ctx));
        top.addView(ui.pill(diffVal, accent));
        card.addView(top);
        ui.gap(card, 6);
        String periodWord = spanDays == 7 ? "本周" : "近30天";
        String prevWord = spanDays == 7 ? "上周" : "前30天";
        card.addView(ui.text(periodWord + Dashboard.LABELS[index] + "均值较" + prevWord + diffVal + "。",
                14, ui.t.ink, true));
        ui.gap(card, 8);

        float maxRef = (float) Math.max(curAvg, prevAvg);
        card.addView(compareBarRow(ui, periodWord, formatPeriodVal(curAvg, index), (float) (curAvg / maxRef), accent));
        ui.gap(card, 6);
        card.addView(compareBarRow(ui, prevWord, formatPeriodVal(prevAvg, index), (float) (prevAvg / maxRef), ui.t.inkSubtle));
        return card;
    }

    private static View compareBarRow(Ui ui, String label, String valText, float ratio, int color) {
        LinearLayout r = ui.row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView lbl = ui.text(label, 11, ui.t.inkMuted, true);
        r.addView(lbl, ui.dp(44), -2);
        LinearLayout track = ui.row();
        track.setBackground(ui.shape(ui.t.bgSurface2, 999));
        float clamped = Math.max(0.06f, Math.min(1f, ratio));
        View fill = new View(ui.ctx);
        fill.setBackground(ui.shape(color, 999));
        track.addView(fill, new LinearLayout.LayoutParams(0, ui.dp(7), clamped));
        if (clamped < 1f) track.addView(new View(ui.ctx), new LinearLayout.LayoutParams(0, ui.dp(7), 1f - clamped));
        r.addView(track, new LinearLayout.LayoutParams(0, ui.dp(7), 1));
        ui.gap(r, 10);
        TextView v = ui.tnum(valText, 12, ui.t.ink, true);
        v.setGravity(Gravity.END);
        r.addView(v, ui.dp(66), -2);
        return r;
    }

    private static Double periodAverage(List<DayLog> logs, int index) {
        double sum = 0; int cnt = 0;
        for (DayLog log : logs) {
            if (index == 2) {
                Long s = log.sleepingSeconds();
                if (s != null && s > 0) { sum += s / 3600.0; cnt++; }
            } else if (index == 3) {
                Long st = log.steps();
                if (st != null && st > 0) { sum += st; cnt++; }
            } else {
                Double m = log.mean(Dashboard.FIELDS[index]);
                if (m != null) { sum += m; cnt++; }
            }
        }
        return cnt == 0 ? null : sum / cnt;
    }

    private static String formatPeriodVal(double v, int index) {
        if (index == 2) return formatDur(Math.round(v * 3600));
        if (index == 3) return String.format(Locale.CHINA, "%,d", Math.round(v));
        return Dashboard.number(v) + (Dashboard.UNITS[index].isEmpty() ? "" : " " + Dashboard.UNITS[index]);
    }

    private static View heartBreakdownCard(Ui ui, List<Sample> hr) {
        int[] counts = new int[4]; // <60, 60-89, 90-114, >=115
        for (Sample s : hr) {
            if (s.value < 60) counts[0]++;
            else if (s.value < 90) counts[1]++;
            else if (s.value < 115) counts[2]++;
            else counts[3]++;
        }
        String[] names = {"静息偏低 (<60)", "平稳正常 (60–89)", "活跃偏快 (90–114)", "高心率 (≥115)"};
        int[] cols = {ui.t.cyan, ui.t.green, ui.t.orange, ui.t.red};
        return distributionCard(ui, "心率区间分布", hr.size() + " 次采样", names, counts, cols);
    }

    private static View stressBreakdownCard(Ui ui, List<Sample> stress) {
        int[] counts = new int[4];
        for (Sample s : stress) {
            if (s.value < 30) counts[0]++;
            else if (s.value < 60) counts[1]++;
            else if (s.value < 80) counts[2]++;
            else counts[3]++;
        }
        String[] names = {"放松 (<30)", "正常 (30–59)", "中等 (60–79)", "偏高 (≥80)"};
        int[] cols = {ui.t.green, ui.t.blue, ui.t.orange, ui.t.red};
        return distributionCard(ui, "全天压力状态分布", stress.size() + " 次采样", names, counts, cols);
    }

    private static View spo2BreakdownCard(Ui ui, List<Sample> spo2) {
        int normal = 0, watch = 0;
        for (Sample s : spo2) { if (s.value >= 95) normal++; else watch++; }
        int pct = Math.round(normal * 100f / Math.max(1, spo2.size()));
        String[] names = {"正常区间 (95%–100%)", "低于 95% (需关注)"};
        int[] counts = {normal, watch};
        int[] cols = {ui.t.green, ui.t.orange};
        return distributionCard(ui, "血氧达标率", pct + "% 正常", names, counts, cols);
    }

    private static View distributionCard(Ui ui, String title, String badgeText,
                                         String[] names, int[] counts, int[] cols) {
        int total = 0;
        float[] weights = new float[counts.length];
        for (int i = 0; i < counts.length; i++) { total += counts[i]; weights[i] = counts[i]; }
        total = Math.max(1, total);

        LinearLayout card = ui.card();
        LinearLayout head = ui.row();
        head.addView(ui.text(title, 15, ui.t.ink, true));
        ui.flex(head, new View(ui.ctx));
        head.addView(ui.pill(badgeText, cols[0]));
        card.addView(head);
        ui.gap(card, 10);

        card.addView(new RangeGaugeView.StackedBar(ui.ctx, weights, cols),
                new LinearLayout.LayoutParams(-1, ui.dp(9)));
        ui.gap(card, 12);

        for (int i = 0; i < names.length; i++) {
            LinearLayout row = ui.row();
            row.addView(ui.text("● " + names[i], 12, cols[i], true));
            ui.flex(row, new View(ui.ctx));
            int pct = Math.round(counts[i] * 100f / total);
            row.addView(ui.tnum(counts[i] + " 次 · " + pct + "%", 12, ui.t.ink, true));
            card.addView(row);
            if (i + 1 < names.length) ui.gap(card, 7);
        }
        return card;
    }

    private static View recentSamplesCard(Ui ui, List<Sample> raw, int index, int accent) {
        LinearLayout card = ui.card();
        LinearLayout head = ui.row();
        head.addView(ui.text("最近采样明细", 15, ui.t.ink, true));
        ui.flex(head, new View(ui.ctx));
        head.addView(ui.text("共 " + raw.size() + " 条", 11, ui.t.inkSubtle, false));
        card.addView(head);
        ui.gap(card, 10);

        ZoneId zone = ZoneId.systemDefault();
        String unit = Dashboard.UNITS[index];
        int shown = Math.min(10, raw.size());
        for (int i = 0; i < shown; i++) {
            Sample s = raw.get(raw.size() - 1 - i);
            LinearLayout row = ui.row();
            ui.pad(row, 0, 6);
            String time = Instant.ofEpochMilli(s.startMillis).atZone(zone).format(HHMM);
            row.addView(ui.tnum(time, 13, ui.t.inkMuted, false));
            ui.flex(row, new View(ui.ctx));
            String valStr = index == 3
                    ? "+" + String.format(Locale.CHINA, "%,d 步", Math.round(s.value))
                    : Dashboard.number(s.value) + (unit.isEmpty() ? "" : " " + unit);
            row.addView(ui.tnum(valStr, 14, ui.t.ink, true));
            String tag = sampleTag(index, s.value);
            if (tag != null) {
                ui.gap(row, 8);
                row.addView(ui.pill(tag, sampleTagColor(ui, index, s.value, accent)));
            }
            card.addView(row);
            if (i + 1 < shown) card.addView(ui.divider());
        }
        return card;
    }

    private static String sampleTag(int index, double v) {
        if (index == 0) return v < 60 ? "偏低" : v < 90 ? "平稳" : v < 115 ? "活跃" : "偏高";
        if (index == 4) return v >= 95 ? "正常" : "偏低";
        if (index == 5) return Dashboard.stressLabel(v);
        return null;
    }

    private static int sampleTagColor(Ui ui, int index, double v, int fallback) {
        if (index == 0) return v < 60 ? ui.t.cyan : v < 90 ? ui.t.green : v < 115 ? ui.t.orange : ui.t.red;
        if (index == 4) return v >= 95 ? ui.t.green : ui.t.orange;
        if (index == 5) return v < 30 ? ui.t.green : v < 60 ? ui.t.blue : v < 80 ? ui.t.orange : ui.t.red;
        return fallback;
    }

    private static TextView modeChip(Ui ui, String label, boolean active, int accent, Runnable action) {
        TextView chip = ui.text(label, 11, active ? accent : ui.t.inkMuted, active);
        ui.pad(chip, 11, 5);
        chip.setBackground(ui.shape(active ? ui.t.tint(accent) : ui.t.bgSurface2, 999));
        chip.setOnClickListener(v -> { if (!active) { ui.hapticTick(v); action.run(); } });
        return chip;
    }

    private static View sleepBreakdownCard(Ui ui, DayLog day, List<Sample> sleep) {
        long awake = stageSec(sleep, 5), rem = stageSec(sleep, 4), light = stageSec(sleep, 2), deep = stageSec(sleep, 3);
        long total = Math.max(1, awake + rem + light + deep);
        long asleep = rem + light + deep;

        LinearLayout card = ui.card();
        LinearLayout head = ui.row();
        head.addView(ui.text("睡眠阶段占比", 15, ui.t.ink, true));
        ui.flex(head, new View(ui.ctx));
        int eff = (int) Math.round(asleep * 100.0 / total);
        head.addView(ui.pill("效率 " + eff + "%", ui.t.indigo));
        card.addView(head);
        ui.gap(card, 6);

        ZoneId zone = ZoneId.systemDefault();
        String bed = Instant.ofEpochMilli(sleep.get(0).startMillis).atZone(zone).format(HHMM);
        String wake = Instant.ofEpochMilli(sleep.get(sleep.size() - 1).endMillis).atZone(zone).format(HHMM);
        card.addView(ui.text("入睡 " + bed + "  →  醒来 " + wake, 12, ui.t.inkMuted, false));
        ui.gap(card, 10);

        card.addView(new RangeGaugeView.StackedBar(ui.ctx,
                new float[]{deep, light, rem, awake},
                new int[]{ui.t.indigo, ui.t.blue, ui.t.cyan, ui.t.orange}),
                new LinearLayout.LayoutParams(-1, ui.dp(10)));
        ui.gap(card, 12);

        String[] names = {"深睡", "核心浅睡", "快速眼动 REM", "清醒"};
        long[] secs = {deep, light, rem, awake};
        int[] cols = {ui.t.indigo, ui.t.blue, ui.t.cyan, ui.t.orange};
        for (int i = 0; i < 4; i++) {
            LinearLayout row = ui.row();
            row.addView(ui.text("● " + names[i], 13, cols[i], true));
            ui.flex(row, new View(ui.ctx));
            int pct = (int) Math.round(secs[i] * 100.0 / total);
            row.addView(ui.tnum(formatDur(secs[i]) + "  (" + pct + "%)", 13, ui.t.ink, true));
            card.addView(row);
            if (i < 3) ui.gap(card, 7);
        }

        Double sleepHr = day.sleepingHeartRate(day.get(Sample.HEART_RATE));
        if (sleepHr != null) {
            ui.gap(card, 10);
            card.addView(ui.divider());
            ui.gap(card, 10);
            LinearLayout hrRow = ui.row();
            hrRow.addView(ui.text("睡眠期间平均心率", 13, ui.t.inkMuted, false));
            ui.flex(hrRow, new View(ui.ctx));
            hrRow.addView(ui.tnum(Math.round(sleepHr) + " bpm", 14, ui.t.red, true));
            card.addView(hrRow);
        }
        return card;
    }

    private static List<DayLog> loadLogs(DayLog current, int days, RingStore store, String ring) {
        if (days <= 1 || store == null) return Collections.singletonList(current);
        LocalDate start = current.date.minusDays(days - 1L);
        List<DayLog> loaded = store.readRange(ring, start, current.date);
        if (!loaded.isEmpty()) loaded.set(loaded.size() - 1, current);
        return loaded;
    }

    private static Double computeBaseline(DayLog day, int index, RingStore store, String ring) {
        if (store == null || ring == null || ring.isEmpty()) return null;
        if (index != 1 && index != 6) return null;
        List<DayLog> week = store.readRange(ring, day.date.minusDays(7), day.date);
        return InsightsEngine.baselineMean(day.date, week, Dashboard.FIELDS[index]);
    }

    private static ChartBundle buildChart(DayLog day, List<DayLog> logs, int index, int rangeIdx,
                                          boolean altMode, Sample latestTemp, Double baseline, int stepGoal) {
        if (rangeIdx == 0) {
            return buildDayChart(day, index, altMode, latestTemp, baseline, stepGoal);
        }
        return buildMultiDayChart(logs, index, rangeIdx, baseline, stepGoal);
    }

    private static ChartBundle buildDayChart(DayLog day, int index, boolean altMode,
                                             Sample latestTemp, Double baseline, int stepGoal) {
        ZoneId zone = ZoneId.systemDefault();
        long dayStart = day.date.atStartOfDay(zone).toInstant().toEpochMilli();
        long daySpan = 24L * 3600_000L;
        String dateText = day.date.format(MD);
        String unit = Dashboard.UNITS[index];

        List<Sample> values = index == 3 ? day.get(Sample.STEPS) : day.get(Dashboard.FIELDS[index]);
        boolean recentFallback = index == 6 && values.isEmpty() && latestTemp != null;
        if (recentFallback) values = Collections.singletonList(latestTemp);

        List<HealthChartView.Bucket> buckets = new ArrayList<>();
        HealthChartView.Mode mode;
        Double refLine = null, bandLow = null, bandHigh = null;
        String refLabel = null;
        String[] xLabels = {"00:00", "12:00", "24:00"};
        String defVal = "暂无数据", defUnit = "", defSub = dateText + " · 触摸图表可定位时间";
        String[] statK, statV;

        if (index == 0) {
            mode = HealthChartView.Mode.RANGE_CAPSULE;
            double[] mins = new double[24], maxs = new double[24], sums = new double[24];
            int[] cnts = new int[24];
            double gMin = Double.MAX_VALUE, gMax = -Double.MAX_VALUE;
            for (Sample s : values) {
                int h = Instant.ofEpochMilli(s.startMillis).atZone(zone).getHour();
                if (cnts[h] == 0) { mins[h] = maxs[h] = s.value; }
                else { mins[h] = Math.min(mins[h], s.value); maxs[h] = Math.max(maxs[h], s.value); }
                sums[h] += s.value; cnts[h]++;
                gMin = Math.min(gMin, s.value); gMax = Math.max(gMax, s.value);
            }
            for (int h = 0; h < 24; h++) {
                if (cnts[h] == 0) continue;
                String tl = String.format(Locale.ROOT, "%02d:00–%02d:59", h, h);
                String vl = Math.round(mins[h]) == Math.round(maxs[h])
                        ? Math.round(mins[h]) + " bpm" : Math.round(mins[h]) + "–" + Math.round(maxs[h]) + " bpm";
                buckets.add(new HealthChartView.Bucket((h + 0.5f) / 24f, (h + 0.5f) / 24f,
                        mins[h], maxs[h], sums[h] / cnts[h], tl, vl));
            }
            Double sleepHr = day.sleepingHeartRate(values);
            if (sleepHr != null) { refLine = sleepHr; refLabel = "睡眠心率 " + Math.round(sleepHr); }
            if (!values.isEmpty()) {
                defVal = Math.round(gMin) == Math.round(gMax) ? String.valueOf(Math.round(gMin))
                        : Math.round(gMin) + "–" + Math.round(gMax);
                defUnit = "bpm";
                defSub = dateText + " · 日均 " + Math.round(day.mean(Sample.HEART_RATE)) + " bpm";
            }
            statK = new String[]{"睡眠均值", "当日最低", "当日最高"};
            statV = new String[]{
                    sleepHr == null ? "—" : Math.round(sleepHr) + " bpm",
                    values.isEmpty() ? "—" : Math.round(gMin) + " bpm",
                    values.isEmpty() ? "—" : Math.round(gMax) + " bpm"};
        } else if (index == 2) {
            mode = HealthChartView.Mode.SLEEP_HYPNOGRAM;
            long minT = Long.MAX_VALUE, maxT = Long.MIN_VALUE;
            for (Sample s : values) {
                if ((int) s.value < 2 || (int) s.value > 5) continue;
                minT = Math.min(minT, s.startMillis);
                maxT = Math.max(maxT, Math.max(s.startMillis + 60_000L, s.endMillis));
            }
            if (maxT > minT) {
                long span = maxT - minT;
                xLabels = new String[]{
                        Instant.ofEpochMilli(minT).atZone(zone).format(HHMM),
                        Instant.ofEpochMilli(minT + span / 2).atZone(zone).format(HHMM),
                        Instant.ofEpochMilli(maxT).atZone(zone).format(HHMM)};
                for (Sample s : values) {
                    int st = (int) s.value;
                    if (st < 2 || st > 5) continue;
                    float x1 = (s.startMillis - minT) / (float) span;
                    float x2 = (Math.max(s.startMillis + 60_000L, s.endMillis) - minT) / (float) span;
                    String tl = Instant.ofEpochMilli(s.startMillis).atZone(zone).format(HHMM) + "–"
                            + Instant.ofEpochMilli(s.endMillis).atZone(zone).format(HHMM);
                    long durM = Math.max(1, (s.endMillis - s.startMillis) / 60_000L);
                    buckets.add(new HealthChartView.Bucket(x1, x2, st, st, st, tl,
                            Dashboard.stage(st) + " · " + durM + "分"));
                }
            }
            Long sec = day.sleepingSeconds();
            if (sec != null && sec > 0) {
                defVal = formatDur(sec);
                defSub = dateText + " · 有效睡眠总时长";
            }
            statK = new String[]{"深睡", "REM", "浅睡"};
            statV = new String[]{formatDur(stageSec(values, 3)), formatDur(stageSec(values, 4)),
                    formatDur(stageSec(values, 2))};
        } else if (index == 3) {
            if (altMode) {
                mode = HealthChartView.Mode.SMOOTH_AREA;
                List<Sample> cum = day.cumulativeSteps();
                for (Sample s : cum) {
                    float x = (s.startMillis - dayStart) / (float) daySpan;
                    String tl = Instant.ofEpochMilli(s.startMillis).atZone(zone).format(HHMM);
                    buckets.add(new HealthChartView.Bucket(x, s.value, tl,
                            String.format(Locale.CHINA, "%,d 步", Math.round(s.value))));
                }
                refLine = Double.valueOf(stepGoal);
                refLabel = "目标 " + String.format(Locale.CHINA, "%,d", stepGoal);
            } else {
                mode = HealthChartView.Mode.BAR;
                long[] hourly = new long[24];
                for (Sample s : values) {
                    int h = Instant.ofEpochMilli(s.startMillis).atZone(zone).getHour();
                    hourly[h] += Math.max(0, Math.round(s.value));
                }
                for (int h = 0; h < 24; h++) {
                    if (hourly[h] <= 0) continue;
                    String tl = String.format(Locale.ROOT, "%02d:00–%02d:59", h, h);
                    buckets.add(new HealthChartView.Bucket((h + 0.5f) / 24f, hourly[h], tl,
                            String.format(Locale.CHINA, "%,d 步", hourly[h])));
                }
            }
            Long total = day.steps();
            if (total != null) {
                defVal = String.format(Locale.CHINA, "%,d", total);
                defUnit = "步";
                defSub = dateText + " · 目标完成 " + Math.round(total * 100.0 / Math.max(1, stepGoal)) + "%";
            }
            statK = new String[]{"当日累计", "每日目标", "活跃时段"};
            statV = new String[]{total == null ? "—" : String.format(Locale.CHINA, "%,d", total),
                    String.format(Locale.CHINA, "%,d", stepGoal), buckets.size() + " 小时"};
        } else {
            mode = index == 4 ? HealthChartView.Mode.SPO2_CAPSULE
                    : index == 5 ? HealthChartView.Mode.STRESS_BAR
                    : (index == 6 && !altMode && baseline != null) ? HealthChartView.Mode.TEMP_DEVIATION
                    : HealthChartView.Mode.SMOOTH_AREA;
            if (index == 4) { bandLow = 95.0; bandHigh = 100.0; }
            if (index == 1 && baseline != null) {
                bandLow = Math.max(5, baseline * 0.88);
                bandHigh = baseline * 1.12;
                refLine = baseline;
                refLabel = "7日基线 " + Math.round(baseline) + " ms";
            }
            if (index == 6 && baseline != null) {
                refLine = baseline;
                refLabel = "基线 " + Dashboard.number(baseline) + "°C";
            }
            double gMin = Double.MAX_VALUE, gMax = -Double.MAX_VALUE;
            for (Sample s : values) {
                gMin = Math.min(gMin, s.value); gMax = Math.max(gMax, s.value);
                float x = recentFallback ? 0.5f : (s.startMillis - dayStart) / (float) daySpan;
                String tl = Instant.ofEpochMilli(s.startMillis).atZone(zone).format(HHMM);
                String vl = index == 5
                        ? Dashboard.number(s.value) + " · " + Dashboard.stressLabel(s.value)
                        : Dashboard.number(s.value) + (unit.isEmpty() ? "" : " " + unit);
                buckets.add(new HealthChartView.Bucket(x, s.value, tl, vl));
            }
            Double mean = recentFallback ? Double.valueOf(latestTemp.value) : day.mean(Dashboard.FIELDS[index]);
            if (mean != null) {
                if (index == 6 && !altMode && baseline != null && !recentFallback) {
                    defVal = String.format(Locale.ROOT, "%+.1f", mean - baseline);
                    defUnit = "°C";
                    defSub = dateText + " · 绝对均值 " + Dashboard.number(mean) + " °C";
                } else {
                    defVal = Dashboard.number(mean);
                    defUnit = index == 5 ? Dashboard.stressLabel(mean) : unit;
                    defSub = recentFallback ? "当天暂无数据，显示最近一次采样" : dateText + " · 当日均值";
                }
            }
            statK = new String[]{"样本数", "最低", "最高"};
            statV = new String[]{String.valueOf(values.size()),
                    values.isEmpty() ? "—" : Dashboard.number(gMin),
                    values.isEmpty() ? "—" : Dashboard.number(gMax)};
        }

        return new ChartBundle(mode, buckets, xLabels, refLine, refLabel, bandLow, bandHigh,
                dateText + " · " + Dashboard.LABELS[index], defVal, defUnit, defSub, statK, statV);
    }

    private static ChartBundle buildMultiDayChart(List<DayLog> logs, int index, int rangeIdx,
                                                  Double baseline, int stepGoal) {
        int n = Math.max(1, logs.size());
        String unit = Dashboard.UNITS[index];
        String rangeName = RANGES[rangeIdx];
        LocalDate firstDate = logs.get(0).date;
        LocalDate lastDate = logs.get(n - 1).date;
        String[] xLabels = {firstDate.format(MD), logs.get(n / 2).date.format(MD), lastDate.format(MD)};

        List<HealthChartView.Bucket> buckets = new ArrayList<>();
        HealthChartView.Mode mode = (index == 0) ? HealthChartView.Mode.RANGE_CAPSULE
                : (index == 4) ? HealthChartView.Mode.SPO2_CAPSULE
                : (index == 5) ? HealthChartView.Mode.STRESS_BAR
                : (index == 2 || index == 3) ? HealthChartView.Mode.BAR
                : HealthChartView.Mode.SMOOTH_AREA;

        double sum = 0, gMin = Double.MAX_VALUE, gMax = -Double.MAX_VALUE;
        int validDays = 0;

        for (int i = 0; i < n; i++) {
            DayLog log = logs.get(i);
            float x = n == 1 ? 0.5f : i / (float) (n - 1);
            String tl = log.date.format(MD);

            if (index == 2) {
                Long sec = log.sleepingSeconds();
                if (sec == null || sec <= 0) continue;
                double hrs = sec / 3600.0;
                buckets.add(new HealthChartView.Bucket(x, hrs, tl, formatDur(sec)));
                sum += hrs; validDays++;
                gMin = Math.min(gMin, hrs); gMax = Math.max(gMax, hrs);
            } else if (index == 3) {
                Long st = log.steps();
                if (st == null || st <= 0) continue;
                buckets.add(new HealthChartView.Bucket(x, st, tl, String.format(Locale.CHINA, "%,d 步", st)));
                sum += st; validDays++;
                gMin = Math.min(gMin, st); gMax = Math.max(gMax, st);
            } else {
                List<Sample> list = log.get(Dashboard.FIELDS[index]);
                if (list.isEmpty()) continue;
                double dMin = Double.MAX_VALUE, dMax = -Double.MAX_VALUE, dSum = 0;
                for (Sample s : list) {
                    dMin = Math.min(dMin, s.value); dMax = Math.max(dMax, s.value); dSum += s.value;
                }
                double mean = dSum / list.size();
                String vl = (index == 0 || index == 4) && Math.round(dMin) != Math.round(dMax)
                        ? Dashboard.number(dMin) + "–" + Dashboard.number(dMax) + " " + unit
                        : Dashboard.number(mean) + (unit.isEmpty() ? "" : " " + unit);
                buckets.add(new HealthChartView.Bucket(x, x, dMin, dMax, mean, tl, vl));
                sum += mean; validDays++;
                gMin = Math.min(gMin, dMin); gMax = Math.max(gMax, dMax);
            }
        }

        Double refLine = index == 3 ? Double.valueOf(stepGoal) : (index == 2 ? Double.valueOf(7.5) : baseline);
        String refLabel = index == 3 ? "目标 " + String.format(Locale.CHINA, "%,d", stepGoal)
                : index == 2 ? "建议 7.5h" : null;
        Double bandLow = index == 4 ? Double.valueOf(95.0) : null;
        Double bandHigh = index == 4 ? Double.valueOf(100.0) : null;

        String defVal = "暂无数据", defUnit = "";
        if (validDays > 0) {
            double avg = sum / validDays;
            if (index == 2) {
                defVal = formatDur(Math.round(avg * 3600));
            } else if (index == 3) {
                defVal = String.format(Locale.CHINA, "%,d", Math.round(avg));
                defUnit = "步/天";
            } else {
                defVal = Dashboard.number(avg);
                defUnit = unit;
            }
        }
        String periodText = firstDate.format(MD) + " – " + lastDate.format(MD);
        String[] statK = {"有数据天数", "区间最低", "区间最高"};
        String[] statV = {
                validDays + " / " + n + " 天",
                validDays == 0 ? "—" : (index == 2 ? formatDur(Math.round(gMin * 3600)) : Dashboard.number(gMin)),
                validDays == 0 ? "—" : (index == 2 ? formatDur(Math.round(gMax * 3600)) : Dashboard.number(gMax))
        };

        return new ChartBundle(mode, buckets, xLabels, refLine, refLabel, bandLow, bandHigh,
                "近" + rangeName + "日均 · " + Dashboard.LABELS[index], defVal, defUnit,
                periodText + " · 共 " + validDays + " 天记录", statK, statV);
    }

    private static long stageSec(List<Sample> values, int stage) {
        long sec = 0;
        for (Sample s : values) if ((int) s.value == stage) sec += Math.max(0, (s.endMillis - s.startMillis) / 1000L);
        return sec;
    }

    private static String formatDur(long seconds) {
        if (seconds <= 0) return "—";
        long mins = seconds / 60;
        return mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m" : mins + "m";
    }

    private static String aboutText(int index) {
        switch (index) {
            case 0: return "日常心率统计已自动剔除已记录的运动时段，帮助客观观察静息心率与恢复趋势。静息心率长期平稳走低通常代表心肺适应度提升。";
            case 1: return "心率变异性（HRV）反映自主神经系统平衡状态。相比绝对数值，更建议关注与自己近 7 日个人基线的相对变化。";
            case 2: return "睡眠分期由戒指夜间传感器推算，深睡有助于体能恢复，REM 快速眼动有助于记忆与情绪整理。跨夜睡眠归属至醒来日期。";
            case 3: return "步数由戒指计步统计，距离与活动热量根据身高和体重估算，仅供日常活动量参考。";
            case 4: return "血氧饱和度（SpO2）正常参考范围通常在 95%–100%。佩戴过松或手指低温可能影响光学采样准确度。";
            case 5: return "压力值结合心率与变异性推算，0–29 放松、30–59 正常、60–79 中等、80 以上偏高。持续偏高时建议适当深呼吸放松。";
            case 6: return "指端皮温受环境温度与外周循环影响较大，对比个人连续多日基线的相对偏差比单次绝对温度更有趋势参考意义。";
            default: return "健康数据仅作日常趋势参考，不构成医疗诊断。";
        }
    }

    private static final class ChartBundle {
        final HealthChartView.Mode mode;
        final List<HealthChartView.Bucket> buckets;
        final String[] xLabels;
        final Double refLine, bandLow, bandHigh;
        final String refLabel, defaultKicker, defaultValue, defaultUnit, defaultSubtitle;
        final String[] statKeys, statVals;

        ChartBundle(HealthChartView.Mode mode, List<HealthChartView.Bucket> buckets, String[] xLabels,
                    Double refLine, String refLabel, Double bandLow, Double bandHigh,
                    String defaultKicker, String defaultValue, String defaultUnit, String defaultSubtitle,
                    String[] statKeys, String[] statVals) {
            this.mode = mode; this.buckets = buckets; this.xLabels = xLabels;
            this.refLine = refLine; this.refLabel = refLabel; this.bandLow = bandLow; this.bandHigh = bandHigh;
            this.defaultKicker = defaultKicker; this.defaultValue = defaultValue;
            this.defaultUnit = defaultUnit; this.defaultSubtitle = defaultSubtitle;
            this.statKeys = statKeys; this.statVals = statVals;
        }
    }
}
