package nay.amethyst.check;

import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerEnumName;
import org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotInfo;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.PlaceAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChestStealerCheckTest {
    private final ChestStealerCheck check = new ChestStealerCheck();

    private static ItemStackRequestSlotInfo slot(ContainerEnumName type) {
        return new ItemStackRequestSlotInfo(type, 0, 34, new FullContainerName(type, null));
    }

    @Test
    void distinguishesWithdrawalsFromDepositsAndRearrangingItems() {
        var chest = slot(ContainerEnumName.LEVEL_ENTITY_CONTAINER);
        var inventory = slot(ContainerEnumName.INVENTORY_CONTAINER);
        var cursor = slot(ContainerEnumName.CURSOR_CONTAINER);
        var take = new TakeAction(3, chest, cursor);
        var place = new PlaceAction(3, cursor, inventory);
        assertSame(take, ChestStealerCheck.withdrawal(new ItemStackRequestAction[]{take, place}));
        assertNull(ChestStealerCheck.withdrawal(new ItemStackRequestAction[]{take, take}));
        assertNull(ChestStealerCheck.withdrawal(new ItemStackRequestAction[]{new TakeAction(1, inventory, chest)}));
        assertNull(ChestStealerCheck.withdrawal(new ItemStackRequestAction[]{new TakeAction(1, inventory, cursor)}));
        assertNull(ChestStealerCheck.withdrawal(new ItemStackRequestAction[]{take}));
    }

    @Test
    void rejectsBunchedInputsDuplicatesAndRepeatedSlots() {
        check.openContainer(true, 0);
        for (int i = 0; i < 16; i++) {
            assertFalse(check.observe(i * 1_000L, i, i, i).observed());
        }
        check.openContainer(true, 0);
        for (int i = 0; i < 10; i++) {
            assertFalse(check.observe(i * 90_000_000L, i * 2L, i, 1).observed());
        }
        check.openContainer(true, 0);
        for (int i = 0; i < 10; i++) {
            assertFalse(check.observe(i * 90_000_000L, i * 2L, 1, i).observed());
        }
    }

    @Test
    void samplesOnlyWithinOneStorageSession() {
        check.openContainer(false, 0);
        assertFalse(check.observe(0, 0, 0, 0).observed());
        check.openContainer(true, 0);
        for (int i = 0; i < 8; i++) {
            assertFalse(check.observe(i * 90_000_000L, i * 2L, i, i).observed());
        }
        check.closeContainer();
        check.openContainer(true, 720_000_000L);
        for (int i = 8; i < 16; i++) {
            assertFalse(check.observe(i * 90_000_000L, i * 2L, i, i).observed());
        }
        assertTrue(check.observe(1_440_000_000L, 32, 16, 16).observed());
    }
}
