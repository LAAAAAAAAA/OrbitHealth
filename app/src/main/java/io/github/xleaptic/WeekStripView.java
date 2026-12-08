package io.github.xleaptic;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Consumer;

/** Horizontal 7-day activity ring strip (Apple Fitness style) for instant date switching. */
final class WeekStripView extends LinearLayout {
    private static final String[] WEEKDAYS = {"一", "二", "三", "四", "五", "六", "日"};

    WeekStripView(Ui ui, LocalDate selected, LocalDate today, Map<LocalDate, float[]> rings,
                  Consumer<LocalDate> onSelect) {
        super(ui.ctx);
        setOrientation(HORIZONTAL);
        setBackground(ui.outline(ui.t.bgSurface, 20));
        setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8));
        if (!ui.t.dark) setElevation(ui.dp(2));

        // 7-day window anchored cleanly so selected date is always visible and never past today
        LocalDate end = selected.isAfter(today.minusDays(3)) ? today : selected.plusDays(3);
        if (end.isAfter(today)) end = today;
        LocalDate start = end.minusDays(6);

        for (int i = 0; i < 7; i++) {
            final LocalDate d = start.plusDays(i);
            boolean active = d.equals(selected);
            boolean isToday = d.equals(today);

            LinearLayout cell = ui.col();
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(ui.dp(2), ui.dp(5), ui.dp(2), ui.dp(5));
            cell.setBackground(ui.shape(active ? ui.t.tint(ui.t.red) : Color.TRANSPARENT, 14));

            String wLabel = WEEKDAYS[d.getDayOfWeek().getValue() - 1];
            TextView w = ui.text(wLabel, 10, active ? ui.t.red : ui.t.inkMuted, active || isToday);
            w.setGravity(Gravity.CENTER);
            cell.addView(w);
            ui.gap(cell, 3);

            float[] progress = rings != null ? rings.get(d) : null;
            if (progress == null) progress = new float[]{0f, 0f, 0f};
            ActivityRingsView mini = new ActivityRingsView(ui.ctx, progress, "", false);
            mini.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(mini, ui.dp(26), ui.dp(26));
            ui.gap(cell, 3);

            TextView num = ui.tnum(String.valueOf(d.getDayOfMonth()), 11,
                    active ? ui.t.red : isToday ? ui.t.ink : ui.t.inkMuted, active || isToday);
            num.setGravity(Gravity.CENTER);
            cell.addView(num);

            cell.setContentDescription(d.getMonthValue() + "月" + d.getDayOfMonth() + "日"
                    + (active ? "，当前选中" : ""));
            cell.setOnClickListener(v -> {
                if (!active) {
                    ui.hapticTick(v);
                    onSelect.accept(d);
                }
            });
            addView(cell, new LayoutParams(0, -2, 1));
        }
    }
}
