package io.github.xleaptic.protocol;

import java.time.LocalDate;

/** Point measurements use the same instant for both bounds. */
public final class Sample {
    public static final String HEART_RATE = "heart_rate";
    public static final String HRV = "hrv";
    public static final String PRESSURE = "pressure";
    public static final String STEPS = "steps";
    public static final String STEPS_TOTAL = "steps_total";
    public static final String SPO2 = "spo2";
    public static final String TEMPERATURE = "temperature";
    public static final String SLEEP = "sleep";

    public final String metric;
    public final long startMillis;
    public final long endMillis;
    public final double value;
    /** Sleep stages from one night share the date on which the wearer woke up. */
    public final LocalDate wakeDate;

    public Sample(String metric, long startMillis, long endMillis, double value) {
        this(metric, startMillis, endMillis, value, null);
    }

    public Sample(String metric, long startMillis, long endMillis, double value, LocalDate wakeDate) {
        this.metric = metric;
        this.startMillis = startMillis;
        this.endMillis = endMillis;
        this.value = value;
        this.wakeDate = wakeDate;
    }
}
