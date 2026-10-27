package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.SplineMeshTemplateBuilder;

/**
 * Review v5-1: the spline count source is EXPLICIT, per-backend state — no
 * static "last renderer wins" slot. {@link RenderQuality} carries the count
 * provider its backend assigned; BasicGeometryTopology receives it as a
 * parameter. A null provider (early probes, standalone quality without a
 * backend) falls back to a one-shot builder count.
 */
final class SplineTopologyCountCache {
    private SplineTopologyCountCache() {}

    /** Count source bound to ONE backend's renderer; null = unbound. */
    interface Provider {
        long splineColorVertices(Model.SplineMeshGeometry geometry);
    }

    static long cachedCount(Provider provider, Model.SplineMeshGeometry geometry) {
        if (provider != null) return provider.splineColorVertices(geometry);
        return SplineMeshTemplateBuilder.vertexCount(geometry);
    }
}
