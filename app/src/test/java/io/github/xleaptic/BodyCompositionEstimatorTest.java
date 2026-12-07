package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

public class BodyCompositionEstimatorTest {
    @Test public void calculatesExplicitEstimatesFromProfileAndImpedance() {
        BodyCompositionEstimator.Estimate e = BodyCompositionEstimator.calculate(70, 170, 30, "male", 550);
        assertNotNull(e);
        assertEquals(21.95, e.fat, 0.001);
        assertEquals(53.54, e.water, 0.001);
        assertEquals(51.86, e.muscle, 0.001);
        assertEquals(10.89, e.visceral, 0.001);
        assertEquals(1617.5, e.bmr, 0.001);
    }

    @Test public void refusesIncompleteOrInvalidProfiles() {
        assertNull(BodyCompositionEstimator.calculate(70, 170, 30, "", 550));
        assertNull(BodyCompositionEstimator.calculate(70, 170, 0, "male", 550));
        assertNull(BodyCompositionEstimator.calculate(70, 170, 30, "male", 0));
    }
}
