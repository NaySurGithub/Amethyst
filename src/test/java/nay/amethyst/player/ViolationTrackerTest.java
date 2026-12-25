package nay.amethyst.player;

import org.junit.jupiter.api.Test;

import static nay.amethyst.check.CheckType.FLY_A;
import static nay.amethyst.check.CheckType.TIMER;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ViolationTrackerTest {
    @Test
    void decayPreservesFractionalLevelsAndClearsExhaustedChecks() {
        ViolationTracker tracker = new ViolationTracker();
        tracker.add(TIMER, 0.5);
        assertEquals(1.5, tracker.add(TIMER, 1));
        tracker.add(FLY_A, 0.5);
        tracker.decay(1, 10);
        tracker.decay(10, 10);
        assertEquals(1.5, tracker.level(TIMER));
        tracker.decay(11, 10);
        assertEquals(0.5, tracker.level(TIMER));
        assertEquals(0, tracker.level(FLY_A));
        tracker.add(FLY_A, 1);
        tracker.clear(FLY_A);
        assertEquals(0.5, tracker.level(TIMER));
        tracker.clear();
        assertEquals(0, tracker.level(TIMER));
    }
}
