package io.github.xleaptic;

import java.time.LocalDate;
import java.time.Period;

final class ProfileMath {
    private ProfileMath() { }

    static int age(LocalDate birth, LocalDate today) {
        if (birth == null || birth.isAfter(today)) throw new IllegalArgumentException("出生日期不能晚于今天");
        int age = Period.between(birth, today).getYears();
        if (age < 1 || age > 120) throw new IllegalArgumentException("请确认出生日期，年龄应在 1–120 岁之间");
        return age;
    }
}
