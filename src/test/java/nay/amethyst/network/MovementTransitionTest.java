package nay.amethyst.network;

import nay.amethyst.player.MovementTransitions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovementTransitionTest {
    private final MovementTransitions transitions = new MovementTransitions();

    @Test
    void delayedCorrectionStaysPendingUntilNetworkExpiry() {
        NetworkTimeline timeline = new NetworkTimeline();
        timeline.sampleTransport(1_000, 3_000);
        assertTrue(transitions.beginCorrection(0));
        long token = transitions.markCorrectionSent(1);
        timeline.queueProbe(1, AcknowledgmentType.MOVEMENT_CORRECTION,
                () -> transitions.acknowledgeCorrection(token));
        for (int i = 0; i < 100; i++) timeline.acceptInput();
        timeline.dueAcknowledgments(3_500_000_000L).forEach(Runnable::run);
        assertTrue(transitions.hasCorrection(3_500_000_000L));
        timeline.dueAcknowledgments(4_000_000_001L).forEach(Runnable::run);
        assertFalse(transitions.hasCorrection(4_000_000_001L));
    }

    @Test
    void resetInvalidatesRepliesFromThePreviousWorld() {
        long previous = transitions.beginTeleport();
        transitions.reset();
        long current = transitions.beginTeleport();
        assertFalse(transitions.acknowledgeTeleport(previous));
        assertTrue(transitions.hasPendingTeleport());
        assertTrue(transitions.acknowledgeTeleport(current));
        assertFalse(transitions.hasPendingTeleport());
    }

    @Test
    void cancelledAndSupersededCorrectionsCannotBlockFutureCorrections() {
        assertTrue(transitions.beginCorrection(0));
        assertTrue(transitions.beginCorrection(3_000_000_000L));
        long previous = transitions.markCorrectionSent(3_000_000_001L);
        transitions.reset();
        assertTrue(transitions.beginCorrection(3_000_000_002L));
        transitions.acknowledgeCorrection(previous);
        assertTrue(transitions.hasCorrection(3_000_000_003L));
    }
}
