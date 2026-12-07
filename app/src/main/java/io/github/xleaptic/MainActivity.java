package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.ManualMeasurement;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int BLE_PERMISSION = 10, ENABLE_BT = 11, LOCATION_SETTINGS = 13;
    private final Map<String, RingClient.Discovery> found = new LinkedHashMap<>();
    private SyncRuntime runtime;
    private ExecutorService storage;
    private ExecutorService network;
    private static final Comparator<RingClient.Discovery> DISCOVERY_ORDER = Comparator
            .comparing((RingClient.Discovery d) -> !d.connectable)
            .thenComparing(d -> d.match).thenComparing(d -> d.source);
    private boolean showOtherDevices;
    private Ui ui;
    private RingSession session;
    private RingClient client;
    private GesturePanel gestures;
    private PcRelayDialog relayDialog;
    private RingStore db;
    private SharedPreferences prefs;
    private RingClient.State state = RingClient.State.IDLE;
    private String status = "尚未连接戒指", address = "", deviceName = "", pendingAddress;
    private boolean closing, awaitingBluetoothResult, resumed, visible;
    private int page = 0;
    private String subpage = "";
    private int battery = -1, days;
    private boolean batteryRequested;
    private LocalDate date = LocalDate.now();
    private DayLog day = new DayLog(date, Collections.emptyList());
    private BodyMetrics body;
    private Sample latestTemperature;
    private BodyStore bodyStore;
    private BodyPanel bodyPanel;
    private ScalePanel scalePanel;
    private AssistantPanel assistantPanel;
    private boolean pendingScale, pendingScaleReplace;
    private LinearLayout root, content, nav, discoveries, healthControls, fullScreenButton;
    private TextView pageTitle;
    private Button headerBack, headerAction, previousDate, headerDate, nextDate;
    private TextView brand;
    private ScrollView scroll;
    private boolean fullScreen;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("device", MODE_PRIVATE);
        address = prefs.getString("address", "");
        deviceName = prefs.getString("name", "");
        battery = prefs.getInt("battery." + address, -1);
        days = prefs.getInt("days", 1);
        if (saved != null) {
            page = saved.getInt("page", 0);
            subpage = saved.getString("subpage", "");
            date = LocalDate.parse(saved.getString("date", LocalDate.now().toString()));
            awaitingBluetoothResult = saved.getBoolean("awaitingBluetoothResult");
            pendingAddress = saved.getString("pendingAddress");
            pendingScale = saved.getBoolean("pendingScale");
            pendingScaleReplace = saved.getBoolean("pendingScaleReplace");
            fullScreen = saved.getBoolean("fullScreen");
        }
        runtime = SyncRuntime.get(this);
        db = runtime.db;
        storage = runtime.storage;
        network = runtime.network;
        ui = new Ui(this);
        session = RingSession.get(this);
        client = session.client;
        gestures = new GesturePanel(this, session, () -> address, this::ready);
        relayDialog = new PcRelayDialog(this, ui, session);
        bodyStore = new BodyStore(this);
        bodyPanel = new BodyPanel(this, ui, bodyStore, storage, new BodyPanel.Listener() {
            @Override public void changed() {
                if (subpage.equals("body:edit")) closeSubpage();
                loadDay();
            }
            @Override public void message(String text) { MainActivity.this.message(text); }
            @Override public void assistant() { openSubpage("assistant"); }
            @Override public void editProfile() { openSubpage("body:edit"); }
        });
        scalePanel = new ScalePanel(this, ui, bodyStore, storage, new ScalePanel.Listener() {
            @Override public void requestScan(boolean replace) { beginScaleBluetooth(replace); }
            @Override public void refresh() { if (!closing && subpage.equals("device:scale")) render(false); }
            @Override public void saved() { message("体脂秤数据已保存"); loadDay(); }
            @Override public void showBody() { openPage(1); }
            @Override public void message(String text) { MainActivity.this.message(text); }
        });
        assistantPanel = new AssistantPanel(this, ui, db, bodyStore, () -> address, network, new AssistantPanel.Listener() {
            @Override public void share(JSONObject snapshot) { shareSnapshot(snapshot); }
            @Override public void shareReport(String title, String report) { shareReport(title, report); }
            @Override public void message(String text) { MainActivity.this.message(text); }
            @Override public boolean closing() { return closing; }
            @Override public void open(String target) { openSubpage(target); }
            @Override public void close() { closeSubpage(); }
            @Override public void refresh() {
                if (!closing && (subpage.equals("assistant") || subpage.startsWith("assistant:"))) render(false);
            }
            @Override public void reportReady() {
                if (!subpage.equals("assistant")) return;
                // Wait for the freshly rendered report to finish layout, then show its beginning.
                scroll.postDelayed(() -> {
                    View report = content.findViewWithTag(AssistantPanel.REPORT_TAG);
                    if (report != null) scroll.smoothScrollTo(0, Math.max(0, report.getTop() - ui.dp(12)));
                }, 160);
            }
        });
        root = ui.col(); root.setBackground(new Ui.TechBackground());
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        getWindow().setStatusBarColor(0xff000000);
        getWindow().setNavigationBarColor(Ui.PAPER);
        if (Build.VERSION.SDK_INT >= 35) {
            android.view.WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(
                    0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(0);
        }
        LinearLayout heading = ui.row(); ui.pad(heading, 20, 14);
        headerBack = ui.button("‹", false, this::closeSubpage);
        headerBack.setContentDescription("返回");
        heading.addView(headerBack, ui.dp(44), ui.dp(44)); ui.gap(heading, 10);
        pageTitle = ui.display("", 31, Ui.INK); ui.flex(heading, pageTitle);
        healthControls = ui.row();
        previousDate = headerControl("‹", "前一天", 30, () -> changeDate(date.minusDays(1)));
        headerDate = headerControl("", "查看月度活动", 66, this::showActivityMonth); headerDate.setTextSize(12);
        nextDate = headerControl("›", "后一天", 30, () -> changeDate(date.plusDays(1)));
        healthControls.addView(previousDate); ui.gap(healthControls, 2); healthControls.addView(headerDate);
        ui.gap(healthControls, 2); healthControls.addView(nextDate); ui.gap(healthControls, 6);
        fullScreenButton = ui.row(); fullScreenButton.setGravity(Gravity.CENTER);
        fullScreenButton.addView(new FitnessIconView(this, FitnessIconView.Kind.FULLSCREEN, Ui.CYAN), ui.dp(28), ui.dp(28));
        ui.click(fullScreenButton, () -> { fullScreen = !fullScreen; applyFullScreen(); }, Ui.SURFACE_2, 20);
        healthControls.addView(fullScreenButton, ui.dp(38), ui.dp(38)); heading.addView(healthControls);
        brand = ui.text("DAILY HEALTH", 10, Ui.MUTED, true); brand.setLetterSpacing(.14f);
        brand.setGravity(Gravity.CENTER); heading.addView(brand);
        headerAction = ui.button("＋", false, () -> openSubpage("body:edit"));
        headerAction.setContentDescription("个人资料");
        heading.addView(headerAction, ui.dp(44), ui.dp(44));
        root.addView(heading);
        scroll = new ScrollView(this); scroll.setFillViewport(false); scroll.setClipToPadding(false);
        content = ui.col(); content.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(22)); scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = ui.row(); nav.setBackground(ui.outline(0xf21c1c1e, 28)); nav.setPadding(ui.dp(7), ui.dp(6), ui.dp(7), ui.dp(6));
        nav.setElevation(ui.dp(3));
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, -2);
        navParams.setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(10)); root.addView(nav, navParams);
        setContentView(root);
        applyFullScreen();
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    () -> { if (subpage.isEmpty()) finish(); else closeSubpage(); });
        }
        session.attach(this);
        render(false);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out); out.putInt("page", page); out.putString("date", date.toString());
        out.putString("subpage", subpage);
        out.putBoolean("awaitingBluetoothResult", awaitingBluetoothResult);
        out.putBoolean("pendingScale", pendingScale);
        out.putBoolean("pendingScaleReplace", pendingScaleReplace);
        out.putBoolean("fullScreen", fullScreen);
        if (awaitingBluetoothResult) out.putString("pendingAddress", pendingAddress);
    }
    @Override protected void onStart() {
        super.onStart();
        visible = true;
        WorkoutTracker.get(this).restore();
        runtime.settings.ensureLocalCollection(address);
        SyncJobs.reconcile(this, runtime.settings);
        RingKeepAliveService.start(this);
        if (!address.isEmpty() && state == RingClient.State.IDLE && !awaitingBluetoothResult
                && !RingHandoff.isPaused(this, address))
            connectTo(address);
        render(false);
        loadDay();
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        updateGesturePermission();
        applyFullScreen();
    }
    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }
    @Override protected void onStop() {
        visible = false;
        scalePanel.close();
        session.releaseIdleConnection();
        super.onStop();
    }

    @Override protected void onDestroy() {
        closing = true;
        gestures.close();
        relayDialog.close();
        scalePanel.close();
        session.detach(this);
        super.onDestroy();
    }

    private void render(boolean resetScroll) { render(resetScroll, 0); }
    private void render(boolean resetScroll, int direction) {
        if (closing) return;
        int scrollY = resetScroll ? 0 : scroll.getScrollY();
        String[] titles = {"健康总览", "身体成分", "我的设备"};
        page = Math.max(0, Math.min(2, page));
        boolean detail = !subpage.isEmpty();
        pageTitle.setText(subpageTitle(titles));
        headerBack.setVisibility(detail ? View.VISIBLE : View.GONE);
        boolean healthHome = !detail && page == 0;
        healthControls.setVisibility(healthHome ? View.VISIBLE : View.GONE);
        headerDate.setText(date.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)));
        headerDate.setContentDescription("查看月度活动，当前日期 " + date.toString());
        ui.enable(nextDate, date.isBefore(LocalDate.now()));
        boolean actionVisible = !detail && page == 1 || subpage.equals("assistant")
                || subpage.equals("assistant:settings");
        headerAction.setVisibility(actionVisible ? View.VISIBLE : View.GONE);
        if (!detail && page == 1) {
            headerAction.setText("＋"); headerAction.setContentDescription("个人资料");
            headerAction.setOnClickListener(v -> openSubpage("body:edit"));
        } else if (subpage.equals("assistant")) {
            headerAction.setText("⚙"); headerAction.setContentDescription("模型设置");
            headerAction.setOnClickListener(v -> openSubpage("assistant:settings"));
        } else if (subpage.equals("assistant:settings")) {
            headerAction.setText("＋"); headerAction.setContentDescription("添加模型");
            headerAction.setOnClickListener(v -> assistantPanel.addProfile());
        }
        brand.setVisibility(!detail && page == 2 ? View.VISIBLE : View.GONE);
        nav.setVisibility(detail ? View.GONE : View.VISIBLE);
        content.removeAllViews(); nav.removeAllViews(); discoveries = null;
        if (subpage.startsWith("metric:")) {
            int index = Integer.parseInt(subpage.substring(7));
            MetricDetail.show(ui, content, day, index, latestTemperature);
        } else if (subpage.equals("body:edit")) bodyPanel.showEditor(content);
        else if (subpage.startsWith("body:")) bodyPanel.showDetail(content, subpage.substring(5));
        else if (subpage.equals("device:detail")) showDevice();
        else if (subpage.equals("device:scale")) scalePanel.show(content);
        else if (subpage.equals("assistant")) assistantPanel.show(content, date, day, body, bodyStore.height());
        else if (subpage.equals("assistant:settings")) assistantPanel.showSettings(content);
        else if (subpage.equals("assistant:edit")) assistantPanel.showEditor(content);
        else if (page == 2) showDeviceList();
        else if (page == 1) bodyPanel.show(content, bodyStore.latest());
        else new Dashboard(ui, anchor -> WorkoutDialog.show(this, ui, anchor, db, address, bodyStore, () -> render(false)),
                () -> day, () -> latestTemperature, this::syncAllData, this::ready, () -> status,
                bodyStore, () -> body, () -> render(false)).show(content, day);
        ui.gap(content, 12);
        if (!detail) {
            tab("健康", 0, FitnessIconView.Kind.ACTIVITY);
            tab("体脂", 1, FitnessIconView.Kind.BODY);
            tab("设备", 2, FitnessIconView.Kind.RING);
        }
        scroll.post(() -> scroll.scrollTo(0, scrollY));
        if (direction != 0) ui.animateIn(content, direction);
    }

    private String subpageTitle(String[] titles) {
        if (subpage.startsWith("metric:")) {
            int index = Integer.parseInt(subpage.substring(7));
            return Dashboard.LABELS[index];
        }
        if (subpage.equals("body:edit")) return "个人资料";
        if (subpage.startsWith("body:")) return BodyPanel.title(subpage.substring(5));
        if (subpage.equals("device:detail")) return "设备设置";
        if (subpage.equals("device:scale")) return "体脂秤";
        if (subpage.equals("assistant")) return "健康助手";
        if (subpage.equals("assistant:settings")) return "模型设置";
        if (subpage.equals("assistant:edit")) return assistantPanel.editorTitle();
        return titles[page];
    }

    private void tab(String name, int target, FitnessIconView.Kind icon) {
        boolean selected = target == page;
        int foreground = selected ? 0xff000000 : Ui.MUTED;
        LinearLayout item = ui.col(); item.setGravity(Gravity.CENTER);
        item.addView(new FitnessIconView(this, icon, foreground), dp(27), dp(27));
        TextView label = ui.text(name, 11, foreground, true); label.setGravity(Gravity.CENTER);
        item.addView(label);
        item.setContentDescription(name + (selected ? "，已选中" : ""));
        item.setSelected(selected);
        ui.click(item, () -> openPage(target), selected ? Ui.GREEN : Ui.SURFACE_2, 25);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(61), 1);
        params.setMargins(dp(2), 0, dp(2), 0); nav.addView(item, params);
    }
    private int dp(int value) { return ui.dp(value); }
    private Button headerControl(String label, String description, int width, Runnable action) {
        Button button = ui.button(label, false, action); button.setTextSize(15);
        button.setContentDescription(description); button.setMinHeight(dp(38)); button.setMinimumHeight(dp(38));
        button.setPadding(0, 0, 0, 0); button.setLayoutParams(new LinearLayout.LayoutParams(dp(width), dp(38)));
        return button;
    }
    private void applyFullScreen() {
        if (fullScreenButton != null) fullScreenButton.setContentDescription(fullScreen ? "退出全屏" : "进入全屏");
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (fullScreen) controller.hide(WindowInsets.Type.systemBars());
                else controller.show(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(fullScreen
                    ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION : 0);
        }
    }
    private void openPage(int next) {
        if (page == next && subpage.isEmpty()) { scroll.smoothScrollTo(0, 0); return; }
        int direction = subpage.isEmpty() ? Integer.compare(next, page) : -1;
        if (subpage.equals("device:scale")) scalePanel.close();
        page = next; subpage = ""; render(true, direction);
    }
    private void openSubpage(String next) {
        if (subpage.equals("device:scale") && !next.equals("device:scale")) scalePanel.close();
        subpage = next; render(true, 1);
    }
    private void closeSubpage() {
        if (!subpage.isEmpty()) {
            if (subpage.equals("device:scale")) scalePanel.close();
            if (subpage.equals("assistant:edit")) subpage = "assistant:settings";
            else if (subpage.equals("assistant:settings")) subpage = "assistant";
            else subpage = "";
            render(true, -1);
        }
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (!subpage.isEmpty()) closeSubpage(); else super.onBackPressed();
    }

    private void changeDate(LocalDate next) {
        int direction = Integer.compare(next.compareTo(date), 0); date = next; day = new DayLog(date, Collections.emptyList()); render(true, direction); loadDay();
    }
    private void showActivityMonth() {
        ActivityMonthDialog.show(this, ui, headerDate, address, date, db, bodyStore, storage, this::changeDate);
    }
    private void loadDay() {
        LocalDate requested = date; String ring = address;
        storage.execute(() -> {
            try {
                DayLog loaded = db.read(ring, requested);
                WorkoutStore workouts = new WorkoutStore(this);
                DayLog daily = loaded.excludingWorkoutHeartRate(workouts.records(), workouts.active(),
                        System.currentTimeMillis());
                long dayEnd = requested.plusDays(1).atStartOfDay(ZoneId.systemDefault())
                        .toInstant().toEpochMilli() - 1;
                Sample loadedTemperature = db.latestSampleRecord(ring, Sample.TEMPERATURE, dayEnd);
                BodyMetrics loadedBody = bodyStore.forDay(requested);
                runOnUiThread(() -> {
                    if (!closing && ring.equals(address) && requested.equals(date)) {
                        day = daily; body = loadedBody; latestTemperature = loadedTemperature;
                        if (page != 2) { render(false); GlassDetailDialog.refresh(); }
                    }
                });
            } catch (RuntimeException e) { error("读取本地记录失败", e); }
        });
    }

    private boolean ready() { return state == RingClient.State.READY; }
    private void syncAllData() {
        if (!ready()) { message("请先连接戒指"); return; }
        client.sync(1);
    }

    private void showDeviceList() {
        if (address.isEmpty() && !scalePanel.added()) {
            LinearLayout empty = ui.card();
            empty.addView(ui.text("暂无已添加设备", 20, Ui.INK, true)); ui.gap(empty, 7);
            empty.addView(ui.text("添加后可在这里查看设备状态和最近数据。", 13, Ui.MUTED, false));
            content.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        }
        if (!address.isEmpty()) {
            LinearLayout card = ui.card();
            if (ready() && battery < 0 && !batteryRequested) {
                batteryRequested = true;
                client.readBattery();
            }
            LinearLayout name = ui.row();
            name.addView(new FitnessIconView(this, FitnessIconView.Kind.RING, Ui.CYAN), dp(38), dp(38));
            ui.gap(name, 10);
            ui.flex(name, ui.text(deviceName.isEmpty() ? "Leaptic 戒指" : deviceName, 20, Ui.INK, true));
            name.addView(ui.text("›", 25, Ui.CYAN, false)); card.addView(name);
            ui.gap(card, 18);
            LinearLayout statusRow = ui.row();
            statusRow.addView(ui.text(connectionLabel(), 14, ready() || state == RingClient.State.SYNCING ? Ui.CYAN : Ui.MUTED, true));
            ui.flex(statusRow, new View(this));
            statusRow.addView(ui.text(battery >= 0 ? "电量 " + battery + "%" : "电量 —", 14, Ui.INK, false));
            card.addView(statusRow);
            ui.click(card, () -> openSubpage("device:detail"), Ui.SURFACE, 20);
            content.addView(card, new LinearLayout.LayoutParams(-1, -2));
        }
        if (scalePanel.added()) {
            if (!address.isEmpty()) ui.gap(content, 10);
            LinearLayout card = ui.card();
            LinearLayout name = ui.row();
            name.addView(new FitnessIconView(this, FitnessIconView.Kind.BODY, Ui.PINK), dp(38), dp(38));
            ui.gap(name, 10);
            ui.flex(name, ui.text("小米体脂秤 2", 20, Ui.INK, true));
            name.addView(ui.text("›", 25, Ui.CYAN, false)); card.addView(name);
            ui.gap(card, 18);
            LinearLayout statusRow = ui.row();
            statusRow.addView(ui.text(scalePanel.scanning() ? "接收中" : "等待称重", 14,
                    scalePanel.scanning() ? Ui.CYAN : Ui.MUTED, true));
            ui.flex(statusRow, new View(this));
            statusRow.addView(ui.text("电量 —", 14, Ui.INK, false)); card.addView(statusRow);
            ui.click(card, () -> openSubpage("device:scale"), Ui.SURFACE, 20);
            content.addView(card, new LinearLayout.LayoutParams(-1, -2));
        }
        if (address.isEmpty() || !scalePanel.added()) {
            ui.section(content, "添加设备");
            if (address.isEmpty()) action("添加戒指", true, true, () -> openSubpage("device:detail"));
            if (!scalePanel.added()) action("添加体脂秤", true, address.isEmpty(), () -> openSubpage("device:scale"));
        }
    }

    private String connectionLabel() {
        switch (state) {
            case READY: return "已连接";
            case SYNCING: return "已连接 · 同步中";
            case CONNECTING: return "连接中";
            case SCANNING: return "扫描中";
            default: return "未连接";
        }
    }

    private void showDevice() {
        boolean paused = state == RingClient.State.IDLE && RingHandoff.isPaused(this, address);
        LinearLayout card = ui.col(); ui.pad(card, 20, 18); card.setBackground(ui.shape(Ui.FOREST, 26));
        card.addView(ui.display(deviceName.isEmpty() ? "Leaptic 戒指" : deviceName, 26, Ui.WHITE));
        ui.gap(card, 5); card.addView(ui.text(status, 15, Ui.MINT, false));
        if (paused) card.addView(ui.text("已暂停自动重连。如果其他应用正在连接戒指，请先在该应用中断开。", 14, Ui.MINT, false));
        if (!address.isEmpty()) { ui.gap(card, 5); card.addView(ui.text(address
                + (battery >= 0 ? "   ·   电量 " + battery + "%" : ""), 13, 0xffd8d5cd, false)); }
        content.addView(card); ui.gap(content, 10);
        if (state == RingClient.State.IDLE || state == RingClient.State.SCANNING) {
            if (!address.isEmpty() && state == RingClient.State.IDLE)
                action(paused ? "重新连接戒指" : "连接上次使用的戒指", true, true, () -> beginBluetooth(address));
            if (state == RingClient.State.SCANNING) action("停止扫描", true, false, client::disconnect);
            else action("扫描附近戒指", true, address.isEmpty(), () -> beginBluetooth(null));
            discoveries = ui.col(); content.addView(discoveries); renderDevices();
        } else {
            String label = state == RingClient.State.CONNECTING ? "取消连接"
                    : state == RingClient.State.SYNCING ? "中止操作并断开戒指" : "断开戒指连接";
            action(label, true, false, session::disconnectByUser);
        }

        ui.section(content, "健康同步");
        long last = prefs.getLong("sync." + address, 0);
        String stamp = last == 0 ? "尚无同步记录" : "上次同步  " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + prefs.getString("result." + address, "");
        content.addView(ui.text(stamp, 14, Ui.MUTED, false)); ui.gap(content, 8);
        LinearLayout actions = ui.row(); Button period = ui.button("最近 " + days + " 天 ▾", false, this::chooseDays);
        ui.enable(period, state != RingClient.State.SYNCING); ui.flex(actions, period); ui.gap(actions, 8);
        Button sync = ui.button("开始同步", true, () -> client.sync(days));
        ui.enable(sync, ready()); ui.flex(actions, sync); content.addView(actions);
        boolean auto = runtime.settings.collects(address);
        action(auto ? "自动同步已开启 · 约每 15 分钟" : "自动同步已关闭 · 点击开启", true, false, () -> {
            runtime.settings.setLocalCollection(address, !auto);
            SyncJobs.reconcile(this, runtime.settings);
            message(!auto ? "自动同步已开启，仅保存到本机" : "自动同步已关闭"); render(false);
        });
        if (auto) content.addView(ui.text("后台状态：" + runtime.settings.status(address, 0), 12, Ui.MUTED, false));
        ui.section(content, "戒指设置");
        action("监测项目与频率", ready(), false, this::monitorSettings);
        action("手势与动作", ready(), false, () -> gestures.open());
        action("同步系统闹钟", !address.isEmpty() && state != RingClient.State.SYNCING, false,
                this::syncSystemAlarm);
        String systemAlarm = io.github.xleaptic.alarm.SystemAlarms.status(this, address);
        if (!systemAlarm.isEmpty()) content.addView(ui.text(systemAlarm, 12, Ui.MUTED, false));
    }

    private void action(String name, boolean enabled, boolean primary, Runnable action) {
        Button b = ui.button(name, primary, action); ui.enable(b, enabled); content.addView(b); ui.gap(content, 6);
    }
    private void renderDevices() {
        if (discoveries == null) return;
        discoveries.removeAllViews();
        if (found.isEmpty()) { showOtherDevices = false; return; }
        List<RingClient.Discovery> devices = new ArrayList<>(found.values());
        devices.sort(DISCOVERY_ORDER);
        int others = 0;
        for (RingClient.Discovery device : devices) {
            if (device.match == RingClient.Match.UNKNOWN) others++;
            else showDiscovery(device);
        }
        if (others == 0) return;
        Button toggle = ui.button((showOtherDevices ? "收起" : "展开") + "其他蓝牙设备（" + others + "）",
                false, () -> { showOtherDevices = !showOtherDevices; renderDevices(); });
        discoveries.addView(toggle);
        if (showOtherDevices) {
            ui.gap(discoveries, 6);
            for (RingClient.Discovery device : devices)
                if (device.match == RingClient.Match.UNKNOWN) showDiscovery(device);
        }
    }
    private String discoveryLabel(RingClient.Discovery device) {
        String title;
        switch (device.match) {
            case LAST_USED: title = "上次使用的戒指"; break;
            case COMMAND_SERVICE: title = "匹配戒指服务"; break;
            case NAME: title = "疑似戒指"; break;
            default: title = device.name.isEmpty() ? "未命名设备" : device.name;
        }
        String name = device.name.isEmpty() && device.match == RingClient.Match.LAST_USED ? deviceName : device.name;
        if (device.match != RingClient.Match.UNKNOWN && !name.isEmpty()) title += " · " + name;
        String detail;
        switch (device.source) {
            case CONNECTED: detail = "系统已连接"; break;
            case BONDED: detail = "已配对"; break;
            default: detail = device.rssi + " dBm";
        }
        if (!device.connectable) detail += " · 广播不可连接";
        return title + "\n" + device.address + " · " + detail;
    }
    private void showDiscovery(RingClient.Discovery device) {
        Button row = ui.button(discoveryLabel(device), device.connectable && device.match != RingClient.Match.UNKNOWN,
                () -> beginBluetooth(device.address));
        ui.enable(row, device.connectable);
        row.setTag(device.address);
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ui.dp(6);
        discoveries.addView(row, params);
    }
    private void chooseDays() {
        int[] values = {1,3,7};
        new AlertDialog.Builder(this).setTitle("补拉范围").setItems(new String[]{"今天","最近 3 天","最近 7 天"}, (d,i) -> {
            days = values[i]; prefs.edit().putInt("days", days).apply(); render(false);
        }).show();
    }
    private void monitorSettings() {
        io.github.xleaptic.ble.MonitoringDialog.show(this, client, db, address);
    }

    private void syncSystemAlarm() {
        if (!io.github.xleaptic.alarm.PhoneAlarms.canSchedule(this)) {
            message("请先允许“闹钟和提醒”权限");
            startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(android.net.Uri.parse("package:" + getPackageName())));
            return;
        }
        message(io.github.xleaptic.alarm.SystemAlarms.sync(this, address)); render(false);
    }

    private String[] blePermissions() {
        if (Build.VERSION.SDK_INT >= 31) return pendingAddress != null
                ? new String[]{Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT};
        return pendingAddress == null && locationAvailable()
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION} : new String[0];
    }
    private void beginBluetooth(String mac) {
        pendingScale = false;
        pendingAddress = mac;
        for (String permission : blePermissions()) if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(blePermissions(), BLE_PERMISSION);
            awaitingBluetoothResult = true;
            return;
        }
        continueBluetooth();
    }
    private void beginScaleBluetooth(boolean replace) {
        pendingScale = true; pendingScaleReplace = replace; pendingAddress = null;
        for (String permission : blePermissions()) if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(blePermissions(), BLE_PERMISSION);
            awaitingBluetoothResult = true;
            return;
        }
        continueBluetooth();
    }
    private void connectTo(String mac) {
        pendingAddress = mac;
        RingClient.Discovery device = found.get(mac);
        String connectingName = mac.equals(address) ? deviceName : "";
        if (device != null && !device.name.isEmpty()) connectingName = device.name;
        session.connect(mac, connectingName);
    }
    private void continueBluetooth() {
        BluetoothManager bt = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bt == null ? null : bt.getAdapter();
        if (adapter == null) { message("此设备没有蓝牙适配器"); return; }
        try {
            if (!adapter.isEnabled()) {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BT);
                awaitingBluetoothResult = true;
                return;
            }
            if (pendingScale) {
                scalePanel.start(pendingScaleReplace);
                return;
            }
            if (pendingAddress == null) {
                boolean locationOff = Build.VERSION.SDK_INT <= 30 && !locationAvailable();
                boolean scanNearby = Build.VERSION.SDK_INT >= 31 || !locationOff &&
                        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                found.clear(); renderDevices();
                session.scan(scanNearby);
                if (locationOff) {
                    new AlertDialog.Builder(this).setMessage("已检查系统已知戒指。打开定位可继续扫描新的附近设备。")
                            .setNegativeButton("返回设备列表",null).setPositiveButton("打开定位设置",(d,w) -> {
                                startActivityForResult(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), LOCATION_SETTINGS);
                                awaitingBluetoothResult = true;
                            }).show();
                }
            } else {
                RingHandoff.resume(this, pendingAddress);
                connectTo(pendingAddress);
            }
        } catch (SecurityException e) { error("蓝牙权限已撤销",e); }
        catch (RuntimeException e) { error("无法使用蓝牙",e); }
    }
    private boolean locationAvailable() {
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return Settings.Secure.getInt(getContentResolver(),Settings.Secure.LOCATION_MODE,0) != Settings.Secure.LOCATION_MODE_OFF;
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request == ENABLE_BT || request == LOCATION_SETTINGS) awaitingBluetoothResult = false;
        if (request == ENABLE_BT && result == RESULT_OK || request == LOCATION_SETTINGS && locationAvailable()) {
            if (pendingScale) continueBluetooth(); else beginBluetooth(pendingAddress);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == WorkoutDialog.STEP_PERMISSION) {
            WorkoutDialog.onPermissionResult(this, grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
        } else if (request == PcRelayDialog.NETWORK_PERMISSION) {
            relayDialog.onPermissionResult(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
        } else if (request == BLE_PERMISSION) {
            awaitingBluetoothResult = false;
            for (String p : blePermissions()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                if (Build.VERSION.SDK_INT <= 30 && pendingAddress == null && !pendingScale) {
                    continueBluetooth();
                    message("定位权限未开启，仅显示系统已知戒指");
                    return;
                }
                message("扫描和连接需要蓝牙权限。可在系统的应用权限中开启。"); return;
            }
            continueBluetooth();
        }
    }

    void onDevice(RingClient.Discovery device) {
        RingClient.Discovery previous = found.get(device.address);
        if (previous != null) device = previous.merge(device);
        found.put(device.address, device);
        if (discoveries == null) return;
        if (previous == null || DISCOVERY_ORDER.compare(previous, device) != 0) {
            renderDevices();
        } else {
            Button row = discoveries.findViewWithTag(device.address);
            if (row != null) {
                String label = discoveryLabel(device);
                if (!label.contentEquals(row.getText())) row.setText(label);
            }
        }
    }
    void onState(RingClient.State next, String detail) {
        String connectedRing = prefs.getString("address", "");
        if (!connectedRing.equals(address) || next == RingClient.State.READY && state == RingClient.State.CONNECTING) {
            address = connectedRing;
            deviceName = prefs.getString("name", "");
            battery = prefs.getInt("battery." + address, -1);
            batteryRequested = false;
            day = new DayLog(date, Collections.emptyList()); loadDay(); found.clear();
        }
        if (next == RingClient.State.CONNECTING) batteryRequested = false;
        state = next; status = detail;
        if (page == 2 || page == 0 && subpage.isEmpty()) render(false);
    }
    void onBattery(int percent) {
        battery = percent;
        if (!address.isEmpty()) prefs.edit().putInt("battery." + address, percent).apply();
        if (page == 2) render(false);
    }
    boolean isVisible() { return visible; }
    boolean handlesForegroundGestures() { return resumed && !isFinishing(); }
    void onWorkoutGestureStarted() {
        if (closing) return;
        if (page != 0 || !subpage.isEmpty()) openPage(0); else render(false);
    }
    boolean previewGesture(String ring, Gesture gesture) { return gestures.preview(ring, gesture); }
    void updateGesturePermission() { gestures.updatePermission(); }
    void updateRelayStatus() {
        relayDialog.update();
        if (page == 2) render(false);
    }
    void onSyncSaved(String detail) {
        status = detail;
        render(false);
        loadDay();
    }
    void onRealTimeHeartRate(int bpm) {
        MeasurementPanel.onMeasurement(ManualMeasurement.Metric.HEART_RATE, bpm);
        WorkoutDialog.onRealTimeHeartRate(bpm);
    }
    void onManualMeasurement(ManualMeasurement.Metric metric, double value) {
        MeasurementPanel.onMeasurement(metric, value);
    }
    void onManualMeasurementState(ManualMeasurement.Metric metric, String detail) {
        MeasurementPanel.onState(metric, detail);
    }
    void onRealTimeState(String detail) {
        MeasurementPanel.onState(ManualMeasurement.Metric.HEART_RATE, detail);
        WorkoutDialog.onRealTimeState(detail);
        if ((detail.contains("测量已停止") || detail.contains("中断"))
                && !MeasurementPanel.isVisible(ManualMeasurement.Metric.HEART_RATE)) loadDay();
    }
    void onSyncSaveError(Exception e) { error("保存戒指数据失败", e); }

    private void shareSnapshot(JSONObject snapshot) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_SUBJECT, "星环健康 · " + date)
                    .putExtra(Intent.EXTRA_TEXT, snapshot.toString(2));
            startActivity(Intent.createChooser(intent, "分享脱敏健康数据"));
        } catch (Exception e) { message("无法分享数据 · " + e.getMessage()); }
    }

    private void shareReport(String title, String report) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, report);
            startActivity(Intent.createChooser(intent, "分享 AI 健康报告"));
        } catch (Exception e) { message("无法分享报告 · " + e.getMessage()); }
    }

    private void message(String msg) {
        if (!closing) Toast.makeText(this,msg,Toast.LENGTH_LONG).show();
    }
    private void error(String msg, Exception e) { runOnUiThread(() -> message(msg + " · " + e.getMessage())); }
}
