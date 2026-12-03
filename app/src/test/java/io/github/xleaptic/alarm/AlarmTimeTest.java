package io.github.xleaptic.alarm;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import org.junit.Test;

public class AlarmTimeTest {
    private final ZonedDateTime monday = ZonedDateTime.parse("2026-12-07T08:30:00+08:00[Asia/Shanghai]");

    @Test public void repeatedAlarmMovesPastTheOccurrenceJustDelivered() {
        assertEquals(monday.plusWeeks(1), AlarmTime.next(8,30,1,null,monday));
        assertEquals(monday.plusDays(1), AlarmTime.next(8,30,31,null,monday));
        assertEquals(monday.plusDays(6), AlarmTime.next(8,30,64,null,monday));
    }

    @Test public void oneTimeAlarmRemembersItsDateAcrossRestart() {
        assertEquals(monday.plusDays(1), AlarmTime.next(8,30,0,null,monday));
        assertNull(AlarmTime.next(7,0,0,LocalDate.of(2026,12,7),monday));
        assertEquals(monday.plusMinutes(1), AlarmTime.next(8,31,0,monday.toLocalDate(),monday));
    }
}
