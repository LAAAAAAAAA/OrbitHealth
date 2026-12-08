package io.github.xleaptic;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.xleaptic.protocol.ManualMeasurement;
import io.github.xleaptic.protocol.Sample;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Orbit Health 2.0 40-second manual sensor measurement panel with circular breathing PulseRingView.
 */
final class MeasurementPanel {
    private static final long DURATION_MS = 40_000L;
    private static MeasurementPanel visible;

    private final Ui ui;
    private final RingSession session;
    private final ManualMeasurement.Metric metric;
    private final String field;
    private final int accent;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private PulseRingView ring;
    private TextView state, updated;
    private Button toggle;
    private boolean measuring, received, failed, awaitingResult, completionShown, vibrationPending;
    private final List<Double> samples = new ArrayList<>();
    private long startedAt;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!measuring) return;
            long elapsed = Math.max(0, SystemClock.elapsedRealtime() - startedAt);
            float ratio = Math.min(0.99f, elapsed / (float) DURATION_MS);
            int seconds = Math.max(0, (int) Math.ceil((DURATION_MS - elapsed) / 1000.0));
            ring.setProgress(ratio);
            ring.setLabels(seconds + "s", received ? "信号有效" : "采样中");
            toggle.setText("采样中 · 剩余 " + seconds + " 秒");
            handler.postDelayed(this, 100);
        }
    };
    private final Runnable timeout = this::finishSampling;
    private final Runnable resultTimeout = () -> {
        if (!awaitingResult) return;
        fail("采样已结束，但未收到戒指的最终结果，请重新测量");
    };

    private MeasurementPanel(Ui ui, ManualMeasurement.Metric metric, String field, int accent) {
        this.ui = ui;
        this.metric = metric;
        this.field = field;
        this.accent = accent;
        this.session = RingSession.get(ui.ctx);
    }

    static void attach(Ui ui, LinearLayout parent, int index, DayLog day) {
        ManualMeasurement.Metric metric;
        if (index == 0) metric = ManualMeasurement.Metric.HEART_RATE;
        else if (index == 4) metric = ManualMeasurement.Metric.SPO2;
        else if (index == 6) metric = ManualMeasurement.Metric.TEMPERATURE;
        else return;

        int accent = Dashboard.metricColor(ui.t, index);
        MeasurementPanel panel = new MeasurementPanel(ui, metric, Dashboard.FIELDS[index], accent);
        visible = panel;

        ui.gap(parent, 12);
        LinearLayout card = ui.card();
        panel.build(card, day);
        parent.addView(card);

        parent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                panel.handler.removeCallbacksAndMessages(null);
                if (panel.ring != null) panel.ring.setPulsing(false);
                if (visible == panel) visible = null;
                if (!GlassDetailDialog.isRefreshing() && (panel.measuring || panel.awaitingResult)) {
                    panel.session.stopManualMeasurement();
                }
            }
        });
    }

    private void build(LinearLayout card, DayLog day) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);

        ring = new PulseRingView(ui.ctx, ui.t, accent);
        ring.setLabels("40s", metric.unit);
        row.addView(ring, ui.dp(92), ui.dp(92));
        ui.gap(row, 14);

        LinearLayout info = ui.col();
        info.addView(ui.eyebrow("40 秒标准即时测量", accent));
        ui.gap(info, 4);
        state = ui.text("保持手指静止与戒指贴合，40 秒采样后计算中位数。", 13, ui.t.ink, true);
        info.addView(state);
        ui.gap(info, 3);
        updated = ui.text("完成后自动保存并短震提醒", 11, ui.t.inkMuted, false);
        info.addView(updated);
        ui.flex(row, info);

        card.addView(row);
        ui.gap(card, 14);

        toggle = ui.accentButton("开始 40 秒测量", accent, 0xffffffff, this::start);
        card.addView(toggle);

        Sample latest = latest(day);
        if (latest != null) showHistorical(latest);

        measuring = session.client.isRealTimeActive() && session.client.currentMeasurement() == metric;
        if (measuring) restoreActiveMeasurement();
    }

    private Sample latest(DayLog day) {
        List<Sample> values = day.get(field);
        return values.isEmpty() ? null : values.get(values.size() - 1);
    }

    private void start() {
        if (measuring || awaitingResult) return;
        if (session.client.readyConnection() < 0) {
            Toast.makeText(ui.ctx, "请先在设备页连接戒指", Toast.LENGTH_SHORT).show();
            return;
        }
        if (session.client.isRealTimeActive() && session.client.currentMeasurement() != metric) {
            Toast.makeText(ui.ctx, "请先完成其他测量", Toast.LENGTH_SHORT).show();
            return;
        }
        received = false; failed = false; awaitingResult = false;
        completionShown = false; vibrationPending = false;
        samples.clear();
        measuring = true;
        startedAt = SystemClock.elapsedRealtime();

        ui.hapticConfirm(toggle);
        ui.enable(toggle, false);
        toggle.setText("启动传感器中…");
        state.setText("正在启动光学传感器，请保持手指放松静止…");
        updated.setText("固定 40 秒标准采样区间");
        ring.setAccent(accent);
        ring.setProgress(0f);
        ring.setLabels("40s", "采样中");
        ring.setPulsing(true);

        session.startManualMeasurement(metric);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(timeout, DURATION_MS);
        handler.post(tick);
    }

    private void restoreActiveMeasurement() {
        startedAt = SystemClock.elapsedRealtime();
        samples.clear(); received = false; failed = false; awaitingResult = false;
        ui.enable(toggle, false);
        ring.setPulsing(true);
        state.setText("正在测量，请保持戒指贴合手指");
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, DURATION_MS);
        handler.post(tick);
    }

    private void finishSampling() {
        if (!measuring) return;
        handler.removeCallbacks(tick);
        ring.setProgress(1f);
        if (metric == ManualMeasurement.Metric.HEART_RATE && !received) {
            measuring = false;
            fail("40 秒内未获得有效心率，请确认戒指贴合后重试");
            session.stopManualMeasurement();
            return;
        }
        awaitResult();
    }

    private void awaitResult() {
        measuring = false; awaitingResult = true; failed = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(resultTimeout);
        ui.enable(toggle, false);
        toggle.setText("正在生成结果…");
        ring.setLabels("…", "计算中");
        state.setText(metric == ManualMeasurement.Metric.HEART_RATE
                ? "采样完成，正在计算有效样本中位数…" : "采样完成，正在读取戒指最终结果…");
        session.stopManualMeasurement();
        handler.postDelayed(resultTimeout, 7000);
    }

    private void fail(String message) {
        measuring = false; awaitingResult = false; failed = true;
        completionShown = false; vibrationPending = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(resultTimeout);
        ring.setPulsing(false);
        ring.setProgress(0f);
        ring.setLabels("—", "未完成");
        ui.enable(toggle, true);
        toggle.setText("重新测量");
        state.setText(message);
        updated.setText("请检查佩戴贴合度后再次尝试");
    }

    private void showResult() {
        if (samples.isEmpty()) { fail("本次没有可用于计算的有效样本，请重新测量"); return; }
        double reading = ManualMeasurement.median(samples);
        session.saveManualResult(metric, reading);
        measuring = false; awaitingResult = false; failed = false;
        completionShown = true; vibrationPending = true;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(timeout);
        handler.removeCallbacks(resultTimeout);

        ring.setPulsing(false);
        ring.setAccent(ui.t.green);
        ring.setProgress(1f);
        ring.setLabels(Dashboard.number(reading), metric.unit);
        ui.hapticConfirm(ring);
        state.setText("● 测量完成 · 本次 40 秒采样中位数");
        updated.setText("完成于 " + Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " · 已保存到今日记录");
        ui.enable(toggle, true);
        toggle.setText("再测一次");
    }

    private void showHistorical(Sample sample) {
        ring.setLabels(Dashboard.number(sample.value), metric.unit);
        ring.setProgress(1f);
        updated.setText("最近记录 " + Instant.ofEpochMilli(sample.startMillis).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + " · 非本次测量");
    }

    static void onMeasurement(ManualMeasurement.Metric metric, double reading) {
        MeasurementPanel panel = visible;
        if (panel == null || panel.metric != metric || panel.ring == null
                || !panel.measuring && !panel.awaitingResult) return;
        panel.received = true;
        panel.samples.add(reading);
        if (panel.awaitingResult) panel.showResult();
        else panel.state.setText("● 已捕获有效信号，继续完成本次采样…");
    }

    static boolean isVisible(ManualMeasurement.Metric metric) {
        return visible != null && visible.metric == metric && visible.ring != null;
    }

    static boolean hasCompletedResult(ManualMeasurement.Metric metric) {
        return isVisible(metric) && visible.completionShown;
    }

    static void onState(ManualMeasurement.Metric metric, String detail) {
        MeasurementPanel panel = visible;
        if (panel == null || panel.metric != metric || panel.state == null) return;
        boolean failure = detail.contains("失败") || detail.contains("拒绝") || detail.contains("中断")
                || detail.contains("未收到") || detail.contains("无效") || detail.contains("有效测量结果");
        if (failure) {
            panel.fail(detail);
            if (panel.session.client.isRealTimeActive()) panel.session.stopManualMeasurement();
            return;
        }
        if (detail.contains("测量已停止")) {
            if (metric == ManualMeasurement.Metric.HEART_RATE && panel.awaitingResult && panel.received) {
                panel.showResult();
            }
            panel.measuring = false; panel.awaitingResult = false;
            panel.handler.removeCallbacks(panel.tick);
            panel.handler.removeCallbacks(panel.resultTimeout);
            panel.ring.setPulsing(false);
            panel.ui.enable(panel.toggle, true);
            if (panel.completionShown) {
                panel.toggle.setText("再测一次");
                panel.state.setText("● 测量完成 · 本次 40 秒采样中位数");
            } else if (!panel.failed) {
                panel.toggle.setText("开始 40 秒测量");
                panel.state.setText("测量已停止");
                panel.ring.setProgress(0f);
                panel.ring.setLabels("40s", metric.unit);
            }
            if (panel.vibrationPending) {
                panel.vibrationPending = false;
                panel.session.vibrateRing();
            }
            return;
        }
        if (panel.awaitingResult || panel.failed) return;
        panel.state.setText(detail);
    }
}
