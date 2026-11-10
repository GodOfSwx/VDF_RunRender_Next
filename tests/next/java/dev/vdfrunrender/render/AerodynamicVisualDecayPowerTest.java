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

/**
 * Task 5 Test Suite: Visual decayPower in Shader Submission.
 * Enforces:
 * 1. Subtle realistic preset exhibits quadratic alpha decay (decayPower = 2.0).
 * 2. Heavy kinetic / legacy preset exhibits linear alpha decay (decayPower = 1.0).
 * 3. Anime stylized preset exhibits sub-linear / persistent alpha decay (decayPower = 0.5).
 * 4. Zero heap allocations during steady-state decay evaluation in hot-path rendering.
 */
class AerodynamicVisualDecayPowerTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            colors.clear();
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static AerodynamicSnapshot createPulseSnapshot(float relAge, float decayPower) {
        var s = new AerodynamicSnapshot();
        s.active = true;
        s.activePulseCount = 1;
        s.pulsePosX[0] = 0.0;
        s.pulsePosY[0] = 0.0;
        s.pulsePosZ[0] = 0.0;
        s.pulseDirX[0] = 0.0f;
        s.pulseDirY[0] = 0.0f;
        s.pulseDirZ[0] = 1.0f;
        s.pulseAge[0] = relAge;
        s.pulseMaxLifetime[0] = 1.0f;
        s.pulseBaseRadius[0] = 0.5f;
        s.pulseCurvatureKappa[0] = 1.0f;
        s.pulseEccentricity[0] = 1.0f;
        s.pulseMach[0] = 2.0f;
        s.pulseShockRegime[0] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        s.visualDecayPower = decayPower;
        s.visualRimBrightness = 1.0f;
        s.visualEdgeSharpness = 1.0f;
        s.visualScaleRadius = 1.0;
        s.visualScaleLength = 1.0;
        return s;
    }

    private static float getPeakAlpha(List<float[]> colors) {
        float peak = 0.0f;
        for (float[] c : colors) {
            if (c[3] > peak) {
                peak = c[3];
            }
        }
        return peak;
    }

    @Test
    @DisplayName("Subtle realistic decay: decayPower = 2.0 produces quadratic decay (1 - t)^2 = 0.25 at t=0.5")
    void testSubtleRealisticDecayCurve() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumer = new RecordedVertexConsumer();
        var snapshot = createPulseSnapshot(0.5f, 2.0f);

        renderer.renderPulses(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, false, 8, 16);
        assertFalse(consumer.colors.isEmpty());
        float peakAlpha = getPeakAlpha(consumer.colors);
        assertEquals(0.25f, peakAlpha, 0.02f, "decayPower = 2.0 at relAge=0.5 must yield ~0.25 alpha");
    }

    @Test
    @DisplayName("Heavy kinetic decay: decayPower = 1.0 produces linear decay (1 - t)^1 = 0.50 at t=0.5")
    void testHeavyKineticDecayCurve() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumer = new RecordedVertexConsumer();
        var snapshot = createPulseSnapshot(0.5f, 1.0f);

        renderer.renderPulses(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, false, 8, 16);
        assertFalse(consumer.colors.isEmpty());
        float peakAlpha = getPeakAlpha(consumer.colors);
        assertEquals(0.50f, peakAlpha, 0.02f, "decayPower = 1.0 at relAge=0.5 must yield ~0.50 alpha");
    }

    @Test
    @DisplayName("Anime stylized decay: decayPower = 0.5 produces sub-linear persistent decay (1 - t)^0.5 ≈ 0.707 at t=0.5")
    void testAnimeStylizedDecayCurve() {
        var renderer = new CrescentArcRenderer(8, 16);
        var consumer = new RecordedVertexConsumer();
        var snapshot = createPulseSnapshot(0.5f, 0.5f);

        renderer.renderPulses(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, false, 8, 16);
        assertFalse(consumer.colors.isEmpty());
        float peakAlpha = getPeakAlpha(consumer.colors);
        assertEquals(0.707f, peakAlpha, 0.02f, "decayPower = 0.5 at relAge=0.5 must yield ~0.707 alpha");
    }

    @Test
    @DisplayName("Zero heap allocation during steady-state decay evaluation in CrescentArcRenderer")
    void testZeroAllocationDecayEvaluation() {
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
        var snapshot = createPulseSnapshot(0.4f, 2.0f);
        var camera = Vec3.ZERO;
        var view = new Matrix4f();

        // Warmup to trigger and complete JIT C2 optimization
        for (int i = 0; i < 10_000; i++) {
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, false, 8, 16);
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, true, 8, 16);
        }

        var threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10_000; i++) {
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, false, 8, 16);
            renderer.renderPulses(consumer, snapshot, camera, view, 1.0f, false, true, 8, 16);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "CrescentArcRenderer must allocate 0 bytes during steady-state decay evaluation");
    }
}
