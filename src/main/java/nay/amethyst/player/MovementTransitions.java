package nay.amethyst.player;

/** Tracks position changes until an ordered reply or the network timeout releases them. */
public final class MovementTransitions {
    private static final long SEND_TIMEOUT_NANOS = 3_000_000_000L;
    private long generation;
    private long correctionId = 1;
    private int teleports;
    private boolean correcting;
    private boolean sent;
    private long startedNanos;

    public synchronized long beginTeleport() {
        teleports++;
        return generation;
    }

    public synchronized boolean acknowledgeTeleport(long token) {
        if (token != generation || teleports == 0) return false;
        teleports--;
        return true;
    }

    public synchronized boolean hasPendingTeleport() {
        return teleports > 0;
    }

    public synchronized boolean beginCorrection(long now) {
        if (hasCorrection(now)) return false;
        correcting = true;
        startedNanos = now;
        return true;
    }

    public synchronized boolean hasCorrection(long now) {
        // A scheduled correction may never be sent if another plugin cancels it.
        if (correcting && !sent && now - startedNanos >= SEND_TIMEOUT_NANOS) {
            finishCorrection();
        }
        return correcting;
    }

    /** Zero means this packet is a regular server teleport. */
    public synchronized long markCorrectionSent(long now) {
        if (!hasCorrection(now)) return 0;
        sent = true;
        return correctionId;
    }

    public synchronized void acknowledgeCorrection(long token) {
        if (token == correctionId) finishCorrection();
    }

    public synchronized void finishCorrection() {
        correctionId++;
        correcting = false;
        sent = false;
    }

    public synchronized void reset() {
        generation++;
        teleports = 0;
        finishCorrection();
    }
}
