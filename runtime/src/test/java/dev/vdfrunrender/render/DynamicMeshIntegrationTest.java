package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model.Blend;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DynamicMeshIntegrationTest {

    private static String loadAsset(String path) throws Exception {
        try (InputStream is = DynamicMeshIntegrationTest.class.getResourceAsStream(path)) {
            assertNotNull(is, "Asset not found: " + path);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final class TestConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();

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

    private static final class TestBufferSource implements MultiBufferSource {
        final TestConsumer consumer = new TestConsumer();
        RenderType lastType = null;

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            this.lastType = renderType;
            return consumer;
        }
    }

    @Test
    void whipAssetLoadsAndStepsThroughVdfInstance() throws Exception {
        String json = loadAsset("/assets/vdfrunrender/vdf/test/mesh_whip.vdf.json");
        var def = VdfLoader.load(json);
        assertNotNull(def);

        VdfInstance instance = new VdfInstance(def, new Vec3(0, 5, 0), new Vec3(0, 0, 1), Map.of(), 12345L);
        assertNotNull(instance.currentMesh);
        assertEquals(1, instance.currentMesh.count());

        MeshFrameBuffer.Entry entry = instance.currentMesh.entry(0);
        assertEquals("whip_body", entry.componentId());
        assertTrue(entry.cull(), "Tubular rod must have cull=true (backface culling enabled)");

        // Initial geometry check: 24 nodes, 8 radial segments
        int expectedVertices = 24 * (8 + 1); // 216
        int expectedTriangles = 23 * 8 * 2;   // 368
        assertEquals(expectedVertices, entry.activeVertexCount());
        assertEquals(expectedTriangles, entry.activeTriangleCount());

        // Step physics
        instance.tick(0.05);
        assertEquals(expectedVertices, instance.currentMesh.entry(0).activeVertexCount());
        assertEquals(expectedTriangles, instance.currentMesh.entry(0).activeTriangleCount());

        // Verify DynamicMeshRenderer
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        TestBufferSource buffers = new TestBufferSource();
        Matrix4f view = new Matrix4f().identity();

        renderer.renderComponent(buffers.consumer, instance, 0, 0.5f, new Vec3(0, 0, 0), view, false);
        assertEquals(expectedTriangles * 3, buffers.consumer.vertices.size(), "Filled mode must submit 3 vertices per triangle");

        // Verify finite positions
        for (float[] v : buffers.consumer.vertices) {
            assertFalse(Float.isNaN(v[0]) || Float.isNaN(v[1]) || Float.isNaN(v[2]), "Vertex coords must be finite");
        }

        // Verify wireframe mode: 6 vertices per triangle
        buffers.consumer.vertices.clear();
        renderer.renderComponent(buffers.consumer, instance, 0, 0.5f, new Vec3(0, 0, 0), view, true);
        assertEquals(expectedTriangles * 6, buffers.consumer.vertices.size(), "Wireframe mode must submit 6 vertices per triangle");
    }

    @Test
    void clothAssetLoadsAndStepsThroughVdfInstance() throws Exception {
        String json = loadAsset("/assets/vdfrunrender/vdf/test/mesh_cloth.vdf.json");
        var def = VdfLoader.load(json);
        assertNotNull(def);

        VdfInstance instance = new VdfInstance(def, new Vec3(0, 5, 0), new Vec3(0, 0, 1), Map.of(), 12345L);
        assertNotNull(instance.currentMesh);
        assertEquals(1, instance.currentMesh.count());

        MeshFrameBuffer.Entry entry = instance.currentMesh.entry(0);
        assertEquals("cloth_body", entry.componentId());
        assertFalse(entry.cull(), "Cloth must have cull=false (double-sided rendering without geometry duplication)");

        // 17x17 grid
        int expectedVertices = 17 * 17;       // 289
        int expectedTriangles = 16 * 16 * 2;  // 512
        assertEquals(expectedVertices, entry.activeVertexCount());
        assertEquals(expectedTriangles, entry.activeTriangleCount());

        // Step physics
        for (int i = 0; i < 5; i++) {
            instance.tick(0.05);
        }
        assertEquals(expectedVertices, instance.currentMesh.entry(0).activeVertexCount());
        assertEquals(expectedTriangles, instance.currentMesh.entry(0).activeTriangleCount());

        // Verify bounds
        RenderBounds bounds = new RenderBounds();
        bounds.sample(instance, 0.5f);
        assertFalse(bounds.isEmpty(), "Bounds must not be empty");
        assertFalse(bounds.isUnknown(), "Bounds must not be unknown");
        assertTrue(bounds.maxY() > bounds.minY(), "Valid vertical bounds");

        // Verify RenderQuality budgeting
        RenderQuality quality = new RenderQuality();
        quality.prepare(List.of(instance), new Vec3(0, 5, 5), 0.5f, new Matrix4f().identity(), 1080, 1.0f);
        assertTrue(quality.dynamicMesh(instance, "cloth_body"), "Dynamic mesh component must be admitted under budget");
    }
}
