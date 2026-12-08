package io.github.xleaptic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Transparent activity estimates; distance and energy are not ring sensor measurements. */
final class ActivityMath {
    private ActivityMath() { }
    static double strideMeters(double heightCm) {
        if (heightCm < 100 || heightCm > 230) heightCm = 170;
        return heightCm * 0.415 / 100.0;
    }
    static double distanceKm(long steps, double heightCm) {
        return Math.max(0, steps) * strideMeters(heightCm) / 1000.0;
    }
    static int activeCalories(long steps, double heightCm, Double weightKg) {
        double weight = weightKg == null || weightKg < 20 || weightKg > 300 ? 70 : weightKg;
        // Walking-energy estimate: 0.53 kcal per kg per km. It excludes resting metabolism.
        return (int) Math.round(weight * distanceKm(steps, heightCm) * 0.53);
    }
    /**
     * Combines daily step energy with workout energy. Walk/run steps are removed from the daily
     * baseline before their MET estimate is added, so the same steps are not counted twice.
     */
    static int dailyActiveCalories(long steps, double heightCm, Double weightKg,
                                   List<WorkoutStore.Record> records, WorkoutStore.Active active,
                                   LocalDate day, long now, ZoneId zone) {
        long remainingSteps = Math.max(0, steps);
        int workoutCalories = 0;
        if (records != null) {
            for (WorkoutStore.Record record : records) {
                if (record == null || !Instant.ofEpochMilli(record.start).atZone(zone).toLocalDate().equals(day))
                    continue;
                if (WorkoutMath.usesStepOverlapCorrection(record.type))
                    remainingSteps -= Math.min(remainingSteps, Math.max(0, record.steps));
                workoutCalories += record.activeCalories(weightKg);
            }
        }
        if (active != null && Instant.ofEpochMilli(active.started).atZone(zone).toLocalDate().equals(day)) {
            if (WorkoutMath.usesStepOverlapCorrection(active.type))
                remainingSteps -= Math.min(remainingSteps, Math.max(0, active.steps));
            workoutCalories += active.activeCalories(weightKg, now);
        }
        return activeCalories(remainingSteps, heightCm, weightKg) + workoutCalories;
    }

    static long exerciseMillis(List<WorkoutStore.Record> records, WorkoutStore.Active active,
                               LocalDate day, long now, ZoneId zone) {
        long total = 0;
        for (WorkoutStore.Record record : records) {
            if (Instant.ofEpochMilli(record.start).atZone(zone).toLocalDate().equals(day))
                total += Math.max(0, record.duration);
        }
        if (active != null && Instant.ofEpochMilli(active.started).atZone(zone).toLocalDate().equals(day))
            total += Math.max(0, active.elapsed(now));
        return total;
    }
    static float progress(long value, int goal) { return Math.max(0f, Math.min(1f, value / (float) goal)); }
}
