package dev.vdfrunrender.network;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import dev.vdfrunrender.api.FlightMotion;
import dev.vdfrunrender.api.EffectRequest;
import dev.vdfrunrender.api.MovingEffectRequest;
import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.client.ClientVfxNetwork;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Opt-in LAN integration test for wake verification:
 * Two real Minecraft client processes running host and guest.
 * Verifies:
 * 1. Active flight wake sequence parity.
 * 2. Measured pause telemetry (live clock frozen over distinct game ticks, verified unchanged, advancing upon resume).
 * 3. Static contact collision (strikes real stone block in world, collisions >= 1, no births beyond hit plane, tail lingers).
 * 4. Natural completion flight (0 collisions, tail continues).
 * 5. Delayed delivery catch-up (held Start packets for flight and tail).
 * 6. Genuine late join (guest connects while pre-existing effects are in flight and lingering tail; server snapshot generation audited).
 * 7. Forced stop (verified with live domes immediately prior to Stop, and immediately purged to 0 upon processing Stop).
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class MultiplayerWakeProbe {

    private static final Path OUT = Path.of("D:/VFX-Test/VDF_RunRender_Next/runtime/build/reports/multiplayer-wake-probe");
    private static final ResourceLocation WAKE = ResourceLocation.parse("vdfrunrender:audit/wake_projectile");
    private static final ResourceLocation WAKE_LATE_JOIN = ResourceLocation.parse("vdfrunrender:audit/wake_late_join");
    private static final ResourceLocation AIR_TUNNEL = ResourceLocation.parse("vdfrunrender:audit/aero_sphere");
    private static final ResourceLocation AIR_TUNNEL_CUSTOM = ResourceLocation.parse("vdfrunrender:audit/aero_sphere_custom");
    private static final String ROLE = System.getProperty("vdfrunrender.multiplayerRole", "host");
    private static final long BOOT = System.nanoTime();

    private static boolean published, preLaunched, readyForGuest, launched, stopped, done, connecting, audienceAudited, guestBooted;
    private static long readyTick, preLaunchTick, launchTick, guestJoinedTick = -1;
    private static UUID moving1, moving2, moving3, moving4, moving5, moving6, moving7, moving8;
    private static UUID airTunnel99009, airTunnelStop99010, airTunnelCustom99011, airTunnelCatchup99012;
    private static VdfInstance lastAirTunnelInstance, lastAirTunnelCustomInstance, lastAirTunnelCatchupInstance;
    private static long airTunnelLastSampleTick = Long.MIN_VALUE, airTunnelCustomLastSampleTick = Long.MIN_VALUE;
    private static long airTunnelCatchupLastSampleTick = Long.MIN_VALUE, serverStopAllTick = Long.MIN_VALUE;
    private static boolean airTunnelFinalSampleRecorded, airTunnelCustomFinalSampleRecorded;
    private static boolean airTunnelCatchupFinalSampleRecorded, airTunnelStopWasActive, airTunnelStopObserved;
    private static boolean airTunnelCatchupStartIntercepted, airTunnelCatchupStartInjected;
    private static long airTunnelCatchupScheduledStartTick = Long.MIN_VALUE, airTunnelCatchupInjectedAtTick = Long.MIN_VALUE;
    private static AirTunnelFinalReport airTunnelFinalReport, airTunnelCustomFinalReport, airTunnelCatchupFinalReport;
    private static BlockPos obstacleCenter;

    private static VfxPayloads.Start held99004, held99005;
    private static VfxPayloads.Start held99012;
    private static boolean guestFilterInstalled;

    public record MilestoneReport(
            String milestoneId,
            long seed,
            long gameTick,
            double effectTime,
            boolean paused,
            int activeDomes,
            int visibleDomes,
            long collisions,
            String phaseId,
            String canonicalHash,
            List<WakeStateProbeHelper.CanonicalDome> domes,
            boolean finished
    ) {}

    /** Deterministic Core path and analytic air-only state at one client game tick. */
    public record AirTunnelSample(
            long seed,
            long gameTick,
            double effectTime,
            boolean paused,
            String coreStatus,
            double coreX,
            double coreY,
            double coreZ,
            double noseX,
            double noseY,
            double noseZ,
            double range,
            double speed,
            double radius,
            double flightEndTime,
            double airEndTime,
            double traveledDistance,
            double wakeFade,
            List<Double> wakeRadii,
            List<Double> wakeOpacities,
            boolean sheathActive,
            double sheathFrontAlpha,
            double sheathTailAlpha,
            boolean airTailExpired,
            String canonicalHash
    ) {}

    public record AirTunnelFinalReport(
            long sampleTick,
            double effectTime,
            double expectedEndTime,
            boolean airTailExpired,
            boolean removedFromActive
    ) {}

    private static final Map<String, MilestoneReport> MILESTONES = new LinkedHashMap<>();
    private static final List<AirTunnelSample> AIR_TUNNEL_SAMPLES = new ArrayList<>();
    private static final List<AirTunnelSample> AIR_TUNNEL_CUSTOM_SAMPLES = new ArrayList<>();
    private static final List<AirTunnelSample> AIR_TUNNEL_CATCHUP_SAMPLES = new ArrayList<>();

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.multiplayerWakeProbe") || !ROLE.equals("host")) return;
        var server = event.getServer();
        var level = server.overworld();
        if (server.getPlayerList().getPlayers().isEmpty()) return;

        try {
            long now = level.getGameTime();

            // 1. Publish server on port 25579 and setup stone obstacle
            if (!published) {
                var host = server.getPlayerList().getPlayers().getFirst();
                if (Minecraft.getInstance().player == null) return;
                if (!server.publishServer(GameType.CREATIVE, true, 25579)) {
                    throw new IllegalStateException("Cannot publish private LAN wake probe");
                }
                published = true;
                readyTick = now;

                var pHost = host.position();

                // Setup 3x3 solid stone obstacle wall for seed 99002 (contact test)
                var from2 = pHost.add(-4, 1, 3);
                obstacleCenter = BlockPos.containing(from2.add(0, 0, 5));
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        level.setBlockAndUpdate(obstacleCenter.offset(dx, dy, 0), Blocks.STONE.defaultBlockState());
                    }
                }
                write("obstacle.json", Map.of("x", obstacleCenter.getX(), "y", obstacleCenter.getY(), "z", obstacleCenter.getZ()));
                System.out.println("[host] Placed stone obstacle wall at " + obstacleCenter + " for static contact test");

                write("host-ready.json", Map.of("port", 25579, "tick", readyTick));
                System.out.println("[host] Published LAN on port 25579 at tick " + readyTick);
            }

            // 2. Launch pre-existing effects BEFORE guest connects (once guest is booted on TitleScreen)
            if (published && !preLaunched && Files.exists(OUT.resolve("guest-booted.json"))) {
                preLaunched = true;
                preLaunchTick = now;
                var host = server.getPlayerList().getPlayers().getFirst();
                var pHost = host.position();

                var from6 = pHost.add(6, 1, 3);
                moving6 = ServerVfxPlayback.playMoving(level,
                        new MovingEffectRequest(WAKE_LATE_JOIN, from6, from6.add(0, 0, 80), 10.0, FlightMotion.straight(), 99006L), 240);

                var from7 = pHost.add(8, 1, 3);
                moving7 = ServerVfxPlayback.playMoving(level,
                        new MovingEffectRequest(WAKE_LATE_JOIN, from7, from7.add(0, 0, 20), 10.0, FlightMotion.straight(), 99007L), 160);

                System.out.println("[host] Launched pre-existing effects 99006 (flight) & 99007 (tail) at tick " + preLaunchTick);
            }

            // 3. Signal guest to connect immediately
            if (preLaunched && !readyForGuest) {
                readyForGuest = true;
                write("host-ready-for-guest.json", Map.of("tick", now));
                System.out.println("[host] Host ready for guest connect at tick " + now);
            }

            // Audit audience change when guest connects
            if (server.getPlayerList().getPlayerCount() >= 2 && !audienceAudited) {
                audienceAudited = true;
                var guest = server.getPlayerList().getPlayers().get(1);
                write("server-audience-joined.json", Map.of("tick", now, "guestUuid", guest.getUUID().toString()));
                System.out.println("[host] Guest connected: audience change audited at tick " + now);
            }

            // 4. Launch synchronized test suite when guest connects, settles, and late join milestones are captured
            if (!launched && readyForGuest && server.getPlayerList().getPlayerCount() >= 2) {
                if (guestJoinedTick < 0) {
                    guestJoinedTick = now;
                    System.out.println("[host] Guest connected at tick " + guestJoinedTick + ", waiting for late join milestones to record...");
                } else if (now - guestJoinedTick >= 35
                        && MILESTONES.containsKey("milestone-real-late-join-flight")
                        && MILESTONES.containsKey("milestone-real-late-join-tail")) {
                    launched = true;
                    launchTick = now;
                    var host = server.getPlayerList().getPlayers().getFirst();
                    var pHost = host.position();

                    // 99001: Main lifecycle (distance 10 at speed 10, pause at elapsed 12..18)
                    var from1 = pHost.add(0, 1, 3);
                    moving1 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from1, from1.add(0, 0, 10), 10.0, FlightMotion.straight(), 99001L), 80);

                    // 99002: Static Contact Collision (distance 10 at speed 10, strikes stone obstacle at distance 5)
                    var from2 = pHost.add(-4, 1, 3);
                    moving2 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from2, from2.add(0, 0, 10), 10.0, FlightMotion.straight(), 99002L), 80);

                    // 99003: Natural Completion (distance 10 at speed 10, unhindered flight, 0 collisions)
                    var from3 = pHost.add(-2, 1, 3);
                    moving3 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from3, from3.add(0, 0, 10), 10.0, FlightMotion.straight(), 99003L), 80);

                    // 99004: Delayed delivery flight (distance 20 at speed 10)
                    var from4 = pHost.add(2, 1, 3);
                    moving4 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from4, from4.add(0, 0, 20), 10.0, FlightMotion.straight(), 99004L), 80);

                    // 99005: Delayed delivery tail (distance 10 at speed 10)
                    var from5 = pHost.add(4, 1, 3);
                    moving5 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from5, from5.add(0, 0, 10), 10.0, FlightMotion.straight(), 99005L), 80);

                    // 99008: Forced Stop (distance 10 at speed 10, stopped at elapsed 20 while active domes > 0)
                    var from8 = pHost.add(-6, 1, 3);
                    moving8 = ServerVfxPlayback.playMoving(level,
                            new MovingEffectRequest(WAKE, from8, from8.add(0, 0, 10), 10.0, FlightMotion.straight(), 99008L), 80);

                    // 99009: New analytic air-tunnel asset; pause/resume while in flight,
                    // then sample through the common wake fade after the sphere completes.
                    var from9 = pHost.add(10, 32, 3);
                    airTunnel99009 = ServerVfxPlayback.play(level,
                            new EffectRequest(AIR_TUNNEL, from9, new Vec3(0, 0, 1), Map.of("range", 12.0, "speed", 12.0), 99009L), 100);

                    // 99010: Separate air-tunnel instance stopped during its flight.
                    var from10 = pHost.add(13, 32, 3);
                    airTunnelStop99010 = ServerVfxPlayback.play(level,
                            new EffectRequest(AIR_TUNNEL, from10, new Vec3(0, 0, 1), Map.of("range", 12.0, "speed", 12.0), 99010L), 80);

                    // 99011: Custom air-tunnel asset with overrides (5 wake caps, custom sheath);
                    var from11 = pHost.add(16, 32, 3);
                    airTunnelCustom99011 = ServerVfxPlayback.play(level,
                            new EffectRequest(AIR_TUNNEL_CUSTOM, from11, new Vec3(0, 0, 1), Map.of("range", 12.0, "speed", 12.0), 99011L), 100);

                    // 99012: Same custom asset, continuously running on host while guest delays Start into the fade.
                    var from12 = pHost.add(19, 32, 3);
                    airTunnelCatchup99012 = ServerVfxPlayback.play(level,
                            new EffectRequest(AIR_TUNNEL_CUSTOM, from12, new Vec3(0, 0, 1), Map.of("range", 12.0, "speed", 12.0), 99012L), 100);

                    write("server-launch.json", Map.of("tick", launchTick, "players", server.getPlayerList().getPlayerCount()));
                    System.out.println("[host] Launched synchronized wake effects at tick " + launchTick);
                }
            }

            if (launched) {
                long elapsed = now - launchTick;

                // Milestone 2 Pause moving1 at launchTick + 12
                if (elapsed == 12) {
                    ServerVfxPlayback.pause(server, moving1);
                    System.out.println("[host] Paused moving1 at tick " + now);
                }

                // Resume moving1 at launchTick + 18
                if (elapsed == 18) {
                    ServerVfxPlayback.resume(server, moving1);
                    System.out.println("[host] Resumed moving1 at tick " + now);
                }

                // Milestone 6 Forced Stop moving8 at launchTick + 20 (while active domes > 0)
                if (elapsed == 20) {
                    ServerVfxPlayback.stop(server, moving8);
                    write("server-stop-sent.json", Map.of("tick", now));
                    System.out.println("[host] Forced stop moving8 at tick " + now);
                }

                // Pause/resume the new analytic effect without changing its Core or air age.
                if (elapsed == 8) {
                    ServerVfxPlayback.pause(server, airTunnel99009);
                    System.out.println("[host] Paused air-tunnel seed 99009 at tick " + now);
                }
                if (elapsed == 12) {
                    ServerVfxPlayback.resume(server, airTunnel99009);
                    ServerVfxPlayback.stop(server, airTunnelStop99010);
                    write("air-tunnel-stop-sent.json", Map.of("tick", now, "seed", 99010L));
                    System.out.println("[host] Resumed air-tunnel seed 99009 and stopped seed 99010 at tick " + now);
                }

                // Pause/resume the custom tail after Core flight completion (flightEnd=1.0s).
                if (elapsed == 24) {
                    ServerVfxPlayback.pause(server, airTunnelCustom99011);
                    System.out.println("[host] Paused custom air-tunnel tail after flight at tick " + now);
                }
                if (elapsed == 28) {
                    ServerVfxPlayback.resume(server, airTunnelCustom99011);
                    System.out.println("[host] Resumed custom air-tunnel tail at tick " + now);
                }

                // Cleanup all at launchTick + 60
                if (!stopped && elapsed >= 60) {
                    stopped = true;
                    ServerVfxPlayback.stopAll(server);
                    write("server-stopped.json", Map.of("tick", now, "active", ServerVfxPlayback.activeCount(server)));
                    System.out.println("[host] Server stopped all at tick " + now);
                }
            }

        } catch (Throwable failure) {
            finish(false, failure.toString());
        }
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.multiplayerWakeProbe") || done) return;
        var mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;

        try {
            if ((System.nanoTime() - BOOT) / 1e9 > 150) {
                finish(false, "Multiplayer wake probe timed out after 150s");
                return;
            }

            // Signal host that guest is booted and on TitleScreen, ready to connect
            if (ROLE.equals("guest") && !guestBooted && mc.getOverlay() == null && mc.screen != null && !Files.exists(OUT.resolve("guest-booted.json"))) {
                guestBooted = true;
                write("guest-booted.json", Map.of("time", System.currentTimeMillis()));
                System.out.println("[guest] Minecraft booted and on TitleScreen, ready to connect");
            }

            // Guest connects once host-ready-for-guest.json exists
            if (ROLE.equals("guest") && !connecting && mc.getOverlay() == null && Files.exists(OUT.resolve("host-ready-for-guest.json"))) {
                connecting = true;
                ConnectScreen.startConnecting(mc.screen, mc,
                        ServerAddress.parseString("127.0.0.1:25579"),
                        new ServerData("Private Wake Probe", "127.0.0.1:25579", ServerData.Type.LAN),
                        false, null);
                System.out.println("[guest] Connecting to LAN server at 127.0.0.1:25579...");
                return;
            }

            if (ROLE.equals("guest") && guestFilterInstalled && mc.level == null && !done) {
                finish(false, "Guest disconnected before collecting all milestones");
                return;
            }

            if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;

            long currentLevelTick = mc.level.getGameTime();
            if (serverStopAllTick == Long.MIN_VALUE && Files.exists(OUT.resolve("server-stopped.json"))) {
                serverStopAllTick = readStopAllTick();
            }

            // Install packet filter on guest to hold seeds 99004 and 99005 for delayed delivery test
            if (ROLE.equals("guest") && !guestFilterInstalled) {
                guestFilterInstalled = true;
                ClientVfxNetwork.setStartFilter(start -> {
                    long seed = start.spawn().seed();
                    if (seed == 99004L) {
                        held99004 = start;
                        System.out.println("[guest] Filtered & held start packet for seed 99004");
                        return false;
                    }
                    if (seed == 99005L) {
                        held99005 = start;
                        System.out.println("[guest] Filtered & held start packet for seed 99005");
                        return false;
                    }
                    if (seed == 99012L) {
                        held99012 = start;
                        airTunnelCatchupStartIntercepted = true;
                        airTunnelCatchupScheduledStartTick = start.startTick();
                        System.out.println("[guest] Filtered & held custom air-tunnel Start for seed 99012");
                        return false;
                    }
                    return true;
                });
            }

            // Deliver held delayed-delivery packets at target ticks
            if (ROLE.equals("guest")) {
                if (held99004 != null && currentLevelTick >= held99004.startTick() + 8) {
                    System.out.println("[guest] Injecting held start packet for seed 99004 at tick " + currentLevelTick);
                    ClientVfxNetwork.injectStart(held99004);
                    held99004 = null;
                }
                if (held99005 != null && currentLevelTick >= held99005.startTick() + 24) {
                    System.out.println("[guest] Injecting held start packet for seed 99005 at tick " + currentLevelTick);
                    ClientVfxNetwork.injectStart(held99005);
                    held99005 = null;
                }
                if (held99012 != null && currentLevelTick >= held99012.startTick() + 24) {
                    airTunnelCatchupInjectedAtTick = currentLevelTick;
                    airTunnelCatchupStartInjected = true;
                    System.out.println("[guest] Injecting held custom air-tunnel Start for seed 99012 at tick " + currentLevelTick);
                    ClientVfxNetwork.injectStart(held99012);
                    held99012 = null;
                }
            }

            for (var e : VdfRuntimeManager.INSTANCE.active()) {
                long seed = e.core().particleRandomSeed();
                double simTime = e.core().effectTimeSeconds();

                if (seed == 99009L && e.airTunnelPlayback != null && e.isPresentationReady()
                        && currentLevelTick != airTunnelLastSampleTick) {
                    lastAirTunnelInstance = e;
                    airTunnelLastSampleTick = currentLevelTick;
                    AIR_TUNNEL_SAMPLES.add(recordAirTunnelSample(e, currentLevelTick));
                } else if (seed == 99009L && e.airTunnelPlayback != null) {
                    lastAirTunnelInstance = e;
                }

                if (seed == 99011L && e.airTunnelPlayback != null && e.isPresentationReady()
                        && currentLevelTick != airTunnelCustomLastSampleTick) {
                    lastAirTunnelCustomInstance = e;
                    airTunnelCustomLastSampleTick = currentLevelTick;
                    AIR_TUNNEL_CUSTOM_SAMPLES.add(recordAirTunnelSample(e, currentLevelTick));
                } else if (seed == 99011L && e.airTunnelPlayback != null) {
                    lastAirTunnelCustomInstance = e;
                }

                if (seed == 99012L && e.airTunnelPlayback != null && e.isPresentationReady()
                        && currentLevelTick != airTunnelCatchupLastSampleTick) {
                    lastAirTunnelCatchupInstance = e;
                    airTunnelCatchupLastSampleTick = currentLevelTick;
                    AIR_TUNNEL_CATCHUP_SAMPLES.add(recordAirTunnelSample(e, currentLevelTick));
                } else if (seed == 99012L && e.airTunnelPlayback != null) {
                    lastAirTunnelCatchupInstance = e;
                }

                if (seed == 99010L && e.airTunnelPlayback != null) {
                    if (!Files.exists(OUT.resolve("air-tunnel-stop-sent.json"))
                            && simTime >= 0.35 && simTime <= 0.55 && !e.isFinished()) {
                        airTunnelStopWasActive = true;
                    } else if (Files.exists(OUT.resolve("air-tunnel-stop-sent.json")) && !e.isFinished()) {
                        // The Stop control has not reached this client yet.
                    }
                }
                if (e.wakePlayback == null) continue;

                // 1. Genuine Late Join (Seeds 99006 & 99007, launched pre-guest)
                if (seed == 99006L && simTime >= 5.5 && simTime <= 5.80 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-real-late-join-flight")) {
                    recordMilestone("milestone-real-late-join-flight", e, simTime, e.isPaused());
                }
                if (seed == 99007L && simTime >= 5.5 && simTime <= 5.80 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-real-late-join-tail")) {
                    recordMilestone("milestone-real-late-join-tail", e, simTime, e.isPaused());
                }

                // 2. Main Lifecycle (Seed 99001)
                if (seed == 99001L) {
                    // Milestone 1: Active Flight (sample at ~0.50s)
                    if (simTime >= 0.50 && simTime <= 0.55 && !e.isPaused() && e.isPresentationReady() && !MILESTONES.containsKey("milestone-1-active-flight")) {
                        recordMilestone("milestone-1-active-flight", e, simTime, false);
                    }

                    // Milestone 2: Measured Pause Telemetry over distinct game ticks
                    if (e.isPaused() && e.isPresentationReady()) {
                        if (!MILESTONES.containsKey("milestone-2-paused-14")) {
                            recordMilestone("milestone-2-paused-14", e, simTime, true);
                        } else if (!MILESTONES.containsKey("milestone-2-paused-16")) {
                            var m14 = MILESTONES.get("milestone-2-paused-14");
                            if (currentLevelTick >= m14.gameTick() + 2) {
                                recordMilestone("milestone-2-paused-16", e, simTime, true);
                            }
                        }
                    }
                }

                // 3. Static Contact Collision (Seed 99002): strikes stone obstacle at distance 5
                if (seed == 99002L && simTime >= 0.70 && simTime <= 0.85 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-3-static-contact")) {
                    recordMilestone("milestone-3-static-contact", e, simTime, e.isPaused());
                }

                // 4. Natural Flight Completion & Lingering Tail (Seed 99003): unhindered flight
                if (seed == 99003L && simTime >= 1.20 && simTime <= 1.35 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-3-natural-completion")) {
                    recordMilestone("milestone-3-natural-completion", e, simTime, e.isPaused());
                }

                // 5. Delayed Delivery in Flight (Seed 99004)
                if (seed == 99004L && simTime >= 0.45 && simTime <= 0.55 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-4-delayed-delivery-flight")) {
                    recordMilestone("milestone-4-delayed-delivery-flight", e, simTime, e.isPaused());
                }

                // 6. Delayed Delivery in Tail (Seed 99005)
                if (seed == 99005L && simTime >= 1.25 && simTime <= 1.40 && e.isPresentationReady() && !MILESTONES.containsKey("milestone-5-delayed-delivery-tail")) {
                    recordMilestone("milestone-5-delayed-delivery-tail", e, simTime, e.isPaused());
                }

                // 7. Forced Stop (Seed 99008): capture immediately before stop
                if (seed == 99008L && !MILESTONES.containsKey("milestone-6-before-stop") && !Files.exists(OUT.resolve("server-stop-sent.json"))) {
                    if (simTime >= 0.65 && simTime <= 0.85 && !e.isFinished() && e.wakePlayback.getActiveDomeCount() > 0) {
                        recordMilestone("milestone-6-before-stop", e, simTime, e.isPaused());
                    }
                }
            }

            // Milestone 6 Forced Stop: inspected immediately upon Stop message delivery
            if (Files.exists(OUT.resolve("server-stop-sent.json")) && !MILESTONES.containsKey("milestone-6-forced-stop")) {
                var instOpt = VdfRuntimeManager.INSTANCE.active().stream()
                        .filter(inst -> inst.core().particleRandomSeed() == 99008L)
                        .findFirst();
                if (instOpt.isPresent()) {
                    var inst = instOpt.get();
                    if (inst.isFinished()) {
                        recordMilestone("milestone-6-forced-stop", inst, inst.core().effectTimeSeconds(), false);
                    }
                } else if (MILESTONES.containsKey("milestone-6-before-stop")) {
                    // Removed and stopped from active list
                    MILESTONES.put("milestone-6-forced-stop",
                            new MilestoneReport("milestone-6-forced-stop", 99008L, currentLevelTick, 0.0, false,
                                    0, 0, 0, "stopped", "empty:0", List.of(), true));
                    System.out.println("[" + ROLE + "] Milestone captured: milestone-6-forced-stop (purged)");
                }
            }

            // The manager may remove an air-only effect on the first tick after the
            // wake deadline. Retain its last snapshot and report it after removal;
            // never advance the instance manually or make this probe depend on terrain.
            if (!airTunnelFinalSampleRecorded && lastAirTunnelInstance != null
                    && VdfRuntimeManager.INSTANCE.active().stream().noneMatch(inst -> inst.core().particleRandomSeed() == 99009L)
                    && !lastAirTunnelInstance.airTunnelPlayback.keepsAlive(lastAirTunnelInstance.current.effectTime)) {
                var finalSample = recordAirTunnelSample(lastAirTunnelInstance, currentLevelTick);
                AIR_TUNNEL_SAMPLES.add(finalSample);
                airTunnelFinalReport = new AirTunnelFinalReport(currentLevelTick, finalSample.effectTime(), finalSample.airEndTime(),
                        finalSample.airTailExpired(), true);
                airTunnelFinalSampleRecorded = true;
            }
            if (!airTunnelCustomFinalSampleRecorded && lastAirTunnelCustomInstance != null
                    && VdfRuntimeManager.INSTANCE.active().stream().noneMatch(inst -> inst.core().particleRandomSeed() == 99011L)
                    && !lastAirTunnelCustomInstance.airTunnelPlayback.keepsAlive(lastAirTunnelCustomInstance.current.effectTime)) {
                var finalSample = recordAirTunnelSample(lastAirTunnelCustomInstance, currentLevelTick);
                AIR_TUNNEL_CUSTOM_SAMPLES.add(finalSample);
                airTunnelCustomFinalReport = new AirTunnelFinalReport(currentLevelTick, finalSample.effectTime(), finalSample.airEndTime(),
                        finalSample.airTailExpired(), true);
                airTunnelCustomFinalSampleRecorded = true;
            }
            if (!airTunnelCatchupFinalSampleRecorded && lastAirTunnelCatchupInstance != null
                    && VdfRuntimeManager.INSTANCE.active().stream().noneMatch(inst -> inst.core().particleRandomSeed() == 99012L)
                    && !lastAirTunnelCatchupInstance.airTunnelPlayback.keepsAlive(lastAirTunnelCatchupInstance.current.effectTime)) {
                var finalSample = recordAirTunnelSample(lastAirTunnelCatchupInstance, currentLevelTick);
                AIR_TUNNEL_CATCHUP_SAMPLES.add(finalSample);
                airTunnelCatchupFinalReport = new AirTunnelFinalReport(currentLevelTick, finalSample.effectTime(), finalSample.airEndTime(),
                        finalSample.airTailExpired(), true);
                airTunnelCatchupFinalSampleRecorded = true;
            }
            if (Files.exists(OUT.resolve("air-tunnel-stop-sent.json"))
                    && VdfRuntimeManager.INSTANCE.active().stream().noneMatch(inst -> inst.core().particleRandomSeed() == 99010L)) {
                airTunnelStopObserved = true;
            }

            // Keep the existing wake milestones and require every analytic air case
            // to finish naturally before stopAll can act as forced cleanup.
            if (Files.exists(OUT.resolve("server-stopped.json"))
                    && MILESTONES.containsKey("milestone-real-late-join-flight")
                    && MILESTONES.containsKey("milestone-real-late-join-tail")
                    && MILESTONES.containsKey("milestone-1-active-flight")
                    && MILESTONES.containsKey("milestone-2-paused-14")
                    && MILESTONES.containsKey("milestone-2-paused-16")
                    && MILESTONES.containsKey("milestone-3-static-contact")
                    && MILESTONES.containsKey("milestone-3-natural-completion")
                    && MILESTONES.containsKey("milestone-4-delayed-delivery-flight")
                    && MILESTONES.containsKey("milestone-5-delayed-delivery-tail")
                    && MILESTONES.containsKey("milestone-6-forced-stop")) {
                boolean airTunnelCasesComplete = airTunnelFinalSampleRecorded
                        && airTunnelCustomFinalSampleRecorded
                        && airTunnelCatchupFinalSampleRecorded
                        && (!ROLE.equals("guest") || airTunnelCatchupStartInjected)
                        && !AIR_TUNNEL_CATCHUP_SAMPLES.isEmpty()
                        && airTunnelStopObserved
                        && finalBeforeStopAll(airTunnelFinalReport)
                        && finalBeforeStopAll(airTunnelCustomFinalReport)
                        && finalBeforeStopAll(airTunnelCatchupFinalReport);
                if (serverStopAllTick != Long.MIN_VALUE && currentLevelTick >= serverStopAllTick && !airTunnelCasesComplete) {
                    finish(false, "Air-tunnel completion requirements were not met before stopAll tick " + serverStopAllTick);
                    return;
                }
                if (!airTunnelCasesComplete) return;
                if (ROLE.equals("host")) {
                    if (Files.exists(OUT.resolve("guest-result.json"))) {
                        finish(true, "");
                    }
                } else {
                    finish(true, "");
                }
            }

        } catch (Throwable failure) {
            finish(false, failure.toString());
        }
    }

    private static void recordMilestone(String id, VdfInstance inst, double effectTime, boolean paused) {
        long seed = inst.core().particleRandomSeed();
        long gameTick = Minecraft.getInstance().level != null ? Minecraft.getInstance().level.getGameTime() : 0L;
        long collisions = inst.particleFeatures != null ? inst.particleFeatures.collisions() : 0L;
        String phaseId = inst.current != null ? inst.current.phaseId : "none";
        var domes = WakeStateProbeHelper.extract(inst, effectTime);
        String hash = WakeStateProbeHelper.computeStateHash(domes);
        int active = inst.wakePlayback != null ? inst.wakePlayback.getActiveDomeCount() : 0;
        int visible = domes.size();
        boolean finished = inst.isFinished();
        var report = new MilestoneReport(id, seed, gameTick, effectTime, paused, active, visible, collisions, phaseId, hash, domes, finished);
        MILESTONES.put(id, report);
        System.out.println("[" + ROLE + "] Milestone captured: " + id + " (seed=" + seed + ", tick=" + gameTick + ", time=" + effectTime + ", active=" + active + ", visible=" + visible + ", collisions=" + collisions + ", phase=" + phaseId + ", hash=" + hash + ")");
    }

    private static synchronized void finish(boolean success, String failure) {
        if (done) return;
        done = true;
        try {
            write(ROLE + "-result.json", Map.ofEntries(
                    Map.entry("success", success),
                    Map.entry("failure", failure),
                    Map.entry("role", ROLE),
                    Map.entry("milestones", MILESTONES),
                    Map.entry("airTunnelSamples", List.copyOf(AIR_TUNNEL_SAMPLES)),
                    Map.entry("airTunnelCustomSamples", List.copyOf(AIR_TUNNEL_CUSTOM_SAMPLES)),
                    Map.entry("airTunnelCatchupSamples", List.copyOf(AIR_TUNNEL_CATCHUP_SAMPLES)),
                    Map.entry("airTunnelStop", Map.of("activeBeforeStop", airTunnelStopWasActive, "removedAfterStop", airTunnelStopObserved)),
                    Map.entry("airTunnelCatchupDelivery", Map.of(
                            "heldStart", airTunnelCatchupStartIntercepted,
                            "scheduledStartTick", airTunnelCatchupScheduledStartTick == Long.MIN_VALUE ? -1L : airTunnelCatchupScheduledStartTick,
                            "injectedAtGameTick", airTunnelCatchupInjectedAtTick == Long.MIN_VALUE ? -1L : airTunnelCatchupInjectedAtTick
                    )),
                    Map.entry("airTunnelFinals", Map.of(
                            "default", exportFinalReport(airTunnelFinalReport),
                            "custom", exportFinalReport(airTunnelCustomFinalReport),
                            "catchup", exportFinalReport(airTunnelCatchupFinalReport)
                    )),
                    Map.entry("stopAllTick", serverStopAllTick),
                    Map.entry("airTunnelSpecs", Map.of(
                            "default", exportSpecMap(lastAirTunnelInstance),
                            "custom", exportSpecMap(lastAirTunnelCustomInstance),
                            "catchup", exportSpecMap(lastAirTunnelCatchupInstance)
                    )),
                    Map.entry("trackedCount", ClientVfxNetwork.trackedCount())
            ));
        } catch (Exception ignored) {}
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().stop());
    }

    private static Map<String, Object> exportFinalReport(AirTunnelFinalReport report) {
        if (report == null) return Map.of();
        return Map.of(
                "sampleTick", report.sampleTick(),
                "effectTime", report.effectTime(),
                "expectedEndTime", report.expectedEndTime(),
                "airTailExpired", report.airTailExpired(),
                "removedFromActive", report.removedFromActive(),
                "stopAllTick", serverStopAllTick,
                "beforeStopAll", report.sampleTick() < serverStopAllTick
        );
    }

    private static boolean finalBeforeStopAll(AirTunnelFinalReport report) {
        return report != null && report.removedFromActive() && report.airTailExpired()
                && report.effectTime() >= report.expectedEndTime() - 1e-9
                && serverStopAllTick != Long.MIN_VALUE && report.sampleTick() < serverStopAllTick;
    }

    private static long readStopAllTick() throws Exception {
        var json = JsonParser.parseString(Files.readString(OUT.resolve("server-stopped.json"))).getAsJsonObject();
        return json.get("tick").getAsLong();
    }

    private static Map<String, Object> exportSpecMap(VdfInstance inst) {
        if (inst == null || inst.airTunnelPlayback == null) return Map.of();
        var air = inst.airTunnelPlayback;
        var p = air.profile();
        var s = p.spec();
        var map = new LinkedHashMap<String, Object>();
        map.put("wakeCount", s.wakeCount());
        map.put("sheathFrontRatio", s.sheathFrontRatio());
        map.put("sheathRearRatio", s.sheathRearRatio());
        map.put("sheathRadiusScale", s.sheathRadiusScale());
        map.put("sheathOpacityScale", s.sheathOpacityScale());
        map.put("wakeRadiusStartRatio", s.wakeRadiusStartRatio());
        map.put("wakeRadiusEndRatio", s.wakeRadiusEndRatio());
        map.put("wakeExpansionStartSeconds", s.wakeExpansionStartSeconds());
        map.put("wakeExpansionEndSeconds", s.wakeExpansionEndSeconds());
        map.put("wakeFadeStartAfterFlightSeconds", s.wakeFadeStartAfterFlightSeconds());
        map.put("wakeFadeEndAfterFlightSeconds", s.wakeFadeEndAfterFlightSeconds());
        var g = s.ground();
        var groundMap = new LinkedHashMap<String, Object>();
        groundMap.put("enabled", g.enabled());
        groundMap.put("widthScale", g.widthScale());
        groundMap.put("surfaceReliefScale", g.surfaceReliefScale());
        groundMap.put("opacityScale", g.opacityScale());
        groundMap.put("recoverySeconds", g.recoverySeconds());
        map.put("ground", groundMap);
        map.put("flightEndTime", air.flightEndTime());
        map.put("fadeStartTime", air.fadeStartTime());
        map.put("wakeFadeEndTime", air.wakeFadeEndTime());
        map.put("sheathEndTime", air.sheathEndTime());
        map.put("endTime", air.endTime());
        return map;
    }

    private static void write(String file, Object value) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve(file), new GsonBuilder().setPrettyPrinting().create().toJson(value));
    }

    private static AirTunnelSample recordAirTunnelSample(VdfInstance instance, long gameTick) {
        var air = instance.airTunnelPlayback;
        var profile = air.profile();
        int head = -1;
        for (int row = 0; row < instance.current.count; row++) {
            if ("head".equals(instance.current.ids[row])) {
                head = row;
                break;
            }
        }
        if (head < 0) throw new IllegalStateException("Air-tunnel Core snapshot has no head component");

        double effectTime = instance.current.effectTime;
        double coreX = instance.current.x[head], coreY = instance.current.y[head], coreZ = instance.current.z[head];
        double[] nose = new double[3];
        air.nosePosition(effectTime, nose);
        int wakeCount = profile.wakeCount();
        var wakeRadii = new ArrayList<Double>(wakeCount);
        var wakeOpacities = new ArrayList<Double>(wakeCount);
        var canonical = new StringBuilder(768);
        append(canonical, effectTime);
        append(canonical, coreX); append(canonical, coreY); append(canonical, coreZ);
        append(canonical, nose[0]); append(canonical, nose[1]); append(canonical, nose[2]);
        append(canonical, air.range()); append(canonical, air.speed()); append(canonical, air.radius());
        append(canonical, air.flightEndTime()); append(canonical, air.endTime());
        append(canonical, air.distanceAtTime(effectTime));
        append(canonical, profile.wakeFade(effectTime));
        for (int cap = 0; cap < wakeCount; cap++) {
            double capAge = effectTime - profile.wakeBirthTime(cap);
            double radius = profile.wakeRadius(capAge);
            double opacity = profile.wakeOpacity(capAge, effectTime);
            wakeRadii.add(radius);
            wakeOpacities.add(opacity);
            append(canonical, radius); append(canonical, opacity);
        }
        boolean sheathActive = profile.sheathActive(effectTime);
        append(canonical, sheathActive ? 1.0 : 0.0);
        var spec = profile.spec();
        append(canonical, spec.wakeCount());
        append(canonical, spec.sheathFrontRatio());
        append(canonical, spec.sheathRearRatio());
        append(canonical, spec.sheathRadiusScale());
        append(canonical, spec.sheathOpacityScale());
        append(canonical, spec.wakeRadiusStartRatio());
        append(canonical, spec.wakeRadiusEndRatio());
        append(canonical, spec.wakeExpansionStartSeconds());
        append(canonical, spec.wakeExpansionEndSeconds());
        append(canonical, spec.wakeFadeStartAfterFlightSeconds());
        append(canonical, spec.wakeFadeEndAfterFlightSeconds());
        append(canonical, air.flightEndTime());
        append(canonical, air.fadeStartTime());
        append(canonical, air.wakeFadeEndTime());
        append(canonical, air.sheathEndTime());
        append(canonical, air.endTime());
        for (int pt = 0; pt < AirTunnelProfile.SHEATH_POINT_COUNT; pt++) {
            append(canonical, profile.sheathOffset(pt));
            append(canonical, profile.sheathRadius(pt));
            append(canonical, profile.sheathAlpha(pt));
        }

        boolean tailExpired = !air.keepsAlive(effectTime);
        return new AirTunnelSample(
                instance.core().particleRandomSeed(), gameTick, effectTime, instance.isPaused(),
                instance.current.status.name(), coreX, coreY, coreZ,
                nose[0], nose[1], nose[2], air.range(), air.speed(), air.radius(),
                air.flightEndTime(), air.endTime(), air.distanceAtTime(effectTime), profile.wakeFade(effectTime),
                List.copyOf(wakeRadii), List.copyOf(wakeOpacities), sheathActive,
                profile.sheathAlpha(0), profile.sheathAlpha(AirTunnelProfile.SHEATH_POINT_COUNT - 1),
                tailExpired, sha256(canonical.toString()));
    }

    private static void append(StringBuilder out, double value) {
        out.append(Long.toHexString(Double.doubleToLongBits(value))).append(';');
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the JRE", impossible);
        }
    }
}
