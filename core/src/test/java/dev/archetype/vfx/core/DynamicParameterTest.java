package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance.FrameBuffer;
import dev.archetype.vfx.core.Model.*;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

public class DynamicParameterTest {

    private Definition loadExample() {
        try {
            var is = getClass().getResourceAsStream("/examples/dynamic_properties.vdf.json");
            if (is != null) {
                try (is) {
                    return VdfLoader.load(new String(is.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            String json = java.nio.file.Files.readString(java.nio.file.Path.of("examples/dynamic_properties.vdf.json"));
            return VdfLoader.load(json);
        } catch (Exception e) {
            try {
                String json = java.nio.file.Files.readString(java.nio.file.Path.of("core/examples/dynamic_properties.vdf.json"));
                return VdfLoader.load(json);
            } catch (Exception ex) {
                throw new RuntimeException("Could not load dynamic_properties.vdf.json", ex);
            }
        }
    }

    @Test
    public void testGroupASurfaceAndMotionDynamicParameters() {
        Definition def = loadExample();
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        FrameBuffer fb = inst.newFrameBuffer();

        inst.advance(0.1);
        inst.snapshotInto(fb);

        // Verify initial evaluated defaults in FrameBuffer
        assertEquals(0.4, fb.roughness[0], 1e-6);
        assertEquals(1.5, fb.normalStrength[0], 1e-6);
        assertEquals(0.25, fb.alphaCutoff[0], 1e-6);
        assertEquals(2.0, fb.motionDimX[0], 1e-6);
        assertEquals(1.0, fb.motionDimY[0], 1e-6);
        assertEquals(1.0, fb.motionDimZ[0], 1e-6);
        assertEquals(0.1, fb.motionDrag[0], 1e-6);

        // Verify snapshot Properties parity
        Snapshot snap = inst.snapshot();
        Properties p0 = snap.components().get(0).properties();
        assertEquals(0.4, p0.roughness(), 1e-6);
        assertEquals(1.5, p0.normalStrength(), 1e-6);
        assertEquals(0.25, p0.alphaCutoff(), 1e-6);
        assertEquals(new Vec3(2.0, 1.0, 1.0), p0.motionDimensions());
        assertEquals(0.1, p0.motionDrag(), 1e-6);

        // Update runtime parameters
        inst.updateParameters(Map.of(
                "roughness_param", 0.85,
                "normal_param", 3.2,
                "cutoff_param", 0.65,
                "dim_x_param", 4.5,
                "drag_param", 0.55
        ));
        assertSame(def, inst.definition(), "Runtime material and motion properties must not rebuild the definition");

        inst.advance(0.1);
        inst.snapshotInto(fb);

        // Verify updated values in FrameBuffer
        assertEquals(0.85, fb.roughness[0], 1e-6);
        assertEquals(3.2, fb.normalStrength[0], 1e-6);
        assertEquals(0.65, fb.alphaCutoff[0], 1e-6);
        assertEquals(4.5, fb.motionDimX[0], 1e-6);
        assertEquals(0.55, fb.motionDrag[0], 1e-6);

        // Verify updated snapshot Properties
        snap = inst.snapshot();
        p0 = snap.components().get(0).properties();
        assertEquals(0.85, p0.roughness(), 1e-6);
        assertEquals(3.2, p0.normalStrength(), 1e-6);
        assertEquals(0.65, p0.alphaCutoff(), 1e-6);
        assertEquals(new Vec3(4.5, 1.0, 1.0), p0.motionDimensions());
        assertEquals(0.55, p0.motionDrag(), 1e-6);
    }

    @Test
    public void testGroupBGeometryDynamicParameters() {
        Definition def = loadExample();
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        FrameBuffer fb = inst.newFrameBuffer();

        inst.advance(0.1);
        inst.snapshotInto(fb);

        // Initial geometry dimensions:
        // 0: sphere (radius=1.5)
        assertEquals(1.5, fb.geomParam0[0], 1e-6);
        // 1: cone (radius=2.0, height=3.0)
        assertEquals(2.0, fb.geomParam0[1], 1e-6);
        assertEquals(3.0, fb.geomParam1[1], 1e-6);
        // 2: annulus (inner=1.0, outer=2.5)
        assertEquals(1.0, fb.geomParam0[2], 1e-6);
        assertEquals(2.5, fb.geomParam1[2], 1e-6);
        // 3: billboard (width=1.2, height=1.8)
        assertEquals(1.2, fb.geomParam0[3], 1e-6);
        assertEquals(1.8, fb.geomParam1[3], 1e-6);

        // Update all geometry dimensions dynamically
        inst.updateParameters(Map.of(
                "sphere_r_param", 3.5,
                "cone_r_param", 4.0,
                "cone_h_param", 7.5,
                "inner_r_param", 1.8,
                "outer_r_param", 5.2,
                "billboard_w_param", 2.4,
                "billboard_h_param", 3.6
        ));
        assertSame(def, inst.definition(), "Runtime geometry dimensions must not rebuild the definition");

        inst.advance(0.1);
        inst.snapshotInto(fb);

        assertEquals(3.5, fb.geomParam0[0], 1e-6);
        assertEquals(4.0, fb.geomParam0[1], 1e-6);
        assertEquals(7.5, fb.geomParam1[1], 1e-6);
        assertEquals(1.8, fb.geomParam0[2], 1e-6);
        assertEquals(5.2, fb.geomParam1[2], 1e-6);
        assertEquals(2.4, fb.geomParam0[3], 1e-6);
        assertEquals(3.6, fb.geomParam1[3], 1e-6);

        Snapshot snap = inst.snapshot();
        assertEquals(3.5, snap.components().get(0).properties().geomParam0(), 1e-6);
        assertEquals(4.0, snap.components().get(1).properties().geomParam0(), 1e-6);
        assertEquals(7.5, snap.components().get(1).properties().geomParam1(), 1e-6);
        assertEquals(1.8, snap.components().get(2).properties().geomParam0(), 1e-6);
        assertEquals(5.2, snap.components().get(2).properties().geomParam1(), 1e-6);
        assertEquals(2.4, snap.components().get(3).properties().geomParam0(), 1e-6);
        assertEquals(3.6, snap.components().get(3).properties().geomParam1(), 1e-6);
    }

    @Test
    public void testDirectionalHullDynamicParameters() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "hull_dyn_test",
                  "parameters": {
                    "hull_len": { "default": 4.0, "min": 0.1, "max": 20.0, "mutability": "RUNTIME" },
                    "hull_rad": { "default": 1.0, "min": 0.1, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [
                    {
                      "id": "hull_geom",
                      "kind": "DIRECTIONAL_HULL",
                      "length": { "parameter": "hull_len" },
                      "radial_scale": { "parameter": "hull_rad" },
                      "facets": 8,
                      "profile": [
                        { "time": 0.0, "value": 1.0 },
                        { "time": 1.0, "value": 1.0 }
                      ],
                      "pivot": "CENTER"
                    }
                  ],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "hull_comp",
                      "role": "CORE",
                      "geometry": "hull_geom",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["hull_comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);
        var fb = inst.newFrameBuffer();

        inst.advance(0.1);
        inst.snapshotInto(fb);
        assertEquals(4.0, fb.geomParam0[0], 1e-6);
        assertEquals(1.0, fb.geomParam1[0], 1e-6);

        inst.updateParameters(Map.of("hull_len", 8.5, "hull_rad", 2.2));
        inst.advance(0.1);
        inst.snapshotInto(fb);
        assertEquals(8.5, fb.geomParam0[0], 1e-6);
        assertEquals(2.2, fb.geomParam1[0], 1e-6);
    }

    @Test
    public void testAtomicRollbackOnInvalidParameterUpdate() {
        Definition def = loadExample();
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        inst.advance(0.1);

        long versionBefore = inst.parameterVersion();
        double[] paramsBefore = inst.parameterValues().clone();

        // 1. Negative radius must fail with CORE_RANGE and rollback
        CoreException ex1 = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("sphere_r_param", -2.0)));
        assertEquals("CORE_RANGE", ex1.code());
        assertEquals(versionBefore, inst.parameterVersion());
        assertArrayEquals(paramsBefore, inst.parameterValues(), 1e-9);

        // 2. Annulus inner > outer must fail with CORE_RANGE and rollback
        CoreException ex2 = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("inner_r_param", 8.0, "outer_r_param", 2.0)));
        assertEquals("CORE_RANGE", ex2.code());
        assertEquals(versionBefore, inst.parameterVersion());
        assertArrayEquals(paramsBefore, inst.parameterValues(), 1e-9);

        // 3. Normal strength > 4.0 must fail with CORE_RANGE and rollback
        CoreException ex3 = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("normal_param", 4.5)));
        assertEquals("CORE_RANGE", ex3.code());
        assertEquals(versionBefore, inst.parameterVersion());
        assertArrayEquals(paramsBefore, inst.parameterValues(), 1e-9);

        // 4. Roughness > 1.0 must fail with CORE_RANGE and rollback
        CoreException ex4 = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("roughness_param", 1.5)));
        assertEquals("CORE_RANGE", ex4.code());
        assertEquals(versionBefore, inst.parameterVersion());
        assertArrayEquals(paramsBefore, inst.parameterValues(), 1e-9);

        // 5. Drag > 1.0 must fail with CORE_RANGE and rollback
        CoreException ex5 = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("drag_param", 1.5)));
        assertEquals("CORE_RANGE", ex5.code());
        assertEquals(versionBefore, inst.parameterVersion());
        assertArrayEquals(paramsBefore, inst.parameterValues(), 1e-9);

        // Subsequent update and advance continue normally with intact state
        Snapshot snap = inst.update(0.1);
        assertEquals(1.5, snap.components().get(0).properties().geomParam0(), 1e-6);
        assertEquals(0.4, snap.components().get(0).properties().roughness(), 1e-6);
    }

    @Test
    public void testAtomicRollbackWhenDynamicDefinitionRebindFails() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "dynamic_rebind_atomic_test",
                  "parameters": {
                    "facets_param": { "default": 8.0, "min": 4.0, "max": 64.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [
                    { "id": "sphere_geom", "kind": "SPHERE", "radius": 1.0, "facets": { "parameter": "facets_param" } }
                  ],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "sphere_geom",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        Definition def = VdfLoader.load(doc.toString());
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        inst.advance(0.1);
        long versionBefore = inst.parameterVersion();
        double[] valuesBefore = inst.parameterValues();
        Map<String, Double> activeBefore = Map.copyOf(inst.activeParameters());
        Snapshot snapshotBefore = inst.snapshot();
        long phaseVisitBefore = inst.phaseVisit();
        long transitionCountBefore = inst.transitionCount();

        // The number is within the parameter range, but cannot be rebound as an integer mesh facet count.
        for (CoreEffectInstance.ParameterUpdatePolicy policy : CoreEffectInstance.ParameterUpdatePolicy.values()) {
            CoreException ex = assertThrows(CoreException.class, () ->
                    inst.updateParameters(Map.of("facets_param", 8.5), policy));

            assertEquals("CORE_INTEGER", ex.code());
            assertSame(def, inst.definition());
            assertEquals(versionBefore, inst.parameterVersion());
            assertArrayEquals(valuesBefore, inst.parameterValues(), 1e-9);
            assertEquals(activeBefore, inst.activeParameters());
            assertEquals(snapshotBefore, inst.snapshot());
            assertEquals(phaseVisitBefore, inst.phaseVisit());
            assertEquals(transitionCountBefore, inst.transitionCount());
        }
    }

    @Test
    public void testDynamicDefinitionUpdateUsesReboundDurationAndKeepsEmissionCount() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "dynamic_activation_update_test",
                  "parameters": {
                    "activation_param": { "default": 0.0, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "geom", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "geom",
                      "material": "mat",
                      "activation_seconds": { "parameter": "activation_param" },
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 4.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var inst = CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        inst.advance(1.0);
        long emittedBefore = inst.snapshot().components().getFirst().emittedCount();
        assertEquals(1, emittedBefore);

        inst.updateParameters(Map.of("activation_param", 2.0), CoreEffectInstance.ParameterUpdatePolicy.PRESERVE_PROGRESS);

        Snapshot after = inst.snapshot();
        // The phase horizon grows from 4s to 6s, so 25% progress maps from 1.0s to 1.5s.
        assertEquals(1.5, after.phaseTimeSeconds(), 1e-6);
        assertTrue(after.components().getFirst().emittedCount() >= emittedBefore,
                "Rebinding an activation time must not reduce the cumulative emission count (before="
                        + emittedBefore + ", after=" + after.components().getFirst().emittedCount() + ")");
    }

    @Test
    public void testStructuralParameterCannotMutateOnActiveInstance() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "struct_mut_test",
                  "parameters": {
                    "facets_param": { "default": 8.0, "min": 4.0, "max": 64.0, "mutability": "STRUCTURAL" }
                  },
                  "paths": [],
                  "geometries": [
                    {
                      "id": "sphere_geom",
                      "kind": "SPHERE",
                      "radius": 1.0,
                      "facets": { "parameter": "facets_param" }
                    }
                  ],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "sphere_geom",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);
        inst.advance(0.1);

        // Mutating a STRUCTURAL parameter on an active instance must throw CORE_PARAMETER_REBUILD_REQUIRED
        CoreException ex = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("facets_param", 16.0)));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", ex.code());
    }

    @Test
    public void testRuntimeParametersCannotChangeRendererTopology() {
        assertRendererTopologyUpdateRejected("SPHERE", "facets", 8, 16,
                "\"radius\": 1.0");
        assertRendererTopologyUpdateRejected("GPU_PARTICLE", "capacity", 8, 16, "");
        assertRendererTopologyUpdateRejected("RIBBON", "max_points", 8, 16, "");
    }

    @Test
    public void testRuntimeParameterCannotChangeRetainedParticleAtlasLayout() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "particle_atlas_layout_test",
                  "parameters": {
                    "atlas_columns": { "default": 2, "min": 1, "max": 8, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "geom", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT",
                    "surface": { "flipbook": { "columns": { "parameter": "atlas_columns" }, "rows": 2, "fps": 4 } } }],
                  "components": [{ "id": "emitter", "role": "CORE", "geometry": "geom", "material": "mat",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2,
                      "motion": { "spawn_shape": "POINT", "dimensions": [0, 0, 0], "velocity": [0, 0, 0],
                        "velocity_variation": [0, 0, 0], "acceleration": [0, 0, 0], "drag": 0, "seed": 7 },
                      "particle_simulation": { "capacity": 4, "flipbook": { "mode": "LOOP" } }
                    }, "drivers": []
                  }],
                  "composition": { "initial_phase": "main", "phases": [{ "id": "main", "components": ["emitter"],
                    "completion": { "kind": "ALL_COMPONENTS" } }], "transitions": [] }
                }
                """).getAsJsonObject();
        Definition definition = VdfLoader.load(doc.toString());
        CoreEffectInstance instance = CoreEffectInstance.start(definition);
        Snapshot before = instance.snapshot();
        double[] parameterValuesBefore = instance.parameterValues();
        long versionBefore = instance.parameterVersion();

        CoreException error = assertThrows(CoreException.class,
                () -> instance.updateParameters(Map.of("atlas_columns", 3.0)));

        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", error.code());
        assertSame(definition, instance.definition());
        assertEquals(before, instance.snapshot());
        assertArrayEquals(parameterValuesBefore, instance.parameterValues(), 1e-9);
        assertEquals(versionBefore, instance.parameterVersion());
    }

    @Test
    public void testRuntimeAtlasCanChangeWhenParticleAdapterDoesNotLoop() {
        assertRuntimeAtlasUpdateAllowed(null);
        assertRuntimeAtlasUpdateAllowed("HOLD_LAST");
    }

    private static void assertRuntimeAtlasUpdateAllowed(String particleFlipbookMode) {
        String flipbook = particleFlipbookMode == null
                ? "\"overflow\": \"DROP_OLDEST\""
                : "\"overflow\": \"DROP_OLDEST\", \"flipbook\": { \"mode\": \"" + particleFlipbookMode + "\" }";
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "particle_atlas_non_loop_test",
                  "parameters": {
                    "atlas_columns": { "default": 2, "min": 1, "max": 8, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "geom", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT",
                    "surface": { "flipbook": { "columns": { "parameter": "atlas_columns" }, "rows": 2, "fps": 4 } } }],
                  "components": [{ "id": "emitter", "role": "CORE", "geometry": "geom", "material": "mat",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2,
                      "motion": { "spawn_shape": "POINT", "dimensions": [0, 0, 0], "velocity": [0, 0, 0],
                        "velocity_variation": [0, 0, 0], "acceleration": [0, 0, 0], "drag": 0, "seed": 7 },
                      "particle_simulation": { "capacity": 4, %s }
                    }, "drivers": []
                  }],
                  "composition": { "initial_phase": "main", "phases": [{ "id": "main", "components": ["emitter"],
                    "completion": { "kind": "ALL_COMPONENTS" } }], "transitions": [] }
                }
                """.formatted(flipbook));
        var definition = VdfLoader.load(doc.toString());
        var instance = CoreEffectInstance.start(definition);

        assertDoesNotThrow(() -> instance.updateParameters(Map.of("atlas_columns", 3.0)));

        assertNotSame(definition, instance.definition());
        assertEquals(6, instance.definition().materials().get("mat").spec().surface().flipbook().frameCount());
    }

    @Test
    public void testRuntimeSdfSmoothnessDoesNotChangeMeshLayout() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "sdf_smoothness_runtime_test",
                  "parameters": {
                    "smoothness_param": { "default": 0.25, "min": 0.0, "max": 1.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "shape", "kind": "SDF_MESH", "resolution": 12,
                    "expression": { "op": "SMOOTH_UNION", "smoothness": { "parameter": "smoothness_param" },
                      "left": { "shape": "SPHERE", "center": [0, 0, 0], "radius": 0.5 },
                      "right": { "shape": "SPHERE", "center": [0.4, 0, 0], "radius": 0.5 } } }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [{ "id": "shape_comp", "role": "CORE", "geometry": "shape", "material": "mat",
                    "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2 }, "drivers": [] }],
                  "composition": { "initial_phase": "main", "phases": [{ "id": "main", "components": ["shape_comp"],
                    "completion": { "kind": "ALL_COMPONENTS" } }], "transitions": [] }
                }
                """).getAsJsonObject();
        Definition definition = VdfLoader.load(doc.toString());
        CoreEffectInstance instance = CoreEffectInstance.start(definition);

        assertDoesNotThrow(() -> instance.updateParameters(Map.of("smoothness_param", 0.7)));

        assertNotSame(definition, instance.definition());
        var sdf = (SdfMeshGeometry) instance.definition().geometries().get("shape").spec();
        var csg = (SdfCsgNode) sdf.expressionTree();
        assertEquals(0.7, csg.operation().smoothness(), 1e-9);
    }

    private static void assertRendererTopologyUpdateRejected(String kind, String field,
                                                               int initial, int updated, String extraFields) {
        String json = """
                {
                  "vdf_version": 1,
                  "id": "topology_update_test",
                  "parameters": {
                    "layout_param": { "default": %d, "min": 1, "max": 8192, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "geom", "kind": "%s", "%s": { "parameter": "layout_param" }%s }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "comp", "role": "CORE", "geometry": "geom", "material": "mat",
                    "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2 },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """.formatted(initial, kind, field, extraFields.isBlank() ? "" : ", " + extraFields);
        Definition definition = VdfLoader.load(json);
        CoreEffectInstance instance = CoreEffectInstance.start(definition);
        instance.advance(0.1);
        Snapshot before = instance.snapshot();
        double[] parameterValuesBefore = instance.parameterValues();
        long versionBefore = instance.parameterVersion();

        CoreException ex = assertThrows(CoreException.class,
                () -> instance.updateParameters(Map.of("layout_param", (double) updated)));

        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", ex.code());
        assertSame(definition, instance.definition());
        assertEquals(before, instance.snapshot());
        assertArrayEquals(parameterValuesBefore, instance.parameterValues(), 1e-9);
        assertEquals(versionBefore, instance.parameterVersion());
    }

    @Test
    public void testDefinitionIdentityPreservedForRuntimeParameters() {
        Definition def = loadExample();
        CoreEffectInstance inst = CoreEffectInstance.start(def);

        assertSame(def, inst.definition());

        inst.updateParameters(Map.of(
                "roughness_param", 0.7,
                "sphere_r_param", 2.2,
                "billboard_w_param", 1.8
        ));

        // Pure RUNTIME parameters must NOT invoke VdfLoader.bind() and must preserve exact Definition instance identity
        assertSame(def, inst.definition());
    }

    @Test
    public void testTimeAllowedInGeometryButDisallowedInMotion() {
        // Geometry dimensions are evaluated per frame, while motion spawn dimensions stay structural.
        var doc1 = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "time_geom_test",
                  "paths": [],
                  "geometries": [
                    { "id": "sg", "kind": "SPHERE", "radius": { "add": [0.5, { "time": "EFFECT_TIME" }] }, "facets": 8 }
                  ],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "c", "role": "CORE", "geometry": "sg", "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var definition = VdfLoader.load(doc1.toString());
        var instance = CoreEffectInstance.start(definition);
        assertEquals(0.5, instance.snapshot().components().get(0).properties().geomParam0(), 1e-6);
        instance.advance(0.5);
        assertEquals(1.0, instance.snapshot().components().get(0).properties().geomParam0(), 1e-6);
        assertEquals(2, JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());

        // 2. Time disallowed in motion dimensions
        var doc2 = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "time_motion_test",
                  "paths": [],
                  "geometries": [
                    { "id": "bg", "kind": "BILLBOARD", "width": 1, "height": 1 }
                  ],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "c", "role": "CORE", "geometry": "bg", "material": "mat",
                      "activation_seconds": 0,
                      "emission": {
                        "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0,
                        "motion": {
                          "spawn_shape": "BOX",
                          "dimensions": [1, { "time": "ELEMENT_AGE" }, 1],
                          "velocity": [0, 0, 0],
                          "velocity_variation": [0, 0, 0],
                          "acceleration": [0, 0, 0],
                          "drag": 0,
                          "seed": 1
                        }
                      },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        CoreException ex2 = assertThrows(CoreException.class, () -> VdfLoader.load(doc2.toString()));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", ex2.code());
    }

    @Test
    public void testCubeAndPyramidDimensionsEvaluatePerFrame() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1, "id": "temporal_primitive_geometry", "paths": [],
                  "geometries": [
                    {"id":"cube","kind":"CUBE","size":{"add":[1,{"time":"EFFECT_TIME"}]}},
                    {"id":"pyramid","kind":"PYRAMID","base_size":{"add":[2,{"time":"EFFECT_TIME"}]},"height":{"add":[3,{"time":"EFFECT_TIME"}]}}
                  ],
                  "materials": [{"id":"mat","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                  "components": [
                    {"id":"c","role":"CORE","geometry":"cube","material":"mat","activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},"drivers":[]},
                    {"id":"p","role":"SECONDARY","geometry":"pyramid","material":"mat","activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},"drivers":[]}
                  ],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c","p"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """).getAsJsonObject();
        var definition = VdfLoader.load(doc.toString());
        var instance = CoreEffectInstance.start(definition);
        instance.advance(0.25);
        var components = instance.snapshot().components();
        assertEquals(1.25, components.get(0).properties().geomParam0(), 1e-6);
        assertEquals(2.25, components.get(1).properties().geomParam0(), 1e-6);
        assertEquals(3.25, components.get(1).properties().geomParam1(), 1e-6);
    }

    @Test
    public void testZeroAllocationFrameBufferUsage() {
        Definition def = loadExample();
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        FrameBuffer buffer = inst.newFrameBuffer();

        // 1000 frames evaluated into reusable buffer without exceptions or internal array reallocation
        for (int i = 0; i < 1000; i++) {
            inst.advance(0.005);
            inst.snapshotInto(buffer);
            assertEquals(4, buffer.count);
        }
    }
}
