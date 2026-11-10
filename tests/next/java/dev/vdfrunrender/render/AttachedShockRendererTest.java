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

class AttachedShockRendererTest {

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
    @DisplayName("Subsonic extinction: M <= 1.0 or SUBSONIC regime emits exactly 0 vertices")
    void testSubsonicExtinction() {
        var renderer = new AttachedShockRenderer();
        var consumer = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        // Subsonic state
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 0.8;
        snapshot.regime = ShockRegime.SUBSONIC;
        snapshot.shockApexX = 10.0;
        snapshot.shockApexY = 5.0;
        snapshot.shockApexZ = 20.0;
        snapshot.shockDirX = 0.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 1.0f;

        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size(), "Subsonic projectile must emit exactly 0 vertices for attached shock");

        // Transonic / Mach 1.0
        snapshot.mach = 1.0;
        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size(), "Mach 1.0 must emit exactly 0 vertices");
    }

    @Test
    @DisplayName("Attached conical shock: when kappa = 0, renders straight conical generatrix instead of flat disk")
    void testAttachedConicalStraightGeneratrixWhenKappaZero() {
        var renderer = new AttachedShockRenderer();
        var consumer = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.2;
        snapshot.shockApexX = 0.0;
        snapshot.shockApexY = 0.0;
        snapshot.shockApexZ = 10.0;
        // Traveling along +Z (0, 0, 1)
        snapshot.shockDirX = 0.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 1.0f;
        snapshot.shockKappa = 0.0; // Strictly zero curvature (sharp tip)
        snapshot.shockWaveAngleBeta = Math.toRadians(30.0); // 30 deg half-angle

        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty(), "Attached conical shock must emit vertices");

        // Apex is at world z = 10. Base must flare rearward to smaller Z (e.g. z < 10)
        float maxZ = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        for (float[] p : consumer.positions) {
            maxZ = Math.max(maxZ, p[2]);
            minZ = Math.min(minZ, p[2]);
        }

        assertEquals(10.0f, maxZ, 1e-3f, "Apex must be at front (z = 10)");
        assertTrue(minZ < 9.9f, "Conical shock must have finite axial length rearward, not degenerate to flat disk (minZ=" + minZ + ")");

        // Check radial extent at base: r > 0
        float maxRadius = 0.0f;
        for (float[] p : consumer.positions) {
            float r = (float) Math.hypot(p[0], p[1]);
            maxRadius = Math.max(maxRadius, r);
        }
        assertTrue(maxRadius > 0.05f, "Cone must have non-zero radius, got: " + maxRadius);
    }

    @Test
    @DisplayName("Detached bow shock: apex is displaced forward along velocity by stand-off distance delta")
    void testDetachedBowShockStandOffDelta() {
        var renderer = new AttachedShockRenderer();
        var consumer = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        double projectileApexZ = 50.0;
        double standOffDelta = 0.35; // 0.35m stand-off distance

        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.5;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 0.5;
        snapshot.shockApexX = 0.0;
        snapshot.shockApexY = 0.0;
        snapshot.shockApexZ = projectileApexZ;
        // Traveling along +Z
        snapshot.shockDirX = 0.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 1.0f;
        snapshot.shockDetachmentDelta = standOffDelta;
        snapshot.shockKappa = 1.2;
        snapshot.shockEccentricity = 1.1;

        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty());

        float maxZ = Float.NEGATIVE_INFINITY;
        for (float[] p : consumer.positions) {
            maxZ = Math.max(maxZ, p[2]);
        }

        // Apex of detached bow shock must be at projectileApexZ + standOffDelta
        double expectedApexZ = projectileApexZ + standOffDelta;
        assertEquals((float) expectedApexZ, maxZ, 1e-3f,
                "Bow shock apex must be displaced forward by stand-off delta " + standOffDelta);
    }

    @Test
    @DisplayName("Wireframe mode emits line segments (6 vertices per triangle)")
    void testWireframeSubmission() {
        var renderer = new AttachedShockRenderer();
        var consumerSolid = new RecordedVertexConsumer();
        var consumerWire = new RecordedVertexConsumer();
        var snapshot = new AerodynamicSnapshot();

        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.2;
        snapshot.shockApexZ = 10.0;
        snapshot.shockDirZ = 1.0f;
        snapshot.shockWaveAngleBeta = Math.toRadians(25.0);

        renderer.renderShock(consumerSolid, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        renderer.renderShock(consumerWire, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, true);

        int solidVerts = consumerSolid.positions.size();
        int wireVerts = consumerWire.positions.size();

        assertTrue(solidVerts > 0);
        // Each solid triangle (3 verts) becomes 3 edges = 6 vertices in wireframe
        assertEquals(solidVerts * 2, wireVerts, "Wireframe must emit 6 vertices per triangle");
    }

    @Test
    @DisplayName("Zero heap allocation in steady-state shock rendering")
    void testZeroAllocationSteadyState() {
        var renderer = new AttachedShockRenderer();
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
        snapshot.projectileAlive = true;
        snapshot.mach = 2.2;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.25;
        snapshot.shockApexX = 100.0;
        snapshot.shockApexY = 64.0;
        snapshot.shockApexZ = 200.0;
        snapshot.shockDirX = 0.6f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 0.8f;
        snapshot.shockWaveAngleBeta = Math.toRadians(28.0);

        var camera = new Vec3(100.0, 64.0, 190.0);
        var view = new Matrix4f();

        // Warmup to trigger and complete JIT C2 optimization
        for (int i = 0; i < 10_000; i++) {
            renderer.renderShock(consumer, snapshot, camera, view, 1.0f, false);
            renderer.renderShock(consumer, snapshot, camera, view, 1.0f, true);
        }

        var threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10_000; i++) {
            renderer.renderShock(consumer, snapshot, camera, view, 1.0f, false);
            renderer.renderShock(consumer, snapshot, camera, view, 1.0f, true);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "AttachedShockRenderer must produce strictly 0 heap allocations");
    }
}
