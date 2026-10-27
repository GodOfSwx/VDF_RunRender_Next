package dev.vdfrunrender.render;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FluidSurfaceQualityTest {
    @Test
    void deniedSurfaceBudgetDoesNotAdmitItsCarrierSpheresAsFallback() throws Exception {
        Path root = System.getProperty("runrender.next.project") != null
                ? Path.of(System.getProperty("runrender.next.project")) : Path.of("").toAbsolutePath();
        Path asset = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_water.vdf.json");
        var doc = JsonParser.parseString(Files.readString(asset)).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var componentJson = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var fluidJson = componentJson.getAsJsonObject("emission").getAsJsonObject("particle_simulation")
                .getAsJsonObject("fluid");
        fluidJson.add("surface", JsonParser.parseString("""
                {"resolution": 24, "iso_level": 0.08, "max_triangles": 8192}
                """));
        var definition = VdfLoader.load(doc.toString());
        VdfDefinitionRegistry.validate(definition);
        var component = definition.components().values().iterator().next();
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        effect.tick(0.05);
        assertTrue(effect.currentParticles.count > 0, "The quality plan needs live surface carriers");

        var quality = new RenderQuality();
        quality.budgets(4096, 4096);
        quality.prepare(List.of(effect), Vec3.ZERO, 1.0f, null, 0, 1.0f);

        assertFalse(quality.fluidSurface(effect, component.id()),
                "A mesh above the vertex budget must be omitted as one presentation unit");
        for (int row = 0; row < effect.currentParticles.count; row++) {
            assertFalse(quality.particle(effect, row),
                    "Surface carriers must never be re-admitted as bead spheres after mesh denial");
        }
    }

    @Test
    void warmedSurfaceQualityPlanningDoesNotAllocate() throws Exception {
        var bean = ManagementFactory.getThreadMXBean();
        assumeTrue(bean instanceof com.sun.management.ThreadMXBean,
                "The VM must expose per-thread allocation telemetry for this regression");
        var allocationBean = (com.sun.management.ThreadMXBean) bean;
        assumeTrue(allocationBean.isThreadAllocatedMemorySupported() && allocationBean.isThreadAllocatedMemoryEnabled(),
                "Per-thread allocation telemetry must be enabled");

        Path root = System.getProperty("runrender.next.project") != null
                ? Path.of(System.getProperty("runrender.next.project")) : Path.of("").toAbsolutePath();
        Path asset = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_water.vdf.json");
        var doc = JsonParser.parseString(Files.readString(asset)).getAsJsonObject();
        doc.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("radius", 0.45);
        var fluidJson = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
        fluidJson.add("surface", JsonParser.parseString("""
                {"resolution": 8, "iso_level": 0.08, "max_triangles": 128}
                """));
        var definition = VdfLoader.load(doc.toString());
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        effect.tick(0.05);
        effect.tick(0.05);
        var effects = List.of(effect);
        var quality = new RenderQuality();
        for (int i = 0; i < 20_000; i++) quality.prepare(effects, Vec3.ZERO, 1.0f, null, 0, 1.0f);
        assertTrue(quality.fluidSurface(effect, definition.components().values().iterator().next().id()),
                "The warm plan must admit this bounded mesh under the default budget");

        long threadId = Thread.currentThread().getId();
        allocationBean.getThreadAllocatedBytes(threadId);
        long before = allocationBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 1_000; i++) quality.prepare(effects, Vec3.ZERO, 1.0f, null, 0, 1.0f);
        long allocated = allocationBean.getThreadAllocatedBytes(threadId) - before;
        assertEquals(0, allocated,
                "After setup, the quality planner must reuse surface admission storage each frame");
    }
}
