package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.util.List;

/** Pure workout calculations. MET and heart-rate zones are estimates, not medical targets. */
final class WorkoutMath {
    static final String[] ZONE_NAMES = {"热身区间", "燃脂区间", "心肺区间", "无氧区间", "极限区间"};
    static final int[] ZONE_LOW = {50, 60, 70, 85, 90};
    static final int[] ZONE_HIGH = {60, 70, 85, 90, 101};
    private WorkoutMath() { }

    static int maxHeartRate(int age) { return age >= 5 && age <= 100 ? 220 - age : 0; }

    static int zone(double heartRate, int age) {
        int max = maxHeartRate(age);
        if (max == 0 || heartRate <= 0) return -1;
        double percent = heartRate * 100 / max;
        for (int i = 0; i < ZONE_NAMES.length; i++)
            if (percent >= ZONE_LOW[i] && percent < ZONE_HIGH[i]) return i;
        return -1;
    }

    /** General-intensity reference values from the Compendium of Physical Activities. */
    static double met(String type) {
        if ("健走".equals(type)) return 3.5;
        if ("跑步".equals(type)) return 8.0;
        if ("骑行".equals(type)) return 6.8;
        if ("瑜伽".equals(type)) return 2.5;
        if ("力量训练".equals(type)) return 5.0;
        return 4.0;
    }

    static boolean usesStepOverlapCorrection(String type) { return "健走".equals(type) || "跑步".equals(type); }
    static boolean usableWeight(Double weightKg) {
        return weightKg != null && !Double.isNaN(weightKg) && !Double.isInfinite(weightKg)
                && weightKg >= 20 && weightKg <= 300;
    }
    static double weightOrDefault(Double weightKg) { return usableWeight(weightKg) ? weightKg : 70; }

    /** Gross energy, including the resting component: MET × 3.5 × kg / 200 × minutes. */
    static double totalCalories(String type, long durationMillis, Double weightKg) {
        return calories(type, durationMillis, weightKg, false);
    }

    /** Activity energy excludes 1 MET of resting metabolism, matching the activity-ring meaning. */
    static double activeCalories(String type, long durationMillis, Double weightKg) {
        return calories(type, durationMillis, weightKg, true);
    }

    private static double calories(String type, long durationMillis, Double weightKg, boolean active) {
        if (durationMillis <= 0) return 0;
        double intensity = Math.max(0, met(type) - (active ? 1 : 0));
        return intensity * 3.5 * weightOrDefault(weightKg) / 200.0 * (durationMillis / 60_000.0);
    }

    static Summary summarize(List<Sample> samples, long start, long end, int age) {
        Summary result = new Summary();
        List<Sample> clean = WorkoutHeartRate.clean(samples, start, end);
        double total = 0, totalWeight = 0;
        for (int i = 0; i < clean.size(); i++) {
            Sample sample = clean.get(i);
            long weight;
            if (i + 1 < clean.size()) weight = clean.get(i + 1).startMillis - sample.startMillis;
            else if (i > 0) weight = sample.startMillis - clean.get(i - 1).startMillis;
            else weight = 5000;
            // A long disconnection must not make one reading dominate the whole workout.
            weight = Math.max(1, Math.min(15_000, weight));
            result.count++;
            total += sample.value * weight;
            totalWeight += weight;
            result.latest = sample.value; result.latestAt = sample.startMillis;
            result.max = result.max == null ? sample.value : Math.max(result.max, sample.value);
            int zone = zone(sample.value, age);
            if (zone >= 0) {
                result.zones[zone]++;
                result.zoneSeconds[zone] += weight / 1000.0;
            }
            result.sampledSeconds += weight / 1000.0;
        }
        result.average = totalWeight == 0 ? null : total / totalWeight;
        if (result.count == 0) { result.max = null; result.latest = null; result.latestAt = 0; }
        return result;
    }

    static boolean isRecordable(long durationMillis) { return durationMillis >= 5 * 60_000L; }

    static String duration(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d",
                seconds / 3600, seconds % 3600 / 60, seconds % 60);
    }

    static final class Summary {
        int count;
        Double average, max, latest;
        long latestAt;
        double sampledSeconds;
        final int[] zones = new int[ZONE_NAMES.length];
        final double[] zoneSeconds = new double[ZONE_NAMES.length];
    }
}
