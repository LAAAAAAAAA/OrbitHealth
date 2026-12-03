package io.github.xleaptic.protocol;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class RingTouchTest {
    @Test public void onlyValidCustomButtonNotificationsReachTheMapper() {
        byte[] tap = RingProtocol.command(0x73, 0x2d, 3);
        assertEquals(3, RingTouch.buttonEvent(tap));
        assertEquals(2, RingTouch.buttonEvent(RingProtocol.command(0x78, 0x2d, 2)));
        tap[15]++;
        assertEquals(0, RingTouch.buttonEvent(tap));
        assertEquals(0, RingTouch.buttonEvent(RingProtocol.command(0x73, 0x2c, 3)));
        assertEquals(0, RingTouch.buttonEvent(RingProtocol.command(0xf3, 0x2d, 3)));
    }

    @Test public void ignoresWriteAckWhenReadingAppMode() {
        assertArrayEquals(RingProtocol.command(59, 1, 0), RingTouch.readMode());
        assertArrayEquals(RingProtocol.command(59, 2, 0, 9), RingTouch.writeMode(RingTouch.EVENT_MODE));
        assertNull(RingTouch.modeFromReply(RingProtocol.command(59, 2, 0, 9)));
        assertNull(RingTouch.modeFromReply(RingProtocol.command(59, 1, 1, 5)));
        assertEquals(Integer.valueOf(5), RingTouch.modeFromReply(RingProtocol.command(59, 1, 0, 5)));
    }

    @Test public void singleDoubleAndTripleAreMutuallyExclusive() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        for (int i=0; i<3; i++) touch.accept(3, i*150L, events::add);
        assertFalse(touch.hasPendingTaps());
        touch.flush(events::add);
        touch.accept(3, 1000, events::add);
        touch.accept(3, 1500, events::add); // delayed event loop: previous single has expired
        touch.accept(3, 1700, events::add);
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.TRIPLE_TAP, Gesture.SINGLE_TAP, Gesture.DOUBLE_TAP), events);
    }

    @Test public void movementSeparatesTapSequencesAndDisconnectDiscardsPendingTap() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(2, 100, events::add);
        touch.accept(1, 200, events::add);
        touch.accept(4, 300, events::add);
        touch.accept(3, 400, events::add);
        touch.reset();
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.SINGLE_TAP, Gesture.SWIPE_UP, Gesture.SWIPE_DOWN, Gesture.LONG_PRESS), events);
    }
}
