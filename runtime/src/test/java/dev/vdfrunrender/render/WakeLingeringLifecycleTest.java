package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model.EffectStatus;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.vdfrunrender.api.FlightMotion;
import dev.vdfrunrender.runtime.MotionPaths;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.WakeSequencePlayback;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class WakeLingeringLifecycleTest {


    private static final String WAKE_PROJECTILE_JSON = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test/wake_projectile",
          "metadata": {
            "effect_kind": "PROJECTILE",
            "procedural_profile": "runrender:wake_sequence"
          },
          "default_parameters": {
            "wake_spacing": 2.0,
            "wake_max_slots": 8,
            "wake_max_lifetime": 0.15,
            "wake_max_spawns_per_tick": 8,
            "wake_teleport_threshold": 200.0,
            "wake_rc": 1.2,
            "wake_epsilon": 1.0,
            "wake_length": 2.0,
            "wake_rim_width": 0.4
          },
          "paths": [
            { "id": "trajectory", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 10] }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 }
          ],
          "materials": [
            { "id": "mat_blue", "color": [0.65, 0.85, 1.0, 0.9], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "head",
              "role": "CORE",
              "geometry": "sphere",
              "material": "mat_blue",
              "path": "trajectory",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 0.1 }
            }
          ],
          "composition": {
            "initial_phase": "flight",
            "phases": [
              { "id": "flight", "components": ["head"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;

    private static VdfInstance createWakeInstance() {
        var def = VdfLoader.load(WAKE_PROJECTILE_JSON);
        return new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 12345L);
    }

    private static final class RecordedConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();

        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { vertices.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }


    @Test
    @DisplayName("[Requirement 1] Forced Stop Invariance: stop() immediately purges all wake domes and sets isFinished")
    void testForcedStopImmediatePurge() {
        var instance = createWakeInstance();
        assertNotNull(instance.wakePlayback, "wakePlayback must be created for wake definition");

        // Tick 1 [0.00, 0.05]: Flight is running, domes spawned
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.getActiveDomeCount() > 0, "Domes must be spawned during flight");
        assertTrue(instance.wakePlayback.hasActiveTail());
        assertTrue(instance.wakePlayback.keepsAlive());
        assertFalse(instance.isFinished());

        // Immediate forced stop invoked (e.g. stop button, cancel, stop packet, world unload)
        instance.stop();

        assertTrue(instance.isFinished(), "isFinished() must be true immediately on stop()");
        assertEquals(0, instance.wakePlayback.getActiveDomeCount(), "Active dome count must be 0 immediately");
        assertFalse(instance.wakePlayback.hasActiveTail(), "hasActiveTail must be false immediately on stop()");
        assertFalse(instance.wakePlayback.keepsAlive(), "keepsAlive must be false immediately on stop()");

        instance.wakePlayback.prepareSubtick(0.025);
        assertEquals(0, instance.wakePlayback.getVisibleDomeCount(), "Visible dome count must be 0 after stop()");
    }

    @Test
    @DisplayName("[Requirement 2] Natural Flight Completion enters lingering tail mode and keeps VdfInstance alive")
    void testNaturalFlightCompletionLingersUntilTailExpires() {
        var instance = createWakeInstance();
        assertNotNull(instance.wakePlayback);

        // Tick 1 [0.00, 0.05]: Flight running (speed = 100, travel = 5 blocks, spacing = 2 -> 2 domes spawned)
        instance.tick(0.05);
        assertEquals(EffectStatus.RUNNING, instance.core().status());
        assertFalse(instance.isFinished());
        assertEquals(2, instance.wakePlayback.getActiveDomeCount());

        // Tick 2 [0.05, 0.10]: Flight reaches duration 0.10 -> core transitions to COMPLETED
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status(), "Flight should be COMPLETED at t=0.10");

        // CRITICAL: instance MUST NOT be finished because wake tail is lingering!
        assertFalse(instance.isFinished(), "Instance must linger while wake tail is active");
        assertTrue(instance.wakePlayback.keepsAlive());

        // Subtick check during lingering phase: domes must be visible
        instance.wakePlayback.prepareSubtick(0.08);
        assertTrue(instance.wakePlayback.getVisibleDomeCount() > 0, "Domes must be visible during lingering subtick");

        // Tick 3 [0.10, 0.15]: Domes are still within maxLifetime (0.15s, spawned at t=0.02..0.08)
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status());
        assertFalse(instance.isFinished(), "Instance must still linger at t=0.15");
        assertTrue(instance.wakePlayback.keepsAlive());

        // Tick 4 [0.15, 0.20]: Domes born at t=0.02..0.04 expire, later domes remain alive
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.keepsAlive());

        // Tick 5 [0.20, 0.25]: Final dome born at t=0.10 has lifetime 0.15 (death at 0.25), still alive in [0.20, 0.25)
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.keepsAlive(), "Dome dying at t=0.25 must keep tick [0.20, 0.25) alive");

        // Tick 6 [0.25, 0.30]: New tick starts at 0.25, all domes are strictly in the past
        instance.tick(0.05);
        assertFalse(instance.wakePlayback.keepsAlive(), "keepsAlive must return false once tick starts after all deaths");
        assertTrue(instance.isFinished(), "Instance must be finished once wake tail has fully expired");
    }

    @Test
    @DisplayName("[Requirement 3] Final interpolation interval is preserved when coordinator active count drops to 0")
    void testFinalInterpolationIntervalPreserved() {
        var instance = createWakeInstance();

        // Tick 1 [0.00, 0.05]: Spawns domes with lifetime 0.15 (earliest born at 0.02, dies at 0.17)
        instance.tick(0.05);
        // Tick 2 [0.05, 0.10]: Flight completes
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status());

        // Tick 3 [0.10, 0.15]
        instance.tick(0.05);

        // Tick 4 [0.15, 0.20]: Earliest dome dies at 0.17. At start of tick (0.15), it is alive.
        // It must keep this tick alive so subticks [0.15, 0.17) render.
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.keepsAlive(), "keepsAlive must be true while tick starts before dome expiration");
        assertFalse(instance.isFinished(), "Instance must not be finished during the final expiration tick");

        instance.wakePlayback.prepareSubtick(0.16);
        assertTrue(instance.wakePlayback.getVisibleDomeCount() > 0, "Domes alive at 0.16 must be presentable");

        // Tick 5 [0.20, 0.25]: Final dome dies at 0.25, still alive at tick start (0.20)
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.keepsAlive());
        instance.wakePlayback.prepareSubtick(0.24);
        assertTrue(instance.wakePlayback.getVisibleDomeCount() > 0);

        // Tick 6 [0.25, 0.30]: All domes died <= 0.25, strictly in the past
        instance.tick(0.05);
        assertFalse(instance.wakePlayback.keepsAlive(), "keepsAlive must be false once all domes have expired");
        assertTrue(instance.isFinished(), "Instance must be finished once all domes expire");
    }

    @Test
    @DisplayName("[Requirement 4] Replay checkpoint restore restores lingering wake tail accurately")
    void testCheckpointRestoreDuringLingeringTail() {
        var instance = createWakeInstance();
        instance.tick(0.05);
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status());
        assertTrue(instance.wakePlayback.keepsAlive());

        instance.wakePlayback.prepareSubtick(0.08);
        int visibleBefore = instance.wakePlayback.getVisibleDomeCount();
        assertTrue(visibleBefore > 0);

        // Checkpoint during lingering state
        var cp = instance.wakePlayback.createCheckpoint();

        // Clear playback
        instance.wakePlayback.clear();
        assertFalse(instance.wakePlayback.keepsAlive());

        // Restore checkpoint
        instance.wakePlayback.restoreCheckpoint(cp);
        assertTrue(instance.wakePlayback.keepsAlive(), "Restored playback must retain keepsAlive");

        instance.wakePlayback.prepareSubtick(0.08);
        assertEquals(visibleBefore, instance.wakePlayback.getVisibleDomeCount(), "Restored visible count must match exactly");
    }

    @Test
    @DisplayName("[Requirement 5] WakeSequencePlayback submits wake domes through QuadricDomeRenderer")
    void testWakeSequencePlaybackSubmitsWakeDomes() {
        var instance = createWakeInstance();
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.getActiveDomeCount() > 0);

        instance.wakePlayback.prepareSubtick(0.025);
        int visible = instance.wakePlayback.getVisibleDomeCount();
        assertTrue(visible > 0, "Must have visible domes");

        var mesh = new QuadricDomeMeshBuffer(16, 32);
        mesh.generateMesh(1.2, 1.0, 2.0, 0.4, 8, 16, 1.0f, 1.0f, 1.0f, 0.12f, 0.95f);
        var renderer = new QuadricDomeRenderer();
        var consumer = new RecordedConsumer();

        instance.wakePlayback.render(consumer, renderer, mesh, Vec3.ZERO, new Matrix4f(), 1.0, 1.0, 1.0f, false);

        int expectedPerDome = mesh.getTriangleCount() * 3;
        assertEquals(visible * expectedPerDome, consumer.vertices.size(),
                "Must emit exact triangle vertices for all visible wake domes");
    }

    @Test
    @DisplayName("[Requirement 6] Wireframe mode emits 6 line vertices per triangle")
    void testWireframeModeSubmitsLines() {
        var instance = createWakeInstance();
        instance.tick(0.05);
        instance.wakePlayback.prepareSubtick(0.025);
        int visible = instance.wakePlayback.getVisibleDomeCount();
        assertTrue(visible > 0);

        var mesh = new QuadricDomeMeshBuffer(8, 16);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.3, 4, 8, 1.0f, 1.0f, 1.0f, 0.1f, 1.0f);
        var renderer = new QuadricDomeRenderer();
        var consumer = new RecordedConsumer();

        instance.wakePlayback.render(consumer, renderer, mesh, Vec3.ZERO, new Matrix4f(), 1.0, 1.0, 1.0f, true);

        int expectedPerDome = mesh.getTriangleCount() * 6;
        assertEquals(visible * expectedPerDome, consumer.vertices.size(),
                "Wireframe mode must emit 6 vertices (3 lines) per triangle for all visible wake domes");
    }

    @Test
    @DisplayName("[Requirement 7] RenderBounds encloses lingering wake tail after flight completion")
    void testRenderBoundsEnclosesLingeringWakeTail() {
        var instance = createWakeInstance();
        instance.tick(0.05);
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status());
        assertTrue(instance.wakePlayback.keepsAlive());

        var bounds = new RenderBounds();
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.empty, "Bounds must not be empty while wake tail lingers");
        assertFalse(bounds.unknown, "Bounds must not be unknown while wake tail lingers");

        // Verify bounds enclose forward projectile travel (travelled to z=10.0)
        assertTrue(bounds.maxZ >= 5.0, "Bounds must enclose forward projectile travel");
    }

    @Test
    @DisplayName("[Requirement 8] RenderQuality accounts for wake dome vertices and adapts facet tessellation or drops when over budget")
    void testRenderQualityBudgetsWakeDomes() {
        var instance = createWakeInstance();
        instance.tick(0.05);

        var quality = new RenderQuality();
        quality.budgets(4096, 4096);
        quality.prepare(List.of(instance), new Vec3(0, 0, -5), 1.0f, null, 0, 1);
        assertTrue(quality.wake(instance), "Under ample budget wake must be admitted");
        assertEquals(16, quality.wakeFacets(instance, 16), "Ample budget preserves full facets");

        // Dense wake under 4096 vertex budget drops wake
        var denseJson = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        var dp = denseJson.getAsJsonObject("default_parameters");
        dp.addProperty("wake_spacing", 0.1);
        dp.addProperty("wake_max_slots", 128);
        dp.addProperty("wake_max_spawns_per_tick", 128);
        var denseInstance = new VdfInstance(VdfLoader.load(denseJson.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        denseInstance.tick(0.05);

        var tightQuality = new RenderQuality();
        tightQuality.budgets(4096, 4096);
        tightQuality.prepare(List.of(denseInstance), new Vec3(0, 0, -5), 1.0f, null, 0, 1);
        assertFalse(tightQuality.wake(denseInstance), "Under tight budget dense wake must not be admitted");
        assertTrue(tightQuality.stats().droppedCommands() > 0, "Dropped commands must be recorded");
    }

    @Test
    @DisplayName("[Requirement 9] Mid-tick collision produces wake domes along traveled segment before impact")
    void testMidTickCollisionWakeDomes() {
        var shot = dev.vdfrunrender.runtime.FlightDocuments.load("{\"vdf_version\":1,\"id\":\"test:wake_contact\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":10,\"speed\":10}}}");
        var doc = com.google.gson.JsonParser.parseString(shot.toVdfJson()).getAsJsonObject();
        var wp = doc.getAsJsonObject("parameters");
        wp.add("wake_spacing", com.google.gson.JsonParser.parseString("{\"default\":0.1,\"min\":0.001,\"max\":100}"));
        wp.add("wake_max_lifetime", com.google.gson.JsonParser.parseString("{\"default\":1,\"min\":0.001,\"max\":100}"));
        var m = new dev.vdfrunrender.runtime.VdfRuntimeManager(4, 4096);
        m.setParticleCollisionQuery((a, b, r, owner) -> {
            if (a.z < .3 && b.z >= .3) {
                double t = (.3 - a.z) / (b.z - a.z);
                return new dev.vdfrunrender.runtime.ParticleCollisionQuery.Hit(t, a.lerp(b, t), new Vec3(0, 0, -1));
            }
            return null;
        });
        var hit = m.playDefinition(VdfLoader.load(doc.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
        m.tick(.05);
        assertNotNull(hit.wakePlayback);
        hit.wakePlayback.prepareSubtick(.04);
        assertEquals(3, hit.wakePlayback.getVisibleDomeCount(), "Travel from 0 to 0.3 with spacing 0.1 must produce 3 domes");
        assertEquals(0.1, hit.wakePlayback.getVisibleDomePosZ(0), 1e-3);
        assertEquals(0.2, hit.wakePlayback.getVisibleDomePosZ(1), 1e-3);
        assertEquals(0.3, hit.wakePlayback.getVisibleDomePosZ(2), 1e-3);
    }

    @Test
    @DisplayName("[Requirement 10] Parameter validation rejects out-of-range wake configuration at load time")
    void testParameterValidationRejection() {
        var invalidRings = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        invalidRings.getAsJsonObject("default_parameters").addProperty("wake_rings", 17);
        assertThrows(IllegalArgumentException.class, () -> dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(invalidRings.toString())));

        var invalidSectors = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        invalidSectors.getAsJsonObject("default_parameters").addProperty("wake_sectors", 2);
        assertThrows(IllegalArgumentException.class, () -> dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(invalidSectors.toString())));
    }

    @Test
    @DisplayName("[Requirement 11] Camera forward look vector sorts transparent wake domes back-to-front")
    void testCameraLookDepthSorting() {
        var playback = new WakeSequencePlayback(2.0, 16, 1.0, 16, 200.0);
        playback.beginTick(0.0, 0.1);
        playback.addSegment(0, 0, 0, 0, 0, 10, 0.0, 0.1);
        playback.endTick();

        playback.prepareSubtick(0.05);
        int count = playback.getVisibleDomeCount();
        assertTrue(count >= 2, "Must have at least 2 visible domes");

        // Camera at (0, 0, -5) looking in +Z direction (fx=0, fy=0, fz=1)
        playback.sortBackToFront(0, 0, -5, 0, 0, 1);
        // Domes farther in +Z must appear first in sorted order
        for (int i = 0; i < count - 1; i++) {
            double zCurrent = playback.getSortedDomePosZ(i);
            double zNext = playback.getSortedDomePosZ(i + 1);
            assertTrue(zCurrent >= zNext, "Domes must be sorted farthest to nearest along camera forward look: " + zCurrent + " >= " + zNext);
        }
    }

    @Test
    @DisplayName("[Requirement 12] Mid-tick natural completion does not stretch birth history across entire tick")
    void testMidTickNaturalCompletion() {
        var obj = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        obj.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds", 0.025);
        var instance = new VdfInstance(VdfLoader.load(obj.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        instance.tick(0.05);
        assertEquals(EffectStatus.COMPLETED, instance.core().status());

        instance.wakePlayback.prepareSubtick(0.03);
        int count = instance.wakePlayback.getVisibleDomeCount();
        assertEquals(5, count, "Five domes born at 0.005, 0.010, 0.015, 0.020, 0.025 must all be visible at 0.03");
        assertEquals(2.0, instance.wakePlayback.getVisibleDomePosZ(0), 1e-4);
        assertEquals(0.005, 0.03 - instance.wakePlayback.getVisibleDomeAge(0), 1e-4);
        assertEquals(4.0, instance.wakePlayback.getVisibleDomePosZ(1), 1e-4);
        assertEquals(0.010, 0.03 - instance.wakePlayback.getVisibleDomeAge(1), 1e-4);
    }

    @Test
    @DisplayName("[Requirement 13] Helix curve sampling avoids Nyquist aliasing and is tick-partition invariant")
    void testHelixTickPartitionInvariance() {
        var base = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        var p = base.getAsJsonObject("default_parameters");
        p.addProperty("wake_spacing", 0.5);
        p.addProperty("wake_max_slots", 128);
        p.addProperty("wake_max_spawns_per_tick", 128);
        p.addProperty("wake_max_lifetime", 1.0);

        var plan = MotionPaths.between(1, FlightMotion.helix(0.1, 8));
        var path = plan.path().deepCopy();
        path.addProperty("id", "trajectory");
        base.getAsJsonArray("paths").set(0, path);
        base.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds", 0.05);

        var d = VdfLoader.load(base.toString());
        VdfDefinitionRegistry.validate(d);

        int expectedBirths = (int) Math.floor(plan.length() / 0.5);
        assertEquals(10, expectedBirths);

        // 1-tick run
        var instance1 = new VdfInstance(d, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        instance1.tick(0.05);
        instance1.wakePlayback.prepareSubtick(0.05);
        assertEquals(expectedBirths, instance1.wakePlayback.getVisibleDomeCount(), "1-tick run must emit exact 10 domes without angular cancellation");

        // 8-tick run
        var instance8 = new VdfInstance(d, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        for (int i = 0; i < 8; i++) {
            instance8.tick(0.05 / 8);
        }
        instance8.wakePlayback.prepareSubtick(0.05);
        assertEquals(expectedBirths, instance8.wakePlayback.getVisibleDomeCount(), "8-tick run must emit exact 10 domes identically to 1-tick");
    }

    @Test
    @DisplayName("[Requirement 14] Zigzag path multi-corner subdivision preserves polyline length across partitions")
    void testZigzagPartitionPreservation() {
        var base = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();
        var p = base.getAsJsonObject("default_parameters");
        p.addProperty("wake_spacing", 1.0);
        p.addProperty("wake_max_slots", 64);
        p.addProperty("wake_max_spawns_per_tick", 64);
        p.addProperty("wake_max_lifetime", 2.0);

        var plan = MotionPaths.between(10, FlightMotion.zigzag(1.0, 8));
        var path = plan.path().deepCopy();
        path.addProperty("id", "trajectory");
        base.getAsJsonArray("paths").set(0, path);
        base.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds", 0.1);

        var d = VdfLoader.load(base.toString());
        VdfDefinitionRegistry.validate(d);

        int expectedBirths = (int) Math.floor(plan.length() / 1.0);

        // 1-tick run
        var instance1 = new VdfInstance(d, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        instance1.tick(0.1);
        instance1.wakePlayback.prepareSubtick(0.1);
        int actual1 = instance1.wakePlayback.getVisibleDomeCount();
        assertTrue(actual1 >= 18 && actual1 <= expectedBirths, "1-tick zigzag must emit full distance crossings without cutting corners");

        // 4-tick run
        var instance4 = new VdfInstance(d, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
        for (int i = 0; i < 4; i++) {
            instance4.tick(0.1 / 4);
        }
        instance4.wakePlayback.prepareSubtick(0.1);
        int actual4 = instance4.wakePlayback.getVisibleDomeCount();
        assertEquals(actual1, actual4, "4-tick zigzag must emit identical domes as 1-tick partition");
    }

    @Test
    @DisplayName("[Requirement 15] Validation rejects derived radius exceeding 10000 and non-finite float parameters")
    void testValidationRejectsDerivedOverflow() {
        var base = com.google.gson.JsonParser.parseString(WAKE_PROJECTILE_JSON).getAsJsonObject();

        // Derived radius overflow (eps = 10000, 20000)
        for (double eps : new double[]{10000.0, 20000.0}) {
            var bad = base.deepCopy();
            bad.getAsJsonObject("default_parameters").addProperty("wake_epsilon", eps);
            var def = VdfLoader.load(bad.toString());
            assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(def),
                    "Registry validation must reject wake_epsilon=" + eps + " whose derived radius exceeds 10000");
        }

        // Float overflow on alpha/color (e.g. 1e100)
        var badAlpha = base.deepCopy();
        badAlpha.getAsJsonObject("default_parameters").addProperty("wake_body_alpha", 1e100);
        assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(VdfLoader.load(badAlpha.toString())),
                "Registry validation must reject wake_body_alpha=1e100 that overflows float to infinity");

        // Negative or zero scale
        var badScale = base.deepCopy();
        badScale.getAsJsonObject("default_parameters").addProperty("wake_scale_radius", 0.0);
        assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(VdfLoader.load(badScale.toString())),
                "Registry validation must reject wake_scale_radius <= 0");
    }
}
