package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

class GeometryExtractorTest {

    @Test
    @DisplayName("Tier 1: Known primitive templates produce exact aerodynamic dimensions")
    void testTier1KnownPrimitives() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Arrow template
        extractor.extractFromTemplate("arrow", result);
        assertEquals(GeometryExtractor.Tier.TIER1_PRIMITIVE, result.tier);
        assertFalse(result.isFallback);
        assertEquals(0.05, result.baseRadius, 1e-4);
        assertEquals(0.005, result.noseRadius, 1e-4);
        assertEquals(0.10, result.bluntness, 1e-4);
        assertEquals(Math.toRadians(12.0), result.coneHalfAngleRad, 1e-4);

        // Fireball template (blunt spherical projectile)
        extractor.extractFromTemplate("fireball", result);
        assertEquals(GeometryExtractor.Tier.TIER1_PRIMITIVE, result.tier);
        assertFalse(result.isFallback);
        assertEquals(0.50, result.baseRadius, 1e-4);
        assertEquals(0.50, result.noseRadius, 1e-4);
        assertEquals(1.0, result.bluntness, 1e-4);
        assertEquals(Math.PI * 0.5, result.coneHalfAngleRad, 1e-4);

        // Trident template
        extractor.extractFromTemplate("trident", result);
        assertEquals(GeometryExtractor.Tier.TIER1_PRIMITIVE, result.tier);
        assertFalse(result.isFallback);
        assertEquals(0.12, result.baseRadius, 1e-4);
        assertEquals(0.015, result.noseRadius, 1e-4);
        assertEquals(0.125, result.bluntness, 1e-4);
        assertEquals(Math.toRadians(15.0), result.coneHalfAngleRad, 1e-4);
    }

    @Test
    @DisplayName("Tier 2: Model definition with SphereGeometry derives blunt body parameters")
    void testTier2SphereGeometry() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_sphere","paths":[],
                 "parameters":{"wake_radius":{"default":0.4,"min":0.01,"max":10,"mutability":"RUNTIME"}},
                 "geometries":[{"id":"geom_sphere","kind":"SPHERE","facets":16}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_sphere","material":"mat",
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, result.tier);
        assertFalse(result.isFallback);
        assertEquals(0.4, result.baseRadius, 1e-4, "Base radius should match authored wake_radius");
        assertEquals(0.4, result.noseRadius, 1e-4, "Sphere nose radius matches base radius");
        assertEquals(1.0, result.bluntness, 1e-4, "Sphere is completely blunt Rn/Rb = 1.0");
        assertEquals(Math.PI * 0.5, result.coneHalfAngleRad, 1e-4);
    }

    @Test
    @DisplayName("Tier 2: Model definition with DirectionalHull derives slender nose parameters")
    void testTier2DirectionalHull() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_hull","paths":[],
                 "parameters":{"wake_radius":{"default":0.1,"min":0.01,"max":10,"mutability":"RUNTIME"},
                               "cone_half_angle":{"default":10.31324,"min":1,"max":90,"mutability":"RUNTIME"}},
                 "geometries":[{"id":"geom_hull","kind":"DIRECTIONAL_HULL","length":1.0,"radial_scale":1.0,"facets":12,
                                "profile":[{"time":0,"value":1.0},{"time":1,"value":0.1}],"pivot":"START"}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_hull","material":"mat",
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, result.tier);
        assertFalse(result.isFallback);
        assertEquals(0.1, result.baseRadius, 1e-4, "Base radius matches wake_radius");
        assertTrue(result.bluntness < 0.20, "Directional hull is slender");
        assertEquals(0.18, result.coneHalfAngleRad, 1e-3);
    }

    @Test
    @DisplayName("Tier 3: AABB Fallback computes equivalent radius and flags fallback")
    void testTier3AabbFallback() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Entity bounding box: width = 0.6m, height = 0.8m, depth = 0.6m
        extractor.extractFromAabb(0.6, 0.8, 0.6, result);

        assertEquals(GeometryExtractor.Tier.TIER3_AABB_FALLBACK, result.tier);
        assertTrue(result.isFallback);
        // Equivalent radius Rb = 0.5 * sqrt(0.6 * 0.8) ~ 0.3464
        double expectedRb = 0.5 * Math.sqrt(0.6 * 0.8);
        assertEquals(expectedRb, result.baseRadius, 1e-4);
        assertTrue(Double.isFinite(result.noseRadius));
        assertTrue(Double.isFinite(result.bluntness));
        assertTrue(Double.isFinite(result.coneHalfAngleRad));
        assertTrue(result.coneHalfAngleRad > 0 && result.coneHalfAngleRad <= Math.PI * 0.5);
    }

    @Test
    @DisplayName("Zero heap allocation in steady-state extraction")
    void testZeroAllocationSteadyState() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Warmup JIT (20,000 iterations)
        for (int i = 0; i < 20_000; i++) {
            extractor.extractFromTemplate("arrow", result);
            extractor.extractFromAabb(0.5, 0.5, 1.0, result);
        }

        ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        if (!(mxBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);

        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 1_000; i++) {
            extractor.extractFromTemplate("arrow", result);
            extractor.extractFromAabb(0.5, 0.5, 1.0, result);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "Steady-state extraction must produce strictly 0 heap bytes");
    }

    @Test
    @DisplayName("Batch B: SphereGeometry extracts local sphere.radius() without baking static scale")
    void testSphereRadiusExtractionWithoutAuthoredParam() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_sphere_local","paths":[],
                 "parameters":{},
                 "geometries":[{"id":"geom_sphere","kind":"SPHERE","radius":2.5,"facets":16}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_sphere","material":"mat",
                   "scale":[3.0, 3.0, 3.0],
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, result.tier);
        assertFalse(result.isFallback);
        // Base radius must be local sphere.radius() = 2.5, NOT static-scale baked (2.5 * 3 = 7.5)
        assertEquals(2.5, result.baseRadius, 1e-4, "Base radius must match local sphere.radius()");
        assertEquals(2.5, result.noseRadius, 1e-4, "Sphere nose radius matches base radius");
        assertEquals(1.0, result.bluntness, 1e-4, "Sphere bluntness is 1.0");
        assertEquals(5.0, result.length, 1e-4, "Sphere length is diameter = 2 * radius");
    }

    @Test
    @DisplayName("Batch B: DirectionalHull scans profile for leading edge at +Z and computes geometry-derived angle")
    void testDirectionalHullLeadingEdgeAndConeAngle() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Directional hull: length 2.0, radial_scale 1.5
        // Profile: time=0 (base) value=0.8, time=1.0 (+Z leading edge) value=0.1
        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_hull_scan","paths":[],
                 "parameters":{},
                 "geometries":[{"id":"geom_hull","kind":"DIRECTIONAL_HULL","length":2.0,"radial_scale":1.5,"facets":12,
                                "profile":[{"time":0.0,"value":0.8},{"time":1.0,"value":0.1}],"pivot":"START"}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_hull","material":"mat",
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, result.tier);
        assertFalse(result.isFallback);
        // maxVal = 0.8 * 1.5 = 1.2 (base)
        assertEquals(1.2, result.baseRadius, 1e-4, "Base radius is maxVal * radialScale");
        // noseVal at max time (1.0) = 0.1 * 1.5 = 0.15 (nose)
        assertEquals(0.15, result.noseRadius, 1e-4, "Nose radius is noseVal * radialScale");
        // bluntness = 0.15 / 1.2 = 0.125
        assertEquals(0.125, result.bluntness, 1e-4, "Bluntness is rn / rb");
        // cone angle = atan2(1.2 - 0.15, 2.0) = atan2(1.05, 2.0) ~ 27.70°
        double expectedAngleRad = Math.atan2(1.05, 2.0);
        assertEquals(expectedAngleRad, result.coneHalfAngleRad, 1e-3, "Cone half angle derived from length and radii");
        assertEquals(2.0, result.length, 1e-4);
    }

    @Test
    @DisplayName("Batch B Closeout: DirectionalHull with boat-tail sharper than nose selects +Z leading nose")
    void testDirectionalHullBoatTailSharperThanNose() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Directional hull: length 2.0, radial_scale 1.0
        // Boat-tail profile:
        //   time = 0.0 (tail): value = 0.0 (needle tail)
        //   time = 0.4 (body): value = 1.0 (max base radius)
        //   time = 1.0 (+Z nose): value = 0.3 (blunt rounded nose)
        // If min(start, end) were used, it would wrongly select 0.0 (needle), causing bluntness = 0.0 (ATTACHED_CONE).
        // With +Z leading edge convention, it selects noseVal = 0.3, bluntness = 0.30 >= 0.20 (DETACHED_BOW).
        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_boat_tail","paths":[],
                 "parameters":{},
                 "geometries":[{"id":"geom_hull","kind":"DIRECTIONAL_HULL","length":2.0,"radial_scale":1.0,"facets":12,
                                "profile":[{"time":0.0,"value":0.0},{"time":0.4,"value":1.0},{"time":1.0,"value":0.3}],"pivot":"START"}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_hull","material":"mat",
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, result.tier);
        assertFalse(result.isFallback);
        assertEquals(1.0, result.baseRadius, 1e-4, "Base radius must be max body radius 1.0");
        assertEquals(0.3, result.noseRadius, 1e-4, "Nose radius must be +Z leading edge 0.3, NOT tail 0.0");
        assertEquals(0.30, result.bluntness, 1e-4, "Bluntness must be 0.30 (DETACHED_BOW regime), proving tail was not selected");
        assertTrue(result.bluntness >= 0.20, "Must be classified as blunt detached bow regime");

        // Now test with component rotated 180 degrees around Y axis (inverting +Z to local -Z)
        var invertedDef = VdfLoader.load("""
                {"vdf_version":1,"id":"test_boat_tail_inverted","paths":[],
                 "parameters":{},
                 "geometries":[{"id":"geom_hull","kind":"DIRECTIONAL_HULL","length":2.0,"radial_scale":1.0,"facets":12,
                                "profile":[{"time":0.0,"value":0.0},{"time":0.4,"value":1.0},{"time":1.0,"value":0.3}],"pivot":"START"}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_hull","material":"mat",
                   "rotation":[0.0, 3.1415926535, 0.0],
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(invertedDef, "head", result);
        assertEquals(1.0, result.baseRadius, 1e-4);
        // Under 180-deg Y-rotation, local -Z points forward, so tail (time 0.0, value 0.0) is leading
        assertEquals(0.0, result.noseRadius, 1e-4, "Inverted orientation leads with time 0.0");
        assertEquals(0.0, result.bluntness, 1e-4, "Inverted orientation bluntness is 0.0");
    }

    @Test
    @DisplayName("Tier 3 Fallback: CubeGeometry uses local size without baking static scale")
    void testTier3FallbackUsesLocalSizeWithoutBakingStaticScale() {
        var extractor = new GeometryExtractor();
        var result = new GeometryExtractor.ExtractedGeometry();

        // Unit cube with size = 1.0, but component has staticScale = (2.0, 2.0, 1.0)
        var definition = VdfLoader.load("""
                {"vdf_version":1,"id":"test_cube_scale","paths":[],
                 "parameters":{},
                 "geometries":[{"id":"geom_cube","kind":"CUBE","size":1.0}],
                 "materials":[{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"head","role":"CORE","geometry":"geom_cube","material":"mat",
                   "scale":[2.0, 2.0, 1.0],
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["head"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);

        extractor.extractFromDefinition(definition, "head", result);
        assertEquals(GeometryExtractor.Tier.TIER3_AABB_FALLBACK, result.tier);
        assertTrue(result.isFallback);
        // Local cube size = 1.0 -> Rb = 0.5 * sqrt(1 * 1) = 0.5.
        // It must NOT be baked with static scale (2.0), which would have wrongly yielded 0.5 * sqrt(2 * 2) = 1.0.
        assertEquals(0.5, result.baseRadius, 1e-4, "Base radius must be local unscaled 0.5, NOT static scale baked");
        assertEquals(0.25, result.noseRadius, 1e-4);
        assertEquals(0.5, result.bluntness, 1e-4);
    }
}

