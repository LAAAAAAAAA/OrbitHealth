package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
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
                new Sample(Sample.SLEEP, 360_000, 420_000, 4, day)));
        assertEquals(Arrays.asList(0L, 300_000L, 360_000L), log.sleepStarts);
        assertEquals(Long.valueOf(360), log.sleepingSeconds());
        assertEquals(Double.valueOf(55), log.sleepingHeartRate(Arrays.asList(
                new Sample(Sample.HEART_RATE, 1, 1, 50), new Sample(Sample.HEART_RATE, 305_000, 305_000, 95),
                new Sample(Sample.HEART_RATE, 360_000, 360_000, 60))));
    }
}
