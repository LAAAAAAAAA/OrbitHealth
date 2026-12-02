package io.github.xleaptic;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.InsertRecordsResponse;
import android.health.connect.RecordIdFilter;
import android.health.connect.datatypes.*;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.units.Percentage;
import android.os.OutcomeReceiver;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.xleaptic.protocol.Sample;

@TargetApi(34)
final class HealthExport {
    private static final String[] METRICS = {Sample.HEART_RATE, Sample.STEPS, Sample.SPO2, Sample.SLEEP};
    private static final String[] PERMISSIONS = {"android.permission.health.WRITE_HEART_RATE",
            "android.permission.health.WRITE_STEPS", "android.permission.health.WRITE_OXYGEN_SATURATION",
            "android.permission.health.WRITE_SLEEP"};
    private static final int BATCH = 500;

    enum State { DONE, PARTIAL, BLOCKED, RETRY, FAILED, STOPPED }

    static final class Result {
        final State state;
        final String message;

        final int written;

        Result(State state, String message) { this(state, message, 0); }

        Result(State state, String message, int written) {
            this.state = state;
            this.message = message;
            this.written = written;
        }
    }

    static boolean available(Context context) {
        return context.getSystemService(HealthConnectManager.class) != null;
    }

    static List<String> permissions(DayLog day) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < METRICS.length; i++)
            if (day == null || !day.get(METRICS[i]).isEmpty()) list.add(PERMISSIONS[i]);
        return list;
    }

    private static String clientId(String ring, String id) {
        String source = UUID.nameUUIDFromBytes(ring.getBytes(StandardCharsets.US_ASCII)).toString();
        return source + "/" + id;
    }

    private static Metadata metadata(String ring, String id, long version) {
        return new Metadata.Builder().setClientRecordId(clientId(ring, id)).setClientRecordVersion(version)
                .setDevice(new Device.Builder().setManufacturer("Leaptic").build())
                .setRecordingMethod(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED).build();
    }

    static Result write(Context context, String ring, DayLog day, long version, int alreadyWritten, BooleanSupplier allowed) {
        try {
            HealthConnectManager manager = context.getSystemService(HealthConnectManager.class);
            if (manager == null) return new Result(State.BLOCKED, "此设备未提供 Health Connect");
            List<Record> records = new ArrayList<>();
            Set<Long> sessions = new HashSet<>();
            boolean skipped = false;
            int written = 0;
            boolean sleepAllowed = false;
            for (int i = 0; i < METRICS.length; i++) {
                String metric = METRICS[i];
                List<Sample> values = day.get(metric);
                if (values.isEmpty() || (alreadyWritten & (1 << i)) != 0) continue;
                if (context.checkSelfPermission(PERMISSIONS[i]) != PackageManager.PERMISSION_GRANTED) {
                    skipped = true;
                    continue;
                }
                written |= 1 << i;
                if (metric.equals(Sample.HEART_RATE)) {
                    List<HeartRateRecord.HeartRateSample> points = new ArrayList<>();
                    for (Sample s : values) points.add(new HeartRateRecord.HeartRateSample(
                            Math.round(s.value), Instant.ofEpochMilli(s.startMillis)));
                    records.add(new HeartRateRecord.Builder(metadata(ring, metric + "/" + day.date, version),
                            points.get(0).getTime(), points.get(points.size() - 1).getTime().plusMillis(1), points).build());
                } else if (metric.equals(Sample.SLEEP)) {
                    sleepAllowed = true;
                    addSleep(records, sessions, ring, version, values);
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
            if (records.isEmpty()) return skipped ? new Result(State.BLOCKED, "请授予 Health Connect 写入权限")
                    : new Result(State.DONE, "当天没有可写入 Health Connect 的记录");
            for (int i = 0; i < records.size(); i += BATCH) {
                if (!allowed.getAsBoolean()) return stopped();
                List<Record> chunk = records.subList(i, Math.min(i + BATCH, records.size()));
                HealthExport.<InsertRecordsResponse>await(callback -> manager.insertRecords(chunk, Runnable::run, callback));
            }
            if (sleepAllowed) {
                // All previous session starts come from saved stage starts, including v1 manual exports.
                List<RecordIdFilter> stale = new ArrayList<>();
                for (long start : day.sleepStarts) if (!sessions.contains(start))
                    stale.add(RecordIdFilter.fromClientRecordId(SleepSessionRecord.class, clientId(ring, "sleep/" + start)));
                for (int i = 0; i < stale.size(); i += BATCH) {
                    if (!allowed.getAsBoolean()) return stopped();
                    List<RecordIdFilter> chunk = stale.subList(i, Math.min(i + BATCH, stale.size()));
                    HealthExport.<Void>await(callback -> manager.deleteRecords(chunk, Runnable::run, callback));
                }
            }
            String message = "已写入 " + records.size() + " 条 Health Connect 记录";
            return skipped ? new Result(State.PARTIAL, message + "，其余类型未获授权", written) : new Result(State.DONE, message, written);
        } catch (SecurityException e) {
            return new Result(State.BLOCKED, "请检查 Health Connect 写入权限");
        } catch (HealthConnectException e) {
            int code = e.getErrorCode();
            if (code == HealthConnectException.ERROR_SECURITY)
                return new Result(State.BLOCKED, "请检查 Health Connect 写入权限");
            State state = code == HealthConnectException.ERROR_INVALID_ARGUMENT
                    || code == HealthConnectException.ERROR_UNSUPPORTED_OPERATION ? State.FAILED : State.RETRY;
            return new Result(state, "Health Connect 写入失败（" + code + "）");
        } catch (TimeoutException e) {
            return new Result(State.RETRY, "等待 Health Connect 响应超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return stopped();
        } catch (RuntimeException e) {
            return new Result(State.FAILED, "无法写入 Health Connect（" + e.getClass().getSimpleName() + "）");
        }
    }

    private static Result stopped() { return new Result(State.STOPPED, "已停止后台写入"); }

    private static <T> void await(Consumer<OutcomeReceiver<T, HealthConnectException>> request)
            throws InterruptedException, TimeoutException {
        CompletableFuture<T> result = new CompletableFuture<>();
        request.accept(new OutcomeReceiver<T, HealthConnectException>() {
            @Override public void onResult(T value) { result.complete(value); }
            @Override public void onError(HealthConnectException error) { result.completeExceptionally(error); }
        });
        try {
            result.get(25, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (HealthConnectException) e.getCause();
        }
    }

    private static void addSleep(List<Record> records, Set<Long> sessions, String ring, long version, List<Sample> sleep) {
        for (int i = 0; i < sleep.size();) {
            Instant start = Instant.ofEpochMilli(sleep.get(i).startMillis);
            sessions.add(start.toEpochMilli());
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
