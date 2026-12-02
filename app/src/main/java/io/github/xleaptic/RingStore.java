package io.github.xleaptic;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

final class RingStore extends SQLiteOpenHelper {
    RingStore(Context context) { super(context, "ring.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sample(ring TEXT, metric TEXT, start INTEGER, end INTEGER, "
                + "value REAL, day TEXT, PRIMARY KEY(ring,metric,start))");
        db.execSQL("CREATE INDEX sample_day ON sample(ring,day,start)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("未知数据库版本 " + oldVersion);
    }

    void save(String ring, List<Sample> samples, ZoneId zone) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (SQLiteStatement insert = db.compileStatement("INSERT OR REPLACE INTO sample VALUES(?,?,?,?,?,?)")) {
            for (Sample s : samples) {
                LocalDate day = s.wakeDate != null ? s.wakeDate
                        : Instant.ofEpochMilli(s.startMillis).atZone(zone).toLocalDate();
                insert.bindString(1, ring);
                insert.bindString(2, s.metric);
                insert.bindLong(3, s.startMillis);
                insert.bindLong(4, s.endMillis);
                insert.bindDouble(5, s.value);
                insert.bindString(6, day.toString());
                insert.executeInsert();
            }
            db.setTransactionSuccessful();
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
