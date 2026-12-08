package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Heart-rate cleaning and display smoothing. Raw, valid samples remain unchanged in RingStore. */
final class WorkoutHeartRate {
    static final double MIN_BPM = 30, MAX_BPM = 220;
    private WorkoutHeartRate() { }

    static boolean isValid(double bpm) {
        return !Double.isNaN(bpm) && !Double.isInfinite(bpm) && bpm >= MIN_BPM && bpm <= MAX_BPM;
    }

    /** Filters impossible values, orders samples, and keeps the last value at duplicate timestamps. */
    static List<Sample> clean(List<Sample> samples, long start, long end) {
        if (samples == null || samples.isEmpty()) return Collections.emptyList();
        ArrayList<Sample> valid = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample != null && Sample.HEART_RATE.equals(sample.metric)
                    && sample.startMillis >= start && sample.startMillis <= end && isValid(sample.value))
                valid.add(sample);
        }
        valid.sort(Comparator.comparingLong(s -> s.startMillis));
        ArrayList<Sample> result = new ArrayList<>(valid.size());
        for (Sample sample : valid) {
            if (!result.isEmpty() && result.get(result.size() - 1).startMillis == sample.startMillis)
                result.set(result.size() - 1, sample);
            else result.add(sample);
        }
        return result;
    }

    /** Three-point median rejects isolated spikes; a short EWMA reduces optical-sensor jitter. */
    static List<Sample> forDisplay(List<Sample> samples, long start, long end) {
        List<Sample> clean = clean(samples, start, end);
        if (clean.isEmpty()) return clean;
        LiveFilter filter = new LiveFilter();
        ArrayList<Sample> result = new ArrayList<>(clean.size());
        long previous = Long.MIN_VALUE;
        for (Sample sample : clean) {
            if (previous != Long.MIN_VALUE && sample.startMillis - previous > 30_000) filter.reset();
            double value = filter.add(sample.value);
            previous = sample.startMillis;
            result.add(new Sample(Sample.HEART_RATE, sample.startMillis, sample.endMillis, value));
        }
        return result;
    }

    static final class LiveFilter {
        private final double[] recent = new double[3];
        private int count;
        private double smoothed;

        double add(double bpm) {
            if (!isValid(bpm)) return Double.NaN;
            if (count < 3) recent[count++] = bpm;
            else {
                recent[0] = recent[1]; recent[1] = recent[2]; recent[2] = bpm;
            }
            double[] copy = Arrays.copyOf(recent, count);
            Arrays.sort(copy);
            double median = copy[count / 2];
            if (count == 2) median = (copy[0] + copy[1]) / 2.0;
            smoothed = count == 1 ? median : 0.35 * median + 0.65 * smoothed;
            return smoothed;
        }

        void reset() { count = 0; smoothed = 0; }
    }
}
