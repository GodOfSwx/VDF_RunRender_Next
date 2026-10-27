package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FluidDropletRenderTest {

    private static final String SPHERE_FLUID_JSON = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:audit/test_droplet_render",
          "paths": [
            {
              "id": "origin",
              "kind": "LINEAR",
              "space": "LOCAL",
              "start": [0, 5, 0],
              "end": [0, 5, 0]
            }
          ],
          "geometries": [
            {
              "id": "droplet_sphere",
              "kind": "SPHERE",
              "radius": 0.08,
              "facets": 8
            }
          ],
          "materials": [
            {
              "id": "droplet_mat",
              "color": [0.2, 0.7, 1.0, 0.9],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT"
            }
          ],
          "components": [
            {
              "id": "fluid_droplets",
              "role": "CORE",
              "geometry": "droplet_sphere",
              "material": "droplet_mat",
              "path": "origin",
              "drivers": [],
              "emission": {
                "burst_count": 64,
                "rate_per_second": 0,
                "element_lifetime_seconds": 1.5,
                "motion": {
                  "spawn_shape": "SPHERE",
                  "dimensions": [0.2, 0.2, 0.2],
                  "velocity": [0, -0.5, 0],
                  "velocity_variation": [0.05, 0.05, 0.05],
                  "acceleration": [0, 0, 0],
                  "drag": 0.0,
                  "seed": 47001
                },
                "particle_simulation": {
                  "capacity": 128,
                  "particle_lifetime_seconds": 1.5,
                  "simulation_space": "WORLD",
                  "size_over_life": {
                    "interpolation": "LINEAR",
                    "keys": [
                      { "time": 0.0, "value": 1.0 },
                      { "time": 1.0, "value": 1.0 }
                    ]
                  },
                  "opacity_over_life": {
                    "interpolation": "LINEAR",
                    "keys": [
                      { "time": 0.0, "value": 0.9 },
                      { "time": 0.8, "value": 0.9 },
                      { "time": 1.0, "value": 0.0 }
                    ]
                  },
                  "fluid": {
                    "smoothing_radius": 0.45,
                    "particle_mass": 0.02,
                    "rest_density": 2.0,
                    "stiffness": 4.0,
                    "viscosity": 0.1,
                    "max_step_seconds": 0.005,
                    "surface_tension": 0.05
                  }
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "fluid_phase",
            "phases": [
              {
                "id": "fluid_phase",
                "components": ["fluid_droplets"],
                "completion": {"kind": "ALL_COMPONENTS"}
              }
            ],
            "transitions": []
          }
        }
        """;

    private static VdfInstance createInstance() {
        var def = VdfLoader.load(SPHERE_FLUID_JSON);
        VdfDefinitionRegistry.validate(def);
        return new VdfInstance(def, new Vec3(0, 5, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
    }

    @Test
    void sphereDropletsHaveExtentOnAllThreeAxes() {
        var e = createInstance();
        e.tick(0.05);
        e.prepareRender(1.0f);

        assertTrue(e.currentParticles.count > 0, "Droplet particles must be emitted");
        var bounds = new RenderBounds();
        bounds.sample(e, 1.0f);

        assertFalse(bounds.empty, "Bounds must not be empty while particles are alive");
        assertFalse(bounds.unknown, "Bounds must be known");

        // Sphere radius is 0.08, so each particle diameter is at least 0.16.
        // Along X, Y, and Z, the bounds span must exceed single particle diameter:
        double spanX = bounds.maxX - bounds.minX;
        double spanY = bounds.maxY - bounds.minY;
        double spanZ = bounds.maxZ - bounds.minZ;

        assertTrue(spanX >= 0.16 - 1e-4, "Sphere particles must have 3D extent on X: got " + spanX);
        assertTrue(spanY >= 0.16 - 1e-4, "Sphere particles must have 3D extent on Y: got " + spanY);
        assertTrue(spanZ >= 0.16 - 1e-4, "Sphere particles must have 3D extent on Z: got " + spanZ);
    }

    @Test
    void sphereDropletCostMatchesSphereGeometryAndQualityLOD() {
        var e = createInstance();
        e.tick(0.05);
        e.prepareRender(1.0f);

        var q = new RenderQuality();
        String checkpointBefore = e.core().exportCheckpointJson();

        // Near camera: full facets (8)
        q.prepare(List.of(e), new Vec3(0, 5, 2), 1.0f, null, 0, 1.0f);
        long nearCost = q.stats().reservedVertices();
        assertTrue(nearCost > 0, "Near sphere particles must reserve vertex budget: got " + nearCost);
        assertEquals(8, q.particleFacets(e, 8), "Near sphere facets must remain 8");

        // Far camera: reduced facets
        q.reset();
        q.prepare(List.of(e), new Vec3(0, 5, 120), 1.0f, null, 0, 1.0f);
        long farCost = q.stats().reservedVertices();
        assertTrue(farCost < nearCost, "Far sphere particles must use reduced vertex budget: far=" + farCost + ", near=" + nearCost);

        // Core checkpoint remains completely untouched by render quality preparation:
        assertEquals(checkpointBefore, e.core().exportCheckpointJson(),
                "Render quality LOD must never mutate Core simulation checkpoint");
    }

    @Test
    void expiredParticlesYieldZeroCostAndEmptyBounds() {
        var e = createInstance();
        // Advance past 1.5s lifetime
        for (int i = 0; i < 40; i++) {
            e.tick(0.05);
        }
        e.prepareRender(1.0f);

        var bounds = new RenderBounds();
        bounds.sample(e, 1.0f);
        assertTrue(bounds.empty, "Expired fluid particles must yield empty bounds");

        var q = new RenderQuality();
        q.prepare(List.of(e), new Vec3(0, 5, 2), 1.0f, null, 0, 1.0f);
        assertEquals(0, q.stats().reservedVertices(), "Expired fluid particles must reserve zero vertices");
    }
}
