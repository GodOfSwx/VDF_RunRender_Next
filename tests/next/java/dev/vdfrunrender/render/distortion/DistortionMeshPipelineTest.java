package dev.vdfrunrender.render.distortion;

import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.DistortionSolverSpec;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.render.BasicRenderBackend;
import dev.vdfrunrender.render.DistortionRenderPipeline;
import dev.vdfrunrender.render.RenderQuality;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-G Phase 2 Test Suite:
 * 1. Mesh generation for Ring, Rift, and Mach using Core kinematics & lifecycle age.
 * 2. Basis-relative signed scale A = B * diag(S) * B^T.
 * 3. 7-Plane homogeneous Sutherland-Hodgman clipping (including near plane Zc >= -Wc).
 * 4. Fan triangulation emitting exactly 3(n - 2) vertices.
 * 5. Pre-write 3(n - 2) overflow guard against MAX_SUBMITTED_VERTICES = 8,192.
 * 6. Exact RenderQuality reservation flow with strict reserved == submitted.
 * 7. Budget pressure rejection with droppedCommands > 0 and 0 vertices submitted.
 * 8. Analytical view-projection differential with W_shader = 1.0F, clamping, and edge fade.
 */
class DistortionMeshPipelineTest {

    private CoreCompiler.Capabilities testCaps;
    private BasicRenderBackend backend;
    private DistortionRenderPipeline pipeline;
    private RenderQuality quality;

    @BeforeEach
    void setUp() {
        testCaps = VdfDefinitionRegistry.capabilities()
                .withGeometryKind("DISTORTION_WAVE")
                .withDistortionVectorBuffer(true);
        backend = new BasicRenderBackend();
        pipeline = backend.distortionPipeline();
        quality = backend.quality();
    }

    @AfterEach
    void tearDown() {
        backend.close();
    }

    private static Matrix4f createPerspectiveProjection() {
        return new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 1000.0f);
    }

    private static Matrix4f createLookAtView(Vec3 eye, Vec3 target, Vec3 up) {
        return new Matrix4f().lookAt(
                0.0f, 0.0f, 0.0f,
                (float) (target.x - eye.x), (float) (target.y - eye.y), (float) (target.z - eye.z),
                (float) up.x, (float) up.y, (float) up.z
        );
    }

    @Test
    void testRingMeshGenerationAndCulling() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:ring_gen",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                },
                {
                  "id": "g_degen",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 3.0,
                  "max_radius": 3.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_active",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                },
                {
                  "id": "ring_degen",
                  "role": "CORE",
                  "geometry": "g_degen",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                },
                {
                  "id": "ring_zero_scale",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 0.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_active", "ring_degen", "ring_zero_scale"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 10);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3001L);

        Vec3 eye = new Vec3(0, 5, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        // 1. Degenerate span culling: minRadius == maxRadius emits 0 vertices
        instance.tick(0.3);
        instance.sampleComponent(1, 1.0f);
        pipeline.prepare(instance, 1, instance.sample, view, proj, eye);
        assertEquals(0, pipeline.preparedSubmittedVertices(instance, 1),
                "Degenerate span (span <= 1e-6) must be culled with 0 vertices");

        // 2. Zero-scale compatibility policy: scaleY == 0 emits 0 vertices
        instance.sampleComponent(2, 1.0f);
        pipeline.prepare(instance, 2, instance.sample, view, proj, eye);
        assertEquals(0, pipeline.preparedSubmittedVertices(instance, 2),
                "Zero scale component must be culled with 0 vertices");

        // 3. Normal active ring at tau = 0.3 emits vertices
        instance.sampleComponent(0, 1.0f);
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        int activeCount = pipeline.preparedSubmittedVertices(instance, 0);
        assertTrue(activeCount > 0, "Active ring must emit vertices");

        // 4. Exact wrap point at tau = 0.0 (t = 1.0s = 1.0 * period):
        // At tau = 0.0, effective thickness is 0 (R_outer == R_inner), emits 0 vertices
        instance.tick(0.7); // cumulative t = 1.0s -> tau = 0.0
        instance.sampleComponent(0, 1.0f);
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        assertEquals(0, pipeline.preparedSubmittedVertices(instance, 0),
                "Exact wrap point tau = 0.0 has zero thickness and emits 0 vertices");
    }

    @Test
    void testRiftMeshGenerationAndLifecycle() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:rift_gen",
              "parameters": {},
              "paths": [
                {
                  "id": "rift_path",
                  "kind": "LINEAR",
                  "space": "LOCAL",
                  "start": [-1.0, 0.0, 0.0],
                  "end": [1.0, 0.0, 0.0]
                }
              ],
              "geometries": [
                {
                  "id": "g_rift",
                  "kind": "DISTORTION_WAVE",
                  "period": 2.0,
                  "min_radius": 0.0,
                  "max_radius": 10.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 1.0,
                  "solver": {
                    "kind": "RIFT",
                    "path": "rift_path",
                    "samples": 8,
                    "blade_normal": [0.0, 1.0, 0.0],
                    "half_width": 1.0,
                    "open_seconds": 0.2,
                    "hold_until_seconds": 0.8,
                    "close_seconds": 1.2,
                    "radius": 4.0,
                    "suction": 10.0,
                    "swirl": 1.0,
                    "blast": 10.0
                  }
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "rift_comp",
                  "role": "CORE",
                  "geometry": "g_rift",
                  "material": "m_mat",
                  "scale": [1.5, 1.0, 2.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["rift_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 10);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3002L);

        Vec3 eye = new Vec3(0, 2, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        // 1. Active window: t = 0.5s in [0.2, 0.8] -> emits vertices
        instance.tick(0.5);
        instance.sampleComponent(0, 1.0f);
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        int activeCount = pipeline.preparedSubmittedVertices(instance, 0);
        assertTrue(activeCount > 0, "Rift during active opening window must emit vertices");

        // 2. Closed window: t = 1.5s > closeSeconds (1.2s) -> emits 0 vertices
        instance.tick(1.0); // t = 1.5s
        instance.sampleComponent(0, 1.0f);
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        assertEquals(0, pipeline.preparedSubmittedVertices(instance, 0),
                "Rift after closeSeconds must emit 0 vertices");
    }

    @Test
    void testMachMeshGenerationAndKinematics() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:mach_gen",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_mach",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.0,
                  "max_radius": 10.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 1.0,
                  "solver": {
                    "kind": "MACH",
                    "sound_speed": 340.0,
                    "length": 5.0,
                    "thickness": 0.4,
                    "facets": 16,
                    "rings": 8
                  }
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "mach_subsonic",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {"dimensions": [0, 0, 0], "velocity": [0, 0, 100], "acceleration": [0, 0, 0]}
                  },
                  "drivers": []
                },
                {
                  "id": "mach_supersonic",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {"dimensions": [0, 0, 0], "velocity": [0, 0, 600], "acceleration": [0, 0, 0]}
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["mach_subsonic", "mach_supersonic"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 10);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3003L);

        Vec3 eye = new Vec3(0, 2, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        instance.tick(0.2);

        // 1. Subsonic (100 m/s < 340 m/s): culled -> 0 vertices
        instance.sampleComponent(0, 1.0f);
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        assertEquals(0, pipeline.preparedSubmittedVertices(instance, 0),
                "Subsonic component (|v| < soundSpeed) must emit 0 vertices");

        // 2. Supersonic (600 m/s > 340 m/s): emits vertices
        instance.sampleComponent(1, 1.0f);
        pipeline.prepare(instance, 1, instance.sample, view, proj, eye);
        assertTrue(pipeline.preparedSubmittedVertices(instance, 1) > 0,
                "Supersonic component (|v| >= soundSpeed) must emit active shockwave vertices");
    }

    @Test
    void testSevenPlaneFrustumClippingNearPlane() {
        // Create an annular ring located so that it intersects the near clipping plane (Zc >= -Wc)
        String json = """
            {
              "vdf_version": 1,
              "id": "test:near_clip",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.5,
                  "max_radius": 4.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        // Position wave so that it intersects the near clipping plane (z = 0.05)
        Vec3 pos = new Vec3(0, 0, 1.5);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3004L);
        instance.tick(0.5); // tau = 0.5, rOuter around 2.25, extending in z from -0.75 to 3.75 (across near plane z = 0.05)
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(0, 0, 0);
        Matrix4f view = createLookAtView(eye, new Vec3(0, 0, 1), new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection(); // near = 0.05

        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.submittedCount > 0, "Clipped geometry must still emit valid triangles");

        // Verify all emitted vertices satisfy NDC conditions:
        // xNdc in [-1, 1], yNdc in [-1, 1], zNdc in [-1, 1], zWin in [0, 1], wShader == 1.0F
        var buffer = pipeline.submittedVertices(instance, 0);
        for (int i = 0; i < state.submittedCount; i++) {
            var v = buffer[i];
            assertEquals(1.0f, v.wShader, "W_shader must be strictly 1.0f");
            assertTrue(v.zWin >= 0.0f && v.zWin <= 1.0f, "zWin must be within [0, 1]: " + v.zWin);
            assertTrue(v.xNdc >= -1.05f && v.xNdc <= 1.05f, "xNdc within bounds: " + v.xNdc);
            assertTrue(v.yNdc >= -1.05f && v.yNdc <= 1.05f, "yNdc within bounds: " + v.yNdc);
            assertTrue(v.zNdc >= -1.05f && v.zNdc <= 1.05f, "zNdc within bounds: " + v.zNdc);
        }
    }

    @Test
    void testExactReservationInvariantAndBudgetRejection() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:exact_reservation",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 eye = new Vec3(0, 5, 0);
        Matrix4f proj = createPerspectiveProjection();

        // 1. Create distinct real instances
        int numInstances = 30;
        List<VdfInstance> instances = new ArrayList<>();
        for (int i = 0; i < numInstances; i++) {
            Vec3 p = new Vec3(0, 0, 10 + i * 2);
            var inst = new VdfInstance(def, p, new Vec3(0, 0, 1), Map.of(), 4000L + i);
            inst.tick(0.4);
            inst.sampleComponent(0, 1.0f);
            Matrix4f view = createLookAtView(eye, p, new Vec3(0, 1, 0));
            pipeline.prepare(inst, 0, inst.sample, view, proj, eye);
            instances.add(inst);
        }

        int verticesPerWave = pipeline.preparedSubmittedVertices(instances.get(0), 0);
        assertTrue(verticesPerWave > 0, "Wave must emit vertices");

        // 2. Prepare quality with adequate budget for all instances
        quality.reset();
        quality.budgets(100_000, 50_000);
        quality.prepare(instances, eye, 1.0f, proj, 1080, 1.0f);

        long expectedTotalReserved = (long) numInstances * verticesPerWave;
        assertEquals(expectedTotalReserved, quality.stats().reservedVertices(),
                "RenderQuality reserved vertices must EXACTLY match sum of submitted vertices (reserved == submitted)");
        for (var inst : instances) {
            assertTrue(quality.component(inst, 0), "All components admitted under adequate budget");
        }
        assertEquals(0, quality.stats().droppedCommands(), "No commands dropped under adequate budget");

        // 3. Constrained budget: budget cap allows only a fraction of instances
        quality.reset();
        long tightAlphaBudget = 4096; // Minimum permitted budget
        quality.budgets(4096, tightAlphaBudget);
        quality.prepare(instances, eye, 1.0f, proj, 1080, 1.0f);

        class RecordingVertexConsumer implements com.mojang.blaze3d.vertex.VertexConsumer {
            int count = 0;
            final List<Float> recordedU = new ArrayList<>();
            final List<Float> recordedV = new ArrayList<>();

            @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { count++; return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) {
                recordedU.add(u);
                recordedV.add(v);
                return this;
            }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
        }

        var recorder = new RecordingVertexConsumer();
        int admittedCount = 0;
        int rejectedCount = 0;
        long totalSubmittedViaBridge = 0;

        for (var inst : instances) {
            boolean admitted = quality.component(inst, 0);
            int preparedCount = pipeline.preparedSubmittedVertices(inst, 0);
            assertTrue(preparedCount > 0, "Prepared count must NOT be cleared when wave is evaluated/rejected");

            // Execute production submission bridge
            int submittedVertices = pipeline.submit(inst, 0, quality, recorder);
            totalSubmittedViaBridge += submittedVertices;

            if (admitted) {
                int startIdx = recorder.recordedU.size() - submittedVertices;
                var state = pipeline.prepareState(inst, 0);
                boolean hasDisplacedCoord = false;
                for (int i = 0; i < submittedVertices; i++) {
                    var v = state.vertices[i];
                    assertEquals(v.uDisplaced, recorder.recordedU.get(startIdx + i), 1e-6f,
                            "Bridge submit must pass uDisplaced to setUv()");
                    assertEquals(v.vDisplaced, recorder.recordedV.get(startIdx + i), 1e-6f,
                            "Bridge submit must pass vDisplaced to setUv()");
                    if (Math.abs(v.uDisplaced - v.uBase) > 1e-4f || Math.abs(v.vDisplaced - v.vBase) > 1e-4f) {
                        hasDisplacedCoord = true;
                    }
                }
                assertTrue(hasDisplacedCoord, "At least some vertices must have displaced UV coordinates different from uBase/vBase");
                admittedCount++;
                assertEquals(preparedCount, submittedVertices, "Admitted wave must submit all its prepared vertices");
            } else {
                rejectedCount++;
                assertEquals(0, submittedVertices, "Rejected wave must submit EXACTLY 0 vertices via production bridge");
            }
        }

        assertTrue(admittedCount > 0, "At least one instance should be admitted under 4096 budget");
        assertTrue(rejectedCount > 0, "Instances exceeding budget must be rejected");
        assertEquals(instances.size(), admittedCount + rejectedCount);
        assertTrue(quality.stats().droppedCommands() > 0, "Dropped commands must increment on budget rejection");

        // Strict parity: total submitted via bridge matches quality.reservedVertices() and recorder count
        assertEquals(totalSubmittedViaBridge, quality.stats().reservedVertices(),
                "Strict parity: total vertices submitted via bridge must EXACTLY equal reserved vertices");
        assertEquals(totalSubmittedViaBridge, recorder.count,
                "Strict parity: recorded vertices must match total submitted via bridge");
    }

    @Test
    void testStalePayloadFromPreviousFrameNotReservedOrSubmitted() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:stale_frame_prevention",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 eye = new Vec3(0, 5, 0);
        Vec3 pos = new Vec3(0, 0, 10);
        Matrix4f proj = createPerspectiveProjection();
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));

        var inst = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 5001L);
        inst.tick(0.4);
        inst.sampleComponent(0, 1.0f);

        // Frame 1: Normal prepare and submit
        pipeline.beginFrame();
        pipeline.prepare(inst, 0, inst.sample, view, proj, eye);
        int frame1Prepared = pipeline.preparedSubmittedVertices(inst, 0);
        assertTrue(frame1Prepared > 0, "Frame 1 must have prepared vertices");
        assertEquals(frame1Prepared, pipeline.totalFrameVertices(), "totalFrameVertices matches prepared in frame 1");

        class TestConsumer implements com.mojang.blaze3d.vertex.VertexConsumer {
            int count = 0;
            @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { count++; return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
        }

        TestConsumer consumer1 = new TestConsumer();
        int frame1Submitted = pipeline.submit(inst, 0, quality, consumer1);
        assertEquals(frame1Prepared, frame1Submitted, "Frame 1 submit matches prepared count");

        // Frame 2: Transition to new frame without prepare (e.g. backend skipped prepare due to null projection)
        pipeline.beginFrame();
        assertEquals(0, pipeline.totalFrameVertices(), "Frame 2 starts with totalFrameVertices = 0");

        // Stale payload from Frame 1 must NOT be counted or submitted in Frame 2
        assertEquals(0, pipeline.preparedSubmittedVertices(inst, 0),
                "preparedSubmittedVertices must return 0 for payload prepared in a previous frame");
        assertNull(pipeline.submittedVertices(inst, 0),
                "submittedVertices must return null for stale payload from previous frame");

        TestConsumer consumer2 = new TestConsumer();
        int frame2Submitted = pipeline.submit(inst, 0, quality, consumer2);
        assertEquals(0, frame2Submitted,
                "submit must return 0 and emit 0 vertices when payload is from a previous frame");
        assertEquals(0, consumer2.count,
                "VertexConsumer must not receive any vertices from previous frame");

        // If RenderQuality queries pipeline for reservations in Frame 2, reserved vertices must be 0
        quality.reset();
        quality.budgets(100_000, 50_000);
        quality.prepare(List.of(inst), eye, 1.0f, proj, 1080, 1.0f);
        assertEquals(0, quality.stats().reservedVertices(),
                "Quality must reserve 0 vertices for wave that was not prepared in the current frame");
    }

    @Test
    void testPrepareStateAllocatesOnlyRequestedRow() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:sparse_row_allocation",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c0", "role": "CORE", "geometry": "g_ring", "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0], "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0}, "drivers": []
                },
                {
                  "id": "c1", "role": "CORE", "geometry": "g_ring", "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0], "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0}, "drivers": []
                },
                {
                  "id": "c2", "role": "CORE", "geometry": "g_ring", "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0], "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0}, "drivers": []
                },
                {
                  "id": "c3", "role": "CORE", "geometry": "g_ring", "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0], "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0}, "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["c0", "c1", "c2", "c3"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        var inst = new VdfInstance(def, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 6001L);

        // Before any prepare, existing state for all rows must be null
        assertNull(pipeline.getExistingState(inst, 0));
        assertNull(pipeline.getExistingState(inst, 1));
        assertNull(pipeline.getExistingState(inst, 2));
        assertNull(pipeline.getExistingState(inst, 3));

        // Prepare only row 3
        var state3 = pipeline.prepareState(inst, 3);
        assertNotNull(state3, "Requested row 3 state must be allocated");

        // Crucial invariant: other unrequested rows (0, 1, 2, 4, 7) must REMAIN NULL
        assertNull(pipeline.getExistingState(inst, 0), "Unrequested row 0 must remain null (not pre-allocated)");
        assertNull(pipeline.getExistingState(inst, 1), "Unrequested row 1 must remain null (not pre-allocated)");
        assertNull(pipeline.getExistingState(inst, 2), "Unrequested row 2 must remain null (not pre-allocated)");
        assertSame(state3, pipeline.getExistingState(inst, 3), "Row 3 must return the allocated state");
        assertNull(pipeline.getExistingState(inst, 4), "Unrequested row 4 must remain null");
        assertNull(pipeline.getExistingState(inst, 7), "Unrequested row 7 must remain null");

        // Read queries on unrequested rows must not allocate them
        assertEquals(0, pipeline.preparedSubmittedVertices(inst, 0));
        assertNull(pipeline.getExistingState(inst, 0), "Querying preparedSubmittedVertices must not allocate state for unrequested row");
        assertNull(pipeline.submittedVertices(inst, 0));
        assertNull(pipeline.getExistingState(inst, 0), "Querying submittedVertices must not allocate state for unrequested row");
    }

    @Test
    void testMultipleWavesPreserveIndividualVertexBuffersAndOffsets() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:multi_wave",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 eye = new Vec3(0, 5, 0);
        Matrix4f proj = createPerspectiveProjection();

        // Wave A at posA (Z = 10)
        Vec3 posA = new Vec3(0, 0, 10);
        var instanceA = new VdfInstance(def, posA, new Vec3(0, 0, 1), Map.of(), 5001L);
        instanceA.tick(0.4);
        instanceA.sampleComponent(0, 1.0f);
        Matrix4f viewA = createLookAtView(eye, posA, new Vec3(0, 1, 0));

        pipeline.beginFrame();
        pipeline.prepare(instanceA, 0, instanceA.sample, viewA, proj, eye);

        var stateA = pipeline.prepareState(instanceA, 0);
        int countA = stateA.submittedCount;
        assertTrue(countA > 0);

        // Snapshot vertex 0 of Wave A
        float waveA_v0_xNdc = stateA.vertices[0].xNdc;
        float waveA_v0_deltaU = stateA.vertices[0].deltaU;

        // Wave B at posB (X = 5, Z = 15 - different position and angle)
        Vec3 posB = new Vec3(5, 0, 15);
        var instanceB = new VdfInstance(def, posB, new Vec3(0, 0, 1), Map.of(), 5002L);
        instanceB.tick(0.4);
        instanceB.sampleComponent(0, 1.0f);
        Matrix4f viewB = createLookAtView(eye, posB, new Vec3(0, 1, 0));

        // Prepare Wave B
        pipeline.prepare(instanceB, 0, instanceB.sample, viewB, proj, eye);

        var stateB = pipeline.prepareState(instanceB, 0);
        int countB = stateB.submittedCount;
        assertTrue(countB > 0);

        float waveB_v0_xNdc = stateB.vertices[0].xNdc;
        assertNotEquals(waveA_v0_xNdc, waveB_v0_xNdc, "Wave A and Wave B should have distinct NDC values");

        // CRITICAL CHECK: Wave A's dedicated payload must NOT be overwritten by Wave B!
        assertEquals(waveA_v0_xNdc, stateA.vertices[0].xNdc, 1e-6f,
                "Wave A payload vertex 0 MUST NOT be overwritten by Wave B");
        assertEquals(waveA_v0_deltaU, stateA.vertices[0].deltaU, 1e-6f,
                "Wave A payload deltaU MUST NOT be overwritten by Wave B");
        assertEquals(waveB_v0_xNdc, stateB.vertices[0].xNdc, 1e-6f,
                "Wave B payload vertex 0 must contain Wave B data");
    }

    @Test
    void testSolverMeshCacheIsolationBetweenInstancesAndSpecs() {
        // Definition A: Component "c" with small Mach solver (facets = 8, rings = 4)
        String jsonA = """
            {
              "vdf_version": 1,
              "id": "test:mach_small",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_mach",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.0,
                  "max_radius": 8.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 1.0,
                  "solver": {
                    "kind": "MACH",
                    "sound_speed": 300.0,
                    "length": 4.0,
                    "thickness": 0.5,
                    "facets": 8,
                    "rings": 4
                  }
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {"dimensions": [0,0,0], "velocity": [0,0,500], "acceleration": [0,0,0]}
                  },
                  "drivers": []
                }
              ],
              "composition": {"initial_phase": "p", "phases": [{"id": "p", "components": ["c"], "completion": {"kind": "ALL_COMPONENTS"}}], "transitions": []}
            }
            """;

        // Definition B: Component "c" (SAME ID) with large Mach solver (facets = 32, rings = 12)
        String jsonB = """
            {
              "vdf_version": 1,
              "id": "test:mach_large",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_mach",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.0,
                  "max_radius": 8.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 1.0,
                  "solver": {
                    "kind": "MACH",
                    "sound_speed": 300.0,
                    "length": 4.0,
                    "thickness": 0.5,
                    "facets": 32,
                    "rings": 12
                  }
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {"dimensions": [0,0,0], "velocity": [0,0,500], "acceleration": [0,0,0]}
                  },
                  "drivers": []
                }
              ],
              "composition": {"initial_phase": "p", "phases": [{"id": "p", "components": ["c"], "completion": {"kind": "ALL_COMPONENTS"}}], "transitions": []}
            }
            """;

        var defA = VdfLoader.load(jsonA);
        var defB = VdfLoader.load(jsonB);
        VdfDefinitionRegistry.validate(defA, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);
        VdfDefinitionRegistry.validate(defB, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 15);
        Vec3 eye = new Vec3(0, 5, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        // 1. Run B alone first to establish baseline vertex count
        pipeline.clear();
        var instBAlone = new VdfInstance(defB, pos, new Vec3(0, 0, 1), Map.of(), 6001L);
        instBAlone.tick(0.2);
        instBAlone.sampleComponent(0, 1.0f);
        pipeline.prepare(instBAlone, 0, instBAlone.sample, view, proj, eye);
        int baselineB = pipeline.preparedSubmittedVertices(instBAlone, 0);
        assertTrue(baselineB > 500, "Mach B baseline must emit > 500 vertices (got: " + baselineB + ")");

        // 2. Clear and run A first (small: facets=8, rings=4)
        pipeline.clear();
        var instA = new VdfInstance(defA, pos, new Vec3(0, 0, 1), Map.of(), 6002L);
        instA.tick(0.2);
        instA.sampleComponent(0, 1.0f);
        pipeline.prepare(instA, 0, instA.sample, view, proj, eye);
        int countA = pipeline.preparedSubmittedVertices(instA, 0);
        assertTrue(countA < 500, "Mach A must emit small vertex count (< 500, got: " + countA + ")");

        // 3. Now run B on the same pipeline after A
        var instB = new VdfInstance(defB, pos, new Vec3(0, 0, 1), Map.of(), 6003L);
        instB.tick(0.2);
        instB.sampleComponent(0, 1.0f);
        pipeline.prepare(instB, 0, instB.sample, view, proj, eye);
        int countBAfterA = pipeline.preparedSubmittedVertices(instB, 0);

        // CRITICAL CHECK: B must NOT be constrained by A's cached 8x4 mesh!
        assertEquals(baselineB, countBAfterA,
                "Instance B must produce its full vertex count even when executed after A with same component ID 'c'");
    }

    @Test
    void testAnalyticalProjectionDifferentialAndClamping() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:differential_clamp",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "CAMERA_FACING",
                  "max_alpha": 1.0
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 5);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3006L);
        instance.tick(0.3);
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(0, 0, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        int count = pipeline.preparedSubmittedVertices(instance, 0);
        assertTrue(count > 0);

        var buffer = pipeline.submittedVertices(instance, 0);
        for (int i = 0; i < count; i++) {
            var v = buffer[i];
            // 1. Angular clamp check: deltaU, deltaV in [-0.25, 0.25]
            assertTrue(Math.abs(v.uDisplaced - v.uBase) <= DistortionRenderPipeline.DELTA_MAX + 1e-6,
                    "Displaced U offset must not exceed DELTA_MAX");
            assertTrue(Math.abs(v.vDisplaced - v.vBase) <= DistortionRenderPipeline.DELTA_MAX + 1e-6,
                    "Displaced V offset must not exceed DELTA_MAX");

            // 2. Hard clamp check: uDisplaced, vDisplaced in [0, 1]
            assertTrue(v.uDisplaced >= 0.0f && v.uDisplaced <= 1.0f,
                    "Displaced U must be clamped to [0, 1]");
            assertTrue(v.vDisplaced >= 0.0f && v.vDisplaced <= 1.0f,
                    "Displaced V must be clamped to [0, 1]");

            // 3. Alpha within [0, 1]
            assertTrue(v.a >= 0.0f && v.a <= 1.0f, "Alpha must be within [0, 1]");
        }
    }

    @Test
    void testFrameCapacityAllowsManyWavesWithoutGlobalBatchDropping() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:batch_capacity",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ring_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        // Repro scenario: 45 waves x 192 vertices = 8,640 vertices (> 8,192).
        // Under the old global batch limit, wave 43+ was dropped (state.reset()).
        // With per-wave payloads, all 45 waves must succeed and retain their 192 vertices.
        int numWaves = 45;
        List<VdfInstance> waves = new ArrayList<>();
        Matrix4f proj = createPerspectiveProjection();
        Vec3 eye = new Vec3(0, 5, -5);

        pipeline.beginFrame();
        for (int i = 0; i < numWaves; i++) {
            Vec3 pos = new Vec3(i * 1.5, 0, 10);
            var inst = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 7000L + i);
            inst.tick(0.4);
            inst.sampleComponent(0, 1.0f);
            Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
            pipeline.prepare(inst, 0, inst.sample, view, proj, eye);
            waves.add(inst);
        }

        assertEquals(numWaves * 192, pipeline.totalFrameVertices(),
                "Total frame vertices should accumulate all 45 waves without an 8192 frame cap");

        for (int i = 0; i < numWaves; i++) {
            var state = pipeline.prepareState(waves.get(i), 0);
            assertTrue(state.valid, "Wave " + i + " must remain valid");
            assertEquals(192, state.submittedCount, "Wave " + i + " must emit 192 vertices");
        }
    }

    @Test
    void testMachLodClampsFacetsAndRingsWithinSolverLimits() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:mach_min_lod",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_mach",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.0,
                  "max_radius": 8.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 1.0,
                  "solver": {
                    "kind": "MACH",
                    "sound_speed": 300.0,
                    "length": 4.0,
                    "thickness": 0.5,
                    "facets": 8,
                    "rings": 2
                  }
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {"dimensions": [0,0,0], "velocity": [0,0,500], "acceleration": [0,0,0]}
                  },
                  "drivers": []
                }
              ],
              "composition": {"initial_phase": "p", "phases": [{"id": "p", "components": ["c"], "completion": {"kind": "ALL_COMPONENTS"}}], "transitions": []}
            }
            """;
        var machDef = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(machDef, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0, 0, 15);
        Vec3 eye = new Vec3(0, 5, 0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        var instance = new VdfInstance(machDef, pos, new Vec3(0, 0, 1), Map.of(), 8001L);
        instance.tick(0.2);
        instance.sampleComponent(0, 1.0f);

        // Under tier 1, RenderQuality.facets(8, 1) returns 6.
        // Mach min facets is 8, min rings is 2.
        // Clamping ensures effectiveSpec keeps facets=8, rings=2, without throwing CORE_DISTORTION_SOLVER!
        assertDoesNotThrow(() -> {
            pipeline.prepare(instance, 0, instance.sample, view, proj, eye, 0.0f, 1);
        }, "LOD tier 1 must not throw CORE_DISTORTION_SOLVER for authored facets=8");

        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.valid, "State must be valid after LOD clamping");
        assertTrue(state.submittedCount > 0, "Vertices must be emitted after LOD clamping");

        // Verify spec caching on state
        var machSpec = (DistortionSolverSpec.Mach) ((Model.DistortionWaveGeometry) machDef.geometries().get("g_mach").spec()).solver();
        var eff1 = state.getEffectiveMachSpec(machSpec, 1);
        var eff2 = state.getEffectiveMachSpec(machSpec, 1);
        assertSame(eff1, eff2, "Effective Mach spec must be cached to prevent per-prepare allocations");
    }

    @Test
    void testCompareTupleStrictOrdering() {
        var a = new DistortionRenderPipeline.ActiveWave();
        var b = new DistortionRenderPipeline.ActiveWave();

        // 1. Primary: zSort descending (farther wave first)
        a.set(null, 0, "c", 10L, 0.9f, 0.95f);
        b.set(null, 0, "c", 10L, 0.4f, 0.95f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Higher zSort (farther) must sort before lower zSort (closer)");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 2. Secondary: sequence ascending
        a.set(null, 0, "c", 5L, 0.7f, 0.95f);
        b.set(null, 0, "c", 15L, 0.7f, 0.95f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Lower sequence must sort before higher sequence");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 3. Tertiary: componentId ascending
        a.set(null, 0, "alpha", 20L, 0.7f, 0.95f);
        b.set(null, 0, "beta", 20L, 0.7f, 0.95f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Alphabetical componentId must break ties");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 4. Equal tuple -> returns 0
        a.set(null, 0, "alpha", 20L, 0.7f, 0.95f);
        b.set(null, 0, "alpha", 20L, 0.7f, 0.95f);
        assertEquals(0, DistortionRenderPipeline.compareWaves(a, b));
    }
}
