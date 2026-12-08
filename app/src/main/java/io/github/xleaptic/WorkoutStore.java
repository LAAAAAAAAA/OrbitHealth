package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Small local workout journal; no health data leaves the phone. */
final class WorkoutStore {
    static final String[] TYPES = {"健走", "跑步", "骑行", "瑜伽", "力量训练", "自由运动"};
    private final SharedPreferences prefs;
    WorkoutStore(Context context) { prefs = context.getSharedPreferences("workouts", Context.MODE_PRIVATE); }

    static boolean hasActive(Context context) {
        return context.getSharedPreferences("workouts", Context.MODE_PRIVATE).getLong("started", 0) != 0;
    }
    synchronized Active active() {
        long started = prefs.getLong("started", 0);
        if (started == 0) return null;
        double weight = prefs.getFloat("weight", Float.NaN);
        return new Active(prefs.getString("type", TYPES[0]), started,
                prefs.getLong("segment", 0), prefs.getLong("elapsed", 0),
                prefs.getInt("steps", 0), prefs.getBoolean("running", false),
                Double.isNaN(weight) ? null : Double.valueOf(weight));
    }
    synchronized Active start(String type, long now) { return start(type, now, null); }
    synchronized Active start(String type, long now, Double weightKg) {
        SharedPreferences.Editor edit = prefs.edit().putString("type", type).putLong("started", now)
                .putLong("segment", now).putLong("elapsed", 0).putInt("steps", 0)
                .putBoolean("running", true);
        if (WorkoutMath.usableWeight(weightKg)) edit.putFloat("weight", weightKg.floatValue());
        else edit.remove("weight");
        edit.apply();
        return active();
    }
    synchronized Active pause(long now) {
        Active a = active(); if (a == null || !a.running) return a;
        long elapsed = a.elapsed(now);
        prefs.edit().putLong("elapsed", elapsed).putLong("segment", 0).putBoolean("running", false).apply();
        return active();
    }
    synchronized Active resume(long now) {
        Active a = active(); if (a == null || a.running) return a;
        prefs.edit().putLong("segment", now).putBoolean("running", true).apply();
        return active();
    }
    synchronized void addStep() {
        Active a = active(); if (a != null && a.running)
            prefs.edit().putInt("steps", Math.min(2_000_000, a.steps + 1)).apply();
    }
    synchronized Record finish(long now) {
        Active a = active(); if (a == null) return null;
        Record record = new Record(a.type, a.started, now, a.elapsed(now), a.steps, a.weightKg);
        ArrayList<Record> records = new ArrayList<>(records());
        if (WorkoutMath.isRecordable(record.duration)) records.add(0, record);
        saveRecords(records);
        clearActive();
        return WorkoutMath.isRecordable(record.duration) ? record : null;
    }
    private void clearActive() {
        prefs.edit().remove("started").remove("segment").remove("elapsed").remove("steps")
                .remove("running").remove("type").remove("weight").apply();
    }
    private void saveRecords(List<Record> records) {
        JSONArray json = new JSONArray();
        for (int i = 0; i < Math.min(20, records.size()); i++) {
            Record r = records.get(i); JSONObject item = new JSONObject();
            try {
                item.put("type", r.type); item.put("start", r.start); item.put("end", r.end);
                item.put("duration", r.duration); item.put("steps", r.steps);
                if (r.weightKg != null) item.put("weight", r.weightKg);
                if (r.totalKcal >= 0) item.put("total_calories", r.totalKcal);
                if (r.activeKcal >= 0) item.put("active_calories", r.activeKcal);
                json.put(item);
            } catch (JSONException ignored) { }
        }
        prefs.edit().putString("records", json.toString()).apply();
    }
    synchronized List<Record> records() {
        String raw = prefs.getString("records", "[]"); ArrayList<Record> result = new ArrayList<>();
        int original = 0;
        try {
            JSONArray json = new JSONArray(raw); original = json.length();
            for (int i = 0; i < json.length(); i++) {
                JSONObject item = json.getJSONObject(i);
                double savedWeight = item.optDouble("weight", Double.NaN);
                Record record = new Record(item.optString("type", "自由运动"), item.optLong("start"),
                        item.optLong("end"), item.optLong("duration"), item.optInt("steps"),
                        Double.isNaN(savedWeight) ? null : savedWeight,
                        item.optInt("total_calories", -1), item.optInt("active_calories", -1));
                if (WorkoutMath.isRecordable(record.duration)) result.add(record);
            }
        } catch (JSONException ignored) { }
        if (result.size() != original) saveRecords(result);
        return Collections.unmodifiableList(result);
    }

    static final class Active {
        final String type; final long started, segment, elapsed; final int steps; final boolean running;
        final Double weightKg;
        Active(String type, long started, long segment, long elapsed, int steps, boolean running) {
            this(type, started, segment, elapsed, steps, running, null);
        }
        Active(String type, long started, long segment, long elapsed, int steps, boolean running, Double weightKg) {
            this.type = type; this.started = started; this.segment = segment;
            this.elapsed = elapsed; this.steps = steps; this.running = running;
            this.weightKg = WorkoutMath.usableWeight(weightKg) ? weightKg : null;
        }
        long elapsed(long now) { return elapsed + (running ? Math.max(0, now - segment) : 0); }
        int activeCalories(Double fallbackWeight, long now) {
            return (int) Math.round(WorkoutMath.activeCalories(type, elapsed(now),
                    weightKg == null ? fallbackWeight : weightKg));
        }
    }
    static final class Record {
        final String type; final long start, end, duration; final int steps;
        final Double weightKg;
        final int totalKcal, activeKcal;
        Record(String type, long start, long end, long duration, int steps) {
            this(type, start, end, duration, steps, null, -1, -1);
        }
        Record(String type, long start, long end, long duration, int steps, Double weightKg) {
            this(type, start, end, duration, steps, weightKg,
                    (int) Math.round(WorkoutMath.totalCalories(type, duration, weightKg)),
                    (int) Math.round(WorkoutMath.activeCalories(type, duration, weightKg)));
        }
        Record(String type, long start, long end, long duration, int steps, Double weightKg,
               int totalKcal, int activeKcal) {
            this.type = type; this.start = start; this.end = end;
            this.duration = duration; this.steps = steps;
            this.weightKg = WorkoutMath.usableWeight(weightKg) ? weightKg : null;
            this.totalKcal = totalKcal; this.activeKcal = activeKcal;
        }
        int totalCalories(Double fallbackWeight) {
            return totalKcal >= 0 ? totalKcal : (int) Math.round(WorkoutMath.totalCalories(type, duration,
                    weightKg == null ? fallbackWeight : weightKg));
        }
        int activeCalories(Double fallbackWeight) {
            return activeKcal >= 0 ? activeKcal : (int) Math.round(WorkoutMath.activeCalories(type, duration,
                    weightKg == null ? fallbackWeight : weightKg));
        }
    }
}
