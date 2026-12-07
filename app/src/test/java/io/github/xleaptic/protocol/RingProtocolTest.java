package io.github.xleaptic.protocol;

import static org.junit.Assert.*;

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RingProtocolTest {
    private static final ZonedDateTime ANCHOR = ZonedDateTime.parse("2026-12-03T12:34:56+08:00[Asia/Shanghai]");

    @Test public void encodesWallClockAndDeviceEpoch() {
        byte[] clock = RingProtocol.clock(ANCHOR);
        assertArrayEquals(new byte[]{1, 0x26, 0x12, 3, 0x12, 0x34, 0x56, 0}, Arrays.copyOf(clock, 8));
        assertEquals((byte) 0xd8, clock[15]);
        byte[] hr = RingProtocol.historyRequest(21, ANCHOR.toLocalDate(), 1);
        assertArrayEquals(new byte[]{21, (byte) 0x80, 0x5f, 0x0f, 0x6b}, Arrays.copyOf(hr, 5));
        assertArrayEquals(RingProtocol.envelope(39, new byte[]{(byte) 0xff, 1}),
                RingProtocol.serialRequest(39, 7));
        assertArrayEquals(RingProtocol.envelope(39, new byte[]{0, 1}), RingProtocol.serialRequest(39, 1));
    }

    @Test public void legacyTemperatureAndOxygenUseVerifiedHistoryRequest() {
        assertArrayEquals(RingProtocol.envelope(37, new byte[]{3}), RingProtocol.serialRequest(37, 1));
        assertArrayEquals(RingProtocol.envelope(42, new byte[]{3}), RingProtocol.serialRequest(42, 1));
    }

    @Test public void shortReminderIsSingleNotificationNotFindDevice() {
        assertArrayEquals(RingProtocol.command(114, 1, 1, 1, 'M', 's', 'g'), RingProtocol.shortVibration());
    }

    @Test public void singleRepliesFilterCorruptionAndSeparateDeviceErrors() {
        byte[] battery = RingProtocol.command(3, 76, 1);
        assertEquals(76, RingProtocol.battery(battery));
        assertEquals(-1, RingProtocol.errorCode(battery));
        battery[4] ^= 1;
        assertFalse(RingProtocol.matches(battery, 3));
        byte[] error = RingProtocol.command(0x83, 6);
        assertTrue(RingProtocol.matches(error, 3));
        assertEquals(6, RingProtocol.errorCode(error));
        assertEquals(4660, RingProtocol.todaySteps(RingProtocol.command(72, 0, 0x12, 0x34)));
    }

    @Test public void heartRateAnchorsToFirstDeviceTimeAndFinishesOnFirstDataPage() {
        HistoryReply hr = new HistoryReply(21, 1, ANCHOR);
        assertFalse(hr.accept(RingProtocol.command(21, 0, 2, 10)));
        // 00:20 in the ring's local-wall-clock epoch.
        assertTrue(hr.accept(RingProtocol.command(21, 1, 0x30, 0x64, 0x0f, 0x6b, 67, 0, 71)));
        assertEquals(2, hr.samples.size());
        assertSample(hr.samples.get(0), Sample.HEART_RATE, 1, 20, 67);
        assertSample(hr.samples.get(1), Sample.HEART_RATE, 1, 40, 71);
    }

    @Test public void missingPageCannotShiftSamplesOntoEarlierTimes() {
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR);
        pressure.accept(RingProtocol.command(55, 0, 4, 5));
        pressure.accept(RingProtocol.command(55, 1, 0, 30));
        assertThrows(IllegalArgumentException.class, () -> pressure.accept(RingProtocol.command(55, 3, 60)));
        assertTrue(pressure.samples.isEmpty());
    }

    @Test public void pressureExcludesMissingSlotsAndFutureSamples() {
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR.withHour(1).withMinute(0));
        pressure.accept(RingProtocol.command(55, 0, 2, 30));
        assertTrue(pressure.accept(RingProtocol.command(55, 1, 0, 31, 0, 32, 33)));
        assertEquals(2, pressure.samples.size());
        assertSample(pressure.samples.get(1), Sample.PRESSURE, 0, 60, 32);
    }

    @Test public void hrvPairsCarryAcrossPacketAndRespectInterval() {
        HistoryReply hrv = new HistoryReply(57, 1, ANCHOR);
        hrv.accept(RingProtocol.command(57, 0, 4, 5, 1));
        hrv.accept(RingProtocol.command(57, 1, 1, 52, 0, 0, 53));
        hrv.accept(RingProtocol.command(57, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 43));
        assertTrue(hrv.accept(RingProtocol.command(57, 3, 0)));
        assertEquals(3, hrv.samples.size());
        assertSample(hrv.samples.get(2), Sample.HRV, 1, 60, 43);
    }

    @Test public void hrvAlsoSupportsSingleByteFormat() {
        HistoryReply hrv = new HistoryReply(57, 1, ANCHOR);
        hrv.accept(RingProtocol.command(57, 0, 2, 30, 1));
        hrv.accept(RingProtocol.command(57, 1, 1, 49, 50, 51, 52));
        assertEquals(4, hrv.samples.size());
        assertSample(hrv.samples.get(3), Sample.HRV, 1, 90, 52);
    }

    @Test public void stepSegmentsUseLittleEndianCountsAndSumRepeatedIntervals() {
        HistoryReply steps = new HistoryReply(67, 1, ANCHOR);
        steps.accept(RingProtocol.command(67, 0xf0, 0, 1));
        steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 0, 2, 0, 0, 0x0a, 1));
        assertTrue(steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 1, 2, 0, 0, 2, 0)));
        assertEquals(1, steps.samples.size());
        Sample slot = steps.samples.get(0);
        assertSample(slot, Sample.STEPS, 1, 45, 268);
        assertEquals(15 * 60_000L, slot.endMillis - slot.startMillis);
    }

    @Test public void serialFramesSurviveFragmentedHeaderAndMarkerInBody() {
        byte[] temperature = RingProtocol.envelope(37, new byte[]{1, 30, (byte) 0xbc, 0, (byte) 145});
        byte[] oxygenDay = new byte[49];
        oxygenDay[0] = 2;
        oxygenDay[3] = 97;
        oxygenDay[4] = 98;
        byte[] oxygen = RingProtocol.envelope(42, oxygenDay);
        SerialHistory serial = new SerialHistory();
        assertTrue(serial.feed(Arrays.copyOf(temperature, 2)).isEmpty());
        assertTrue(serial.feed(Arrays.copyOfRange(temperature, 2, 8)).isEmpty());
        byte[] tail = new byte[temperature.length - 8 + oxygen.length];
        System.arraycopy(temperature, 8, tail, 0, temperature.length - 8);
        System.arraycopy(oxygen, 0, tail, temperature.length - 8, oxygen.length);
        List<byte[]> frames = serial.feed(tail);
        assertEquals(2, frames.size());
        List<Sample> temps = SerialHistory.decode(frames.get(0), ANCHOR);
        assertEquals(2, temps.size());
        assertSample(temps.get(0), Sample.TEMPERATURE, 1, 0, 38.8);
        assertSample(temps.get(1), Sample.TEMPERATURE, 1, 60, 34.5);
        List<Sample> oxygenSamples = SerialHistory.decode(frames.get(1), ANCHOR);
        assertEquals(1, oxygenSamples.size());
        assertSample(oxygenSamples.get(0), Sample.SPO2, 2, 60, 97);
        temperature[4] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> serial.feed(temperature));
    }

    @Test public void nightSleepUsesWakeTimeMinusStageDurations() {
        // 06:00–08:00: light 30, deep 60, REM 20 and awake 10 minutes.
        byte[] payload = {1, 0, 12, 0x68, 1, (byte) 0xe0, 1,
                2, 30, 3, 60, 4, 20, 5, 10};
        List<Sample> stages = SerialHistory.decode(RingProtocol.envelope(39, payload), ANCHOR);
        assertEquals(4, stages.size());
        assertSample(stages.get(0), Sample.SLEEP, 0, 360, 2);
        assertEquals(30 * 60_000L, stages.get(0).endMillis - stages.get(0).startMillis);
        assertEquals(stages.get(0).endMillis, stages.get(1).startMillis);
        assertEquals(60 * 60_000L, stages.get(1).endMillis - stages.get(1).startMillis);
        assertEquals(4, (int) stages.get(2).value);
        assertEquals(5, (int) stages.get(3).value);
        assertEquals(ANCHOR.toLocalDate(), stages.get(0).wakeDate);
    }

    @Test public void overnightSleepUsesRecordMidnightAndNapUsesStartMinute() {
        // Night: day-offset 1, wake 00:05, four deep + six light minutes.
        byte[] night = {1, 1, 8, (byte) 0x9b, 5, 5, 0, 3, 4, 2, 6};
        List<Sample> stages = SerialHistory.decode(RingProtocol.envelope(39, night), ANCHOR);
        assertEquals(2, stages.size());
        assertSample(stages.get(0), Sample.SLEEP, 2, 1435, 3);
        assertEquals(ANCHOR.toLocalDate().minusDays(1), stages.get(0).wakeDate);
        assertEquals(stages.get(0).endMillis, stages.get(1).startMillis);

        // Nap: 10:00 start, light 20, unclassified gap 10, deep 20.
        byte[] nap = {1, 0, 10, 0x58, 2, (byte) 0x94, 2, 2, 20, 0, 10, 3, 20};
        List<Sample> napStages = SerialHistory.decode(RingProtocol.envelope(62, nap), ANCHOR);
        assertEquals(3, napStages.size());
        assertSample(napStages.get(0), Sample.SLEEP, 0, 600, 2);
        assertEquals(0, (int) napStages.get(1).value);
        assertEquals(ANCHOR.toLocalDate(), napStages.get(0).wakeDate);
    }

    private static void assertSample(Sample sample, String metric, int dayOffset, int minute, double value) {
        long time = ANCHOR.toLocalDate().minusDays(dayOffset).atStartOfDay(ANCHOR.getZone())
                .plusMinutes(minute).toInstant().toEpochMilli();
        assertEquals(metric, sample.metric);
        assertEquals(time, sample.startMillis);
        assertEquals(value, sample.value, 0.0001);
    }
}
