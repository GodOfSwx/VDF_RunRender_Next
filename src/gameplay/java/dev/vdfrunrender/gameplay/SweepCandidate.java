package dev.vdfrunrender.gameplay;

/**
 * One candidate target as sampled by the caller at contact time. {@code id} is the Minecraft entity
 * id, used only for the stable ordering rule; {@code wallBlocked} is the caller's line-of-sight
 * result. The engine never invents positions or ids.
 */
public record SweepCandidate(int id, double centerX, double centerY, double centerZ, boolean wallBlocked) {
    public SweepCandidate {
        if (id < 0) throw new IllegalArgumentException("id must be non-negative");
        if (!Double.isFinite(centerX) || !Double.isFinite(centerY) || !Double.isFinite(centerZ))
            throw new IllegalArgumentException("candidate center must be finite");
    }
}
