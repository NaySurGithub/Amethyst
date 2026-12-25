package nay.amethyst.player;

import nay.amethyst.check.CheckType;

import java.util.EnumMap;
import java.util.Map;

/** Builds per-player evidence independently for each interaction check. */
public final class InteractionTracker {
    private static final long SECOND = 1_000_000_000L;
    private static final long FLAG_INTERVAL = 300_000_000L;

    private final Map<CheckType, Evidence> evidence = new EnumMap<>(CheckType.class);
    private final ViolationTracker violations;

    public InteractionTracker(ViolationTracker violations) {
        this.violations = violations;
    }

    /** Returns a flag only when a fresh group of samples meets the check's threshold. */
    public synchronized Flag record(CheckType type, String detail, long input, long now) {
        Evidence state = evidence.computeIfAbsent(type, ignored -> new Evidence());
        if (state.samples > 0 && (state.lastInput == input || now - state.lastSample < 10_000_000L)) {
            return null;
        }
        state.samples++;
        state.lastInput = input;
        state.lastSample = now;
        state.detail = detail;
        if (state.flags > 0 && now - state.lastFlag < FLAG_INTERVAL) return null;

        boolean ready = switch (type) {
            // Each of these checks already requires multiple independent actions.
            case AUTOCLICKER_A, INV_MOVE_A, CHEST_STEALER_A -> true;
            case AUTO_TOTEM_A -> state.repeated(now, 2, 30 * SECOND);
            case FAST_USE_A -> state.repeated(now, 2, 15 * SECOND);
            case SCAFFOLD_A -> state.repeated(now, 3, 2 * SECOND);
            default -> throw new IllegalArgumentException("Unexpected interaction check " + type);
        };
        if (!ready) return null;
        state.flags++;
        state.lastFlag = now;
        return new Flag(violations.add(type, 1.0), detail);
    }

    public synchronized void resetPending() {
        for (Evidence state : evidence.values()) {
            state.pending = 0;
            state.lastInput = Long.MIN_VALUE;
        }
    }

    public synchronized Map<CheckType, Summary> snapshot() {
        Map<CheckType, Summary> result = new EnumMap<>(CheckType.class);
        evidence.forEach((type, state) ->
                result.put(type, new Summary(state.samples, state.flags, state.detail)));
        return result;
    }

    public record Summary(long samples, long flags, String detail) {}
    public record Flag(double level, String detail) {}

    private static final class Evidence {
        private int pending;
        private long started;
        private long lastInput;
        private long lastSample;
        private long lastFlag;
        private long samples;
        private long flags;
        private String detail;

        boolean repeated(long now, int required, long window) {
            if (pending == 0 || now - started > window) {
                pending = 0;
                started = now;
            }
            if (++pending < required) return false;
            pending = 0;
            return true;
        }
    }
}
