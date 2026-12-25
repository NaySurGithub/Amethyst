package nay.amethyst.player;

import java.util.Locale;

/** Samples explicit attack and use transactions independently. Swing animations can accompany attacks. */
public final class ClickWindow {
    private static final int WINDOW_TICKS = 20;
    private static final int REQUIRED_WINDOWS = 3;
    private static final long SECOND_NANOS = 1_000_000_000L;
    private static final long MIN_WINDOW_NANOS = 900_000_000L;
    private static final long MIN_GAP_NANOS = 10_000_000L;
    private static final long MAX_GAP_NANOS = 100_000_000L;

    private final Channel attacks = new Channel();
    private final Channel uses = new Channel();
    private int limit;
    private int ticks;
    private long previousTick;
    private long previousNanos;
    private long startNanos;

    public synchronized void clickAttack() {
        attacks.current++;
    }

    public synchronized void clickRight() {
        uses.current++;
    }

    /** A pause, a catch-up burst, or missing inputs make both current samples unreliable. */
    public synchronized Result advance(long clientTick, long now, int cpsLimit) {
        long gap = now - previousNanos;
        if (cpsLimit <= 0 || limit != cpsLimit || clientTick != previousTick + 1
                || gap < MIN_GAP_NANOS || gap > MAX_GAP_NANOS) {
            reset();
            limit = cpsLimit;
            startNanos = now;
            previousNanos = now;
            previousTick = clientTick;
            return Result.CLEAN;
        }

        previousTick = clientTick;
        previousNanos = now;
        attacks.endTick();
        uses.endTick();
        if (++ticks < WINDOW_TICKS) return Result.CLEAN;

        long elapsed = now - startNanos;
        ticks = 0;
        startNanos = now;
        if (elapsed < MIN_WINDOW_NANOS) {
            attacks.reset();
            uses.reset();
            return Result.CLEAN;
        }
        double attackRate = attacks.finish(elapsed, limit);
        double useRate = uses.finish(elapsed, limit);
        if (attackRate == 0 && useRate == 0) return Result.CLEAN;
        return new Result(true, String.format(Locale.ROOT,
                "action=%s minimum-cps=%.2f limit=%d windows=%d",
                attackRate >= useRate ? "attack" : "use", Math.max(attackRate, useRate),
                limit, REQUIRED_WINDOWS));
    }

    public synchronized void reset() {
        limit = 0;
        ticks = 0;
        attacks.reset();
        uses.reset();
    }

    private static final class Channel {
        private int current;
        private int total;
        private int busiest;
        private int activeTicks;
        private int consecutive;
        private double minimumRate = Double.POSITIVE_INFINITY;

        void endTick() {
            if (current > 0) activeTicks++;
            total += current;
            busiest = Math.max(busiest, current);
            current = 0;
        }

        double finish(long elapsed, int limit) {
            // Remove the busiest tick so a single packet batch cannot push a window over the limit.
            // Use the slower of the client clock and the server's elapsed time.
            double rate = (total - busiest) * (double) WINDOW_TICKS / (WINDOW_TICKS - 1)
                    * SECOND_NANOS / Math.max(SECOND_NANOS, elapsed);
            boolean sustained = activeTicks >= Math.min(limit, WINDOW_TICKS / 2) && rate > limit;
            total = busiest = activeTicks = 0;
            if (!sustained) {
                reset();
                return 0;
            }
            minimumRate = Math.min(minimumRate, rate);
            if (++consecutive < REQUIRED_WINDOWS) return 0;
            double result = minimumRate;
            reset();
            return result;
        }

        void reset() {
            current = total = busiest = activeTicks = consecutive = 0;
            minimumRate = Double.POSITIVE_INFINITY;
        }
    }

    public record Result(boolean failed, String detail) {
        private static final Result CLEAN = new Result(false, "");
    }
}
