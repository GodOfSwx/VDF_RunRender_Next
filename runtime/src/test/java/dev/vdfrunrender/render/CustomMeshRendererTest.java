package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.CustomMeshResources;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A CUSTOM_MESH renderer + ownership regression (review A3-2: đúng quy
 * ước backend — column-major, per-axis scale, camera-relative, wire cạnh
 * thật, bounds zero-alloc).
 *
 * Toàn bộ pipeline dùng fixture payload — KHÔNG phải ObjLoader thật; không
 * claim bake/reload thật đã kiểm.
 */
class CustomMeshRendererTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"runrender:g6a_r","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/g6a_r.obj"}],
             "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** Rotation 90° quanh Y (column-major quy ước backend): X→−Z, Z→X. */
    private static final double[] ROT_Y90 = {0, 0, 1, 0, 1, 0, -1, 0, 0};

    private static VdfDefinitionRegistry.Snapshot snapshotWith(int quads) {
        var defs = new LinkedHashMap<net.minecraft.resources.ResourceLocation, dev.archetype.vfx.core.Model.Definition>();
        defs.put(net.minecraft.resources.ResourceLocation.parse("runrender:g6a_r"), VdfLoader.load(BASE));
        return VdfDefinitionRegistry.bindCustomMeshesForTest(defs,
                Map.<net.minecraft.resources.ResourceLocation,String>of(), 1L,
                resource -> CustomMeshResources.fixtureMesh(quads),
                new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
    }

    record Sample(double x, double y, double z, double scaleX, double scaleY, double scaleZ, float colorR, float colorG, float colorB, double opacity)
            implements CustomMeshRenderer.ComponentSampleView {}

    private static final Sample SAMPLE = new Sample(10, 20, 30, 1, 1, 1, 1, 1, 1, 1);

    /** Consumer thu vertex (x,y,z) list — cùng pattern spline test. */
    private static final class Points implements VertexConsumer {
        final List<float[]> values = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) { values.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void countProviderReturnsQuadCountTimesFourAndWireDoubles() {
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(5);
        assertEquals(5 * 4, renderer.colorVertices(mesh));
        assertEquals(5 * 4 * 2, renderer.wireVertices(mesh));
    }

    @Test
    void submitEmitsEveryQuadCornerExactlyOnce() {
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(3);
        var points = new Points();
        var camera = new Vec3(0, 0, 0);
        renderer.submit(points, mesh, SAMPLE, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, camera, new Matrix4f(), false);
        assertEquals(3 * 4, points.values.size(), "3 quads ⇒ 12 vertex submissions");
    }

    @Test
    void wireEmitsRealEdgesNotRepeatedCorners() {
        // Review A3-3: wire phải phát CẠNH THẬT — mỗi quad 8 vertex tạo
        // 4 cạnh nối (0,1),(1,2),(2,3),(3,0); KHÔNG có cạnh zero-length.
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(1); // 1 quad: x∈[0,1], y∈[0,1]
        var points = new Points();
        var atOrigin = new Sample(0, 0, 0, 1, 1, 1, 1, 1, 1, 1);
        renderer.submit(points, mesh, atOrigin, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                new Vec3(0, 0, 0), new Matrix4f(), true);
        assertEquals(8, points.values.size(), "1 quad wire ⇒ 8 vertex (4 cạnh × 2)");
        int zeroLength = 0;
        for (int e = 0; e < 4; e++) {
            var a = points.values.get(e * 2);
            var b = points.values.get(e * 2 + 1);
            if (a[0] == b[0] && a[1] == b[1] && a[2] == b[2]) zeroLength++;
        }
        assertEquals(0, zeroLength, "wire không được phát cạnh zero-length");
        // Cạnh 0: (0,0)→(1,0) — đúng corner-pair (0,1).
        var first = points.values.get(0);
        var second = points.values.get(1);
        assertEquals(0f, first[0], 1e-6f);
        assertEquals(1f, second[0], 1e-6f);
    }

    @Test
    void rotation90DegreesIsNotTransposed() {
        // Review A3-3: oracle xoay 90° — quy ước backend column-major:
        // world = M×local với M cột-major (matrix[0/3/6] cho X). Điểm
        // (1,0,0) sau ROT_Y90 phải → (0,0,1) (không phải transpose
        // (0,0,-1)). fixtureMesh quad 0 có corner (1,0,0) và (1,1,0).
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(1);
        var points = new Points();
        renderer.submit(points, mesh, SAMPLE, ROT_Y90, new Vec3(0, 0, 0), new Matrix4f(), false);
        // corner (1,0,0): x=1,y=0,z=0 → 期望 (0,0,1)+position.
        boolean sawRotated = false;
        for (var p : points.values) {
            if (Math.abs(p[0] - (SAMPLE.x + 0)) < 1e-4 && Math.abs(p[1] - (SAMPLE.y + 0)) < 1e-4
                    && Math.abs(p[2] - (SAMPLE.z + 1)) < 1e-4) sawRotated = true;
        }
        assertTrue(sawRotated, "corner (1,0,0) xoay 90°Y phải đến (0,0,1) — sai nếu transpose");
    }

    @Test
    void perAxisScaleAppliesIndependently() {
        // Review A3-3: scale riêng từng trục — sx=2, sz=3: corner (1,1,0)
        // phải → (2,1,0); KHÔNG dùng một scale chung.
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(1);
        var points = new Points();
        var scaled = new Sample(0, 0, 0, 2, 1, 3, 1, 1, 1, 1);
        renderer.submit(points, mesh, scaled, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                new Vec3(0, 0, 0), new Matrix4f(), false);
        boolean sawScaledCorner = false;
        for (var p : points.values) {
            if (Math.abs(p[0] - 2.0) < 1e-5 && Math.abs(p[1] - 1.0) < 1e-5 && Math.abs(p[2]) < 1e-5)
                sawScaledCorner = true;
        }
        assertTrue(sawScaledCorner, "corner (1,1,0)×(sx=2,sy=1,sz=3) phải → (2,1,0)");
    }

    @Test
    void negativeScaleMirrorsThroughBasis() {
        // signed scale âm qua basis — corner (1,0,0) với sx=-1 phải → (-1,0,0).
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(1);
        var points = new Points();
        var mirrored = new Sample(0, 0, 0, -1, 1, 1, 1, 1, 1, 1);
        renderer.submit(points, mesh, mirrored, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                new Vec3(0, 0, 0), new Matrix4f(), false);
        boolean sawMirror = false;
        for (var p : points.values) if (Math.abs(p[0] + 1.0) < 1e-5 && Math.abs(p[1]) < 1e-5) sawMirror = true;
        assertTrue(sawMirror, "sx=-1 phải mirror corner (1,0,0) → (-1,0,0)");
    }

    @Test
    void cameraRelativeSubmitSubtractsCameraPosition() {
        // Camera xa (100,200,300): submit phải trừ camera — vertex
        // world (10,20,31) phát ra (-90,-180,-269).
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(1);
        var points = new Points();
        renderer.submit(points, mesh, SAMPLE, ROT_Y90, new Vec3(100, 200, 300), new Matrix4f(), false);
        boolean sawRelative = false;
        for (var p : points.values) {
            if (Math.abs(p[0] - (SAMPLE.x - 100)) < 1e-3 && Math.abs(p[2] - (SAMPLE.z + 1 - 300)) < 1e-3)
                sawRelative = true;
        }
        assertTrue(sawRelative, "camera-relative: world (10,20,31) − camera (100,200,300)");
    }

    @Test
    void boundsEncloseRotatedAabbNotAxisSplit() {
        // Xoay 90°Y với ROT_Y90 = {0,0,1, 0,1,0, −1,0,0} (column-major:
        // cột X=(0,0,1), Y=(0,1,0), Z=(−1,0,0)): world = M×local ⇒
        // wx=−pz, wy=py, wz=+px. AABB local x∈[0,2],y∈[0,1],z=0 ⇒
        // world x=0, y∈[0,1], z∈[0,2]. Đọc transpose sẽ cho world-x≠0 —
        // assertion maxX==0 bắt đúng transpose.
        var renderer = new CustomMeshRenderer();
        var mesh = CustomMeshResources.fixtureMesh(2);
        var bounds = new RenderBounds();
        renderer.boundsInto(bounds, mesh, new Vec3(0, 0, 0), ROT_Y90, 1, 1, 1);
        assertTrue(bounds.maxX() <= 0.0 + 1e-9, "x local không đóng góp world-x sau xoay này: " + bounds.maxX());
        assertTrue(bounds.maxY() >= 1.0 - 1e-9, "y giữ ≥1: " + bounds.maxY());
        assertTrue(bounds.maxZ() >= 2.0 - 1e-9, "x local 2 → world-z (dấu theo ma trận): " + bounds.maxZ());
        assertTrue(bounds.minZ() >= -1e-9, "z local 0 → world-z ≥ 0: " + bounds.minZ());
    }

    // ===== Ownership (giữ từ A3-1) =====

    @Test
    void ownershipInstancePinsMeshAcrossSnapshotChange() {
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var snapshotA = snapshotWith(2);
            var effect = new VdfInstance(VdfLoader.load(BASE), Vec3.ZERO, new Vec3(0, 0, 1),
                    Map.of(), 499L, null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET,
                    null, null, snapshotA);
            var meshA = effect.pinnedCustomMesh("g");
            assertEquals(2, meshA.quadCount());

            var snapshotB = snapshotWith(7);
            var second = new VdfInstance(VdfLoader.load(BASE), Vec3.ZERO, new Vec3(0, 0, 1),
                    Map.of(), 499L, null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET,
                    null, null, snapshotB);
            assertSame(meshA, effect.pinnedCustomMesh("g"), "instance cũ pin giữ mesh A");
            assertNotSame(meshA, second.pinnedCustomMesh("g"), "instance mới nhận payload B");
        } finally { manager.stopAll(); }
    }

    @Test
    void neverBakedResourceRejectsPlayAtConstructionPoint() {
        var empty = new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L);
        assertThrows(IllegalStateException.class, () -> new VdfInstance(VdfLoader.load(BASE),
                Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L, null,
                dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET, null, null, empty),
                "chưa từng hợp lệ ⇒ từ chối tại điểm kiểm constructor");
    }
}
