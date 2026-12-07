package io.github.xleaptic;

import java.util.Locale;

final class BodyMetrics {
    final long measuredAt;
    final Double weightKg, bodyFatPercent, muscleKg, waterPercent, visceralFat, bmrKcal, impedanceOhm;
    final String source;

    BodyMetrics(long measuredAt, Double weightKg, Double bodyFatPercent, Double muscleKg,
                Double waterPercent, Double visceralFat, Double bmrKcal, String source) {
        this(measuredAt, weightKg, bodyFatPercent, muscleKg, waterPercent, visceralFat, bmrKcal, null, source);
    }

    BodyMetrics(long measuredAt, Double weightKg, Double bodyFatPercent, Double muscleKg,
                Double waterPercent, Double visceralFat, Double bmrKcal, Double impedanceOhm, String source) {
        this.measuredAt = measuredAt;
        this.weightKg = weightKg; this.bodyFatPercent = bodyFatPercent; this.muscleKg = muscleKg;
        this.waterPercent = waterPercent; this.visceralFat = visceralFat; this.bmrKcal = bmrKcal;
        this.impedanceOhm = impedanceOhm;
        this.source = source == null || source.trim().isEmpty() ? "manual" : source.trim();
        validate(weightKg, "体重", 20, 300, true);
        validate(bodyFatPercent, "体脂率", 2, 75, false);
        validate(muscleKg, "肌肉量", 5, 150, false);
        validate(waterPercent, "水分率", 20, 90, false);
        validate(visceralFat, "内脏脂肪等级", 1, 59, false);
        validate(bmrKcal, "基础代谢", 500, 5000, false);
        validate(impedanceOhm, "阻抗", 1, 3000, false);
    }

    Double bmi(double heightCm) {
        if (weightKg == null || heightCm < 100 || heightCm > 230) return null;
        double meters = heightCm / 100.0;
        return weightKg / (meters * meters);
    }

    static double height(String raw) {
        double value = parseRequired(raw, "身高");
        if (value < 100 || value > 230) throw new IllegalArgumentException("身高应在 100–230 cm 之间");
        return value;
    }
    static Double optional(String raw, String label) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return null;
        try { return Double.parseDouble(value); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(label + "请输入数字"); }
    }
    static double parseRequired(String raw, String label) {
        Double value = optional(raw, label);
        if (value == null) throw new IllegalArgumentException("请填写" + label);
        return value;
    }
    private static void validate(Double value, String label, double min, double max, boolean required) {
        if (value == null) {
            if (required) throw new IllegalArgumentException("请填写" + label);
            return;
        }
        if (!Double.isFinite(value) || value < min || value > max)
            throw new IllegalArgumentException(String.format(Locale.CHINA, "%s应在 %s–%s 之间", label,
                    Dashboard.number(min), Dashboard.number(max)));
    }
}
