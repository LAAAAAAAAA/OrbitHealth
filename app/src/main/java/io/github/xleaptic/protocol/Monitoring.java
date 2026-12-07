package io.github.xleaptic.protocol;

/** Settings in the ring, obtained with a read operation before changing one metric. */
public final class Monitoring {
    public enum Metric {
        HEART_RATE("心率", 22, "分钟"),
        HRV("心率变异性", 56, ""),
        OXYGEN("血氧", 44, "分钟"),
        PRESSURE("压力", 54, "设备单位"),
        TEMPERATURE("温度", 58, "秒");

        public final String label, unit;
        public final int opcode;

        Metric(String label, int opcode, String unit) {
            this.label = label;
            this.opcode = opcode;
            this.unit = unit;
        }

        public byte[] read() {
            return this == TEMPERATURE ? RingProtocol.command(opcode, 3, 1) : RingProtocol.command(opcode, 1);
        }

        public boolean isReply(byte[] frame, int operation) {
            if (!RingProtocol.matches(frame, opcode) || RingProtocol.errorCode(frame) >= 0) return false;
            return this == TEMPERATURE ? frame[1] == 3 && frame[2] == operation : frame[1] == operation;
        }
    }

    public final Metric metric;
    public final boolean enabled;
    /** Zero means that the firmware did not report an interval. */
    public final int interval;
    public final int minimum;
    private final byte[] reply;

    public Monitoring(Metric metric, byte[] frame) {
        if (!metric.isReply(frame, 1)) throw new IllegalArgumentException("无效的监测设置应答");
        this.metric = metric;
        reply = frame.clone();
        enabled = frame[metric == Metric.TEMPERATURE ? 3 : 2] == 1;
        switch (metric) {
            case HRV:
                interval = 0; minimum = 0; break;
            case PRESSURE:
                interval = frame[4] & 255; minimum = frame[3] & 255; break;
            case TEMPERATURE:
                interval = frame[4] & 255; minimum = 2; break;
            default:
                interval = frame[3] & 255; minimum = 1;
        }
    }

    public int maximum() { return metric == Metric.TEMPERATURE ? 120 : 255; }
    public byte[] snapshot() { return reply.clone(); }

    /** Each write changes exactly one metric. Preserve the ring's other settings for that metric. */
    public byte[] write(boolean on, int requestedInterval) {
        if (requestedInterval != interval && (minimum == 0 || requestedInterval < minimum || requestedInterval > maximum()))
            throw new IllegalArgumentException("超出设备间隔范围");
        int enabledByte = on ? 1 : 0;
        switch (metric) {
            case HEART_RATE:
                return RingProtocol.command(metric.opcode, 2, on ? 1 : 2, requestedInterval,
                        reply[4], reply[5], reply[6], reply[7]);
            case OXYGEN:
                return RingProtocol.command(metric.opcode, 2, enabledByte, requestedInterval);
            case PRESSURE:
                return RingProtocol.command(metric.opcode, 2, enabledByte, minimum, requestedInterval);
            case TEMPERATURE:
                // Its read response reports interval at [4]; the SDK writes seconds after a reserved zero.
                if (interval == requestedInterval && interval == 0)
                    return RingProtocol.command(metric.opcode, 3, 2, enabledByte, reply[4], reply[5]);
                return RingProtocol.command(metric.opcode, 3, 2, enabledByte, 0, requestedInterval);
            case HRV:
                return RingProtocol.command(metric.opcode, 2, enabledByte);
            default:
                throw new AssertionError(metric);
        }
    }
}
