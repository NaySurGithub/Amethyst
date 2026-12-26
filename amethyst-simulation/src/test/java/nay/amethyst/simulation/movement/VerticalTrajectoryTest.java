package nay.amethyst.simulation.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class VerticalTrajectoryTest {
    private final TestBlockWorld world = new TestBlockWorld();

    private AuthoritativeMovementPipeline pipeline(float feet, boolean ground) {
        var state = new AuthoritativeMotionState();
        state.initialize(new FloatVector(0.5f, feet, 0.5f), ground);
        state.ready(true);
        state.size(0.6f, 1.8f, 1.0f);
        return new AuthoritativeMovementPipeline(state, MovementOptions.defaults());
    }

    private MovementInputFrame.Builder input(long tick, float feet) {
        return MovementInputFrame.builder().tick(tick).position(
                new FloatVector(0.5f, feet + MovementConstants.PLAYER_HEIGHT_OFFSET, 0.5f));
    }

    @Test
    void rejectsRecordedVerticalOffsetsWithoutAcceptingTheNewHeight() {
        // Recorded client and simulated heights, with a reconstructed airborne start.
        for (float[] pair : new float[][]{{77.0054f, 76.51987f}, {63.793118f, 63.424404f},
                {72.20808f, 70.82463f}, {77.16745f, 76.843864f}}) {
            float start = pair[1] + 0.0784f;
            var pipeline = pipeline(start, false);
            pipeline.handle(input(1, start).build(), world);
            var result = pipeline.handle(input(2, pair[0]).flag(MovementInputFlag.JUMP_PRESSED_RAW)
                    .flag(MovementInputFlag.VERTICAL_COLLISION).build(), world);
            assertTrue(result.desynced());
            assertFalse(result.anchored());
            assertEquals(pair[1], pipeline.state().position().y(), 1.0E-4);
            assertEquals(pair[1] + MovementConstants.CORRECTION_HEIGHT_OFFSET,
                    result.forwardedPosition().y(), 1.0E-4);
        }
    }

    @Test
    void repeatedSmallRisesDoNotAccumulateAsAltitude() {
        var pipeline = pipeline(70, false);
        pipeline.handle(input(1, 70).build(), world);
        var second = pipeline.handle(input(2, 70).build(), world);
        assertFalse(second.desynced());
        assertTrue(pipeline.state().position().y() < 70);
        assertTrue(pipeline.handle(input(3, 70).build(), world).desynced());
    }

    @Test
    void ordinaryJumpAndLandingRemainLegal() {
        world.floor(69, TestBlockWorld.STONE);
        var pipeline = pipeline(70, true);
        float y = 70;
        float velocity = 0.42f;
        for (int tick = 1; tick <= 13; tick++) {
            y = Math.max(70, y + velocity);
            var frame = input(tick, y);
            if (tick == 1) frame.flag(MovementInputFlag.START_JUMPING);
            var result = pipeline.handle(frame.build(), world);
            assertFalse(result.desynced());
            assertEquals(y, result.authoritativePosition().y(), 0.001);
            velocity = (velocity - 0.08f) * 0.98f;
        }
        assertTrue(pipeline.state().onGround());
    }

    @Test
    void miningAwayTheSupportWhileHoldingJumpStartsAFall() {
        var pipeline = pipeline(71, true);
        pipeline.state().supportingBlock(0, 70, 0);
        pipeline.state().velocity(new FloatVector(0, -0.0784f, 0));
        float feet = 71;
        float velocity = -0.0784f;
        for (int tick = 1; tick <= 6; tick++) {
            feet += velocity;
            var result = pipeline.handle(input(tick, feet).flag(MovementInputFlag.JUMPING).build(), world);
            assertFalse(result.onGround());
            assertFalse(result.desynced());
            assertEquals(feet, result.authoritativePosition().y(), 0.001);
            velocity = (velocity - 0.08f) * 0.98f;
        }
    }

    @Test
    void adjacentSupportStillAllowsAJumpAfterOneBlockBreaks() {
        var pipeline = pipeline(71, true);
        pipeline.state().supportingBlock(0, 70, 0);
        pipeline.state().initialize(new FloatVector(0.9f, 71, 0.5f), true);
        world.solid(1, 70, 0, TestBlockWorld.STONE);
        var result = pipeline.handle(input(1, 71.42f).position(new FloatVector(0.9f,
                71.42f + MovementConstants.PLAYER_HEIGHT_OFFSET, 0.5f))
                .flag(MovementInputFlag.START_JUMPING).build(), world);
        assertEquals(71.42f, result.authoritativePosition().y(), 0.001f);
    }

    @Test
    void serverImpulseSuppliesTheVelocityForTheFollowingTick() {
        var pipeline = pipeline(70, false);
        pipeline.handle(input(1, 70).build(), world);
        pipeline.state().knockback(new FloatVector(0, 0.4f, 0));
        var result = pipeline.handle(input(2, 70.4f).delta(new FloatVector(0, 4, 0)).build(), world);
        assertTrue(result.impulseApplied());
        assertEquals(0.3136f, result.authoritativeVelocity().y(), 0.0001);
        assertFalse(pipeline.handle(input(3, 70.7136f).build(), world).desynced());
    }

    @Test
    void contactOrUncertainTimelineDoesNotCauseImmediateCorrection() {
        var pipeline = pipeline(70, false);
        pipeline.handle(input(1, 70).build(), world);
        assertFalse(pipeline.handle(input(3, 70.3f).build(), world).desynced());
        assertFalse(pipeline.handle(input(4, 70.6f).build(), world, true).desynced());
        world.put(0, 70, 0, TestBlockWorld.LADDER);
        assertFalse(pipeline.handle(input(5, 70.9f).build(), world).desynced());
    }

    @Test
    void newFloorBetweenInputsAllowsAJumpEvenWhenBothJumpFlagsAgree() {
        var pipeline = pipeline(64, false);
        pipeline.handle(input(1, 64).build(), world);
        world.solid(0, 63, 0, TestBlockWorld.STONE);
        var jump = pipeline.handle(input(2, 64.42f).flag(MovementInputFlag.START_JUMPING)
                .flag(MovementInputFlag.JUMPING).build(), world);
        assertEquals(64.42f, jump.authoritativePosition().y(), 1.0E-5);
        assertEquals(0.3332f, jump.authoritativeVelocity().y(), 1.0E-5);
        assertFalse(pipeline.handle(input(3, 64.7532f).build(), world).desynced());
    }

    @Test
    void jumpingBeforeMiningTheSupportKeepsTheGroundImpulseOnlyOnce() {
        var pipeline = pipeline(74, true);
        pipeline.state().supportingBlock(0, 73, 0);
        var jump = pipeline.handle(input(1, 74.42f).flag(MovementInputFlag.START_JUMPING)
                .flag(MovementInputFlag.JUMPING).build(), world);
        assertEquals(0.3332f, jump.authoritativeVelocity().y(), 1.0E-5);
        assertFalse(pipeline.state().hasSupportingBlock());
        var next = pipeline.handle(input(2, 74.7532f).flag(MovementInputFlag.START_JUMPING)
                .flag(MovementInputFlag.VERTICAL_COLLISION).build(), world);
        assertEquals(0.248136f, next.authoritativeVelocity().y(), 1.0E-5);
    }

    @Test
    void aHeldButtonCanWaitUntilTheNextTickToLaunch() {
        world.floor(63, TestBlockWorld.STONE);
        var pipeline = pipeline(64, true);
        var wait = pipeline.handle(input(1, 64).flag(MovementInputFlag.JUMPING).build(), world);
        assertEquals(64, wait.authoritativePosition().y(), 1.0E-5);
        assertTrue(wait.onGround());
        var jump = pipeline.handle(input(2, 64.42f).flag(MovementInputFlag.JUMPING).build(), world);
        assertEquals(0.3332f, jump.authoritativeVelocity().y(), 1.0E-5);
    }

    @Test
    void wallThroughTheFootProbeIsNotAFloor() {
        world.solid(0, 63, 0, TestBlockWorld.STONE);
        var pipeline = pipeline(63.9f, false);
        var jump = pipeline.handle(input(1, 64.32f).flag(MovementInputFlag.JUMPING)
                .flag(MovementInputFlag.VERTICAL_COLLISION).build(), world);
        assertTrue(jump.authoritativeVelocity().y() <= 0);
    }
}
