package io.github.xleaptic;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import io.github.xleaptic.protocol.RealTimeHeartRate;
import io.github.xleaptic.protocol.RingProtocol;
import org.junit.Test;

public final class RealTimeHeartRateTest {
    @Test public void commandsUseVerifiedTypeSixActions() {
        assertArrayEquals(RingProtocol.command(105, 6, 1), RealTimeHeartRate.start());
        assertArrayEquals(RingProtocol.command(105, 6, 4), RealTimeHeartRate.stop());
    }
    @Test public void acceptsOnlyValidStreamingBpm() {
        byte[] frame = RingProtocol.command(105, 6, 0, 72);
        assertTrue(RealTimeHeartRate.isFrame(frame));
        assertEquals(Integer.valueOf(72), RealTimeHeartRate.bpm(frame));
        assertNull(RealTimeHeartRate.bpm(RingProtocol.command(105, 6, 0, 0)));
        assertNull(RealTimeHeartRate.bpm(RingProtocol.command(105, 6, 0, 255)));
        assertNull(RealTimeHeartRate.bpm(RingProtocol.command(30, 0, 72)));
    }
}
