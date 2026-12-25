package nay.amethyst.check;

import org.cloudburstmc.math.vector.Vector3f;

/** Bedrock validates placement vectors for finite components and a horizontal coordinate bound. */
public final class ScaffoldCheck {
    private static final float HORIZONTAL_LIMIT = 33_554_432.0f;

    // Edges and rounding can put a valid hit slightly away from the face.
    private static final float FACE_MARGIN = 0.05f;

    private ScaffoldCheck() {
    }

    static boolean invalidClick(Vector3f click) {
        if (click == null) return false;
        return !Float.isFinite(click.getX()) || !Float.isFinite(click.getY()) || !Float.isFinite(click.getZ())
                || Math.abs(click.getX()) > HORIZONTAL_LIMIT || Math.abs(click.getZ()) > HORIZONTAL_LIMIT;
    }

    /** Face discrepancies require repeated samples on known full cubes. */
    public static boolean missesFullCubeFace(Vector3f click, int face) {
        if (click == null || invalidClick(click) || click.lengthSquared() == 0) return false;
        float distance = switch (face) {
            case 0 -> click.getY();
            case 1 -> 1 - click.getY();
            case 2 -> click.getZ();
            case 3 -> 1 - click.getZ();
            case 4 -> click.getX();
            case 5 -> 1 - click.getX();
            default -> 0;
        };
        return Math.abs(distance) > FACE_MARGIN;
    }
}
