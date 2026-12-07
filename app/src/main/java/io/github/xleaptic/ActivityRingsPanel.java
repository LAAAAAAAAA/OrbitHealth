package io.github.xleaptic;

import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.ZoneId;
import java.util.Locale;
import java.util.function.Supplier;

/** Daily Apple-style activity rings, backed by local steps and the workout journal. */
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

    void show(LinearLayout parent, DayLog day, Runnable changed) {
        ActivityGoals.Values target = goals.get();
        long steps = day.steps() == null ? 0 : day.steps();
        BodyMetrics body = currentBody.get();
        Double weight = body == null ? null : body.weightKg;
        int calories = ActivityMath.activeCalories(steps, bodies.height(), weight);
        long exerciseMillis = ActivityMath.exerciseMillis(workouts.records(), workouts.active(), day.date,
                System.currentTimeMillis(), ZoneId.systemDefault());
        long exerciseMinutes = exerciseMillis / 60_000L;
        long[] values = {steps, calories, exerciseMinutes};
        int[] targets = {target.steps, target.calories, target.exercise};
        float[] progress = new float[3];
        int closed = 0;
        for (int i = 0; i < 3; i++) {
            progress[i] = ActivityMath.progress(values[i], targets[i]);
            if (values[i] >= targets[i]) closed++;
        }

        LinearLayout card = ui.floatingCard();
        LinearLayout header = ui.row();
        header.addView(new FitnessIconView(ui.ctx, FitnessIconView.Kind.TARGET, Ui.PINK), ui.dp(36), ui.dp(36));
        ui.gap(header, 10);
        LinearLayout heading = ui.col();
        heading.addView(ui.display("今日目标", 23, Ui.INK));
        heading.addView(ui.text(closed == 3 ? "全部完成，三环已闭合" : "已闭合 " + closed + "/3",
                12, closed == 3 ? ActivityRingsView.COLORS[2] : Ui.MUTED, true));
        ui.flex(header, heading);
        Button edit = ui.button("设置目标", false, () -> showEditor(card, changed));
        edit.setTextSize(13);
        edit.setMinHeight(ui.dp(42)); edit.setMinimumHeight(ui.dp(42));
        header.addView(edit, new LinearLayout.LayoutParams(-2, ui.dp(42)));
        card.addView(header); ui.gap(card, 12);

        String description = "每日活动圆环。步数 " + steps + "，目标 " + target.steps
                + "；活动热量 " + calories + " 千卡，目标 " + target.calories
                + "；锻炼 " + exerciseMinutes + " 分钟，目标 " + target.exercise + "。";
        LinearLayout summary = ui.row();
        summary.addView(new ActivityRingsView(ui.ctx, progress, description), ui.dp(148), ui.dp(148));
        ui.gap(summary, 16);
        LinearLayout legend = ui.col();
        legend.addView(metric("步数", format(steps) + " / " + format(target.steps) + " 步",
                ActivityRingsView.COLORS[0], values[0] >= targets[0]));
        ui.gap(legend, 12);
        legend.addView(metric("活动热量", calories + " / " + target.calories + " kcal",
                ActivityRingsView.COLORS[1], values[1] >= targets[1]));
        ui.gap(legend, 12);
        legend.addView(metric("锻炼", exerciseMinutes + " / " + target.exercise + " 分钟",
                ActivityRingsView.COLORS[2], values[2] >= targets[2]));
        ui.flex(summary, legend); card.addView(summary); ui.gap(card, 10);
        card.addView(ui.text("距离与活动热量为估算，非设备实测；热量不含静息代谢。", 11, Ui.MUTED, false));
        parent.addView(card); ui.gap(parent, 18);
    }

    private LinearLayout metric(String label, String value, int color, boolean complete) {
        LinearLayout box = ui.col();
        LinearLayout name = ui.row();
        TextView dot = ui.text("●", 11, color, true);
        name.addView(dot); ui.gap(name, 6);
        name.addView(ui.text(label, 12, Ui.MUTED, true));
        if (complete) { ui.flex(name, new View(ui.ctx)); name.addView(ui.text("✓", 14, color, true)); }
        box.addView(name); ui.gap(box, 2);
        box.addView(ui.text(value, 15, Ui.INK, true));
        return box;
    }

    private void showEditor(View anchor, Runnable changed) {
        GlassDetailDialog.show(ui, anchor, "每日目标", content -> {
            content.addView(ui.text("目标会应用于每一天。达到目标后，对应圆环闭合。", 14, Ui.MUTED, false));
            ui.gap(content, 18);
            ActivityGoals.Values current = goals.get();
            EditText steps = goalField(content, "步数目标（500–100000 步）", current.steps);
            ui.gap(content, 14);
            EditText calories = goalField(content, "活动热量目标（50–2000 kcal）", current.calories);
            ui.gap(content, 14);
            EditText exercise = goalField(content, "锻炼目标（5–300 分钟）", current.exercise);
            ui.gap(content, 20);
            content.addView(ui.button("保存每日目标", true, () -> {
                try {
                    goals.set(new ActivityGoals.Values(integer(steps, "步数目标"),
                            integer(calories, "活动热量目标"), integer(exercise, "锻炼目标")));
                    changed.run();
                    GlassDetailDialog.closeActive();
                    Toast.makeText(ui.ctx, "每日目标已保存", Toast.LENGTH_SHORT).show();
                } catch (IllegalArgumentException error) {
                    Toast.makeText(ui.ctx, error.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }));
            ui.gap(content, 12);
            content.addView(ui.text("活动热量根据步数、身高和最近体重估算；锻炼分钟来自已保存的运动记录和当前运动计时。",
                    12, Ui.MUTED, false));
        });
    }

    private EditText goalField(LinearLayout parent, String label, int value) {
        parent.addView(ui.text(label, 13, Ui.INK, true)); ui.gap(parent, 6);
        EditText input = ui.input("请输入整数目标", false);
        input.setText(String.valueOf(value)); input.setSelectAllOnFocus(true);
        parent.addView(input); return input;
    }

    private static int integer(EditText field, String label) {
        try { return Integer.parseInt(field.getText().toString().trim()); }
        catch (NumberFormatException error) { throw new IllegalArgumentException(label + "请输入整数"); }
    }

    private static String format(long value) {
        return String.format(Locale.CHINA, "%,d", value);
    }
}
