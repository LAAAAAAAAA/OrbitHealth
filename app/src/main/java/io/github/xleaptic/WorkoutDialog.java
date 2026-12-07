package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Start, pause and finish a workout with continuous ring heart-rate sampling. */
final class WorkoutDialog {
    static final int STEP_PERMISSION = 44;
    private static WorkoutDialog visible;
    private final Activity activity; private final Ui ui; private final RingStore db; private final String ring;
    private final BodyStore body; private final WorkoutStore store; private final WorkoutTracker tracker;
    private RingSession session;
    private final Runnable changed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout content; private TextView timer, steps, liveHeart, liveState;
    private int currentBpm = -1, lastCountdown = 4;
    private WorkoutStore.Record report;
    private String selectedType = WorkoutStore.TYPES[0];
    private CountDownTimer countdown;
    private boolean countdownAfterPermission;
    private final Runnable heartTimeout = () -> {
        if (currentBpm < 0 && liveState != null) {
            liveState.setText("暂未收到即时心率 · 请检查佩戴；当前固件可能不支持连续测量");
            session.onRealTimeDataTimeout();
        }
    };

    private WorkoutDialog(Activity activity, Ui ui, RingStore db, String ring, BodyStore body, Runnable changed) {
        this.activity = activity; this.ui = ui; this.db = db; this.ring = ring; this.body = body;
        this.changed = changed; store = new WorkoutStore(activity); tracker = WorkoutTracker.get(activity);
        session = RingSession.get(activity);
    }
    static void show(Activity activity, Ui ui, View anchor, RingStore db, String ring, BodyStore body, Runnable changed) {
        WorkoutDialog dialog = new WorkoutDialog(activity, ui, db, ring, body, changed);
        GlassDetailDialog.show(ui, anchor, WorkoutStore.hasActive(activity) ? "运动进行中" : "开始运动",
                content -> dialog.attach(content));
    }
    static void onPermissionResult(Activity activity, boolean granted) {
        WorkoutTracker.get(activity).restore();
        if (visible != null) {
            if (visible.countdownAfterPermission) {
                visible.countdownAfterPermission = false; visible.beginCountdown();
            } else visible.render();
            visible.message(granted ? "手机计步已开启" : "未授权计步，仍可记录运动时长");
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
                steps.setText(String.valueOf(active.steps));
            }
            handler.postDelayed(this, 1000);
        }
    };
    static void onRealTimeHeartRate(int bpm) {
        WorkoutDialog dialog = visible; if (dialog == null) return;
        dialog.handler.removeCallbacks(dialog.heartTimeout);
        dialog.currentBpm = bpm;
        if (dialog.liveHeart != null) dialog.liveHeart.setText(bpm + " bpm");
        if (dialog.liveState != null) dialog.liveState.setText("● 连续即时心率 · 最多每 5 秒保存一条");
    }
    static void onRealTimeState(String detail) {
        WorkoutDialog dialog = visible;
        if (dialog != null && dialog.liveState != null) {
            dialog.liveState.setText(detail);
            if (detail.contains("正在测量")) {
                dialog.handler.removeCallbacks(dialog.heartTimeout);
                dialog.handler.postDelayed(dialog.heartTimeout, 15000);
            }
            if (detail.contains("失败") || detail.contains("拒绝") || detail.contains("中断"))
                dialog.handler.removeCallbacks(dialog.heartTimeout);
        }
    }
    private void render() {
        if (content == null) return;
        handler.removeCallbacks(tick); if (countdown != null) countdown.cancel();
        timer = null; steps = null; content.removeAllViews();
        WorkoutStore.Active active = store.active();
        if (report != null) showReport(report);
        else if (active != null) showActive(active);
        else showChooser();
        handler.post(tick);
    }
    private void showChooser() {
        LinearLayout intro = ui.card(); intro.addView(ui.eyebrow("START MOVING")); ui.gap(intro, 7);
        intro.addView(ui.text("选择今天的运动", 24, Ui.INK, true)); ui.gap(intro, 5);
        intro.addView(ui.text("手机记录运动时长与步数；运动期间连续读取戒指心率，结束后生成运动摘要。", 13, Ui.MUTED, false));
        content.addView(intro); ui.gap(content, 14);
        for (int i = 0; i < WorkoutStore.TYPES.length; i += 2) {
            LinearLayout row = ui.row();
            String first = WorkoutStore.TYPES[i], second = WorkoutStore.TYPES[i + 1];
            Button a = ui.button(first, first.equals(selectedType), () -> { selectedType = first; render(); });
            Button b = ui.button(second, second.equals(selectedType), () -> { selectedType = second; render(); });
            ui.flex(row, a); ui.gap(row, 12); ui.flex(row, b); content.addView(row); ui.gap(content, 12);
        }
        content.addView(ui.button("确定开始 · " + selectedType, true, this::confirmStart)); ui.gap(content, 16);
        showZones(null); showHistory();
        content.addView(ui.text("步数来自手机传感器，请尽量随身携带手机。心率来自戒指连续即时测量。",
                12, Ui.MUTED, false));
    }
    private void confirmStart() {
        if (!WorkoutTracker.permitted(activity) && Build.VERSION.SDK_INT >= 29) {
            countdownAfterPermission = true;
            activity.requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, STEP_PERMISSION);
        } else beginCountdown();
    }
    private void beginCountdown() {
        handler.removeCallbacks(tick); if (countdown != null) countdown.cancel();
        content.removeAllViews(); timer = null; steps = null;
        LinearLayout hero = ui.accentCard(); hero.addView(ui.eyebrow(selectedType)); ui.gap(hero, 12);
        TextView number = ui.display("3", 72, Ui.INK); number.setGravity(android.view.Gravity.CENTER);
        lastCountdown = 3; session.vibrateRing();
        hero.addView(number); ui.gap(hero, 8);
        TextView preparing = ui.text("准备开始", 17, Ui.INK, true); preparing.setGravity(android.view.Gravity.CENTER);
        hero.addView(preparing); content.addView(hero); ui.gap(content, 16);
        content.addView(ui.text("请佩戴好戒指并随身携带手机，倒计时结束后才正式记录。", 13, Ui.MUTED, false));
        ui.gap(content, 16); content.addView(ui.button("取消", false, () -> {
            session.vibrateRing(); if (countdown != null) countdown.cancel(); render();
        }));
        countdown = new CountDownTimer(3000, 100) {
            @Override public void onTick(long remaining) {
                int current = Math.max(1, (int) ((remaining + 999) / 1000));
                number.setText(String.valueOf(current));
                if (current != lastCountdown) { lastCountdown = current; session.vibrateRing(); }
            }
            @Override public void onFinish() {
                store.start(selectedType, System.currentTimeMillis()); report = null; currentBpm = -1;
                tracker.restore(); session.startWorkout();
                handler.postDelayed(session::vibrateRing, 300); render();
            }
        }.start();
    }
    private void showActive(WorkoutStore.Active active) {
        LinearLayout hero = ui.accentCard(); hero.addView(ui.eyebrow(active.type)); ui.gap(hero, 9);
        timer = ui.text(WorkoutMath.duration(active.elapsed(System.currentTimeMillis())), 42, Ui.INK, true);
        timer.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); hero.addView(timer); ui.gap(hero, 5);
        liveState = ui.text(active.running ? "●  正在记录 · 正在连接连续心率" : "Ⅱ  已暂停", 13, Ui.INK, true);
        hero.addView(liveState);
        content.addView(hero); ui.gap(content, 14);
        LinearLayout stats = ui.row();
        LinearLayout stepBox = stat("手机步数", String.valueOf(active.steps)); steps = findValue(stepBox);
        WorkoutMath.Summary heart = heart(active.started, System.currentTimeMillis());
        LinearLayout heartBox = stat("即时戒指心率", currentBpm > 0 ? currentBpm + " bpm"
                : heart.latest == null ? "—" : Dashboard.number(heart.latest) + " bpm");
        liveHeart = findValue(heartBox);
        ui.flex(stats, stepBox); ui.gap(stats, 12); ui.flex(stats, heartBox); content.addView(stats); ui.gap(content, 16);
        if (!WorkoutTracker.permitted(activity)) {
            content.addView(ui.button("开启手机计步权限", false, () -> {
                if (Build.VERSION.SDK_INT >= 29) activity.requestPermissions(
                        new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, STEP_PERMISSION);
            })); ui.gap(content, 12);
        } else if (!tracker.available()) content.addView(ui.text("此手机没有计步传感器，本次仍可记录时长与戒指心率。", 12, Ui.MUTED, false));
        LinearLayout actions = ui.row();
        Button pause = ui.button(active.running ? "暂停运动" : "继续运动", false, () -> {
            session.vibrateRing();
            long now = System.currentTimeMillis();
            if (store.active() != null && store.active().running) { store.pause(now); tracker.stop(); }
            else { store.resume(now); tracker.restore(); }
            render();
        });
        Button finish = ui.button("结束并保存", true, () -> {
            WorkoutStore.Record saved = store.finish(System.currentTimeMillis()); tracker.stop();
            session.stopWorkout();
            report = saved; render();
            message(saved == null ? "运动不足 5 分钟，本次不保存" : "运动记录已保存到本机");
        });
        ui.flex(actions, pause); ui.gap(actions, 12); ui.flex(actions, finish); content.addView(actions); ui.gap(content, 16);
        content.addView(ui.text("运动期间使用连续即时心率，最多每 5 秒保存一条。关闭此弹窗不会结束运动；旧固件不支持时会明确提示。",
                12, Ui.MUTED, false));
        if (currentBpm < 0) {
            handler.removeCallbacks(heartTimeout); handler.postDelayed(heartTimeout, 15000);
        }
    }
    private TextView findValue(LinearLayout box) { return (TextView) box.getChildAt(2); }
    private LinearLayout stat(String label, String value) {
        LinearLayout box = ui.card(); ui.pad(box, 12, 12); box.addView(ui.text(label, 11, Ui.MUTED, false));
        ui.gap(box, 5); box.addView(ui.text(value, 20, Ui.INK, true)); return box;
    }
    private void showReport(WorkoutStore.Record record) {
        LinearLayout hero = ui.card(); hero.addView(ui.eyebrow("WORKOUT SUMMARY")); ui.gap(hero, 8);
        hero.addView(ui.display(record.type + " · 已完成", 26, Ui.INK)); ui.gap(hero, 8);
        hero.addView(ui.text(WorkoutMath.duration(record.duration), 40, Ui.INK, true)); ui.gap(hero, 5);
        hero.addView(ui.text(Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 13, Ui.CYAN, false)); content.addView(hero);
        ui.gap(content, 14); LinearLayout stats = ui.row();
        List<Sample> heartSamples = heartSamples(record.start, record.end);
        WorkoutMath.Summary heart = WorkoutMath.summarize(heartSamples, record.start, record.end, body.age());
        ui.flex(stats, stat("手机步数", String.valueOf(record.steps))); ui.gap(stats, 12);
        ui.flex(stats, stat("平均心率", heart.average == null ? "—" : Dashboard.number(heart.average) + " bpm"));
        content.addView(stats); ui.gap(content, 14);
        LinearLayout heartCard = ui.card();
        heartCard.addView(ui.eyebrow("WORKOUT HEART RATE")); ui.gap(heartCard, 7);
        heartCard.addView(ui.text("运动心率", 21, Ui.INK, true)); ui.gap(heartCard, 4);
        String start = Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
        String end = Instant.ofEpochMilli(record.end).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
        heartCard.addView(ui.text(start + "–" + end + " · " + heartSamples.size() + " 条样本 · 仅本次运动",
                12, Ui.MUTED, false)); ui.gap(heartCard, 10);
        heartCard.addView(new TrendChartView(ui.ctx, heartSamples, "bpm", record.start, record.end), -1, ui.dp(240));
        content.addView(heartCard); ui.gap(content, 14);
        showZones(heart); ui.gap(content, 12);
        content.addView(ui.button("返回运动记录", true, () -> { report = null; render(); }));
    }
    private void showZones(WorkoutMath.Summary summary) {
        LinearLayout card = ui.card(); card.addView(ui.eyebrow("HEART RATE ZONES")); ui.gap(card, 7);
        int age = body.age(), max = WorkoutMath.maxHeartRate(age);
        card.addView(ui.text(max == 0 ? "心率区间参考" : "估算最大心率 " + max + " bpm", 20, Ui.INK, true));
        ui.gap(card, 5); card.addView(ui.text(max == 0 ? "在体脂页右上角＋填写年龄后，显示个人心率范围。"
                : "按 220－年龄估算，仅作运动强度参考。", 12, Ui.MUTED, false)); ui.gap(card, 12);
        for (int i = 0; i < WorkoutMath.ZONE_NAMES.length; i++) {
            LinearLayout row = ui.row();
            TextView name = ui.text(WorkoutMath.ZONE_NAMES[i], 13, Ui.INK, true); row.addView(name,
                    new LinearLayout.LayoutParams(0, ui.dp(38), 1.1f));
            String percent = WorkoutMath.ZONE_LOW[i] + "–" + (i == 4 ? "100" : WorkoutMath.ZONE_HIGH[i]) + "%";
            row.addView(ui.text(percent, 12, Ui.MUTED, false), new LinearLayout.LayoutParams(0, ui.dp(38), 1));
            String range = max == 0 ? "—" : i == 4 ? "≥ " + Math.round(max * .9) + " bpm"
                    : Math.round(max * WorkoutMath.ZONE_LOW[i] / 100d) + "–"
                    + Math.round(max * WorkoutMath.ZONE_HIGH[i] / 100d) + " bpm";
            if (summary != null) range += " · " + summary.zones[i] + " 样本";
            TextView values = ui.text(range, 12, Ui.CYAN, false); values.setGravity(android.view.Gravity.END);
            row.addView(values, new LinearLayout.LayoutParams(0, ui.dp(38), 1.5f)); card.addView(row);
        }
        if (summary != null && summary.count == 0) {
            ui.gap(card, 8); card.addView(ui.text("该时段暂无戒指心率样本；同步戒指后重新打开此记录即可更新。", 12, Ui.MUTED, false));
        }
        content.addView(card); ui.gap(content, 14);
    }
    private void showHistory() {
        List<WorkoutStore.Record> records = store.records(); if (records.isEmpty()) return;
        content.addView(ui.display("最近运动", 22, Ui.INK)); ui.gap(content, 10);
        for (int i = 0; i < Math.min(5, records.size()); i++) {
            WorkoutStore.Record record = records.get(i); LinearLayout row = ui.card(); ui.pad(row, 14, 12);
            row.addView(ui.text(record.type, 15, Ui.INK, true)); ui.gap(row, 4);
            row.addView(ui.text(WorkoutMath.duration(record.duration) + " · " + record.steps + " 步 · "
                    + Instant.ofEpochMilli(record.start).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")), 12, Ui.MUTED, false));
            ui.click(row, () -> { report = record; render(); }, Ui.SURFACE, 20); content.addView(row); ui.gap(content, 12);
        }
    }
    private WorkoutMath.Summary heart(long start, long end) {
        return WorkoutMath.summarize(heartSamples(start, end), start, end, body.age());
    }
    private List<Sample> heartSamples(long start, long end) {
        return ring == null || ring.isEmpty() ? java.util.Collections.emptyList() : db.heartRate(ring, start, end);
    }
    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
