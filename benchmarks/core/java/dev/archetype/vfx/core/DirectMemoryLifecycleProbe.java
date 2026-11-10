package dev.archetype.vfx.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Measures direct memory across repeated effect lifecycles.
 *
 * <p>The question this answers is narrow and specific: when an effect is spawned, ticked, finished
 * and dropped, does the direct memory it reserved come back? It is <b>not</b> answered by allocating
 * many effects and holding them all alive - that measures capacity, not leakage.
 *
 * <p>Each cycle therefore does four things in order: spawn a bounded batch, tick them to completion,
 * drop every reference, then force a GC and let the reference queue drain. Between cycles it records
 * the direct memory {@code java.nio} reports through {@link BufferPoolMXBean}, which is the JDK's own
 * accounting of {@code DirectByteBuffer} usage.
 *
 * <p>Reading the number is only meaningful if the JVM actually reclaims; a monotonically rising
 * "still held" figure across cycles is evidence of a leak, while a figure that returns to roughly
 * its starting value after each cycle is evidence against one. Either way the decision about
 * memory management should follow the measurement, not precede it.
 *
 * <p>Run with {@code :core:directMemoryProbe}; it is not a test, because the answer depends on GC
 * timing and a flaky assertion would be worse than no assertion.
 */
public final class DirectMemoryLifecycleProbe {

    private static final int CONCURRENT_LIMIT = 32;
    /** Placement is irrelevant to this measurement, so every space collapses to the anchor. */
    private static final CoreEffectInstance.SpaceResolver ANY_SPACE =
            (space, point, anchor, time) -> anchor.add(point);
    private static final int CYCLES = 8;

    private DirectMemoryLifecycleProbe() {}

    public static void main(String[] args) throws Exception {
        Path assetRoot = Path.of("src/next/resources/assets/vdfrunrender/vdf");
        // Two profiles: a mesh effect (allocates the buffer pair) and a particle effect (none).
        String meshJson = Files.readString(assetRoot.resolve("test/mesh_cloth.vdf.json"));
        String particleJson = Files.readString(assetRoot.resolve("audit/hollow_purple_blast.vdf.json"));

        BufferPoolMXBean direct = directPool();
        if (direct == null) {
            System.out.println("DIRECT-POOL-UNAVAILABLE: this JVM exposes no java.nio buffer pool");
            return;
        }

        System.out.printf("cycles=%d concurrentLimit=%d%n", CYCLES, CONCURRENT_LIMIT);
        System.out.printf("%-6s %-10s %-14s %-14s %-14s%n",
                "cycle", "profile", "heldBefore", "peakDuring", "heldAfter");

        long[] meshHeld = new long[CYCLES];
        long[] particleHeld = new long[CYCLES];
        for (int cycle = 0; cycle < CYCLES; cycle++) {
            meshHeld[cycle] = runCycle(meshJson, "mesh", direct);
            particleHeld[cycle] = runCycle(particleJson, "particle", direct);
        }

        report("mesh (allocates the buffer pair)", meshHeld);
        report("particle (no mesh buffer)", particleHeld);
    }

    /**
     * One lifecycle: spawn, tick, drop, collect. Returns the direct memory still held afterwards.
     */
    private static long runCycle(String json, String label, BufferPoolMXBean direct) throws Exception {
        long before = direct.getMemoryUsed();
        long peak = before;

        List<JsonObject> unused = new ArrayList<>();
        List<CoreEffectInstance> live = new ArrayList<>();
        for (int i = 0; i < CONCURRENT_LIMIT; i++) {
            // Parse fresh each time so the definition is not shared between cycles.
            var definition = VdfLoader.load(json);
            // LOCAL paths are common in shipped assets; the probe cares about memory, not placement,
            // so any resolver that returns a finite point is enough.
            live.add(CoreEffectInstance.start(definition, Model.Vec3.ZERO, ANY_SPACE));
            peak = Math.max(peak, direct.getMemoryUsed());
        }
        for (var effect : live) {
            for (int tick = 0; tick < 20; tick++) effect.advance(0.05);
            effect.stop();
            peak = Math.max(peak, direct.getMemoryUsed());
        }
        // Drop every reference, then give the collector and the Cleaner queue a chance to run.
        live.clear();
        unused.clear();
        long after = collectAndMeasure(direct);

        System.out.printf("%-6s %-10s %-14d %-14d %-14d%n", "cycle", label, before, peak, after);
        return after;
    }

    /**
     * Forces collection and lets reference processing finish before reading the counter.
     *
     * <p>The delay matters: a Cleaner runs on its own thread after the reference is enqueued, so
     * reading immediately would report memory that is about to be freed as if it were held. A short
     * spin is enough here and keeps the probe dependency-free.
     */
    private static long collectAndMeasure(BufferPoolMXBean direct) throws InterruptedException {
        for (int attempt = 0; attempt < 4; attempt++) {
            System.gc();
            Thread.sleep(50);
        }
        return direct.getMemoryUsed();
    }

    private static void report(String label, long[] held) {
        long first = held[0];
        long last = held[held.length - 1];
        long max = 0;
        for (long value : held) max = Math.max(max, value);
        System.out.printf("%n%s%n", label);
        System.out.printf("  held after each cycle: %s%n", java.util.Arrays.toString(held));
        System.out.printf("  first=%d last=%d peak=%d delta=%d%n", first, last, max, last - first);
        if (last > first + 1024 * 1024) {
            System.out.println("  VERDICT: held memory grew by more than 1 MiB across cycles -"
                    + " investigate before concluding anything");
        } else {
            System.out.println("  VERDICT: held memory returned to its starting level - no leak"
                    + " demonstrated for this lifecycle");
        }
    }

    private static BufferPoolMXBean directPool() {
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) return pool;
        }
        return null;
    }
}
