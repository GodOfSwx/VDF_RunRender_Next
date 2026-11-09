package dev.vdfrunrender.gameplay;

/**
 * One live entity considered by a laser pulse. Coordinates are the live axis-aligned hitbox; the
 * caller fills this from the server world at the pulse tick, never from the client.
 */
public record LaserCandidate(int id, double minX, double minY, double minZ,
                             double maxX, double maxY, double maxZ) {
    public LaserCandidate {
        if (id < 0) throw new IllegalArgumentException("id must be non-negative");
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            throw new IllegalArgumentException("candidate box must be finite");
        }
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("candidate box must be ordered");
        }
    }
}
