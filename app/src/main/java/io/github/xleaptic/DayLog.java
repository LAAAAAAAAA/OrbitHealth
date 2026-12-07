package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One ring, one local day. Overnight sleep belongs to the date the wearer woke up. */
final class DayLog {
    final LocalDate date;
    final List<Long> sleepStarts = new ArrayList<>();
    private final List<Sample> chronological;
    private final Map<String, List<Sample>> series = new HashMap<>();

    DayLog(LocalDate date, List<Sample> chronological) {
        this.date = date;
        this.chronological = new ArrayList<>(chronological);
        for (Sample s : chronological) {
            List<Sample> list = series.computeIfAbsent(s.metric, key -> new ArrayList<>());
            if (Sample.SLEEP.equals(s.metric)) sleepStarts.add(s.startMillis);
            if (Sample.SLEEP.equals(s.metric) && !list.isEmpty()) {
                // Revised device stages may overlap the tail of a previously saved stage.
                Sample previous = list.get(list.size() - 1);
                if (previous.endMillis > s.startMillis) {
                    list.remove(list.size() - 1);
                    if (previous.startMillis < s.startMillis)
                        list.add(new Sample(Sample.SLEEP, previous.startMillis, s.startMillis, previous.value, date));
                }
            }
            list.add(s);
        }
    }

    List<Sample> get(String metric) { return series.getOrDefault(metric, Collections.emptyList()); }
    boolean empty() { return series.isEmpty(); }

    Double mean(String metric) {
        List<Sample> values = get(metric);
        if (values.isEmpty()) return null;
        double sum = 0;
        for (Sample s : values) sum += s.value;
        return sum / values.size();
    }

    /** Keep workout heart rate in its workout report instead of the all-day heart metric. */
    DayLog excludingWorkoutHeartRate(List<WorkoutStore.Record> records, WorkoutStore.Active active, long now) {
        if ((records == null || records.isEmpty()) && active == null) return this;
        List<Sample> filtered = new ArrayList<>(chronological.size());
        for (Sample sample : chronological) {
            if (Sample.HEART_RATE.equals(sample.metric)
                    && isWorkoutTime(sample.startMillis, records, active, now)) continue;
            filtered.add(sample);
        }
        return filtered.size() == chronological.size() ? this : new DayLog(date, filtered);
    }

    private static boolean isWorkoutTime(long time, List<WorkoutStore.Record> records,
                                         WorkoutStore.Active active, long now) {
        if (active != null && time >= active.started && time <= now) return true;
        if (records != null) {
            for (WorkoutStore.Record record : records)
                if (time >= record.start && time <= record.end) return true;
        }
        return false;
    }

    Long steps() {
        List<Sample> detail = get(Sample.STEPS);
        if (!detail.isEmpty()) {
            long sum = 0;
            for (Sample s : detail) sum += Math.round(s.value);
            return sum;
        }
        List<Sample> total = get(Sample.STEPS_TOTAL);
        return total.isEmpty() ? null : Math.round(total.get(total.size() - 1).value);
    }

    List<Sample> cumulativeSteps() {
        List<Sample> detail = get(Sample.STEPS);
        if (detail.isEmpty()) return get(Sample.STEPS_TOTAL);
        List<Sample> result = new ArrayList<>();
        long total = 0;
        for (Sample sample : detail) {
            total += Math.max(0, Math.round(sample.value));
            result.add(new Sample(Sample.STEPS, sample.startMillis, sample.endMillis, total));
        }
        return result;
    }

    Long sleepingSeconds() {
        List<Sample> sleep = get(Sample.SLEEP);
        if (sleep.isEmpty()) return null;
        long duration = 0;
        for (Sample s : sleep) if ((int) s.value >= 2 && (int) s.value <= 4)
            duration += s.endMillis - s.startMillis;
        return duration / 1000;
    }

    Double sleepingHeartRate(List<Sample> heart) {
        List<Sample> sleep = get(Sample.SLEEP);
        int stage = 0, count = 0;
        double sum = 0;
        for (Sample h : heart) {
            while (stage < sleep.size() && sleep.get(stage).endMillis <= h.startMillis) stage++;
            if (stage == sleep.size()) break;
            Sample s = sleep.get(stage);
            int stageValue = (int) s.value;
            if (s.startMillis <= h.startMillis && stageValue >= 2 && stageValue <= 4) { sum += h.value; count++; }
        }
        return count == 0 ? null : sum / count;
    }
}
