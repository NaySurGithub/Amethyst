package nay.amethyst.player;

import nay.amethyst.check.CheckType;

import java.util.EnumMap;
import java.util.Map;

/** Violation levels for one player, including the shared decay interval. */
public final class ViolationTracker {
    private final Map<CheckType, Double> levels = new EnumMap<>(CheckType.class);
    private long lastDecayNanos;

    public synchronized double add(CheckType check, double amount) {
        return levels.merge(check, amount, Double::sum);
    }

    public synchronized double level(CheckType check) {
        return levels.getOrDefault(check, 0.0);
    }

    public synchronized void clear(CheckType check) {
        levels.remove(check);
    }

    public synchronized void clear() {
        levels.clear();
    }

    /** Takes one violation off every check each time the interval elapses. */
    public synchronized void decay(long now, long intervalNanos) {
        if (intervalNanos <= 0) return;
        if (lastDecayNanos == 0) {
            lastDecayNanos = now;
            return;
        }
        if (now - lastDecayNanos < intervalNanos) return;
        lastDecayNanos = now;
        levels.replaceAll((check, level) -> level - 1.0);
        levels.values().removeIf(level -> level <= 0.0);
    }
}
