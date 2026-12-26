package nay.amethyst.simulation.movement;

public final class AuthoritativeMovementPipeline {
    private static final float DESYNC_OFFSET = 8.0f;
    private static final float GROUND_PROBE = 1.0E-3f;

    // A tick of uncertainty in the timing of gravity is harmless. Larger upward
    // discrepancies in unobstructed flight cannot come from rounding the position.
    private static final float VERTICAL_TOLERANCE = 2.0f * MovementConstants.NORMAL_GRAVITY;

    private boolean impulseDeferred;
    private long lastSimulatedTick = Long.MIN_VALUE;

    private final AuthoritativeMotionState state;
    private final MovementOptions options;
    private final MovementSimulator simulator;

    public AuthoritativeMovementPipeline(AuthoritativeMotionState state,
                                         MovementOptions options) {
        this.state = state;
        this.options = options;
        this.simulator = new MovementSimulator();
    }

    public synchronized MovementPipelineResult handle(MovementInputFrame input,
                                                      MovementWorldView world) {
        return handle(input, world, false);
    }

    public synchronized MovementPipelineResult handle(MovementInputFrame input,
                                                      MovementWorldView world,
                                                      boolean pendingServerMotion) {
        boolean consecutive = lastSimulatedTick != Long.MIN_VALUE && input.tick() == lastSimulatedTick + 1;
        lastSimulatedTick = input.tick();
        FloatVector clientFeet = input.position().add(0.0f,
                -MovementConstants.PLAYER_HEIGHT_OFFSET, 0.0f);
        if (!state.initialized()) {
            state.initialize(clientFeet, state.onGround());
        }

        // The support can disappear between two inputs (for example while mining down).
        // Re-evaluate the whole footprint so an adjacent block can still carry the player.
        boolean lostSupport = state.onGround() && state.hasSupportingBlock() && !state.hasTeleport()
                && world.block(state.supportingBlockX(), state.supportingBlockY(), state.supportingBlockZ()).air()
                && !restsOnCollider(state.boundingBox(), world);
        if (lostSupport) {
            state.onGround(false);
            state.clearSupportingBlock();
        }
        boolean freeFall = consecutive && !pendingServerMotion && !state.onGround()
                && !state.inWater() && !state.nearFluid() && !state.gliding()
                && !state.riptideActive() && !state.flying() && !state.noClip()
                && state.ticksSinceKnockback() > 4 && state.ticksSinceTeleport() > 3;
        FloatBox startBox = state.boundingBox();
        boolean hadTeleport = state.hasTeleport();
        boolean hadKnockback = state.hasKnockback();
        boolean rawJumpGrace = state.claimRawJumpGrace(
                input.has(MovementInputFlag.JUMP_PRESSED_RAW));

        state.tickEffects();
        state.updateInput(input);
        boolean wasGliding = state.gliding();
        impulseDeferred = false;
        MovementSimulator.SimulationResult simulation = simulateBestBranch(world, hadTeleport,
                hadKnockback, lostSupport);
        boolean inFluidTransition = simulation.inFluid()
                || world.fluidState(state.clientBoundingBox()).any();

        FloatVector predictedPosition = state.position();
        FloatVector positionDifference = state.position().subtract(state.client().position());
        FloatVector velocityDifference = state.velocity().subtract(state.client().velocity());
        boolean needsCorrection = positionDifference.length() > options.correctionThreshold();
        boolean correctionRequired = simulation.reliable()
                && !inFluidTransition
                && !wasGliding
                && needsCorrection
                && state.pendingTeleports() == 0
                && !hadTeleport
                && !rawJumpGrace
                && !hadKnockback;

        // Keep the simulated vertical trajectory between contacts. Accepting a higher
        // origin here would turn every unsupported rise into next tick's starting point.
        boolean constrainHeight = freeFall && simulation.reliable() && !inFluidTransition
                && !wasGliding && !state.nearFluid() && !state.onGround() && !state.collideY()
                && state.affectedByGravity() && state.levitationLevel() == 0
                && !state.riptideActive() && !state.stuckInCollider()
                && positionDifference.y() < -GROUND_PROBE
                && clearOfSupport(startBox, world) && clearOfSupport(state.clientBoundingBox(), world);
        boolean desynced = simulation.reliable() && !hadTeleport && !state.immobile()
                && state.pendingTeleports() == 0
                && (positionDifference.length() > DESYNC_OFFSET
                    || constrainHeight && -positionDifference.y() > VERTICAL_TOLERANCE);
        boolean anchored = simulation.reliable() && !hadTeleport && !hadKnockback
                && state.pendingTeleports() == 0
                && !state.immobile() && !desynced;
        if (anchored) {
            FloatVector client = state.client().position();
            state.position(constrainHeight ? new FloatVector(client.x(), predictedPosition.y(), client.z()) : client);
        }

        // Teleports and impulses already supply their own velocity through the simulation.
        if (wasGliding && anchored) {
            // a glide follows the client's direction, never a speed the simulation did not reach
            state.velocity(capped(state.client().velocity(), state.velocity().length()));
        }

        if (!correctionRequired && !needsCorrection && !hadTeleport && !hadKnockback) {
            boolean serverInsideBlocks = !world.collisionBoxes(state.boundingBox()).isEmpty();
            boolean clientInsideBlocks = !world.collisionBoxes(state.clientBoundingBox()).isEmpty();
            if (state.pendingTeleports() == 0 && !state.immobile()
                    && serverInsideBlocks == clientInsideBlocks
                    && options.acceptClientVelocity()
                    && velocityDifference.length() < options.velocityAcceptanceThreshold()) {
                state.velocity(state.client().velocity());
            }
        }

        FloatVector forwardedFeet = state.pendingTeleports() > 0
                ? state.pendingTeleportPosition() : state.position();
        FloatVector forwarded = forwardedFeet.add(0.0f,
                MovementConstants.CORRECTION_HEIGHT_OFFSET, 0.0f);
        state.finishInput();

        return new MovementPipelineResult(state.client().position(), predictedPosition,
                state.velocity(), forwarded, positionDifference, velocityDifference,
                correctionRequired, simulation.reliable(), inFluidTransition,
                hadKnockback && !impulseDeferred, impulseDeferred, state.ticksSinceKnockback(), anchored,
                describeSupport(world), state.supportingBlockY(), describeBelow(world),
                state.onGround(), input.tick(), desynced);
    }

    /**
     * Simulates the ambiguous jump and sprint branches and keeps the one closest to the client.
     */
    private MovementSimulator.SimulationResult simulateBestBranch(MovementWorldView world,
                                                                  boolean hadTeleport,
                                                                  boolean hadKnockback,
                                                                  boolean lostSupport) {
        AuthoritativeMotionState.MotionSnapshot start = state.snapshot();
        FloatBox startBox = state.boundingBox();
        MovementSimulator.SimulationResult result = simulator.simulate(state, world,
                options.correctionThreshold());
        if (hadTeleport) {
            return result;
        }

        float bestOffset = offsetFromClient();
        AuthoritativeMotionState.MotionSnapshot best = state.snapshot();

        if (hadKnockback) {
            state.restore(start);
            if (!state.deferKnockback()) {
                state.restore(best);
                return result;
            }
            MovementSimulator.SimulationResult deferred = simulator.simulate(state, world,
                    options.correctionThreshold());
            float deferredOffset = offsetFromClient();
            if (deferredOffset < bestOffset) {
                bestOffset = deferredOffset;
                best = state.snapshot();
                result = deferred;
                impulseDeferred = true;
            }
        }

        // Placement and mining can change the floor between the jump request and movement.
        // Try the other ordering only at an actual contact, never on a collision bit alone.
        boolean requestedJump = start.jumping() || state.pressingJump();
        boolean contactChanged = !start.onGround() && requestedJump && start.jumpDelay() == 0
                && (lostSupport || restsOnCollider(startBox, world));
        boolean couldJump = (start.onGround() || contactChanged) && start.jumpDelay() == 0;
        boolean hasMovementInput = state.impulseForward() * state.impulseForward()
                + state.impulseSideways() * state.impulseSideways() >= 1.0E-4f;

        boolean jumpAmbiguous = contactChanged
                || couldJump && start.jumping() != state.pressingJump();
        boolean sprintAmbiguous = couldJump && requestedJump
                || hasMovementInput && state.sprinting() != state.pressingSprint();
        if (!jumpAmbiguous && !sprintAmbiguous) {
            state.restore(best);
            return result;
        }

        for (int branch = 1; branch < 4; branch++) {
            boolean flipJump = (branch & 1) != 0;
            boolean flipSprint = (branch & 2) != 0;
            if (flipJump && !jumpAmbiguous || flipSprint && !sprintAmbiguous) {
                continue;
            }

            state.restore(start);
            if (impulseDeferred) {
                state.deferKnockback();
            }
            if (flipJump) {
                if (contactChanged) {
                    state.onGround(true);
                } else {
                    // Travel reads both the press and the held button. Flipping only the
                    // press still jumps when held. Defer the ground impulse this tick.
                    state.jumpDelay(1);
                }
            }
            if (flipSprint) {
                state.sprinting(!start.sprinting());
            }

            MovementSimulator.SimulationResult candidate = simulator.simulate(state, world,
                    options.correctionThreshold());
            float offset = offsetFromClient();
            if (offset < bestOffset) {
                bestOffset = offset;
                best = state.snapshot();
                result = candidate;
            }
        }

        state.restore(best);
        return result;
    }

    private static FloatVector capped(FloatVector velocity, float maximum) {
        float length = velocity.length();
        return length > maximum && length > 0.0f ? velocity.multiply(maximum / length) : velocity;
    }

    private static boolean clearOfSupport(FloatBox box, MovementWorldView world) {
        FloatBox feet = new FloatBox(box.minX(), box.minY() - MovementConstants.STEP_HEIGHT, box.minZ(),
                box.maxX(), box.minY() + GROUND_PROBE, box.maxZ());
        if (!world.contains(feet) || !world.collisionBoxes(feet).isEmpty()
                || world.hasMovingBlock(box) || world.hasSolidEntityNearby(box)) return false;
        int x = (int) Math.floor((box.minX() + box.maxX()) * 0.5f);
        int z = (int) Math.floor((box.minZ() + box.maxZ()) * 0.5f);
        for (int y = (int) Math.floor(feet.minY()); y <= Math.floor(box.maxY()); y++) {
            MovementBlockView block = world.block(x, y, z);
            if (block.climbable() || block.liquid() || block.named("scaffolding")
                    || block.named("powder_snow") || block.named("web")) return false;
        }
        return true;
    }

    private static boolean restsOnCollider(FloatBox box, MovementWorldView world) {
        FloatBox probe = new FloatBox(box.minX(), box.minY() - GROUND_PROBE, box.minZ(),
                box.maxX(), box.minY(), box.maxZ());
        for (FloatBox shape : world.collisionBoxes(probe)) {
            if (Math.abs(shape.maxY() - box.minY()) <= GROUND_PROBE) return true;
        }
        return false;
    }

    /** Id of the block the simulation believes is holding the player up. */
    private String describeSupport(MovementWorldView world) {
        if (!state.hasSupportingBlock()) {
            return "none";
        }
        return world.block(state.supportingBlockX(), state.supportingBlockY(),
                state.supportingBlockZ()).id();
    }

    /** Names the block under the client and how much collision the frame kept for it. */
    private String describeBelow(MovementWorldView world) {
        FloatVector feet = state.client().position();
        int x = (int) Math.floor(feet.x());
        int y = (int) Math.floor(feet.y() - 0.1f);
        int z = (int) Math.floor(feet.z());
        FloatBox cell = new FloatBox(x, y, z, x + 1.0f, y + 1.0f, z + 1.0f);
        String below = world.block(x, y, z).id() + "@" + y + "/" + world.collisionBoxes(cell).size();
        if (state.wearingElytra() || state.gliding()) {
            below += " glide=" + state.gliding() + "/" + state.wearingElytra();
        }
        FluidState fluid = world.fluidState(state.clientBoundingBox());
        if (!fluid.water() && !fluid.lava()) {
            return below;
        }
        return below + " sub=" + String.format("%.3f", fluid.submersion());
    }

    private float offsetFromClient() {
        return state.position().subtract(state.client().position()).length();
    }

    public AuthoritativeMotionState state() {
        return state;
    }
}
