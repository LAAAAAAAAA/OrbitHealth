package io.github.xleaptic;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Orbit Health 2.0 Body Composition Center:
 * Weight hero with delta + mini spark + 5-zone BMI ruler + stacked Muscle/Fat/Water bar +
 * 6 body metrics with health zone badges & inline mini gauges + live-scrubbing charts.
 */
final class BodyPanel {
    interface Listener {
        void changed();
        void message(String text);
        void assistant();
        void editProfile();
        void weigh();
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("M月d日 HH:mm");
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M月d日");
    private static final String[] KEYS = {"body_fat", "bmi", "muscle", "water", "visceral", "bmr"};
    private static final String[] LABELS = {"体脂率", "BMI", "肌肉量", "水分率", "内脏脂肪", "基础代谢"};
    private static final String[] UNITS = {"%", "", "kg", "%", "级", "kcal"};
    private static final FitnessIconView.Kind[] ICONS = {
            FitnessIconView.Kind.BODY_FAT, FitnessIconView.Kind.BMI, FitnessIconView.Kind.MUSCLE,
            FitnessIconView.Kind.WATER, FitnessIconView.Kind.VISCERAL, FitnessIconView.Kind.BMR};

    private final Activity activity;
    private final Ui ui;
    private final BodyStore store;
    private final ExecutorService storage;
    private final Listener listener;
    private int detailRange = 0; // 0=全部/日, 1=周, 2=月
    private YearMonth month = YearMonth.now();

    BodyPanel(Activity activity, Ui ui, BodyStore store, ExecutorService storage, Listener listener) {
        this.activity = activity;
        this.ui = ui;
        this.store = store;
        this.storage = storage;
        this.listener = listener;
    }

    private int metricColor(int index) {
        switch (index) {
            case 0: return ui.t.red;
            case 1: return ui.t.teal;
            case 2: return ui.t.orange;
            case 3: return ui.t.blue;
            case 4: return ui.t.purple;
            default: return ui.t.green;
        }
    }

    void show(LinearLayout p, BodyMetrics current) {
        p.setClipChildren(false);
        p.setClipToPadding(false);

        // Gentle inline banner instead of disruptive startup AlertDialog
        if (!store.profileComplete()) {
            LinearLayout banner = ui.accentCard();
            LinearLayout row = ui.row();
            row.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.PROFILE, ui.t.teal), ui.dp(38), ui.dp(38));
            ui.gap(row, 12);
            LinearLayout info = ui.col();
            info.addView(ui.display("完善个人资料以解锁体脂估算", 15, ui.t.ink));
            ui.gap(info, 2);
            info.addView(ui.text("填写身高、出生日期与生理性别后，自动计算 BMI 与 5 项体成分", 12, ui.t.inkMuted, false));
            ui.flex(row, info);
            ui.gap(row, 8);
            row.addView(ui.pill("去完善 ›", ui.t.teal));
            banner.addView(row);
            ui.floatingClick(banner, listener::editProfile);
            p.addView(banner);
            ui.gap(p, 12);
        }

        List<BodyMetrics> recent = store.recent(10);
        BodyMetrics previous = recent.size() >= 2 ? recent.get(1) : null;

        // 1) Weight + BMI + Composition Hero Card
        LinearLayout hero = ui.heroCard();
        LinearLayout top = ui.row();
        top.addView(FitnessIconView.glyph(ui.ctx, FitnessIconView.Kind.BODY, ui.t.teal, true), ui.dp(17), ui.dp(17));
        ui.gap(top, 6);
        top.addView(ui.text("最新体重", 13, ui.t.teal, true));
        ui.flex(top, new View(ui.ctx));
        String ts = current == null ? "去称重 ›"
                : Instant.ofEpochMilli(current.measuredAt).atZone(ZoneId.systemDefault()).format(STAMP) + " ›";
        top.addView(ui.text(ts, 11, ui.t.inkSubtle, false));
        hero.addView(top);
        ui.gap(hero, 8);

        LinearLayout valRow = ui.row();
        valRow.setGravity(Gravity.BOTTOM);
        LinearLayout leftVal = ui.col();
        leftVal.addView(ui.metricValue(current == null ? "暂无数据" : Dashboard.number(current.weightKg),
                "kg", 34, current == null ? ui.t.inkMuted : ui.t.ink));
        if (current != null && previous != null && previous.weightKg != null) {
            ui.gap(leftVal, 5);
            double delta = current.weightKg - previous.weightKg;
            String dStr = Math.abs(delta) < 0.05 ? "与上次持平"
                    : (delta < 0 ? "↓ " : "↑ ") + String.format(Locale.ROOT, "%.1f kg 较上次", Math.abs(delta));
            leftVal.addView(ui.pill(dStr, delta <= 0 ? ui.t.green : ui.t.orange),
                    new LinearLayout.LayoutParams(-2, -2));
        } else if (current == null) {
            ui.gap(leftVal, 4);
            leftVal.addView(ui.text("赤脚站上小米体脂秤 2 即可自动记录", 12, ui.t.inkMuted, false));
        }
        ui.flex(valRow, leftVal);

        // Mini recent weight sparkline
        List<Sample> sparkPoints = new ArrayList<>();
        for (int i = recent.size() - 1; i >= 0; i--) {
            BodyMetrics m = recent.get(i);
            sparkPoints.add(new Sample("weight", m.measuredAt, m.measuredAt, m.weightKg));
        }
        valRow.addView(new MiniSparkView(ui.ctx, ui.t, MiniSparkView.Kind.WEIGHT_SPARK,
                sparkPoints, ui.t.teal, null), ui.dp(110), ui.dp(44));
        hero.addView(valRow);

        // 5-zone BMI Ruler
        Double bmi = current == null ? null : valueWithHeight(current, "bmi");
        if (bmi != null) {
            ui.gap(hero, 14);
            ZoneEval eval = evaluate("bmi", bmi, store.sex());
            LinearLayout bmiHead = ui.row();
            bmiHead.addView(ui.text("BMI " + Dashboard.number(bmi), 13, ui.t.ink, true));
            ui.flex(bmiHead, new View(ui.ctx));
            bmiHead.addView(ui.pill(eval.label, eval.color));
            hero.addView(bmiHead);
            hero.addView(new RangeGaugeView(ui.ctx, ui.t, eval.position,
                    new int[]{ui.t.cyan, ui.t.green, ui.t.yellow, ui.t.orange, ui.t.red},
                    eval.color, new String[]{"偏瘦", "标准", "超重", "偏胖", "肥胖"}),
                    new LinearLayout.LayoutParams(-1, ui.dp(34)));
        }

        // Stacked Body Composition Bar (Muscle / Fat / Other)
        Double fat = current == null ? null : valueWithHeight(current, "body_fat");
        Double muscle = current == null ? null : valueWithHeight(current, "muscle");
        if (current != null && fat != null && muscle != null && current.weightKg != null && current.weightKg > 0) {
            ui.gap(hero, 10);
            float fatKg = (float) (current.weightKg * fat / 100.0);
            float musKg = muscle.floatValue();
            float otherKg = Math.max(1f, current.weightKg.floatValue() - fatKg - musKg);
            hero.addView(new RangeGaugeView.StackedBar(ui.ctx,
                    new float[]{musKg, fatKg, otherKg},
                    new int[]{ui.t.orange, ui.t.red, ui.t.cyan}),
                    new LinearLayout.LayoutParams(-1, ui.dp(9)));
            ui.gap(hero, 7);
            LinearLayout leg = ui.row();
            leg.addView(legendDot("肌肉 " + Dashboard.number(muscle) + "kg", ui.t.orange));
            ui.flex(leg, new View(ui.ctx));
            leg.addView(legendDot("体脂 " + Dashboard.number(fat) + "%", ui.t.red));
            ui.flex(leg, new View(ui.ctx));
            leg.addView(legendDot("其他 " + Dashboard.number(otherKg) + "kg", ui.t.cyan));
            hero.addView(leg);
        }

        ui.floatingClick(hero, () -> {
            if (current == null) listener.weigh();
            else GlassDetailDialog.show(ui, hero, "体重趋势", content -> showDetail(content, "weight"));
        });
        p.addView(hero);

        // 2) 6 Body Metrics with status pills and mini range gauges
        ui.section(p, "身体成分指标", "立即称重 ›", listener::weigh);
        for (int i = 0; i < KEYS.length; i += 2) {
            LinearLayout pair = ui.row();
            pair.setClipChildren(false);
            pair.addView(tile(current, i), new LinearLayout.LayoutParams(0, ui.dp(132), 1));
            ui.gap(pair, 12);
            pair.addView(tile(current, i + 1), new LinearLayout.LayoutParams(0, ui.dp(132), 1));
            p.addView(pair);
            ui.gap(p, 12);
        }

        // Quick AI Fusion bridge card
        LinearLayout aiBridge = ui.accentCard();
        LinearLayout row = ui.row();
        row.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.ASSISTANT, ui.t.indigo), ui.dp(38), ui.dp(38));
        ui.gap(row, 12);
        LinearLayout info = ui.col();
        info.addView(ui.display("融合 AI 健康解读", 16, ui.t.ink));
        ui.gap(info, 2);
        info.addView(ui.text("结合体脂变化与戒指心率睡眠，生成周期建议", 12, ui.t.inkMuted, false));
        ui.flex(row, info);
        row.addView(ui.text("›", 20, ui.t.inkMuted, false));
        aiBridge.addView(row);
        ui.floatingClick(aiBridge, listener::assistant);
        p.addView(aiBridge);
    }

    private View legendDot(String label, int color) {
        LinearLayout r = ui.row();
        r.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        View dot = new View(ui.ctx);
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        gd.setColor(color);
        dot.setBackground(gd);
        r.addView(dot, ui.dp(7), ui.dp(7));
        ui.gap(r, 5);
        r.addView(ui.text(label, 11, ui.t.inkMuted, false));
        return r;
    }

    private View tile(BodyMetrics current, int index) {
        String key = KEYS[index];
        int accent = metricColor(index);
        Double val = valueWithHeight(current, key);
        ZoneEval eval = val == null ? null : evaluate(key, val, store.sex());

        LinearLayout card = ui.card();
        LinearLayout head = ui.row();
        head.addView(FitnessIconView.glyph(ui.ctx, ICONS[index], accent, true), ui.dp(16), ui.dp(16));
        ui.gap(head, 5);
        head.addView(ui.text(LABELS[index], 12, accent, true));
        ui.flex(head, new View(ui.ctx));
        if (eval != null) {
            head.addView(ui.pill(eval.label, eval.color));
        } else {
            head.addView(ui.text("›", 15, ui.t.inkSubtle, false));
        }
        card.addView(head);
        ui.gap(card, 10);

        card.addView(ui.metricValue(val == null ? "—" : Dashboard.number(val), UNITS[index], 22,
                val == null ? ui.t.inkMuted : ui.t.ink));

        ui.flex(card, new View(ui.ctx));
        if (eval != null) {
            card.addView(new RangeGaugeView(ui.ctx, ui.t, eval.position,
                    new int[]{ui.t.cyan, ui.t.green, ui.t.orange, ui.t.red}, eval.color, null),
                    new LinearLayout.LayoutParams(-1, ui.dp(14)));
        } else {
            card.addView(ui.text("等待阻抗估算", 11, ui.t.inkSubtle, false));
        }

        ui.floatingClick(card, () -> GlassDetailDialog.show(ui, card, LABELS[index],
                content -> showDetail(content, key)));
        return card;
    }

    void showDetail(LinearLayout p, String key) {
        p.removeAllViews();
        LinearLayout modes = ui.segmentedControl(new String[]{"全部记录", "近 7 天", "按月统计"}, detailRange, idx -> {
            detailRange = idx;
            showDetail(p, key);
        });
        p.addView(modes);
        ui.gap(p, 12);

        boolean monthly = detailRange == 2;
        boolean weekly = detailRange == 1;
        List<Sample> points = new ArrayList<>();
        if (monthly) {
            LinearLayout nav = ui.row();
            Button prev = ui.button("‹", false, () -> { month = month.minusMonths(1); showDetail(p, key); });
            Button next = ui.button("›", false, () -> { month = month.plusMonths(1); showDetail(p, key); });
            prev.setPadding(0, 0, 0, 0); next.setPadding(0, 0, 0, 0);
            nav.addView(prev, ui.dp(40), ui.dp(38));
            TextView mTitle = ui.display(month.getYear() + "年" + month.getMonthValue() + "月", 17, ui.t.ink);
            mTitle.setGravity(Gravity.CENTER);
            ui.flex(nav, mTitle);
            nav.addView(next, ui.dp(40), ui.dp(38));
            ui.enable(next, month.isBefore(YearMonth.now()));
            p.addView(nav);
            ui.gap(p, 12);
            ZoneId zone = ZoneId.systemDefault();
            long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            points = BodyTrend.dailyAverages(store.between(start, end), month, key, store.height());
        } else {
            List<BodyMetrics> records;
            if (weekly) {
                ZoneId zone = ZoneId.systemDefault();
                LocalDate end = LocalDate.now();
                long start = end.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
                long limit = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
                records = store.between(start, limit);
            } else {
                records = store.recent(120);
                Collections.reverse(records);
            }
            for (BodyMetrics item : records) {
                Double value = valueWithHeight(item, key);
                if (value != null) points.add(new Sample(key, item.measuredAt, item.measuredAt, value));
            }
        }

        String label = label(key), unit = unit(key);
        int accent = ui.t.teal;
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) accent = metricColor(i);

        List<HealthChartView.Bucket> buckets = new ArrayList<>();
        String[] xLabels = monthly ? new String[]{"1日", "15日", month.lengthOfMonth() + "日"}
                : new String[]{"较早", "趋势", "最近"};
        ZoneId zone = ZoneId.systemDefault();
        if (!points.isEmpty()) {
            long tMin = points.get(0).startMillis;
            long tMax = points.get(points.size() - 1).startMillis;
            if (!monthly && points.size() >= 2) {
                xLabels = new String[]{
                        Instant.ofEpochMilli(tMin).atZone(zone).format(MD),
                        Instant.ofEpochMilli(tMin + (tMax - tMin) / 2).atZone(zone).format(MD),
                        Instant.ofEpochMilli(tMax).atZone(zone).format(MD)};
            }
            for (int i = 0; i < points.size(); i++) {
                Sample pt = points.get(i);
                float xNorm;
                if (monthly) {
                    int dom = Instant.ofEpochMilli(pt.startMillis).atZone(zone).getDayOfMonth();
                    xNorm = (dom - 0.5f) / month.lengthOfMonth();
                } else {
                    xNorm = points.size() == 1 ? 0.5f : i / (float) (points.size() - 1);
                }
                String tl = Instant.ofEpochMilli(pt.startMillis).atZone(zone).format(monthly ? MD : STAMP);
                String vl = Dashboard.number(pt.value) + (unit.isEmpty() ? "" : " " + unit);
                buckets.add(new HealthChartView.Bucket(xNorm, pt.value, tl, vl));
            }
        }

        LinearLayout hero = ui.heroCard();
        Double latest = points.isEmpty() ? null : points.get(points.size() - 1).value;
        final String defKicker = monthly ? "当月每日均值 · " + label : weekly ? "近 7 天 · " + label : "测量历史 · " + label;
        final String defVal = latest == null ? "暂无数据" : Dashboard.number(latest);
        final String defSub = monthly ? "触摸柱状图查看当日均值" : "触摸曲线查看各次称重数值";

        LinearLayout meta = ui.row();
        final TextView kicker = ui.eyebrow(defKicker, accent);
        ui.flex(meta, kicker);
        final TextView scrub = ui.pill("触摸搓动中", accent);
        scrub.setVisibility(View.INVISIBLE);
        meta.addView(scrub);
        hero.addView(meta);
        ui.gap(hero, 4);

        final TextView bigVal = ui.metricValue(defVal, unit, 34, ui.t.ink);
        hero.addView(bigVal);
        ui.gap(hero, 3);
        final TextView sub = ui.text(defSub, 12, ui.t.inkMuted, false);
        hero.addView(sub);
        ui.gap(hero, 10);

        final int fAccent = accent;
        HealthChartView chart = new HealthChartView(ui.ctx, ui.t,
                monthly ? HealthChartView.Mode.BAR : HealthChartView.Mode.SMOOTH_AREA,
                accent, unit, buckets, xLabels, null, null, null, null, 0,
                b -> {
                    if (b == null) {
                        kicker.setText(defKicker);
                        bigVal.setText(ui.metricValue(defVal, unit, 34, ui.t.ink).getText());
                        sub.setText(defSub);
                        scrub.setVisibility(View.INVISIBLE);
                    } else {
                        kicker.setText("选中 · " + b.timeLabel);
                        bigVal.setText(ui.metricValue(b.valueLabel, "", 34, fAccent).getText());
                        sub.setText(label + " · 左右滑动切换时间点");
                        scrub.setVisibility(View.VISIBLE);
                    }
                });
        hero.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(220)));
        p.addView(hero);
        ui.gap(p, 12);

        Double min = null, max = null;
        for (Sample pt : points) {
            min = min == null ? pt.value : Math.min(min, pt.value);
            max = max == null ? pt.value : Math.max(max, pt.value);
        }
        LinearLayout stats = ui.row();
        stats.addView(statBox(monthly ? "有数据天数" : "记录次数", String.valueOf(points.size()), accent),
                new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(stats, 8);
        stats.addView(statBox("最低", min == null ? "—" : Dashboard.number(min), ui.t.ink),
                new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(stats, 8);
        stats.addView(statBox("最高", max == null ? "—" : Dashboard.number(max), ui.t.ink),
                new LinearLayout.LayoutParams(0, -2, 1));
        p.addView(stats);

        // Dedicated Health Reference Gauge Card
        if (latest != null && !"weight".equals(key)) {
            ui.gap(p, 12);
            ZoneEval eval = evaluate(key, latest, store.sex());
            LinearLayout refCard = ui.card();
            LinearLayout rHead = ui.row();
            rHead.addView(ui.text("当前所处健康区间", 14, ui.t.ink, true));
            ui.flex(rHead, new View(ui.ctx));
            rHead.addView(ui.pill(Dashboard.number(latest) + (unit.isEmpty() ? "" : " " + unit) + " · " + eval.label, eval.color));
            refCard.addView(rHead);
            ui.gap(refCard, 6);
            String[] rulerLabels = "bmi".equals(key)
                    ? new String[]{"偏瘦", "标准", "超重", "偏胖", "肥胖"}
                    : new String[]{"偏低", "标准", "偏高", "警戒"};
            int[] rulerCols = "bmi".equals(key)
                    ? new int[]{ui.t.cyan, ui.t.green, ui.t.yellow, ui.t.orange, ui.t.red}
                    : new int[]{ui.t.cyan, ui.t.green, ui.t.orange, ui.t.red};
            refCard.addView(new RangeGaugeView(ui.ctx, ui.t, eval.position, rulerCols, eval.color, rulerLabels),
                    new LinearLayout.LayoutParams(-1, ui.dp(34)));
            ui.gap(refCard, 6);
            refCard.addView(ui.text(referenceGuide(key, store.sex()), 11, ui.t.inkMuted, false));
            p.addView(refCard);
        }

        // Timestamped Recent Measurement History (with delete support for accidental weigh-ins)
        List<BodyMetrics> history = store.recent(15);
        List<BodyMetrics> filteredHistory = new ArrayList<>();
        for (BodyMetrics item : history) {
            if (valueWithHeight(item, key) != null) filteredHistory.add(item);
        }
        if (!filteredHistory.isEmpty()) {
            ui.gap(p, 12);
            LinearLayout histCard = ui.card();
            LinearLayout hHead = ui.row();
            hHead.addView(ui.text("最近称重记录", 15, ui.t.ink, true));
            ui.flex(hHead, new View(ui.ctx));
            hHead.addView(ui.text("点击可删除误称记录", 11, ui.t.inkSubtle, false));
            histCard.addView(hHead);
            ui.gap(histCard, 10);

            int shown = Math.min(10, filteredHistory.size());
            for (int i = 0; i < shown; i++) {
                final BodyMetrics item = filteredHistory.get(i);
                Double val = valueWithHeight(item, key);
                Double prevVal = i + 1 < filteredHistory.size() ? valueWithHeight(filteredHistory.get(i + 1), key) : null;
                LinearLayout row = ui.row();
                ui.pad(row, 0, 7);

                LinearLayout left = ui.col();
                String timeStr = Instant.ofEpochMilli(item.measuredAt).atZone(zone).format(STAMP);
                left.addView(ui.tnum(timeStr, 13, ui.t.ink, true));
                left.addView(ui.text("xiaomi_scale_2".equals(item.source) ? "小米体脂秤 2" : "手动记录",
                        11, ui.t.inkSubtle, false));
                ui.flex(row, left);

                if (val != null && prevVal != null) {
                    double diff = val - prevVal;
                    if (Math.abs(diff) >= 0.05) {
                        String dStr = (diff > 0 ? "+" : "") + String.format(Locale.ROOT, "%.1f", diff);
                        row.addView(ui.pill(dStr, diff <= 0 ? ui.t.green : ui.t.orange));
                        ui.gap(row, 8);
                    }
                }
                row.addView(ui.tnum(val == null ? "—" : Dashboard.number(val) + (unit.isEmpty() ? "" : " " + unit),
                        15, ui.t.ink, true));
                row.setOnClickListener(v -> {
                    ui.hapticTick(v);
                    GlassDetailDialog.showConfirmSheet(ui, "删除这条称重记录？",
                            "时间：" + timeStr + "\n体重：" + Dashboard.number(item.weightKg) + " kg\n删除后不可恢复。",
                            "删除记录", true, () -> storage.execute(() -> {
                                store.delete(item.measuredAt);
                                activity.runOnUiThread(() -> {
                                    listener.message("记录已删除");
                                    listener.changed();
                                    showDetail(p, key);
                                });
                            }));
                });
                histCard.addView(row);
                if (i + 1 < shown) histCard.addView(ui.divider());
            }
            p.addView(histCard);
        }
    }

    private String referenceGuide(String key, String sex) {
        boolean female = "female".equals(sex);
        switch (key) {
            case "bmi": return "中国成人参考标准：偏瘦 <18.5 · 标准 18.5–23.9 · 超重 24.0–27.9 · 肥胖 ≥28.0。";
            case "body_fat": return female ? "女性成人常见参考标准：20%–30% 为标准区间。" : "男性成人常见参考标准：11%–21% 为标准区间。";
            case "visceral": return "内脏脂肪等级：1–9 级优良 · 10–14 级偏高 · ≥15 级建议关注。";
            case "water": return female ? "女性身体水分率参考区间：45%–60%。" : "男性身体水分率参考区间：55%–65%。";
            case "muscle": return "肌肉量随身高、体重与训练习惯而异，长期稳定或温和上升为佳。";
            default: return "基础代谢（Mifflin–St Jeor）反映静息状态下每日基础热量消耗。";
        }
    }

    private LinearLayout statBox(String label, String value, int color) {
        LinearLayout box = ui.card();
        ui.pad(box, 12, 12);
        box.addView(ui.text(label, 11, ui.t.inkMuted, true));
        ui.gap(box, 4);
        box.addView(ui.tnum(value, 17, color, true));
        return box;
    }

    void showEditor(LinearLayout p) {
        int wholeHeight = (int) store.height();
        int decimalHeight = Math.min(9, Math.max(0, (int) Math.round((store.height() - wholeHeight) * 10)));
        LocalDate today = LocalDate.now(), birth = store.birthDate();
        if (birth == null) birth = today.minusYears(store.age() > 0 ? store.age() : 30);
        final String[] sex = {store.sex().isEmpty() ? "male" : store.sex()};
        final BodyMetrics latestBody = store.latest();

        // 1) Live Calculated Profile Preview Card
        LinearLayout preview = ui.accentCard();
        preview.addView(ui.eyebrow("LIVE PROFILE PREVIEW", ui.t.teal));
        ui.gap(preview, 8);
        LinearLayout previewRow = ui.row();
        final TextView liveAge = ui.tnum("—", 20, ui.t.ink, true);
        final TextView liveIdeal = ui.tnum("—", 16, ui.t.teal, true);
        final TextView liveBmi = ui.tnum("—", 20, ui.t.ink, true);

        LinearLayout col1 = ui.col(); col1.addView(ui.text("年龄", 11, ui.t.inkMuted, true)); ui.gap(col1, 2); col1.addView(liveAge);
        LinearLayout col2 = ui.col(); col2.addView(ui.text("标准体重区间", 11, ui.t.inkMuted, true)); ui.gap(col2, 2); col2.addView(liveIdeal);
        LinearLayout col3 = ui.col(); col3.addView(ui.text("当前 BMI", 11, ui.t.inkMuted, true)); ui.gap(col3, 2); col3.addView(liveBmi);
        previewRow.addView(col1, new LinearLayout.LayoutParams(0, -2, 0.8f));
        previewRow.addView(col2, new LinearLayout.LayoutParams(0, -2, 1.4f));
        previewRow.addView(col3, new LinearLayout.LayoutParams(0, -2, 0.9f));
        preview.addView(previewRow);
        p.addView(preview);
        ui.gap(p, 12);

        // 2) Form Card
        LinearLayout form = ui.heroCard();

        // Inline Gender Segmented Control (no extra popup!)
        form.addView(ui.text("生理性别（用于 BIA 体成分算法）", 12, ui.t.inkMuted, true));
        ui.gap(form, 6);
        final LinearLayout sexWrap = ui.col();
        Runnable[] rebuildSex = new Runnable[1];
        rebuildSex[0] = () -> {
            sexWrap.removeAllViews();
            int cur = "female".equals(sex[0]) ? 1 : 0;
            sexWrap.addView(ui.segmentedControl(new String[]{"男", "女"}, cur, idx -> {
                sex[0] = idx == 0 ? "male" : "female";
                rebuildSex[0].run();
            }));
        };
        rebuildSex[0].run();
        form.addView(sexWrap);
        ui.gap(form, 14);

        final NumberPicker height = wheel(100, 230, wholeHeight, "身高整数，单位厘米");
        final NumberPicker decimal = wheel(0, 9, decimalHeight, "身高小数");
        final NumberPicker year = wheel(1900, today.getYear(), birth.getYear(), "出生年份");
        final NumberPicker birthMonth = wheel(1, 12, birth.getMonthValue(), "出生月份");
        final NumberPicker day = wheel(1, birth.lengthOfMonth(), birth.getDayOfMonth(), "出生日期");

        Runnable updateLivePreview = () -> {
            double h = height.getValue() + decimal.getValue() / 10.0;
            double m = h / 100.0;
            double minW = 18.5 * m * m, maxW = 23.9 * m * m;
            liveIdeal.setText(String.format(Locale.ROOT, "%.1f–%.1f kg", minW, maxW));
            try {
                LocalDate b = LocalDate.of(year.getValue(), birthMonth.getValue(), day.getValue());
                liveAge.setText(ProfileMath.age(b, LocalDate.now()) + " 岁");
            } catch (Exception ignored) {
                liveAge.setText("—");
            }
            if (latestBody != null && latestBody.weightKg != null) {
                double bmi = latestBody.weightKg / (m * m);
                liveBmi.setText(String.format(Locale.ROOT, "%.1f", bmi));
            } else {
                liveBmi.setText("待称重");
            }
        };

        form.addView(ui.text("身高（cm）", 12, ui.t.inkMuted, true));
        ui.gap(form, 4);
        LinearLayout heightWheels = ui.row();
        ui.flex(heightWheels, height);
        TextView dot = ui.display(".", 22, ui.t.inkMuted);
        dot.setGravity(Gravity.CENTER);
        heightWheels.addView(dot, ui.dp(18), -2);
        ui.flex(heightWheels, decimal);
        form.addView(heightWheels, new LinearLayout.LayoutParams(-1, ui.dp(122)));
        ui.gap(form, 12);

        form.addView(ui.text("出生日期（自动计算年龄）", 12, ui.t.inkMuted, true));
        ui.gap(form, 4);
        LinearLayout birthWheels = ui.row();
        ui.flex(birthWheels, year);
        ui.flex(birthWheels, birthMonth);
        ui.flex(birthWheels, day);
        form.addView(birthWheels, new LinearLayout.LayoutParams(-1, ui.dp(122)));

        Runnable updateDays = () -> {
            int max = YearMonth.of(year.getValue(), birthMonth.getValue()).lengthOfMonth();
            day.setMaxValue(max);
            day.setValue(Math.min(max, day.getValue()));
            updateLivePreview.run();
        };
        height.setOnValueChangedListener((picker, o, v) -> updateLivePreview.run());
        decimal.setOnValueChangedListener((picker, o, v) -> updateLivePreview.run());
        year.setOnValueChangedListener((picker, old, value) -> updateDays.run());
        birthMonth.setOnValueChangedListener((picker, old, value) -> updateDays.run());
        day.setOnValueChangedListener((picker, o, v) -> updateLivePreview.run());
        updateLivePreview.run();

        ui.gap(form, 14);
        final Button[] saving = new Button[1];
        Button save = ui.accentButton("保存并重新计算体脂估算", ui.t.teal, 0xffffffff, () -> {
            LocalDate value = LocalDate.of(year.getValue(), birthMonth.getValue(), day.getValue());
            saveProfile(height.getValue() + decimal.getValue() / 10.0, value, sex[0], saving[0]);
        });
        saving[0] = save;
        form.addView(save);
        p.addView(form);
        ui.gap(p, 10);
        p.addView(ui.text("体脂率、肌肉量、水分率等由体重、生物阻抗和个人资料估算，仅供趋势参考。",
                12, ui.t.inkSubtle, false));
    }

    private static String sexLabel(String sex) {
        return "生理性别：" + ("male".equals(sex) ? "男" : "female".equals(sex) ? "女" : "点击选择");
    }

    private NumberPicker wheel(int min, int max, int value, String description) {
        NumberPicker picker = new NumberPicker(activity);
        picker.setMinValue(min); picker.setMaxValue(max);
        picker.setValue(Math.max(min, Math.min(max, value)));
        picker.setWrapSelectorWheel(true);
        picker.setContentDescription(description);
        picker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        tint(picker);
        return picker;
    }

    private void tint(View view) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(ui.t.ink);
            ((TextView) view).setTextSize(17);
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) tint(g.getChildAt(i));
        }
    }

    private void saveProfile(double height, LocalDate birth, String sex, Button button) {
        try {
            double heightValue = BodyMetrics.height(String.valueOf(height));
            ProfileMath.age(birth, LocalDate.now());
            if (!"male".equals(sex) && !"female".equals(sex)) {
                throw new IllegalArgumentException("请选择用于身体成分估算的生理性别");
            }
            ui.enable(button, false);
            storage.execute(() -> {
                try {
                    store.profile(heightValue, birth, sex);
                    store.recomputeScaleEstimates();
                    activity.runOnUiThread(() -> {
                        ui.enable(button, true);
                        listener.message("个人资料已保存，相关估算已更新");
                        listener.changed();
                    });
                } catch (RuntimeException e) {
                    activity.runOnUiThread(() -> {
                        ui.enable(button, true);
                        listener.message("保存失败 · " + e.getMessage());
                    });
                }
            });
        } catch (IllegalArgumentException e) {
            listener.message(e.getMessage());
        }
    }

    private Double valueWithHeight(BodyMetrics item, String key) { return BodyTrend.value(item, key, store.height()); }

    private ZoneEval evaluate(String key, double v, String sex) {
        boolean female = "female".equals(sex);
        switch (key) {
            case "bmi": {
                float pos = clamp01((v - 15.0) / 18.0);
                if (v < 18.5) return new ZoneEval("偏瘦", ui.t.cyan, pos);
                if (v < 24.0) return new ZoneEval("标准", ui.t.green, pos);
                if (v < 28.0) return new ZoneEval("超重", ui.t.orange, pos);
                return new ZoneEval("偏胖", ui.t.red, pos);
            }
            case "body_fat": {
                double low = female ? 20 : 11, high = female ? 30 : 21;
                float pos = clamp01((v - (low - 6)) / ((high + 12) - (low - 6)));
                if (v < low) return new ZoneEval("偏低", ui.t.cyan, pos);
                if (v <= high) return new ZoneEval("标准", ui.t.green, pos);
                if (v <= high + 6) return new ZoneEval("偏高", ui.t.orange, pos);
                return new ZoneEval("过高", ui.t.red, pos);
            }
            case "visceral": {
                float pos = clamp01((v - 1.0) / 17.0);
                if (v <= 9) return new ZoneEval("优良", ui.t.green, pos);
                if (v <= 14) return new ZoneEval("偏高", ui.t.orange, pos);
                return new ZoneEval("警戒", ui.t.red, pos);
            }
            case "water": {
                double low = female ? 45 : 55, high = female ? 60 : 65;
                float pos = clamp01((v - 38.0) / 34.0);
                if (v < low) return new ZoneEval("偏低", ui.t.orange, pos);
                if (v <= high) return new ZoneEval("标准", ui.t.green, pos);
                return new ZoneEval("充足", ui.t.cyan, pos);
            }
            case "muscle": {
                float pos = clamp01((v - 25.0) / 45.0);
                return new ZoneEval(v >= (female ? 36 : 48) ? "优良" : "标准", ui.t.green, pos);
            }
            default: { // bmr
                float pos = clamp01((v - 1000.0) / 1400.0);
                return new ZoneEval("参考", ui.t.green, pos);
            }
        }
    }

    private static float clamp01(double v) { return (float) Math.max(0.05, Math.min(0.95, v)); }

    private static final class ZoneEval {
        final String label; final int color; final float position;
        ZoneEval(String label, int color, float position) {
            this.label = label; this.color = color; this.position = position;
        }
    }

    private static String label(String key) {
        if (key.equals("weight")) return "体重";
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) return LABELS[i];
        return key;
    }
    static String title(String key) { return label(key); }
    private static String unit(String key) {
        if (key.equals("weight")) return "kg";
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) return UNITS[i];
        return "";
    }
}
