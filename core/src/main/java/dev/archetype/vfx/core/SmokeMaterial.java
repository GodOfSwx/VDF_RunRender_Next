package dev.archetype.vfx.core;

import java.util.Objects;

/** Renderer-independent contract for a procedural, translucent smoke surface (not a volume solver). */
public record SmokeMaterial(
        Mapping mapping, double scale, Model.Vec3 stretch, Model.Vec3 flow,
        double density, double threshold, double softness, double warp,
        double evolution, double swirl, int octaves, long seed, double edgeFade
) {
    public enum Mapping { UV, CYLINDRICAL }

    public SmokeMaterial {
        Objects.requireNonNull(mapping, "mapping");
        Objects.requireNonNull(stretch, "stretch");
        Objects.requireNonNull(flow, "flow");
        range("scale", scale, 0.01, 64);
        range("stretch.x", stretch.x(), 0.01, 16);
        range("stretch.y", stretch.y(), 0.01, 16);
        range("stretch.z", stretch.z(), 0.01, 16);
        range("flow.x", flow.x(), -16, 16);
        range("flow.y", flow.y(), -16, 16);
        range("flow.z", flow.z(), -16, 16);
        range("density", density, 0, 4);
        range("threshold", threshold, 0, 1);
        range("softness", softness, 0.001, 1);
        range("warp", warp, 0, 4);
        range("evolution", evolution, 0, 16);
        range("swirl", swirl, -16, 16);
        range("octaves", octaves, 1, 5);
        range("seed", seed, 0, 0xffffffffL);
        range("edge_fade", edgeFade, 0, 0.5);
    }

    private static void range(String field, double value, double min, double max) {
        if (!Double.isFinite(value) || value < min || value > max)
            throw new CoreException("CORE_SMOKE_RANGE", "smoke." + field,
                    "Must be finite and within [" + min + ", " + max + "]");
    }
}
