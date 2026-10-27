package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model.SplineMeshGeometry;
import dev.archetype.vfx.core.Model.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.archetype.vfx.core.Model.SplineSection;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G4 S5 bước 3 regression: the new builder must produce templates that pass
 * the template's own strict constructor validation (layout, winding, caps,
 * parameters, finite frames), and its counts must match the §S3 formula
 * ((rings-1)*sides*4 + sides*8 caps). Geometry oracle is hand-derived — the
 * Catmull-Rom 2-point clamp blend f(u)=0.5u+1.5u²−u³ per the reviewed design.
 */
class SplineMeshTemplateBuilderTest {

    /** Straight 3-point +Y spline, CIRCLE sides 4, subdivisions 2 → rings 5. */
    private static SplineMeshGeometry basic() {
        return new SplineMeshGeometry(
                List.of(new Vec3(0, 0, 0), new Vec3(0, 2, 0), new Vec3(0, 4, 0)),
                SplineSection.CIRCLE, List.of(), List.of(), 4,
                2, 2, 2,
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                0, 0, 6, 0, 2, 0, 0, true,
                null, null, null, null, null, null, List.of(),
                0, 0, null, Model.SplineTextureDistance.CENTERLINE);
    }

    @Test
    void buildPassesTemplateValidationAndMatchesCounts() {
        var template = SplineMeshTemplateBuilder.build(basic());
        // rings = (3-1)*2+1 = 5; sides = 4 (CIRCLE authored 4)
        assertEquals(5, template.ringCount());
        // body (5-1)*4*4 = 64 + caps 4*8 = 32 → 96
        assertEquals(96, template.vertexCount());
        assertEquals(96, SplineMeshTemplateBuilder.vertexCount(basic()));
        // nodeCount = rings*sides + 2 = 22
        assertEquals(22, template.nodeCount());
        // Cap detection: body vertices get -1, cap vertices split 0/1
        assertEquals(-1, template.capEndAt(0));
        assertEquals(0, template.capEndAt(64));
        assertEquals(1, template.capEndAt(64 + 16));
    }

    @Test
    void uncappedBuildUsesBodyOnlyLayout() {
        var geometry = basic();
        // uncapped variant via constructor path: rebuild with capped=false
        var uncapped = new SplineMeshGeometry(
                geometry.controlPoints(), geometry.section(), List.of(), List.of(), 4,
                2, 2, 2, geometry.widthProfile(), geometry.depthProfile(),
                0, 0, 6, 0, 2, 0, 0, false,
                null, null, null, null, null, null, List.of(),
                0, 0, null, Model.SplineTextureDistance.CENTERLINE);
        var template = SplineMeshTemplateBuilder.build(uncapped);
        assertEquals(64, template.vertexCount());
        assertEquals(64, SplineMeshTemplateBuilder.vertexCount(uncapped));
    }

    @Test
    void adaptiveBuildKeepsFixedControlPointMetadata() {
        var geometry = new SplineMeshGeometry(
                List.of(new Vec3(0, 0, 0), new Vec3(1, 2, 0), new Vec3(0, 4, 0)),
                SplineSection.CIRCLE, List.of(), List.of(), 6,
                1, 1, 8, // subdivisions ignored when adaptive present in decoder; 8 here is fine for record
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                0, 0, 6, 0, 2, 0, 0, true,
                null, null, null, null, null, null, List.of(),
                0, 0, new Model.AdaptiveSplineSampling(0.01, 2, 32, 0, 0, 0),
                Model.SplineTextureDistance.CENTERLINE);
        var template = SplineMeshTemplateBuilder.build(geometry);
        // Adaptive plan length within authored bounds; caps included in count
        assertTrue(template.ringCount() >= 2 && template.ringCount() <= 32,
                "adaptive rings within [min,max]: " + template.ringCount());
        long expected = (long) (template.ringCount() - 1) * 6 * 4 + 6 * 8;
        assertEquals(expected, SplineMeshTemplateBuilder.vertexCount(geometry));
        assertEquals(expected, template.vertexCount());
    }

    @Test
    void deformedStraightSplineMatchesHandCatmullRomOracle() {
        // 2 control points, endpoint clamp: B(u) = p1 + (p2-p1)*f(u),
        // f(u) = 0.5u + 1.5u² − u³ (design v3 oracle). landmarks:
        // f(0)=0, f(0.25)=0.203125, f(0.5)=0.5, f(1)=1.
        var twoPoint = new SplineMeshGeometry(
                List.of(new Vec3(0, 0, 0), new Vec3(0, 2, 0)),
                SplineSection.CIRCLE, List.of(), List.of(), 4,
                2, 2, 2,
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)),
                0, 0, 6, 0, 2, 0, 0, false, // uncapped for a pure body check
                null, null, null, null, null, null, List.of(),
                0, 0, null, Model.SplineTextureDistance.CENTERLINE);
        var template = SplineMeshTemplateBuilder.build(twoPoint);
        // rings = (2-1)*2+1 = 3 → t = 0, 0.5, 1
        assertEquals(3, template.ringCount());
        // CIRCLE radius-1 polygon at width=depth=2 → ±2 offsets around center.
        var positions = new double[template.nodeCount() * 3];
        var normals = new double[template.nodeCount() * 3];
        var out = new float[template.vertexCount() * 8];
        template.deformInto(2, 2, 0, positions, normals, out);
        // Ring centers along +Y: B(0)=0, B(0.5)=0.5→y=1, B(1)=1→y=2
        // The frame for a straight +Y line has tangent (0,1,0); the RMG root
        // right/up span the XZ plane. Section points at angle −90°,0°,90°,180°
        // map onto the plane axes; offsets are ±2.
        // Verify per-ring centerline Y positions via the body quad positions.
        // Vertex 0 = ring0,side0 (angle −90° → local (0,−1) → offset −2 in one
        // plane axis). Its position must be center ± 2 on the plane axes.
        double y0 = out[1], y1 = out[4 * 8 + 1], y2 = out[2 * 4 * 8 + 1];
        // Body quads ordered ring-major: first quad ring0, last body quad ring2.
        // Ring y-centers: 0, 1, 2 (hand f(0.5)=0.5 × length 2).
        assertTrue(Math.abs(y0 - 0) < 1e-9, "ring0 y=" + y0);
        assertTrue(Math.abs(y1 - 0) < 1e-9, "ring0 side-1 y=" + y1 + " (same ring center)");
        assertTrue(Math.abs(y2 - 0) < 1e-9, "ring0 side-2 y=" + y2);
        // First vertex of the last body quad: connects ring(rings-2)=ring1 to ring2.
        // Corner 0 belongs to ring1 (y=1); corner 3 belongs to ring2 (y=2).
        int lastQuadStart = (template.vertexCount() - 4) * 8;
        double yCorner0 = out[lastQuadStart + 1];
        assertTrue(Math.abs(yCorner0 - 1) < 1e-9, "last quad corner0 (ring1) y=" + yCorner0);
        double yCorner3 = out[lastQuadStart + 3 * 8 + 1];
        assertTrue(Math.abs(yCorner3 - 2) < 1e-9, "last quad corner3 (ring2) y=" + yCorner3);
        // Radial offsets ±2: check the X or Z magnitude of ring0 corners.
        double mag = Math.hypot(out[0], out[2]);
        assertTrue(Math.abs(mag - 2) < 1e-9, "radial offset=" + mag);
    }
}
