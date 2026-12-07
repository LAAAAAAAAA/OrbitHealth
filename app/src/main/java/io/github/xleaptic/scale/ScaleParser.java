package io.github.xleaptic.scale;

import java.util.Locale;

/** Decoder for the Bluetooth Body Composition Service (0x181B) used by Mi Body Composition Scale 2. */
public final class ScaleParser {
    private ScaleParser() { }

    public static final class Reading {
        public final double weightKg;
        public final Integer impedanceOhm;
        public final boolean stabilized, weightRemoved;

        Reading(double weightKg, Integer impedanceOhm, boolean stabilized, boolean weightRemoved) {
            this.weightKg = weightKg;
            this.impedanceOhm = impedanceOhm;
            this.stabilized = stabilized;
            this.weightRemoved = weightRemoved;
        }

        public boolean validWeight() { return weightKg >= 20 && weightKg <= 300; }
        /** A stable weight alone is only an intermediate result; keep listening for impedance. */
        public boolean complete() {
            return stabilized && validWeight() && !weightRemoved && impedanceOhm != null;
        }
        public String weight() { return String.format(Locale.CHINA, "%.2f", weightKg); }
    }

    /**
     * Xiaomi's scale broadcasts measurements without a GATT connection. Two observed frame
     * layouts are supported: the 13-byte MIBFS frame with timestamp, and the 14-byte variant.
     */
    public static Reading parse(byte[] data) {
        if (data == null || data.length < 13) return null;
        boolean mibfs13 = data.length == 13;
        int unit = data[0] & 0x0f;
        if (!mibfs13 && (unit < 1 || unit > 3)) return null;
        int controls = data[1] & 0xff;
        boolean removed = (controls & 0x80) != 0;
        boolean stabilized = (controls & 0x20) != 0 && !removed;
        // MIBFS: impedance 9–10, weight 11–12. Other variant: impedance 10–11, weight 12–13.
        int impedanceOffset = mibfs13 ? 9 : 10;
        int weightOffset = mibfs13 ? 11 : 12;
        int rawWeight = littleEndian(data, weightOffset);
        boolean pounds = mibfs13 ? (data[0] & 0x01) != 0 : unit == 3;
        double kilograms = pounds ? rawWeight * 0.01 * 0.45359237 : rawWeight * 0.005;
        kilograms = Math.round(kilograms * 100.0) / 100.0;
        int rawImpedance = littleEndian(data, impedanceOffset);
        Integer impedance = (controls & 0x02) != 0 && rawImpedance > 0 && rawImpedance <= 3000
                ? rawImpedance : null;
        return new Reading(kilograms, impedance, stabilized, removed);
    }

    private static int littleEndian(byte[] data, int offset) {
        return (data[offset] & 0xff) | (data[offset + 1] & 0xff) << 8;
    }
}
