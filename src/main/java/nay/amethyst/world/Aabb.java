package nay.amethyst.world;

import org.powernukkitx.math.AxisAlignedBB;
import org.powernukkitx.math.Vector3;

public record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    private static final double EPSILON = 1.0E-7;

    public static Aabb from(AxisAlignedBB box) {
        return new Aabb(box.getMinX(), box.getMinY(), box.getMinZ(), box.getMaxX(), box.getMaxY(), box.getMaxZ());
    }

    public Aabb offset(double x, double y, double z) {
        return new Aabb(minX + x, minY + y, minZ + z, maxX + x, maxY + y, maxZ + z);
    }

    public Aabb expand(double amount) {
        return new Aabb(minX - amount, minY - amount, minZ - amount,
                maxX + amount, maxY + amount, maxZ + amount);
    }

    public boolean intersects(Aabb other) {
        return other.maxX > minX && other.minX < maxX
                && other.maxY > minY && other.minY < maxY
                && other.maxZ > minZ && other.minZ < maxZ;
    }

    public boolean contains(Aabb other) {
        return other.minX >= minX && other.maxX <= maxX
                && other.minY >= minY && other.maxY <= maxY
                && other.minZ >= minZ && other.maxZ <= maxZ;
    }

    public double distanceTo(double x, double y, double z) {
        double dx = Math.max(minX - x, Math.max(0, x - maxX));
        double dy = Math.max(minY - y, Math.max(0, y - maxY));
        double dz = Math.max(minZ - z, Math.max(0, z - maxZ));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public double rayDistance(Vector3 origin, Vector3 direction, double maximum) {
        double near = 0;
        double far = maximum;
        double[] origins = {origin.x, origin.y, origin.z};
        double[] directions = {direction.x, direction.y, direction.z};
        double[] minima = {minX, minY, minZ};
        double[] maxima = {maxX, maxY, maxZ};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(directions[axis]) < EPSILON) {
                if (origins[axis] < minima[axis] || origins[axis] > maxima[axis]) return Double.POSITIVE_INFINITY;
                continue;
            }
            double first = (minima[axis] - origins[axis]) / directions[axis];
            double second = (maxima[axis] - origins[axis]) / directions[axis];
            if (first > second) {
                double swap = first;
                first = second;
                second = swap;
            }
            near = Math.max(near, first);
            far = Math.min(far, second);
            if (near > far) return Double.POSITIVE_INFINITY;
        }
        return near <= maximum ? near : Double.POSITIVE_INFINITY;
    }
}
