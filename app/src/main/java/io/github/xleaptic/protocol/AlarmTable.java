package io.github.xleaptic.protocol;

import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Action 0x2c replaces the complete alarm table. Keep original record bytes across edits. */
public final class AlarmTable {
    public static final int ACTION = 44;
    private final byte[][] rows;
    private AlarmTable(byte[][] rows) { this.rows = rows; }

    public static byte[] readRequest() { return RingProtocol.envelope(ACTION, new byte[]{1}); }

    /** [0] reports no readable table. A supported, empty table has the distinct payload [1,0]. */
    public static AlarmTable decode(byte[] frame) {
        if (frame.length < 7 || frame[0] != (byte)0xbc || (frame[1] & 255) != ACTION
                || RingProtocol.le16(frame,2) != frame.length-6 || RingProtocol.serialCrc(frame) != RingProtocol.le16(frame,4))
            throw new IllegalArgumentException("闹钟表校验失败");
        if (frame.length == 7 && frame[6] == 0) return null;
        if (frame.length < 8 || frame[6] != 1) throw new IllegalArgumentException("戒指未返回闹钟表");
        byte[][] rows = new byte[frame[7] & 255][];
        int offset = 8;
        for (int i = 0; i < rows.length; i++) {
            if (offset >= frame.length) throw new IllegalArgumentException("闹钟记录缺失");
            int size = frame[offset] & 255;
            if (size < 4 || size > frame.length-offset || RingProtocol.le16(frame,offset+2) >= 1440)
                throw new IllegalArgumentException("闹钟记录格式不完整");
            rows[i] = Arrays.copyOfRange(frame,offset,offset+size);
            offset += size;
        }
        if (offset != frame.length) throw new IllegalArgumentException("闹钟表有未识别的尾部数据");
        return new AlarmTable(rows);
    }

    public int size() { return rows.length; }
    public Alarm alarm(int index) {
        byte[] record = rows[index];
        int flags = record[1] & 255;
        int minute = RingProtocol.le16(record,2);
        // Bulk firmware starts the week on Sunday. The UI starts it on Monday.
        int days = ((flags & 127) >>> 1) | ((flags & 1) << 6);
        return new Alarm(index,(flags & 128) != 0,minute/60,minute%60,days);
    }

    public String label(int index) {
        byte[] row = rows[index];
        return new String(row,4,row.length-4, StandardCharsets.UTF_8);
    }

    public AlarmTable with(Alarm alarm) {
        int i = alarm.index;
        boolean append = i == size();
        if (i < 0 || i > size() || (append && size() == 255))
            throw new IllegalArgumentException("闹钟编号超出范围");
        byte[][] changed = Arrays.copyOf(rows,size() + (append ? 1 : 0));
        byte[] record = append ? new byte[]{4,0,0,0} : rows[i].clone();
        int days = ((alarm.weekMask << 1) & 127) | (alarm.weekMask >>> 6);
        int minute = alarm.hour*60 + alarm.minute;
        record[1] = (byte)(days | (alarm.enabled ? 128 : 0));
        record[2] = (byte)minute;
        record[3] = (byte)(minute >>> 8);
        changed[i] = record;
        return new AlarmTable(changed);
    }

    public AlarmTable without(int index) {
        byte[][] changed = new byte[size()-1][];
        System.arraycopy(rows,0,changed,0,index);
        System.arraycopy(rows,index+1,changed,index,changed.length-index);
        return new AlarmTable(changed);
    }

    public boolean sameAs(AlarmTable other) { return other != null && Arrays.deepEquals(rows,other.rows); }

    public byte[] writeRequest() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(2); body.write(size());
        for (byte[] row : rows) body.write(row,0,row.length);
        return RingProtocol.envelope(ACTION,body.toByteArray());
    }
}
