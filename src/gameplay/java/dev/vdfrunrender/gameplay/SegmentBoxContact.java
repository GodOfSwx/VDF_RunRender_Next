package dev.vdfrunrender.gameplay;

/**
 * Inclusive segment/axis-aligned-box contact. Unlike vanilla {@code AABB.clip}, a segment that
 * ends exactly on the box counts, and a segment that starts inside the box is a contact at zero
 * distance. Used by the laser capsule and by the shared projectile entity sweep so both skills
 * agree on endpoint ownership.
 */
public final class SegmentBoxContact {
    /** Returned when the segment never touches the box. */
    public static final double NO_CONTACT = -1.0;
    private static final double AXIS_EPSILON = 1.0e-12;

    private SegmentBoxContact() {}

    /**
     * Distance from {@code origin} to the first contact with the box along the segment of the
     * supplied length, measured in the same units as {@code length}. {@code direction} must be
     * normalized. Returns {@link #NO_CONTACT} when there is no contact.
     */
    public static double distance(double originX, double originY, double originZ,
                                  double directionX, double directionY, double directionZ,
                                  double length,
                                  double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ) {
        if (!(length >= 0.0)) return NO_CONTACT;
        if (length == 0.0) {
            return inside(originX, originY, originZ, minX, minY, minZ, maxX, maxY, maxZ) ? 0.0 : NO_CONTACT;
        }
        double enter = 0.0;
        double exit = 1.0;
        double[] first = {enter};
        double[] last = {exit};

        // The slab test works in the segment's own [0, 1] parameter, so the direction is scaled by
        // the segment length here.
        if (!clipAxis(originX, directionX * length, minX, maxX, first, last)) return NO_CONTACT;
        if (!clipAxis(originY, directionY * length, minY, maxY, first, last)) return NO_CONTACT;
        if (!clipAxis(originZ, directionZ * length, minZ, maxZ, first, last)) return NO_CONTACT;
        enter = first[0];
        exit = last[0];
        if (enter > exit || enter > 1.0 || exit < 0.0) return NO_CONTACT;
        return Math.min(length, Math.max(0.0, enter) * length);
    }

    private static boolean clipAxis(double origin, double direction, double min, double max,
                                    double[] enter, double[] exit) {
        if (Math.abs(direction) < AXIS_EPSILON) {
            return origin >= min && origin <= max;
        }
        double inverse = 1.0 / direction;
        double t1 = (min - origin) * inverse;
        double t2 = (max - origin) * inverse;
        if (t1 > t2) { double swap = t1; t1 = t2; t2 = swap; }
        enter[0] = Math.max(enter[0], t1);
        exit[0] = Math.min(exit[0], t2);
        return enter[0] <= exit[0];
    }

    private static boolean inside(double x, double y, double z,
                                  double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }
}
