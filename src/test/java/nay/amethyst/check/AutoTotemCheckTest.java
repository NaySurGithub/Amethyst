package nay.amethyst.check;

import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerEnumName;
import org.cloudburstmc.protocol.bedrock.data.inventory.FullContainerName;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotInfo;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.PlaceAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.SwapAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction;
import org.junit.jupiter.api.Test;
import org.powernukkitx.item.ItemID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoTotemCheckTest {
    private static ItemStackRequestSlotInfo slot(ContainerEnumName type, int netId) {
        return new ItemStackRequestSlotInfo(type, 0, netId, new FullContainerName(type, null));
    }

    @Test
    void onlyCountsTheItemMovingIntoTheOffhand() {
        var source = slot(ContainerEnumName.HOTBAR_CONTAINER, 43);
        var offhand = slot(ContainerEnumName.OFFHAND_CONTAINER, 0);
        var cursor = slot(ContainerEnumName.CURSOR_CONTAINER, 0);
        assertSame(source, AutoTotemCheck.refillSource(new ItemStackRequestAction[]{
                new SwapAction(offhand, source)}));
        assertSame(source, AutoTotemCheck.refillSource(new ItemStackRequestAction[]{
                new TakeAction(1, source, cursor), new PlaceAction(1, cursor, offhand)}));
        assertNull(AutoTotemCheck.refillSource(new ItemStackRequestAction[]{
                new PlaceAction(1, offhand, source)}));
        assertNull(AutoTotemCheck.refillSource(new ItemStackRequestAction[]{
                new SwapAction(source, cursor)}));
    }

    @Test
    void samplesOneMatchingServerStackPerPop() {
        var check = new AutoTotemCheck();
        check.recordPop(0);
        assertFalse(check.observe(1, 1234, 1234, "minecraft:shield").observed());
        assertFalse(check.observe(2, 1234, 1235, ItemID.TOTEM_OF_UNDYING).observed());
        assertTrue(check.observe(3, 1234, 1234, ItemID.TOTEM_OF_UNDYING).observed());
        assertFalse(check.observe(4, 1234, 1234, ItemID.TOTEM_OF_UNDYING).observed());
        check.recordPop(10);
        assertFalse(check.observe(300_000_000L, 1234, 1234, ItemID.TOTEM_OF_UNDYING).observed());
        check.recordPop(20);
        check.reset();
        assertFalse(check.observe(21, 1234, 1234, ItemID.TOTEM_OF_UNDYING).observed());
    }
}
