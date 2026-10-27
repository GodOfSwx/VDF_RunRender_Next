package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.client.VdfRunRenderClient;
import dev.vdfrunrender.diagnostics.VfxProfiler;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Real-world client timing for one authored 512-particle fluid_drop instance. */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class FluidDropPerformanceProbe {
    private static final boolean PROBE_ENABLED = Boolean.getBoolean("vdfrunrender.fluidDropPerformanceProbe");
    private static final ResourceLocation ASSET = ResourceLocation.parse("vdfrunrender:audit/fluid_drop");
    private static final Path OUTPUT = Path.of(System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.output",
            "../runtime/build/reports/fluid-drop-performance/session-01"));
    private static final String SESSION = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.session", "session-01");
    private static final String VARIANT = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.variant", "candidate");
    private static final String REFERENCE_PATH_PROPERTY = "vdfrunrender.fluidDropPerformanceProbe.reference";
    private static final String EXPECTED_REFERENCE_SHA256 = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.referenceSha256", "");
    private static final String EXPECTED_ASSET_SHA256 = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.assetSha256", "");
    private static final String SOURCE_CORE_SHA256 = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.coreClassSha256", "");
    private static final String EXPECTED_CPU_BACKEND_CLASS_SHA256 = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.cpuBackendClassSha256", "");
    private static final String WORLD_LEVEL_DAT_SHA256 = System.getProperty(
            "vdfrunrender.fluidDropPerformanceProbe.worldLevelDatSha256", "");
    private static final int TARGET_FRAMES = Integer.getInteger(
            "vdfrunrender.fluidDropPerformanceProbe.frames", 1_000);
    private static final int TARGET_TICKS = Integer.getInteger(
            "vdfrunrender.fluidDropPerformanceProbe.ticks", 500);
    private static final double CONTROL_REPLAY_TICK_SECONDS = .05;
    private static final int CONTROL_REPLAY_TICKS_PER_CYCLE = 200;
    private static final double CONTROL_REPLAY_CYCLE_SECONDS = 10.0;
    private static final int SAMPLE_CAPACITY = 65_536;
    private static final int PATH_CAPACITY = Math.max(131_072, TARGET_FRAMES * 16);
    private static final int FIXTURE_HEIGHT_ABOVE_FLOOR = 600;
    private static final int QUERY_CAPACITY = 128;
    private static final int REFERENCE_MAX_BYTES = 8 * 1024 * 1024;
    private static final int REFERENCE_MAX_ROWS = 16_384;
    private static final int BAND_COUNT = 3;
    private static final double[] CAMERA_OFFSET = {6.0, 3.0, 6.0};
    private static final double[] PARTICLE_SCRATCH = new double[3];
    private static final GsonBuilder JSON = new GsonBuilder().setPrettyPrinting();
    private static final String[] BAND_NAMES = {"early_0_25_to_2", "middle_2_to_6", "late_6_to_9_5"};

    private enum Mode { OFF, PRECAPTURE, ACTIVE, CONTROL, DONE }

    private static final class Samples {
        final long[] nanos = new long[SAMPLE_CAPACITY];
        final long[] allocated = new long[SAMPLE_CAPACITY];
        int count;
        long dropped;
        void add(long value, long bytes) {
            if (count >= nanos.length) { dropped++; return; }
            nanos[count] = value;
            allocated[count] = bytes;
            count++;
        }
        Map<String, Object> report() {
            long[] sorted = Arrays.copyOf(nanos, count);
            long[] heapSorted = Arrays.copyOf(allocated, count);
            Arrays.sort(sorted);
            Arrays.sort(heapSorted);
            var result = new LinkedHashMap<String, Object>();
            result.put("samples", count);
            result.put("capacity", nanos.length);
            result.put("droppedSamples", dropped);
            result.put("p50Ms", percentile(sorted, .50) / 1e6);
            result.put("p95Ms", percentile(sorted, .95) / 1e6);
            result.put("maxMs", (sorted.length == 0 ? 0 : sorted[sorted.length - 1]) / 1e6);
            result.put("allocatedBytesP50", percentile(heapSorted, .50));
            result.put("allocatedBytesP95", percentile(heapSorted, .95));
            result.put("allocatedBytesTotal", sum(allocated, count));
            result.put("allocationScope", "exact client-thread allocation delta across the measured callback window; includes other listeners in that window");
            return result;
        }
        double p95Ms() {
            long[] sorted = Arrays.copyOf(nanos, count);
            Arrays.sort(sorted);
            return percentile(sorted, .95) / 1e6;
        }
    }

    private static final class BandStats {
        final Samples frameIntervals = new Samples();
        final Samples tickFrameIntervals = new Samples();
        final Samples renderOnlyFrameIntervals = new Samples();
        final Samples rendererCpu = new Samples();
        final Samples runtimeTicks = new Samples();
        final Samples clientTickSpan = new Samples();
        final Samples gpu = new Samples();
        final Samples tickAllocation = new Samples();
        final Samples renderAllocation = new Samples();
        int submittedVerifiedFrames;
        int failedRenderFrames;
        int missingGpuFrames;
        long liveMin = Integer.MAX_VALUE, liveMax;
        double ageMin = Double.POSITIVE_INFINITY, ageMax = Double.NEGATIVE_INFINITY;
        void frame(long interval, long cpu, long renderBytes, int live, double age, boolean containsLocalTick) {
            frameIntervals.add(interval, 0);
            (containsLocalTick ? tickFrameIntervals : renderOnlyFrameIntervals).add(interval, 0);
            rendererCpu.add(cpu, 0);
            renderAllocation.add(0, renderBytes);
            liveMin = Math.min(liveMin, live); liveMax = Math.max(liveMax, live);
            ageMin = Math.min(ageMin, age); ageMax = Math.max(ageMax, age);
        }
        Map<String, Object> report() {
            var result = new LinkedHashMap<String, Object>();
            result.put("ageSeconds", List.of(Double.isFinite(ageMin) ? ageMin : 0, Double.isFinite(ageMax) ? ageMax : 0));
            result.put("liveParticleCount", Map.of("min", liveMin == Integer.MAX_VALUE ? 0 : liveMin, "max", liveMax));
            result.put("frameInterval", frameIntervals.report());
            result.put("tickFrameIntervals", tickFrameIntervals.report());
            result.put("renderOnlyFrameIntervals", renderOnlyFrameIntervals.report());
            result.put("afterLevelCallbackCpu", rendererCpu.report());
            result.put("afterLevelCallbackHeap", renderAllocation.report());
            result.put("afterLevelCallbackGpu", gpu.report());
            result.put("runtimeLocalTick", runtimeTicks.report());
            result.put("clientTickSpan", clientTickSpan.report());
            result.put("clientTickHeap", tickAllocation.report());
            result.put("submittedVerifiedFrames", submittedVerifiedFrames);
            result.put("failedRenderFrames", failedRenderFrames);
            result.put("missingGpuFrames", missingGpuFrames);
            return result;
        }
    }

    private static final class ModeStats {
        final BandStats[] bands = {new BandStats(), new BandStats(), new BandStats()};
        int measuredFrames;
        int measuredTicks;
        int fullFramePathRows;
        int invalidFrames;
        int untimedFrameBoundaryMisses;
        int diagnosticChecks;
        int diagnosticFailures;
        int mouseGrabbedFrames;
        int activeWindowFrames;
        int inactiveWindowFrames;
        Map<String, Object> report() {
            var byBand = new LinkedHashMap<String, Object>();
            for (int i = 0; i < BAND_COUNT; i++) byBand.put(BAND_NAMES[i], bands[i].report());
            var result = new LinkedHashMap<String, Object>();
            result.put("measuredFrames", measuredFrames);
            result.put("measuredTicks", measuredTicks);
            result.put("cameraPathRows", fullFramePathRows);
            result.put("invalidFrames", invalidFrames);
            result.put("untimedFrameBoundaryMisses", untimedFrameBoundaryMisses);
            result.put("diagnosticChecks", diagnosticChecks);
            result.put("diagnosticFailures", diagnosticFailures);
            result.put("activeWindowFrames", activeWindowFrames);
            result.put("inactiveWindowFrames", inactiveWindowFrames);
            result.put("mouseGrabbedFrames", mouseGrabbedFrames);
            result.put("ageBands", byBand);
            return result;
        }
    }

    private static final long[] PATH_AGE_BITS = PROBE_ENABLED ? new long[PATH_CAPACITY] : null;
    private static final long[] PATH_EYE_X_BITS = PROBE_ENABLED ? new long[PATH_CAPACITY] : null;
    private static final long[] PATH_EYE_Y_BITS = PROBE_ENABLED ? new long[PATH_CAPACITY] : null;
    private static final long[] PATH_EYE_Z_BITS = PROBE_ENABLED ? new long[PATH_CAPACITY] : null;
    private static final int[] PATH_YAW_BITS = PROBE_ENABLED ? new int[PATH_CAPACITY] : null;
    private static final int[] PATH_PITCH_BITS = PROBE_ENABLED ? new int[PATH_CAPACITY] : null;
    private static final byte[] PATH_BAND = PROBE_ENABLED ? new byte[PATH_CAPACITY] : null;
    private static final boolean[] PATH_MEASURE = PROBE_ENABLED ? new boolean[PATH_CAPACITY] : null;
    private static final double[] REFERENCE_AGE = PROBE_ENABLED ? new double[REFERENCE_MAX_ROWS] : null;
    private static final double[] REFERENCE_EYE_X = PROBE_ENABLED ? new double[REFERENCE_MAX_ROWS] : null;
    private static final double[] REFERENCE_EYE_Y = PROBE_ENABLED ? new double[REFERENCE_MAX_ROWS] : null;
    private static final double[] REFERENCE_EYE_Z = PROBE_ENABLED ? new double[REFERENCE_MAX_ROWS] : null;
    private static final float[] REFERENCE_YAW = PROBE_ENABLED ? new float[REFERENCE_MAX_ROWS] : null;
    private static final float[] REFERENCE_PITCH = PROBE_ENABLED ? new float[REFERENCE_MAX_ROWS] : null;
    private static final int[] QUERY_START = PROBE_ENABLED ? new int[QUERY_CAPACITY] : null;
    private static final int[] QUERY_END = PROBE_ENABLED ? new int[QUERY_CAPACITY] : null;
    private static final byte[] QUERY_STATE = PROBE_ENABLED ? new byte[QUERY_CAPACITY] : null;
    private static final byte[] QUERY_MODE = PROBE_ENABLED ? new byte[QUERY_CAPACITY] : null;
    private static final byte[] QUERY_BAND = PROBE_ENABLED ? new byte[QUERY_CAPACITY] : null;
    private static int queryWrite, queryRead, queryPending, currentQuery = -1;
    private static final ModeStats ACTIVE_STATS = PROBE_ENABLED ? new ModeStats() : null;
    private static final ModeStats CONTROL_STATS = PROBE_ENABLED ? new ModeStats() : null;
    private static final double[] BAND_START = {.25, 2.0, 6.0};
    private static final double[] BAND_END = {2.0, 6.0, 9.5};

    private static volatile Mode mode = Mode.OFF;
    private static volatile boolean done;
    private static int worldTicks, activeTicks, controlTicks, pathCount, referenceCount, controlTimelineTicks;
    private static int replayPathStart = -1, replayPathEnd = -1;
    private static int activeInstanceStarts, activeNaturalCompletions;
    private static long pathDropped;
    private static int activeCaptureWait = -1, controlCaptureWait = -1;
    private static int pendingBand = -1, tickBand = -1;
    private static int pendingLive, pendingSubmitted = -1;
    private static boolean pendingMeasurement;
    private static boolean setup, activeCaptureWritten, controlCaptureWritten, measurementStarted;
    private static boolean playerFocusedAtSample, mouseGrabbedAtSample;
    private static boolean pendingRenderStageObserved;
    private static boolean pendingFrameContainsLocalTick;
    private static long previousPreNanos, currentPreNanos;
    private static long previousFrameLocalTickSequence;
    private static long frameIntervalNanos, tickStartNanos, tickAllocStart;
    private static long runtimeTickSequenceStart, profilerFrameSequenceStart;
    private static long renderStageStartNanos, renderStageAllocStart, renderStageCpuNanos, renderStageAllocated;
    private static long pendingRenderCpu, pendingRenderAllocated;
    private static long captureThreadId;
    private static com.sun.management.ThreadMXBean allocationBean;
    private static boolean allocationSupported;
    private static VdfInstance currentEffect;
    private static Entity originalCameraEntity;
    private static ArmorStand detachedCamera;
    private static Vec3 placementOrigin = Vec3.ZERO;
    private static Vec3 safePlayerAnchor = Vec3.ZERO;
    private static Map<String, Object> fixtureEnvironment = Map.of();
    private static Map<String, Object> cpuBackendClassEvidence = Map.of();
    private static double lastCenterX, lastCenterY, lastCenterZ;
    private static double cameraEyeX, cameraEyeY, cameraEyeZ;
    private static double captureEyeX, captureEyeY, captureEyeZ;
    private static double pendingEffectAge;
    private static double controlReplayPathStartAge, controlReplayPathEndAge;
    private static float cameraYaw, cameraPitch, captureYaw, capturePitch;
    private static int lastFollowWorldTick = -1;
    private static String failure;
    private static String reportedRegisteredBackend;
    private static long fallbackAtStart, gpuFluidAtStart;
    private static boolean currentLifecycleActive;
    private static boolean cameraDetached, cameraAddedToLevel, playerMovedByCamera, safePlayerAnchorEstablished;
    private static boolean cameraRestoredOnCleanup;
    private static boolean referenceLoaded;
    private static String referenceSha256 = "";
    private static String referenceSourceClassSha256 = "";

    private FluidDropPerformanceProbe() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tickStart(ClientTickEvent.Pre event) {
        if (!enabled() || done) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            if (setup) fail("Probe world or player was lost during the detached-camera session");
            return;
        }
        if (mc.isPaused()) return;
        tickStartNanos = System.nanoTime();
        tickAllocStart = allocatedBytes();
        var profiler = VdfRunRenderClient.profiler();
        runtimeTickSequenceStart = profiler.sampleSequence(VfxProfiler.Stage.LOCAL_TICK);
        tickBand = -1;
        if (mode == Mode.ACTIVE && currentEffect != null && !currentEffect.isFinished()) {
            double age = currentEffect.currentParticles.effectTime;
            tickBand = currentEffect.currentParticles.count == 512 ? band(age) : -1;
        } else if (mode == Mode.CONTROL && controlCaptureWait < 0) {
            tickBand = band(controlReplayTickAge());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tickEnd(ClientTickEvent.Post event) {
        if (!enabled() || done) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        worldTicks++;
        if (tickStartNanos == 0) return;
        if (mode == Mode.CONTROL && controlCaptureWait < 0) controlTimelineTicks++;
        long end = System.nanoTime();
        long bytes = Math.max(0, allocatedBytes() - tickAllocStart);
        var profiler = VdfRunRenderClient.profiler();
        boolean localTickRecorded = profiler.sampleSequence(VfxProfiler.Stage.LOCAL_TICK) > runtimeTickSequenceStart;
        if (mode == Mode.ACTIVE && currentEffect != null && tickBand >= 0 && localTickRecorded) {
            ACTIVE_STATS.bands[tickBand].runtimeTicks.add(profiler.latestNanos(VfxProfiler.Stage.LOCAL_TICK), 0);
            ACTIVE_STATS.bands[tickBand].clientTickSpan.add(end - tickStartNanos, 0);
            ACTIVE_STATS.bands[tickBand].tickAllocation.add(0, bytes);
            ACTIVE_STATS.measuredTicks++;
            activeTicks++;
        } else if (mode == Mode.CONTROL && controlCaptureWait < 0 && controlTicks < TARGET_TICKS) {
            int group = tickBand;
            if (group >= 0 && localTickRecorded) {
                CONTROL_STATS.bands[group].runtimeTicks.add(profiler.latestNanos(VfxProfiler.Stage.LOCAL_TICK), 0);
                CONTROL_STATS.bands[group].clientTickSpan.add(end - tickStartNanos, 0);
                CONTROL_STATS.bands[group].tickAllocation.add(0, bytes);
                CONTROL_STATS.measuredTicks++;
                controlTicks++;
            }
        }
        if (mode == Mode.ACTIVE && currentLifecycleActive && currentEffect != null
                && (currentEffect.isFinished() || VdfRuntimeManager.INSTANCE.activeCount() == 0)) {
            activeNaturalCompletions++;
            currentLifecycleActive = false;
        }
        tickStartNanos = 0;
        if (worldTicks >= 300 && !setup && mc.level != null && mc.getOverlay() == null
                && VdfDefinitionRegistry.INSTANCE.snapshot().revision() > 0) initialize(mc);
    }

    @SubscribeEvent
    public static void framePre(RenderFrameEvent.Pre event) {
        if (!enabled() || done) return;
        var mc = Minecraft.getInstance();
        if (!setup || mc.level == null || mc.player == null || mc.getOverlay() != null) return;
        if (mode == Mode.PRECAPTURE) {
            if (currentEffect == null || currentEffect.isFinished()) startEffect();
            if (currentEffect == null) return;
            follow(mc, currentEffect, renderEffectAge(currentEffect, event));
            if (!activeCaptureWritten && currentEffect.currentParticles.effectTime >= 1.0
                    && currentEffect.currentParticles.count == 512) activeCaptureWait = 0;
        } else if (mode == Mode.ACTIVE) {
            if (currentEffect == null || currentEffect.isFinished()) startEffect();
            if (currentEffect == null) return;
            pendingEffectAge = renderEffectAge(currentEffect, event);
            follow(mc, currentEffect, pendingEffectAge);
        } else if (mode == Mode.CONTROL) {
            if (controlCaptureWait >= 0) {
                setCamera(mc, captureEyeX, captureEyeY, captureEyeZ, captureYaw, capturePitch);
            } else {
                pendingEffectAge = controlRenderAge(event);
                sampleControlCamera(pendingEffectAge);
                setCamera(mc, lastCenterX, lastCenterY, lastCenterZ, captureYaw, capturePitch);
            }
        }

        currentPreNanos = System.nanoTime();
        var frameProfiler = VdfRunRenderClient.profiler();
        long localTickSequence = frameProfiler.sampleSequence(VfxProfiler.Stage.LOCAL_TICK);
        pendingFrameContainsLocalTick = previousPreNanos != 0
                && localTickSequence > previousFrameLocalTickSequence;
        previousFrameLocalTickSequence = localTickSequence;
        frameIntervalNanos = previousPreNanos == 0 ? 0 : currentPreNanos - previousPreNanos;
        previousPreNanos = currentPreNanos;
        pendingBand = -1;
        pendingMeasurement = false;
        pendingLive = currentEffect == null ? 0 : currentEffect.currentParticles.count;
        pendingSubmitted = -1;
        profilerFrameSequenceStart = VdfRunRenderClient.profiler().frameSequence();
        pendingRenderStageObserved = false;
        playerFocusedAtSample = mc.isWindowActive();
        mouseGrabbedAtSample = mc.mouseHandler.isMouseGrabbed();

        if (mode == Mode.ACTIVE && currentEffect != null && VdfRuntimeManager.INSTANCE.activeCount() == 1
                && pendingLive == 512 && mc.screen == null) {
            double age = pendingEffectAge;
            pendingBand = band(age);
            if (pendingBand >= 0) pendingMeasurement = frameIntervalNanos > 0;
        } else if (mode == Mode.CONTROL && controlCaptureWait < 0 && mc.screen == null) {
            pendingBand = band(pendingEffectAge);
            pendingMeasurement = pendingBand >= 0 && frameIntervalNanos > 0;
        }
    }

    @SubscribeEvent
    public static void framePost(RenderFrameEvent.Post event) {
        if (!enabled() || done || !setup) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        long now = System.nanoTime();
        long frameWork = currentPreNanos == 0 ? 0 : now - currentPreNanos;
        if (mode == Mode.PRECAPTURE && activeCaptureWait >= 0 && !activeCaptureWritten) {
            try {
                capture(mc, "fluid_drop_world_active.png");
                activeCaptureWritten = true;
                captureEyeX = cameraEyeX; captureEyeY = cameraEyeY; captureEyeZ = cameraEyeZ;
                captureYaw = cameraYaw; capturePitch = cameraPitch;
                currentEffect = null;
                VdfRuntimeManager.INSTANCE.stopAll();
                mode = Mode.ACTIVE;
                measurementStarted = true;
                ComputeRegistry.resetMetrics();
                fallbackAtStart = ComputeRegistry.cpuFallbacks();
                gpuFluidAtStart = ComputeRegistry.fluidInvocations();
                VdfRunRenderClient.profiler().reset();
                previousFrameLocalTickSequence = VdfRunRenderClient.profiler().sampleSequence(VfxProfiler.Stage.LOCAL_TICK);
                previousPreNanos = 0;
                activeNaturalCompletions = 0;
                activeInstanceStarts = 0;
                currentLifecycleActive = false;
                activeCaptureWait = -1;
            } catch (Throwable error) { fail("Active screenshot failed: " + error); }
            return;
        }

        if (mode == Mode.PRECAPTURE || mode == Mode.OFF || mode == Mode.DONE) return;
        if (mode == Mode.CONTROL && controlCaptureWait >= 0) {
            if (++controlCaptureWait >= 3 && !controlCaptureWritten) {
                try { capture(mc, "fluid_drop_world_stopped.png"); controlCaptureWritten = true; }
                catch (Throwable error) { fail("Stopped screenshot failed: " + error); }
                controlCaptureWait = -1;
                controlTimelineTicks = 0;
                previousPreNanos = 0;
            }
            return;
        }

        boolean active = mode == Mode.ACTIVE;
        boolean control = mode == Mode.CONTROL;
        if (!active && !control) return;
        ModeStats modeStats = active ? ACTIVE_STATS : CONTROL_STATS;
        boolean validWindow = mc.screen == null && mc.getOverlay() == null;
        var profiler = VdfRunRenderClient.profiler();
        boolean rendererCompletedFrame = profiler.frameSequence() > profilerFrameSequenceStart;
        if (pendingBand < 0) {
            return;
        }
        if (!validWindow || !rendererCompletedFrame || !pendingRenderStageObserved) {
            if (pendingMeasurement) {
                modeStats.invalidFrames++;
                if (pendingBand >= 0) modeStats.bands[pendingBand].missingGpuFrames++;
            } else modeStats.untimedFrameBoundaryMisses++;
            return;
        }

        int live = active && currentEffect != null ? currentEffect.currentParticles.count : 0;
        double age = (active || control) ? pendingEffectAge : 0;
        pendingSubmitted = Math.toIntExact(profiler.latestSubmittedParticles());
        boolean expectedSubmitted = active ? pendingSubmitted == 512 : pendingSubmitted == 0;
        boolean fullQuality = !VdfRunRenderClient.quality().enabled();
        boolean submitted = rendererCompletedFrame && !profiler.latestFrameFailed()
                && expectedSubmitted && fullQuality && (active ? pendingLive == 512 : VdfRuntimeManager.INSTANCE.activeCount() == 0);
        if (!submitted) {
            modeStats.diagnosticFailures++;
            modeStats.bands[pendingBand].failedRenderFrames++;
        } else if (active) modeStats.bands[pendingBand].submittedVerifiedFrames++;
        if (mc.isWindowActive()) modeStats.activeWindowFrames++;
        else modeStats.inactiveWindowFrames++;
        if (mc.mouseHandler.isMouseGrabbed()) modeStats.mouseGrabbedFrames++;
        boolean measure = pendingMeasurement && submitted && frameIntervalNanos > 0;
        if (active && pendingBand >= 0 && live == 512) {
            if (pathCount < PATH_CAPACITY) {
                int row = pathCount++;
                PATH_AGE_BITS[row] = Double.doubleToRawLongBits(age);
                PATH_EYE_X_BITS[row] = Double.doubleToRawLongBits(cameraEyeX);
                PATH_EYE_Y_BITS[row] = Double.doubleToRawLongBits(cameraEyeY);
                PATH_EYE_Z_BITS[row] = Double.doubleToRawLongBits(cameraEyeZ);
                PATH_YAW_BITS[row] = Float.floatToRawIntBits(cameraYaw);
                PATH_PITCH_BITS[row] = Float.floatToRawIntBits(cameraPitch);
                PATH_BAND[row] = (byte) pendingBand;
                PATH_MEASURE[row] = measure;
                ACTIVE_STATS.fullFramePathRows++;
            } else { pathDropped++; fail("Camera path capacity exhausted"); }
        }

        if (measure && pendingBand >= 0) {
            BandStats bandStats = modeStats.bands[pendingBand];
            bandStats.frame(frameIntervalNanos, pendingRenderCpu, pendingRenderAllocated, live, age,
                    pendingFrameContainsLocalTick);
            modeStats.measuredFrames++;
            if (active && currentEffect != null && currentEffect.currentParticles.count != 512) modeStats.invalidFrames++;
        }
        pendingRenderCpu = 0;
        pendingRenderAllocated = 0;

        if (mode == Mode.ACTIVE && ACTIVE_STATS.measuredFrames >= TARGET_FRAMES
                && ACTIVE_STATS.measuredTicks >= TARGET_TICKS && activeNaturalCompletions >= 2) enterControl(mc);
        else if (mode == Mode.CONTROL && CONTROL_STATS.measuredFrames >= TARGET_FRAMES
                && CONTROL_STATS.measuredTicks >= TARGET_TICKS) finish(mc, frameWork);
    }

    /** Brackets the actual AFTER_LEVEL rendering callback stage without waiting for the GPU. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void levelStageBegin(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !enabled() || done || !setup) return;
        renderStageStartNanos = System.nanoTime();
        renderStageAllocStart = allocatedBytes();
        currentQuery = -1;
        if (pendingMeasurement && pendingBand >= 0 && (mode == Mode.ACTIVE || mode == Mode.CONTROL)) {
            currentQuery = beginGpuQuery((byte) mode.ordinal(), (byte) pendingBand);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void levelStageEnd(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || renderStageStartNanos == 0) return;
        long end = System.nanoTime();
        renderStageCpuNanos = Math.max(0, end - renderStageStartNanos);
        renderStageAllocated = Math.max(0, allocatedBytes() - renderStageAllocStart);
        if (currentQuery >= 0) finishGpuQuery(currentQuery);
        pollGpuQueries();
        if (pendingMeasurement && pendingBand >= 0) {
            pendingRenderCpu = renderStageCpuNanos;
            pendingRenderAllocated = renderStageAllocated;
            pendingRenderStageObserved = true;
        }
        currentQuery = -1;
        renderStageStartNanos = 0;
    }

    private static void initialize(Minecraft mc) {
        setup = true;
        try {
            verifyAuthoredAsset();
            cpuBackendClassEvidence = verifyCpuBackendClass();
            Files.createDirectories(OUTPUT);
            mc.options.pauseOnLostFocus = false;
            mc.options.enableVsync().set(false);
            mc.options.framerateLimit().set(260);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            VdfRuntimeManager.INSTANCE.stopAll();
            VdfRunRenderClient.quality().setEnabled(false);
            VdfRunRenderClient.profiler().setEnabled(true);
            allocationBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            allocationSupported = allocationBean.isThreadAllocatedMemorySupported();
            if (allocationSupported && !allocationBean.isThreadAllocatedMemoryEnabled()) {
                allocationBean.setThreadAllocatedMemoryEnabled(true);
            }
            captureThreadId = Thread.currentThread().threadId();
            var level = mc.level;
            var worldSpawn = level.getSharedSpawnPos();
            int x = worldSpawn.getX(), z = worldSpawn.getZ();
            int floor = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
            anchorPlayerAtSafeSpawn(mc, x, z, floor);
            createDetachedCamera(mc);
            placementOrigin = new Vec3(x + .5, floor + FIXTURE_HEIGHT_ABOVE_FLOOR, z + .5);
            loadCameraReference(level.dimension().location().toString(),
                    new int[]{x, worldSpawn.getY(), z},
                    floor, new double[]{placementOrigin.x, placementOrigin.y, placementOrigin.z});
            reportedRegisteredBackend = backendName(ComputeRegistry.activeBackend());
            fallbackAtStart = ComputeRegistry.cpuFallbacks();
            gpuFluidAtStart = ComputeRegistry.fluidInvocations();
            var preflight = new LinkedHashMap<String, Object>();
            preflight.put("worldTicksBeforeProbe", worldTicks);
            preflight.put("worldDimension", level.dimension().location().toString());
            preflight.put("worldSpawn", List.of(x, worldSpawn.getY(), z));
            preflight.put("floorY", floor);
            preflight.put("placementHeightAboveFloor", FIXTURE_HEIGHT_ABOVE_FLOOR);
            preflight.put("placementOrigin", List.of(placementOrigin.x, placementOrigin.y, placementOrigin.z));
            preflight.put("fixtureEnvironment", fixtureEnvironment);
            preflight.put("safePlayerAnchor", List.of(safePlayerAnchor.x, safePlayerAnchor.y, safePlayerAnchor.z));
            preflight.put("cameraMode", "detached_client_only_armor_stand");
            preflight.put("cameraEntityAddedToLevel", cameraAddedToLevel);
            preflight.put("worldLevelDatSha256", WORLD_LEVEL_DAT_SHA256);
            preflight.put("assetSha256", EXPECTED_ASSET_SHA256);
            preflight.put("sourceCoreClassSha256", SOURCE_CORE_SHA256);
            preflight.put("cpuFallbackBackendClass", cpuBackendClassEvidence);
            preflight.put("cameraReference", cameraReferenceReport());
            preflight.put("cameraOffsetFromCentroid", List.of(CAMERA_OFFSET[0], CAMERA_OFFSET[1], CAMERA_OFFSET[2]));
            preflight.put("backendRegistered", reportedRegisteredBackend);
            preflight.put("backendCurrentlyUsable", ComputeRegistry.getActiveBackendType().name());
            preflight.put("qualityForcedFull", !VdfRunRenderClient.quality().enabled());
            preflight.put("threadAllocationSupported", allocationSupported);
            preflight.put("fpsLimit", mc.options.framerateLimit().get());
            preflight.put("vsync", mc.options.enableVsync().get());
            preflight.put("asset", ASSET.toString());
            preflight.put("variant", VARIANT);
            preflight.put("runtimeInstanceSeed", 0L);
            preflight.put("authoredMotionSeed", 1024L);
            preflight.put("frameTarget", TARGET_FRAMES);
            preflight.put("activeTickTarget", TARGET_TICKS);
            preflight.put("warmupClientTicks", 300);
            preflight.put("windowFocusRequired", false);
            preflight.put("windowFocusedAtSetup", mc.isWindowActive());
            write("preflight.json", preflight);
            mode = Mode.PRECAPTURE;
            setCamera(mc, mc.player.getX(), mc.player.getY() + mc.player.getEyeHeight(), mc.player.getZ(),
                    mc.player.getYRot(), mc.player.getXRot());
            startEffect();
            VdfRunRenderMod.LOGGER.info("FLUID_DROP_PERF started world probe at {} using backend {}",
                    placementOrigin, reportedRegisteredBackend);
        } catch (Throwable error) { fail("Probe setup failed: " + error); }
    }

    private static void verifyAuthoredAsset() {
        var definition = VdfDefinitionRegistry.INSTANCE.get(ASSET);
        if (definition == null) throw new IllegalStateException("fluid_drop asset was not loaded: " + VdfDefinitionRegistry.INSTANCE.error(ASSET));
        if (definition.components().size() != 1) throw new IllegalStateException("Expected exactly one authored fluid_drop component");
        var component = definition.components().get("fluid_emitter");
        if (component == null || component.emission().burstCount() != 512 || component.emission().motion() == null
                || component.emission().motion().seed() != 1024 || component.emission().particleSimulation() == null
                || component.emission().particleSimulation().capacity() != 512
                || component.emission().particleSimulation().fluid() == null
                || component.emission().particleSimulation().fluid().solver() != dev.archetype.vfx.core.SphFluidSpec.Solver.WCSPH) {
            throw new IllegalStateException("Authored fluid_drop contract changed (expected one 512 particle fluid emitter, seed 1024)");
        }
    }

    private static Map<String, Object> verifyCpuBackendClass() throws Exception {
        Class<?> type = CpuFallbackComputeBackend.class;
        URL resource = type.getResource("CpuFallbackComputeBackend.class");
        if (resource == null) throw new IllegalStateException("Loaded Core CPU backend has no class resource URL");
        if (!isSha256(EXPECTED_CPU_BACKEND_CLASS_SHA256)) {
            throw new IllegalStateException("Launcher omitted the selected Core CPU backend class SHA-256");
        }
        byte[] classBytes;
        try (InputStream stream = type.getResourceAsStream("CpuFallbackComputeBackend.class")) {
            if (stream == null) throw new IllegalStateException("Loaded Core CPU backend class bytes are unavailable");
            classBytes = stream.readAllBytes();
        }
        String actualSha256 = sha256(classBytes);
        if (!actualSha256.equalsIgnoreCase(EXPECTED_CPU_BACKEND_CLASS_SHA256)) {
            throw new IllegalStateException("Loaded Core CPU backend class hash differs from the selected class file: expected "
                    + EXPECTED_CPU_BACKEND_CLASS_SHA256 + ", got " + actualSha256 + " from " + resource);
        }
        var codeSource = type.getProtectionDomain().getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            throw new IllegalStateException("Loaded Core CPU backend has no CodeSource location");
        }
        return Map.of(
                "className", type.getName(),
                "expectedClassFileSha256", EXPECTED_CPU_BACKEND_CLASS_SHA256,
                "loadedResourceSha256", actualSha256,
                "resourceUrl", resource.toExternalForm(),
                "codeSourceUrl", codeSource.getLocation().toExternalForm(),
                "verified", true);
    }

    private static void loadCameraReference(String dimension, int[] spawn, int floorY, double[] origin) throws Exception {
        String configuredPath = System.getProperty(REFERENCE_PATH_PROPERTY, "");
        if (configuredPath.isBlank()) return;
        Path path = Path.of(configuredPath).toAbsolutePath().normalize();
        long size = Files.size(path);
        if (size < 2 || size > REFERENCE_MAX_BYTES) {
            throw new IllegalStateException("Camera reference JSON size is outside bounds: " + size);
        }
        byte[] bytes = Files.readAllBytes(path);
        referenceSha256 = sha256(bytes);
        if (!isSha256(EXPECTED_REFERENCE_SHA256) || !referenceSha256.equalsIgnoreCase(EXPECTED_REFERENCE_SHA256)) {
            throw new IllegalStateException("Camera reference SHA-256 differs from the launcher-verified immutable file");
        }
        if (!isSha256(EXPECTED_ASSET_SHA256) || !isSha256(SOURCE_CORE_SHA256) || !isSha256(WORLD_LEVEL_DAT_SHA256)) {
            throw new IllegalStateException("Launcher omitted authored asset, Core class, or prepared-world SHA-256 provenance");
        }
        JsonObject document = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        if (requiredInt(document, "schemaVersion") != 1) throw new IllegalStateException("Unsupported camera reference schema");
        String assetHash = requiredString(document, "assetSha256");
        if (!assetHash.equalsIgnoreCase(EXPECTED_ASSET_SHA256)) {
            throw new IllegalStateException("Camera reference asset hash differs from the authored workload");
        }
        JsonObject source = requiredObject(document, "source");
        if (!requiredString(source, "assetSha256").equalsIgnoreCase(EXPECTED_ASSET_SHA256)
                || !isSha256(requiredString(source, "sourceClassSha256"))
                || !isSha256(requiredString(source, "resultSha256"))) {
            throw new IllegalStateException("Camera reference source provenance is malformed or belongs to another asset");
        }
        JsonObject world = requiredObject(document, "world");
        if (!requiredString(world, "levelDatSha256").equalsIgnoreCase(WORLD_LEVEL_DAT_SHA256)
                || !requiredString(world, "dimension").equals(dimension)) {
            throw new IllegalStateException("Camera reference prepared world identity does not match the active world");
        }
        JsonArray referenceSpawn = requiredArray(world, "sharedSpawn");
        JsonArray referenceOrigin = requiredArray(world, "placementOrigin");
        int referenceFloorY = requiredInt(world, "floorY");
        int referenceHeightAboveFloor = requiredInt(world, "placementHeightAboveFloor");
        if (referenceFloorY != floorY || referenceHeightAboveFloor != FIXTURE_HEIGHT_ABOVE_FLOOR
                || Math.abs(origin[1] - floorY - referenceHeightAboveFloor) > 1e-9) {
            throw new IllegalStateException("Camera reference fixture height differs from the fixed floor-relative placement");
        }
        if (referenceSpawn.size() != 3 || referenceOrigin.size() != 3) {
            throw new IllegalStateException("Camera reference has malformed world placement metadata");
        }
        for (int index = 0; index < 3; index++) {
            double spawnValue = finiteNumber(referenceSpawn.get(index));
            double originValue = finiteNumber(referenceOrigin.get(index));
            if (spawnValue != spawn[index] || Math.abs(originValue - origin[index]) > 1e-9) {
                throw new IllegalStateException("Camera reference shared spawn or placement origin differs from this world");
            }
        }
        JsonObject trajectory = requiredObject(document, "trajectory");
        JsonArray schema = requiredArray(trajectory, "rowSchema");
        String[] expectedSchema = {"lifecycleIndex", "effectAge", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"};
        if (schema.size() != expectedSchema.length) throw new IllegalStateException("Camera reference row schema mismatch");
        for (int index = 0; index < expectedSchema.length; index++) {
            if (!schema.get(index).isJsonPrimitive() || !expectedSchema[index].equals(schema.get(index).getAsString())) {
                throw new IllegalStateException("Camera reference row schema mismatch");
            }
        }
        JsonArray rows = requiredArray(trajectory, "rows");
        if (rows.size() < 32 || rows.size() > REFERENCE_MAX_ROWS) {
            throw new IllegalStateException("Camera reference row count is outside safe bounds: " + rows.size());
        }
        double firstAge = Double.NaN, previousAge = Double.NaN;
        for (int index = 0; index < rows.size(); index++) {
            JsonArray row = rows.get(index).getAsJsonArray();
            if (row.size() != 7 || finiteNumber(row.get(0)) != 0.0) {
                throw new IllegalStateException("Camera reference row has an invalid lifecycle id or shape");
            }
            double age = finiteNumber(row.get(1));
            double x = finiteNumber(row.get(2)), y = finiteNumber(row.get(3)), z = finiteNumber(row.get(4));
            double yaw = finiteNumber(row.get(5)), pitch = finiteNumber(row.get(6));
            if (age < .25 - 1e-6 || age > 9.5 + 1e-6 || index > 0 && age <= previousAge) {
                throw new IllegalStateException("Camera reference ages are outside range or not strictly increasing");
            }
            if (index > 0 && age - previousAge > .25) {
                throw new IllegalStateException("Camera reference has a gap in effect-age coverage");
            }
            if (index == 0) firstAge = age;
            REFERENCE_AGE[index] = age;
            REFERENCE_EYE_X[index] = x; REFERENCE_EYE_Y[index] = y; REFERENCE_EYE_Z[index] = z;
            REFERENCE_YAW[index] = (float) yaw; REFERENCE_PITCH[index] = (float) pitch;
            previousAge = age;
        }
        if (firstAge > .30 || previousAge < 9.45) {
            throw new IllegalStateException("Camera reference does not cover the complete fluid lifecycle age band");
        }
        JsonArray range = requiredArray(trajectory, "ageRangeSeconds");
        if (range.size() != 2 || Math.abs(finiteNumber(range.get(0)) - firstAge) > 1e-6
                || Math.abs(finiteNumber(range.get(1)) - previousAge) > 1e-6) {
            throw new IllegalStateException("Camera reference age range metadata differs from its rows");
        }
        referenceCount = rows.size();
        referenceSourceClassSha256 = requiredString(source, "sourceClassSha256");
        referenceLoaded = true;
    }

    private static JsonObject requiredObject(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonObject()) throw new IllegalStateException("Camera reference is missing object " + name);
        return value.getAsJsonObject();
    }

    private static JsonArray requiredArray(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonArray()) throw new IllegalStateException("Camera reference is missing array " + name);
        return value.getAsJsonArray();
    }

    private static String requiredString(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalStateException("Camera reference is missing string " + name);
        }
        return value.getAsString();
    }

    private static int requiredInt(JsonObject object, String name) {
        double value = finiteNumber(object.get(name));
        if (value != Math.rint(value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalStateException("Camera reference has invalid integer " + name);
        }
        return (int) value;
    }

    private static double finiteNumber(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalStateException("Camera reference contains a non-number value");
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value)) throw new IllegalStateException("Camera reference contains a non-finite number");
        return value;
    }

    private static boolean isSha256(String value) {
        if (value == null || value.length() != 64) return false;
        for (int index = 0; index < value.length(); index++) {
            char c = value.charAt(index);
            if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f') && !(c >= 'A' && c <= 'F')) return false;
        }
        return true;
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            var result = new StringBuilder(64);
            for (byte value : hash) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static Map<String, Object> cameraReferenceReport() {
        var result = new LinkedHashMap<String, Object>();
        result.put("loaded", referenceLoaded);
        result.put("sha256", referenceSha256);
        result.put("sourceClassSha256", referenceSourceClassSha256);
        result.put("sourceCoreClassSha256", SOURCE_CORE_SHA256);
        result.put("assetSha256", EXPECTED_ASSET_SHA256);
        result.put("worldLevelDatSha256", WORLD_LEVEL_DAT_SHA256);
        result.put("rowCount", referenceCount);
        result.put("ageBasedInterpolation", referenceLoaded);
        result.put("ageDomainSeconds", List.of(.25, 9.5));
        result.put("placementMatched", referenceLoaded);
        return result;
    }

    private static void startEffect() {
        try {
            if (VdfRuntimeManager.INSTANCE.activeCount() != 0) {
                fail("Cannot start fluid_drop while another instance is active");
                return;
            }
            currentEffect = VdfRuntimeManager.INSTANCE.play(ASSET, placementOrigin, new Vec3(0, 0, 1), Map.of(), 0L);
            if (mode == Mode.ACTIVE) activeInstanceStarts++;
            currentLifecycleActive = mode == Mode.ACTIVE;
            lastFollowWorldTick = -1;
        } catch (Throwable error) { fail("Could not start fluid_drop: " + error); }
    }

    private static void follow(Minecraft mc, VdfInstance effect, double renderAge) {
        double eyeX, eyeY, eyeZ;
        float yaw, pitch;
        if (referenceLoaded) {
            sampleReferenceCamera(renderAge);
            eyeX = lastCenterX; eyeY = lastCenterY; eyeZ = lastCenterZ;
            yaw = captureYaw; pitch = capturePitch;
        } else {
            int count = effect.currentParticles.count;
            if (count > 0 && lastFollowWorldTick != worldTicks) {
                double x = 0, y = 0, z = 0;
                for (int i = 0; i < count; i++) {
                    effect.sampleParticlePosition(i, 1.0f, PARTICLE_SCRATCH);
                    x += PARTICLE_SCRATCH[0]; y += PARTICLE_SCRATCH[1]; z += PARTICLE_SCRATCH[2];
                }
                lastCenterX = x / count; lastCenterY = y / count; lastCenterZ = z / count;
                lastFollowWorldTick = worldTicks;
            }
            eyeX = lastCenterX + CAMERA_OFFSET[0];
            eyeY = lastCenterY + CAMERA_OFFSET[1];
            eyeZ = lastCenterZ + CAMERA_OFFSET[2];
            double dx = lastCenterX - eyeX, dy = lastCenterY - eyeY, dz = lastCenterZ - eyeZ;
            yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        }
        if (!activeCaptureWritten && effect.currentParticles.effectTime >= 1.0) {
            captureEyeX = eyeX; captureEyeY = eyeY; captureEyeZ = eyeZ;
            captureYaw = yaw; capturePitch = pitch;
        }
        setCamera(mc, eyeX, eyeY, eyeZ, yaw, pitch);
    }

    private static double renderEffectAge(VdfInstance effect, RenderFrameEvent.Pre event) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float fraction = effect.renderFraction(partial);
        return effect.previousParticles.effectTime
                + (effect.currentParticles.effectTime - effect.previousParticles.effectTime) * fraction;
    }

    private static double controlReplayTickAge() {
        return Math.floorMod(controlTimelineTicks, CONTROL_REPLAY_TICKS_PER_CYCLE) * CONTROL_REPLAY_TICK_SECONDS;
    }

    private static double controlRenderAge(RenderFrameEvent.Pre event) {
        if (controlTimelineTicks == 0) return 0;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double fraction = Math.max(0, Math.min(1, partial));
        int cycleTick = Math.floorMod(controlTimelineTicks, CONTROL_REPLAY_TICKS_PER_CYCLE);
        if (cycleTick == 0) return fraction * CONTROL_REPLAY_TICK_SECONDS;
        return ((cycleTick - 1) + fraction) * CONTROL_REPLAY_TICK_SECONDS;
    }

    private static void sampleControlCamera(double age) {
        if (referenceLoaded) sampleReferenceCamera(age);
        else sampleRecordedCamera(age);
    }

    private static boolean prepareControlReplayCamera() {
        if (referenceLoaded) {
            controlReplayPathStartAge = REFERENCE_AGE[0];
            controlReplayPathEndAge = REFERENCE_AGE[referenceCount - 1];
            return true;
        }
        int lifecycleStart = 0;
        for (int endExclusive = 1; endExclusive <= pathCount; endExclusive++) {
            boolean lifecycleBoundary = endExclusive == pathCount;
            if (!lifecycleBoundary) {
                double previousAge = Double.longBitsToDouble(PATH_AGE_BITS[endExclusive - 1]);
                double currentAge = Double.longBitsToDouble(PATH_AGE_BITS[endExclusive]);
                lifecycleBoundary = currentAge < previousAge - 0.05;
            }
            if (!lifecycleBoundary) continue;
            int lifecycleEnd = endExclusive - 1;
            if (completeRecordedLifecycle(lifecycleStart, lifecycleEnd)) {
                replayPathStart = lifecycleStart;
                replayPathEnd = lifecycleEnd;
                controlReplayPathStartAge = Double.longBitsToDouble(PATH_AGE_BITS[replayPathStart]);
                controlReplayPathEndAge = Double.longBitsToDouble(PATH_AGE_BITS[replayPathEnd]);
                return true;
            }
            lifecycleStart = endExclusive;
        }
        return false;
    }

    private static boolean completeRecordedLifecycle(int start, int end) {
        if (start < 0 || end <= start) return false;
        double firstAge = Double.longBitsToDouble(PATH_AGE_BITS[start]);
        double previousAge = firstAge;
        if (firstAge > 0.30) return false;
        for (int index = start + 1; index <= end; index++) {
            double age = Double.longBitsToDouble(PATH_AGE_BITS[index]);
            if (age < previousAge - 0.05) return false;
            if (age - previousAge > 0.25) return false;
            previousAge = age;
        }
        return previousAge >= 9.45;
    }

    private static void sampleRecordedCamera(double age) {
        int low = replayPathStart;
        int high = replayPathEnd;
        if (age <= Double.longBitsToDouble(PATH_AGE_BITS[low])) high = low;
        else if (age >= Double.longBitsToDouble(PATH_AGE_BITS[high])) low = high;
        else {
            while (low + 1 < high) {
                int middle = (low + high) >>> 1;
                if (Double.longBitsToDouble(PATH_AGE_BITS[middle]) <= age) low = middle;
                else high = middle;
            }
            double lowAge = Double.longBitsToDouble(PATH_AGE_BITS[low]);
            double highAge = Double.longBitsToDouble(PATH_AGE_BITS[high]);
            double alpha = highAge <= lowAge ? 0 : (age - lowAge) / (highAge - lowAge);
            lastCenterX = lerp(Double.longBitsToDouble(PATH_EYE_X_BITS[low]),
                    Double.longBitsToDouble(PATH_EYE_X_BITS[high]), alpha);
            lastCenterY = lerp(Double.longBitsToDouble(PATH_EYE_Y_BITS[low]),
                    Double.longBitsToDouble(PATH_EYE_Y_BITS[high]), alpha);
            lastCenterZ = lerp(Double.longBitsToDouble(PATH_EYE_Z_BITS[low]),
                    Double.longBitsToDouble(PATH_EYE_Z_BITS[high]), alpha);
            captureYaw = lerpAngle(Float.intBitsToFloat(PATH_YAW_BITS[low]),
                    Float.intBitsToFloat(PATH_YAW_BITS[high]), alpha);
            capturePitch = (float) lerp(Float.intBitsToFloat(PATH_PITCH_BITS[low]),
                    Float.intBitsToFloat(PATH_PITCH_BITS[high]), alpha);
            return;
        }
        lastCenterX = Double.longBitsToDouble(PATH_EYE_X_BITS[high]);
        lastCenterY = Double.longBitsToDouble(PATH_EYE_Y_BITS[high]);
        lastCenterZ = Double.longBitsToDouble(PATH_EYE_Z_BITS[high]);
        captureYaw = Float.intBitsToFloat(PATH_YAW_BITS[high]);
        capturePitch = Float.intBitsToFloat(PATH_PITCH_BITS[high]);
    }

    private static void sampleReferenceCamera(double age) {
        int high = referenceCount - 1;
        if (age <= REFERENCE_AGE[0]) high = 0;
        else if (age >= REFERENCE_AGE[high]) high = referenceCount - 1;
        else {
            int low = 0;
            while (low + 1 < high) {
                int middle = (low + high) >>> 1;
                if (REFERENCE_AGE[middle] <= age) low = middle;
                else high = middle;
            }
            double span = REFERENCE_AGE[high] - REFERENCE_AGE[low];
            double alpha = span <= 0 ? 0 : (age - REFERENCE_AGE[low]) / span;
            lastCenterX = lerp(REFERENCE_EYE_X[low], REFERENCE_EYE_X[high], alpha);
            lastCenterY = lerp(REFERENCE_EYE_Y[low], REFERENCE_EYE_Y[high], alpha);
            lastCenterZ = lerp(REFERENCE_EYE_Z[low], REFERENCE_EYE_Z[high], alpha);
            captureYaw = lerpAngle(REFERENCE_YAW[low], REFERENCE_YAW[high], alpha);
            capturePitch = (float) lerp(REFERENCE_PITCH[low], REFERENCE_PITCH[high], alpha);
            return;
        }
        lastCenterX = REFERENCE_EYE_X[high]; lastCenterY = REFERENCE_EYE_Y[high]; lastCenterZ = REFERENCE_EYE_Z[high];
        captureYaw = REFERENCE_YAW[high]; capturePitch = REFERENCE_PITCH[high];
    }

    private static double lerp(double from, double to, double alpha) { return from + (to - from) * alpha; }

    private static float lerpAngle(float from, float to, double alpha) {
        float delta = (to - from) % 360.0f;
        if (delta >= 180.0f) delta -= 360.0f;
        if (delta < -180.0f) delta += 360.0f;
        return from + (float) (delta * alpha);
    }

    private static void setCamera(Minecraft mc, double eyeX, double eyeY, double eyeZ, float yaw, float pitch) {
        var camera = detachedCamera;
        if (camera == null) return;
        double feetY = eyeY - camera.getEyeHeight();
        camera.setPos(eyeX, feetY, eyeZ);
        camera.xOld = camera.xo = eyeX; camera.yOld = camera.yo = feetY; camera.zOld = camera.zo = eyeZ;
        camera.setYRot(yaw); camera.yRotO = yaw;
        camera.yBodyRot = camera.yBodyRotO = camera.yHeadRot = camera.yHeadRotO = yaw;
        camera.setXRot(pitch); camera.xRotO = pitch;
        camera.setDeltaMovement(Vec3.ZERO);
        cameraEyeX = eyeX; cameraEyeY = eyeY; cameraEyeZ = eyeZ; cameraYaw = yaw; cameraPitch = pitch;
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    private static void anchorPlayerAtSafeSpawn(Minecraft mc, int x, int z, int floorY) throws Exception {
        var ground = new BlockPos(x, floorY - 1, z);
        if (!mc.level.getBlockState(ground).blocksMotion()) {
            throw new IllegalStateException("Prepared world shared spawn has no solid player platform at " + ground);
        }
        var server = mc.getSingleplayerServer();
        if (server == null) throw new IllegalStateException("World probe requires an integrated singleplayer server");
        var dimension = mc.level.dimension();
        var playerId = mc.player.getUUID();
        safePlayerAnchor = new Vec3(x + .5, floorY, z + .5);
        Object fixtureResult = server.submit(() -> {
            var serverLevel = server.getLevel(dimension);
            var serverPlayer = server.getPlayerList().getPlayer(playerId);
            if (serverLevel == null || serverPlayer == null) {
                throw new IllegalStateException("Integrated server player or probe dimension is unavailable");
            }
            var gameRules = serverLevel.getGameRules();
            gameRules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            gameRules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            serverLevel.setDayTime(6_000);
            serverLevel.setWeatherParameters(12_000, 0, false, false);
            serverPlayer.teleportTo(serverLevel, safePlayerAnchor.x, safePlayerAnchor.y, safePlayerAnchor.z,
                    serverPlayer.getYRot(), serverPlayer.getXRot());
            serverPlayer.setDeltaMovement(Vec3.ZERO);
            return Map.of(
                    "dayTime", serverLevel.getDayTime(),
                    "daylightCycle", gameRules.getBoolean(GameRules.RULE_DAYLIGHT),
                    "weatherCycle", gameRules.getBoolean(GameRules.RULE_WEATHER_CYCLE),
                    "raining", serverLevel.isRaining(),
                    "thundering", serverLevel.isThundering());
        }).get(5, TimeUnit.SECONDS);
        if (!(fixtureResult instanceof Map<?, ?> actualEnvironment)) {
            throw new IllegalStateException("Integrated server returned no fixed fixture environment metadata");
        }
        fixtureEnvironment = Map.of(
                "dayTime", actualEnvironment.get("dayTime"),
                "daylightCycle", actualEnvironment.get("daylightCycle"),
                "weatherCycle", actualEnvironment.get("weatherCycle"),
                "raining", actualEnvironment.get("raining"),
                "thundering", actualEnvironment.get("thundering"));
        if (!fixtureEnvironment.equals(Map.of(
                "dayTime", 6_000L,
                "daylightCycle", false,
                "weatherCycle", false,
                "raining", false,
                "thundering", false))) {
            throw new IllegalStateException("Integrated server did not apply the fixed 6000-tick clear-weather fixture: " + fixtureEnvironment);
        }
        safePlayerAnchorEstablished = true;
    }

    private static void createDetachedCamera(Minecraft mc) {
        originalCameraEntity = mc.getCameraEntity();
        if (originalCameraEntity == null) originalCameraEntity = mc.player;
        var player = mc.player;
        detachedCamera = new ArmorStand(mc.level, player.getX(), player.getY(), player.getZ());
        detachedCamera.setInvisible(true);
        detachedCamera.setNoGravity(true);
        // Intentionally never add this stand to ClientLevel: Minecraft's camera can use an unattached entity.
        cameraDetached = true;
        cameraAddedToLevel = false;
        playerMovedByCamera = false;
        mc.setCameraEntity(detachedCamera);
    }

    private static void restoreDetachedCamera(Minecraft mc) {
        var camera = detachedCamera;
        if (camera == null) return;
        Entity restore = originalCameraEntity;
        if (restore == null || restore == camera || restore.isRemoved() || mc.level == null || restore.level() != mc.level) {
            restore = mc.player;
        }
        mc.setCameraEntity(restore);
        if (!camera.isRemoved()) camera.discard();
        detachedCamera = null;
        originalCameraEntity = null;
        cameraRestoredOnCleanup = mc.getCameraEntity() != camera;
    }

    private static void capture(Minecraft mc, String name) throws Exception {
        org.lwjgl.opengl.GL11.glFinish();
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(OUTPUT.resolve(name));
        }
    }

    private static void enterControl(Minecraft mc) {
        if (pathCount < TARGET_FRAMES) { fail("Active camera path shorter than requested frame count"); return; }
        if (!prepareControlReplayCamera()) {
            fail("Active camera path has no complete lifecycle for effect-age stopped-control replay");
            return;
        }
        VdfRuntimeManager.INSTANCE.stopAll();
        currentEffect = null;
        if (VdfRuntimeManager.INSTANCE.activeCount() != 0) { fail("Active VFX leaked into stopped baseline"); return; }
        mode = Mode.CONTROL;
        controlTimelineTicks = 0;
        controlCaptureWait = 0;
        previousPreNanos = 0;
        VdfRunRenderClient.profiler().reset();
        previousFrameLocalTickSequence = VdfRunRenderClient.profiler().sampleSequence(VfxProfiler.Stage.LOCAL_TICK);
        VdfRunRenderMod.LOGGER.info("FLUID_DROP_PERF active pass complete: frames={}, ticks={}, pathRows={}; replaying stopped control",
                ACTIVE_STATS.measuredFrames, ACTIVE_STATS.measuredTicks, pathCount);
    }

    private static void finish(Minecraft mc, long frameWork) {
        mode = Mode.DONE;
        done = true;
        restoreDetachedCamera(mc);
        VdfRuntimeManager.INSTANCE.stopAll();
        pollGpuQueries();
        for (int i = 0; i < QUERY_CAPACITY; i++) {
            if (QUERY_STATE[i] != 0) {
                ModeStats owner = QUERY_MODE[i] == Mode.ACTIVE.ordinal() ? ACTIVE_STATS : CONTROL_STATS;
                owner.bands[QUERY_BAND[i]].missingGpuFrames++;
                QUERY_STATE[i] = 0;
            }
        }
        try {
            var report = new LinkedHashMap<String, Object>();
            List<String> gateFailures = evaluateGates();
            List<String> measurementFailures = evaluateMeasurementGates();
            List<String> performanceFailures = evaluatePerformanceGates();
            boolean measurementComplete = failure == null && measurementFailures.isEmpty();
            boolean performancePassed = performanceFailures.isEmpty();
            boolean passed = measurementComplete && performancePassed && !VARIANT.equals("baseline");
            String resultStatus = !measurementComplete ? "NOT_VERIFIED" : VARIANT.equals("baseline")
                    ? "BASELINE_RECORDED" : performancePassed ? "PASS" : "FAIL";
            report.put("schemaVersion", 1);
            report.put("success", passed);
            report.put("status", resultStatus);
            report.put("variant", VARIANT);
            report.put("measurementComplete", measurementComplete);
            report.put("measurementStatus", measurementComplete ? "COMPLETE" : "NOT_VERIFIED");
            report.put("performanceStatus", !measurementComplete ? "NOT_VERIFIED" : performancePassed ? "PASS" : "FAIL");
            report.put("failure", failure == null ? "" : failure);
            report.put("gateFailures", gateFailures);
            report.put("measurementFailures", measurementFailures);
            report.put("performanceFailures", performanceFailures);
            report.put("session", SESSION);
            report.put("scope", "One real VdfRuntimeManager fluid_drop instance in probe-world; full seeded world rendering; active frames followed by stopped-control camera replay on a synthetic effect-age client-tick clock. Graphics, GL query and event-stage scopes are recorded separately.");
            report.put("captureOutsideTiming", Map.of("active", "fluid_drop_world_active.png", "stoppedControl", "fluid_drop_world_stopped.png", "outsideMeasurement", true));
            report.put("active", ACTIVE_STATS.report());
            report.put("stoppedControl", CONTROL_STATS.report());
            report.put("timingBudgetsMs", Map.of("coreAdvanceP95", 5.0, "runtimeTickP95", 6.0,
                    "afterLevelCpuP95", 1.0, "afterLevelGpuP95", 1.0,
                    "fullFrameP95WithControlAtMost", 16.67, "stoppedControlFrameP95AtMost", 10.0));
            var measurement = new LinkedHashMap<String, Object>();
            measurement.put("activeFrameTarget", TARGET_FRAMES); measurement.put("controlFrameTarget", TARGET_FRAMES);
            measurement.put("variant", VARIANT);
            measurement.put("activeClientTickTarget", TARGET_TICKS); measurement.put("controlClientTickTarget", TARGET_TICKS);
            measurement.put("activeTicksObserved", activeTicks); measurement.put("controlTicksObserved", controlTicks);
            measurement.put("activeLifecycleStarts", activeInstanceStarts); measurement.put("activeNaturalCompletions", activeNaturalCompletions);
            measurement.put("cameraPathDroppedRows", pathDropped);
            measurement.put("controlReplayClock", "effect-age-client-ticks");
            measurement.put("controlReplayTickSeconds", CONTROL_REPLAY_TICK_SECONDS);
            measurement.put("controlReplayTicksPerCycle", CONTROL_REPLAY_TICKS_PER_CYCLE);
            measurement.put("controlReplayAgeIntervalSeconds", List.of(0.0, CONTROL_REPLAY_CYCLE_SECONDS));
            measurement.put("controlReplayCameraPathAgeIntervalSeconds",
                    List.of(controlReplayPathStartAge, controlReplayPathEndAge));
            measurement.put("controlReplayCameraSource",
                    referenceLoaded ? "immutable_imported_reference" : "first_complete_active_lifecycle");
            measurement.put("fixtureHeightAboveFloor", FIXTURE_HEIGHT_ABOVE_FLOOR);
            measurement.put("fixtureEnvironment", fixtureEnvironment);
            measurement.put("preallocatedMeasurementBufferBytes",
                    (long) SAMPLE_CAPACITY * Long.BYTES * 2 * BAND_COUNT * 2 * 9
                            + (long) PATH_CAPACITY * (Long.BYTES * 4 + Integer.BYTES * 2 + Byte.BYTES + 1));
            measurement.put("fluidDropSeed", 1024); measurement.put("runtimeInstanceSeed", 0);
            measurement.put("cameraIsolation", Map.of(
                    "mode", "detached_client_only_armor_stand",
                    "detached", cameraDetached,
                    "addedToLevel", cameraAddedToLevel,
                    "playerMovedByCamera", playerMovedByCamera,
                    "safePlayerAnchor", safePlayerAnchorEstablished,
                    "restoredOnCleanup", cameraRestoredOnCleanup));
            measurement.put("safePlayerAnchor", List.of(safePlayerAnchor.x, safePlayerAnchor.y, safePlayerAnchor.z));
            measurement.put("ageBandsSeconds", Map.of("early", List.of(.25, 2.0), "middle", List.of(2.0, 6.0), "late", List.of(6.0, 9.5)));
            measurement.put("cameraFollower", referenceLoaded
                    ? "immutable imported reference camera trajectory interpolated by rendered effect age; stopped control uses the same age-driven reference"
                    : "mean of all current renderer-sampled particle positions; constant eye offset; stopped control uses the first complete active lifecycle path by synthetic effect age");
            measurement.put("cameraFollowerSampling", referenceLoaded
                    ? "active reference knots use previous/current particle effect time; stopped-control age interpolates 0.05-second client ticks by frame partial tick"
                    : "active particle centroid recomputed at most once per world tick; stopped-control recorded lifecycle knots use a binary-searched synthetic effect age");
            measurement.put("qualityForcedFull", !VdfRunRenderClient.quality().enabled()); measurement.put("captureFrameGlFinish", true);
            measurement.put("windowFocusRequired", false);
            measurement.put("frameScope", "RenderFrame.Pre-to-Pre client frame interval, partitioned by monotonic production LOCAL_TICK sequence delta; screenshots and setup are excluded");
            report.put("measurement", measurement);
            var backend = new LinkedHashMap<String, Object>();
            backend.put("registeredAtStart", reportedRegisteredBackend);
            backend.put("currentlyUsableAtStart", ComputeRegistry.getActiveBackendType().name());
            backend.put("gpuFluidDispatchDelta", ComputeRegistry.fluidInvocations() - gpuFluidAtStart);
            backend.put("cpuFallbackDelta", ComputeRegistry.cpuFallbacks() - fallbackAtStart);
            backend.put("actualFluidExecution", ComputeRegistry.fluidInvocations() > gpuFluidAtStart ? "GPU" :
                    ComputeRegistry.cpuFallbacks() > fallbackAtStart ? "CPU_FALLBACK" :
                            ComputeRegistry.getActiveBackendType().name().equals("CPU") ? "CPU_DIRECT" : "UNKNOWN_NOT_VERIFIED");
            backend.put("backendNameEvidence", "registry dispatch/fallback counters over the isolated fluid_drop lifecycle");
            report.put("backend", backend);
            report.put("environment", environment(mc));
            report.put("cpuFallbackBackendClass", cpuBackendClassEvidence);
            report.put("cameraReference", cameraReferenceReport());
            report.put("threadAllocationCounter", allocationSupported ? "ThreadMXBean exact per-thread deltas; tick and AFTER_LEVEL listener windows reported separately" : "UNAVAILABLE");
            report.put("tickAllocationMeaning", "ClientTick.Pre-to-Post client thread allocation; includes vanilla and other listeners. It is not attributed solely to the VFX.");
            report.put("renderAllocationMeaning", "AFTER_LEVEL stage listener allocation; includes all listeners in that event priority bracket.");
            report.put("coreAdvanceTiming", Map.of("status", "NOT_DIRECTLY_INSTRUMENTED_IN_WORLD", "detail", "Use the paired Core whole-playback benchmark for Core.advance isolation."));
            report.put("runtimeTickTiming", Map.of("status", "VfxProfiler_LOCAL_TICK", "detail", "Exact duration recorded around VdfRuntimeManager.tick by the production client tick hook; full client callback span is reported separately."));
            report.put("renderFrameWorkFinalMs", frameWork / 1e6);
            report.put("renderDiagnostics", lastProfilerReport());
            report.put("screenshotComparison", Map.of("active", "fluid_drop_world_active.png", "stopped", "fluid_drop_world_stopped.png", "captureCamera", List.of(captureEyeX, captureEyeY, captureEyeZ, captureYaw, capturePitch)));
            report.put("path", pathReport());
            report.put("submissionValidation", Map.of("activeFramesWith512Submitted", ACTIVE_STATS.bands[0].submittedVerifiedFrames + ACTIVE_STATS.bands[1].submittedVerifiedFrames + ACTIVE_STATS.bands[2].submittedVerifiedFrames,
                    "activeFramesRejected", ACTIVE_STATS.diagnosticFailures, "validation", "actual production renderer frame counters checked every measured frame"));
            write("result.json", report);
            VdfRunRenderMod.LOGGER.info("FLUID_DROP_PERF completed: activeFrames={}, activeTicks={}, path={}, controlFrames={}, failure={}",
                    ACTIVE_STATS.measuredFrames, ACTIVE_STATS.measuredTicks, pathCount,
                    CONTROL_STATS.measuredFrames, failure);
        } catch (Throwable error) { fail("Report write failed: " + error); }
        mc.stop();
    }

    private static Map<String, Object> pathReport() {
        var rows = new Object[pathCount];
        for (int i = 0; i < pathCount; i++) {
            rows[i] = List.of(Double.longBitsToDouble(PATH_AGE_BITS[i]), PATH_BAND[i], PATH_MEASURE[i],
                    Double.longBitsToDouble(PATH_EYE_X_BITS[i]), Double.longBitsToDouble(PATH_EYE_Y_BITS[i]),
                    Double.longBitsToDouble(PATH_EYE_Z_BITS[i]), Float.intBitsToFloat(PATH_YAW_BITS[i]),
                    Float.intBitsToFloat(PATH_PITCH_BITS[i]));
        }
        return Map.of("rows", rows, "rowSchema", List.of("effectAge", "ageBandIndex", "performanceSample", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"));
    }

    private static List<String> evaluateGates() {
        var failures = new java.util.ArrayList<String>();
        failures.addAll(evaluateMeasurementGates());
        failures.addAll(evaluatePerformanceGates());
        return failures;
    }

    private static List<String> evaluateMeasurementGates() {
        var failures = new java.util.ArrayList<String>();
        if (!allocationSupported) failures.add("ThreadMXBean exact allocation counter unavailable");
        if (!activeCaptureWritten || !controlCaptureWritten) failures.add("Before/after visual capture missing");
        if (ACTIVE_STATS.measuredFrames < TARGET_FRAMES) failures.add("Active valid-frame target not reached");
        if (CONTROL_STATS.measuredFrames < TARGET_FRAMES) failures.add("Stopped-control valid-frame target not reached");
        if (activeTicks < TARGET_TICKS || ACTIVE_STATS.measuredTicks < TARGET_TICKS) failures.add("Active runtime tick target not reached");
        if (controlTicks < TARGET_TICKS || CONTROL_STATS.measuredTicks < TARGET_TICKS) failures.add("Control runtime tick target not reached");
        if (activeNaturalCompletions < 2) failures.add("Fewer than two completed fluid_drop lifecycles were observed");
        if (ACTIVE_STATS.fullFramePathRows < TARGET_FRAMES) failures.add("Recorded full-camera path is shorter than the active sample target");
        if (pathDropped != 0) failures.add("Camera path dropped required rows: " + pathDropped);
        if (VdfRunRenderClient.quality().enabled()) failures.add("Production renderer quality/admission was not locked to full quality");
        String backend = ComputeRegistry.fluidInvocations() > gpuFluidAtStart ? "GPU" :
                ComputeRegistry.cpuFallbacks() > fallbackAtStart ? "CPU_FALLBACK" :
                        ComputeRegistry.getActiveBackendType().name().equals("CPU") ? "CPU_DIRECT" : "UNKNOWN_NOT_VERIFIED";
        if (backend.equals("UNKNOWN_NOT_VERIFIED")) failures.add("Actual fluid execution backend was not observable");
        for (int i = 0; i < BAND_COUNT; i++) {
            BandStats active = ACTIVE_STATS.bands[i], control = CONTROL_STATS.bands[i];
            String name = BAND_NAMES[i];
            if (hasDroppedSamples(active) || hasDroppedSamples(control)) failures.add(name + " measurement sample storage overflowed");
            if (active.frameIntervals.count < 50) failures.add(name + " active frames < 50");
            if (control.frameIntervals.count < 50) failures.add(name + " control frames < 50");
            if (active.runtimeTicks.count < 20) failures.add(name + " active runtime ticks < 20");
            if (control.runtimeTicks.count < 20) failures.add(name + " control runtime ticks < 20");
            if (active.gpu.count < 50) failures.add(name + " active GPU query samples < 50");
            if (control.gpu.count < 50) failures.add(name + " control GPU query samples < 50");
            if (active.submittedVerifiedFrames < active.frameIntervals.count) failures.add(name + " did not verify all timed 512-particle submissions");
        }
        return failures;
    }

    private static List<String> evaluatePerformanceGates() {
        var failures = new java.util.ArrayList<String>();
        for (int i = 0; i < BAND_COUNT; i++) {
            BandStats active = ACTIVE_STATS.bands[i], control = CONTROL_STATS.bands[i];
            String name = BAND_NAMES[i];
            if (active.runtimeTicks.p95Ms() > 6.0) failures.add(name + " active runtime LOCAL_TICK p95 exceeds 6 ms");
            if (active.rendererCpu.p95Ms() > 1.0) failures.add(name + " active AFTER_LEVEL CPU p95 exceeds 1 ms");
            if (active.gpu.p95Ms() > 1.0) failures.add(name + " active AFTER_LEVEL GPU p95 exceeds 1 ms");
            if (active.frameIntervals.p95Ms() > 16.67) failures.add(name + " full active frame p95 exceeds 16.67 ms");
            if (control.runtimeTicks.p95Ms() > 6.0) failures.add(name + " control runtime LOCAL_TICK p95 exceeds 6 ms");
            if (control.rendererCpu.p95Ms() > 1.0) failures.add(name + " control AFTER_LEVEL CPU p95 exceeds 1 ms");
            if (control.gpu.p95Ms() > 1.0) failures.add(name + " control AFTER_LEVEL GPU p95 exceeds 1 ms");
            if (control.frameIntervals.p95Ms() > 10.0) failures.add(name + " stopped-control frame p95 exceeds 10 ms");
        }
        return failures;
    }

    private static boolean hasDroppedSamples(BandStats stats) {
        return stats.frameIntervals.dropped != 0 || stats.rendererCpu.dropped != 0 || stats.runtimeTicks.dropped != 0
                || stats.tickFrameIntervals.dropped != 0 || stats.renderOnlyFrameIntervals.dropped != 0
                || stats.clientTickSpan.dropped != 0 || stats.gpu.dropped != 0 || stats.tickAllocation.dropped != 0
                || stats.renderAllocation.dropped != 0;
    }

    private static Map<String, Object> environment(Minecraft mc) {
        var result = new LinkedHashMap<String, Object>();
        result.put("javaVersion", System.getProperty("java.version", "unknown"));
        result.put("os", System.getProperty("os.name", "unknown"));
        result.put("osVersion", System.getProperty("os.version", "unknown"));
        result.put("processors", Runtime.getRuntime().availableProcessors());
        result.put("glVendor", gl(GL11.GL_VENDOR)); result.put("glRenderer", gl(GL11.GL_RENDERER)); result.put("glVersion", gl(GL11.GL_VERSION));
        result.put("minecraftVersion", "1.21.1"); result.put("framebuffer", List.of(mc.getWindow().getWidth(), mc.getWindow().getHeight()));
        result.put("vsync", mc.options.enableVsync().get()); result.put("framerateLimit", mc.options.framerateLimit().get());
        result.put("focused", mc.isWindowActive()); result.put("cameraType", mc.options.getCameraType().name());
        return result;
    }

    private static String gl(int property) {
        try { return java.util.Objects.requireNonNullElse(org.lwjgl.opengl.GL11.glGetString(property), "unavailable"); }
        catch (Throwable ignored) { return "unavailable"; }
    }

    private static Map<String, Object> lastProfilerReport() {
        var snapshot = VdfRunRenderClient.profiler().snapshot();
        var result = new LinkedHashMap<String, Object>();
        for (var entry : snapshot.timings().entrySet()) {
            var t = entry.getValue();
            result.put(entry.getKey().name(), Map.of("samples", t.samples(), "averageMs", t.averageMs(), "p95Ms", t.p95Ms(), "maxMs", t.maxMs()));
        }
        return result;
    }

    private static int beginGpuQuery(byte owner, byte ageBand) {
        int slot = queryWrite;
        if (queryPending >= QUERY_CAPACITY || QUERY_STATE[slot] != 0) {
            BandStats stats = owner == Mode.ACTIVE.ordinal() ? ACTIVE_STATS.bands[ageBand] : CONTROL_STATS.bands[ageBand];
            stats.missingGpuFrames++;
            return -1;
        }
        try {
            if (QUERY_START[slot] == 0) {
                QUERY_START[slot] = GL15.glGenQueries();
                QUERY_END[slot] = GL15.glGenQueries();
                if (QUERY_START[slot] == 0 || QUERY_END[slot] == 0) throw new IllegalStateException("OpenGL query id zero");
            }
            GL33.glQueryCounter(QUERY_START[slot], GL33.GL_TIMESTAMP);
            QUERY_STATE[slot] = 1;
            QUERY_MODE[slot] = owner;
            QUERY_BAND[slot] = ageBand;
            return slot;
        } catch (Throwable error) {
            fail("GPU timer query start failed: " + error);
            return -1;
        }
    }

    private static void finishGpuQuery(int slot) {
        try {
            GL33.glQueryCounter(QUERY_END[slot], GL33.GL_TIMESTAMP);
            QUERY_STATE[slot] = 2;
            queryWrite = (slot + 1) % QUERY_CAPACITY;
            queryPending++;
        } catch (Throwable error) { fail("GPU timer query end failed: " + error); }
    }

    private static void pollGpuQueries() {
        while (queryPending > 0 && QUERY_STATE[queryRead] == 2) {
            int slot = queryRead;
            try {
                if (GL15.glGetQueryObjecti(QUERY_START[slot], GL15.GL_QUERY_RESULT_AVAILABLE) == 0
                        || GL15.glGetQueryObjecti(QUERY_END[slot], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) return;
                long start = GL33.glGetQueryObjectui64(QUERY_START[slot], GL15.GL_QUERY_RESULT);
                long end = GL33.glGetQueryObjectui64(QUERY_END[slot], GL15.GL_QUERY_RESULT);
                if (end >= start) {
                    ModeStats owner = QUERY_MODE[slot] == Mode.ACTIVE.ordinal() ? ACTIVE_STATS : CONTROL_STATS;
                    owner.bands[QUERY_BAND[slot]].gpu.add(end - start, 0);
                }
                QUERY_STATE[slot] = 0;
                queryRead = (slot + 1) % QUERY_CAPACITY;
                queryPending--;
            } catch (Throwable error) { fail("GPU timer query poll failed: " + error); return; }
        }
    }

    private static long allocatedBytes() {
        if (!allocationSupported || allocationBean == null) return 0;
        return allocationBean.getThreadAllocatedBytes(captureThreadId);
    }

    private static int band(double age) {
        for (int i = 0; i < BAND_COUNT; i++) if (age >= BAND_START[i] && age < BAND_END[i]) return i;
        return -1;
    }

    private static String backendName(dev.archetype.vfx.core.compute.ComputeBackend backend) {
        if (backend == null) return "null";
        try { return backend.backendType().name() + ":" + backend.getClass().getName(); }
        catch (Throwable error) { return "unknown:" + backend.getClass().getName(); }
    }

    private static long percentile(long[] sorted, double q) {
        if (sorted.length == 0) return 0;
        int index = Math.max(0, Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * q) - 1));
        return sorted[index];
    }

    private static long sum(long[] values, int count) {
        long total = 0;
        for (int i = 0; i < count; i++) total += values[i];
        return total;
    }

    private static void write(String name, Object value) throws Exception {
        Files.createDirectories(OUTPUT);
        Files.writeString(OUTPUT.resolve(name), JSON.create().toJson(value));
    }

    private static void fail(String reason) {
        if (failure != null) return;
        failure = reason;
        VdfRunRenderMod.LOGGER.error("FLUID_DROP_PERF NOT VERIFIED: {}", reason);
        mode = Mode.DONE; done = true;
        restoreDetachedCamera(Minecraft.getInstance());
        VdfRuntimeManager.INSTANCE.stopAll();
        try { write("result.json", Map.of("schemaVersion", 1, "success", false, "status", "NOT_VERIFIED", "failure", failure, "session", SESSION)); }
        catch (Exception ignored) {}
        Minecraft.getInstance().stop();
    }

    private static boolean enabled() { return PROBE_ENABLED; }
}
