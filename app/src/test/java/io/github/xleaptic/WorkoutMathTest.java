package io.github.xleaptic;

import static org.junit.Assert.*;
import io.github.xleaptic.protocol.Sample;
import java.util.Arrays;
import org.junit.Test;

public class WorkoutMathTest {
    @Test public void maximumHeartRateNeedsUsableAge() {
        assertEquals(200, WorkoutMath.maxHeartRate(20));
        assertEquals(0, WorkoutMath.maxHeartRate(0));
        assertEquals(0, WorkoutMath.maxHeartRate(120));
    }
    @Test public void zonesUsePercentageBoundaries() {
        assertEquals(-1, WorkoutMath.zone(99, 20));
        assertEquals(0, WorkoutMath.zone(100, 20));
        assertEquals(0, WorkoutMath.zone(119, 20));
        assertEquals(1, WorkoutMath.zone(120, 20));
        assertEquals(2, WorkoutMath.zone(140, 20));
        assertEquals(2, WorkoutMath.zone(169, 20));
        assertEquals(3, WorkoutMath.zone(170, 20));
        assertEquals(4, WorkoutMath.zone(180, 20));
        assertEquals(-1, WorkoutMath.zone(140, 0));
    }
    @Test public void summaryFiltersTimeAndMetric() {
        assertSummary(100, 110, 120);
    }
    private void assertSummary(double a, double b, double c) {
        java.util.List<Sample> samples = Arrays.asList(
                new Sample(Sample.HEART_RATE, 1000, 1000, a),
                new Sample(Sample.HEART_RATE, 2000, 2000, b),
                new Sample(Sample.HEART_RATE, 3000, 3000, c),
                new Sample(Sample.SPO2, 2000, 2000, 98),
                new Sample(Sample.HEART_RATE, 4000, 4000, 190));
        WorkoutMath.Summary result = WorkoutMath.summarize(samples, 1000, 3000, 20);
        assertEquals(3, result.count);
        assertEquals(110, result.average, .01);
        assertEquals(120, result.max, .01);
        assertEquals(120, result.latest, .01);
        assertEquals(2, result.zones[0]);
        assertEquals(1, result.zones[1]);
        assertEquals(0, result.zones[2]);
    }
    @Test public void summaryHandlesNoSamples() {
        WorkoutMath.Summary result = WorkoutMath.summarize(null, 0, 100, 20);
        assertEquals(0, result.count); assertNull(result.average); assertNull(result.max);
    }
    @Test public void workoutsShorterThanFiveMinutesAreDiscarded() {
        assertFalse(WorkoutMath.isRecordable(299_999));
        assertTrue(WorkoutMath.isRecordable(300_000));
        assertTrue(WorkoutMath.isRecordable(600_000));
    }
    @Test public void durationIncludesHoursAndClampsNegative() {
        assertEquals("01:02:03", WorkoutMath.duration(3_723_000));
        assertEquals("00:00:00", WorkoutMath.duration(-1));
    }
}
