package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.SwapAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TransferItemStackRequestAction;

import java.util.List;

/** Correlates explicit movement on both sides of separate transfers in the same open screen. */
public final class InventoryMoveCheck {
    private long generation;
    private boolean open;
    private boolean moving;
    private long lastTick;
    private long lastNanos;
    private boolean pending;
    private long requestedAt;
    private int streak;
    private int lastRequestId;
    private boolean hasRequest;

    public synchronized long openScreen() {
        reset();
        return generation;
    }

    public synchronized void confirmScreen(long token) {
        if (token == generation) open = true;
    }

    public synchronized void reset() {
        generation++;
        open = false;
        hasRequest = false;
        clearSamples();
    }

    private void clearSamples() {
        moving = false;
        pending = false;
        streak = 0;
    }

    public synchronized void request(List<ItemStackRequest> requests, long now) {
        if (!open || !moving || requests == null || requests.isEmpty()) return;
        // A quick move may contain many actions. Ambiguous batches cannot establish cadence.
        if (pending || requests.size() != 1 || !singleTransfer(requests.getFirst())) {
            clearSamples();
            return;
        }
        int requestId = requests.getFirst().getClientRequestId();
        if (hasRequest && lastRequestId == requestId) {
            clearSamples();
            return;
        }
        hasRequest = true;
        lastRequestId = requestId;
        pending = true;
        requestedAt = now;
    }

    private static boolean singleTransfer(ItemStackRequest request) {
        if (request == null || request.getActions() == null || request.getActions().length != 1) return false;
        var action = request.getActions()[0];
        if (action instanceof TransferItemStackRequestAction transfer) {
            return transfer.getAmount() > 0 && transfer.getSource() != null && transfer.getDestination() != null;
        }
        return action instanceof SwapAction swap && swap.getSource() != null && swap.getDestination() != null;
    }

    public synchronized boolean movement(long tick, long now, Vector2f input, boolean exempt,
                                         double threshold, long windowMillis, int required) {
        if (!open) return false;
        if (exempt || input == null || !Float.isFinite(input.getX()) || !Float.isFinite(input.getY())
                || Math.hypot(input.getX(), input.getY()) <= threshold) {
            clearSamples();
            return false;
        }
        long gap = now - lastNanos;
        boolean continuous = moving && tick == lastTick + 1 && gap >= 10_000_000L && gap <= 100_000_000L;
        boolean matched = continuous && pending && requestedAt >= lastNanos && now >= requestedAt
                && now - requestedAt <= windowMillis * 1_000_000L;
        pending = false;
        moving = true;
        lastTick = tick;
        lastNanos = now;
        streak = matched ? streak + 1 : 0;
        if (streak < Math.max(2, required)) return false;
        streak = 0;
        return true;
    }
}
