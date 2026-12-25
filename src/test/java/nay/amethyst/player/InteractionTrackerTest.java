package nay.amethyst.player;

import nay.amethyst.check.CheckType;
import org.junit.jupiter.api.Test;

import static nay.amethyst.check.CheckType.AUTOCLICKER_A;
import static nay.amethyst.check.CheckType.AUTO_TOTEM_A;
import static nay.amethyst.check.CheckType.CHEST_STEALER_A;
import static nay.amethyst.check.CheckType.FAST_USE_A;
import static nay.amethyst.check.CheckType.INV_MOVE_A;
import static nay.amethyst.check.CheckType.SCAFFOLD_A;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class InteractionTrackerTest {
    private static final long SECOND = 1_000_000_000L;
    private final ViolationTracker violations = new ViolationTracker();
    private final InteractionTracker checks = new InteractionTracker(violations);

    @Test
    void completedWindowsFlagIndependentlyEvenOnTheSameInput() {
        for (CheckType check : new CheckType[]{AUTOCLICKER_A, INV_MOVE_A, CHEST_STEALER_A}) {
            var flag = checks.record(check, "window", 60, 3 * SECOND);
            assertEquals(1, flag.level());
            assertEquals("window", flag.detail());
            assertEquals(1, violations.level(check));
            assertNull(checks.record(check, "duplicate", 60, 3 * SECOND));
            assertNull(checks.record(check, "cooldown", 61, 3 * SECOND + 50_000_000));
            assertEquals(2, checks.record(check, "next", 120, 6 * SECOND).level());
            assertEquals(2, checks.snapshot().get(check).flags());
        }
    }

    @Test
    void repeatedTotemAndConsumptionSamplesProduceOneFlagPerPair() {
        for (CheckType check : new CheckType[]{AUTO_TOTEM_A, FAST_USE_A}) {
            assertNull(checks.record(check, "first", 1, 0));
            assertEquals(0, violations.level(check));
            assertNull(checks.record(check, "duplicate", 1, 100_000_000));
            assertEquals(1, checks.record(check, "second", 41, 2 * SECOND).level());
            assertNull(checks.record(check, "third", 81, 4 * SECOND));
            assertEquals(1, violations.level(check));
        }
    }

    @Test
    void placementNeedsThreeDistinctInputsAndDiscardsOldEvidence() {
        assertNull(checks.record(SCAFFOLD_A, "old", 0, 0));
        assertNull(checks.record(SCAFFOLD_A, "one", 60, 3 * SECOND));
        assertNull(checks.record(SCAFFOLD_A, "batched", 61, 3 * SECOND + 1));
        assertNull(checks.record(SCAFFOLD_A, "two", 70, 3 * SECOND + SECOND / 2));
        assertEquals(1, checks.record(SCAFFOLD_A, "three", 80, 4 * SECOND).level());
        assertEquals(1, violations.level(SCAFFOLD_A));
    }

    @Test
    void graceAndExpiryPreventUnrelatedEventsFromCombining() {
        assertNull(checks.record(AUTO_TOTEM_A, "old", 10, 0));
        assertNull(checks.record(AUTO_TOTEM_A, "recent", 630, 31 * SECOND));
        assertNull(checks.record(FAST_USE_A, "first", 630, 31 * SECOND));
        checks.resetPending();
        assertNull(checks.record(AUTO_TOTEM_A, "fresh", 10, 32 * SECOND));
        assertNull(checks.record(FAST_USE_A, "fresh", 10, 32 * SECOND));
        assertNull(checks.record(FAST_USE_A, "late", 330, 48 * SECOND));
        assertEquals(0, violations.level(FAST_USE_A));
        assertEquals(0, violations.level(AUTO_TOTEM_A));
    }
}
