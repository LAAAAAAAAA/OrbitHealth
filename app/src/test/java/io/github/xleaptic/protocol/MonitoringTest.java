package io.github.xleaptic.protocol;

import org.junit.Test;
import static io.github.xleaptic.protocol.Monitoring.Metric.*;
import static io.github.xleaptic.protocol.RingProtocol.command;
import static org.junit.Assert.*;

public final class MonitoringTest {
    @Test public void heartAndOxygenKeepSeparateIntervals() {
        Monitoring heart = new Monitoring(HEART_RATE, command(22, 1, 1, 30, 5, 80, 55, 1));
        Monitoring oxygen = new Monitoring(OXYGEN, command(44, 1, 1, 30));
        assertArrayEquals(command(22, 2, 2, 15, 5, 80, 55, 1), heart.write(false, 15));
        assertArrayEquals(command(44, 2, 1, 60), oxygen.write(true, 60));
    }

    @Test public void pressureRetainsReportedMinimum() {
        Monitoring p = new Monitoring(PRESSURE, command(54, 1, 1, 5, 5));
        assertEquals(5, p.minimum);
        assertEquals(5, p.interval);
        assertArrayEquals(command(54, 2, 1, 5, 10), p.write(true, 10));
        assertThrows(IllegalArgumentException.class, () -> p.write(true, 4));
        Monitoring fixed = new Monitoring(PRESSURE, command(54, 1, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> fixed.write(true, 5));
    }

    @Test public void temperatureUsesItsOwnSubcommandAndSeconds() {
        Monitoring temperature = new Monitoring(TEMPERATURE, command(58, 3, 1, 1, 0, 0));
        assertTrue(temperature.enabled);
        assertEquals(0, temperature.interval);
        assertArrayEquals(command(58, 3, 2, 0, 0, 0), temperature.write(false, 0));
        assertArrayEquals(command(58, 3, 2, 1, 0, 60), temperature.write(true, 60));
        assertFalse(TEMPERATURE.isReply(command(58, 4, 1, 1, 60), 1));
        assertThrows(IllegalArgumentException.class, () -> temperature.write(true, 121));
    }

    @Test public void firmwareControlledHrvAcceptsOnlyEnable() {
        Monitoring hrv = new Monitoring(HRV, command(56, 1, 1, 0));
        assertTrue(hrv.enabled);
        assertArrayEquals(command(56, 2, 0), hrv.write(false, 0));
        assertThrows(IllegalArgumentException.class, () -> hrv.write(true, 5));
    }
}
