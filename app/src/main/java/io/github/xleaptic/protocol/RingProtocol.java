package io.github.xleaptic.protocol;

import java.time.LocalDate;
import java.time.ZonedDateTime;

public final class RingProtocol {
    private RingProtocol() {}

    public static byte[] command(int opcode, int... payload) {
        if (payload.length > 14) throw new IllegalArgumentException("Payload exceeds 14 bytes");
        byte[] frame = new byte[16];
        frame[0] = (byte) opcode;
        for (int i = 0; i < payload.length; i++) frame[i + 1] = (byte) payload[i];
        frame[15] = checksum(frame);
        return frame;
    }

    private static byte checksum(byte[] frame) {
        int sum = 0;
        for (int i = 0; i < 15; i++) sum += frame[i];
        return (byte) sum;
    }

    public static boolean matches(byte[] frame, int opcode) {
        return frame.length == 16 && (frame[0] & 0x7f) == opcode && frame[15] == checksum(frame);
    }

    /** Call after matches(). Negative means a normal reply. */
    public static int errorCode(byte[] frame) {
        return frame[0] < 0 ? frame[1] & 255 : -1;
    }

    public static byte[] clock(ZonedDateTime now) {
        return command(1, bcd(now.getYear() % 100), bcd(now.getMonthValue()), bcd(now.getDayOfMonth()),
                bcd(now.getHour()), bcd(now.getMinute()), bcd(now.getSecond()), 0);
    }

    static byte bcd(int value) {
        return (byte) ((value / 10 << 4) | (value % 10));
    }

    public static byte[] historyRequest(int opcode, LocalDate today, int dayOffset) {
        switch (opcode) {
            case 21:
                // The ring encodes its local wall clock as if the time zone were UTC.
                long seconds = today.minusDays(dayOffset).toEpochDay() * 86_400L;
                return command(opcode, (int) seconds, (int) (seconds >> 8),
                        (int) (seconds >> 16), (int) (seconds >> 24));
            case 55:
            case 57:
                return command(opcode, dayOffset);
            case 67:
                return command(opcode, dayOffset, 15, 0, 95, 1);
            default:
                throw new IllegalArgumentException("Unknown history opcode " + opcode);
        }
    }

    public static byte[] serialRequest(int action, int days) {
        switch (action) {
            case 39:
                // QRing-compatible sleep uses 0 for today and 0xff for all retained records.
                return envelope(action, new byte[]{(byte) (days >= 7 ? 0xff : days - 1), 1});
            case 37:
            case 42:
                // Match the verified companion request. These firmware versions return
                // their available history stream and the multi-frame collector applies the date.
                return envelope(action, new byte[]{3});
            default: throw new IllegalArgumentException("Unknown serial action " + action);
        }
    }

    static byte[] envelope(int action, byte[] data) {
        byte[] frame = new byte[data.length + 6];
        frame[0] = (byte) 0xbc;
        frame[1] = (byte) action;
        frame[2] = (byte) data.length;
        frame[3] = (byte) (data.length >> 8);
        System.arraycopy(data, 0, frame, 6, data.length);
        int crc = serialCrc(frame);
        frame[4] = (byte) crc;
        frame[5] = (byte) (crc >> 8);
        return frame;
    }

    static int serialCrc(byte[] frame) {
        int crc = 0xffff;
        for (int i = 6; i < frame.length; i++) {
            crc ^= frame[i] & 255;
            for (int bit = 0; bit < 8; bit++)
                crc = (crc >>> 1) ^ ((crc & 1) == 1 ? 0xa001 : 0);
        }
        return crc;
    }

    static int le16(byte[] frame, int pos) {
        return (frame[pos] & 255) | ((frame[pos + 1] & 255) << 8);
    }

    public static int battery(byte[] frame) {
        requireReply(frame, 3);
        int percent = frame[1] & 255;
        if (percent > 100) throw new IllegalArgumentException("Invalid battery percentage " + percent);
        return percent;
    }

    public static int todaySteps(byte[] frame) {
        requireReply(frame, 72);
        return ((frame[1] & 255) << 16) | ((frame[2] & 255) << 8) | (frame[3] & 255);
    }
    /** One short SMS-style notification, matching the companion's verified empty-text packet. */
    public static byte[] shortVibration() {
        return command(114, 1, 1, 1, 'M', 's', 'g');
    }

    static void requireReply(byte[] frame, int opcode) {
        if (!matches(frame, opcode)) throw new IllegalArgumentException("Invalid frame for opcode " + opcode);
        if (errorCode(frame) >= 0) throw new IllegalArgumentException("Ring error " + errorCode(frame));
    }
}
