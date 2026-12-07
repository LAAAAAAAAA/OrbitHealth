package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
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

final class BodyPanel {
    interface Listener { void changed(); void message(String text); void assistant(); void editProfile(); }
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("MM月dd日 HH:mm");
    private static final String[] KEYS = {"body_fat", "bmi", "muscle", "water", "visceral", "bmr"};
    private static final String[] LABELS = {"体脂率", "BMI", "肌肉量", "水分率", "内脏脂肪", "基础代谢"};
    private static final String[] UNITS = {"%", "", "kg", "%", "级", "kcal"};
    private static final FitnessIconView.Kind[] ICONS = {FitnessIconView.Kind.BODY_FAT, FitnessIconView.Kind.BMI,
            FitnessIconView.Kind.MUSCLE, FitnessIconView.Kind.WATER, FitnessIconView.Kind.VISCERAL,
            FitnessIconView.Kind.BMR};
    private static final int[] COLORS = {Ui.PINK, Ui.CYAN, Ui.ORANGE, Ui.BLUE, Ui.PURPLE, Ui.GREEN};
    private final Activity activity;
    private final Ui ui;
    private final BodyStore store;
    private final ExecutorService storage;
    private final Listener listener;
    private boolean weekly, monthly, profileReminderShown;
    private YearMonth month = YearMonth.now();

    BodyPanel(Activity activity, Ui ui, BodyStore store, ExecutorService storage, Listener listener) {
        this.activity = activity; this.ui = ui; this.store = store; this.storage = storage; this.listener = listener;
    }

    void show(LinearLayout p, BodyMetrics current) {
        if (!store.profileComplete() && !profileReminderShown) {
            profileReminderShown = true;
            new AlertDialog.Builder(activity).setTitle("完善基本信息")
                    .setMessage("请填写身高、出生日期和生理性别。年龄会自动计算，BMI 与身体成分估算才会使用你的个人资料。")
                    .setNegativeButton("稍后", null).setPositiveButton("现在填写", (dialog, which) -> listener.editProfile()).show();
        }
        p.setClipChildren(false); p.setClipToPadding(false);
        LinearLayout hero = ui.floatingCard();
        hero.addView(ui.eyebrow("BODY COMPOSITION")); ui.gap(hero, 8);
        LinearLayout title = ui.row();
        title.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.BODY, Ui.CYAN), ui.dp(32), ui.dp(32));
        ui.gap(title, 9); title.addView(ui.text("体重", 16, Ui.MUTED, true));
        ui.flex(title, new View(ui.ctx)); title.addView(ui.text("›", 24, Ui.CYAN, false)); hero.addView(title);
        ui.gap(hero, 8); hero.addView(ui.text(current == null ? "暂无数据" : Dashboard.number(current.weightKg) + " kg", 34, Ui.INK, true));
        ui.gap(hero, 6);
        hero.addView(ui.text(current == null ? "—" : Instant.ofEpochMilli(current.measuredAt).atZone(ZoneId.systemDefault()).format(STAMP),
                13, Ui.CYAN, false));
        ui.floatingClick(hero, () -> GlassDetailDialog.show(ui, hero, "体重",
                content -> showDetail(content, "weight")));
        p.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        ui.section(p, "身体指标");
        for (int i = 0; i < KEYS.length; i += 2) {
            LinearLayout pair = ui.row(); pair.setClipChildren(false); pair.setClipToPadding(false); p.addView(pair);
            ui.flex(pair, tile(current, i)); ui.gap(pair, 18); ui.flex(pair, tile(current, i + 1)); ui.gap(p, 18);
        }
        ui.gap(p, 4); assistantEntry(p);
    }

    private void assistantEntry(LinearLayout p) {
        LinearLayout assistant = ui.accentCard();
        LinearLayout entry = ui.row();
        entry.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.ASSISTANT, Ui.PINK), ui.dp(44), ui.dp(44));
        ui.gap(entry, 12);
        LinearLayout labels = ui.col();
        labels.addView(ui.eyebrow("AI HEALTH")); ui.gap(labels, 5);
        labels.addView(ui.display("健康助手", 23, Ui.INK)); ui.gap(labels, 4);
        labels.addView(ui.text("融合戒指与体脂数据，生成健康报告", 13, Ui.MUTED, false));
        ui.flex(entry, labels); entry.addView(ui.text("›", 30, Ui.CYAN, false));
        assistant.addView(entry); ui.floatingClick(assistant, listener::assistant);
        p.addView(assistant, new LinearLayout.LayoutParams(-1, -2));
    }

    private View tile(BodyMetrics current, int index) {
        LinearLayout card = ui.floatingCard(); ui.pad(card, 16, 16); card.setMinimumHeight(ui.dp(112));
        LinearLayout label = ui.row();
        label.addView(new FitnessIconView(ui.ctx, ICONS[index], COLORS[index]), ui.dp(30), ui.dp(30));
        ui.gap(label, 8); label.addView(ui.text(LABELS[index], 14, Ui.MUTED, true));
        ui.flex(label, new View(ui.ctx)); label.addView(ui.text("›", 22, Ui.MUTED, false)); card.addView(label);
        ui.gap(card, 13); Double value = valueWithHeight(current, KEYS[index]);
        card.addView(ui.text(value == null ? "—" : Dashboard.number(value), 24, Ui.INK, true));
        if (!UNITS[index].isEmpty()) card.addView(ui.text(UNITS[index], 11, Ui.MUTED, false));
        final String key = KEYS[index];
        ui.floatingClick(card, () -> GlassDetailDialog.show(ui, card, LABELS[index],
                content -> showDetail(content, key))); return card;
    }

    void showDetail(LinearLayout p, String key) {
        LinearLayout modes = ui.row();
        Button daily = ui.button("日", !weekly && !monthly, () -> { weekly = false; monthly = false; p.removeAllViews(); showDetail(p, key); });
        Button byWeek = ui.button("周", weekly, () -> { weekly = true; monthly = false; p.removeAllViews(); showDetail(p, key); });
        Button byMonth = ui.button("月", monthly, () -> { weekly = false; monthly = true; p.removeAllViews(); showDetail(p, key); });
        ui.flex(modes, daily); ui.gap(modes, 9); ui.flex(modes, byWeek); ui.gap(modes, 9); ui.flex(modes, byMonth);
        p.addView(modes); ui.gap(p, 12);
        List<Sample> points = new ArrayList<>();
        if (monthly) {
            LinearLayout navigation = ui.row();
            Button previous = ui.button("‹", false, () -> { month = month.minusMonths(1); p.removeAllViews(); showDetail(p, key); });
            Button next = ui.button("›", false, () -> { month = month.plusMonths(1); p.removeAllViews(); showDetail(p, key); });
            previous.setContentDescription("上个月"); next.setContentDescription("下个月");
            navigation.addView(previous, ui.dp(48), ui.dp(44));
            TextView title = ui.text(month.getYear() + "年" + month.getMonthValue() + "月", 18, Ui.INK, true);
            title.setGravity(android.view.Gravity.CENTER); ui.flex(navigation, title);
            navigation.addView(next, ui.dp(48), ui.dp(44)); ui.enable(next, month.isBefore(YearMonth.now()));
            p.addView(navigation); ui.gap(p, 12);
            ZoneId zone = ZoneId.systemDefault();
            long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            points = BodyTrend.dailyAverages(store.between(start, end), month, key, store.height());
        } else {
            List<BodyMetrics> records;
            if (weekly) {
                ZoneId zone = ZoneId.systemDefault(); LocalDate end = LocalDate.now();
                long start = end.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
                long limit = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
                records = store.between(start, limit);
            } else { records = store.recent(200); Collections.reverse(records); }
            for (BodyMetrics item : records) {
                Double value = valueWithHeight(item, key);
                if (value != null) points.add(new Sample(key, item.measuredAt, item.measuredAt, value));
            }
        }
        String label = label(key), unit = unit(key);
        LinearLayout hero = ui.card(); hero.addView(ui.eyebrow("MEASUREMENT HISTORY")); ui.gap(hero, 9);
        Double latest = points.isEmpty() ? null : points.get(points.size() - 1).value;
        hero.addView(ui.text(latest == null ? "暂无数据" : Dashboard.number(latest) + (unit.isEmpty() ? "" : " " + unit), 32, Ui.INK, true));
        ui.gap(hero, 5); hero.addView(ui.text(label + (monthly ? " · 当月每日平均值" : weekly ? " · 近 7 日测量时间点" : " · 按测量时间点排列"),
                13, Ui.CYAN, false)); ui.gap(hero, 12);
        hero.addView(monthly ? new BodyBarChartView(ui.ctx, points, month, unit)
                : new TrendChartView(ui.ctx, points, LocalDate.now(), unit, false, false), -1, ui.dp(280)); p.addView(hero);
        LinearLayout stats = ui.row(); ui.gap(p, 10);
        Double min = null, max = null;
        for (Sample point : points) { min = min == null ? point.value : Math.min(min, point.value); max = max == null ? point.value : Math.max(max, point.value); }
        stats.addView(stat(monthly ? "有数据天数" : "记录", String.valueOf(points.size())), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        stats.addView(stat("最低", min == null ? "—" : Dashboard.number(min)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        stats.addView(stat("最高", max == null ? "—" : Dashboard.number(max)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        p.addView(stats); ui.gap(p, 12); p.addView(ui.text(monthly ? "触摸柱状图可查看某天的平均值。"
                : "触摸折线图可查看某次测量的时间和数值。", 12, Ui.MUTED, false));
    }

    private LinearLayout stat(String label, String value) {
        LinearLayout box = ui.col(); ui.pad(box, 10, 10); box.addView(ui.text(label, 11, Ui.MUTED, false));
        ui.gap(box, 4); box.addView(ui.text(value, 17, Ui.INK, true)); return box;
    }

    void showEditor(LinearLayout p) {
        LinearLayout form = ui.card();
        form.addView(ui.text("个人资料", 21, Ui.INK, true)); ui.gap(form, 6);
        form.addView(ui.text("用于 BMI 和身体成分估算，不是手动称重记录。", 13, Ui.MUTED, false));
        ui.gap(form, 14);
        int wholeHeight = (int) store.height();
        int decimalHeight = Math.min(9, Math.max(0, (int) Math.round((store.height() - wholeHeight) * 10)));
        NumberPicker height = wheel(100, 230, wholeHeight, "身高整数，单位厘米");
        NumberPicker decimal = wheel(0, 9, decimalHeight, "身高小数");
        LocalDate today = LocalDate.now(), birth = store.birthDate();
        if (birth == null) birth = today.minusYears(store.age() > 0 ? store.age() : 30);
        NumberPicker year = wheel(1900, today.getYear(), birth.getYear(), "出生年份");
        NumberPicker birthMonth = wheel(1, 12, birth.getMonthValue(), "出生月份");
        NumberPicker day = wheel(1, birth.lengthOfMonth(), birth.getDayOfMonth(), "出生日期");
        final String[] sex = {store.sex()};
        final Button[] sexButton = new Button[1];
        sexButton[0] = ui.button(sexLabel(sex[0]), false, () ->
                new AlertDialog.Builder(activity).setTitle("生理性别（用于 BIA 估算）")
                        .setItems(new String[]{"男", "女"}, (dialog, which) -> {
                            sex[0] = which == 0 ? "male" : "female";
                            sexButton[0].setText(sexLabel(sex[0]));
                        }).show());
        form.addView(ui.text("身高（cm）", 13, Ui.MUTED, true)); ui.gap(form, 5);
        LinearLayout heightWheels = ui.row(); ui.flex(heightWheels, height); ui.flex(heightWheels, decimal);
        form.addView(heightWheels, new LinearLayout.LayoutParams(-1, ui.dp(132))); ui.gap(form, 11);
        form.addView(ui.text("出生日期（年龄自动计算）", 13, Ui.MUTED, true)); ui.gap(form, 5);
        LinearLayout birthWheels = ui.row(); ui.flex(birthWheels, year); ui.flex(birthWheels, birthMonth); ui.flex(birthWheels, day);
        form.addView(birthWheels, new LinearLayout.LayoutParams(-1, ui.dp(132)));
        Runnable updateDays = () -> {
            int max = YearMonth.of(year.getValue(), birthMonth.getValue()).lengthOfMonth();
            day.setMaxValue(max); day.setValue(Math.min(max, day.getValue()));
        };
        year.setOnValueChangedListener((picker, old, value) -> updateDays.run());
        birthMonth.setOnValueChangedListener((picker, old, value) -> updateDays.run());
        ui.gap(form, 11);
        form.addView(sexButton[0]); ui.gap(form, 12);
        Button[] saving = new Button[1];
        Button save = ui.button("保存个人资料", true, () -> {
            LocalDate value = LocalDate.of(year.getValue(), birthMonth.getValue(), day.getValue());
            saveProfile(height.getValue() + decimal.getValue() / 10.0, value, sex[0], saving[0]);
        });
        saving[0] = save; form.addView(save); p.addView(form);
        ui.gap(p, 10);
        p.addView(ui.text("体脂率、肌肉量、水分率等由体重、阻抗和个人资料估算，可能与小米运动健康采用的算法不同，仅供趋势参考。",
                12, Ui.MUTED, false));
    }

    private static String sexLabel(String sex) {
        return "生理性别：" + ("male".equals(sex) ? "男" : "female".equals(sex) ? "女" : "请选择");
    }

    private NumberPicker wheel(int min, int max, int value, String description) {
        NumberPicker picker = new NumberPicker(activity); picker.setMinValue(min); picker.setMaxValue(max);
        picker.setValue(Math.max(min, Math.min(max, value))); picker.setWrapSelectorWheel(true);
        picker.setContentDescription(description); picker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        tint(picker); return picker;
    }
    private void tint(View view) {
        if (view instanceof TextView) { ((TextView) view).setTextColor(Ui.INK); ((TextView) view).setTextSize(18); }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) tint(group.getChildAt(i));
        }
    }

    private void saveProfile(double height, LocalDate birth, String sex, Button button) {
        try {
            double heightValue = BodyMetrics.height(String.valueOf(height));
            ProfileMath.age(birth, LocalDate.now());
            if (!"male".equals(sex) && !"female".equals(sex))
                throw new IllegalArgumentException("请选择用于身体成分估算的生理性别");
            ui.enable(button, false); storage.execute(() -> {
                try {
                    store.profile(heightValue, birth, sex);
                    store.recomputeScaleEstimates();
                    activity.runOnUiThread(() -> {
                        ui.enable(button, true); listener.message("个人资料已保存，相关估算已更新"); listener.changed();
                    });
                } catch (RuntimeException e) {
                    activity.runOnUiThread(() -> {
                        ui.enable(button, true); listener.message("保存失败 · " + e.getMessage());
                    });
                }
            });
        } catch (IllegalArgumentException e) { listener.message(e.getMessage()); }
    }

    private Double valueWithHeight(BodyMetrics item, String key) { return BodyTrend.value(item, key, store.height()); }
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
