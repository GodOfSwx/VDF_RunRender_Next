package dev.archetype.vfx.core;

import dev.archetype.vfx.core.definition.ParticleGeometryParser;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParticleGeometryParserTest {

    @Test
    void parsesForceFieldsCorrectly() {
        String json = """
        {
            "id": "gpu_forces",
            "kind": "GPU_PARTICLE",
            "capacity": 128,
            "force_fields": [
                {
                    "type": "ATTRACT",
                    "position": [1.0, 2.0, 3.0],
                    "radius": 5.0,
                    "strength": 10.0
                },
                {
                    "type": "REPEL",
                    "position": [-1.0, 0.0, 1.0],
                    "radius": 4.0,
                    "strength": 8.0
                },
                {
                    "type": "VORTEX",
                    "axis": [0.0, 1.0, 0.0],
                    "radius": 6.0,
                    "strength": 12.0
                },
                {
                    "type": "WIND",
                    "axis": [1.0, 0.0, 0.0],
                    "strength": 15.0
                },
                {
                    "type": "TURBULENCE",
                    "frequency": 1.5,
                    "temporal_speed": 2.0,
                    "seed": 42
                },
                {
                    "type": "RIFT_SUCTION",
                    "radius": 8.0,
                    "strength": 25.0
                },
                {
                    "type": "SUPERSONIC_WAKE",
                    "radius": 3.0,
                    "strength": 50.0
                }
            ]
        }
        """;
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        Model.GpuParticleGeometry geom = ParticleGeometryParser.gpu(obj);

        assertEquals(128, geom.capacity());
        assertEquals(7, geom.forceFields().size());

        Model.ParticleForceField f0 = geom.forceFields().get(0);
        assertEquals(Model.ParticleForceFieldType.ATTRACT, f0.type());
        assertEquals(1.0, f0.position().x());
        assertEquals(5.0, f0.radius());
        assertEquals(10.0, f0.strength());

        Model.ParticleForceField f4 = geom.forceFields().get(4);
        assertEquals(Model.ParticleForceFieldType.TURBULENCE, f4.type());
        assertEquals(1.5, f4.frequency());
        assertEquals(2.0, f4.temporalSpeed());
        assertEquals(42, f4.seed());
    }

    @Test
    void rejectsMoreThan32ForceFields() {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", "overflow");
        obj.addProperty("kind", "GPU_PARTICLE");
        obj.addProperty("capacity", 64);

        JsonArray arr = new JsonArray();
        for (int i = 0; i < 33; i++) {
            JsonObject f = new JsonObject();
            f.addProperty("type", "ATTRACT");
            arr.add(f);
        }
        obj.add("force_fields", arr);

        assertThrows(CoreException.class, () -> ParticleGeometryParser.gpu(obj));
    }

    @Test
    void parsesRodAndClothAndRibbonGeometries() {
        String rodJson = """
        {
            "id": "rod_geom",
            "kind": "rod",
            "rod": {
                "v2": true,
                "nodes": 16,
                "length": 2.0,
                "radius": 0.05
            }
        }
        """;
        JsonObject rodObj = JsonParser.parseString(rodJson).getAsJsonObject();
        Model.RodGeometry rodGeom = ParticleGeometryParser.rod(rodObj);
        assertNotNull(rodGeom.rod());
        assertEquals(16, rodGeom.rod().nodes());

        String ribbonJson = """
        {
            "id": "ribbon_rod",
            "kind": "ribbon",
            "max_points": 32,
            "rod": {
                "v2": true,
                "nodes": 16,
                "length": 2.0,
                "radius": 0.05
            }
        }
        """;
        JsonObject ribbonObj = JsonParser.parseString(ribbonJson).getAsJsonObject();
        Model.RibbonGeometry ribbonGeom = ParticleGeometryParser.ribbon(ribbonObj);
        assertNotNull(ribbonGeom.rod());
        assertEquals(Model.RibbonFacing.SURFACE_NORMAL, ribbonGeom.facing());
    }
}
