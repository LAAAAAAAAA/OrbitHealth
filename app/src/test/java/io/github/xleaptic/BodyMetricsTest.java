package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

public class BodyMetricsTest {
    @Test public void calculatesBmiOnlyWithValidHeight() {
        BodyMetrics value = new BodyMetrics(1, 70.0, 22.5, null, null, null, null, "manual");
        assertEquals(22.86, value.bmi(175), .01);
        assertNull(value.bmi(0));
    }
    @Test public void rejectsImplausibleMeasurementsAndBlankWeight() {
        try {
            new BodyMetrics(1, null, null, null, null, null, null, "manual");
            fail("weight is required");
        } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("体重")); }
        try {
            new BodyMetrics(1, 70.0, 99.0, null, null, null, null, "manual");
            fail("invalid body fat");
        } catch (IllegalArgumentException expected) { assertTrue(expected.getMessage().contains("体脂率")); }
    }
    @Test public void parsesOptionalFieldsAndHeight() {
        assertNull(BodyMetrics.optional(" ", "体重"));
        assertEquals(70.5, BodyMetrics.parseRequired("70.5", "体重"), 0);
        assertEquals(175, BodyMetrics.height("175"), 0);
    }
}
