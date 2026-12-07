package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Builds a deliberately small, device-identifier-free health data exchange format. */
final class FusionReport {
    private FusionReport() { }

    static JSONObject snapshot(LocalDate date, DayLog day, BodyMetrics body, double heightCm) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema_version", "orbit.health/v1"); root.put("date", date.toString());
        JSONObject ring = new JSONObject();
        put(ring, "heart_rate_avg_bpm", day.mean(Sample.HEART_RATE));
        put(ring, "heart_rate_min_bpm", extreme(day.get(Sample.HEART_RATE), false));
        put(ring, "heart_rate_max_bpm", extreme(day.get(Sample.HEART_RATE), true));
        put(ring, "hrv_avg_ms", day.mean(Sample.HRV));
        put(ring, "spo2_avg_percent", day.mean(Sample.SPO2));
        put(ring, "temperature_avg_c", day.mean(Sample.TEMPERATURE));
        put(ring, "pressure_avg", day.mean(Sample.PRESSURE));
        if (day.steps() != null) ring.put("steps", day.steps());
        if (day.sleepingSeconds() != null) ring.put("sleep_seconds", day.sleepingSeconds());
        root.put("ring", ring);

        JSONObject composition = bodyMeasurement(body, heightCm);
        root.put("body_composition", composition);

        List<String> missing = new ArrayList<>();
        if (day.mean(Sample.HEART_RATE) == null) missing.add("heart_rate");
        if (day.sleepingSeconds() == null) missing.add("sleep");
        if (day.steps() == null) missing.add("steps");
        if (body == null) missing.add("body_composition");
        JSONObject quality = new JSONObject();
        quality.put("ring_metric_count", ring.length()); quality.put("body_metric_count", body == null ? 0 : Math.max(0, composition.length() - 2));
        quality.put("missing_groups", new JSONArray(missing));
        root.put("data_quality", quality);
        return root;
    }


    /** Inclusive recent-period snapshot. Every day and body measurement keeps its own real date. */
    static JSONObject rangeSnapshot(LocalDate start, LocalDate end, List<DayLog> days,
                                    List<BodyMetrics> bodyMeasurements, double heightCm) throws JSONException {
        if (end.isBefore(start)) throw new IllegalArgumentException("结束日期不能早于开始日期");
        JSONObject root = new JSONObject();
        root.put("schema_version", "orbit.health/v2");
        JSONObject range = new JSONObject().put("start_date", start.toString()).put("end_date", end.toString())
                .put("days", (int) (end.toEpochDay() - start.toEpochDay() + 1));
        root.put("range", range);
        JSONArray daily = new JSONArray(), missingDays = new JSONArray();
        int daysWithData = 0, sleepNights = 0;
        long totalSteps = 0, totalSleep = 0;
        boolean anySteps = false;
        for (DayLog day : days) {
            JSONObject ring = snapshot(day.date, day, null, heightCm).getJSONObject("ring");
            boolean present = ring.length() > 0;
            if (present) daysWithData++; else missingDays.put(day.date.toString());
            daily.put(new JSONObject().put("date", day.date.toString()).put("has_data", present).put("ring", ring));
            Long steps = day.steps(); if (steps != null) { totalSteps += steps; anySteps = true; }
            Long sleep = day.sleepingSeconds();
            if (sleep != null) { totalSleep += sleep; sleepNights++; }
        }
        root.put("ring_days", daily);

        JSONArray compositions = new JSONArray();
        Double firstWeight = null, lastWeight = null;
        for (BodyMetrics body : bodyMeasurements) {
            JSONObject item = bodyMeasurement(body, heightCm);
            item.put("date", Instant.ofEpochMilli(body.measuredAt).atZone(ZoneId.systemDefault()).toLocalDate().toString());
            compositions.put(item);
            if (body.weightKg != null) { if (firstWeight == null) firstWeight = body.weightKg; lastWeight = body.weightKg; }
        }
        root.put("body_measurements", compositions);

        JSONObject summary = new JSONObject().put("days_with_ring_data", daysWithData)
                .put("body_measurement_count", compositions.length()).put("sleep_nights", sleepNights);
        put(summary, "heart_rate_avg_bpm", rangeMean(days, Sample.HEART_RATE));
        put(summary, "heart_rate_min_bpm", rangeExtreme(days, Sample.HEART_RATE, false));
        put(summary, "heart_rate_max_bpm", rangeExtreme(days, Sample.HEART_RATE, true));
        put(summary, "hrv_avg_ms", rangeMean(days, Sample.HRV));
        put(summary, "spo2_avg_percent", rangeMean(days, Sample.SPO2));
        put(summary, "temperature_avg_c", rangeMean(days, Sample.TEMPERATURE));
        put(summary, "pressure_avg", rangeMean(days, Sample.PRESSURE));
        if (anySteps) summary.put("total_steps", totalSteps);
        if (sleepNights > 0) {
            summary.put("total_sleep_seconds", totalSleep);
            summary.put("sleep_avg_seconds_per_recorded_night", Math.round((double) totalSleep / sleepNights));
        }
        if (firstWeight != null) {
            put(summary, "latest_weight_kg", lastWeight);
            put(summary, "weight_change_kg", lastWeight - firstWeight);
        }
        root.put("summary", summary);
        root.put("data_quality", new JSONObject().put("days_with_data", daysWithData)
                .put("days_without_data", missingDays.length()).put("missing_days", missingDays)
                .put("body_measurement_count", compositions.length()));
        return root;
    }

    private static JSONObject bodyMeasurement(BodyMetrics body, double heightCm) throws JSONException {
        JSONObject composition = new JSONObject();
        if (body == null) return composition;
        put(composition, "weight_kg", body.weightKg); put(composition, "body_fat_percent", body.bodyFatPercent);
        put(composition, "muscle_kg", body.muscleKg); put(composition, "water_percent", body.waterPercent);
        put(composition, "visceral_fat_level", body.visceralFat); put(composition, "bmr_kcal", body.bmrKcal);
        put(composition, "impedance_ohm", body.impedanceOhm); put(composition, "bmi", body.bmi(heightCm));
        composition.put("measured_at", Instant.ofEpochMilli(body.measuredAt).toString());
        composition.put("source", body.source);
        return composition;
    }

    private static Double rangeMean(List<DayLog> days, String metric) {
        double total = 0; int count = 0;
        for (DayLog day : days) for (Sample sample : day.get(metric)) { total += sample.value; count++; }
        return count == 0 ? null : total / count;
    }

    private static Double rangeExtreme(List<DayLog> days, String metric, boolean max) {
        Double result = null;
        for (DayLog day : days) {
            Double value = extreme(day.get(metric), max);
            if (value != null) result = result == null ? value : max ? Math.max(result, value) : Math.min(result, value);
        }
        return result;
    }

    static String localBrief(LocalDate date, DayLog day, BodyMetrics body, double heightCm) {
        StringBuilder text = new StringBuilder();
        int available = 0;
        Double heart = day.mean(Sample.HEART_RATE), hrv = day.mean(Sample.HRV), spo2 = day.mean(Sample.SPO2);
        Long steps = day.steps(), sleep = day.sleepingSeconds();
        if (heart != null) { available++; text.append("• 平均心率 ").append(Dashboard.number(heart)).append(" bpm\n"); }
        if (hrv != null) { available++; text.append("• 平均 HRV ").append(Dashboard.number(hrv)).append(" ms\n"); }
        if (spo2 != null) { available++; text.append("• 平均血氧 ").append(Dashboard.number(spo2)).append("%\n"); }
        if (steps != null) { available++; text.append("• 活动量 ").append(steps).append(" 步\n"); }
        if (sleep != null) {
            available++; long minutes = sleep / 60;
            text.append("• 睡眠 ").append(minutes / 60).append(" 小时 ").append(minutes % 60).append(" 分\n");
        }
        if (body != null) {
            available++;
            text.append("• 体重 ").append(Dashboard.number(body.weightKg)).append(" kg");
            if (body.bodyFatPercent != null) text.append("，体脂率 ").append(Dashboard.number(body.bodyFatPercent)).append("%");
            Double bmi = body.bmi(heightCm);
            if (bmi != null) text.append("，BMI ").append(String.format(Locale.CHINA, "%.1f", bmi));
            text.append("\n");
        }
        if (available == 0) return "这一天还没有可融合的数据。请先在「设备」同步戒指，或在「体脂」添加一次测量。";

        text.append("\n参考提示\n");
        List<String> tips = new ArrayList<>();
        if (sleep != null && sleep < 6 * 3600) tips.add("本次睡眠记录不足 6 小时，可结合近期趋势和白天状态观察。");
        if (steps != null && steps < 5000) tips.add("今天步数较少；如果身体允许，可安排分段轻量活动。");
        if (spo2 != null && spo2 < 94) tips.add("平均血氧偏低。请确认佩戴与测量质量；若持续异常或伴随不适，应咨询专业医务人员。");
        if (body != null && body.bmi(heightCm) != null) {
            double bmi = body.bmi(heightCm);
            if (bmi < 18.5 || bmi >= 24) tips.add("BMI 仅适合趋势观察，不能单独代表健康；建议结合体脂率、肌肉量与个人情况判断。");
        }
        if (tips.isEmpty()) tips.add("当前没有触发本地规则提示。持续记录比单次数值更有参考价值。");
        for (String tip : tips) text.append("• ").append(tip).append("\n");
        text.append("\n以上为数据整理，不构成医疗诊断。");
        return text.toString();
    }

    private static Double extreme(List<Sample> samples, boolean max) {
        if (samples.isEmpty()) return null;
        double result = max ? -Double.MAX_VALUE : Double.MAX_VALUE;
        for (Sample sample : samples) result = max ? Math.max(result, sample.value) : Math.min(result, sample.value);
        return result;
    }
    private static void put(JSONObject object, String key, Double value) throws JSONException {
        if (value != null && Double.isFinite(value)) object.put(key, Math.round(value * 100.0) / 100.0);
    }
}
