package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Real-client capture of a particle cloud gathering, charging, and launching as a focused shot. */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class AttractionLaunchRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.attractionLaunchProbe.output", "../runtime/build/reports/attraction-launch-probe"));
    private static final ResourceLocation ASSET = ResourceLocation.parse("vdfrunrender:audit/attraction_launch");
    private static final long SEED = 499712L;
    private static final Vec3 GATHER_EYE = new Vec3(0.0, 2.5, 6.0);
    private static final Vec3 GATHER_TARGET = Vec3.ZERO;
    private static final Vec3 LAUNCH_EYE = new Vec3(9.0, 5.0, 9.0);
    private static final Vec3 LAUNCH_TARGET = new Vec3(0.0, 0.0, 7.0);
    private static boolean done;

    private AttractionLaunchRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.attractionLaunchProbe") || done) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
        var continuity = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        boolean originalProfiling = profiler.enabled();
        VdfRuntimeManager manager = null;
        VdfInstance effect = null;
        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            Files.createDirectories(OUT);
            report.put("asset", ASSET.toString());
            report.put("seed", SEED);
            report.put("backendSelection", "explicit_cpu_for_probe");
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("captureScheduleSeconds", Map.of("gather", 0.1, "charge", 0.7,
                    "prelaunchCheck", 1.025, "release", 1.05, "launch", 1.1, "flight", 1.3, "expired", 2.8));
            report.put("cameras", Map.of(
                    "gatherAndCharge", camera(GATHER_EYE, GATHER_TARGET),
                    "launchAndFlight", camera(LAUNCH_EYE, LAUNCH_TARGET)));
            report.put("captures", captures);
            report.put("continuity", continuity);

            var definition = registry.definitions().get(ASSET);
            if (definition == null) {
                throw new IllegalStateException("Missing attraction-launch asset: " + registry.errors().get(ASSET));
            }
            for (String componentId : new String[] {"gather_stream", "charge_orb", "launch_head", "launch_wake"}) {
                if (!definition.components().containsKey(componentId)) {
                    throw new IllegalStateException("Attraction-launch asset is missing component " + componentId);
                }
            }

            manager = new VdfRuntimeManager(1, 256);
            effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            report.put("managerMode", "isolated_single_instance");
            writeReport(report);

            tickTo(manager, effect, 0.1);
            var gather = capture(effect, "attraction_launch_gather.png", 0.1, GATHER_EYE, GATHER_TARGET);
            captures.put("gather", gather);
            writeReport(report);
            assertCaptureRendered("gather", gather, false);
            if (number(gather, "gatherCount") != 32 || number(gather, "meanGatherRadius") <= 0.5) {
                throw new IllegalStateException("Gather burst did not expose the expected 32-particle outer cloud: " + gather);
            }
            if (Boolean.TRUE.equals(gather.get("launchPresent"))) {
                throw new IllegalStateException("Launch was already active during gather");
            }

            tickTo(manager, effect, 0.7);
            var charge = capture(effect, "attraction_launch_charge.png", 0.7, GATHER_EYE, GATHER_TARGET);
            captures.put("charge", charge);
            writeReport(report);
            assertCaptureRendered("charge", charge, false);
            double initialRadius = number(gather, "meanGatherRadius");
            double gatheredRadius = number(charge, "meanGatherRadius");
            double initialChargeScale = number(gather, "chargeScale");
            double chargedScale = number(charge, "chargeScale");
            if (number(charge, "gatherCount") != 32 || gatheredRadius >= initialRadius - 0.05) {
                throw new IllegalStateException("Same gather cohort did not contract by at least 0.05: initial="
                        + initialRadius + ", charge=" + gatheredRadius + ", count=" + number(charge, "gatherCount"));
            }
            if (chargedScale <= initialChargeScale + 0.1) {
                throw new IllegalStateException("Charge orb did not grow between gather and charge: initial="
                        + initialChargeScale + ", charge=" + chargedScale);
            }
            continuity.put("gatherCohortCountStable", true);
            continuity.put("gatherRadiusDecreased", true);
            continuity.put("chargeScaleIncreased", true);
            continuity.put("initialGatherRadius", initialRadius);
            continuity.put("chargedGatherRadius", gatheredRadius);
            continuity.put("initialChargeScale", initialChargeScale);
            continuity.put("chargedScale", chargedScale);

            tickTo(manager, effect, 0.825);
            var peakMetrics = metrics(effect);
            double peakChargeScale = number(peakMetrics, "chargeScale");

            tickTo(manager, effect, 1.025);
            var prelaunch = metrics(effect);
            boolean launchAbsentBeforeTransition = !Boolean.TRUE.equals(prelaunch.get("launchPresent"));
            double prelaunchScale = number(prelaunch, "chargeScale");
            double prelaunchX = number(prelaunch, "chargeX");
            double prelaunchY = number(prelaunch, "chargeY");
            double prelaunchZ = number(prelaunch, "chargeZ");
            boolean compressionScaleContracted = prelaunchScale < peakChargeScale - 0.04;
            if (!compressionScaleContracted) {
                throw new IllegalStateException("Orb did not contract in compression pulse before release: peak="
                        + peakChargeScale + ", prelaunch=" + prelaunchScale);
            }
            continuity.put("prelaunchCheckEffectTime", effect.current.effectTime);
            continuity.put("launchAbsentBeforeTransition", launchAbsentBeforeTransition);
            continuity.put("compressionScaleContracted", compressionScaleContracted);
            continuity.put("peakChargeScale", peakChargeScale);
            continuity.put("prelaunchScale", prelaunchScale);
            continuity.put("prelaunchMetrics", prelaunch);
            if (!launchAbsentBeforeTransition || number(prelaunch, "launchZ") != 0.0) {
                throw new IllegalStateException("Launch component appeared before the authored phase transition: " + prelaunch);
            }

            // Exact release boundary: capture release with the gather camera to inspect handoff without camera jump
            tickTo(manager, effect, 1.05);
            var release = capture(effect, "attraction_launch_release.png", 1.05, GATHER_EYE, GATHER_TARGET);
            captures.put("release", release);
            writeReport(report);
            assertCaptureRendered("release", release, false);

            var releaseMetrics = metrics(effect);
            double releaseX = number(releaseMetrics, "launchX");
            double releaseY = number(releaseMetrics, "launchY");
            double releaseZ = number(releaseMetrics, "launchZ");
            double releaseScale = number(releaseMetrics, "launchScale");
            double posDeltaX = Math.abs(releaseX - prelaunchX);
            double posDeltaY = Math.abs(releaseY - prelaunchY);
            double posDeltaZ = Math.abs(releaseZ - prelaunchZ);
            double scaleDelta = Math.abs(releaseScale - prelaunchScale);
            boolean handoffCoincident = Boolean.TRUE.equals(releaseMetrics.get("launchPresent"))
                    && !Boolean.TRUE.equals(releaseMetrics.get("chargePresent"))
                    && posDeltaX < 1e-4 && posDeltaY < 1e-4 && posDeltaZ < 1e-4
                    && Math.abs(releaseScale - 0.82) < 1e-4 && scaleDelta < 0.02
                    && number(releaseMetrics, "gatherCount") == 0;

            continuity.put("handoffCoincident", handoffCoincident);
            continuity.put("handoffPosDeltaX", posDeltaX);
            continuity.put("handoffPosDeltaY", posDeltaY);
            continuity.put("handoffPosDeltaZ", posDeltaZ);
            continuity.put("handoffScaleDelta", scaleDelta);
            continuity.put("prelaunchOrbScale", prelaunchScale);
            continuity.put("postReleaseHeadScale", releaseScale);
            continuity.put("gatherCohortExpiredAfterRelease", number(releaseMetrics, "gatherCount") == 0);
            if (!handoffCoincident) {
                throw new IllegalStateException("Handoff did not cleanly match position and scale or gather cohort lingered: "
                        + "posDelta=(" + posDeltaX + "," + posDeltaY + "," + posDeltaZ + "), scaleDelta=" + scaleDelta
                        + ", metrics=" + releaseMetrics);
            }

            tickTo(manager, effect, 1.1);
            var launch = capture(effect, "attraction_launch_launch.png", 1.1, LAUNCH_EYE, LAUNCH_TARGET);
            captures.put("launch", launch);
            writeReport(report);
            assertCaptureRendered("launch", launch, false);
            if (!Boolean.TRUE.equals(launch.get("launchPresent"))) {
                throw new IllegalStateException("Launch head was not active after the gather→launch transition: " + launch);
            }
            if (number(launch, "launchZ") <= 0.0) {
                throw new IllegalStateException("Launch head did not begin moving along local +Z: " + launch);
            }
            if (number(launch, "gatherCount") != 0) {
                throw new IllegalStateException("Gather particles lingered into launch phase: " + launch);
            }

            tickTo(manager, effect, 1.3);
            var flight = capture(effect, "attraction_launch_flight.png", 1.3, LAUNCH_EYE, LAUNCH_TARGET);
            captures.put("flight", flight);
            writeReport(report);
            assertCaptureRendered("flight", flight, true);
            double launchZ = number(launch, "launchZ");
            double flightZ = number(flight, "launchZ");
            if (flightZ <= launchZ + 0.1) {
                throw new IllegalStateException("Launch head did not advance along local +Z: launchZ="
                        + launchZ + ", flightZ=" + flightZ);
            }
            if (number(flight, "gatherCount") != 0) {
                throw new IllegalStateException("Gather particles lingered into flight phase: " + flight);
            }
            continuity.put("launchMovedForward", true);
            continuity.put("launchZAtTransition", launchZ);
            continuity.put("launchZInFlight", flightZ);
            continuity.put("flightSubmittedTrailRibbons", number(flight, "submittedRibbons"));

            effect.setPaused(true);
            double pausedTime = effect.current.effectTime;
            long pausedHash = stateHash(effect);
            manager.tick(0.05);
            long pausedHashAfterTick = stateHash(effect);
            manager.tick(0.05);
            long pausedHashAfterSecondTick = stateHash(effect);
            boolean pausedStable = Math.abs(effect.current.effectTime - pausedTime) < 1e-9
                    && pausedHash == pausedHashAfterTick && pausedHash == pausedHashAfterSecondTick;
            continuity.put("pausedStateStable", pausedStable);
            continuity.put("pausedEffectTime", pausedTime);
            continuity.put("pausedStateHash", Long.toUnsignedString(pausedHash));
            effect.setPaused(false);
            writeReport(report);
            if (!pausedStable) throw new IllegalStateException("Paused gather/launch simulation changed while manager ticks advanced");

            tickTo(manager, effect, 2.8, true);
            int naturalDrainTicks = 0;
            while (manager.activeCount() > 0 && naturalDrainTicks < 400) {
                manager.tick(0.025);
                naturalDrainTicks++;
            }
            var expired = capture(effect, "attraction_launch_expired.png", 2.8, GATHER_EYE, GATHER_TARGET, true);
            captures.put("expired", expired);
            report.put("naturalDrainTicks", naturalDrainTicks);
            report.put("lifecycle", lifecycle(effect, manager));
            writeReport(report);
            if (manager.activeCount() != 0 || manager.failureCount() != 0 || !effect.isFinished()
                    || !"COMPLETED".equals(effect.core().status().name()) || naturalDrainTicks == 400) {
                throw new IllegalStateException("Attraction-launch effect did not complete naturally: " + lifecycle(effect, manager));
            }
            if (effect.currentParticles.count != 0 || number(expired, "visiblePixels") != 0
                    || number(expired, "submittedVertices") != 0 || number(expired, "submittedRibbons") != 0) {
                throw new IllegalStateException("Expired effect still submitted geometry: " + expired);
            }
            continuity.put("naturalCompletion", true);
            report.put("lifecycle", lifecycle(effect, manager));
            report.put("success", true);
            writeReport(report);
            System.out.println("[AttractionLaunchRenderProbe] PASS: attraction gather, charge growth, +Z launch, trail and expiry");
        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            if (effect != null) {
                report.put("failureEffectTime", effect.current.effectTime);
                report.put("failureParticleCount", effect.currentParticles.count);
                report.put("failureCoreStatus", effect.core().status().name());
                if (manager != null) report.put("lifecycle", lifecycle(effect, manager));
            }
            try {
                Files.createDirectories(OUT);
                writeReport(report);
            } catch (Exception ignored) {}
            failure.printStackTrace();
        } finally {
            ComputeRegistry.register(originalBackend);
            profiler.setEnabled(originalProfiling);
            mc.execute(mc::stop);
        }
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime,
                                               Vec3 eye, Vec3 target) throws Exception {
        return capture(effect, filename, targetTime, eye, target, false);
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime,
                                               Vec3 eye, Vec3 target, boolean allowNaturalCompletionBeforeTarget) throws Exception {
        double actualTime = effect.current.effectTime;
        boolean naturallyExpiredEarly = allowNaturalCompletionBeforeTarget && effect.isFinished()
                && actualTime <= targetTime + 1e-8;
        if (!naturallyExpiredEarly && Math.abs(actualTime - targetTime) > 1e-8) {
            throw new IllegalStateException("Capture " + filename + " expected effectTime=" + targetTime
                    + " but simulation is at " + actualTime);
        }
        int visiblePixels = SceneRenderProbe.render(effect, filename, eye, target, 1.0f, OUT);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        var result = new LinkedHashMap<String, Object>();
        result.put("targetEffectTime", targetTime);
        result.put("effectTime", effect.current.effectTime);
        result.put("particleCount", effect.currentParticles.count);
        result.put("visiblePixels", visiblePixels);
        result.put("submittedVertices", frame.vertices());
        result.put("submittedParticles", frame.submittedParticles());
        result.put("submittedRibbons", frame.submittedRibbons());
        result.put("submittedComponents", frame.submittedComponents());
        result.put("profilerFrameFailed", frame.failed());
        var metrics = metrics(effect);
        result.put("metrics", metrics);
        result.putAll(metrics);
        return result;
    }

    private static Map<String, Object> metrics(VdfInstance effect) {
        var result = new LinkedHashMap<String, Object>();
        var particles = effect.currentParticles;
        int gatherCount = 0;
        double radialSum = 0.0;
        for (int row = 0; row < particles.count; row++) {
            if (!"gather_stream".equals(particles.componentIds[row])) continue;
            gatherCount++;
            radialSum += Math.sqrt(particles.x[row] * particles.x[row]
                    + particles.y[row] * particles.y[row] + particles.z[row] * particles.z[row]);
        }
        result.put("gatherCount", gatherCount);
        result.put("meanGatherRadius", gatherCount == 0 ? 0.0 : radialSum / gatherCount);

        int chargeRow = findComponent(effect, "charge_orb");
        boolean chargePresent = chargeRow >= 0
                && effect.current.states[chargeRow] == dev.archetype.vfx.core.Model.ComponentStatus.ACTIVE;
        result.put("chargePresent", chargePresent);
        result.put("chargeScale", chargePresent ? effect.current.scaleX[chargeRow] : 0.0);
        result.put("chargeX", chargePresent ? effect.current.x[chargeRow] : 0.0);
        result.put("chargeY", chargePresent ? effect.current.y[chargeRow] : 0.0);
        result.put("chargeZ", chargePresent ? effect.current.z[chargeRow] : 0.0);

        int launchRow = findComponent(effect, "launch_head");
        boolean launchPresent = launchRow >= 0
                && effect.current.states[launchRow] == dev.archetype.vfx.core.Model.ComponentStatus.ACTIVE
                && effect.current.emitted[launchRow] > 0;
        result.put("launchPresent", launchPresent);
        result.put("launchScale", launchPresent ? effect.current.scaleX[launchRow] : 0.0);
        result.put("launchX", launchPresent ? effect.current.x[launchRow] : 0.0);
        result.put("launchY", launchPresent ? effect.current.y[launchRow] : 0.0);
        result.put("launchZ", launchPresent ? effect.current.z[launchRow] : 0.0);
        int launchTrailPoints = 0;
        for (int row = 0; row < effect.trails.count; row++) {
            if ("launch_wake".equals(effect.trails.componentIds[row])) {
                launchTrailPoints += effect.trails.trailPointCounts[row];
            }
        }
        result.put("launchTrailPoints", launchTrailPoints);
        return result;
    }

    private static int findComponent(VdfInstance effect, String id) {
        for (int row = 0; row < effect.current.count; row++) {
            if (id.equals(effect.current.ids[row])) return row;
        }
        return -1;
    }

    private static void assertCaptureRendered(String stage, Map<String, Object> capture, boolean requireTrail) {
        if (Boolean.TRUE.equals(capture.get("profilerFrameFailed"))) {
            throw new IllegalStateException("Render profiler marked " + stage + " frame failed");
        }
        if (number(capture, "visiblePixels") <= 0 || number(capture, "submittedVertices") <= 0) {
            throw new IllegalStateException("No visible geometry was submitted at " + stage + ": " + capture);
        }
        if (requireTrail && number(capture, "submittedRibbons") <= 0) {
            throw new IllegalStateException("Launch wake produced no submitted trail ribbons at " + stage + ": " + capture);
        }
        if (requireTrail && number(capture, "launchTrailPoints") <= 1) {
            throw new IllegalStateException("Launch wake has no real multi-point Core trail at " + stage + ": " + capture);
        }
    }

    private static Map<String, Object> lifecycle(VdfInstance effect, VdfRuntimeManager manager) {
        var state = new LinkedHashMap<String, Object>();
        state.put("coreStatus", effect.core().status().name());
        state.put("managerActiveCount", manager.activeCount());
        state.put("managerFailureCount", manager.failureCount());
        state.put("managerLastFailure", manager.lastFailure());
        return state;
    }

    private static long stateHash(VdfInstance effect) {
        long hash = 0xcbf29ce484222325L;
        var particles = effect.currentParticles;
        hash = (hash ^ particles.count) * 0x100000001b3L;
        for (int row = 0; row < particles.count; row++) {
            hash = (hash ^ particles.componentIds[row].hashCode()) * 0x100000001b3L;
            hash = (hash ^ particles.spawnIndices[row]) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.age[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.x[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.y[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.z[row])) * 0x100000001b3L;
        }
        for (int row = 0; row < effect.current.count; row++) {
            hash = (hash ^ effect.current.ids[row].hashCode()) * 0x100000001b3L;
            hash = (hash ^ effect.current.states[row].ordinal()) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(effect.current.x[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(effect.current.y[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(effect.current.z[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(effect.current.scaleX[row])) * 0x100000001b3L;
        }
        return hash;
    }

    private static void tickTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime) {
        tickTo(manager, effect, targetTime, false);
    }

    private static void tickTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime,
                               boolean allowNaturalCompletionBeforeTarget) {
        long targetTick = Math.round(targetTime / 0.025);
        long currentTick = Math.round(effect.current.effectTime / 0.025);
        int steps = Math.toIntExact(Math.max(0L, targetTick - currentTick));
        for (int i = 0; i < steps && manager.activeCount() > 0 && !effect.isFinished(); i++) manager.tick(0.025);
        boolean naturallyExpiredEarly = allowNaturalCompletionBeforeTarget && effect.isFinished()
                && effect.current.effectTime <= targetTime + 1e-8;
        if (!naturallyExpiredEarly && Math.abs(effect.current.effectTime - targetTime) > 1e-8) {
            throw new IllegalStateException("Attraction-launch effect stopped before capture time " + targetTime
                    + "s; current=" + effect.current.effectTime);
        }
    }

    private static Map<String, Object> camera(Vec3 eye, Vec3 target) {
        return Map.of("eye", java.util.List.of(eye.x, eye.y, eye.z),
                "target", java.util.List.of(target.x, target.y, target.z));
    }

    private static double number(Map<String, Object> values, String key) {
        return ((Number) values.get(key)).doubleValue();
    }

    private static void writeReport(Map<String, Object> report) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("result.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }
}
