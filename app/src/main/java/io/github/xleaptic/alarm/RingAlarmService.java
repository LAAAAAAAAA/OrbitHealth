package io.github.xleaptic.alarm;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Sample;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RingAlarmService extends Service {
    private final Map<String, RingClient> clients = new HashMap<>();
    private static final int SERVICE_ID = 416;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !PhoneAlarms.FIRING.equals(intent.getAction()) || intent.getData() == null) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        List<String> path = intent.getData().getPathSegments();
        String address = path.get(0);
        int index = Integer.parseInt(path.get(1));
        try {
            // Advance the schedule even when Bluetooth permission was revoked since setup.
            boolean due = PhoneAlarms.consume(this,address,index,intent.getLongExtra("due",-1));
            startForeground(SERVICE_ID, PhoneAlarms.notification(this,PhoneAlarms.CHANNEL,"正在向戒指发送震动提醒"));
            if (index == SystemAlarms.SLOT) SystemAlarms.syncSaved(this);
            if (due && !clients.containsKey(address)) deliver(address);
        } catch (SecurityException | IllegalStateException e) {
            missed(address, e.getMessage());
        }
        stopIfIdle();
        return START_NOT_STICKY;
    }

    private void deliver(String address) {
        if (io.github.xleaptic.RingKeepAliveService.vibrate(this, address)) {
            getSharedPreferences("alarm_delivery",MODE_PRIVATE).edit().remove(address).apply();
            android.util.Log.i("XleapticAlarm","系统闹钟已通过常驻连接发送短震动");
            return;
        }
        RingClient.Listener listener = new RingClient.Listener() {
            private boolean sent;
            @Override public void onState(RingClient.State state, String detail) {
                RingClient client = clients.get(address);
                if (client == null) return;
                if (state == RingClient.State.READY && !sent) {
                    sent = true;
                    client.remindRing();
                } else if (state == RingClient.State.IDLE || state == RingClient.State.READY) {
                    clients.remove(address);
                    if (state == RingClient.State.IDLE) {
                        missed(address,detail);
                    } else {
                        getSharedPreferences("alarm_delivery",MODE_PRIVATE).edit().remove(address).apply();
                        android.util.Log.i("XleapticAlarm","定时震动命令已完成 GATT 写入");
                    }
                    client.close();
                    stopIfIdle();
                }
            }
            @Override public void onDevice(RingClient.Discovery device) {}
            @Override public void onBattery(int percent) {}
            @Override public void onSyncResult(List<Sample> samples, boolean complete, String detail) {}
        };
        RingClient client = new RingClient(this,listener);
        clients.put(address,client);
        client.connectInBackground(this, address);
    }

    private void missed(String address, String reason) {
        String message = reason == null ? "请检查蓝牙权限与戒指连接" : reason;
        getSharedPreferences("alarm_delivery",MODE_PRIVATE).edit().putString(address,message).apply();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(address.hashCode(),PhoneAlarms.notification(this,"ring_alarm_missed",message));
    }

    private void stopIfIdle() {
        if (clients.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }
    @Override public void onDestroy() {
        List<RingClient> open = new ArrayList<>(clients.values());
        clients.clear();
        for (RingClient client : open) client.close();
        super.onDestroy();
    }
}
