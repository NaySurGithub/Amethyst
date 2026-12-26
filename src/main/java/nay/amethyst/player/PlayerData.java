package nay.amethyst.player;

import nay.amethyst.check.AutoTotemCheck;
import nay.amethyst.check.BacktrackStats;
import nay.amethyst.check.ChestStealerCheck;
import nay.amethyst.check.FastPlaceCheck;
import nay.amethyst.check.FastUseCheck;
import nay.amethyst.check.HitboxStats;
import nay.amethyst.check.InventoryMoveCheck;
import nay.amethyst.check.NoFallCheck;
import nay.amethyst.check.TimerCheck;
import nay.amethyst.network.NetworkTimeline;
import nay.amethyst.simulation.movement.AuthoritativeMotionState;
import nay.amethyst.simulation.movement.AuthoritativeMovementPipeline;
import nay.amethyst.simulation.movement.MovementOptions;
import nay.amethyst.world.ClientEntityTracker;
import nay.amethyst.world.ClientWorldTracker;
import nay.amethyst.world.CompensatedHistory;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.powernukkitx.level.Location;
import org.powernukkitx.math.Vector3;

import java.util.ArrayList;
import java.util.List;

public final class PlayerData {
    private static final long VELOCITY_GRACE_MILLIS = 1500;
    private static final long BREAK_REACH_EXEMPT_NANOS = 1_000_000_000L;
    private static final long BAD_PACKET_M_EXEMPT_NANOS = 1_200_000_000L;
    public boolean joined;
    public boolean touchInput;
    public boolean modernItemUseProtocol;
    public boolean setbackTeleportPending;
    private final MovementTransitions transitions = new MovementTransitions();
    private boolean simulationCorrectionEpisode;
    private long breakReachExemptUntilNanos;
    private long badPacketMExemptUntilNanos;
    public int simulationMismatchFrames;
    public int phaseFrames;
    public Vector3 phaseEntry;
    public double simulationOffsetBuffer;
    public boolean nearServerMotionTick;
    public volatile boolean movementPacketDropped;
    public volatile boolean kickScheduled;
    public volatile boolean meleeKnockbackPending;
    public Vector3 expectedMeleeKnockback;
    public int meleeKnockbackTicks;
    public double meleeKnockbackObserved;
    public double meleeKnockbackExpected;
    public double velocityBuffer;
    public int airStallBuffer;
    public int sprintFoodBuffer;
    public int sprintUseBuffer;
    public boolean wasSprinting;
    public boolean wasLevitating;
    public long lastGlideTick = Long.MIN_VALUE;
    public long lastSleepingTick = Long.MIN_VALUE;
    public boolean inBed;
    public int vehicleClaimBuffer;
    /** Bed the current teleport exemption was granted for; the exemption ends away from it. */
    public Vector3 bedAnchor;
    /** amethyst.bypass, refreshed once a tick: asking the permission on every packet adds up. */
    public volatile boolean bypass;
    public final BacktrackStats backtrack = new BacktrackStats();
    public final HitboxStats hitbox = new HitboxStats();
    /** Entity last attacked: its movement is confirmed packet by packet, never batched. */
    public volatile long combatTargetId = -1;
    public volatile long combatTargetNanos;
    public long lastGlideStartTick = Long.MIN_VALUE;
    public long riptideUseStartTick = Long.MIN_VALUE;
    /** Last verified packet position, including the player height offset. */
    public Vector3 lastVerifiedPosition;
    public boolean lastVerifiedOnGround;
    public Vector3 lastVerifiedVehiclePosition;
    private DirectSetback directSetback;
    public boolean sawNonZeroClientTick;
    public long lastRidingNanos;
    public long lastCombatNanos;
    public long lastTick = -1;
    public long inputSequence;
    private final BlockBreakProgress breaking = new BlockBreakProgress();
    public Vector3f lastPosition;
    public Vector2f lastInteractRotation;
    public Vector3 authoritativePosition;
    public Vector3 predictedVelocity = Vector3.ZERO;
    public boolean predictedOnGround;
    public boolean predictedSneaking;
    public boolean clientSwimming;
    public boolean clientCrawling;
    public double clientWidth = Double.NaN;
    public double clientScale = Double.NaN;
    public boolean stuckInCollider;
    public boolean gliding;
    public int glideBoostTicks;
    public Location safeLocation;
    private final GracePeriods gracePeriods = new GracePeriods();
    public long lastAlertNanos;
    public long vehicleId = -1;
    public boolean vehicleInputConfirmed;
    public int vehicleWarmupPackets;
    public Vector3 predictedVehicleVelocity = Vector3.ZERO;
    public double vehicleBuffer;
    private final TimerCheck timer = new TimerCheck();
    private final NoFallCheck noFall = new NoFallCheck();
    private final ViolationTracker violations = new ViolationTracker();
    private final InteractionTracker interactions = new InteractionTracker(violations);
    private final FastPlaceCheck fastPlace = new FastPlaceCheck();
    private final FastUseCheck fastUse = new FastUseCheck();
    private final InventoryMoveCheck inventoryMove = new InventoryMoveCheck();
    private final AutoTotemCheck autoTotem = new AutoTotemCheck();
    private final ChestStealerCheck chestStealer = new ChestStealerCheck();
    private final ClickWindow clicks = new ClickWindow();
    public final CompensatedHistory history = new CompensatedHistory();
    public final ClientEntityTracker clientEntities = new ClientEntityTracker();
    public final ClientWorldTracker clientWorld = new ClientWorldTracker();
    public final ClientPlayerState clientPlayer = new ClientPlayerState();
    public final NetworkTimeline network = new NetworkTimeline();
    private AuthoritativeMotionState motion = new AuthoritativeMotionState();
    private AuthoritativeMovementPipeline movementPipeline = new AuthoritativeMovementPipeline(
            motion, MovementOptions.defaults());
    private long velocityEpoch;
    private List<Vector3> windChargeCandidates = List.of();
    private long windChargeUntilInputSequence;
    private Vector3 spearLungeCandidate;
    private long spearLungeUntilInputSequence;
    private List<Vector3> riptideCandidates = List.of();
    private long riptideUntilInputSequence;
    private final List<Vector3> serverMotionCandidates = new ArrayList<>();
    private long serverMotionUntilInputSequence;

    public BlockBreakProgress breaking() {
        return breaking;
    }

    public TimerCheck timer() {
        return timer;
    }

    public NoFallCheck noFall() {
        return noFall;
    }

    public ViolationTracker violations() {
        return violations;
    }

    public ClickWindow clicks() {
        return clicks;
    }

    public AuthoritativeMotionState motion() {
        return motion;
    }

    public AuthoritativeMovementPipeline movementPipeline() {
        return movementPipeline;
    }

    public InteractionTracker interactions() {
        return interactions;
    }

    public FastPlaceCheck fastPlace() {
        return fastPlace;
    }

    public FastUseCheck fastUse() {
        return fastUse;
    }

    public InventoryMoveCheck inventoryMove() {
        return inventoryMove;
    }

    public AutoTotemCheck autoTotem() {
        return autoTotem;
    }

    public ChestStealerCheck chestStealer() {
        return chestStealer;
    }

    public MovementTransitions transitions() {
        return transitions;
    }

    public boolean hasPendingTeleport() {
        return transitions.hasPendingTeleport();
    }

    public boolean beginMovementCorrection() {
        return transitions.beginCorrection(System.nanoTime());
    }

    public boolean hasMovementCorrection() {
        return transitions.hasCorrection(System.nanoTime());
    }

    public void finishMovementCorrection() {
        transitions.finishCorrection();
    }

    /** Replaces, rather than extends, the one-second BreakReach exemption. */
    public synchronized void exemptBreakReach(long nowNanos) {
        breakReachExemptUntilNanos = nowNanos + BREAK_REACH_EXEMPT_NANOS;
    }

    public synchronized boolean breakReachExempt(long nowNanos) {
        return nowNanos < breakReachExemptUntilNanos;
    }

    public synchronized void exemptBadPacketM(long nowNanos) {
        badPacketMExemptUntilNanos = nowNanos + BAD_PACKET_M_EXEMPT_NANOS;
    }

    public synchronized boolean badPacketMExempt(long nowNanos) {
        return nowNanos < badPacketMExemptUntilNanos;
    }

    public synchronized boolean beginSimulationCorrectionEpisode() {
        if (simulationCorrectionEpisode) return false;
        simulationCorrectionEpisode = true;
        return true;
    }

    public synchronized void finishSimulationCorrectionEpisode() {
        simulationCorrectionEpisode = false;
        simulationMismatchFrames = 0;
    }

    public synchronized void stageDirectSetback(Vector3f packetPosition, boolean onGround) {
        directSetback = new DirectSetback(packetPosition, onGround);
    }

    public synchronized DirectSetback consumeDirectSetback() {
        DirectSetback setback = directSetback;
        directSetback = null;
        return setback;
    }

    public synchronized void clearDirectSetback() {
        directSetback = null;
    }

    public synchronized long velocityEpoch() {
        return velocityEpoch;
    }

    /** Ignore acknowledgments from before the last teleport or movement reset. */
    public synchronized boolean acknowledgeVelocity(long epoch) {
        if (epoch != velocityEpoch) return false;
        gracePeriods.grant(GraceReason.VELOCITY, VELOCITY_GRACE_MILLIS);
        return true;
    }

    public synchronized void clearVelocities() {
        velocityEpoch++;
        windChargeCandidates = List.of();
        windChargeUntilInputSequence = 0;
        spearLungeCandidate = null;
        spearLungeUntilInputSequence = 0;
        stopRiptide();
        serverMotionCandidates.clear();
        serverMotionUntilInputSequence = 0;
        gracePeriods.revoke(GraceReason.VELOCITY);
    }

    public synchronized void setWindChargeCandidates(List<Vector3> candidates) {
        windChargeCandidates = List.copyOf(candidates);
        windChargeUntilInputSequence = inputSequence + 12;
    }

    public synchronized List<Vector3> windChargeCandidates() {
        if (inputSequence > windChargeUntilInputSequence) {
            windChargeCandidates = List.of();
        }
        return windChargeCandidates;
    }

    public synchronized void clearWindChargeCandidates() {
        windChargeCandidates = List.of();
        windChargeUntilInputSequence = 0;
    }

    public void endGrace(GraceReason reason) {
        gracePeriods.revoke(reason);
    }

    public synchronized void setSpearLungeCandidate(Vector3 candidate) {
        spearLungeCandidate = candidate;
        spearLungeUntilInputSequence = inputSequence + 10;
    }

    public synchronized Vector3 spearLungeCandidate() {
        if (inputSequence > spearLungeUntilInputSequence) clearSpearLungeCandidate();
        return spearLungeCandidate;
    }

    public synchronized void clearSpearLungeCandidate() {
        spearLungeCandidate = null;
        spearLungeUntilInputSequence = 0;
    }

    public synchronized void setRiptideCandidates(List<Vector3> candidates) {
        riptideCandidates = List.copyOf(candidates);
        riptideUntilInputSequence = inputSequence + 4;
    }

    public synchronized List<Vector3> riptideCandidates() {
        if (inputSequence > riptideUntilInputSequence) clearRiptideCandidates();
        return riptideCandidates;
    }

    public synchronized boolean riptideActive() {
        return !riptideCandidates().isEmpty() || motion.riptideActive();
    }

    public synchronized void clearRiptideCandidates() {
        riptideCandidates = List.of();
        riptideUntilInputSequence = 0;
    }

    public synchronized void stopRiptide() {
        clearRiptideCandidates();
        motion.stopRiptide();
    }

    public synchronized void addServerMotionCandidate(Vector3 candidate) {
        serverMotionCandidates.add(candidate);
        while (serverMotionCandidates.size() > 6) serverMotionCandidates.removeFirst();
        serverMotionUntilInputSequence = inputSequence + 12;
    }

    public synchronized List<Vector3> serverMotionCandidates() {
        if (inputSequence > serverMotionUntilInputSequence) clearServerMotionCandidates();
        return List.copyOf(serverMotionCandidates);
    }

    public synchronized boolean matchesServerMotion(Vector3 velocity) {
        return serverMotionCandidates().stream().anyMatch(candidate -> candidate.distance(velocity) <= 0.01);
    }

    /** Consumes a server impulse candidate closely matching the observed movement. */
    public synchronized boolean claimMatchingServerMotion(Vector3... observedMotions) {
        for (Vector3 candidate : serverMotionCandidates()) {
            for (Vector3 observed : observedMotions) {
                if (matchesServerMotion(candidate, observed)) {
                    clearServerMotionCandidates();
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the movement heads roughly along an armed impulse, without consuming it. */
    public synchronized boolean nearServerMotion(Vector3... observedMotions) {
        for (Vector3 candidate : serverMotionCandidates()) {
            for (Vector3 observed : observedMotions) {
                if (alignedWithServerMotion(candidate, observed)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesServerMotion(Vector3 candidate, Vector3 observed) {
        return Math.sqrt(observed.lengthSquared()) >= 0.08
                && candidate.distance(observed) <= 0.15;
    }

    private static boolean alignedWithServerMotion(Vector3 candidate, Vector3 observed) {
        double candidateLength = Math.sqrt(candidate.lengthSquared());
        double observedLength = Math.sqrt(observed.lengthSquared());
        if (candidateLength < 0.15 || observedLength < 0.15) {
            return false;
        }

        double scale = observedLength / candidateLength;
        if (scale < 0.6 || scale > 1.4) {
            return false;
        }

        double alignment = (candidate.x * observed.x
                + candidate.y * observed.y
                + candidate.z * observed.z) / (candidateLength * observedLength);
        return alignment >= 0.9;
    }

    public synchronized void clearServerMotionCandidates() {
        serverMotionCandidates.clear();
        serverMotionUntilInputSequence = 0;
    }

    /** Resets transient check state and starts an exemption for the supplied transition. */
    public void grantGrace(GraceReason reason, long millis) {
        gracePeriods.clear();
        gracePeriods.grant(reason, millis);
        bedAnchor = null;
        inputSequence = 0;
        transitions.reset();
        simulationCorrectionEpisode = false;
        simulationMismatchFrames = 0;
        simulationOffsetBuffer = 0.0;
        nearServerMotionTick = false;
        lastVerifiedPosition = null;
        lastVerifiedOnGround = false;
        lastVerifiedVehiclePosition = null;
        meleeKnockbackPending = false;
        expectedMeleeKnockback = null;
        meleeKnockbackTicks = 0;
        meleeKnockbackObserved = 0.0;
        meleeKnockbackExpected = 0.0;
        velocityBuffer = 0.0;
        timer.reset();
        airStallBuffer = 0;
        sprintFoodBuffer = 0;
        sprintUseBuffer = 0;
        wasSprinting = false;
        wasLevitating = false;
        lastGlideTick = Long.MIN_VALUE;
        lastSleepingTick = Long.MIN_VALUE;
        inBed = false;
        vehicleClaimBuffer = 0;
        lastGlideStartTick = Long.MIN_VALUE;
        interactions.resetPending();
        fastPlace.reset();
        fastUse.reset();
        clicks.reset();
        riptideUseStartTick = Long.MIN_VALUE;
        directSetback = null;
        phaseFrames = 0;
        phaseEntry = null;
        resetMovementPipeline();
        inventoryMove.reset();
        autoTotem.reset();
        chestStealer.reset();
        lastRidingNanos = 0;
        lastCombatNanos = 0;
        predictedVelocity = Vector3.ZERO;
        authoritativePosition = null;
        stuckInCollider = false;
        gliding = false;
        glideBoostTicks = 0;
        predictedOnGround = false;
        predictedSneaking = false;
        clientSwimming = false;
        clientCrawling = false;
        clientWidth = Double.NaN;
        clientScale = Double.NaN;
        resetVehicle();
        noFall.clear();
        breaking.clear();
        history.clear();
        clientWorld.clear();
        clearVelocities();
    }

    /** A setback must never cross a stretch of creative or spectator travel. */
    public void changePredictionMode(boolean supported, Location serverPosition, boolean onGround) {
        motion.supportedGameMode(supported);
        motion.onGround(onGround);
        predictedOnGround = onGround;
        finishSimulationCorrectionEpisode();
        simulationOffsetBuffer = 0.0;
        airStallBuffer = 0;
        noFall.reset();
        lastVerifiedPosition = null;
        lastVerifiedOnGround = false;
        safeLocation = serverPosition;
    }

    public synchronized void resetMovementPipeline() {
        lastInteractRotation = null;
        clearRiptideCandidates();
        AuthoritativeMotionState previous = motion;
        motion = new AuthoritativeMotionState();
        motion.adoptAcknowledged(previous);
        movementPipeline = new AuthoritativeMovementPipeline(motion, MovementOptions.defaults());
    }

    public record DirectSetback(Vector3f packetPosition, boolean onGround) {
    }

    /** Teleport grace ends when the ordered network callback runs or the probe expires. */
    public boolean inGrace() {
        return hasPendingTeleport()
                || gracePeriods.active(GraceReason.TELEPORT)
                || gracePeriods.active(GraceReason.WORLD_CHANGE)
                || gracePeriods.active(GraceReason.CHUNK_LOADING)
                || gracePeriods.active(GraceReason.EFFECT_CHANGE);
    }

    /** Returns whether the supplied reason-specific exemption is still active. */
    public boolean inGrace(GraceReason reason) {
        return gracePeriods.active(reason);
    }

    /** Extends a reason-specific exemption without resetting tracked player state. */
    public void grantGracePeriod(GraceReason reason, long millis) {
        gracePeriods.grant(reason, millis);
    }

    public void resetVehicle() {
        vehicleId = -1;
        vehicleInputConfirmed = false;
        vehicleWarmupPackets = 0;
        predictedVehicleVelocity = Vector3.ZERO;
        vehicleBuffer = 0;
        stuckInCollider = false;
    }
}
