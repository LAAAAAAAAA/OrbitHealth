package io.github.xleaptic.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Opcode 105/106 single-measurement session used by the Realtek/Oudmon ring family. */
public final class ManualMeasurement {
    public enum Metric {
        HEART_RATE("心率", "bpm", 6),
        SPO2("血氧", "%", 3),
        TEMPERATURE("温度", "°C", 11);
        public final String label, unit;
        public final int type;
        Metric(String label, String unit, int type) { this.label = label; this.unit = unit; this.type = type; }
    }
    public static final class Reading {
        public final Metric metric;
        public final int error, raw;
        public final double value;
        public final boolean valid;
        Reading(Metric metric, int error, int raw, double value, boolean valid) {
            this.metric = metric; this.error = error; this.raw = raw; this.value = value; this.valid = valid;
        }
    }
    private ManualMeasurement() { }
    public static byte[] start(Metric metric) {
        return metric == Metric.HEART_RATE ? RingProtocol.command(105, 6, 1)
                : RingProtocol.command(105, metric.type, 0x25);
    }
    public static byte[] stop(Metric metric, int lastRaw) {
        return metric == Metric.HEART_RATE ? RingProtocol.command(105, 6, 4)
                : RingProtocol.command(106, metric.type, metric == Metric.TEMPERATURE ? 0 : lastRaw, 0);
    }
    public static Reading parse(byte[] frame) {
        if (!RingProtocol.matches(frame, 105) || RingProtocol.errorCode(frame) >= 0) return null;
        Metric metric = fromType(frame[1] & 255);
        if (metric == null) return null;
        int error = frame[2] & 255, raw = frame[3] & 255;
        return reading(metric, error, raw);
    }
    /** Some firmware returns SpO2/temperature only in the stop acknowledgement. */
    public static Reading parseStopped(byte[] frame) {
        if (!RingProtocol.matches(frame, 106) || RingProtocol.errorCode(frame) >= 0) return null;
        Metric metric = fromType(frame[1] & 255);
        if (metric == null) return null;
        int raw = frame[2] & 255, error = frame[3] & 255;
        return reading(metric, error, raw);
    }
    private static Reading reading(Metric metric, int error, int raw) {
        double value = metric == Metric.TEMPERATURE ? 20.0 + raw / 10.0 : raw;
        boolean valid = error == 0 && (metric == Metric.SPO2 ? raw >= 1 && raw <= 100
                : metric == Metric.TEMPERATURE ? raw > 0 && value <= 45.5 : raw >= 20 && raw <= 250);
        return new Reading(metric, error, raw, value, valid);
    }
    public static Metric fromType(int type) {
        for (Metric metric : Metric.values()) if (metric.type == type) return metric;
        return null;
    }
    public static double median(List<Double> values) {
        if (values.isEmpty()) throw new IllegalArgumentException("No valid measurement samples");
        List<Double> sorted = new ArrayList<>(values); Collections.sort(sorted);
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 0 ? (sorted.get(middle - 1) + sorted.get(middle)) / 2.0
                : sorted.get(middle);
    }
}
