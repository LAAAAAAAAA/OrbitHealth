package io.github.xleaptic.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.xleaptic.protocol.DeviceCommands;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import io.github.xleaptic.protocol.HistoryReply;
import io.github.xleaptic.protocol.RingProtocol;
import io.github.xleaptic.protocol.Sample;
import io.github.xleaptic.protocol.SerialHistory;

/** Public calls and listener callbacks run on the main thread. */
public final class RingClient {
    public enum State { IDLE, SCANNING, CONNECTING, READY, SYNCING }
    public enum Source { CONNECTED, BONDED, ADVERTISEMENT }

    public static final class Discovery {
        public final String address, name;
        public final Source source;
        public final boolean ringCandidate;
        public final Integer rssi;

        Discovery(String address, String name, Source source, boolean ringCandidate, Integer rssi) {
            this.address = address;
            this.name = name == null || name.isEmpty() ? "未命名设备" : name;
            this.source = source;
            this.ringCandidate = ringCandidate;
            this.rssi = rssi;
        }
    }

    public interface Listener {
        void onState(State state, String detail);
        void onDevice(Discovery device);
        void onBattery(int percent);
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
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GattLink link;
    private final ArrayDeque<Request> queue = new ArrayDeque<>();
    private final ArrayList<String> failures = new ArrayList<>();
    private final Runnable timeout = this::onTimeout;
    private final Runnable nextPushPart = this::next;
    private State state = State.IDLE;
    private Request active;
    private boolean writeDone, responseDone, todayHasSteps;
    private ArrayList<Sample> collected;
    private String success;
    private Runnable afterBatch;
    private BooleanSupplier keepSyncing;
    private long connectionId;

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

    public void connect(String address) {
        if (state == State.SYNCING) return;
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
        connectionId++;
        status(State.READY, link.hasSerial() ? "戒指已连接" : "戒指已连接，睡眠、血氧和体温通道不可用");
    }

    private void abort(String detail) {
        link.close();
        idle(detail);
    }

    void idle(String detail) {
        ArrayList<Sample> partial = collected;
        reset();
        status(State.IDLE, detail);
        if (partial != null) listener.onSyncResult(partial, false, "同步中断：" + detail);
    }

    private void reset() {
        main.removeCallbacks(timeout);
        main.removeCallbacks(nextPushPart);
        active = null;
        queue.clear();
        collected = null;
        failures.clear();
        todayHasSteps = false;
        afterBatch = null;
        keepSyncing = null;
    }

    public void sync(int days) {
        sync(days, () -> true);
    }

    public void sync(int days, BooleanSupplier keepSyncing) {
        if (state != State.READY) return;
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
        LocalDate first = now.toLocalDate().minusDays(days - 1L);
        long from = first.atStartOfDay(now.getZone()).toInstant().toEpochMilli();
        long until = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli();
        queue.add(new Request(label, true, RingProtocol.serialRequest(action, days), 20000, new Response() {
            boolean mainSeen, napSeen;

            @Override public boolean accept(byte[] chunk) {
                for (byte[] frame : decoder.feed(chunk)) {
                    int code = frame[1] & 255;
                    if (code != action && !(action == 39 && code == 62)) continue;
                    for (Sample s : SerialHistory.decode(frame, now)) {
                        boolean withinRange = s.wakeDate == null
                                ? s.startMillis >= from && s.startMillis < until
                                : !s.wakeDate.isBefore(first) && !s.wakeDate.isAfter(now.toLocalDate());
                        if (withinRange) collected.add(s);
                    }
                    mainSeen |= code == action;
                    napSeen |= code == 62;
                }
                return mainSeen && (action != 39 || napSeen);
            }
        }));
    }

    public void findRing() {
        if (state != State.READY) return;
        success = "已发送戒指震动指令";
        enqueue("寻找戒指", RingProtocol.command(80, 0x55, 0xaa), 5000, null);
        next();
    }

    long readyConnection() {
        return state == State.READY ? connectionId : -1;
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
        success = "已保存戒指闹钟";
        enqueue("保存闹钟槽位 " + (alarm.index + 1), DeviceCommands.saveAlarm(alarm), 3000,
                frame -> true);
        next();
    }

    void pushText(String text) {
        if (state != State.READY) return;
        List<byte[]> frames = DeviceCommands.pushText(text);
        success = "已发送文字（" + frames.size() + " 包）";
        int part = 0;
        for (byte[] frame : frames) {
            enqueue("发送文字 " + (++part) + "/" + frames.size(), frame, 5000, null);
        }
        next();
    }

    public void applySettings(boolean hr, int interval, boolean hrv, boolean spo2, boolean pressure,
                              boolean temperature) {
        if (state != State.READY) return;
        if (interval != 1 && interval != 5 && interval != 10 && interval != 30 && interval != 60)
            throw new IllegalArgumentException("Unsupported heart rate interval");
        success = "戒指已确认监测设置";
        setting("心率监测", 22, 2, hr ? 1 : 2, interval);
        setting("HRV 监测", 56, 2, hrv ? 1 : 0);
        setting("血氧监测", 44, 2, spo2 ? 1 : 0);
        setting("压力监测", 54, 2, pressure ? 1 : 0);
        setting("体温监测", 58, 3, 2, temperature ? 1 : 0, temperature ? 1 : 0);
        next();
    }

    private void setting(String label, int opcode, int... args) {
        enqueue(label, RingProtocol.command(opcode, args), 3000, frame -> true);
    }

    private void enqueue(String label, byte[] packet, int timeoutMs, Response response) {
        queue.add(new Request(label, false, packet, timeoutMs, response));
    }

    private void next() {
        main.removeCallbacks(timeout);
        if (keepSyncing != null && !keepSyncing.getAsBoolean()) {
            abort("后台采集已关闭");
            return;
        }
        active = queue.poll();
        if (active != null && !active.serial && active.packet[0] == 72 && todayHasSteps)
            active = queue.poll();
        if (active == null) {
            boolean complete = failures.isEmpty();
            ArrayList<Sample> result = collected;
            String detail = complete ? success : "未完成：" + String.join("、", failures);
            Runnable finished = afterBatch;
            reset();
            status(State.READY, detail);
            if (result != null) listener.onSyncResult(result, complete, detail);
            if (finished != null) finished.run();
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

    void written() {
        if (active == null) return;
        writeDone = true;
        if (responseDone) {
            if (!active.serial && active.packet[0] == 114 && !queue.isEmpty()) {
                main.removeCallbacks(timeout);
                main.postDelayed(nextPushPart, 30);
            } else next();
        }
    }

    void received(boolean serial, byte[] data) {
        if (active == null || active.serial != serial || responseDone) return;
        if (!serial) {
            if (!RingProtocol.matches(data, active.packet[0] & 255)) return;
            int error = RingProtocol.errorCode(data);
            if (error >= 0) {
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
