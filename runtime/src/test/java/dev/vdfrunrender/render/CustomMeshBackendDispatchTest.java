package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.CustomMeshResources;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A vòng 3 — lỗi 1: CUSTOM_MESH phải dispatch TỚI, không rơi
 * "Unsupported basic geometry".
 *
 * RANH GIỚI (ghi rõ, không claim): backend render() đầy đủ cần
 * PlaybackRenderTypes static-init → RenderType chain → vanilla/NeoForge
 * registries cần môi trường mod-loaded (client); JUnit headless của logic
 * gate KHÔNG khởi tạo được (đã thực nghiệm: ExceptionInInitializerError
 * "Not bootstrapped" từ SoundEvents qua RenderStateShard, Bootstrap
 * vanilla không đủ trong ModDev test-worker). Do đó oracle này kiểm CẤU
 * TRÚC dispatch qua hàm chọn mesh được tách (chooseCustomMeshPath) + toàn
 * luồng manager→playDefinition→pin→submit TRƯỚC RenderTypes (customMesh
 * Renderer.submit chạy trực tiếp — không đụng RenderTypes).
 *
 * render() đầy đủ qua client thật: client probe sau (gl-tag/probe) — KHÔNG
 * claim từ file này.
 */
class CustomMeshBackendDispatchTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"runrender:g6a_be","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/g6a_be.obj"}],
             "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static VdfDefinitionRegistry.Snapshot snapshotWith(int quads) {
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(ResourceLocation.parse("runrender:g6a_be"), VdfLoader.load(BASE));
        return VdfDefinitionRegistry.bindCustomMeshesForTest(defs, Map.of(), 1L,
                resource -> CustomMeshResources.fixtureMesh(quads),
                new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
    }

    @Test
    void meshSelectionRecognizesCustomMeshBeforeUnsupportedFallback() {
        // Lỗi 1 oracle cấu trúc: nhánh chọn mesh của backend phải trả
        // PATH_CUSTOM (không phải throw "Unsupported basic geometry") cho
        // CUSTOM_MESH — trước đâyCUSTOM_MESH rơi else-throw (unreachable).
        var custom = (Model.CustomMeshGeometry) VdfLoader.load(BASE)
                .geometries().get("g").spec();
        assertEquals(BasicRenderBackend.MeshPath.CUSTOM,
                BasicRenderBackend.meshPathFor(custom),
                "CUSTOM_MESH phải chọn đường CUSTOM — không rơi Unsupported");
        // Các geometry khác giữ đường cũ (không regression):
        assertEquals(BasicRenderBackend.MeshPath.BASIC,
                BasicRenderBackend.meshPathFor(new Model.CubeGeometry(1, null)));
        var spline = (Model.GeometrySpec) VdfLoader.load("""
                {"vdf_version":1,"id":"x","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH","control_points":[[0,0,0],[0,1,0]],"section":"CIRCLE","section_sides":3,"width":1,"depth":1,"subdivisions":2,"capped":false}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).geometries().get("g").spec();
        assertEquals(BasicRenderBackend.MeshPath.SPLINE, BasicRenderBackend.meshPathFor(spline));
        var field = new Model.ParticleFieldGeometry(16, Model.ParticleShape.CYLINDER, 1, 2, 0, 10, 1, 2, Model.ParticleTrajectory.VERTICAL_SURGE, 0, 0, java.util.List.of());
        assertEquals(BasicRenderBackend.MeshPath.PARTICLE_FIELD, BasicRenderBackend.meshPathFor(field));
        assertEquals(BasicRenderBackend.MeshPath.PROCEDURAL,
                BasicRenderBackend.meshPathFor(new Model.MetaballMeshGeometry(java.util.List.of(
                        new Model.MetaballBall(Model.Vec3.ZERO, 1.0),
                        new Model.MetaballBall(new Model.Vec3(2, 0, 0), 1.0)
                ), 0.3, 16)));
        assertEquals(BasicRenderBackend.MeshPath.PROCEDURAL,
                BasicRenderBackend.meshPathFor(new Model.SdfMeshGeometry(
                        java.util.List.of(new Model.SdfSphere(Model.Vec3.ZERO, 1.0, Model.Vec3.ZERO)),
                        java.util.List.of(), 16, null, Model.SdfNormalMode.SMOOTH)));
        assertThrows(IllegalArgumentException.class,
                () -> BasicRenderBackend.meshPathFor(new Model.BillboardGeometry(1, 1)),
                "BILLBOARD geometry không thuộc meshPathFor");
    }

    @Test
    void fullManagerPlayPinAndSubmitRunsBeforeRenderTypesBoundary() {
        // Toàn luồng TRƯỚC RenderTypes: manager.playDefinition (validate +
        // pin) → tick → sample → customMeshRenderer.submit trực tiếp với
        // consumer ghi — chứng minh dispatch data path chạy; phần còn lại
        // (RenderTypes/buffer) là client ranh giới.
        var original = VdfDefinitionRegistry.INSTANCE.snapshot();
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var bound = snapshotWith(2);
            VdfDefinitionRegistry.applyForTest(bound);
            var effect = manager.playDefinition(VdfLoader.load(BASE), Vec3.ZERO,
                    new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var pinned = effect.pinnedCustomMesh("g");
            assertNotNull(pinned, "pin qua playDefinition (đường manager thật)");
            assertEquals(2, pinned.quadCount());

            // Submit qua renderer thật — consumer ghi vertex:
            var renderer = new CustomMeshRenderer();
            int[] count = {0};
            var recording = new com.mojang.blaze3d.vertex.VertexConsumer() {
                @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { count[0]++; return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(float r, float g, float b, float a) { return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
                @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
            };
            var sampleView = new SampleViewOf(effect.sample);
            renderer.submit(recording, pinned, sampleView,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertEquals(2 * 4, count[0], "submit phát đủ 8 vertex cho 2 quads");
        } finally {
            VdfDefinitionRegistry.applyForTest(original);
            manager.stopAll();
        }
    }

    /** Adapter ComponentSample→SampleView (không copy). */
    private record SampleViewOf(dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s)
            implements CustomMeshRenderer.ComponentSampleView {
        @Override public double x() { return s.x; }
        @Override public double y() { return s.y; }
        @Override public double z() { return s.z; }
        @Override public double scaleX() { return s.scaleX; }
        @Override public double scaleY() { return s.scaleY; }
        @Override public double scaleZ() { return s.scaleZ; }
        @Override public float colorR() { return (float) s.colorR; }
        @Override public float colorG() { return (float) s.colorG; }
        @Override public float colorB() { return (float) s.colorB; }
        @Override public double opacity() { return s.opacity; }
    }
}
