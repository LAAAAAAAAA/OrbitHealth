package io.github.xleaptic.alarm;

import android.app.AlarmManager;
import android.content.Context;
import android.content.SharedPreferences;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Mirrors only the next alarm exposed by Android's system AlarmManager. */
public final class SystemAlarms {
    public static final int SLOT = 99;
    private SystemAlarms() { }
    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("system_alarm_sync", Context.MODE_PRIVATE);
    }
    public static String sync(Context context, String address) {
        if (address == null || address.isEmpty()) return "请先添加戒指";
        store(context).edit().putBoolean(address + ".enabled", true).apply();
        return refresh(context, address);
    }
    static void syncSaved(Context context) {
        String address = context.getSharedPreferences("device", Context.MODE_PRIVATE).getString("address", "");
        if (!address.isEmpty() && store(context).getBoolean(address + ".enabled", false)) refresh(context, address);
    }
    private static String refresh(Context context, String address) {
        AlarmManager.AlarmClockInfo next = context.getSystemService(AlarmManager.class).getNextAlarmClock();
        long now = System.currentTimeMillis();
        if (next == null || next.getTriggerTime() <= now) {
            PhoneAlarms.remove(context, address, SLOT);
            store(context).edit().remove(address + ".due").apply();
            return "系统时钟暂无下一闹钟；设置后点击同步";
        }
        long due = next.getTriggerTime();
        PhoneAlarms.scheduleExact(context, address, SLOT, due);
        store(context).edit().putLong(address + ".due", due).apply();
        return "已同步系统闹钟：" + Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M月d日 HH:mm"));
    }
    public static String status(Context context, String address) {
        if (!store(context).getBoolean(address + ".enabled", false)) return "";
        long due = store(context).getLong(address + ".due", 0);
        return due == 0 ? "系统闹钟同步已开启 · 等待系统下一闹钟" : "系统闹钟 · "
                + Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"));
    }
}
