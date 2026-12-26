package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseTriggerType;
import org.powernukkitx.Player;
import org.powernukkitx.block.Block;
import org.powernukkitx.event.block.BlockPlaceEvent;

/** Matches placement requests to PNX events and times them against world-confirmed blocks. */
public final class FastPlaceCheck {
    private static final long MILLIS = 1_000_000L;
    private static final long TICK = 50 * MILLIS;
    private static final long MAX_CATCH_UP = 180 * MILLIS;
    private Vector3i target;
    private ItemUseTriggerType trigger;
    private double blocksPerSecond;
    private Placement confirmed;
    private Placement pending;
    private long clicks;
    private long repeats;
    private long placed;
    private long denied;

    /** Session counters survive movement resets. */
    public Stats stats() {
        return new Stats(clicks, repeats, placed, denied);
    }

    public record Stats(long clicks, long repeats, long placed, long denied) {}

    public void reset() {
        target = null;
        trigger = null;
        blocksPerSecond = 0;
        confirmed = null;
        pending = null;
    }

    public void movement(double blocksPerTick) {
        blocksPerSecond = blocksPerTick * 20;
    }

    /** PNX fires BlockPlaceEvent before Block.place, which can still fail. */
    public void beginPacket(Player player) {
        target = null;
        if (pending == null) return;
        Vector3i pos = pending.position();
        confirm(player.getLevel().getBlock(pos.getX(), pos.getY(), pos.getZ()).getId());
    }

    void confirm(String actualId) {
        if (pending != null && pending.id().equals(actualId)) {
            confirmed = pending;
            placed++;
        }
        pending = null;
    }

    public void target(Vector3i position, ItemUseTriggerType trigger) {
        this.target = position;
        this.trigger = trigger;
    }

    public EarlyPlacement inspect(BlockPlaceEvent event, long input, long now, boolean sneaking) {
        Block against = event.getBlockAgainst();
        Block block = event.getBlock();
        if (target == null || against == null || block == null || block.isAir()
                || event.getBlockReplace() == null
                || block.getId().equals(event.getBlockReplace().getId())) return null;
        return inspect(position(against), position(block), block.getId(), input, now, sneaking);
    }

    private static Vector3i position(Block block) {
        return Vector3i.from(block.getFloorX(), block.getFloorY(), block.getFloorZ());
    }

    EarlyPlacement inspect(Vector3i against, Vector3i position, String id, long input, long now, boolean sneaking) {
        if (target == null || !target.equals(against)) return null;
        target = null; // A door or bed still comes from a single interaction.
        if (input <= 0) return null;
        boolean held = trigger == ItemUseTriggerType.SIMULATION_TICK;
        if (held) repeats++;
        else if (trigger == ItemUseTriggerType.PLAYER_INPUT) clicks++;
        else return null;
        long inputTime = input * TICK;
        long wallAnchor = now;
        long inputAnchor = inputTime;
        if (confirmed != null) {
            long delay = repeatMillis(blocksPerSecond, sneaking) * MILLIS;
            // Only a continued hold can use Bedrock's catch-up time. Separate button
            // presses share the server cooldown, measured from the last actual placement.
            long wallDue = (held ? confirmed.wallAnchor() : confirmed.time()) + delay;
            long inputDue = (held ? confirmed.inputAnchor() : confirmed.input() * TICK) + delay;
            // A standalone transaction falls somewhere within its input tick. Keep the
            // fractional remainder across repeats so a 180 ms cadence stays 180 ms.
            if (now < wallDue && inputTime + TICK <= inputDue) {
                denied++;
                return new EarlyPlacement(trigger, delay / MILLIS, (now - confirmed.time()) / MILLIS,
                        input - confirmed.input(), id);
            }
            if (held && blocksPerSecond > 0) {
                wallAnchor = Math.max(wallDue, now - MAX_CATCH_UP);
                inputAnchor = Math.max(inputDue, inputTime - MAX_CATCH_UP);
            }
        }
        pending = new Placement(position, id, input, now, inputAnchor, wallAnchor);
        return null;
    }

    static int repeatMillis(double speed, boolean sneaking) {
        if (sneaking) return 300;
        if (speed == 0) return 200;
        return (int) Math.clamp(900.0 / speed, 100.0, 180.0);
    }

    public record EarlyPlacement(ItemUseTriggerType trigger, long delayMs, long elapsedMs, long inputs, String id) {
        public boolean flag() {
            // An ordinary manual click and a synthesized button press look alike on the wire.
            return trigger == ItemUseTriggerType.SIMULATION_TICK;
        }

        public String detail() {
            return "trigger=" + trigger + " delay=" + delayMs + "ms elapsed=" + elapsedMs
                    + "ms inputs=" + inputs + " block=" + id;
        }
    }

    private record Placement(Vector3i position, String id, long input, long time,
                             long inputAnchor, long wallAnchor) {}
}
