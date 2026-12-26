package nay.amethyst.network;

import nay.amethyst.AmethystPlugin;
import nay.amethyst.check.CheckType;
import nay.amethyst.player.PlayerData;
import nay.amethyst.world.BlockFrame;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.powernukkitx.Player;
import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.event.block.BlockBreakEvent;
import org.powernukkitx.event.block.BlockPlaceEvent;
import org.powernukkitx.event.server.PacketReceiveEvent;

import java.util.Map;
import java.util.UUID;

/** Processes block placement, local world updates and block-breaking packets. */
public final class BlockPacketProcessor {
    private final AmethystPlugin plugin;
    private final Map<UUID, PlayerData> players;
    private final ViolationHandler violations;

    /** Creates a block processor backed by the shared player state. */
    public BlockPacketProcessor(AmethystPlugin plugin, Map<UUID, PlayerData> players,
                                ViolationHandler violations) {
        this.plugin = plugin;
        this.players = players;
        this.violations = violations;
    }

    /** Applies a successful server-side placement to the client world model. */
    public void handlePlace(BlockPlaceEvent event) {
        recordLocalEdit(event.getPlayer(), event.getBlock());
    }

    /** Validates reach for a successful block placement. */
    public void inspectPlaceReach(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined || data.inGrace()
                || data.hasMovementCorrection() || data.hasPendingTeleport()) {
            return;
        }

        Block block = event.getBlock();
        if (BlockID.SCAFFOLDING.equals(block.getId())) {
            return;
        }
        double eyeX = data.lastPosition != null ? data.lastPosition.getX() : player.getX();
        double eyeY = data.lastPosition != null ? data.lastPosition.getY()
                : player.getY() + player.getEyeHeight();
        double eyeZ = data.lastPosition != null ? data.lastPosition.getZ() : player.getZ();
        double reach = Math.sqrt(MovementCheckSupport.squared(eyeX, eyeY, eyeZ,
                block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5));
        double maximumReach = Math.min(7.0, Math.max(1.0, plugin.settings().blocksMaxReach()));
        if (reach > maximumReach) {
            violations.fail(event, player, data, CheckType.PLACE_REACH_A, 1,
                    "distance=" + NetworkCheckSupport.format(reach), true, false);
        }
    }

    /** Applies a successful server-side break to the client world model. */
    public void handleBreak(BlockBreakEvent event) {
        recordLocalEdit(event.getPlayer(), event.getBlock());
    }

    private void recordLocalEdit(Player player, Block block) {
        if (player == null || block == null) {
            return;
        }
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined) {
            return;
        }
        data.breaking().discardAt(Vector3i.from(block.getFloorX(), block.getFloorY(), block.getFloorZ()));
        data.clientWorld.recordLocalEdit(block.getFloorX(), block.getFloorY(), block.getFloorZ());
    }

    /** By the next input the event has completed, including any failed placement or replacement. */
    public void refreshLocalEdits(Player player, PlayerData data) {
        for (var pos : data.clientWorld.drainLocalEdits()) {
            for (int layer = 0; layer <= 1; layer++) {
                Block actual = player.getLevel().getBlock(pos.x(), pos.y(), pos.z(), layer);
                data.clientWorld.applyLocal(pos.x(), pos.y(), pos.z(), layer, BlockFrame.capture(actual));
            }
        }
    }

    /** Validates block actions embedded in an authoritative movement packet. */
    public void inspectActions(PacketReceiveEvent event, Player player, PlayerData data,
                               PlayerAuthInputPacket packet, Vector3f position) {
        if (!packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) return;
        var actions = packet.getPlayerBlockActions();
        if (actions == null || actions.isEmpty()) return;
        int maximum = plugin.settings().maxPacketActions();
        if (actions.size() > maximum) {
            violations.fail(event, player, data, CheckType.BAD_PACKET_C, 2,
                    "block-actions=" + actions.size(), true, false);
            return;
        }
        boolean correcting = data.hasMovementCorrection() || data.hasPendingTeleport()
                || data.setbackTeleportPending || data.inGrace();
        long now = System.nanoTime();
        boolean groundedForBreak = breakGrounded(player, data, position);
        for (PlayerBlockActionData action : actions) {
            PlayerActionType type = action.getPlayerActionType();
            if (!isBreakAction(type)) continue;
            if (type == PlayerActionType.ABORT_DESTROY_BLOCK) {
                data.breaking().abort();
                continue;
            }
            // STOP is not an abort in the authoritative input stream.
            if (type == PlayerActionType.STOP_DESTROY_BLOCK) continue;
            var blockPosition = action.getBlockPosition();
            if (blockPosition == null) continue;
            double reach = Math.sqrt(MovementCheckSupport.squared(
                    position.getX(), position.getY(), position.getZ(),
                    blockPosition.getX() + 0.5, blockPosition.getY() + 0.5,
                    blockPosition.getZ() + 0.5));
            double maximumReach = Math.min(7.0,
                    Math.max(1.0, plugin.settings().blocksMaxReach()));
            Block block = player.getLevel().getBlock(blockPosition.getX(), blockPosition.getY(), blockPosition.getZ());
            boolean scaffolding = BlockID.SCAFFOLDING.equals(block.getId());
            if (reach > maximumReach && !correcting && !scaffolding && !data.breakReachExempt(now)) {
                violations.fail(event, player, data, CheckType.BREAK_REACH, 1,
                        "distance=" + NetworkCheckSupport.format(reach), true, false);
                return;
            }

            if (player.isCreative() || player.isSpectator()
                    || plugin.settings().disabledCheck(CheckType.FAST_BREAK_A.id())) continue;
            if (block.isAir() || block.getCustomDefinition() != null) {
                data.breaking().abort();
                continue;
            }
            long duration = requiredBreakNanos(player, block, groundedForBreak);
            if (type == PlayerActionType.PREDICT_DESTROY_BLOCK) {
                data.breaking().predict(blockPosition, block.getId(), now, data.inputSequence, duration);
            } else if (type == PlayerActionType.START_DESTROY_BLOCK) {
                data.breaking().start(blockPosition, block.getId(), now, data.inputSequence, duration);
            } else {
                data.breaking().advance(blockPosition, block.getId(), now, data.inputSequence, duration);
            }
        }
    }

    /** Reject only the break. PNX resends the block and still processes this input's movement. */
    public void inspectBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (player == null || player.isCreative() || player.isSpectator() || event.getInstaBreak()
                || plugin.settings().disabledCheck(CheckType.FAST_BREAK_A.id())) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined || data.bypass) return;
        Block block = event.getBlock();
        var position = Vector3i.from(block.getFloorX(), block.getFloorY(), block.getFloorZ());
        var completion = data.breaking().consume(position, block.getId());
        if (completion == null || !completion.tooEarly(plugin.settings().blocksBreakLeniencyMs())) return;
        if (!data.breaking().reject(completion) || data.inGrace() || data.hasMovementCorrection()) {
            event.setCancelled();
            return;
        }
        violations.fail(event, player, data, CheckType.FAST_BREAK_A, 1,
                "elapsed=" + completion.elapsed() / 1_000_000L + "ms required="
                        + completion.required() / 1_000_000L + "ms block=" + block.getId()
                        + " pos=" + position + " inputs=" + completion.inputs()
                        + " tool=" + event.getItem().getId(), true, false);
    }

    private static boolean isBreakAction(PlayerActionType type) {
        return type == PlayerActionType.START_DESTROY_BLOCK
                || type == PlayerActionType.CRACK_BLOCK
                || type == PlayerActionType.CONTINUE_DESTROY_BLOCK
                || type == PlayerActionType.PREDICT_DESTROY_BLOCK
                || type == PlayerActionType.ABORT_DESTROY_BLOCK
                || type == PlayerActionType.STOP_DESTROY_BLOCK;
    }

    private static long requiredBreakNanos(Player player, Block block, boolean grounded) {
        var held = player.getInventory().getItemInMainHand();
        double seconds = grounded
                ? block.calculateBreakTimeNotInAir(held, player)
                : block.calculateBreakTime(held, player);
        return breakNanos(block.getId(), block.getHardness(), seconds);
    }

    static long breakNanos(String id, double hardness, double seconds) {
        // PNX 3.0.8 uses 0.6 for dirt. Bedrock's block properties give 0.5.
        // Rescale only the base hardness, keeping PNX's tool and environment modifiers.
        if (BlockID.DIRT.equals(id) && hardness > 0) seconds *= 0.5 / hardness;
        if (!Double.isFinite(seconds) || seconds < 0) return Long.MAX_VALUE;
        return (long) Math.min(Long.MAX_VALUE, Math.ceil(seconds * 1_000_000_000.0));
    }

    private static boolean breakGrounded(Player player, PlayerData data, Vector3f position) {
        if (player.isOnGround() || data.predictedOnGround) return true;
        return data.lastPosition != null
                && Math.abs(position.getY() - data.lastPosition.getY()) <= 0.08
                && MovementCheckSupport.serverGround(player, position);
    }
}
