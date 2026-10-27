package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic JUnit 5 test for Core two-gate admission and syntax validation (Phase 1).
 * Tests token gating in geometryKinds and feature flag distortionVectorBuffer independently.
 */
final class DistortionAdmissionTest {

    private static final String RING_VDF = """
        {
          "vdf_version": 1,
          "id": "test:distortion_ring",
          "paths": [],
          "geometries": [
            {
              "id": "g_wave",
              "kind": "DISTORTION_WAVE",
              "period": 2.0,
              "min_radius": 1.0,
              "max_radius": 8.0,
              "plane": "HORIZONTAL_GROUND",
              "max_alpha": 0.8
            }
          ],
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            { "id": "c", "role": "CORE", "geometry": "g_wave", "material": "m", "drivers": [], "emission": {} }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

    private static final String RIFT_VDF = """
        {
          "vdf_version": 1,
          "id": "test:distortion_rift",
          "paths": [
            { "id": "path1", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,0,5] }
          ],
          "geometries": [
            {
              "id": "g_rift",
              "kind": "DISTORTION_WAVE",
              "period": 3.0,
              "min_radius": 0.0,
              "max_radius": 10.0,
              "plane": "HORIZONTAL_GROUND",
              "max_alpha": 1.0,
              "solver": {
                "kind": "RIFT",
                "path": "path1",
                "samples": 16,
                "blade_normal": [0, 1, 0]
              }
            }
          ],
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            { "id": "c", "role": "CORE", "geometry": "g_rift", "material": "m", "drivers": [], "emission": {} }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

    private static final String MACH_VDF = """
        {
          "vdf_version": 1,
          "id": "test:distortion_mach",
          "paths": [],
          "geometries": [
            {
              "id": "g_mach",
              "kind": "DISTORTION_WAVE",
              "period": 1.5,
              "min_radius": 0.0,
              "max_radius": 15.0,
              "plane": "HORIZONTAL_GROUND",
              "max_alpha": 0.9,
              "solver": {
                "kind": "MACH",
                "sound_speed": 343.0,
                "length": 6.0,
                "thickness": 0.3,
                "facets": 24,
                "rings": 8
              }
            }
          ],
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            { "id": "c", "role": "CORE", "geometry": "g_mach", "material": "m", "drivers": [], "emission": {} }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

    private static CoreCompiler.Capabilities baseTarget(List<String> geometryKinds, boolean distortionVectorBuffer) {
        return new CoreCompiler.Capabilities(
                "test", List.of("LINEAR"), List.of("WORLD", "LOCAL"),
                geometryKinds,
                List.of(), false, false, 45, false, false, false, false, false, false, false, false,
                List.of("ALL"), false, false, false, false, false, false, distortionVectorBuffer,
                false, false, false,
                java.util.Map.of(), CoreCompiler.DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS
        );
    }

    @Test
    void testGate1TokenMissingFromGeometryKinds() {
        var def = VdfLoader.load(RING_VDF);

        // Target has distortionVectorBuffer = true, but geometryKinds lacks DISTORTION_WAVE
        var target = baseTarget(List.of("BILLBOARD", "ANNULUS"), true);

        var entries = CoreCompiler.analyze(def, target);
        var unsupported = entries.stream().filter(e -> "UNSUPPORTED".equals(e.status())).toList();

        assertEquals(1, unsupported.size(), "Gate 1: Must emit exactly one unsupported entry when token is missing");
        assertEquals("geometry:g_wave:DISTORTION_WAVE", unsupported.get(0).feature());
    }

    @Test
    void testGate2DistortionVectorBufferDisabled() {
        var def = VdfLoader.load(RING_VDF);

        // Target HAS DISTORTION_WAVE token, but distortionVectorBuffer is false
        var target = baseTarget(List.of("BILLBOARD", "DISTORTION_WAVE"), false);

        var entries = CoreCompiler.analyze(def, target);
        var unsupported = entries.stream().filter(e -> "UNSUPPORTED".equals(e.status())).toList();

        assertEquals(1, unsupported.size(), "Gate 2: Must emit exactly one unsupported entry when feature flag is disabled");
        assertEquals("geometry:g_wave:distortionVectorBuffer", unsupported.get(0).feature());
    }

    @Test
    void testBothGatesDisabledEmitsTwoEntries() {
        var def = VdfLoader.load(RING_VDF);

        // Target lacks token AND has distortionVectorBuffer = false
        var target = baseTarget(List.of("BILLBOARD"), false);

        var entries = CoreCompiler.analyze(def, target);
        var unsupported = entries.stream().filter(e -> "UNSUPPORTED".equals(e.status())).toList();

        assertEquals(2, unsupported.size(), "Must emit both token and feature flag unsupported entries");
        var features = unsupported.stream().map(CoreCompiler.CapabilityEntry::feature).toList();
        assertTrue(features.contains("geometry:g_wave:DISTORTION_WAVE"));
        assertTrue(features.contains("geometry:g_wave:distortionVectorBuffer"));
    }

    @Test
    void testBothGatesEnabledAdmitsAllVariants() {
        // Target has BOTH gates enabled
        var target = baseTarget(List.of("BILLBOARD", "DISTORTION_WAVE"), true);

        // Variant A: Ring
        var entriesRing = CoreCompiler.analyze(VdfLoader.load(RING_VDF), target);
        assertTrue(entriesRing.stream().noneMatch(e -> !"SUPPORTED".equals(e.status())),
                "Ring must be fully supported when both gates are open");

        // Variant B: Rift
        var entriesRift = CoreCompiler.analyze(VdfLoader.load(RIFT_VDF), target);
        assertTrue(entriesRift.stream().noneMatch(e -> !"SUPPORTED".equals(e.status())),
                "Rift must be fully supported when both gates are open");

        // Variant C: Mach
        var entriesMach = CoreCompiler.analyze(VdfLoader.load(MACH_VDF), target);
        assertTrue(entriesMach.stream().noneMatch(e -> !"SUPPORTED".equals(e.status())),
                "Mach must be fully supported when both gates are open");
    }

    @Test
    void testCapabilitiesWitherMethods() {
        var target = baseTarget(List.of("BILLBOARD"), false);
        assertFalse(target.geometryKinds().contains("DISTORTION_WAVE"));
        assertFalse(target.distortionVectorBuffer());

        var enabledTarget = target.withGeometryKind("DISTORTION_WAVE").withDistortionVectorBuffer(true);
        assertTrue(enabledTarget.geometryKinds().contains("DISTORTION_WAVE"));
        assertTrue(enabledTarget.distortionVectorBuffer());

        // Calling withGeometryKind again with existing kind returns same or equivalent
        var idempotent = enabledTarget.withGeometryKind("DISTORTION_WAVE");
        assertEquals(enabledTarget.geometryKinds().size(), idempotent.geometryKinds().size());
    }

    @Test
    void testSyntaxValidationOfAuthoredParameters() {
        // Valid definitions parse into expected records
        var defRing = VdfLoader.load(RING_VDF);
        var geomRing = (Model.DistortionWaveGeometry) defRing.geometries().get("g_wave").spec();
        assertEquals(2.0, geomRing.period());
        assertEquals(1.0, geomRing.minRadius());
        assertEquals(8.0, geomRing.maxRadius());
        assertEquals(Model.DistortionPlane.HORIZONTAL_GROUND, geomRing.plane());
        assertEquals(0.8, geomRing.maxAlpha());
        assertNull(geomRing.solver());

        var defRift = VdfLoader.load(RIFT_VDF);
        var geomRift = (Model.DistortionWaveGeometry) defRift.geometries().get("g_rift").spec();
        assertInstanceOf(DistortionSolverSpec.Rift.class, geomRift.solver());

        var defMach = VdfLoader.load(MACH_VDF);
        var geomMach = (Model.DistortionWaveGeometry) defMach.geometries().get("g_mach").spec();
        assertInstanceOf(DistortionSolverSpec.Mach.class, geomMach.solver());

        // Invalid period <= 0
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"period\": 2.0", "\"period\": 0.0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"period\": 2.0", "\"period\": -1.0")));

        // Negative min_radius
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"min_radius\": 1.0", "\"min_radius\": -0.5")));

        // max_radius < min_radius
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"max_radius\": 8.0", "\"max_radius\": 0.5")));

        // max_alpha out of range [0, 1]
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"max_alpha\": 0.8", "\"max_alpha\": 1.5")));
        assertThrows(CoreException.class, () -> VdfLoader.load(RING_VDF.replace("\"max_alpha\": 0.8", "\"max_alpha\": -0.1")));
    }
}
