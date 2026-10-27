package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;

/**
 * Shared topology contract for basic-geometry planning and emission
 * (BASIC_GEOMETRY_REPAIR_PLAN §4.1). Both RenderQuality passes and the
 * backend submit path derive detail and vertex counts from here so the
 * reserved budget always equals the vertices actually submitted.
 *
 * Detail semantics per geometry:
 * - SPHERE / DIRECTIONAL_HULL / CONE: authored facets (one-dimensional detail).
 * - PYRAMID: static mesh — detail 0 is valid (no facet reduction).
 * - ANNULUS: renderer resolution (default 32 segments); detail = segment count.
 * - ARC_BLADE / RING_SHELL: fixed two-dimensional authored topology. Detail 0
 *   prevents the one-dimensional LOD loop from reserving fewer vertices than emitted.
 */
final class BasicGeometryTopology {
    private BasicGeometryTopology() {}

    /** Detail that this geometry's admission loop can reduce under LOD/budget pressure;
     *  0 for static meshes whose cost never changes. */
    static int authoredDetail(Model.GeometrySpec shape) {
        if (shape instanceof Model.SphereGeometry sphere) return sphere.facets();
        if (shape instanceof Model.DirectionalHullGeometry hull) return hull.facets();
        if (shape instanceof Model.ConeGeometry cone) return cone.facets();
        if (shape instanceof Model.AnnulusGeometry) return 32; // renderer resolution, no JSON field
        return 0; // pyramid/cube/billboard and fixed two-dimensional arc/shell
    }

    /** Minimum selectable detail for the reduction loop; must stay valid for the builder. */
    static int minDetail(Model.GeometrySpec shape) {
        int authored = authoredDetail(shape);
        return authored == 0 ? 0 : Math.min(authored, 6);
    }

    /**
     * Colored-vertex count for the given detail (the count the emitter submits
     * through the shared QUADS path). Wire doubles every quad's vertices.
     *
     * Formulas (plan §4.1 table):
     * - Pyramid: Q=5
     * - Cone detail F: Q=2F
     * - Annulus detail S: Q=S (single flat band, NO_CULL color pass)
     * - Arc: Q per thickness/taper/seam rules of the plan §4.3
     * - RingShell TORUS R×P: Q=R*P; DOME: Q=R*P (+R when closedBottom)
     */
    /** Review v6: the provider travels as a METHOD PARAMETER through the
     *  quality planning pass — no ThreadLocal, no allocation on any path.
     *  Null provider (standalone callers) falls back to a one-shot count. */
    static long vertexCount(Model.GeometrySpec shape, int detail, boolean wire) {
        return vertexCount(null, shape, detail, wire);
    }
    static long vertexCount(SplineTopologyCountCache.Provider provider, Model.GeometrySpec shape, int detail, boolean wire) {
        long quads;
        if (shape instanceof Model.PyramidGeometry) quads = 5;
        else if (shape instanceof Model.ConeGeometry) {
            if (detail < 3 || detail > 128) throw new IllegalArgumentException("Cone detail must be in [3,128]");
            quads = 2L * detail;
        } else if (shape instanceof Model.AnnulusGeometry) {
            if (detail < 3 || detail > 256) throw new IllegalArgumentException("Annulus detail must be in [3,256]");
            quads = detail;
        } else if (shape instanceof Model.ArcBladeGeometry arc) quads = arcQuads(arc);
        else if (shape instanceof Model.RingShellGeometry shell) quads = shellQuads(shell);
        else if (shape instanceof Model.SplineMeshGeometry spline) {
            // G4 §S3 + review v6: the count routes through the provider passed
            // by the CALLING quality pass — explicit per-backend ownership as
            // a parameter, zero allocation on every path.
            long vertices = SplineTopologyCountCache.cachedCount(provider, spline);
            return wire ? vertices * 2 : vertices;
        }
        else throw new IllegalArgumentException("Not a ported basic geometry: " + shape);
        return quads * (wire ? 8 : 4);
    }

    private static long arcQuads(Model.ArcBladeGeometry arc) {
        int s = arc.arcSegments(), b = arc.widthSegments();
        if (arc.thickness() <= 0) return (long) s * b;
        boolean fullSweep = arc.arcAngleDegrees() >= 360.0;
        // A cap is only needed where the end still has width: tapered-to-zero ends
        // have no area to close (plan §4.1: Cs=1 only when taperStart=0, etc.).
        int startCap = arc.taperStart() == 0 ? 1 : 0;
        int endCap = arc.taperEnd() == 0 ? 1 : 0;
        if (fullSweep && startCap + endCap == 2) { startCap = 0; endCap = 0; } // seam closes itself
        return 2L * s * b + 2L * s + (long) b * (startCap + endCap);
    }

    private static long shellQuads(Model.RingShellGeometry shell) {
        int r = shell.ringSegments();
        int p = shell.profileSegments();
        boolean torus = shell.topology() == Model.RingShellTopology.TORUS;
        long body = (long) r * p; // DOME P intervals include both profile endpoints
        long cap = (!torus && shell.closedBottom()) ? r : 0;
        return body + cap;
    }
}
