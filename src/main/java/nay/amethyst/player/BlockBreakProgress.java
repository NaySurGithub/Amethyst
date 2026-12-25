package nay.amethyst.player;

import org.cloudburstmc.math.vector.Vector3i;

/** One active block and the player's recent attempts to finish mining too early. */
public final class BlockBreakProgress {
    private Vector3i breakingBlock;
    private String breakingBlockId;
    private long breakStartedNanos;
    private long requiredBreakNanos;
    private double breakProgress;
    private long breakProgressTick = Long.MIN_VALUE;
    private int earlyBreakAttempts;
    private long earlyBreakWindowNanos;

    public void start(Vector3i position, String id, long now, long requiredNanos) {
        breakingBlock = position;
        breakingBlockId = id;
        breakStartedNanos = now;
        requiredBreakNanos = requiredNanos;
        breakProgress = 0;
        breakProgressTick = Long.MIN_VALUE;
    }

    public boolean targets(Vector3i position) {
        return breakingBlock != null && breakingBlock.equals(position);
    }

    public boolean matches(Vector3i position, String id) {
        return targets(position) && id.equals(breakingBlockId);
    }

    public long requiredNanos() {
        return requiredBreakNanos;
    }

    public long elapsedNanos(long now) {
        return now - breakStartedNanos;
    }

    public double progress() {
        return breakProgress;
    }

    public void advance(long clientTick) {
        if (breakProgressTick == clientTick || requiredBreakNanos <= 0
                || requiredBreakNanos == Long.MAX_VALUE) return;
        double requiredTicks = Math.max(1.0, requiredBreakNanos / 50_000_000.0);
        breakProgress = Math.min(1.0, breakProgress + 1.0 / requiredTicks);
        breakProgressTick = clientTick;
    }

    public boolean registerEarlyBreak(long now) {
        if (earlyBreakWindowNanos == 0
                || now - earlyBreakWindowNanos > 5_000_000_000L) {
            earlyBreakWindowNanos = now;
            earlyBreakAttempts = 0;
        }
        earlyBreakAttempts++;
        if (earlyBreakAttempts < 8) return false;
        earlyBreakAttempts = 0;
        earlyBreakWindowNanos = now;
        return true;
    }

    public void abort() {
        breakingBlock = null;
        breakingBlockId = null;
        breakStartedNanos = 0;
        requiredBreakNanos = 0;
        breakProgress = 0;
        breakProgressTick = Long.MIN_VALUE;
    }

    public void clear() {
        abort();
        earlyBreakAttempts = 0;
        earlyBreakWindowNanos = 0;
    }
}
