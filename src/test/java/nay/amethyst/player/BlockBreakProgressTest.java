package nay.amethyst.player;

import org.cloudburstmc.math.vector.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockBreakProgressTest {
    private static final Vector3i POS = Vector3i.from(5, 65, 5);
    private static final String STONE = "minecraft:stone";
    private static final long SECOND = 1_000_000_000L;
    private final BlockBreakProgress progress = new BlockBreakProgress();

    @Test
    void sameInputCannotSupplyExtraMiningTicks() {
        for (int i = 0; i < 10; i++) progress.advance(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 1, SECOND);
        assertTrue(progress.consume(POS, STONE).tooEarly(75));
        assertNull(progress.consume(POS, STONE));
    }

    @Test
    void networkBatchesAndSparseActionsHaveIndependentClocks() {
        progress.advance(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 21, SECOND);
        assertFalse(progress.consume(POS, STONE).tooEarly(75));
        progress.advance(POS, STONE, 0, 22, SECOND);
        progress.predict(POS, STONE, SECOND, 23, SECOND);
        assertFalse(progress.consume(POS, STONE).tooEarly(75));
    }

    @Test
    void replacingABlockDoesNotCarryProgressAcrossTypes() {
        progress.advance(POS, STONE, 0, 1, SECOND);
        progress.advance(POS, "minecraft:dirt", SECOND, 21, SECOND);
        progress.predict(POS, "minecraft:dirt", SECOND, 21, SECOND);
        assertNull(progress.consume(POS, STONE));
        assertTrue(progress.consume(POS, "minecraft:dirt").tooEarly(75));
    }

    @Test
    void allowsInstantMiningAndFasterTools() {
        progress.predict(POS, STONE, 0, 1, 50_000_000L);
        assertFalse(progress.consume(POS, STONE).tooEarly(0));
        progress.advance(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 5, 250_000_000L);
        assertFalse(progress.consume(POS, STONE).tooEarly(75));
    }

    @Test
    void predictionBelongsOnlyToThePacketThatTriggeredTheBreak() {
        progress.advance(POS, STONE, 0, 1, SECOND);
        progress.abort();
        progress.predict(POS, STONE, SECOND, 21, SECOND);
        assertFalse(progress.consume(POS, STONE).started());
        progress.predict(POS, STONE, SECOND, 22, SECOND);
        progress.beginInput();
        assertNull(progress.consume(POS, STONE));
    }

    @Test
    void rejectedPredictionCanFinishWithoutRestartingOrReportingTwice() {
        String ice = "minecraft:packed_ice";
        long duration = 750_000_000L;
        progress.start(POS, ice, 0, 1, duration);
        for (int input = 2; input <= 14; input++) {
            progress.beginInput();
            progress.advance(POS, ice, 0, input, duration);
            progress.predict(POS, ice, 0, input, duration);
            var completion = progress.consume(POS, ice);
            assertTrue(completion.tooEarly(75));
            assertEquals(input == 2, progress.reject(completion));
        }
        progress.beginInput();
        progress.predict(POS, ice, 0, 15, duration);
        assertFalse(progress.consume(POS, ice).tooEarly(75));
        progress.beginInput();
        progress.predict(POS, ice, 0, 16, duration);
        assertTrue(progress.consume(POS, ice).tooEarly(75));
    }

    @Test
    void unseenStartCancelsWithoutAccusing() {
        progress.advance(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 1, SECOND);
        var completion = progress.consume(POS, STONE);
        assertTrue(completion.tooEarly(75));
        assertFalse(progress.reject(completion));
    }

    @Test
    void rejectionCannotOverwriteTheNextActionInTheSamePacket() {
        var next = POS.add(1, 0, 0);
        progress.start(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 3, SECOND);
        progress.start(next, STONE, 0, 3, SECOND);
        assertTrue(progress.reject(progress.consume(POS, STONE)));
        progress.beginInput();
        progress.predict(next, STONE, 0, 4, SECOND);
        var completion = progress.consume(next, STONE);
        assertTrue(completion.started());
        assertEquals(1, completion.inputs());
        assertTrue(progress.reject(completion));
        progress.abort();
        progress.predict(next, STONE, 0, 30, SECOND);
        assertFalse(progress.consume(next, STONE).started());
    }

    @Test
    void samePacketContinuationKeepsRejectedWorkUntilTheWorldChanges() {
        progress.start(POS, STONE, 0, 1, SECOND);
        progress.predict(POS, STONE, 0, 5, SECOND);
        progress.advance(POS, STONE, 0, 5, SECOND);
        assertTrue(progress.reject(progress.consume(POS, STONE)));
        progress.beginInput();
        progress.discardAt(POS.add(1, 0, 0));
        progress.predict(POS, STONE, 0, 10, SECOND);
        var retry = progress.consume(POS, STONE);
        assertEquals(9, retry.inputs());
        assertFalse(progress.reject(retry));
        progress.discardAt(POS);
        progress.beginInput();
        progress.predict(POS, STONE, 0, 21, SECOND);
        assertTrue(progress.consume(POS, STONE).tooEarly(75));
    }
}
