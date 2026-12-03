package io.github.xleaptic.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.ParcelUuid;

import java.util.Arrays;
import java.util.UUID;

/** GATT operations and their callbacks are serialized on the main thread. */
@SuppressLint("MissingPermission")
final class GattLink {
    private static final UUID COMMAND_SERVICE = uuid("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e");
    private static final ParcelUuid SCAN_COMMAND_SERVICE = new ParcelUuid(COMMAND_SERVICE);
    private static final UUID COMMAND_TX = uuid("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID COMMAND_RX = uuid("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID SERIAL_SERVICE = uuid("de5bf728-d711-4e47-af26-65e3012a5dc7");
    private static final UUID SERIAL_TX = uuid("de5bf72a-d711-4e47-af26-65e3012a5dc7");
    private static final UUID SERIAL_RX = uuid("de5bf729-d711-4e47-af26-65e3012a5dc7");
    private static final UUID CCCD = uuid("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final Handler main;
    private final BluetoothManager manager;
    private final BluetoothAdapter adapter;
    private final RingClient owner;
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private boolean foundDevice;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic commandTx, commandRx, serialTx, serialRx, pendingTx;
    private BluetoothGattDescriptor pendingCccd;
    private Runnable timer;
    private boolean serialReady;

    GattLink(Context context, Handler main, RingClient owner) {
        this.context = context.getApplicationContext();
        this.main = main;
        this.owner = owner;
        manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    private static UUID uuid(String value) {
        return UUID.fromString(value);
    }

    boolean hasSerial() {
        return serialReady;
    }

    private void after(int milliseconds, Runnable task) {
        cancelTimer();
        timer = task;
        main.postDelayed(timer, milliseconds);
    }

    private void cancelTimer() {
        if (timer != null) main.removeCallbacks(timer);
        timer = null;
    }

    private void requireBluetooth() {
        if (adapter == null) throw new IllegalStateException("此设备不支持蓝牙");
        if (!adapter.isEnabled()) throw new IllegalStateException("请先开启蓝牙");
    }

    private void knownDevice(BluetoothDevice device, RingClient.Source source, String savedAddress) {
        if (device.getType() == BluetoothDevice.DEVICE_TYPE_CLASSIC) return;
        String name = device.getName();
        String address = device.getAddress();
        ParcelUuid[] cached = device.getUuids();
        boolean hasCommandService = cached != null && Arrays.asList(cached).contains(SCAN_COMMAND_SERVICE);
        RingClient.Match match = RingClient.Discovery.identify(address, savedAddress, name, hasCommandService);
        foundDevice = true;
        owner.found(new RingClient.Discovery(address, name, source, match, true, null));
    }

    void scan(String savedAddress, boolean scanNearby) {
        close();
        requireBluetooth();
        foundDevice = false;
        // A connected peripheral can stop advertising while Android keeps its GATT link open.
        for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT))
            knownDevice(device, RingClient.Source.CONNECTED, savedAddress);
        for (BluetoothDevice device : adapter.getBondedDevices())
            knownDevice(device, RingClient.Source.BONDED, savedAddress);
        if (!scanNearby) return;
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException("无法启动低功耗蓝牙扫描");
        scanCallback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (this != scanCallback) return;
                    try {
                        ScanRecord record = result.getScanRecord();
                        String name = record == null ? null : record.getDeviceName();
                        if (name == null) name = result.getDevice().getName();
                        foundDevice = true;
                        String address = result.getDevice().getAddress();
                        boolean hasCommandService = record != null && (record.getServiceData(SCAN_COMMAND_SERVICE) != null
                                || record.getServiceUuids() != null && record.getServiceUuids().contains(SCAN_COMMAND_SERVICE));
                        RingClient.Match match = RingClient.Discovery.identify(address, savedAddress, name, hasCommandService);
                        owner.found(new RingClient.Discovery(address, name, RingClient.Source.ADVERTISEMENT,
                                match, result.isConnectable(), result.getRssi()));
                    } catch (SecurityException ex) {
                        fail("需要蓝牙权限");
                    }
                });
            }

            @Override public void onScanFailed(int code) {
                main.post(() -> {
                    if (this == scanCallback) fail("蓝牙扫描失败（" + code + "）");
                });
            }
        };
        // The ring may advertise only a local name. Check the service after connection.
        scanner.startScan(scanCallback);
        after(15000, () -> {
            close();
            owner.idle(foundDevice ? "扫描结束，可从列表选择戒指" : "未发现附近的蓝牙设备，可重新扫描");
        });
    }

    void connect(String address) {
        close();
        requireBluetooth();
        BluetoothDevice device = adapter.getRemoteDevice(address);
        gatt = device.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) throw new IllegalStateException("无法建立蓝牙连接");
        after(20000, () -> fail("连接或服务发现超时"));
    }

    private final BluetoothGattCallback callbacks = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int state) {
            dispatch(source, () -> {
                if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("戒指已断开（GATT " + status + "）");
                } else if (state == BluetoothProfile.STATE_CONNECTED && !source.discoverServices()) {
                    fail("无法开始服务发现");
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt source, int status) {
            dispatch(source, () -> {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("服务发现失败（GATT " + status + "）");
                    return;
                }
                BluetoothGattService command = source.getService(COMMAND_SERVICE);
                if (command != null) {
                    commandTx = command.getCharacteristic(COMMAND_TX);
                    commandRx = command.getCharacteristic(COMMAND_RX);
                }
                if (!canWrite(commandTx) || commandRx == null) {
                    fail("设备缺少 Leaptic 命令通道");
                    return;
                }
                BluetoothGattService serial = source.getService(SERIAL_SERVICE);
                if (serial != null) {
                    serialTx = serial.getCharacteristic(SERIAL_TX);
                    serialRx = serial.getCharacteristic(SERIAL_RX);
                }
                if (!subscribe(commandRx)) fail("无法订阅戒指命令通知");
            });
        }

        @Override public void onDescriptorWrite(BluetoothGatt source, BluetoothGattDescriptor descriptor,
                                                int status) {
            dispatch(source, () -> {
                if (descriptor != pendingCccd) return;
                pendingCccd = null;
                if (descriptor.getCharacteristic() == commandRx) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        fail("戒指拒绝命令通知订阅（GATT " + status + "）");
                        return;
                    }
                    if (canWrite(serialTx) && serialRx != null && subscribe(serialRx)) return;
                } else {
                    serialReady = status == BluetoothGatt.GATT_SUCCESS;
                }
                cancelTimer();
                owner.ready();
            });
        }

        @Override public void onCharacteristicWrite(BluetoothGatt source, BluetoothGattCharacteristic c,
                                                    int status) {
            dispatch(source, () -> {
                if (c != pendingTx) return;
                pendingTx = null;
                if (status == BluetoothGatt.GATT_SUCCESS) owner.written();
                else fail("蓝牙写入失败（GATT " + status + "）");
            });
        }

        @Override public void onCharacteristicChanged(BluetoothGatt source, BluetoothGattCharacteristic c,
                                                      byte[] value) {
            notification(source, c, value);
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt source, BluetoothGattCharacteristic c) {
            byte[] value = c.getValue();
            if (value != null) notification(source, c, value.clone());
        }
    };

    private void dispatch(BluetoothGatt source, Runnable action) {
        main.post(() -> {
            if (source != gatt) return;
            try {
                action.run();
            } catch (SecurityException ex) {
                fail("蓝牙权限已撤销");
            }
        });
    }

    private void notification(BluetoothGatt source, BluetoothGattCharacteristic c, byte[] bytes) {
        dispatch(source, () -> {
            if (c == commandRx || c == serialRx) owner.received(c == serialRx, bytes);
        });
    }

    @SuppressWarnings("deprecation")
    private boolean subscribe(BluetoothGattCharacteristic c) {
        BluetoothGattDescriptor descriptor = c.getDescriptor(CCCD);
        if (descriptor == null) return false;
        byte[] enable;
        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
        } else if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
            enable = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
        } else return false;
        if (!gatt.setCharacteristicNotification(c, true)) return false;
        boolean queued;
        if (Build.VERSION.SDK_INT >= 33) {
            queued = gatt.writeDescriptor(descriptor, enable) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        } else {
            descriptor.setValue(enable);
            queued = gatt.writeDescriptor(descriptor);
        }
        if (queued) pendingCccd = descriptor;
        return queued;
    }

    private static boolean canWrite(BluetoothGattCharacteristic c) {
        return c != null && (c.getProperties() & (BluetoothGattCharacteristic.PROPERTY_WRITE
                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0;
    }

    @SuppressWarnings("deprecation")
    boolean write(boolean serial, byte[] value) {
        BluetoothGattCharacteristic c = serial ? serialTx : commandTx;
        if (gatt == null || !canWrite(c) || pendingTx != null) return false;
        int type = (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        boolean queued;
        if (Build.VERSION.SDK_INT >= 33) {
            queued = gatt.writeCharacteristic(c, value, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        } else {
            c.setWriteType(type);
            c.setValue(value);
            queued = gatt.writeCharacteristic(c);
        }
        if (queued) pendingTx = c;
        return queued;
    }

    private void fail(String message) {
        close();
        owner.idle(message);
    }

    void close() {
        cancelTimer();
        BluetoothLeScanner oldScanner = scanner;
        ScanCallback oldCallback = scanCallback;
        scanner = null;
        scanCallback = null;
        BluetoothGatt oldGatt = gatt;
        gatt = null;
        pendingCccd = null;
        commandTx = commandRx = serialTx = serialRx = pendingTx = null;
        serialReady = false;
        // A permission revocation can arrive between two callbacks. Always release local state.
        try {
            if (oldScanner != null && oldCallback != null) oldScanner.stopScan(oldCallback);
        } catch (SecurityException | IllegalStateException ex) {
            android.util.Log.w("Xleaptic", "扫描已失效", ex);
        }
        if (oldGatt != null) {
            try {
                oldGatt.disconnect();
            } catch (SecurityException ex) {
                android.util.Log.w("Xleaptic", "断开时蓝牙权限已撤销", ex);
            } finally {
                try {
                    oldGatt.close();
                } catch (SecurityException ex) {
                    android.util.Log.w("Xleaptic", "释放连接时蓝牙权限已撤销", ex);
                }
            }
        }
    }
}
