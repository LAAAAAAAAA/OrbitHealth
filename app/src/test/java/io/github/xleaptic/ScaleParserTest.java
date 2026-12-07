package io.github.xleaptic;

import io.github.xleaptic.scale.ScaleParser;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScaleParserTest {
    @Test public void readsStableMetricWeightAndImpedance() {
        byte[] frame = new byte[14];
        frame[0] = 0x02;
        frame[1] = 0x22;
        frame[10] = 0x26; frame[11] = 0x02;
        frame[12] = (byte) 0xb0; frame[13] = 0x36;
        ScaleParser.Reading reading = ScaleParser.parse(frame);
        assertNotNull(reading);
        assertEquals(70.0, reading.weightKg, 0.001);
        assertEquals(Integer.valueOf(550), reading.impedanceOhm);
        assertTrue(reading.stabilized);
        assertTrue(reading.complete());
    }

    @Test public void stableWeightWaitsForLaterImpedanceInSameMeasurement() {
        byte[] weightOnly = new byte[14];
        weightOnly[0] = 0x02; weightOnly[1] = 0x20;
        weightOnly[12] = (byte) 0xb0; weightOnly[13] = 0x36;
        ScaleParser.Reading first = ScaleParser.parse(weightOnly);
        assertNotNull(first);
        assertEquals(70.0, first.weightKg, 0.001);
        assertTrue(first.stabilized);
        assertTrue(first.validWeight());
        assertNull(first.impedanceOhm);
        assertFalse("Stable weight must not finish the scan before impedance arrives", first.complete());

        byte[] withImpedance = weightOnly.clone();
        withImpedance[1] = 0x22;
        withImpedance[10] = 0x26; withImpedance[11] = 0x02;
        ScaleParser.Reading second = ScaleParser.parse(withImpedance);
        assertNotNull(second);
        assertEquals(first.weightKg, second.weightKg, 0.001);
        assertEquals(Integer.valueOf(550), second.impedanceOhm);
        assertTrue("A later frame with weight and impedance completes the same measurement", second.complete());
    }

    @Test public void readsPoundsAndLeavesImpedanceUnknown() {
        byte[] frame = new byte[14];
        frame[0] = 0x03;
        frame[12] = (byte) 0x80; frame[13] = 0x3e;
        ScaleParser.Reading reading = ScaleParser.parse(frame);
        assertNotNull(reading);
        assertEquals(72.57, reading.weightKg, 0.001);
        assertNull(reading.impedanceOhm);
        assertFalse(reading.stabilized);
    }


    @Test public void readsMibfs13ByteStableFrame() {
        byte[] frame = new byte[13];
        frame[0] = 0x02; frame[1] = 0x22;
        frame[2] = (byte) 0xea; frame[3] = 0x07; frame[4] = 12; frame[5] = 5;
        frame[9] = 0x26; frame[10] = 0x02;
        frame[11] = (byte) 0xb0; frame[12] = 0x36;
        ScaleParser.Reading reading = ScaleParser.parse(frame);
        assertNotNull(reading);
        assertEquals(70.0, reading.weightKg, 0.001);
        assertEquals(Integer.valueOf(550), reading.impedanceOhm);
        assertTrue(reading.stabilized);
        assertTrue(reading.validWeight());
        assertFalse(reading.weightRemoved);
    }

    @Test public void recognizesRealRemovedFrameWithoutSavingIt() {
        byte[] frame = new byte[]{0x02, (byte) 0x84, (byte) 0xea, 0x07, 0x0c, 0x04,
                0x10, 0x1e, 0x18, 0x00, 0x00, (byte) 0xaa, 0x00};
        ScaleParser.Reading reading = ScaleParser.parse(frame);
        assertNotNull(reading);
        assertTrue(reading.weightRemoved);
        assertFalse(reading.stabilized);
        assertFalse(reading.validWeight());
        assertNull(reading.impedanceOhm);
        assertFalse(reading.complete());
    }
    @Test public void rejectsShortUnknownAndImplausibleFrames() {
        assertNull(ScaleParser.parse(null));
        assertNull(ScaleParser.parse(new byte[12]));
        assertNull(ScaleParser.parse(new byte[14]));
        byte[] unknownUnit = new byte[14]; unknownUnit[0] = 0x0f;
        assertNull(ScaleParser.parse(unknownUnit));
    }
}
