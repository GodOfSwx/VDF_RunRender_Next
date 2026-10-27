package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class GpuParticleContractTest {

    @Test
    void testScalarCurveLutCompilation() {
        var keys = List.of(
                new Model.ScalarKey(0.0, 0.2),
                new Model.ScalarKey(0.5, 1.0),
                new Model.ScalarKey(1.0, 0.0)
        );
        var curve = new Model.ScalarCurve(keys, null);
        assertNotNull(curve.lut());
        assertEquals(Model.ScalarCurve.LUT_SIZE, curve.lut().length);

        // At t=0, value ~ 0.2
        assertEquals(0.2f, curve.sample(0.0f), 0.01f);
        // At t=0.5, value ~ 1.0
        assertEquals(1.0f, curve.sample(0.5f), 0.02f);
        // At t=1.0, value ~ 0.0
        assertEquals(0.0f, curve.sample(1.0f), 0.01f);
        // Clamp out-of-bounds
        assertEquals(0.2f, curve.sample(-0.5f), 0.01f);
        assertEquals(0.0f, curve.sample(1.5f), 0.01f);
    }

    @Test
    void testColorGradientLutCompilation() {
        var keys = List.of(
                new Model.GradientKey(0.0, 1.0, 0.0, 0.0, 1.0),
                new Model.GradientKey(1.0, 0.0, 0.0, 1.0, 0.5)
        );
        var gradient = new Model.ColorGradient(keys, null);
        assertNotNull(gradient.lut());
        assertEquals(Model.ColorGradient.LUT_SIZE * 4, gradient.lut().length);

        float[] sample0 = new float[4];
        gradient.sample(0.0f, sample0, 0);
        assertEquals(1.0f, sample0[0], 0.01f);
        assertEquals(0.0f, sample0[1], 0.01f);
        assertEquals(0.0f, sample0[2], 0.01f);
        assertEquals(1.0f, sample0[3], 0.01f);

        float[] sample1 = new float[4];
        gradient.sample(1.0f, sample1, 0);
        assertEquals(0.0f, sample1[0], 0.01f);
        assertEquals(0.0f, sample1[1], 0.01f);
        assertEquals(1.0f, sample1[2], 0.01f);
        assertEquals(0.5f, sample1[3], 0.01f);
    }

    @Test
    void testGpuParticleJsonParsing() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:gpu_particle_effect",
          "paths": [
            { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
          ],
          "geometries": [
            {
              "id": "gpu_particles",
              "kind": "GPU_PARTICLE",
              "capacity": 2048,
              "spawn_shape": "SPHERE",
              "facing": "VELOCITY",
              "lifetime_min": 0.5,
              "lifetime_max": 1.5,
              "initial_velocity": [0, 2.0, 0],
              "velocity_variance": [0.5, 0.2, 0.5],
              "acceleration": [0, -9.8, 0],
              "drag": 0.35,
              "curl_scale": 1.5,
              "curl_strength": 0.4,
              "curl_speed": 2.0,
              "size_over_life": [
                { "time": 0.0, "value": 0.1 },
                { "time": 0.5, "value": 0.4 },
                { "time": 1.0, "value": 0.0 }
              ],
              "opacity_over_life": [
                [0.0, 0.0],
                [0.2, 1.0],
                [1.0, 0.0]
              ],
              "color_over_life": [
                { "time": 0.0, "color": [1.0, 0.8, 0.2, 1.0] },
                { "time": 1.0, "color": [0.8, 0.1, 0.0, 0.0] }
              ],
              "seed": 42
            }
          ],
          "materials": [
            { "id": "mat", "color": [1,1,1,1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "c0", "role": "CORE", "geometry": "gpu_particles", "material": "mat", "path": "p0",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2 }
            }
          ],
          "composition": {
            "initial_phase": "active",
            "phases": [{ "id": "active", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

        Model.Definition def = VdfLoader.load(json);
        assertNotNull(def);
        Model.Geometry geom = def.geometries().get("gpu_particles");
        assertNotNull(geom);
        assertTrue(geom.spec() instanceof Model.GpuParticleGeometry);

        Model.GpuParticleGeometry pSpec = (Model.GpuParticleGeometry) geom.spec();
        assertEquals(2048, pSpec.capacity());
        assertEquals(Model.ParticleSpawnShape.SPHERE, pSpec.spawnShape());
        assertEquals(Model.ParticleFacing.VELOCITY, pSpec.facing());
        assertEquals(0.5, pSpec.lifetimeMin(), 1e-5);
        assertEquals(1.5, pSpec.lifetimeMax(), 1e-5);
        assertEquals(2.0, pSpec.initialVelocity().y(), 1e-5);
        assertEquals(0.35, pSpec.drag(), 1e-5);
        assertEquals(1.5, pSpec.curlScale(), 1e-5);
        assertEquals(0.4, pSpec.curlStrength(), 1e-5);
        assertEquals(42L, pSpec.seed());

        assertNotNull(pSpec.sizeOverLife().lut());
        assertEquals(Model.ScalarCurve.LUT_SIZE, pSpec.sizeOverLife().lut().length);
        assertNotNull(pSpec.opacityOverLife().lut());
        assertNotNull(pSpec.colorOverLife().lut());

        var authored=com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        var authoredGeometry=authored.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var easedSize=new com.google.gson.JsonObject();
        easedSize.addProperty("interpolation","EASE_IN");
        easedSize.add("keys",authoredGeometry.get("size_over_life").deepCopy());
        authoredGeometry.add("size_over_life",easedSize);
        var interpolated=VdfLoader.load(authored.toString());
        assertEquals(Model.Interpolation.EASE_IN,((Model.GpuParticleGeometry)interpolated.geometries().get("gpu_particles").spec())
                .sizeOverLife().interpolation());
        assertEquals(9,com.google.gson.JsonParser.parseString(CoreCompiler.toIrJson(interpolated)).getAsJsonObject()
                .get("irVersion").getAsInt());
    }

    @Test
    void testRibbonJsonParsing() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:ribbon_effect",
          "paths": [
            { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
          ],
          "geometries": [
            {
              "id": "ribbon_geom",
              "kind": "RIBBON",
              "max_points": 128,
              "point_spacing": 0.05,
              "lifetime": 0.8,
              "facing": "SURFACE_NORMAL",
              "width_over_life": [
                { "time": 0.0, "value": 0.5 },
                { "time": 1.0, "value": 0.0 }
              ],
              "color_over_life": [1.0, 0.5, 0.2, 0.8],
              "smooth": true
            }
          ],
          "materials": [
            { "id": "mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "c0", "role": "CORE", "geometry": "ribbon_geom", "material": "mat", "path": "p0",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2 }
            }
          ],
          "composition": {
            "initial_phase": "active",
            "phases": [{ "id": "active", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

        Model.Definition def = VdfLoader.load(json);
        assertNotNull(def);
        Model.Geometry geom = def.geometries().get("ribbon_geom");
        assertNotNull(geom);
        assertTrue(geom.spec() instanceof Model.RibbonGeometry);

        Model.RibbonGeometry rSpec = (Model.RibbonGeometry) geom.spec();
        assertEquals(128, rSpec.maxPoints());
        assertEquals(0.05, rSpec.pointSpacing(), 1e-5);
        assertEquals(0.8, rSpec.lifetime(), 1e-5);
        assertEquals(Model.RibbonFacing.SURFACE_NORMAL, rSpec.facing());
        assertTrue(rSpec.smooth());
        assertNotNull(rSpec.widthOverLife().lut());
        assertNotNull(rSpec.colorOverLife().lut());

        var authored=com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        var authoredGeometry=authored.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var easedWidth=new com.google.gson.JsonObject();
        easedWidth.addProperty("interpolation","EASE_OUT");
        easedWidth.add("keys",authoredGeometry.get("width_over_life").deepCopy());
        authoredGeometry.add("width_over_life",easedWidth);
        var interpolated=VdfLoader.load(authored.toString());
        assertEquals(Model.Interpolation.EASE_OUT,((Model.RibbonGeometry)interpolated.geometries().get("ribbon_geom").spec())
                .widthOverLife().interpolation());
        assertEquals(9,com.google.gson.JsonParser.parseString(CoreCompiler.toIrJson(interpolated)).getAsJsonObject()
                .get("irVersion").getAsInt());
    }

    @Test
    void testCoreCompilerCapabilitiesAnalysis() throws Exception {
        String capsJson = Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        CoreCompiler.Capabilities caps = CoreCompiler.loadCapabilities(capsJson);

        assertTrue(caps.geometryKinds().contains("GPU_PARTICLE"), "Target must support GPU_PARTICLE");
        assertTrue(caps.geometryKinds().contains("RIBBON"), "Target must support RIBBON");

        String json = """
        {
          "vdf_version": 1,
          "id": "test:supported_m11",
          "paths": [{ "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }],
          "geometries": [
            { "id": "gp", "kind": "GPU_PARTICLE", "capacity": 100 },
            { "id": "rb", "kind": "RIBBON", "max_points": 32 }
          ],
          "materials": [{ "id": "mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
          "components": [
            { "id": "c_gp", "role": "CORE", "geometry": "gp", "material": "mat", "path": "p0", "drivers": [], "emission": { "burst_count": 1 } },
            { "id": "c_rb", "role": "CORE", "geometry": "rb", "material": "mat", "path": "p0", "drivers": [], "emission": { "burst_count": 1 } }
          ],
          "composition": {
            "initial_phase": "active",
            "phases": [{ "id": "active", "components": ["c_gp", "c_rb"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

        Model.Definition def = VdfLoader.load(json);
        var report = CoreCompiler.analyze(def, caps);
        var unsupported = report.stream().filter(e -> !"SUPPORTED".equals(e.status())).toList();
        assertTrue(unsupported.isEmpty(), "M11 components must be fully supported without errors: " + unsupported);
    }
}
