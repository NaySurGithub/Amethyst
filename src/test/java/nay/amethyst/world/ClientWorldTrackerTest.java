package nay.amethyst.world;

import org.junit.jupiter.api.Test;
import org.powernukkitx.math.Vector3;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ClientWorldTrackerTest {
    private static final BlockFrame AIR = block("minecraft:air");
    private static final BlockFrame ICE = block("minecraft:packed_ice");
    private static final BlockFrame DIRT = block("minecraft:dirt");

    private final ClientWorldTracker world = new ClientWorldTracker();

    private static BlockFrame block(String id) {
        return new BlockFrame(id, 0.6, false, false, false, 0, Vector3.ZERO, 0, List.of(), null, 0, -1);
    }

    @Test
    void delayedReplyCannotRestoreAJustBrokenFloorEvenWithAnotherUpdatePending() {
        world.queue(1, 70, 2, 0, ICE);
        var old = world.drainQueuedUpdates();
        world.applyLocal(1, 70, 2, 0, AIR);
        world.drainAcknowledgedChanges();
        world.queue(1, 70, 2, 0, DIRT, ICE);
        var next = world.drainQueuedUpdates();
        long revision = world.revision();
        world.acknowledge(old);
        assertEquals(revision, world.revision());
        assertTrue(world.drainAcknowledgedChanges().isEmpty());
        assertSame(AIR, world.resolve(1, 70, 2, 0, DIRT));
        world.acknowledge(next);
        assertSame(DIRT, world.resolve(1, 70, 2, 0, AIR));
    }

    @Test
    void oldAirReplyCannotEraseNewSupport() {
        world.queue(1, 70, 2, 0, AIR);
        var old = world.drainQueuedUpdates();
        world.applyLocal(1, 70, 2, 0, DIRT);
        world.acknowledge(old);
        assertSame(DIRT, world.resolve(1, 70, 2, 0, AIR));
    }

    @Test
    void multipleLocalEditsOnlyRequireOneReadOfTheFinalState() {
        world.recordLocalEdit(1, 70, 2);
        world.recordLocalEdit(1, 70, 2);
        world.recordLocalEdit(1, 69, 2);
        assertEquals(2, world.drainLocalEdits().size());
        assertTrue(world.drainLocalEdits().isEmpty());
        world.recordLocalEdit(1, 70, 2);
        world.clear();
        assertTrue(world.drainLocalEdits().isEmpty());
    }

    @Test
    void ordinaryUpdatesStillApplyInOrder() {
        world.queue(1, 70, 2, 0, ICE, AIR);
        var first = world.drainQueuedUpdates();
        world.queue(1, 70, 2, 0, DIRT);
        var second = world.drainQueuedUpdates();
        world.acknowledge(first);
        assertSame(ICE, world.resolve(1, 70, 2, 0, DIRT));
        world.acknowledge(second);
        assertSame(DIRT, world.resolve(1, 70, 2, 0, AIR));
    }
}
