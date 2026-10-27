package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.render.FluidSurfacePresentation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FluidDropletAssetsTest {

    private static final String MINIMAL_SPHERE_FLUID = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:audit/test_fluid_sphere",
          "paths": [
            {
              "id": "origin",
              "kind": "LINEAR",
              "space": "LOCAL",
              "start": [0, 0, 0],
              "end": [0, 0, 0]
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
                "element_lifetime_seconds": 3.0,
                "motion": {
                  "spawn_shape": "SPHERE",
                  "dimensions": [0.2, 0.2, 0.2],
                  "velocity": [0, -0.5, 0],
                  "velocity_variation": [0.1, 0.1, 0.1],
                  "acceleration": [0, 0, 0],
                  "drag": 0.0,
                  "seed": 47001
                },
                "particle_simulation": {
                  "capacity": 128,
                  "particle_lifetime_seconds": 3.0,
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

    @Test
    void sphereFluidPresetIsValidatedSuccessfully() {
        var definition = VdfLoader.load(MINIMAL_SPHERE_FLUID);
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                "Bounded sphere fluid components must pass definition validation");
    }

    @Test
    void sphereFluidCanOptIntoBoundedContinuousSurface() {
        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var fluid = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
        fluid.add("surface", JsonParser.parseString("""
                {"resolution": 24, "iso_level": 0.08, "max_triangles": 8192}
                """));
        var definition = VdfLoader.load(doc.toString());
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                "A bounded sphere fluid may render its coherent Core density surface");
    }

    @Test
    void surfacePresentationBuildsLocalMeshWithoutLosingLargeWorldCoordinates() {
        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var fluidJson = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
        fluidJson.add("surface", JsonParser.parseString("""
                {"resolution": 24, "iso_level": 0.08, "max_triangles": 16384}
                """));
        var definition = VdfLoader.load(doc.toString());
        VdfDefinitionRegistry.validate(definition);
        var component = definition.components().get("fluid_droplets");
        var fluid = component.emission().particleSimulation().fluid();

        var nearby = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        var distant = new VdfInstance(definition, new Vec3(30_000_000.125, 80, -30_000_000.125),
                new Vec3(0, 0, 1), Map.of(), 47001L);
        var nearbyPresentation = new FluidSurfacePresentation(128, fluid.surface());
        var distantPresentation = new FluidSurfacePresentation(128, fluid.surface());
        for (int step = 0; step < 2; step++) {
            nearby.tick(0.05);
            distant.tick(0.05);
        }

        nearbyPresentation.prepare(nearby, component.id(), fluid, 0.75f);
        distantPresentation.prepare(distant, component.id(), fluid, 0.75f);
        var nearbyMesh = nearbyPresentation.mesh();
        var distantMesh = distantPresentation.mesh();
        assertTrue(nearbyMesh.vertexCount > 0, "The chosen liquid sample must produce an isosurface");
        assertEquals(nearbyMesh.vertexCount, distantMesh.vertexCount,
                "Translating the same simulation far from origin must preserve the mesh topology");
        assertFalse(nearbyMesh.truncated, "The presentation cap must fit the authored sample");
        assertFalse(distantMesh.truncated, "The presentation cap must fit the translated sample");
        assertEquals(30_000_000.125, distantPresentation.renderOriginX() - nearbyPresentation.renderOriginX(), 1e-5,
                "Mesh rebasing must preserve fractional world placement beyond float precision");
        for (int vertex = 0; vertex < nearbyMesh.vertexCount; vertex++) {
            int offset = vertex * 8;
            assertEquals(nearbyMesh.vertices[offset], distantMesh.vertices[offset], 1e-4);
            assertEquals(nearbyMesh.vertices[offset + 1], distantMesh.vertices[offset + 1], 1e-4);
            assertEquals(nearbyMesh.vertices[offset + 2], distantMesh.vertices[offset + 2], 1e-4);
            double worldX = distantPresentation.renderOriginX() + distantMesh.vertices[offset];
            double worldY = distantPresentation.renderOriginY() + distantMesh.vertices[offset + 1];
            double worldZ = distantPresentation.renderOriginZ() + distantMesh.vertices[offset + 2];
            assertTrue(worldX >= distantPresentation.worldBounds().minX - 1e-5
                    && worldX <= distantPresentation.worldBounds().maxX + 1e-5);
            assertTrue(worldY >= distantPresentation.worldBounds().minY - 1e-5
                    && worldY <= distantPresentation.worldBounds().maxY + 1e-5);
            assertTrue(worldZ >= distantPresentation.worldBounds().minZ - 1e-5
                    && worldZ <= distantPresentation.worldBounds().maxZ + 1e-5);
        }

        double startY = distantPresentation.renderOriginY();
        distantPresentation.prepare(distant, component.id(), fluid, 0.0f);
        assertNotEquals(startY, distantPresentation.renderOriginY(), 1e-5,
                "Changing render fraction must refresh the subtick mesh");

        double[] priorAges = java.util.Arrays.copyOf(distant.currentParticles.age, distant.currentParticles.count);
        for (int row = 0; row < distant.currentParticles.count; row++) distant.currentParticles.age[row] = -1.0;
        distantPresentation.prepare(distant, component.id(), fluid, 0.75f);
        assertEquals(0, distantPresentation.mesh().vertexCount,
                "Particles born after the displayed sub-tick must not contribute to the surface");
        for (int row = 0; row < distant.currentParticles.count; row++) distant.currentParticles.age[row] = priorAges[row];
        distantPresentation.prepare(distant, component.id(), fluid, 0.0f);
        assertTrue(distantPresentation.mesh().vertexCount > 0,
                "The presentation must rebuild live geometry after an empty interval");
    }

    @Test
    void surfacePresentationDoesNotMergeDifferentFluidComponents() {
        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var fluidJson = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
        fluidJson.add("surface", JsonParser.parseString("""
                {"resolution": 16, "iso_level": 0.08, "max_triangles": 8192}
                """));
        var second = doc.getAsJsonArray("components").get(0).deepCopy().getAsJsonObject();
        second.addProperty("id", "fluid_other");
        doc.getAsJsonArray("components").add(second);
        doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .getAsJsonArray("components").add("fluid_other");

        var multiDefinition = VdfLoader.load(doc.toString());
        VdfDefinitionRegistry.validate(multiDefinition);
        var singleDefinitionJson = JsonParser.parseString(doc.toString()).getAsJsonObject();
        singleDefinitionJson.getAsJsonArray("components").remove(1);
        singleDefinitionJson.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .getAsJsonArray("components").remove(1);
        var singleDefinition = VdfLoader.load(singleDefinitionJson.toString());
        var singleComponent = singleDefinition.components().get("fluid_droplets");
        var multiComponent = multiDefinition.components().get("fluid_droplets");
        var singleFluid = singleComponent.emission().particleSimulation().fluid();
        var multiFluid = multiComponent.emission().particleSimulation().fluid();
        var single = new VdfInstance(singleDefinition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 73011L);
        var multi = new VdfInstance(multiDefinition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 73011L);
        for (int step = 0; step < 2; step++) { single.tick(0.05); multi.tick(0.05); }

        var singleSurface = new FluidSurfacePresentation(128, singleFluid.surface());
        var multiSurface = new FluidSurfacePresentation(128, multiFluid.surface());
        singleSurface.prepare(single, singleComponent.id(), singleFluid, 0.75f);
        multiSurface.prepare(multi, multiComponent.id(), multiFluid, 0.75f);
        assertTrue(singleSurface.mesh().vertexCount > 0);
        assertEquals(singleSurface.mesh().vertexCount, multiSurface.mesh().vertexCount,
                "A second fluid component must not add carriers to the first component's mesh");
        for (int vertex = 0; vertex < singleSurface.mesh().vertexCount; vertex++) {
            int offset = vertex * 8;
            assertEquals(singleSurface.mesh().vertices[offset], multiSurface.mesh().vertices[offset], 1e-5);
            assertEquals(singleSurface.mesh().vertices[offset + 1], multiSurface.mesh().vertices[offset + 1], 1e-5);
            assertEquals(singleSurface.mesh().vertices[offset + 2], multiSurface.mesh().vertices[offset + 2], 1e-5);
        }
    }

    @Test
    void cachedSurfacePreparationAllocatesNothingAfterWarmupWhenCounterIsAvailable() {
        var bean = ManagementFactory.getThreadMXBean();
        assumeTrue(bean instanceof com.sun.management.ThreadMXBean,
                "The VM must expose per-thread allocation telemetry for this regression");
        var allocationBean = (com.sun.management.ThreadMXBean) bean;
        assumeTrue(allocationBean.isThreadAllocatedMemorySupported() && allocationBean.isThreadAllocatedMemoryEnabled(),
                "Per-thread allocation telemetry must be enabled");

        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var fluidJson = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
        fluidJson.add("surface", JsonParser.parseString("""
                {"resolution": 8, "iso_level": 0.08, "max_triangles": 128}
                """));
        var definition = VdfLoader.load(doc.toString());
        var component = definition.components().get("fluid_droplets");
        var fluid = component.emission().particleSimulation().fluid();
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        effect.tick(0.05);
        effect.tick(0.05);
        var presentation = new FluidSurfacePresentation(128, fluid.surface());
        presentation.prepare(effect, component.id(), fluid, 0.25f);
        long threadId = Thread.currentThread().getId();
        for (int i = 0; i < 1_000; i++) presentation.prepare(effect, component.id(), fluid, (i & 1) == 0 ? 0.25f : 0.75f);
        long before = allocationBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 100; i++) presentation.prepare(effect, component.id(), fluid, (i & 1) == 0 ? 0.25f : 0.75f);
        long allocated = allocationBean.getThreadAllocatedBytes(threadId) - before;
        assertEquals(0, allocated,
                "A cached steady-state surface presentation must not allocate per render call");
    }

    @Test
    void existingFluidDropBillboardRemainsValid() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var assetPath = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json");
        var definition = VdfLoader.load(Files.readString(assetPath));
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition));
    }

    @Test
    void continuousLiquidSurfaceAssetLoadsAndPassesRuntimeValidation() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var assetPath = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_surface_mesh_water.vdf.json");
        var definition = VdfLoader.load(Files.readString(assetPath));
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition));
        var component = definition.components().values().iterator().next();
        assertNotNull(component, "The authored surface asset must expose its intended component id");
        var fluid = component.emission().particleSimulation().fluid();
        assertNotNull(fluid.surface(), "The asset must opt into a continuous density surface");
        assertTrue(fluid.surface().resolution() <= FluidDroplet.MAX_SURFACE_RESOLUTION);
        assertTrue(fluid.surface().maxTriangles() <= FluidDroplet.MAX_SURFACE_TRIANGLES);
    }

    @Test
    void ordinarySphereParticlesWithoutFluidOrInflowAreRejected() {
        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var sim = comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        sim.remove("fluid");
        var definition = VdfLoader.load(doc.toString());
        var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition));
        assertTrue(error.getMessage().contains("Particle renderer requires a static billboard"),
                "Ordinary non-fluid sphere particles must still be rejected");
    }

    @Test
    void sphereFluidExceedingBudgetOrFeaturesIsRejected() {
        // 1. Capacity > 128
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation").addProperty("capacity", 256);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Capacity > 128 must be rejected for sphere fluid");
        }

        // 2. Facets > 8
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("facets", 16);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Facets > 8 must be rejected for sphere fluid");
        }

        // 3. Facets < 3
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("facets", 2);
            assertThrows(Exception.class, () -> VdfLoader.load(doc.toString()),
                    "Facets < 3 must be rejected by Core geometry validation");
        }

        // 4. Material with texture
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("texture", "vdfrunrender:textures/vfx/orb_surface.png");
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Textured sphere fluid must be rejected");
        }

        // 5. Material with flipbook
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var surface = new JsonObject();
            var flipbook = new JsonObject();
            flipbook.addProperty("columns", 4);
            flipbook.addProperty("rows", 4);
            flipbook.addProperty("fps", 10.0);
            surface.add("flipbook", flipbook);
            doc.getAsJsonArray("materials").get(0).getAsJsonObject().add("surface", surface);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Flipbook sphere fluid must be rejected");
        }

        // 6. Material with ADDITIVE blend
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend", "ADDITIVE");
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "ADDITIVE blend sphere fluid must be rejected (only ALPHA or OPAQUE)");
        }

        // 7. Trail enabled
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var trail = new JsonObject();
            trail.addProperty("max_points", 16);
            trail.addProperty("lifetime_seconds", 0.5);
            comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation").add("trail", trail);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Trails must be rejected for sphere fluid");
        }

        // 8. Sub-emitters enabled
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var sub = new JsonObject();
            sub.addProperty("on_death", "vdfrunrender:audit/child");
            comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation").add("sub_emitters", sub);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Sub-emitters must be rejected for sphere fluid");
        }

        // 9. fluid.surface enabled
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var fluid = comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
            var surf = new JsonObject();
            surf.addProperty("iso_level", 0.5);
            fluid.add("surface", surf);
            var definition = VdfLoader.load(doc.toString());
            var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "A carrier smaller than its kernel support must be rejected for a continuous surface");
            assertTrue(error.getMessage().contains("surface support radius"),
                    "Rejection must report the carrier/kernel support mismatch");
        }

        // 10. fluid.coupling enabled
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var fluid = comp.getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
            var coup = new JsonObject();
            coup.addProperty("group", "cloth");
            fluid.add("coupling", coup);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "fluid.coupling must be rejected for sphere fluid");
        }

        // 11. Component non-unit scale
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var scale = new com.google.gson.JsonArray();
            scale.add(2.0); scale.add(2.0); scale.add(2.0);
            comp.add("scale", scale);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Component scale must be unit for sphere fluid");
        }

        // 12. Component parent
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var parentComp = new JsonObject();
            parentComp.addProperty("id", "parent_comp");
            parentComp.addProperty("role", "CORE");
            parentComp.addProperty("geometry", "droplet_sphere");
            parentComp.addProperty("material", "droplet_mat");
            parentComp.addProperty("path", "origin");
            parentComp.add("drivers", new com.google.gson.JsonArray());
            var em = new JsonObject();
            em.addProperty("burst_count", 1);
            em.addProperty("rate_per_second", 0);
            em.addProperty("element_lifetime_seconds", 1.0);
            parentComp.add("emission", em);
            doc.getAsJsonArray("components").add(parentComp);
            doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("components").add("parent_comp");

            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            comp.addProperty("parent", "parent_comp");
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Component parent must be null for sphere fluid");
        }

        // 13. Component drivers
        {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
            var driver = new JsonObject();
            driver.addProperty("property", "material.opacity");
            driver.addProperty("clock", "EFFECT_TIME");
            driver.addProperty("interpolation", "LINEAR");
            var keys = new com.google.gson.JsonArray();
            var k0 = new JsonObject(); k0.addProperty("time", 0.0); k0.addProperty("value", 1.0);
            keys.add(k0);
            driver.add("scalar_keys", keys);
            comp.getAsJsonArray("drivers").add(driver);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Component drivers must be empty for sphere fluid");
        }
    }

    @Test
    void sphereFluidRadiusMatchesDocumentedRenderAndContactRange() {
        for (double radius : new double[]{FluidDroplet.MIN_RADIUS, FluidDroplet.MAX_RADIUS}) {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", radius);
            var definition = VdfLoader.load(doc.toString());
            assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                    "Sphere fluid radius at the supported endpoint must be accepted: " + radius);
        }

        for (double radius : new double[]{FluidDroplet.MIN_RADIUS - 0.001, FluidDroplet.MAX_RADIUS + 0.001}) {
            var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
            doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", radius);
            var definition = VdfLoader.load(doc.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition),
                    "Sphere fluid radius outside render/contact range must be rejected: " + radius);
        }
    }

    @Test
    void sphereFluidRejectsRuntimeParameterizedRadiusAndScale() {
        var radiusDoc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        var radiusParams = new JsonObject();
        radiusParams.add("radius", runtimeParameter(0.08, 0.04, 0.12));
        radiusDoc.add("parameters", radiusParams);
        radiusDoc.getAsJsonArray("geometries").get(0).getAsJsonObject()
                .add("radius", JsonParser.parseString("{\"parameter\":\"radius\"}"));
        var radiusDefinition = VdfLoader.load(radiusDoc.toString());
        assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(radiusDefinition),
                "A runtime radius parameter must not bypass the fixed sphere-fluid radius contract");

        var scaleDoc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        var scaleParams = new JsonObject();
        scaleParams.add("scale", runtimeParameter(1.0, 0.5, 2.0));
        scaleDoc.add("parameters", scaleParams);
        var scale = new com.google.gson.JsonArray();
        scale.add(JsonParser.parseString("{\"parameter\":\"scale\"}"));
        scale.add(1.0);
        scale.add(1.0);
        scaleDoc.getAsJsonArray("components").get(0).getAsJsonObject().add("scale", scale);
        var scaleDefinition = VdfLoader.load(scaleDoc.toString());
        assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(scaleDefinition),
                "A runtime scale parameter must not bypass the fixed sphere-fluid scale contract");
    }

    @Test
    void sphereFluidEffectiveRadiusIsBoundedAcrossTheWholeSizeCurve() {
        var maximum = sphereFluidDoc(FluidDroplet.MAX_RADIUS, 4.0);
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(VdfLoader.load(maximum.toString())),
                "The exact supported effective-radius limit must be accepted");

        var overLimit = sphereFluidDoc(FluidDroplet.MAX_RADIUS, 4.01);
        assertThrows(IllegalArgumentException.class,
                () -> VdfDefinitionRegistry.validate(VdfLoader.load(overLimit.toString())),
                "A size-over-life key that exceeds the contact adapter radius budget must be rejected");

        var smallerBase = sphereFluidDoc(0.08, 64.0);
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(VdfLoader.load(smallerBase.toString())),
                "The maximum size-over-life value remains valid when base radius keeps the product in range");
    }

    private static JsonObject sphereFluidDoc(double radius, double size) {
        var doc = JsonParser.parseString(MINIMAL_SPHERE_FLUID).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", radius);
        var keys = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation")
                .getAsJsonObject("size_over_life").getAsJsonArray("keys");
        for (var key : keys) key.getAsJsonObject().addProperty("value", size);
        return doc;
    }

    private static JsonObject runtimeParameter(double value, double min, double max) {
        var parameter = new JsonObject();
        parameter.addProperty("default", value);
        parameter.addProperty("min", min);
        parameter.addProperty("max", max);
        parameter.addProperty("mutability", "RUNTIME");
        return parameter;
    }
}
