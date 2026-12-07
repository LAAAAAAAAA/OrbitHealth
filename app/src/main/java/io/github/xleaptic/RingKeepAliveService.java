package io.github.xleaptic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Keeps the process and BLE notification subscription alive when the screen is off. */
public final class RingKeepAliveService extends Service {
    private static final String CHANNEL = "ring_connection", ACTION_START = "io.github.xleaptic.KEEP_RING_CONNECTED";
    private RingSession session;

    public static void start(Context context) {
        String ring = context.getSharedPreferences("device", MODE_PRIVATE).getString("address", "");
        if (ring.isEmpty() || RingHandoff.isPaused(context, ring)) return;
        if (Build.VERSION.SDK_INT >= 31 && context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        Intent intent = new Intent(context, RingKeepAliveService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent); else context.startService(intent);
        } catch (RuntimeException ignored) { }
    }

    public static boolean vibrate(Context context, String ring) {
        return RingSession.get(context).vibrateRing(ring);
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "戒指后台连接", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ring)
                .setContentTitle("戒指保持连接").setContentText("黑屏时继续接收手势并执行自动同步")
                .setContentIntent(open).setOngoing(true).build();
        startForeground(417, notification);
        session = RingSession.get(this); session.attachKeepAlive(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (session == null) session = RingSession.get(this);
        session.attachKeepAlive(this);
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onTaskRemoved(Intent rootIntent) { super.onTaskRemoved(rootIntent); }
    @Override public void onDestroy() {
        if (session != null) session.detachKeepAlive(this);
        super.onDestroy();
    }
}
