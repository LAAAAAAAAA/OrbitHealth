package io.github.xleaptic;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Human-readable preview of the exact fusion snapshot; never exposes protocol field names. */
final class AssistantPreview {
    static final class Row {
        final String label, value;
        final boolean missing;
        Row(String label, String value, boolean missing) {
            this.label = label; this.value = value; this.missing = missing;
        }
    }
    static final class Section {
        final String title, subtitle;
        final List<Row> rows = new ArrayList<>();
        Section(String title, String subtitle) { this.title = title; this.subtitle = subtitle; }
    }

    private AssistantPreview() { }

    static List<Section> from(JSONObject snapshot) {
        if (snapshot.optJSONArray("ring_days") != null) return range(snapshot);
        List<Section> result = new ArrayList<>();
        JSONObject ring = snapshot.optJSONObject("ring");
        if (ring == null) ring = new JSONObject();
        Section activity = new Section("戒指数据", ring.length() == 0 ? "当天没有戒指记录" : "已同步 " + ring.length() + " 项");
        if (ring.length() == 0) activity.rows.add(new Row("状态", "暂无记录", true));
        else addRingMetrics(activity, ring, false);
        result.add(activity);

        JSONObject body = snapshot.optJSONObject("body_composition");
        if (body == null) body = new JSONObject();
        Section composition = new Section("身体成分", bodySubtitle(body));
        if (body.length() == 0) composition.rows.add(new Row("状态", "暂无记录", true));
        else addBodyMetrics(composition, body);
        result.add(composition);
        return result;
    }

    private static List<Section> range(JSONObject snapshot) {
        List<Section> result = new ArrayList<>();
        JSONObject range = snapshot.optJSONObject("range");
        if (range == null) range = new JSONObject();
        JSONObject summary = snapshot.optJSONObject("summary");
        if (summary == null) summary = new JSONObject();
        JSONObject quality = snapshot.optJSONObject("data_quality");
        if (quality == null) quality = new JSONObject();
        String start = range.optString("start_date", ""), end = range.optString("end_date", "");
        int days = Math.max(0, range.optInt("days", 0));
        Section overview = new Section("周期概览", start + " 至 " + end + " · 近 " + days + " 天");
        int daysWithData = quality.optInt("days_with_data", summary.optInt("days_with_ring_data", 0));
        overview.rows.add(new Row("有戒指数据", daysWithData + " / " + days + " 天", daysWithData == 0));
        integer(overview, summary, "total_steps", "累计步数", "步");
        number(overview, summary, "heart_rate_avg_bpm", "平均心率", "bpm");
        number(overview, summary, "heart_rate_min_bpm", "最低心率", "bpm");
        number(overview, summary, "heart_rate_max_bpm", "最高心率", "bpm");
        number(overview, summary, "hrv_avg_ms", "平均 HRV", "ms");
        number(overview, summary, "spo2_avg_percent", "平均血氧", "%");
        number(overview, summary, "temperature_avg_c", "平均温度", "°C");
        number(overview, summary, "pressure_avg", "平均压力", "");
        duration(overview, summary, "sleep_avg_seconds_per_recorded_night", "平均睡眠");
        duration(overview, summary, "total_sleep_seconds", "累计睡眠");
        integer(overview, summary, "body_measurement_count", "体脂测量", "次");
        number(overview, summary, "latest_weight_kg", "最新体重", "kg");
        signedNumber(overview, summary, "weight_change_kg", "区间体重变化", "kg");
        JSONArray missingDays = quality.optJSONArray("missing_days");
        if (missingDays != null && missingDays.length() > 0) {
            List<String> dates = new ArrayList<>();
            for (int i = 0; i < missingDays.length(); i++) dates.add(shortDate(missingDays.optString(i)));
            overview.rows.add(new Row("缺失日期", String.join("、", dates), true));
        } else if (days > 0) overview.rows.add(new Row("缺失日期", "无", false));
        result.add(overview);

        JSONArray daily = snapshot.optJSONArray("ring_days");
        Section everyDay = new Section("每日戒指记录", "按真实日期列出；没有记录的日期不会补造数据");
        if (daily == null || daily.length() == 0) everyDay.rows.add(new Row("状态", "暂无记录", true));
        else for (int i = 0; i < daily.length(); i++) {
            JSONObject item = daily.optJSONObject(i);
            if (item == null) continue;
            String date = item.optString("date", "未知日期");
            JSONObject ring = item.optJSONObject("ring");
            boolean present = item.optBoolean("has_data", ring != null && ring.length() > 0);
            everyDay.rows.add(new Row(shortDate(date), present && ring != null ? ringSummary(ring) : "暂无记录", !present));
        }
        result.add(everyDay);

        JSONArray measurements = snapshot.optJSONArray("body_measurements");
        Section bodies = new Section("体脂测量记录", measurements == null || measurements.length() == 0
                ? "所选范围没有体脂秤记录" : "共 " + measurements.length() + " 次 · 保留每次真实测量时间");
        if (measurements == null || measurements.length() == 0) bodies.rows.add(new Row("状态", "暂无记录", true));
        else for (int i = 0; i < measurements.length(); i++) {
            JSONObject body = measurements.optJSONObject(i);
            if (body == null) continue;
            bodies.rows.add(new Row(measurementTime(body), bodySummary(body), false));
        }
        result.add(bodies);
        return result;
    }

    private static void addRingMetrics(Section section, JSONObject ring, boolean range) {
        number(section, ring, "heart_rate_avg_bpm", "平均心率", "bpm");
        number(section, ring, "heart_rate_min_bpm", "最低心率", "bpm");
        number(section, ring, "heart_rate_max_bpm", "最高心率", "bpm");
        number(section, ring, "hrv_avg_ms", "平均 HRV", "ms");
        number(section, ring, "spo2_avg_percent", "平均血氧", "%");
        number(section, ring, "temperature_avg_c", "平均温度", "°C");
        number(section, ring, "pressure_avg", "平均压力", "");
        integer(section, ring, "steps", "累计步数", "步");
        duration(section, ring, "sleep_seconds", "睡眠时长");
    }

    private static String ringSummary(JSONObject ring) {
        List<String> values = new ArrayList<>();
        addSummaryNumber(values, ring, "heart_rate_avg_bpm", "心率 ", " bpm");
        addSummaryNumber(values, ring, "hrv_avg_ms", "HRV ", " ms");
        addSummaryNumber(values, ring, "spo2_avg_percent", "血氧 ", "%");
        addSummaryNumber(values, ring, "temperature_avg_c", "温度 ", " °C");
        addSummaryNumber(values, ring, "pressure_avg", "压力 ", "");
        addSummaryInteger(values, ring, "steps", "步数 ", " 步");
        Object sleep = ring.opt("sleep_seconds");
        if (sleep instanceof Number) values.add("睡眠 " + durationText(((Number) sleep).longValue()));
        return values.isEmpty() ? "暂无记录" : String.join(" · ", values);
    }

    private static void addBodyMetrics(Section section, JSONObject body) {
        number(section, body, "weight_kg", "体重", "kg");
        number(section, body, "bmi", "BMI", "");
        number(section, body, "body_fat_percent", "体脂率", "%");
        number(section, body, "muscle_kg", "肌肉量", "kg");
        number(section, body, "water_percent", "水分率", "%");
        number(section, body, "visceral_fat_level", "内脏脂肪等级", "级");
        number(section, body, "bmr_kcal", "基础代谢", "kcal");
        number(section, body, "impedance_ohm", "阻抗", "Ω");
    }

    private static String bodySummary(JSONObject body) {
        List<String> values = new ArrayList<>();
        addSummaryNumber(values, body, "weight_kg", "体重 ", " kg");
        addSummaryNumber(values, body, "body_fat_percent", "体脂率 ", "%");
        addSummaryNumber(values, body, "bmi", "BMI ", "");
        addSummaryNumber(values, body, "muscle_kg", "肌肉 ", " kg");
        addSummaryNumber(values, body, "water_percent", "水分 ", "%");
        addSummaryNumber(values, body, "visceral_fat_level", "内脏脂肪 ", " 级");
        addSummaryNumber(values, body, "bmr_kcal", "基础代谢 ", " kcal");
        addSummaryNumber(values, body, "impedance_ohm", "阻抗 ", " Ω");
        return values.isEmpty() ? "已记录，暂无可展示指标" : String.join(" · ", values);
    }

    private static String bodySubtitle(JSONObject body) {
        if (body.length() == 0) return "当天没有体脂秤记录";
        List<String> parts = new ArrayList<>();
        String measured = body.optString("measured_at", "");
        if (!measured.isEmpty()) parts.add(measurementTime(body));
        String source = body.optString("source", "");
        if ("xiaomi_scale_2".equals(source)) parts.add("小米体脂秤 2");
        else if ("manual".equals(source)) parts.add("手动记录");
        return parts.isEmpty() ? "已记录身体成分" : String.join(" · ", parts);
    }

    private static String measurementTime(JSONObject body) {
        String measured = body.optString("measured_at", "");
        try {
            return Instant.parse(measured).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm"));
        } catch (Exception ignored) { return measured.isEmpty() ? "未知时间" : measured; }
    }

    private static String shortDate(String value) {
        try { return LocalDate.parse(value).format(DateTimeFormatter.ofPattern("M月d日")); }
        catch (Exception ignored) { return value; }
    }

    private static void number(Section section, JSONObject object, String key, String label, String unit) {
        Object value = object.opt(key);
        if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
            section.rows.add(new Row(label, "暂无记录", true)); return;
        }
        String formatted = format(((Number) value).doubleValue());
        section.rows.add(new Row(label, unit.isEmpty() ? formatted : formatted + " " + unit, false));
    }

    private static void signedNumber(Section section, JSONObject object, String key, String label, String unit) {
        Object value = object.opt(key);
        if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
            section.rows.add(new Row(label, "暂无记录", true)); return;
        }
        double number = ((Number) value).doubleValue();
        section.rows.add(new Row(label, (number > 0 ? "+" : "") + format(number) + " " + unit, false));
    }

    private static void integer(Section section, JSONObject object, String key, String label, String unit) {
        Object value = object.opt(key);
        if (!(value instanceof Number)) { section.rows.add(new Row(label, "暂无记录", true)); return; }
        section.rows.add(new Row(label, String.format(Locale.CHINA, "%,d", ((Number) value).longValue()) + " " + unit, false));
    }

    private static void duration(Section section, JSONObject object, String key, String label) {
        Object value = object.opt(key);
        if (!(value instanceof Number)) { section.rows.add(new Row(label, "暂无记录", true)); return; }
        section.rows.add(new Row(label, durationText(((Number) value).longValue()), false));
    }

    private static String durationText(long seconds) {
        long minutes = seconds / 60;
        return minutes / 60 + " 小时 " + minutes % 60 + " 分";
    }

    private static void addSummaryNumber(List<String> values, JSONObject object, String key, String label, String unit) {
        Object value = object.opt(key);
        if (value instanceof Number && Double.isFinite(((Number) value).doubleValue()))
            values.add(label + format(((Number) value).doubleValue()) + unit);
    }

    private static void addSummaryInteger(List<String> values, JSONObject object, String key, String label, String unit) {
        Object value = object.opt(key);
        if (value instanceof Number) values.add(label + String.format(Locale.CHINA, "%,d", ((Number) value).longValue()) + unit);
    }

    private static String format(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
