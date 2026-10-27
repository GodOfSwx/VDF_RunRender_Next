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

/** Real-client comparison of neutral, attracting, and repelling particle trajectories. */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class TrajectoryBendingRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.trajectoryBendingProbe.output", "../runtime/build/reports/trajectory-bending-probe"));
    private static final ResourceLocation ASSET = ResourceLocation.parse("vdfrunrender:audit/trajectory_compare");
    private static final long SEED = 499711L;
    private static final Vec3 CAMERA_EYE = new Vec3(1.0, -0.5, 18.0);
    private static final Vec3 CAMERA_TARGET = new Vec3(1.0, -0.5, 0.0);
    private static final Map<String, Lane> LANES = Map.of(
            "reference", new Lane("reference_stream", 4.6),
            "attract", new Lane("attract_stream", 0.0),
            "repel", new Lane("repel_stream", -4.6));
    private static boolean done;

    private TrajectoryBendingRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.trajectoryBendingProbe") || done) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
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
            report.put("camera", Map.of(
                    "eye", java.util.List.of(CAMERA_EYE.x, CAMERA_EYE.y, CAMERA_EYE.z),
                    "target", java.util.List.of(CAMERA_TARGET.x, CAMERA_TARGET.y, CAMERA_TARGET.z)));
            report.put("captureScheduleSeconds", Map.of("entering", 0.3, "bending", 0.8,
                    "leaving", 1.2, "stream", 1.8, "fade", 3.4, "expired", 5.3));
            report.put("lanes", Map.of(
                    "reference", Map.of("componentId", "reference_stream", "centerY", 4.6, "field", "none"),
                    "attract", Map.of("componentId", "attract_stream", "centerY", 0.0, "field", "ATTRACT"),
                    "repel", Map.of("componentId", "repel_stream", "centerY", -4.6, "field", "REPEL")));
            report.put("captures", captures);

            var definition = registry.definitions().get(ASSET);
            if (definition == null) {
                throw new IllegalStateException("Missing compare asset: " + registry.errors().get(ASSET));
            }
            for (var lane : LANES.values()) {
                if (!definition.components().containsKey(lane.componentId())) {
                    throw new IllegalStateException("Compare asset is missing component " + lane.componentId());
                }
            }

            manager = new VdfRuntimeManager(1, 512);
            effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            report.put("managerMode", "isolated_single_instance");
            report.put("continuity", new LinkedHashMap<String, Object>());
            writeReport(report);

            tickTo(manager, effect, 0.3);
            var entering = capture(effect, "trajectory_entering.png", 0.3);
            captures.put("entering", entering);
            writeReport(report);
            assertPresentAndRendered("entering", entering);
            assertNearZero("entering", entering, 1e-4);

            tickTo(manager, effect, 0.8);
            var bending = capture(effect, "trajectory_bending.png", 0.8);
            captures.put("bending", bending);
            writeReport(report);
            assertPresentAndRendered("bending", bending);

            tickTo(manager, effect, 1.2);
            var leaving = capture(effect, "trajectory_leaving.png", 1.2);
            captures.put("leaving", leaving);
            writeReport(report);
            assertPresentAndRendered("leaving", leaving);
            assertDeflected("leaving", leaving);

            tickTo(manager, effect, 1.8);
            var stream = capture(effect, "trajectory_stream.png", 1.8);
            captures.put("stream", stream);
            writeReport(report);
            assertPresentAndRendered("stream", stream);

            var continuity = (Map<String, Object>) report.get("continuity");
            effect.setPaused(true);
            double pausedTime = effect.current.effectTime;
            long pausedHash = particleHash(effect);
            manager.tick(0.05);
            long pausedHashAfterTick = particleHash(effect);
            manager.tick(0.05);
            long pausedHashAfterSecondTick = particleHash(effect);
            boolean pausedStable = Math.abs(effect.current.effectTime - pausedTime) < 1e-9
                    && pausedHash == pausedHashAfterTick && pausedHash == pausedHashAfterSecondTick;
            continuity.put("pausedStateStable", pausedStable);
            continuity.put("pausedEffectTime", pausedTime);
            continuity.put("pausedParticleHash", Long.toUnsignedString(pausedHash));
            effect.setPaused(false);
            writeReport(report);
            if (!pausedStable) throw new IllegalStateException("Paused trajectory state changed while manager ticks advanced");

            tickTo(manager, effect, 3.4);
            var fade = capture(effect, "trajectory_fade.png", 3.4);
            captures.put("fade", fade);
            writeReport(report);
            assertPresentAndRendered("fade", fade);

            tickTo(manager, effect, 5.3, true);
            int naturalDrainTicks = 0;
            while (manager.activeCount() > 0 && naturalDrainTicks < 400) {
                manager.tick(0.025);
                naturalDrainTicks++;
            }
            report.put("naturalDrainTicks", naturalDrainTicks);
            report.put("naturalRemovalReached", manager.activeCount() == 0 && effect.isFinished());
            report.put("coreStatusAtExpiry", effect.core().status().name());
            var expired = capture(effect, "trajectory_expired.png", 5.3, true);
            captures.put("expired", expired);
            writeReport(report);
            if (manager.activeCount() != 0 || !effect.isFinished()) {
                throw new IllegalStateException("Compare effect did not finish naturally: active=" + manager.activeCount()
                        + ", status=" + effect.core().status());
            }
            if (!"COMPLETED".equals(effect.core().status().name())) {
                throw new IllegalStateException("Expected natural Core COMPLETED status, got " + effect.core().status());
            }
            if (effect.currentParticles.count != 0 || number(expired, "visiblePixels") != 0
                    || number(expired, "submittedVertices") != 0) {
                throw new IllegalStateException("Expired capture still has visible/submitted particles: " + expired);
            }

            var parameterChecks = new LinkedHashMap<String, Object>();
            report.put("parameterChecks", parameterChecks);
            var zeroForce = runParameterScenario(definition,
                    Map.of("field_strength", 0.0), "trajectory_zero_force.png", "zeroForce");
            zeroForce.put("parameters", Map.of("field_strength", 0.0));
            parameterChecks.put("zeroForce", zeroForce);
            writeReport(report);

            var centerBelow = runParameterScenario(definition,
                    Map.of("field_y", -1.2), "trajectory_center_below.png", "centerBelow");
            centerBelow.put("parameters", Map.of("field_y", -1.2));
            parameterChecks.put("centerBelow", centerBelow);
            writeReport(report);

            continuity.put("naturalCompletion", true);
            report.put("lifecycle", lifecycle(effect, manager));
            report.put("success", true);
            writeReport(report);
            System.out.println("[TrajectoryBendingRenderProbe] PASS: ATTRACT/REPEL trajectory comparison rendered and naturally completed");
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

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime) throws Exception {
        return capture(effect, filename, targetTime, false);
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime,
                                               boolean allowNaturalCompletionBeforeTarget) throws Exception {
        double actualTime = effect.current.effectTime;
        boolean naturallyExpiredEarly = allowNaturalCompletionBeforeTarget && effect.isFinished()
                && actualTime <= targetTime + 1e-8;
        if (!naturallyExpiredEarly && Math.abs(actualTime - targetTime) > 1e-8) {
            throw new IllegalStateException("Capture " + filename + " expected effectTime=" + targetTime
                    + " but simulation is at " + actualTime);
        }
        int visiblePixels = SceneRenderProbe.render(effect, filename, CAMERA_EYE, CAMERA_TARGET, 1.0f, OUT);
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
        result.put("lanes", laneMetrics(effect));
        return result;
    }

    private static Map<String, Object> laneMetrics(VdfInstance effect) {
        var result = new LinkedHashMap<String, Object>();
        var particles = effect.currentParticles;
        for (var entry : LANES.entrySet()) {
            String name = entry.getKey();
            Lane lane = entry.getValue();
            int count = 0, oldest = -1;
            double oldestAge = Double.NEGATIVE_INFINITY;
            for (int row = 0; row < particles.count; row++) {
                if (!lane.componentId().equals(particles.componentIds[row])) continue;
                count++;
                if (particles.age[row] > oldestAge) {
                    oldestAge = particles.age[row];
                    oldest = row;
                }
            }
            if (oldest < 0) {
                result.put(name, Map.of("present", false, "particleCount", 0));
            } else {
                result.put(name, Map.of("present", true, "particleCount", count,
                        "age", particles.age[oldest], "x", particles.x[oldest], "y", particles.y[oldest],
                        "z", particles.z[oldest], "deflectionY", particles.y[oldest] - lane.centerY(),
                        "spawnIndex", particles.spawnIndices[oldest]));
            }
        }
        return result;
    }

    private static LinkedHashMap<String, Object> runParameterScenario(
            dev.archetype.vfx.core.Model.Definition definition,
            Map<String, Double> parameters, String filename, String scenario) throws Exception {
        var manager = new VdfRuntimeManager(1, 512);
        var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), parameters, SEED);
        tickTo(manager, effect, 1.2);
        var frame = capture(effect, filename, 1.2);
        assertPresentAndRendered(scenario, frame);
        if ("zeroForce".equals(scenario)) {
            assertNearZero(scenario, frame, 1e-4);
        } else if ("centerBelow".equals(scenario)) {
            assertCenterBelow(scenario, frame);
        } else {
            throw new IllegalArgumentException("Unknown force-field parameter scenario: " + scenario);
        }

        int drainTicks = 0;
        while (manager.activeCount() > 0 && drainTicks < 400) {
            manager.tick(0.025);
            drainTicks++;
        }
        var lifecycle = lifecycle(effect, manager);
        if (manager.activeCount() != 0 || manager.failureCount() != 0 || !effect.isFinished()
                || !"COMPLETED".equals(effect.core().status().name()) || drainTicks == 400) {
            throw new IllegalStateException(scenario + " parameterized instance failed natural drain: " + lifecycle);
        }
        var result = new LinkedHashMap<>(frame);
        result.put("lifecycle", lifecycle);
        result.put("naturalDrainTicks", drainTicks);
        return result;
    }

    private static void assertPresentAndRendered(String stage, Map<String, Object> capture) {
        if (Boolean.TRUE.equals(capture.get("profilerFrameFailed"))) {
            throw new IllegalStateException("Render profiler marked " + stage + " frame failed");
        }
        if (number(capture, "visiblePixels") <= 0 || number(capture, "submittedVertices") <= 0
                || number(capture, "submittedParticles") <= 0) {
            throw new IllegalStateException("No visible particle geometry was submitted at " + stage + ": " + capture);
        }
        var lanes = (Map<String, Map<String, Object>>) capture.get("lanes");
        for (String lane : LANES.keySet()) {
            if (!Boolean.TRUE.equals(lanes.get(lane).get("present"))) {
                throw new IllegalStateException("Missing " + lane + " particle lane at " + stage + ": " + capture);
            }
        }
    }

    private static void assertNearZero(String stage, Map<String, Object> capture, double tolerance) {
        var lanes = (Map<String, Map<String, Object>>) capture.get("lanes");
        for (String lane : LANES.keySet()) {
            double deflection = number(lanes.get(lane), "deflectionY");
            if (Math.abs(deflection) > tolerance) {
                throw new IllegalStateException(stage + " should be outside the force zone; " + lane
                        + " deflected by " + deflection + " blocks");
            }
        }
    }

    private static void assertDeflected(String stage, Map<String, Object> capture) {
        var lanes = (Map<String, Map<String, Object>>) capture.get("lanes");
        double reference = number(lanes.get("reference"), "deflectionY");
        double attract = number(lanes.get("attract"), "deflectionY");
        double repel = number(lanes.get("repel"), "deflectionY");
        double attractX = number(lanes.get("attract"), "x");
        double repelX = number(lanes.get("repel"), "x");
        if (!(attract > 0.2 && repel < -0.2 && Math.abs(reference) < 1e-4)) {
            throw new IllegalStateException(stage + " lacks opposite force-field bends: reference=" + reference
                    + ", attract=" + attract + ", repel=" + repel);
        }
        if (!(attractX > 1.0 && repelX > 1.0)) {
            throw new IllegalStateException(stage + " oldest particles did not cross the field center: attractX="
                    + attractX + ", repelX=" + repelX);
        }
    }

    private static void assertCenterBelow(String stage, Map<String, Object> capture) {
        var lanes = (Map<String, Map<String, Object>>) capture.get("lanes");
        double reference = number(lanes.get("reference"), "deflectionY");
        double attract = number(lanes.get("attract"), "deflectionY");
        double repel = number(lanes.get("repel"), "deflectionY");
        if (!(attract < -0.2 && repel > 0.2 && Math.abs(reference) < 1e-4)) {
            throw new IllegalStateException(stage + " field_y override did not reverse both force directions: reference="
                    + reference + ", attract=" + attract + ", repel=" + repel);
        }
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
            throw new IllegalStateException("Compare effect stopped advancing before " + targetTime
                    + "s; current=" + effect.current.effectTime);
        }
    }

    private static long particleHash(VdfInstance effect) {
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
            hash = (hash ^ Double.doubleToLongBits(particles.velocityX[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.velocityY[row])) * 0x100000001b3L;
            hash = (hash ^ Double.doubleToLongBits(particles.velocityZ[row])) * 0x100000001b3L;
        }
        return hash;
    }

    private static double number(Map<String, Object> values, String key) {
        return ((Number) values.get(key)).doubleValue();
    }

    private static Map<String, Object> lifecycle(VdfInstance effect, VdfRuntimeManager manager) {
        var state = new LinkedHashMap<String, Object>();
        state.put("coreStatus", effect.core().status().name());
        state.put("managerActiveCount", manager.activeCount());
        state.put("managerFailureCount", manager.failureCount());
        state.put("managerLastFailure", manager.lastFailure());
        return state;
    }

    private record Lane(String componentId, double centerY) {}

    private static void writeReport(Map<String, Object> report) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("result.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }
}
