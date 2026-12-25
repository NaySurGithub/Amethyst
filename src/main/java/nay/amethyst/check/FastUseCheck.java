package nay.amethyst.check;

import java.util.Objects;

/** Correlates one main-hand use with a server-confirmed consumption of the same stack. */
public final class FastUseCheck {
    private static final long TICK_NANOS = 50_000_000L;
    private static final int TICK_MARGIN = 2;
    private Use active;

    public void start(String id, int slot, Integer stackId, int duration, long input, long tick, long now) {
        active = duration > TICK_MARGIN && tick >= 0 && id != null && slot >= 0 && slot < 9
                ? new Use(id, slot, stackId, duration, input, tick, now) : null;
    }

    public void reset() {
        active = null;
    }

    public String consumed(String id, int slot, Integer stackId, long input, long tick, long now) {
        Use use = active;
        reset();
        if (use == null || !use.id.equals(id) || use.slot != slot
                || !Objects.equals(use.stackId, stackId)) return null;
        long inputs = input - use.input;
        long ticks = tick - use.tick;
        long elapsed = now - use.now;
        if (inputs <= 0 || inputs != ticks || elapsed <= 0) return null;
        long minimum = use.duration - TICK_MARGIN;
        if (ticks >= minimum || elapsed >= minimum * TICK_NANOS) return null;
        return "item=" + id + " ticks=" + ticks + " expected=" + use.duration
                + " elapsed-ms=" + elapsed / 1_000_000L;
    }

    private record Use(String id, int slot, Integer stackId, int duration, long input, long tick, long now) {
    }
}
