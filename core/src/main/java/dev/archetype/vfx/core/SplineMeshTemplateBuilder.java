package dev.archetype.vfx.core;

import java.util.ArrayList;
import java.util.List;

import static dev.archetype.vfx.core.Model.*;

/**
 * G4 (GLM-HANDOFF plan → G4-SPLINE-MESH-DESIGN.md §S5 bước 3): the missing
 * adapter that builds an immutable {@link SplineMeshTemplate} from an authored
 * {@link SplineMeshGeometry}. Reuses the existing Core helpers —
 * {@link SplineSampling#parameters} for the ring plan, transported frames
 * via {@link SplineFrameBuffer}, {@link SplineMeshSection} polygons/ripple/
 * profile — and does NOT duplicate any sampler math.
 *
 * Scope (design v3 support matrix):
 * - Uniform (subdivisions) and adaptive (adaptive_sampling) centerlines,
 *   static control points only; section_morph is rejected upstream by the
 *   Runtime admission, so this builder never receives morph data (morph=null).
 * - Sections are built per ring: normalized polygon × profile(t) × ripple.
 * - Winding/layout per the template constructor contract:
 *   body (rings-1)*sides*4, caps sides*8 (when capped), UV per template rules.
 * - Allocation happens only here (topology planning); nothing per frame.
 */
public final class SplineMeshTemplateBuilder {

    private SplineMeshTemplateBuilder() {}

    /** Builds the immutable topology for an authored spline geometry (static control points). */
    public static SplineMeshTemplate build(SplineMeshGeometry geometry) {
        // 1) Ring plan: uniform (count-1)*subdiv+1 or adaptive plan (SplineSampling:13).
        double[] plan = SplineSampling.parameters(geometry);
        int rings = plan.length;
        if (rings < 2) throw new IllegalArgumentException("Spline plan must produce at least 2 rings");

        // 2) Transported frames from the static control points.
        SplineFrameBuffer frames = SplineFrameBuffer.forGeometry(geometry);

        // 3) Normalized section polygon (radius-1 basis; dimensions apply in deformInto).
        List<Model.Vec2> polygon = SplineMeshSection.points(geometry, geometry.section());
        int sides = polygon.size();
        if (sides < 3) throw new IllegalArgumentException("Spline section needs at least 3 vertices");

        // 4) Per-ring sections: x × widthProfile(t), y × depthProfile(t), each
        //    scaled independently (review F1: the previous min/aspect blend
        //    swapped axes for asymmetric profiles), then ripple per side.
        //    deformInto multiplies x by width and y by depth at render time,
        //    so the stored unit polygon keeps profile factors per axis.
        double[] sections = new double[rings * sides * 2];
        for (int ring = 0; ring < rings; ring++) {
            double t = plan[ring];
            double widthScale = SplineMeshSection.profile(geometry.widthProfile(), t);
            double depthScale = SplineMeshSection.profile(geometry.depthProfile(), t);
            for (int side = 0; side < sides; side++) {
                double ripple = geometry.rippleStrength() > 0
                        ? SplineMeshSection.ripple(geometry, side, sides, t)
                        : 1.0;
                var p = polygon.get(side);
                int q = (ring * sides + side) * 2;
                sections[q] = p.x() * widthScale * ripple;
                sections[q + 1] = p.y() * depthScale * ripple;
            }
        }

        // 5) Node winding per template contract (constructor :55-66 validates).
        boolean capped = geometry.capped();
        int bodyQuads = (rings - 1) * sides;
        int capQuads = capped ? sides * 2 : 0;
        int[] nodes = new int[(bodyQuads + capQuads) * 4];
        int cursor = 0;
        for (int ring = 0; ring < rings - 1; ring++) {
            for (int side = 0; side < sides; side++) {
                int next = (side + 1) % sides;
                nodes[cursor++] = ring * sides + side;
                nodes[cursor++] = ring * sides + next;
                nodes[cursor++] = (ring + 1) * sides + next;
                nodes[cursor++] = (ring + 1) * sides + side;
            }
        }
        if (capped) {
            // Start cap (ring 0, outward -tangent) and end cap (ring rings-1).
            for (int end = 0; end < 2; end++) {
                int ring = end == 0 ? 0 : rings - 1;
                for (int side = 0; side < sides; side++) {
                    int next = (side + 1) % sides;
                    int a = end == 0 ? next : side;
                    int b = end == 0 ? side : next;
                    nodes[cursor++] = rings * sides + end;
                    nodes[cursor++] = ring * sides + a;
                    nodes[cursor++] = ring * sides + b;
                    nodes[cursor++] = ring * sides + b;
                }
            }
        }

        // 6) UV: PER QUAD-VERTEX (uv.length == nodes.length*2 — template contract :36).
        //    U wraps around the section, V follows the sampled centerline (0..1);
        //    caps keep planar coordinates. Body quads duplicate the wrap vertex
        //    (side+1)%sides with U=1 at the seam only when side==sides-1 — the
        //    template's U convention follows the section parameter, so a shared
        //    node gets U of its own side (matching template wave-coordinate use).
        float[] uv = new float[nodes.length * 2];
        for (int v = 0; v < nodes.length; v++) {
            int node = nodes[v];
            boolean cap = capped && v >= bodyQuads * 4;
            if (cap) {
                // Planar cap UV at the seam duplicate corners (template cap winding
                // repeats corner b twice — keep both at the same planar spot).
                uv[v * 2] = 0.5f;
                uv[v * 2 + 1] = node == rings * sides ? 0f : 1f;
            } else {
                int ring = node / sides, side = node % sides;
                uv[v * 2] = (float) (side / (double) sides);
                uv[v * 2 + 1] = (float) frames.longitudinalUv[ring];
            }
        }

        // 7) Template with adaptive metadata (fixed control points + plan).
        double[] controlFlat = new double[geometry.controlPoints().size() * 3];
        for (int i = 0; i < geometry.controlPoints().size(); i++) {
            var p = geometry.controlPoints().get(i);
            controlFlat[i * 3] = p.x();
            controlFlat[i * 3 + 1] = p.y();
            controlFlat[i * 3 + 2] = p.z();
        }
        return new SplineMeshTemplate(rings, sides, frames.frames, sections, nodes, uv,
                plan, false, geometry.adaptiveSampling() != null ? controlFlat : null,
                null, null);
    }

    /** Colored-vertex count for quality planning (S3 formula; caps included). */
    public static long vertexCount(SplineMeshGeometry geometry) {
        double[] plan = SplineSampling.parameters(geometry);
        int rings = plan.length;
        int sides = SplineSectionSampling.vertexCount(geometry, geometry.section());
        long total = (long) (rings - 1) * sides * 4;
        if (geometry.capped()) total += (long) sides * 8;
        return total;
    }
}
