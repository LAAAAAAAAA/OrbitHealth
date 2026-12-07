package io.github.xleaptic;

import android.widget.LinearLayout;
import io.github.xleaptic.protocol.Sample;
import java.util.List;

final class MetricDetail {
    private MetricDetail() { }
    static void show(Ui ui, LinearLayout p, DayLog day, int index) {
        show(ui, p, day, index, null);
    }
    static void show(Ui ui, LinearLayout p, DayLog day, int index, Sample latestTemperature) {
        List<Sample> values = index == 3 ? day.cumulativeSteps() : day.get(Dashboard.FIELDS[index]);
        boolean recent = index == 6 && values.isEmpty() && latestTemperature != null;
        if (recent) values = java.util.Collections.singletonList(latestTemperature);
        java.time.LocalDate chartDate = recent ? java.time.Instant.ofEpochMilli(latestTemperature.startMillis)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate() : day.date;
        LinearLayout hero = ui.card();
        hero.addView(ui.eyebrow((recent ? "LATEST RECORD / " : "TIME SERIES / ") + chartDate));
        ui.gap(hero, 9); hero.addView(ui.text(recent ? Dashboard.number(latestTemperature.value) + " °C" : summary(day, index), 32, Ui.INK, true));
        ui.gap(hero, 5); hero.addView(ui.text(Dashboard.LABELS[index] + (recent ? " · 当天暂无数据，显示最近一次"
                : index == 3 ? " · 当日累计" : " · 按时间排列"), 13, Ui.CYAN, false));
        ui.gap(hero, 12);
        TrendChartView chart = new TrendChartView(ui.ctx, values, chartDate, Dashboard.UNITS[index], true, index == 2);
        hero.addView(chart, -1, ui.dp(280));
        if (index == 2) {
            LinearLayout legend = ui.row(); ui.gap(hero, 8);
            legend.addView(ui.text("● 清醒  ", 11, Ui.ORANGE, true));
            legend.addView(ui.text("● REM  ", 11, Ui.CYAN, true));
            legend.addView(ui.text("● 浅睡  ", 11, Ui.BLUE, true));
            legend.addView(ui.text("● 深睡", 11, Ui.PURPLE, true)); hero.addView(legend);
        }
        p.addView(hero);

        LinearLayout stats = ui.row(); ui.gap(p, 10);
        if (index == 2) {
            stats.addView(stat(ui, "浅睡", duration(values, 2)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
            stats.addView(stat(ui, "深睡", duration(values, 3)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        } else if (index == 3) {
            stats.addView(stat(ui, "区间", String.valueOf(values.size())), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
            stats.addView(stat(ui, "起点", "0"), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
            stats.addView(stat(ui, "累计", day.steps() == null ? "—" : String.valueOf(day.steps())), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        } else {
            stats.addView(stat(ui, "样本", String.valueOf(values.size())), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
            Double min = null, max = null;
            for (Sample sample : values) {
                min = min == null ? sample.value : Math.min(min, sample.value);
                max = max == null ? sample.value : Math.max(max, sample.value);
            }
            stats.addView(stat(ui, "最低", min == null ? "—" : Dashboard.number(min)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
            stats.addView(stat(ui, "最高", max == null ? "—" : Dashboard.number(max)), new LinearLayout.LayoutParams(0, ui.dp(74), 1));
        }
        p.addView(stats); ui.gap(p, 12);
        p.addView(ui.text("触摸图表可定位到某个采样时间。", 12, Ui.MUTED, false));
        MeasurementPanel.attach(ui, p, index, day);
    }
    private static LinearLayout stat(Ui ui, String label, String value) {
        LinearLayout box = ui.col(); ui.pad(box, 10, 10);
        box.addView(ui.text(label, 11, Ui.MUTED, false)); ui.gap(box, 4);
        box.addView(ui.text(value, 17, Ui.INK, true)); return box;
    }
    private static String summary(DayLog day, int index) {
        if (index == 2 && day.sleepingSeconds() != null) {
            long minutes = day.sleepingSeconds() / 60; return minutes / 60 + " 小时 " + minutes % 60 + " 分";
        }
        if (index == 3 && day.steps() != null) return day.steps() + " 步";
        Double mean = day.mean(Dashboard.FIELDS[index]);
        return mean == null ? "暂无数据" : Dashboard.number(mean) + (Dashboard.UNITS[index].isEmpty() ? "" : " " + Dashboard.UNITS[index]);
    }
    private static String duration(List<Sample> values, int stage) {
        long seconds = 0; for (Sample value : values) if ((int) value.value == stage) seconds += (value.endMillis - value.startMillis) / 1000;
        return seconds == 0 ? "—" : seconds / 3600 + "h " + (seconds % 3600) / 60 + "m";
    }
}
