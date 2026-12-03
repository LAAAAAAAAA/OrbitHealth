package io.github.xleaptic.protocol;

import static org.junit.Assert.*;
import java.util.Arrays;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import org.junit.Test;

public class AlarmTableTest {
    private static byte[] response(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i=0; i<bytes.length; i++) bytes[i]=(byte)values[i];
        return RingProtocol.envelope(44,bytes);
    }

    @Test public void noTableIsDistinctFromReadableEmptyTable() {
        assertNull(AlarmTable.decode(response(0)));
        AlarmTable empty = AlarmTable.decode(response(1,0));
        assertEquals(0,empty.size());
        assertArrayEquals(response(2,1,4,0x82,0x26,2),
                empty.with(new Alarm(0,true,9,10,1)).writeRequest());
        assertThrows(IllegalArgumentException.class, () -> AlarmTable.decode(response(1)));
        assertThrows(IllegalArgumentException.class, () -> AlarmTable.decode(response(1,0,0)));
        assertThrows(IllegalArgumentException.class, () -> AlarmTable.decode(response(1,1,11,0,0,0)));
    }

    @Test public void editingOneRecordPreservesRawNamesAndOtherRows() {
        byte[] frame=response(1,2,5,0x81,61,0,0xff,6,0x12,45,0,0xc3,0x28);
        AlarmTable first=AlarmTable.decode(frame);
        Alarm a=first.alarm(0);
        assertEquals(64,a.weekMask); assertEquals(1,a.hour); assertEquals(1,a.minute); assertTrue(a.enabled);
        AlarmTable second=first.with(new Alarm(0,false,14,3,1|2|4|8|16));
        assertArrayEquals(response(2,2,5,62,75,3,0xff,6,0x12,45,0,0xc3,0x28),second.writeRequest());
        assertArrayEquals(response(2,1,6,0x12,45,0,0xc3,0x28),first.without(0).writeRequest());
        assertTrue(first.sameAs(AlarmTable.decode(frame)));
        assertFalse(first.sameAs(second));
        frame[12] ^= 1;
        assertThrows(IllegalArgumentException.class,() -> AlarmTable.decode(frame));
        assertFalse(first.sameAs(AlarmTable.decode(response(1,2,5,0x81,61,0,0xaa,6,0x12,45,0,0xc3,0x28))));
    }

    @Test public void legacySlotLimitDoesNotTruncateALargerBulkTable() {
        byte[] data=new byte[2+9*4]; data[0]=1; data[1]=9;
        for (int i=2;i<data.length;i+=4) data[i]=4;
        AlarmTable t=AlarmTable.decode(RingProtocol.envelope(44,data));
        Alarm a=t.alarm(8);
        assertThrows(IllegalArgumentException.class,() -> DeviceCommands.saveAlarm(a));
        byte[] updated=t.with(new Alarm(8,true,0,1,0)).writeRequest();
        assertArrayEquals(new byte[]{4,(byte)128,1,0},Arrays.copyOfRange(updated,updated.length-4,updated.length));
    }
}
