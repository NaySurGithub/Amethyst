package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3f;
import org.powernukkitx.Player;
import org.powernukkitx.entity.effect.EffectType;
import org.powernukkitx.level.GameRule;

/** Compares a simulated landing with the server events observed for the same fall. */
public final class NoFallCheck {
    private static final double DAMAGE_THRESHOLD = 3.255;
    private static final long OBSERVATION_NANOS = 750_000_000L;

    private double simulatedFallDistance;
    private long pendingFallTick = -1;
    private long pendingFallInputSequence;
    private long pendingFallDeadlineNanos;
    private int noFallBuffer;
    private double pendingFallDistance;
    private double pendingFallDamage;
    private boolean fallEventObserved;
    private boolean fallEventCancelled;
    private double observedServerFallDistance;
    private boolean fallDamageObserved;
    private double observedFallDamage;

    public void observeFall(boolean cancelled, double distance) {
        if (pendingFallTick < 0) return;
        fallEventObserved = true;
        fallEventCancelled = cancelled;
        observedServerFallDistance = distance;
    }

    public void observeDamage(double damage) {
        if (pendingFallTick < 0) return;
        fallDamageObserved = true;
        observedFallDamage = damage;
    }

    void startObservation(double distance, double damage, long tick, long inputSequence, long now) {
        reset();
        pendingFallDistance = distance;
        pendingFallDamage = damage;
        pendingFallTick = tick;
        pendingFallInputSequence = inputSequence;
        pendingFallDeadlineNanos = now + OBSERVATION_NANOS;
    }

    /** Returns evidence only after repeated missing damage on uncancelled landings. */
    public Result validate(long tick, long inputSequence, long now) {
        if (pendingFallTick < 0 || tick <= pendingFallTick
                || inputSequence - pendingFallInputSequence < 3 || now < pendingFallDeadlineNanos) {
            return null;
        }
        boolean missing = pendingFallDamage > 0 && fallEventObserved && !fallEventCancelled
                && observedServerFallDistance > DAMAGE_THRESHOLD && !fallDamageObserved;
        Result result = null;
        if (missing) {
            if (++noFallBuffer >= 2) {
                noFallBuffer = 1;
                result = new Result(pendingFallDistance, pendingFallDamage, observedFallDamage);
            }
        } else {
            noFallBuffer = Math.max(0, noFallBuffer - 1);
        }
        reset();
        return result;
    }

    public void clear() {
        reset();
        noFallBuffer = 0;
    }

    public void reset() {
        simulatedFallDistance = 0;
        pendingFallTick = -1;
        pendingFallInputSequence = 0;
        pendingFallDeadlineNanos = 0;
        pendingFallDistance = 0;
        pendingFallDamage = 0;
        fallEventObserved = false;
        fallEventCancelled = false;
        observedServerFallDistance = 0;
        fallDamageObserved = false;
        observedFallDamage = 0;
    }

    public void update(Player player, Vector3f lastPosition, Vector3f position,
                       boolean previousGround, boolean onGround, long tick, long inputSequence) {
        if (fallResetEnvironment(player, position)) {
            reset();
            return;
        }
        double deltaY = lastPosition == null ? 0 : position.getY() - lastPosition.getY();
        if (deltaY > 0) simulatedFallDistance = 0;
        else if (!onGround && deltaY < 0) simulatedFallDistance += -deltaY;

        if (!previousGround && onGround && simulatedFallDistance > DAMAGE_THRESHOLD) {
            double distance = simulatedFallDistance;
            int jumpLevel = player.hasEffect(EffectType.JUMP_BOOST)
                    ? player.getEffect(EffectType.JUMP_BOOST).getLevel() : 0;
            int feetY = (int) Math.floor(position.getY() - player.getBaseOffset());
            var below = player.getLevel().getBlock((int) Math.floor(position.getX()), feetY - 1,
                    (int) Math.floor(position.getZ()));
            boolean fallDamage = player.getLevel().getGameRules().getBoolean(GameRule.FALL_DAMAGE)
                    && below.useDefaultFallDamage();
            double damage = fallDamage ? Math.max(0, distance - DAMAGE_THRESHOLD - jumpLevel) : 0;
            if (damage <= 0) {
                reset();
                return;
            }
            startObservation(distance, damage, tick, inputSequence, System.nanoTime());
        }
        if (onGround) simulatedFallDistance = 0;
    }

    private static boolean fallResetEnvironment(Player player, Vector3f position) {
        if (player.isGliding() || player.hasEffect(EffectType.SLOW_FALLING)) return true;
        int x = (int) Math.floor(position.getX());
        int feetY = (int) Math.floor(position.getY() - player.getBaseOffset());
        int z = (int) Math.floor(position.getZ());
        var inside = player.getLevel().getBlock(x, feetY, z);
        var below = player.getLevel().getBlock(x, feetY - 1, z);
        String insideId = inside.getId();
        String belowId = below.getId();
        return player.isTouchingWater() || player.isInsideOfWater() || player.isInsideOfLava()
                || insideId.contains("water") || insideId.contains("lava") || inside.canBeClimbed()
                || insideId.contains("web") || insideId.contains("scaffolding")
                || insideId.contains("powder_snow") || belowId.contains("slime")
                || insideId.contains("fence") || belowId.contains("fence");
    }

    public record Result(double distance, double expectedDamage, double receivedDamage) {
    }
}
