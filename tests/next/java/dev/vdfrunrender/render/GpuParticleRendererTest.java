package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model.ColorGradient;
import dev.archetype.vfx.core.Model.GpuParticleGeometry;
import dev.archetype.vfx.core.Model.Interpolation;
import dev.archetype.vfx.core.Model.ParticleFacing;
import dev.archetype.vfx.core.Model.ParticleSilhouette;
import dev.archetype.vfx.core.Model.ParticleSpawnShape;
import dev.archetype.vfx.core.Model.ScalarCurve;
import dev.archetype.vfx.core.Model.ScalarKey;
import dev.archetype.vfx.core.Model.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated unit test suite for GpuParticleRenderer (Phase 2).
 * Verifies:
 * 1. Double-precision camera-relative positioning at World 30M coordinates.
 * 2. Inter-snapshot linear interpolation across rebase origins in double.
 * 3. Quad (4 vertices) vs real Wireframe (8 vertices) topology and vertex cost contract.
 * 4. Color, opacity, tinting, clamping, and optional LUT curve evaluation.
 * 5. Strict skipping of non-visible (alpha <= 0, size <= 0) and quality-culled particles.
 * 6. Particle rotation around camera normal.
 * 7. Signed and non-uniform scale handling.
 */
class GpuParticleRendererTest {

    private static final float EPSILON = 1e-5f;

    private static final class TestVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();
        final List<float[]> uvs = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            if (matrix != null) {
                org.joml.Vector4f v = matrix.transform(new org.joml.Vector4f(x, y, z, 1.0f));
                positions.add(new float[]{v.x(), v.y(), v.z()});
            } else {
                positions.add(new float[]{x, y, z});
            }
            return this;
        }

        double center(int quad) {
            double sum = 0;
            for (int i = 0; i < 4; i++) sum += positions.get(quad * 4 + i)[0];
            return sum / 4.0;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            uvs.add(new float[]{u, v});
            return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void testCameraRelativeAtWorld30M() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 10.0f;
        pool.posY[0] = 0.0f;
        pool.posZ[0] = 0.0f;
        pool.previousPosX[0] = 10.0f;
        pool.previousPosY[0] = 0.0f;
        pool.previousPosZ[0] = 0.0f;
        pool.size[0] = 2.0f; // hs = 1.0
        pool.colorR[0] = 1.0f;
        pool.colorG[0] = 1.0f;
        pool.colorB[0] = 1.0f;
        pool.colorA[0] = 1.0f;

        // Anchor at 30,000,000; Camera at 30,000,100
        double originX = 30_000_000.0, originY = 100.0, originZ = 50.0;
        net.minecraft.world.phys.Vec3 camera = new net.minecraft.world.phys.Vec3(30_000_100.0, 100.0, 50.0);
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1}; // Right=(1,0,0), Up=(0,1,0)

        TestVertexConsumer consumer = new TestVertexConsumer();
        int submitted = renderer.submit(
                consumer, pool,
                originX, originY, originZ,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                cameraBasis, camera, null,
                null, false
        );

        assertEquals(4, submitted, "1 quad must produce 4 vertices");
        assertEquals(4, consumer.positions.size());

        // Camera-relative center: (30_000_000 - 30_000_100) + 10.0 = -90.0m
        // hs = 0.5 * 2.0 * 1.0 = 1.0m
        // Corner 0: bottom-left  (-90 - 1, 0 - 1, 0) = (-91, -1, 0)
        // Corner 1: bottom-right (-90 + 1, 0 - 1, 0) = (-89, -1, 0)
        // Corner 2: top-right    (-90 + 1, 0 + 1, 0) = (-89,  1, 0)
        // Corner 3: top-left     (-90 - 1, 0 + 1, 0) = (-91,  1, 0)
        assertArrayEquals(new float[]{-91.0f, -1.0f, 0.0f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{-89.0f, -1.0f, 0.0f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{-89.0f,  1.0f, 0.0f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{-91.0f,  1.0f, 0.0f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testInterpolationAcrossRebaseInDouble() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();

        // Previous anchor origin at 30,000,000.0
        // Current anchor origin at 30,001,050.0 (emitter moved +1050m and triggered rebase)
        double originPrevX = 30_000_000.0, originPrevY = 100.0, originPrevZ = 0.0;
        double originCurrX = 30_001_050.0, originCurrY = 100.0, originCurrZ = 0.0;

        // Separate pre-rebase and post-rebase snapshots:
        // prev snapshot: particle at world 30,000,002.0 -> relative pos in originPrev = 2.0
        var prev = new GpuParticleBuffer(1);
        prev.aliveCount = 1;
        prev.posX[0] = 2.0f;
        prev.previousPosX[0] = 2.0f;
        prev.size[0] = 2.0f; // hs = 1.0
        prev.colorR[0] = 1.0f;
        prev.colorG[0] = 1.0f;
        prev.colorB[0] = 1.0f;
        prev.colorA[0] = 1.0f;
        prev.spawnIndices[0] = 1L;
        prev.phaseVisits[0] = 1L;

        // curr snapshot: particle moved +10m to world 30,000,012.0 -> relative pos in originCurr = 30,000,012 - 30,001,050 = -1038.0
        var curr = new GpuParticleBuffer(1);
        curr.aliveCount = 1;
        curr.posX[0] = -1038.0f;
        curr.previousPosX[0] = -1048.0f; // Core rebased previous position into originCurr frame (-1048 + 30,001,050 = 30,000,002)
        curr.size[0] = 2.0f;
        curr.colorR[0] = 1.0f;
        curr.colorG[0] = 1.0f;
        curr.colorB[0] = 1.0f;
        curr.colorA[0] = 1.0f;
        curr.spawnIndices[0] = 1L;
        curr.phaseVisits[0] = 1L;

        // Camera at 30,000,500.0
        net.minecraft.world.phys.Vec3 camera = new net.minecraft.world.phys.Vec3(30_000_500.0, 100.0, 0.0);
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // Expected camera-relative positions in double:
        // prevCamX = (30,000,000.0 - 30,000,500.0) + 2.0 = -500.0 + 2.0 = -498.0
        // currCamX = (30,001,050.0 - 30,000,500.0) - 1038.0 = 550.0 - 1038.0 = -488.0

        // Test alpha = 0.0 -> center = -498.0
        {
            TestVertexConsumer c0 = new TestVertexConsumer();
            renderer.submit(c0, prev, originPrevX, originPrevY, originPrevZ,
                    curr, originCurrX, originCurrY, originCurrZ,
                    null, 0.0f,
                    1.0, 1.0, 1.0,
                    1.0f, 1.0f, 1.0f, 1.0f,
                    0.0f, 0.0f, 1.0f, 1.0f,
                    cameraBasis, camera, null, null, false);
            assertEquals(-499.0f, c0.positions.get(0)[0], EPSILON); // c0.x = center - 1
            assertEquals(-497.0f, c0.positions.get(1)[0], EPSILON); // c1.x = center + 1
        }

        // Test alpha = 0.5 -> center = -493.0
        {
            TestVertexConsumer cHalf = new TestVertexConsumer();
            renderer.submit(cHalf, prev, originPrevX, originPrevY, originPrevZ,
                    curr, originCurrX, originCurrY, originCurrZ,
                    null, 0.5f,
                    1.0, 1.0, 1.0,
                    1.0f, 1.0f, 1.0f, 1.0f,
                    0.0f, 0.0f, 1.0f, 1.0f,
                    cameraBasis, camera, null, null, false);
            assertEquals(-494.0f, cHalf.positions.get(0)[0], EPSILON); // c0.x = center - 1 = -493 - 1
            assertEquals(-492.0f, cHalf.positions.get(1)[0], EPSILON); // c1.x = center + 1 = -493 + 1
        }

        // Test alpha = 1.0 -> center = -488.0
        {
            TestVertexConsumer c1 = new TestVertexConsumer();
            renderer.submit(c1, prev, originPrevX, originPrevY, originPrevZ,
                    curr, originCurrX, originCurrY, originCurrZ,
                    null, 1.0f,
                    1.0, 1.0, 1.0,
                    1.0f, 1.0f, 1.0f, 1.0f,
                    0.0f, 0.0f, 1.0f, 1.0f,
                    cameraBasis, camera, null, null, false);
            assertEquals(-489.0f, c1.positions.get(0)[0], EPSILON); // c0.x = center - 1 = -488 - 1
            assertEquals(-487.0f, c1.positions.get(1)[0], EPSILON); // c1.x = center + 1 = -488 + 1
        }
    }

    @Test
    void testQuadAndWireTopology() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(2);
        pool.aliveCount = 2;
        for (int i = 0; i < 2; i++) {
            pool.posX[i] = i * 5.0f;
            pool.previousPosX[i] = i * 5.0f;
            pool.size[i] = 1.0f;
            pool.colorR[i] = 1.0f;
            pool.colorG[i] = 1.0f;
            pool.colorB[i] = 1.0f;
            pool.colorA[i] = 1.0f;
        }

        net.minecraft.world.phys.Vec3 camera = net.minecraft.world.phys.Vec3.ZERO;
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // 1. Quad mode: 2 particles -> 8 vertices (4 per quad)
        TestVertexConsumer quadConsumer = new TestVertexConsumer();
        int quadSubmitted = renderer.submit(
                quadConsumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                cameraBasis, camera, null, null, false
        );
        assertEquals(8, quadSubmitted);
        assertEquals(8, quadConsumer.positions.size());
        assertEquals(GpuParticleRenderer.vertexCost(2, false), quadSubmitted);

        // Verify UVs for quad mode:
        // c0: (u0, v1) = (0, 1)
        // c1: (u1, v1) = (1, 1)
        // c2: (u1, v0) = (1, 0)
        // c3: (u0, v0) = (0, 0)
        assertArrayEquals(new float[]{0.0f, 1.0f}, quadConsumer.uvs.get(0), EPSILON);
        assertArrayEquals(new float[]{1.0f, 1.0f}, quadConsumer.uvs.get(1), EPSILON);
        assertArrayEquals(new float[]{1.0f, 0.0f}, quadConsumer.uvs.get(2), EPSILON);
        assertArrayEquals(new float[]{0.0f, 0.0f}, quadConsumer.uvs.get(3), EPSILON);

        // 2. Wire mode: 2 particles -> 16 vertices (8 per particle, 4 edges * 2)
        TestVertexConsumer wireConsumer = new TestVertexConsumer();
        int wireSubmitted = renderer.submit(
                wireConsumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                cameraBasis, camera, null, null, true
        );
        assertEquals(16, wireSubmitted);
        assertEquals(16, wireConsumer.positions.size());
        assertEquals(GpuParticleRenderer.vertexCost(2, true), wireSubmitted);

        // Verify real edge connectivity in wire mode for particle 0:
        // Edge 0: c0 -> c1
        // Edge 1: c1 -> c2
        // Edge 2: c2 -> c3
        // Edge 3: c3 -> c0
        float[] c0 = wireConsumer.positions.get(0);
        float[] c1_from_edge0 = wireConsumer.positions.get(1);
        float[] c1_from_edge1 = wireConsumer.positions.get(2);
        float[] c2_from_edge1 = wireConsumer.positions.get(3);
        float[] c2_from_edge2 = wireConsumer.positions.get(4);
        float[] c3_from_edge2 = wireConsumer.positions.get(5);
        float[] c3_from_edge3 = wireConsumer.positions.get(6);
        float[] c0_from_edge3 = wireConsumer.positions.get(7);

        assertArrayEquals(c1_from_edge0, c1_from_edge1, EPSILON);
        assertArrayEquals(c2_from_edge1, c2_from_edge2, EPSILON);
        assertArrayEquals(c3_from_edge2, c3_from_edge3, EPSILON);
        assertArrayEquals(c0, c0_from_edge3, EPSILON);
    }

    @Test
    void testColorOpacityAndTinting() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 0.0f;
        pool.previousPosX[0] = 0.0f;
        pool.size[0] = 1.0f;
        pool.colorR[0] = 0.8f;
        pool.colorG[0] = 0.6f;
        pool.colorB[0] = 0.4f;
        pool.colorA[0] = 0.9f;

        TestVertexConsumer consumer = new TestVertexConsumer();
        renderer.submit(
                consumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                0.5f, 0.5f, 0.5f, 0.5f, // Tint 50%
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                null, false
        );

        assertEquals(4, consumer.colors.size());
        for (float[] c : consumer.colors) {
            // Expected: (0.8*0.5, 0.6*0.5, 0.4*0.5, 0.9*0.5) = (0.4, 0.3, 0.2, 0.45)
            assertEquals(0.40f, c[0], EPSILON);
            assertEquals(0.30f, c[1], EPSILON);
            assertEquals(0.20f, c[2], EPSILON);
            assertEquals(0.45f, c[3], EPSILON);
        }
    }

    @Test
    void testLutCurveEvaluationFromSpec() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 0.0f;
        pool.previousPosX[0] = 0.0f;
        pool.previousAge[0] = 0.0f;
        pool.age[0] = 1.0f;
        pool.lifetime[0] = 2.0f; // at age 0.5 (alpha=0.5), normalized age = 0.5 / 2.0 = 0.25
        pool.baseSize[0] = 2.0f;
        pool.baseAlpha[0] = 1.0f;

        // Curve that doubles size at t=0.25: sample(0.25) = 2.0
        // Curve that fades opacity to 0.75 at t=0.25
        ScalarCurve sizeCurve = new ScalarCurve(List.of(new ScalarKey(0.0, 1.0), new ScalarKey(1.0, 5.0)), Interpolation.LINEAR, null);
        ScalarCurve opacityCurve = new ScalarCurve(List.of(new ScalarKey(0.0, 1.0), new ScalarKey(1.0, 0.0)), Interpolation.LINEAR, null);

        GpuParticleGeometry spec = new GpuParticleGeometry(
                64, ParticleSpawnShape.POINT, ParticleFacing.CAMERA,
                2.0, 2.0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, 0.0,
                0.0, 0.0, 0.0, sizeCurve, opacityCurve, null, 1L,
                ParticleSilhouette.TEXTURE, null, null, null, null, null, List.of()
        );

        TestVertexConsumer consumer = new TestVertexConsumer();
        renderer.submit(
                consumer, pool, spec,
                0.0, 0.0, 0.0,
                0.0, 0.0, 0.0,
                0.5f, // alpha = 0.5 -> renderAge = 0.5
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                null, false
        );

        assertEquals(4, consumer.positions.size());
        // Evaluated size = baseSize (2.0) * sizeCurve(0.25) (2.0) = 4.0 -> hs = 2.0
        // Corner 0: (-2, -2, 0), Corner 1: (2, -2, 0)
        assertEquals(-2.0f, consumer.positions.get(0)[0], EPSILON);
        assertEquals(2.0f, consumer.positions.get(1)[0], EPSILON);

        // Evaluated alpha = baseAlpha (1.0) * opacityCurve(0.25) (0.75) = 0.75
        assertEquals(0.75f, consumer.colors.get(0)[3], EPSILON);
    }

    @Test
    void testSkipZeroOpacityAndCulledParticles() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(5);
        pool.aliveCount = 5;

        // Particle 0: Normal visible
        pool.size[0] = 1.0f;
        pool.colorA[0] = 0.8f;

        // Particle 1: Zero opacity
        pool.size[1] = 1.0f;
        pool.colorA[1] = 0.0f;

        // Particle 2: Negative opacity
        pool.size[2] = 1.0f;
        pool.colorA[2] = -0.5f;

        // Particle 3: Zero size
        pool.size[3] = 0.0f;
        pool.colorA[3] = 1.0f;

        // Particle 4: Positive opacity and size, but culled by predicate
        pool.size[4] = 1.0f;
        pool.colorA[4] = 1.0f;

        TestVertexConsumer consumer = new TestVertexConsumer();
        int submitted = renderer.submit(
                consumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                index -> index != 4, // Cull particle 4
                false
        );

        // Exactly 1 particle (index 0) must be submitted -> 4 vertices
        assertEquals(4, submitted, "Only particle 0 should be submitted");
        assertEquals(4, consumer.positions.size());

        // Test the same in wire mode -> 8 vertices
        TestVertexConsumer wireConsumer = new TestVertexConsumer();
        int wireSubmitted = renderer.submit(
                wireConsumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                index -> index != 4,
                true
        );
        assertEquals(8, wireSubmitted, "Only particle 0 should be submitted in wire mode");
        assertEquals(8, wireConsumer.positions.size());
    }

    @Test
    void testParticleRotationAroundCameraNormal() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 0.0f;
        pool.posY[0] = 0.0f;
        pool.posZ[0] = 0.0f;
        pool.previousPosX[0] = 0.0f;
        pool.previousPosY[0] = 0.0f;
        pool.previousPosZ[0] = 0.0f;
        pool.size[0] = 2.0f; // hs = 1.0
        pool.colorA[0] = 1.0f;
        // Rotation = 90 degrees (pi/2)
        pool.rotation[0] = (float) (Math.PI / 2.0);

        // Camera basis: Right = (1, 0, 0), Up = (0, 1, 0)
        // With 90 deg rotation around +Z (camera normal):
        // Rotated Right = Right * cos(90) + Up * sin(90) = (0, 1, 0)
        // Rotated Up    = Up * cos(90) - Right * sin(90) = (-1, 0, 0)
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        TestVertexConsumer consumer = new TestVertexConsumer();
        renderer.submit(
                consumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                cameraBasis, net.minecraft.world.phys.Vec3.ZERO, null,
                null, false
        );

        assertEquals(4, consumer.positions.size());
        // Corner 0: -hs * rotRight - hs * rotUp = -(0, 1, 0) - (-1, 0, 0) = (1, -1, 0)
        // Corner 1: +hs * rotRight - hs * rotUp = +(0, 1, 0) - (-1, 0, 0) = (1,  1, 0)
        // Corner 2: +hs * rotRight + hs * rotUp = +(0, 1, 0) + (-1, 0, 0) = (-1, 1, 0)
        // Corner 3: -hs * rotRight + hs * rotUp = -(0, 1, 0) + (-1, 0, 0) = (-1, -1, 0)
        assertArrayEquals(new float[]{1.0f, -1.0f, 0.0f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{1.0f,  1.0f, 0.0f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{-1.0f, 1.0f, 0.0f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{-1.0f, -1.0f, 0.0f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testSignedAndNonUniformScale() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        GpuParticleBuffer pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 0.0f;
        pool.previousPosX[0] = 0.0f;
        pool.size[0] = 1.0f;
        pool.colorA[0] = 1.0f;

        // Non-uniform scale with negative component: (-3.0, 2.0, 1.0)
        // scaleMax = max(|-3|, |2|, |1|) = 3.0 -> hs = 0.5 * 1.0 * 3.0 = 1.5
        TestVertexConsumer consumer = new TestVertexConsumer();
        renderer.submit(
                consumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                -3.0, 2.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                null, false
        );

        assertEquals(4, consumer.positions.size());
        // Corner 0: (-1.5, -1.5, 0)
        // Corner 1: ( 1.5, -1.5, 0)
        // Corner 2: ( 1.5,  1.5, 0)
        // Corner 3: (-1.5,  1.5, 0)
        assertArrayEquals(new float[]{-1.5f, -1.5f, 0.0f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{ 1.5f, -1.5f, 0.0f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{ 1.5f,  1.5f, 0.0f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{-1.5f,  1.5f, 0.0f}, consumer.positions.get(3), EPSILON);

        // Collapsed scale (0, 0, 0) emits 0 vertices
        TestVertexConsumer zeroConsumer = new TestVertexConsumer();
        int zeroSubmitted = renderer.submit(
                zeroConsumer, pool,
                0.0, 0.0, 0.0,
                0.0f,
                0.0, 0.0, 0.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                net.minecraft.world.phys.Vec3.ZERO, null,
                null, false
        );
        assertEquals(0, zeroSubmitted);
        assertEquals(0, zeroConsumer.positions.size());
    }

    @Test
    void testSwapBackParticleMatchingByIdentity() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var prev = new GpuParticleBuffer(2);
        prev.spawn(0.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 1L, 0);
        prev.spawn(100.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 2L, 2L, 0);

        var curr = new GpuParticleBuffer(2);
        curr.copyFrom(prev);
        curr.remove(0); // Removes particle at slot 0 (id=1); swap-back moves particle id=2 from slot 1 to slot 0

        assertEquals(2L, curr.spawnIndices[0], "Particle B (id=2) was swapped back into slot 0");

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        renderer.submit(consumer, prev, 0, 0, 0, curr, 0, 0, 0, null, 0.5f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        // Particle B in curr (id=2, x=100) must match particle B in prev (id=2 at slot 1, x=100)
        // Lerp(100, 100, 0.5) = 100, NOT lerp(0, 100, 0.5) = 50
        assertEquals(100.0, consumer.center(0), 1e-4, "Particle B must interpolate using its own previous data (x=100), not slot 0's old particle");
    }

    @Test
    void testNewBirthParticleFallbackToOwnPrevious() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var prev = new GpuParticleBuffer(2);
        prev.spawn(0.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 1L, 0);

        var curr = new GpuParticleBuffer(2);
        curr.copyFrom(prev);
        curr.spawn(200.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 3L, 3L, 0);

        assertEquals(3L, curr.spawnIndices[1], "Particle at slot 1 is newly born");
        assertEquals(200.0f, curr.previousPosX[1], "Newly spawned particle has own previous position equal to spawn pos");

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        renderer.submit(consumer, prev, 0, 0, 0, curr, 0, 0, 0, null, 0.5f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        // Particle at slot 1 was born in curr (id=3); it does not exist in prev.
        // It must fallback to its own previous position (200), yielding center 200, NOT slot 1's stale/uninitialized data in prev
        assertEquals(200.0, consumer.center(1), 1e-4, "Newly born particle must fallback to own previous position (200)");
    }

    @Test
    void testSinglePoolRebasePreservesWorldOrigin() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var pool = new GpuParticleBuffer(1);
        pool.spawn(0.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 1L, 0);

        // Simulate Core rebase: emitter moved from origin 0 to origin 1050
        // Core rebase updates both posX and previousPosX by -dx (-1050)
        double oldOrigin = 0.0;
        double newOrigin = 1050.0;
        double dx = newOrigin - oldOrigin;
        pool.posX[0] = (float) ((double) pool.posX[0] - dx); // -1050
        pool.previousPosX[0] = (float) ((double) pool.previousPosX[0] - dx); // -1050

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        // Single pool overload with oldOrigin and newOrigin at alpha=0
        renderer.submit(consumer, pool, oldOrigin, 0, 0, newOrigin, 0, 0, 0.0f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        // Expected previous world position is 0.0 (oldOrigin 0 + original pos 0),
        // NOT -1050 (which would happen if previousPosX was mistakenly evaluated against oldOrigin).
        assertEquals(0.0, consumer.center(0), 1e-4, "Previous world position after Core rebase must be 0.0");
    }

    @Test
    void testNonIdentityViewMatrixAndFractionalWorld30M() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var pool = new GpuParticleBuffer(1);
        pool.aliveCount = 1;
        pool.posX[0] = 1.75f;
        pool.posY[0] = 0.0f;
        pool.posZ[0] = 0.0f;
        pool.previousPosX[0] = 1.75f;
        pool.previousPosY[0] = 0.0f;
        pool.previousPosZ[0] = 0.0f;
        pool.size[0] = 2.0f; // hs = 1.0
        pool.colorA[0] = 1.0f;

        // Emitter at 30M with fractional coordinates:
        double originX = 30_000_123.45678;
        double originY = 100.5;
        double originZ = 200.25;

        // Camera at 30M with fractional coordinates:
        // deltaOriginX = 30_000_123.45678 - 30_000_100.20678 = 23.25
        net.minecraft.world.phys.Vec3 camera = new net.minecraft.world.phys.Vec3(30_000_100.20678, 100.5, 200.25);

        // Camera-relative center before view matrix: 23.25 + 1.75 = 25.0
        // View matrix: Translate by (10.0, -5.0, 2.5)
        Matrix4f view = new Matrix4f().translation(10.0f, -5.0f, 2.5f);

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(consumer, pool, originX, originY, originZ, 0.0f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f,
                basis, camera, view, null, false);

        assertEquals(4, consumer.positions.size());

        // Transformed center: 25.0 + 10.0 = 35.0 on X, -5.0 on Y, 2.5 on Z.
        // With hs = 1.0:
        // Corner 0: (35 - 1, -5 - 1, 2.5) = (34, -6, 2.5)
        // Corner 1: (35 + 1, -5 - 1, 2.5) = (36, -6, 2.5)
        // Corner 2: (35 + 1, -5 + 1, 2.5) = (36, -4, 2.5)
        // Corner 3: (35 - 1, -5 + 1, 2.5) = (34, -4, 2.5)
        assertArrayEquals(new float[]{34.0f, -6.0f, 2.5f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{36.0f, -6.0f, 2.5f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{36.0f, -4.0f, 2.5f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{34.0f, -4.0f, 2.5f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testWorkloadCounterWith4096NewParticles() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        final int n = 4096;
        var prev = new GpuParticleBuffer(n);
        var curr = new GpuParticleBuffer(n);

        for (int i = 0; i < n; i++) {
            // prev has particles 0..4095: seed=1L, spawnIndex=(long)i, phaseVisit=1L
            prev.spawn(10.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, (long) i, 1L);
            // curr has all new particles: 4096..8191: seed=1L, spawnIndex=(long)(n+i), phaseVisit=1L
            curr.spawn(50.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, (long) (n + i), 1L);
        }

        assertEquals(n, prev.aliveCount);
        assertEquals(n, curr.aliveCount);

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.resetProbeCount();
        int submitted = renderer.submit(consumer, prev, 0, 0, 0, curr, 0, 0, 0, null, 0.5f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        assertEquals(n * 4, submitted, "All 4096 particles submitted as quads");
        long probes = renderer.lastProbeCount();

        // Previous linear search would do 4096 * 4096 = 16,777,216 comparisons.
        // With open-addressing hash table at 50% load factor, average probes per miss is ~2.5,
        // so 4096 misses should require around 10,000 probes (well below 20,000).
        assertTrue(probes > 0, "Probes must be tracked");
        assertTrue(probes < 20_000, "Probe count (" + probes + ") must be O(N), far below 16,777,216 O(N^2) comparisons");

        // Verify that newly born particles fell back to their own previous position (50.0) -> lerp(50, 50, 0.5) = 50.0
        assertEquals(50.0, consumer.center(0), 1e-4);
        assertEquals(50.0, consumer.center(n - 1), 1e-4);
    }

    @Test
    void testSlotPermutationsAndSwapBackMatching() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var prev = new GpuParticleBuffer(5);
        prev.spawn(100.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 10L, 1L);
        prev.spawn(200.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 20L, 1L);
        prev.spawn(300.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 30L, 1L);
        prev.spawn(400.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 40L, 1L);
        prev.spawn(500.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 50L, 1L);

        // Permute slots in curr: [50, 40, 10, 30, 20]
        var curr = new GpuParticleBuffer(5);
        curr.spawn(550.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 50L, 1L);
        curr.spawn(440.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 40L, 1L);
        curr.spawn(110.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 10L, 1L);
        curr.spawn(330.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 30L, 1L);
        curr.spawn(220.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 20L, 1L);

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // Lerp factor = 0.5:
        // Slot 0 (id 50): prev x=500, curr x=550 -> lerp = 525
        // Slot 1 (id 40): prev x=400, curr x=440 -> lerp = 420
        // Slot 2 (id 10): prev x=100, curr x=110 -> lerp = 105
        // Slot 3 (id 30): prev x=300, curr x=330 -> lerp = 315
        // Slot 4 (id 20): prev x=200, curr x=220 -> lerp = 210
        renderer.submit(consumer, prev, 0, 0, 0, curr, 0, 0, 0, null, 0.5f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        assertEquals(525.0, consumer.center(0), 1e-4, "Slot 0 (id 50) matched prev slot 4");
        assertEquals(420.0, consumer.center(1), 1e-4, "Slot 1 (id 40) matched prev slot 3");
        assertEquals(105.0, consumer.center(2), 1e-4, "Slot 2 (id 10) matched prev slot 0");
        assertEquals(315.0, consumer.center(3), 1e-4, "Slot 3 (id 30) matched prev slot 2");
        assertEquals(210.0, consumer.center(4), 1e-4, "Slot 4 (id 20) matched prev slot 1");
    }

    @Test
    void testSameSpawnIndexDifferentPhaseVisitNoMatch() {
        GpuParticleRenderer renderer = new GpuParticleRenderer();
        var prev = new GpuParticleBuffer(1);
        prev.spawn(100.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 42L, 1L);

        var curr = new GpuParticleBuffer(1);
        // Same spawnIndex 42L, but DIFFERENT phaseVisit 2L!
        curr.spawn(500.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 42L, 2L);

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] basis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(consumer, prev, 0, 0, 0, curr, 0, 0, 0, null, 0.5f,
                1.0, 1.0, 1.0, 1.0f, 1.0f, 1.0f, 1.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                basis, net.minecraft.world.phys.Vec3.ZERO, null, null, false);

        // (42, 2) must NOT match (42, 1). It must fallback to its own previous position (500),
        // resulting in lerp(500, 500, 0.5) = 500.0, NOT lerp(100, 500, 0.5) = 300.0.
        assertEquals(500.0, consumer.center(0), 1e-4,
                "Particle with same spawnIndex but different phaseVisit must not match across snapshots");
    }

    @Test
    void testParticleFrameIndexAdapterParity() {
        var pool = new GpuParticleBuffer(10);
        pool.spawn(10.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 100L, 1L);
        pool.spawn(20.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 101L, 1L);
        pool.spawn(30.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 102L, 2L); // same spawn base, visit 2
        pool.spawn(40.0f, 0, 0, 0, 0, 0, 10, 1, 1, 1, 1, 1, 1, 1L, 103L, 1L);

        GpuParticleRenderer.ParticleIdentityIndex identityIndex = new GpuParticleRenderer.ParticleIdentityIndex(16);
        identityIndex.rebuild(pool);

        GpuParticleRenderer.GpuParticleFrameAdapter adapter = new GpuParticleRenderer.GpuParticleFrameAdapter(16);
        adapter.rebuild(pool, "test_gpu");

        // 1. Matches
        assertEquals(0, identityIndex.find(100L, 1L));
        assertEquals(0, adapter.find("test_gpu", 100L, 1L));

        assertEquals(1, identityIndex.find(101L, 1L));
        assertEquals(1, adapter.find("test_gpu", 101L, 1L));

        assertEquals(2, identityIndex.find(102L, 2L));
        assertEquals(2, adapter.find("test_gpu", 102L, 2L));

        assertEquals(3, identityIndex.find(103L, 1L));
        assertEquals(3, adapter.find("test_gpu", 103L, 1L));

        // 2. Different visit (non-match)
        assertEquals(-1, identityIndex.find(102L, 1L));
        assertEquals(-1, adapter.find("test_gpu", 102L, 1L));

        // 3. Unknown spawn
        assertEquals(-1, identityIndex.find(999L, 1L));
        assertEquals(-1, adapter.find("test_gpu", 999L, 1L));

        // 4. Component distinction in ParticleFrameIndex
        assertEquals(-1, adapter.find("other_component", 100L, 1L));
    }
}
