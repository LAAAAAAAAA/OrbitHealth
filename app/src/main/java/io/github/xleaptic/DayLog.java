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
    private final Map<String, List<Sample>> series = new HashMap<>();

    DayLog(LocalDate date, List<Sample> chronological) {
        this.date = date;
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

    Long sleepingSeconds() {
        List<Sample> sleep = get(Sample.SLEEP);
        if (sleep.isEmpty()) return null;
        long duration = 0;
        for (Sample s : sleep) if ((int) s.value != 5) duration += s.endMillis - s.startMillis;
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
            if (s.startMillis <= h.startMillis && (int) s.value != 5) { sum += h.value; count++; }
        }
        return count == 0 ? null : sum / count;
    }
}
