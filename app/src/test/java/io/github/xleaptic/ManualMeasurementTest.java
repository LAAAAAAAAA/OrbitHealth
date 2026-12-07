package io.github.xleaptic;

import static org.junit.Assert.*;
import io.github.xleaptic.protocol.ManualMeasurement;
import io.github.xleaptic.protocol.RingProtocol;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public final class ManualMeasurementTest {
    @Test public void startsHeartOxygenAndTemperatureSensors() {
        assertArrayEquals(RingProtocol.command(105, 6, 1),
                ManualMeasurement.start(ManualMeasurement.Metric.HEART_RATE));
        assertArrayEquals(RingProtocol.command(105, 3, 0x25),
                ManualMeasurement.start(ManualMeasurement.Metric.SPO2));
        assertArrayEquals(RingProtocol.command(105, 11, 0x25),
                ManualMeasurement.start(ManualMeasurement.Metric.TEMPERATURE));
    }
    @Test public void parsesLiveValuesAndRejectsProgressZeros() {
        ManualMeasurement.Reading heart = ManualMeasurement.parse(RingProtocol.command(105, 6, 0, 72));
        assertTrue(heart.valid); assertEquals(72.0, heart.value, 0.0);
        ManualMeasurement.Reading oxygen = ManualMeasurement.parse(RingProtocol.command(105, 3, 0, 98));
        assertTrue(oxygen.valid); assertEquals(98.0, oxygen.value, 0.0);
        ManualMeasurement.Reading temperature = ManualMeasurement.parse(RingProtocol.command(105, 11, 0, 165));
        assertTrue(temperature.valid); assertEquals(36.5, temperature.value, 0.001);
        assertFalse(ManualMeasurement.parse(RingProtocol.command(105, 6, 0, 0)).valid);
        assertFalse(ManualMeasurement.parse(RingProtocol.command(105, 3, 0, 0)).valid);
    }
    @Test public void stopsUsingFirmwareSpecificFrames() {
        assertArrayEquals(RingProtocol.command(105, 6, 4),
                ManualMeasurement.stop(ManualMeasurement.Metric.HEART_RATE, 72));
        assertArrayEquals(RingProtocol.command(106, 3, 98, 0),
                ManualMeasurement.stop(ManualMeasurement.Metric.SPO2, 98));
        assertArrayEquals(RingProtocol.command(106, 11, 0, 0),
                ManualMeasurement.stop(ManualMeasurement.Metric.TEMPERATURE, 165));
    }
    @Test public void parsesFinalResultReturnedWhenMeasurementStops() {
        ManualMeasurement.Reading oxygen = ManualMeasurement.parseStopped(
                RingProtocol.command(106, 3, 97, 0));
        assertNotNull(oxygen); assertTrue(oxygen.valid); assertEquals(97.0, oxygen.value, 0.0);
        ManualMeasurement.Reading temperature = ManualMeasurement.parseStopped(
                RingProtocol.command(106, 11, 164, 0));
        assertNotNull(temperature); assertTrue(temperature.valid);
        assertEquals(36.4, temperature.value, 0.001);
        assertFalse(ManualMeasurement.parseStopped(RingProtocol.command(106, 3, 0, 0)).valid);
        assertFalse(ManualMeasurement.parseStopped(RingProtocol.command(106, 11, 164, 1)).valid);
        assertNull(ManualMeasurement.parseStopped(RingProtocol.command(105, 3, 97, 0)));
    }
    @Test public void medianUsesWholeSamplingInterval() {
        assertEquals(68.0, ManualMeasurement.median(Arrays.asList(72.0, 64.0, 68.0)), 0.0);
        assertEquals(67.5, ManualMeasurement.median(Arrays.asList(70.0, 65.0, 72.0, 60.0)), 0.001);
        assertThrows(IllegalArgumentException.class,
                () -> ManualMeasurement.median(Collections.emptyList()));
    }
}
