package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementAndVehicleTest {
    @Test
    void placementAcceptsZeroAndUsesTheHorizontalBoundaryOnlyForXAndZ() {
        assertFalse(ScaffoldCheck.invalidClick(Vector3f.ZERO));
        assertFalse(ScaffoldCheck.invalidClick(Vector3f.from(33554432f, Float.MAX_VALUE, -33554432f)));
        assertTrue(ScaffoldCheck.invalidClick(Vector3f.from(Math.nextUp(33554432f), 0, 0)));
        assertTrue(ScaffoldCheck.invalidClick(Vector3f.from(0, Float.NaN, 0)));
        assertTrue(ScaffoldCheck.invalidClick(Vector3f.from(0, 0, Float.POSITIVE_INFINITY)));
    }

    @Test
    void edgeRoundingAndMissingHitPointsDoNotCountAsFaceDiscrepancies() {
        assertFalse(ScaffoldCheck.missesFullCubeFace(Vector3f.ZERO, 1));
        assertFalse(ScaffoldCheck.missesFullCubeFace(Vector3f.from(1, 0.999f, 0), 1));
        assertFalse(ScaffoldCheck.missesFullCubeFace(Vector3f.from(0, 1, 0), 4));
        assertTrue(ScaffoldCheck.missesFullCubeFace(Vector3f.from(0.9f, 1, 0), 4));
    }

    @Test
    void vehicleMovementSharesBadPacketNAndPreservesDismountGrace() {
        assertNull(BadPacketCheck.inspectActorMovement(9, 9L, 0, 1));
        assertNull(BadPacketCheck.inspectActorMovement(9, null, 1, 1_500_000_001L));
        assertEquals(CheckType.BAD_PACKET_N, BadPacketCheck.inspectActorMovement(9, null, 1, 1_500_000_002L).check());
        assertEquals(CheckType.BAD_PACKET_N, BadPacketCheck.inspectActorMovement(9, 10L, 0, 1).check());
    }
}
