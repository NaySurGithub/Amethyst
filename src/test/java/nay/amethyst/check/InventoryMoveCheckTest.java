package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerEnumName;
import org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotInfo;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryMoveCheckTest {
    private static final long TICK = 50_000_000L;
    private static final Vector2f FORWARD = Vector2f.from(0, 1);
    private final InventoryMoveCheck check = new InventoryMoveCheck();

    private ItemStackRequest transfer(int id) {
        var type = ContainerEnumName.INVENTORY_CONTAINER;
        var source = new ItemStackRequestSlotInfo(type, 1, 13, new FullContainerName(type, null));
        var cursor = ContainerEnumName.CURSOR_CONTAINER;
        var dest = new ItemStackRequestSlotInfo(cursor, 0, 0, new FullContainerName(cursor, null));
        return new ItemStackRequest(id, new ItemStackRequestAction[]{new TakeAction(1, source, dest)}, new String[0]);
    }

    private boolean move(int tick) {
        return check.movement(tick, tick * TICK, FORWARD, false, 0.075, 750, 2);
    }

    @Test
    void requiresTwoSeparateTransfersBetweenContinuousInputs() {
        check.confirmScreen(check.openScreen());
        assertFalse(move(1));
        check.request(List.of(transfer(1)), TICK + 1);
        assertFalse(move(2));
        check.request(List.of(transfer(2)), 2 * TICK + 1);
        assertTrue(move(3));
        assertFalse(move(4));
    }

    @Test
    void retransmittingOneTransferCannotBuildAStreak() {
        check.confirmScreen(check.openScreen());
        for (int i = 1; i < 6; i++) {
            assertFalse(move(i));
            check.request(List.of(transfer(1)), i * TICK + 1);
        }
    }

    @Test
    void staleAcknowledgmentCannotReopenClosedScreen() {
        long token = check.openScreen();
        check.reset();
        check.confirmScreen(token);
        for (int i = 1; i < 6; i++) {
            assertFalse(move(i));
            check.request(List.of(transfer(i)), i * TICK + 1);
        }
    }

    @Test
    void ignoresBatchesDriftGraceAndCatchUpBursts() {
        check.confirmScreen(check.openScreen());
        assertFalse(move(1));
        check.request(List.of(transfer(1)), TICK + 1);
        assertFalse(move(2));
        check.request(List.of(transfer(2), transfer(3)), 2 * TICK + 1);
        assertFalse(move(3));
        check.request(List.of(transfer(4)), 3 * TICK + 1);
        assertFalse(check.movement(4, 4 * TICK, Vector2f.from(0, 0.05f), false, 0.075, 750, 2));
        assertFalse(move(5));
        check.request(List.of(transfer(5)), 5 * TICK + 1);
        assertFalse(check.movement(6, 6 * TICK, FORWARD, true, 0.075, 750, 2));
        for (int i = 7; i < 14; i++) {
            assertFalse(check.movement(i, 7 * TICK + i, FORWARD, false, 0.075, 750, 2));
            check.request(List.of(transfer(i)), 7 * TICK + i);
        }
    }
}
