package io.github.xleaptic.ble;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

import io.github.xleaptic.protocol.DeviceCommands.Alarm;

public final class DeviceDialogs {
    private static final String[] DAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private DeviceDialogs() {}

    public static void alarms(Activity activity, RingClient ring) {
        long connection = ring.readyConnection();
        if (!available(activity, ring, connection)) return;
        ring.readAlarms(slots -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (slots.isEmpty()) {
                Toast.makeText(activity, "戒指未返回可编辑的闹钟槽位", Toast.LENGTH_LONG).show();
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
                    .setItems(names, (d, index) -> edit(activity, ring, connection, slots.get(index)))
                    .setNegativeButton("关闭", null).show();
        });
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

    private static void edit(Activity activity, RingClient ring, long connection, Alarm slot) {
        if (!available(activity, ring, connection)) return;
        LinearLayout layout = form(activity);
        int[] clock = {empty(slot) ? 7 : slot.hour, slot.minute};
        int[] mask = {slot.weekMask};
        CheckBox enabled = new CheckBox(activity);
        enabled.setText("启用闹钟");
        enabled.setChecked(empty(slot) || slot.enabled);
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
                .setTitle("闹钟槽位 " + (slot.index + 1)).setView(layout)
                .setPositiveButton("保存", (d, which) -> {
                    if (available(activity, ring, connection))
                        ring.saveAlarm(new Alarm(slot.index, enabled.isChecked(), clock[0], clock[1], mask[0]));
                }).setNegativeButton("取消", null);
        if (!empty(slot)) {
            editor.setNeutralButton("清空", (d, which) -> {
                if (available(activity, ring, connection))
                    ring.saveAlarm(new Alarm(slot.index, false, 0, 0, 0));
            });
        }
        editor.show();
    }

    public static void push(Activity activity, RingClient ring) {
        long connection = ring.readyConnection();
        if (!available(activity, ring, connection)) return;
        EditText message = new EditText(activity);
        message.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        message.setMinLines(2);
        message.setHint("输入文字，最多 66 个 UTF-8 字节");
        LinearLayout layout = form(activity);
        layout.addView(message, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("向戒指发送文字").setView(layout)
                .setPositiveButton("发送", null).setNegativeButton("取消", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!available(activity, ring, connection)) {
                dialog.dismiss();
                return;
            }
            try {
                ring.pushText(message.getText().toString());
                dialog.dismiss();
            } catch (IllegalArgumentException ex) {
                message.setError("请输入 1 至 66 个 UTF-8 字节的文字");
            }
        });
    }

    private static boolean available(Activity activity, RingClient ring, long connection) {
        if (connection > 0 && ring.readyConnection() == connection) return true;
        Toast.makeText(activity, "请在戒指连接就绪后重新打开", Toast.LENGTH_SHORT).show();
        return false;
    }
}
