package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.ElectricArcGenerator;
import dev.archetype.vfx.core.Model.ElectricArcDistribution;
import dev.archetype.vfx.core.Model.ElectricArcFieldGeometry;
import dev.archetype.vfx.core.playback.ElectricArcBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated unit test suite for ElectricArcFieldRenderer (Phase 2).
 * Verifies camera-facing polyline strips, dual-pass Core/Glow rendering,
 * Junction Pinning LOD policy, zero-alpha padding to guarantee submitted == reserved,
 * signed non-uniform scale, collinear camera fallback, and real wireframe edges.
 */
class ElectricArcFieldRendererTest {

    private static final float EPSILON = 1e-4f;

    private static final class TestVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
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

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void testOracle_CoordinatesColorWidth_GlowAndCore() {
        // Independent analytical oracle for dual-pass Core & Glow:
        // Segment along Y from A(0, 0, 0) to B(0, 10, 0).
        // Tangent T = (0, 1, 0).
        // Camera at (0, 5, 10) -> Midpoint M = (0, 5, 0) -> V = (0, 0, 10).
        // S = T x V = (10, 0, 0) -> normalized S = (1, 0, 0).
        // Width = 0.2, glowWidth = 2.0, coreRatio = 0.5.
        // W_glow = 0.2 * 2.0 = 0.4 -> halfW_glow = 0.2.
        // W_core = 0.2 * 0.5 = 0.1 -> halfW_core = 0.05.
        // Authored color = (0.2, 0.4, 0.8), opacity = 1.0, buffer.alpha = 1.0.

        ElectricArcBuffer buffer = new ElectricArcBuffer(2, 1);
        buffer.totalNodes = 2;
        buffer.totalStrips = 1;
        buffer.x[0] = 0.0; buffer.y[0] = 0.0; buffer.z[0] = 0.0;
        buffer.x[1] = 0.0; buffer.y[1] = 10.0; buffer.z[1] = 0.0;
        buffer.width[0] = 0.2; buffer.width[1] = 0.2;
        buffer.alpha[0] = 1.0; buffer.alpha[1] = 1.0;

        buffer.stripStartNode[0] = 0;
        buffer.stripNodeCount[0] = 2;
        buffer.isFork[0] = false;
        buffer.parentNodeIndex[0] = -1;

        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        TestVertexConsumer consumer = new TestVertexConsumer();
        Vec3 camera = new Vec3(0.0, 5.0, 10.0);
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                0.2f, 0.4f, 0.8f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                identity, camera, null,
                1, false
        );

        // 1 quad slot * 2 passes (Glow + Core) = 8 vertices
        assertEquals(8, consumer.positions.size(), "1 segment non-wire must produce 8 vertices (4 Glow + 4 Core)");

        // 1. Glow pass vertices (index 0..3):
        // Camera-relative origin: comp(0, 0, 0) - cam(0, 5, 10) = (0, -5, -10).
        // A in cam-rel: (0, -5, -10) + (0, 0, 0) = (0, -5, -10)
        // B in cam-rel: (0, -5, -10) + (0, 10, 0) = (0, 5, -10)
        // S = (1, 0, 0), halfW_glow = 0.2
        // g0 = A - S*0.2 = (-0.2, -5, -10)
        assertArrayEquals(new float[]{-0.2f, -5.0f, -10.0f}, consumer.positions.get(0), EPSILON);
        // g1 = A + S*0.2 = (0.2, -5, -10)
        assertArrayEquals(new float[]{0.2f, -5.0f, -10.0f}, consumer.positions.get(1), EPSILON);
        // g2 = B + S*0.2 = (0.2, 5, -10)
        assertArrayEquals(new float[]{0.2f, 5.0f, -10.0f}, consumer.positions.get(2), EPSILON);
        // g3 = B - S*0.2 = (-0.2, 5, -10)
        assertArrayEquals(new float[]{-0.2f, 5.0f, -10.0f}, consumer.positions.get(3), EPSILON);

        // Glow color: authored (0.2, 0.4, 0.8), alpha = 1.0 * 1.0 * (1.0 - 0.5 * 0.5) = 0.75
        for (int i = 0; i < 4; i++) {
            float[] col = consumer.colors.get(i);
            assertEquals(0.2f, col[0], EPSILON);
            assertEquals(0.4f, col[1], EPSILON);
            assertEquals(0.8f, col[2], EPSILON);
            assertEquals(0.75f, col[3], EPSILON);
        }

        // 2. Core pass vertices (index 4..7):
        // S = (1, 0, 0), halfW_core = 0.05
        // c0 = A - S*0.05 = (-0.05, -5, -10)
        assertArrayEquals(new float[]{-0.05f, -5.0f, -10.0f}, consumer.positions.get(4), EPSILON);
        // c1 = A + S*0.05 = (0.05, -5, -10)
        assertArrayEquals(new float[]{0.05f, -5.0f, -10.0f}, consumer.positions.get(5), EPSILON);
        // c2 = B + S*0.05 = (0.05, 5, -10)
        assertArrayEquals(new float[]{0.05f, 5.0f, -10.0f}, consumer.positions.get(6), EPSILON);
        // c3 = B - S*0.05 = (-0.05, 5, -10)
        assertArrayEquals(new float[]{-0.05f, 5.0f, -10.0f}, consumer.positions.get(7), EPSILON);

        // Core color: (1 + authored)/2 = (0.6, 0.7, 0.9), alpha = 1.0 * 1.0 * 1.0 = 1.0
        for (int i = 4; i < 8; i++) {
            float[] col = consumer.colors.get(i);
            assertEquals(0.6f, col[0], EPSILON);
            assertEquals(0.7f, col[1], EPSILON);
            assertEquals(0.9f, col[2], EPSILON);
            assertEquals(1.0f, col[3], EPSILON);
        }

        // 3. Check wire mode (16 vertices: 8 Glow wire edges + 8 Core wire edges)
        TestVertexConsumer wireConsumer = new TestVertexConsumer();
        renderer.submit(
                wireConsumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                0.2f, 0.4f, 0.8f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                identity, camera, null,
                1, true
        );
        assertEquals(16, wireConsumer.positions.size(), "1 segment wire must produce 16 vertices");
        // Verify edge pairs for glow: (g0, g1), (g1, g2), (g2, g3), (g3, g0)
        assertArrayEquals(new float[]{-0.2f, -5.0f, -10.0f}, wireConsumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{0.2f, -5.0f, -10.0f}, wireConsumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{0.2f, -5.0f, -10.0f}, wireConsumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{0.2f, 5.0f, -10.0f}, wireConsumer.positions.get(3), EPSILON);
    }

    @Test
    void testStrideVertexCounts_AllStrides_ParityWithReservedCost() {
        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // 1. Independent hardcoded oracle verification for key established milestones
        // Case A: 2 arcs, S=4 -> stride 1: 96 fill vertices, 192 wire vertices
        ElectricArcFieldGeometry specS4_1 = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 2, 4, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer bufS4_1 = new ElectricArcBuffer();
        ElectricArcGenerator.generate(bufS4_1, specS4_1, 0.0, 0L, 1L, 100L);

        TestVertexConsumer c96 = new TestVertexConsumer();
        renderer.submit(c96, bufS4_1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 4, 2, identity, new Vec3(0, 0, 10), null, 1, false);
        assertEquals(96, c96.positions.size(), "Independent Oracle: 2 arcs, S=4, stride=1 must produce exactly 96 fill vertices");

        TestVertexConsumer c192 = new TestVertexConsumer();
        renderer.submit(c192, bufS4_1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 4, 2, identity, new Vec3(0, 0, 10), null, 1, true);
        assertEquals(192, c192.positions.size(), "Independent Oracle: 2 arcs, S=4, stride=1 must produce exactly 192 wire vertices");

        // Case B: 2 arcs, S=4 -> stride 2: 64 fill vertices, 128 wire vertices
        TestVertexConsumer c64 = new TestVertexConsumer();
        renderer.submit(c64, bufS4_1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 4, 2, identity, new Vec3(0, 0, 10), null, 2, false);
        assertEquals(64, c64.positions.size(), "Independent Oracle: 2 arcs, S=4, stride=2 must produce exactly 64 fill vertices");

        TestVertexConsumer c128 = new TestVertexConsumer();
        renderer.submit(c128, bufS4_1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 4, 2, identity, new Vec3(0, 0, 10), null, 2, true);
        assertEquals(128, c128.positions.size(), "Independent Oracle: 2 arcs, S=4, stride=2 must produce exactly 128 wire vertices");

        // Case C: 2 arcs, S=1 -> stride 1: 16 fill, 32 wire; stride 2: 32 fill, 64 wire
        ElectricArcFieldGeometry specS1 = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 2, 1, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 0.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer bufS1 = new ElectricArcBuffer();
        ElectricArcGenerator.generate(bufS1, specS1, 0.0, 0L, 1L, 100L);

        TestVertexConsumer c16 = new TestVertexConsumer();
        renderer.submit(c16, bufS1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 1, 2, identity, new Vec3(0, 0, 10), null, 1, false);
        assertEquals(16, c16.positions.size(), "Independent Oracle: 2 arcs, S=1, stride=1 must produce exactly 16 fill vertices");

        TestVertexConsumer c32_wire = new TestVertexConsumer();
        renderer.submit(c32_wire, bufS1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 1, 2, identity, new Vec3(0, 0, 10), null, 1, true);
        assertEquals(32, c32_wire.positions.size(), "Independent Oracle: 2 arcs, S=1, stride=1 must produce exactly 32 wire vertices");

        TestVertexConsumer c32 = new TestVertexConsumer();
        renderer.submit(c32, bufS1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0.02, 2.0, 0.5, 1, 2, identity, new Vec3(0, 0, 10), null, 2, false);
        assertEquals(32, c32.positions.size(), "Independent Oracle: 2 arcs, S=1, stride=2 must produce exactly 32 fill vertices");

        // 2. Comprehensive sweep including S=1, 2, 3, 4, 7, 8 across strides 1, 2, 3, 4, 8
        int[] testSegments = {1, 2, 3, 4, 7, 8};
        int[] testStrides = {1, 2, 3, 4, 8};

        for (int S : testSegments) {
            for (int stride : testStrides) {
                for (boolean wire : new boolean[]{false, true}) {
                    for (double forkChance : new double[]{0.0, 1.0}) {
                        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                                ElectricArcDistribution.SPHERE, 2, S, 1.0, 2.0, 0.02, 2.0, 0.5,
                                0.2, forkChance, 0.0, 499L, false, 1.35
                        );
                        ElectricArcBuffer buffer = new ElectricArcBuffer();
                        ElectricArcGenerator.generate(buffer, spec, 0.0, 0L, 1L, 100L);

                        TestVertexConsumer consumer = new TestVertexConsumer();
                        renderer.submit(
                                consumer, buffer,
                                0.0, 0.0, 0.0,
                                1.0, 1.0, 1.0,
                                1.0f, 1.0f, 1.0f, 1.0f,
                                spec.width(), spec.glowWidth(), spec.coreRatio(),
                                S, 2,
                                identity, new Vec3(0, 0, 10), null,
                                stride, wire
                        );

                        // Independently calculated expected cost
                        int independentMainMax = (S + stride - 1) / stride + (stride > 1 ? 1 : 0);
                        int independentForkMax = ((S / 2) + stride - 1) / stride;
                        int independentQuads = 2 * (independentMainMax + independentForkMax);
                        int independentCost = independentQuads * (wire ? 16 : 8);

                        assertEquals(independentCost, consumer.positions.size(),
                                "Parity failure for S=" + S + ", stride=" + stride + ", wire=" + wire + ", forkChance=" + forkChance);
                    }
                }
            }
        }

        // 3. Verify that zero-alpha padding slots have strictly alpha == 0.0
        // Setup: S=4, stride=2, forkChance=0.0 -> main produces 2 quads, but mainMax=3 (1 padding quad); forkMax=1 (1 padding quad)
        ElectricArcFieldGeometry specNoFork = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 4, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 0.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer bufNoFork = new ElectricArcBuffer();
        ElectricArcGenerator.generate(bufNoFork, specNoFork, 0.0, 0L, 1L, 100L);

        TestVertexConsumer paddingConsumer = new TestVertexConsumer();
        renderer.submit(
                paddingConsumer, bufNoFork,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.02, 2.0, 0.5,
                4, 1,
                identity, new Vec3(0, 0, 10), null,
                2, false
        );

        // 4 quads * 8 verts = 32 verts total
        assertEquals(32, paddingConsumer.positions.size());
        // Quads 0 & 1 are active main quads (alpha > 0)
        for (int i = 0; i < 16; i++) {
            assertTrue(paddingConsumer.colors.get(i)[3] > 0.0f, "Active quad vertex " + i + " must have alpha > 0");
        }
        // Quad 2 (main padding) and Quad 3 (fork padding): indices 16..31 MUST have alpha == 0.0
        for (int i = 16; i < 32; i++) {
            assertEquals(0.0f, paddingConsumer.colors.get(i)[3], EPSILON, "Padding quad vertex " + i + " must have alpha == 0");
        }
    }

    @Test
    void testLODForkJunctionPinning_ForkAtNodeSkippedByStride() {
        // Oracle O8 & Junction Pinning verification using a FIXED bent polyline fixture:
        // S = 4, 5 main nodes (0..4), and fork with S_fork = 2, 3 fork nodes (0..2).
        // Fork branches at node 1 (k_fork = 1).
        // Main nodes:
        //   Node 0: (0.0, 0.0, 0.0)
        //   Node 1: (2.0, 3.0, 0.0) -> Junction!
        //   Node 2: (4.0, 1.0, 0.0)
        //   Node 3: (6.0, 4.0, 0.0)
        //   Node 4: (8.0, 2.0, 0.0)
        // Fork nodes:
        //   Fork 0: (2.0, 3.0, 0.0) -> Root matches Node 1
        //   Fork 1: (3.0, 6.0, 1.0)
        //   Fork 2: (4.0, 8.0, 2.0)
        ElectricArcBuffer buffer = new ElectricArcBuffer(8, 2);
        buffer.totalNodes = 8;
        buffer.totalStrips = 2;

        // Main nodes
        buffer.x[0] = 0.0; buffer.y[0] = 0.0; buffer.z[0] = 0.0;
        buffer.x[1] = 2.0; buffer.y[1] = 3.0; buffer.z[1] = 0.0;
        buffer.x[2] = 4.0; buffer.y[2] = 1.0; buffer.z[2] = 0.0;
        buffer.x[3] = 6.0; buffer.y[3] = 4.0; buffer.z[3] = 0.0;
        buffer.x[4] = 8.0; buffer.y[4] = 2.0; buffer.z[4] = 0.0;

        // Fork nodes
        buffer.x[5] = 2.0; buffer.y[5] = 3.0; buffer.z[5] = 0.0;
        buffer.x[6] = 3.0; buffer.y[6] = 6.0; buffer.z[6] = 1.0;
        buffer.x[7] = 4.0; buffer.y[7] = 8.0; buffer.z[7] = 2.0;

        for (int i = 0; i < 8; i++) {
            buffer.width[i] = 0.2;
            buffer.alpha[i] = 1.0;
        }

        // Main strip 0
        buffer.stripStartNode[0] = 0;
        buffer.stripNodeCount[0] = 5;
        buffer.isFork[0] = false;
        buffer.parentNodeIndex[0] = -1;

        // Fork strip 1
        buffer.stripStartNode[1] = 5;
        buffer.stripNodeCount[1] = 3;
        buffer.isFork[1] = true;
        buffer.parentNodeIndex[1] = 1; // Junction at node 1

        // Explicitly assert k_fork == 1
        int k_fork = buffer.parentNodeIndex[1] - buffer.stripStartNode[0];
        assertEquals(1, k_fork, "k_fork must be exactly 1");

        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        Vec3 camera = new Vec3(0, 0, 10);

        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.2, 2.0, 0.5,
                4, 1,
                identity, camera, null,
                2, false
        );

        // Reserved budget: quadsPerArc(4, 2) = (ceil(4/2) + 1) + ceil(2/2) = 3 + 1 = 4 quads * 8 verts = 32 verts
        assertEquals(32, consumer.positions.size(), "Exact 32 vertices must be submitted for S=4, stride=2, 1 arc");

        // Inspect edge midpoints of submitted geometry:
        // Camera-relative translation: z_cam_rel = z - 10.
        // Node 0 in cam-rel: (0.0, 0.0, -10.0)
        // Node 1 in cam-rel: (2.0, 3.0, -10.0) -> Junction!
        // Node 3 in cam-rel: (6.0, 4.0, -10.0)
        // Node 4 in cam-rel: (8.0, 2.0, -10.0)
        // Fork Node 2 in cam-rel: (4.0, 8.0, 2.0 - 10) = (4.0, 8.0, -8.0)

        // Helper to extract edge midpoint from quad Glow pass:
        // Glow pass has vertices q*8 .. q*8 + 3:
        // Start edge = (v0 + v1)/2, End edge = (v2 + v3)/2
        float[] mStart0 = computeMidpoint(consumer.positions.get(0), consumer.positions.get(1));
        float[] mEnd0   = computeMidpoint(consumer.positions.get(2), consumer.positions.get(3));
        assertArrayEquals(new float[]{0.0f, 0.0f, -10.0f}, mStart0, EPSILON, "Quad 0 start must be Node 0");
        assertArrayEquals(new float[]{2.0f, 3.0f, -10.0f}, mEnd0,   EPSILON, "Quad 0 end must be Node 1 (Junction)");

        float[] mStart1 = computeMidpoint(consumer.positions.get(8), consumer.positions.get(9));
        float[] mEnd1   = computeMidpoint(consumer.positions.get(10), consumer.positions.get(11));
        assertArrayEquals(new float[]{2.0f, 3.0f, -10.0f}, mStart1, EPSILON, "Quad 1 start must be Node 1 (Junction)");
        assertArrayEquals(new float[]{6.0f, 4.0f, -10.0f}, mEnd1,   EPSILON, "Quad 1 end must be Node 3");

        float[] mStart2 = computeMidpoint(consumer.positions.get(16), consumer.positions.get(17));
        float[] mEnd2   = computeMidpoint(consumer.positions.get(18), consumer.positions.get(19));
        assertArrayEquals(new float[]{6.0f, 4.0f, -10.0f}, mStart2, EPSILON, "Quad 2 start must be Node 3");
        assertArrayEquals(new float[]{8.0f, 2.0f, -10.0f}, mEnd2,   EPSILON, "Quad 2 end must be Node 4");

        // Quad 3 is the fork quad: starts at Fork 0 (Node 1) and ends at Fork 2
        float[] mStartFork = computeMidpoint(consumer.positions.get(24), consumer.positions.get(25));
        float[] mEndFork   = computeMidpoint(consumer.positions.get(26), consumer.positions.get(27));
        assertArrayEquals(new float[]{2.0f, 3.0f, -10.0f}, mStartFork, EPSILON, "Fork quad start must be Node 1 (Junction)");
        assertArrayEquals(new float[]{4.0f, 8.0f, -8.0f},  mEndFork,   EPSILON, "Fork quad end must be Fork Tip Node 2");

        // Decisive junction pinning proof:
        // Quad 0 end, Quad 1 start, and Fork Quad start meet at EXACTLY the same coordinates (2.0, 3.0, -10.0)
        assertArrayEquals(mEnd0, mStart1, EPSILON, "Main segment 1 end must meet Main segment 2 start at junction");
        assertArrayEquals(mEnd0, mStartFork, EPSILON, "Fork root must attach strictly to main arc junction in submitted geometry");
    }

    private static float[] computeMidpoint(float[] a, float[] b) {
        return new float[]{(a[0] + b[0]) * 0.5f, (a[1] + b[1]) * 0.5f, (a[2] + b[2]) * 0.5f};
    }

    @Test
    void testCameraCollinearAndMidpointFallback() {
        // Test fallback when camera is collinear with tangent vector or at midpoint:
        // Segment from A(0, 0, 0) to B(0, 10, 0). Tangent T = (0, 1, 0).
        // Length = 10.0. Width = 0.2, glowWidth = 2.0 -> expected glow width = 0.4.
        ElectricArcBuffer buffer = new ElectricArcBuffer(2, 1);
        buffer.totalNodes = 2;
        buffer.totalStrips = 1;
        buffer.x[0] = 0.0; buffer.y[0] = 0.0; buffer.z[0] = 0.0;
        buffer.x[1] = 0.0; buffer.y[1] = 10.0; buffer.z[1] = 0.0;
        buffer.width[0] = 0.2; buffer.width[1] = 0.2;
        buffer.alpha[0] = 1.0; buffer.alpha[1] = 1.0;
        buffer.stripStartNode[0] = 0;
        buffer.stripNodeCount[0] = 2;
        buffer.isFork[0] = false;
        buffer.parentNodeIndex[0] = -1;

        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // 1. Camera collinear with tangent: at (0, 15, 0)
        TestVertexConsumer consumerCollinear = new TestVertexConsumer();
        renderer.submit(
                consumerCollinear, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                identity, new Vec3(0, 15, 0), null,
                1, false
        );
        assertValidQuadGeometry(consumerCollinear.positions, 0.4f, 10.0f);

        // 2. Camera exactly at midpoint of segment: at (0, 5, 0)
        TestVertexConsumer consumerMidpoint = new TestVertexConsumer();
        renderer.submit(
                consumerMidpoint, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                identity, new Vec3(0, 5, 0), null,
                1, false
        );
        assertValidQuadGeometry(consumerMidpoint.positions, 0.4f, 10.0f);
    }

    private void assertValidQuadGeometry(List<float[]> positions, float expectedWidth, float expectedLength) {
        assertEquals(8, positions.size(), "Must produce 8 vertices (4 Glow + 4 Core)");

        // 1. Assert Float.isFinite on all vertex components
        for (int i = 0; i < positions.size(); i++) {
            float[] p = positions.get(i);
            assertTrue(Float.isFinite(p[0]), "Vertex " + i + " x must be finite");
            assertTrue(Float.isFinite(p[1]), "Vertex " + i + " y must be finite");
            assertTrue(Float.isFinite(p[2]), "Vertex " + i + " z must be finite");
        }

        // 2. Glow quad geometry: vertices 0..3
        float[] g0 = positions.get(0);
        float[] g1 = positions.get(1);
        float[] g2 = positions.get(2);
        float[] g3 = positions.get(3);

        // Edge widths: start edge ||g1 - g0|| and end edge ||g2 - g3||
        float startWidth = (float) Math.sqrt(Math.pow(g1[0] - g0[0], 2) + Math.pow(g1[1] - g0[1], 2) + Math.pow(g1[2] - g0[2], 2));
        float endWidth   = (float) Math.sqrt(Math.pow(g2[0] - g3[0], 2) + Math.pow(g2[1] - g3[1], 2) + Math.pow(g2[2] - g3[2], 2));
        assertEquals(expectedWidth, startWidth, EPSILON, "Start edge width must match expected glow width");
        assertEquals(expectedWidth, endWidth,   EPSILON, "End edge width must match expected glow width");

        // Quad length: ||g3 - g0|| and ||g2 - g1||
        float len0 = (float) Math.sqrt(Math.pow(g3[0] - g0[0], 2) + Math.pow(g3[1] - g0[1], 2) + Math.pow(g3[2] - g0[2], 2));
        float len1 = (float) Math.sqrt(Math.pow(g2[0] - g1[0], 2) + Math.pow(g2[1] - g1[1], 2) + Math.pow(g2[2] - g1[2], 2));
        assertEquals(expectedLength, len0, EPSILON, "Left edge length must match segment length");
        assertEquals(expectedLength, len1, EPSILON, "Right edge length must match segment length");

        // 3. Quad area must be strictly positive and match expected rectangle area: width * length
        float area = computeTriangleArea(g0, g1, g2) + computeTriangleArea(g0, g2, g3);
        float expectedArea = expectedWidth * expectedLength;
        assertTrue(area > 0.0f, "Quad area must be strictly positive (non-zero)");
        assertEquals(expectedArea, area, EPSILON, "Quad area must equal width * length");
    }

    private static float computeTriangleArea(float[] a, float[] b, float[] c) {
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
        float vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float cx = uy * vz - uz * vy;
        float cy = uz * vx - ux * vz;
        float cz = ux * vy - uy * vx;
        return 0.5f * (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    @Test
    void testCombinedTransformsWorld30MAndWireEndpoints() {
        // Coordinator review fixture: combines Y-rotation, signed non-uniform scale,
        // non-identity view matrix, world 30 million coordinates, exact 8/16 vertices and wire endpoints.
        ElectricArcBuffer buffer = new ElectricArcBuffer(2, 1);
        buffer.totalNodes = 2;
        buffer.totalStrips = 1;
        buffer.x[0] = 1.0; buffer.y[0] = 2.0; buffer.z[0] = 3.0;
        buffer.x[1] = 2.0; buffer.y[1] = 4.0; buffer.z[1] = 6.0;
        buffer.width[0] = 0.2; buffer.width[1] = 0.2;
        buffer.alpha[0] = 1.0; buffer.alpha[1] = 1.0;
        buffer.stripStartNode[0] = 0;
        buffer.stripNodeCount[0] = 2;
        buffer.isFork[0] = false;
        buffer.parentNodeIndex[0] = -1;

        double[] orientation = {0, 0, -1, 0, 1, 0, 1, 0, 0};
        Matrix4f view = new Matrix4f().m00(0).m01(1).m10(-1).m11(0).m30(5).m31(-4).m32(1);

        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();

        // Hand-calculated exact oracle coordinates for transformed corners:
        // sqrt(17) ≈ 4.1231056
        // Glow corners:
        // g0' = (-2.0 + 0.6/sqrt(17), -2.25 + 2.4/sqrt(17), 3.5)
        // g1' = (-2.0 - 0.6/sqrt(17), -2.25 - 2.4/sqrt(17), 3.5)
        // g2' = (-8.0 - 0.6/sqrt(17), -0.75 - 2.4/sqrt(17), 5.5)
        // g3' = (-8.0 + 0.6/sqrt(17), -0.75 + 2.4/sqrt(17), 5.5)
        float[][] expectedGlow = {
                {(float) (-2.0 + 0.6 / Math.sqrt(17)), (float) (-2.25 + 2.4 / Math.sqrt(17)), 3.5f},
                {(float) (-2.0 - 0.6 / Math.sqrt(17)), (float) (-2.25 - 2.4 / Math.sqrt(17)), 3.5f},
                {(float) (-8.0 - 0.6 / Math.sqrt(17)), (float) (-0.75 - 2.4 / Math.sqrt(17)), 5.5f},
                {(float) (-8.0 + 0.6 / Math.sqrt(17)), (float) (-0.75 + 2.4 / Math.sqrt(17)), 5.5f}
        };

        // Core corners:
        // c0' = (-2.0 + 0.15/sqrt(17), -2.25 + 0.6/sqrt(17), 3.5)
        // c1' = (-2.0 - 0.15/sqrt(17), -2.25 - 0.6/sqrt(17), 3.5)
        // c2' = (-8.0 - 0.15/sqrt(17), -0.75 - 0.6/sqrt(17), 5.5)
        // c3' = (-8.0 + 0.15/sqrt(17), -0.75 + 0.6/sqrt(17), 5.5)
        float[][] expectedCore = {
                {(float) (-2.0 + 0.15 / Math.sqrt(17)), (float) (-2.25 + 0.6 / Math.sqrt(17)), 3.5f},
                {(float) (-2.0 - 0.15 / Math.sqrt(17)), (float) (-2.25 - 0.6 / Math.sqrt(17)), 3.5f},
                {(float) (-8.0 - 0.15 / Math.sqrt(17)), (float) (-0.75 - 0.6 / Math.sqrt(17)), 5.5f},
                {(float) (-8.0 + 0.15 / Math.sqrt(17)), (float) (-0.75 + 0.6 / Math.sqrt(17)), 5.5f}
        };

        // 1. Non-wire mode (8 vertices: 4 Glow + 4 Core)
        TestVertexConsumer fillConsumer = new TestVertexConsumer();
        renderer.submit(
                fillConsumer, buffer,
                30_000_000.25, 64.0, 30_000_000.5,
                -2.0, 3.0, 0.5,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                orientation, new Vec3(30_000_000.0, 63.0, 30_000_000.0), view,
                1, false
        );

        assertEquals(8, fillConsumer.positions.size());
        for (int i = 0; i < 4; i++) {
            assertArrayEquals(expectedGlow[i], fillConsumer.positions.get(i), EPSILON, "Glow vertex " + i + " mismatch at 30M");
        }
        for (int i = 0; i < 4; i++) {
            assertArrayEquals(expectedCore[i], fillConsumer.positions.get(4 + i), EPSILON, "Core vertex " + i + " mismatch at 30M");
        }

        // 2. Wire mode (16 vertices: 8 Glow wire + 8 Core wire)
        TestVertexConsumer wireConsumer = new TestVertexConsumer();
        renderer.submit(
                wireConsumer, buffer,
                30_000_000.25, 64.0, 30_000_000.5,
                -2.0, 3.0, 0.5,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.2, 2.0, 0.5,
                1, 1,
                orientation, new Vec3(30_000_000.0, 63.0, 30_000_000.0), view,
                1, true
        );

        assertEquals(16, wireConsumer.positions.size());
        // Glow wire edges: 0->1, 1->2, 2->3, 3->0
        int[][] wireIndices = {{0, 1}, {1, 2}, {2, 3}, {3, 0}};
        for (int e = 0; e < 4; e++) {
            assertArrayEquals(expectedGlow[wireIndices[e][0]], wireConsumer.positions.get(e * 2),     EPSILON, "Glow edge " + e + " start mismatch");
            assertArrayEquals(expectedGlow[wireIndices[e][1]], wireConsumer.positions.get(e * 2 + 1), EPSILON, "Glow edge " + e + " end mismatch");
        }
        // Core wire edges: 0->1, 1->2, 2->3, 3->0
        for (int e = 0; e < 4; e++) {
            assertArrayEquals(expectedCore[wireIndices[e][0]], wireConsumer.positions.get(8 + e * 2),     EPSILON, "Core edge " + e + " start mismatch");
            assertArrayEquals(expectedCore[wireIndices[e][1]], wireConsumer.positions.get(8 + e * 2 + 1), EPSILON, "Core edge " + e + " end mismatch");
        }
    }

    @Test
    void testZeroAlphaEmission_PreservesExactVertexCount() {
        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 2, 4, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();
        ElectricArcGenerator.generate(buffer, spec, 0.0, 0L, 1L, 100L);

        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // Opacity set to 0.0f
        TestVertexConsumer consumer = new TestVertexConsumer();
        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 0.0f,
                spec.width(), spec.glowWidth(), spec.coreRatio(),
                4, 2,
                identity, new Vec3(0, 0, 10), null,
                1, false
        );

        long expectedCost = ElectricArcFieldRenderer.vertexCost(2, 4, 1, false);
        assertEquals(expectedCost, (long) consumer.positions.size(), "Zero-opacity must submit exact reserved vertex count");
        for (float[] col : consumer.colors) {
            assertEquals(0.0f, col[3], EPSILON, "All emitted vertices must have alpha=0");
        }
    }

    @Test
    void testNullOrEmptyBuffer_SubmitsExactReservedCostWithPadding() {
        ElectricArcFieldRenderer renderer = new ElectricArcFieldRenderer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // Null buffer
        TestVertexConsumer consumerNull = new TestVertexConsumer();
        renderer.submit(
                consumerNull, null,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.02, 2.0, 0.5,
                4, 2,
                identity, new Vec3(0, 0, 10), null,
                2, false
        );
        long expectedCost = ElectricArcFieldRenderer.vertexCost(2, 4, 2, false);
        assertEquals(expectedCost, (long) consumerNull.positions.size(), "Null buffer must submit exact reserved count via padding");
        for (float[] col : consumerNull.colors) {
            assertEquals(0.0f, col[3], EPSILON, "Padding vertices must have alpha=0");
        }

        // Empty buffer (totalStrips = 0)
        ElectricArcBuffer emptyBuffer = new ElectricArcBuffer();
        TestVertexConsumer consumerEmpty = new TestVertexConsumer();
        renderer.submit(
                consumerEmpty, emptyBuffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                0.02, 2.0, 0.5,
                4, 2,
                identity, new Vec3(0, 0, 10), null,
                2, true
        );
        long expectedWireCost = ElectricArcFieldRenderer.vertexCost(2, 4, 2, true);
        assertEquals(expectedWireCost, (long) consumerEmpty.positions.size(), "Empty buffer wire must submit exact reserved count via padding");
        for (float[] col : consumerEmpty.colors) {
            assertEquals(0.0f, col[3], EPSILON, "Padding wire vertices must have alpha=0");
        }
    }
}
