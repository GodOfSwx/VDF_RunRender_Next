package dev.vdfrunrender.render.distortion;

import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.DistortionSolverSpec;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import dev.vdfrunrender.render.BasicRenderBackend;
import dev.vdfrunrender.render.DistortionRenderPipeline;
import dev.vdfrunrender.render.RenderBounds;
import dev.vdfrunrender.render.RenderVisibility;
import dev.vdfrunrender.runtime.AttachmentTarget;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-G Phase 2 §5.2 Enclosure Verification:
 * Validates that for Ring, Rift, and Mach, every transformed world vertex P'_world
 * (after basis-relative signed scale A = B * diag(S) * B^T) strictly lies within
 * the computed RenderBounds (min <= P' <= max) under uniform, non-uniform,
 * and negative signed scale configurations.
 */
class DistortionBoundsEnclosureTest {

    private CoreCompiler.Capabilities testCaps;
    private BasicRenderBackend backend;
    private DistortionRenderPipeline pipeline;
    private RenderBounds bounds;

    @BeforeEach
    void setUp() {
        testCaps = VdfDefinitionRegistry.capabilities()
                .withGeometryKind("DISTORTION_WAVE")
                .withDistortionVectorBuffer(true);
        backend = new BasicRenderBackend();
        pipeline = backend.distortionPipeline();
        bounds = new RenderBounds();
        bounds.attachDistortionBoundsProvider((b, wave, s, basis, e, row) -> pipeline.boundsInto(b, wave, s, basis, e, row));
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
    void testRingRippleBoundsEncloseAllVertices() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:ring_enclosure",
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
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_wave",
                  "scale": [1.5, 2.0, 0.8],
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

        Vec3 pos = new Vec3(10.0, 5.0, -20.0);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 2001L);
        instance.tick(0.4); // t = 0.4s -> tau = 0.4
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(10.0, 15.0, -10.0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        // Prepare wave
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        // Compute bounds via real production path
        bounds.reset();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.isEmpty(), "Bounds must not be empty");
        assertFalse(bounds.isUnknown(), "Bounds must not be unknown");

        // Independent oracle comparison
        var wave = (Model.DistortionWaveGeometry) def.geometries().get("g_ring").spec();
        double maxScale = Math.max(Math.abs(instance.sample.scaleX),
                Math.max(Math.abs(instance.sample.scaleY), Math.abs(instance.sample.scaleZ)));
        double expectedR = wave.maxRadius() * maxScale;

        assertEquals(pos.x - expectedR, bounds.minX(), 1e-6);
        assertEquals(pos.x + expectedR, bounds.maxX(), 1e-6);
        assertEquals(pos.y - expectedR, bounds.minY(), 1e-6);
        assertEquals(pos.y + expectedR, bounds.maxY(), 1e-6);
        assertEquals(pos.z - expectedR, bounds.minZ(), 1e-6);
        assertEquals(pos.z + expectedR, bounds.maxZ(), 1e-6);
    }

    @Test
    void testRiftBoundsStrictlyEncloseWorldVertices() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:rift_enclosure",
              "parameters": {},
              "paths": [
                {
                  "id": "rift_centerline",
                  "kind": "LINEAR",
                  "space": "LOCAL",
                  "start": [-2.0, 0.0, 0.0],
                  "end": [2.0, 0.0, 0.0]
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
                  "max_alpha": 0.9,
                  "solver": {
                    "kind": "RIFT",
                    "path": "rift_centerline",
                    "samples": 8,
                    "blade_normal": [0.0, 1.0, 0.0],
                    "half_width": 1.5,
                    "open_seconds": 0.2,
                    "hold_until_seconds": 1.0,
                    "close_seconds": 1.8,
                    "radius": 4.0,
                    "suction": 10.0,
                    "swirl": 2.0,
                    "blast": 20.0
                  }
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "rift_comp",
                  "role": "CORE",
                  "geometry": "g_rift",
                  "material": "m_wave",
                  "scale": [1.2, 0.8, 1.5],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 3.0},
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

        Vec3 pos = new Vec3(50.0, 10.0, 50.0);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 2002L);
        instance.tick(0.5); // t = 0.5s (within open..hold)
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(50.0, 12.0, 40.0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.valid, "Rift prepare state must be valid");
        assertTrue(state.submittedCount > 0, "Rift must emit submitted vertices when active");

        bounds.reset();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.isEmpty());
        // Verify tight bounds enclosure via real bounds.sample path:
        assertTrue(bounds.minX() <= state.minWorldX + 1e-6);
        assertTrue(bounds.maxX() >= state.maxWorldX - 1e-6);
        assertTrue(bounds.minY() <= state.minWorldY + 1e-6);
        assertTrue(bounds.maxY() >= state.maxWorldY - 1e-6);
        assertTrue(bounds.minZ() <= state.minWorldZ + 1e-6);
        assertTrue(bounds.maxZ() >= state.maxWorldZ - 1e-6);
    }

    @Test
    void testMachBoundsStrictlyEncloseWorldVertices() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:mach_enclosure",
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
                    "sound_speed": 340.0,
                    "length": 6.0,
                    "thickness": 0.5,
                    "facets": 16,
                    "rings": 8
                  }
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "mach_comp",
                  "role": "CORE",
                  "geometry": "g_mach",
                  "material": "m_wave",
                  "scale": [1.5, 1.5, 1.5],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {
                      "dimensions": [0.0, 0.0, 0.0],
                      "velocity": [0.0, 0.0, 500.0],
                      "acceleration": [0.0, 0.0, 0.0]
                    }
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["mach_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        Vec3 pos = new Vec3(0.0, 100.0, 0.0);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 2003L);
        instance.tick(0.2); // v = 500 m/s > soundSpeed = 340 m/s (supersonic!)
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(0.0, 105.0, -10.0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.valid, "Mach state must be valid for supersonic motion");
        assertTrue(state.submittedCount > 0, "Mach must emit vertices for supersonic motion");

        bounds.reset();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.isEmpty());
        // Verify that bounds tightly enclose state min/max
        assertTrue(bounds.minX() <= state.minWorldX + 1e-6);
        assertTrue(bounds.maxX() >= state.maxWorldX - 1e-6);
        assertTrue(bounds.minY() <= state.minWorldY + 1e-6);
        assertTrue(bounds.maxY() >= state.maxWorldY - 1e-6);
        assertTrue(bounds.minZ() <= state.minWorldZ + 1e-6);
        assertTrue(bounds.maxZ() >= state.maxWorldZ - 1e-6);
    }

    @Test
    void testRiftEulerRotation90DegreesTransformsBounds() {
        // Rift with centerline from [-2, 0, 0] to [2, 0, 0] along X
        // Component has 90 deg Euler rotation around Y: rotation = [0.0, PI/2, 0.0]
        // Centerline transforms from X axis to Z axis: bounds Z should span [-2, 2], bounds X should be narrow (~1.0)
        String json = """
            {
              "vdf_version": 1,
              "id": "test:rift_euler_rotation",
              "parameters": {},
              "paths": [
                {
                  "id": "rift_centerline",
                  "kind": "LINEAR",
                  "space": "LOCAL",
                  "start": [-2.0, 0.0, 0.0],
                  "end": [2.0, 0.0, 0.0]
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
                  "max_alpha": 0.9,
                  "solver": {
                    "kind": "RIFT",
                    "path": "rift_centerline",
                    "samples": 8,
                    "blade_normal": [0.0, 1.0, 0.0],
                    "half_width": 0.5,
                    "open_seconds": 0.2,
                    "hold_until_seconds": 1.0,
                    "close_seconds": 1.8,
                    "radius": 4.0,
                    "suction": 10.0,
                    "swirl": 2.0,
                    "blast": 20.0
                  }
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "rift_comp",
                  "role": "CORE",
                  "geometry": "g_rift",
                  "material": "m_wave",
                  "rotation": [0.0, 1.5707963267948966, 0.0],
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 3.0},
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

        Vec3 pos = new Vec3(0.0, 0.0, 0.0);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3001L);
        instance.tick(0.5); // Active opening ratio

        bounds.reset();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.isEmpty(), "Bounds must not be empty");
        // Verify that X width is narrow (aperture width <= 1.5) and Z span is wide (centerline [-2, 2] >= 3.8)
        assertTrue(bounds.maxX() - bounds.minX() <= 1.5,
                "X span must be narrow (<= 1.5) due to 90 deg Y rotation, was " + (bounds.maxX() - bounds.minX()));
        assertTrue(bounds.maxZ() - bounds.minZ() >= 3.8,
                "Z span must be wide (>= 3.8) due to 90 deg Y rotation, was " + (bounds.maxZ() - bounds.minZ()));
        assertTrue(bounds.minZ() <= -1.9, "minZ must span to approx -2.0");
        assertTrue(bounds.maxZ() >= 1.9, "maxZ must span to approx +2.0");
        assertTrue(bounds.minX() >= -1.0 && bounds.maxX() <= 1.0, "X bounds must stay tightly around aperture width");
    }

    @Test
    void testNonUniformNegativeScaleBoundsEnclosure() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:ring_neg_scale",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 4.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "ring_comp",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_wave",
                  "scale": [2.0, 1.5, 0.8],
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

        Vec3 pos = new Vec3(10.0, 20.0, 30.0);
        var instance = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), 3002L);
        instance.tick(0.5);

        // Exercise signed scale with reflection (negative scaleY = -1.5)
        instance.sampleComponent(0, 1.0f);
        instance.sample.scaleY = -1.5;

        double[] basis = new double[]{
                instance.sample.rightX, instance.sample.rightY, instance.sample.rightZ,
                instance.sample.upX, instance.sample.upY, instance.sample.upZ,
                instance.sample.forwardX, instance.sample.forwardY, instance.sample.forwardZ
        };

        bounds.reset();
        var wave = (Model.DistortionWaveGeometry) def.geometries().get("g_ring").spec();
        pipeline.boundsInto(bounds, wave, instance.sample, basis, instance, 0);

        assertFalse(bounds.isEmpty(), "Bounds must not be empty under negative scale");

        // Independent oracle points under scale [2.0, -1.5, 0.8]
        // Outer radius at tau = 0.5: r = 1.0 + 0.5 * 3.0 = 2.5
        double r = 2.5;
        for (int step = 0; step < 24; step++) {
            double angle = step * 2.0 * Math.PI / 24.0;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double wx = pos.x + r * cos * 2.0;
            double wy = pos.y;
            double wz = pos.z + r * sin * 0.8;
            assertTrue(bounds.minX() <= wx + 1e-6, "minX must enclose negative-scale oracle vertex");
            assertTrue(bounds.maxX() >= wx - 1e-6, "maxX must enclose negative-scale oracle vertex");
            assertTrue(bounds.minY() <= wy + 1e-6, "minY must enclose negative-scale oracle vertex");
            assertTrue(bounds.maxY() >= wy - 1e-6, "maxY must enclose negative-scale oracle vertex");
            assertTrue(bounds.minZ() <= wz + 1e-6, "minZ must enclose negative-scale oracle vertex");
            assertTrue(bounds.maxZ() >= wz - 1e-6, "maxZ must enclose negative-scale oracle vertex");
        }

        // Verify pipeline preparation with negative scale also succeeds
        Vec3 eye = new Vec3(10.0, 25.0, 20.0);
        Matrix4f view = createLookAtView(eye, pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);

        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.valid, "Prepare state must be valid under negative scale");
        assertTrue(state.submittedCount > 0, "Must emit vertices under negative scale");
    }

    @Test
    void testAttachedDistortionWaveBoundsAndVisibility() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:attached_distortion",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_wave",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 0.5,
                  "max_radius": 3.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "wave_comp",
                  "role": "CORE",
                  "geometry": "g_wave",
                  "material": "m_wave",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["wave_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);

        class MovingTarget implements AttachmentTarget {
            Vec3 pos = new Vec3(100.0, 50.0, 100.0);
            Vec3 dir = new Vec3(1.0, 0.0, 0.0);
            @Override public Vec3 position() { return pos; }
            @Override public Vec3 direction() { return dir; }
        }

        var target = new MovingTarget();
        var instance = new VdfInstance(def, target.position(), target.direction(), Map.of(), 5001L, target, ParticleAttachmentMode.FOLLOW_TARGET);
        instance.tick(0.2);

        bounds.reset();
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.isEmpty(), "Bounds must not be empty for attached active instance");

        // Bounds must be centered around target position (100, 50, 100) with radius ~3.0
        assertTrue(bounds.minX() >= 96.0 && bounds.maxX() <= 104.0, "Bounds X must enclose (100 +- 3)");
        assertTrue(bounds.minY() >= 46.0 && bounds.maxY() <= 54.0, "Bounds Y must enclose (50 +- 3)");
        assertTrue(bounds.minZ() >= 96.0 && bounds.maxZ() <= 104.0, "Bounds Z must enclose (100 +- 3)");

        var visibility = new RenderVisibility();
        visibility.attachDistortionBoundsProvider((b, wave, s, basis, e, row) -> pipeline.boundsInto(b, wave, s, basis, e, row));

        // 1. Camera close in front looking at target
        // Camera at (100, 50, 115) looking towards -Z at target (100, 50, 100)
        Vec3 camClose = new Vec3(100.0, 50.0, 115.0);
        Frustum fVisible = new Frustum(new Matrix4f(), new Matrix4f().setPerspective((float) Math.toRadians(70.0), 1.0f, 0.05f, 500.0f));
        fVisible.prepare(camClose.x, camClose.y, camClose.z);

        var selected = visibility.select(List.of(instance), camClose, 1.0f, fVisible);
        assertEquals(1, selected.size(), "Attached effect should be visible in view frustum");
        assertEquals(1, visibility.stats().drawn());

        // 2. Camera looking in opposite direction (camera at (100, 50, 90) looking down -Z, so target at Z=100 is behind)
        Vec3 camBehind = new Vec3(100.0, 50.0, 90.0);
        Frustum fAway = new Frustum(new Matrix4f(), new Matrix4f().setPerspective((float) Math.toRadians(70.0), 1.0f, 0.05f, 500.0f));
        fAway.prepare(camBehind.x, camBehind.y, camBehind.z);

        var culledFrustum = visibility.select(List.of(instance), camBehind, 1.0f, fAway);
        assertTrue(culledFrustum.isEmpty(), "Attached effect behind camera should be culled by frustum");
        assertEquals(1, visibility.stats().frustum());

        // 3. Camera far away (> 128 blocks)
        Vec3 camFar = new Vec3(1000.0, 50.0, 100.0);
        var culledDistance = visibility.select(List.of(instance), camFar, 1.0f, null);
        assertTrue(culledDistance.isEmpty(), "Attached effect beyond 128 blocks should be culled by distance");
        assertEquals(1, visibility.stats().distance());
    }

    @Test
    void testBoundsUpdatesWhenAttachmentTargetMovesAfterPrepare() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:attached_move_freshness",
              "parameters": {},
              "paths": [
                {
                  "id": "rift_centerline",
                  "kind": "LINEAR",
                  "space": "LOCAL",
                  "start": [-2.0, 0.0, 0.0],
                  "end": [2.0, 0.0, 0.0]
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
                  "max_alpha": 0.9,
                  "solver": {
                    "kind": "RIFT",
                    "path": "rift_centerline",
                    "samples": 8,
                    "blade_normal": [0.0, 1.0, 0.0],
                    "half_width": 1.0,
                    "open_seconds": 0.2,
                    "hold_until_seconds": 1.0,
                    "close_seconds": 1.8,
                    "radius": 4.0,
                    "suction": 10.0,
                    "swirl": 2.0,
                    "blast": 20.0
                  }
                }
              ],
              "materials": [{"id": "m_wave", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "rift_comp",
                  "role": "CORE",
                  "geometry": "g_rift",
                  "material": "m_wave",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 3.0},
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

        class MovingTarget implements AttachmentTarget {
            Vec3 pos = new Vec3(0.0, 0.0, 0.0);
            @Override public Vec3 position() { return pos; }
        }

        var target = new MovingTarget();
        var instance = new VdfInstance(def, target.position(), new Vec3(0, 0, 1), Map.of(), 9001L, target, ParticleAttachmentMode.FOLLOW_TARGET);
        instance.tick(0.5);
        instance.sampleComponent(0, 1.0f);

        Vec3 eye = new Vec3(0.0, 10.0, -10.0);
        Matrix4f view = createLookAtView(eye, target.pos, new Vec3(0, 1, 0));
        Matrix4f proj = createPerspectiveProjection();

        // 1. Prepare when target is at X = 0
        pipeline.prepare(instance, 0, instance.sample, view, proj, eye);
        var state = pipeline.prepareState(instance, 0);
        assertTrue(state.valid);

        bounds.reset();
        bounds.sample(instance, 1.0f);
        double initialCenterX = (bounds.minX() + bounds.maxX()) * 0.5;
        assertEquals(0.0, initialCenterX, 0.01, "Initial bounds must be centered at X=0");

        // 2. Target MOVES to X = 20.0 and instance ticks (sample X becomes 20)
        target.pos = new Vec3(20.0, 0.0, 0.0);
        instance.tick(0.05);

        // 3. Sample bounds WITHOUT re-calling pipeline.prepare (state.valid is true from X=0 prepare)
        bounds.reset();
        bounds.sample(instance, 1.0f);

        // Bounds center must move to X = 20.0 (freshness check catches target position change)
        double movedCenterX = (bounds.minX() + bounds.maxX()) * 0.5;
        assertEquals(20.0, movedCenterX, 0.1,
                "Bounds must NOT remain stale at X=0 when attachment moves to X=20; got center X=" + movedCenterX);
        assertTrue(bounds.minX() >= 17.0 && bounds.maxX() <= 23.0,
                "Bounds must tightly enclose the moved position (20 +- 3)");
    }
}
