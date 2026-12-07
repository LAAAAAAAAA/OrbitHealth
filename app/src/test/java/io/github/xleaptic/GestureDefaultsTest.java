package io.github.xleaptic;

import static org.junit.Assert.assertEquals;
import io.github.xleaptic.protocol.Gesture;
import org.junit.Test;

public final class GestureDefaultsTest {
    @Test public void requestedDefaultsMatchEveryGesture() {
        assertEquals(GestureActions.Action.START_WALK, GestureActions.defaultAction(Gesture.LONG_PRESS));
        assertEquals(GestureActions.Action.TOGGLE_GESTURES, GestureActions.defaultAction(Gesture.TRIPLE_TAP));
        assertEquals(GestureActions.Action.PLAY, GestureActions.defaultAction(Gesture.SINGLE_TAP));
        assertEquals(GestureActions.Action.NEXT, GestureActions.defaultAction(Gesture.DOUBLE_TAP));
        assertEquals(GestureActions.Action.LOUDER, GestureActions.defaultAction(Gesture.SWIPE_UP));
        assertEquals(GestureActions.Action.QUIETER, GestureActions.defaultAction(Gesture.SWIPE_DOWN));
    }
}
