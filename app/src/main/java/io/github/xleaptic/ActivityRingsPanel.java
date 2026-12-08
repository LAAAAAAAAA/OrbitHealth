package io.github.xleaptic;

import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Apple Fitness-style hero activity rings card with daily status headline and goal editor sheet. */
final class ActivityRingsPanel {
    private final Ui ui;
    private final BodyStore bodies;
    private final Supplier<BodyMetrics> currentBody;
    private final ActivityGoals goals;
    private final WorkoutStore workouts;

    ActivityRingsPanel(Ui ui, BodyStore bodies, Supplier<BodyMetrics> currentBody) {
        this.ui = ui;
        this.bodies = bodies;
        this.currentBody = currentBody;
        this.goals = new ActivityGoals(ui.ctx);
        this.workouts = new WorkoutStore(ui.ctx);
    }

    int stepGoal() { return goals.get().steps; }

    void show(LinearLayout parent, DayLog day, List<DayLog> recent7, boolean ringBound, Runnable changed) {
        ActivityGoals.Values target = goals.get();
        long steps = day.steps() == null ? 0 : day.steps();
        BodyMetrics body = currentBody.get();
        Double weight = body == null ? null : body.weightKg;
        java.util.List<WorkoutStore.Record> records = workouts.records();
        WorkoutStore.Active active = workouts.active();
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        int calories = ActivityMath.dailyActiveCalories(steps, bodies.height(), weight,
                records, active, day.date, now, zone);
        long exerciseMillis = ActivityMath.exerciseMillis(records, active, day.date, now, zone);
        long exerciseMinutes = exerciseMillis / 60_000L;

        long[] values = {steps, calories, exerciseMinutes};
        int[] targets = {target.steps, target.calories, target.exercise};
        float[] progress = new float[3];
        int closed = 0;
        for (int i = 0; i < 3; i++) {
            progress[i] = ActivityMath.progress(values[i], targets[i]);
            if (values[i] >= targets[i]) closed++;
        }

        LinearLayout card = ui.heroCard();

        // Top daily status banner + completion pill
        LinearLayout top = ui.row();
        String headline = InsightsEngine.dailyHeadline(day, recent7, closed, ringBound);
        TextView status = ui.text(headline, 12, ui.t.inkMuted, true);
        status.setMaxLines(2);
        ui.flex(top, status);
        ui.gap(top, 8);
        TextView closedPill = ui.pill(closed == 3 ? "三环已闭合" : closed + "/3 闭合",
                closed == 3 ? ui.t.green : ui.t.orange);
        top.addView(closedPill);
        card.addView(top);
        ui.gap(card, 14);

        // Main rings + 3-metric legend
        String description = "每日活动圆环。步数 " + steps + "，目标 " + target.steps
                + "；活动热量 " + calories + " 千卡，目标 " + target.calories
                + "；锻炼 " + exerciseMinutes + " 分钟，目标 " + target.exercise + "。";
        LinearLayout summary = ui.row();
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.addView(new ActivityRingsView(ui.ctx, progress, description), ui.dp(134), ui.dp(134));
        ui.gap(summary, 16);

        LinearLayout legend = ui.col();
        legend.addView(ringMetric("步数", format(steps), "/ " + format(target.steps) + " 步",
                progress[0], ui.t.orange, values[0] >= targets[0]));
        ui.gap(legend, 10);
        legend.addView(ringMetric("活动热量", String.valueOf(calories), "/ " + target.calories + " kcal",
                progress[1], ui.t.red, values[1] >= targets[1]));
        ui.gap(legend, 10);
        legend.addView(ringMetric("锻炼", String.valueOf(exerciseMinutes), "/ " + target.exercise + " 分钟",
                progress[2], ui.t.green, values[2] >= targets[2]));
        ui.flex(summary, legend);
        card.addView(summary);
        ui.gap(card, 12);

        // Footer disclaimer + compact goal edit trigger
        LinearLayout footer = ui.row();
        double km = ActivityMath.distanceKm(steps, bodies.height());
        String distText = steps > 0
                ? String.format(Locale.CHINA, "约 %.2f 公里 · 热量与距离为估算值", km)
                : "距离与活动热量为估算值，不含静息代谢";
        ui.flex(footer, ui.text(distText, 11, ui.t.inkSubtle, false));
        ui.gap(footer, 8);
        TextView edit = ui.text("编辑目标", 12, ui.t.blue, true);
        ui.pad(edit, 8, 4);
        edit.setBackground(ui.shape(ui.t.softTint(ui.t.blue), 999));
        edit.setOnClickListener(v -> { ui.hapticTick(v); showEditor(changed); });
        footer.addView(edit);
        card.addView(footer);

        parent.addView(card);
        ui.gap(parent, 12);
    }

    private LinearLayout ringMetric(String label, String actual, String targetText,
                                    float ratio, int color, boolean complete) {
        LinearLayout box = ui.col();
        LinearLayout head = ui.row();
        head.addView(ui.text("● " + label + (complete ? " ✓" : ""), 11, color, true));
        ui.flex(head, new View(ui.ctx));
        int pct = Math.round(ratio * 100f);
        head.addView(ui.tnum(pct + "%", 11, ui.t.inkSubtle, true));
        box.addView(head);
        ui.gap(box, 1);

        LinearLayout vals = ui.row();
        vals.addView(ui.tnum(actual, 16, ui.t.ink, true));
        ui.gap(vals, 4);
        vals.addView(ui.text(targetText, 11, ui.t.inkMuted, false));
        box.addView(vals);
        return box;
    }

    private void showEditor(Runnable changed) {
        final android.app.Dialog[] sheet = new android.app.Dialog[1];
        sheet[0] = GlassDetailDialog.showBottomSheet(ui, "每日活动目标",
                "达标后对应圆环闭合，目标应用于每一天", content -> {
            ActivityGoals.Values current = goals.get();
            LinearLayout form = ui.card();
            EditText steps = goalField(form, "步数目标（500 – 100,000 步）", current.steps);
            ui.gap(form, 12);
            EditText calories = goalField(form, "活动热量目标（50 – 2,000 kcal）", current.calories);
            ui.gap(form, 12);
            EditText exercise = goalField(form, "锻炼目标（5 – 300 分钟）", current.exercise);
            content.addView(form);
            ui.gap(content, 14);
            content.addView(ui.accentButton("保存每日目标", ui.t.green, 0xffffffff, () -> {
                try {
                    goals.set(new ActivityGoals.Values(
                            integer(steps, "步数目标"),
                            integer(calories, "活动热量目标"),
                            integer(exercise, "锻炼目标")));
                    changed.run();
                    if (sheet[0] != null) sheet[0].dismiss();
                    Toast.makeText(ui.ctx, "每日目标已更新", Toast.LENGTH_SHORT).show();
                } catch (IllegalArgumentException error) {
                    Toast.makeText(ui.ctx, error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }));
            ui.gap(content, 10);
            content.addView(ui.text("活动热量按步数与运动 MET 估算，健走/跑步会校正重复步数；不含静息代谢。",
                    12, ui.t.inkSubtle, false));
        });
    }

    private EditText goalField(LinearLayout parent, String label, int value) {
        parent.addView(ui.text(label, 12, ui.t.inkMuted, true));
        ui.gap(parent, 5);
        EditText input = ui.input("请输入整数目标", false);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(value));
        input.setSelectAllOnFocus(true);
        parent.addView(input);
        return input;
    }

    private static int integer(EditText field, String label) {
        try { return Integer.parseInt(field.getText().toString().trim()); }
        catch (NumberFormatException error) { throw new IllegalArgumentException(label + "请输入整数"); }
    }

    private static String format(long value) {
        return String.format(Locale.CHINA, "%,d", value);
    }
}
