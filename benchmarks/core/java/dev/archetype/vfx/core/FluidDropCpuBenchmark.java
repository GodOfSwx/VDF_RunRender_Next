package dev.archetype.vfx.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.compute.*;
import dev.archetype.vfx.core.Model.*;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

/**
 * Opt-in whole-playback CPU benchmark for the authored fluid_drop audit asset.
 *
 * <p>The process is intentionally one independent sample of the suite. Use the
 * tools/run-fluid-drop-cpu-benchmark.py launcher for the required independent
 * process runs and aggregate report. It does not assert a timing threshold:
 * the baseline is expected to miss the 5 ms target.</p>
 */
public final class FluidDropCpuBenchmark {
    private static final double TICK_SECONDS = 0.05;
    // Four lifecycles keep a one-off String/byte[] allocation seen after 400 warmup ticks out of measured steady-age bands.
    // Its size histogram matches what unresolved class string constants predict, but the JFR stack is too coarse to prove that cause;
    // allocation bytes are never subtracted or waived from measured samples.
    private static final int WARMUP_LIFECYCLES = 4;
    private static final int MEASURED_LIFECYCLES = 3;
    private static final int TICKS_PER_LIFECYCLE = 200;
    private static final int MINIMUM_BAND_SAMPLES = 100;
    private static final String COMPONENT_ID = "fluid_emitter";
    private static final String ASSET_RELATIVE_PATH =
            "src/next/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json";
    private static final String BENCHMARK_CLASS = "dev.archetype.vfx.core.FluidDropCpuBenchmark";
    private static final double[][] AGE_BANDS = {{0.25, 2.0}, {2.0, 6.0}, {6.0, 9.5}};
    private static final String[] AGE_BAND_NAMES = {"early_0.25_2.0", "middle_2.0_6.0", "late_6.0_9.5"};
    private static final double[] HASH_AGES = {0.5, 2.0, 6.0, 9.0, 9.5};
    private static volatile double sink;

    private FluidDropCpuBenchmark() { }

    public static void main(String[] args) {
        try {
            if (args.length != 0) throw new IllegalArgumentException("This task does not accept positional arguments");
            run();
        } catch (Throwable failure) {
            System.err.println("FLUID_DROP_BENCHMARK_INVALID: " + failure.getMessage());
            failure.printStackTrace(System.err);
            System.exit(2);
        }
    }

    private static void run() throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path asset = root.resolve(ASSET_RELATIVE_PATH).normalize();
        require(asset.startsWith(root) && Files.isRegularFile(asset), "Missing authored benchmark asset: " + asset);
        Path output = Path.of(requiredProperty("fluidDropOutput")).toAbsolutePath().normalize();
        String mode = System.getProperty("fluidDropMode", "candidate");
        require(mode.equals("baseline") || mode.equals("candidate"), "fluidDropMode must be baseline or candidate");
        int runIndex = intProperty("fluidDropRunIndex", 1);
        require(runIndex >= 1 && runIndex <= 3, "fluidDropRunIndex must be within [1,3]");
        int minimumBandSamples = intProperty("fluidDropMinimumBandSamples", MINIMUM_BAND_SAMPLES);
        require(minimumBandSamples >= MINIMUM_BAND_SAMPLES,
                "At least " + MINIMUM_BAND_SAMPLES + " samples per age band are required");

        URI coreOrigin = classOrigin(CoreEffectInstance.class);
        URI backendOrigin = classOrigin(CpuFallbackComputeBackend.class);
        String requestedCoreClasses = System.getProperty("fluidDropCoreClasses", "").trim();
        if (mode.equals("baseline")) {
            require(!requestedCoreClasses.isEmpty(), "Baseline mode requires fluidDropCoreClasses");
            Path expected = Path.of(requestedCoreClasses).toAbsolutePath().normalize();
            require(Files.isDirectory(expected), "Baseline Core classes directory is missing: " + expected);
            require(Path.of(coreOrigin).toAbsolutePath().normalize().equals(expected),
                    "Baseline classpath precedence failed; Core loaded from " + coreOrigin + " instead of " + expected);
            require(Path.of(backendOrigin).toAbsolutePath().normalize().equals(expected),
                    "Baseline backend classpath precedence failed; CPU backend loaded from " + backendOrigin + " instead of " + expected);
        }

        String assetText = Files.readString(asset, StandardCharsets.UTF_8);
        Definition definition = VdfLoader.load(assetText);
        Component emitter = definition.components().get(COMPONENT_ID);
        validateWorkload(definition, emitter, assetText);
        SphFluidSpec fluid = emitter.emission().particleSimulation().fluid();
        ComputeRegistry.resetToCpu();
        require(ComputeRegistry.getActiveBackendType() == ComputeBackend.BackendType.CPU,
                "The whole-playback benchmark must use the CPU backend");

        AllocationMeter allocationMeter = AllocationMeter.create();
        warmup(definition);
        allocationMeter.enableAfterWarmup();
        allocationMeter.warmCounterPath();
        long heapUsedBefore = usedHeapBytes();

        int measuredCapacity = MEASURED_LIFECYCLES * TICKS_PER_LIFECYCLE;
        int[] lifecycleSamples = new int[measuredCapacity];
        int[] tickSamples = new int[measuredCapacity];
        int[] liveSamples = new int[measuredCapacity];
        int[] bandSamples = new int[measuredCapacity];
        double[] ageSamples = new double[measuredCapacity];
        long[] advanceSamples = new long[measuredCapacity];
        long[] snapshotSamples = new long[measuredCapacity];
        long[] advanceAllocationSamples = new long[measuredCapacity];
        long[] snapshotAllocationSamples = new long[measuredCapacity];
        int measuredTicks = 0;
        int measuredActiveTicks = 0;
        int minimumLive = Integer.MAX_VALUE;
        int maximumLive = 0;
        for (int lifecycle = 0; lifecycle < MEASURED_LIFECYCLES; lifecycle++) {
            CoreEffectInstance instance = newInstance(definition);
            CoreEffectInstance.ParticleFrameBuffer frame = instance.newParticleFrameBuffer();
            for (int tick = 0; tick < TICKS_PER_LIFECYCLE; tick++) {
                long allocatedBefore = allocationMeter.allocatedBytes();
                long start = System.nanoTime();
                instance.advance(TICK_SECONDS);
                long advanceNanos = System.nanoTime() - start;
                long allocatedAfter = allocationMeter.allocatedBytes();

                long snapshotAllocatedBefore = allocationMeter.allocatedBytes();
                long snapshotStart = System.nanoTime();
                instance.snapshotParticlesInto(frame);
                long snapshotNanos = System.nanoTime() - snapshotStart;
                long snapshotAllocatedAfter = allocationMeter.allocatedBytes();

                double age = instance.effectTimeSeconds();
                int band = ageBand(age);
                int liveCount = frame.count;
                minimumLive = Math.min(minimumLive, liveCount);
                maximumLive = Math.max(maximumLive, liveCount);
                if (band >= 0) {
                    if (liveCount != 512) {
                        throw new IllegalStateException("Measured age-band tick lost authored particles: lifecycle=" + lifecycle
                                + ", tick=" + tick + ", age=" + age + ", live=" + liveCount);
                    }
                }
                if (liveCount > 0) measuredActiveTicks++;
                require(advanceNanos > 0 && snapshotNanos > 0, "A measured timing sample is missing");
                lifecycleSamples[measuredTicks] = lifecycle;
                tickSamples[measuredTicks] = tick;
                ageSamples[measuredTicks] = age;
                bandSamples[measuredTicks] = band;
                liveSamples[measuredTicks] = liveCount;
                advanceSamples[measuredTicks] = advanceNanos;
                snapshotSamples[measuredTicks] = snapshotNanos;
                advanceAllocationSamples[measuredTicks] = allocatedAfter - allocatedBefore;
                snapshotAllocationSamples[measuredTicks] = snapshotAllocatedAfter - snapshotAllocatedBefore;
                measuredTicks++;
                sink = age + liveCount + advanceNanos + snapshotNanos;
            }
        }

        require(measuredTicks >= 500, "Fewer than 500 measured ticks: " + measuredTicks);
        require(measuredActiveTicks >= 500, "Fewer than 500 measured ticks contained live particles: " + measuredActiveTicks);
        JsonArray samples = serializeSamples(measuredTicks, lifecycleSamples, tickSamples, ageSamples,
                bandSamples, liveSamples, advanceSamples, snapshotSamples,
                advanceAllocationSamples, snapshotAllocationSamples);
        JsonObject bands = summarizeBands(samples, minimumBandSamples);
        long heapUsedAfter = usedHeapBytes();
        JsonObject diagnostic = collectDiagnostics(definition);
        JsonObject report = buildReport(root, asset, assetText, coreOrigin, backendOrigin, mode, runIndex, minimumBandSamples,
                samples, bands, diagnostic, allocationMeter, measuredTicks, measuredActiveTicks, minimumLive, maximumLive,
                heapUsedBefore, heapUsedAfter, fluid);
        boolean performancePass = true;
        for (String bandName : AGE_BAND_NAMES) {
            JsonObject band = bands.getAsJsonObject(bandName);
            if (band.getAsJsonObject("advance").get("p95Ms").getAsDouble() > 5.0
                    || !band.get("advanceExactZeroAllocation").getAsBoolean()) performancePass = false;
        }
        report.addProperty("runBudgetStatus", performancePass ? "PASS" : "FAIL");
        Files.createDirectories(output.getParent());
        writeAtomically(output, report);
        System.out.printf(Locale.ROOT,
                "FLUID_DROP_BENCHMARK_VALID mode=%s run=%d output=%s ticks=%d earlyP95=%.3fms middleP95=%.3fms lateP95=%.3fms allocationAdvanceMax=%dB%n",
                mode, runIndex, output, measuredTicks,
                bands.getAsJsonObject(AGE_BAND_NAMES[0]).getAsJsonObject("advance").get("p95Ms").getAsDouble(),
                bands.getAsJsonObject(AGE_BAND_NAMES[1]).getAsJsonObject("advance").get("p95Ms").getAsDouble(),
                bands.getAsJsonObject(AGE_BAND_NAMES[2]).getAsJsonObject("advance").get("p95Ms").getAsDouble(),
                bands.getAsJsonObject("all_measured").getAsJsonObject("advanceAllocationBytes").get("max").getAsLong());
        if (mode.equals("candidate") && !performancePass) System.exit(1);
    }

    private static CoreEffectInstance newInstance(Definition definition) {
        CoreEffectInstance instance = CoreEffectInstance.start(definition, Vec3.ZERO, IDENTITY_LOCAL_RESOLVER);
        require(instance.particleRandomSeed() == 0, "Instance random seed must remain zero with the authored motion seed fixed at 1024");
        return instance;
    }

    private static final CoreEffectInstance.BufferedSpaceResolver IDENTITY_LOCAL_RESOLVER =
            (space, point, anchorX, anchorY, anchorZ, effectTime) -> {
                if (space != Space.WORLD) {
                    point[0] += anchorX;
                    point[1] += anchorY;
                    point[2] += anchorZ;
                }
            };

    private static void warmup(Definition definition) {
        ComputeRegistry.resetToCpu();
        for (int lifecycle = 0; lifecycle < WARMUP_LIFECYCLES; lifecycle++) {
            CoreEffectInstance instance = newInstance(definition);
            CoreEffectInstance.ParticleFrameBuffer frame = instance.newParticleFrameBuffer();
            for (int tick = 0; tick < TICKS_PER_LIFECYCLE; tick++) {
                instance.advance(TICK_SECONDS);
                instance.snapshotParticlesInto(frame);
                sink = instance.effectTimeSeconds() + frame.count;
            }
        }
    }

    private static JsonObject collectDiagnostics(Definition definition) {
        CountingCpuBackend counter = new CountingCpuBackend();
        ComputeRegistry.resetToCpu();
        ComputeRegistry.register(counter);
        JsonArray paritySamples = new JsonArray();
        try {
            CoreEffectInstance instance = newInstance(definition);
            CoreEffectInstance.ParticleFrameBuffer frame = instance.newParticleFrameBuffer();
            for (int tick = 0; tick < TICKS_PER_LIFECYCLE; tick++) {
                instance.advance(TICK_SECONDS);
                instance.snapshotParticlesInto(frame);
                double age = instance.effectTimeSeconds();
                if (isHashAge(age)) {
                    if (frame.count != 512) throw new IllegalStateException("Selected-age diagnostic state lost particles at " + age);
                    JsonObject row = new JsonObject();
                    row.addProperty("ageSeconds", age);
                    row.addProperty("liveParticles", frame.count);
                    row.addProperty("particleStateSha256", hashParticleFrame(frame));
                    paritySamples.add(row);
                }
            }
        } finally {
            ComputeRegistry.resetToCpu();
        }
        require(counter.fluidCalls > 0 && counter.substeps > 0, "Diagnostic pass did not observe fluid dispatches");
        JsonObject result = new JsonObject();
        result.addProperty("separateUntimedDiagnosticPass", true);
        result.addProperty("backend", counter.name());
        result.addProperty("fluidDispatchCalls", counter.fluidCalls);
        result.addProperty("totalSubsteps", counter.substeps);
        result.addProperty("minSubstepsPerDispatch", counter.minSubsteps);
        result.addProperty("maxSubstepsPerDispatch", counter.maxSubsteps);
        result.addProperty("minParticleCountPerDispatch", counter.minParticleCount);
        result.addProperty("maxParticleCountPerDispatch", counter.maxParticleCount);
        require(paritySamples.size() == HASH_AGES.length, "Diagnostic pass did not collect every selected-age state hash");
        result.add("paritySamples", paritySamples);
        JsonObject pairs = new JsonObject();
        pairs.addProperty("status", "NOT_INSTRUMENTED");
        pairs.addProperty("reason", "CpuFallbackComputeBackend exposes no exact pair-check or accepted-pair counters; timing is not inferred from pair estimates.");
        result.add("pairAccounting", pairs);
        return result;
    }

    private static JsonArray serializeSamples(int count, int[] lifecycles, int[] ticks, double[] ages,
                                              int[] ageBands, int[] live, long[] advance, long[] snapshot,
                                              long[] advanceAllocation, long[] snapshotAllocation) {
        JsonArray result = new JsonArray();
        for (int i = 0; i < count; i++) {
            JsonObject sample = new JsonObject();
            sample.addProperty("lifecycle", lifecycles[i]);
            sample.addProperty("tick", ticks[i]);
            sample.addProperty("ageSeconds", ages[i]);
            sample.addProperty("ageBand", ageBands[i] < 0 ? "outside" : AGE_BAND_NAMES[ageBands[i]]);
            sample.addProperty("liveParticles", live[i]);
            sample.addProperty("advanceNanos", advance[i]);
            sample.addProperty("snapshotNanos", snapshot[i]);
            sample.addProperty("advanceAllocatedBytes", advanceAllocation[i]);
            sample.addProperty("snapshotAllocatedBytes", snapshotAllocation[i]);
            result.add(sample);
        }
        return result;
    }

    private static boolean isHashAge(double age) {
        for (double target : HASH_AGES) if (Math.abs(age - target) <= 1e-8) return true;
        return false;
    }

    private static String hashParticleFrame(CoreEffectInstance.ParticleFrameBuffer frame) {
        MessageDigest digest = digest();
        for (int row = 0; row < frame.count; row++) {
            updateDigest(digest, frame.spawnIndices[row]);
            updateDigest(digest, frame.phaseVisits[row]);
            updateDigest(digest, Double.doubleToRawLongBits(frame.age[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.lifetime[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.x[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.y[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.z[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.velocityX[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.velocityY[row]));
            updateDigest(digest, Double.doubleToRawLongBits(frame.velocityZ[row]));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void updateDigest(MessageDigest digest, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) digest.update((byte) (value >>> shift));
    }

    private static final class CountingCpuBackend implements ComputeBackend {
        private int fluidCalls;
        private long substeps;
        private int minSubsteps = Integer.MAX_VALUE;
        private int maxSubsteps;
        private int minParticleCount = Integer.MAX_VALUE;
        private int maxParticleCount;

        @Override public BackendType backendType() { return BackendType.CPU; }
        @Override public String name() { return "CPU reference (diagnostic wrapper)"; }
        @Override public boolean isAvailable() { return true; }
        @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int steps, float gravityY) {
            return CpuFallbackComputeBackend.INSTANCE.stepCloth(layout, dt, steps, gravityY);
        }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int steps, float h,
                                           float rho, float mass, float viscosity) {
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, dt, steps, h, rho, mass, viscosity);
        }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int steps, SphFluidSpec spec) {
            fluidCalls++;
            substeps += steps;
            minSubsteps = Math.min(minSubsteps, steps);
            maxSubsteps = Math.max(maxSubsteps, steps);
            minParticleCount = Math.min(minParticleCount, layout.particleCount);
            maxParticleCount = Math.max(maxParticleCount, layout.particleCount);
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, dt, steps, spec);
        }
        @Override public boolean stepParticles(ParticleComputeLayout layout, float dt) {
            return CpuFallbackComputeBackend.INSTANCE.stepParticles(layout, dt);
        }
    }

    private static JsonObject buildReport(Path root, Path asset, String assetText, URI coreOrigin,
                                          URI backendOrigin, String mode, int runIndex, int minimumBandSamples,
                                          JsonArray samples, JsonObject bands, JsonObject diagnostic,
                                          AllocationMeter allocationMeter, int measuredTicks, int measuredActiveTicks,
                                          int minimumLive, int maximumLive, long heapUsedBefore,
                                          long heapUsedAfter, SphFluidSpec fluid) throws IOException {
        JsonObject report = new JsonObject();
        report.addProperty("formatVersion", 1);
        report.addProperty("suite", "fluid_drop_core_whole_playback");
        report.addProperty("mode", mode);
        report.addProperty("runIndex", runIndex);
        report.addProperty("runId", mode + "-" + runIndex + "-" + Instant.now());
        report.addProperty("valid", true);
        report.addProperty("performanceBudgetMs", 5.0);
        report.addProperty("performanceBudgetMeaning", "p95 CoreEffectInstance.advance(0.05) must be <= 5 ms in every age band and each independent process run; baseline failure is an expected result, not an invalid measurement.");
        report.addProperty("minimumSamplesPerAgeBand", minimumBandSamples);
        report.addProperty("warmupLifecycles", WARMUP_LIFECYCLES);
        report.addProperty("warmupTicks", WARMUP_LIFECYCLES * TICKS_PER_LIFECYCLE);
        report.addProperty("measuredLifecycles", MEASURED_LIFECYCLES);
        report.addProperty("measuredTicks", measuredTicks);
        report.addProperty("measuredActiveTicks", measuredActiveTicks);
        report.addProperty("tickSeconds", TICK_SECONDS);
        report.addProperty("minimumLiveParticles", minimumLive);
        report.addProperty("maximumLiveParticles", maximumLive);
        report.addProperty("authoredSeed", 1024);
        report.addProperty("authoredBurstCount", 512);
        report.addProperty("authoredCapacity", 512);
        report.addProperty("authoredParticleLifetimeSeconds", 10.0);
        report.addProperty("instanceRandomSeed", 0);
        report.addProperty("assetPath", root.relativize(asset).toString().replace('\\', '/'));
        report.addProperty("assetId", "vdfrunrender:audit/fluid_drop");
        report.addProperty("assetSha256", sha256(asset));
        report.addProperty("assetTextSha256", sha256(assetText.getBytes(StandardCharsets.UTF_8)));
        Path baselineOriginalBackend = root.resolve(".tmp/fluid-drop-repair/baseline/CpuFallbackComputeBackend.java");
        report.addProperty("baselineOriginalBackendSourceSha256",
                Files.isRegularFile(baselineOriginalBackend) ? sha256(baselineOriginalBackend) : "NOT_PRESENT");
        Path captureManifest = root.resolve(".tmp/fluid-drop-repair/baseline/manifest.json");
        report.addProperty("baselineCaptureManifestSha256",
                Files.isRegularFile(captureManifest) ? sha256(captureManifest) : "NOT_PRESENT");
        report.addProperty("coreClassOrigin", coreOrigin.toString());
        report.addProperty("cpuBackendClassOrigin", backendOrigin.toString());
        report.addProperty("coreClassTreeSha256", sha256ClassOrigin(coreOrigin));
        Path coreSrc = Files.isDirectory(root.resolve("src/core/java")) ? root.resolve("src/core/java") : root.resolve("core/src/main/java");
        report.addProperty("coreProductionSourceTreeSha256", sha256Tree(coreSrc, ".java"));
        Path benchSrc = Files.isRegularFile(root.resolve("benchmarks/core/java/dev/archetype/vfx/core/FluidDropCpuBenchmark.java"))
                ? root.resolve("benchmarks/core/java/dev/archetype/vfx/core/FluidDropCpuBenchmark.java")
                : Path.of("core/src/test/java/dev/archetype/vfx/core/FluidDropCpuBenchmark.java");
        report.addProperty("benchmarkSourceSha256", sha256(benchSrc));
        Path coreJar = root.resolve("core/build/libs/archetype-vfx-core.jar");
        report.addProperty("coreJarPath", root.relativize(coreJar).toString().replace('\\', '/'));
        report.addProperty("coreJarSha256", Files.isRegularFile(coreJar) ? sha256(coreJar) : "NOT_PRESENT");
        JsonObject environment = environment();
        if (Files.isRegularFile(captureManifest)) {
            JsonObject capture = JsonParser.parseString(Files.readString(captureManifest, StandardCharsets.UTF_8)).getAsJsonObject();
            if (capture.has("processor")) environment.addProperty("cpuModel", capture.get("processor").getAsString());
            if (capture.has("powerScheme")) environment.addProperty("powerMode", capture.get("powerScheme").getAsString());
            environment.addProperty("baselineCaptureManifest", root.relativize(captureManifest).toString().replace('\\', '/'));
        }
        report.add("environment", environment);
        JsonObject workload = new JsonObject();
        workload.addProperty("simulationBackend", "CPU");
        workload.addProperty("smoothingRadius", fluid.smoothingRadius());
        workload.addProperty("particleMass", fluid.particleMass());
        workload.addProperty("restDensity", fluid.restDensity());
        workload.addProperty("stiffness", fluid.stiffness());
        workload.addProperty("viscosity", fluid.viscosity());
        workload.addProperty("maxStepSeconds", fluid.maxStepSeconds());
        workload.addProperty("solver", fluid.solver().name());
        workload.addProperty("iterations", fluid.iterations());
        workload.addProperty("profilerEnabled", false);
        workload.addProperty("jfrEnabled", false);
        workload.addProperty("renderingIncluded", false);
        report.add("workload", workload);
        JsonObject memory = new JsonObject();
        memory.addProperty("usedHeapBytesBeforeMeasuredRuns", heapUsedBefore);
        memory.addProperty("usedHeapBytesAfterMeasuredRuns", heapUsedAfter);
        memory.addProperty("maxHeapBytes", Runtime.getRuntime().maxMemory());
        report.add("memory", memory);
        report.add("allocationMeasurement", allocationMeter.toJson());
        report.add("ageBands", bands);
        report.add("diagnosticPass", diagnostic);
        report.add("samples", samples);
        report.add("paritySamples", diagnostic.getAsJsonArray("paritySamples").deepCopy());
        return report;
    }

    private static JsonObject environment() {
        JsonObject result = new JsonObject();
        result.addProperty("timestampUtc", Instant.now().toString());
        result.addProperty("javaVersion", System.getProperty("java.version", "UNKNOWN"));
        result.addProperty("javaVendor", System.getProperty("java.vendor", "UNKNOWN"));
        result.addProperty("jvmName", System.getProperty("java.vm.name", "UNKNOWN"));
        result.addProperty("jvmArguments", String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments()));
        result.addProperty("osName", System.getProperty("os.name", "UNKNOWN"));
        result.addProperty("osVersion", System.getProperty("os.version", "UNKNOWN"));
        result.addProperty("osArch", System.getProperty("os.arch", "UNKNOWN"));
        result.addProperty("availableProcessors", Runtime.getRuntime().availableProcessors());
        result.addProperty("cpuModel", System.getenv().getOrDefault("PROCESSOR_IDENTIFIER", "NOT_CAPTURED"));
        result.addProperty("gpuModel", "NOT_CAPTURED");
        result.addProperty("gpuDriver", "NOT_CAPTURED");
        result.addProperty("powerMode", "NOT_CAPTURED");
        return result;
    }

    private static JsonObject summarizeBands(JsonArray samples, int minimumBandSamples) {
        JsonObject result = new JsonObject();
        List<JsonObject> all = new ArrayList<>(samples.size());
        for (var element : samples) all.add(element.getAsJsonObject());
        result.add("all_measured", summarize(all, "all_measured"));
        for (int band = 0; band < AGE_BAND_NAMES.length; band++) {
            String bandName = AGE_BAND_NAMES[band];
            List<JsonObject> selected = all.stream()
                    .filter(sample -> bandName.equals(sample.get("ageBand").getAsString()))
                    .toList();
            require(selected.size() >= minimumBandSamples,
                    "Age band " + AGE_BAND_NAMES[band] + " has only " + selected.size()
                            + " samples; need " + minimumBandSamples);
            for (JsonObject sample : selected) {
                require(sample.get("liveParticles").getAsInt() == 512,
                        "Age-band sample does not preserve all 512 live particles");
                double age = sample.get("ageSeconds").getAsDouble();
                require(age >= AGE_BANDS[band][0] - 1e-9 && age <= AGE_BANDS[band][1] + 1e-9,
                        "Age-band assignment is outside its declared interval: " + age);
            }
            result.add(AGE_BAND_NAMES[band], summarize(selected, AGE_BAND_NAMES[band]));
        }
        return result;
    }

    private static JsonObject summarize(List<JsonObject> selected, String name) {
        require(!selected.isEmpty(), "No samples for " + name);
        long[] advance = new long[selected.size()];
        long[] snapshot = new long[selected.size()];
        long[] advanceAllocation = new long[selected.size()];
        long[] snapshotAllocation = new long[selected.size()];
        for (int i = 0; i < selected.size(); i++) {
            JsonObject row = selected.get(i);
            advance[i] = row.get("advanceNanos").getAsLong();
            snapshot[i] = row.get("snapshotNanos").getAsLong();
            advanceAllocation[i] = row.get("advanceAllocatedBytes").getAsLong();
            snapshotAllocation[i] = row.get("snapshotAllocatedBytes").getAsLong();
        }
        JsonObject result = new JsonObject();
        result.addProperty("name", name);
        result.addProperty("sampleCount", selected.size());
        result.add("advance", timingStats(advance));
        result.add("snapshot", timingStats(snapshot));
        result.add("advanceAllocationBytes", allocationStats(advanceAllocation));
        result.add("snapshotAllocationBytes", allocationStats(snapshotAllocation));
        result.addProperty("advanceExactZeroAllocation", Arrays.stream(advanceAllocation).allMatch(value -> value == 0));
        result.addProperty("snapshotExactZeroAllocation", Arrays.stream(snapshotAllocation).allMatch(value -> value == 0));
        return result;
    }

    private static JsonObject timingStats(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        JsonObject result = new JsonObject();
        result.addProperty("p50Ms", percentile(sorted, 0.50) / 1_000_000.0);
        result.addProperty("p95Ms", percentile(sorted, 0.95) / 1_000_000.0);
        result.addProperty("maxMs", sorted[sorted.length - 1] / 1_000_000.0);
        result.addProperty("minMs", sorted[0] / 1_000_000.0);
        return result;
    }

    private static JsonObject allocationStats(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        JsonObject result = new JsonObject();
        result.addProperty("p50", percentile(sorted, 0.50));
        result.addProperty("p95", percentile(sorted, 0.95));
        result.addProperty("max", sorted[sorted.length - 1]);
        result.addProperty("min", sorted[0]);
        result.addProperty("zeroSampleCount", Arrays.stream(values).filter(value -> value == 0).count());
        return result;
    }

    private static long percentile(long[] sorted, double fraction) {
        int index = Math.max(0, (int) Math.ceil(fraction * sorted.length) - 1);
        return sorted[index];
    }

    private static int ageBand(double age) {
        for (int i = 0; i < AGE_BANDS.length; i++) {
            boolean last = i == AGE_BANDS.length - 1;
            if (age >= AGE_BANDS[i][0] - 1e-9 && (last ? age <= AGE_BANDS[i][1] + 1e-9 : age < AGE_BANDS[i][1] - 1e-9)) return i;
        }
        return -1;
    }

    private static void validateWorkload(Definition definition, Component emitter, String assetText) {
        require("vdfrunrender:audit/fluid_drop".equals(definition.id()), "Unexpected benchmark definition id: " + definition.id());
        require(emitter != null && emitter.emission() != null, "Missing authored fluid emitter component");
        var simulation = emitter.emission().particleSimulation();
        require(simulation != null && simulation.fluid() != null, "The authored emitter must keep fluid simulation enabled");
        require(emitter.emission().burstCount() == 512, "The authored burst count must remain 512");
        require(emitter.emission().motion() != null && emitter.emission().motion().seed() == 1024,
                "The authored spawn seed must remain 1024");
        require(simulation.capacity() == 512, "The authored particle capacity must remain 512");
        require(simulation.particleLifetimeSeconds() == 10.0, "The authored particle lifetime must remain 10 seconds");
        SphFluidSpec fluid = simulation.fluid();
        require(fluid.smoothingRadius() == 0.35 && fluid.particleMass() == 0.02
                        && fluid.restDensity() == 1000.0 && fluid.stiffness() == 4.0
                        && fluid.viscosity() == 0.1 && fluid.maxStepSeconds() == 0.005
                        && fluid.solver() == SphFluidSpec.Solver.WCSPH && fluid.iterations() == 2,
                "Authored fluid parameters changed; refusing to benchmark a different workload");
        require(assetText.contains("\"burst_count\": 512") && assetText.contains("\"seed\": 1024"),
                "Asset source text does not contain the expected authored workload");
    }

    private static URI classOrigin(Class<?> type) {
        try {
            var location = type.getProtectionDomain().getCodeSource().getLocation().toURI();
            return location;
        } catch (Exception failure) {
            throw new IllegalStateException("Could not resolve effective Core class origin", failure);
        }
    }

    private static String sha256ClassOrigin(URI origin) throws IOException {
        Path path = Path.of(origin);
        if (Files.isDirectory(path)) return sha256Tree(path, ".class");
        return Files.isRegularFile(path) ? sha256(path) : "NOT_AVAILABLE";
    }

    private static String sha256Tree(Path directory, String suffix) throws IOException {
        require(Files.isDirectory(directory), "Missing hash input directory: " + directory);
        MessageDigest digest = digest();
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.filter(Files::isRegularFile).filter(file -> file.toString().endsWith(suffix))
                    .sorted(Comparator.comparing(value -> directory.relativize(value).toString())).toList()) {
                byte[] name = directory.relativize(path).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8);
                digest.update(name);
                digest.update((byte) 0);
                digest.update(Files.readAllBytes(path));
                digest.update((byte) 0xff);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String sha256(Path file) throws IOException {
        require(Files.isRegularFile(file), "Missing hash input file: " + file);
        return sha256(Files.readAllBytes(file));
    }

    private static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static long usedHeapBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static void writeAtomically(Path output, JsonObject report) throws IOException {
        Path temporary = output.resolveSibling(output.getFileName() + ".tmp");
        Files.writeString(temporary, report.toString() + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        try {
            Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name, "").trim();
        require(!value.isEmpty(), "Required system property is missing: " + name);
        return value;
    }

    private static int intProperty(String name, int fallback) {
        String value = System.getProperty(name, "").trim();
        return value.isEmpty() ? fallback : Integer.parseInt(value);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class AllocationMeter {
        private final com.sun.management.ThreadMXBean bean;
        private final long threadId;
        private boolean enabled;

        private AllocationMeter(com.sun.management.ThreadMXBean bean, long threadId) {
            this.bean = bean;
            this.threadId = threadId;
        }

        static AllocationMeter create() {
            java.lang.management.ThreadMXBean generic = ManagementFactory.getThreadMXBean();
            require(generic instanceof com.sun.management.ThreadMXBean,
                    "Exact Java allocation measurement is unsupported by this JVM");
            var bean = (com.sun.management.ThreadMXBean) generic;
            require(bean.isThreadAllocatedMemorySupported(), "Thread allocation measurement is unsupported by this JVM");
            if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
            long id = Thread.currentThread().threadId();
            require(bean.getThreadAllocatedBytes(id) >= 0, "Thread allocation counter returned an invalid value");
            return new AllocationMeter(bean, id);
        }

        void enableAfterWarmup() {
            require(!enabled, "Allocation measurement was already enabled");
            enabled = true;
        }

        void warmCounterPath() {
            require(enabled, "Allocation measurement must be enabled after warmup");
            for (int i = 0; i < 8; i++) {
                long value = bean.getThreadAllocatedBytes(threadId);
                require(value >= 0, "Thread allocation counter returned an invalid value during calibration");
            }
        }

        long allocatedBytes() {
            require(enabled, "Allocation measurement was read before warmup completed");
            long value = bean.getThreadAllocatedBytes(threadId);
            require(value >= 0, "Thread allocation counter returned an invalid value");
            return value;
        }

        JsonObject toJson() {
            JsonObject result = new JsonObject();
            result.addProperty("supported", true);
            result.addProperty("measurement", "com.sun.management.ThreadMXBean.getThreadAllocatedBytes");
            result.addProperty("enabledAfterWarmup", true);
            result.addProperty("advanceAndSnapshotMeasuredSeparately", true);
            return result;
        }
    }
}
