package nay.amethyst.check;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NoFallCheckTest {
    private final NoFallCheck check = new NoFallCheck();

    @Test
    void waitsForBothInputAndTimeBeforeJudgingDamage() {
        check.startObservation(6, 2, 10, 10, 0);
        check.observeFall(false, 6);
        assertNull(check.validate(12, 12, 750_000_000L));
        check.observeDamage(2);
        assertNull(check.validate(15, 15, 800_000_000L));
        assertNull(landing(false));
    }

    @Test
    void cancelledFallAndGraceClearSuspicion() {
        assertNull(landing(false));
        assertNull(landing(true));
        assertNull(landing(false));
        check.clear();
        assertNull(landing(false));
        assertEquals(new NoFallCheck.Result(6, 2, 0), landing(false));
        assertNull(check.validate(20, 20, 900_000_000L));
    }

    private NoFallCheck.Result landing(boolean cancelled) {
        check.startObservation(6, 2, 10, 10, 0);
        check.observeFall(cancelled, 6);
        assertNull(check.validate(13, 13, 749_999_999L));
        return check.validate(14, 14, 750_000_000L);
    }
}
