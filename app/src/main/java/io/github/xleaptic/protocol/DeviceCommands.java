package io.github.xleaptic.protocol;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class DeviceCommands {
    private DeviceCommands() {}

    /** Bit 0 of weekMask represents Monday; zero requests a one-time alarm. */
    public static final class Alarm {
        public final int index;
        public final boolean enabled;
        public final int hour;
        public final int minute;
        public final int weekMask;

        public Alarm(int index, boolean enabled, int hour, int minute, int weekMask) {
            checkSlot(index);
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || (weekMask & ~127) != 0)
                throw new IllegalArgumentException("闹钟时间或重复日期无效");
            this.index = index;
            this.enabled = enabled;
            this.hour = hour;
            this.minute = minute;
            this.weekMask = weekMask;
        }
    }

    private static void checkSlot(int index) {
        if (index < 0 || index >= 8) throw new IllegalArgumentException("闹钟索引须为 0 至 7");
    }

    public static byte[] readAlarm(int index) {
        checkSlot(index);
        return RingProtocol.command(36, index);
    }

    public static Alarm decodeAlarm(byte[] frame, int requestedIndex) {
        checkSlot(requestedIndex);
        RingProtocol.requireReply(frame, 36);
        int mask = 0;
        for (int i = 0; i < 7; i++) {
            if (frame[5 + i] != 0) mask |= 1 << i;
        }
        boolean enabled = frame[2] != 0;
        int hour = decimal(frame[3]);
        int minute = decimal(frame[4]);
        // Firmware returns an all-zero alarm record for unused slots, including the index.
        boolean empty = frame[1] == 0 && !enabled && hour == 0 && minute == 0 && mask == 0;
        if (!empty && (frame[1] & 255) != requestedIndex) throw new IllegalArgumentException("戒指返回了其他闹钟槽");
        return new Alarm(requestedIndex, enabled, hour, minute, mask);
    }

    private static int decimal(byte bcd) {
        int tens = (bcd & 255) >> 4;
        int ones = bcd & 15;
        if (tens > 9 || ones > 9) throw new IllegalArgumentException("戒指返回的闹钟时间无效");
        return tens * 10 + ones;
    }

    public static byte[] saveAlarm(Alarm alarm) {
        int[] payload = new int[11];
        payload[0] = alarm.index;
        payload[1] = alarm.enabled ? 1 : 0;
        payload[2] = RingProtocol.bcd(alarm.hour);
        payload[3] = RingProtocol.bcd(alarm.minute);
        for (int i = 0; i < 7; i++) payload[4 + i] = (alarm.weekMask >> i) & 1;
        return RingProtocol.command(35, payload);
    }

    /** The receiver concatenates chunks before decoding UTF-8. */
    public static List<byte[]> pushText(String text) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("请输入消息");
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 66) throw new IllegalArgumentException("消息最多 66 个 UTF-8 字节");
        int count = (utf8.length + 10) / 11;
        List<byte[]> frames = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = Math.min(11, utf8.length - i * 11);
            int[] payload = new int[3 + length];
            payload[0] = 1; // SMS reminder type
            payload[1] = i + 1;
            payload[2] = count;
            for (int j = 0; j < length; j++) payload[3 + j] = utf8[i * 11 + j];
            frames.add(RingProtocol.command(114, payload));
        }
        return frames;
    }
}
