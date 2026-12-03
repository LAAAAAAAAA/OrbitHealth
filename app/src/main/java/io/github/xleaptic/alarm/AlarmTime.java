package io.github.xleaptic.alarm;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

final class AlarmTime {
    private AlarmTime() {}

    static ZonedDateTime next(int hour, int minute, int weekMask, LocalDate once, ZonedDateTime now) {
        LocalTime time = LocalTime.of(hour, minute);
        if (once != null) {
            ZonedDateTime target = once.atTime(time).atZone(now.getZone());
            return target.isAfter(now) ? target : null;
        }
        for (int i = 0; i <= 7; i++) {
            LocalDate day = now.toLocalDate().plusDays(i);
            int bit = 1 << (day.getDayOfWeek().getValue() - 1);
            if (weekMask != 0 && (weekMask & bit) == 0) continue;
            ZonedDateTime target = day.atTime(time).atZone(now.getZone());
            if (target.isAfter(now)) return target;
        }
        throw new IllegalArgumentException("无有效的重复日期");
    }
}
