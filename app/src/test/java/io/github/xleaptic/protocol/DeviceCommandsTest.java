package io.github.xleaptic.protocol;

import static org.junit.Assert.*;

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
}
