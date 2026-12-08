package io.github.xleaptic;

import static org.junit.Assert.*;
import io.github.xleaptic.protocol.Sample;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class WorkoutHeartRateTest {
    private static Sample hr(long at, double bpm) { return new Sample(Sample.HEART_RATE, at, at, bpm); }

    @Test public void rejectsImpossibleValuesAndDuplicateTimestamps() {
        List<Sample> clean = WorkoutHeartRate.clean(Arrays.asList(
                hr(3000, 90), hr(1000, 0), hr(1000, 80), hr(2000, 29),
                hr(2000, 85), hr(4000, 221), hr(5000, Double.NaN)), 1000, 5000);
        assertEquals(3, clean.size());
        assertEquals(80, clean.get(0).value, 0);
        assertEquals(85, clean.get(1).value, 0);
        assertEquals(90, clean.get(2).value, 0);
    }

    @Test public void medianSuppressesAnIsolatedSpikeWithoutChangingRawSamples() {
        List<Sample> raw = Arrays.asList(hr(0, 80), hr(5000, 82), hr(10000, 200),
                hr(15000, 81), hr(20000, 83));
        List<Sample> display = WorkoutHeartRate.forDisplay(raw, 0, 20000);
        assertEquals(200, raw.get(2).value, 0);
        assertEquals(5, display.size());
        assertTrue(display.get(2).value < 100);
        assertTrue(display.get(4).value < 100);
    }

    @Test public void sustainedIncreasePassesThroughAfterMedianDelay() {
        WorkoutHeartRate.LiveFilter filter = new WorkoutHeartRate.LiveFilter();
        filter.add(80); filter.add(82); filter.add(84);
        double first = filter.add(150);
        double second = filter.add(150);
        double third = filter.add(150);
        double fourth = filter.add(150);
        assertTrue(first < 100);
        assertTrue(second > first);
        assertTrue(third > second);
        assertTrue(third > 115);
        assertTrue(fourth > 130);
    }

    @Test public void liveFilterIgnoresInvalidReadings() {
        WorkoutHeartRate.LiveFilter filter = new WorkoutHeartRate.LiveFilter();
        assertTrue(Double.isNaN(filter.add(0)));
        assertTrue(Double.isNaN(filter.add(230)));
        assertEquals(75, filter.add(75), 0);
    }

    @Test public void displayFilterResetsAfterDataGap() {
        List<Sample> display = WorkoutHeartRate.forDisplay(Arrays.asList(
                hr(0, 80), hr(5000, 82), hr(60000, 160)), 0, 60000);
        assertEquals(160, display.get(2).value, 0);
    }
}
