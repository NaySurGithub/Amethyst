package nay.amethyst.player;

import org.cloudburstmc.math.vector.Vector3i;

import java.util.ArrayDeque;

/** Tracks one mining attempt and predictions waiting for PNX within the current packet. */
public final class BlockBreakProgress {
    private static final long TICK = 50_000_000L;
    private final ArrayDeque<Completion> completions = new ArrayDeque<>();
    private Attempt active;
    private Completion lastPrediction;

    public void beginInput() {
        completions.clear();
        lastPrediction = null;
    }

    public void start(Vector3i position, String id, long now, long input, long duration) {
        lastPrediction = null;
        active = new Attempt(position, id, now, input, duration, true);
    }

    public void advance(Vector3i position, String id, long now, long input, long duration) {
        if (active == null || !active.matches(position, id)) {
            // A crack animation can be the first thing we see in an already running break.
            active = new Attempt(position, id, now, input, duration, false);
        } else {
            // A tool change, landing or haste can make a legitimate break faster.
            active.required = Math.min(active.required, duration);
        }
        // PNX may receive PREDICT followed by CONTINUE before it fires the event.
        if (lastPrediction != null && !lastPrediction.attempt.matches(position, id)) lastPrediction = null;
    }

    public void predict(Vector3i position, String id, long now, long input, long duration) {
        advance(position, id, now, input, duration);
        long elapsed = Math.max(now - active.startedAt, (input - active.firstInput) * TICK);
        lastPrediction = new Completion(active, elapsed, input - active.firstInput);
        completions.addLast(lastPrediction);
        active = null;
    }

    public Completion consume(Vector3i position, String id) {
        var iterator = completions.iterator();
        while (iterator.hasNext()) {
            Completion completion = iterator.next();
            if (completion.attempt.matches(position, id)) {
                iterator.remove();
                return completion;
            }
        }
        return null;
    }

    /** A rejected prediction leaves the same block in the world. Never overwrite a later action. */
    public boolean reject(Completion completion) {
        Attempt attempt = completion.attempt;
        if (completion == lastPrediction) {
            if (active != null) attempt.required = Math.min(attempt.required, active.required);
            active = attempt;
        }
        boolean report = attempt.sawStart && !attempt.reported;
        attempt.reported = true;
        return report;
    }

    /** PNX can also finish a break on a server tick without a prediction. */
    public void discardAt(Vector3i position) {
        if (active != null && active.position.equals(position)) abort();
    }

    public void abort() {
        active = null;
        lastPrediction = null;
    }

    public void clear() {
        abort();
        beginInput();
    }

    private static final class Attempt {
        final Vector3i position;
        final String id;
        final long startedAt;
        final long firstInput;
        final boolean sawStart;
        long required;
        boolean reported;

        Attempt(Vector3i position, String id, long startedAt, long firstInput, long required, boolean sawStart) {
            this.position = position;
            this.id = id;
            this.startedAt = startedAt;
            this.firstInput = firstInput;
            this.required = required;
            this.sawStart = sawStart;
        }

        boolean matches(Vector3i position, String id) {
            return this.position.equals(position) && this.id.equals(id);
        }
    }

    public static final class Completion {
        private final Attempt attempt;
        private final long elapsed;
        private final long inputs;

        private Completion(Attempt attempt, long elapsed, long inputs) {
            this.attempt = attempt;
            this.elapsed = elapsed;
            this.inputs = inputs;
        }

        public long elapsed() { return elapsed; }
        public long inputs() { return inputs; }
        public long required() { return attempt.required; }
        public boolean started() { return attempt.sawStart; }

        public boolean tooEarly(long leniencyMillis) {
            if (required() <= TICK || required() == Long.MAX_VALUE) return false;
            // Start and completion can both do work within the boundary ticks.
            long allowance = Math.max(TICK, Math.clamp(leniencyMillis, 0, 750) * 1_000_000L);
            return elapsed < required() - allowance;
        }
    }
}
