package io.github.xleaptic.ble;

import android.app.Activity;
import android.app.Dialog;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.GlassDetailDialog;
import io.github.xleaptic.RingStore;
import io.github.xleaptic.Ui;
import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.Monitoring.Metric;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Unified Glass Bottom Sheet for ring monitoring switches and sampling intervals. */
public final class MonitoringDialog {
    private MonitoringDialog() { }

    public static void show(Activity activity, RingClient ring, RingStore store, String address) {
        long connection = ring.readyConnection();
        if (connection < 0) return;
        ring.readMonitoring(settings -> {
            if (activity.isFinishing() || activity.isDestroyed() || ring.readyConnection() != connection) return;
            Ui ui = new Ui(activity);
            Metric[] metrics = Metric.values();

            GlassDetailDialog.showBottomSheet(ui, "监测项目与频率",
                    "最近采样反映当前运行状态，长期稳定需跨两个采样周期观察", content -> {
                LinearLayout list = ui.card();
                ui.pad(list, 0, 4);
                for (int i = 0; i < metrics.length; i++) {
                    final Metric metric = metrics[i];
                    final Monitoring item = settings.get(metric);

                    LinearLayout row = ui.row();
                    ui.pad(row, 16, 13);

                    LinearLayout info = ui.col();
                    LinearLayout titleRow = ui.row();
                    titleRow.addView(ui.text(metric.label, 15, ui.t.ink, true));
                    ui.gap(titleRow, 8);
                    if (item == null) {
                        titleRow.addView(ui.pill("读取失败", ui.t.orange));
                    } else if (item.enabled) {
                        String freq = item.minimum == 0 ? "固件定频"
                                : item.interval > 0 ? item.interval + " " + item.metric.unit : "已开启";
                        titleRow.addView(ui.pill(freq, ui.t.green));
                    } else {
                        titleRow.addView(ui.pill("已关闭", ui.t.inkMuted));
                    }
                    info.addView(titleRow);

                    if (item != null && item.enabled) {
                        ui.gap(info, 3);
                        info.addView(ui.text(sampling(store, address, metric, item), 11, ui.t.inkMuted, false));
                    }
                    ui.flex(row, info);
                    row.addView(ui.text("›", 18, ui.t.inkSubtle, false));

                    row.setOnClickListener(v -> {
                        ui.hapticTick(v);
                        if (item == null) Toast.makeText(activity, "未能读取此项设置，请重连后再试", Toast.LENGTH_LONG).show();
                        else edit(activity, ui, ring, connection, item);
                    });
                    list.addView(row);
                    if (i + 1 < metrics.length) list.addView(ui.divider());
                }
                content.addView(list);
            });
        });
    }

    private static String sampling(RingStore store, String address, Metric metric, Monitoring item) {
        String field;
        switch (metric) {
            case HEART_RATE: field = Sample.HEART_RATE; break;
            case HRV: field = Sample.HRV; break;
            case OXYGEN: field = Sample.SPO2; break;
            case PRESSURE: field = Sample.PRESSURE; break;
            case TEMPERATURE: field = Sample.TEMPERATURE; break;
            default: throw new AssertionError(metric);
        }
        Long latest = store.latestSample(address, field);
        if (latest == null) return "● 已开启 · 暂无采样记录";
        long age = Math.max(0, System.currentTimeMillis() - latest);
        String time = Instant.ofEpochMilli(latest).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M/d HH:mm"));
        String freshness;
        if (metric == Metric.PRESSURE || item.interval <= 0) freshness = "周期未确认";
        else {
            long unit = metric == Metric.TEMPERATURE ? 1000L : 60000L;
            freshness = age <= Math.max(unit, item.interval * unit * 2L) ? "正常" : "可能滞后";
        }
        return "最近 " + time + "（" + (age / 60000) + " 分钟前）· " + freshness;
    }

    private static void edit(Activity activity, Ui ui, RingClient ring, long connection, Monitoring item) {
        final boolean[] enabledState = {item.enabled};
        final Dialog[] holder = new Dialog[1];
        holder[0] = GlassDetailDialog.showBottomSheet(ui, item.metric.label + "监测",
                item.minimum > 0 ? "可自定义采样间隔（" + item.minimum + "–" + item.maximum() + " " + item.metric.unit + "）"
                        : "采样间隔由戒指固件控制", content -> {
            LinearLayout card = ui.card();

            final LinearLayout switchWrap = ui.col();
            Runnable[] rebuildSwitch = new Runnable[1];
            rebuildSwitch[0] = () -> {
                switchWrap.removeAllViews();
                switchWrap.addView(ui.toggleRow("开启" + item.metric.label + "自动监测", null,
                        enabledState[0], next -> { enabledState[0] = next; rebuildSwitch[0].run(); }));
            };
            rebuildSwitch[0].run();
            card.addView(switchWrap);

            final EditText[] periodRef = new EditText[1];
            if (item.minimum > 0) {
                ui.gap(card, 12);
                card.addView(ui.divider());
                ui.gap(card, 12);
                card.addView(ui.text("采样间隔（" + item.metric.unit + "）", 12, ui.t.inkMuted, true));
                ui.gap(card, 6);
                EditText period = ui.input(item.minimum + "–" + item.maximum(), false);
                period.setInputType(InputType.TYPE_CLASS_NUMBER);
                if (item.interval > 0) period.setText(String.valueOf(item.interval));
                periodRef[0] = period;
                card.addView(period);

                // Quick preset interval pills
                int[] presets = {5, 15, 30, 60};
                LinearLayout chips = ui.row();
                boolean anyChip = false;
                for (int preset : presets) {
                    if (preset < item.minimum || preset > item.maximum()) continue;
                    anyChip = true;
                    TextView chip = ui.pill(preset + " " + item.metric.unit, ui.t.blue);
                    chip.setOnClickListener(v -> {
                        ui.hapticTick(v);
                        period.setText(String.valueOf(preset));
                    });
                    chips.addView(chip);
                    ui.gap(chips, 6);
                }
                if (anyChip) {
                    ui.gap(card, 8);
                    card.addView(chips);
                }
                if (item.metric == Metric.PRESSURE) {
                    ui.gap(card, 6);
                    card.addView(ui.text("设备报告最小间隔为 " + item.minimum + "，此固件未声明时间单位。",
                            11, ui.t.inkSubtle, false));
                }
            }
            content.addView(card);
            ui.gap(content, 14);

            content.addView(ui.accentButton("应用到戒指", ui.t.blue, 0xffffffff, () -> {
                int interval = item.interval;
                if (periodRef[0] != null) {
                    String text = periodRef[0].getText().toString().trim();
                    if (!text.isEmpty()) {
                        try { interval = Integer.parseInt(text); } catch (NumberFormatException e) { interval = -1; }
                        if (interval < item.minimum || interval > item.maximum()) {
                            periodRef[0].setError("请输入 " + item.minimum + "–" + item.maximum() + " 内的整数");
                            return;
                        }
                    }
                }
                if (ring.readyConnection() != connection) {
                    Toast.makeText(activity, "连接已变化，请重新读取设置", Toast.LENGTH_LONG).show();
                } else if (enabledState[0] != item.enabled || interval != item.interval) {
                    ring.writeMonitoring(item, enabledState[0], interval);
                    Toast.makeText(activity, "已下发" + item.metric.label + "监测设置", Toast.LENGTH_SHORT).show();
                }
                if (holder[0] != null) holder[0].dismiss();
            }));
        });
    }
}
