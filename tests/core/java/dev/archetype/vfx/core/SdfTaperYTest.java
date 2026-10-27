package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SdfTaperYTest {
    private static String vdf(String strength) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:tapered_sdf",
                  "paths": [],
                  "geometries": [{
                    "id": "tapered",
                    "kind": "SDF_MESH",
                    "resolution": 16,
                    "expression": {
                      "op": "TAPER_Y",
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
                    "geometry": "tapered",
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

    @Test void parsesStaticTaperAndAnimatedStrengthCurve() {
        var staticDefinition = VdfLoader.load(vdf("0.4"));
        var staticGeometry = (Model.SdfMeshGeometry) staticDefinition.geometries().get("tapered").spec();
        var staticTaper = (Model.SdfTaperYNode) staticGeometry.expressionTree();
        assertEquals(0.4, staticTaper.strengthAt(0.5), 1e-12);
        assertFalse(staticGeometry.hasAnimatedDeformation());

        var animatedDefinition = VdfLoader.load(vdf("""
                {"interpolation":"SMOOTH_STEP","keys":[
                  {"time":0,"value":-0.2},
                  {"time":0.5,"value":0.8},
                  {"time":1,"value":0}
                ]}
                """));
        var animatedGeometry = (Model.SdfMeshGeometry) animatedDefinition.geometries().get("tapered").spec();
        var animatedTaper = (Model.SdfTaperYNode) animatedGeometry.expressionTree();

        assertTrue(animatedGeometry.hasAnimatedDeformation());
        assertEquals(-0.2, animatedTaper.strengthAt(0), 1e-6);
        assertEquals(0.3, animatedTaper.strengthAt(0.25), 1e-5);
        assertEquals(0.8, animatedTaper.strengthAt(0.5), 1e-6);
        assertTrue(CoreCompiler.toIrJson(animatedDefinition).contains("\"op\": \"TAPER_Y\""));
    }

    @Test void rejectsTaperStrengthOutsideItsSafeRange() {
        var exception = assertThrows(CoreException.class, () -> VdfLoader.load(vdf("2.01")));

        assertEquals("CORE_RANGE", exception.code());
        assertEquals("strength", exception.path());
    }
}
