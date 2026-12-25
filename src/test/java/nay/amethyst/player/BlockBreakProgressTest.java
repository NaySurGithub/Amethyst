package nay.amethyst.player;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockBreakProgressTest {
    @Test
    void abortKeepsRecentAttemptsButClearDropsThem() {
        BlockBreakProgress progress = new BlockBreakProgress();
        for (int i = 1; i < 8; i++) {
            assertFalse(progress.registerEarlyBreak(i));
            progress.abort();
        }
        assertTrue(progress.registerEarlyBreak(8));
        assertFalse(progress.registerEarlyBreak(9));
        progress.clear();
        for (int i = 10; i < 17; i++) {
            assertFalse(progress.registerEarlyBreak(i));
        }
        assertFalse(progress.registerEarlyBreak(6_000_000_000L));
    }
}
