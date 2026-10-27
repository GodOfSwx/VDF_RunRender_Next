package dev.vdfrunrender.render;

import com.sun.management.ThreadMXBean;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FluidRenderAllocationTest {
    private static VdfInstance liquid() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var definition = VdfLoader.load(Files.readString(root.resolve(
                "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_water.vdf.json")));
        var instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        for (int i = 0; i < 10; i++) instance.tick(.05);
        instance.prepareRender(1);
        assertEquals(64, instance.currentParticles.count);
        return instance;
    }

    private static ThreadMXBean allocationBean() {
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported());
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        return bean;
    }

    @Test void liveFluidBoundsDoNotAllocateAfterWarmup() throws Exception {
        var instance = liquid();
        var bounds = new RenderBounds();
        var bean = allocationBean();
        for (int i = 0; i < 20_000; i++) bounds.sample(instance, 1);
        long before = bean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 1_000; i++) bounds.sample(instance, 1);
        long allocated = bean.getCurrentThreadAllocatedBytes() - before;
        assertFalse(bounds.isEmpty());
        assertEquals(0, allocated, "Live fluid bounds sampling must reuse its storage");
    }

    @Test void liveFluidQualityDoesNotAllocateAfterWarmup() throws Exception {
        var instance = liquid();
        var effects = List.of(instance);
        var camera = new Vec3(0, 0, 8);
        var quality = new RenderQuality();
        var bean = allocationBean();
        for (int i = 0; i < 20_000; i++) quality.prepare(effects, camera, 1, null, 0, 1);
        long before = bean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 1_000; i++) quality.prepare(effects, camera, 1, null, 0, 1);
        long allocated = bean.getCurrentThreadAllocatedBytes() - before;
        assertTrue(quality.stats().reservedVertices() > 0);
        assertEquals(0, allocated, "Live fluid quality preparation must reuse its storage");
    }
}
