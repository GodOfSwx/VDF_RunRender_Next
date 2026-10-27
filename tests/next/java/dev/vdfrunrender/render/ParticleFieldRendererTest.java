package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ParticleFieldSampler;
import dev.archetype.vfx.core.playback.ParticleFieldBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated unit test suite for ParticleFieldRenderer (Phase 2).
 * Verifies camera-relative positioning, signed scale, camera-facing billboard basis,
 * color/opacity blending, real wire edges, and stride-based vertex counts for odd N and alpha=0.
 *
 * NOTE: This is a focused renderer unit test; it does not claim to verify the full production pipeline,
 * which integrates with BasicRenderBackend and VdfDefinitionRegistry in Phase 3.
 */
class ParticleFieldRendererTest {

    private static final float EPSILON = 1e-5f;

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
    void testCameraRelativeCoordinates() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 0.0;
        buffer.y[0] = 0.0;
        buffer.z[0] = 0.0;
        buffer.size[0] = 2.0; // hs = 1.0
        buffer.r[0] = 1.0;
        buffer.g[0] = 1.0;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 1.0;

        TestVertexConsumer consumer = new TestVertexConsumer();
        // Component position at (10, 20, 30), camera at (2, 4, 6) -> relative center = (8, 16, 24)
        Vec3 camera = new Vec3(2.0, 4.0, 6.0);
        double[] identityMatrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1}; // Right=(1,0,0), Up=(0,1,0)

        renderer.submit(
                consumer, buffer,
                10.0, 20.0, 30.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                identityMatrix, cameraBasis, camera, null,
                1, false
        );

        assertEquals(4, consumer.positions.size(), "1 quad must produce 4 vertices");
        // c0: (-hs, -hs) -> (8-1, 16-1, 24) = (7, 15, 24)
        assertArrayEquals(new float[]{7.0f, 15.0f, 24.0f}, consumer.positions.get(0), EPSILON);
        // c1: (+hs, -hs) -> (8+1, 16-1, 24) = (9, 15, 24)
        assertArrayEquals(new float[]{9.0f, 15.0f, 24.0f}, consumer.positions.get(1), EPSILON);
        // c2: (+hs, +hs) -> (8+1, 16+1, 24) = (9, 17, 24)
        assertArrayEquals(new float[]{9.0f, 17.0f, 24.0f}, consumer.positions.get(2), EPSILON);
        // c3: (-hs, +hs) -> (8-1, 16+1, 24) = (7, 17, 24)
        assertArrayEquals(new float[]{7.0f, 17.0f, 24.0f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testSignedScale() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 1.0;
        buffer.y[0] = 3.0;
        buffer.z[0] = 0.0;
        buffer.size[0] = 1.0;
        buffer.r[0] = 1.0;
        buffer.g[0] = 1.0;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 1.0;

        TestVertexConsumer consumer = new TestVertexConsumer();
        // Negative scaleX: scale = (-2.0, 1.0, 1.0)
        // Scaled local pos = (1.0 * -2.0, 3.0 * 1.0, 0.0) = (-2.0, 3.0, 0.0)
        // scaleMax = max(|-2|, |1|, |1|) = 2.0 -> world size = 1.0 * 2.0 = 2.0 -> hs = 1.0
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                -2.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                identity, identity, new Vec3(0, 0, 0), null,
                1, false
        );

        // Center must be (-2.0, 3.0, 0.0). With hs = 1.0:
        // c0: (-2 - 1, 3 - 1, 0) = (-3, 2, 0)
        // c1: (-2 + 1, 3 - 1, 0) = (-1, 2, 0)
        // c2: (-2 + 1, 3 + 1, 0) = (-1, 4, 0)
        // c3: (-2 - 1, 3 + 1, 0) = (-3, 4, 0)
        assertArrayEquals(new float[]{-3.0f, 2.0f, 0.0f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{-1.0f, 2.0f, 0.0f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{-1.0f, 4.0f, 0.0f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{-3.0f, 4.0f, 0.0f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testCameraFacingBillboardBasis() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 0.0;
        buffer.y[0] = 0.0;
        buffer.z[0] = 0.0;
        buffer.size[0] = 2.0; // hs = 1.0
        buffer.r[0] = 1.0;
        buffer.g[0] = 1.0;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 1.0;

        TestVertexConsumer consumer = new TestVertexConsumer();
        // Camera rotated so Camera Right is (0, 0, -1) and Up is (0, 1, 0)
        double[] cameraBasisRotated = {
                0, 0, -1,
                0, 1,  0,
                1, 0,  0
        };
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                identity, cameraBasisRotated, new Vec3(0, 0, 0), null,
                1, false
        );

        // Right = (0, 0, -1), Up = (0, 1, 0)
        // c0: -hs * Right - hs * Up = (0, -1, 1)
        // c1: +hs * Right - hs * Up = (0, -1, -1)
        // c2: +hs * Right + hs * Up = (0, 1, -1)
        // c3: -hs * Right + hs * Up = (0, 1, 1)
        assertArrayEquals(new float[]{0.0f, -1.0f, 1.0f}, consumer.positions.get(0), EPSILON);
        assertArrayEquals(new float[]{0.0f, -1.0f, -1.0f}, consumer.positions.get(1), EPSILON);
        assertArrayEquals(new float[]{0.0f, 1.0f, -1.0f}, consumer.positions.get(2), EPSILON);
        assertArrayEquals(new float[]{0.0f, 1.0f, 1.0f}, consumer.positions.get(3), EPSILON);
    }

    @Test
    void testColorAndOpacityBlending() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 0.0;
        buffer.y[0] = 0.0;
        buffer.z[0] = 0.0;
        buffer.size[0] = 1.0;
        buffer.r[0] = 0.8;
        buffer.g[0] = 0.5;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 0.6;

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // Component tint = (0.5, 0.8, 0.2), component opacity = 0.5
        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                0.5f, 0.8f, 0.2f, 0.5f,
                identity, identity, new Vec3(0, 0, 0), null,
                1, false
        );

        assertEquals(4, consumer.colors.size());
        float[] c0 = consumer.colors.get(0);
        // r = 0.8 * 0.5 = 0.4
        // g = 0.5 * 0.8 = 0.4
        // b = 1.0 * 0.2 = 0.2
        // a = 0.6 * 0.5 = 0.3
        assertEquals(0.4f, c0[0], EPSILON);
        assertEquals(0.4f, c0[1], EPSILON);
        assertEquals(0.2f, c0[2], EPSILON);
        assertEquals(0.3f, c0[3], EPSILON);
    }

    @Test
    void testRealWireEdges() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 0.0;
        buffer.y[0] = 0.0;
        buffer.z[0] = 0.0;
        buffer.size[0] = 2.0; // hs = 1.0
        buffer.r[0] = 1.0;
        buffer.g[0] = 1.0;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 1.0;

        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                identity, identity, new Vec3(0, 0, 0), null,
                1, true // wireframe!
        );

        // 1 quad wireframe must produce 8 vertices (4 edges x 2 vertices)
        assertEquals(8, consumer.positions.size());

        // Verify each edge connects distinct endpoints with positive edge length
        for (int e = 0; e < 4; e++) {
            float[] p1 = consumer.positions.get(e * 2);
            float[] p2 = consumer.positions.get(e * 2 + 1);
            float dx = p2[0] - p1[0];
            float dy = p2[1] - p1[1];
            float dz = p2[2] - p1[2];
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            assertTrue(len > 1.9f && len < 2.1f, "Each quad edge must have length ~2.0, got: " + len);
        }
    }

    @Test
    void testCountAccordingToStride_OddNAndZeroAlpha() {
        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        int oddN = 5;
        ParticleFieldBuffer buffer = new ParticleFieldBuffer(oddN);
        buffer.count = oddN;
        for (int i = 0; i < oddN; i++) {
            buffer.x[i] = i;
            buffer.y[i] = 0;
            buffer.z[i] = 0;
            buffer.size[i] = 0.1;
            buffer.r[i] = 1.0;
            buffer.g[i] = 1.0;
            buffer.b[i] = 1.0;
            buffer.alpha[i] = 0.0; // All alpha = 0.0 (Zero-Alpha Policy test!)
        }

        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        // 1. LOD0: stride = 1 -> ceil(5 / 1) = 5
        assertEquals(5, ParticleFieldRenderer.countLOD(5, 1));
        assertEquals(20, ParticleFieldRenderer.vertexCost(5, 1, false));
        assertEquals(40, ParticleFieldRenderer.vertexCost(5, 1, true));

        TestVertexConsumer consumerLOD0 = new TestVertexConsumer();
        renderer.submit(consumerLOD0, buffer, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, identity, identity, null, null, 1, false);
        assertEquals(20, consumerLOD0.positions.size(), "Even with alpha=0, 20 vertices must be submitted (Zero-Alpha Policy)");

        // 2. LOD1: stride = 2 -> ceil(5 / 2) = 3 (particles 0, 2, 4)
        assertEquals(3, ParticleFieldRenderer.countLOD(5, 2));
        assertEquals(12, ParticleFieldRenderer.vertexCost(5, 2, false));
        assertEquals(24, ParticleFieldRenderer.vertexCost(5, 2, true));

        TestVertexConsumer consumerLOD1 = new TestVertexConsumer();
        renderer.submit(consumerLOD1, buffer, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, identity, identity, null, null, 2, false);
        assertEquals(12, consumerLOD1.positions.size());

        // 3. LOD2: stride = 4 -> ceil(5 / 4) = 2 (particles 0, 4)
        assertEquals(2, ParticleFieldRenderer.countLOD(5, 4));
        assertEquals(8, ParticleFieldRenderer.vertexCost(5, 4, false));
        assertEquals(16, ParticleFieldRenderer.vertexCost(5, 4, true));

        TestVertexConsumer consumerLOD2 = new TestVertexConsumer();
        renderer.submit(consumerLOD2, buffer, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, identity, identity, null, null, 4, false);
        assertEquals(8, consumerLOD2.positions.size());

        // 4. Wireframe with stride 2: 3 * 8 = 24 vertices
        TestVertexConsumer consumerWire = new TestVertexConsumer();
        renderer.submit(consumerWire, buffer, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, identity, identity, null, null, 2, true);
        assertEquals(24, consumerWire.positions.size());
    }

    @Test
    void testEndToEndWithCoreSampler() {
        // Use the validated Core ParticleFieldSampler from Phase 1
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                3, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 10.0, 2.0, 2.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buffer = new ParticleFieldBuffer();
        ParticleFieldSampler.sample(geom, 0L, 1L, 3005795L, 0.0, buffer);
        assertEquals(3, buffer.count);

        ParticleFieldRenderer renderer = new ParticleFieldRenderer();
        TestVertexConsumer consumer = new TestVertexConsumer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        renderer.submit(
                consumer, buffer,
                0.0, 0.0, 0.0,
                1.0, 1.0, 1.0,
                1.0f, 1.0f, 1.0f, 1.0f,
                identity, identity, new Vec3(0, 0, 0), null,
                1, false
        );

        // 3 particles * 4 vertices = 12 vertices
        assertEquals(12, consumer.positions.size());
        for (float[] col : consumer.colors) {
            assertEquals(1.0f, col[0], EPSILON);
            assertEquals(1.0f, col[1], EPSILON);
            assertEquals(1.0f, col[2], EPSILON);
            assertTrue(col[3] >= 0.0f && col[3] <= 1.0f);
        }
    }

    @Test
    void testCombinedTransformsWorld30MAndWireEndpoints() {
        // Coordinator review fixture: combines Y-rotation, signed non-uniform scale,
        // non-identity view matrix, world 30 million coordinates, exact 4/8 vertices and wire endpoints.
        var buffer = new ParticleFieldBuffer(1);
        buffer.count = 1;
        buffer.x[0] = 1.0;
        buffer.y[0] = 2.0;
        buffer.z[0] = 3.0;
        buffer.size[0] = 0.5;
        buffer.r[0] = 1.0;
        buffer.g[0] = 1.0;
        buffer.b[0] = 1.0;
        buffer.alpha[0] = 0.0; // Zero-Alpha test at 30M

        double[] orientation = {0, 0, -1, 0, 1, 0, 1, 0, 0};
        double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        var view = new Matrix4f().m00(0).m01(1).m10(-1).m11(0).m30(5).m31(-4).m32(1);
        float[][] expected = {
                {-1.25f, -3.0f, 3.5f},
                {-1.25f, -1.5f, 3.5f},
                {-2.75f, -1.5f, 3.5f},
                {-2.75f, -3.0f, 3.5f}
        };

        var renderer = new ParticleFieldRenderer();
        for (boolean wire : new boolean[]{false, true}) {
            var consumer = new TestVertexConsumer();
            renderer.submit(
                    consumer, buffer,
                    30_000_000.25, 64.0, 30_000_000.5,
                    -2.0, 3.0, 0.5,
                    1.0f, 1.0f, 1.0f, 1.0f,
                    orientation, cameraBasis, new Vec3(30_000_000.0, 63.0, 30_000_000.0), view,
                    1, wire
            );

            int expectedCount = wire ? 8 : 4;
            assertEquals(expectedCount, consumer.positions.size(), "Vertex count for wire=" + wire);

            for (int i = 0; i < consumer.positions.size(); i++) {
                int corner = wire ? (i % 2 == 0 ? i / 2 : (i / 2 + 1) % 4) : i;
                float[] pos = consumer.positions.get(i);
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(expected[corner][axis], pos[axis], 1e-5f,
                            "Transform mismatch for wire=" + wire + ", vertex=" + i + ", axis=" + axis);
                }
                float[] col = consumer.colors.get(i);
                assertEquals(0.0f, col[3], 1e-5f, "Alpha must be 0 for zero-alpha particle at index " + i);
            }
        }
    }

    @Test
    void testOracleO11RestoreToSampleRuntimeIntegrationViaAdapter() {
        String json = """
                {"vdf_version":1,"id":"o11_test","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"PARTICLE_FIELD","num_particles":16,"shape":"CYLINDER","min_radius":1.0,"max_radius":2.0,"min_height":0.0,"max_height":10.0,"speed_min":1.0,"speed_max":2.0,"trajectory":"VERTICAL_SURGE","wobble_frequency":1.0,"wobble_amplitude":0.1,"tiers":[]}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        var def = dev.archetype.vfx.core.VdfLoader.load(json);
        var instance = new dev.vdfrunrender.runtime.VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1),
                java.util.Map.of(), 12345L, null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET,
                null, null, new dev.vdfrunrender.runtime.VdfDefinitionRegistry.Snapshot(java.util.Map.of(), java.util.Map.of(), 0L));

        // Advance to t = 3.0s (60 ticks of 0.05s)
        for (int i = 0; i < 60; i++) {
            instance.tick(0.05);
        }
        assertEquals(3.0, instance.core().effectTimeSeconds(), 1e-6);

        // Chụp checkpoint
        var checkpoint = instance.core().checkpoint();

        // Advance tiếp to t = 10.0s (thêm 140 ticks of 0.05s)
        for (int i = 0; i < 140; i++) {
            instance.tick(0.05);
        }
        assertEquals(10.0, instance.core().effectTimeSeconds(), 1e-6);
        assertEquals(10.0, instance.current.effectTime, 1e-6);

        // Gọi đường adapter chính thức: instance.restore(checkpoint)
        instance.restore(checkpoint);

        // Xác nhận đồng bộ
        assertEquals(3.0, instance.core().effectTimeSeconds(), 1e-6);
        assertEquals(3.0, instance.current.effectTime, 1e-6);
        assertEquals(3.0, instance.previous.effectTime, 1e-6);

        instance.sampleComponent(0, 0.5f);
        assertEquals(3.0, instance.sample.age, 1e-6, "sample.age phải phản ánh chính xác mốc 3.0s sau restore");

        var interpolated = instance.interpolatedComponents(0.5f);
        assertFalse(interpolated.isEmpty());
    }
}
