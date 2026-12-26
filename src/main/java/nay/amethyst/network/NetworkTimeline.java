package nay.amethyst.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class NetworkTimeline {
    private static final long TICK_NANOS = 50_000_000L;
    private static final int MAX_STAMPS = 512;
    private static final long DEFERRED_TIMEOUT_NANOS = 250_000_000L;
    private static final long PROBE_INTERVAL_TICKS = 10;
    private AcknowledgmentTimeout timeout = new AcknowledgmentTimeout();
    private long nextTransportSampleTick;
    private final AcknowledgmentRegistry acknowledgments = new AcknowledgmentRegistry();
    private long serverTick;
    private long lastServerTickNanos;
    private long nextProbeTick;
    private long stackLatencyNanos;
    private long acknowledgmentDivider = 1_000_000L;
    /** Count accepted inputs at arrival. Apply probe credit after measuring the current batch. */
    private long timerClockNanos;
    private long timerAheadNanos;
    private long lastInputNanos;
    private long timerProbeNanos;
    private long timerBatchFloor;
    /**
     * Answered probes are read on the network thread, every other packet on the server thread a
     * little later. Each packet is numbered as it arrives, and an answered probe remembers how many
     * came before it, so its callbacks run between the same two packets the client sent it between.
     */
    private final ArrayDeque<Stamp> stamps = new ArrayDeque<>();
    private final ArrayDeque<Deferred> deferred = new ArrayDeque<>();
    private long arrivedPackets;
    private long handledPackets;

    private record Stamp(Object packet, long sequence) {
    }

    private record Deferred(long afterPackets, long arrivedNanos, List<Runnable> callbacks) {
    }

    /** Network thread: a packet on its way to the server thread. */
    public synchronized void stampInbound(Object packet) {
        stamps.addLast(new Stamp(packet, ++arrivedPackets));
        if (stamps.size() > MAX_STAMPS) stamps.removeFirst();
    }

    /** Keep updates behind the inbound packets already in flight when they became due. */
    synchronized void deferAcknowledged(List<Runnable> callbacks, long now) {
        if (callbacks.isEmpty()) return;
        deferred.addLast(new Deferred(arrivedPackets, now, callbacks));
    }

    /** Server thread, before a packet is handled: the probes answered before it arrived. */
    public synchronized List<Runnable> beginInbound(Object packet) {
        long sequence = -1;
        for (Stamp stamp : stamps) {
            if (stamp.packet() == packet) {
                sequence = stamp.sequence();
                break;
            }
        }
        if (sequence < 0) return due(handledPackets, Long.MIN_VALUE);
        while (!stamps.isEmpty() && stamps.peekFirst().sequence() <= sequence) stamps.removeFirst();
        List<Runnable> callbacks = due(sequence - 1, Long.MIN_VALUE);
        handledPackets = Math.max(handledPackets, sequence);
        return callbacks;
    }

    /** Server thread, once a tick: what no later packet claimed, and anything left waiting too long. */
    public synchronized List<Runnable> dueAcknowledgments(long now) {
        // Preserve processing order even if an older reply is waiting on the server thread.
        // Expiry releases callbacks, but provides no RTT sample or timer anchor.
        deferAcknowledged(acknowledgments.expire(now, timeout.millis() * 1_000_000L), now);
        return due(handledPackets, now - DEFERRED_TIMEOUT_NANOS);
    }

    private List<Runnable> due(long handled, long arrivedBefore) {
        List<Runnable> callbacks = null;
        while (!deferred.isEmpty()) {
            Deferred next = deferred.peekFirst();
            if (next.afterPackets() > handled && next.arrivedNanos() > arrivedBefore) break;
            deferred.removeFirst();
            if (callbacks == null) callbacks = new ArrayList<>(next.callbacks());
            else callbacks.addAll(next.callbacks());
        }
        return callbacks == null ? List.of() : callbacks;
    }

    public synchronized void tick(long now) {
        long elapsedTicks = lastServerTickNanos == 0 ? 1
                : Math.max(1, (now - lastServerTickNanos) / TICK_NANOS);
        lastServerTickNanos = now;
        serverTick += elapsedTicks;
    }

    /** Measure inputs at arrival, independently of server tick scheduling. */
    public synchronized void acceptInput() {
        advanceTimerClock(System.nanoTime());
    }

    synchronized boolean shouldSampleTransport() {
        if (serverTick < nextTransportSampleTick) return false;
        nextTransportSampleTick = serverTick + PROBE_INTERVAL_TICKS;
        return true;
    }

    synchronized void sampleTransport(long rttMillis, long retransmissionMillis) {
        timeout.sampleTransport(rttMillis, retransmissionMillis);
    }

    public synchronized boolean shouldProbe() {
        if (serverTick < nextProbeTick) return false;
        nextProbeTick = serverTick + PROBE_INTERVAL_TICKS;
        return true;
    }

    synchronized long queueProbe(long now, AcknowledgmentType type, Runnable callback) {
        return acknowledgments.queue(now, type, callback == null ? List.of() : List.of(callback));
    }

    /** Network thread. Only replies to a pending server probe can advance the client view. */
    public synchronized void receiveLatency(long timestamp, boolean request, long now) {
        if (request || timestamp <= 0) return;
        AcknowledgmentRegistry.Acknowledged match = acknowledgments.acknowledge(timestamp);
        if (match == null && timestamp % acknowledgmentDivider == 0) {
            match = acknowledgments.acknowledge(timestamp / acknowledgmentDivider);
        }
        if (match == null) return;

        stackLatencyNanos = Math.max(0, now - match.sentNanos());
        timeout.sampleResponse(stackLatencyNanos / 1_000_000L);
        // An ACK can arrive between two inputs. It does not say the previous input
        // happened after this probe, nor does it contribute a tick of its own.
        timerProbeNanos = Math.max(timerProbeNanos, match.sentNanos());
        deferAcknowledged(match.callbacks(), now);
    }

    synchronized void advanceTimerClock(long now) {
        timerClockNanos = timerClockNanos == 0 ? now : timerClockNanos + TICK_NANOS;
        timerBatchFloor = Math.max(timerBatchFloor, timerProbeNanos);
        timerProbeNanos = 0;
        lastInputNanos = now;
        timerAheadNanos = Math.max(timerAheadNanos, timerClockNanos - now);
    }

    /** Furthest the client's clock ran ahead of real time since the last call, in nanoseconds. */
    public synchronized long drainTimerAheadNanos() {
        long ahead = timerAheadNanos;
        // A probe reply can precede a batch of already simulated movements. Charging
        // the whole batch from the reply time would count the network pause twice.
        timerClockNanos = Math.max(timerClockNanos, timerBatchFloor);
        timerBatchFloor = 0;
        timerAheadNanos = 0;
        return ahead;
    }

    /** Discard lead during warmup or after a flag without erasing a gap in input arrivals. */
    public synchronized void resetTimerClock() {
        timerClockNanos = Math.min(timerClockNanos, lastInputNanos);
        timerAheadNanos = 0;
    }

    public synchronized long stackLatencyMillis() {
        return stackLatencyNanos / 1_000_000L;
    }

    public synchronized void setSonyClient(boolean sonyClient) {
        acknowledgmentDivider = sonyClient ? 1_000L : 1_000_000L;
    }

    public synchronized void reset() {
        acknowledgments.reset();
        serverTick = 0;
        lastServerTickNanos = 0;
        nextProbeTick = 0;
        nextTransportSampleTick = 0;
        timeout = new AcknowledgmentTimeout();
        stackLatencyNanos = 0;
        timerClockNanos = 0;
        timerAheadNanos = 0;
        timerProbeNanos = 0;
        timerBatchFloor = 0;
        lastInputNanos = 0;
        stamps.clear();
        deferred.clear();
        arrivedPackets = 0;
        handledPackets = 0;
    }
}
