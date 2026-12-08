package io.github.xleaptic;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import org.json.JSONObject;

/**
 * Orbit Health 2.0 AI Health Assistant (promoted to first-class Tab 3):
 * - Period segmented control (Day / 7D / 30D)
 * - Transparent privacy shield bar with Glass Sheet Chinese data preview
 * - One-tap Quick Prompt Chips
 * - Folded report paper celebration + Magazine-style Editorial Reader
 * - Saved History Report Archive & Preset Model Manager (zero AlertDialogs)
 */
final class AssistantPanel {
    static final String REPORT_TAG = "assistant_report";

    interface Listener {
        void share(JSONObject snapshot);
        void shareReport(String title, String report);
        void message(String text);
        boolean closing();
        void open(String subpage);
        void close();
        void refresh();
        void reportReady();
    }

    static final String DEFAULT_ENDPOINT = "https://api.moonshot.cn/v1/chat/completions";
    static final String DEFAULT_MODEL = "kimi-k3.1-pro";

    private static final String[] QUICK_PROMPTS = {
            "✨ 综合健康点评与改进重点",
            "☾ 分析我的睡眠结构与恢复质量",
            "♥ 解读心率与 HRV 波动趋势",
            "🏃 结合体脂与心率给出运动建议",
            "⚠️ 排查近期数据中的潜在异常"
    };

    private final Activity activity;
    private final Ui ui;
    private final ExecutorService network;
    private final Listener listener;
    private final AssistantStore store;
    private final RingStore ringStore;
    private final BodyStore bodyStore;
    private final Supplier<String> ringAddress;
    private boolean sending;
    private int rangeDays;
    private String sendingId = "", editingId, error = "", celebratedReport = "";
    private LocalDate currentDate = LocalDate.now();

    AssistantPanel(Activity activity, Ui ui, RingStore ringStore, BodyStore bodyStore,
                   Supplier<String> ringAddress, ExecutorService network, Listener listener) {
        this.activity = activity; this.ui = ui; this.ringStore = ringStore; this.bodyStore = bodyStore;
        this.ringAddress = ringAddress; this.network = network; this.listener = listener;
        store = new AssistantStore(activity); rangeDays = store.rangeDays();
    }

    void show(LinearLayout p, LocalDate date, DayLog day, BodyMetrics body, double height) {
        currentDate = date;
        rangeDays = store.rangeDays();
        final int periodDays = rangeDays;
        final JSONObject snapshot;
        try { snapshot = buildSnapshot(date, day, body, height, periodDays); }
        catch (Exception e) {
            p.addView(ui.text("无法生成数据快照 · " + e.getMessage(), 14, ui.t.inkMuted, false));
            return;
        }

        // 1) Aurora Hero + Period Segmented Control
        LinearLayout hero = ui.accentCard();
        LinearLayout head = ui.row();
        head.addView(new FitnessIconView(activity, FitnessIconView.Kind.ASSISTANT, ui.t.indigo), ui.dp(42), ui.dp(42));
        ui.gap(head, 12);
        LinearLayout titleCol = ui.col();
        titleCol.addView(ui.eyebrow("FUSION INTELLIGENCE", ui.t.indigo));
        ui.gap(titleCol, 2);
        titleCol.addView(ui.display("融合健康分析", 22, ui.t.ink));
        ui.flex(head, titleCol);
        hero.addView(head);
        ui.gap(hero, 10);

        hero.addView(ui.text(periodLabel(date, periodDays) + " · 戒指体征 + 身体成分", 12, ui.t.inkMuted, true));
        ui.gap(hero, 10);

        int selIdx = periodDays == 1 ? 0 : periodDays == 7 ? 1 : 2;
        int[] choices = {1, 7, 30};
        hero.addView(ui.segmentedControl(new String[]{"今天", "近 7 天", "近 30 天"}, selIdx, idx -> {
            if (sending) return;
            rangeDays = choices[idx];
            store.saveRangeDays(rangeDays);
            error = "";
            listener.refresh();
        }));
        p.addView(hero);
        ui.gap(p, 10);

        // 2) Privacy Transparency Bar
        LinearLayout privacy = ui.card();
        ui.pad(privacy, 14, 11);
        LinearLayout privRow = ui.row();
        privRow.addView(FitnessIconView.glyph(activity, FitnessIconView.Kind.LOCK, ui.t.green, true), ui.dp(16), ui.dp(16));
        ui.gap(privRow, 7);
        ui.flex(privRow, ui.text("已脱敏 · 不含设备名 / MAC / Key", 12, ui.t.inkMuted, true));
        TextView previewBtn = ui.pill("查看数据", ui.t.blue);
        previewBtn.setOnClickListener(v -> { ui.hapticTick(v); preview(snapshot); });
        privRow.addView(previewBtn);
        ui.gap(privRow, 6);
        TextView shareBtn = ui.pill("JSON", ui.t.inkMuted);
        shareBtn.setOnClickListener(v -> { ui.hapticTick(v); listener.share(snapshot); });
        privRow.addView(shareBtn);
        privacy.addView(privRow);
        p.addView(privacy);
        ui.gap(p, 12);

        // 3) Quick Prompt Chips + Question Card
        LinearLayout qCard = ui.card();
        qCard.addView(ui.display("我想重点了解", 16, ui.t.ink));
        ui.gap(qCard, 8);

        final EditText question = ui.input("输入你想问的健康问题，或直接点上方快捷主题…", false);
        question.setSingleLine(false);
        question.setMinLines(3);
        question.setMaxLines(6);
        question.setGravity(Gravity.TOP | Gravity.START);
        question.setVerticalScrollBarEnabled(true);
        question.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        question.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});
        question.setEnabled(!sending);
        question.setText(store.question(date));
        question.setSelection(question.getText().length());
        question.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { store.saveQuestion(date, s.toString()); }
        });

        HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = ui.row();
        for (int i = 0; i < QUICK_PROMPTS.length; i++) {
            final String prompt = QUICK_PROMPTS[i];
            TextView chip = ui.text(prompt, 12, ui.t.indigo, true);
            ui.pad(chip, 11, 6);
            chip.setBackground(ui.shape(ui.t.tint(ui.t.indigo), 999));
            chip.setOnClickListener(v -> {
                if (sending) return;
                ui.hapticTick(v);
                String clean = prompt.replaceFirst("^[^\\u4e00-\\u9fa5A-Za-z]+\\s*", "");
                question.setText(clean);
                question.setSelection(question.getText().length());
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            if (i + 1 < QUICK_PROMPTS.length) clp.rightMargin = ui.dp(7);
            chipRow.addView(chip, clp);
        }
        chipScroll.addView(chipRow);
        qCard.addView(chipScroll);
        ui.gap(qCard, 10);
        qCard.addView(question, new LinearLayout.LayoutParams(-1, ui.dp(106)));
        p.addView(qCard);
        ui.gap(p, 12);

        // 4) Model selector & Generate CTA
        AssistantProfile selected = store.selected();
        List<AssistantProfile> profiles = store.list();

        LinearLayout modelCard = ui.card();
        LinearLayout mRow = ui.row();
        LinearLayout mInfo = ui.col();
        mInfo.addView(ui.text(selected == null ? "尚未配置 AI 模型" : selected.name + " · " + selected.model,
                15, ui.t.ink, true));
        ui.gap(mInfo, 2);
        String keyDesc = selected == null ? "点击前往模型设置添加 OpenAI 兼容接口"
                : (SecretVault.exists(activity, selected.id) ? "API Key 已加密 · " : "缺少 API Key · ")
                + host(selected.endpoint);
        mInfo.addView(ui.text(keyDesc, 12,
                selected != null && !SecretVault.exists(activity, selected.id) ? ui.t.orange : ui.t.inkMuted, false));
        ui.flex(mRow, mInfo);
        mRow.addView(ui.pill(profiles.size() > 1 ? "切换 ▾" : "设置 ›", ui.t.blue));
        modelCard.addView(mRow);
        ui.floatingClick(modelCard, () -> {
            if (sending) return;
            if (profiles.size() > 1) chooseModel(profiles);
            else openSettings();
        });
        p.addView(modelCard);
        ui.gap(p, 10);

        if (sending) {
            LinearLayout loading = ui.card();
            LinearLayout row = ui.row();
            ProgressBar progress = new ProgressBar(activity);
            row.addView(progress, new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));
            ui.gap(row, 12);
            LinearLayout st = ui.col();
            st.addView(ui.text("正在生成融合健康报告…", 15, ui.t.ink, true));
            ui.gap(st, 2);
            st.addView(ui.text("脱敏快照已发送，正在等待模型回复", 12, ui.t.inkMuted, false));
            row.addView(st);
            loading.addView(row);
            p.addView(loading);
            ui.gap(p, 10);
        }

        boolean canSend = selected == null || (!sending && SecretVault.exists(activity, selected.id));
        String ctaLabel = sending ? "生成中…"
                : selected == null ? "添加模型以开启 AI 分析"
                : store.report(selected.id, date, periodDays).isEmpty() ? "✦ 生成健康报告" : "✦ 重新生成健康报告";
        Button generate = ui.accentButton(ctaLabel, ui.t.indigo, 0xffffffff,
                selected == null ? this::openSettings : () -> confirmAndSend(snapshot, date, selected, periodDays));
        ui.enable(generate, canSend);
        p.addView(generate);

        if (!error.isEmpty()) {
            ui.gap(p, 12);
            LinearLayout failure = ui.card();
            failure.addView(ui.text("生成未完成", 15, ui.t.red, true));
            ui.gap(failure, 4);
            failure.addView(ui.text(error, 13, ui.t.inkMuted, false));
            if (selected != null && SecretVault.exists(activity, selected.id)) {
                ui.gap(failure, 10);
                failure.addView(ui.button("重试生成", false, () -> confirmAndSend(snapshot, date, selected, periodDays)));
            }
            p.addView(failure);
        }

        // 5) Current Report Celebration Card
        if (selected != null) showReport(p, selected, date, periodDays);

        // 6) History Report Archive
        showHistoryArchive(p);

        ui.gap(p, 12);
        p.addView(ui.text("AI 健康建议仅作日常趋势参考，不能替代医生诊断。如感不适请及时就医。",
                11, ui.t.inkSubtle, false));
    }

    private void showReport(LinearLayout p, AssistantProfile profile, LocalDate date, int days) {
        String report = store.report(profile.id, date, days);
        if (report.isEmpty()) return;
        ui.section(p, "本次健康报告");
        LinearLayout result = ui.accentCard();
        result.setTag(REPORT_TAG);

        String model = store.reportModel(profile.id, date, days);
        long time = store.reportTime(profile.id, date, days);
        String question = store.reportQuestion(profile.id, date, days);

        LinearLayout top = ui.row();
        top.addView(ui.eyebrow("REPORT READY", ui.t.green));
        ui.flex(top, new View(activity));
        if (time > 0) {
            top.addView(ui.text(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("M/d HH:mm")), 11, ui.t.inkMuted, false));
        }
        result.addView(top);
        ui.gap(result, 4);
        result.addView(ui.display(periodLabel(date, days) + " 报告", 21, ui.t.ink));
        ui.gap(result, 4);
        result.addView(ui.text("点击折角报告纸，展开杂志级完整解读", 12, ui.t.inkMuted, false));

        ReportPaperView paper = new ReportPaperView(activity);
        result.addView(paper, new LinearLayout.LayoutParams(-1, ui.dp(196)));

        String snippet = firstLineSnippet(report);
        if (!snippet.isEmpty()) {
            result.addView(ui.text(snippet, 12, ui.t.inkMuted, false));
            ui.gap(result, 8);
        }
        result.addView(ui.pill((model.isEmpty() ? profile.name : model) + " · 展开全文 ›", ui.t.indigo));
        ui.floatingClick(result, () -> openReport(paper, model.isEmpty() ? profile.name : model, date, days, time, question, report));
        p.addView(result);

        String celebration = profile.id + "." + date + "." + days + "." + time;
        if (!celebration.equals(celebratedReport)) {
            celebratedReport = celebration;
            paper.post(paper::celebrate);
        }
    }

    private void showHistoryArchive(LinearLayout p) {
        List<AssistantStore.SavedReport> archived = store.recentReports(8);
        if (archived.isEmpty()) return;
        ui.section(p, "往期报告归档");
        for (AssistantStore.SavedReport item : archived) {
            LinearLayout card = ui.card();
            LinearLayout row = ui.row();
            LinearLayout info = ui.col();
            String periodTag = item.days == 1 ? "单日" : "近" + item.days + "天";
            info.addView(ui.text(item.date + " · " + periodTag + "健康报告", 14, ui.t.ink, true));
            ui.gap(info, 3);
            String sub = (item.model.isEmpty() ? "AI 助手" : item.model)
                    + (item.time > 0 ? " · " + Instant.ofEpochMilli(item.time).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("M月d日 HH:mm")) : "");
            info.addView(ui.text(sub, 11, ui.t.inkMuted, false));
            ui.flex(row, info);
            row.addView(ui.text("›", 18, ui.t.inkSubtle, false));
            card.addView(row);
            ui.floatingClick(card, () -> openReport(card, item.model, item.date, item.days, item.time, item.question, item.report));
            p.addView(card);
            ui.gap(p, 8);
        }
    }

    private void openReport(View anchor, String model, LocalDate date, int days, long time,
                            String question, String report) {
        GlassDetailDialog.show(ui, anchor, days == 1 ? "健康报告" : days + " 天健康报告",
                periodLabel(date, days), content -> {
            LinearLayout paper = ui.col();
            paper.setBackground(ui.outline(ui.t.paperBg, ui.t.paperDivider, 18));
            ui.pad(paper, 20, 20);

            paper.addView(ui.eyebrow("ORBIT HEALTH  ·  AI ANALYSIS", ui.t.red));
            ui.gap(paper, 6);
            paper.addView(ui.display(periodLabel(date, days) + (days == 1 ? " 健康报告" : ""), 22, ui.t.paperInk));
            ui.gap(paper, 4);
            String meta = (model == null || model.isEmpty() ? "AI 模型" : model)
                    + (time > 0 ? " · " + Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) : "");
            paper.addView(ui.text(meta, 11, ui.t.paperMuted, false));

            if (question != null && !question.isEmpty()) {
                ui.gap(paper, 14);
                LinearLayout qBox = ui.col();
                qBox.setBackground(ui.shape(ui.t.paperSurface, 12));
                ui.pad(qBox, 12, 10);
                qBox.addView(ui.text("我的提问", 11, ui.t.red, true));
                ui.gap(qBox, 3);
                qBox.addView(ui.text(question, 14, ui.t.paperInk, true));
                paper.addView(qBox);
            }

            ui.gap(paper, 16);
            View div = new View(activity);
            div.setBackgroundColor(ui.t.paperDivider);
            paper.addView(div, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1))));
            ui.gap(paper, 14);

            // Split Markdown ## / ### headings into modular editorial cards
            renderEditorialSections(paper, report);
            ui.gap(paper, 16);

            LinearLayout bar = ui.row();
            ui.flex(bar, ui.button("复制全文", false, () -> {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("星环健康报告", report));
                listener.message("报告已复制到剪贴板");
            }));
            ui.gap(bar, 10);
            ui.flex(bar, ui.accentButton("分享报告", ui.t.indigo, 0xffffffff,
                    () -> listener.shareReport("星环健康 · AI 报告 · " + date, report)));
            paper.addView(bar);

            ui.gap(paper, 10);
            paper.addView(ui.text("AI 健康建议仅作日常参考，不能替代医疗诊断。", 11, ui.t.paperMuted, false));
            content.addView(paper);
        });
    }

    private void renderEditorialSections(LinearLayout paper, String markdown) {
        String[] lines = markdown == null ? new String[0] : markdown.replace("\r", "").split("\n", -1);
        java.util.List<String[]> sections = new java.util.ArrayList<>();
        String curTitle = "";
        StringBuilder curBody = new StringBuilder();
        for (String line : lines) {
            if (line.startsWith("## ") || line.startsWith("### ")) {
                if (!curTitle.isEmpty() || curBody.length() > 0) {
                    sections.add(new String[]{curTitle, curBody.toString().trim()});
                    curBody.setLength(0);
                }
                curTitle = line.replaceFirst("^#{2,3} +", "").trim();
            } else {
                if (curBody.length() > 0) curBody.append('\n');
                curBody.append(line);
            }
        }
        if (!curTitle.isEmpty() || curBody.length() > 0) {
            sections.add(new String[]{curTitle, curBody.toString().trim()});
        }
        if (sections.size() <= 1 && (sections.isEmpty() || sections.get(0)[0].isEmpty())) {
            paper.addView(ui.report(markdown, ui.t.paperInk));
            return;
        }
        int[] accents = {ui.t.indigo, ui.t.teal, ui.t.red, ui.t.green, ui.t.orange, ui.t.purple};
        for (int i = 0; i < sections.size(); i++) {
            String title = sections.get(i)[0];
            String body = sections.get(i)[1];
            if (title.isEmpty() && body.isEmpty()) continue;
            int accent = accents[i % accents.length];

            LinearLayout secCard = ui.col();
            secCard.setBackground(ui.outline(ui.t.paperSurface, ui.t.paperDivider, 14));
            ui.pad(secCard, 14, 13);

            if (!title.isEmpty()) {
                LinearLayout hRow = ui.row();
                View bar = new View(activity);
                bar.setBackground(ui.shape(accent, 999));
                hRow.addView(bar, ui.dp(3), ui.dp(15));
                ui.gap(hRow, 8);
                hRow.addView(ui.display(title, 16, ui.t.paperInk));
                secCard.addView(hRow);
                if (!body.isEmpty()) ui.gap(secCard, 8);
            }
            if (!body.isEmpty()) {
                secCard.addView(ui.report(body, ui.t.paperInk));
            }
            paper.addView(secCard);
            if (i + 1 < sections.size()) ui.gap(paper, 10);
        }
    }

    private JSONObject buildSnapshot(LocalDate date, DayLog current, BodyMetrics body, double height, int days)
            throws Exception {
        if (days == 1) return FusionReport.snapshot(date, current, body, height);
        LocalDate start = date.minusDays(days - 1L);
        List<DayLog> raw = ringStore.readRange(ringAddress.get(), start, date);
        WorkoutStore workouts = new WorkoutStore(activity);
        List<WorkoutStore.Record> records = workouts.records();
        WorkoutStore.Active active = workouts.active();
        long now = System.currentTimeMillis();
        List<DayLog> logs = new java.util.ArrayList<>(raw.size());
        for (DayLog item : raw) {
            logs.add(item.excludingWorkoutHeartRate(records, active, now));
        }
        ZoneId zone = ZoneId.systemDefault();
        long from = start.atStartOfDay(zone).toInstant().toEpochMilli();
        long to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return FusionReport.rangeSnapshot(start, date, logs, bodyStore.between(from, to), height);
    }

    private static String periodLabel(LocalDate end, int days) {
        return days == 1 ? end.toString() : end.minusDays(days - 1L) + " 至 " + end + " · 近" + days + "天";
    }

    private static String firstLineSnippet(String report) {
        if (report == null) return "";
        for (String line : report.replace("\r", "").split("\n")) {
            String t = line.replaceFirst("^#+\\s*", "").replace("**", "").trim();
            if (t.length() >= 8) return t.length() > 72 ? t.substring(0, 72) + "…" : t;
        }
        return "";
    }

    private void chooseModel(List<AssistantProfile> profiles) {
        if (profiles.isEmpty()) { openSettings(); return; }
        AssistantProfile current = store.selected();
        String[] labels = new String[profiles.size()];
        int sel = -1;
        for (int i = 0; i < profiles.size(); i++) {
            labels[i] = profiles.get(i).name + " · " + profiles.get(i).model;
            if (current != null && profiles.get(i).id.equals(current.id)) sel = i;
        }
        GlassDetailDialog.showActionSheet(ui, "选择分析模型", "仅在点击生成并确认后发送脱敏数据",
                labels, sel, which -> {
                    store.select(profiles.get(which).id);
                    error = "";
                    listener.refresh();
                });
    }

    private void confirmAndSend(JSONObject snapshot, LocalDate date, AssistantProfile profile, int days) {
        if (sending) return;
        if (!SecretVault.exists(activity, profile.id)) {
            listener.message("请先在模型设置中保存 API Key");
            return;
        }
        String question = store.question(date).trim();
        String qPreview = question.length() > 120 ? question.substring(0, 120) + "…" : question;
        String msg = "模型：" + profile.name + "（" + profile.model + "）\n"
                + "目标：" + host(profile.endpoint) + "\n"
                + "范围：" + periodLabel(date, days)
                + (qPreview.isEmpty() ? "" : "\n问题：" + qPreview)
                + "\n\n本次仅发送上述范围的脱敏健康指标与你的问题，不包含设备名、MAC 地址或密钥。";
        GlassDetailDialog.showConfirmSheet(ui, "确认发送脱敏数据", msg, "确认并生成", false, () -> {
            try {
                String key = SecretVault.read(activity, profile.id);
                if (key == null || key.isEmpty()) { listener.message("无法读取 API Key"); return; }
                send(snapshot, date, profile, key, question, days);
            } catch (Exception e) { listener.message("密钥读取失败 · " + e.getMessage()); }
        });
    }

    private void send(JSONObject snapshot, LocalDate date, AssistantProfile profile, String key, String question, int days) {
        sending = true; sendingId = profile.id; error = ""; listener.refresh();
        listener.message("已开始生成健康报告，请稍候");
        network.execute(() -> {
            try {
                String result = AssistantClient.analyze(profile.endpoint, profile.model, key, snapshot, question);
                store.saveReport(profile.id, date, days, profile.name + " · " + profile.model, result, question);
                activity.runOnUiThread(() -> {
                    if (listener.closing()) return;
                    sending = false;
                    AssistantProfile selected = store.selected();
                    listener.refresh();
                    if (selected != null && selected.id.equals(profile.id) && currentDate.equals(date)) {
                        listener.message("健康报告已生成");
                        listener.reportReady();
                    }
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (listener.closing()) return;
                    sending = false; error = AssistantClient.friendlyError(e);
                    listener.refresh(); listener.message("生成失败 · " + error);
                });
            }
        });
    }

    void showSettings(LinearLayout p) {
        LinearLayout intro = ui.card();
        intro.addView(ui.display("模型与 API 接口", 18, ui.t.ink));
        ui.gap(intro, 5);
        intro.addView(ui.text("支持任意 OpenAI Chat Completions / Responses 兼容接口。API Key 经 Android Keystore 硬件加密仅存本机。",
                13, ui.t.inkMuted, false));
        p.addView(intro);
        ui.gap(p, 12);
        p.addView(ui.accentButton("＋ 添加模型", ui.t.indigo, 0xffffffff, this::addProfile));

        List<AssistantProfile> profiles = store.list();
        if (profiles.isEmpty()) {
            ui.gap(p, 12);
            p.addView(ui.text("尚未添加模型。添加后回到 AI 助手即可一键生成报告。", 13, ui.t.inkMuted, false));
            return;
        }
        ui.section(p, "已保存的模型");
        AssistantProfile active = store.selected();
        for (AssistantProfile profile : profiles) {
            boolean isCurrent = active != null && active.id.equals(profile.id);
            LinearLayout card = ui.card();
            LinearLayout top = ui.row();
            top.addView(ui.text(profile.name, 16, ui.t.ink, true));
            ui.flex(top, new View(activity));
            if (isCurrent) {
                top.addView(ui.pill("当前使用 ✓", ui.t.green));
            } else {
                TextView useBtn = ui.pill("设为默认", ui.t.blue);
                useBtn.setOnClickListener(v -> {
                    ui.hapticTick(v);
                    store.select(profile.id);
                    listener.message("已切换默认模型为 " + profile.name);
                    listener.refresh();
                });
                top.addView(useBtn);
            }
            ui.gap(top, 8);
            top.addView(ui.text("›", 18, ui.t.inkSubtle, false));
            card.addView(top);
            ui.gap(card, 5);
            card.addView(ui.text(profile.model + " · " + host(profile.endpoint), 12, ui.t.inkMuted, false));
            ui.gap(card, 3);
            boolean hasKey = SecretVault.exists(activity, profile.id);
            card.addView(ui.text(hasKey ? "🔒 API Key 已加密保存" : "⚠ 缺少 API Key",
                    11, hasKey ? ui.t.green : ui.t.orange, true));
            ui.floatingClick(card, () -> editProfile(profile.id));
            p.addView(card);
            ui.gap(p, 8);
        }
    }

    void addProfile() { editingId = null; listener.open("assistant:edit"); }
    void editProfile(String id) { editingId = id; listener.open("assistant:edit"); }
    void openSettings() { listener.open("assistant:settings"); }
    String editorTitle() { return editingId == null ? "添加模型" : "编辑模型"; }

    void showEditor(LinearLayout p) {
        AssistantProfile existing = editingId == null ? null : store.find(editingId);
        LinearLayout form = ui.heroCard();

        final EditText name = ui.input("显示名称，例如 Kimi", false);
        final EditText endpoint = ui.input("HTTPS Chat Completions / Responses 地址", false);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        endpoint.setTextSize(13);
        final EditText model = ui.input("模型 ID，例如 kimi-k3.1-pro", false);
        boolean hasKey = existing != null && SecretVault.exists(activity, existing.id);
        final EditText key = ui.input(hasKey ? "API Key 已保存；留空保持不变" : "API Key *", false);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);

        if (existing != null) {
            name.setText(existing.name); endpoint.setText(existing.endpoint); model.setText(existing.model);
        } else {
            endpoint.setText(DEFAULT_ENDPOINT); model.setText(DEFAULT_MODEL);
            // Quick provider template chips for new models
            form.addView(ui.text("快速填入常见模板", 12, ui.t.inkMuted, true));
            ui.gap(form, 6);
            LinearLayout presets = ui.row();
            presets.addView(presetChip("Kimi", () -> {
                name.setText("Kimi"); endpoint.setText("https://api.moonshot.cn/v1/chat/completions"); model.setText("kimi-k3.1-pro");
            }));
            ui.gap(presets, 8);
            presets.addView(presetChip("DeepSeek", () -> {
                name.setText("DeepSeek"); endpoint.setText("https://api.deepseek.com/v1/chat/completions"); model.setText("deepseek-chat");
            }));
            ui.gap(presets, 8);
            presets.addView(presetChip("OpenAI", () -> {
                name.setText("OpenAI"); endpoint.setText("https://api.openai.com/v1/responses"); model.setText("gpt-5-mini");
            }));
            form.addView(presets);
            ui.gap(form, 14);
        }

        form.addView(fieldLabel("显示名称")); ui.gap(form, 5); form.addView(name); ui.gap(form, 10);
        form.addView(fieldLabel("接口地址 (HTTPS)")); ui.gap(form, 5); form.addView(endpoint); ui.gap(form, 10);
        form.addView(fieldLabel("模型 ID")); ui.gap(form, 5); form.addView(model); ui.gap(form, 10);
        form.addView(fieldLabel("API Key")); ui.gap(form, 5); form.addView(key); ui.gap(form, 14);
        form.addView(ui.accentButton("保存模型", ui.t.indigo, 0xffffffff,
                () -> saveProfile(existing, name, endpoint, model, key)));
        p.addView(form);

        if (existing != null) {
            ui.gap(p, 10);
            p.addView(ui.accentButton("删除此模型", ui.t.tint(ui.t.red), ui.t.red, () -> confirmDelete(existing)));
        }
        ui.gap(p, 8);
        p.addView(ui.text("仅支持 HTTPS 接口。密钥留空保持原密钥；删除模型同时清除对应密钥。", 12, ui.t.inkSubtle, false));
    }

    private TextView presetChip(String label, Runnable action) {
        TextView chip = ui.pill(label, ui.t.blue);
        chip.setOnClickListener(v -> { ui.hapticTick(v); action.run(); });
        return chip;
    }

    private TextView fieldLabel(String text) { return ui.text(text, 12, ui.t.inkMuted, true); }

    private void saveProfile(AssistantProfile existing, EditText name, EditText endpoint, EditText model, EditText key) {
        String nameValue = name.getText().toString().trim(), endpointValue = endpoint.getText().toString().trim();
        String modelValue = model.getText().toString().trim(), keyValue = key.getText().toString().trim();
        if (nameValue.isEmpty() || endpointValue.isEmpty() || modelValue.isEmpty()) {
            listener.message("请填写显示名称、接口地址和模型 ID"); return;
        }
        try {
            AssistantClient.requireHttps(endpointValue);
            String id = existing == null ? java.util.UUID.randomUUID().toString() : existing.id;
            if (keyValue.isEmpty() && !SecretVault.exists(activity, id)) {
                listener.message("新模型需要填写 API Key"); return;
            }
            if (!keyValue.isEmpty()) SecretVault.save(activity, id, keyValue);
            store.save(id, nameValue, endpointValue, modelValue);
            editingId = null; listener.message("模型已保存"); listener.close();
        } catch (Exception e) { listener.message("保存失败 · " + e.getMessage()); }
    }

    private void confirmDelete(AssistantProfile profile) {
        if (sending && sendingId.equals(profile.id)) {
            listener.message("该模型正在生成报告，请等待完成后再删除");
            return;
        }
        GlassDetailDialog.showConfirmSheet(ui, "删除模型？",
                "将删除「" + profile.name + "」及本机加密保存的 API Key。已生成的历史报告会保留。",
                "删除", true, () -> {
                    store.delete(profile.id);
                    editingId = null;
                    listener.message("模型已删除");
                    listener.close();
                });
    }

    private void preview(JSONObject snapshot) {
        String periodTitle = snapshot.optJSONArray("ring_days") == null
                ? snapshot.optString("date", currentDate.toString()) : periodLabel(currentDate, rangeDays);
        GlassDetailDialog.showBottomSheet(ui, "脱敏数据预览", periodTitle, content -> {
            content.addView(ui.text("以下是确认后发送给模型的全部内容。缺失项保持为空，不会被补造。",
                    12, ui.t.inkMuted, false));
            ui.gap(content, 12);
            List<AssistantPreview.Section> sections = AssistantPreview.from(snapshot);
            for (AssistantPreview.Section section : sections) {
                LinearLayout card = ui.card();
                card.addView(ui.display(section.title, 16, ui.t.ink));
                ui.gap(card, 2);
                card.addView(ui.text(section.subtitle, 11, ui.t.teal, true));
                ui.gap(card, 10);
                for (int i = 0; i < section.rows.size(); i++) {
                    AssistantPreview.Row item = section.rows.get(i);
                    boolean stacked = item.value.length() > 22;
                    LinearLayout line = stacked ? ui.col() : ui.row();
                    TextView label = ui.text(item.label, 13, ui.t.inkMuted, false);
                    TextView value = ui.text(item.value, 13, item.missing ? ui.t.inkSubtle : ui.t.ink, !item.missing);
                    if (stacked) {
                        line.addView(label);
                        ui.gap(line, 3);
                        line.addView(value);
                    } else {
                        ui.flex(line, label);
                        ui.gap(line, 12);
                        value.setGravity(Gravity.END);
                        line.addView(value);
                    }
                    card.addView(line);
                    if (i + 1 < section.rows.size()) {
                        ui.gap(card, 8);
                        card.addView(ui.divider());
                        ui.gap(card, 8);
                    }
                }
                content.addView(card);
                ui.gap(content, 10);
            }
        });
    }

    private static String host(String endpoint) {
        try { return URI.create(endpoint).getHost(); } catch (Exception e) { return endpoint; }
    }
}
