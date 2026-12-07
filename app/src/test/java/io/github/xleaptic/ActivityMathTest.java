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
}
