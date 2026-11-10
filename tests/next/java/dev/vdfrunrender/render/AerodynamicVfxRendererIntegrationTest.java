package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicMailbox;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AerodynamicVfxRendererIntegrationTest {

    private static class RecordingConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();

        void clear() {
            vertices.clear();
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Mailbox lifecycle integration: poll and render attached shock, sheath, and pulses")
    void testMailboxLifecycleRender() {
        var mailbox = new AerodynamicMailbox();
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new RecordingConsumer();

        // 1. Simulation thread writes snapshot into writer buffer
        var writer = mailbox.getWriterBuffer();
        writer.active = true;
        writer.projectileAlive = true;
        writer.mach = 2.2;
        writer.regime = ShockRegime.ATTACHED_CONICAL;
        writer.baseRadius = 0.3;
        writer.shockApexX = 10.0;
        writer.shockApexY = 5.0;
        writer.shockApexZ = 20.0;
        writer.shockDirZ = 1.0f;
        writer.shockWaveAngleBeta = Math.toRadians(27.0);

        // Add sheath points
        writer.sheathPolyline.addPoint(10.0, 5.0, 20.0, 1.0, 0, 0, 1, 0.0);
        writer.sheathPolyline.addPoint(10.0, 5.0, 15.0, 0.9, 0, 0, 1, 5.0);
        writer.sheathPolyline.finalizePolyline();

        // Add 1 wake pulse
        writer.activePulseCount = 1;
        writer.pulsePosZ[0] = 12.0;
        writer.pulseDirZ[0] = 1.0f;
        writer.pulseAge[0] = 0.1f;
        writer.pulseMaxLifetime[0] = 0.5f;
        writer.pulseBaseRadius[0] = 0.3f;
        writer.pulseMach[0] = 2.2f;
        writer.pulseCurvatureKappa[0] = 1.0f;
        writer.pulseEccentricity[0] = 1.0f;
        writer.pulseBirthSequenceId[0] = 1L;

        mailbox.publish();

        // 2. Render thread renders frame
        renderer.render(mailbox, consumer, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.vertices.isEmpty(), "Vertices must be emitted for shock, sheath, and pulses");
        int countFrame1 = consumer.vertices.size();

        // 3. Second render frame without new publish: reader slot retained
        consumer.clear();
        renderer.render(mailbox, consumer, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(countFrame1, consumer.vertices.size(), "Retained reader buffer must render identically");
    }

    @Test
    @DisplayName("Zero heap allocation in composite AerodynamicVfxRenderer across 10,000 frames")
    void testZeroAllocationCompositeRenderer() {
        var mailbox = new AerodynamicMailbox();
        var renderer = new AerodynamicVfxRenderer();

        var dummyConsumer = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        var writer = mailbox.getWriterBuffer();
        writer.active = true;
        writer.projectileAlive = true;
        writer.mach = 2.0;
        writer.regime = ShockRegime.ATTACHED_CONICAL;
        writer.baseRadius = 0.25;
        writer.shockApexZ = 15.0;
        writer.shockDirZ = 1.0f;
        writer.shockWaveAngleBeta = Math.toRadians(30.0);
        writer.sheathPolyline.addPoint(0, 0, 15, 1.0, 0, 0, 1, 0.0);
        writer.sheathPolyline.addPoint(0, 0, 10, 0.9, 0, 0, 1, 5.0);
        writer.sheathPolyline.finalizePolyline();
        writer.activePulseCount = 1;
        writer.pulsePosZ[0] = 8.0;
        writer.pulseDirZ[0] = 1.0f;
        writer.pulseAge[0] = 0.1f;
        writer.pulseMaxLifetime[0] = 0.5f;
        writer.pulseBaseRadius[0] = 0.25f;
        writer.pulseCurvatureKappa[0] = 1.0f;
        writer.pulseEccentricity[0] = 1.0f;
        writer.pulseBirthSequenceId[0] = 1L;
        mailbox.publish();

        var camera = new Vec3(0, 0, 0);
        var view = new Matrix4f();

        // Warmup to trigger and complete JIT C2 optimization
        for (int i = 0; i < 10_000; i++) {
            renderer.render(mailbox, dummyConsumer, camera, view, 1.0f, false);
            renderer.render(mailbox, dummyConsumer, camera, view, 1.0f, true);
        }

        var threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10_000; i++) {
            renderer.render(mailbox, dummyConsumer, camera, view, 1.0f, false);
            renderer.render(mailbox, dummyConsumer, camera, view, 1.0f, true);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "AerodynamicVfxRenderer must produce strictly 0 heap allocations in steady-state");
    }
}
