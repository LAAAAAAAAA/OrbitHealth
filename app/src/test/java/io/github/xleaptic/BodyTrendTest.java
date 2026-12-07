package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class BodyTrendTest {
    @Test public void monthUsesDailyAveragesAndLeavesMissingDaysOut() {
        ZoneId zone = ZoneId.systemDefault();
        long first = LocalDate.of(2026, 12, 1).atTime(8, 0).atZone(zone).toInstant().toEpochMilli();
        long second = LocalDate.of(2026, 12, 1).atTime(20, 0).atZone(zone).toInstant().toEpochMilli();
        long next = LocalDate.of(2026, 12, 3).atTime(9, 0).atZone(zone).toInstant().toEpochMilli();
        List<BodyMetrics> records = Arrays.asList(new BodyMetrics(first, 70.0, null, null, null, null, null, "test"),
                new BodyMetrics(second, 72.0, null, null, null, null, null, "test"),
                new BodyMetrics(next, 73.0, null, null, null, null, null, "test"));
        List<Sample> result = BodyTrend.dailyAverages(records, YearMonth.of(2026, 12), "weight", 170);
        assertEquals(2, result.size()); assertEquals(71, result.get(0).value, .01); assertEquals(73, result.get(1).value, .01);
        assertTrue(BodyTrend.dailyAverages(records, YearMonth.of(2026, 11), "weight", 170).isEmpty());
    }
    @Test public void bmiUsesCurrentProfileHeight() {
        BodyMetrics item = new BodyMetrics(0, 72.0, null, null, null, null, null, "test");
        assertEquals(24.91, BodyTrend.value(item, "bmi", 170), .01);
    }
}
