package nay.amethyst.check;

import nay.amethyst.player.PlayerData;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.HandSlot;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseTriggerType;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.data.ItemUseInventoryTransaction;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.powernukkitx.Player;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.item.Item;

/** Checks the selected item and the camera ray of direct crosshair placements. */
public final class WeirdPlaceCheck {

    private static final double MAXIMUM_ANGLE = 80.0;

    private WeirdPlaceCheck() {
    }

    public static Result inspect(Player player, PlayerData data,
                                 ItemUseInventoryTransaction transaction, PlayerAuthInputPacket input) {
        Vector3i block = transaction.getPosition();
        Vector3f click = transaction.getClickPosition();
        if (block == null || click == null || click.lengthSquared() == 0 || data.inGrace()
                || data.badPacketMExempt(System.nanoTime())) {
            return null;
        }
        if (BlockID.SCAFFOLDING.equals(player.getLevel().getBlock(block.getX(), block.getY(), block.getZ()).getId())
                || BlockID.SCAFFOLDING.equals(player.getInventory().getItemInMainHand().getBlockId())) {
            return null;
        }

        Result held = inspectHeldItem(player, transaction);
        if (held != null) {
            return held;
        }

        // A held build can reuse a previous hit point or extend a row. Its click is
        // not a fresh camera ray. Touch controls can also target off the crosshair.
        if (transaction.getTriggerType() == ItemUseTriggerType.SIMULATION_TICK || data.touchInput) return null;

        var frame = data.history.latest();
        View previous = null;
        if (frame != null && frame.clientTick() == data.lastTick && data.lastPosition != null) {
            var pos = frame.position();
            var pose = frame.physics();
            var rotation = data.lastInteractRotation;
            boolean usable = validRotation(rotation);
            previous = new View(pos.x, pos.y - pose.baseOffset(), pos.z, pose.eyeHeight(), pose.width(),
                    usable ? rotation.getY() : frame.yaw(), usable ? rotation.getX() : frame.pitch());
        }
        View current = null;
        if (input != null && input.getPosition() != null) {
            var pos = input.getPosition();
            var rotation = input.getInteractRotation();
            var body = input.getPlayerRotation();
            boolean usable = validRotation(rotation);
            if (usable || body != null) {
                current = new View(pos.getX(), pos.getY() - player.getBaseOffset(), pos.getZ(),
                        player.getEyeHeight(), player.getWidth(),
                        usable ? rotation.getY() : body.getY(), usable ? rotation.getX() : body.getX());
            }
        }
        return inspectAim(block, click, transaction.getFace(), previous, current);
    }

    private static boolean validRotation(Vector2f rotation) {
        return rotation != null && Float.isFinite(rotation.getX()) && Float.isFinite(rotation.getY());
    }

    /** The interaction can precede application of the corresponding movement to the PNX player. */
    static Result inspectAim(Vector3i block, Vector3f click, int face, View previous, View current) {
        if (previous == null && current == null) return null;
        double angle = 180.0;
        if (previous != null) angle = previous.angle(block, click, face);
        if (current != null) angle = Math.min(angle, current.angle(block, click, face));
        return angle > MAXIMUM_ANGLE ? new Result("angle=" + Math.round(angle) + " at " + block) : null;
    }

    record View(double x, double feet, double z, double eyeHeight, double width, float yaw, float pitch) {
        double angle(Vector3i block, Vector3f click, int face) {
            // Bedrock can extend the floor over an edge. The supporting block can
            // already be behind the player when the adjacent cell is underfoot.
            if (face >= 2 && face <= 5 && block.getY() + 1 <= feet) {
                int dx = face == 4 ? -1 : face == 5 ? 1 : 0;
                int dz = face == 2 ? -1 : face == 3 ? 1 : 0;
                if (overlaps(block.getX() + dx, block.getZ() + dz)) return 0;
            }
            double toX = block.getX() + (double) click.getX() - x;
            double toY = block.getY() + (double) click.getY() - (feet + eyeHeight);
            double toZ = block.getZ() + (double) click.getZ() - z;
            double distance = Math.sqrt(toX * toX + toY * toY + toZ * toZ);
            if (distance < 1.0E-4) return 0;
            double yawRad = Math.toRadians(yaw);
            double pitchRad = Math.toRadians(pitch);
            double horizontal = Math.cos(yawRad) * toZ - Math.sin(yawRad) * toX;
            double dot = Math.cos(pitchRad) * horizontal - Math.sin(pitchRad) * toY;
            return Math.toDegrees(Math.acos(Math.clamp(dot / distance, -1.0, 1.0)));
        }

        private boolean overlaps(int cellX, int cellZ) {
            double half = width / 2;
            return x + half > cellX && x - half < cellX + 1 && z + half > cellZ && z - half < cellZ + 1;
        }
    }

    private static Result inspectHeldItem(Player player, ItemUseInventoryTransaction transaction) {
        ItemData sent = transaction.getItem();
        if (sent == null || sent.getDefinition() == null) {
            return null;
        }

        String claimed = sent.getDefinition().getIdentifier();
        if (claimed == null || claimed.isEmpty() || "minecraft:air".equals(claimed)) {
            return null;
        }

        if (sent.getCount() <= 1) {
            return null;
        }

        // PNX equips the transaction's slot after packet validation.
        int slot = transaction.getSlot();
        if (slot < 0 || slot > 8) return null;
        Item inHand = transaction.getHand() == HandSlot.OFFHAND
                ? player.getInventory().getItemInOffhand() : player.getInventory().getItem(slot);
        if (inHand == null || inHand.isNull() || claimed.equals(inHand.getId())) {
            return null;
        }
        return new Result("placed " + claimed + " while holding " + inHand.getId());
    }

    public record Result(String detail) {
    }
}
