package nay.amethyst.network;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NetworkLatencyTest {
    private static final long MILLIS = 1_000_000L;
    private final NetworkTimeline timeline = new NetworkTimeline();
    private final List<String> applied = new ArrayList<>();

    private long send(String name, long millis) {
        return timeline.queueProbe(millis * MILLIS, AcknowledgmentType.WORLD, () -> applied.add(name));
    }

    private void tick(long millis) {
        timeline.tick(millis * MILLIS);
        timeline.dueAcknowledgments(millis * MILLIS).forEach(Runnable::run);
    }

    @Test
    void requestsAndMalformedTimestampsCannotConfirmAProbe() {
        long id = send("block", 10);
        assertTrue(id > 0 && id <= Integer.MAX_VALUE && id * 1_000 > Integer.MAX_VALUE);
        timeline.receiveLatency(id, true, 30 * MILLIS);
        timeline.receiveLatency(-id, false, 35 * MILLIS);
        timeline.receiveLatency(id * 1_000_000 + 1, false, 40 * MILLIS);
        tick(50);
        assertTrue(applied.isEmpty());
        assertEquals(0, timeline.stackLatencyMillis());

        timeline.receiveLatency(id * 1_000_000, false, 60 * MILLIS);
        tick(100);
        assertEquals(List.of("block"), applied);
        assertEquals(50, timeline.stackLatencyMillis());
    }

    @Test
    void sonyReplyAndLateDuplicateOnlyAdvanceOnce() {
        timeline.setSonyClient(true);
        long first = send("block", 10);
        long second = send("effect", 30);
        timeline.receiveLatency(second * 1_000, false, 130 * MILLIS);
        timeline.receiveLatency(first, false, 230 * MILLIS);
        timeline.receiveLatency(second, false, 330 * MILLIS);
        tick(400);
        assertEquals(List.of("block", "effect"), applied);
        assertEquals(100, timeline.stackLatencyMillis());
    }

    @Test
    void transportRetransmissionExtendsTheDeadlineWithoutAcknowledgingData() {
        tick(1);
        timeline.sampleTransport(750, 3_000);
        long id = send("block", 1);
        tick(3_001);
        assertTrue(applied.isEmpty());
        assertEquals(0, timeline.stackLatencyMillis());
        timeline.receiveLatency(id, false, 3_501 * MILLIS);
        tick(3_501);
        assertEquals(List.of("block"), applied);
        assertEquals(3_500, timeline.stackLatencyMillis());
    }

    @Test
    void missingProbeExpiresOnceWithinTheHardLimit() {
        tick(1);
        timeline.sampleTransport(Long.MAX_VALUE, Long.MAX_VALUE);
        long id = send("block", 1);
        tick(7_951);
        assertTrue(applied.isEmpty());
        tick(8_001);
        assertEquals(List.of("block"), applied);
        timeline.receiveLatency(id, false, 8_051 * MILLIS);
        tick(8_051);
        assertEquals(List.of("block"), applied);
        assertEquals(0, timeline.stackLatencyMillis());
    }

    @Test
    void expiredStateCannotOvertakeEarlierAcknowledgedStateOrQueuedInput() {
        tick(1);
        send("second", 1);
        Object input = new Object();
        timeline.stampInbound(input);
        timeline.deferAcknowledged(List.of(() -> applied.add("first")), 2_991 * MILLIS);
        tick(3_001);
        assertTrue(applied.isEmpty());
        timeline.beginInbound(input).forEach(Runnable::run);
        tick(3_051);
        assertEquals(List.of("first", "second"), applied);
    }

    @Test
    void catchingUpServerTicksCannotExpireARecentProbe() {
        send("block", 10);
        for (int tick = 0; tick < 100; tick++) tick(10 + tick);
        assertTrue(applied.isEmpty());
        tick(3_010);
        assertEquals(List.of("block"), applied);
    }

    @Test
    void latencyEstimateRecoversAndResetClearsTransportState() {
        AcknowledgmentTimeout timeout = new AcknowledgmentTimeout();
        timeout.sampleResponse(1_500);
        assertTrue(timeout.millis() > 3_000);
        for (int i = 0; i < 50; i++) timeout.sampleResponse(30);
        assertEquals(3_000, timeout.millis());

        assertTrue(timeline.shouldSampleTransport());
        assertFalse(timeline.shouldSampleTransport());
        timeline.sampleTransport(4_000, 4_000);
        send("previous", 0);
        timeline.reset();
        assertTrue(timeline.shouldSampleTransport());
        tick(1);
        send("new", 1);
        tick(3_001);
        assertEquals(List.of("new"), applied);
    }
}
