package nay.amethyst.check;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class FastUseCheckTest {
    private final FastUseCheck check = new FastUseCheck();

    private void start(int duration) {
        check.start("food", 1, 42, duration, 10, 100, 0);
    }

    private String finish(int ticks, int millis) {
        return check.consumed("food", 1, 42, 10 + ticks, 100 + ticks, millis * 1_000_000L);
    }

    @Test
    void usesTheActualDurationAndRequiresBothClocksToBeEarly() {
        start(17);
        assertNull(finish(17, 850));
        start(31);
        assertNull(finish(29, 600));
        start(31);
        assertNull(finish(9, 1550));
        start(31);
        assertNotNull(finish(17, 850));
        assertNull(finish(17, 850));
    }

    @Test
    void ignoresUnmatchedUsesInterruptionsAndMissingInputs() {
        start(31);
        check.reset();
        assertNull(finish(3, 150));
        start(31);
        assertNull(check.consumed("food", 1, 43, 13, 103, 150_000_000L));
        start(31);
        assertNull(check.consumed("food", 2, 42, 13, 103, 150_000_000L));
        start(31);
        assertNull(check.consumed("food", 1, 42, 13, 106, 150_000_000L));
        start(0);
        assertNull(finish(3, 150));
    }
}
