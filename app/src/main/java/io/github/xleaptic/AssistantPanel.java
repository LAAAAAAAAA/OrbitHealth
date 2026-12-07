package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
        currentDate = date; rangeDays = store.rangeDays();
        final int periodDays = rangeDays;
        final JSONObject snapshot;
        try { snapshot = buildSnapshot(date, day, body, height, periodDays); }
        catch (Exception e) { p.addView(ui.text("无法生成数据快照 · " + e.getMessage(), 15, Ui.INK, false)); return; }

        LinearLayout hero = ui.accentCard();
        LinearLayout heading = ui.row();
        heading.addView(new FitnessIconView(activity, FitnessIconView.Kind.ASSISTANT, Ui.PINK), ui.dp(46), ui.dp(46));
        ui.gap(heading, 12);
        LinearLayout title = ui.col();
        title.addView(ui.eyebrow("FUSION INTELLIGENCE")); ui.gap(title, 5);
        title.addView(ui.display("健康报告", 30, Ui.INK)); ui.flex(heading, title);
        hero.addView(heading); ui.gap(hero, 12);
        hero.addView(ui.text(periodLabel(date, periodDays) + " · 戒指 + 身体成分", 13, Ui.INK, true)); ui.gap(hero, 10);
        hero.addView(ui.text(periodDays == 1 ? "把这一天的记录，整理成容易理解的健康建议。缺失指标不会被补造。"
                : "汇总这一段时期的趋势、规律与异常。每日记录和缺失日期都会保留。", 14, Ui.INK, false));
        p.addView(hero, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = ui.row(); ui.gap(p, 10);
        ui.flex(actions, ui.button("查看数据", false, () -> preview(snapshot))); ui.gap(actions, 9);
        ui.flex(actions, ui.button("分享数据", false, () -> listener.share(snapshot))); p.addView(actions);

        ui.section(p, "分析范围");
        LinearLayout ranges = ui.row();
        int[] choices = {1, 7, 30}; String[] labels = {"日", "周", "月"};
        for (int i = 0; i < choices.length; i++) {
            int value = choices[i];
            Button choice = ui.button(labels[i], periodDays == value, () -> {
                if (sending || rangeDays == value) return;
                rangeDays = value; store.saveRangeDays(value); error = ""; listener.refresh();
            });
            ui.enable(choice, !sending); ui.flex(ranges, choice);
            if (i + 1 < choices.length) ui.gap(ranges, 9);
        }
        p.addView(ranges); ui.gap(p, 7);
        p.addView(ui.text(periodDays == 1 ? "仅分析所选日期。" : "以所选日期为结尾，汇总最近 " + periodDays
                + " 天；每日数据保留真实日期，缺失日期会明确标注。", 12, Ui.MUTED, false));

        ui.section(p, "我想了解");
        LinearLayout questionCard = ui.card();
        questionCard.addView(ui.text("告诉助手你想重点关注什么", 17, Ui.INK, true)); ui.gap(questionCard, 6);
        questionCard.addView(ui.text(periodDays == 1 ? "问题会与这一天的健康数据一起发送给所选模型。"
                : "问题会与所选范围的逐日数据、周期汇总和体脂测量一起发送。", 13, Ui.MUTED, false));
        ui.gap(questionCard, 12);
        EditText question = ui.input("例如：我的睡眠结构怎么样？结合心率和体脂数据，我该如何安排运动？", false);
        question.setSingleLine(false); question.setMinLines(4); question.setMaxLines(7);
        question.setGravity(Gravity.TOP | Gravity.START); question.setVerticalScrollBarEnabled(true);
        question.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        question.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});
        question.setEnabled(!sending); question.setText(store.question(date));
        question.setSelection(question.getText().length());
        question.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) { store.saveQuestion(date, value.toString()); }
        });
        questionCard.addView(question, new LinearLayout.LayoutParams(-1, ui.dp(138))); p.addView(questionCard);

        ui.section(p, "AI 健康助手");
        AssistantProfile selected = store.selected();
        List<AssistantProfile> profiles = store.list();
        Button choose = ui.button(selected == null ? "选择模型" : selected.name + "\n" + selected.model,
                false, () -> chooseModel(profiles));
        choose.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); ui.enable(choose, !sending && !profiles.isEmpty());
        p.addView(choose); ui.gap(p, 8);
        if (selected != null) {
            String keyState = SecretVault.exists(activity, selected.id) ? "API Key 已加密保存" : "缺少 API Key，请前往模型设置";
            p.addView(ui.text(keyState + " · " + host(selected.endpoint), 12,
                    SecretVault.exists(activity, selected.id) ? Ui.MUTED : Ui.CYAN, false));
            ui.gap(p, 10);
        }
        if (sending) {
            LinearLayout loading = ui.card();
            LinearLayout status = ui.row();
            ProgressBar progress = new ProgressBar(activity);
            status.addView(progress, new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30))); ui.gap(status, 12);
            status.addView(ui.text("正在生成健康报告", 16, Ui.INK, true)); loading.addView(status); ui.gap(loading, 8);
            loading.addView(ui.text("数据已提交，正在等待模型回复。请保持网络可用，不要重复点击。", 13, Ui.MUTED, false));
            p.addView(loading, new LinearLayout.LayoutParams(-1, -2));
            ui.gap(p, 8);
        }
        Button generate = ui.button(sending ? "正在生成报告…" : selected == null ? "添加模型" :
                        store.report(selected.id, date, periodDays).isEmpty() ? "生成健康报告" : "重新生成健康报告",
                true, selected == null ? this::openSettings : () -> confirmAndSend(snapshot, date, selected, periodDays));
        ui.enable(generate, selected == null || !sending && SecretVault.exists(activity, selected.id));
        p.addView(generate); ui.gap(p, 8);
        p.addView(ui.text("生成前会再次确认发送目标。健康快照不含设备名称、MAC 地址或 API Key。", 12, Ui.MUTED, false));

        if (!error.isEmpty()) {
            ui.section(p, "生成失败");
            LinearLayout failure = ui.card();
            failure.addView(ui.text("这次没有生成报告", 17, Ui.INK, true)); ui.gap(failure, 8);
            failure.addView(ui.text(error, 14, Ui.MUTED, false));
            if (selected != null && SecretVault.exists(activity, selected.id)) {
                ui.gap(failure, 12);
                failure.addView(ui.button("重试生成", true, () -> confirmAndSend(snapshot, date, selected, periodDays)));
            }
            p.addView(failure, new LinearLayout.LayoutParams(-1, -2));
        }
        if (selected != null) showReport(p, selected, date, periodDays);
        ui.gap(p, 12);
        p.addView(ui.text("AI 健康建议仅供日常参考，不能替代医生诊断。急性不适或持续异常请及时就医。", 12, Ui.MUTED, false));
    }

    private JSONObject buildSnapshot(LocalDate date, DayLog current, BodyMetrics body, double height, int days)
            throws Exception {
        if (days == 1) return FusionReport.snapshot(date, current, body, height);
        LocalDate start = date.minusDays(days - 1L);
        List<DayLog> logs = new java.util.ArrayList<>();
        WorkoutStore workouts = new WorkoutStore(activity);
        List<WorkoutStore.Record> records = workouts.records();
        WorkoutStore.Active active = workouts.active();
        long now = System.currentTimeMillis();
        for (int i = 0; i < days; i++) {
            LocalDate day = start.plusDays(i);
            logs.add(ringStore.read(ringAddress.get(), day).excludingWorkoutHeartRate(records, active, now));
        }
        ZoneId zone = ZoneId.systemDefault();
        long from = start.atStartOfDay(zone).toInstant().toEpochMilli();
        long to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return FusionReport.rangeSnapshot(start, date, logs, bodyStore.between(from, to), height);
    }

    private static String periodLabel(LocalDate end, int days) {
        return days == 1 ? end.toString() : end.minusDays(days - 1L) + " 至 " + end + " · 近" + days + "天";
    }

    private void showReport(LinearLayout p, AssistantProfile profile, LocalDate date, int days) {
        String report = store.report(profile.id, date, days);
        if (report.isEmpty()) return;
        ui.section(p, "AI 健康报告");
        LinearLayout result = ui.accentCard(); result.setTag(REPORT_TAG);
        String model = store.reportModel(profile.id, date, days);
        long time = store.reportTime(profile.id, date, days);
        String question = store.reportQuestion(profile.id, date, days);
        result.addView(ui.eyebrow("YOUR REPORT IS READY")); ui.gap(result, 7);
        result.addView(ui.display("报告已生成", 25, Ui.INK)); ui.gap(result, 5);
        result.addView(ui.text("点击文件纸，展开完整健康报告", 14, Ui.MUTED, false)); ui.gap(result, 8);
        ReportPaperView paper = new ReportPaperView(activity);
        result.addView(paper, new LinearLayout.LayoutParams(-1, ui.dp(220)));
        result.addView(ui.text((model.isEmpty() ? profile.name : model) + " · " + periodLabel(date, days), 12, Ui.CYAN, true));
        if (time > 0) {
            ui.gap(result, 4); result.addView(ui.text("生成于 " + Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")), 11, Ui.MUTED, false));
        }
        result.setContentDescription("健康报告已生成。点击文件纸展开完整报告。");
        ui.floatingClick(result, () -> openReport(paper, profile, date, days, model, time, question, report));
        p.addView(result, new LinearLayout.LayoutParams(-1, -2));
        String celebration = profile.id + "." + date + "." + days + "." + time;
        if (!celebration.equals(celebratedReport)) {
            celebratedReport = celebration; paper.post(paper::celebrate);
        }
    }

    private void openReport(View anchor, AssistantProfile profile, LocalDate date, int days, String model, long time,
                            String question, String report) {
        GlassDetailDialog.show(ui, anchor, days == 1 ? "健康报告" : days + " 天健康报告", content -> {
            int ink = 0xff25282d, muted = 0xff6e7278;
            LinearLayout paper = ui.col(); paper.setBackground(ui.shape(0xfff7f5ef, 12)); ui.pad(paper, 23, 22);
            paper.addView(ui.text("ORBIT HEALTH  /  AI ANALYSIS", 11, 0xffd92650, true)); ui.gap(paper, 8);
            paper.addView(ui.display(periodLabel(date, days) + (days == 1 ? " 健康报告" : ""), 25, ink)); ui.gap(paper, 5);
            paper.addView(ui.text((model.isEmpty() ? profile.name : model), 12, muted, false));
            if (time > 0) {
                ui.gap(paper, 3); paper.addView(ui.text("生成于 " + Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), 11, muted, false));
            }
            if (!question.isEmpty()) {
                ui.gap(paper, 18); paper.addView(ui.text("我的问题", 13, 0xffd92650, true)); ui.gap(paper, 6);
                paper.addView(ui.text(question, 16, ink, true));
            }
            ui.gap(paper, 18);
            View divider = new View(activity); divider.setBackgroundColor(0xffd9dcd8);
            paper.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1))); ui.gap(paper, 18);
            paper.addView(ui.report(report, ink)); ui.gap(paper, 20);
            paper.addView(ui.button("分享报告", false,
                    () -> listener.shareReport("星环健康 · AI 报告 · " + date, report)));
            ui.gap(paper, 8);
            paper.addView(ui.text("AI 健康建议仅供日常参考，不能替代医生诊断。", 11, muted, false));
            content.addView(paper, new LinearLayout.LayoutParams(-1, -2));
        });
    }

    private void chooseModel(List<AssistantProfile> profiles) {
        if (profiles.isEmpty()) { openSettings(); return; }
        String[] labels = new String[profiles.size()];
        for (int i = 0; i < profiles.size(); i++) labels[i] = profiles.get(i).name + " · " + profiles.get(i).model;
        new AlertDialog.Builder(activity).setTitle("选择本次使用的模型").setItems(labels, (dialog, which) -> {
            store.select(profiles.get(which).id); error = ""; listener.refresh();
        }).show();
    }

    private void confirmAndSend(JSONObject snapshot, LocalDate date, AssistantProfile profile, int days) {
        if (sending) return;
        if (!SecretVault.exists(activity, profile.id)) { listener.message("请先在模型设置中保存 API Key"); return; }
        String question = store.question(date).trim();
        String questionPreview = question.length() > 140 ? question.substring(0, 140) + "…" : question;
        new AlertDialog.Builder(activity).setTitle("确认发送健康数据")
                .setMessage("模型：" + profile.name + "（" + profile.model + "）\n目标：" + profile.endpoint
                        + "\n范围：" + periodLabel(date, days) + (question.isEmpty() ? "" : "\n你的问题：" + questionPreview)
                        + "\n\n将发送上述范围的健康数据和你的问题，不包含设备标识。请确认你信任此服务。")
                .setNegativeButton("取消", null).setPositiveButton("确认并生成", (dialog, which) -> {
                    try {
                        String key = SecretVault.read(activity, profile.id);
                        if (key == null || key.isEmpty()) { listener.message("无法读取 API Key"); return; }
                        send(snapshot, date, profile, key, question, days);
                    } catch (Exception e) { listener.message("密钥读取失败 · " + e.getMessage()); }
                }).show();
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
        LinearLayout intro = ui.card(); intro.addView(ui.text("模型与接口", 21, Ui.INK, true)); ui.gap(intro, 7);
        intro.addView(ui.text("可添加多个 OpenAI Chat Completions 或 Responses API 服务。API Key 使用 Android Keystore 加密，不会出现在主页或分享内容中。", 13, Ui.MUTED, false));
        p.addView(intro, new LinearLayout.LayoutParams(-1, -2)); ui.gap(p, 10);
        p.addView(ui.button("添加模型", true, this::addProfile)); ui.gap(p, 8);
        List<AssistantProfile> profiles = store.list();
        if (profiles.isEmpty()) {
            p.addView(ui.text("尚未添加模型。添加后回到助手主页即可选择并生成报告。", 13, Ui.MUTED, false));
            return;
        }
        ui.section(p, "已保存的模型");
        for (AssistantProfile profile : profiles) {
            LinearLayout card = ui.card();
            LinearLayout title = ui.row(); title.addView(ui.text(profile.name, 18, Ui.INK, true));
            ui.flex(title, new View(activity)); title.addView(ui.text("›", 24, Ui.CYAN, false)); card.addView(title);
            ui.gap(card, 7); card.addView(ui.text(profile.model, 14, Ui.CYAN, false)); ui.gap(card, 5);
            card.addView(ui.text(host(profile.endpoint), 12, Ui.MUTED, false)); ui.gap(card, 5);
            card.addView(ui.text(SecretVault.exists(activity, profile.id) ? "密钥已保存" : "缺少 API Key", 12, Ui.MUTED, false));
            ui.click(card, () -> editProfile(profile.id), Ui.SURFACE, 18);
            p.addView(card, new LinearLayout.LayoutParams(-1, -2)); ui.gap(p, 8);
        }
    }

    void addProfile() { editingId = null; listener.open("assistant:edit"); }
    void editProfile(String id) { editingId = id; listener.open("assistant:edit"); }
    void openSettings() { listener.open("assistant:settings"); }
    String editorTitle() { return editingId == null ? "添加模型" : "编辑模型"; }

    void showEditor(LinearLayout p) {
        AssistantProfile existing = editingId == null ? null : store.find(editingId);
        LinearLayout form = ui.card();
        EditText name = ui.input("显示名称，例如 Kimi", false);
        EditText endpoint = ui.input("HTTPS Chat Completions / Responses 地址", false);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI); endpoint.setTextSize(13);
        EditText model = ui.input("模型 ID，例如 kimi-k3.1-pro", false);
        boolean hasKey = existing != null && SecretVault.exists(activity, existing.id);
        EditText key = ui.input(hasKey ? "API Key 已保存；留空保持不变" : "API Key *", false);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (existing != null) {
            name.setText(existing.name); endpoint.setText(existing.endpoint); model.setText(existing.model);
        } else { endpoint.setText(DEFAULT_ENDPOINT); model.setText(DEFAULT_MODEL); }
        form.addView(label("显示名称")); ui.gap(form, 5); form.addView(name); ui.gap(form, 10);
        form.addView(label("接口地址")); ui.gap(form, 5); form.addView(endpoint); ui.gap(form, 10);
        form.addView(label("模型 ID")); ui.gap(form, 5); form.addView(model); ui.gap(form, 10);
        form.addView(label("API Key")); ui.gap(form, 5); form.addView(key); ui.gap(form, 12);
        Button save = ui.button("保存模型", true, () -> saveProfile(existing, name, endpoint, model, key));
        form.addView(save); p.addView(form, new LinearLayout.LayoutParams(-1, -2));
        if (existing != null) {
            ui.gap(p, 10); p.addView(ui.button("删除此模型", false, () -> confirmDelete(existing)));
        }
        ui.gap(p, 8); p.addView(ui.text("仅支持 HTTPS。密钥留空会保留原密钥；删除模型会同时删除对应密钥。", 12, Ui.MUTED, false));
    }

    private TextView label(String text) { return ui.text(text, 13, Ui.MUTED, true); }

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
        if (sending && sendingId.equals(profile.id)) { listener.message("该模型正在生成报告，请等待完成后再删除"); return; }
        new AlertDialog.Builder(activity).setTitle("删除模型？")
                .setMessage("将删除“" + profile.name + "”及本机保存的对应 API Key。已生成的历史报告会保留。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    store.delete(profile.id); editingId = null; listener.message("模型已删除"); listener.close();
                }).show();
    }

    private void preview(JSONObject snapshot) {
        LinearLayout content = ui.col(); ui.pad(content, 4, 4);
        content.addView(ui.text("以下是你确认后会发送给所选模型的数据。数值按中文名称和单位展示，缺失项目不会补造。", 13, Ui.MUTED, false));
        ui.gap(content, 12);
        List<AssistantPreview.Section> sections = AssistantPreview.from(snapshot);
        for (AssistantPreview.Section section : sections) {
            LinearLayout card = ui.card();
            card.addView(ui.text(section.title, 18, Ui.INK, true)); ui.gap(card, 4);
            card.addView(ui.text(section.subtitle, 12, Ui.CYAN, false)); ui.gap(card, 12);
            for (int i = 0; i < section.rows.size(); i++) {
                AssistantPreview.Row item = section.rows.get(i);
                boolean stacked = item.value.length() > 24;
                LinearLayout line = stacked ? ui.col() : ui.row();
                TextView label = ui.text(item.label, 14, Ui.MUTED, false);
                TextView value = ui.text(item.value, 15, item.missing ? Ui.MUTED : Ui.INK, !item.missing);
                if (stacked) {
                    line.addView(label, new LinearLayout.LayoutParams(-1, -2));
                    ui.gap(line, 5);
                    value.setGravity(Gravity.START); value.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                    line.addView(value, new LinearLayout.LayoutParams(-1, -2));
                } else {
                    label.setPadding(0, 0, ui.dp(16), 0);
                    line.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
                    value.setGravity(Gravity.END); value.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
                    line.addView(value, new LinearLayout.LayoutParams(-2, -2));
                }
                card.addView(line);
                if (i + 1 < section.rows.size()) {
                    ui.gap(card, 10);
                    View divider = new View(activity); divider.setBackgroundColor(Ui.LINE);
                    card.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1))); ui.gap(card, 10);
                }
            }
            content.addView(card, new LinearLayout.LayoutParams(-1, -2)); ui.gap(content, 12);
        }
        ScrollView scroll = new ScrollView(activity); scroll.setClipToPadding(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("健康数据 · " + (snapshot.optJSONArray("ring_days") == null
                        ? snapshot.optString("date", currentDate.toString()) : periodLabel(currentDate, rangeDays)))
                .setView(scroll).setPositiveButton("关闭", null).show();
        scroll.post(() -> {
            int max = (int) (activity.getResources().getDisplayMetrics().heightPixels * .66f);
            if (scroll.getHeight() > max) {
                ViewGroup.LayoutParams params = scroll.getLayoutParams(); params.height = max;
                scroll.setLayoutParams(params);
            }
        });
    }

    private static String host(String endpoint) {
        try { return URI.create(endpoint).getHost(); } catch (Exception e) { return endpoint; }
    }
}
