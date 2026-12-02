package io.github.xleaptic.protocol;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Collects one complete command reply before exposing its samples. */
public final class HistoryReply {
    private final int opcode;
    private final int dayOffset;
    private final ZonedDateTime anchor;
    private final LocalDate date;
    private final ByteArrayOutputStream data = new ByteArrayOutputStream();
    private final int[] stepCounts = new int[96];
    public final List<Sample> samples = new ArrayList<>();
    private int nextIndex;
    private int count;
    private int interval;
    private int firstMinute;
    private boolean paired;
    private boolean finished;

    public HistoryReply(int opcode, int dayOffset, ZonedDateTime anchor) {
        if (opcode != 21 && opcode != 55 && opcode != 57 && opcode != 67)
            throw new IllegalArgumentException("Unknown history opcode " + opcode);
        this.opcode = opcode;
        this.dayOffset = dayOffset;
        this.anchor = anchor;
        this.date = anchor.toLocalDate().minusDays(dayOffset);
    }

    public boolean accept(byte[] frame) {
        if (finished) return true;
        if (!RingProtocol.matches(frame, opcode)) return false;
        RingProtocol.requireReply(frame, opcode);
        int index = frame[1] & 255;
        if (index == 255) return finish();
        if (opcode == 67) return acceptSteps(frame);
        if (index != nextIndex) throw new IllegalArgumentException("Unexpected history packet " + index);
        nextIndex++;
        if (index == 0) {
            count = frame[2] & 255;
            interval = frame[3] & 255;
            if (opcode == 57) interval = frame[4] == 0 ? 60 : Math.max(1, interval / 5) * 5;
            if (opcode == 55 && interval == 0) interval = 30;
            if (count <= 1) return finish();
            if (interval == 0) throw new IllegalArgumentException("Missing sampling interval");
            return false;
        }

        int from = 2;
        if (index == 1) {
            if (opcode == 21) {
                long seconds = RingProtocol.le16(frame, 2) | ((long) RingProtocol.le16(frame, 4) << 16);
                LocalDateTime local = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC);
                if (!date.equals(local.toLocalDate())) throw new IllegalArgumentException("Heart rate date mismatch");
                firstMinute = (local.getHour() * 60 + local.getMinute()) / interval * interval;
                from = 6;
            } else {
                if ((frame[2] & 255) != dayOffset) throw new IllegalArgumentException("History day mismatch");
                from = 3;
                if (opcode == 57) paired = hasHrvPairs(frame, from);
            }
        }
        data.write(frame, from, 15 - from);
        return index == count - 1 && finish();
    }

    // Older firmware pads either side of an HRV sample with zero. Detect the format
    // on the first data packet and decode the byte stream across notification boundaries.
    private static boolean hasHrvPairs(byte[] frame, int from) {
        int pairsWithTwoValues = 0;
        for (int i = from; i + 1 < 15; i += 2) {
            if (frame[i] != 0 && frame[i + 1] != 0) pairsWithTwoValues++;
        }
        return pairsWithTwoValues <= 1;
    }

    private boolean acceptSteps(byte[] frame) {
        if ((frame[1] & 255) == 0xf0) return false;
        int index = frame[5] & 255;
        if (index != nextIndex++) throw new IllegalArgumentException("Unexpected steps packet " + index);
        int slot = frame[4] & 255;
        if (slot >= stepCounts.length) throw new IllegalArgumentException("Invalid steps slot " + slot);
        if (frame[1] != RingProtocol.bcd(date.getYear() % 100) || frame[2] != RingProtocol.bcd(date.getMonthValue())
                || frame[3] != RingProtocol.bcd(date.getDayOfMonth())) throw new IllegalArgumentException("Steps date mismatch");
        stepCounts[slot] += RingProtocol.le16(frame, 9);
        return index == (frame[6] & 255) - 1 && finish();
    }

    private boolean finish() {
        if (opcode == 67) {
            for (int i = 0; i < stepCounts.length; i++) add(Sample.STEPS, i * 15, 15, stepCounts[i]);
        } else {
            String metric = opcode == 21 ? Sample.HEART_RATE : opcode == 55 ? Sample.PRESSURE : Sample.HRV;
            byte[] stream = data.toByteArray();
            int width = paired ? 2 : 1;
            for (int i = 0; i + width <= stream.length; i += width) {
                int value = stream[i] & 255;
                if (paired && stream[i + 1] != 0) value = value == 0 ? stream[i + 1] & 255 : 0;
                add(metric, firstMinute + (i / width) * interval, 0, value);
            }
        }
        finished = true;
        return true;
    }

    private void add(String metric, int minute, int duration, int value) {
        if (value == 0 || minute >= 1440) return;
        long start = date.atStartOfDay().plusMinutes(minute).atZone(anchor.getZone()).toInstant().toEpochMilli();
        long now = anchor.toInstant().toEpochMilli();
        if (start > now) return;
        long end = Math.min(start + duration * 60_000L, now);
        if (duration > 0 && end == start) return;
        samples.add(new Sample(metric, start, end, value));
    }
}
