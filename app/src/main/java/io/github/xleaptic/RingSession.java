package io.github.xleaptic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import java.time.ZoneId;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.ManualMeasurement;
import io.github.xleaptic.protocol.RingTouch;
import io.github.xleaptic.protocol.Sample;

/** One phone-side GATT session for the device page and the system-bound gesture service. */
final class RingSession implements RingClient.Listener {
    @SuppressLint("StaticFieldLeak") // The context is process-scoped. The Activity and service detach on destruction.
    private static RingSession instance;

    static RingSession get(Context context) {
        if (instance == null) instance = new RingSession(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final SharedPreferences devices;
    private final SharedPreferences gestures;
    private final SyncRuntime runtime;
    private final PcRelay pcRelay;
    private final Handler main = new Handler(Looper.getMainLooper());
    final RingClient client;
    private MainActivity ui;
    private RingControlService control;
    private RingKeepAliveService keepAlive;
    private RingClient.State state = RingClient.State.IDLE;
    private String detail = "尚未连接戒指";
    private String address, connectingAddress, connectingName;
    private int battery = -1;
    private boolean changingMode;
    private boolean forwardToPc;
    private String relayStatus = "局域网转发已关闭";
    private RingClient.Listener backgroundReader;
    private boolean workoutActive;
    private boolean manualMeasurement;
    private ManualMeasurement.Metric manualMetric = ManualMeasurement.Metric.HEART_RATE;
    private long lastManualSaved;
    private boolean workoutHeartFailed;
    private Monitoring workoutHeartSetting;
    private boolean workoutFallbackPending, workoutFallbackChanged;
    private boolean gestureSetupPending, gestureSetupAttempted;
    private long lastHeartSaved;

    private RingSession(Context context) {
        this.context = context;
        runtime = SyncRuntime.get(context);
        client = new RingClient(context, this);
        devices = context.getSharedPreferences("device", Context.MODE_PRIVATE);
        gestures = GestureActions.preferences(context);
        pcRelay = new PcRelay(main::post, status -> {
            relayStatus = status;
            if (ui != null) ui.updateRelayStatus();
        });
        address = devices.getString("address", "");
        battery = devices.getInt("battery." + address, -1);
        String saved = devices.getString("workout_hr_reply", "");
        if (!saved.isEmpty()) {
            try { workoutHeartSetting = new Monitoring(Monitoring.Metric.HEART_RATE,
                    Base64.decode(saved, Base64.DEFAULT)); }
            catch (IllegalArgumentException ignored) { devices.edit().remove("workout_hr_reply").apply(); }
        }
    }

    void attach(MainActivity activity) {
        workoutActive = WorkoutStore.hasActive(context);
        ui = activity;
        activity.onBattery(battery);
        activity.onState(state, detail);
        if (workoutActive && !workoutHeartFailed && state == RingClient.State.READY && !client.isRealTimeActive())
            main.post(client::startRealTimeHeartRate);
    }

    void detach(MainActivity activity) {
        if (ui != activity) return;
        ui = null;
        closeIfUnused();
    }

    void attach(RingControlService service) {
        control = service;
        client.clearPendingGestures();
        if (ui != null) ui.updateGesturePermission();
    }

    void detach(RingControlService service) {
        if (control != service) return;
        control = null;
        client.clearPendingGestures();
        if (ui != null) ui.updateGesturePermission();
        closeIfUnused();
        releaseIdleConnection();
    }

    void attachKeepAlive(RingKeepAliveService service) {
        keepAlive = service;
        String saved = devices.getString("address", "");
        if (state == RingClient.State.IDLE && !saved.isEmpty() && !RingHandoff.isPaused(context, saved))
            connect(saved, devices.getString("name", ""));
    }

    void detachKeepAlive(RingKeepAliveService service) {
        if (keepAlive != service) return;
        keepAlive = null; closeIfUnused();
    }

    boolean vibrateRing(String ring) {
        return state == RingClient.State.READY && ring != null && ring.equals(address) && vibrateRing();
    }

    boolean canControlOtherApps() { return control != null; }

    boolean forwardsToPc() { return forwardToPc; }
    void startWorkout() {
        workoutActive = true;
        workoutHeartFailed = false;
        if (state == RingClient.State.READY && !client.isRealTimeActive()) client.startRealTimeHeartRate();
    }
    boolean vibrateRing() { return client.vibrateRing(); }
    void stopWorkout() {
        workoutActive = false;
        if (!manualMeasurement && client.isRealTimeActive()) client.stopRealTimeHeartRate();
        if (workoutHeartSetting != null && !workoutFallbackPending && state == RingClient.State.READY)
            restoreWorkoutHeart();
        closeIfUnused();
    }
    void startManualMeasurement() { startManualMeasurement(ManualMeasurement.Metric.HEART_RATE); }
    void startManualMeasurement(ManualMeasurement.Metric metric) {
        manualMeasurement = true; manualMetric = metric;
        if (state == RingClient.State.READY && !client.isRealTimeActive()) client.startMeasurement(metric);
    }
    void stopManualMeasurement() {
        manualMeasurement = false;
        if (!workoutActive && client.isRealTimeActive()) client.stopMeasurement();
        closeIfUnused();
    }
    void onRealTimeDataTimeout() {
        if (!workoutActive || workoutFallbackPending || workoutFallbackChanged) return;
        workoutHeartFailed = true;
        enableWorkoutFallback();
    }
    String relayStatus() { return relayStatus; }

    void startPcRelay(String host, String code) {
        client.clearPendingGestures();
        forwardToPc = true;
        devices.edit().putString("pc_relay_host", host).apply();
        pcRelay.connect(host, code);
    }

    void stopPcRelay() {
        client.clearPendingGestures();
        forwardToPc = false;
        pcRelay.disconnect();
    }

    void setChangingMode(boolean changing) {
        changingMode = changing;
        client.clearPendingGestures();
        if (!changing) closeIfUnused();
    }

    private boolean keepsGestureConnection() {
        String current = state == RingClient.State.CONNECTING ? connectingAddress : address;
        return state != RingClient.State.SCANNING && (keepAlive != null || workoutActive || manualMeasurement
                || control != null && (changingMode || GestureActions.enabled(gestures, current)));
    }

    private void closeIfUnused() {
        if (ui != null) return;
        if (control == null && forwardToPc) stopPcRelay();
        if (state == RingClient.State.IDLE) return;
        if (!keepsGestureConnection()) client.close();
    }

    private boolean isOffscreen() { return ui == null || !ui.isVisible(); }

    private boolean idleOffscreen() {
        return isOffscreen() && !keepsGestureConnection()
                && (state == RingClient.State.READY || state == RingClient.State.SCANNING);
    }

    void releaseIdleConnection() {
        if (runtime.settings.collects(address) && idleOffscreen()) client.disconnect();
    }

    boolean canReuseForBackground(String ring) {
        return state == RingClient.State.READY && backgroundReader == null && !changingMode
                && ring.equals(address) && isOffscreen() && keepsGestureConnection();
    }

    void syncForBackground(int days, BooleanSupplier keepSyncing, RingClient.Listener reader) {
        backgroundReader = reader;
        client.sync(days, keepSyncing);
    }

    void scan(boolean nearby) {
        BleSession.claimForeground(this, client::disconnect, this::idleOffscreen);
        client.scan(address, nearby);
    }

    void connect(String mac, String name) {
        BleSession.claimForeground(this, client::disconnect, this::idleOffscreen);
        connectingAddress = mac;
        connectingName = name;
        client.connect(mac);
    }

    void disconnectByUser() {
        String ring = state == RingClient.State.CONNECTING ? connectingAddress : address;
        RingHandoff.pause(context, ring);
        context.stopService(new Intent(context, RingKeepAliveService.class));
        if (forwardToPc) stopPcRelay();
        client.disconnect();
    }

    @Override public void onState(RingClient.State next, String message) {
        if (next == RingClient.State.READY && state == RingClient.State.CONNECTING) {
            address = connectingAddress;
            battery = devices.getInt("battery." + address, -1);
            devices.edit().putString("address", address).putString("name", connectingName).apply();
            runtime.settings.ensureLocalCollection(address);
            SyncJobs.reconcile(context, runtime.settings);
            SyncJobs.requestExports(context, runtime.settings, address);
        }
        if (next == RingClient.State.IDLE) {
            BleSession.releaseForeground(this);
            gestureSetupAttempted = false; gestureSetupPending = false;
        }
        state = next;
        detail = message;
        if (ui != null) ui.onState(next, message);
        if (next == RingClient.State.READY && workoutActive && !workoutHeartFailed && !client.isRealTimeActive())
            main.post(client::startRealTimeHeartRate);
        if (next == RingClient.State.READY && manualMeasurement && !client.isRealTimeActive())
            main.post(() -> client.startMeasurement(manualMetric));
        if (next == RingClient.State.READY) main.post(this::ensureGestureEvents);
        if (next == RingClient.State.READY && isOffscreen()) main.post(this::releaseIdleConnection);
    }

    @Override public void onDevice(RingClient.Discovery device) {
        if (ui != null) ui.onDevice(device);
    }

    @Override public void onBattery(int percent) {
        battery = percent;
        devices.edit().putInt("battery." + address, percent).apply();
        if (ui != null) ui.onBattery(percent);
    }

    @Override public void onGesture(Gesture gesture) {
        if (state != RingClient.State.READY && state != RingClient.State.SYNCING) return;
        MainActivity foreground = ui != null && ui.handlesForegroundGestures() ? ui : null;
        if (foreground != null && foreground.previewGesture(address, gesture)) return;
        if (changingMode || !GestureActions.enabled(gestures, address)) return;
        GestureActions.Action local = GestureActions.action(gestures, address + "." + gesture);
        if (forwardToPc && local != GestureActions.Action.START_WALK
                && local != GestureActions.Action.TOGGLE_GESTURES) {
            // Keep the selected destination even when the PC is unavailable.
            if (foreground != null || control != null) pcRelay.send(gesture);
            return;
        }
        GestureActions.run(context, client, state == RingClient.State.READY, control, foreground, address, gesture);
    }
    private void ensureGestureEvents() {
        if (gestureSetupPending || gestureSetupAttempted || changingMode || workoutActive || manualMeasurement
                || state != RingClient.State.READY || address.isEmpty()
                || GestureActions.enabled(gestures, address)
                || gestures.getBoolean(address + ".user_disabled", false)) return;
        gestureSetupPending = true; gestureSetupAttempted = true;
        client.readGestureMode(current -> {
            if (current == null || state != RingClient.State.READY) { gestureSetupPending = false; return; }
            if (current == RingTouch.EVENT_MODE) {
                gestures.edit().putBoolean(address + ".enabled", true).apply();
                gestureSetupPending = false; return;
            }
            gestures.edit().putInt(address + ".previous", current).apply();
            changingMode = true;
            client.writeGestureMode(RingTouch.EVENT_MODE, ok -> {
                changingMode = false; gestureSetupPending = false;
                if (ok) gestures.edit().putBoolean(address + ".enabled", true)
                        .putBoolean(address + ".user_disabled", false).apply();
                else gestures.edit().remove(address + ".previous").apply();
            });
        });
    }

    @Override public void onRealTimeHeartRate(int bpm) {
        if (!WorkoutHeartRate.isValid(bpm)) return;
        if (ui != null) ui.onRealTimeHeartRate(bpm);
        long now = System.currentTimeMillis();
        if (now - lastHeartSaved < 5000 || address.isEmpty()) return;
        lastHeartSaved = now;
        Sample sample = new Sample(Sample.HEART_RATE, now, now, bpm);
        runtime.storage.execute(() -> {
            try { runtime.db.save(address, java.util.Collections.singletonList(sample), ZoneId.systemDefault(), 0); }
            catch (RuntimeException ignored) { }
        });
    }

    @Override public void onManualMeasurement(ManualMeasurement.Metric metric, double value) {
        if (ui != null) ui.onManualMeasurement(metric, value);
        if (MeasurementPanel.hasCompletedResult(metric)) return;
        long now = System.currentTimeMillis();
        if (now - lastManualSaved < 5000 || address.isEmpty()) return;
        lastManualSaved = now;
        saveManualSample(metric, value, now);
    }

    void saveManualResult(ManualMeasurement.Metric metric, double value) {
        saveManualSample(metric, value, System.currentTimeMillis());
    }

    private void saveManualSample(ManualMeasurement.Metric metric, double value, long now) {
        if (address.isEmpty()) return;
        String field = metric == ManualMeasurement.Metric.HEART_RATE ? Sample.HEART_RATE
                : metric == ManualMeasurement.Metric.SPO2 ? Sample.SPO2 : Sample.TEMPERATURE;
        Sample sample = new Sample(field, now, now, value);
        runtime.storage.execute(() -> {
            try { runtime.db.save(address, java.util.Collections.singletonList(sample), ZoneId.systemDefault(), 0); }
            catch (RuntimeException ignored) { }
        });
    }

    @Override public void onManualMeasurementState(ManualMeasurement.Metric metric, String detail) {
        if (ui != null) ui.onManualMeasurementState(metric, detail);
    }

    @Override public void onRealTimeState(String detail) {
        if (detail.contains("拒绝") || detail.contains("启动失败")) {
            workoutHeartFailed = true;
            if (workoutActive && !workoutFallbackPending && !workoutFallbackChanged)
                main.post(this::enableWorkoutFallback);
        }
        if (ui != null) ui.onRealTimeState(detail);
    }
    private void enableWorkoutFallback() {
        if (!workoutActive || workoutFallbackPending || state != RingClient.State.READY) return;
        workoutFallbackPending = true;
        client.readMonitoring(settings -> {
            workoutFallbackPending = false;
            Monitoring current = settings.get(Monitoring.Metric.HEART_RATE);
            if (current == null) return;
            if (!workoutActive) { restoreWorkoutHeart(); return; }
            if (workoutHeartSetting == null) {
                if (current.enabled && current.interval == 1) {
                    if (ui != null) ui.onRealTimeState("当前固件使用 1 分钟自动心率监测"); return;
                }
                workoutHeartSetting = current;
                devices.edit().putString("workout_hr_reply",
                        Base64.encodeToString(current.snapshot(), Base64.NO_WRAP)).apply();
            }
            client.writeMonitoring(current, true, 1, ok -> {
                if (!workoutActive) { restoreWorkoutHeart(); return; }
                if (!ok) {
                    if (ui != null) ui.onRealTimeState("连续测量与 1 分钟自动监测均未被当前固件确认");
                    return;
                }
                workoutFallbackChanged = true;
                if (ui != null) ui.onRealTimeState("固件不支持连续测量 · 已临时切换为 1 分钟自动心率，结束后恢复");
            });
        });
    }
    private void restoreWorkoutHeart() {
        Monitoring original = workoutHeartSetting;
        if (original == null || state != RingClient.State.READY) return;
        workoutHeartSetting = null; workoutFallbackChanged = false;
        devices.edit().remove("workout_hr_reply").apply();
        client.writeMonitoring(original, original.enabled, original.interval, ok -> {
            if (ui != null) ui.onRealTimeState(ok ? "运动已结束 · 原心率监测设置已恢复"
                    : "原心率设置恢复未确认，请在监测项目中核对");
        });
    }

    @Override public void onSyncResult(List<Sample> samples, boolean complete, String message) {
        if (backgroundReader != null) {
            RingClient.Listener reader = backgroundReader;
            backgroundReader = null;
            reader.onSyncResult(samples, complete, message);
            return;
        }
        String ring = address;
        ZoneId zone = ZoneId.systemDefault();
        runtime.storage.execute(() -> {
            try {
                runtime.save(context, ring, samples, zone, complete);
                main.post(() -> {
                    if (!ring.equals(address)) return;
                    if (state == RingClient.State.READY) detail = message;
                    if (ui != null) ui.onSyncSaved(detail);
                });
            } catch (RuntimeException e) {
                Log.e("Xleaptic", "保存戒指数据失败", e);
                main.post(() -> { if (ui != null) ui.onSyncSaveError(e); });
            }
        });
    }
}
