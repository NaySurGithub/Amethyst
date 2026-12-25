package nay.amethyst.check;

import nay.amethyst.player.PlayerData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerEnumName;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotInfo;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.PlaceAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.SwapAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TransferItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.powernukkitx.Player;
import org.powernukkitx.inventory.Inventory;
import org.powernukkitx.item.ItemID;

/** At most one verified refill request per activation contributes to a flag. */
public final class AutoTotemCheck {
    private static final long SAMPLE_WINDOW_NANOS = 200_000_000L;

    private boolean awaitingRefill;
    private long poppedAt;

    public void recordPop(long now) {
        awaitingRefill = true;
        poppedAt = now;
    }

    public void reset() {
        awaitingRefill = false;
    }

    public Result inspect(Player player, PlayerData data, ItemStackRequestPacket packet, long now) {
        if (!awaitingRefill) return Result.NONE;
        if (data.inGrace() || data.hasMovementCorrection() || now - poppedAt > SAMPLE_WINDOW_NANOS) {
            reset();
            return Result.NONE;
        }

        // A batch can change the cursor or the source before the offhand action runs.
        var requests = packet.getRequests();
        if (requests == null || requests.size() != 1 || requests.getFirst() == null) return Result.NONE;
        var source = refillSource(requests.getFirst().getActions());
        if (source == null) return Result.NONE;
        var offhand = player.getOffhandInventory().getUnclonedItem(0);
        if (offhand != null && !offhand.isNull()) return Result.NONE;

        Inventory inventory = is(source, ContainerEnumName.CURSOR_CONTAINER)
                ? player.getCursorInventory() : player.getInventory();
        int slot = inventory.fromNetworkSlot(source.getSlot());
        if (slot < 0 || slot >= inventory.getSize()) return Result.NONE;
        var item = inventory.getUnclonedItem(slot);
        if (item == null || item.isNull()) return Result.NONE;
        return observe(now, source.getStackNetworkId(), item.getNetId(), item.getId());
    }

    static ItemStackRequestSlotInfo refillSource(ItemStackRequestAction[] actions) {
        if (actions == null || actions.length == 0 || actions.length > 2) return null;
        ItemStackRequestSlotInfo source;
        if (actions.length == 2) {
            if (!(actions[0] instanceof TakeAction take)
                    || !(actions[1] instanceof PlaceAction place)
                    || take.getAmount() != 1 || place.getAmount() != 1
                    || !is(take.getDestination(), ContainerEnumName.CURSOR_CONTAINER)
                    || !is(place.getSource(), ContainerEnumName.CURSOR_CONTAINER)
                    || !is(place.getDestination(), ContainerEnumName.OFFHAND_CONTAINER)) return null;
            source = take.getSource();
        } else if (actions[0] instanceof SwapAction swap) {
            if (is(swap.getDestination(), ContainerEnumName.OFFHAND_CONTAINER)) source = swap.getSource();
            else if (is(swap.getSource(), ContainerEnumName.OFFHAND_CONTAINER)) source = swap.getDestination();
            else return null;
        } else if (actions[0] instanceof TransferItemStackRequestAction transfer && transfer.getAmount() == 1
                && is(transfer.getDestination(), ContainerEnumName.OFFHAND_CONTAINER)) {
            source = transfer.getSource();
        } else {
            return null;
        }
        if (source == null || source.getStackNetworkId() <= 0) return null;
        return is(source, ContainerEnumName.INVENTORY_CONTAINER)
                || is(source, ContainerEnumName.HOTBAR_CONTAINER)
                || is(source, ContainerEnumName.COMBINED_HOTBAR_AND_INVENTORY_CONTAINER)
                || is(source, ContainerEnumName.CURSOR_CONTAINER) ? source : null;
    }

    private static boolean is(ItemStackRequestSlotInfo slot, ContainerEnumName type) {
        return slot != null && slot.getFullContainerName() != null
                && slot.getFullContainerName().getContainerName() == type;
    }

    Result observe(long now, int requestedId, Integer actualId, String itemId) {
        if (!awaitingRefill || actualId == null || actualId != requestedId
                || !ItemID.TOTEM_OF_UNDYING.equals(itemId)) return Result.NONE;
        reset();
        long elapsed = now - poppedAt;
        return elapsed > 0 && elapsed <= SAMPLE_WINDOW_NANOS
                ? new Result(true, elapsed / 1_000_000L) : Result.NONE;
    }

    public record Result(boolean observed, long elapsedMs) {
        static final Result NONE = new Result(false, 0);

        public String detail() {
            return "totem-refill-request=" + elapsedMs + "ms";
        }
    }
}
