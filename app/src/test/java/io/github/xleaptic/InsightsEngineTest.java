package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class InsightsEngineTest {
    @Test public void generatesHonestHeadlineWhenRingNotBound() {
        DayLog empty = new DayLog(LocalDate.of(2026, 12, 7), Collections.emptyList());
        String headline = InsightsEngine.dailyHeadline(empty, Collections.emptyList(), 0, false);
        assertTrue(headline.contains("连接"));
    }

    @Test public void celebratesAllThreeRingsClosed() {
        DayLog empty = new DayLog(LocalDate.of(2026, 12, 7), Collections.emptyList());
        String headline = InsightsEngine.dailyHeadline(empty, Collections.emptyList(), 3, true);
        assertTrue(headline.contains("三环"));
    }

    @Test public void generatesSleepAndWeightHighlightsWithoutFabricating() {
        LocalDate d1 = LocalDate.of(2026, 12, 6);
        LocalDate d2 = LocalDate.of(2026, 12, 7);
        DayLog prev = new DayLog(d1, Arrays.asList(
                new Sample(Sample.SLEEP, 0, 7 * 3600_000L, 2, d1),
                new Sample(Sample.STEPS, 1000, 2000, 9000)));
        DayLog today = new DayLog(d2, Arrays.asList(
                new Sample(Sample.SLEEP, 0, 8 * 3600_000L, 3, d2),
                new Sample(Sample.STEPS, 1000, 2000, 8500)));
        BodyMetrics latest = new BodyMetrics(2000L, 68.0, null, null, null, null, null, "xiaomi_scale_2");
        BodyMetrics prior = new BodyMetrics(1000L, 68.6, null, null, null, null, null, "xiaomi_scale_2");

        List<InsightsEngine.Highlight> highlights = InsightsEngine.highlights(
                today, Arrays.asList(prev, today), 8000, Arrays.asList(latest, prior));

        assertTrue(highlights.size() >= 3);
        assertEquals("睡眠趋势", highlights.get(0).category);
        assertTrue(highlights.get(0).headline.contains("多 60 分钟"));
        assertTrue(highlights.stream().anyMatch(h -> h.category.equals("活动连胜") && h.headline.contains("2 天")));
        assertTrue(highlights.stream().anyMatch(h -> h.category.equals("体重变化") && h.headline.contains("下降 0.6 kg")));
    }
}
