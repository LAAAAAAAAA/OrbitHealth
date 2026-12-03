package io.github.xleaptic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.time.ZoneId;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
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
    private RingClient.State state = RingClient.State.IDLE;
    private String detail = "尚未连接戒指";
    private String address, connectingAddress, connectingName;
    private int battery = -1;
    private boolean changingMode;
    private boolean forwardToPc;
    private String relayStatus = "局域网转发已关闭";
    private RingClient.Listener backgroundReader;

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
    }

    void attach(MainActivity activity) {
        ui = activity;
        activity.onBattery(battery);
        activity.onState(state, detail);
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

    boolean canControlOtherApps() { return control != null; }

    boolean forwardsToPc() { return forwardToPc; }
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
        return control != null && state != RingClient.State.SCANNING
                && (changingMode || GestureActions.enabled(gestures, current));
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
        if (forwardToPc) stopPcRelay();
        client.disconnect();
    }

    @Override public void onState(RingClient.State next, String message) {
        if (next == RingClient.State.READY && state == RingClient.State.CONNECTING) {
            address = connectingAddress;
            devices.edit().putString("address", address).putString("name", connectingName).apply();
            SyncJobs.reconcile(context, runtime.settings);
            SyncJobs.requestExports(context, runtime.settings, address);
        }
        if (next == RingClient.State.IDLE) {
            battery = -1;
            BleSession.releaseForeground(this);
        }
        state = next;
        detail = message;
        if (ui != null) ui.onState(next, message);
        if (next == RingClient.State.READY && isOffscreen()) main.post(this::releaseIdleConnection);
    }

    @Override public void onDevice(RingClient.Discovery device) {
        if (ui != null) ui.onDevice(device);
    }

    @Override public void onBattery(int percent) {
        battery = percent;
        if (ui != null) ui.onBattery(percent);
    }

    @Override public void onGesture(Gesture gesture) {
        if (state != RingClient.State.READY && state != RingClient.State.SYNCING) return;
        MainActivity foreground = ui != null && ui.handlesForegroundGestures() ? ui : null;
        if (foreground != null && foreground.previewGesture(address, gesture)) return;
        if (changingMode || !GestureActions.enabled(gestures, address)) return;
        if (forwardToPc) {
            // Keep the selected destination even when the PC is unavailable.
            if (foreground != null || control != null) pcRelay.send(gesture);
            return;
        }
        GestureActions.run(context, client, state == RingClient.State.READY, control, foreground, address, gesture);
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
