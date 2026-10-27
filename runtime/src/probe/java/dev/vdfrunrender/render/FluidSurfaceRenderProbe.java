package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import dev.archetype.vfx.core.FluidSurfaceSpec;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.vdfrunrender.client.MinecraftParticleCollisions;
import dev.vdfrunrender.runtime.FluidDroplet;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Real-client captures of a liquid body breaking into airborne density-mesh droplets. */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class FluidSurfaceRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.fluidSurfaceProbe.output", "../runtime/build/reports/fluid-surface-probe"));
    private static final ResourceLocation ASSET = ResourceLocation.parse("vdfrunrender:audit/liquid_surface_mesh_water");
    private static final Vec3 BACKGROUND = new Vec3(0.133, 0.133, 0.133);
    private static int ticks;
    private static boolean done;

    private FluidSurfaceRenderProbe() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.fluidSurfaceProbe")) return;
        var mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        if (mc.player != null) ticks++;
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.fluidSurfaceProbe") || done || ticks < 20) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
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
            report.put("backendSelection", "explicit_cpu_for_probe");
            report.put("renderPipeline", "vanilla_position_color");
            report.put("captures", captures);
            var definition = registry.definitions().get(ASSET);
            if (definition == null) throw new IllegalStateException("Missing mesh asset: " + registry.errors().get(ASSET));
            var component = definition.components().values().iterator().next();
            var simulation = component.emission().particleSimulation();
            var fluid = simulation.fluid();
            if (fluid == null || fluid.surface() == null) throw new IllegalStateException("Mesh asset has no fluid.surface");
            FluidDroplet.validate(definition, component);
            var surface = fluid.surface();
            var patch = findFlatGroundPatch(mc, (int) Math.floor(mc.player.getX()),
                    (int) Math.floor(mc.player.getZ()), 5, 8);
            if (patch == null) throw new IllegalStateException("No loaded flat solid patch (radius 5) near the player");
            var origin = new Vec3(patch.x() + 0.5, patch.y(), patch.z() + 0.5);
            var target = origin.add(0, 1.0, 0);
            var cameraEye = target.add(-6.5, 3.7, 5.0);
            report.put("camera", Map.of("eye", java.util.List.of(cameraEye.x, cameraEye.y, cameraEye.z),
                    "target", java.util.List.of(target.x, target.y, target.z)));
            report.put("captureScheduleSeconds", Map.of("early", 0.20, "fall", 0.50,
                    "splash", 0.90, "droplets", 1.30, "fade", 2.00, "expiry", 2.60));
            double carrierRadius = ((dev.archetype.vfx.core.Model.SphereGeometry)
                    definition.geometries().get(component.geometry()).spec()).radius();

            var query = new MinecraftParticleCollisions(mc.level);
            manager = new VdfRuntimeManager(4, 512);
            manager.setParticleCollisionQuery(query);
            long seed = Long.getLong("vdfrunrender.fluidSurfaceProbe.seed", 831742L);
            effect = manager.playDefinition(definition, origin, new Vec3(0, 0, 1), Map.of(), seed);
            var presentation = new FluidSurfacePresentation(simulation.capacity(), surface);
            report.put("surfaceSettings", Map.of("resolution", surface.resolution(), "isoLevel", surface.isoLevel(),
                    "triangleBudget", surface.maxTriangles(), "smoothingRadius", fluid.smoothingRadius(),
                    "carrierRadius", carrierRadius));
            report.put("seed", seed);
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            recordLifecycle(report, effect, manager);
            writeReport(report);

            // Keep all captures on one deterministic playback so the silhouettes show actual time evolution.
            tickTo(manager, effect, 0.20);
            captures.put("early", capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_early.png", cameraEye, target, patch.y(), carrierRadius));
            recordLifecycle(report, effect, manager);
            writeReport(report);

            tickTo(manager, effect, 0.50);
            long fallCollisions = effect.particleFeatures == null ? 0 : effect.particleFeatures.collisions();
            var fall = capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_fall.png", cameraEye, target, patch.y(), carrierRadius);
            captures.put("fall", fall);
            recordLifecycle(report, effect, manager);
            writeReport(report);
            if (fallCollisions != 0) throw new IllegalStateException("Fall capture occurred after first contact: " + fallCollisions);

            double impactAge = effect.current.effectTime;
            int steps = 0;
            while ((effect.particleFeatures == null || effect.particleFeatures.collisions() == 0)
                    && impactAge < 2.0 && steps++ < 80) {
                manager.tick(0.025);
                impactAge = effect.current.effectTime;
            }
            long collisionCount = effect.particleFeatures == null ? 0 : effect.particleFeatures.collisions();
            if (collisionCount == 0) throw new IllegalStateException("No real world collision occurred before 2 seconds");
            var impact = capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_impact.png", cameraEye, target, patch.y(), carrierRadius);
            captures.put("impact", impact);
            recordLifecycle(report, effect, manager);
            double minMeshClearance = ((Number) impact.get("worldMinY")).doubleValue() - patch.y();
            report.put("collisionClearance", Map.of("samples", 1,
                    "firstContactSeconds", impactAge, "particleCollisionCount", collisionCount,
                    "groundY", patch.y(), "minMeshYAtImpact", impact.get("worldMinY"),
                    "minClearance", minMeshClearance, "penetrated", minMeshClearance < -1e-4,
                    "flatPatchRadius", patch.radius()));
            writeReport(report);

            tickTo(manager, effect, 0.90);
            var splash = capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_splash.png", cameraEye, target, patch.y(), carrierRadius);
            captures.put("splash", splash);
            recordLifecycle(report, effect, manager);
            writeReport(report);

            // Measure adjacent interpolated frames while the instance is active, then verify pause freezes its state.
            presentation.prepare(effect, component.id(), fluid, 0.25f);
            long interpolatedHashA = meshHash(presentation.mesh());
            presentation.prepare(effect, component.id(), fluid, 0.75f);
            long interpolatedHashB = meshHash(presentation.mesh());
            if (interpolatedHashA == interpolatedHashB) throw new IllegalStateException("Subtick interpolation did not change the surface");

            effect.setPaused(true);
            double pausedTime = effect.current.effectTime;
            manager.tick(0.05);
            presentation.prepare(effect, component.id(), fluid, 1.0f);
            long pausedHashA = meshHash(presentation.mesh());
            manager.tick(0.05);
            presentation.prepare(effect, component.id(), fluid, 1.0f);
            long pausedHashAgain = meshHash(presentation.mesh());
            if (Math.abs(effect.current.effectTime - pausedTime) > 1e-9 || pausedHashA != pausedHashAgain) {
                throw new IllegalStateException("Paused fluid mesh state was not stable");
            }
            effect.setPaused(false);
            recordLifecycle(report, effect, manager);
            writeReport(report);

            tickTo(manager, effect, 1.30);
            captures.put("droplets", capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_droplets.png", cameraEye, target, patch.y(), carrierRadius));
            recordLifecycle(report, effect, manager);
            writeReport(report);

            tickTo(manager, effect, 2.0);
            captures.put("fade", capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_fade.png", cameraEye, target, patch.y(), carrierRadius));
            report.put("surfacePreparation", measureSurfacePreparation(effect, presentation, component.id(), fluid));
            recordLifecycle(report, effect, manager);
            writeReport(report);

            // Let the manager remove the effect through its normal completion path. Never call stop() to
            // manufacture an empty capture; this also exposes any particle/feature keep-alive leak.
            tickTo(manager, effect, 2.60);
            report.put("authoredExpiryTargetSeconds", 2.60);
            report.put("lifecycleAtAuthoredExpiryTarget", lifecycle(effect, manager));
            writeReport(report);
            int drainTicks = 0;
            while (manager.activeCount() > 0 && drainTicks < 400) {
                manager.tick(0.025);
                drainTicks++;
            }
            report.put("naturalDrainTicks", drainTicks);
            report.put("actualRemovalEffectTime", effect.current.effectTime);
            report.put("actualRemovalManagerTickCount", manager.tickCount());
            report.put("naturalRemovalReached", manager.activeCount() == 0 && effect.isFinished());
            recordLifecycle(report, effect, manager);
            writeReport(report);
            var expired = capture(effect, presentation, component.id(), fluid, 1.0f,
                    "fluid_surface_expired.png", cameraEye, target, patch.y(), carrierRadius);
            captures.put("expired", expired);
            recordLifecycle(report, effect, manager);
            writeReport(report);
            if (effect.currentParticles.count != 0 || manager.activeCount() != 0) {
                throw new IllegalStateException("Surface effect did not expire naturally: " + lifecycle(effect, manager));
            }
            if (drainTicks == 400) throw new IllegalStateException("Surface effect still active after natural drain: " + lifecycle(effect, manager));
            report.put("continuity", Map.of("pausedStateStable", true,
                    "interpolatedShapeChanges", true, "subtickHash0", Long.toUnsignedString(interpolatedHashA),
                    "subtickHash1", Long.toUnsignedString(interpolatedHashB)));
            report.put("success", true);
            writeReport(report);
            System.out.println("[FluidSurfaceRenderProbe] PASS: Core density surface, vanilla render, collision, interpolation, fade and expiry");
        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            if (effect != null && manager != null) recordLifecycle(report, effect, manager);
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

    private static Map<String, Object> measureSurfacePreparation(VdfInstance effect,
            FluidSurfacePresentation presentation, String componentId, SphFluidSpec fluid) {
        // Alternating subticks force real mesh rebuilds; repeating one fraction would only time the cache.
        int warmup = 100, samples = 100;
        long[] durations = new long[samples];
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        boolean supported = bean.isThreadAllocatedMemorySupported();
        if (supported && !bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        for (int i = 0; i < warmup; i++) presentation.prepare(effect, componentId, fluid, (i & 1) == 0 ? .25f : .75f);
        long bytesBefore = supported ? bean.getThreadAllocatedBytes(threadId) : 0;
        long total = 0;
        for (int i = 0; i < samples; i++) {
            long started = System.nanoTime();
            presentation.prepare(effect, componentId, fluid, (i & 1) == 0 ? .25f : .75f);
            durations[i] = System.nanoTime() - started;
            total += durations[i];
        }
        long allocatedBytes = supported ? bean.getThreadAllocatedBytes(threadId) - bytesBefore : -1;
        java.util.Arrays.sort(durations);
        presentation.prepare(effect, componentId, fluid, 1.0f);
        return Map.of("warmupCalls", warmup, "measuredCalls", samples,
                "meanPrepareNanos", total / samples, "p95PrepareNanos", durations[94],
                "threadAllocatedMemorySupported", supported, "allocatedBytes", allocatedBytes);
    }

    private static Map<String, Object> capture(VdfInstance effect, FluidSurfacePresentation presentation,
                                               String componentId, SphFluidSpec fluid, float fraction,
                                               String filename, Vec3 eye, Vec3 target,
                                               double groundY, double carrierRadius) throws Exception {
        presentation.prepare(effect, componentId, fluid, fraction);
        var mesh = presentation.mesh();
        var worldBounds = presentation.worldBounds();
        double worldMinY = worldBounds.isEmpty() ? 0.0 : worldBounds.minY;
        double worldMaxY = worldBounds.isEmpty() ? 0.0 : worldBounds.maxY;
        int pixels = SceneRenderProbe.render(effect, filename, eye, target, fraction, OUT, BACKGROUND);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        var bounds = new LinkedHashMap<String, Object>();
        bounds.put("empty", mesh.bounds.isEmpty());
        bounds.put("complete", mesh.bounds.isComplete());
        bounds.put("worldMinX", worldBounds.isEmpty() ? 0 : worldBounds.minX);
        bounds.put("worldMinY", mesh.bounds.isEmpty() ? 0 : worldMinY);
        bounds.put("worldMinZ", worldBounds.isEmpty() ? 0 : worldBounds.minZ);
        bounds.put("worldMaxX", worldBounds.isEmpty() ? 0 : worldBounds.maxX);
        bounds.put("worldMaxY", mesh.bounds.isEmpty() ? 0 : worldMaxY);
        bounds.put("worldMaxZ", worldBounds.isEmpty() ? 0 : worldBounds.maxZ);
        bounds.put("spanX", worldBounds.isEmpty() ? 0 : worldBounds.maxX - worldBounds.minX);
        bounds.put("spanY", worldBounds.isEmpty() ? 0 : worldBounds.maxY - worldBounds.minY);
        bounds.put("spanZ", worldBounds.isEmpty() ? 0 : worldBounds.maxZ - worldBounds.minZ);
        var result = new LinkedHashMap<String, Object>();
        result.put("effectTime", effect.current.effectTime);
        result.put("particleCount", effect.currentParticles.count);
        result.put("vertexCount", mesh.vertexCount);
        result.put("triangleCount", mesh.vertexCount / 3);
        var connectivity = FluidSurfaceProbeGeometry.connectivity(mesh.vertices, mesh.vertexCount);
        result.put("connectedComponents", connectivity.components());
        result.put("largestConnectedShare", connectivity.largestShare());
        int airborne = 0, upwardAirborne = 0;
        double airborneThresholdY = groundY + carrierRadius + 0.1;
        var particles = effect.currentParticles;
        for (int i = 0; i < particles.count; i++) {
            if (particles.y[i] > airborneThresholdY) {
                airborne++;
                if (particles.velocityY[i] > 1e-4) upwardAirborne++;
            }
        }
        result.put("groundY", groundY);
        result.put("airborneThresholdY", airborneThresholdY);
        result.put("airborneParticleCount", airborne);
        result.put("upwardAirborneParticleCount", upwardAirborne);
        result.put("truncated", mesh.truncated);
        result.put("alpha", presentation.alpha());
        result.put("visiblePixels", pixels);
        result.put("submittedVertices", frame.vertices());
        result.put("submittedComponents", frame.submittedComponents());
        result.put("submittedParticles", frame.submittedParticles());
        result.put("submittedRibbons", frame.submittedRibbons());
        result.put("profilerFrameFailed", frame.failed());
        result.put("worldMinY", worldMinY);
        result.put("bounds", bounds);
        return result;
    }

    private static void recordLifecycle(Map<String, Object> report, VdfInstance effect, VdfRuntimeManager manager) {
        report.put("lifecycle", lifecycle(effect, manager));
    }

    private static Map<String, Object> lifecycle(VdfInstance effect, VdfRuntimeManager manager) {
        var state = new LinkedHashMap<String, Object>();
        var particles = effect.currentParticles;
        double minAge = Double.POSITIVE_INFINITY, maxAge = Double.NEGATIVE_INFINITY;
        double minLifetime = Double.POSITIVE_INFINITY, maxLifetime = Double.NEGATIVE_INFINITY;
        double minRemaining = Double.POSITIVE_INFINITY, maxRemaining = Double.NEGATIVE_INFINITY;
        long minSpawnIndex = Long.MAX_VALUE, maxSpawnIndex = Long.MIN_VALUE;
        int ageAtOrPastLifetime = 0;
        for (int i = 0; i < particles.count; i++) {
            double age = particles.age[i], lifetime = particles.lifetime[i], remaining = lifetime - age;
            minAge = Math.min(minAge, age); maxAge = Math.max(maxAge, age);
            minLifetime = Math.min(minLifetime, lifetime); maxLifetime = Math.max(maxLifetime, lifetime);
            minRemaining = Math.min(minRemaining, remaining); maxRemaining = Math.max(maxRemaining, remaining);
            minSpawnIndex = Math.min(minSpawnIndex, particles.spawnIndices[i]);
            maxSpawnIndex = Math.max(maxSpawnIndex, particles.spawnIndices[i]);
            if (remaining <= 1e-9) ageAtOrPastLifetime++;
        }
        state.put("effectTime", effect.current.effectTime);
        state.put("previousEffectTime", effect.previous.effectTime);
        state.put("coreStatus", effect.core().status().name());
        state.put("isFinished", effect.isFinished());
        state.put("particleCount", particles.count);
        state.put("particleAgeLifetime", particles.count == 0 ? Map.of("count", 0)
                : Map.of("count", particles.count, "minAge", minAge, "maxAge", maxAge,
                "minLifetime", minLifetime, "maxLifetime", maxLifetime,
                "minRemainingLifetime", minRemaining, "maxRemainingLifetime", maxRemaining,
                "ageAtOrPastLifetime", ageAtOrPastLifetime,
                "minSpawnIndex", minSpawnIndex, "maxSpawnIndex", maxSpawnIndex));
        state.put("managerActiveCount", manager.activeCount());
        state.put("managerTickCount", manager.tickCount());
        state.put("managerFailureCount", manager.failureCount());
        state.put("managerLastFailure", manager.lastFailure());
        return state;
    }

    private static void writeReport(Map<String, Object> report) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("result.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }

    private static void tickTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime) {
        int steps = (int) Math.ceil(Math.max(0, targetTime - effect.current.effectTime) / 0.025);
        for (int i = 0; i < steps && !effect.isFinished(); i++) manager.tick(0.025);
        if (effect.isFinished() && targetTime < effect.current.effectTime - 1e-8) {
            throw new IllegalStateException("Effect finished before requested capture time " + targetTime);
        }
    }

    private static long meshHash(dev.archetype.vfx.core.FluidSurfaceMesh mesh) {
        long hash = 0xcbf29ce484222325L;
        hash = (hash ^ mesh.vertexCount) * 0x100000001b3L;
        for (int i = 0; i < mesh.vertexCount * 8; i++) hash = (hash ^ Float.floatToIntBits(mesh.vertices[i])) * 0x100000001b3L;
        return hash;
    }

    private record GroundPatch(int x, int z, int y, int radius) {}

    private static GroundPatch findFlatGroundPatch(Minecraft mc, int aroundX, int aroundZ, int radius, int searchRadius) {
        var level = mc.level;
        for (int ring = 0; ring <= searchRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) for (int dz = -ring; dz <= ring; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                int x = aroundX + dx, z = aroundZ + dz;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                boolean flat = true;
                for (int ox = -radius; ox <= radius && flat; ox++) for (int oz = -radius; oz <= radius; oz++) {
                    int sx = x + ox, sz = z + oz;
                    if (level.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz) != y) { flat = false; break; }
                    var pos = new BlockPos(sx, y - 1, sz);
                    if (!level.hasChunkAt(pos) || !level.getBlockState(pos).isSolidRender(level, pos)) { flat = false; break; }
                }
                if (flat) return new GroundPatch(x, z, y, radius);
            }
        }
        return null;
    }
}

