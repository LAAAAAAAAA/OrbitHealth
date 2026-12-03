package io.github.xleaptic.ble;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Predicate;

import io.github.xleaptic.R;
import io.github.xleaptic.alarm.PhoneAlarms;
import io.github.xleaptic.protocol.AlarmTable;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;

public final class DeviceDialogs {
    private static final String[] DAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private DeviceDialogs() {}

    public static void alarms(Activity activity, RingClient ring, String address) {
        long connection = ring.readyConnection();
        if (connection < 0) {
            phoneAlarms(activity, address, false);
            return;
        }
        if (ring.alarmSlotsRejected()) {
            bulkAlarms(activity,ring,address,connection);
            return;
        }
        ring.readAlarms(slots -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (slots.isEmpty()) {
                if (ring.alarmSlotsRejected()) {
                    bulkAlarms(activity,ring,address,connection);
                } else {
                    new AlertDialog.Builder(activity).setTitle("未读到戒指闹钟")
                            .setMessage("设备页显示了读取结果。也可在手机上定时，到点连接戒指并发送震动。")
                            .setPositiveButton("手机定时", (d,w) -> phoneAlarms(activity,address,false))
                            .setNegativeButton("关闭", null).show();
                }
                return;
            }
            String[] names = new String[slots.size()];
            for (int i = 0; i < slots.size(); i++) {
                Alarm alarm = slots.get(i);
                String description = empty(alarm) ? "空闲" : time(alarm.hour, alarm.minute)
                        + " · " + repeat(alarm.weekMask) + (alarm.enabled ? " · 已启用" : " · 已关闭");
                names[i] = "槽位 " + (alarm.index + 1) + "　" + description;
            }
            new AlertDialog.Builder(activity)
                    .setTitle("戒指闹钟")
                    .setItems(names, (d, index) -> {
                        if (!available(activity,ring,connection)) return;
                        Alarm slot = slots.get(index);
                        Predicate<Alarm> save = alarm -> {
                            if (!available(activity,ring,connection)) return false;
                            ring.saveAlarm(alarm);
                            return true;
                        };
                        edit(activity,"戒指闹钟",slot,empty(slot),save,
                                () -> save.test(new Alarm(slot.index, false, 0, 0, 0)));
                    })
                    .setNeutralButton("手机定时",(d,w) -> phoneAlarms(activity,address,false))
                    .setNegativeButton("关闭", null).show();
        });
    }

    private static void bulkAlarms(Activity activity, RingClient ring, String address, long connection) {
        ring.readAlarmTable((table,answered) -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (table == null) {
                if (!answered) Toast.makeText(activity,"未读到完整内置闹钟表，可重新连接后重试",Toast.LENGTH_LONG).show();
                phoneAlarms(activity,address,answered);
                return;
            }
            ArrayList<String> rows = new ArrayList<>();
            for (int i=0; i<table.size(); i++) {
                Alarm a = table.alarm(i);
                String label = table.label(i);
                rows.add(time(a.hour,a.minute) + " · " + repeat(a.weekMask)
                        + (a.enabled ? " · 已启用" : " · 已关闭") + (label.isEmpty() ? "" : " · " + label));
            }
            if (table.size() < 255) rows.add("添加内置闹钟");
            new AlertDialog.Builder(activity).setTitle("戒指内置闹钟")
                    .setItems(rows.toArray(new String[0]),(d,i) -> {
                        if (!available(activity,ring,connection)) return;
                        boolean fresh = i == table.size();
                        Alarm slot = fresh ? new Alarm(i,true,7,0,0) : table.alarm(i);
                        edit(activity,"戒指内置",slot,fresh,a -> {
                            if (!available(activity,ring,connection)) return false;
                            ring.saveAlarmTable(table,table.with(a));
                            return true;
                        },() -> {
                            if (available(activity,ring,connection)) ring.saveAlarmTable(table,table.without(i));
                        });
                    }).setNeutralButton("手机定时",(d,w) -> phoneAlarms(activity,address,false))
                    .setNegativeButton("关闭",null).show();
        });
    }

    private static void phoneAlarms(Activity activity, String address, boolean rejected) {
        ArrayList<Alarm> alarms = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        int firstFree = -1;
        for (int i = 0; i < 8; i++) {
            Alarm a = PhoneAlarms.read(activity,address,i);
            if (a == null) {
                if (firstFree < 0) firstFree = i;
            } else {
                alarms.add(a);
                labels.add(time(a.hour,a.minute) + " · " + repeat(a.weekMask) + (a.enabled ? " · 已启用" : " · 已关闭"));
            }
        }
        int free = firstFree;
        if (free >= 0) labels.add("添加闹钟");
        LinearLayout body = form(activity);
        android.widget.TextView intro = new android.widget.TextView(activity);
        String text = (rejected ? "此固件未提供可编辑的内置闹钟。\n" : "")
                + "手机到点后会连接戒指并发送一次震动。请保持手机开机、蓝牙开启，并将戒指放在连接范围内。";
        if (!PhoneAlarms.canSchedule(activity)) text += "\n需允许系统“闹钟和提醒”后才能启用。";
        String missed = activity.getSharedPreferences("alarm_delivery", Activity.MODE_PRIVATE).getString(address,"");
        if (!missed.isEmpty()) text += "\n上次未送达：" + missed;
        intro.setText(text);
        body.addView(intro);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("手机定时 · 戒指震动")
                .setView(scroll).setNegativeButton("关闭",null).create();
        for (int i = 0; i < labels.size(); i++) {
            final boolean create = i == alarms.size();
            Alarm slot = create ? new Alarm(free,true,7,0,0) : alarms.get(i);
            Button b = new Button(activity);
            b.setText(labels.get(i));
            b.setAllCaps(false);
            body.addView(b);
            b.setOnClickListener(v -> {
                dialog.dismiss();
                edit(activity,"手机定时",slot,create,
                        alarm -> savePhoneAlarm(activity,address,alarm),
                        () -> {
                            PhoneAlarms.remove(activity,address,slot.index);
                            Toast.makeText(activity,"已删除手机闹钟",Toast.LENGTH_SHORT).show();
                        });
            });
        }
        dialog.show();
    }

    private static boolean savePhoneAlarm(Activity activity, String address, Alarm alarm) {
        if (alarm.enabled && Build.VERSION.SDK_INT >= 31 &&
                activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 8030);
            return false;
        }
        if (alarm.enabled && !PhoneAlarms.canSchedule(activity) && Build.VERSION.SDK_INT >= 31) {
            new AlertDialog.Builder(activity).setTitle("允许闹钟和提醒")
                    .setMessage("在系统设置中允许 " + activity.getString(R.string.app_name) + " 设置精确闹钟，返回后点保存。")
                    .setPositiveButton("打开设置",(d,w) -> activity.startActivity(new Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:" + activity.getPackageName()))))
                    .setNegativeButton("取消",null).show();
            return false;
        }
        try {
            PhoneAlarms.save(activity,address,alarm);
        } catch (SecurityException e) {
            Toast.makeText(activity,"未能保存手机闹钟，请检查闹钟权限",Toast.LENGTH_LONG).show();
            return false;
        }
        Toast.makeText(activity,alarm.enabled ? "已设置手机定时戒指震动" : "已关闭此手机闹钟",Toast.LENGTH_SHORT).show();
        if (alarm.enabled && Build.VERSION.SDK_INT >= 33 &&
                activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 8031);
        return true;
    }

    private static boolean empty(Alarm alarm) {
        return !alarm.enabled && alarm.hour == 0 && alarm.minute == 0 && alarm.weekMask == 0;
    }

    private static String time(int hour, int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    private static String repeat(int mask) {
        if (mask == 0) return "仅一次";
        if (mask == 127) return "每天";
        if (mask == 31) return "工作日";
        ArrayList<String> selected = new ArrayList<>();
        for (int i = 0; i < DAYS.length; i++) {
            if ((mask & (1 << i)) != 0) selected.add(DAYS[i]);
        }
        return String.join("、", selected);
    }

    private static LinearLayout form(Activity activity) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);
        return layout;
    }

    private static void edit(Activity activity, String title, Alarm slot, boolean fresh,
                             Predicate<Alarm> save, Runnable clear) {
        LinearLayout layout = form(activity);
        int[] clock = {fresh ? 7 : slot.hour, slot.minute};
        int[] mask = {slot.weekMask};
        CheckBox enabled = new CheckBox(activity);
        enabled.setText("启用闹钟");
        enabled.setChecked(fresh || slot.enabled);
        layout.addView(enabled);
        Button pickTime = new Button(activity);
        pickTime.setText(time(clock[0], clock[1]));
        pickTime.setOnClickListener(v -> new TimePickerDialog(activity, (picker, hour, minute) -> {
            clock[0] = hour;
            clock[1] = minute;
            pickTime.setText(time(hour, minute));
        }, clock[0], clock[1], true).show());
        layout.addView(pickTime);
        Button days = new Button(activity);
        days.setText("重复 · " + repeat(mask[0]));
        days.setOnClickListener(v -> {
            boolean[] checks = new boolean[7];
            for (int i = 0; i < checks.length; i++) checks[i] = (mask[0] & (1 << i)) != 0;
            new AlertDialog.Builder(activity).setTitle("重复日期")
                    .setMultiChoiceItems(DAYS, checks, (d, i, checked) -> checks[i] = checked)
                    .setPositiveButton("确定", (d, which) -> {
                        mask[0] = 0;
                        for (int i = 0; i < checks.length; i++) {
                            if (checks[i]) mask[0] |= 1 << i;
                        }
                        days.setText("重复 · " + repeat(mask[0]));
                    }).setNegativeButton("取消", null).show();
        });
        layout.addView(days);
        AlertDialog.Builder editor = new AlertDialog.Builder(activity)
                .setTitle(title + " · 闹钟 " + (slot.index + 1)).setView(layout)
                .setPositiveButton("保存", null).setNegativeButton("取消", null);
        if (!fresh) editor.setNeutralButton("删除", (d, which) -> clear.run());
        AlertDialog dialog = editor.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (save.test(new Alarm(slot.index,enabled.isChecked(),clock[0],clock[1],mask[0])))
                dialog.dismiss();
        });
    }

    private static boolean available(Activity activity, RingClient ring, long connection) {
        if (connection > 0 && ring.readyConnection() == connection) return true;
        Toast.makeText(activity, "请在戒指连接就绪后重新打开", Toast.LENGTH_SHORT).show();
        return false;
    }
}
