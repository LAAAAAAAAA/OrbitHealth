package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class FusionReportTest {
    private final LocalDate date = LocalDate.of(2026, 12, 4);

    @Test public void snapshotCombinesRingAndBodyWithoutDeviceIdentifiers() throws Exception {
        DayLog day = new DayLog(date, Arrays.asList(
                new Sample(Sample.HEART_RATE, 1000, 1000, 70),
                new Sample(Sample.HEART_RATE, 2000, 2000, 80),
                new Sample(Sample.STEPS_TOTAL, 3000, 3000, 5426)));
        BodyMetrics body = new BodyMetrics(4000, 70.0, 22.0, null, null, null, null, "manual");
        JSONObject result = FusionReport.snapshot(date, day, body, 175);
        assertEquals(75.0, result.getJSONObject("ring").getDouble("heart_rate_avg_bpm"), 0);
        assertEquals(5426, result.getJSONObject("ring").getInt("steps"));
        assertEquals(22.86, result.getJSONObject("body_composition").getDouble("bmi"), .01);
        String serialized = result.toString();
        assertFalse(serialized.contains("mac")); assertFalse(serialized.contains("address"));
        assertFalse(serialized.contains("device_name"));
    }

    @Test public void missingDataIsExplicitAndBriefDoesNotInventMeasurements() {
        DayLog empty = new DayLog(date, Collections.emptyList());
        String brief = FusionReport.localBrief(date, empty, null, 170);
        assertTrue(brief.contains("还没有可融合的数据"));
    }

    @Test public void recentWeekKeepsEveryDayAndSummarizesActualSamples() throws Exception {
        LocalDate start = LocalDate.of(2026, 12, 1), end = LocalDate.of(2026, 12, 7);
        List<DayLog> days = new ArrayList<>();
        days.add(day(start, new double[]{60, 70}, 1000, 6 * 3600_000L));
        days.add(new DayLog(start.plusDays(1), Collections.emptyList()));
        days.add(day(start.plusDays(2), new double[]{80, 100}, 2000, 8 * 3600_000L));
        for (int i = 3; i < 7; i++) days.add(new DayLog(start.plusDays(i), Collections.emptyList()));
        long first = Instant.parse("2026-12-05T02:00:00Z").toEpochMilli();
        long second = Instant.parse("2026-12-06T03:30:00Z").toEpochMilli();
        List<BodyMetrics> bodies = Arrays.asList(
                new BodyMetrics(first, 70.0, 22.0, null, null, null, null, "xiaomi_scale_2"),
                new BodyMetrics(second, 69.5, 21.8, null, null, null, null, "xiaomi_scale_2"));

        JSONObject result = FusionReport.rangeSnapshot(start, end, days, bodies, 175);
        assertEquals("2026-12-01", result.getJSONObject("range").getString("start_date"));
        assertEquals("2026-12-07", result.getJSONObject("range").getString("end_date"));
        assertEquals(7, result.getJSONObject("range").getInt("days"));
        assertEquals(7, result.getJSONArray("ring_days").length());
        assertFalse(result.getJSONArray("ring_days").getJSONObject(1).getBoolean("has_data"));
        assertEquals(0, result.getJSONArray("ring_days").getJSONObject(1).getJSONObject("ring").length());
        JSONObject summary = result.getJSONObject("summary");
        assertEquals(2, summary.getInt("days_with_ring_data"));
        assertEquals(3000, summary.getInt("total_steps"));
        assertEquals(77.5, summary.getDouble("heart_rate_avg_bpm"), 0);
        assertEquals(60, summary.getInt("heart_rate_min_bpm"));
        assertEquals(100, summary.getInt("heart_rate_max_bpm"));
        assertEquals(14 * 3600, summary.getInt("total_sleep_seconds"));
        assertEquals(7 * 3600, summary.getInt("sleep_avg_seconds_per_recorded_night"));
        assertEquals(69.5, summary.getDouble("latest_weight_kg"), 0);
        assertEquals(-0.5, summary.getDouble("weight_change_kg"), 0);
        JSONObject quality = result.getJSONObject("data_quality");
        assertEquals(2, quality.getInt("days_with_data"));
        assertEquals(5, quality.getInt("days_without_data"));
        assertEquals("2026-12-02", quality.getJSONArray("missing_days").getString(0));
        assertEquals("2026-12-07", quality.getJSONArray("missing_days").getString(4));
        assertEquals(2, result.getJSONArray("body_measurements").length());
        JSONObject body = result.getJSONArray("body_measurements").getJSONObject(0);
        assertEquals(Instant.ofEpochMilli(first).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
                body.getString("date"));
        assertEquals(Instant.ofEpochMilli(first).toString(), body.getString("measured_at"));
        assertFalse(result.toString().contains("device_address"));
        assertFalse(result.toString().contains("device_name"));
    }

    @Test public void recentMonthHasThirtyInclusiveDaysAndExplicitMissingDates() throws Exception {
        LocalDate start = LocalDate.of(2026, 11, 8), end = LocalDate.of(2026, 12, 7);
        List<DayLog> days = new ArrayList<>();
        for (int i = 0; i < 30; i++) days.add(new DayLog(start.plusDays(i), Collections.emptyList()));
        JSONObject result = FusionReport.rangeSnapshot(start, end, days, Collections.emptyList(), 170);
        assertEquals(30, result.getJSONObject("range").getInt("days"));
        assertEquals(30, result.getJSONArray("ring_days").length());
        assertEquals(30, result.getJSONObject("data_quality").getJSONArray("missing_days").length());
        assertEquals(0, result.getJSONArray("body_measurements").length());
        assertFalse(result.getJSONObject("summary").has("total_steps"));
        assertFalse(result.getJSONObject("summary").has("heart_rate_avg_bpm"));
    }

    private static DayLog day(LocalDate date, double[] heartRates, long steps, long sleepMillis) {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < heartRates.length; i++)
            samples.add(new Sample(Sample.HEART_RATE, i + 1, i + 1, heartRates[i]));
        samples.add(new Sample(Sample.STEPS_TOTAL, 100, 100, steps));
        samples.add(new Sample(Sample.SLEEP, 1000, 1000 + sleepMillis, 2));
        return new DayLog(date, samples);
    }
}
