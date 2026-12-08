package io.github.xleaptic;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class BodyStore extends SQLiteOpenHelper {
    private final Context context;
    BodyStore(Context context) {
        super(context, "body.db", null, 2);
        this.context = context.getApplicationContext();
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE measurement(id INTEGER PRIMARY KEY AUTOINCREMENT, measured_at INTEGER NOT NULL, "
                + "day TEXT NOT NULL, weight REAL NOT NULL, body_fat REAL, muscle REAL, water REAL, "
                + "visceral REAL, bmr REAL, impedance REAL, source TEXT NOT NULL)");
        db.execSQL("CREATE INDEX measurement_day ON measurement(day,measured_at)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE measurement ADD COLUMN impedance REAL");
    }

    long save(BodyMetrics metrics) {
        ContentValues values = new ContentValues();
        values.put("measured_at", metrics.measuredAt);
        values.put("day", java.time.Instant.ofEpochMilli(metrics.measuredAt)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString());
        values.put("weight", metrics.weightKg);
        put(values, "body_fat", metrics.bodyFatPercent); put(values, "muscle", metrics.muscleKg);
        put(values, "water", metrics.waterPercent); put(values, "visceral", metrics.visceralFat);
        put(values, "bmr", metrics.bmrKcal); put(values, "impedance", metrics.impedanceOhm); values.put("source", metrics.source);
        return getWritableDatabase().insertOrThrow("measurement", null, values);
    }
    private static void put(ContentValues values, String key, Double value) {
        if (value == null) values.putNull(key); else values.put(key, value);
    }

    BodyMetrics latest() { return one("SELECT * FROM measurement ORDER BY measured_at DESC LIMIT 1", new String[0]); }
    BodyMetrics forDay(LocalDate day) {
        return one("SELECT * FROM measurement WHERE day<=? ORDER BY measured_at DESC LIMIT 1",
                new String[]{day.toString()});
    }
    private BodyMetrics one(String sql, String[] args) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }
    List<BodyMetrics> recent(int limit) {
        List<BodyMetrics> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM measurement ORDER BY measured_at DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) result.add(read(c));
        }
        return result;
    }
    List<BodyMetrics> between(long start, long end) {
        List<BodyMetrics> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM measurement WHERE measured_at>=? AND measured_at<? ORDER BY measured_at",
                new String[]{String.valueOf(start), String.valueOf(end)})) {
            while (c.moveToNext()) result.add(read(c));
        }
        return result;
    }
    private static BodyMetrics read(Cursor c) {
        return new BodyMetrics(c.getLong(c.getColumnIndexOrThrow("measured_at")),
                c.getDouble(c.getColumnIndexOrThrow("weight")), nullable(c, "body_fat"),
                nullable(c, "muscle"), nullable(c, "water"), nullable(c, "visceral"),
                nullable(c, "bmr"), nullable(c, "impedance"),
                c.getString(c.getColumnIndexOrThrow("source")));
    }
    private static Double nullable(Cursor c, String column) {
        int i = c.getColumnIndexOrThrow(column); return c.isNull(i) ? null : c.getDouble(i);
    }
    long countMeasurements() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM measurement", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    void delete(long measuredAt) {
        getWritableDatabase().delete("measurement", "measured_at=?", new String[]{String.valueOf(measuredAt)});
    }
    double height() { return context.getSharedPreferences("wellness", Context.MODE_PRIVATE).getFloat("height_cm", 170); }
    LocalDate birthDate() {
        String raw = context.getSharedPreferences("wellness", Context.MODE_PRIVATE).getString("birth_date", "");
        if (raw.isEmpty()) return null;
        try { return LocalDate.parse(raw); } catch (java.time.format.DateTimeParseException ignored) { return null; }
    }
    int age() {
        LocalDate birth = birthDate();
        if (birth == null) return context.getSharedPreferences("wellness", Context.MODE_PRIVATE).getInt("age", 0);
        try { return ProfileMath.age(birth, LocalDate.now()); } catch (IllegalArgumentException ignored) { return 0; }
    }
    String sex() { return context.getSharedPreferences("wellness", Context.MODE_PRIVATE).getString("sex", ""); }
    boolean profileComplete() {
        android.content.SharedPreferences prefs = context.getSharedPreferences("wellness", Context.MODE_PRIVATE);
        return prefs.contains("height_cm") && birthDate() != null && age() > 0
                && ("male".equals(sex()) || "female".equals(sex()));
    }
    void profile(double height, LocalDate birth, String sex) {
        int age = ProfileMath.age(birth, LocalDate.now());
        context.getSharedPreferences("wellness", Context.MODE_PRIVATE).edit()
                .putFloat("height_cm", (float) height).putString("birth_date", birth.toString())
                .putInt("age", age).putString("sex", sex).apply();
    }

    /** Recompute estimates, never overwrite manually entered body-composition measurements. */
    void recomputeScaleEstimates() {
        int age = age(); String sex = sex(); double height = height();
        if (age <= 0 || sex.isEmpty()) return;
        List<BodyMetrics> records = recent(10000);
        SQLiteDatabase db = getWritableDatabase();
        for (BodyMetrics item : records) {
            if (!"xiaomi_scale_2".equals(item.source) || item.impedanceOhm == null) continue;
            BodyCompositionEstimator.Estimate estimate = BodyCompositionEstimator.calculate(
                    item.weightKg, height, age, sex, item.impedanceOhm);
            if (estimate == null) continue;
            ContentValues values = new ContentValues();
            put(values, "body_fat", estimate.fat); put(values, "muscle", estimate.muscle);
            put(values, "water", estimate.water); put(values, "visceral", estimate.visceral);
            put(values, "bmr", estimate.bmr);
            db.update("measurement", values, "measured_at=? AND source='xiaomi_scale_2'",
                    new String[]{String.valueOf(item.measuredAt)});
        }
    }
}
