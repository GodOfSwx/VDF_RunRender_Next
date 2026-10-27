package dev.vdfrunrender.network;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.WakeSequencePlayback;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WakeServerRetentionContractTest {

    private static final ResourceLocation DIM = ResourceLocation.parse("minecraft:overworld");
    private static final ResourceLocation WAKE_EFFECT = ResourceLocation.parse("vdfrunrender:test/wake_moving");

    private static final String WAKE_PROJECTILE_VDF = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:test/wake_moving",
          "metadata": {
            "effect_kind": "PROJECTILE",
            "procedural_profile": "runrender:wake_sequence"
          },
          "default_parameters": {
            "speed": 20.0,
            "wake_spacing": 1.0,
            "wake_max_slots": 16,
            "wake_max_lifetime": 0.5,
            "wake_max_spawns_per_tick": 8,
            "wake_teleport_threshold": 200.0,
            "wake_rc": 1.2,
            "wake_epsilon": 1.0,
            "wake_length": 2.0,
            "wake_rim_width": 0.4
          },
          "paths": [
            { "id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 10] }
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
              "path": "flight",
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

    private static Model.Definition wakeDefinition() {
        return VdfLoader.load(WAKE_PROJECTILE_VDF);
    }

    private static MovingEffectRequest movingRequest() {
        // Distance 10 blocks at speed 20 blocks/s -> 0.5s (10 ticks)
        return new MovingEffectRequest(WAKE_EFFECT, Vec3.ZERO, new Vec3(0, 0, 10), 20.0, FlightMotion.straight(), 54321L);
    }

    private static final class InstancePlaybackAdapter implements SyncClientScene.Playback {
        final VdfInstance instance;
        InstancePlaybackAdapter(VdfInstance instance) { this.instance = instance; }
        @Override public void tick() { instance.tick(0.05); }
        @Override public void stop() { instance.stop(); }
        @Override public boolean finished() { return instance.isFinished(); }
        @Override public void visible(boolean value) { instance.setPresentationReady(value); }
        @Override public void pause(boolean value) { if (instance.isPaused() != value) instance.setPaused(value); }
        @Override public void updateParameters(Map<String, Double> patch) { instance.updateParameters(patch); }
    }

    @Test
    @DisplayName("TTL formulation computes flight + wake tail + network slack")
    void testTtlFormulation() {
        var def = wakeDefinition();
        var req = movingRequest();
        // flight 0.5s + wake 0.5s + slack 0.1s = 1.1s -> ceil(1.1 / 0.05) = 22 ticks
        int computedTtl = ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 10);
        assertEquals(22, computedTtl, "Server TTL must cover flight (10) + wake tail (10) + slack (2)");
    }

    @Test
    @DisplayName("Test A: Projectile flight duration 10 ticks, wake lifetime 10 ticks. Server session is retained through tick 20.")
    void testA_ServerSessionRetainedThroughTick20() {
        var def = wakeDefinition();
        var req = movingRequest();
        int ttl = ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 10);
        assertEquals(22, ttl);

        var server = new SyncServerState();
        UUID id = UUID.randomUUID();
        long startTick = 100;
        long endTick = startTick + ttl;
        var startPayload = new VfxPayloads.Start(id, DIM, startTick, endTick, EffectSpawn.moving(req));
        server.add(startPayload);

        var viewerHost = new SyncServerState.Viewer(UUID.randomUUID(), DIM);

        // Tick up to relative tick 20 (game tick 120)
        for (long t = 100; t <= 120; t++) {
            var deliveries = server.tick(Map.of(DIM, t), List.of(viewerHost));
            if (t == 100) {
                assertEquals(1, deliveries.size(), "Host receives Start at startTick");
            } else {
                assertTrue(deliveries.isEmpty(), "No messages during steady flight/tail at tick " + t);
            }
        }

        // Verify session is still retained on server at tick 120 (relative tick 20)
        assertEquals(1, server.size(), "Server must retain session through tick 20 while tail lingers");
        var info = server.info(id, 120);
        assertNotNull(info);
        assertEquals(20, info.ageTicks(), "Server age at tick 120 should be 20 ticks");
        assertEquals(2, info.remainingTicks(), "Server should have 2 remaining ticks before TTL expiry");
    }

    @Test
    @DisplayName("Test B: Guest joins at tick 15 (flight ended at tick 10, tail still alive). Server delivers Start snapshot. Guest reconstructs lingering tail at age 0.75s with exact remaining lifetime.")
    void testB_GuestJoinsAtTick15AndReconstructsLingeringTail() {
        var def = wakeDefinition();
        var req = movingRequest();
        int ttl = ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 10);

        var server = new SyncServerState();
        UUID id = UUID.randomUUID();
        long startTick = 100;
        long endTick = startTick + ttl;
        var startPayload = new VfxPayloads.Start(id, DIM, startTick, endTick, EffectSpawn.moving(req));
        server.add(startPayload);

        var viewerHost = new SyncServerState.Viewer(UUID.randomUUID(), DIM);
        var viewerGuest = new SyncServerState.Viewer(UUID.randomUUID(), DIM);

        // Host is present from start
        server.tick(Map.of(DIM, 100L), List.of(viewerHost));

        // Advance server to tick 115 (relative tick 15)
        for (long t = 101; t <= 114; t++) {
            server.tick(Map.of(DIM, t), List.of(viewerHost));
        }

        // Guest joins at tick 115
        var deliveriesAt115 = server.tick(Map.of(DIM, 115L), List.of(viewerHost, viewerGuest));
        assertEquals(1, deliveriesAt115.size(), "Server delivers Start snapshot to joining guest");
        assertEquals(viewerGuest.player(), deliveriesAt115.getFirst().player());
        assertInstanceOf(VfxPayloads.Start.class, deliveriesAt115.getFirst().payload());

        var guestStart = (VfxPayloads.Start) deliveriesAt115.getFirst().payload();

        // Create guest SyncClientScene
        List<VdfInstance> guestInstances = new ArrayList<>();
        var guestScene = new SyncClientScene(spawn -> {
            var inst = new VdfInstance(def, spawn.origin(), spawn.direction(), spawn.parameters(), spawn.seed());
            guestInstances.add(inst);
            return new InstancePlaybackAdapter(inst);
        }, (errId, err) -> fail("Guest scene error: " + err));
        guestScene.reset(DIM);

        guestScene.receive(guestStart);
        // Guest ticks at now = 115 (fast-forwards 15 ticks)
        guestScene.tick(115L);

        assertEquals(1, guestInstances.size(), "Guest created instance on catch-up");
        var guestInst = guestInstances.getFirst();

        assertTrue(guestInst.isPresentationReady(), "Guest must be presentation ready at tick 15");
        assertFalse(guestInst.isFinished(), "Guest instance must NOT be finished at tick 15 (tail still alive)");
        assertNotNull(guestInst.wakePlayback, "Wake playback must be active");

        // At relative tick 15 (t = 0.75s), flight ended at tick 10 (t = 0.50s).
        // Surviving domes born at/near t = 0.50s have age ~0.25s, max_lifetime = 0.50s -> remaining lifetime = 0.25s.
        guestInst.prepareRender(1.0f);
        guestInst.wakePlayback.prepareSubtick(0.75);
        int visibleDomes = guestInst.wakePlayback.getVisibleDomeCount();
        assertTrue(visibleDomes > 0, "Guest must have surviving lingering domes at tick 15, found: " + visibleDomes);

        for (int i = 0; i < visibleDomes; i++) {
            double domeAge = guestInst.wakePlayback.getVisibleDomeAge(i);
            assertTrue(domeAge >= 0.20 && domeAge <= 0.50,
                    "Lingering dome age at t=0.75s must be within remaining lifetime window [0.20, 0.50], got: " + domeAge);
        }
    }

    @Test
    @DisplayName("Test C: At tick 22 (TTL expired), server emits Stop; both host and guest terminate playback.")
    void testC_TtlExpiredEmitsStopAndTerminatesBothClients() {
        var def = wakeDefinition();
        var req = movingRequest();
        int ttl = ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 10);

        var server = new SyncServerState();
        UUID id = UUID.randomUUID();
        long startTick = 100;
        long endTick = startTick + ttl; // 122
        var startPayload = new VfxPayloads.Start(id, DIM, startTick, endTick, EffectSpawn.moving(req));
        server.add(startPayload);

        var viewerHost = new SyncServerState.Viewer(UUID.randomUUID(), DIM);
        var viewerGuest = new SyncServerState.Viewer(UUID.randomUUID(), DIM);

        List<VdfInstance> hostInstances = new ArrayList<>();
        var hostScene = new SyncClientScene(spawn -> {
            var inst = new VdfInstance(def, spawn.origin(), spawn.direction(), spawn.parameters(), spawn.seed());
            hostInstances.add(inst);
            return new InstancePlaybackAdapter(inst);
        }, (errId, err) -> fail("Host scene error: " + err));
        hostScene.reset(DIM);

        List<VdfInstance> guestInstances = new ArrayList<>();
        var guestScene = new SyncClientScene(spawn -> {
            var inst = new VdfInstance(def, spawn.origin(), spawn.direction(), spawn.parameters(), spawn.seed());
            guestInstances.add(inst);
            return new InstancePlaybackAdapter(inst);
        }, (errId, err) -> fail("Guest scene error: " + err));
        guestScene.reset(DIM);

        // Host receives Start at tick 100
        var deliveries100 = server.tick(Map.of(DIM, 100L), List.of(viewerHost));
        hostScene.receive((VfxPayloads.Start) deliveries100.getFirst().payload());
        hostScene.tick(100L);

        // Guest joins at tick 110
        for (long t = 101; t <= 109; t++) {
            server.tick(Map.of(DIM, t), List.of(viewerHost));
            hostScene.tick(t);
        }
        var deliveries110 = server.tick(Map.of(DIM, 110L), List.of(viewerHost, viewerGuest));
        hostScene.tick(110L);
        guestScene.receive((VfxPayloads.Start) deliveries110.getFirst().payload());
        guestScene.tick(110L);

        // Advance to tick 121 (just before TTL expiration)
        for (long t = 111; t <= 121; t++) {
            server.tick(Map.of(DIM, t), List.of(viewerHost, viewerGuest));
            hostScene.tick(t);
            guestScene.tick(t);
        }
        assertEquals(1, server.size(), "Server session still active at tick 121");

        // At tick 122: TTL expires!
        var deliveries122 = server.tick(Map.of(DIM, 122L), List.of(viewerHost, viewerGuest));
        assertEquals(2, deliveries122.size(), "Server emits Stop to both host and guest at TTL expiry");
        assertTrue(deliveries122.stream().allMatch(d -> d.payload() instanceof VfxPayloads.Stop));
        assertEquals(0, server.size(), "Server session purged on TTL expiry");

        // Deliver Stop to both clients
        for (var d : deliveries122) {
            if (d.player().equals(viewerHost.player())) hostScene.receive((VfxPayloads.Stop) d.payload());
            if (d.player().equals(viewerGuest.player())) guestScene.receive((VfxPayloads.Stop) d.payload());
        }

        assertTrue(hostInstances.getFirst().isFinished(), "Host instance must be finished after Stop");
        assertTrue(guestInstances.getFirst().isFinished(), "Guest instance must be finished after Stop");
        assertEquals(0, hostScene.size(), "Host client scene must have 0 tracked effects");
        assertEquals(0, guestScene.size(), "Guest client scene must have 0 tracked effects");
    }

    @Test
    @DisplayName("Test D: Forced ServerVfxPlayback.stop() at tick 8 immediately purges session and client playback regardless of remaining lifetime.")
    void testD_ForcedStopAtTick8PurgesImmediately() {
        var def = wakeDefinition();
        var req = movingRequest();
        int ttl = ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 10);

        var server = new SyncServerState();
        UUID id = UUID.randomUUID();
        long startTick = 100;
        long endTick = startTick + ttl;
        var startPayload = new VfxPayloads.Start(id, DIM, startTick, endTick, EffectSpawn.moving(req));
        server.add(startPayload);

        var viewerHost = new SyncServerState.Viewer(UUID.randomUUID(), DIM);

        List<VdfInstance> hostInstances = new ArrayList<>();
        var hostScene = new SyncClientScene(spawn -> {
            var inst = new VdfInstance(def, spawn.origin(), spawn.direction(), spawn.parameters(), spawn.seed());
            hostInstances.add(inst);
            return new InstancePlaybackAdapter(inst);
        }, (errId, err) -> fail("Host scene error: " + err));
        hostScene.reset(DIM);

        var deliveries100 = server.tick(Map.of(DIM, 100L), List.of(viewerHost));
        hostScene.receive((VfxPayloads.Start) deliveries100.getFirst().payload());
        hostScene.tick(100L);

        // Advance to relative tick 8 (game tick 108)
        for (long t = 101; t <= 108; t++) {
            server.tick(Map.of(DIM, t), List.of(viewerHost));
            hostScene.tick(t);
        }

        var hostInst = hostInstances.getFirst();
        assertFalse(hostInst.isFinished(), "Host instance is active at tick 8");
        assertTrue(hostInst.wakePlayback.getActiveDomeCount() > 0, "Host wake domes are active during flight at tick 8");

        // Forced stop at tick 108
        var stopDeliveries = server.stop(id);
        assertEquals(1, stopDeliveries.size(), "Server emits Stop immediately on forced stop");
        assertEquals(0, server.size(), "Server session purged immediately");

        hostScene.receive((VfxPayloads.Stop) stopDeliveries.getFirst().payload());

        assertTrue(hostInst.isFinished(), "Host instance must be finished immediately on forced stop");
        assertEquals(0, hostInst.wakePlayback.getActiveDomeCount(), "Wake domes must be purged to 0 on forced stop");
        assertEquals(0, hostScene.size(), "Host scene must have 0 tracked effects");
    }

    @Test
    @DisplayName("Caller requested TTL <= 0 or > 1200 is immediately rejected with IllegalArgumentException")
    void testRequestedLifetimeValidation() {
        var def = wakeDefinition();
        var req = movingRequest();

        var ex0 = assertThrows(IllegalArgumentException.class, () ->
                ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 0));
        assertTrue(ex0.getMessage().contains("Server VFX lifetime must be 1..1200 ticks"));

        var exNeg = assertThrows(IllegalArgumentException.class, () ->
                ServerVfxPlayback.computeMovingLifetimeTicks(def, req, -5));
        assertTrue(exNeg.getMessage().contains("Server VFX lifetime must be 1..1200 ticks"));

        var exTooBig = assertThrows(IllegalArgumentException.class, () ->
                ServerVfxPlayback.computeMovingLifetimeTicks(def, req, 1201));
        assertTrue(exTooBig.getMessage().contains("Server VFX lifetime must be 1..1200 ticks"));
    }

    @Test
    @DisplayName("Moving wake flight requiring retention > 1200 ticks is rejected instead of silently truncated")
    void testRetentionExceeding1200TicksThrows() {
        var def = wakeDefinition();
        // 600 blocks at 10 blocks/s = 60s flight (1200 ticks) + wake (0.5s = 10 ticks) + slack (0.1s = 2 ticks) -> 1212 ticks > 1200
        var longReq = new MovingEffectRequest(WAKE_EFFECT, Vec3.ZERO, new Vec3(0, 0, 600), 10.0, FlightMotion.straight(), 99001L);

        var ex = assertThrows(IllegalArgumentException.class, () ->
                ServerVfxPlayback.computeMovingLifetimeTicks(def, longReq, 10));
        assertTrue(ex.getMessage().contains("exceeds maximum server VFX lifetime (1200 ticks)"),
                "Exception message must state required retention exceeds 1200 ticks limit: " + ex.getMessage());
    }
}

