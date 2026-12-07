package io.github.xleaptic.protocol;

/** Backward-compatible heart-rate facade over the verified manual measurement protocol. */
public final class RealTimeHeartRate {
    private RealTimeHeartRate() { }
    public static byte[] start() { return ManualMeasurement.start(ManualMeasurement.Metric.HEART_RATE); }
    public static byte[] stop() { return ManualMeasurement.stop(ManualMeasurement.Metric.HEART_RATE, 0); }
    public static Integer bpm(byte[] frame) {
        ManualMeasurement.Reading reading = ManualMeasurement.parse(frame);
        return reading != null && reading.metric == ManualMeasurement.Metric.HEART_RATE && reading.valid
                ? (int) reading.value : null;
    }
    public static boolean isFrame(byte[] frame) { return RingProtocol.matches(frame, 105); }
}
