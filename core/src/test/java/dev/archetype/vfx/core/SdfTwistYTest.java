package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SdfTwistYTest {
    private static String vdf(double strength) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:twisted_sdf",
                  "paths": [],
                  "geometries": [{
                    "id": "twisted",
                    "kind": "SDF_MESH",
                    "resolution": 20,
                    "expression": {
                      "op": "TWIST_Y",
                      "strength": %s,
                      "child": {
                        "shape": "ROUNDED_BOX",
                        "center": [0, 0, 0],
                        "half_extents": [0.25, 1, 0.25],
                        "corner_radius": 0.1
                      }
                    }
                  }],
                  "materials": [{"id": "m", "color": [0.2, 0.8, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT"}],
                  "components": [{
                    "id": "c",
                    "role": "CORE",
                    "geometry": "twisted",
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

    @Test void parsesTwistedSdfBranchesAndCompilesThemToCoreIr() {
        var definition = VdfLoader.load(vdf(5.2));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("twisted").spec();

        assertInstanceOf(Model.SdfTwistYNode.class, geometry.expressionTree());
        assertEquals(5.2, ((Model.SdfTwistYNode) geometry.expressionTree()).strength(), 1e-12);
        assertTrue(CoreCompiler.toIrJson(definition).contains("\"strength\": 5.2"));
    }

    @Test void rejectsTwistStrengthOutsideTheBoundedAuthoringRange() {
        var exception = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(24.01)));

        assertEquals("CORE_RANGE", exception.code());
        assertEquals("strength", exception.path());
    }

    @Test void samplesAnimatedTwistStrengthAcrossNormalizedComponentProgress() {
        String animated = vdf(5.2).replace("\"strength\": 5.2", "\"strength\": {\n"
                + "                        \"interpolation\": \"SMOOTH_STEP\",\n"
                + "                        \"keys\": [\n"
                + "                          {\"time\": 0.0, \"value\": 0.0},\n"
                + "                          {\"time\": 0.5, \"value\": 8.0},\n"
                + "                          {\"time\": 1.0, \"value\": 0.0}\n"
                + "                        ]\n"
                + "                      }");
        var definition = VdfLoader.load(animated);
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("twisted").spec();
        var twist = (Model.SdfTwistYNode) geometry.expressionTree();

        assertTrue(geometry.hasAnimatedTwist());
        assertEquals(0.0, twist.strengthAt(0.0), 1e-6);
        assertEquals(4.0, twist.strengthAt(0.25), 1e-5);
        assertEquals(8.0, twist.strengthAt(0.5), 1e-6);
        assertEquals(0.0, twist.strengthAt(1.0), 1e-6);
        String ir = CoreCompiler.toIrJson(definition);
        assertTrue(ir.contains("\"strength\": {"));
        assertTrue(ir.contains("\"interpolation\": \"SMOOTH_STEP\""));
    }

    @Test void rejectsAnimatedTwistCurvesThatDoNotSpanTheComponentLifetime() {
        String animated = vdf(5.2).replace("\"strength\": 5.2", "\"strength\": {\"keys\": ["
                + "{\"time\": 0.1, \"value\": 0.0}, {\"time\": 1.0, \"value\": 4.0}]} ");

        assertThrows(CoreException.class, () -> VdfLoader.load(animated));
    }

    @Test void rejectsAnimatedTwistCurvesWithoutValidKeyObjects() {
        String animated = vdf(5.2).replace("\"strength\": 5.2", "\"strength\": {\"keys\": [0, 1]}");

        assertThrows(CoreException.class, () -> VdfLoader.load(animated));
    }
}
