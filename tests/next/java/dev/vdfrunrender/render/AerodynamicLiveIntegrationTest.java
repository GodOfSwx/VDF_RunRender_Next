package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.EffectStatus;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import dev.archetype.vfx.core.wake.ShockRegime;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.vdfrunrender.api.FlightMotion;
import dev.vdfrunrender.api.MovingEffectRequest;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.MovingEffects;
import dev.vdfrunrender.runtime.ParticleCollisionQuery;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.resources.ResourceLocation;
import com.google.gson.JsonParser;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5 Live Integration & Visual Acceptance Suite:
 * Proves the end-to-end connection across the live Minecraft engine lifecycle:
 * Simulation Tick -> TrajectoryHistory -> WakeSpawnCoordinator -> Mailbox.publish()
 * -> Render Thread -> Mailbox.poll() -> AerodynamicVfxRenderer -> VertexConsumer.
 *
 * Verifies all 4 P0 visual acceptance scenarios:
 * 1. Subsonic extinction & supersonic emergence (zero false shock at M <= 1.0).
 * 2. Attached conical shock (sharp) vs detached bow shock (blunt with stand-off delta).
 * 3. Curved sheath tracking with high-speed partial-tick attachment and teleport discontinuity break.
 * 4. World-anchored frozen wake pulses during active flight and post-impact lingering tail.
 * 5. Strict 0-byte heap allocation in steady-state tick + publish + poll + render hot paths.
 */
public class AerodynamicLiveIntegrationTest {

    private static final String SUPERSONIC_PROJECTILE_JSON = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test/aero_supersonic_projectile",
          "metadata": {
            "effect_kind": "PROJECTILE",
            "procedural_profile": "runrender:aerodynamics"
          },
          "parameters": {
            "speed": {"default": 1000.0, "min": 0.1, "max": 10000.0, "mutability": "STRUCTURAL"},
            "sound_speed": {"default": 343.0, "min": 1.0, "max": 2000.0, "mutability": "RUNTIME"},
            "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
            "wake_spacing": {"default": 2.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
            "wake_max_slots": {"default": 16.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_max_lifetime": {"default": 0.5, "min": 0.05, "max": 10.0, "mutability": "STRUCTURAL"},
            "wake_max_spawns_per_tick": {"default": 8.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"},
            "aerodynamic_base_radius": {"default": 0.25, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_radius": {"default": 0.25, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_nose_radius": {"default": 0.02, "min": 0.001, "max": 10.0, "mutability": "RUNTIME"},
            "cone_half_angle": {"default": 15.0, "min": 1.0, "max": 89.0, "mutability": "RUNTIME"}
          },
          "paths": [
            { "id": "flight_path", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 500] }
          ],
          "geometries": [
            { "id": "head_geom", "kind": "BILLBOARD", "width": 0.5, "height": 0.5 }
          ],
          "materials": [
            { "id": "head_mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "head",
              "role": "CORE",
              "geometry": "head_geom",
              "material": "head_mat",
              "path": "flight_path",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 0.5 }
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

    private static final String BLUNT_METEOR_JSON = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test/aero_blunt_meteor",
          "metadata": {
            "effect_kind": "PROJECTILE",
            "procedural_profile": "runrender:aerodynamics"
          },
          "parameters": {
            "speed": {"default": 1000.0, "min": 0.1, "max": 10000.0, "mutability": "STRUCTURAL"},
            "sound_speed": {"default": 343.0, "min": 1.0, "max": 2000.0, "mutability": "RUNTIME"},
            "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
            "wake_spacing": {"default": 2.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
            "wake_max_slots": {"default": 16.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_max_lifetime": {"default": 0.5, "min": 0.05, "max": 10.0, "mutability": "STRUCTURAL"},
            "wake_max_spawns_per_tick": {"default": 8.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"},
            "aerodynamic_base_radius": {"default": 0.60, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_radius": {"default": 0.60, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_nose_radius": {"default": 0.60, "min": 0.001, "max": 10.0, "mutability": "RUNTIME"},
            "cone_half_angle": {"default": 90.0, "min": 1.0, "max": 90.0, "mutability": "RUNTIME"}
          },
          "paths": [
            { "id": "flight_path", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 500] }
          ],
          "geometries": [
            { "id": "head_sphere", "kind": "SPHERE", "radius": 0.6, "facets": 8 }
          ],
          "materials": [
            { "id": "mat_orange", "color": [1, 0.5, 0, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "head",
              "role": "CORE",
              "geometry": "head_sphere",
              "material": "mat_orange",
              "path": "flight_path",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 0.5 }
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

    private static final String LONG_LIVED_SUPERSONIC_PROJECTILE_JSON = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test/aero_long_lived_supersonic_projectile",
          "metadata": {
            "effect_kind": "PROJECTILE",
            "procedural_profile": "runrender:aerodynamics"
          },
          "parameters": {
            "speed": {"default": 1000.0, "min": 0.1, "max": 10000.0, "mutability": "STRUCTURAL"},
            "sound_speed": {"default": 343.0, "min": 1.0, "max": 2000.0, "mutability": "RUNTIME"},
            "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
            "wake_spacing": {"default": 2.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
            "wake_max_slots": {"default": 16.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_max_lifetime": {"default": 50.0, "min": 0.05, "max": 100.0, "mutability": "STRUCTURAL"},
            "wake_max_spawns_per_tick": {"default": 8.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
            "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"},
            "aerodynamic_base_radius": {"default": 0.25, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_radius": {"default": 0.25, "min": 0.01, "max": 10.0, "mutability": "RUNTIME"},
            "wake_nose_radius": {"default": 0.02, "min": 0.001, "max": 10.0, "mutability": "RUNTIME"},
            "cone_half_angle": {"default": 15.0, "min": 1.0, "max": 89.0, "mutability": "RUNTIME"}
          },
          "paths": [
            { "id": "flight_path", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 500000] }
          ],
          "geometries": [
            { "id": "head_geom", "kind": "BILLBOARD", "width": 0.5, "height": 0.5 }
          ],
          "materials": [
            { "id": "head_mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            {
              "id": "head",
              "role": "CORE",
              "geometry": "head_geom",
              "material": "head_mat",
              "path": "flight_path",
              "drivers": [],
              "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 100.0 }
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

    private static final class RecordingConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            positions.clear();
            colors.clear();
        }

        void reset() {
            clear();
        }

        int vertexCount() {
            return positions.size();
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class ZeroAllocCountingConsumer implements VertexConsumer {
        long vertexCount = 0;

        void reset() {
            vertexCount = 0;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { vertexCount++; return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { vertexCount++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Lifecycle P0: VdfInstance creates and connects AerodynamicMailbox across tick and render")
    void testSimulationToRenderLifecycle() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 10101L);

        // 1. Verify instance owns mailbox, trajectory history, and geometry
        assertNotNull(instance.aerodynamicMailbox, "Aerodynamic instance must own an AerodynamicMailbox");
        assertNotNull(instance.trajectoryHistory, "Aerodynamic instance must own a TrajectoryHistory");
        assertNotNull(instance.aerodynamicGeometry, "Aerodynamic instance must own ExtractedGeometry");

        // 2. Step simulation tick (0.05s)
        instance.tick(0.05);

        // 3. Render thread polls mailbox
        assertTrue(instance.aerodynamicMailbox.poll(), "Mailbox must have published a fresh snapshot after tick");
        AerodynamicSnapshot snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        assertTrue(snapshot.active, "Snapshot must be active");
        assertTrue(snapshot.projectileAlive, "Projectile must be alive during flight");
        assertTrue(snapshot.mach > 1.0, "Mach number must be supersonic (M > 1.0)");
        assertEquals(ShockRegime.ATTACHED_CONICAL, snapshot.regime, "Sharp projectile must be ATTACHED_CONICAL");
        assertTrue(snapshot.sheathPolyline.getPointCount() >= 2, "Continuous sheath polyline must have >= 2 points");

        // 4. Render through AerodynamicVfxRenderer
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new RecordingConsumer();
        renderer.render(instance.aerodynamicMailbox, consumer, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertTrue(consumer.positions.size() > 0, "AerodynamicVfxRenderer must emit vertices into consumer");
    }

    @Test
    @DisplayName("Visual Scenario 1: Subsonic extinction (0 shock vertices) vs Supersonic emergence")
    void testSubsonicExtinctionAndSupersonicEmergence() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);

        // Subsonic projectile (speed = 100 m/s, sound_speed = 343 m/s -> M = 0.29 <= 1.0)
        var instanceSubsonic = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("speed", 100.0, "sound_speed", 343.0, "mach", 0.5), 10102L);

        instanceSubsonic.tick(0.05);
        instanceSubsonic.aerodynamicMailbox.poll();
        var subSnapshot = instanceSubsonic.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.SUBSONIC, subSnapshot.regime, "Subsonic speed must classify as SUBSONIC regime");
        assertTrue(subSnapshot.mach <= 1.0, "Mach must be <= 1.0");

        var renderer = new AerodynamicVfxRenderer();
        var consumer = new RecordingConsumer();

        // Render attached shock specifically
        renderer.getAttachedShockRenderer().renderShock(consumer, subSnapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size(), "Subsonic regime must emit strictly 0 shock vertices (subsonic extinction)");

        // Sheath specifically
        renderer.getSheathRenderer().renderSheath(consumer, subSnapshot.sheathPolyline, subSnapshot.baseRadius,
                Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size(), "Subsonic regime must emit strictly 0 sheath vertices");

        // Now accelerate to Supersonic (M = 2.4 > 1.0)
        var instanceSupersonic = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("speed", 823.2, "sound_speed", 343.0, "mach", 2.4), 10103L);

        instanceSupersonic.tick(0.05);
        instanceSupersonic.aerodynamicMailbox.poll();
        var superSnapshot = instanceSupersonic.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.ATTACHED_CONICAL, superSnapshot.regime, "M=2.4 sharp projectile must be ATTACHED_CONICAL");
        assertTrue(superSnapshot.mach > 1.0, "Mach must be > 1.0");

        consumer.clear();
        renderer.getAttachedShockRenderer().renderShock(consumer, superSnapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(consumer.positions.size() > 0, "Supersonic shock must emit conical fan vertices");
    }

    @Test
    @DisplayName("Visual Scenario 2: Attached conical shock (sharp) vs Detached bow shock (blunt stand-off delta)")
    void testAttachedConicalVsDetachedBowShock() {
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new RecordingConsumer();

        // 1. Sharp projectile (cone angle 15 deg, bluntness 0.08)
        var sharpDef = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var sharpInstance = new VdfInstance(sharpDef, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("mach", 2.5), 10104L);
        sharpInstance.tick(0.05);
        sharpInstance.aerodynamicMailbox.poll();
        var sharpSnapshot = sharpInstance.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.ATTACHED_CONICAL, sharpSnapshot.regime, "Sharp projectile must be ATTACHED_CONICAL");
        assertEquals(0.0, sharpSnapshot.shockDetachmentDelta, 1e-9, "Conical shock must attach directly at apex (delta = 0)");
        assertEquals(0.0, sharpSnapshot.shockKappa, 1e-9, "Conical generatrix curvature must be 0 (straight fan)");

        consumer.clear();
        renderer.getAttachedShockRenderer().renderShock(consumer, sharpSnapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(consumer.positions.size() > 0);

        // 2. Blunt projectile (fireball/meteor, bluntness 1.0)
        var bluntDef = VdfLoader.load(BLUNT_METEOR_JSON);
        var bluntInstance = new VdfInstance(bluntDef, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("mach", 2.5), 10105L);
        bluntInstance.tick(0.05);
        bluntInstance.aerodynamicMailbox.poll();
        var bluntSnapshot = bluntInstance.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.DETACHED_BOW, bluntSnapshot.regime, "Blunt projectile must be DETACHED_BOW");
        assertTrue(bluntSnapshot.shockDetachmentDelta > 0.0, "Detached bow shock must have physical stand-off delta > 0");
        assertTrue(bluntSnapshot.shockKappa > 0.0, "Bow shock must have non-zero curvature kappa");

        // Verify mathematical consistency with Core's QuadricProfileMath
        double rn = bluntSnapshot.noseBluntness * bluntSnapshot.baseRadius;
        double expectedKappa = QuadricProfileMath.billigCurvature(rn, 2.5);
        assertEquals(expectedKappa, bluntSnapshot.shockKappa, 1e-6, "Bow shock kappa must match QuadricProfileMath.billigCurvature");
        double expectedEps = QuadricProfileMath.hyperbolicEccentricity(2.5);
        assertEquals(expectedEps, bluntSnapshot.shockEccentricity, 1e-6, "Bow shock eccentricity must match QuadricProfileMath.hyperbolicEccentricity");
        double expectedDelta = 0.143 * rn * Math.exp(3.24 / (2.5 * 2.5));
        assertEquals(expectedDelta, bluntSnapshot.shockDetachmentDelta, 1e-6, "Bow shock standoff delta must match Billig formula");

        consumer.clear();
        renderer.getAttachedShockRenderer().renderShock(consumer, bluntSnapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(consumer.positions.size() > 0);

        // 3. Counter-example from Peer Audit: Sharp nose (bluntness 0.08), but extreme half-angle 85 deg
        // Even though nose is sharp, effective deflection (85 deg) exceeds maxAttachedConeAngle(2.0) ~ 32.1 deg.
        // Must strictly classify as DETACHED_BOW per ShockRegime.classify contract!
        var wideConeDef = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var wideConeInstance = new VdfInstance(wideConeDef, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("mach", 2.0, "cone_half_angle", 85.0), 10109L);
        wideConeInstance.tick(0.05);
        wideConeInstance.aerodynamicMailbox.poll();
        var wideConeSnapshot = wideConeInstance.aerodynamicMailbox.getReaderBuffer();

        ShockRegime expectedClassify = ShockRegime.classify(2.0, wideConeSnapshot.noseBluntness, wideConeSnapshot.coneHalfAngleRad, wideConeSnapshot.angleOfAttackRad);
        assertEquals(ShockRegime.DETACHED_BOW, expectedClassify, "Core ShockRegime.classify must evaluate wide cone as DETACHED_BOW");
        assertEquals(ShockRegime.DETACHED_BOW, wideConeSnapshot.regime, "Runtime snapshot regime must match Core ShockRegime.classify contract");
    }

    @Test
    @DisplayName("Visual Scenario 3: Continuous curved sheath and teleport discontinuity invariance")
    void testCurvedSheathAndTeleportDiscontinuity() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.0), 10106L);

        // Run 4 ticks along flight path
        for (int i = 0; i < 4; i++) {
            instance.tick(0.05);
        }

        instance.aerodynamicMailbox.poll();
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        var polyline = snapshot.sheathPolyline;

        assertTrue(polyline.getPointCount() >= 2, "Polyline must have accumulated nodes along flight");
        assertTrue(polyline.getTotalArcLength() > 0.0, "Total arc length must be non-zero");

        // Verify normalizedU monotonic progression from 0 (head) to 1 (tail)
        assertEquals(0.0f, polyline.getNormalizedU(0), 1e-4f, "Head node must have u = 0.0");
        assertTrue(polyline.getNormalizedU(polyline.getPointCount() - 1) <= 1.0f);

        // Test teleport discontinuity: simulate teleport jump of 500m
        var history = instance.trajectoryHistory;
        double headT = history.getHeadTime();
        double headX = history.getHeadPosX();
        double headY = history.getHeadPosY();
        double headZ = history.getHeadPosZ();

        // 500m jump exceeds teleport_threshold (200m)
        history.recordSample(headT + 0.05, headX + 500.0, headY, headZ);

        var jumpPolyline = new dev.archetype.vfx.core.wake.TrajectoryPolyline(64);
        int extracted = history.extractSheathPolyline(20.0, jumpPolyline);

        // Discontinuity must prevent tracing backwards past the teleport chasm
        assertEquals(1, extracted, "Polyline must stop immediately at discontinuity without spanning teleport bridge");
    }

    @Test
    @DisplayName("Visual Scenario 4: Frozen wake pulses during flight and lingering tail after impact")
    void testFrozenWakePulsesAndLingeringTailLifecycle() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("mach", 2.5, "wake_spacing", 25.0), 10107L);

        // Step flight for 2 ticks to spawn wake pulses
        instance.tick(0.05);
        instance.tick(0.05);

        instance.aerodynamicMailbox.poll();
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        int activePulses = snapshot.activePulseCount;
        assertTrue(activePulses > 0, "Domes must be spawned during supersonic flight");

        // Record pulse 0 birth sequence ID, position and Mach
        long p0Seq = snapshot.pulseBirthSequenceId[0];
        double p0x = snapshot.pulsePosX[0];
        double p0y = snapshot.pulsePosY[0];
        double p0z = snapshot.pulsePosZ[0];
        float p0Mach = snapshot.pulseMach[0];

        // Step flight again
        instance.tick(0.05);
        instance.aerodynamicMailbox.poll();
        snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        // Locate pulse by its unique birth sequence ID
        int foundIdx = -1;
        for (int i = 0; i < snapshot.activePulseCount; i++) {
            if (snapshot.pulseBirthSequenceId[i] == p0Seq) {
                foundIdx = i;
                break;
            }
        }
        assertTrue(foundIdx >= 0, "Pulse with sequence ID " + p0Seq + " must still be active");

        // Verify pulse is dynamic and captured supersonic birth state from addSegmentWithDynamics
        assertTrue(snapshot.pulseIsDynamic[foundIdx], "Pulse must be marked as dynamic aerodynamic pulse");
        assertTrue(snapshot.pulseMach[foundIdx] > 1.0f, "Pulse birth Mach must be supersonic");
        assertEquals((byte) ShockRegime.ATTACHED_CONICAL.ordinal(), snapshot.pulseShockRegime[foundIdx],
                "Pulse shock regime must reflect supersonic flight regime at birth");
        assertTrue(snapshot.pulseBaseRadius[foundIdx] > 0.0f, "Pulse base radius must be positive");

        // Pulse must stay locked at its world birth position
        assertEquals(p0x, snapshot.pulsePosX[foundIdx], 1e-6, "World-anchored pulse X must stay frozen in world space");
        assertEquals(p0y, snapshot.pulsePosY[foundIdx], 1e-6, "World-anchored pulse Y must stay frozen in world space");
        assertEquals(p0z, snapshot.pulsePosZ[foundIdx], 1e-6, "World-anchored pulse Z must stay frozen in world space");
        assertEquals(p0Mach, snapshot.pulseMach[foundIdx], 1e-6f, "Pulse birth Mach must stay frozen");

        // Step flight until projectile completes (t >= 0.5s, 8 more ticks)
        for (int i = 0; i < 8; i++) {
            instance.tick(0.05);
        }

        // Projectile flight has completed / impacted
        assertFalse(instance.core().status() == EffectStatus.RUNNING, "Flight phase must be completed");
        assertFalse(instance.isFinished(), "Instance must remain alive while wake pulses are lingering");

        instance.aerodynamicMailbox.poll();
        var postImpact = instance.aerodynamicMailbox.getReaderBuffer();
        assertFalse(postImpact.projectileAlive, "Projectile must be marked dead post-impact");
        assertTrue(postImpact.activePulseCount > 0, "Active wake pulses must persist in lingering state post-impact");

        // Verify lingering rendering: renderer still emits wake pulse geometry after impact
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new RecordingConsumer();
        renderer.render(instance.aerodynamicMailbox, consumer, Vec3.ZERO, new Matrix4f(), 1.0f, false, 0.0, 0.0, 1.0);
        assertTrue(consumer.positions.size() > 0, "Lingering wake pulses must produce rendered vertices even after impact");

        // Advance simulation past wake pulse lifetime (wake_max_lifetime = 0.5s, 12 ticks)
        for (int i = 0; i < 12; i++) {
            instance.tick(0.05);
        }
        assertTrue(instance.isFinished(), "Instance must naturally finish once the last lingering pulse expires");

        // Explicit stop teardown
        instance.stop();
        assertTrue(instance.isFinished());
    }

    @Test
    @DisplayName("P1: Global simulationTick monotonically increases and is preserved across slow consumer")
    void testMonotonicGlobalSimulationTickAcrossSlowConsumer() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.0), 10110L);

        // Run 5 ticks without any consumer polling (slow consumer)
        for (int i = 0; i < 5; i++) {
            instance.tick(0.05);
        }

        // Consumer now polls once: should read the latest global simulation tick (tick 5)
        assertTrue(instance.aerodynamicMailbox.poll());
        assertEquals(5L, instance.aerodynamicMailbox.getReaderBuffer().simulationTick,
                "Reader must observe simulationTick = 5 after 5 published ticks");

        // Consumer polls every tick for the next 4 ticks: must strictly increment 6, 7, 8, 9
        for (int i = 6; i <= 9; i++) {
            instance.tick(0.05);
            assertTrue(instance.aerodynamicMailbox.poll());
            assertEquals((long) i, instance.aerodynamicMailbox.getReaderBuffer().simulationTick,
                    "simulationTick must strictly increment monotonically without repetition across mailbox slots");
        }
    }

    @Test
    @DisplayName("Steady-state Hot Loop: Zero heap allocations across mailbox publish + poll + aerodynamic rendering")
    void testZeroHeapAllocationSteadyState() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.2), 10108L);
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new ZeroAllocCountingConsumer();
        var view = new Matrix4f();
        var camera = Vec3.ZERO;

        var managementBean = ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean threadBean)
                || !threadBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();

        // Warm up JIT compiler (20,000 iterations to reach Tier 4 compilation)
        for (int w = 0; w < 20_000; w++) {
            instance.aerodynamicMailbox.getWriterBuffer().active = true;
            instance.aerodynamicMailbox.getWriterBuffer().projectileAlive = true;
            instance.aerodynamicMailbox.getWriterBuffer().mach = 2.2;
            instance.aerodynamicMailbox.getWriterBuffer().regime = ShockRegime.ATTACHED_CONICAL;
            instance.aerodynamicMailbox.getWriterBuffer().baseRadius = 0.25;
            instance.aerodynamicMailbox.publish();

            instance.aerodynamicMailbox.poll();
            consumer.reset();
            renderer.render(instance.aerodynamicMailbox, consumer, camera, view, 1.0f, false, 0.0, 0.0, 1.0);
        }

        // Measure steady-state allocation across 1,000 iterations
        long beforeAlloc = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 1_000; i++) {
            instance.aerodynamicMailbox.getWriterBuffer().active = true;
            instance.aerodynamicMailbox.getWriterBuffer().projectileAlive = true;
            instance.aerodynamicMailbox.getWriterBuffer().mach = 2.2;
            instance.aerodynamicMailbox.getWriterBuffer().regime = ShockRegime.ATTACHED_CONICAL;
            instance.aerodynamicMailbox.getWriterBuffer().baseRadius = 0.25;
            instance.aerodynamicMailbox.publish();

            instance.aerodynamicMailbox.poll();
            consumer.reset();
            renderer.render(instance.aerodynamicMailbox, consumer, camera, view, 1.0f, false, 0.0, 0.0, 1.0);
        }
        long afterAlloc = threadBean.getThreadAllocatedBytes(threadId);
        assertTrue(beforeAlloc >= 0L, "Allocation counter returned no reading");

        long totalAllocated = afterAlloc - beforeAlloc;
        assertEquals(0L, totalAllocated, "Mailbox publish-poll-render loop must allocate strictly 0 bytes on heap");
    }

    @Test
    @DisplayName("Live Pipeline Hot Loop: Zero heap allocations across active live instance tick + mailbox publish/poll + bounds + aerodynamic render")
    void testZeroHeapAllocationLiveInstanceTickAndRenderPipeline() {
        var def = VdfLoader.load(LONG_LIVED_SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.2), 10109L);
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new ZeroAllocCountingConsumer();
        var bounds = new RenderBounds();
        var view = new Matrix4f();
        var camera = Vec3.ZERO;

        var managementBean = ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean threadBean)
                || !threadBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();

        // Warmup JIT compiler (20,000 iterations at dt = 0.0001s advances 2.0s into the 100s flight)
        for (int w = 0; w < 20_000; w++) {
            instance.tick(0.0001);
            instance.prepareRender(1.0f);
            bounds.sample(instance, 1.0f);
            consumer.reset();
            renderer.render(instance.aerodynamicMailbox, consumer, camera, view, 1.0f, false);
        }

        // Verify active workload conditions outside the measurement loop
        assertFalse(instance.isFinished(), "Effect must remain actively running after warmup");
        assertTrue(instance.aerodynamicMailbox.getReaderBuffer().active, "Aerodynamic snapshot must be active");
        assertTrue(instance.aerodynamicMailbox.getReaderBuffer().projectileAlive, "Projectile must remain alive after warmup");
        assertTrue(consumer.vertexCount > 0, "Renderer must have emitted vertices during warmup");

        consumer.reset();

        // Measure active simulation and rendering pipeline across 1,000 iterations
        long beforeAlloc = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 1_000; i++) {
            instance.tick(0.0001);
            instance.prepareRender(1.0f);
            bounds.sample(instance, 1.0f);
            renderer.render(instance.aerodynamicMailbox, consumer, camera, view, 1.0f, false);
        }
        long afterAlloc = threadBean.getThreadAllocatedBytes(threadId);
        assertTrue(beforeAlloc >= 0L, "Allocation counter returned no reading");

        // Verify active workload conditions outside the measurement loop
        assertTrue(consumer.vertexCount > 0, "Renderer must actively emit vertices during the measurement window");
        assertFalse(instance.isFinished(), "Effect must remain actively running through the measurement window");
        assertTrue(instance.aerodynamicMailbox.getReaderBuffer().projectileAlive, "Projectile must remain alive through the measurement window");

        long totalAllocated = afterAlloc - beforeAlloc;
        assertEquals(0L, totalAllocated, "Active live instance tick + mailbox publish/poll + bounds + aerodynamic render must allocate strictly 0 bytes on heap");
    }

    @Test
    @DisplayName("Regression P0: Transonic Mach sweep (M = 1.0, 1.0001, 1.001, 1.01, 1.1) produces no exceptions or NaN")
    void testTransonicMachNearOneSweep() {
        var renderer = new AttachedShockRenderer(8, 16);
        var snapshot = new AerodynamicSnapshot(16, 32);
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.baseRadius = 0.2;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.coneHalfAngleRad = Math.toRadians(15.0);

        var consumer = new RecordingConsumer();
        var camera = Vec3.ZERO;
        var view = new Matrix4f();

        double[] testMachs = { 1.0, 1.0001, 1.001, 1.01, 1.1 };
        for (double mach : testMachs) {
            snapshot.mach = mach;
            snapshot.shockWaveAngleBeta = Math.asin(1.0 / Math.max(1.0001, mach));
            consumer.reset();

            // Must never throw IllegalArgumentException or produce NaN
            assertDoesNotThrow(() -> {
                renderer.renderShock(consumer, snapshot, camera, view, 1.0f, false, 0.0, 0.0, 1.0);
            }, "Transonic render must never throw for Mach = " + mach);

            if (mach <= 1.00015) {
                assertEquals(0, consumer.vertexCount(), "Extreme transonic M <= 1.00015 must not emit vertices");
            } else {
                assertTrue(consumer.vertexCount() > 0, "Supersonic M > 1.00015 must emit vertices for M = " + mach);
                for (float[] pos : consumer.positions) {
                    assertTrue(Float.isFinite(pos[0]) && Float.isFinite(pos[1]) && Float.isFinite(pos[2]),
                            "All vertex positions must be finite for Mach = " + mach);
                }
            }
        }
    }

    @Test
    @DisplayName("Regression P0: Detached bow with sharp nose (bluntness=0, theta_c=85°) uses valid regularized radius")
    void testDetachedBowSharpNoseRegularization() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        // Supersonic M = 2.0, sharp nose (bluntness = 0.0), extreme cone angle 85° -> DETACHED_BOW
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of("speed", 686.0, "sound_speed", 343.0, "mach", 2.0,
                        "wake_radius", 0.5, "wake_nose_radius", 0.0,
                        "cone_half_angle", 85.0), 10107L);

        instance.tick(0.05);

        assertTrue(instance.aerodynamicMailbox.poll(), "Mailbox must have snapshot");
        AerodynamicSnapshot snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.DETACHED_BOW, snapshot.regime, "Sharp cone with theta=85° > thetaMax must be DETACHED_BOW");
        assertTrue(snapshot.shockKappa > 0.0, "Billig curvature kappa must be strictly positive: " + snapshot.shockKappa);
        assertTrue(Double.isFinite(snapshot.shockKappa), "Curvature kappa must be finite");
        assertTrue(snapshot.shockDetachmentDelta > 0.0, "Standoff delta must be strictly positive: " + snapshot.shockDetachmentDelta);
        assertTrue(Double.isFinite(snapshot.shockDetachmentDelta), "Standoff delta must be finite");

        // Render detached bow mesh through AttachedShockRenderer
        var renderer = new AttachedShockRenderer(8, 16);
        var consumer = new RecordingConsumer();
        assertDoesNotThrow(() -> {
            renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, 0.0, 0.0, 1.0);
        });
        assertTrue(consumer.vertexCount() > 0, "Detached bow shock must emit mesh vertices");
    }

    @Test
    @DisplayName("Regression P0: AttachedShockRenderer with custom rings respects this.rings in bow mesh without throwing")
    void testAttachedShockRendererCustomRingsBowMesh() {
        // Construct with 16 sectors, 4 rings (non-default rings = 4)
        var renderer = new AttachedShockRenderer(16, 4);
        var snapshot = new AerodynamicSnapshot(16, 32);
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 3.0;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 0.4;
        snapshot.shockKappa = 1.0;
        snapshot.shockEccentricity = 1.2;
        snapshot.shockDetachmentDelta = 0.15;

        var consumer = new RecordingConsumer();
        // Must respect this.rings = 4 and not throw ArrayIndexOutOfBoundsException
        assertDoesNotThrow(() -> {
            renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false, 0.0, 0.0, 1.0);
        });
        assertTrue(consumer.vertexCount() > 0, "Custom rings renderer must emit vertices");
    }

    @Test
    @DisplayName("Batch B: Dynamic scale program scales transverse base radius without double-scaling")
    void testDynamicScaleWithoutDoubleScaling() {
        // Projectile with wake_radius = 0.25, flying along Z (0, 0, 1)
        // With scale [2.0, 3.0, 1.0], transverse scale is sqrt(2*3) = sqrt(6) ~ 2.4495 -> baseRadius = 0.25 * sqrt(6)
        var doc = JsonParser.parseString(SUPERSONIC_PROJECTILE_JSON).getAsJsonObject();
        var headComp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var scaleArr = new com.google.gson.JsonArray();
        scaleArr.add(2.0); scaleArr.add(3.0); scaleArr.add(1.0);
        headComp.add("scale", scaleArr);
        var def = VdfLoader.load(doc.toString());
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 42L);

        // Tick 1
        instance.tick(0.05);

        assertTrue(instance.aerodynamicMailbox.poll(), "Snapshot must be available");
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        // Direction is along Z: (0, 0, 1)
        // Scale is [2.0, 3.0, 1.0]. Transverse dimensions are X (sx=2.0) and Y (sy=3.0).
        // Transverse scale sPerp = sqrt(sx * sy) = sqrt(6.0) ~ 2.4494897.
        // Base radius Rb = localRb * sPerp = 0.25 * sqrt(6.0) ~ 0.6123724.
        double expectedPerp = Math.sqrt(2.0 * 3.0);
        double expectedRb = 0.25 * expectedPerp;
        assertEquals(expectedRb, snapshot.baseRadius, 1e-4, "Base radius must equal localRb * sPerp");
        // Bluntness should remain 0.02 / 0.25 = 0.08 (scale invariant)
        assertEquals(0.08, snapshot.noseBluntness, 1e-4);
    }

    @Test
    @DisplayName("Batch B: Mid-tick projectile collision records exact segment into trajectory history and wake without duplicate distance")
    void testMidTickCollisionTrajectoryAndWakeUnification() {
        var baseJson = FlightDocuments.resolve("{\"vdf_version\":1,\"id\":\"test:aero_collision\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":100,\"speed\":200}}}");
        var doc = JsonParser.parseString(baseJson).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("procedural_profile", "runrender:aerodynamics");
        var def = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);
        // Obstacle at z = 5.0m
        m.setParticleCollisionQuery((from, to, radius, owner) -> {
            if (from.z < 5.0 && to.z >= 5.0) {
                double t = (5.0 - from.z) / (to.z - from.z);
                return new ParticleCollisionQuery.Hit(t, from.lerp(to, t), new Vec3(0, 0, -1));
            }
            return null;
        });
        var instance = m.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 42L);

        // At speed 200 m/s, dt = 0.05s gives uninterrupted travel of 10.0m. Hits wall at 5.0m (hitDelta = 0.025s).
        m.tick(0.05);

        assertEquals(1, instance.particleFeatures.collisions(), "Collision must register");
        assertEquals("impact", instance.current.phaseId, "Phase must transition to impact");

        // Verify TrajectoryHistory received the segment terminating exactly at z = 5.0m
        assertNotNull(instance.trajectoryHistory, "Trajectory history must exist");
        assertTrue(instance.trajectoryHistory.getSampleCount() > 0, "Trajectory history must have samples");
        assertEquals(5.0, instance.trajectoryHistory.getHeadPosZ(), 1e-3, "Trajectory head position must equal collision z = 5.0");

        // Verify WakeSequencePlayback received the segment with dynamics
        assertNotNull(instance.wakePlayback, "Wake playback must exist");
        assertNotNull(instance.wakePlayback.coordinator(), "Wake coordinator must exist");
        assertTrue(instance.wakePlayback.coordinator().getActiveDomeCount() > 0, "Wake pulses must be emitted up to contact");

        // Verify sheath capture terminates at hit position
        assertTrue(instance.aerodynamicMailbox.poll(), "Mailbox must have snapshot after tick");
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(5.0, snapshot.shockApexZ, 1e-3, "Shock apex must be at collision z = 5.0");
    }

    @Test
    @DisplayName("Batch B: MovingEffects.prepare preserves procedural_profile metadata for aerodynamic opt-in")
    void testMovingEffectsPreservesAerodynamicProfile() {
        var baseJson = FlightDocuments.resolve("{\"vdf_version\":1,\"id\":\"test:aero_moving\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":10,\"speed\":10}}}");
        var doc = JsonParser.parseString(baseJson).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("procedural_profile", "runrender:aerodynamics");
        var style = VdfLoader.load(doc.toString());

        var request = new MovingEffectRequest(ResourceLocation.parse(style.id()), Vec3.ZERO, new Vec3(0, 0, 10), 10.0, FlightMotion.straight(), 42L);
        var prepared = MovingEffects.prepare(style, request);

        assertEquals("runrender:aerodynamics", prepared.metadata().proceduralProfile(),
                "MovingEffects.prepare must NOT strip procedural_profile");
        assertTrue(AerodynamicVfxRenderer.enabled(prepared),
                "AerodynamicVfxRenderer.enabled must return true for prepared moving effect");
    }

    @Test
    @DisplayName("Batch C: RenderQuality admits shock and sheath before the first wake pulse is emitted")
    void testRenderQualityAdmitsShockAndSheathBeforeFirstPulse() {
        var baseJson = FlightDocuments.resolve("{\"vdf_version\":1,\"id\":\"test:aero_early_shock\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":500,\"speed\":200}}}");
        var doc = JsonParser.parseString(baseJson).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("procedural_profile", "runrender:aerodynamics");
        // Set sound_speed = 100.0 so speed=200 gives Mach=2.0 > 1.0 (supersonic)
        doc.getAsJsonObject("parameters").add("sound_speed", JsonParser.parseString("{\"default\":100.0,\"min\":1.0,\"max\":2000}"));
        // Spacing = 50.0m, travel per tick = 10.0m (200 * 0.05). No pulse will be emitted on tick 1.
        doc.getAsJsonObject("parameters").add("wake_spacing", JsonParser.parseString("{\"default\":50.0,\"min\":0.1,\"max\":200}"));
        var def = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);
        var instance = m.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 42L);

        // Tick 1 [0.00, 0.01]: travels 2.0m < adaptive spacing 3.75m -> 0 wake pulses emitted
        m.tick(0.01);

        assertNotNull(instance.aerodynamicMailbox);
        assertTrue(instance.aerodynamicMailbox.poll());
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertTrue(snapshot.projectileAlive);
        assertEquals(2.0, snapshot.mach, 1e-3, "Mach should be speed / sound_speed = 200 / 100 = 2.0");
        assertTrue(snapshot.mach > 1.0);
        assertEquals(0, snapshot.activePulseCount, "No pulses should exist before travel reaches adaptive spacing");

        // Prepare RenderQuality under normal budget
        var quality = new RenderQuality();
        quality.prepare(List.of(instance), new Vec3(0, 0, -5), 1.0f, null, 0, 1.0f);

        // CRITICAL Batch C requirement: must NOT be dropped just because activePulseCount == 0
        assertTrue(quality.wake(instance), "Aerodynamic effect must be admitted even when 0 pulses exist");
        assertTrue(quality.aerodynamicShock(instance), "Shock layer must be admitted");
        assertTrue(quality.aerodynamicSheath(instance), "Sheath layer must be admitted");
        assertTrue(quality.aerodynamicPulses(instance), "Pulses layer is trivially admitted (cost=0)");
    }

    @Test
    @DisplayName("Batch C: RenderBounds encloses full shockwave, sheath, and expanding crescent pulses")
    void testRenderBoundsEnclosesShockSheathAndCrescentArcs() {
        var baseJson = FlightDocuments.resolve("{\"vdf_version\":1,\"id\":\"test:aero_bounds\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":100,\"speed\":200}}}");
        var doc = JsonParser.parseString(baseJson).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("procedural_profile", "runrender:aerodynamics");
        var def = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);
        var instance = m.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 42L);

        // Tick 1 [0.00, 0.05]: projectile moves to z=10.0m
        m.tick(0.05);

        var bounds = new RenderBounds();
        bounds.sample(instance, 1.0f);

        assertFalse(bounds.empty, "RenderBounds must not be empty while aerodynamic effect is active");
        assertFalse(bounds.unknown, "RenderBounds must not be unknown");

        // Shock and travel extend to z >= 10.0
        assertTrue(bounds.maxZ >= 9.5, "Bounds must enclose forward projectile head: " + bounds.maxZ);
        // Sheath points trail back towards origin (significantly behind head at 10.0m)
        assertTrue(bounds.minZ <= 2.0, "Bounds must enclose continuous sheath trailing back towards origin: " + bounds.minZ);
    }

    @Test
    @DisplayName("Batch C: CrescentArcRenderer depth sorts pulses back-to-front relative to camera look vector")
    void testCrescentArcsDepthSortingBackToFront() {
        var renderer = new CrescentArcRenderer(6, 16);
        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.activePulseCount = 3;

        // Pulse 0: z = 10
        snapshot.pulsePosX[0] = 0.0f; snapshot.pulsePosY[0] = 0.0f; snapshot.pulsePosZ[0] = 10.0f;
        snapshot.pulseBaseRadius[0] = 0.25f; snapshot.pulseMaxLifetime[0] = 1.0f; snapshot.pulseAge[0] = 0.1f;

        // Pulse 1: z = 20
        snapshot.pulsePosX[1] = 0.0f; snapshot.pulsePosY[1] = 0.0f; snapshot.pulsePosZ[1] = 20.0f;
        snapshot.pulseBaseRadius[1] = 0.25f; snapshot.pulseMaxLifetime[1] = 1.0f; snapshot.pulseAge[1] = 0.1f;

        // Pulse 2: z = 30
        snapshot.pulsePosX[2] = 0.0f; snapshot.pulsePosY[2] = 0.0f; snapshot.pulsePosZ[2] = 30.0f;
        snapshot.pulseBaseRadius[2] = 0.25f; snapshot.pulseMaxLifetime[2] = 1.0f; snapshot.pulseAge[2] = 0.1f;

        // Camera at origin looking along +Z (fx=0, fy=0, fz=1)
        renderer.sortBackToFront(snapshot, 0, 0, 0, 0, 0, 1);

        // Farthest pulse along look (+Z) is Pulse 2 (z=30), then Pulse 1 (z=20), then Pulse 0 (z=10)
        assertEquals(2, renderer.getSortedPulseIndex(0), "Farthest pulse along +Z look must be index 2 (z=30)");
        assertEquals(1, renderer.getSortedPulseIndex(1), "Middle pulse along +Z look must be index 1 (z=20)");
        assertEquals(0, renderer.getSortedPulseIndex(2), "Nearest pulse along +Z look must be index 0 (z=10)");

        // Reverse look: camera at (0, 0, 50) looking along -Z (fx=0, fy=0, fz=-1)
        renderer.sortBackToFront(snapshot, 0, 0, 50, 0, 0, -1);

        // Looking towards -Z from 50:
        // Depth = (pz - 50) * (-1) = 50 - pz
        // Pulse 0 (z=10): depth = 40 (farthest)
        // Pulse 1 (z=20): depth = 30
        // Pulse 2 (z=30): depth = 20 (nearest)
        assertEquals(0, renderer.getSortedPulseIndex(0), "Farthest pulse along -Z look must be index 0 (z=10)");
        assertEquals(1, renderer.getSortedPulseIndex(1), "Middle pulse along -Z look must be index 1 (z=20)");
        assertEquals(2, renderer.getSortedPulseIndex(2), "Nearest pulse along -Z look must be index 2 (z=30)");
    }

    @Test
    @DisplayName("Batch C Closeout: Per-layer admission rejection emits strictly 0 vertices")
    void testPerLayerAdmissionRejectionEmitsZeroVertices() {
        var renderer = new AerodynamicVfxRenderer();
        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.5;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.shockWaveAngleBeta = Math.toRadians(30.0);
        snapshot.baseRadius = 0.5;
        snapshot.shockApexX = 0.0;
        snapshot.shockApexY = 0.0;
        snapshot.shockApexZ = 10.0;
        snapshot.shockDirX = 0.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 1.0f;

        snapshot.sheathPolyline.addPoint(0.0, 0.0, 0.0, 0.0, 0.0f, 0.0f, 1.0f, 0.0);
        snapshot.sheathPolyline.addPoint(0.0, 0.0, 5.0, 0.025, 0.0f, 0.0f, 1.0f, 5.0);
        snapshot.sheathPolyline.addPoint(0.0, 0.0, 10.0, 0.05, 0.0f, 0.0f, 1.0f, 10.0);

        snapshot.activePulseCount = 2;
        snapshot.pulsePosX[0] = 0.0; snapshot.pulsePosY[0] = 0.0; snapshot.pulsePosZ[0] = 2.0;
        snapshot.pulseDirX[0] = 0.0f; snapshot.pulseDirY[0] = 0.0f; snapshot.pulseDirZ[0] = 1.0f;
        snapshot.pulseBaseRadius[0] = 0.5f; snapshot.pulseMaxLifetime[0] = 1.0f; snapshot.pulseAge[0] = 0.2f;

        snapshot.pulsePosX[1] = 0.0; snapshot.pulsePosY[1] = 0.0; snapshot.pulsePosZ[1] = 6.0;
        snapshot.pulseDirX[1] = 0.0f; snapshot.pulseDirY[1] = 0.0f; snapshot.pulseDirZ[1] = 1.0f;
        snapshot.pulseBaseRadius[1] = 0.5f; snapshot.pulseMaxLifetime[1] = 1.0f; snapshot.pulseAge[1] = 0.1f;

        var consumer = new ZeroAllocCountingConsumer();
        var camera = Vec3.ZERO;
        var view = new Matrix4f();

        // 1. Shock only
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, false, false);
        long vShock = consumer.vertexCount;
        assertTrue(vShock > 0, "Shock layer must emit vertices when admitted");

        // 2. Sheath only
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, false, true, false);
        long vSheath = consumer.vertexCount;
        assertTrue(vSheath > 0, "Sheath layer must emit vertices when admitted");

        // 3. Pulses only
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, false, false, true);
        long vPulses = consumer.vertexCount;
        assertTrue(vPulses > 0, "Pulses layer must emit vertices when admitted");

        // 4. All layers admitted
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, true, true);
        long vAll = consumer.vertexCount;
        assertEquals(vShock + vSheath + vPulses, vAll, "Combined vertex count must equal sum of independent layers");

        // 5. Reject shock: must emit strictly (vAll - vShock) vertices
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, false, true, true);
        assertEquals(vSheath + vPulses, consumer.vertexCount, "Rejected shock layer must emit 0 shock vertices");

        // 6. Reject sheath: must emit strictly (vAll - vSheath) vertices
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, false, true);
        assertEquals(vShock + vPulses, consumer.vertexCount, "Rejected sheath layer must emit 0 sheath vertices");

        // 7. Reject pulses: must emit strictly (vAll - vPulses) vertices
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, true, false);
        assertEquals(vShock + vSheath, consumer.vertexCount, "Rejected pulses layer must emit 0 pulse vertices");

        // 8. Reject all layers: must emit strictly 0 vertices
        consumer.reset();
        renderer.renderSnapshot(snapshot, consumer, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, false, false, false);
        assertEquals(0, consumer.vertexCount, "All rejected layers must emit strictly 0 vertices to VertexConsumer");
    }

    @Test
    @DisplayName("Batch C Closeout: prepareRender polls mailbox before RenderBounds and RenderQuality on frame 1")
    void testRenderPreparationPollsMailboxBeforeBoundsAndQuality() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 10101L);

        // Before first tick: mailbox reader has default inactive snapshot
        assertFalse(instance.aerodynamicMailbox.getReaderBuffer().active, "Reader buffer must be inactive initially");

        // Simulation thread ticks (0.05s, moving to z=50m at 1000 m/s) -> publishes snapshot to mailbox
        instance.tick(0.05);

        // Crucial invariant: reader buffer has NOT polled yet, so direct inspection shows inactive
        assertFalse(instance.aerodynamicMailbox.getReaderBuffer().active,
                "Reader buffer remains unpolled before render preparation begins");

        // Render thread begins frame: BasicRenderBackend line 96 calls prepareRender()
        instance.prepareRender(1.0f);

        // Now reader buffer MUST be updated by prepareRender()
        assertTrue(instance.aerodynamicMailbox.getReaderBuffer().active,
                "prepareRender() on render thread must have polled mailbox");
        assertTrue(instance.aerodynamicMailbox.getReaderBuffer().mach > 1.0,
                "Reader buffer must have supersonic Mach number");

        // Next in render thread: VisibilityFilter and RenderBounds.sample()
        var bounds = new RenderBounds();
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.empty, "RenderBounds must not be empty on frame 1");
        assertTrue(bounds.maxZ >= 35.0, "RenderBounds must enclose the forward shock apex at z ~ 40m");

        // Next in render thread: RenderQuality.prepare()
        var quality = new RenderQuality();
        quality.prepare(List.of(instance), new Vec3(0, 0, -5), 1.0f, null, 0, 1.0f);
        assertTrue(quality.wake(instance), "RenderQuality must admit effect on frame 1 without needing domes");
        assertTrue(quality.aerodynamicShock(instance), "Shock layer must be admitted on frame 1");
        assertTrue(quality.aerodynamicSheath(instance), "Sheath layer must be admitted on frame 1");
    }

    @Test
    @DisplayName("LOD Tessellation: Renderers respect dynamic sectors/rings matching exact topology budget formulas")
    void testDynamicLODTessellationMatchesBudgetFormulas() {
        var renderer = new AerodynamicVfxRenderer();
        var consumer = new ZeroAllocCountingConsumer();
        var snapshot = new AerodynamicSnapshot();

        // 1. Attached Conical Shock (triangle fan: 3S solid, 6S wire)
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.5;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.5;
        snapshot.shockWaveAngleBeta = Math.toRadians(30.0);
        snapshot.shockApexX = 0; snapshot.shockApexY = 0; snapshot.shockApexZ = 0;
        snapshot.shockDirX = 0; snapshot.shockDirY = 0; snapshot.shockDirZ = 1;

        int[] shockSectorsList = {16, 12, 8, 4};
        for (int S : shockSectorsList) {
            // Solid
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, false,
                    Double.NaN, Double.NaN, Double.NaN, true, false, false, S, 8, 8, 16, 6);
            assertEquals(3L * S, consumer.vertexCount, "Attached conical solid vertices must equal 3 * S");

            // Wireframe
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, true,
                    Double.NaN, Double.NaN, Double.NaN, true, false, false, S, 8, 8, 16, 6);
            assertEquals(6L * S, consumer.vertexCount, "Attached conical wire vertices must equal 6 * S");
        }

        // 2. Detached Bow Shock (quadric dome: 3S(2R-1) solid, 6S(2R-1) wire)
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.shockKappa = 1.0;
        snapshot.shockEccentricity = 1.0;
        snapshot.shockDetachmentDelta = 0.2;

        int[][] bowTessellations = {{16, 8}, {12, 6}, {8, 4}, {6, 3}};
        for (int[] tess : bowTessellations) {
            int S = tess[0];
            int R = tess[1];
            long expectedSolid = 3L * S * (2L * R - 1L);
            long expectedWire = 6L * S * (2L * R - 1L);

            // Solid
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, false,
                    Double.NaN, Double.NaN, Double.NaN, true, false, false, S, R, 8, 16, 6);
            assertEquals(expectedSolid, consumer.vertexCount, "Detached bow solid vertices must equal 3S(2R-1)");

            // Wireframe
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, true,
                    Double.NaN, Double.NaN, Double.NaN, true, false, false, S, R, 8, 16, 6);
            assertEquals(expectedWire, consumer.vertexCount, "Detached bow wire vertices must equal 6S(2R-1)");
        }

        // 3. Continuous Sheath (extruded quad strip: 6(N-1)S solid, 12(N-1)S wire)
        snapshot.sheathPolyline.clear();
        snapshot.sheathPolyline.addPoint(0, 0, 0, 0.00, 0.0f, 0.0f, 1.0f, 0.0);
        snapshot.sheathPolyline.addPoint(0, 0, 10, 0.01, 0.0f, 0.0f, 1.0f, 10.0);
        snapshot.sheathPolyline.addPoint(0, 0, 20, 0.02, 0.0f, 0.0f, 1.0f, 20.0);
        snapshot.sheathPolyline.addPoint(0, 0, 30, 0.03, 0.0f, 0.0f, 1.0f, 30.0);
        snapshot.sheathPolyline.finalizePolyline();
        int N = snapshot.sheathPolyline.getPointCount(); // 4 points -> 3 segments

        int[] sheathFacetsList = {16, 12, 8, 6, 4};
        for (int S : sheathFacetsList) {
            long expectedSolid = 6L * (N - 1) * S;
            long expectedWire = 12L * (N - 1) * S;

            // Solid
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, false,
                    Double.NaN, Double.NaN, Double.NaN, false, true, false, 16, 8, S, 16, 6);
            assertEquals(expectedSolid, consumer.vertexCount, "Continuous sheath solid vertices must equal 6(N-1)S");

            // Wireframe
            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, true,
                    Double.NaN, Double.NaN, Double.NaN, false, true, false, 16, 8, S, 16, 6);
            assertEquals(expectedWire, consumer.vertexCount, "Continuous sheath wire vertices must equal 12(N-1)S");
        }

        // 4. Wake Pulses without angular masking (3S(2R-1) solid, 6S(2R-1) wire)
        renderer.setApplyAngularMasking(false);
        snapshot.activePulseCount = 1;
        snapshot.pulsePosX[0] = 0; snapshot.pulsePosY[0] = 0; snapshot.pulsePosZ[0] = 10;
        snapshot.pulseDirX[0] = 0; snapshot.pulseDirY[0] = 0; snapshot.pulseDirZ[0] = 1;
        snapshot.pulseAge[0] = 0.1f; snapshot.pulseMaxLifetime[0] = 1.0f;
        snapshot.pulseBaseRadius[0] = 0.5f;
        snapshot.pulseCurvatureKappa[0] = 1.0f; snapshot.pulseEccentricity[0] = 1.0f;

        int[][] pulseTessellations = {{16, 6}, {12, 4}, {8, 3}};
        for (int[] tess : pulseTessellations) {
            int S = tess[0];
            int R = tess[1];
            long expectedSolid = 3L * S * (2L * R - 1L);
            long expectedWire = 6L * S * (2L * R - 1L);

            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, false,
                    Double.NaN, Double.NaN, Double.NaN, false, false, true, 16, 8, 8, S, R);
            assertEquals(expectedSolid, consumer.vertexCount, "Wake pulse solid vertices must equal 3S(2R-1)");

            consumer.reset();
            renderer.renderSnapshot(snapshot, consumer, Vec3.ZERO, 0, 0, 1, new Matrix4f(), 1.0f, true,
                    Double.NaN, Double.NaN, Double.NaN, false, false, true, 16, 8, 8, S, R);
            assertEquals(expectedWire, consumer.vertexCount, "Wake pulse wire vertices must equal 6S(2R-1)");
        }
    }

    @Test
    @DisplayName("RenderBounds Completeness: Bounding box encloses 100% of rendered 3D vertices across all axes")
    void testRenderBoundsEnclosesAllMeshVertices() {
        var recordingConsumer = new RecordingConsumer();
        var bounds = new RenderBounds();
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 10101L);

        // Simulation step
        instance.tick(0.05);
        instance.prepareRender(1.0f);

        // 1. Attached Conical Shock Bounds Enclosure
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.empty);

        recordingConsumer.clear();
        var renderer = new AerodynamicVfxRenderer();
        renderer.renderSnapshot(instance.aerodynamicMailbox.getReaderBuffer(), recordingConsumer, Vec3.ZERO, 0, 0, 1,
                new Matrix4f(), 1.0f, false, Double.NaN, Double.NaN, Double.NaN, true, false, false);
        assertFalse(recordingConsumer.positions.isEmpty(), "Must render cone vertices");

        float eps = 1e-3f;
        for (float[] p : recordingConsumer.positions) {
            assertTrue(p[0] >= bounds.minX - eps, "Cone Vertex X " + p[0] + " must be >= bounds minX " + bounds.minX);
            assertTrue(p[0] <= bounds.maxX + eps, "Cone Vertex X " + p[0] + " must be <= bounds maxX " + bounds.maxX);
            assertTrue(p[1] >= bounds.minY - eps, "Cone Vertex Y " + p[1] + " must be >= bounds minY " + bounds.minY);
            assertTrue(p[1] <= bounds.maxY + eps, "Cone Vertex Y " + p[1] + " must be <= bounds maxY " + bounds.maxY);
            assertTrue(p[2] >= bounds.minZ - eps, "Cone Vertex Z " + p[2] + " must be >= bounds minZ " + bounds.minZ);
            assertTrue(p[2] <= bounds.maxZ + eps, "Cone Vertex Z " + p[2] + " must be <= bounds maxZ " + bounds.maxZ);
        }

        // 2. Detached Bow Shock Bounds Enclosure
        var bluntDef = VdfLoader.load(BLUNT_METEOR_JSON);
        var bluntInstance = new VdfInstance(bluntDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 20202L);
        bluntInstance.tick(0.05);
        bluntInstance.prepareRender(1.0f);

        bounds.sample(bluntInstance, 1.0f);
        assertFalse(bounds.empty);

        recordingConsumer.clear();
        renderer.renderSnapshot(bluntInstance.aerodynamicMailbox.getReaderBuffer(), recordingConsumer, Vec3.ZERO, 0, 0, 1,
                new Matrix4f(), 1.0f, false, Double.NaN, Double.NaN, Double.NaN, true, false, false);
        assertFalse(recordingConsumer.positions.isEmpty(), "Must render bow shock vertices");

        for (float[] p : recordingConsumer.positions) {
            assertTrue(p[0] >= bounds.minX - eps, "Bow Vertex X " + p[0] + " must be >= bounds minX " + bounds.minX);
            assertTrue(p[0] <= bounds.maxX + eps, "Bow Vertex X " + p[0] + " must be <= bounds maxX " + bounds.maxX);
            assertTrue(p[1] >= bounds.minY - eps, "Bow Vertex Y " + p[1] + " must be >= bounds minY " + bounds.minY);
            assertTrue(p[1] <= bounds.maxY + eps, "Bow Vertex Y " + p[1] + " must be <= bounds maxY " + bounds.maxY);
            assertTrue(p[2] >= bounds.minZ - eps, "Bow Vertex Z " + p[2] + " must be >= bounds minZ " + bounds.minZ);
            assertTrue(p[2] <= bounds.maxZ + eps, "Bow Vertex Z " + p[2] + " must be <= bounds maxZ " + bounds.maxZ);
        }

        // 3. Continuous Sheath Bounds Enclosure (strictly resample bounds for instance with subtick head)
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.empty);

        recordingConsumer.clear();
        double subtickHeadX = instance.sample.x;
        double subtickHeadY = instance.sample.y;
        double subtickHeadZ = instance.sample.z;
        renderer.renderSnapshot(instance.aerodynamicMailbox.getReaderBuffer(), recordingConsumer, Vec3.ZERO, 0, 0, 1,
                new Matrix4f(), 1.0f, false, subtickHeadX, subtickHeadY, subtickHeadZ, false, true, false);
        assertFalse(recordingConsumer.positions.isEmpty(), "Must render sheath vertices");

        for (float[] p : recordingConsumer.positions) {
            assertTrue(p[0] >= bounds.minX - eps, "Sheath Vertex X " + p[0] + " must be >= bounds minX " + bounds.minX);
            assertTrue(p[0] <= bounds.maxX + eps, "Sheath Vertex X " + p[0] + " must be <= bounds maxX " + bounds.maxX);
            assertTrue(p[1] >= bounds.minY - eps, "Sheath Vertex Y " + p[1] + " must be >= bounds minY " + bounds.minY);
            assertTrue(p[1] <= bounds.maxY + eps, "Sheath Vertex Y " + p[1] + " must be <= bounds maxY " + bounds.maxY);
            assertTrue(p[2] >= bounds.minZ - eps, "Sheath Vertex Z " + p[2] + " must be >= bounds minZ " + bounds.minZ);
            assertTrue(p[2] <= bounds.maxZ + eps, "Sheath Vertex Z " + p[2] + " must be <= bounds maxZ " + bounds.maxZ);
        }
    }

    @Test
    @DisplayName("Mathematical Counterexample: Oblique pulse bounds enclose intermediate rings including X ~ 0.658")
    void testObliqueCrescentPulseBoundsMathematicalCounterexample() {
        var renderer = new AerodynamicVfxRenderer();
        renderer.setApplyAngularMasking(false); // Test full geometry without masking
        var recordingConsumer = new RecordingConsumer();
        var snapshot = new AerodynamicSnapshot();

        // Exact counterexample from review:
        // Spawn at origin (0, 0, 0), direction D = (0.5, 0, sqrt(3)/2)
        double dirX = 0.5;
        double dirY = 0.0;
        double dirZ = Math.sqrt(3.0) / 2.0;

        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.baseRadius = 1.0;
        snapshot.activePulseCount = 1;
        snapshot.pulsePosX[0] = 0.0;
        snapshot.pulsePosY[0] = 0.0;
        snapshot.pulsePosZ[0] = 0.0;
        snapshot.pulseDirX[0] = (float) dirX;
        snapshot.pulseDirY[0] = (float) dirY;
        snapshot.pulseDirZ[0] = (float) dirZ;
        snapshot.pulseAge[0] = 0.0f;
        snapshot.pulseMaxLifetime[0] = 1.0f;
        snapshot.pulseBaseRadius[0] = 1.0f; // birthRb = 1.0 -> currentRadius = 1.0, currentLength = 2.5
        snapshot.pulseCurvatureKappa[0] = (float) (1.0 / 1.2); // rc = 1.2
        snapshot.pulseEccentricity[0] = 1.0f; // eps = 1.0

        // Compute conservative RenderBounds directly on instance mailbox reader
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 30303L);
        instance.aerodynamicMailbox.getWriterBuffer().copyFrom(snapshot);
        instance.aerodynamicMailbox.publish();
        instance.aerodynamicMailbox.poll();

        var bounds = new RenderBounds();
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.empty, "RenderBounds must not be empty");

        // Render full pulse mesh (rings = 6, sectors = 16)
        renderer.renderSnapshot(instance.aerodynamicMailbox.getReaderBuffer(), recordingConsumer, Vec3.ZERO, 0, 0, 1,
                new Matrix4f(), 1.0f, false, Double.NaN, Double.NaN, Double.NaN, false, false, true,
                16, 8, 8, 16, 6);
        assertFalse(recordingConsumer.positions.isEmpty(), "Pulse mesh must emit vertices");

        // Mathematical verification: ring 1 has vertex with X ~ 0.658.
        // Bounds maxX must be >= 0.658 and contain 100% of vertices!
        float maxXFound = Float.NEGATIVE_INFINITY;
        for (float[] p : recordingConsumer.positions) {
            maxXFound = Math.max(maxXFound, p[0]);
        }
        assertTrue(maxXFound > 0.65f, "Found vertex with X ~ 0.658 (" + maxXFound + ")");
        assertTrue(bounds.maxX >= maxXFound, "RenderBounds maxX (" + bounds.maxX + ") must strictly enclose maxXFound (" + maxXFound + ")");

        float eps = 1e-3f;
        for (float[] p : recordingConsumer.positions) {
            assertTrue(p[0] >= bounds.minX - eps, "Pulse Vertex X " + p[0] + " must be >= bounds minX " + bounds.minX);
            assertTrue(p[0] <= bounds.maxX + eps, "Pulse Vertex X " + p[0] + " must be <= bounds maxX " + bounds.maxX);
            assertTrue(p[1] >= bounds.minY - eps, "Pulse Vertex Y " + p[1] + " must be >= bounds minY " + bounds.minY);
            assertTrue(p[1] <= bounds.maxY + eps, "Pulse Vertex Y " + p[1] + " must be <= bounds maxY " + bounds.maxY);
            assertTrue(p[2] >= bounds.minZ - eps, "Pulse Vertex Z " + p[2] + " must be >= bounds minZ " + bounds.minZ);
            assertTrue(p[2] <= bounds.maxZ + eps, "Pulse Vertex Z " + p[2] + " must be <= bounds maxZ " + bounds.maxZ);
        }
    }

    @Test
    @DisplayName("Regression P1: Transonic M=1.0001 produces no clamp exception in RenderBounds")
    void testTransonicRenderBoundsNoClampException() {
        var def = VdfLoader.load(SUPERSONIC_PROJECTILE_JSON);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 1.0001), 40404L);
        instance.tick(0.01);
        var bounds = new RenderBounds();
        assertDoesNotThrow(() -> bounds.sample(instance, 1.0f),
                "M = 1.0001 must not trigger IllegalArgumentException in Math.clamp inside RenderBounds");
    }

    @Test
    @DisplayName("Task 8: In-game visual preset fixtures parse, bind components, and tick cleanly")
    void testInGamePresetFixturesValidAndFunctional() throws Exception {
        String[] fixtures = {
            "/assets/vdfrunrender/vdf/test/aero_subtle_arrow.vdf.json",
            "/assets/vdfrunrender/vdf/test/aero_kinetic_railgun.vdf.json",
            "/assets/vdfrunrender/vdf/test/aero_anime_blade.vdf.json"
        };
        String[] expectedComponents = {"projectile_head", "slug_core", "blade_core"};
        String[] expectedPresets = {"subtle_realistic", "heavy_kinetic", "anime_stylized"};

        for (int i = 0; i < fixtures.length; i++) {
            try (var in = getClass().getResourceAsStream(fixtures[i])) {
                assertNotNull(in, "Fixture resource must exist on classpath: " + fixtures[i]);
                String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                var def = VdfLoader.load(json);
                assertNotNull(def, "VdfLoader must parse fixture: " + fixtures[i]);
                assertDoesNotThrow(() -> dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(def),
                        "VdfDefinitionRegistry must validate fixture: " + fixtures[i]);

                var boundComp = def.components().get(expectedComponents[i]);
                assertNotNull(boundComp, "Bound component must exist: " + expectedComponents[i]);
                assertNotNull(boundComp.aerodynamics(), "Component must have aerodynamics spec");
                assertTrue(boundComp.aerodynamics().enabled(), "Component aerodynamics must be enabled");
                assertEquals(expectedPresets[i], boundComp.aerodynamics().preset(), "Preset must match");

                var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 55555L);
                assertEquals(expectedComponents[i], instance.getAerodynamicBoundComponentId(),
                        "Instance bound component ID must match");
                assertNotNull(instance.aerodynamicMailbox, "Aerodynamic mailbox must be initialized");
                instance.tick(0.05);
                instance.prepareRender(1.0f);
                assertNotNull(instance.aerodynamicMailbox.getReaderBuffer(), "Mailbox must have published snapshot");
            }
        }
    }
}


