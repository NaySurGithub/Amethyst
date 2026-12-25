package nay.amethyst.network;

import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Matches replies to outstanding probes on one ordered Bedrock stream. */
public final class AcknowledgmentRegistry {
    private static final int MAX_PENDING = 256;
    // Remain positive on signed 32-bit clients. Even the smallest scaled reply (x1000)
    // must be larger than any raw probe ID, so the two formats cannot collide.
    private static final long MIN_PROBE_ID = Integer.MAX_VALUE / 1_000L + 1;
    private static final SecureRandom PROBE_IDS = new SecureRandom();

    private final LinkedHashMap<Long, Pending> pending = new LinkedHashMap<>();
    private final ArrayDeque<Pending> overflow = new ArrayDeque<>();

    public synchronized long queue(long now, AcknowledgmentType type, List<Runnable> callbacks) {
        long timestamp;
        do {
            timestamp = PROBE_IDS.nextLong(MIN_PROBE_ID, Integer.MAX_VALUE + 1L);
        } while (pending.containsKey(timestamp));
        pending.put(timestamp, new Pending(now, type, List.copyOf(callbacks)));
        if (pending.size() > MAX_PENDING) {
            // Keep each callback's original deadline even during sustained traffic.
            Pending oldest = pending.pollFirstEntry().getValue();
            if (!oldest.callbacks().isEmpty()) overflow.addLast(oldest);
        }
        return timestamp;
    }

    public synchronized Acknowledged acknowledge(long timestamp) {
        Pending match = pending.get(timestamp);
        if (match == null) return null;
        List<Runnable> callbacks = new ArrayList<>();
        while (!overflow.isEmpty()) callbacks.addAll(overflow.removeFirst().callbacks());
        // A later probe on this stream also confirms all updates preceding it.
        while (true) {
            var entry = pending.pollFirstEntry();
            callbacks.addAll(entry.getValue().callbacks());
            if (entry.getKey() == timestamp) break;
        }
        return new Acknowledged(match.sentNanos(), match.type(), callbacks);
    }

    public synchronized List<Runnable> expire(long now, long timeoutNanos) {
        if (overflow.isEmpty() && pending.isEmpty()) return List.of();
        List<Runnable> callbacks = new ArrayList<>();
        while (!overflow.isEmpty() && now - overflow.getFirst().sentNanos() >= timeoutNanos) {
            callbacks.addAll(overflow.removeFirst().callbacks());
        }
        while (!pending.isEmpty() && now - pending.firstEntry().getValue().sentNanos() >= timeoutNanos) {
            callbacks.addAll(pending.pollFirstEntry().getValue().callbacks());
        }
        return callbacks;
    }

    public synchronized void reset() {
        pending.clear();
        overflow.clear();
    }

    private record Pending(long sentNanos, AcknowledgmentType type, List<Runnable> callbacks) {
    }

    public record Acknowledged(long sentNanos, AcknowledgmentType type, List<Runnable> callbacks) {
    }
}
