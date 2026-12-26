package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseTriggerType;
import org.junit.jupiter.api.Test;

import static org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseTriggerType.*;
import static org.junit.jupiter.api.Assertions.*;

class FastPlaceCheckTest {
    private static final Vector3i TARGET = Vector3i.from(0, 64, 0);
    private static final String STONE = "minecraft:stone";
    private final FastPlaceCheck check = new FastPlaceCheck();

    private FastPlaceCheck.EarlyPlacement place(ItemUseTriggerType trigger, int input, long millis, boolean sneak) {
        check.target(TARGET, trigger);
        var result = check.inspect(TARGET, TARGET.add(input, 1, 0), STONE, input, millis * 1_000_000L, sneak);
        check.confirm(STONE);
        return result;
    }

    private FastPlaceCheck.EarlyPlacement repeat(int input, long millis) {
        return place(SIMULATION_TICK, input, millis, false);
    }

    @Test
    void firstEarlyRepeatIsRejectedAndDoesNotRestartTheClock() {
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNotNull(repeat(2, 50));
        assertNotNull(repeat(4, 199));
        assertNull(repeat(5, 200));
        assertNotNull(repeat(6, 250));
    }

    @Test
    void speedControlsHeldPlacementIntervalInSurvival() {
        assertEquals(200, FastPlaceCheck.repeatMillis(0, false));
        assertEquals(180, FastPlaceCheck.repeatMillis(4.3, false));
        assertEquals(160, FastPlaceCheck.repeatMillis(5.61, false));
        assertEquals(150, FastPlaceCheck.repeatMillis(6, false));
        assertEquals(100, FastPlaceCheck.repeatMillis(12, false));
        assertEquals(300, FastPlaceCheck.repeatMillis(1, true));
        check.movement(0.3);
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNotNull(repeat(3, 140));
        assertNull(repeat(4, 150));
        assertNotNull(place(SIMULATION_TICK, 9, 400, true));
        assertNull(place(SIMULATION_TICK, 10, 450, true));
    }

    @Test
    void separatePressesCannotRestartTheTimerOrEarnViolations() {
        for (int i = 0; i < 13; i++) {
            var early = place(PLAYER_INPUT, 1 + i, 50L * i, false);
            if (i % 4 == 0) {
                assertNull(early);
            } else {
                assertNotNull(early);
                assertFalse(early.flag());
                assertEquals(PLAYER_INPUT, early.trigger());
                assertEquals(200, early.delayMs());
            }
        }
        assertEquals(new FastPlaceCheck.Stats(13, 0, 4, 9), check.stats());
    }

    @Test
    void mixedTriggersShareOneConfirmedPlacementButOnlyEarlyHoldsFlag() {
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertTrue(repeat(2, 50).flag());
        assertFalse(place(PLAYER_INPUT, 3, 100, false).flag());
        assertNull(repeat(5, 200));
        assertFalse(place(PLAYER_INPUT, 6, 250, false).flag());
        assertNull(place(PLAYER_INPUT, 9, 400, false));
        assertEquals(new FastPlaceCheck.Stats(4, 2, 3, 3), check.stats());
    }

    @Test
    void separateClicksRespectLagAndDoNotSpendHeldCatchUpCredit() {
        check.movement(0.2);
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNull(repeat(21, 1000));
        assertNotNull(place(PLAYER_INPUT, 22, 1050, false));
        assertNull(place(PLAYER_INPUT, 25, 1050, false));
        assertNull(place(PLAYER_INPUT, 26, 1250, false));
        check.reset();
        assertNull(place(PLAYER_INPUT, 27, 1300, false));
        assertEquals(1, check.stats().denied());
    }

    @Test
    void packetBatchesAndSparseInputsEachHaveAnIndependentClock() {
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNull(repeat(5, 0));
        assertNull(repeat(9, 0));
        assertNull(repeat(10, 205));
        assertNotNull(repeat(11, 255));
    }

    @Test
    void fractionalTickDoesNotRoundDownOnEveryRepeat() {
        check.movement(0.2);
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNull(repeat(4, 0)); // 180ms can span just three input boundaries.
        assertNotNull(repeat(7, 0)); // Two intervals require 360ms.
        assertNull(repeat(8, 0));
        assertNull(repeat(11, 0));
        assertNull(repeat(15, 0));
    }

    @Test
    void movingCatchUpIsBoundedAndStandingStillDoesNotAccumulateCredit() {
        check.movement(0.2);
        assertNull(place(PLAYER_INPUT, 1, 0, false));
        assertNull(repeat(21, 1000));
        assertNull(repeat(22, 1050));
        assertNotNull(repeat(23, 1100));
        check.movement(0);
        assertNull(repeat(41, 2000));
        assertNotNull(repeat(42, 2050));
    }

    @Test
    void requiresMatchingTransactionAndConfirmedWorldChange() {
        var pos = TARGET.add(0, 1, 0);
        check.target(TARGET, PLAYER_INPUT);
        assertNull(check.inspect(TARGET, pos, STONE, 1, 0, false));
        check.confirm("minecraft:air");
        assertNull(repeat(2, 50));
        check.target(TARGET, SIMULATION_TICK);
        assertNull(check.inspect(pos, TARGET, STONE, 3, 100_000_000L, false));
        assertNotNull(check.inspect(TARGET, pos, STONE, 3, 100_000_000L, false));
        assertNull(check.inspect(TARGET, pos, STONE, 3, 100_000_000L, false));
        check.reset();
        assertNull(repeat(4, 150));
    }
}
