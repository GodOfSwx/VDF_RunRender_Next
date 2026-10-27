package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SdfNoiseDisplaceTest {
    private static String vdf(String amplitude, double frequency, int seed) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:noisy_sdf",
                  "paths": [],
                  "geometries": [{
                    "id": "noisy",
                    "kind": "SDF_MESH",
                    "resolution": 16,
                    "expression": {
                      "op": "NOISE_DISPLACE",
                      "amplitude": %s,
                      "frequency": %s,
                      "seed": %d,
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
                    "geometry": "noisy",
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
                """.formatted(amplitude, frequency, seed);
    }

    @Test void parsesSeededNoiseAndAnimatedAmplitude() {
        var staticDefinition = VdfLoader.load(vdf("0.12", 3.6, 4081));
        var staticGeometry = (Model.SdfMeshGeometry) staticDefinition.geometries().get("noisy").spec();
        var staticNoise = (Model.SdfNoiseDisplaceNode) staticGeometry.expressionTree();
        assertEquals(0.12, staticNoise.amplitudeAt(0.5), 1e-12);
        assertEquals(3.6, staticNoise.frequency(), 1e-12);
        assertEquals(4081, staticNoise.seed());
        assertFalse(staticGeometry.hasAnimatedDeformation());

        var animatedDefinition = VdfLoader.load(vdf("""
                {"interpolation":"SMOOTH_STEP","keys":[
                  {"time":0,"value":0},
                  {"time":0.5,"value":0.2},
                  {"time":1,"value":0}
                ]}
                """, 3.6, 4081));
        var animatedGeometry = (Model.SdfMeshGeometry) animatedDefinition.geometries().get("noisy").spec();
        var animatedNoise = (Model.SdfNoiseDisplaceNode) animatedGeometry.expressionTree();

        assertTrue(animatedGeometry.hasAnimatedDeformation());
        assertEquals(0.1, animatedNoise.amplitudeAt(0.25), 1e-5);
        assertEquals(0.2, animatedNoise.amplitudeAt(0.5), 1e-6);
        assertTrue(CoreCompiler.toIrJson(animatedDefinition).contains("\"op\": \"NOISE_DISPLACE\""));
    }

    @Test void rejectsNoiseSettingsOutsideTheirSafeRanges() {
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("0.51", 3.6, 4081)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("0.12", 8.01, 4081)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("0.12", 3.6, 65_536)));
    }
}
