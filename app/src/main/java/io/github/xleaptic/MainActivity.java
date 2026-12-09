package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int BLE_PERMISSION = 10, ENABLE_BT = 11, LOCATION_SETTINGS = 13;
    private static final String[] WEEKDAYS = {"星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};
    private static final Comparator<RingClient.Discovery> DISCOVERY_ORDER = Comparator
            .comparing((RingClient.Discovery d) -> !d.connectable)
            .thenComparing(d -> d.match).thenComparing(d -> d.source);

    private final Map<String, RingClient.Discovery> found = new LinkedHashMap<>();
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private SyncRuntime runtime;
    private ExecutorService storage;
    private ExecutorService network;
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
    private int page = 0; // 0=摘要, 1=体脂, 2=AI助手, 3=设备
    private String subpage = "";
    private int battery = -1, days, lastLiveBpm = -1;
    private boolean batteryRequested;
    private LocalDate date = LocalDate.now();
    private DayLog day = new DayLog(date, Collections.emptyList());
    private List<DayLog> recent7 = Collections.emptyList();
    private Map<LocalDate, float[]> weekRings = new HashMap<>();
    private List<BodyMetrics> recentBodies = Collections.emptyList();
    private BodyMetrics body;
    private Sample latestTemperature;
    private BodyStore bodyStore;
    private BodyPanel bodyPanel;
    private ScalePanel scalePanel;
    private AssistantPanel assistantPanel;
    private UpdatePanel updatePanel;
    private boolean pendingScale, pendingScaleReplace;
    private boolean fullScreen;
    private LaunchIntroView launchIntro;

    private FrameLayout outerRoot;
    private LinearLayout root, headerWrap, headerTrailing, content, dock, livePill, discoveries;
    private TextView headerKicker, pageTitle, livePillText, livePillHr;
    private View headerBack;
    private ScrollView scroll;

    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            updateLiveWorkoutPill();
            if (!closing && visible) liveHandler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("device", MODE_PRIVATE);
        address = prefs.getString("address", "");
        deviceName = prefs.getString("name", "");
        battery = prefs.getInt("battery." + address, -1);
        days = prefs.getInt("days", 1);
        fullScreen = ThemeTokens.fullScreenPreferred(this);
        if (saved != null) {
            page = saved.getInt("page", 0);
            subpage = saved.getString("subpage", "");
            date = LocalDate.parse(saved.getString("date", LocalDate.now().toString()));
            awaitingBluetoothResult = saved.getBoolean("awaitingBluetoothResult");
            pendingAddress = saved.getString("pendingAddress");
            pendingScale = saved.getBoolean("pendingScale");
            pendingScaleReplace = saved.getBoolean("pendingScaleReplace");
            fullScreen = saved.getBoolean("fullScreen", fullScreen);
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
            @Override public void assistant() { openPage(2); }
            @Override public void editProfile() { openSubpage("body:edit"); }
            @Override public void weigh() { openSubpage("device:scale"); }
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
                if (!closing && (page == 2 || subpage.startsWith("assistant:"))) render(false);
            }
            @Override public void reportReady() {
                if (page != 2 || !subpage.isEmpty()) return;
                scroll.postDelayed(() -> {
                    View report = content.findViewWithTag(AssistantPanel.REPORT_TAG);
                    if (report != null) scroll.smoothScrollTo(0, Math.max(0, report.getTop() - ui.dp(12)));
                }, 160);
            }
        });

        updatePanel = new UpdatePanel(this, ui, network, () -> {
            if (!closing && page == 3 && subpage.isEmpty()) render(false);
        });

        buildShell();
        setContentView(outerRoot);
        applyThemeChrome();
        applyFullScreen();

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    () -> {
                        if (launchIntro != null) launchIntro.finishIntro();
                        else if (subpage.isEmpty()) finish(); else closeSubpage();
                    });
        }
        session.attach(this);
        render(false);
        updatePanel.checkSilently();
        if (saved == null) showLaunchIntro();
    }

    private void showLaunchIntro() {
        // Keep the product reveal on a true black stage. The light home screen is
        // revealed by a circular clip instead of a translucent grey cross-fade.
        outerRoot.setBackgroundColor(0xff000000);
        root.setVisibility(View.INVISIBLE);
        dock.setVisibility(View.INVISIBLE);
        livePill.setVisibility(View.INVISIBLE);
        launchIntro = new LaunchIntroView(this);
        outerRoot.addView(launchIntro, new FrameLayout.LayoutParams(-1, -1));
        getWindow().setNavigationBarColor(0xff000000);
        applyFullScreen();
        launchIntro.start(this::revealHomeAfterIntro);
    }

    private void revealHomeAfterIntro() {
        LaunchIntroView intro = launchIntro;
        if (intro == null) return;
        outerRoot.removeView(intro);
        launchIntro = null;
        applyThemeChrome();
        applyFullScreen();
        root.setVisibility(View.VISIBLE);
        dock.setVisibility(View.INVISIBLE);
        dock.setAlpha(0f);
        updateLiveWorkoutPill();
        if (!ValueAnimator.areAnimatorsEnabled() || root.getWidth() == 0 || root.getHeight() == 0) {
            outerRoot.setBackground(ui.canvasBackground());
            dock.setAlpha(1f);
            dock.setVisibility(View.VISIBLE);
            return;
        }
        int cx = root.getWidth() / 2;
        int cy = (int) (root.getHeight() * .43f);
        float radius = (float) Math.hypot(Math.max(cx, root.getWidth() - cx),
                Math.max(cy, root.getHeight() - cy));
        Animator reveal = ViewAnimationUtils.createCircularReveal(root, cx, cy, 0f, radius);
        reveal.setDuration(430);
        reveal.setInterpolator(new DecelerateInterpolator());
        reveal.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (!closing) {
                    outerRoot.setBackground(ui.canvasBackground());
                    dock.setVisibility(View.VISIBLE);
                    dock.animate().alpha(1f).setDuration(220).start();
                }
            }
        });
        reveal.start();
    }

    private void buildShell() {
        outerRoot = new FrameLayout(this);
        root = ui.col();
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        // Apple Health style Top Header (Kicker + Large Title + Right Controls)
        headerWrap = ui.row();
        headerWrap.setGravity(Gravity.BOTTOM);
        ui.pad(headerWrap, 18, 10);

        LinearLayout backWrap = ui.row();
        backWrap.setGravity(Gravity.CENTER);
        backWrap.setBackground(ui.shape(ui.t.bgSurface2, 999));
        backWrap.addView(ui.display("‹", 22, ui.t.ink));
        backWrap.setContentDescription("返回");
        backWrap.setOnClickListener(v -> { ui.hapticTick(v); closeSubpage(); });
        headerBack = backWrap;
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
        backLp.rightMargin = ui.dp(10);
        backLp.bottomMargin = ui.dp(2);
        headerWrap.addView(headerBack, backLp);

        LinearLayout titleCol = ui.col();
        headerKicker = ui.text("", 12, ui.t.inkMuted, true);
        pageTitle = ui.display("", 30, ui.t.ink);
        titleCol.addView(headerKicker);
        titleCol.addView(pageTitle);
        ui.flex(headerWrap, titleCol);

        headerTrailing = ui.row();
        headerTrailing.setGravity(Gravity.CENTER_VERTICAL);
        headerWrap.addView(headerTrailing);
        root.addView(headerWrap);

        // Main Scrollable Content
        scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        content = ui.col();
        content.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(108));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        outerRoot.addView(root, new FrameLayout.LayoutParams(-1, -1));

        // Floating Live Workout Pill (shown above dock whenever a workout is running)
        livePill = ui.row();
        livePill.setGravity(Gravity.CENTER_VERTICAL);
        ui.pad(livePill, 14, 9);
        GradientDrawable pillBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xf0ff2d55, 0xf0ff6b00});
        pillBg.setCornerRadius(ui.dpf(999));
        livePill.setBackground(pillBg);
        livePill.setElevation(ui.dp(10));
        livePillText = ui.tnum("", 12, 0xffffffff, true);
        livePillHr = ui.tnum("", 12, 0xffffffff, true);
        ui.flex(livePill, livePillText);
        livePill.addView(livePillHr);
        livePill.setOnClickListener(v -> {
            ui.hapticTick(v);
            WorkoutDialog.show(this, ui, livePill, db, address, bodyStore, () -> render(false));
        });
        livePill.setVisibility(View.GONE);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        pillLp.setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(80));
        outerRoot.addView(livePill, pillLp);

        // Floating 4-Tab Frosted Glass Dock
        dock = ui.row();
        dock.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(-1, ui.dp(62), Gravity.BOTTOM);
        dockLp.setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(10));
        outerRoot.addView(dock, dockLp);
    }

    private void applyThemeChrome() {
        ui.reloadTheme();
        outerRoot.setBackground(ui.canvasBackground());
        root.setBackground(ui.canvasBackground());
        headerBack.setBackground(ui.shape(ui.t.bgSurface2, 999));
        if (((LinearLayout) headerBack).getChildCount() > 0) {
            ((TextView) ((LinearLayout) headerBack).getChildAt(0)).setTextColor(ui.t.ink);
        }
        headerKicker.setTextColor(ui.t.inkMuted);
        pageTitle.setTextColor(ui.t.ink);

        dock.setBackground(ui.outline(ui.t.bgGlass, 31));
        dock.setElevation(ui.dp(ui.t.dark ? 4 : 12));
        if (Build.VERSION.SDK_INT >= 28) {
            dock.setOutlineAmbientShadowColor(ui.t.dark ? 0x60000000 : 0x1c000000);
            dock.setOutlineSpotShadowColor(ui.t.dark ? 0x80000000 : 0x26000000);
        }

        getWindow().setStatusBarColor(ui.t.bgCanvas);
        getWindow().setNavigationBarColor(ui.t.bgCanvas);
        boolean lightBars = !ui.t.dark;
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(lightBars ? mask : 0, mask);
            }
        } else {
            int flags = lightBars ? (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : 0;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", page);
        out.putString("date", date.toString());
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
                && !RingHandoff.isPaused(this, address)) {
            connectTo(address);
        }
        applyThemeChrome();
        render(false);
        loadDay();
        liveHandler.removeCallbacks(liveTick);
        liveHandler.post(liveTick);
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
        liveHandler.removeCallbacks(liveTick);
        scalePanel.close();
        session.releaseIdleConnection();
        super.onStop();
    }

    @Override protected void onDestroy() {
        closing = true;
        if (launchIntro != null) launchIntro.close();
        liveHandler.removeCallbacks(liveTick);
        gestures.close();
        relayDialog.close();
        scalePanel.close();
        if (updatePanel != null) updatePanel.close();
        session.detach(this);
        super.onDestroy();
    }

    private void updateLiveWorkoutPill() {
        WorkoutStore ws = new WorkoutStore(this);
        WorkoutStore.Active active = ws.active();
        if (active == null || !subpage.isEmpty()) {
            livePill.setVisibility(View.GONE);
            return;
        }
        livePill.setVisibility(View.VISIBLE);
        String stateDot = active.running ? "● " : "Ⅱ ";
        livePillText.setText(stateDot + active.type + " · " + WorkoutMath.duration(active.elapsed(System.currentTimeMillis())));
        livePillHr.setText(lastLiveBpm > 0 ? "♥ " + lastLiveBpm + " bpm  ›" : "查看实况 ›");
    }

    private void render(boolean resetScroll) { render(resetScroll, 0); }

    private void render(boolean resetScroll, int direction) {
        if (closing) return;
        int scrollY = resetScroll ? 0 : scroll.getScrollY();
        String[] titles = {"摘要", "身体成分", "AI 助手", "我的设备"};
        page = Math.max(0, Math.min(3, page));
        boolean detail = !subpage.isEmpty();

        pageTitle.setText(subpageTitle(titles));
        pageTitle.setTextSize(detail ? 21 : 30);
        headerWrap.setGravity(detail ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
        ui.pad(headerWrap, 18, detail ? 10 : 12);
        headerBack.setVisibility(detail ? View.VISIBLE : View.GONE);
        headerKicker.setText(headerKickerText(detail));
        headerKicker.setVisibility(!detail && headerKicker.getText().length() > 0 ? View.VISIBLE : View.GONE);

        buildHeaderTrailing(detail);
        dock.setVisibility(launchIntro != null ? View.INVISIBLE : detail ? View.GONE : View.VISIBLE);
        content.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(detail ? 28 : 112));
        updateLiveWorkoutPill();

        content.removeAllViews();
        dock.removeAllViews();
        discoveries = null;

        if (subpage.startsWith("metric:")) {
            int index = Integer.parseInt(subpage.substring(7));
            MetricDetail.show(ui, content, day, index, latestTemperature, db, address, new ActivityGoals(this).get().steps);
        } else if (subpage.equals("body:edit")) bodyPanel.showEditor(content);
        else if (subpage.startsWith("body:")) bodyPanel.showDetail(content, subpage.substring(5));
        else if (subpage.equals("device:detail")) showDevice();
        else if (subpage.equals("device:scale")) scalePanel.show(content);
        else if (subpage.equals("assistant:settings")) assistantPanel.showSettings(content);
        else if (subpage.equals("assistant:edit")) assistantPanel.showEditor(content);
        else if (page == 3) showDeviceList();
        else if (page == 2) assistantPanel.show(content, date, day, body, bodyStore.height());
        else if (page == 1) bodyPanel.show(content, bodyStore.latest());
        else new Dashboard(ui,
                    anchor -> WorkoutDialog.show(this, ui, anchor, db, address, bodyStore, () -> render(false)),
                    () -> day, () -> latestTemperature, db, () -> address,
                    bodyStore, () -> body, () -> recent7, () -> weekRings, () -> recentBodies,
                    this::changeDate, () -> openPage(3), () -> openPage(1), () -> render(false))
                    .show(content, day);

        if (!detail) {
            tab("摘要", 0, FitnessIconView.Kind.ACTIVITY, ui.t.red);
            tab("体脂", 1, FitnessIconView.Kind.BODY, ui.t.teal);
            tab("AI 助手", 2, FitnessIconView.Kind.ASSISTANT, ui.t.indigo);
            tab("设备", 3, FitnessIconView.Kind.RING, ui.t.blue);
        }
        scroll.post(() -> scroll.scrollTo(0, scrollY));
        if (direction != 0) ui.animateIn(content, direction);
    }

    private String headerKickerText(boolean detail) {
        if (detail) return "星环健康";
        if (page == 0) {
            String wk = WEEKDAYS[date.getDayOfWeek().getValue() - 1];
            return date.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)) + " · " + wk;
        }
        if (page == 1) return scalePanel.added() ? "小米体脂秤 2 · " + scalePanel.lastWeightSummary() : "身体成分档案";
        if (page == 2) return "本地优先 · 脱敏分析";
        return "硬件与偏好设置";
    }

    private void buildHeaderTrailing(boolean detail) {
        headerTrailing.removeAllViews();
        if (!detail && page == 0) {
            if (!date.equals(LocalDate.now())) {
                TextView todayBtn = ui.pill("回到今天", ui.t.blue);
                todayBtn.setOnClickListener(v -> { ui.hapticTick(v); changeDate(LocalDate.now()); });
                headerTrailing.addView(todayBtn);
                ui.gap(headerTrailing, 6);
            }
            // Live Device Sync / Battery Pill
            headerTrailing.addView(deviceStatusPill());
            ui.gap(headerTrailing, 6);
            // Month Calendar icon button
            headerTrailing.addView(circleIconButton(FitnessIconView.Kind.CALENDAR, ui.t.ink, "查看月度活动日历",
                    v -> ActivityMonthDialog.show(this, ui, v, address, date, db, bodyStore, storage, this::changeDate)));
        } else if (!detail && page == 1) {
            TextView weigh = ui.pill("⚖ 称重", ui.t.teal);
            weigh.setOnClickListener(v -> { ui.hapticTick(v); openSubpage("device:scale"); });
            headerTrailing.addView(weigh);
            ui.gap(headerTrailing, 6);
            headerTrailing.addView(circleIconButton(FitnessIconView.Kind.PROFILE, ui.t.ink, "个人资料",
                    v -> openSubpage("body:edit")));
        } else if (!detail && page == 2) {
            headerTrailing.addView(circleIconButton(FitnessIconView.Kind.SETTINGS, ui.t.ink, "模型设置",
                    v -> openSubpage("assistant:settings")));
        } else if (subpage.equals("assistant:settings")) {
            TextView add = ui.pill("＋ 添加", ui.t.indigo);
            add.setOnClickListener(v -> { ui.hapticTick(v); assistantPanel.addProfile(); });
            headerTrailing.addView(add);
        }
    }

    private View deviceStatusPill() {
        LinearLayout pill = ui.row();
        pill.setBackground(ui.outline(ui.t.bgSurface, 999));
        ui.pad(pill, 10, 6);
        if (!ui.t.dark) pill.setElevation(ui.dp(2));

        View dot = new View(this);
        int dotCol = state == RingClient.State.SYNCING ? ui.t.blue
                : ready() ? ui.t.green : ui.t.inkSubtle;
        dot.setBackground(ui.shape(dotCol, 999));
        pill.addView(dot, ui.dp(7), ui.dp(7));
        ui.gap(pill, 6);

        String label;
        if (state == RingClient.State.SYNCING) label = "同步中…";
        else if (ready()) label = battery >= 0 ? "戒指 " + battery + "%" : "已连接";
        else if (state == RingClient.State.CONNECTING) label = "连接中";
        else label = address.isEmpty() ? "添加戒指" : "未连接";

        pill.addView(ui.tnum(label, 11, ui.t.ink, true));
        pill.setContentDescription("戒指状态：" + label + "，点击同步今天数据或前往设备页");
        pill.setOnClickListener(v -> {
            ui.hapticTick(v);
            if (ready()) {
                syncAllData();
                message("正在同步今天戒指数据…");
            } else {
                openPage(3);
            }
        });
        return pill;
    }

    private View circleIconButton(FitnessIconView.Kind icon, int color, String desc, View.OnClickListener listener) {
        LinearLayout btn = ui.row();
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(ui.outline(ui.t.bgSurface, 999));
        if (!ui.t.dark) btn.setElevation(ui.dp(2));
        btn.addView(FitnessIconView.glyph(this, icon, color, false), ui.dp(18), ui.dp(18));
        btn.setContentDescription(desc);
        btn.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        btn.setOnClickListener(v -> { ui.hapticTick(v); listener.onClick(v); });
        return btn;
    }

    private String subpageTitle(String[] titles) {
        if (subpage.startsWith("metric:")) return Dashboard.LABELS[Integer.parseInt(subpage.substring(7))];
        if (subpage.equals("body:edit")) return "个人资料";
        if (subpage.startsWith("body:")) return BodyPanel.title(subpage.substring(5));
        if (subpage.equals("device:detail")) return "戒指设置";
        if (subpage.equals("device:scale")) return "体脂秤称重";
        if (subpage.equals("assistant:settings")) return "模型设置";
        if (subpage.equals("assistant:edit")) return assistantPanel.editorTitle();
        return titles[page];
    }

    private void tab(String name, int target, FitnessIconView.Kind icon, int activeColor) {
        boolean selected = target == page;
        int fg = selected ? activeColor : ui.t.inkMuted;
        LinearLayout item = ui.col();
        item.setGravity(Gravity.CENTER);
        item.setBackground(ui.shape(selected ? ui.t.tint(activeColor) : 0x00000000, 26));
        item.addView(FitnessIconView.glyph(this, icon, fg, selected), ui.dp(21), ui.dp(21));
        ui.gap(item, 2);
        TextView label = ui.text(name, 10, fg, selected);
        label.setGravity(Gravity.CENTER);
        item.addView(label);
        item.setContentDescription(name + (selected ? "，已选中" : ""));
        item.setSelected(selected);
        ui.attachPressMotion(item, 0.93f);
        item.setOnClickListener(v -> { ui.hapticTick(v); openPage(target); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        params.setMargins(ui.dp(2), 0, ui.dp(2), 0);
        dock.addView(item, params);
    }

    private void applyFullScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (fullScreen) controller.hide(WindowInsets.Type.systemBars());
                else {
                    controller.show(WindowInsets.Type.statusBars());
                    if (launchIntro != null) controller.hide(WindowInsets.Type.navigationBars());
                    else controller.show(WindowInsets.Type.navigationBars());
                }
            }
        } else if (fullScreen || launchIntro != null) {
            int flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (fullScreen) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } else {
            applyThemeChrome();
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
            else subpage = "";
            render(true, -1);
        }
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (launchIntro != null) { launchIntro.finishIntro(); return; }
        if (!subpage.isEmpty()) closeSubpage(); else super.onBackPressed();
    }

    private void changeDate(LocalDate next) {
        int direction = Integer.compare(next.compareTo(date), 0);
        date = next;
        day = new DayLog(date, Collections.emptyList());
        render(true, direction);
        loadDay();
    }

    private void loadDay() {
        final LocalDate requested = date;
        final String ring = address;
        storage.execute(() -> {
            try {
                WorkoutStore workouts = new WorkoutStore(this);
                List<WorkoutStore.Record> records = workouts.records();
                WorkoutStore.Active active = workouts.active();
                long now = System.currentTimeMillis();
                ZoneId zone = ZoneId.systemDefault();

                LocalDate today = LocalDate.now();
                LocalDate stripEnd = requested.isAfter(today.minusDays(3)) ? today : requested.plusDays(3);
                if (stripEnd.isAfter(today)) stripEnd = today;
                LocalDate minStart = requested.minusDays(6).isBefore(stripEnd.minusDays(6))
                        ? requested.minusDays(6) : stripEnd.minusDays(6);

                List<DayLog> rawRange = db.readRange(ring, minStart, stripEnd);
                Map<LocalDate, DayLog> byDate = new HashMap<>();
                for (DayLog item : rawRange) {
                    byDate.put(item.date, item.excludingWorkoutHeartRate(records, active, now));
                }
                DayLog daily = byDate.getOrDefault(requested, new DayLog(requested, Collections.emptyList()));

                List<DayLog> last7 = new ArrayList<>(7);
                for (int i = 6; i >= 0; i--) {
                    LocalDate d = requested.minusDays(i);
                    last7.add(byDate.getOrDefault(d, new DayLog(d, Collections.emptyList())));
                }

                ActivityGoals.Values goals = new ActivityGoals(this).get();
                Map<LocalDate, float[]> ringsMap = new HashMap<>();
                for (int i = 0; i < 7; i++) {
                    LocalDate d = stripEnd.minusDays(6 - i);
                    DayLog log = byDate.getOrDefault(d, new DayLog(d, Collections.emptyList()));
                    long st = log.steps() == null ? 0 : log.steps();
                    BodyMetrics bm = bodyStore.forDay(d);
                    int cal = ActivityMath.dailyActiveCalories(st, bodyStore.height(),
                            bm == null ? null : bm.weightKg, records, active, d, now, zone);
                    long ex = ActivityMath.exerciseMillis(records, active, d, now, zone) / 60_000L;
                    ringsMap.put(d, new float[]{
                            ActivityMath.progress(st, goals.steps),
                            ActivityMath.progress(cal, goals.calories),
                            ActivityMath.progress(ex, goals.exercise)});
                }

                long dayEnd = requested.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
                Sample loadedTemp = db.latestSampleRecord(ring, Sample.TEMPERATURE, dayEnd);
                BodyMetrics loadedBody = bodyStore.forDay(requested);
                List<BodyMetrics> latestBodies = bodyStore.recent(5);

                runOnUiThread(() -> {
                    if (!closing && ring.equals(address) && requested.equals(date)) {
                        day = daily;
                        recent7 = last7;
                        weekRings = ringsMap;
                        body = loadedBody;
                        recentBodies = latestBodies;
                        latestTemperature = loadedTemp;
                        if (page != 3) {
                            render(false);
                            GlassDetailDialog.refresh();
                        }
                    }
                });
            } catch (RuntimeException e) {
                error("读取本地记录失败", e);
            }
        });
    }

    private boolean ready() { return state == RingClient.State.READY; }

    private void syncAllData() {
        if (!ready()) { message("请先连接戒指"); return; }
        client.sync(1);
    }

    // ==================== Tab 3: Devices & Preferences ====================

    private void showDeviceList() {
        if (address.isEmpty() && !scalePanel.added()) {
            LinearLayout empty = ui.heroCard();
            empty.addView(ui.display("添加你的健康硬件", 20, ui.t.ink));
            ui.gap(empty, 5);
            empty.addView(ui.text("支持兼容 Leaptic / COLMI 协议的智能戒指，以及小米体脂秤 2。全部数据优先保存在本机。",
                    13, ui.t.inkMuted, false));
            content.addView(empty);
            ui.gap(content, 12);
        }

        // Ring Hardware Card
        if (!address.isEmpty()) {
            if (ready() && battery < 0 && !batteryRequested) {
                batteryRequested = true;
                client.readBattery();
            }
            LinearLayout card = ui.heroCard();
            LinearLayout top = ui.row();
            top.addView(new FitnessIconView(this, FitnessIconView.Kind.RING, ui.t.blue), ui.dp(42), ui.dp(42));
            ui.gap(top, 12);
            LinearLayout info = ui.col();
            info.addView(ui.display(deviceName.isEmpty() ? "星环戒指" : deviceName, 18, ui.t.ink));
            ui.gap(info, 3);
            boolean online = ready() || state == RingClient.State.SYNCING;
            info.addView(ui.text(connectionLabel(), 12, online ? ui.t.green : ui.t.inkMuted, true));
            ui.flex(top, info);

            int batCol = battery >= 0 && battery < 20 ? ui.t.orange : ui.t.green;
            top.addView(ui.pill(battery >= 0 ? "电量 " + battery + "%" : "电量 —",
                    battery >= 0 ? batCol : ui.t.inkMuted));
            card.addView(top);

            long last = prefs.getLong("sync." + address, 0);
            if (last > 0) {
                ui.gap(card, 10);
                card.addView(ui.text("上次同步 · " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 12, ui.t.inkSubtle, false));
            }
            ui.gap(card, 12);
            LinearLayout btns = ui.row();
            Button syncNow = ui.accentButton("同步今天", ui.t.blue, 0xffffffff, this::syncAllData);
            ui.enable(syncNow, ready());
            ui.flex(btns, syncNow);
            ui.gap(btns, 8);
            ui.flex(btns, ui.button("设备设置 ›", false, () -> openSubpage("device:detail")));
            card.addView(btns);
            ui.floatingClick(card, () -> openSubpage("device:detail"));
            content.addView(card);
            ui.gap(content, 12);
        }

        // Xiaomi Scale 2 Hardware Card
        if (scalePanel.added()) {
            LinearLayout card = ui.heroCard();
            LinearLayout top = ui.row();
            top.addView(new FitnessIconView(this, FitnessIconView.Kind.BODY, ui.t.teal), ui.dp(42), ui.dp(42));
            ui.gap(top, 12);
            LinearLayout info = ui.col();
            info.addView(ui.display("小米体脂秤 2", 18, ui.t.ink));
            ui.gap(info, 3);
            info.addView(ui.text(scalePanel.scanning() ? "正在接收称重广播…" : scalePanel.lastWeightSummary(),
                    12, scalePanel.scanning() ? ui.t.teal : ui.t.inkMuted, scalePanel.scanning()));
            ui.flex(top, info);
            top.addView(ui.pill("开始称重 ›", ui.t.teal));
            card.addView(top);
            ui.floatingClick(card, () -> openSubpage("device:scale"));
            content.addView(card);
            ui.gap(content, 12);
        }

        if (address.isEmpty() || !scalePanel.added()) {
            ui.section(content, "添加设备");
            if (address.isEmpty()) {
                content.addView(ui.accentButton("＋ 添加智能戒指", ui.t.blue, 0xffffffff, () -> openSubpage("device:detail")));
                ui.gap(content, 8);
            }
            if (!scalePanel.added()) {
                content.addView(ui.button("＋ 添加小米体脂秤 2", false, () -> openSubpage("device:scale")));
                ui.gap(content, 8);
            }
        }

        // Appearance & Experience Preferences
        ui.section(content, "外观与体验");
        LinearLayout prefCard = ui.card();

        prefCard.addView(ui.text("外观主题", 14, ui.t.ink, true));
        ui.gap(prefCard, 8);
        int curMode = ThemeTokens.themeMode(this);
        prefCard.addView(ui.segmentedControl(new String[]{"跟随系统", "浅色", "深色"}, curMode, next -> {
            ThemeTokens.setThemeMode(this, next);
            applyThemeChrome();
            render(false);
        }));
        ui.gap(prefCard, 12);
        prefCard.addView(ui.divider());
        ui.gap(prefCard, 6);

        prefCard.addView(ui.toggleRow("细腻触感反馈", "图表滑动搓动、圆环操作与按钮微震",
                ThemeTokens.hapticsEnabled(this), on -> {
                    ThemeTokens.setHapticsEnabled(this, on);
                    render(false);
                }));
        ui.gap(prefCard, 6);
        prefCard.addView(ui.divider());
        ui.gap(prefCard, 6);

        prefCard.addView(ui.toggleRow("全屏沉浸浏览", "隐藏系统状态栏与导航栏", fullScreen, on -> {
            fullScreen = on;
            ThemeTokens.setFullScreenPreferred(this, on);
            applyFullScreen();
            render(false);
        }));
        content.addView(prefCard);
        ui.gap(content, 12);

        // Software Update Card (Paperfly NAS Update Center)
        LinearLayout updateCard = ui.card();
        LinearLayout uRow = ui.row();
        uRow.addView(new FitnessIconView(this, FitnessIconView.Kind.SYNC, ui.t.blue), ui.dp(34), ui.dp(34));
        ui.gap(uRow, 10);
        LinearLayout uInfo = ui.col();
        LinearLayout uTitle = ui.row();
        uTitle.addView(ui.text("软件更新", 15, ui.t.ink, true));
        if (updatePanel != null && updatePanel.availableRelease() != null) {
            ui.gap(uTitle, 8);
            uTitle.addView(ui.pill("有新版本", ui.t.green));
        }
        uInfo.addView(uTitle);
        ui.gap(uInfo, 2);
        uInfo.addView(ui.text(updatePanel == null ? "NAS 更新中心" : updatePanel.summarySubtitle(), 11, ui.t.inkMuted, false));
        ui.flex(uRow, uInfo);
        uRow.addView(ui.text("›", 18, ui.t.inkSubtle, false));
        updateCard.addView(uRow);
        ui.floatingClick(updateCard, () -> { if (updatePanel != null) updatePanel.open(); });
        content.addView(updateCard);
        ui.gap(content, 10);

        // Privacy & Local Data Card
        LinearLayout privCard = ui.card();
        LinearLayout pRow = ui.row();
        pRow.addView(new FitnessIconView(this, FitnessIconView.Kind.PRIVACY, ui.t.green), ui.dp(34), ui.dp(34));
        ui.gap(pRow, 10);
        LinearLayout pInfo = ui.col();
        pInfo.addView(ui.text("健康数据与隐私说明", 15, ui.t.ink, true));
        ui.gap(pInfo, 2);
        pInfo.addView(ui.text("本机 SQLite 存储 · 禁用云备份 · AI 发送前脱敏确认", 11, ui.t.inkMuted, false));
        ui.flex(pRow, pInfo);
        pRow.addView(ui.text("›", 18, ui.t.inkSubtle, false));
        privCard.addView(pRow);
        ui.floatingClick(privCard, () -> startActivity(new Intent(this, PrivacyActivity.class)));
        content.addView(privCard);
    }

    private String connectionLabel() {
        switch (state) {
            case READY: return "● 已连接";
            case SYNCING: return "● 已连接 · 同步中";
            case CONNECTING: return "正在连接…";
            case SCANNING: return "扫描附近设备…";
            default: return "未连接";
        }
    }

    private void showDevice() {
        boolean paused = state == RingClient.State.IDLE && RingHandoff.isPaused(this, address);
        boolean busy = state == RingClient.State.SCANNING || state == RingClient.State.CONNECTING || state == RingClient.State.SYNCING;
        long last = prefs.getLong("sync." + address, 0);
        boolean auto = runtime.settings.collects(address);

        // 1) Hardware Asset Hero Card with PulseRingView Battery / Radar Halo
        LinearLayout hero = ui.heroCard();
        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);

        int haloColor = state == RingClient.State.SCANNING || state == RingClient.State.CONNECTING ? ui.t.blue
                : state == RingClient.State.SYNCING ? ui.t.cyan
                : ready() ? (battery >= 0 && battery < 20 ? ui.t.orange : ui.t.green)
                : ui.t.inkSubtle;
        PulseRingView ringHalo = new PulseRingView(this, ui.t, haloColor);
        ringHalo.setPulsing(busy);
        if (state == RingClient.State.SCANNING) {
            ringHalo.setProgress(0.35f);
            ringHalo.setLabels("扫描", "BLE");
        } else if (state == RingClient.State.CONNECTING) {
            ringHalo.setProgress(0.65f);
            ringHalo.setLabels("连接", "GATT");
        } else if (state == RingClient.State.SYNCING) {
            ringHalo.setProgress(0.82f);
            ringHalo.setLabels("同步", "数据中");
        } else if (ready()) {
            ringHalo.setProgress(battery >= 0 ? battery / 100f : 1f);
            ringHalo.setLabels(battery >= 0 ? battery + "%" : "在线", "已连接");
        } else {
            ringHalo.setProgress(0f);
            ringHalo.setLabels("离线", "未连接");
        }
        top.addView(ringHalo, ui.dp(96), ui.dp(96));
        ui.gap(top, 14);

        LinearLayout headInfo = ui.col();
        headInfo.addView(ui.display(deviceName.isEmpty() ? "星环戒指" : deviceName, 20, ui.t.ink));
        ui.gap(headInfo, 4);
        headInfo.addView(ui.text(status, 13, ready() ? ui.t.green : busy ? ui.t.blue : ui.t.inkMuted, true));
        if (!address.isEmpty()) {
            ui.gap(headInfo, 5);
            headInfo.addView(ui.tnum(address, 11, ui.t.inkSubtle, false));
        }
        ui.flex(top, headInfo);
        hero.addView(top);

        if (paused) {
            ui.gap(hero, 10);
            LinearLayout warn = ui.col();
            warn.setBackground(ui.shape(ui.t.tint(ui.t.orange), 12));
            ui.pad(warn, 12, 8);
            warn.addView(ui.text("已暂停自动重连。若其他应用正占用戒指，请先在该应用中断开。", 12, ui.t.orange, true));
            hero.addView(warn);
        }

        ui.gap(hero, 14);
        if (state == RingClient.State.IDLE || state == RingClient.State.SCANNING) {
            LinearLayout btnRow = ui.row();
            if (!address.isEmpty() && state == RingClient.State.IDLE) {
                ui.flex(btnRow, ui.accentButton(paused ? "重新连接" : "快速连接",
                        ui.t.blue, 0xffffffff, () -> beginBluetooth(address)));
                ui.gap(btnRow, 8);
            }
            if (state == RingClient.State.SCANNING) {
                ui.flex(btnRow, ui.accentButton("停止扫描", ui.t.tint(ui.t.red), ui.t.red, client::disconnect));
            } else {
                ui.flex(btnRow, address.isEmpty()
                        ? ui.accentButton("扫描附近戒指", ui.t.blue, 0xffffffff, () -> beginBluetooth(null))
                        : ui.button("扫描其他戒指", false, () -> beginBluetooth(null)));
            }
            hero.addView(btnRow);
        } else {
            String label = state == RingClient.State.CONNECTING ? "取消连接"
                    : state == RingClient.State.SYNCING ? "中止操作并断开戒指" : "断开戒指连接";
            hero.addView(ui.accentButton(label, ui.t.tint(ui.t.red), ui.t.red, session::disconnectByUser));
        }
        content.addView(hero);
        ui.gap(content, 10);

        // Live BLE Scan Results area
        if (state == RingClient.State.IDLE || state == RingClient.State.SCANNING) {
            discoveries = ui.col();
            content.addView(discoveries);
            renderDevices();
        }

        // 2) 3-Column Quick Status Strip
        LinearLayout quickStrip = ui.row();
        quickStrip.addView(miniStatTile("电池电量", battery >= 0 ? battery + "%" : "—",
                battery >= 0 && battery < 20 ? ui.t.orange : ui.t.green), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(quickStrip, 8);
        String lastShort = last == 0 ? "未同步"
                : Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm"));
        quickStrip.addView(miniStatTile("上次同步", lastShort, ui.t.ink), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(quickStrip, 8);
        quickStrip.addView(miniStatTile("自动同步", auto ? "每15分" : "已关闭",
                auto ? ui.t.blue : ui.t.inkMuted), new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(quickStrip);

        // 3) Health Sync Card
        ui.section(content, "健康数据同步");
        LinearLayout syncCard = ui.card();
        String stamp = last == 0 ? "尚无同步记录" : "上次同步 " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")) + prefs.getString("result." + address, "");
        syncCard.addView(ui.text(stamp, 12, ui.t.inkMuted, false));
        ui.gap(syncCard, 10);
        LinearLayout actions = ui.row();
        Button period = ui.button("补拉 " + days + " 天 ▾", false, this::chooseDays);
        ui.enable(period, state != RingClient.State.SYNCING);
        ui.flex(actions, period);
        ui.gap(actions, 8);
        Button sync = ui.accentButton("立即同步", ui.t.green, 0xffffffff, () -> client.sync(days));
        ui.enable(sync, ready());
        ui.flex(actions, sync);
        syncCard.addView(actions);
        ui.gap(syncCard, 12);
        syncCard.addView(ui.divider());
        ui.gap(syncCard, 6);

        syncCard.addView(ui.toggleRow("后台自动同步",
                auto ? "约每 15 分钟自动拉取 · " + runtime.settings.status(address, 0) : "开启后定时自动保存到本机",
                auto, next -> {
                    runtime.settings.setLocalCollection(address, next);
                    SyncJobs.reconcile(this, runtime.settings);
                    message(next ? "自动同步已开启，仅保存到本机" : "自动同步已关闭");
                    render(false);
                }));
        content.addView(syncCard);

        // 4) Ring Features Card
        ui.section(content, "戒指功能与提醒");
        LinearLayout featCard = ui.card();
        ui.pad(featCard, 0, 4);
        featCard.addView(featureRow(FitnessIconView.Kind.HEART, ui.t.red, "监测项目与采样频率",
                "管理心率、HRV、血氧、压力、体温监测", ready(), this::monitorSettings));
        featCard.addView(ui.divider());
        featCard.addView(featureRow(FitnessIconView.Kind.GESTURE, ui.t.purple, "触控手势与动作",
                "自定义单击、双击、滑动触发快捷动作", ready(), () -> gestures.open()));
        featCard.addView(ui.divider());
        String sysAlarm = io.github.xleaptic.alarm.SystemAlarms.status(this, address);
        featCard.addView(featureRow(FitnessIconView.Kind.ALARM, ui.t.orange, "同步系统下一闹钟",
                sysAlarm.isEmpty() ? "将手机下一次系统闹钟同步到戒指震动" : sysAlarm,
                !address.isEmpty() && state != RingClient.State.SYNCING, this::syncSystemAlarm));
        content.addView(featCard);
    }

    private LinearLayout miniStatTile(String label, String value, int valueColor) {
        LinearLayout box = ui.card();
        ui.pad(box, 12, 10);
        box.addView(ui.text(label, 11, ui.t.inkMuted, true));
        ui.gap(box, 3);
        box.addView(ui.tnum(value, 14, valueColor, true));
        return box;
    }

    private View featureRow(FitnessIconView.Kind icon, int accent, String title, String subtitle,
                            boolean enabled, Runnable action) {
        LinearLayout row = ui.row();
        ui.pad(row, 16, 13);
        row.addView(new FitnessIconView(this, icon, accent), ui.dp(34), ui.dp(34));
        ui.gap(row, 12);
        LinearLayout info = ui.col();
        info.addView(ui.text(title, 15, ui.t.ink, true));
        ui.gap(info, 2);
        info.addView(ui.text(subtitle, 12, ui.t.inkMuted, false));
        ui.flex(row, info);
        row.addView(ui.text("›", 18, ui.t.inkSubtle, false));
        ui.enable(row, enabled);
        if (enabled) row.setOnClickListener(v -> { ui.hapticTick(v); action.run(); });
        return row;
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
            for (RingClient.Discovery device : devices) {
                if (device.match == RingClient.Match.UNKNOWN) showDiscovery(device);
            }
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
        if (!device.connectable) detail += " · 不可连接";
        return title + "\n" + device.address + " · " + detail;
    }

    private void showDiscovery(RingClient.Discovery device) {
        boolean matched = device.connectable && device.match != RingClient.Match.UNKNOWN;
        LinearLayout card = ui.card();
        if (matched) card.setBackground(ui.outline(ui.t.softTint(ui.t.blue), ui.t.blue, 18));

        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new FitnessIconView(this, FitnessIconView.Kind.RING, matched ? ui.t.blue : ui.t.inkMuted),
                ui.dp(34), ui.dp(34));
        ui.gap(row, 10);

        LinearLayout info = ui.col();
        LinearLayout titleRow = ui.row();
        String name = device.name.isEmpty() && device.match == RingClient.Match.LAST_USED ? deviceName : device.name;
        String title = name.isEmpty() ? "未命名设备" : name;
        titleRow.addView(ui.text(title, 15, ui.t.ink, true));
        if (device.match != RingClient.Match.UNKNOWN) {
            ui.gap(titleRow, 6);
            String badge = device.match == RingClient.Match.LAST_USED ? "上次使用"
                    : device.match == RingClient.Match.COMMAND_SERVICE ? "匹配戒指" : "疑似戒指";
            titleRow.addView(ui.pill(badge, ui.t.blue));
        }
        info.addView(titleRow);
        ui.gap(info, 2);
        String src = device.source == RingClient.Source.CONNECTED ? "系统已连接"
                : device.source == RingClient.Source.BONDED ? "已配对" : device.rssi + " dBm";
        if (!device.connectable) src += " · 不可连接";
        TextView detailView = ui.tnum(device.address + " · " + src, 11, ui.t.inkMuted, false);
        detailView.setTag("detail:" + device.address);
        info.addView(detailView);
        ui.flex(row, info);

        // Visual 4-bar BLE RSSI signal meter
        int bars = (device.source == RingClient.Source.CONNECTED || device.source == RingClient.Source.BONDED) ? 4
                : device.rssi >= -58 ? 4 : device.rssi >= -70 ? 3 : device.rssi >= -82 ? 2 : 1;
        row.addView(signalMeter(bars, matched ? ui.t.blue : ui.t.inkMuted));
        card.addView(row);

        ui.enable(card, device.connectable);
        if (device.connectable) ui.floatingClick(card, () -> beginBluetooth(device.address));
        card.setTag(device.address);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ui.dp(8);
        discoveries.addView(card, params);
    }

    private View signalMeter(int activeBars, int color) {
        LinearLayout meter = ui.row();
        meter.setGravity(Gravity.BOTTOM);
        for (int i = 1; i <= 4; i++) {
            View bar = new View(this);
            bar.setBackground(ui.shape(i <= activeBars ? color : ui.t.bgSurface2, 999));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(3), ui.dp(5 + i * 3));
            if (i < 4) lp.rightMargin = ui.dp(2);
            meter.addView(bar, lp);
        }
        return meter;
    }

    private void chooseDays() {
        int[] values = {1, 3, 7};
        int sel = days == 3 ? 1 : days == 7 ? 2 : 0;
        GlassDetailDialog.showActionSheet(ui, "选择历史补拉范围", "单日同步最快，多天适合久未同步时补全",
                new String[]{"今天（1 天）", "最近 3 天", "最近 7 天"}, sel, i -> {
                    days = values[i];
                    prefs.edit().putInt("days", days).apply();
                    render(false);
                });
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
        message(io.github.xleaptic.alarm.SystemAlarms.sync(this, address));
        render(false);
    }

    private String[] blePermissions() {
        if (Build.VERSION.SDK_INT >= 31) return pendingAddress != null
                ? new String[]{Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        return pendingAddress == null && locationAvailable()
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION} : new String[0];
    }

    private void beginBluetooth(String mac) {
        pendingScale = false;
        pendingAddress = mac;
        for (String permission : blePermissions()) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(blePermissions(), BLE_PERMISSION);
                awaitingBluetoothResult = true;
                return;
            }
        }
        continueBluetooth();
    }

    private void beginScaleBluetooth(boolean replace) {
        pendingScale = true; pendingScaleReplace = replace; pendingAddress = null;
        for (String permission : blePermissions()) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(blePermissions(), BLE_PERMISSION);
                awaitingBluetoothResult = true;
                return;
            }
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
            if (pendingScale) { scalePanel.start(pendingScaleReplace); return; }
            if (pendingAddress == null) {
                boolean locationOff = Build.VERSION.SDK_INT <= 30 && !locationAvailable();
                boolean scanNearby = Build.VERSION.SDK_INT >= 31 || !locationOff &&
                        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                found.clear(); renderDevices();
                session.scan(scanNearby);
                if (locationOff) {
                    GlassDetailDialog.showConfirmSheet(ui, "打开定位以扫描新设备",
                            "已检查系统已知戒指。在 Android 11 及以下系统中，开启定位才能发现新的附近蓝牙设备。",
                            "打开定位设置", false, () -> {
                                startActivityForResult(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), LOCATION_SETTINGS);
                                awaitingBluetoothResult = true;
                            });
                }
            } else {
                RingHandoff.resume(this, pendingAddress);
                connectTo(pendingAddress);
            }
        } catch (SecurityException e) { error("蓝牙权限已撤销", e); }
        catch (RuntimeException e) { error("无法使用蓝牙", e); }
    }

    private boolean locationAvailable() {
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 0)
                != Settings.Secure.LOCATION_MODE_OFF;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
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
        } else if (request == UpdatePanel.LOCAL_NETWORK_PERMISSION) {
            if (updatePanel != null) {
                updatePanel.onPermissionResult(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
            }
        } else if (request == BLE_PERMISSION) {
            awaitingBluetoothResult = false;
            for (String p : blePermissions()) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                    if (Build.VERSION.SDK_INT <= 30 && pendingAddress == null && !pendingScale) {
                        continueBluetooth();
                        message("定位权限未开启，仅显示系统已知戒指");
                        return;
                    }
                    message("扫描和连接需要蓝牙权限。可在系统的应用权限中开启。");
                    return;
                }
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
            View detail = discoveries.findViewWithTag("detail:" + device.address);
            if (detail instanceof TextView) {
                String src = device.source == RingClient.Source.CONNECTED ? "系统已连接"
                        : device.source == RingClient.Source.BONDED ? "已配对" : device.rssi + " dBm";
                if (!device.connectable) src += " · 不可连接";
                String nextText = device.address + " · " + src;
                if (!nextText.contentEquals(((TextView) detail).getText())) ((TextView) detail).setText(nextText);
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
            day = new DayLog(date, Collections.emptyList());
            loadDay();
            found.clear();
        }
        if (next == RingClient.State.CONNECTING) batteryRequested = false;
        state = next; status = detail;
        if (page == 3 || page == 0 && subpage.isEmpty()) render(false);
    }

    void onBattery(int percent) {
        battery = percent;
        if (!address.isEmpty()) prefs.edit().putInt("battery." + address, percent).apply();
        if (page == 3 || page == 0 && subpage.isEmpty()) render(false);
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
        if (page == 3) render(false);
    }
    void onSyncSaved(String detail) {
        status = detail;
        loadDay();
    }
    void onRealTimeHeartRate(int bpm) {
        lastLiveBpm = bpm;
        MeasurementPanel.onMeasurement(ManualMeasurement.Metric.HEART_RATE, bpm);
        WorkoutDialog.onRealTimeHeartRate(bpm);
        updateLiveWorkoutPill();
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
                && !MeasurementPanel.isVisible(ManualMeasurement.Metric.HEART_RATE)) {
            lastLiveBpm = -1;
            loadDay();
        }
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
        if (!closing) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void error(String msg, Exception e) { runOnUiThread(() -> message(msg + " · " + e.getMessage())); }
}
