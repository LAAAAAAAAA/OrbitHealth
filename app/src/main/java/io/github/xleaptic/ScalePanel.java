package io.github.xleaptic;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.xleaptic.scale.ScaleClient;
import io.github.xleaptic.scale.ScaleParser;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Orbit Health 2.0 Xiaomi Scale 2 radar weighing experience with PulseRingView
 * and 3-stage progress indicators (Step On -> Stabilized -> Impedance Complete).
 */
final class ScalePanel {
    interface Listener {
        void requestScan(boolean replace);
        void refresh();
        void saved();
        void showBody();
        void message(String text);
    }

    private static final class Candidate {
        final String address, name;
        final int rssi;
        final ScaleParser.Reading reading;
        Candidate(String address, String name, int rssi, ScaleParser.Reading reading) {
            this.address = address; this.name = name; this.rssi = rssi; this.reading = reading;
        }
    }

    private final Activity activity;
    private final Ui ui;
    private final BodyStore store;
    private final ExecutorService storage;
    private final Listener listener;
    private final SharedPreferences prefs;
    private final ScaleClient client;
    private final Map<String, Candidate> found = new LinkedHashMap<>();
    private String selectedAddress = "", status = "尚未添加体脂秤";
    private ScaleParser.Reading current;
    private boolean scanning, saving, saved;

    ScalePanel(Activity activity, Ui ui, BodyStore store, ExecutorService storage, Listener listener) {
        this.activity = activity; this.ui = ui; this.store = store; this.storage = storage; this.listener = listener;
        prefs = activity.getSharedPreferences("device", Context.MODE_PRIVATE);
        selectedAddress = address();
        if (!selectedAddress.isEmpty()) status = "已添加 · 等待称重";
        client = new ScaleClient(activity, new ScaleClient.Listener() {
            @Override public void reading(String address, String name, int rssi, ScaleParser.Reading reading) {
                activity.runOnUiThread(() -> onReading(address, name, rssi, reading));
            }
            @Override public void state(boolean active, String text) {
                activity.runOnUiThread(() -> {
                    scanning = active; status = text; listener.refresh();
                });
            }
        });
    }

    String address() { return prefs.getString("scale.address", ""); }
    boolean added() { return !address().isEmpty(); }
    boolean scanning() { return scanning; }
    String lastWeightSummary() {
        long last = prefs.getLong("scale.last_time", 0);
        if (last <= 0) return "尚无称重记录";
        return Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")) + " · "
                + prefs.getString("scale.last_weight", "—") + " kg";
    }

    void start(boolean replace) {
        found.clear(); current = null; saved = false; saving = false;
        selectedAddress = replace ? "" : address();
        status = replace ? "正在搜索附近的小米体脂秤 2" : "正在监听体脂秤广播";
        try { client.start(); }
        catch (RuntimeException e) { scanning = false; status = e.getMessage(); listener.message(status); }
        listener.refresh();
    }

    void show(LinearLayout p) {
        // 1) Radar Weighing Hero Card
        LinearLayout hero = ui.heroCard();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout topRow = ui.row();
        topRow.addView(ui.eyebrow("XIAOMI BODY SCALE 2", ui.t.teal));
        ui.flex(topRow, new View(activity));
        topRow.addView(ui.pill(saved ? "已保存" : scanning ? "监听中" : added() ? "就绪" : "未添加",
                saved ? ui.t.green : scanning ? ui.t.teal : ui.t.inkMuted));
        hero.addView(topRow, new LinearLayout.LayoutParams(-1, -2));
        ui.gap(hero, 14);

        boolean validW = current != null && current.validWeight() && !current.weightRemoved;
        String weightLabel = validW ? current.weight() : "—";
        float stepProgress = saved || (current != null && current.complete()) ? 1f
                : (validW && current.stabilized) ? 0.68f
                : validW ? 0.36f : (scanning ? 0.15f : 0f);
        int ringAccent = saved ? ui.t.green : ui.t.teal;

        PulseRingView radar = new PulseRingView(activity, ui.t, ringAccent);
        radar.setProgress(stepProgress);
        radar.setLabels(weightLabel, validW ? "kg" : (scanning ? "请上秤" : "待开始"));
        radar.setPulsing(scanning);
        hero.addView(radar, ui.dp(178), ui.dp(178));
        ui.gap(hero, 10);

        TextView statusView = ui.text(status, 14, ui.t.ink, true);
        statusView.setGravity(Gravity.CENTER);
        hero.addView(statusView);

        if (current != null && current.impedanceOhm != null) {
            ui.gap(hero, 4);
            hero.addView(ui.tnum("生物阻抗 " + current.impedanceOhm + " Ω", 12, ui.t.teal, true));
        }

        // 3-step live stage pills
        ui.gap(hero, 14);
        LinearLayout steps = ui.row();
        boolean s1 = validW || saved;
        boolean s2 = (validW && current.stabilized) || saved;
        boolean s3 = (current != null && current.complete()) || saved;
        ui.flex(steps, stageChip("① 站上亮屏", s1));
        ui.gap(steps, 6);
        ui.flex(steps, stageChip("② 体重稳定", s2));
        ui.gap(steps, 6);
        ui.flex(steps, stageChip("③ 测阻抗", s3));
        hero.addView(steps, new LinearLayout.LayoutParams(-1, -2));

        long last = prefs.getLong("scale.last_time", 0);
        if (last > 0) {
            ui.gap(hero, 12);
            hero.addView(ui.text("最近记录 · " + lastWeightSummary(), 11, ui.t.inkSubtle, false));
        }
        p.addView(hero);
        ui.gap(p, 12);

        // 2) Primary Actions
        if (!scanning) {
            Button start = ui.accentButton(saved ? "再测一次" : added() ? "站上秤并开始接收" : "搜索小米体脂秤 2",
                    ui.t.teal, 0xffffffff, () -> listener.requestScan(false));
            ui.enable(start, !saving);
            p.addView(start);
            ui.gap(p, 8);
            if (saved) {
                p.addView(ui.button("查看体脂成分与趋势", false, listener::showBody));
                ui.gap(p, 8);
            }
            if (added() && !saved) {
                p.addView(ui.button("更换 / 搜索其他体脂秤", false, () -> listener.requestScan(true)));
                ui.gap(p, 8);
            }
        } else {
            p.addView(ui.button("停止接收", false, this::stop));
            ui.gap(p, 8);
        }

        // Candidate list when adding/replacing scale
        if (selectedAddress.isEmpty() && !found.isEmpty()) {
            ui.section(p, "选择你的体脂秤");
            List<Candidate> devices = new ArrayList<>(found.values());
            for (Candidate device : devices) {
                LinearLayout row = ui.card();
                LinearLayout top = ui.row();
                top.addView(ui.text(device.name.isEmpty() ? "小米体脂秤 2" : device.name, 16, ui.t.ink, true));
                ui.flex(top, new View(activity));
                top.addView(ui.tnum(device.reading.weight() + " kg", 16, ui.t.teal, true));
                row.addView(top);
                ui.gap(row, 4);
                String stateText = device.reading.weightRemoved || !device.reading.validWeight() ? "等待称重"
                        : device.reading.stabilized ? "已稳定" : "测量中";
                row.addView(ui.text(device.address + " · " + device.rssi + " dBm · " + stateText, 12, ui.t.inkMuted, false));
                ui.floatingClick(row, () -> select(device));
                p.addView(row);
                ui.gap(p, 8);
            }
        } else if (scanning && selectedAddress.isEmpty()) {
            p.addView(ui.text("暂未收到广播。请确认赤脚站在秤上且秤屏已点亮。", 13, ui.t.inkMuted, false));
            ui.gap(p, 8);
        }

        // Guide card
        LinearLayout guide = ui.card();
        guide.addView(ui.text("称重小贴士", 15, ui.t.ink, true));
        ui.gap(guide, 6);
        guide.addView(ui.text("1. 赤脚双脚踩稳电极片，保持秤面亮屏。\n2. 体重数字稳定后请不要立即下秤，等待 2–3 秒完成生物阻抗采样。\n3. 通过 BLE 广播直收，无需系统蓝牙配对。",
                13, ui.t.inkMuted, false));
        p.addView(guide);
    }

    private TextView stageChip(String label, boolean done) {
        TextView v = ui.text(label + (done ? " ✓" : ""), 11, done ? ui.t.green : ui.t.inkSubtle, done);
        v.setGravity(Gravity.CENTER);
        ui.pad(v, 6, 6);
        v.setBackground(ui.shape(done ? ui.t.tint(ui.t.green) : ui.t.bgSurface2, 999));
        return v;
    }

    private void select(Candidate device) {
        selectedAddress = device.address; current = device.reading;
        prefs.edit().putString("scale.address", device.address)
                .putString("scale.name", device.name.isEmpty() ? "小米体脂秤 2" : device.name).apply();
        status = current.complete() ? "体重与阻抗测量完成"
                : current.stabilized && current.validWeight() && !current.weightRemoved
                ? "重量已稳定，正在测量阻抗，请保持赤脚站立" : "已选择体脂秤，正在等待稳定重量";
        listener.refresh();
        if (current.complete()) saveStable();
    }

    private void onReading(String address, String name, int rssi, ScaleParser.Reading reading) {
        if (selectedAddress.isEmpty()) {
            Candidate previous = found.get(address);
            String knownName = name.isEmpty() && previous != null ? previous.name : name;
            found.put(address, new Candidate(address, knownName, rssi, reading));
            listener.refresh();
            return;
        }
        if (!selectedAddress.equals(address)) return;
        current = reading;
        status = reading.weightRemoved ? "已找到体脂秤，请重新站上"
                : !reading.validWeight() ? "已找到体脂秤，等待有效重量"
                : reading.complete() ? "体重与阻抗测量完成"
                : reading.stabilized ? "重量已稳定，正在测量生物阻抗，请保持静止"
                : "正在接收实时重量，请保持不动";
        listener.refresh();
        if (reading.complete()) saveStable();
    }

    private void saveStable() {
        if (saving || saved || current == null || !current.complete()) return;
        saving = true; saved = true;
        client.stop(null); scanning = false; status = "正在保存本次体重与阻抗";
        final ScaleParser.Reading reading = current;
        final long measuredAt = System.currentTimeMillis();
        storage.execute(() -> {
            try {
                store.save(new BodyMetrics(measuredAt, reading.weightKg, null, null, null,
                        null, null, reading.impedanceOhm == null ? null : reading.impedanceOhm.doubleValue(),
                        "xiaomi_scale_2"));
                store.recomputeScaleEstimates();
                prefs.edit().putLong("scale.last_time", measuredAt)
                        .putString("scale.last_weight", reading.weight()).apply();
                activity.runOnUiThread(() -> {
                    saving = false; status = "本次称重与体脂估算已保存";
                    listener.saved(); listener.refresh();
                });
            } catch (RuntimeException e) {
                activity.runOnUiThread(() -> {
                    saving = false; saved = false; status = "保存失败";
                    listener.message("保存体脂秤数据失败 · " + e.getMessage()); listener.refresh();
                });
            }
        });
    }

    void stop() { client.stop("已停止接收"); }
    void close() {
        client.close();
        if (scanning) status = "已停止接收";
        scanning = false;
    }
}
