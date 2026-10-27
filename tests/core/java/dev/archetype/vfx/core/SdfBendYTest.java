package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SdfBendYTest {
    private static String vdf(String strength) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:bent_sdf",
                  "paths": [],
                  "geometries": [{
                    "id": "bent",
                    "kind": "SDF_MESH",
                    "resolution": 16,
                    "expression": {
                      "op": "BEND_Y",
                      "strength": %s,
                      "child": {
                        "shape": "CAPSULE",
                        "center": [0.7, 0, 0],
                        "radius": 0.2,
                        "half_height": 1.0
                      }
                    }
                  }],
                  "materials": [{"id": "m", "color": [0.2, 0.8, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT"}],
                  "components": [{
                    "id": "c",
                    "role": "CORE",
                    "geometry": "bent",
                    "material": "m",
                    "activation_seconds": 0,
                    "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1},
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{"id": "main", "components": ["c"], "completion": {"kind": "ALL_COMPONENTS"}}],
                    "transitions": []
                  }
                }
                """.formatted(strength);
    }

    @Test void parsesAnimatedBendAndSamplesItsCurve() {
        var definition = VdfLoader.load(vdf("""
                {"interpolation":"SMOOTH_STEP","keys":[
                  {"time":0,"value":0},
                  {"time":0.5,"value":0.8},
                  {"time":1,"value":-0.2}
                ]}
                """));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("bent").spec();
        var bend = (Model.SdfBendYNode) geometry.expressionTree();

        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(0.0, bend.strengthAt(0), 1e-6);
        assertEquals(0.4, bend.strengthAt(0.25), 1e-5);
        assertEquals(0.8, bend.strengthAt(0.5), 1e-6);
        assertTrue(CoreCompiler.toIrJson(definition).contains("\"op\": \"BEND_Y\""));
    }

    @Test void rejectsBendStrengthOutsideItsBoundedRange() {
        var exception = assertThrows(CoreException.class, () -> VdfLoader.load(vdf("-1.01")));

        assertEquals("CORE_RANGE", exception.code());
        assertEquals("strength", exception.path());
    }
}
