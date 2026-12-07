package io.github.xleaptic.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import io.github.xleaptic.RingHandoff;
import io.github.xleaptic.protocol.DeviceCommands;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import io.github.xleaptic.protocol.AlarmTable;
import io.github.xleaptic.protocol.HistoryReply;
import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.ManualMeasurement;
import io.github.xleaptic.protocol.Monitoring.Metric;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.RingTouch;
import io.github.xleaptic.protocol.RealTimeHeartRate;
import io.github.xleaptic.protocol.RingProtocol;
import io.github.xleaptic.protocol.Sample;
import io.github.xleaptic.protocol.SerialHistory;

/** BLE session. Public calls and listener callbacks run on the main thread. */
public final class RingClient {
    public enum State { IDLE, SCANNING, CONNECTING, READY, SYNCING }
    public enum Source { CONNECTED, BONDED, ADVERTISEMENT }
    public enum Match { LAST_USED, COMMAND_SERVICE, NAME, UNKNOWN }

    public static final class Discovery {
        private static final Pattern RING_NAME = Pattern.compile("(?:^|[^a-z])(?:smart)?ring(?:$|[^a-z])");
        public final String address, name;
        public final Source source;
        public final Match match;
        public final boolean connectable;
        public final Integer rssi;

        Discovery(String address, String name, Source source, Match match, boolean connectable, Integer rssi) {
            this.address = address;
            this.name = name == null ? "" : name;
            this.source = source;
            this.match = match;
            this.connectable = connectable;
            this.rssi = rssi;
        }

        static Match identify(String address, String savedAddress, String name, boolean hasCommandService) {
            if (address.equalsIgnoreCase(savedAddress)) return Match.LAST_USED;
            if (hasCommandService) return Match.COMMAND_SERVICE;
            if (name != null) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("leaptic") || lower.contains("oudmon") || lower.contains("戒指")
                        || RING_NAME.matcher(lower).find()) return Match.NAME;
            }
            return Match.UNKNOWN;
        }

        /** Combine system and advertising evidence for the same address during one scan. */
        public Discovery merge(Discovery newer) {
            Source bestSource = source.compareTo(newer.source) <= 0 ? source : newer.source;
            Match bestMatch = match.compareTo(newer.match) <= 0 ? match : newer.match;
            Integer latestRssi = newer.rssi == null ? rssi : newer.rssi;
            // Only adverts carry RSSI. A bonded device can be tried until an advert gives us evidence.
            boolean canConnect = bestSource == Source.CONNECTED || latestRssi == null
                    || (rssi != null && connectable) || (newer.rssi != null && newer.connectable);
            String bestName = newer.name.isEmpty() ? name : newer.name;
            return new Discovery(address, bestName, bestSource, bestMatch, canConnect, latestRssi);
        }
    }

    public interface Listener {
        void onState(State state, String detail);
        void onDevice(Discovery device);
        void onBattery(int percent);
        default void onGesture(Gesture gesture) {}
        default void onRealTimeHeartRate(int bpm) {}
        default void onRealTimeState(String detail) {}
        default void onManualMeasurement(ManualMeasurement.Metric metric, double value) {}
        default void onManualMeasurementState(ManualMeasurement.Metric metric, String detail) {}
        void onSyncResult(List<Sample> samples, boolean complete, String detail);
    }

    private interface Response {
        boolean accept(byte[] data);
    }

    private static final class Request {
        final String label;
        final boolean serial;
        final byte[] packet;
        final int timeoutMs;
        final Response response;

        Request(String label, boolean serial, byte[] packet, int timeoutMs, Response response) {
            this.label = label;
            this.serial = serial;
            this.packet = packet;
            this.timeoutMs = timeoutMs;
            this.response = response;
        }
    }

    private final Listener listener;
    private Runnable stopWatchingHandoff;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GattLink link;
    private final ArrayDeque<Request> queue = new ArrayDeque<>();
    private final ArrayList<String> failures = new ArrayList<>();
    private final Runnable timeout = this::onTimeout;
    private State state = State.IDLE;
    private Request active;
    private boolean writeDone, responseDone, todayHasSteps;
    private ArrayList<Sample> collected;
    private String success;
    private Runnable afterBatch;
    private BooleanSupplier keepSyncing;
    private Runnable onBatchAborted;
    private long connectionId;
    private boolean alarmSlotsRejected;
    private final RingTouch touch = new RingTouch();
    // 0=off, 1=start write in flight, 2=streaming, 3=stopping/awaiting final result.
    private int realTimeMode, lastMeasurementRaw;
    private ManualMeasurement.Metric realTimeMetric;
    private boolean stopRequested;
    private final Runnable measurementStopTimeout = () -> finishMeasurementStop("未收到测量结果，请重新测量");
    private final Runnable finishTaps = this::flushTaps;
    private Request quietRequest;
    private final Runnable serialQuiet = () -> {
        if (active != null && active == quietRequest && !responseDone) finishReply(null);
    };

    private void flushTaps() { touch.flush(listener::onGesture); }

    public RingClient(Context context, Listener listener) {
        this.listener = listener;
        link = new GattLink(context, main, this);
    }

    private void status(State next, String detail) {
        state = next;
        listener.onState(next, detail);
    }

    public void scan(String savedAddress, boolean scanNearby) {
        if (state == State.SYNCING) return;
        try {
            link.scan(savedAddress, scanNearby);
            if (scanNearby) status(State.SCANNING, "正在扫描附近设备");
            else status(State.IDLE, "已检查系统已连接和已配对的戒指");
        } catch (SecurityException ex) {
            abort("请允许蓝牙扫描和连接权限");
        } catch (IllegalStateException ex) {
            abort(ex.getMessage());
        }
    }

    /** Called once for a short-lived background sync or alarm client, on the main thread. */
    public void connectInBackground(Context context, String address) {
        if (RingHandoff.isPaused(context, address)) {
            idle(RingHandoff.PAUSED_MESSAGE);
            return;
        }
        stopWatchingHandoff = RingHandoff.onPause(context, address, () -> abort(RingHandoff.PAUSED_MESSAGE));
        connect(address);
    }

    public void connect(String address) {
        if (state == State.SYNCING) return;
        clearPendingGestures();
        try {
            link.connect(address);
            status(State.CONNECTING, "正在连接并订阅戒指通知");
        } catch (SecurityException ex) {
            abort("请允许蓝牙连接权限");
        } catch (IllegalArgumentException ex) {
            abort("蓝牙设备地址无效，请重新扫描");
        } catch (IllegalStateException ex) {
            abort(ex.getMessage());
        }
    }

    public void disconnect() {
        abort("已断开连接");
    }

    public void close() {
        disconnect();
    }

    void found(Discovery device) {
        listener.onDevice(device);
    }

    void ready() {
        alarmSlotsRejected = false;
        connectionId++;
        status(State.READY, link.hasSerial() ? "戒指已连接" : "戒指已连接，睡眠、血氧和体温通道不可用");
    }

    private void abort(String detail) {
        link.close();
        idle(detail);
    }

    void idle(String detail) {
        if (stopWatchingHandoff != null) {
            stopWatchingHandoff.run();
            stopWatchingHandoff = null;
        }
        ArrayList<Sample> partial = collected;
        Runnable aborted = onBatchAborted;
        clearPendingGestures();
        reset();
        status(State.IDLE, detail);
        if (aborted != null) aborted.run();
        if (partial != null) listener.onSyncResult(partial, false, "同步中断：" + detail);
    }

    public void clearPendingGestures() {
        main.removeCallbacks(finishTaps);
        touch.reset();
    }

    private void reset() {
        boolean measuring = realTimeMode != 0;
        ManualMeasurement.Metric interruptedMetric = realTimeMetric;
        realTimeMode = 0; realTimeMetric = null; lastMeasurementRaw = 0;
        stopRequested = false;
        main.removeCallbacks(timeout);
        main.removeCallbacks(measurementStopTimeout);
        main.removeCallbacks(serialQuiet); quietRequest = null;
        active = null;
        queue.clear();
        collected = null;
        failures.clear();
        todayHasSteps = false;
        afterBatch = null;
        keepSyncing = null;
        onBatchAborted = null;
        if (measuring) notifyMeasurementState(interruptedMetric, "即时测量已中断");
    }

    public void sync(int days) {
        sync(days, () -> true);
    }
    public boolean isRealTimeActive() { return realTimeMode != 0; }
    public ManualMeasurement.Metric currentMeasurement() { return realTimeMetric; }
    public boolean startRealTimeHeartRate() { return startMeasurement(ManualMeasurement.Metric.HEART_RATE); }
    public boolean startMeasurement(ManualMeasurement.Metric metric) {
        if (state != State.READY || realTimeMode != 0 || active != null) return false;
        try {
            stopRequested = false; realTimeMetric = metric; lastMeasurementRaw = 0;
            realTimeMode = 1; status(State.SYNCING, "正在启动即时" + metric.label);
            notifyMeasurementState(metric, "正在启动即时测量…");
            if (!link.write(false, ManualMeasurement.start(metric))) {
                realTimeMode = 0; realTimeMetric = null; status(State.READY, "即时测量启动失败");
                notifyMeasurementState(metric, "即时测量启动失败"); return false;
            }
            return true;
        } catch (SecurityException ex) { abort("蓝牙权限已撤销"); return false; }
    }
    public void stopRealTimeHeartRate() { stopMeasurement(); }
    public void stopMeasurement() {
        if (realTimeMode == 0 || realTimeMode == 3) return;
        if (realTimeMode == 1) {
            stopRequested = true;
            notifyMeasurementState(realTimeMetric, "正在停止即时测量…");
            return;
        }
        writeRealTimeStop();
    }
    private void writeRealTimeStop() {
        try {
            stopRequested = false;
            ManualMeasurement.Metric metric = realTimeMetric;
            realTimeMode = 3; status(State.SYNCING, "正在停止即时" + metric.label);
            if (!link.write(false, ManualMeasurement.stop(metric, lastMeasurementRaw))) {
                realTimeMode = 0; realTimeMetric = null; status(State.READY, "即时测量已停止");
                notifyMeasurementState(metric, "测量已停止");
            } else if (metric != ManualMeasurement.Metric.HEART_RATE)
                main.postDelayed(measurementStopTimeout, 6000);
        } catch (SecurityException ex) { abort("蓝牙权限已撤销"); }
    }
    private void finishMeasurementStop(String failure) {
        if (realTimeMode != 3) return;
        main.removeCallbacks(measurementStopTimeout);
        ManualMeasurement.Metric metric = realTimeMetric;
        realTimeMode = 0; realTimeMetric = null; lastMeasurementRaw = 0;
        status(State.READY, failure == null ? "即时测量已停止" : failure);
        notifyMeasurementState(metric, failure == null ? "测量已停止" : failure);
    }
    private void deliverMeasurement(ManualMeasurement.Reading reading) {
        lastMeasurementRaw = reading.raw;
        if (reading.metric == ManualMeasurement.Metric.HEART_RATE)
            listener.onRealTimeHeartRate((int) reading.value);
        else listener.onManualMeasurement(reading.metric, reading.value);
    }
    private void notifyMeasurementState(ManualMeasurement.Metric metric, String detail) {
        if (metric == null) return;
        if (metric == ManualMeasurement.Metric.HEART_RATE) listener.onRealTimeState(detail);
        else listener.onManualMeasurementState(metric, detail);
    }

    public void sync(int days, BooleanSupplier keepSyncing) {
        if (state != State.READY || realTimeMode != 0) return;
        if (days < 1 || days > 7) throw new IllegalArgumentException("days must be 1..7");
        this.keepSyncing = keepSyncing;
        ZonedDateTime now = ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        collected = new ArrayList<>();
        success = "同步完成";
        enqueue("校准时间", RingProtocol.clock(now), 3000, frame -> true);
        if (link.hasSerial()) {
            serial("读取睡眠及小睡", 39, days, now);
            serial("读取血氧", 42, days, now);
            serial("读取体温", 37, days, now);
        } else {
            failures.add("睡眠、血氧、体温（设备历史通道不可用）");
        }
        for (int offset = 0; offset < days; offset++) {
            history("心率", 21, offset, now);
            history("心率变异性", 57, offset, now);
            history("步数", 67, offset, now);
            history("压力", 55, offset, now);
        }
        enqueue("读取今日总步数", RingProtocol.command(72), 5000, frame -> {
            int count = RingProtocol.todaySteps(frame);
            collected.add(new Sample(Sample.STEPS_TOTAL,
                    today.atStartOfDay(now.getZone()).toInstant().toEpochMilli(),
                    now.toInstant().toEpochMilli(), count));
            return true;
        });
        enqueue("读取电量", RingProtocol.command(3), 5000, frame -> {
            listener.onBattery(RingProtocol.battery(frame));
            return true;
        });
        next();
    }

    private void history(String metric, int opcode, int offset, ZonedDateTime now) {
        HistoryReply decoder = new HistoryReply(opcode, offset, now);
        String day = offset == 0 ? "今天" : offset + " 天前";
        enqueue(day + " · " + metric, RingProtocol.historyRequest(opcode, now.toLocalDate(), offset),
                30000, frame -> {
                    if (!decoder.accept(frame)) return false;
                    collected.addAll(decoder.samples);
                    if (opcode == 67 && offset == 0) {
                        for (Sample sample : decoder.samples) {
                            if (sample.value > 0) todayHasSteps = true;
                        }
                    }
                    return true;
                });
    }

    private void serial(String label, int action, int days, ZonedDateTime now) {
        SerialHistory decoder = new SerialHistory();
        queue.add(new Request(label, true, RingProtocol.serialRequest(action, days), 20000, new Response() {
            boolean mainSeen, napSeen;

            @Override public boolean accept(byte[] chunk) {
                for (byte[] frame : decoder.feed(chunk)) {
                    int code = frame[1] & 255;
                    if (code != action && !(action == 39 && code == 62)) continue;
                    // Some firmware includes the latest previous-day frame even for a one-day request.
                    collected.addAll(SerialHistory.decode(frame, now));
                    mainSeen |= code == action;
                    napSeen |= code == 62;
                    if (action != 39) {
                        // Temperature can be split into several day frames. Finish after a quiet
                        // period instead of dropping every frame after the first one.
                        quietRequest = active;
                        main.removeCallbacks(serialQuiet);
                        main.postDelayed(serialQuiet, 1200);
                    }
                }
                return action == 39 && mainSeen && napSeen;
            }
        }));
    }

    public void findRing() {
        if (state != State.READY || realTimeMode != 0) return;
        success = "已发送戒指震动指令";
        enqueue("寻找戒指", RingProtocol.command(80, 0x55, 0xaa), 5000, null);
        next();
    }
    /** Queued short pulse for background reminders; completion returns the client to READY. */
    public void remindRing() {
        if (state != State.READY || realTimeMode != 0) return;
        success = "已发送戒指短震动提醒";
        enqueue("戒指短震动提醒", RingProtocol.shortVibration(), 5000, null);
        next();
    }

    /** One short notification pulse; distinct from the sustained find-ring motor command. */
    public boolean vibrateRing() {
        if (state != State.READY) return false;
        try {
            if (realTimeMode == 1 || realTimeMode == 3) return false;
            return link.write(false, RingProtocol.shortVibration());
        } catch (SecurityException ex) { abort("蓝牙权限已撤销"); return false; }
    }

    public void readBattery() {
        if (state != State.READY) return;
        success = link.hasSerial() ? "戒指已连接" : "戒指已连接，睡眠、血氧和体温通道不可用";
        enqueue("读取电量", RingProtocol.command(3), 5000, frame -> {
            listener.onBattery(RingProtocol.battery(frame));
            return true;
        });
        next();
    }

    public long readyConnection() {
        return state == State.READY ? connectionId : -1;
    }

    boolean alarmSlotsRejected() { return alarmSlotsRejected; }

    void readAlarmTable(BiConsumer<AlarmTable,Boolean> show) {
        if (state != State.READY) return;
        if (!link.hasSerial()) { show.accept(null,false); return; }
        success = "已检查戒指内置闹钟表";
        AlarmTable[] result = new AlarmTable[1];
        boolean[] answered = {false};
        queueAlarmTableRead("读取内置闹钟表", true, value -> {
            result[0] = value;
            answered[0] = true;
        });
        afterBatch = () -> show.accept(result[0],answered[0]);
        next();
    }

    private void queueAlarmTableRead(String label, boolean allowNoTable, Consumer<AlarmTable> receive) {
        SerialHistory stream = new SerialHistory();
        queue.add(new Request(label,true,AlarmTable.readRequest(),5000,chunk -> {
            for (byte[] frame : stream.feed(chunk)) {
                if ((frame[1] & 255) != AlarmTable.ACTION) continue;
                // A write acknowledgement can precede the requested readback on the same channel.
                if (frame.length >= 7 && frame[6] == 2) continue;
                AlarmTable value = AlarmTable.decode(frame);
                if (value == null && !allowNoTable) continue;
                receive.accept(value);
                return true;
            }
            return false;
        }));
    }

    void saveAlarmTable(AlarmTable displayed, AlarmTable updated) {
        if (state != State.READY) return;
        success = "内置闹钟已保存并读回核对";
        // Add write operations only after a fresh, complete snapshot matches the user's editor.
        queueAlarmTableRead("核对当前内置闹钟", true, current -> {
            if (!displayed.sameAs(current)) throw new IllegalArgumentException("闹钟表已变化或无法读取，请重新打开");
            byte[] frame = updated.writeRequest();
            // Vendor bulk transport sends contiguous slices of a single CRC-protected envelope.
            // 20 bytes fits the default ATT MTU. Every slice waits for its GATT write callback.
            for (int i = 0; i < frame.length; i += 20) {
                byte[] slice = Arrays.copyOfRange(frame,i,Math.min(frame.length,i+20));
                queue.add(new Request("写入内置闹钟",true,slice,5000,null));
            }
            queueAlarmTableRead("读回内置闹钟", false, actual -> {
                if (!updated.sameAs(actual)) throw new IllegalArgumentException("写后回读不一致，保存未确认");
            });
        });
        next();
    }

    public void readGestureMode(Consumer<Integer> done) {
        if (state != State.READY) { done.accept(null); return; }
        Integer[] result = {null};
        success = "已读取手势模式";
        enqueue("读取手势模式", RingTouch.readMode(), 4000, frame -> {
            result[0] = RingTouch.modeFromReply(frame);
            return result[0] != null;
        });
        afterBatch = () -> done.accept(result[0]);
        onBatchAborted = () -> done.accept(null);
        next();
    }

    public void writeGestureMode(int mode, Consumer<Boolean> done) {
        if (state != State.READY) { done.accept(false); return; }
        byte[] target = RingTouch.writeMode(mode);
        boolean[] verified = {false};
        success = "戒指手势模式已核对";
        // Entering event mode uses the same disabled -> event transition as the ring's companion.
        if (mode == RingTouch.EVENT_MODE)
            enqueue("切换手势模式", RingTouch.writeMode(0), 4000, null);
        enqueue("写入手势模式", target, 4000, null);
        enqueue("核对手势模式", RingTouch.readMode(), 4000, frame -> {
            Integer actual = RingTouch.modeFromReply(frame);
            if (actual == null) return false;
            if (actual != mode) throw new IllegalArgumentException("戒指当前模式为 " + actual);
            verified[0] = true;
            return true;
        });
        afterBatch = () -> done.accept(verified[0]);
        onBatchAborted = () -> done.accept(false);
        next();
    }

    void readAlarms(Consumer<List<Alarm>> show) {
        if (state != State.READY) return;
        List<Alarm> slots = new ArrayList<>();
        success = "已读取戒指闹钟";
        for (int i = 0; i < 8; i++) {
            final int slot = i;
            enqueue("读取闹钟槽位 " + (slot + 1), DeviceCommands.readAlarm(slot), 3000, frame -> {
                slots.add(DeviceCommands.decodeAlarm(frame, slot));
                return true;
            });
        }
        afterBatch = () -> show.accept(slots);
        next();
    }

    void saveAlarm(Alarm alarm) {
        if (state != State.READY) return;
        success = "戒指闹钟已保存并读回核对";
        enqueue("保存闹钟槽位 " + (alarm.index + 1), DeviceCommands.saveAlarm(alarm), 3000,
                ack -> {
                    enqueue("读回戒指闹钟",DeviceCommands.readAlarm(alarm.index),3000,frame -> {
                        Alarm actual = DeviceCommands.decodeAlarm(frame,alarm.index);
                        if (actual.enabled != alarm.enabled || actual.hour != alarm.hour
                                || actual.minute != alarm.minute || actual.weekMask != alarm.weekMask)
                            throw new IllegalArgumentException("写后回读不一致，保存未确认");
                        return true;
                    });
                    return true;
                });
        next();
    }

    public void readMonitoring(Consumer<EnumMap<Metric, Monitoring>> show) {
        if (state != State.READY || realTimeMode != 0) return;
        EnumMap<Metric, Monitoring> settings = new EnumMap<>(Metric.class);
        for (Metric metric : Metric.values()) enqueue("读取" + metric.label + "设置", metric.read(), 3000, frame -> {
            if (!metric.isReply(frame, 1)) return false;
            settings.put(metric, new Monitoring(metric, frame));
            return true;
        });
        success = "已读取监测设置";
        afterBatch = () -> show.accept(settings);
        next();
    }

    void writeMonitoring(Monitoring original, boolean on, int interval) {
        writeMonitoring(original, on, interval, null);
    }
    public void writeMonitoring(Monitoring original, boolean on, int interval, Consumer<Boolean> done) {
        if (state != State.READY || realTimeMode != 0) return;
        boolean[] verified = {false};
        Metric metric = original.metric;
        enqueue("设置" + metric.label, original.write(on, interval), 3000, frame -> metric.isReply(frame, 2));
        enqueue("核对" + metric.label, metric.read(), 3000, frame -> {
            if (!metric.isReply(frame, 1)) return false;
            Monitoring actual = new Monitoring(metric, frame);
            if (actual.enabled != on) {
                failures.add(metric.label + "开关未生效");
            } else if (original.interval != interval && actual.interval != interval) {
                String value = actual.interval == 0 ? "设备未报告间隔" : "设备返回 " + actual.interval + " " + metric.unit;
                failures.add(metric.label + "间隔未确认（" + value + "）");
            } else verified[0] = true;
            return true;
        });
        success = "已回读确认" + metric.label + "设置";
        afterBatch = () -> { if (done != null) done.accept(verified[0]); };
        onBatchAborted = () -> { if (done != null) done.accept(false); };
        next();
    }

    private void enqueue(String label, byte[] packet, int timeoutMs, Response response) {
        queue.add(new Request(label, false, packet, timeoutMs, response));
    }

    private void next() {
        main.removeCallbacks(timeout);
        main.removeCallbacks(serialQuiet); quietRequest = null;
        if (keepSyncing != null && !keepSyncing.getAsBoolean()) {
            finishBatch("后台采集已停止", false);
            return;
        }
        active = queue.poll();
        if (active != null && !active.serial && active.packet[0] == 72 && todayHasSteps)
            active = queue.poll();
        if (active == null) {
            boolean complete = failures.isEmpty();
            finishBatch(complete ? success : "未完成：" + String.join("、", failures), complete);
            return;
        }
        status(State.SYNCING, active.label);
        writeDone = false;
        responseDone = active.response == null;
        try {
            if (!link.write(active.serial, active.packet)) {
                abort("蓝牙写入未能开始");
                return;
            }
            main.postDelayed(timeout, active.timeoutMs);
        } catch (SecurityException ex) {
            abort("蓝牙权限已撤销");
        }
    }

    private void finishBatch(String detail, boolean complete) {
        ArrayList<Sample> result = collected;
        Runnable finished = afterBatch;
        reset();
        status(State.READY, detail);
        if (result != null) listener.onSyncResult(result, complete, detail);
        if (finished != null) finished.run();
    }

    void written() {
        if (realTimeMode == 1) {
            if (stopRequested) writeRealTimeStop();
            else {
                realTimeMode = 2; status(State.READY, "即时" + realTimeMetric.label + "测量中");
                notifyMeasurementState(realTimeMetric, "正在测量，请保持戒指贴合手指");
            }
            return;
        }
        if (realTimeMode == 3) {
            if (realTimeMetric == ManualMeasurement.Metric.HEART_RATE) finishMeasurementStop(null);
            else notifyMeasurementState(realTimeMetric, "正在读取最终测量结果…");
            return;
        }
        if (active == null) return;
        writeDone = true;
        if (responseDone) next();
    }

    void received(boolean serial, byte[] data) {
        if (!serial && realTimeMode != 0)
            Log.i("OrbitMeasurement", "RX mode=" + realTimeMode + " " + Arrays.toString(data));
        if (!serial && realTimeMode == 2 && RingProtocol.matches(data, 105)
                && realTimeMetric != null && (data[1] & 255) == realTimeMetric.type) {
            int error = RingProtocol.errorCode(data);
            if (error >= 0) {
                ManualMeasurement.Metric metric = realTimeMetric;
                realTimeMode = 0; realTimeMetric = null; status(State.READY, "戒指拒绝即时测量");
                notifyMeasurementState(metric, "当前固件拒绝了测量命令（0x" + Integer.toHexString(error) + "）");
                return;
            }
            ManualMeasurement.Reading reading = ManualMeasurement.parse(data);
            if (reading != null && reading.valid) deliverMeasurement(reading);
            return;
        }
        if (!serial && realTimeMode == 3 && RingProtocol.matches(data, 106)
                && realTimeMetric != null && (data[1] & 255) == realTimeMetric.type) {
            ManualMeasurement.Reading reading = ManualMeasurement.parseStopped(data);
            if (reading != null && reading.valid) {
                deliverMeasurement(reading);
                finishMeasurementStop(null);
            } else finishMeasurementStop("戒指未返回有效测量结果，请重新测量");
            return;
        }
        if (!serial && (state == State.READY || state == State.SYNCING)) {
            int event = RingTouch.buttonEvent(data);
            if (event != 0) {
                main.removeCallbacks(finishTaps);
                touch.accept(event, SystemClock.uptimeMillis(), listener::onGesture);
                if (touch.hasPendingTaps()) main.postDelayed(finishTaps, RingTouch.TAP_WINDOW_MS);
                return;
            }
        }
        if (active == null || active.serial != serial || responseDone) return;
        if (!serial) {
            if (!RingProtocol.matches(data, active.packet[0] & 255)) return;
            int error = RingProtocol.errorCode(data);
            if (error >= 0) {
                if ((active.packet[0] & 255) == 36 && active.packet[1] == 0 && error == 0xee) {
                    alarmSlotsRejected = true;
                    queue.clear();
                    success = "当前戒指使用手机定时闹钟";
                    finishReply(null);
                    return;
                }
                finishReply("戒指错误 " + error);
                return;
            }
        }
        try {
            if (active.response.accept(data)) finishReply(null);
        } catch (IllegalArgumentException ex) {
            finishReply("数据格式错误：" + ex.getMessage());
        }
    }

    private void finishReply(String error) {
        if (error != null) {
            failures.add(active.label + "（" + error + "）");
            // The number of implemented alarm slots depends on firmware.
            if (!active.serial && active.packet[0] == 36) queue.clear();
        }
        responseDone = true;
        if (writeDone) next();
    }

    private void onTimeout() {
        if (active == null) return;
        // Never start another Android GATT operation before the previous write has returned.
        if (!writeDone) abort(active.label + "：蓝牙写入超时");
        // Some firmware applies the clock without sending an acknowledgement.
        else finishReply(!active.serial && active.packet[0] == 1 ? null : "响应超时");
    }
}
