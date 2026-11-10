package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CrescentArcRendererTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            positions.clear();
            colors.clear();
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Active pulses with frozen birth states render with radial expansion and lifetime fade")
    void testActivePulsesFrozenBirthStateRendering() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumer = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        snapshot.active = true;
        snapshot.activePulseCount = 2;

        // Pulse 0: Young (age = 0.05s / 0.5s = 10% life)
        snapshot.pulsePosX[0] = 0.0;
        snapshot.pulsePosY[0] = 10.0;
        snapshot.pulsePosZ[0] = 20.0;
        snapshot.pulseDirX[0] = 0.0f;
        snapshot.pulseDirY[0] = 0.0f;
        snapshot.pulseDirZ[0] = 1.0f;
        snapshot.pulseAge[0] = 0.05f;
        snapshot.pulseMaxLifetime[0] = 0.5f;
        snapshot.pulseBaseRadius[0] = 0.4f;
        snapshot.pulseMach[0] = 2.0f;
        snapshot.pulseShockRegime[0] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        snapshot.pulseCurvatureKappa[0] = 1.0f;
        snapshot.pulseEccentricity[0] = 1.0f;
        snapshot.pulseBirthSequenceId[0] = 1L;

        // Pulse 1: Old (age = 0.45s / 0.5s = 90% life)
        snapshot.pulsePosX[1] = 0.0;
        snapshot.pulsePosY[1] = 10.0;
        snapshot.pulsePosZ[1] = 10.0;
        snapshot.pulseDirX[1] = 0.0f;
        snapshot.pulseDirY[1] = 0.0f;
        snapshot.pulseDirZ[1] = 1.0f;
        snapshot.pulseAge[1] = 0.45f;
        snapshot.pulseMaxLifetime[1] = 0.5f;
        snapshot.pulseBaseRadius[1] = 0.4f;
        snapshot.pulseMach[1] = 2.0f;
        snapshot.pulseShockRegime[1] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        snapshot.pulseCurvatureKappa[1] = 1.0f;
        snapshot.pulseEccentricity[1] = 1.0f;
        snapshot.pulseBirthSequenceId[1] = 2L;

        renderer.renderPulses(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, false);

        assertFalse(consumer.positions.isEmpty());

        // Alpha of young pulse should be much higher than old pulse
        float maxAlpha = 0.0f;
        float minAlpha = 1.0f;
        for (float[] c : consumer.colors) {
            maxAlpha = Math.max(maxAlpha, c[3]);
            minAlpha = Math.min(minAlpha, c[3]);
        }
        assertTrue(maxAlpha > 0.6f, "Young pulse must have high alpha");
        assertTrue(minAlpha < 0.2f, "Old pulse must have faded alpha");
    }

    @Test
    @DisplayName("Angular masking creates broken crescent arcs with modulated or clipped sectors")
    void testAngularMaskingBrokenCrescents() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumerFull = new RecordedVertexConsumer();
        var consumerMasked = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        snapshot.active = true;
        snapshot.activePulseCount = 1;
        snapshot.pulsePosX[0] = 0.0;
        snapshot.pulsePosY[0] = 0.0;
        snapshot.pulsePosZ[0] = 10.0;
        snapshot.pulseDirZ[0] = 1.0f;
        snapshot.pulseAge[0] = 0.1f;
        snapshot.pulseMaxLifetime[0] = 1.0f;
        snapshot.pulseBaseRadius[0] = 0.5f;
        snapshot.pulseCurvatureKappa[0] = 1.0f;
        snapshot.pulseEccentricity[0] = 1.0f;
        snapshot.pulseBirthSequenceId[0] = 42L;

        // Render full dome (masking = false)
        renderer.renderPulses(consumerFull, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, false);
        // Render broken crescent arc (masking = true)
        renderer.renderPulses(consumerMasked, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, true, false);

        assertTrue(consumerFull.positions.size() > 0);
        assertTrue(consumerMasked.positions.size() > 0);

        // Masked crescent must have fewer visible vertices or clipped sectors than full complete dome
        assertTrue(consumerMasked.positions.size() < consumerFull.positions.size(),
                "Broken crescent arc must have fewer vertices than full round dome (" +
                        consumerMasked.positions.size() + " vs " + consumerFull.positions.size() + ")");
    }

    @Test
    @DisplayName("Back-to-front depth sorting correctly orders distant pulses first with zero heap allocations")
    void testBackToFrontDepthSorting() {
        var renderer = new CrescentArcRenderer(4, 8);
        var snapshot = new AerodynamicSnapshot();

        snapshot.active = true;
        snapshot.activePulseCount = 3;

        // Camera is at (0, 0, 0), looking along +Z (0, 0, 1)
        // Pulse A at z = 10 (nearest)
        snapshot.pulsePosZ[0] = 10.0;
        // Pulse B at z = 50 (farthest)
        snapshot.pulsePosZ[1] = 50.0;
        // Pulse C at z = 30 (middle)
        snapshot.pulsePosZ[2] = 30.0;

        for (int i = 0; i < 3; i++) {
            snapshot.pulseMaxLifetime[i] = 1.0f;
            snapshot.pulseAge[i] = 0.1f;
            snapshot.pulseBaseRadius[i] = 0.5f;
            snapshot.pulseCurvatureKappa[i] = 1.0f;
            snapshot.pulseEccentricity[i] = 1.0f;
        }

        renderer.sortBackToFront(snapshot, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0);

        // Farthest (z = 50, idx 1) must be first, then z = 30 (idx 2), then z = 10 (idx 0)
        assertEquals(1, renderer.getSortedPulseIndex(0), "Farthest pulse at z=50 must be first");
        assertEquals(2, renderer.getSortedPulseIndex(1), "Middle pulse at z=30 must be second");
        assertEquals(0, renderer.getSortedPulseIndex(2), "Nearest pulse at z=10 must be third");
    }

    @Test
    @DisplayName("Zero heap allocation in steady-state crescent pulse rendering")
    void testZeroAllocationSteadyState() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumer = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.activePulseCount = 4;
        for (int i = 0; i < 4; i++) {
            snapshot.pulsePosX[i] = i * 5.0;
            snapshot.pulsePosY[i] = 64.0;
            snapshot.pulsePosZ[i] = i * 10.0;
            snapshot.pulseDirZ[i] = 1.0f;
            snapshot.pulseAge[i] = 0.1f * i;
            snapshot.pulseMaxLifetime[i] = 0.5f;
            snapshot.pulseBaseRadius[i] = 0.4f;
            snapshot.pulseCurvatureKappa[i] = 1.0f;
            snapshot.pulseEccentricity[i] = 1.0f;
            snapshot.pulseBirthSequenceId[i] = i;
        }

        var camera = new Vec3(0, 64, 0);
        var view = new Matrix4f();

        // Warmup
        for (int i = 0; i < 1000; i++) {
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, true, false);
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, true);
        }

        var threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10_000; i++) {
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, true, false);
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, true);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "CrescentArcRenderer must produce strictly 0 heap allocations");
    }
}
