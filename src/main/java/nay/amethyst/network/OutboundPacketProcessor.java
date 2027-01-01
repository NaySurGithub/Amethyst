package nay.amethyst.network;

import nay.amethyst.AmethystPlugin;
import nay.amethyst.check.CheckType;
import nay.amethyst.player.GraceReason;
import nay.amethyst.player.PlayerData;
import nay.amethyst.simulation.movement.FloatVector;
import nay.amethyst.simulation.movement.MovementConstants;
import nay.amethyst.world.BlockFrame;
import nay.amethyst.world.ClientEntityTracker;
import nay.amethyst.world.ClientWorldTracker;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.AbilitiesIndex;
import org.cloudburstmc.protocol.bedrock.data.PredictionType;
import org.cloudburstmc.protocol.bedrock.data.actor.ActorDataTypes;
import org.cloudburstmc.protocol.bedrock.data.actor.ActorEvent;
import org.cloudburstmc.protocol.bedrock.data.actor.ActorFlags;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.payload.move.PositionMode;
import org.cloudburstmc.protocol.bedrock.packet.ActorEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.AddActorPacket;
import org.cloudburstmc.protocol.bedrock.packet.AddPlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.ContainerOpenPacket;
import org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveActorAbsolutePacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveActorDeltaPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveActorPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetActorDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetActorMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetPlayerGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.SubChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAbilitiesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateSubChunkBlocksPacket;
import org.powernukkitx.Player;
import org.powernukkitx.block.Block;
import org.powernukkitx.entity.Entity;
import org.powernukkitx.entity.effect.EffectType;
import org.powernukkitx.entity.projectile.EntityProjectile;
import org.powernukkitx.event.server.PacketSendEvent;
import org.powernukkitx.math.Vector3;
import org.powernukkitx.registry.Registries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Applies server packets to the client view when the player acknowledges them. */
final class OutboundPacketProcessor {
    private static final long DESPAWN_GRACE_MILLIS = 2_000;
    private static final Set<ContainerType> STORAGE_CONTAINERS = Set.of(ContainerType.CONTAINER,
            ContainerType.DISPENSER, ContainerType.DROPPER, ContainerType.HOPPER,
            ContainerType.MINECART_CHEST, ContainerType.MINECART_HOPPER, ContainerType.CHEST_BOAT);
    private static final long COMBAT_TARGET_NANOS = 10_000_000_000L;

    private final AmethystPlugin plugin;

    OutboundPacketProcessor(AmethystPlugin plugin) {
        this.plugin = plugin;
    }

    void process(PacketSendEvent event, Player player, PlayerData data) {
        // entity movement first: it is most of what a server sends
        if (event.getPacket() instanceof MoveActorDeltaPacket packet) {
            var move = packet.getMoveData();
            if (move != null && move.getActorRuntimeID() != player.getId()
                    && (data.clientEntities.queueDelta(move.getActorRuntimeID(), move.getNewPositionX(),
                    move.getNewPositionY(), move.getNewPositionZ(),
                    packet.getFlags().contains(MoveActorDeltaPacket.Flag.TELEPORTING))
                    || combatTarget(data, move.getActorRuntimeID()))) {
                flushEntityTrackerAfter(event, player, data, move.getActorRuntimeID());
            }
            return;
        }
        if (event.getPacket() instanceof MoveActorAbsolutePacket packet) {
            var move = packet.getMoveData();
            if (move != null && move.getActorRuntimeID() != player.getId()
                    && (data.clientEntities.queueAbsolute(move.getActorRuntimeID(), move.getPos(), move.isTeleported())
                    || combatTarget(data, move.getActorRuntimeID()))) {
                flushEntityTrackerAfter(event, player, data, move.getActorRuntimeID());
            }
            return;
        }
        if (event.getPacket() instanceof ActorEventPacket actorEvent
                && actorEvent.getType() == ActorEvent.TALISMAN_ACTIVATE
                && actorEvent.getTargetRuntimeID() == player.getId()) {
            data.autoTotem().recordPop(System.nanoTime());
            return;
        }
        if (event.getPacket() instanceof ContainerOpenPacket open) {
            boolean storage = STORAGE_CONTAINERS.contains(open.getContainerType());
            data.chestStealer().openContainer(storage, System.nanoTime());
            long screen = data.inventoryMove().openScreen();
            if ((storage || open.getContainerType() == ContainerType.INVENTORY)
                    && !plugin.settings().disabledCheck(CheckType.INV_MOVE_A.id())) {
                sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.INVENTORY,
                        () -> data.inventoryMove().confirmScreen(screen));
            }
            return;
        }
        if (event.getPacket() instanceof ContainerClosePacket) {
            data.inventoryMove().reset();
            data.chestStealer().closeContainer();
            return;
        }
        if (event.getPacket() instanceof LevelChunkPacket chunkPacket) {
            plugin.concealer().forgetChunk(player, chunkPacket.getChunkX(), chunkPacket.getChunkZ());
        }
        if (event.getPacket() instanceof SubChunkPacket subChunkPacket) {
            var center = subChunkPacket.getCenterPos();
            for (var subChunk : subChunkPacket.getSubChunkData()) {
                var offset = subChunk.getSubChunkPosOffset();
                plugin.concealer().forgetSubChunk(player, center.getX() + offset.getX(),
                        center.getY() + offset.getY(), center.getZ() + offset.getZ());
            }
        }
        if (event.getPacket() instanceof LevelChunkPacket) {
            // the server takes a cancelled chunk for one the player still lacks and sends it again,
            // so the chunk goes out as it is and the probe follows on the next tick
            plugin.getServer().getScheduler().scheduleTask(plugin,
                    () -> sendAcknowledgment(player, data, AcknowledgmentType.INITIALIZATION,
                            () -> data.clientPlayer.ready(true)));
            return;
        }
        if (event.getPacket() instanceof SubChunkPacket) {
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.INITIALIZATION,
                    () -> data.clientPlayer.ready(true));
            return;
        }
        if (event.getPacket() instanceof SetPlayerGameTypePacket packet) {
            var gameType = packet.getPlayerGameType();
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.GAME_MODE,
                    () -> data.clientPlayer.gameType(gameType));
            return;
        }
        if (event.getPacket() instanceof InventoryContentPacket packet
                && packet.getContainerId() == ContainerId.ARMOR) {
            var armor = List.copyOf(packet.getSlots());
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.INVENTORY,
                    () -> data.clientPlayer.applyArmorContent(armor));
            return;
        }
        if (event.getPacket() instanceof InventorySlotPacket packet
                && packet.getContainerID() == ContainerId.ARMOR) {
            int slot = packet.getSlot();
            var item = packet.getItem();
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.INVENTORY,
                    () -> data.clientPlayer.applyArmorSlot(slot, item));
            return;
        }
        if (event.getPacket() instanceof UpdateAbilitiesPacket packet
                && packet.getData() != null
                && packet.getData().getTargetPlayerRawId() == player.getId()) {
            updateAbilities(event, player, data, packet);
            return;
        }
        if (event.getPacket() instanceof UpdateAttributesPacket packet
                && packet.getRuntimeID() == player.getId()) {
            updateAttributes(event, player, data, packet);
            return;
        }
        if (event.getPacket() instanceof MobEffectPacket packet
                && packet.getTargetRuntimeID() == player.getId()
                && (packet.getEffectID() == EffectType.JUMP_BOOST.id()
                || packet.getEffectID() == EffectType.LEVITATION.id()
                || packet.getEffectID() == EffectType.SLOW_FALLING.id())) {
            updateEffect(event, player, data, packet);
            return;
        }
        if (event.getPacket() instanceof UpdateBlockPacket packet) {
            if (plugin.concealer().conceals(player, packet.getBlockPosition())) {
                return;
            }
            queueBlockUpdate(player, data, packet.getBlockPosition(), packet.getLayer(),
                    packet.getDefinition() == null ? -1 : packet.getDefinition().getRuntimeId());
            flushBlockUpdatesAfter(event, player, data);
            return;
        }
        if (event.getPacket() instanceof UpdateSubChunkBlocksPacket packet) {
            for (var update : packet.getStandardBlocks()) {
                queueBlockUpdate(player, data, update.getPos(), 0, update.getDefinition().getRuntimeId());
            }
            for (var update : packet.getExtraBlocks()) {
                queueBlockUpdate(player, data, update.getPos(), 1, update.getDefinition().getRuntimeId());
            }
            flushBlockUpdatesAfter(event, player, data);
            return;
        }
        if (event.getPacket() instanceof AddPlayerPacket packet) {
            if (packet.getTargetRuntimeID() != player.getId()
                    && data.clientEntities.queueAdd(packet.getTargetRuntimeID(), packet.getPosition(),
                    true, packet.getActorData(), null, false)) {
                flushEntityTrackerAfter(event, player, data, -1L);
            }
            return;
        }
        if (event.getPacket() instanceof AddActorPacket packet) {
            Entity entity = player.getLevel().getEntity(packet.getTargetRuntimeID());
            if (packet.getTargetRuntimeID() != player.getId()
                    && data.clientEntities.queueAdd(packet.getTargetRuntimeID(), packet.getPosition(),
                    false, packet.getActorData(), packet.getActorType(),
                    entity instanceof EntityProjectile)) {
                flushEntityTrackerAfter(event, player, data, -1L);
            }
            return;
        }
        if (event.getPacket() instanceof MovePlayerPacket packet) {
            movePlayer(event, player, data, packet);
            return;
        }
        if (event.getPacket() instanceof RemoveActorPacket packet) {
            data.grantGracePeriod(GraceReason.ENTITY_DESPAWN, DESPAWN_GRACE_MILLIS);
            if (data.clientEntities.queueRemove(packet.getTargetActorID())) {
                flushEntityTrackerAfter(event, player, data, -1L);
            }
            return;
        }
        if (event.getPacket() instanceof SetActorDataPacket packet) {
            updateActor(event, player, data, packet);
            return;
        }
        if (event.getPacket() instanceof CorrectPlayerMovePredictionPacket packet
                && packet.getPredictionType() == PredictionType.PLAYER) {
            trackPosition(event, player, data, packet.getPos(), packet.getPosDelta(), packet.isOnGround(), false);
            return;
        }
        if (event.getPacket() instanceof SetActorMotionPacket packet
                && packet.getTargetRuntimeID() == player.getId()) {
            applyMotion(event, player, data, packet);
        }
    }

    private void updateAbilities(PacketSendEvent event, Player player, PlayerData data,
                                 UpdateAbilitiesPacket packet) {
        boolean mayFly = false;
        boolean flying = false;
        boolean noClip = false;
        for (var layer : packet.getData().getLayers()) {
            if (layer.getAbilitiesSet().contains(AbilitiesIndex.MAY_FLY)) {
                mayFly |= layer.getAbilityValues().contains(AbilitiesIndex.MAY_FLY);
            }
            if (layer.getAbilitiesSet().contains(AbilitiesIndex.FLYING)) {
                flying |= layer.getAbilityValues().contains(AbilitiesIndex.FLYING);
            }
            if (layer.getAbilitiesSet().contains(AbilitiesIndex.NO_CLIP)) {
                noClip |= layer.getAbilityValues().contains(AbilitiesIndex.NO_CLIP);
            }
        }
        boolean acknowledgedMayFly = mayFly;
        boolean acknowledgedFlying = flying;
        boolean acknowledgedNoClip = noClip;
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.ABILITIES,
                () -> data.motion().abilities(acknowledgedMayFly,
                        acknowledgedFlying, acknowledgedNoClip));
    }

    private void updateAttributes(PacketSendEvent event, Player player, PlayerData data,
                                  UpdateAttributesPacket packet) {
        List<Runnable> updates = new ArrayList<>();
        for (var attribute : packet.getAttributeList()) {
            if ("minecraft:movement".equals(attribute.getAttributeName())) {
                double movementSpeed = attribute.getCurrentValue();
                double defaultMovementSpeed = attribute.getDefaultValue();
                updates.add(() -> {
                    data.motion().movementSpeed((float) movementSpeed);
                    data.motion().defaultMovementSpeed((float) defaultMovementSpeed);
                });
            } else if ("minecraft:health".equals(attribute.getAttributeName())) {
                boolean alive = attribute.getCurrentValue() > 0.0f;
                updates.add(() -> data.motion().alive(alive));
            }
        }
        if (!updates.isEmpty()) {
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.ATTRIBUTES,
                    () -> updates.forEach(Runnable::run));
        }
    }

    private void updateEffect(PacketSendEvent event, Player player, PlayerData data,
                              MobEffectPacket packet) {
        int effectId = packet.getEffectID();
        Integer amplifier = packet.getEvent() == MobEffectPacket.Event.REMOVE
                ? null : packet.getEffectAmplifier();
        int duration = packet.getEffectDurationTicks();
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.EFFECT, () -> {
            if (effectId == EffectType.JUMP_BOOST.id()) {
                data.motion().jumpBoost(amplifier == null ? 0 : amplifier + 1, duration);
            } else if (effectId == EffectType.LEVITATION.id()) {
                data.motion().levitation(amplifier == null ? 0 : amplifier + 1, duration);
            } else {
                data.motion().slowFalling(amplifier != null, duration);
            }
        });
    }

    private void movePlayer(PacketSendEvent event, Player player, PlayerData data,
                            MovePlayerPacket packet) {
        PositionMode mode = packet.getPositionMode();
        if (mode == PositionMode.ONLY_HEAD_ROT) return;
        if (packet.getPlayerRuntimeID() != player.getId()) {
            if (data.clientEntities.queueAbsolute(packet.getPlayerRuntimeID(), packet.getPosition(),
                    mode == PositionMode.TELEPORT) || combatTarget(data, packet.getPlayerRuntimeID())) {
                flushEntityTrackerAfter(event, player, data, packet.getPlayerRuntimeID());
            }
            return;
        }

        PlayerData.DirectSetback setback = data.consumeDirectSetback();
        if (setback != null) {
            packet.setPosition(setback.packetPosition());
            packet.setOnGround(setback.onGround());
        } else {
            Vector3f position = packet.getPosition();
            float feetY = position.getY() - player.getEyeHeight();
            packet.setPosition(Vector3f.from(position.getX(),
                    feetY + MovementConstants.PLAYER_HEIGHT_OFFSET, position.getZ()));
        }
        trackPosition(event, player, data, packet.getPosition(), null, packet.isOnGround(),
                mode == PositionMode.NORMAL);
    }

    private void updateActor(PacketSendEvent event, Player player, PlayerData data,
                             SetActorDataPacket packet) {
        if (packet.getTargetRuntimeID() == player.getId()) {
            var actorData = packet.getActorData();
            var flags = actorData.getFlags();
            Float width = actorData.get(ActorDataTypes.WIDTH);
            Float height = actorData.get(ActorDataTypes.HEIGHT);
            Float scale = actorData.get(ActorDataTypes.SCALE);
            if (flags != null || width != null || height != null || scale != null) {
                boolean sprinting = flags != null && flags.contains(ActorFlags.SPRINTING);
                sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.ACTOR_DATA, () -> {
                    if (flags != null) {
                        data.motion().serverSprint(sprinting);
                        data.motion().immobile(flags.contains(ActorFlags.NO_AI));
                        data.motion().affectedByGravity(
                                flags.contains(ActorFlags.HAS_GRAVITY));
                        if (!flags.contains(ActorFlags.USING_ITEM)) {
                            data.motion().consuming(false);
                        }
                    }
                    if (width != null) data.clientWidth = width;
                    if (scale != null) data.clientScale = scale;
                    data.motion().size(
                            width == null ? data.motion().width() : width,
                            height == null ? data.motion().height() : height,
                            scale == null ? data.motion().scale() : scale);
                });
            }
        } else if (data.clientEntities.queueSize(packet.getTargetRuntimeID(), packet.getActorData())) {
            flushEntityTrackerAfter(event, player, data, -1L);
        }
    }

    private void trackPosition(PacketSendEvent event, Player player, PlayerData data,
                               Vector3f position, Vector3f velocity, boolean onGround, boolean normal) {
        var transitions = data.transitions();
        long correction = transitions.markCorrectionSent(System.nanoTime());
        if (correction != 0) {
            sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.MOVEMENT_CORRECTION,
                    () -> transitions.acknowledgeCorrection(correction));
            return;
        }

        FloatVector feet = new FloatVector(position.getX(),
                position.getY() - MovementConstants.PLAYER_HEIGHT_OFFSET, position.getZ());
        data.motion().addPendingTeleport(feet);
        long token = transitions.beginTeleport();
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.TELEPORT, () -> {
            if (!transitions.acknowledgeTeleport(token)) return;
            data.motion().teleport(feet, onGround, normal);
            if (velocity != null) {
                data.motion().velocity(new FloatVector(velocity.getX(), velocity.getY(), velocity.getZ()));
            }
            data.motion().removePendingTeleport();
            acceptServerCorrection(data, position, velocity, onGround);
        });
    }

    private void applyMotion(PacketSendEvent event, Player player, PlayerData data,
                             SetActorMotionPacket packet) {
        Vector3f motion = packet.getMotion();
        Vector3 velocity = new Vector3(motion.getX(), motion.getY(), motion.getZ());
        long velocityEpoch = data.velocityEpoch();
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.VELOCITY, () -> {
            if (!data.acknowledgeVelocity(velocityEpoch)) return;
            data.motion().knockback(new FloatVector((float) velocity.x,
                    (float) velocity.y, (float) velocity.z));
            if (data.meleeKnockbackPending) {
                data.meleeKnockbackPending = false;
                if (velocity.x == 0.0 && velocity.z == 0.0) {
                    return;
                }
                data.expectedMeleeKnockback = velocity;
                data.meleeKnockbackTicks = 4;
                data.meleeKnockbackObserved = 0.0;
                data.meleeKnockbackExpected = 0.0;
            }
        });
    }

    private static void acceptServerCorrection(PlayerData data, Vector3f position,
                                        Vector3f velocity, boolean onGround) {
        if (position == null || !MovementCheckSupport.finite(position)) {
            return;
        }
        synchronizeCorrection(data, position);
        data.predictedVelocity = MovementCheckSupport.finite(velocity)
                ? new Vector3(velocity.getX(), velocity.getY(), velocity.getZ())
                : Vector3.ZERO;
        data.predictedOnGround = onGround;
        data.stuckInCollider = false;
        data.finishSimulationCorrectionEpisode();
    }

    static void synchronizeCorrection(PlayerData data, Vector3f position) {
        data.lastPosition = position;
        data.authoritativePosition = new Vector3(
                position.getX(), position.getY(), position.getZ());
        data.vehicleBuffer = 0;
    }

    /** One probe for everything the tracker queued since the last tick. */
    void tick(Player player, PlayerData data) {
        List<ClientEntityTracker.Update> updates = data.clientEntities.drainQueuedUpdates();
        if (!updates.isEmpty() && player.isOnline()) {
            sendAcknowledgment(player, data, AcknowledgmentType.ENTITY,
                    () -> data.clientEntities.acknowledge(updates));
        }
        if (data.network.shouldProbe()) {
            sendAcknowledgment(player, data, AcknowledgmentType.GENERIC, null);
        }
    }

    private static boolean combatTarget(PlayerData data, long runtimeId) {
        return runtimeId == data.combatTargetId
                && System.nanoTime() - data.combatTargetNanos < COMBAT_TARGET_NANOS;
    }

    private void flushEntityTrackerAfter(PacketSendEvent event, Player player, PlayerData data,
                                         long runtimeId) {
        // batched: the queue stays open and the next server tick confirms it in one probe. the entity
        // being fought is the exception, Backtrack-B needs to know which position was confirmed when
        if (plugin.settings().batchEntityAcknowledgments() && !combatTarget(data, runtimeId)) return;
        List<ClientEntityTracker.Update> updates = data.clientEntities.drainQueuedUpdates();
        if (updates.isEmpty() || !player.isOnline()) return;
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.ENTITY,
                () -> data.clientEntities.acknowledge(updates));
    }

    private void queueBlockUpdate(Player player, PlayerData data, Vector3i position, int layer, int runtimeId) {
        if (position == null || runtimeId < 0) return;
        var state = Registries.BLOCKSTATE.get(runtimeId);
        if (state == null) return;
        Block block = Block.get(state, player.getLevel(), position.getX(), position.getY(), position.getZ(), layer);
        BlockFrame visibleState = null;
        var visibleFrame = data.history.latest();
        if (visibleFrame != null) {
            visibleState = visibleFrame.blockAt(position.getX(), position.getY(), position.getZ());
        }
        data.clientWorld.queue(position.getX(), position.getY(), position.getZ(), layer,
                BlockFrame.capture(block), visibleState);
    }

    private void flushBlockUpdatesAfter(PacketSendEvent event, Player player, PlayerData data) {
        Map<ClientWorldTracker.Key, ClientWorldTracker.Update> updates =
                data.clientWorld.drainQueuedUpdates();
        if (updates.isEmpty() || !player.isOnline()) return;
        sendAcknowledgmentAfter(event, player, data, AcknowledgmentType.WORLD,
                () -> data.clientWorld.acknowledge(updates));
    }

    private void sendAcknowledgment(Player player, PlayerData data, AcknowledgmentType type, Runnable callback) {
        if (!player.isOnline()) return;
        NetworkStackLatencyPacket packet = acknowledgmentPacket(data, type, callback);
        player.sendPacket(packet);
    }

    private void sendAcknowledgmentAfter(PacketSendEvent event, Player player, PlayerData data,
                                         AcknowledgmentType type, Runnable callback) {
        if (!player.isOnline()) return;
        NetworkStackLatencyPacket acknowledgment = acknowledgmentPacket(data, type, callback);
        event.setCancelled();
        player.getSession().sendPacket(event.getPacket());
        player.getSession().sendPacket(acknowledgment);
    }

    private static NetworkStackLatencyPacket acknowledgmentPacket(PlayerData data,
                                                                   AcknowledgmentType type, Runnable callback) {
        NetworkStackLatencyPacket packet = new NetworkStackLatencyPacket();
        packet.setCreationTime(data.network.queueProbe(System.nanoTime(), type, callback));
        packet.setFromServer(true);
        return packet;
    }
}
