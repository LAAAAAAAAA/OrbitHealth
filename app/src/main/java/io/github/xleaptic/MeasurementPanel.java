package io.github.xleaptic;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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

/** Fixed-duration sensor sampling; only the final value from this session is presented as the result. */
final class MeasurementPanel {
    private static final long DURATION_MS = 40_000L;
    private static MeasurementPanel visible;
    private final Ui ui;
    private final RingSession session;
    private final ManualMeasurement.Metric metric;
    private final String field;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView value, state, updated, progressLabel;
    private Button toggle;
    private MeasurementProgressView progress;
    private boolean measuring, received, failed, awaitingResult, completionShown, vibrationPending;
    private final List<Double> samples = new ArrayList<>();
    private long startedAt;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!measuring) return;
            long elapsed = Math.max(0, SystemClock.elapsedRealtime() - startedAt);
            int percent = (int) Math.min(99, elapsed * 100 / DURATION_MS);
            int seconds = Math.max(0, (int) Math.ceil((DURATION_MS - elapsed) / 1000.0));
            toggle.setText("测量中 · " + percent + "%");
            progressLabel.setText(received ? "信号有效 · 继续采样，剩余 " + seconds + " 秒"
                    : "正在获取传感器信号 · 剩余 " + seconds + " 秒");
            handler.postDelayed(this, 200);
        }
    };
    private final Runnable timeout = this::finishSampling;
    private final Runnable resultTimeout = () -> {
        if (!awaitingResult) return;
        fail("采样已结束，但未收到戒指的最终结果，请重新测量");
    };

    private MeasurementPanel(Ui ui, ManualMeasurement.Metric metric, String field) {
        this.ui = ui; this.metric = metric; this.field = field; session = RingSession.get(ui.ctx);
    }

    static void attach(Ui ui, LinearLayout parent, int index, DayLog day) {
        ManualMeasurement.Metric metric;
        if (index == 0) metric = ManualMeasurement.Metric.HEART_RATE;
        else if (index == 4) metric = ManualMeasurement.Metric.SPO2;
        else if (index == 6) metric = ManualMeasurement.Metric.TEMPERATURE;
        else return;
        MeasurementPanel panel = new MeasurementPanel(ui, metric, Dashboard.FIELDS[index]); visible = panel;
        LinearLayout card = ui.card(); ui.gap(parent, 12);
        card.addView(ui.eyebrow("40 SECOND " + (index == 0 ? "HEART RATE" : index == 4 ? "BLOOD OXYGEN" : "TEMPERATURE")));
        ui.gap(card, 8); panel.controls(card, day); parent.addView(card);
        parent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                panel.handler.removeCallbacksAndMessages(null); panel.progress.cancel();
                if (visible == panel) visible = null;
                if (!GlassDetailDialog.isRefreshing() && (panel.measuring || panel.awaitingResult))
                    panel.session.stopManualMeasurement();
            }
        });
    }

    private void controls(LinearLayout card, DayLog day) {
        value = ui.text("—", 42, Ui.INK, true); card.addView(value);
        card.addView(ui.text(metric.unit, 12, Ui.MUTED, false)); ui.gap(card, 7);
        state = ui.text("点击开始，进行 40 秒标准采样，完成后显示本次结果。", 13, Ui.MUTED, false);
        card.addView(state);
        updated = ui.text("", 11, Ui.MUTED, false); card.addView(updated); ui.gap(card, 12);
        progressLabel = ui.text("固定区间测量 · 0 / 40 秒", 11, Ui.MUTED, false); card.addView(progressLabel);
        ui.gap(card, 7); progress = new MeasurementProgressView(ui.ctx);
        card.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(16))); ui.gap(card, 14);
        toggle = ui.button("开始测量", true, this::start); card.addView(toggle);
        Sample latest = latest(day); if (latest != null) showHistorical(latest);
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
            Toast.makeText(ui.ctx, "请先连接戒指", Toast.LENGTH_SHORT).show(); return;
        }
        if (session.client.isRealTimeActive() && session.client.currentMeasurement() != metric) {
            Toast.makeText(ui.ctx, "请先完成其他测量", Toast.LENGTH_SHORT).show(); return;
        }
        received = false; failed = false; awaitingResult = false; completionShown = false; vibrationPending = false;
        samples.clear(); measuring = true; startedAt = SystemClock.elapsedRealtime();
        value.setText("—"); updated.setText(""); toggle.setEnabled(false); toggle.setText("测量中 · 0%");
        state.setText("正在启动传感器，请保持戒指贴合手指…");
        progress.reset(); progress.start(DURATION_MS);
        session.startManualMeasurement(metric);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(timeout, DURATION_MS); handler.post(tick);
    }

    private void restoreActiveMeasurement() {
        startedAt = SystemClock.elapsedRealtime(); samples.clear(); received = false; failed = false; awaitingResult = false;
        toggle.setEnabled(false); progress.start(DURATION_MS);
        state.setText("正在测量，请保持戒指贴合手指");
        handler.removeCallbacks(timeout); handler.postDelayed(timeout, DURATION_MS); handler.post(tick);
    }

    private void finishSampling() {
        if (!measuring) return;
        handler.removeCallbacks(tick); progress.complete();
        if (metric == ManualMeasurement.Metric.HEART_RATE && !received) {
            measuring = false;
            fail("40 秒内未获得有效心率，请确认戒指贴合手指后重新测量");
            session.stopManualMeasurement();
            return;
        }
        awaitResult();
    }

    private void awaitResult() {
        measuring = false; awaitingResult = true; failed = false;
        handler.removeCallbacks(tick); handler.removeCallbacks(resultTimeout);
        toggle.setEnabled(false); toggle.setText("正在生成结果…");
        progressLabel.setText("40 / 40 秒 · 采样完成");
        state.setText(metric == ManualMeasurement.Metric.HEART_RATE
                ? "采样完成，正在计算有效样本的中位数…" : "采样完成，正在读取戒指的最终结果…");
        session.stopManualMeasurement();
        handler.postDelayed(resultTimeout, 7000);
    }

    private void fail(String message) {
        measuring = false; awaitingResult = false; failed = true; completionShown = false; vibrationPending = false;
        handler.removeCallbacks(tick); handler.removeCallbacks(resultTimeout);
        progress.reset(); progressLabel.setText("本次测量未完成");
        toggle.setEnabled(true); toggle.setText("重新测量"); state.setText(message); updated.setText("");
    }

    private void showResult() {
        if (samples.isEmpty()) { fail("本次没有可用于计算的有效样本，请重新测量"); return; }
        double reading = ManualMeasurement.median(samples);
        session.saveManualResult(metric, reading);
        measuring = false; awaitingResult = false; failed = false; completionShown = true; vibrationPending = true;
        handler.removeCallbacks(tick); handler.removeCallbacks(timeout); handler.removeCallbacks(resultTimeout);
        progress.complete(); progressLabel.setText("本次测量完成 · 100%");
        value.setText(Dashboard.number(reading)); state.setText("● 测量完成 · 本次 40 秒采样结果");
        updated.setText("完成于 " + Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                + (metric == ManualMeasurement.Metric.HEART_RATE ? " · 中位数 · 已保存" : " · 中位数 · 已保存到今日记录"));
        toggle.setEnabled(true); toggle.setText("重新测量");
    }

    private void showHistorical(Sample sample) {
        value.setText(Dashboard.number(sample.value));
        updated.setText("最近记录 " + Instant.ofEpochMilli(sample.startMillis).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + " · 非本次测量");
    }

    static void onMeasurement(ManualMeasurement.Metric metric, double reading) {
        MeasurementPanel panel = visible;
        if (panel == null || panel.metric != metric || panel.value == null
                || !panel.measuring && !panel.awaitingResult) return;
        panel.received = true; panel.samples.add(reading);
        if (panel.awaitingResult) panel.showResult();
        else panel.state.setText("已获得有效信号，正在完成本次采样…");
    }

    static boolean isVisible(ManualMeasurement.Metric metric) {
        return visible != null && visible.metric == metric && visible.value != null;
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
            if (metric == ManualMeasurement.Metric.HEART_RATE && panel.awaitingResult && panel.received)
                panel.showResult();
            panel.measuring = false; panel.awaitingResult = false;
            panel.handler.removeCallbacks(panel.tick); panel.handler.removeCallbacks(panel.resultTimeout);
            panel.toggle.setEnabled(true);
            if (panel.completionShown) {
                panel.toggle.setText("重新测量"); panel.state.setText("● 测量完成 · 本次 40 秒采样结果");
            } else if (!panel.failed) {
                panel.toggle.setText("开始测量"); panel.state.setText("测量已停止"); panel.progress.reset();
            }
            if (panel.vibrationPending) {
                panel.vibrationPending = false; panel.session.vibrateRing();
            }
            return;
        }
        if (panel.awaitingResult || panel.failed) return;
        panel.state.setText(detail);
    }
}
