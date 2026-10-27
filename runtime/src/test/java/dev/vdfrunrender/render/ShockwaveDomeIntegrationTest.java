package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import dev.vdfrunrender.runtime.ShockwaveDome;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ShockwaveDomeIntegrationTest {

    private static final Path SCENES = Path.of(System.getProperty("runrender.next.project"),
            "runtime/src/main/resources/assets/vdfrunrender/vdf/audit");

    private static final class RecordedConsumer implements VertexConsumer {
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

    @Test
    @DisplayName("shockwave_dome.vdf.json loads and validates cleanly through VdfDefinitionRegistry")
    void testAuditSceneLoadsAndValidates() throws Exception {
        String json = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));
        var def = VdfLoader.load(json, Map.of());
        assertTrue(ShockwaveDome.enabled(def));
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(def));
    }

    @Test
    @DisplayName("[P1] Unsupported dome parameters are strictly rejected at load time")
    void testUnsupportedDomeParametersRejectedAtLoadTime() throws Exception {
        String baseJson = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));

        // rings > 16 (exceeds fixed backend capacity 16)
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("rings", 17.0));
            VdfDefinitionRegistry.validate(def);
        }, "rings=17 must be rejected at load time");

        // sectors > 32 (exceeds fixed backend capacity 32)
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("sectors", 33.0));
            VdfDefinitionRegistry.validate(def);
        }, "sectors=33 must be rejected at load time");

        // rc > MAX_SUPPORTED_GEOMETRY_DIMENSION (10,000)
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("rc", 10_001.0));
            VdfDefinitionRegistry.validate(def);
        }, "rc=10001 must be rejected at load time");

        // Ellipsoid flaring limit: epsilon=0, length=2.5, rc=1.2 -> max flaring length = 1.2
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("epsilon", 0.0, "length", 2.5, "rc", 1.2));
            VdfDefinitionRegistry.validate(def);
        }, "Ellipsoid exceeding max flaring length must be rejected at load time");

        // Negative length or rimWidth > length
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("length", -1.0));
            VdfDefinitionRegistry.validate(def);
        });
        assertThrows(IllegalArgumentException.class, () -> {
            var def = VdfLoader.load(baseJson, Map.of("length", 2.0, "rim_width", 3.0));
            VdfDefinitionRegistry.validate(def);
        });
    }

    @Test
    @DisplayName("[P2] Actual dome dimensions are accurately contained in RenderBounds")
    void testActualDomeDimensionsContainedInRenderBounds() throws Exception {
        String json = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));
        var def = VdfLoader.load(json, Map.of());
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 12345L);

        var bounds = new RenderBounds();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.empty);
        assertFalse(bounds.unknown);

        // Actual dome has rc=1.2, eps=1.0, len=2.5. Max radius = sqrt(2 * 1.2 * 2.5) = 2.4494897...
        double expectedMaxR = QuadricProfileMath.radiusAt(2.5, 1.2, 1.0);
        assertEquals(Math.sqrt(6.0), expectedMaxR, 1e-6);

        // Verify bounds enclose the full lateral flare, not just the 1.0 block placeholder
        assertTrue(bounds.minX <= -expectedMaxR + 1e-4, "bounds.minX (" + bounds.minX + ") must enclose -expectedMaxR (-" + expectedMaxR + ")");
        assertTrue(bounds.maxX >= expectedMaxR - 1e-4, "bounds.maxX (" + bounds.maxX + ") must enclose +expectedMaxR (" + expectedMaxR + ")");
        assertTrue(bounds.minY <= -expectedMaxR + 1e-4, "bounds.minY (" + bounds.minY + ") must enclose -expectedMaxR (-" + expectedMaxR + ")");
        assertTrue(bounds.maxY >= expectedMaxR - 1e-4, "bounds.maxY (" + bounds.maxY + ") must enclose +expectedMaxR (" + expectedMaxR + ")");

        // Test containment: 100% of emitted vertices from QuadricDomeRenderer must lie inside bounds
        var mesh = new QuadricDomeMeshBuffer(16, 32);
        mesh.generateMesh(1.2, 1.0, 2.5, 0.4, 8, 16, 1, 1, 1, 0.12f, 0.95f);
        var renderer = new QuadricDomeRenderer();
        var consumer = new RecordedConsumer();

        // Apex at (0, 0, 0), moving along +Z (0, 0, 1) with camera at origin
        renderer.renderDome(consumer, mesh, 0, 0, 0, 0, 0, 1, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        for (float[] p : consumer.vertices) {
            assertTrue(p[0] >= bounds.minX - 1e-4 && p[0] <= bounds.maxX + 1e-4,
                    "Vertex X=" + p[0] + " must be inside bounds [" + bounds.minX + ", " + bounds.maxX + "]");
            assertTrue(p[1] >= bounds.minY - 1e-4 && p[1] <= bounds.maxY + 1e-4,
                    "Vertex Y=" + p[1] + " must be inside bounds [" + bounds.minY + ", " + bounds.maxY + "]");
            assertTrue(p[2] >= bounds.minZ - 1e-4 && p[2] <= bounds.maxZ + 1e-4,
                    "Vertex Z=" + p[2] + " must be inside bounds [" + bounds.minZ + ", " + bounds.maxZ + "]");
        }
    }

    @Test
    @DisplayName("[P2] Long tilted quadric domes in arbitrary directions are 100% contained in RenderBounds")
    void testLongTiltedDomeContainedInRenderBounds() throws Exception {
        String baseJson = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));
        double[] testLengths = {2.5, 10.0, 25.0};
        List<Vec3> testDirections = List.of(
                new Vec3(0, 0, 1),
                new Vec3(1, 0, 1),
                new Vec3(0, 1, 1),
                new Vec3(1, 1, 1),
                new Vec3(-2, 3, -1),
                new Vec3(0.5, -1.5, 2.0)
        );

        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(16, 32);

        for (double len : testLengths) {
            var obj = com.google.gson.JsonParser.parseString(baseJson).getAsJsonObject();
            obj.getAsJsonObject("default_parameters").addProperty("length", len);
            var def = VdfLoader.load(obj.toString(), Map.of());
            mesh.generateMesh(1.2, 1.0, len, 0.4, 8, 16, 1.0f, 1.0f, 1.0f, 0.12f, 0.95f);

            for (Vec3 dir : testDirections) {
                var instance = new VdfInstance(def, Vec3.ZERO, dir, Map.of(), 499L);
                instance.tick(0.05);
                instance.prepareRender(1.0f);
                instance.sampleComponent(0, 1.0f);

                var bounds = new RenderBounds();
                bounds.sample(instance, 1.0f);

                assertFalse(bounds.empty, "Bounds must not be empty for direction " + dir);
                assertFalse(bounds.unknown, "Bounds must not be unknown for direction " + dir);

                var s = instance.sample;
                double[] basis = new double[9];
                var component = def.components().get(instance.current.ids[0]);
                dev.vdfrunrender.runtime.TransformAssembler.into(s, instance.pose.basis,
                        instance.core().orientationSpace(component) != dev.archetype.vfx.core.Model.Space.WORLD, basis);
                instance.transformAttachmentBasis(basis, 1.0f);

                var consumer = new RecordedConsumer();
                renderer.renderDome(consumer, mesh, s.x, s.y, s.z,
                        basis[6], basis[7], basis[8], s.scaleX, s.scaleZ, Vec3.ZERO, new Matrix4f(), 1.0f, false);

                for (float[] p : consumer.vertices) {
                    double errX = Math.max(bounds.minX - p[0], p[0] - bounds.maxX);
                    double errY = Math.max(bounds.minY - p[1], p[1] - bounds.maxY);
                    double errZ = Math.max(bounds.minZ - p[2], p[2] - bounds.maxZ);
                    double maxErr = Math.max(Math.max(errX, errY), errZ);

                    assertTrue(maxErr <= 1e-5,
                            String.format(java.util.Locale.ROOT,
                                    "Emitted vertex (%.4f, %.4f, %.4f) outside bounds [X: %.4f..%.4f, Y: %.4f..%.4f, Z: %.4f..%.4f] by %.6f for len=%.1f dir=%s",
                                    p[0], p[1], p[2], bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ, maxErr, len, dir));
                }
            }
        }
    }

    @Test
    @DisplayName("[P2] RenderQuality accurately budgets dome triangle vertices in both normal and wireframe modes")
    void testRenderQualityAccuratelyBudgetsDomeTriangles() throws Exception {
        // Default preset: rings=8, sectors=16
        // triangles = 16 + (8 - 1) * 16 * 2 = 16 + 224 = 240
        // Normal mode: 240 * 3 = 720 vertices
        // Wireframe mode: 240 * 6 = 1,440 vertices
        assertEquals(720L, ShockwaveDome.domeVertices(8, 16, false));
        assertEquals(1440L, ShockwaveDome.domeVertices(8, 16, true));

        // Reduced LOD tier (e.g. sectors reduced from 16 to 8, rings from 8 to 4)
        // triangles = 8 + (4 - 1) * 8 * 2 = 8 + 48 = 56
        // Normal mode: 56 * 3 = 168 vertices
        // Wireframe mode: 56 * 6 = 336 vertices
        assertEquals(168L, ShockwaveDome.domeVertices(4, 8, false));
        assertEquals(336L, ShockwaveDome.domeVertices(4, 8, true));
    }

    @Test
    @DisplayName("QuadricDomeRenderer generates and submits triangles matching audit scene parameters")
    void testDomeRendererSubmitsAuditSceneGeometry() throws Exception {
        String json = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));
        var def = VdfLoader.load(json, Map.of());

        double rc = def.defaultParameters().getOrDefault("rc", 1.2);
        double eps = def.defaultParameters().getOrDefault("epsilon", 1.0);
        double len = def.defaultParameters().getOrDefault("length", 2.0);
        double rimW = def.defaultParameters().getOrDefault("rim_width", 0.4);
        int rings = (int) Math.round(def.defaultParameters().getOrDefault("rings", 8.0));
        int sectors = (int) Math.round(def.defaultParameters().getOrDefault("sectors", 16.0));
        float bodyA = (float) (double) def.defaultParameters().getOrDefault("body_alpha", 0.12);
        float rimA = (float) (double) def.defaultParameters().getOrDefault("rim_alpha", 0.95);

        var mesh = new QuadricDomeMeshBuffer(16, 32);
        mesh.generateMesh(rc, eps, len, rimW, rings, sectors, 0.65f, 0.85f, 1.0f, bodyA, rimA);

        var renderer = new QuadricDomeRenderer();
        var consumer = new RecordedConsumer();

        renderer.renderDome(consumer, mesh, 10.0, 64.0, 20.0, 0.0, 0.0, 1.0, 1.0, 1.0, new Vec3(10, 64, 25), new Matrix4f(), 1.0f, false);

        int expectedVertices = mesh.getTriangleCount() * 3;
        assertEquals(expectedVertices, consumer.vertices.size(), "Renderer must emit 3 vertices per triangle");
    }

    @Test
    @DisplayName("Wireframe mode emits 6 vertices (3 line segments) per triangle")
    void testWireframeOverlayEmitsLines() throws Exception {
        String json = Files.readString(SCENES.resolve("shockwave_dome.vdf.json"));
        var def = VdfLoader.load(json, Map.of());

        var mesh = new QuadricDomeMeshBuffer(8, 16);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.3, 4, 8, 1.0f, 1.0f, 1.0f, 0.1f, 1.0f);

        var renderer = new QuadricDomeRenderer();
        var consumer = new RecordedConsumer();

        renderer.renderDome(consumer, mesh, 0, 0, 0, 1, 0, 0, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, true);

        int expectedLinesVertices = mesh.getTriangleCount() * 6;
        assertEquals(expectedLinesVertices, consumer.vertices.size(), "Wireframe mode must emit 6 vertices per triangle");
    }
}
