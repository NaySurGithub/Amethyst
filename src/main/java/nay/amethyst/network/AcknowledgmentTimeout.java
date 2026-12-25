package nay.amethyst.network;

/** Bounded timeout estimated independently for each player's ordered packet stream. */
final class AcknowledgmentTimeout {
    private static final long MIN_MILLIS = 3_000;
    private static final long MAX_MILLIS = 8_000;
    private long transportMillis;
    private long smoothedMillis;
    private long variationMillis;
    private boolean sampled;

    void sampleTransport(long rttMillis, long retransmissionMillis) {
        // Allow one retransmission when the data channel still has outstanding chunks.
        transportMillis = Math.clamp(rttMillis, 0, MAX_MILLIS)
                + Math.clamp(retransmissionMillis, 0, MAX_MILLIS);
    }

    void sampleResponse(long elapsedMillis) {
        long sample = Math.clamp(elapsedMillis, 0, MAX_MILLIS);
        if (!sampled) {
            smoothedMillis = sample;
            variationMillis = sample / 2;
            sampled = true;
            return;
        }
        long deviation = Math.abs(sample - smoothedMillis);
        variationMillis = (3 * variationMillis + deviation) / 4;
        smoothedMillis = (7 * smoothedMillis + sample) / 8;
    }

    long millis() {
        return Math.clamp(Math.max(transportMillis, smoothedMillis + 4 * variationMillis),
                MIN_MILLIS, MAX_MILLIS);
    }
}
