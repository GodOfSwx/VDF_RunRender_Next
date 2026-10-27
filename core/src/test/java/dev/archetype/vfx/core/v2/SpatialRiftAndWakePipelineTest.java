package dev.archetype.vfx.core.v2;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.DistortionSolverSpec;
import dev.archetype.vfx.core.ForceFieldSampler;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpatialRiftAndWakePipelineTest {
    private static Model.Definition loadFixture(String name) throws IOException {
        String resource="/fixtures/vdf/"+name+".vdf.json";
        try(var input=SpatialRiftAndWakePipelineTest.class.getResourceAsStream(resource)) {
            assertNotNull(input,"Missing Core test fixture: "+resource);
            return VdfLoader.load(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
    }

    @Test
    void spatialRiftInstanceUpdatesDirectMeshBuffers() {
        var rift = new V2SpatialRiftInstance(16);
        double[] curve = new double[]{
                -4, 0, 0,
                0, 1, 0,
                4, 0, 0
        };
        rift.configure(curve, 3, 0, 1, 0, 0.6, 0.2, 0.8, 1.2, 4.0, 50.0, 10.0, 80.0);

        // Advance to holding phase
        rift.update(0.4);

        assertEquals(6, rift.renderBuffer.activeVertexCount);
        assertEquals(4, rift.renderBuffer.activeTriangleCount);
        assertEquals(12, rift.renderBuffer.getIndexCount());

        var vBuffer = rift.renderBuffer.getVertexBuffer();
        assertNotNull(vBuffer);
        assertTrue(vBuffer.limit() > 0);

        var iBuffer = rift.renderBuffer.getIndexBuffer();
        assertNotNull(iBuffer);
        assertEquals(12, iBuffer.limit());

        double[] acc = new double[3];
        rift.sampleAcceleration(0, 1.5, 0, acc);
        assertTrue(acc[1] < 0.0, "Suction must pull towards y = 1.0");

        double[] dist = new double[3];
        rift.sampleDistortion(0, 1.2, 0, dist);
        assertTrue(dist[1] != 0.0 || dist[2] != 0.0, "Distortion vector must be populated");
    }

    @Test
    void forceFieldSamplerHandlesRiftSuctionAndSupersonicWake() {
        var fields = List.of(
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.RIFT_SUCTION,
                        new Model.Vec3(0, 0, 0),
                        new Model.Vec3(0, 1, 0),
                        10.0, 50.0, 1.0, 0.0, 42
                ),
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.SUPERSONIC_WAKE,
                        new Model.Vec3(0, 0, 0),
                        new Model.Vec3(0, 0, 1),
                        10.0, 30.0, 0.5, 1.0, 99
                )
        );

        double[] out = new double[3];
        double[] scratch = new double[3];

        // Sample acceleration at (2, 0, 0)
        ForceFieldSampler.accelerationInto(fields, 2.0, 0, 0, 0.5, out, scratch);
        assertFalse(Double.isNaN(out[0]));
        assertFalse(Double.isNaN(out[1]));
        assertFalse(Double.isNaN(out[2]));
        assertTrue(out[0] < 0.0, "RIFT_SUCTION must pull inward towards x = 0");
        double[] wakeOnly=new double[3];
        ForceFieldSampler.accelerationInto(List.of(fields.get(1)),0,0,-5,.5,wakeOnly,scratch);
        assertTrue(wakeOnly[2] > 0.0, "The wake core behind the projectile must push along +Z");

        // Sample air velocity
        double[] airVel = new double[3];
        ForceFieldSampler.airVelocityInto(fields, 0, 0, -5, 0.5, airVel, scratch);
        assertTrue(airVel[2] > 0.0, "SUPERSONIC_WAKE air velocity must push along +Z axis");
    }

    @Test
    void vdfLoaderParsesRiftSuctionAndSupersonicWakeFromJson() throws Exception {
        String json = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test_fields",
          "paths": [],
          "geometries": [
            {
              "id": "billboard",
              "kind": "BILLBOARD",
              "width": 0.1,
              "height": 0.1
            }
          ],
          "materials": [
            {
              "id": "mat",
              "color": [1, 1, 1, 1],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT"
            }
          ],
          "components": [
            {
              "id": "particles",
              "role": "CORE",
              "geometry": "billboard",
              "material": "mat",
              "activation_seconds": 0,
              "drivers": [],
              "emission": {
                "burst_count": 64,
                "rate_per_second": 0,
                "element_lifetime_seconds": 2,
                "motion": {
                  "spawn_shape": "POINT",
                  "dimensions": [0, 0, 0],
                  "velocity": [0, 0, 0],
                  "acceleration": [0, 0, 0]
                },
                "particle_simulation": {
                  "capacity": 64,
                  "particle_lifetime_seconds": 2,
                  "simulation_space": "LOCAL",
                  "force_fields": [
                    {
                      "type": "RIFT_SUCTION",
                      "position": [0, 0, 0],
                      "axis": [0, 1, 0],
                      "radius": 8.0,
                      "strength": 20.0,
                      "frequency": 1.0
                    },
                    {
                      "type": "SUPERSONIC_WAKE",
                      "position": [0, 0, 0],
                      "axis": [0, 0, 1],
                      "radius": 12.0,
                      "strength": 15.0,
                      "temporal_speed": 1.0
                    }
                  ]
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "main",
            "phases": [
              {
                "id": "main",
                "components": ["particles"],
                "completion": { "kind": "ALL_COMPONENTS" }
              }
            ],
            "transitions": []
          }
        }
        """;

        var def = VdfLoader.load(json);
        assertNotNull(def);
        var comp = def.components().get("particles");
        assertNotNull(comp);
        var sim = comp.emission().particleSimulation();
        assertNotNull(sim);
        assertEquals(2, sim.forceFields().size());
        assertEquals(Model.ParticleForceFieldType.RIFT_SUCTION, sim.forceFields().get(0).type());
        assertEquals(Model.ParticleForceFieldType.SUPERSONIC_WAKE, sim.forceFields().get(1).type());
    }

    @Test
    void spatialSlashFixtureLoadsAndCompilesCleanly() throws Exception {
        var def=loadFixture("spatial_slash");
        assertEquals("core-test:spatial_slash",def.id());
        assertTrue(def.components().containsKey("distortion_lens"));
        assertTrue(def.components().containsKey("inward_sparks"));

        var sparks=def.components().get("inward_sparks");
        var geometry=assertInstanceOf(Model.GpuParticleGeometry.class,def.geometries().get(sparks.geometry()).spec());
        assertEquals(1,geometry.forceFields().size());
        assertEquals(Model.ParticleForceFieldType.RIFT_SUCTION,geometry.forceFields().get(0).type());
        var lens=assertInstanceOf(Model.DistortionWaveGeometry.class,def.geometries().get("rift_lens").spec());
        var solver=assertInstanceOf(DistortionSolverSpec.Rift.class,lens.solver());
        assertEquals("rift_centerline",solver.path());
        assertEquals(Model.Space.LOCAL,def.paths().get(solver.path()).space());

        var ir=JsonParser.parseString(CoreCompiler.toIrJson(def)).getAsJsonObject();
        assertEquals(def.id(),ir.get("id").getAsString());
        assertTrue(ir.get("irVersion").getAsInt()>=20);
        var geometries=ir.getAsJsonObject("geometries");
        var compiledSolver=geometries.getAsJsonObject("rift_lens").getAsJsonObject("solver");
        assertEquals("RIFT",compiledSolver.get("kind").getAsString());
        assertEquals("rift_centerline",compiledSolver.get("path").getAsString());
        var force=geometries.getAsJsonObject(sparks.geometry()).getAsJsonArray("forceFields").get(0).getAsJsonObject();
        assertEquals("RIFT_SUCTION",force.get("type").getAsString());
        assertEquals(20,force.get("strength").getAsDouble());
    }

    @Test
    void supersonicLanceFixtureLoadsAndCompilesCleanly() throws Exception {
        var def=loadFixture("supersonic_lance");
        assertEquals("core-test:supersonic_lance",def.id());
        assertTrue(def.components().containsKey("lance_core"));
        assertTrue(def.components().containsKey("mach_shock_lens"));
        assertTrue(def.components().containsKey("supersonic_wake_trail"));

        var wake=def.components().get("supersonic_wake_trail");
        var geometry=assertInstanceOf(Model.GpuParticleGeometry.class,def.geometries().get(wake.geometry()).spec());
        assertEquals(1,geometry.forceFields().size());
        assertEquals(Model.ParticleForceFieldType.SUPERSONIC_WAKE,geometry.forceFields().get(0).type());
        assertEquals("trajectory",wake.path());
        assertEquals(Model.Space.LOCAL,def.paths().get("trajectory").space());
        var lens=assertInstanceOf(Model.DistortionWaveGeometry.class,def.geometries().get("mach_cone_distortion").spec());
        assertInstanceOf(DistortionSolverSpec.Mach.class,lens.solver());

        var ir=JsonParser.parseString(CoreCompiler.toIrJson(def)).getAsJsonObject();
        assertEquals(def.id(),ir.get("id").getAsString());
        assertTrue(ir.get("irVersion").getAsInt()>=20);
        var geometries=ir.getAsJsonObject("geometries");
        var compiledSolver=geometries.getAsJsonObject("mach_cone_distortion").getAsJsonObject("solver");
        assertEquals("MACH",compiledSolver.get("kind").getAsString());
        assertEquals(343,compiledSolver.get("soundSpeed").getAsDouble());
        var force=geometries.getAsJsonObject(wake.geometry()).getAsJsonArray("forceFields").get(0).getAsJsonObject();
        assertEquals("SUPERSONIC_WAKE",force.get("type").getAsString());
        assertEquals(15,force.get("strength").getAsDouble());
        assertEquals("trajectory",ir.getAsJsonObject("components").getAsJsonObject("supersonic_wake_trail").get("path").getAsString());
    }
}
