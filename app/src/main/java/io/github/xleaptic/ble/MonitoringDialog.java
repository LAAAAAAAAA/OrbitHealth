package io.github.xleaptic.ble;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.Monitoring.Metric;

public final class MonitoringDialog {
    private MonitoringDialog() {}

    public static void show(Activity activity, RingClient ring) {
        long connection = ring.readyConnection();
        if (connection < 0) return;
        ring.readMonitoring(settings -> {
            if (activity.isFinishing() || activity.isDestroyed() || ring.readyConnection() != connection) return;
            Metric[] metrics = Metric.values();
            String[] rows = new String[metrics.length];
            for (int i = 0; i < metrics.length; i++) {
                Monitoring item = settings.get(metrics[i]);
                rows[i] = metrics[i].label + "　";
                if (item == null) { rows[i] += "读取失败"; continue; }
                rows[i] += item.enabled ? "开启" : "关闭";
                if (item.minimum == 0) rows[i] += " · 固件定频";
                else if (item.interval > 0) rows[i] += " · " + item.interval + " " + item.metric.unit;
                else rows[i] += " · 间隔未报告";
            }
            new AlertDialog.Builder(activity).setTitle("选择监测项目").setItems(rows, (d, i) -> {
                Monitoring item = settings.get(metrics[i]);
                if (item == null) {
                    Toast.makeText(activity, "未能读取此项设置，请重新连接后再试", Toast.LENGTH_LONG).show();
                } else edit(activity, ring, connection, item);
            }).setNegativeButton("关闭", null).show();
        });
    }

    private static void edit(Activity activity, RingClient ring, long connection, Monitoring item) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, 0);
        CheckBox enabled = new CheckBox(activity);
        enabled.setText("开启" + item.metric.label + "监测");
        enabled.setChecked(item.enabled);
        form.addView(enabled);
        TextView label = new TextView(activity);
        form.addView(label);
        EditText period = new EditText(activity);
        if (item.minimum > 0) {
            String unit = item.metric.unit;
            String title = "采样间隔（" + unit + "）";
            label.setText(title);
            period.setContentDescription(title);
            period.setSingleLine();
            period.setInputType(InputType.TYPE_CLASS_NUMBER);
            if (item.interval > 0) period.setText(String.valueOf(item.interval));
            period.setHint(item.interval == 0 ? "设备未报告；留空保留原设置" : item.minimum + "–" + item.maximum());
            form.addView(period);
            if (item.metric == Metric.PRESSURE) {
                TextView note = new TextView(activity);
                note.setText("设备报告最小间隔为 " + item.minimum + "，此固件未声明时间单位。");
                form.addView(note);
            }
        } else {
            label.setText("此项可独立开关，采样间隔由戒指固件控制。");
        }
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(item.metric.label + "监测")
                .setView(form).setNegativeButton("取消", null).setPositiveButton("应用到戒指", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int interval = item.interval;
            String text = period.getText().toString().trim();
            if (item.minimum > 0 && !text.isEmpty()) {
                try { interval = Integer.parseInt(text); } catch (NumberFormatException e) { interval = -1; }
                if (interval < item.minimum || interval > item.maximum()) {
                    period.setError("请输入 " + item.minimum + "–" + item.maximum() + " 内的整数");
                    return;
                }
            }
            if (ring.readyConnection() != connection) {
                Toast.makeText(activity, "连接已变化，请重新读取设置", Toast.LENGTH_LONG).show();
            } else if (enabled.isChecked() != item.enabled || interval != item.interval) {
                ring.writeMonitoring(item, enabled.isChecked(), interval);
            }
            dialog.dismiss();
        });
    }
}
