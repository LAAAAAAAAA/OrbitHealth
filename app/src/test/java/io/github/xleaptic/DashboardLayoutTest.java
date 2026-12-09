package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class DashboardLayoutTest {
    @Test public void singleHighlightUsesAvailableWidthInsteadOfMatchParent() {
        assertEquals(1080, Dashboard.highlightCardWidthPx(1080, 0, 1));
        assertEquals(1016, Dashboard.highlightCardWidthPx(1080, 64, 1));
    }

    @Test public void multipleHighlightsKeepCarouselWidthWithinAvailableSpace() {
        assertEquals(842, Dashboard.highlightCardWidthPx(1080, 64, 2));
        assertEquals(78, Dashboard.highlightCardWidthPx(100, 20, 3));
    }

    @Test public void invalidInsetsNeverProduceNonPositiveCardWidth() {
        assertEquals(1, Dashboard.highlightCardWidthPx(100, 200, 1));
    }
}
