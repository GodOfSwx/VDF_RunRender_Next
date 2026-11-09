package dev.vdfrunrender.gameplay;

/**
 * One target sampled by the caller for an area event. {@code id} is the stable caller-owned target
 * identity (for example a Minecraft entity id); it is used only for de-duplication and ordering.
 * The center is the binding's chosen representative point for the target, not part of a generic
 * skill schema.
 */
public record AreaCandidate(int id, double centerX, double centerY, double centerZ) {
    public AreaCandidate {
        if (id < 0) throw new IllegalArgumentException("id must be non-negative");
        if (!Double.isFinite(centerX) || !Double.isFinite(centerY) || !Double.isFinite(centerZ)) {
            throw new IllegalArgumentException("candidate center must be finite");
        }
    }
}
