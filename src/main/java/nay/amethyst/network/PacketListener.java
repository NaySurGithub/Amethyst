package nay.amethyst.network;

import nay.amethyst.AmethystPlugin;
import nay.amethyst.check.BadPacketCheck;
import nay.amethyst.check.CheckType;
import nay.amethyst.check.ScaffoldCheck;
import nay.amethyst.check.TimerCheck;
import nay.amethyst.player.GraceReason;
import nay.amethyst.player.PlayerData;
import nay.amethyst.simulation.movement.FloatVector;
import nay.amethyst.simulation.movement.RiptidePhysics;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.BuildPlatform;
import org.cloudburstmc.protocol.bedrock.data.HandSlot;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseActionType;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseOnActorActionType;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUsePredictedResult;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.ItemUseTriggerType;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.data.ItemReleaseInventoryTransaction;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.data.ItemUseInventoryTransaction;
import org.cloudburstmc.protocol.bedrock.data.payload.inventory.transaction.data.ItemUseOnActorInventoryTransaction;
import org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.InteractPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.powernukkitx.Player;
import org.powernukkitx.block.Block;
import org.powernukkitx.entity.EntityLiving;
import org.powernukkitx.entity.projectile.EntityWindCharge;
import org.powernukkitx.event.Cancellable;
import org.powernukkitx.event.EventHandler;
import org.powernukkitx.event.EventPriority;
import org.powernukkitx.event.Listener;
import org.powernukkitx.event.block.BlockBreakEvent;
import org.powernukkitx.event.block.BlockPlaceEvent;
import org.powernukkitx.event.entity.EntityDamageByEntityEvent;
import org.powernukkitx.event.entity.EntityDamageEvent;
import org.powernukkitx.event.entity.EntityFallEvent;
import org.powernukkitx.event.entity.EntityMotionEvent;
import org.powernukkitx.event.entity.ProjectileHitEvent;
import org.powernukkitx.event.level.ChunkUnloadEvent;
import org.powernukkitx.event.level.LevelUnloadEvent;
import org.powernukkitx.event.player.PlayerBedEnterEvent;
import org.powernukkitx.event.player.PlayerBedLeaveEvent;
import org.powernukkitx.event.player.PlayerItemConsumeEvent;
import org.powernukkitx.event.player.PlayerJoinEvent;
import org.powernukkitx.event.player.PlayerLoginEvent;
import org.powernukkitx.event.player.PlayerQuitEvent;
import org.powernukkitx.event.player.PlayerRespawnEvent;
import org.powernukkitx.event.player.PlayerSpearStabEvent;
import org.powernukkitx.event.player.PlayerTeleportEvent;
import org.powernukkitx.event.server.PacketReceiveEvent;
import org.powernukkitx.event.server.PacketSendEvent;
import org.powernukkitx.item.Item;
import org.powernukkitx.item.ItemID;
import org.powernukkitx.item.ItemSpear;
import org.powernukkitx.item.enchantment.Enchantment;
import org.powernukkitx.level.Location;
import org.powernukkitx.math.Vector3;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PacketListener implements Listener {
    private static final long GRACE_MILLIS = 2000;
    private static final double BAD_PACKET_D_KICK_VIOLATIONS = 35.0;
    private static final long TELEPORT_GRACE_MILLIS = 3000;
    private static final double TIMER_KICK_VIOLATIONS = 15.0;
    private static final int RIPTIDE_CHARGE_TICKS = 10;

    private final AmethystPlugin plugin;
    private final Map<UUID, PlayerData> players;
    private final MovementSessionRegistry movementSessions;
    private final BadPacketCheck badPacketCheck = new BadPacketCheck();
    private final BlockPacketProcessor blockProcessor;
    private final CombatPacketProcessor combatProcessor;
    private final MovementPacketProcessor movementProcessor;
    private final OutboundPacketProcessor outbound;

    public PacketListener(AmethystPlugin plugin, Map<UUID, PlayerData> players,
                          MovementSessionRegistry movementSessions) {
        this.plugin = plugin;
        this.players = players;
        this.movementSessions = movementSessions;
        this.blockProcessor = new BlockPacketProcessor(plugin, players, this::fail);
        this.combatProcessor = new CombatPacketProcessor(plugin, players, this::fail);
        this.movementProcessor = new MovementPacketProcessor(plugin, players, this::fail);
        this.outbound = new OutboundPacketProcessor(plugin);
    }

    public void onServerTick() {
        if (players.isEmpty()) return;
        long now = System.nanoTime();
        for (Player player : plugin.getServer().getOnlinePlayers().values()) {
            PlayerData data = players.get(player.getUniqueId());
            if (data == null) continue;
            data.bypass = player.hasPermission("amethyst.bypass");
            if (!data.joined) continue;
            data.network.tick(now);
            TransportLatency.sample(player, data.network);
            runAcknowledgments(data.network.dueAcknowledgments(now));
            data.violations().decay(now, plugin.settings().violationDecaySeconds() * 1_000_000_000L);
            if (player.getRiding() != null) {
                data.lastRidingNanos = now;
            }
            inspectTimer(player, data, now);
            outbound.tick(player, data);
        }
    }

    private void inspectTimer(Player player, PlayerData data, long now) {
        var settings = plugin.settings();
        long ahead = data.network.drainTimerAheadNanos();
        boolean exempt = data.inGrace() || data.bypass || settings.disabledCheck(CheckType.TIMER.id());
        var decision = data.timer().inspect(ahead, exempt, settings.timerWarmupPackets(),
                settings.timerToleranceMs(), settings.timerViolationSamples());
        if (decision == TimerCheck.Decision.CONTINUE) return;
        data.network.resetTimerClock(now);
        if (decision != TimerCheck.Decision.FLAG) return;

        double vl = data.violations().add(CheckType.TIMER, 1.0);
        if (now - data.lastAlertNanos > 300_000_000L) {
            plugin.alert(player, CheckType.TIMER, vl,
                    "ahead=" + (ahead / 1_000_000L) + "ms ack=" + data.network.stackLatencyMillis() + "ms");
            data.lastAlertNanos = now;
        }
        if (vl >= TIMER_KICK_VIOLATIONS) {
            kick(player, data, "Amethyst timed out.");
            return;
        }
        if (vl >= Math.max(1.0, plugin.settings().setbackViolations())) {
            movementProcessor.scheduleMovementCorrection(player, data);
        }
    }

    public NetworkTimeline networkTimeline(Player player) {
        PlayerData data = players.get(player.getUniqueId());
        return data == null || !data.joined ? null : data.network;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLogin(PlayerLoginEvent event) {
        Player player = event.getPlayer();
        data(player);
        movementSessions.install(player);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerData data = data(player);
        data.bypass = player.hasPermission("amethyst.bypass");
        data.joined = true;
        data.safeLocation = player.getLocation();
        var chain = player.getClientChainData();
        if (chain != null) {
            BuildPlatform platform = chain.getDeviceOS();
            boolean mobile = platform == BuildPlatform.GOOGLE || platform == BuildPlatform.IOS
                    || platform == BuildPlatform.AMAZON;
            data.touchInput = mobile && chain.getCurrentInputMode() == InputMode.TOUCH;
            data.modernItemUseProtocol = NetworkCheckSupport.versionAtLeast(chain.getGameVersion(), 1, 21, 20);
            data.network.setSonyClient(platform == BuildPlatform.SONY);
        }
        data.grantGrace(GraceReason.CHUNK_LOADING, GRACE_MILLIS);
        movementSessions.reset(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.concealer().reveal(event.getPlayer());
        movementSessions.restore(event.getPlayer());
        players.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        PlayerData data = players.get(event.getPlayer().getUniqueId());
        if (data == null) {
            return;
        }
        data.safeLocation = event.getRespawnPosition().left().getLocation();
        data.lastPosition = null;
        data.clientPlayer.ready(false);
        data.grantGrace(GraceReason.WORLD_CHANGE, GRACE_MILLIS);
        movementSessions.reset(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedEnter(PlayerBedEnterEvent event) {
        PlayerData data = grantBedGrace(event.getPlayer(), event.getBed());
        if (data != null) {
            data.inBed = true;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedLeave(PlayerBedLeaveEvent event) {
        PlayerData data = grantBedGrace(event.getPlayer(), event.getBed());
        if (data != null) {
            data.inBed = false;
            data.lastSleepingTick = data.inputSequence;
        }
    }

    private PlayerData grantBedGrace(Player player, Block bed) {
        if (player == null) {
            return null;
        }
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined) {
            return null;
        }
        data.lastPosition = null;
        data.grantGrace(GraceReason.TELEPORT, TELEPORT_GRACE_MILLIS);
        data.bedAnchor = bed == null ? null : new Vector3(bed.x + 0.5, bed.y, bed.z + 0.5);
        return data;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        PlayerData data = players.get(event.getPlayer().getUniqueId());
        if (data == null) {
            return;
        }
        if (data.setbackTeleportPending) {
            data.setbackTeleportPending = false;
            Location to = event.getTo();
            OutboundPacketProcessor.synchronizeCorrection(data,
                    Vector3f.from(to.x, to.y + event.getPlayer().getBaseOffset(), to.z));
            return;
        }
        data.safeLocation = event.getTo();
        data.lastPosition = null;
        if (event.getFrom().getLevel() == event.getTo().getLevel()) {
            data.grantGrace(GraceReason.TELEPORT, 0);
        } else {
            data.grantGrace(GraceReason.WORLD_CHANGE, TELEPORT_GRACE_MILLIS);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        plugin.concealer().unloadChunk(event.getLevel(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLevelUnload(LevelUnloadEvent event) {
        plugin.concealer().unloadLevel(event.getLevel());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        plugin.concealer().invalidate(event.getBlock().getLevel(), event.getBlock().getFloorX(),
                event.getBlock().getFloorZ());
        blockProcessor.handlePlace(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlaceValidation(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null) return;
        blockProcessor.inspectPlaceReach(event);
        if (event.isCancelled()) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined || data.bypass) return;
        if (player.isCreative() || player.isSpectator() || data.inGrace() || data.hasMovementCorrection()
                || data.hasPendingTeleport() || player.getRiding() != null
                || plugin.settings().disabledCheck(CheckType.FAST_PLACE_A.id())) {
            data.fastPlace().reset();
            return;
        }
        var early = data.fastPlace().inspect(event, data.inputSequence, System.nanoTime(),
                data.predictedSneaking && player.isSneaking());
        if (early == null) return;
        if (early.flag()) {
            fail(event, player, data, CheckType.FAST_PLACE_A, 1, early.detail(), true, false);
        } else {
            event.setCancelled();
            if (plugin.settings().devLogs()) {
                plugin.getLogger().info("FastPlace-A cancelled " + player.getName() + " " + early.detail());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockBreakValidation(BlockBreakEvent event) {
        if (!event.isCancelled() || event.isFastBreak()) blockProcessor.inspectBreak(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        plugin.concealer().invalidate(event.getBlock().getLevel(), event.getBlock().getFloorX(),
                event.getBlock().getFloorZ());
        blockProcessor.handleBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onReceive(PacketReceiveEvent event) {
        Player player = event.getPlayer();
        if (player == null) return;
        PlayerData playerData = players.get(player.getUniqueId());
        if (playerData == null || !playerData.joined || playerData.bypass) return;
        if (event.getPacket() instanceof NetworkStackLatencyPacket packet) {
            playerData.network.receiveLatency(packet.getCreationTime(), packet.isFromServer(), System.nanoTime());
            return;
        }
        // probes answered before this packet take effect before it, not at the next scheduler pass
        runAcknowledgments(playerData.network.beginInbound(event.getPacket()));
        blockProcessor.refreshLocalEdits(player, playerData);
        playerData.breaking().beginInput();
        playerData.fastPlace().beginPacket(player);
        BadPacketCheck.Result badPacket = badPacketCheck.inspect(player, playerData, event.getPacket());
        if (badPacket != null && !plugin.settings().disabledCheck(badPacket.check().id())) {
            if (event.getPacket() instanceof PlayerAuthInputPacket) {
                playerData.movementPacketDropped = true;
            }
            fail(event, player, playerData, badPacket.check(), 2, badPacket.detail(), true);
            if (badPacket.check() == CheckType.BAD_PACKET_E) {
                kick(player, playerData);
            } else if (badPacket.check() == CheckType.BAD_PACKET_D
                    && playerData.violations().level(CheckType.BAD_PACKET_D)
                            >= BAD_PACKET_D_KICK_VIOLATIONS) {
                kick(player, playerData);
            }
            return;
        }
        if (event.getPacket() instanceof PlayerAuthInputPacket packet) {
            inspectRiptideInput(event, player, playerData, packet);
            if (event.isCancelled()) return;
            if (packet.getClientTick() > playerData.lastTick) {
                playerData.clientEntities.tick();
                inspectClickRate(player, playerData, packet.getClientTick());
            }
            if (packet.getItemUseTransaction() != null) {
                inspectPlacement(player, playerData, packet.getItemUseTransaction().getTransaction());
            }
            inspectInventoryMove(player, playerData, packet);
            movementProcessor.inspectMovement(event, player, packet, blockProcessor);
        } else if (event.getPacket() instanceof ContainerClosePacket) {
            playerData.inventoryMove().reset();
            playerData.chestStealer().closeContainer();
        } else if (event.getPacket() instanceof ItemStackRequestPacket packet) {
            inspectInventory(player, playerData, packet);
        } else if (event.getPacket() instanceof PlayerActionPacket packet) {
            inspectPlayerAction(event, player, playerData, packet);
        } else if (event.getPacket() instanceof InteractPacket packet) {
            inspectInteract(event, player, playerData, packet);
        } else if (event.getPacket() instanceof InventoryTransactionPacket packet) {
            if (packet.getTransaction() instanceof ItemUseInventoryTransaction use) {
                if (use.getTriggerType() == ItemUseTriggerType.PLAYER_INPUT) playerData.clicks().clickRight();
                inspectPlacement(player, playerData, use);
            }
            if (packet.getTransaction() instanceof ItemUseOnActorInventoryTransaction attack
                    && attack.getActionType() == ItemUseOnActorActionType.ATTACK) {
                playerData.lastCombatNanos = System.nanoTime();
                playerData.combatTargetId = attack.getRuntimeId();
                playerData.combatTargetNanos = playerData.lastCombatNanos;
                playerData.clicks().clickAttack();
            }
            trackItemUseState(player, playerData, packet);
            movementProcessor.trackGlideBoost(player, playerData, packet);
            combatProcessor.inspectAttack(event, player, packet);
        }
    }

    private void inspectPlacement(Player player, PlayerData data, ItemUseInventoryTransaction use) {
        if (use == null || use.getActionType() != ItemUseActionType.PLACE) return;
        data.fastPlace().target(use.getPosition(), use.getTriggerType());
        if (use.getTriggerType() != ItemUseTriggerType.PLAYER_INPUT
                || use.getClientInteractPrediction() != ItemUsePredictedResult.SUCCESS
                || !data.modernItemUseProtocol || data.touchInput || data.inGrace() || data.hasMovementCorrection()
                || plugin.settings().disabledCheck(CheckType.SCAFFOLD_A.id())
                || !ScaffoldCheck.missesFullCubeFace(use.getClickPosition(), use.getFace())) return;
        var pos = use.getPosition();
        var frame = data.history.latest();
        if (pos == null || frame == null || data.history.worldChanged(data.clientWorld)) return;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        if (frame.coversBlock(x, y, z) && MovementCheckSupport.isFullCube(frame.blockAt(x, y, z), x, y, z)) {
            checkInteraction(player, data, CheckType.SCAFFOLD_A, "face=" + use.getFace() + " click=" + use.getClickPosition());
        }
    }

    private void inspectInventoryMove(Player player, PlayerData data, PlayerAuthInputPacket packet) {
        var settings = plugin.settings();
        boolean exempt = data.inGrace() || data.inGrace(GraceReason.VELOCITY) || data.hasMovementCorrection()
                || player.getRiding() != null || player.isSpectator() || player.isCreative()
                || settings.disabledCheck(CheckType.INV_MOVE_A.id());
        if (data.inventoryMove().movement(packet.getClientTick(), System.nanoTime(), packet.getMoveVector(),
                exempt, Math.max(0.02, settings.inventoryMoveInputThreshold()),
                Math.max(1, settings.inventoryMoveRequestWindowMs()), settings.inventoryMoveBufferThreshold())) {
            checkInteraction(player, data, CheckType.INV_MOVE_A, "movement across consecutive transfers");
        }
    }

    private void inspectInventory(Player player, PlayerData data, ItemStackRequestPacket packet) {
        if (player.isCreative() || player.isSpectator() || data.inGrace() || data.hasMovementCorrection()) return;
        long now = System.nanoTime();
        var settings = plugin.settings();
        if (!settings.disabledCheck(CheckType.INV_MOVE_A.id())) {
            data.inventoryMove().request(packet.getRequests(), now);
        }
        if (!settings.disabledCheck(CheckType.CHEST_STEALER_A.id())) {
            var chest = data.chestStealer().inspect(player, data, packet, now);
            if (chest.observed()) checkInteraction(player, data, CheckType.CHEST_STEALER_A, chest.detail());
        }
        if (!settings.disabledCheck(CheckType.AUTO_TOTEM_A.id())) {
            var totem = data.autoTotem().inspect(player, data, packet, now);
            if (totem.observed()) checkInteraction(player, data, CheckType.AUTO_TOTEM_A, totem.detail());
        }
    }

    private void checkInteraction(Player player, PlayerData data, CheckType check, String detail) {
        if (plugin.settings().disabledCheck(check.id())) return;
        var flag = data.interactions().record(check, detail, data.inputSequence, System.nanoTime());
        if (flag != null) {
            plugin.alert(player, check, flag.level(), flag.detail());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSend(PacketSendEvent event) {
        if (players.isEmpty()) return;
        Player player = event.getPlayer();
        if (player == null) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data != null && !data.bypass) outbound.process(event, player, data);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onFall(EntityFallEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data != null) data.noFall().observeFall(event.isCancelled(), event.getFallDistance());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || event.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data != null) data.noFall().observeDamage(event.getFinalDamage());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMeleeDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(event.getDamager() instanceof EntityLiving)) {
            return;
        }
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined) {
            return;
        }
        data.meleeKnockbackPending = true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWindChargeDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getDamager() instanceof EntityWindCharge charge)) return;
        registerWindCharge(player, charge);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWindChargeHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof EntityWindCharge charge)) return;
        for (Player player : plugin.getServer().getOnlinePlayers().values()) {
            if (player.getLevel() != charge.getLevel() || player.distanceSquared(charge) >= 4.0) continue;
            registerWindCharge(player, charge);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityMotion(EntityMotionEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined || event.getMotion() == null) return;
        var motion = event.getMotion();
        if (!Double.isFinite(motion.x) || !Double.isFinite(motion.y) || !Double.isFinite(motion.z)) return;
        Vector3 candidate = new Vector3(motion.x, motion.y, motion.z);
        Vector3 lunge = data.spearLungeCandidate();
        if (lunge != null && lunge.distance(candidate) <= 1.0E-6) {
            return;
        }
        data.addServerMotionCandidate(candidate);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpearStab(PlayerSpearStabEvent event) {
        Player player = event.getPlayer();
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined || !(event.getItem() instanceof ItemSpear spear)
                || !spear.canLunge(player)) return;
        int level = spear.getEnchantmentLevel(Enchantment.ID_LUNGE);
        var direction = player.getDirectionVector();
        direction.y = 0;
        if (direction.lengthSquared() == 0) return;
        direction = direction.normalize().multiply(0.5 + level * 0.4);
        var motion = player.getMotion();
        data.setSpearLungeCandidate(new Vector3(motion.x + direction.x, motion.y, motion.z + direction.z));
    }

    public void handleEarlyMovementRejection(Player player, MovementPreValidationResult result) {
        movementProcessor.handleEarlyMovementRejection(player, result);
    }

    private void inspectClickRate(Player player, PlayerData data, long tick) {
        var settings = plugin.settings();
        int limit = data.touchInput ? settings.combatTouchCpsLimit() : settings.combatCpsLimit();
        if (data.inGrace() || data.hasMovementCorrection() || settings.disabledCheck(CheckType.AUTOCLICKER_A.id())) {
            limit = 0;
        }
        var result = data.clicks().advance(tick, System.nanoTime(), limit);
        if (result.failed()) checkInteraction(player, data, CheckType.AUTOCLICKER_A, result.detail());
    }

    private void inspectPlayerAction(PacketReceiveEvent event, Player player, PlayerData data,
                                     PlayerActionPacket packet) {
        PlayerActionType type = packet.getAction();
        if (type == PlayerActionType.STOP_SLEEPING && !data.inBed && !player.isSleeping()
                && !MovementPacketProcessor.recentlySleeping(data)) {
            fail(event, player, data, CheckType.BAD_PACKET_K, 2, "not asleep", true);
            return;
        }
        if (type == PlayerActionType.START_SPIN_ATTACK) {
            var frame = data.history.latest();
            float yaw = frame == null ? (float) player.yaw : frame.yaw();
            float pitch = frame == null ? (float) player.pitch : frame.pitch();
            prepareRiptide(player, data, yaw, pitch, data.inputSequence);
        } else if (type == PlayerActionType.STOP_SPIN_ATTACK) {
            data.stopRiptide();
        }
    }

    private void inspectRiptideInput(PacketReceiveEvent event, Player player, PlayerData data,
                                     PlayerAuthInputPacket packet) {
        if (packet.getInputData().contains(PlayerAuthInputData.START_USING_ITEM)) {
            Item item = riptideTrident(player);
            if (item != null) {
                data.riptideUseStartTick = data.inputSequence + 1;
            }
        }
        if (packet.getInputData().contains(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            data.stopRiptide();
        }
        if (packet.getInputData().contains(PlayerAuthInputData.START_SPIN_ATTACK)) {
            Vector3f rotation = packet.getPlayerRotation();
            prepareRiptide(player, data, rotation.getY(), rotation.getX(),
                    data.inputSequence + 1);
        }
    }

    private void prepareRiptide(Player player, PlayerData data, float yaw, float pitch,
                                long actionTick) {
        Item trident = riptideTrident(player);
        int level = trident == null ? 0
                : trident.getEnchantmentLevel(Enchantment.ID_TRIDENT_RIPTIDE);
        boolean validItem = trident != null && level >= 1;
        long chargedTicks = data.riptideUseStartTick == Long.MIN_VALUE
                ? Long.MIN_VALUE : actionTick - data.riptideUseStartTick;
        boolean charged = chargedTicks >= RIPTIDE_CHARGE_TICKS;
        // PlayerAction and PlayerAuthInput may report the same start. Ignore only an
        // uncharged duplicate; a fully charged start can legitimately replace a spin
        // which is ending on this very input tick.
        if (data.riptideActive() && !charged) {
            return;
        }
        if (!validItem || !charged || player.getRiding() != null) {
            data.clearRiptideCandidates();
            return;
        }

        data.riptideUseStartTick = Long.MIN_VALUE;
        // launched from the simulated ground; the head test decides the in-water variant
        FloatVector impulse = RiptidePhysics.impulse(yaw, pitch, level, data.motion().onGround(),
                data.motion().inWater(), data.motion().headInWater());
        Vector3 current = data.predictedVelocity == null ? Vector3.ZERO : data.predictedVelocity;
        // binary32 addition, as the spin start adds the push to the stored velocity
        Vector3 combined = data.motion().immobile() ? current
                : new Vector3((float) current.x + impulse.x(), (float) current.y + impulse.y(),
                        (float) current.z + impulse.z());
        data.setRiptideCandidates(List.of(combined));
    }

    private static Item riptideTrident(Player player) {
        Item mainHand = player.getInventory().getItemInMainHand();
        if (mainHand != null && !mainHand.isNull() && ItemID.TRIDENT.equals(mainHand.getId())
                && mainHand.getEnchantmentLevel(Enchantment.ID_TRIDENT_RIPTIDE) >= 1) {
            return mainHand;
        }
        Item offhand = player.getOffhandInventory().getItem(0);
        if (offhand != null && !offhand.isNull() && ItemID.TRIDENT.equals(offhand.getId())
                && offhand.getEnchantmentLevel(Enchantment.ID_TRIDENT_RIPTIDE) >= 1) {
            return offhand;
        }
        return null;
    }

    private void inspectInteract(PacketReceiveEvent event, Player player, PlayerData data,
                                 InteractPacket packet) {
        InteractPacket.Action action = packet.getAction();
        if (action == InteractPacket.Action.OPEN_INVENTORY
                || action == InteractPacket.Action.INVALID) {
            return;
        }
        long target = packet.getTargetRuntimeID();
        if (target == 0 || target == player.getId() || data.inGrace()
                || data.inGrace(GraceReason.ENTITY_DESPAWN)) {
            return;
        }
        if (player.getLevel().getEntity(target) != null
                || data.clientEntities.view(target) != null
                || data.clientEntities.isProjectile(target)) {
            return;
        }
        fail(event, player, data, CheckType.BAD_PACKET_L, 2, "target=" + target, true);
    }

    private void trackItemUseState(Player player, PlayerData data, InventoryTransactionPacket packet) {
        if (packet.getTransaction() instanceof ItemReleaseInventoryTransaction release) {
            // A release can be an interruption. Only a consumption event completes the sample.
            if (release.getHand() == HandSlot.OFFHAND
                    || release.getSlot() != player.getInventory().getHeldItemIndex()) data.fastUse().reset();
            data.motion().consuming(false);
            return;
        }
        if (!(packet.getTransaction() instanceof ItemUseInventoryTransaction transaction)
                || transaction.getActionType() != ItemUseActionType.USE) {
            return;
        }
        Item item = player.getInventory().getItemInMainHand();
        ItemData used = transaction.getItem();
        if (used != null && used.getDefinition() != null
                && ItemID.TRIDENT.equals(used.getDefinition().getIdentifier())
                && riptideTrident(player) != null) {
            data.riptideUseStartTick = data.inputSequence;
        }
        if (item == null || item.isNull() || !item.isConsumable() || transaction.getHand() == HandSlot.OFFHAND) {
            data.fastUse().reset();
            return;
        }
        if (item.getUseDuration() > 0.0f) data.motion().consuming(true);
        if (data.inGrace() || data.hasMovementCorrection() || player.isCreative() || player.isSpectator()
                || plugin.settings().disabledCheck(CheckType.FAST_USE_A.id())
                || transaction.getSlot() != player.getInventory().getHeldItemIndex()
                || used == null || used.getDefinition() == null
                || !item.getId().equals(used.getDefinition().getIdentifier())
                || (used.isUsingNetId() && !Integer.valueOf(used.getNetId()).equals(item.getNetId()))) {
            data.fastUse().reset();
            return;
        }
        // PowerNukkitX can complete consumption on another USE transaction.
        if (!player.isUsingItem(item.getId())) {
            data.fastUse().start(item.getId(), transaction.getSlot(), item.getNetId(), item.getUsingTicks(),
                    data.inputSequence, data.lastTick, System.nanoTime());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        PlayerData data = players.get(player.getUniqueId());
        if (data == null) return;
        Item item = event.getItem();
        if (event.isCancelled() || item == null) {
            data.fastUse().reset();
            return;
        }
        String detail = data.fastUse().consumed(item.getId(), player.getInventory().getHeldItemIndex(),
                item.getNetId(), data.inputSequence, data.lastTick, System.nanoTime());
        if (detail != null && data.joined && !data.bypass && !data.inGrace() && !data.hasMovementCorrection()
                && !player.isCreative() && !player.isSpectator()
                && !plugin.settings().disabledCheck(CheckType.FAST_USE_A.id())) {
            checkInteraction(player, data, CheckType.FAST_USE_A, detail);
        }
    }

    private void fail(Cancellable event, Player player, PlayerData data, CheckType check,
                      double amount, String detail, boolean cancel) {
        fail(event, player, data, check, amount, detail, cancel, true);
    }

    private void fail(Cancellable event, Player player, PlayerData data, CheckType check,
                      double amount, String detail, boolean cancel, boolean setback) {
        if (plugin.settings().disabledCheck(check.id())) {
            return;
        }
        double vl = data.violations().add(check, amount);
        long now = System.nanoTime();
        if (check == CheckType.SIMULATION) {
            data.exemptBreakReach(now);
            data.exemptBadPacketM(now);
        }
        if (now - data.lastAlertNanos > 300_000_000L) {
            plugin.alert(player, check, vl, detail);
            data.lastAlertNanos = now;
        }
        if (cancel) event.setCancelled();
        double setbackThreshold = Math.max(1.0, plugin.settings().setbackViolations());
        if (setback && cancel && MovementCheckSupport.isMovementCheck(check) && vl >= setbackThreshold) {
            movementProcessor.scheduleMovementCorrection(player, data);
        }
    }

    private void kick(Player player, PlayerData data) {
        kick(player, data, "Invalid packet");
    }

    private void kick(Player player, PlayerData data, String reason) {
        if (data.kickScheduled) {
            return;
        }
        data.kickScheduled = true;
        plugin.getServer().getScheduler().scheduleTask(plugin, () -> {
            if (player.isOnline()) player.kick(reason, false);
        });
    }

    private PlayerData data(Player player) {
        return players.computeIfAbsent(player.getUniqueId(), ignored -> {
            PlayerData created = new PlayerData();
            created.safeLocation = player.getLocation();
            created.grantGrace(GraceReason.CHUNK_LOADING, GRACE_MILLIS);
            return created;
        });
    }

    private void runAcknowledgments(List<Runnable> callbacks) {
        if (callbacks.isEmpty()) return;
        if (plugin.getServer().isPrimaryThread()) {
            callbacks.forEach(Runnable::run);
        } else {
            plugin.getServer().getScheduler().scheduleTask(plugin, () -> callbacks.forEach(Runnable::run));
        }
    }

    private void registerWindCharge(Player player, EntityWindCharge charge) {
        PlayerData data = players.get(player.getUniqueId());
        if (data == null || !data.joined) return;
        Vector3 predicted = data.predictedVelocity == null ? Vector3.ZERO : data.predictedVelocity;
        double pushX = (player.x - charge.x) * 0.20;
        double pushZ = (player.z - charge.z) * 0.20;
        Vector3 pnx = new Vector3(predicted.x * 0.5 + pushX,
                predicted.y * 0.5 + 0.60, predicted.z * 0.5 + pushZ);
        Vector3 bedrockRadial = predicted.add(pushX, 1.05, pushZ);
        Vector3 bedrockVertical = predicted.add(0, 1.05, 0);
        data.setWindChargeCandidates(List.of(pnx, bedrockRadial, bedrockVertical));
    }
}
