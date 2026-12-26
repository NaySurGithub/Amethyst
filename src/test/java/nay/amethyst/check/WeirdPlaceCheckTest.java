package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.junit.jupiter.api.Test;

import static nay.amethyst.check.WeirdPlaceCheck.*;
import static org.junit.jupiter.api.Assertions.*;

class WeirdPlaceCheckTest {
    private static final Vector3i BLOCK = Vector3i.from(-529, 63, 307);
    private static final Vector3f SOUTH = Vector3f.from(0.5f, 0.5f, 1);

    @Test
    void extendingAFloorCanUseTheFaceBehindThePlayer() {
        var bridge = new View(-528.5, 64, 308.5, 1.62, 0.6, 0, -70);
        assertNull(inspectAim(BLOCK, SOUTH, 3, bridge, null));
        assertNotNull(inspectAim(BLOCK, SOUTH, 2, bridge, null));
        var beyond = new View(-528.5, 64, 309.5, 1.62, 0.6, 0, -70);
        assertNotNull(inspectAim(BLOCK, SOUTH, 3, beyond, null));
    }

    @Test
    void usesInteractionRotationOnTheTickOfATurn() {
        var old = new View(-528.5, 62, 310, 1.5, 0.6, 0, 0);
        var turned = new View(-528.5, 62, 310, 1.5, 0.6, 180, 0);
        assertNotNull(inspectAim(BLOCK, SOUTH, 3, old, null));
        assertNull(inspectAim(BLOCK, SOUTH, 3, old, turned));
        assertNull(inspectAim(BLOCK, SOUTH, 3, turned, old));
        assertNull(inspectAim(BLOCK, SOUTH, 3, null, null));
    }

    @Test
    void directRayStillUsesEightyDegrees() {
        var inside = new View(-528.5, 62, 310, 1.5, 0.6, 101, 0);
        var outside = new View(-528.5, 62, 310, 1.5, 0.6, 99, 0);
        assertNull(inspectAim(BLOCK, SOUTH, 3, inside, null));
        assertNotNull(inspectAim(BLOCK, SOUTH, 3, outside, null));
    }
}
