package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.SphereGeometry;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.AerodynamicStylePreset;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import dev.vdfrunrender.api.ProjectileRequest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SphereAerodynamicsAssetTest {
    private static final String ASSET = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json";
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:audit/aero_sphere");

    private static Model.Definition load() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        return VdfLoader.load(Files.readString(root.resolve(ASSET)));
    }

    @Test
    void assetBindsTheAirTunnelStyleToTheTwelveBlockSphericalProjectile() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        assertEquals(Model.EffectKind.PROJECTILE, definition.metadata().effectKind());
        assertTrue(ProjectileFlight.enabled(definition), "The VDF play command must route this asset through straight projectile playback");
        assertTrue(AirTunnelPlayback.enabled(definition));
        AirTunnelPlayback.validate(definition);
        assertEquals(12.0, definition.defaultParameters().get("range"), 1e-12);
        assertEquals(75.0, definition.defaultParameters().get("speed"), 1e-12);

        var head = definition.components().get("head");
        assertNotNull(head);
        assertTrue(head.aerodynamics().enabled());
        assertEquals(AerodynamicStylePreset.AIR_TUNNEL,
                AerodynamicStylePreset.get(head.aerodynamics().preset()));
        assertFalse(head.aerodynamics().hasBluntnessOverride(), "Sphere bluntness must come from the authored geometry");
        assertInstanceOf(SphereGeometry.class, definition.geometries().get(head.geometry()).spec());
        assertEquals(0.42, ((SphereGeometry) definition.geometries().get(head.geometry()).spec()).radius(), 1e-12);

        var body = definition.materials().get(head.material()).spec();
        assertEquals(Model.Blend.OPAQUE, body.blend());
        assertEquals(Model.Lighting.FULLBRIGHT, body.lighting());
        assertEquals("vdfrunrender:textures/vfx/orb_surface.png", body.texture());
        assertEquals(0.32, body.color().red(), 1e-12);
        assertEquals(0.66, body.color().green(), 1e-12);
        assertEquals(1.0, body.color().blue(), 1e-12);

        var source = new Vec3(4, 70, -12);
        var target = new Vec3(4, 70, 0);
        var request = new ProjectileRequest(ID, source, target, 75.0, 0x5A17L);
        var firstManager = new VdfRuntimeManager(2, 64);
        var replayManager = new VdfRuntimeManager(2, 64);
        var first = firstManager.playProjectileDefinition(definition, request);
        var replay = replayManager.playProjectileDefinition(definition, request);

        assertNotNull(first.airTunnelPlayback);
        assertEquals(5, first.stylePresetOrdinal);
        assertNotNull(first.aerodynamicGeometry);
        assertEquals(0.42, first.aerodynamicGeometry.baseRadius, 1e-12);
        assertEquals(1.0, first.aerodynamicGeometry.bluntness, 1e-12);
        assertEquals(0.42, first.aerodynamicGeometry.noseRadius, 1e-12);
        assertNull(first.aerodynamicMailbox, "The custom air-tunnel presentation must not also create the legacy mailbox geometry");
        assertNull(first.wakePlayback, "The eight full-path pressure caps are owned by AirTunnelPlayback");
        assertEquals(0.16, first.airTunnelPlayback.flightEndTime(), 1e-12);
        assertEquals(0.69, first.airTunnelPlayback.endTime(), 1e-12);
        assertEquals(8, AirTunnelProfile.WAKE_COUNT);

        for (int tick = 0; tick < 2; tick++) {
            firstManager.tick(0.04);
            replayManager.tick(0.04);
        }
        assertEquals(first.core().exportCheckpointJson(), replay.core().exportCheckpointJson(),
                "Identical projectile requests and tick partitions must replay to the same Core checkpoint");
        assertEquals(6.0, first.airTunnelPlayback.distanceAtTime(0.08), 1e-12);
        var nose = new double[3];
        first.airTunnelPlayback.nosePosition(0.08, nose);
        assertEquals(source.x, nose[0], 1e-12);
        assertEquals(source.y, nose[1], 1e-12);
        assertEquals(-6.0, nose[2], 1e-12);

        assertFalse(first.isFinished(), "The compact wake and ground tail must retain the projectile while its presentation is active");
        double tailEnd = first.airTunnelPlayback.endTime();
        if (first.groundCompressionPlayback != null) tailEnd = Math.max(tailEnd, first.groundCompressionPlayback.endTime());
        int remainingTicks = (int) Math.ceil((tailEnd - 0.08) / 0.04) + 1;
        for (int tick = 0; tick < remainingTicks; tick++) firstManager.tick(0.04);
        assertTrue(first.isFinished(), "The effect may finish after the shared wake fade and any sampled terrain tail expire");
    }

    @Test
    void nonDefaultAirTunnelPreservesDeterministicReplayAndLifecycle() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var baseJson = Files.readString(root.resolve(ASSET));
        var doc = com.google.gson.JsonParser.parseString(baseJson).getAsJsonObject();
        var aero = doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics");
        var overrides = new com.google.gson.JsonObject();
        var tunnel = new com.google.gson.JsonObject();
        tunnel.addProperty("wake_count", 5);
        tunnel.addProperty("sheath_front_ratio", 1.3);
        tunnel.addProperty("sheath_rear_ratio", 1.2);
        tunnel.addProperty("sheath_radius_scale", 1.1);
        tunnel.addProperty("sheath_opacity_scale", 0.7);
        overrides.add("air_tunnel", tunnel);
        aero.add("overrides", overrides);

        var definition = VdfLoader.load(doc.toString());
        var source = new Vec3(4, 70, -12);
        var target = new Vec3(4, 70, 0);
        var request = new ProjectileRequest(ID, source, target, 75.0, 0x5A17L);
        var firstManager = new VdfRuntimeManager(2, 64);
        var replayManager = new VdfRuntimeManager(2, 64);
        var first = firstManager.playProjectileDefinition(definition, request);
        var replay = replayManager.playProjectileDefinition(definition, request);

        assertNotNull(first.airTunnelPlayback);
        assertEquals(5, first.airTunnelPlayback.profile().wakeCount());
        assertEquals(1.3, first.airTunnelPlayback.profile().spec().sheathFrontRatio(), 1e-12);
        assertEquals(1.2, first.airTunnelPlayback.profile().spec().sheathRearRatio(), 1e-12);
        assertEquals(1.1, first.airTunnelPlayback.profile().spec().sheathRadiusScale(), 1e-12);
        assertEquals(0.7, first.airTunnelPlayback.profile().spec().sheathOpacityScale(), 1e-12);

        for (int tick = 0; tick < 2; tick++) {
            firstManager.tick(0.04);
            replayManager.tick(0.04);
        }
        assertEquals(first.core().exportCheckpointJson(), replay.core().exportCheckpointJson(),
                "Non-default air tunnel must replay identically to the same Core checkpoint");

        assertFalse(first.isFinished());
        double tailEnd = first.airTunnelPlayback.endTime();
        if (first.groundCompressionPlayback != null) tailEnd = Math.max(tailEnd, first.groundCompressionPlayback.endTime());
        int remainingTicks = (int) Math.ceil((tailEnd - 0.08) / 0.04) + 1;
        for (int tick = 0; tick < remainingTicks; tick++) firstManager.tick(0.04);
        assertTrue(first.isFinished());
    }

    @Test
    void phase2SixOverridesPreserveDeterministicReplayAndLifecycle() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var baseJson = Files.readString(root.resolve(ASSET));
        var doc = com.google.gson.JsonParser.parseString(baseJson).getAsJsonObject();
        var aero = doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics");
        var overrides = new com.google.gson.JsonObject();
        var tunnel = new com.google.gson.JsonObject();
        tunnel.addProperty("wake_count", 5);
        tunnel.addProperty("sheath_front_ratio", 1.3);
        tunnel.addProperty("sheath_rear_ratio", 1.2);
        tunnel.addProperty("sheath_radius_scale", 1.1);
        tunnel.addProperty("sheath_opacity_scale", 0.7);
        tunnel.addProperty("wake_radius_start_ratio", 1.6);
        tunnel.addProperty("wake_radius_end_ratio", 3.2);
        tunnel.addProperty("wake_expansion_start_seconds", 0.0);
        tunnel.addProperty("wake_expansion_end_seconds", 0.8);
        tunnel.addProperty("wake_fade_start_after_flight_seconds", 0.1);
        tunnel.addProperty("wake_fade_end_after_flight_seconds", 1.1);
        overrides.add("air_tunnel", tunnel);
        aero.add("overrides", overrides);

        var definition = VdfLoader.load(doc.toString());
        var source = new Vec3(4, 70, -12);
        var target = new Vec3(4, 70, 0);
        var request = new ProjectileRequest(ID, source, target, 75.0, 0x5A17L);
        var firstManager = new VdfRuntimeManager(2, 64);
        var replayManager = new VdfRuntimeManager(2, 64);
        var first = firstManager.playProjectileDefinition(definition, request);
        var replay = replayManager.playProjectileDefinition(definition, request);

        assertNotNull(first.airTunnelPlayback);
        var spec = first.airTunnelPlayback.profile().spec();
        assertEquals(5, spec.wakeCount());
        assertEquals(1.3, spec.sheathFrontRatio(), 1e-12);
        assertEquals(1.2, spec.sheathRearRatio(), 1e-12);
        assertEquals(1.1, spec.sheathRadiusScale(), 1e-12);
        assertEquals(0.7, spec.sheathOpacityScale(), 1e-12);
        assertEquals(1.6, spec.wakeRadiusStartRatio(), 1e-12);
        assertEquals(3.2, spec.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.0, spec.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.8, spec.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.1, spec.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(1.1, spec.wakeFadeEndAfterFlightSeconds(), 1e-12);

        // flightDuration = 12 / 75 = 0.16
        // wakeFadeEndTime = 0.16 + 1.1 = 1.26
        // sheathEndTime = 0.16 + 0.01 = 0.17
        // airEnd = max(1.26, 0.17) = 1.26
        assertEquals(1.26, first.airTunnelPlayback.endTime(), 1e-12);

        for (int tick = 0; tick < 2; tick++) {
            firstManager.tick(0.04);
            replayManager.tick(0.04);
        }
        assertEquals(first.core().exportCheckpointJson(), replay.core().exportCheckpointJson(),
                "Phase 2 11-field air tunnel must replay identically to the same Core checkpoint");

        assertFalse(first.isFinished());
        // Run past old 0.69s deadline to 0.80s: instance must remain alive:
        int ticksTo800ms = (int) Math.ceil((0.80 - 0.08) / 0.04);
        for (int tick = 0; tick < ticksTo800ms; tick++) firstManager.tick(0.04);
        assertFalse(first.isFinished(), "Instance must not be prematurely finished at 0.80s under 1.26s deadline");

        double pausedAt = first.core().effectTimeSeconds();
        first.setPaused(true);
        firstManager.tick(5.0);
        assertEquals(pausedAt, first.core().effectTimeSeconds(), 1e-12,
                "Pausing after body completion must freeze the Core tail clock");
        assertFalse(first.isFinished(), "A paused air-tunnel tail remains alive regardless of wall-clock manager ticks");
        assertEquals(1, firstManager.activeCount());
        first.setPaused(false);

        // Complete remaining ticks past tail end:
        double tailEnd = first.airTunnelPlayback.endTime();
        if (first.groundCompressionPlayback != null) tailEnd = Math.max(tailEnd, first.groundCompressionPlayback.endTime());
        int remainingTicks = (int) Math.ceil((tailEnd - pausedAt) / 0.04) + 2;
        for (int tick = 0; tick < remainingTicks; tick++) firstManager.tick(0.04);
        assertTrue(first.isFinished());
    }

    @Test
    void customAssetFileLoadsAndValidates() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var customAssetPath = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/aero_sphere_custom.vdf.json");
        var definition = VdfLoader.load(Files.readString(customAssetPath));
        VdfDefinitionRegistry.validate(definition);
        assertTrue(AirTunnelPlayback.enabled(definition));
        AirTunnelPlayback.validate(definition);

        var head = definition.components().get("head");
        assertNotNull(head);
        var airTunnel = head.aerodynamics().airTunnel();
        assertNotNull(airTunnel);
        assertEquals(5, airTunnel.wakeCount());
        var ground = airTunnel.ground();
        assertNotNull(ground);
        assertTrue(ground.enabled());
        assertEquals(1.4, ground.widthScale(), 1e-12);
        assertEquals(1.5, ground.surfaceReliefScale(), 1e-12);
        assertEquals(0.8, ground.opacityScale(), 1e-12);
        assertEquals(4.0, ground.recoverySeconds(), 1e-12);
    }
}
