package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class DayLogTest {
    private final LocalDate day = LocalDate.of(2026, 12, 3);

    @Test public void stepSegmentsAndDailyCounterAreNeverAddedTogether() {
        Sample total = new Sample(Sample.STEPS_TOTAL, 0, 90_000, 530);
        assertEquals(Long.valueOf(530), new DayLog(day, Collections.singletonList(total)).steps());
        DayLog mixed = new DayLog(day, Arrays.asList(total, new Sample(Sample.STEPS, 0, 900_000, 112),
                new Sample(Sample.STEPS, 900_000, 1_800_000, 40)));
        assertEquals(Long.valueOf(152), mixed.steps());
        assertNull(new DayLog(day, Collections.emptyList()).steps());
    }

    @Test public void revisedSleepStagesCountEachMinuteOnceAndExcludeAwakeHeartRate() {
        DayLog log = new DayLog(day, Arrays.asList(
                new Sample(Sample.SLEEP, 0, 360_000, 3, day),
                new Sample(Sample.SLEEP, 300_000, 360_000, 5, day),
                new Sample(Sample.SLEEP, 360_000, 420_000, 4, day),
                new Sample(Sample.SLEEP, 420_000, 480_000, 0, day)));
        assertEquals(Arrays.asList(0L, 300_000L, 360_000L, 420_000L), log.sleepStarts);
        assertEquals(Long.valueOf(360), log.sleepingSeconds());
        assertEquals(Double.valueOf(55), log.sleepingHeartRate(Arrays.asList(
                new Sample(Sample.HEART_RATE, 1, 1, 50), new Sample(Sample.HEART_RATE, 305_000, 305_000, 95),
                new Sample(Sample.HEART_RATE, 360_000, 360_000, 60))));
    }

    @Test public void unknownSleepStageDoesNotCountAsSleep() {
        DayLog log = new DayLog(day, Collections.singletonList(
                new Sample(Sample.SLEEP, 0, 600_000, 0, day)));
        assertEquals(Long.valueOf(0), log.sleepingSeconds());
        assertNull(log.sleepingHeartRate(Collections.singletonList(new Sample(Sample.HEART_RATE, 1, 1, 50))));
    }

    @Test public void stepChartUsesMonotonicCumulativeCounts() {
        DayLog log = new DayLog(day, Arrays.asList(
                new Sample(Sample.STEPS, 0, 900_000, 112),
                new Sample(Sample.STEPS, 900_000, 1_800_000, 40),
                new Sample(Sample.STEPS, 1_800_000, 2_700_000, 0),
                new Sample(Sample.STEPS, 2_700_000, 3_600_000, 25)));
        List<Sample> series = log.cumulativeSteps();
        assertEquals(4, series.size());
        long[] expected = {112, 152, 152, 177};
        for (int i = 0; i < series.size(); i++) {
            assertEquals(expected[i], (long) series.get(i).value);
            if (i > 0) assertTrue(series.get(i).value >= series.get(i - 1).value);
        }
        Sample total = new Sample(Sample.STEPS_TOTAL, 0, 90_000, 530);
        assertEquals(530, new DayLog(day, Collections.singletonList(total)).cumulativeSteps().get(0).value, 0);
    }

    @Test public void workoutHeartRateStaysOutOfDailyHeartMetric() {
        DayLog log = new DayLog(day, Arrays.asList(
                new Sample(Sample.HEART_RATE, 1_000, 1_000, 60),
                new Sample(Sample.HEART_RATE, 2_000, 2_000, 150),
                new Sample(Sample.SPO2, 2_000, 2_000, 98),
                new Sample(Sample.HEART_RATE, 3_000, 3_000, 70)));
        WorkoutStore.Record workout = new WorkoutStore.Record("跑步", 1_500, 2_500, 1_000, 100);
        DayLog daily = log.excludingWorkoutHeartRate(Collections.singletonList(workout), null, 4_000);
        assertEquals(2, daily.get(Sample.HEART_RATE).size());
        assertEquals(65, daily.mean(Sample.HEART_RATE), .01);
        assertEquals(1, daily.get(Sample.SPO2).size());
    }

    @Test public void activeWorkoutHeartRateIsAlsoExcluded() {
        DayLog log = new DayLog(day, Arrays.asList(
                new Sample(Sample.HEART_RATE, 1_000, 1_000, 60),
                new Sample(Sample.HEART_RATE, 2_000, 2_000, 150)));
        WorkoutStore.Active active = new WorkoutStore.Active("健走", 1_500, 1_500, 0, 0, true);
        DayLog daily = log.excludingWorkoutHeartRate(Collections.emptyList(), active, 2_500);
        assertEquals(1, daily.get(Sample.HEART_RATE).size());
        assertEquals(60, daily.mean(Sample.HEART_RATE), .01);
    }
}
