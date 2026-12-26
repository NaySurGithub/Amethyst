package nay.amethyst.network;

import nay.amethyst.player.BlockBreakProgress;
import org.cloudburstmc.math.vector.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockBreakTimingTest {
    private static final String DIRT = "minecraft:dirt";

    @Test
    void adjacentDirtBlocksAtFourteenInputIntervalsAreLegitimate() {
        var progress = new BlockBreakProgress();
        long duration = BlockPacketProcessor.breakNanos(DIRT, 0.6, 0.9);
        assertEquals(750_000_000L, duration);
        for (int i = 0; i < 2; i++) {
            var pos = Vector3i.from(i, 60, 12);
            progress.beginInput();
            progress.start(pos, DIRT, 0, i * 15L, duration);
            progress.beginInput();
            progress.predict(pos, DIRT, 0, i * 15L + 14, duration);
            var completion = progress.consume(pos, DIRT);
            assertEquals(700_000_000L, completion.elapsed());
            assertFalse(completion.tooEarly(75));
        }
    }

    @Test
    void keepsToolAndAirModifiersAndDoesNotCorrectHardnessTwice() {
        assertEquals(375_000_000L, BlockPacketProcessor.breakNanos(DIRT, 0.6, 0.45));
        assertEquals(3_750_000_000L, BlockPacketProcessor.breakNanos(DIRT, 0.6, 4.5));
        assertEquals(750_000_000L, BlockPacketProcessor.breakNanos(DIRT, 0.5, 0.75));
        assertEquals(750_000_000L, BlockPacketProcessor.breakNanos("minecraft:packed_ice", 0.5, 0.75));
        assertEquals(900_000_000L, BlockPacketProcessor.breakNanos("minecraft:grass_block", 0.6, 0.9));
    }
}
