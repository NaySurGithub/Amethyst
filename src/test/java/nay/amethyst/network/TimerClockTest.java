package nay.amethyst.network;

import org.junit.jupiter.api.Test;
import org.powernukkitx.math.Vector3;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TimerClockTest {
    private static final long MS = 1_000_000L;
    private final NetworkTimeline timeline = new NetworkTimeline();

    @Test
    void warmupEndingDuringAPacketGapPreservesTheElapsedTime() {
        timeline.advanceTimerClock(100 * MS);
        for (int i = 0; i < 4; i++) timeline.resetTimerClock();
        for (int i = 0; i < 4; i++) timeline.advanceTimerClock(300 * MS);
        assertEquals(0, timeline.drainTimerAheadNanos());
        for (int i = 0; i < 3; i++) timeline.advanceTimerClock(310 * MS);
        assertEquals(140 * MS, timeline.drainTimerAheadNanos());
    }

    @Test
    void replyIsALowerBoundOnTheNextInputAndDoesNotAdvanceThePreviousOne() {
        timeline.advanceTimerClock(10 * MS);
        long id = timeline.queueProbe(158 * MS, AcknowledgmentType.WORLD, null);
        timeline.receiveLatency(id, false, 158 * MS);
        timeline.advanceTimerClock(158 * MS);
        assertEquals(0, timeline.drainTimerAheadNanos());
        timeline.advanceTimerClock(208 * MS);
        assertEquals(0, timeline.drainTimerAheadNanos());
    }

    @Test
    void zeroRttReplyBeforeCatchUpDoesNotManufactureTheLoggedLead() {
        for (long lead : new long[]{142, 114}) {
            timeline.reset();
            timeline.advanceTimerClock(100 * MS);
            long sent = (100 + lead) * MS;
            long probe = timeline.queueProbe(sent, AcknowledgmentType.GENERIC, null);
            timeline.receiveLatency(probe, false, sent);
            for (int i = 0; i < 4; i++) timeline.advanceTimerClock(300 * MS);
            assertEquals(0, timeline.drainTimerAheadNanos());
            timeline.advanceTimerClock(350 * MS);
            assertEquals(0, timeline.drainTimerAheadNanos());
        }
    }

    @Test
    void anAcknowledgedPauseCannotBeBankedForTheFollowingBatch() {
        timeline.advanceTimerClock(100 * MS);
        long probe = timeline.queueProbe(500 * MS, AcknowledgmentType.GENERIC, null);
        timeline.receiveLatency(probe, false, 500 * MS);
        timeline.advanceTimerClock(500 * MS);
        assertEquals(0, timeline.drainTimerAheadNanos());
        for (int i = 0; i < 4; i++) timeline.advanceTimerClock(550 * MS);
        assertEquals(150 * MS, timeline.drainTimerAheadNanos());
    }

    @Test
    void resetDropsAnUndrainedProbeAnchor() {
        long probe = timeline.queueProbe(500 * MS, AcknowledgmentType.GENERIC, null);
        timeline.receiveLatency(probe, false, 500 * MS);
        timeline.advanceTimerClock(500 * MS);
        timeline.reset();
        timeline.drainTimerAheadNanos();
        timeline.advanceTimerClock(501 * MS);
        assertEquals(0, timeline.drainTimerAheadNanos());
    }

    @Test
    void duplicatesAndRejectedFramesNeverAdvanceTheClock() {
        AtomicInteger counted = new AtomicInteger();
        var validator = new MovementPreValidator(counted::incrementAndGet);
        var frame = new MovementPacketSnapshot(1, Vector3.ZERO, Vector3.ZERO, 0, 0, 0, Set.of());
        assertTrue(validator.validate(frame).accepted());
        assertFalse(validator.validate(frame).accepted());
        assertFalse(validator.validate(new MovementPacketSnapshot(1, new Vector3(1, 0, 0),
                Vector3.ZERO, 0, 0, 0, Set.of())).accepted());
        assertEquals(1, counted.get());
    }
}
