package nay.amethyst.check;

import org.junit.jupiter.api.Test;

import static nay.amethyst.check.TimerCheck.Decision.CONTINUE;
import static nay.amethyst.check.TimerCheck.Decision.FLAG;
import static nay.amethyst.check.TimerCheck.Decision.RESET_CLOCK;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TimerCheckTest {
    @Test
    void graceRestartsWarmupAndOnlySustainedLeadFlags() {
        TimerCheck check = new TimerCheck();
        long ahead = 51_000_000L;
        assertEquals(RESET_CLOCK, check.inspect(ahead, true, 1, 50, 16));
        assertEquals(RESET_CLOCK, check.inspect(ahead, false, 1, 50, 16));
        assertEquals(CONTINUE, check.inspect(ahead, false, 1, 50, 16));
        assertEquals(CONTINUE, check.inspect(50_000_000L, false, 1, 50, 16));
        assertEquals(CONTINUE, check.inspect(ahead, false, 1, 50, 16));
        assertEquals(FLAG, check.inspect(ahead, false, 1, 50, 16));
        assertEquals(CONTINUE, check.inspect(ahead, false, 1, 50, 16));
        check.reset();
        assertEquals(RESET_CLOCK, check.inspect(ahead, false, 1, 50, 16));
        assertEquals(CONTINUE, check.inspect(ahead, false, 1, 50, 16));
    }
}
