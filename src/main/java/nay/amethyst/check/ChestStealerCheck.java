package nay.amethyst.check;

import nay.amethyst.player.PlayerData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerEnumName;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotInfo;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.PlaceAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TakeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TransferItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.powernukkitx.Player;

import java.util.ArrayDeque;

/** Measures distinct storage withdrawals. Quick moves and batched packets are not evidence of cheating. */
public final class ChestStealerCheck {
    private static final long WINDOW_NANOS = 1_000_000_000L;
    private static final int WINDOW_INPUTS = 20;
    private static final int SAMPLE_SIZE = 9;
    private final ArrayDeque<Withdrawal> withdrawals = new ArrayDeque<>();
    private boolean storageOpen;
    private long openedAt;

    public void openContainer(boolean storage, long now) {
        withdrawals.clear();
        storageOpen = storage;
        openedAt = now;
    }

    public void closeContainer() {
        storageOpen = false;
        withdrawals.clear();
    }

    public void reset() {
        closeContainer();
    }

    public Result inspect(Player player, PlayerData data, ItemStackRequestPacket packet, long now) {
        if (!storageOpen) return Result.NONE;
        if (data.inGrace() || data.hasMovementCorrection() || player.getFakeInventoryOpen()) {
            withdrawals.clear();
            return Result.NONE;
        }

        var requests = packet.getRequests();
        if (requests == null || requests.size() != 1 || requests.getFirst() == null) return Result.NONE;
        var request = requests.getFirst();
        var transfer = withdrawal(request.getActions());
        if (transfer == null) return Result.NONE;
        var storage = player.getTopWindow().orElse(null);
        if (storage == null || storage == player.getInventory()) return Result.NONE;
        var source = transfer.getSource();
        int slot = storage.fromNetworkSlot(source.getSlot());
        if (slot < 0 || slot >= storage.getSize()) return Result.NONE;
        var item = storage.getUnclonedItem(slot);
        if (item == null || item.isNull() || item.getCount() < transfer.getAmount()
                || item.getNetId() == null || item.getNetId() != source.getStackNetworkId()) {
            return Result.NONE;
        }
        return observe(now, data.inputSequence, request.getClientRequestId(), slot);
    }

    /** A take and a place through the cursor can describe a single quick move. */
    static TransferItemStackRequestAction withdrawal(ItemStackRequestAction[] actions) {
        if (actions == null || actions.length == 0 || actions.length > 2
                || !(actions[0] instanceof TransferItemStackRequestAction transfer)
                || transfer.getAmount() <= 0 || transfer.getSource() == null
                || transfer.getSource().getStackNetworkId() <= 0 || transfer.getDestination() == null) {
            return null;
        }
        var from = container(transfer.getSource());
        if (from != ContainerEnumName.LEVEL_ENTITY_CONTAINER && from != ContainerEnumName.BARREL_CONTAINER
                && from != ContainerEnumName.SHULKER_BOX_CONTAINER) return null;
        var to = container(transfer.getDestination());
        if (actions.length == 2) {
            if (!(transfer instanceof TakeAction) || to != ContainerEnumName.CURSOR_CONTAINER
                    || !(actions[1] instanceof PlaceAction place) || place.getAmount() != transfer.getAmount()
                    || place.getSource() == null || place.getDestination() == null
                    || container(place.getSource()) != ContainerEnumName.CURSOR_CONTAINER) {
                return null;
            }
            to = container(place.getDestination());
        }
        return to == ContainerEnumName.INVENTORY_CONTAINER || to == ContainerEnumName.HOTBAR_CONTAINER
                || to == ContainerEnumName.COMBINED_HOTBAR_AND_INVENTORY_CONTAINER ? transfer : null;
    }

    private static ContainerEnumName container(ItemStackRequestSlotInfo slot) {
        return slot.getFullContainerName() == null ? null : slot.getFullContainerName().getContainerName();
    }

    Result observe(long now, long input, int requestId, int slot) {
        if (!storageOpen || now - openedAt < 0) return Result.NONE;
        while (!withdrawals.isEmpty()) {
            var first = withdrawals.getFirst();
            if (now - first.time < WINDOW_NANOS && input - first.input < WINDOW_INPUTS) break;
            withdrawals.removeFirst();
        }
        for (var previous : withdrawals) {
            if (previous.input == input || previous.requestId == requestId || previous.slot == slot) {
                return Result.NONE;
            }
        }
        withdrawals.addLast(new Withdrawal(now, input, requestId, slot));
        if (withdrawals.size() < SAMPLE_SIZE) return Result.NONE;
        // A server backlog can deliver several ticks of inputs at once. Require a spread
        // over both clocks before publishing a sample, then start a fresh window.
        var first = withdrawals.getFirst();
        long elapsed = now - first.time;
        long inputs = input - first.input;
        withdrawals.clear();
        return elapsed >= WINDOW_NANOS / 2 && inputs >= WINDOW_INPUTS / 2
                ? new Result(true, elapsed / 1_000_000L) : Result.NONE;
    }

    private record Withdrawal(long time, long input, int requestId, int slot) {
    }

    public record Result(boolean observed, long elapsedMs) {
        static final Result NONE = new Result(false, 0);

        public String detail() {
            return "withdrawal-requests=" + SAMPLE_SIZE + " span=" + elapsedMs + "ms";
        }
    }
}
