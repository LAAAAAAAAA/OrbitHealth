package io.github.xleaptic;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import io.github.xleaptic.protocol.Sample;

public final class RingStore extends SQLiteOpenHelper {
    static final int HEALTH = 1, INTERVALS = 2;

    RingStore(Context context) { super(context, "ring.db", null, 2); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sample(ring TEXT, metric TEXT, start INTEGER, end INTEGER, "
                + "value REAL, day TEXT, PRIMARY KEY(ring,metric,start))");
        db.execSQL("CREATE INDEX sample_day ON sample(ring,day,start)");
        createExportTables(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) createExportTables(db);
        else throw new IllegalStateException("未知数据库版本 " + oldVersion);
    }

    private void createExportTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE export_queue(revision INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "ring TEXT NOT NULL, day TEXT NOT NULL, target INTEGER NOT NULL, written INTEGER NOT NULL DEFAULT 0, UNIQUE(ring,target,day))");
        db.execSQL("CREATE TABLE health_version(id INTEGER PRIMARY KEY, version INTEGER NOT NULL)");
    }

    void save(String ring, List<Sample> samples, ZoneId zone, int targets) {
        SQLiteDatabase db = getWritableDatabase();
        Set<String> healthDays = new TreeSet<>();
        Set<String> intervalsDays = new TreeSet<>();
        List<Long> changedHeart = new ArrayList<>();
        db.beginTransaction();
        try (SQLiteStatement insert = db.compileStatement("INSERT OR REPLACE INTO sample VALUES(?,?,?,?,?,?)")) {
            for (Sample s : samples) {
                String day = (s.wakeDate != null ? s.wakeDate
                        : Instant.ofEpochMilli(s.startMillis).atZone(zone).toLocalDate()).toString();
                boolean health = (targets & HEALTH) != 0 && exportsToHealth(s.metric);
                boolean intervals = (targets & INTERVALS) != 0 && exportsToIntervals(s.metric);
                boolean heart = (targets & INTERVALS) != 0 && Sample.HEART_RATE.equals(s.metric);
                if (health || intervals || heart) {
                    String oldDay = null;
                    try (Cursor c = db.rawQuery("SELECT end,value,day FROM sample WHERE ring=? AND metric=? AND start=?",
                            new String[]{ring, s.metric, String.valueOf(s.startMillis)})) {
                        if (c.moveToFirst()) {
                            oldDay = c.getString(2);
                            if (c.getDouble(1) == s.value && day.equals(oldDay)) {
                                if (c.getLong(0) == s.endMillis) continue;
                                // The total is sampled at a new time even when the exported count is unchanged.
                                if (Sample.STEPS_TOTAL.equals(s.metric)) intervals = false;
                            }
                        }
                    }
                    if (health) markDates(healthDays, oldDay, day);
                    if (intervals) markDates(intervalsDays, oldDay, day);
                    if (heart) changedHeart.add(s.startMillis);
                }
                insert.bindString(1, ring);
                insert.bindString(2, s.metric);
                insert.bindLong(3, s.startMillis);
                insert.bindLong(4, s.endMillis);
                insert.bindDouble(5, s.value);
                insert.bindString(6, day);
                insert.executeInsert();
            }
            for (long instant : changedHeart) {
                try (Cursor c = db.rawQuery("SELECT DISTINCT day FROM sample WHERE ring=? AND metric=? AND start<=? AND end>?",
                        new String[]{ring, Sample.SLEEP, String.valueOf(instant), String.valueOf(instant)})) {
                    while (c.moveToNext()) intervalsDays.add(c.getString(0));
                }
            }
            for (String day : healthDays) mark(db, ring, day, HEALTH);
            for (String day : intervalsDays) mark(db, ring, day, INTERVALS);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void markDates(Set<String> days, String oldDay, String day) {
        if (oldDay != null) days.add(oldDay);
        days.add(day);
    }

    private static boolean exportsToHealth(String metric) {
        return Sample.HEART_RATE.equals(metric) || Sample.STEPS.equals(metric)
                || Sample.SPO2.equals(metric) || Sample.SLEEP.equals(metric);
    }

    private static boolean exportsToIntervals(String metric) {
        return Sample.HRV.equals(metric) || Sample.STEPS.equals(metric)
                || Sample.STEPS_TOTAL.equals(metric) || Sample.SLEEP.equals(metric);
    }

    private static void mark(SQLiteDatabase db, String ring, String day, int target) {
        db.execSQL("INSERT OR REPLACE INTO export_queue(ring,day,target) VALUES(?,?,?)",
                new Object[]{ring, day, target});
    }

    void seed(String ring, LocalDate today, int targets) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = db.rawQuery("SELECT DISTINCT day FROM sample WHERE ring=? AND day BETWEEN ? AND ?",
                new String[]{ring, today.minusDays(1).toString(), today.toString()})) {
            if ((targets & HEALTH) != 0) {
                // Samples may have changed while this destination was paused. Renew existing work so
                // it is retried from the whole day and cannot be acknowledged by a previous job.
                db.execSQL("INSERT OR REPLACE INTO export_queue(ring,day,target) "
                        + "SELECT ring,day,target FROM export_queue WHERE ring=? AND target=?",
                        new Object[]{ring, HEALTH});
            }
            while (c.moveToNext()) {
                String day = c.getString(0);
                if ((targets & HEALTH) != 0) mark(db, ring, day, HEALTH);
                if ((targets & INTERVALS) != 0) mark(db, ring, day, INTERVALS);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static final class Pending {
        final long revision;
        final LocalDate day;

        final int written;

        Pending(long revision, LocalDate day, int written) {
            this.revision = revision;
            this.day = day;
            this.written = written;
        }
    }

    List<Pending> pending(String ring, int target, String afterDay, int limit) {
        List<Pending> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT revision,day,written FROM export_queue WHERE ring=? AND target=? AND day>? ORDER BY day LIMIT ?",
                new String[]{ring, String.valueOf(target), afterDay, String.valueOf(limit)})) {
            while (c.moveToNext()) result.add(new Pending(c.getLong(0), LocalDate.parse(c.getString(1)), c.getInt(2)));
        }
        return result;
    }

    void recordWritten(Pending pending, int metrics) {
        getWritableDatabase().execSQL("UPDATE export_queue SET written=written | ? WHERE revision=?",
                new Object[]{metrics, pending.revision});
    }

    void acknowledge(Pending pending) {
        getWritableDatabase().delete("export_queue", "revision=?", new String[]{String.valueOf(pending.revision)});
    }

    long nextHealthVersion() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long version = System.currentTimeMillis();
            try (Cursor c = db.rawQuery("SELECT version FROM health_version WHERE id=1", null)) {
                if (c.moveToFirst()) version = Math.max(version, c.getLong(0) + 1);
            }
            db.execSQL("INSERT OR REPLACE INTO health_version(id,version) VALUES(1,?)", new Object[]{version});
            db.setTransactionSuccessful();
            return version;
        } finally {
            db.endTransaction();
        }
    }

    DayLog read(String ring, LocalDate day) {
        List<Sample> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT metric,start,end,value FROM sample WHERE ring=? AND day=? ORDER BY start",
                new String[]{ring, day.toString()})) {
            while (c.moveToNext()) {
                String metric = c.getString(0);
                result.add(new Sample(metric, c.getLong(1), c.getLong(2), c.getDouble(3),
                        metric.equals(Sample.SLEEP) ? day : null));
            }
        }
        return new DayLog(day, result);
    }

    List<DayLog> readRange(String ring, LocalDate start, LocalDate end) {
        java.util.Map<LocalDate, List<Sample>> grouped = new java.util.LinkedHashMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            grouped.put(d, new ArrayList<>());
        }
        if (ring != null && !ring.isEmpty()) {
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT metric,start,end,value,day FROM sample WHERE ring=? AND day BETWEEN ? AND ? ORDER BY day,start",
                    new String[]{ring, start.toString(), end.toString()})) {
                while (c.moveToNext()) {
                    String metric = c.getString(0);
                    LocalDate day = LocalDate.parse(c.getString(4));
                    List<Sample> list = grouped.get(day);
                    if (list != null) {
                        list.add(new Sample(metric, c.getLong(1), c.getLong(2), c.getDouble(3),
                                metric.equals(Sample.SLEEP) ? day : null));
                    }
                }
            }
        }
        List<DayLog> result = new ArrayList<>(grouped.size());
        for (java.util.Map.Entry<LocalDate, List<Sample>> e : grouped.entrySet()) {
            result.add(new DayLog(e.getKey(), e.getValue()));
        }
        return result;
    }

    List<Sample> heartRate(String ring, long start, long end) {
        List<Sample> result = new ArrayList<>();
        try (Cursor c = dbRead(ring, start, end)) {
            while (c.moveToNext()) result.add(new Sample(Sample.HEART_RATE,
                    c.getLong(0), c.getLong(0), c.getDouble(1)));
        }
        return result;
    }
    public long countAllSamples() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM sample", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    public Long latestSample(String ring, String metric) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT MAX(start) FROM sample WHERE ring=? AND metric=?",
                new String[]{ring, metric})) {
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : null;
        }
    }
    public Sample latestSampleRecord(String ring, String metric, long before) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start,end,value FROM sample WHERE ring=? AND metric=? AND start<=? ORDER BY start DESC LIMIT 1",
                new String[]{ring, metric, String.valueOf(before)})) {
            return c.moveToFirst() ? new Sample(metric, c.getLong(0), c.getLong(1), c.getDouble(2)) : null;
        }
    }
    private Cursor dbRead(String ring, long start, long end) {
        return getReadableDatabase().rawQuery("SELECT start,value FROM sample WHERE ring=? AND metric=? "
                + "AND start>=? AND start<=? ORDER BY start", new String[]{ring, Sample.HEART_RATE,
                String.valueOf(start), String.valueOf(end)});
    }

    JSONObject wellness(String ring, LocalDate date) throws JSONException {
        SQLiteDatabase db = getReadableDatabase();
        db.beginTransactionNonExclusive();
        try {
            DayLog day = read(ring, date);
            List<Sample> sleep = day.get(Sample.SLEEP);
            Double sleepHR = sleep.isEmpty() ? null : day.sleepingHeartRate(
                    heartDuring(sleep.get(0).startMillis, sleep.get(sleep.size() - 1).endMillis, ring));
            db.setTransactionSuccessful();
            return Intervals.wellness(day, sleepHR);
        } finally {
            db.endTransaction();
        }
    }

    List<Sample> heartDuring(long start, long end, String ring) {
        List<Sample> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start,value FROM sample WHERE ring=? AND metric=? AND start>=? AND start<? ORDER BY start",
                new String[]{ring, Sample.HEART_RATE, String.valueOf(start), String.valueOf(end)})) {
            while (c.moveToNext()) result.add(new Sample(Sample.HEART_RATE, c.getLong(0), c.getLong(0), c.getDouble(1)));
        }
        return result;
    }
}
