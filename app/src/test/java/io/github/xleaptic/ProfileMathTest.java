package io.github.xleaptic;

import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProfileMathTest {
    @Test public void ageUsesBirthdayRatherThanBirthYear() {
        assertEquals(26, ProfileMath.age(LocalDate.of(1999, 12, 8), LocalDate.of(2026, 12, 7)));
        assertEquals(27, ProfileMath.age(LocalDate.of(1999, 12, 7), LocalDate.of(2026, 12, 7)));
    }
    @Test(expected = IllegalArgumentException.class) public void futureBirthDateIsRejected() {
        ProfileMath.age(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 7));
    }
}
