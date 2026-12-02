package io.github.xleaptic;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.InsertRecordsResponse;
import android.health.connect.datatypes.*;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.units.Percentage;
import android.os.OutcomeReceiver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import io.github.xleaptic.protocol.Sample;

@TargetApi(34)
final class HealthExport {
    private static final String[] METRICS = {Sample.HEART_RATE, Sample.STEPS, Sample.SPO2, Sample.SLEEP};
    private static final String[] PERMISSIONS = {"android.permission.health.WRITE_HEART_RATE",
            "android.permission.health.WRITE_STEPS", "android.permission.health.WRITE_OXYGEN_SATURATION",
            "android.permission.health.WRITE_SLEEP"};

    static List<String> permissions(DayLog day) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < METRICS.length; i++) if (!day.get(METRICS[i]).isEmpty()) list.add(PERMISSIONS[i]);
        return list;
    }

    private static Metadata metadata(String ring, String id, long version) {
        String source = UUID.nameUUIDFromBytes(ring.getBytes(StandardCharsets.US_ASCII)).toString();
        return new Metadata.Builder().setClientRecordId(source + "/" + id).setClientRecordVersion(version)
                .setDevice(new Device.Builder().setManufacturer("Leaptic").build())
                .setRecordingMethod(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED).build();
    }

    static void write(Context context, String ring, DayLog day, Consumer<String> done) {
        HealthConnectManager manager = context.getSystemService(HealthConnectManager.class);
        if (manager == null) { done.accept("此设备未提供 Health Connect"); return; }
        long version = System.currentTimeMillis();
        List<Record> records = new ArrayList<>();
        boolean skipped = false;
        for (int i = 0; i < METRICS.length; i++) {
            String metric = METRICS[i];
            List<Sample> values = day.get(metric);
            if (values.isEmpty()) continue;
            if (context.checkSelfPermission(PERMISSIONS[i]) != PackageManager.PERMISSION_GRANTED) {
                skipped = true;
                continue;
            }
            if (metric.equals(Sample.HEART_RATE)) {
                List<HeartRateRecord.HeartRateSample> points = new ArrayList<>();
                for (Sample s : values) points.add(new HeartRateRecord.HeartRateSample(
                        Math.round(s.value), Instant.ofEpochMilli(s.startMillis)));
                records.add(new HeartRateRecord.Builder(metadata(ring, metric + "/" + day.date, version),
                        points.get(0).getTime(), points.get(points.size()-1).getTime().plusMillis(1), points).build());
            } else if (metric.equals(Sample.SLEEP)) {
                addSleep(records, ring, version, values);
            } else {
                for (Sample s : values) {
                    Instant start = Instant.ofEpochMilli(s.startMillis);
                    Metadata meta = metadata(ring, metric + "/" + s.startMillis, version);
                    if (metric.equals(Sample.STEPS)) {
                        records.add(new StepsRecord.Builder(meta, start, Instant.ofEpochMilli(s.endMillis),
                                Math.round(s.value)).build());
                    } else {
                        records.add(new OxygenSaturationRecord.Builder(meta, start, Percentage.fromValue(s.value)).build());
                    }
                }
            }
        }
        if (records.isEmpty()) { done.accept("没有已获授权的可写记录"); return; }
        String suffix = skipped ? "，其余类型未获授权" : "";
        manager.insertRecords(records, context.getMainExecutor(), new OutcomeReceiver<InsertRecordsResponse, HealthConnectException>() {
            @Override public void onResult(InsertRecordsResponse result) {
                done.accept("已写入 " + records.size() + " 条 Health Connect 记录" + suffix);
            }
            @Override public void onError(HealthConnectException error) {
                done.accept("Health Connect 写入失败（" + error.getErrorCode() + "） " + error.getMessage());
            }
        });
    }

    private static void addSleep(List<Record> records, String ring, long version, List<Sample> sleep) {
        for (int i = 0; i < sleep.size();) {
            Instant start = Instant.ofEpochMilli(sleep.get(i).startMillis);
            Instant end;
            List<SleepSessionRecord.Stage> stages = new ArrayList<>();
            do {
                Sample s = sleep.get(i++);
                end = Instant.ofEpochMilli(s.endMillis);
                int type;
                switch ((int) s.value) {
                    case 2: type = SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_LIGHT; break;
                    case 3: type = SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_DEEP; break;
                    case 4: type = SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_REM; break;
                    case 5: type = SleepSessionRecord.StageType.STAGE_TYPE_AWAKE; break;
                    default: type = SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING;
                }
                stages.add(new SleepSessionRecord.Stage(Instant.ofEpochMilli(s.startMillis), end, type));
            } while (i < sleep.size() && sleep.get(i).startMillis == end.toEpochMilli());
            records.add(new SleepSessionRecord.Builder(metadata(ring, "sleep/" + start.toEpochMilli(), version), start, end)
                    .setStages(stages).build());
        }
    }
}
