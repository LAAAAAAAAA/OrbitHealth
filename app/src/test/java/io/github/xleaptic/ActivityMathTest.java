package io.github.xleaptic;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class ActivityMathTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 5);

    @Test public void strideDistanceAndCaloriesAreTransparentEstimates() {
        assertEquals(.7055, ActivityMath.strideMeters(170), .00001);
        assertEquals(.7055, ActivityMath.strideMeters(0), .00001);
        assertEquals(7.055, ActivityMath.distanceKm(10_000, 170), .00001);
        assertEquals(0, ActivityMath.distanceKm(-10, 170), .00001);
        assertEquals(262, ActivityMath.activeCalories(10_000, 170, 70.0));
        assertEquals(262, ActivityMath.activeCalories(10_000, 170, null));
        assertEquals(224, ActivityMath.activeCalories(10_000, 170, 60.0));
    }

    @Test public void progressClampsAndClosesExactlyAtGoal() {
        assertEquals(0, ActivityMath.progress(-1, 8000), 0);
        assertEquals(.5, ActivityMath.progress(4000, 8000), .0001);
        assertEquals(1, ActivityMath.progress(8000, 8000), 0);
        assertEquals(1, ActivityMath.progress(9000, 8000), 0);
    }

    @Test public void goalsRejectValuesOutsideSupportedRanges() {
        new ActivityGoals.Values(500, 50, 5);
        new ActivityGoals.Values(100_000, 2000, 300);
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(499, 300, 30));
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(100_001, 300, 30));
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(8000, 49, 30));
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(8000, 2001, 30));
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(8000, 300, 4));
        assertThrows(IllegalArgumentException.class, () -> new ActivityGoals.Values(8000, 300, 301));
    }

    @Test public void exerciseIncludesOnlySelectedDaysRecordsAndActiveSession() {
        long start = DAY.atTime(8, 0).atZone(ZONE).toInstant().toEpochMilli();
        WorkoutStore.Record morning = new WorkoutStore.Record("健走", start, start + 600_000, 600_000, 900);
        WorkoutStore.Record otherDay = new WorkoutStore.Record("跑步", start - 86_400_000,
                start - 86_400_000 + 900_000, 900_000, 1500);
        WorkoutStore.Active active = new WorkoutStore.Active("瑜伽", start + 3_600_000,
                start + 7_200_000, 300_000, 0, true);
        long now = start + 7_500_000;
        assertEquals(1_200_000, ActivityMath.exerciseMillis(Arrays.asList(morning, otherDay), active,
                DAY, now, ZONE));
        assertEquals(900_000, ActivityMath.exerciseMillis(Arrays.asList(morning, otherDay), null,
                DAY.minusDays(1), now, ZONE));
    }

    @Test public void pausedAndNegativeDurationsDoNotAddTime() {
        long start = DAY.atStartOfDay(ZONE).toInstant().toEpochMilli();
        WorkoutStore.Active paused = new WorkoutStore.Active("健走", start, 0, 300_000, 0, false);
        WorkoutStore.Record negative = new WorkoutStore.Record("健走", start, start, -100, 0);
        assertEquals(300_000, ActivityMath.exerciseMillis(Collections.singletonList(negative), paused,
                DAY, start + 900_000, ZONE));
        assertEquals(0, ActivityMath.exerciseMillis(Collections.emptyList(), null, DAY, start, ZONE));
    }

    @Test public void workoutEnergyUsesMetAndExcludesRestingEnergyForActivity() {
        assertEquals(3.5, WorkoutMath.met("健走"), 0);
        assertEquals(8.0, WorkoutMath.met("跑步"), 0);
        assertEquals(6.8, WorkoutMath.met("骑行"), 0);
        assertEquals(2.5, WorkoutMath.met("瑜伽"), 0);
        assertEquals(5.0, WorkoutMath.met("力量训练"), 0);
        assertEquals(4.0, WorkoutMath.met("自由运动"), 0);
        assertEquals(43, Math.round(WorkoutMath.totalCalories("健走", 600_000, 70.0)));
        assertEquals(31, Math.round(WorkoutMath.activeCalories("健走", 600_000, 70.0)));
        assertEquals(0, WorkoutMath.activeCalories("跑步", -1, 70.0), 0);
    }

    @Test public void dailyCaloriesIncludeWorkoutWithoutDoubleCountingWalkSteps() {
        long start = DAY.atTime(8, 0).atZone(ZONE).toInstant().toEpochMilli();
        WorkoutStore.Record walk = new WorkoutStore.Record("健走", start, start + 600_000,
                600_000, 900, 70.0);
        assertEquals(31, walk.activeCalories(120.0)); // Saved weight snapshot wins.
        assertEquals(43, walk.totalCalories(120.0));
        assertEquals(269, ActivityMath.dailyActiveCalories(10_000, 170, 70.0,
                Collections.singletonList(walk), null, DAY, start + 600_000, ZONE));
    }

    @Test public void nonStepWorkoutAndActiveWorkoutAddToDailyCalories() {
        long start = DAY.atTime(8, 0).atZone(ZONE).toInstant().toEpochMilli();
        WorkoutStore.Record cycling = new WorkoutStore.Record("骑行", start, start + 600_000,
                600_000, 0, 70.0);
        assertEquals(333, ActivityMath.dailyActiveCalories(10_000, 170, 70.0,
                Collections.singletonList(cycling), null, DAY, start + 600_000, ZONE));
        WorkoutStore.Active yoga = new WorkoutStore.Active("瑜伽", start, start, 0, 0, true, 70.0);
        assertEquals(280, ActivityMath.dailyActiveCalories(10_000, 170, 70.0,
                Collections.emptyList(), yoga, DAY, start + 600_000, ZONE));
    }

    @Test public void legacyWorkoutUsesCurrentWeightAndOtherDaysAreIgnored() {
        long start = DAY.atTime(8, 0).atZone(ZONE).toInstant().toEpochMilli();
        WorkoutStore.Record legacy = new WorkoutStore.Record("瑜伽", start - 86_400_000,
                start - 86_400_000 + 600_000, 600_000, 0);
        assertEquals(18, legacy.activeCalories(70.0));
        assertEquals(262, ActivityMath.dailyActiveCalories(10_000, 170, 70.0,
                Collections.singletonList(legacy), null, DAY, start, ZONE));
    }
}
