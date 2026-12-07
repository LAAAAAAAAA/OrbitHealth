package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

/** User-owned daily targets, shared by every date in the dashboard. */
final class ActivityGoals {
    static final int DEFAULT_STEPS = 8000, DEFAULT_CALORIES = 300, DEFAULT_EXERCISE = 30;
    private final SharedPreferences prefs;
    ActivityGoals(Context context) {
        prefs = context.getSharedPreferences("activity_goals", Context.MODE_PRIVATE);
    }
    Values get() {
        return new Values(prefs.getInt("steps", DEFAULT_STEPS),
                prefs.getInt("calories", DEFAULT_CALORIES),
                prefs.getInt("exercise", DEFAULT_EXERCISE));
    }
    void set(Values values) {
        prefs.edit().putInt("steps", values.steps).putInt("calories", values.calories)
                .putInt("exercise", values.exercise).apply();
    }
    static final class Values {
        final int steps, calories, exercise;
        Values(int steps, int calories, int exercise) {
            if (steps < 500 || steps > 100_000) throw new IllegalArgumentException("步数目标应在 500–100000 之间");
            if (calories < 50 || calories > 2000) throw new IllegalArgumentException("热量目标应在 50–2000 kcal 之间");
            if (exercise < 5 || exercise > 300) throw new IllegalArgumentException("锻炼目标应在 5–300 分钟之间");
            this.steps = steps; this.calories = calories; this.exercise = exercise;
        }
    }
}
