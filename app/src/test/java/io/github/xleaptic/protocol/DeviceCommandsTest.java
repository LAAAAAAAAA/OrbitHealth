package io.github.xleaptic.protocol;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class DeviceCommandsTest {
    @Test public void alarmKeepsSlotTimeAndWeekdayMask() {
        DeviceCommands.Alarm alarm = new DeviceCommands.Alarm(6, true, 23, 58, 0x41);
        int[] data = {6, 1, 0x23, 0x58, 1, 0, 0, 0, 0, 0, 1};
        assertArrayEquals(RingProtocol.command(35, data), DeviceCommands.saveAlarm(alarm));
        assertArrayEquals(RingProtocol.command(36, 6), DeviceCommands.readAlarm(6));
        byte[] reply = RingProtocol.command(36, data);
        DeviceCommands.Alarm decoded = DeviceCommands.decodeAlarm(reply, 6);
        assertEquals(6, decoded.index);
        assertTrue(decoded.enabled);
        assertEquals(23, decoded.hour);
        assertEquals(58, decoded.minute);
        assertEquals(0x41, decoded.weekMask);
        assertThrows(IllegalArgumentException.class, () -> DeviceCommands.decodeAlarm(reply, 0));
    }

    @Test public void blankAlarmReplyRefersToRequestedSlot() {
        DeviceCommands.Alarm blank = DeviceCommands.decodeAlarm(RingProtocol.command(36), 4);
        assertFalse(blank.enabled);
        assertEquals(4, blank.index);
        assertThrows(IllegalArgumentException.class, () -> DeviceCommands.readAlarm(8));
    }

    @Test public void multiByteTextSurvivesChunkBoundary() {
        String message = "0123456789戒指提醒";
        byte[] expected = message.getBytes(StandardCharsets.UTF_8);
        List<byte[]> frames = DeviceCommands.pushText(message);
        assertEquals(2, frames.size());
        byte[] actual = new byte[expected.length];
        for (int i = 0; i < frames.size(); i++) {
            byte[] frame = frames.get(i);
            assertTrue(RingProtocol.matches(frame, 114));
            assertArrayEquals(new byte[]{1, (byte) (i + 1), 2}, Arrays.copyOfRange(frame, 1, 4));
            System.arraycopy(frame, 4, actual, i * 11, Math.min(11, actual.length - i * 11));
        }
        assertArrayEquals(expected, actual);
        char[] max = new char[22];
        Arrays.fill(max, '圈');
        assertEquals(6, DeviceCommands.pushText(new String(max)).size());
        assertThrows(IllegalArgumentException.class, () -> DeviceCommands.pushText(new String(max) + "a"));
        assertThrows(IllegalArgumentException.class, () -> DeviceCommands.pushText(" "));
    }
}
