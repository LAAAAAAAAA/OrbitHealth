package io.github.xleaptic.scale;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import java.util.UUID;

/** Short-lived BLE receiver. The scale only advertises while it is awake; no GATT link is needed. */
public final class ScaleClient {
    public interface Listener {
        void reading(String address, String name, int rssi, ScaleParser.Reading reading);
        void state(boolean scanning, String status);
    }

    private static final ParcelUuid BODY_COMPOSITION = new ParcelUuid(
            UUID.fromString("0000181b-0000-1000-8000-00805f9b34fb"));
    private final BluetoothAdapter adapter;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private Runnable timeout;

    public ScaleClient(Context context, Listener listener) {
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        this.listener = listener;
    }

    @SuppressLint("MissingPermission")
    public void start() {
        stop(null);
        if (adapter == null) throw new IllegalStateException("此设备没有蓝牙适配器");
        if (!adapter.isEnabled()) throw new IllegalStateException("请先开启蓝牙");
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException("无法启动低功耗蓝牙扫描");
        ScanCallback expected = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> receive(this, result));
            }
            @Override public void onBatchScanResults(java.util.List<ScanResult> results) {
                for (ScanResult result : results) receive(this, result);
            }
            @Override public void onScanFailed(int code) {
                main.post(() -> {
                    if (callback == this) stop("蓝牙扫描失败（" + code + "），请重试");
                });
            }
        };
        callback = expected;
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE).build();
        try {
            // Do not filter here: some firmware puts 0x181B only in the scan response.
            scanner.startScan(expected);
            listener.state(true, "正在搜索，请保持站在秤上");
            timeout = () -> {
                if (callback == expected) stop("搜索已结束。请踩亮体脂秤后重试");
            };
            main.postDelayed(timeout, 60000);
        } catch (RuntimeException e) {
            stop(null);
            throw e;
        }
    }

    @SuppressLint("MissingPermission")
    private void receive(ScanCallback expected, ScanResult result) {
        if (callback != expected || result == null || result.getScanRecord() == null) return;
        byte[] data = result.getScanRecord().getServiceData(BODY_COMPOSITION);
        ScaleParser.Reading reading = ScaleParser.parse(data);
        String address = result.getDevice().getAddress();
        String name = result.getScanRecord().getDeviceName();
        if (reading == null) return;
        listener.reading(address, name == null ? "" : name, result.getRssi(), reading);
    }

    public void stop(String status) {
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
        BluetoothLeScanner oldScanner = scanner;
        ScanCallback oldCallback = callback;
        scanner = null;
        callback = null;
        if (oldScanner != null && oldCallback != null) {
            try { oldScanner.stopScan(oldCallback); }
            catch (SecurityException | IllegalStateException ignored) { }
        }
        if (status != null) listener.state(false, status);
    }

    public void close() { stop(null); }
}
