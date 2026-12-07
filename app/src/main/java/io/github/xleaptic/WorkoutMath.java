package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.util.List;

/** Pure workout calculations. Heart-rate zones are estimates, not medical targets. */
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

    static Summary summarize(List<Sample> samples, long start, long end, int age) {
        Summary result = new Summary();
        if (samples == null) return result;
        double total = 0;
        for (Sample sample : samples) {
            if (!Sample.HEART_RATE.equals(sample.metric) || sample.startMillis < start
                    || sample.startMillis > end || sample.value <= 0) continue;
            result.count++;
            total += sample.value;
            if (sample.startMillis >= result.latestAt) {
                result.latest = sample.value; result.latestAt = sample.startMillis;
            }
            result.max = result.max == null ? sample.value : Math.max(result.max, sample.value);
            int zone = zone(sample.value, age);
            if (zone >= 0) result.zones[zone]++;
        }
        result.average = result.count == 0 ? null : total / result.count;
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
        final int[] zones = new int[ZONE_NAMES.length];
    }
}
