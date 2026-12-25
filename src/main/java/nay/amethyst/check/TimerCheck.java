package nay.amethyst.check;

/** Samples the peak lead of one player's input clock once per server tick. */
public final class TimerCheck {
    private static final double BUFFER_DECAY = 0.05;
    private double buffer;
    private int warmup;

    public enum Decision {
        CONTINUE, RESET_CLOCK, FLAG
    }

    public Decision inspect(long aheadNanos, boolean exempt, int warmupTicks,
                            long toleranceMillis, int violationSamples) {
        if (exempt) {
            warmup = 0;
            return Decision.RESET_CLOCK;
        }
        if (warmup < warmupTicks) {
            warmup++;
            return Decision.RESET_CLOCK;
        }
        if (aheadNanos <= Math.max(0, toleranceMillis) * 1_000_000L) {
            buffer = Math.max(0.0, buffer - BUFFER_DECAY);
            return Decision.CONTINUE;
        }
        if (++buffer < Math.max(1.0, violationSamples / 8.0)) {
            return Decision.CONTINUE;
        }
        buffer = 0.0;
        return Decision.FLAG;
    }

    public void reset() {
        buffer = 0.0;
        warmup = 0;
    }
}
