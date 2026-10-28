package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ParticleFrameIndex;
import dev.archetype.vfx.core.ParticleRenderBuffer;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Steady-state allocation regression for {@link VdfInstance#prepare()}.
 *
 * <p>Scope: {@code prepare()} as a whole — {@code CoreFrameInterpolator.prepare}, both
 * particle-index rebuilds and the revision bump. Measured on a warmed-up, already
 * populated fixture with a fixed component capacity; this is NOT a claim that the whole
 * tick or render path is allocation free, and it does not cover capacity growth,
 * attachment capture or resource reload.
 *
 * <p>Functional assertions run outside the measured loop so a fixture that quietly stops
 * doing work cannot keep the allocation assertion green.
 */
class VdfInstancePrepareAllocationTest {

    private static final long SEED = 47001L;

    /** No texture, five nested components and ordinary particles emitted at 60/s. */
    private static Model.Definition fixture() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        return VdfLoader.load(Files.readString(root.resolve(
                "src/next/resources/assets/vdfrunrender/vdf/audit/hierarchy.vdf.json")));
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(bean.isThreadAllocatedMemorySupported(), "ThreadMXBean allocation counters are unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);
        return bean;
    }

    @Test
    void prepareReusesItsBuffersAndIndexes() throws Exception {
        var manager = new VdfRuntimeManager(64, 131072);
        var instance = manager.playDefinition(fixture(), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);

        // Populate previous/current with real components and ordinary particles.
        for (int i = 0; i < 40; i++) manager.tick(0.05);

        var components = instance.current.count;
        var particles = instance.currentParticles.count;
        assertTrue(components > 0, "Fixture must expose live components before measuring");
        assertTrue(particles > 0, "Fixture must expose live ordinary particles before measuring");
        assertEquals(0, manager.failureCount(), "Fixture ticks must not fail");

        var bean = allocationBean();
        var thread = Thread.currentThread().threadId();

        // Warm up: same call, same data, so the measured run only re-prepares.
        for (int i = 0; i < 20_000; i++) instance.prepare();

        var revisionBefore = instance.presentationRevision();
        long before = bean.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 10_000; i++) instance.prepare();
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        var revisionAfter = instance.presentationRevision();

        assertEquals(0, allocated, "VdfInstance.prepare() must reuse its interpolation and index storage");
        assertEquals(10_000, revisionAfter - revisionBefore, "Every prepare() must advance the presentation revision");

        // Functional check outside the measured loop. Clearing both indexes first is what
        // makes this meaningful: after 40 ticks the production path has already built them,
        // so a prepare() that silently stopped rebuilding would still pass a plain lookup.
        assertIndexRebuiltFrom(instance);
    }

    /**
     * Clears both indexes, proves the lookup is really empty, then requires one
     * {@code prepare()} call to restore every row at its exact position.
     */
    private static void assertIndexRebuiltFrom(VdfInstance instance) {
        var current = instance.currentParticles;
        var previous = instance.previousParticles;
        assertTrue(current.count > 0, "Fixture must still hold live particle rows");
        assertTrue(previous.count > 0, "Fixture must still hold previous particle rows");

        instance.currentParticleIndex.rebuildRenderFrame(null);
        instance.previousParticleIndex.rebuildRenderFrame(null);
        assertCleared(instance.currentParticleIndex, current);
        assertCleared(instance.previousParticleIndex, previous);

        instance.prepare();

        assertIndexExact(instance.currentParticleIndex, current, "current");
        assertIndexExact(instance.previousParticleIndex, previous, "previous");
    }

    /** A cleared index must report every identity as absent. */
    private static void assertCleared(ParticleFrameIndex index, ParticleRenderBuffer frame) {
        for (int row = 0; row < frame.count; row++) {
            assertEquals(-1, index.find(frame.componentIds[row], frame.spawnIndices[row], frame.phaseVisits[row]),
                    "A cleared index must not resolve row " + row);
        }
    }

    /** Every identity must resolve to its own row, not merely to some row. */
    private static void assertIndexExact(ParticleFrameIndex index, ParticleRenderBuffer frame, String which) {
        for (int row = 0; row < frame.count; row++) {
            assertEquals(row, index.find(frame.componentIds[row], frame.spawnIndices[row], frame.phaseVisits[row]),
                    "prepare() must rebuild the " + which + " index at the exact row for identity " + row);
        }
    }
}
