package io.github.xleaptic;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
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

    void start(boolean replace) {
        found.clear(); current = null; saved = false; saving = false;
        selectedAddress = replace ? "" : address();
        status = replace ? "正在搜索附近的小米体脂秤 2" : "正在等待已添加的体脂秤";
        try { client.start(); }
        catch (RuntimeException e) { scanning = false; status = e.getMessage(); listener.message(status); }
        listener.refresh();
    }

    void show(LinearLayout p) {
        LinearLayout hero = ui.col(); ui.pad(hero, 20, 18); hero.setBackground(ui.shape(Ui.FOREST, 26));
        hero.addView(ui.display("小米体脂秤 2", 26, Ui.WHITE)); ui.gap(hero, 5);
        hero.addView(ui.text(status, 14, Ui.MINT, false)); ui.gap(hero, 12);
        String weight = current == null || !current.validWeight() || current.weightRemoved ? "—" : current.weight();
        hero.addView(ui.text(weight + (current == null || !current.validWeight() || current.weightRemoved ? "" : " kg"), 36, Ui.WHITE, true));
        if (current != null) {
            ui.gap(hero, 5);
            String quality = current.weightRemoved ? "检测到已下秤，请重新站上"
                    : !current.validWeight() ? "等待有效重量"
                    : current.complete() ? "体重与阻抗测量完成"
                    : current.stabilized ? "重量已稳定 · 正在测量阻抗" : "正在测量，请保持不动";
            if (current.impedanceOhm != null) quality += " · 阻抗 " + current.impedanceOhm + " Ω";
            hero.addView(ui.text(quality, 13, Ui.MINT, false));
        }
        String bound = address();
        if (!bound.isEmpty()) { ui.gap(hero, 6); hero.addView(ui.text(bound, 12, 0xffd8d5cd, false)); }
        long last = prefs.getLong("scale.last_time", 0);
        if (last > 0) {
            ui.gap(hero, 5);
            hero.addView(ui.text("最近保存 " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + " · "
                    + prefs.getString("scale.last_weight", "—") + " kg", 12, 0xffd8d5cd, false));
        }
        p.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout guide = ui.card(); guide.addView(ui.text("称重步骤", 17, Ui.INK, true)); ui.gap(guide, 9);
        guide.addView(ui.text("1. 赤脚站上体脂秤，让秤保持亮屏。\n2. 点击搜索；首次使用请从列表选择你的秤。\n3. 重量稳定后继续测量阻抗，两者都收到后自动保存。", 14, Ui.MUTED, false));
        ui.gap(guide, 8); guide.addView(ui.text("通过蓝牙广播接收，无需系统配对，也不会长期占用连接。", 12, Ui.CYAN, false));
        p.addView(guide, new LinearLayout.LayoutParams(-1, -2)); ui.gap(p, 10);

        if (!scanning) {
            Button start = ui.button(saved ? "再测一次" : added() ? "站上秤并开始接收" : "搜索体脂秤",
                    true, () -> listener.requestScan(false));
            ui.enable(start, !saving); p.addView(start); ui.gap(p, 6);
            if (added() && !saved) {
                Button replace = ui.button("搜索其他体脂秤", false, () -> listener.requestScan(true));
                p.addView(replace); ui.gap(p, 6);
            }
            if (saved) {
                Button body = ui.button("查看体脂数据与趋势", false, listener::showBody);
                p.addView(body); ui.gap(p, 6);
            }
        } else {
            Button stop = ui.button("停止接收", false, this::stop); p.addView(stop); ui.gap(p, 6);
        }

        if (selectedAddress.isEmpty() && !found.isEmpty()) {
            ui.section(p, "选择你的体脂秤");
            List<Candidate> devices = new ArrayList<>(found.values());
            for (Candidate device : devices) {
                String name = device.name.isEmpty() ? "小米体脂秤 2" : device.name;
                String text = name + "\n" + device.address + " · " + device.reading.weight() + " kg"
                        + (device.reading.weightRemoved || !device.reading.validWeight() ? " · 等待称重"
                        : device.reading.stabilized ? " · 已稳定" : " · 测量中");
                Button row = ui.button(text, false, () -> select(device));
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                p.addView(row, new LinearLayout.LayoutParams(-1, -2)); ui.gap(p, 6);
            }
        } else if (scanning && selectedAddress.isEmpty()) {
            p.addView(ui.text("还没有发现体脂秤。请确认你正站在秤上，并且手机屏幕已点亮。", 13, Ui.MUTED, false));
        }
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
        status = reading.weightRemoved ? "已找到体脂秤，请站上测量"
                : !reading.validWeight() ? "已找到体脂秤，等待有效重量"
                : reading.complete() ? "体重与阻抗测量完成"
                : reading.stabilized ? "重量已稳定，正在测量阻抗，请保持赤脚站立"
                : "已收到数据，请保持不动";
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
                    saving = false; status = "本次称重已保存"; listener.saved(); listener.refresh();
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
