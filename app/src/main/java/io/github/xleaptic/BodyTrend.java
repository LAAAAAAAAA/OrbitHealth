package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

final class BodyTrend {
    private BodyTrend() { }

    static Double value(BodyMetrics item, String key, double heightCm) {
        if (item == null) return null;
        switch (key) {
            case "weight": return item.weightKg;
            case "body_fat": return item.bodyFatPercent;
            case "bmi": return item.bmi(heightCm);
            case "muscle": return item.muscleKg;
            case "water": return item.waterPercent;
            case "visceral": return item.visceralFat;
            case "bmr": return item.bmrKcal;
            default: return null;
        }
    }

    /** One average bar for each day that contains at least one usable measurement. */
    static List<Sample> dailyAverages(List<BodyMetrics> records, YearMonth month, String key, double heightCm) {
        TreeMap<LocalDate, double[]> sums = new TreeMap<>();
        ZoneId zone = ZoneId.systemDefault();
        for (BodyMetrics item : records) {
            LocalDate day = Instant.ofEpochMilli(item.measuredAt).atZone(zone).toLocalDate();
            Double value = value(item, key, heightCm);
            if (value == null || !YearMonth.from(day).equals(month)) continue;
            double[] total = sums.computeIfAbsent(day, ignored -> new double[2]);
            total[0] += value; total[1]++;
        }
        List<Sample> result = new ArrayList<>();
        for (java.util.Map.Entry<LocalDate, double[]> entry : sums.entrySet()) {
            long at = entry.getKey().atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
            double[] total = entry.getValue();
            result.add(new Sample(key, at, at, total[0] / total[1]));
        }
        return result;
    }
}
