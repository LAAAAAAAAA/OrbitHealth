package io.github.xleaptic.alarm;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import io.github.xleaptic.MainActivity;
import io.github.xleaptic.R;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import org.json.JSONException;
import org.json.JSONObject;

public final class PhoneAlarms {
    static final String FIRING = "io.github.xleaptic.RING_ALARM";
    static final String CHANNEL = "ring_alarm_delivery";
    private PhoneAlarms() {}

    private static SharedPreferences store(Context c) { return c.getSharedPreferences("ring_timers", Context.MODE_PRIVATE); }
    private static String key(String address, int index) { return address + "/" + index; }

    private static JSONObject entry(Context c, String address, int index) {
        String json = store(c).getString(key(address,index), null);
        if (json == null) return null;
        try { return new JSONObject(json); }
        catch (JSONException ex) { throw new IllegalStateException("闹钟记录损坏", ex); }
    }

    public static Alarm read(Context c, String address, int index) {
        JSONObject e = entry(c, address, index);
        if (e == null) return null;
        try { return new Alarm(index, e.getBoolean("enabled"), e.getInt("hour"), e.getInt("minute"), e.getInt("days")); }
        catch (JSONException ex) { throw new IllegalStateException("闹钟记录不完整", ex); }
    }

    public static boolean canSchedule(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static PendingIntent intent(Context c, String address, int index, long due) {
        Uri uri = new Uri.Builder().scheme("xleaptic").authority("alarm").appendPath(address)
                .appendPath(Integer.toString(index)).build();
        Intent i = new Intent(c, RingAlarmService.class).setData(uri).setAction(FIRING).putExtra("due",due);
        return PendingIntent.getForegroundService(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static void remove(Context c, String address, int index) {
        PendingIntent pi = intent(c, address, index, 0);
        c.getSystemService(AlarmManager.class).cancel(pi);
        pi.cancel();
        store(c).edit().remove(key(address, index)).apply();
    }

    public static void save(Context c, String address, Alarm alarm) {
        schedule(c, address, alarm, null);
    }

    /** Mirror a system clock alarm without creating another visible system alarm-clock entry. */
    @SuppressLint("ScheduleExactAlarm")
    public static void scheduleExact(Context c, String address, int index, long triggerAtMillis) {
        if (!canSchedule(c)) throw new SecurityException("需要允许设置闹钟和提醒");
        PendingIntent pending = intent(c, address, index, triggerAtMillis);
        c.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending);
        ZonedDateTime target = java.time.Instant.ofEpochMilli(triggerAtMillis).atZone(java.time.ZoneId.systemDefault());
        try {
            JSONObject record = new JSONObject().put("enabled", true).put("hour", target.getHour())
                    .put("minute", target.getMinute()).put("days", 0).put("due", triggerAtMillis)
                    .put("date", target.toLocalDate().toString()).put("system", true);
            store(c).edit().putString(key(address, index), record.toString()).apply();
        } catch (JSONException ex) { throw new IllegalStateException(ex); }
    }

    @SuppressLint("ScheduleExactAlarm")
    private static void schedule(Context c, String address, Alarm alarm, LocalDate once) {
        ZonedDateTime target = null;
        if (alarm.enabled) {
            if (!canSchedule(c)) throw new SecurityException("需要允许设置闹钟和提醒");
            target = AlarmTime.next(alarm.hour, alarm.minute, alarm.weekMask, once, ZonedDateTime.now());
        }
        long due = target == null ? 0 : target.toInstant().toEpochMilli();
        PendingIntent pi = intent(c, address, alarm.index, due);
        AlarmManager manager = c.getSystemService(AlarmManager.class);
        if (target != null) {
            PendingIntent view = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE);
            manager.setAlarmClock(new AlarmManager.AlarmClockInfo(due,view), pi);
        } else {
            manager.cancel(pi);
        }
        try {
            JSONObject record = new JSONObject().put("enabled", target != null).put("hour", alarm.hour)
                    .put("minute", alarm.minute).put("days", alarm.weekMask).put("due", due);
            if (alarm.weekMask == 0 && target != null) record.put("date", target.toLocalDate().toString());
            store(c).edit().putString(key(address,alarm.index),record.toString()).apply();
        } catch (JSONException ex) { throw new IllegalStateException(ex); }
    }

    static boolean consume(Context c, String address, int index, long due) {
        JSONObject e = entry(c,address,index);
        if (e == null || !e.optBoolean("enabled") || e.optLong("due") != due) return false;
        Alarm previous = read(c,address,index);
        if (previous.weekMask == 0) {
            save(c, address, new Alarm(index, false, previous.hour, previous.minute, 0));
        } else {
            save(c, address, previous);
        }
        return true;
    }

    static void restore(Context c) {
        if (!canSchedule(c)) return;
        for (String key : store(c).getAll().keySet()) {
            int split = key.indexOf('/');
            String mac = key.substring(0,split);
            int index = Integer.parseInt(key.substring(split+1));
            Alarm a = read(c,mac,index);
            if (!a.enabled) continue;
            if (entry(c, mac, index).optBoolean("system")) {
                long due = entry(c, mac, index).optLong("due");
                if (due > System.currentTimeMillis()) scheduleExact(c, mac, index, due);
                else remove(c, mac, index);
                continue;
            }
            String date = entry(c,mac,index).optString("date", "");
            schedule(c, mac, a, date.isEmpty() ? null : LocalDate.parse(date));
        }
    }

    static Notification notification(Context c, String channel, String detail) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        boolean missed = !CHANNEL.equals(channel);
        manager.createNotificationChannel(new NotificationChannel(channel, missed ? "戒指闹钟未送达" : "戒指闹钟",
                missed ? NotificationManager.IMPORTANCE_DEFAULT : NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(c,channel).setSmallIcon(R.drawable.ic_ring)
                .setContentTitle(missed ? "戒指闹钟未送达" : "戒指闹钟").setContentText(detail)
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c,MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(missed).build();
    }
}
