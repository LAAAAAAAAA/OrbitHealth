package io.github.xleaptic;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Orbit Health 2.0 Workout Studio:
 * - Visual icon selector grid for all 6 workout types
 * - 3-2-1 PulseRingView countdown with ring vibration
 * - Live workout dashboard with dynamic HR-zone ambient glow + 1.5s hold-to-finish protection
 * - Post-workout summary with 5-zone color-band HR chart and proportional zone bars
 */
final class WorkoutDialog {
    static final int STEP_PERMISSION = 44;
    private static WorkoutDialog visible;

    private final Activity activity;
    private final Ui ui;
    private final RingStore db;
    private final String ring;
    private final BodyStore body;
    private final WorkoutStore store;
    private final WorkoutTracker tracker;
    private RingSession session;
    private final Runnable changed;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout content, activeHeroCard;
    private TextView timer, steps, calories, liveHeart, liveState, liveZoneBadge;
    private int currentBpm = -1, lastCountdown = 4;
    private final WorkoutHeartRate.LiveFilter liveHeartFilter = new WorkoutHeartRate.LiveFilter();
    private WorkoutStore.Record report;
    private String selectedType = WorkoutStore.TYPES[0];
    private CountDownTimer countdown;
    private boolean countdownAfterPermission;

    private final Runnable heartTimeout = () -> {
        if (liveState == null) return;
        liveState.setText(currentBpm < 0 ? "暂未收到即时心率 · 请检查佩戴与戒指连接"
                : "即时心率更新暂停 · 正在等待戒指恢复数据");
        session.onRealTimeDataTimeout();
    };

    private WorkoutDialog(Activity activity, Ui ui, RingStore db, String ring, BodyStore body, Runnable changed) {
        this.activity = activity; this.ui = ui; this.db = db; this.ring = ring; this.body = body;
        this.changed = changed; store = new WorkoutStore(activity); tracker = WorkoutTracker.get(activity);
        session = RingSession.get(activity);
    }

    static void show(Activity activity, Ui ui, View anchor, RingStore db, String ring, BodyStore body, Runnable changed) {
        WorkoutDialog dialog = new WorkoutDialog(activity, ui, db, ring, body, changed);
        GlassDetailDialog.show(ui, anchor, WorkoutStore.hasActive(activity) ? "运动实况" : "运动中心",
                content -> dialog.attach(content));
    }

    static void onPermissionResult(Activity activity, boolean granted) {
        WorkoutTracker.get(activity).restore();
        if (visible != null) {
            if (visible.countdownAfterPermission) {
                visible.countdownAfterPermission = false; visible.beginCountdown();
            } else visible.render();
            visible.message(granted ? "手机计步已开启" : "未授权计步，仍可记录运动时长与心率");
        }
    }

    private void attach(LinearLayout content) {
        this.content = content; visible = this;
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { tracker.restore(); tick.run(); }
            @Override public void onViewDetachedFromWindow(View v) {
                handler.removeCallbacks(tick); handler.removeCallbacks(heartTimeout);
                if (countdown != null) countdown.cancel();
                countdownAfterPermission = false;
                if (visible == WorkoutDialog.this) visible = null;
                changed.run();
            }
        });
        render();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            WorkoutStore.Active active = store.active();
            if (active != null && timer != null) {
                timer.setText(WorkoutMath.duration(active.elapsed(System.currentTimeMillis())));
                if (steps != null) steps.setText(String.format(Locale.CHINA, "%,d", active.steps));
                if (calories != null) calories.setText(active.activeCalories(null, System.currentTimeMillis()) + " kcal");
            }
            handler.postDelayed(this, 1000);
        }
    };

    static void onRealTimeHeartRate(int bpm) {
        WorkoutDialog dialog = visible;
        if (dialog == null) return;
        double filtered = dialog.liveHeartFilter.add(bpm);
        if (Double.isNaN(filtered)) return;
        dialog.currentBpm = (int) Math.round(filtered);
        if (dialog.liveHeart != null) dialog.liveHeart.setText(dialog.currentBpm + " bpm");
        if (dialog.liveState != null) dialog.liveState.setText("● 平滑显示 · 原始心率每 5 秒保存");
        dialog.updateZoneAccent(dialog.currentBpm);
        dialog.handler.removeCallbacks(dialog.heartTimeout);
        dialog.handler.postDelayed(dialog.heartTimeout, 15000);
    }

    static void onRealTimeState(String detail) {
        WorkoutDialog dialog = visible;
        if (dialog != null && dialog.liveState != null) {
            dialog.liveState.setText(detail);
            if (detail.contains("正在测量")) {
                dialog.handler.removeCallbacks(dialog.heartTimeout);
                dialog.handler.postDelayed(dialog.heartTimeout, 15000);
            }
            if (detail.contains("失败") || detail.contains("拒绝") || detail.contains("中断")) {
                dialog.handler.removeCallbacks(dialog.heartTimeout);
            }
        }
    }

    private void updateZoneAccent(int bpm) {
        if (liveZoneBadge == null || activeHeroCard == null) return;
        int z = WorkoutMath.zone(bpm, body.age());
        if (z < 0) return;
        int[] zCols = {ui.t.cyan, ui.t.green, ui.t.orange, ui.t.red, ui.t.purple};
        int col = zCols[z];
        liveZoneBadge.setText(WorkoutMath.ZONE_NAMES[z]);
        liveZoneBadge.setTextColor(col);
        liveZoneBadge.setBackground(ui.shape(ui.t.tint(col), 999));
        int bgTop = ui.t.dark ? ThemeTokens.withAlpha(col, 0x40) : ThemeTokens.withAlpha(col, 0x22);
        int bgBot = ui.t.bgSurface;
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{bgTop, bgBot});
        gd.setCornerRadius(ui.dpf(24));
        gd.setStroke(Math.max(1, Math.round(ui.dpf(0.8f))), ThemeTokens.withAlpha(col, 0x66));
        activeHeroCard.setBackground(gd);
    }

    private void render() {
        if (content == null) return;
        handler.removeCallbacks(tick); handler.removeCallbacks(heartTimeout);
        if (countdown != null) countdown.cancel();
        timer = null; steps = null; calories = null; liveHeart = null; liveState = null; liveZoneBadge = null; activeHeroCard = null;
        content.removeAllViews();
        WorkoutStore.Active active = store.active();
        if (report != null) showReport(report);
        else if (active != null) showActive(active);
        else showChooser();
        handler.post(tick);
    }

    private FitnessIconView.Kind iconForType(String type) {
        if ("健走".equals(type)) return FitnessIconView.Kind.WALK;
        if ("跑步".equals(type)) return FitnessIconView.Kind.RUN;
        if ("骑行".equals(type)) return FitnessIconView.Kind.BIKE;
        if ("瑜伽".equals(type)) return FitnessIconView.Kind.YOGA;
        if ("力量训练".equals(type)) return FitnessIconView.Kind.STRENGTH;
        return FitnessIconView.Kind.WORKOUT;
    }

    private void showChooser() {
        // Weekly Workout Summary 3-column strip
        long weekStart = java.time.LocalDate.now().minusDays(6)
                .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        int weekCount = 0; long weekDurMs = 0; long weekSteps = 0;
        for (WorkoutStore.Record r : store.records()) {
            if (r.start >= weekStart) { weekCount++; weekDurMs += r.duration; weekSteps += r.steps; }
        }
        LinearLayout weekRow = ui.row();
        weekRow.addView(statCard("近7天次数", weekCount + " 次", ui.t.red), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(weekRow, 8);
        weekRow.addView(statCard("运动总时长", (weekDurMs / 60_000L) + " 分钟", ui.t.green), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(weekRow, 8);
        weekRow.addView(statCard("运动步数", String.format(Locale.CHINA, "%,d", weekSteps), ui.t.orange), new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(weekRow);
        ui.gap(content, 12);

        LinearLayout intro = ui.heroCard();
        intro.addView(ui.eyebrow("WORKOUT STUDIO", ui.t.red));
        ui.gap(intro, 5);
        intro.addView(ui.display("选择运动项目", 22, ui.t.ink));
        ui.gap(intro, 4);
        intro.addView(ui.text("手机记录时长与步数，戒指连续采集运动心率；六项运动按 MET 估算热量。", 12, ui.t.inkMuted, false));
        content.addView(intro);
        ui.gap(content, 12);

        for (int i = 0; i < WorkoutStore.TYPES.length; i += 2) {
            LinearLayout row = ui.row();
            ui.flex(row, typeCard(WorkoutStore.TYPES[i]));
            ui.gap(row, 10);
            ui.flex(row, typeCard(WorkoutStore.TYPES[i + 1]));
            content.addView(row);
            ui.gap(content, 10);
        }

        content.addView(ui.accentButton("开始 " + selectedType + "（3 秒倒计时）", ui.t.red, 0xffffffff, this::confirmStart));
        ui.gap(content, 16);

        showHistory();
        showZones(null);
        content.addView(ui.text("不足 5 分钟不会保存。热量参考一般强度 MET；总热量含静息，活动热量不含，均为估算值。", 12, ui.t.inkSubtle, false));
    }

    private View typeCard(String type) {
        boolean sel = type.equals(selectedType);
        LinearLayout c = ui.card();
        ui.pad(c, 14, 14);
        if (sel) {
            c.setBackground(ui.outline(ui.t.tint(ui.t.red), ui.t.red, 18));
        }
        LinearLayout row = ui.row();
        row.addView(new FitnessIconView(activity, iconForType(type), sel ? ui.t.red : ui.t.inkMuted), ui.dp(34), ui.dp(34));
        ui.gap(row, 10);
        row.addView(ui.text(type, 15, sel ? ui.t.red : ui.t.ink, true));
        c.addView(row);
        ui.gap(c, 4);
        c.addView(ui.text(String.format(Locale.CHINA, "%.1f MET · 一般强度", WorkoutMath.met(type)),
                11, ui.t.inkSubtle, false));
        ui.floatingClick(c, () -> { ui.hapticTick(c); selectedType = type; render(); });
        return c;
    }

    private void confirmStart() {
        if (!WorkoutTracker.permitted(activity) && Build.VERSION.SDK_INT >= 29) {
            countdownAfterPermission = true;
            activity.requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, STEP_PERMISSION);
        } else beginCountdown();
    }

    private void beginCountdown() {
        handler.removeCallbacks(tick);
        if (countdown != null) countdown.cancel();
        content.removeAllViews();
        timer = null; steps = null;

        LinearLayout hero = ui.heroCard();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.addView(ui.eyebrow(selectedType, ui.t.red));
        ui.gap(hero, 14);

        final PulseRingView halo = new PulseRingView(activity, ui.t, ui.t.red);
        halo.setLabels("3", "准备开始");
        halo.setProgress(1f);
        halo.setPulsing(true);
        hero.addView(halo, ui.dp(190), ui.dp(190));
        ui.gap(hero, 12);
        hero.addView(ui.text("请确认戒指贴合手指，倒计时结束后正式计时", 13, ui.t.inkMuted, false));
        content.addView(hero);
        ui.gap(content, 14);

        lastCountdown = 3;
        session.vibrateRing();
        content.addView(ui.button("取消", false, () -> {
            session.vibrateRing();
            if (countdown != null) countdown.cancel();
            render();
        }));

        countdown = new CountDownTimer(3000, 60) {
            @Override public void onTick(long remaining) {
                int cur = Math.max(1, (int) ((remaining + 999) / 1000));
                halo.setLabels(String.valueOf(cur), "准备开始");
                halo.setProgress(remaining / 3000f);
                if (cur != lastCountdown) {
                    lastCountdown = cur;
                    session.vibrateRing();
                }
            }
            @Override public void onFinish() {
                BodyMetrics latestBody = body.latest();
                store.start(selectedType, System.currentTimeMillis(), latestBody == null ? null : latestBody.weightKg);
                report = null; currentBpm = -1; liveHeartFilter.reset();
                tracker.restore();
                session.startWorkout();
                handler.postDelayed(session::vibrateRing, 300);
                render();
            }
        }.start();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showActive(WorkoutStore.Active active) {
        activeHeroCard = ui.accentCard();
        LinearLayout top = ui.row();
        top.addView(ui.eyebrow(active.type + " · 实况记录", ui.t.red));
        ui.flex(top, new View(activity));
        liveZoneBadge = ui.pill(active.running ? "监测中" : "已暂停", active.running ? ui.t.green : ui.t.orange);
        top.addView(liveZoneBadge);
        activeHeroCard.addView(top);
        ui.gap(activeHeroCard, 10);

        timer = ui.tnum(WorkoutMath.duration(active.elapsed(System.currentTimeMillis())), 48, ui.t.ink, true);
        activeHeroCard.addView(timer);
        ui.gap(activeHeroCard, 4);

        liveState = ui.text(active.running ? "● 正在连接连续戒指心率…" : "Ⅱ 运动已暂停", 13, ui.t.inkMuted, true);
        activeHeroCard.addView(liveState);
        content.addView(activeHeroCard);
        ui.gap(content, 12);

        // Live HR & Steps cards
        LinearLayout stats = ui.row();
        WorkoutMath.Summary heart = heart(active.started, System.currentTimeMillis());
        String hrStr = currentBpm > 0 ? currentBpm + " bpm"
                : heart.latest == null ? "—" : Dashboard.number(heart.latest) + " bpm";
        LinearLayout hrBox = statCard("♥ 实时心率", hrStr, ui.t.red);
        liveHeart = (TextView) hrBox.getChildAt(2);
        LinearLayout stepBox = statCard("▲ 手机步数", String.format(Locale.CHINA, "%,d", active.steps), ui.t.orange);
        steps = (TextView) stepBox.getChildAt(2);
        LinearLayout calorieBox = statCard("● 活动热量", active.activeCalories(null, System.currentTimeMillis()) + " kcal", ui.t.green);
        calories = (TextView) calorieBox.getChildAt(2);
        ui.flex(stats, hrBox); ui.gap(stats, 8); ui.flex(stats, stepBox);
        ui.gap(stats, 8); ui.flex(stats, calorieBox);
        content.addView(stats);
        ui.gap(content, 14);

        if (currentBpm > 0) updateZoneAccent(currentBpm);

        if (!WorkoutTracker.permitted(activity)) {
            content.addView(ui.button("开启手机计步权限", false, () -> {
                if (Build.VERSION.SDK_INT >= 29) activity.requestPermissions(
                        new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, STEP_PERMISSION);
            }));
            ui.gap(content, 10);
        }

        // Pause + Hold-to-finish (1.5s accidental-tap prevention)
        LinearLayout actions = ui.row();
        Button pause = ui.button(active.running ? "暂停" : "继续", false, () -> {
            session.vibrateRing();
            long now = System.currentTimeMillis();
            if (store.active() != null && store.active().running) { store.pause(now); tracker.stop(); }
            else { store.resume(now); tracker.restore(); }
            render();
        });
        ui.flex(actions, pause);
        ui.gap(actions, 10);

        final Button finish = ui.accentButton("长按结束并保存", ui.t.red, 0xffffffff, () -> {
            message("请长按 1.2 秒以防误触结束");
        });
        final Runnable finishRunnable = () -> {
            if (ThemeTokens.hapticsEnabled(activity)) {
                finish.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
            WorkoutStore.Record saved = store.finish(System.currentTimeMillis());
            tracker.stop();
            session.stopWorkout();
            report = saved;
            render();
            message(saved == null ? "运动不足 5 分钟，本次未保存" : "运动记录已保存到本机");
        };
        finish.setOnTouchListener((v, event) -> {
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                finish.setText("继续按住结束…");
                finish.animate().scaleX(0.95f).scaleY(0.95f).setDuration(120).start();
                handler.postDelayed(finishRunnable, 1200);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(finishRunnable);
                finish.setText("长按结束并保存");
                finish.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
            }
            return false;
        });
        ui.flex(actions, finish);
        content.addView(actions);
        ui.gap(content, 12);

        content.addView(ui.text("关闭此窗口不会中断运动，首页底部将保留实时运动浮条。", 12, ui.t.inkSubtle, false));
        if (active.running) {
            handler.removeCallbacks(heartTimeout);
            handler.postDelayed(heartTimeout, 15000);
        }
    }

    private LinearLayout statCard(String label, String value, int accent) {
        LinearLayout box = ui.card();
        box.addView(ui.text(label, 12, accent, true));
        ui.gap(box, 6);
        box.addView(ui.tnum(value, 22, ui.t.ink, true));
        return box;
    }

    private void showReport(WorkoutStore.Record record) {
        LinearLayout hero = ui.heroCard();
        hero.addView(ui.eyebrow("WORKOUT SUMMARY", ui.t.green));
        ui.gap(hero, 5);
        hero.addView(ui.display(record.type + " · 已完成", 24, ui.t.ink));
        ui.gap(hero, 6);
        hero.addView(ui.tnum(WorkoutMath.duration(record.duration), 40, ui.t.ink, true));
        ui.gap(hero, 4);
        hero.addView(ui.text(Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 12, ui.t.inkMuted, false));
        content.addView(hero);
        ui.gap(content, 12);

        List<Sample> heartSamples = heartSamples(record.start, record.end);
        WorkoutMath.Summary heart = WorkoutMath.summarize(heartSamples, record.start, record.end, body.age());

        LinearLayout stats = ui.row();
        ui.flex(stats, statCard("▲ 步数", String.format(Locale.CHINA, "%,d", record.steps), ui.t.orange));
        ui.gap(stats, 8);
        ui.flex(stats, statCard("♥ 平均心率", heart.average == null ? "—" : Math.round(heart.average) + " bpm", ui.t.red));
        ui.gap(stats, 8);
        ui.flex(stats, statCard("最高心率", heart.max == null ? "—" : Math.round(heart.max) + " bpm", ui.t.purple));
        content.addView(stats);
        ui.gap(content, 8);
        LinearLayout energy = ui.row();
        ui.flex(energy, statCard("● 活动热量（估算）", record.activeCalories(currentWeight()) + " kcal", ui.t.green));
        ui.gap(energy, 8);
        ui.flex(energy, statCard("总热量（含静息）", record.totalCalories(currentWeight()) + " kcal", ui.t.orange));
        content.addView(energy);
        ui.gap(content, 6);
        content.addView(ui.text(String.format(Locale.CHINA, "按 %.1f MET、实际运动时长和%s估算",
                WorkoutMath.met(record.type), record.weightKg != null
                        ? String.format(Locale.CHINA, "运动时体重 %.1f kg", record.weightKg)
                        : record.totalKcal >= 0 ? "默认 70 kg" : "当前体重"), 11, ui.t.inkSubtle, false));
        ui.gap(content, 12);

        // Workout Heart Rate Chart with 5-zone color background bands
        LinearLayout heartCard = ui.heroCard();
        heartCard.addView(ui.eyebrow("WORKOUT HEART RATE", ui.t.red));
        ui.gap(heartCard, 4);
        final TextView hrTitle = ui.display("运动心率曲线", 18, ui.t.ink);
        heartCard.addView(hrTitle);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("HH:mm");
        String sTime = Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault()).format(fmt);
        String eTime = Instant.ofEpochMilli(record.end).atZone(ZoneId.systemDefault()).format(fmt);
        List<Sample> displayHeartSamples = WorkoutHeartRate.forDisplay(heartSamples, record.start, record.end);
        final String defSub = sTime + " – " + eTime + " · " + heart.count + " 个有效样本 · 已平滑显示";
        final TextView hrSub = ui.text(defSub, 12, ui.t.inkMuted, false);
        heartCard.addView(hrSub);
        ui.gap(heartCard, 10);

        List<HealthChartView.Bucket> buckets = new ArrayList<>();
        long span = Math.max(1L, record.end - record.start);
        long previousHeartAt = Long.MIN_VALUE;
        for (Sample s : displayHeartSamples) {
            float x = (s.startMillis - record.start) / (float) span;
            String tl = Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()).format(fmt);
            boolean gap = previousHeartAt != Long.MIN_VALUE && s.startMillis - previousHeartAt > 30_000;
            buckets.add(new HealthChartView.Bucket(x, s.value, tl, Math.round(s.value) + " bpm", gap));
            previousHeartAt = s.startMillis;
        }
        String midTime = Instant.ofEpochMilli(record.start + span / 2).atZone(ZoneId.systemDefault()).format(fmt);
        HealthChartView chart = new HealthChartView(ui.ctx, ui.t, HealthChartView.Mode.WORKOUT_ZONES,
                ui.t.red, "bpm", buckets, new String[]{sTime, midTime, eTime},
                heart.average, heart.average == null ? null : "均值 " + Math.round(heart.average),
                null, null, WorkoutMath.maxHeartRate(body.age()),
                b -> {
                    if (b == null) { hrTitle.setText("运动心率曲线"); hrSub.setText(defSub); }
                    else { hrTitle.setText(b.valueLabel); hrSub.setText("采样时间 · " + b.timeLabel); }
                });
        heartCard.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(210)));
        content.addView(heartCard);
        ui.gap(content, 6);
        content.addView(ui.text("统计使用有效原始样本；曲线用 3 点中位数 + 短时平滑展示。手表与戒指算法不同，曲线不会完全一致。",
                11, ui.t.inkSubtle, false));
        ui.gap(content, 12);

        showZones(heart);
        content.addView(ui.button("返回运动中心", false, () -> { report = null; render(); }));
    }

    private void showZones(WorkoutMath.Summary summary) {
        LinearLayout card = ui.card();
        card.addView(ui.eyebrow("HEART RATE ZONES", ui.t.red));
        ui.gap(card, 4);
        int age = body.age(), max = WorkoutMath.maxHeartRate(age);
        card.addView(ui.display(max == 0 ? "5 级心率区间参考" : "估算最大心率 " + max + " bpm", 17, ui.t.ink));
        ui.gap(card, 3);
        card.addView(ui.text(max == 0 ? "在「体脂 → 资料」填写出生日期后可计算个人区间"
                : "按 220 − 年龄估算，仅作运动强度参考", 11, ui.t.inkMuted, false));
        ui.gap(card, 12);

        int[] zCols = {ui.t.cyan, ui.t.green, ui.t.orange, ui.t.red, ui.t.purple};
        double totalSeconds = summary == null ? 0 : Math.max(1, summary.sampledSeconds);

        for (int i = 0; i < WorkoutMath.ZONE_NAMES.length; i++) {
            LinearLayout row = ui.row();
            row.addView(ui.text("● " + WorkoutMath.ZONE_NAMES[i], 13, zCols[i], true));
            ui.flex(row, new View(activity));
            String range = max == 0
                    ? WorkoutMath.ZONE_LOW[i] + "–" + (i == 4 ? "100" : WorkoutMath.ZONE_HIGH[i]) + "%"
                    : (i == 4 ? "≥ " + Math.round(max * 0.9) + " bpm"
                    : Math.round(max * WorkoutMath.ZONE_LOW[i] / 100.0) + "–"
                    + Math.round(max * WorkoutMath.ZONE_HIGH[i] / 100.0) + " bpm");
            if (summary != null && summary.count > 0) {
                int pct = (int) Math.round(summary.zoneSeconds[i] * 100f / totalSeconds);
                range += " · " + pct + "%";
            }
            row.addView(ui.tnum(range, 12, ui.t.inkMuted, false));
            card.addView(row);

            if (summary != null && summary.count > 0) {
                ui.gap(card, 4);
                LinearLayout track = ui.row();
                track.setBackground(ui.shape(ui.t.bgSurface2, 999));
                float ratio = (float) (summary.zoneSeconds[i] / totalSeconds);
                View fill = new View(activity);
                fill.setBackground(ui.shape(zCols[i], 999));
                track.addView(fill, new LinearLayout.LayoutParams(0, ui.dp(6), Math.max(0.02f, ratio)));
                if (ratio < 1f) {
                    track.addView(new View(activity), new LinearLayout.LayoutParams(0, ui.dp(6), 1f - ratio));
                }
                card.addView(track, new LinearLayout.LayoutParams(-1, ui.dp(6)));
            }
            if (i + 1 < WorkoutMath.ZONE_NAMES.length) ui.gap(card, 9);
        }
        content.addView(card);
        ui.gap(content, 12);
    }

    private void showHistory() {
        List<WorkoutStore.Record> records = store.records();
        if (records.isEmpty()) return;
        ui.section(content, "最近运动记录");
        for (int i = 0; i < Math.min(5, records.size()); i++) {
            WorkoutStore.Record record = records.get(i);
            LinearLayout row = ui.card();
            LinearLayout top = ui.row();
            top.addView(new FitnessIconView(activity, iconForType(record.type), ui.t.red), ui.dp(34), ui.dp(34));
            ui.gap(top, 10);
            LinearLayout info = ui.col();
            info.addView(ui.text(record.type + " · " + WorkoutMath.duration(record.duration), 15, ui.t.ink, true));
            ui.gap(info, 2);
            info.addView(ui.text(String.format(Locale.CHINA, "%,d 步 · ", record.steps)
                    + record.activeCalories(currentWeight()) + " kcal · "
                    + Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 12, ui.t.inkMuted, false));
            ui.flex(top, info);
            top.addView(ui.text("›", 18, ui.t.inkSubtle, false));
            row.addView(top);
            ui.floatingClick(row, () -> { report = record; render(); });
            content.addView(row);
            ui.gap(content, 8);
        }
    }

    private Double currentWeight() {
        BodyMetrics latest = body.latest();
        return latest == null ? null : latest.weightKg;
    }

    private WorkoutMath.Summary heart(long start, long end) {
        return WorkoutMath.summarize(heartSamples(start, end), start, end, body.age());
    }

    private List<Sample> heartSamples(long start, long end) {
        return ring == null || ring.isEmpty() ? java.util.Collections.emptyList() : db.heartRate(ring, start, end);
    }

    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
