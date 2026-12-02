package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;

public final class MainActivity extends Activity implements RingClient.Listener {
    private static final int BLE_PERMISSION = 10, ENABLE_BT = 11, HEALTH_PERMISSION = 12, LOCATION_SETTINGS = 13;
    private final Map<String, RingClient.Discovery> found = new LinkedHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SyncRuntime runtime;
    private ExecutorService storage;
    private ExecutorService network;
    private Ui ui;
    private RingClient client;
    private RingStore db;
    private SharedPreferences prefs;
    private RingClient.State state = RingClient.State.IDLE;
    private String status = "尚未连接戒指", address = "", deviceName = "", pendingAddress, connectingName;
    private boolean devicePage, uploading, closing, visible;
    private int battery = -1, days;
    private LocalDate date = LocalDate.now();
    private DayLog day = new DayLog(date, Collections.emptyList());
    private LocalDate pendingHealth;
    private String pendingHealthRing;
    private LinearLayout root, content, nav, discoveries;
    private TextView pageTitle;
    private ScrollView scroll;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("device", MODE_PRIVATE);
        address = prefs.getString("address", "");
        deviceName = prefs.getString("name", "");
        days = prefs.getInt("days", 1);
        if (saved != null) {
            devicePage = saved.getBoolean("devicePage");
            date = LocalDate.parse(saved.getString("date", LocalDate.now().toString()));
        }
        runtime = SyncRuntime.get(this);
        db = runtime.db;
        storage = runtime.storage;
        network = runtime.network;
        ui = new Ui(this);
        client = new RingClient(this, this);
        root = ui.col(); root.setBackgroundColor(Ui.PAPER);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        android.view.View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        if (Build.VERSION.SDK_INT >= 35) getWindow().getInsetsController()
                .setSystemBarsAppearance(android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        LinearLayout heading = ui.row(); ui.pad(heading, 20, 12);
        pageTitle = ui.text("", 28, Ui.INK, true); ui.flex(heading, pageTitle);
        TextView brand = ui.text("xleaptic", 17, Ui.GREEN, true);
        brand.setTypeface(Typeface.create("sans-serif", Typeface.BOLD_ITALIC)); heading.addView(brand);
        root.addView(heading);
        scroll = new ScrollView(this); scroll.setFillViewport(true);
        content = ui.col(); ui.pad(content, 16, 6); scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = ui.row(); ui.pad(nav, 14, 8); root.addView(nav);
        setContentView(root); render(false);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out); out.putBoolean("devicePage", devicePage); out.putString("date", date.toString());
    }
    @Override protected void onStart() {
        super.onStart();
        visible = true;
        SyncJobs.reconcile(this, runtime.settings);
        SyncJobs.requestExports(this, runtime.settings, address);
        render(false);
        loadDay();
    }

    @Override protected void onStop() {
        visible = false;
        if (runtime.settings.collects(address) && idleOffscreen()) client.disconnect();
        super.onStop();
    }

    @Override protected void onDestroy() {
        closing = true; client.close();
        BleSession.releaseForeground(this);
        super.onDestroy();
    }

    private void render(boolean resetScroll) {
        if (closing) return;
        int scrollY = resetScroll ? 0 : scroll.getScrollY();
        pageTitle.setText(devicePage ? "我的戒指" : "健康记录");
        content.removeAllViews(); nav.removeAllViews(); discoveries = null;
        if (devicePage) showDevice(); else new Dashboard(ui).show(content, day,
                () -> changeDate(date.minusDays(1)), () -> changeDate(date.plusDays(1)), this::pickDate,
                () -> page(true), this::health, this::intervals);
        ui.gap(content, 18);
        tab("健康记录", false); ui.gap(nav, 8); tab("我的戒指", true);
        scroll.post(() -> scroll.scrollTo(0, scrollY));
    }

    private void tab(String name, boolean device) {
        Button b = ui.button(name, device == devicePage, () -> page(device));
        b.setSelected(device == devicePage); ui.flex(nav, b);
    }
    private void page(boolean device) { devicePage = device; render(true); }

    private void changeDate(LocalDate next) {
        date = next; day = new DayLog(date, Collections.emptyList()); render(true); loadDay();
    }
    private void pickDate() {
        DatePickerDialog picker = new DatePickerDialog(this, (v, y, m, d) -> changeDate(LocalDate.of(y, m+1, d)),
                date.getYear(), date.getMonthValue()-1, date.getDayOfMonth());
        picker.getDatePicker().setMaxDate(System.currentTimeMillis()); picker.show();
    }
    private void loadDay() {
        LocalDate requested = date; String ring = address;
        storage.execute(() -> {
            try {
                DayLog loaded = db.read(ring, requested);
                runOnUiThread(() -> {
                    if (!closing && ring.equals(address) && requested.equals(date)) {
                        day = loaded;
                        if (!devicePage) render(false);
                    }
                });
            } catch (RuntimeException e) { error("读取本地记录失败", e); }
        });
    }

    private boolean ready() { return state == RingClient.State.READY; }

    private boolean idleOffscreen() {
        return !visible && (ready() || state == RingClient.State.SCANNING);
    }
    private void showDevice() {
        LinearLayout card = ui.col(); ui.pad(card, 18, 17); card.setBackground(ui.shape(Ui.FOREST, 18));
        card.addView(ui.text(deviceName.isEmpty() ? "Leaptic 戒指" : deviceName, 23, Ui.WHITE, true));
        ui.gap(card, 5); card.addView(ui.text(status, 15, Ui.MINT, false));
        if (!address.isEmpty()) { ui.gap(card, 5); card.addView(ui.text(address
                + (battery >= 0 ? "   ·   电量 " + battery + "%" : ""), 13, 0xffd0ded2, false)); }
        content.addView(card); ui.gap(content, 10);
        if (state == RingClient.State.IDLE || state == RingClient.State.SCANNING) {
            if (!address.isEmpty() && state == RingClient.State.IDLE)
                action("连接上次使用的戒指", true, true, () -> beginBluetooth(address));
            if (state == RingClient.State.SCANNING) action("停止扫描", true, false, client::disconnect);
            else action("扫描附近戒指", true, address.isEmpty(), () -> beginBluetooth(null));
            discoveries = ui.col(); content.addView(discoveries); renderDevices();
        } else action(state == RingClient.State.SYNCING ? "中止操作并断开" : "断开连接", true, false, client::disconnect);

        ui.section(content, "健康同步");
        long last = prefs.getLong("sync." + address, 0);
        String stamp = last == 0 ? "尚无同步记录" : "上次同步  " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + prefs.getString("result." + address, "");
        content.addView(ui.text(stamp, 14, Ui.MUTED, false)); ui.gap(content, 8);
        LinearLayout actions = ui.row(); Button period = ui.button("最近 " + days + " 天 ▾", false, this::chooseDays);
        ui.enable(period, state != RingClient.State.SYNCING); ui.flex(actions, period); ui.gap(actions, 8);
        Button sync = ui.button("开始同步", true, () -> client.sync(days));
        ui.enable(sync, ready()); ui.flex(actions, sync); content.addView(actions);
        showBackgroundSync();
        ui.section(content, "戒指设置");
        action("监测项目与频率", ready(), false, this::monitorSettings);
        action("让戒指震动", ready(), false, client::findRing);
        action("管理戒指闹钟", ready(), false, () -> io.github.xleaptic.ble.DeviceDialogs.alarms(this, client));
        action("发送文字提醒", ready(), false, () -> io.github.xleaptic.ble.DeviceDialogs.push(this, client));
    }

    private void showBackgroundSync() {
        ui.section(content, "后台同步");
        SyncSettings settings = runtime.settings;
        if (!settings.collects(address)) content.addView(ui.text("已关闭", 14, Ui.MUTED, false));
        else {
            backgroundStatus("采集", 0);
            if (settings.enabled(address, RingStore.HEALTH)) backgroundStatus("Health Connect", RingStore.HEALTH);
            if (settings.enabled(address, RingStore.INTERVALS)) backgroundStatus("Intervals.icu", RingStore.INTERVALS);
        }
        ui.gap(content, 6);
        action("后台同步设置", !address.isEmpty(), false,
                () -> AutoSyncDialog.show(this, ui, runtime, address, () -> render(false)));
    }

    private void backgroundStatus(String label, int target) {
        SyncSettings settings = runtime.settings;
        long at = settings.statusTime(address, target);
        String stamp = at == 0 ? "" : " · " + Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        String detail = settings.status(address, target);
        if (target == RingStore.INTERVALS && settings.rejectedKey(address))
            detail = "API key 被拒绝，请重新填写";
        content.addView(ui.text(label + "  " + detail + stamp, 14, Ui.MUTED, false));
    }

    private void action(String name, boolean enabled, boolean primary, Runnable action) {
        Button b = ui.button(name, primary, action); ui.enable(b, enabled); content.addView(b); ui.gap(content, 6);
    }
    private void renderDevices() {
        if (discoveries == null) return;
        discoveries.removeAllViews();
        for (RingClient.Discovery device : found.values()) showDiscovery(device);
    }
    private int priority(RingClient.Discovery device) {
        if (!device.ringCandidate) return 3;
        return device.source.ordinal();
    }
    private void showDiscovery(RingClient.Discovery device) {
        if (discoveries == null) return;
        String detail;
        switch (device.source) {
            case CONNECTED: detail = "系统已连接"; break;
            case BONDED: detail = "已配对"; break;
            default: detail = device.rssi + " dBm";
        }
        String label = device.name + "   ·   " + detail + "\n" + device.address;
        Button row = discoveries.findViewWithTag(device.address);
        if (row != null) {
            if (!label.contentEquals(row.getText())) row.setText(label);
            return;
        }
        row = ui.button(label, false, () -> beginBluetooth(device.address));
        row.setTag(device.address);
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        int index = discoveries.getChildCount();
        while (index > 0 && priority(found.get(discoveries.getChildAt(index - 1).getTag())) > priority(device)) index--;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ui.dp(6);
        discoveries.addView(row, index, params);
    }
    private void chooseDays() {
        int[] values = {1,3,7};
        new AlertDialog.Builder(this).setTitle("补拉范围").setItems(new String[]{"今天","最近 3 天","最近 7 天"}, (d,i) -> {
            days = values[i]; prefs.edit().putInt("days", days).apply(); render(false);
        }).show();
    }
    private void monitorSettings() {
        LinearLayout p = ui.col(); ui.pad(p, 22, 6);
        String[] labels = {"心率","心率变异性","血氧","压力","温度"};
        String prefix = "monitor." + address + ".";
        CheckBox[] flags = new CheckBox[labels.length];
        for (int i=0; i<flags.length; i++) {
            flags[i]=new CheckBox(this); flags[i].setText(labels[i]); flags[i].setChecked(prefs.getBoolean(prefix+i,true));
            p.addView(flags[i]);
        }
        int[] options = {1,5,10,30,60};
        p.addView(ui.text("心率采集间隔", 14, Ui.MUTED, false));
        Spinner interval = new Spinner(this);
        interval.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"1 分钟","5 分钟","10 分钟","30 分钟","60 分钟"}));
        interval.setSelection(prefs.getInt(prefix+"interval",1)); p.addView(interval);
        new AlertDialog.Builder(this).setTitle("配置戒指监测").setView(p).setNegativeButton("取消",null)
                .setPositiveButton("应用到戒指",(d,w) -> {
                    if (!ready()) { message("戒指已断开"); return; }
                    int index = interval.getSelectedItemPosition();
                    SharedPreferences.Editor edit = prefs.edit().putInt(prefix+"interval",index);
                    for (int i=0;i<flags.length;i++) edit.putBoolean(prefix+i,flags[i].isChecked());
                    edit.apply();
                    client.applySettings(flags[0].isChecked(),options[index],flags[1].isChecked(),flags[2].isChecked(),
                            flags[3].isChecked(),flags[4].isChecked());
                }).show();
    }

    private String[] blePermissions() {
        if (Build.VERSION.SDK_INT >= 31) return pendingAddress != null
                ? new String[]{Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT};
        return pendingAddress == null && locationAvailable()
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION} : new String[0];
    }
    private void beginBluetooth(String mac) {
        pendingAddress = mac;
        for (String permission : blePermissions()) if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(blePermissions(), BLE_PERMISSION); return;
        }
        continueBluetooth();
    }
    private void continueBluetooth() {
        BluetoothManager bt = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bt == null ? null : bt.getAdapter();
        if (adapter == null) { message("此设备没有蓝牙适配器"); return; }
        try {
            if (!adapter.isEnabled()) {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BT); return;
            }
            BleSession.claimForeground(this, client::disconnect, this::idleOffscreen);
            if (pendingAddress == null) {
                boolean locationOff = Build.VERSION.SDK_INT <= 30 && !locationAvailable();
                boolean scanNearby = Build.VERSION.SDK_INT >= 31 || !locationOff &&
                        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                found.clear(); renderDevices();
                client.scan(address, scanNearby);
                if (locationOff) {
                    new AlertDialog.Builder(this).setMessage("已检查系统已知戒指。打开定位可继续扫描新的附近设备。")
                            .setNegativeButton("返回设备列表",null).setPositiveButton("打开定位设置",(d,w) ->
                                    startActivityForResult(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), LOCATION_SETTINGS)).show();
                }
            } else {
                RingClient.Discovery device = found.get(pendingAddress);
                connectingName = device != null ? device.name : deviceName;
                client.connect(pendingAddress);
            }
        } catch (SecurityException e) { BleSession.releaseForeground(this); error("蓝牙权限已撤销",e); }
        catch (RuntimeException e) { BleSession.releaseForeground(this); error("无法使用蓝牙",e); }
    }
    private boolean locationAvailable() {
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return Settings.Secure.getInt(getContentResolver(),Settings.Secure.LOCATION_MODE,0) != Settings.Secure.LOCATION_MODE_OFF;
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request == ENABLE_BT && result == RESULT_OK || request == LOCATION_SETTINGS && locationAvailable())
            beginBluetooth(pendingAddress);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == BLE_PERMISSION) {
            for (String p : blePermissions()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                if (Build.VERSION.SDK_INT <= 30 && pendingAddress == null) {
                    continueBluetooth();
                    message("定位权限未开启，仅显示系统已知戒指");
                    return;
                }
                message("扫描和连接需要蓝牙权限。可在系统的应用权限中开启。"); return;
            }
            continueBluetooth();
        } else if (request == HEALTH_PERMISSION && Build.VERSION.SDK_INT >= 34 && pendingHealth != null) writeHealth();
        else if (request == AutoSyncDialog.HEALTH_PERMISSION && Build.VERSION.SDK_INT >= 34) {
            for (String permission : HealthExport.permissions(null)) {
                if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                    runtime.settings.status(address, RingStore.HEALTH, "部分或全部写入权限未获授权");
                    message("Health Connect 只会写入已获授权的类型");
                    break;
                }
            }
            SyncJobs.requestExports(this, runtime.settings, address);
            render(false);
        }
    }

    @Override public void onDevice(RingClient.Discovery device) {
        RingClient.Discovery previous = found.get(device.address);
        if (previous != null && priority(previous) < priority(device)) return;
        found.put(device.address, device);
        if (previous != null && priority(previous) != priority(device)) renderDevices();
        else showDiscovery(device);
    }
    @Override public void onState(RingClient.State next, String detail) {
        if (next == RingClient.State.READY && state == RingClient.State.CONNECTING && pendingAddress != null) {
            address = pendingAddress; deviceName = connectingName;
            prefs.edit().putString("address",address).putString("name",deviceName).apply();
            SyncJobs.reconcile(this, runtime.settings);
            SyncJobs.requestExports(this, runtime.settings, address);
            day = new DayLog(date, Collections.emptyList()); loadDay(); found.clear();
        }
        if (next == RingClient.State.IDLE) {
            battery = -1;
            BleSession.releaseForeground(this);
        }
        state = next; status = detail;
        if (next == RingClient.State.READY && !visible)
            main.post(() -> { if (!closing && idleOffscreen() && runtime.settings.collects(address)) client.disconnect(); });
        if (devicePage) render(false);
    }
    @Override public void onBattery(int percent) { battery = percent; if (devicePage) render(false); }
    @Override public void onSyncResult(List<Sample> samples, boolean complete, String detail) {
        String ring = address; ZoneId zone = ZoneId.systemDefault();
        storage.execute(() -> {
            try {
                runtime.save(this, ring, samples, zone, complete);
                String result = complete ? "" : "（部分同步）";
                if (complete || !samples.isEmpty())
                    prefs.edit().putLong("sync."+ring,System.currentTimeMillis()).putString("result."+ring,result).apply();
                runOnUiThread(() -> {
                    if (!closing && ring.equals(address)) { status = detail; render(false); loadDay(); }
                });
            } catch (RuntimeException e) { error("保存戒指数据失败",e); }
        });
    }

    private void health() {
        if (Build.VERSION.SDK_INT < 34) { message("系统健康数据写入需要 Android 14 或更高版本。"); return; }
        List<String> needed = HealthExport.permissions(day);
        if (needed.isEmpty()) { message("当天没有可写入的心率、血氧、分段步数或睡眠记录"); return; }
        pendingHealth = day.date; pendingHealthRing = address;
        List<String> missing = new ArrayList<>();
        for (String p : needed) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (missing.isEmpty()) writeHealth(); else requestPermissions(missing.toArray(new String[0]), HEALTH_PERMISSION);
    }
    private void writeHealth() {
        LocalDate requested = pendingHealth;
        String ring = pendingHealthRing;
        pendingHealth = null;
        pendingHealthRing = null;
        runtime.health.execute(() -> {
            try {
                HealthExport.Result result = HealthExport.write(this, ring, db.read(ring, requested),
                        db.nextHealthVersion(), 0, () -> true);
                runOnUiThread(() -> message(result.message));
            } catch (RuntimeException e) { error("无法写入 Health Connect", e); }
        });
    }

    private void intervals() {
        if (uploading) { message("正在上传"); return; }
        LocalDate requested = date;
        String ring = address;
        storage.execute(() -> {
            try {
                JSONObject values = db.wellness(ring, requested);
                runOnUiThread(() -> { if (!closing) promptUpload(ring, requested, values); });
            } catch (Exception e) { error("生成当天汇总失败",e); }
        });
    }

    private void promptUpload(String ring, LocalDate date, JSONObject values) {
        if (values.length()==0) { message("当天没有可上传的汇总指标"); return; }
        LinearLayout p = ui.col(); ui.pad(p,22,8);
        List<String> fields = new ArrayList<>();
        if (values.has("steps")) fields.add("步数");
        if (values.has("hrvSDNN")) fields.add("HRV SDNN");
        if (values.has("sleepSecs")) fields.add("睡眠时长");
        if (values.has("avgSleepingHR")) fields.add("睡眠心率");
        p.addView(ui.text("将上传 " + date + " 的可用日汇总（步数、HRV SDNN、睡眠时长、睡眠心率）。当前有 "
                + String.join("、", fields) + "。", 15, Ui.INK, false));
        EditText key = new EditText(this); key.setSingleLine();
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint("API key（仅用于本次上传）"); key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO); p.addView(key);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("上传当天汇总").setView(p)
                .setNegativeButton("取消",null).setPositiveButton("上传",null).create();
        d.show(); d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String secret = key.getText().toString().trim();
            if (secret.isEmpty()) { key.setError("请输入 API key"); return; }
            key.setText(""); d.dismiss(); uploading = true;
            network.execute(() -> {
                String result;
                try {
                    JSONObject latest = db.wellness(ring, date);
                    if (latest.length() == 0) result = "当天没有可上传的汇总指标";
                    else {
                        Intervals.upload(latest, secret);
                        result = "已上传 " + date + " 的汇总";
                    }
                }
                catch (Exception e) { result = "上传失败 · " + e.getMessage(); }
                String feedback = result;
                runOnUiThread(() -> { uploading=false; message(feedback); });
            });
        });
    }
    private void message(String msg) {
        if (!closing) Toast.makeText(this,msg,Toast.LENGTH_LONG).show();
    }
    private void error(String msg, Exception e) { runOnUiThread(() -> message(msg + " · " + e.getMessage())); }
}
