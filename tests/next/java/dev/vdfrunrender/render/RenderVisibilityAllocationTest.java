package dev.vdfrunrender.render;

import com.sun.management.ThreadMXBean;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.diagnostics.VfxProfiler;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Exact-zero allocation coverage for the per-view selection path and its primitive telemetry
 * bridge, plus the immutability contract of the public {@link RenderVisibility.Stats} snapshot.
 *
 * <p>Frustum-tested AABBs are deliberately excluded from the measured window in this test: the
 * sampled JFR diagnostic attributes them to {@link RenderBounds#aabb()} and that change is out of
 * this patch's scope. The frustum counter is asserted functionally via a separate selection.</p>
 */
class RenderVisibilityAllocationTest {
    private static final Path ROOT = Path.of(System.getProperty("runrender.next.project"));
    private static final int WARMUP = 20_000;
    private static final int MEASURED = 10_000;

    private static VdfInstance prepared(String name, Vec3 at) throws Exception {
        var definition = dev.vdfrunrender.runtime.FlightDocuments.load(TestScenes.read(
                ROOT.resolve("src/next/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json")));
        var instance = new VdfInstance(definition, at, new Vec3(0, 0, 1), Map.of(), 499);
        for (int i = 0; i < 20; i++) instance.tick(.05);
        instance.prepareRender(1);
        return instance;
    }

    /**
     * Exact-zero measurement needs a working per-thread counter. When the JVM does not provide one
     * this test is UNAVAILABLE (skipped with that reason), never silently treated as zero.
     */
    private static ThreadMXBean allocationBean() {
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "UNAVAILABLE: ThreadMXBean per-thread allocation counter is unsupported");
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        assumeTrue(bean.isThreadAllocatedMemoryEnabled(),
                "UNAVAILABLE: ThreadMXBean per-thread allocation counter could not be enabled");
        return bean;
    }

    /** Validates the raw counter pair before subtraction so -1/-1 can never masquerade as zero. */
    private static long validatedDelta(long before, long after) {
        assertTrue(before >= 0L, "UNAVAILABLE: negative ThreadMXBean reading before=" + before);
        assertTrue(after >= before, "UNAVAILABLE: decreasing ThreadMXBean reading before=" + before + " after=" + after);
        return after - before;
    }

    @Test void warmedSelectionAndScalarTelemetryReuseTheirStorage() throws Exception {
        var near = prepared("orb_core", new Vec3(0, 0, -8));
        var far = prepared("orb_core", new Vec3(0, 0, -1000));
        var effects = List.of(near, far);
        var visibility = new RenderVisibility();
        var profiler = new VfxProfiler();
        profiler.setEnabled(true);
        var bean = allocationBean();

        // Fixture sanity: the frozen list must really exercise both a drawn and a distance-culled row.
        assertEquals(1, visibility.select(effects, Vec3.ZERO, 1, null).size(),
                "near effect must survive default distance culling");
        assertEquals(1, visibility.stats().distance(), "far effect must be distance-culled");

        for (int i = 0; i < WARMUP; i++) {
            visibility.select(effects, Vec3.ZERO, 1, null);
            visibility.feedSelection(profiler);
        }
        long before = bean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < MEASURED; i++) {
            visibility.select(effects, Vec3.ZERO, 1, null);
            visibility.feedSelection(profiler);
        }
        long allocated = validatedDelta(before, bean.getCurrentThreadAllocatedBytes());

        // Functional assertions are outside the measured window.
        assertEquals(1, visibility.select(effects, Vec3.ZERO, 1, null).size());
        var frame = profiler.snapshot().frame();
        assertEquals(1, frame.selected(), "telemetry must report the drawn count");
        assertEquals(1, frame.distanceCulled(), "telemetry must report the distance-culled count");
        assertEquals(0, frame.frustumCulled());
        assertEquals(0, frame.empty());
        assertEquals(0, frame.pending());
        assertEquals(0, allocated,
                "warmed visibility selection plus primitive telemetry must allocate no heap bytes");
    }

    @Test void statsSnapshotStaysImmutableAcrossLaterSelectionAndRelease() throws Exception {
        var near = prepared("orb_core", new Vec3(0, 0, -8));
        var far = prepared("orb_core", new Vec3(0, 0, -1000));
        var visibility = new RenderVisibility();

        visibility.select(List.of(near, far), Vec3.ZERO, 1, null);
        var snapshot = visibility.stats();
        assertSame(snapshot, visibility.stats(), "snapshot identity is stable within one selection");
        assertEquals(2, snapshot.total());
        assertEquals(1, snapshot.drawn());
        assertEquals(1, snapshot.distance());

        // A later selection must not mutate the old snapshot, and release must not resurrect it
        // from the now-cleared selection list.
        visibility.select(List.of(near), Vec3.ZERO, 1, null);
        assertEquals(1, snapshot.drawn(), "old snapshot must keep its own values");
        assertEquals(2, snapshot.total());
        visibility.release();
        assertEquals(1, snapshot.drawn(), "release must not mutate a published snapshot");
        assertEquals(1, visibility.stats().drawn(),
                "drawn count is stored as a counter, not derived from the cleared selection list");
        assertEquals(1, visibility.stats().total());
    }

    @Test void frustumCulledCounterIsReportedAndInstancesDoNotShareState() throws Exception {
        // Off-axis but well inside the 128-block range: distance-visible yet outside a narrow frustum.
        var near = prepared("orb_core", new Vec3(30, 0, -8));
        var visibility = new RenderVisibility();
        var other = new RenderVisibility();
        var away = new net.minecraft.client.renderer.culling.Frustum(
                new org.joml.Matrix4f(),
                new org.joml.Matrix4f().setPerspective((float) Math.toRadians(20), 1.5F, .05F, 1024));
        away.prepare(0, 0, 0);

        assertTrue(visibility.select(List.of(near), Vec3.ZERO, 1, away).isEmpty(),
                "off-axis row must be frustum-culled");
        assertEquals(1, visibility.stats().frustum());
        assertEquals(0, visibility.stats().distance(), "row is inside range, so not distance-culled");

        // The primitive bridge must forward this NONZERO field too (outside any allocation window).
        var localProfiler = new VfxProfiler();
        localProfiler.setEnabled(true);
        visibility.feedSelection(localProfiler);
        assertEquals(1, localProfiler.snapshot().frame().frustumCulled(),
                "telemetry bridge must forward the frustum-culled count");
        assertEquals(0, localProfiler.snapshot().frame().selected());

        other.setEnabled(false);
        assertEquals(1, other.select(List.of(near), Vec3.ZERO, 1, away).size(),
                "culling disabled selects the presentation-ready row regardless of frustum");
        assertEquals(0, other.stats().frustum(), "instances must not share counters");
        assertEquals(1, visibility.stats().frustum(), "first instance counters must be untouched");
    }

    @Test void pendingRowTelemetryForwardsEvenWithCullingDisabled() throws Exception {
        var pending = prepared("orb_core", new Vec3(0, 0, -8));
        pending.setPresentationReady(false);
        var visibility = new RenderVisibility();
        visibility.setEnabled(false);
        var profiler = new VfxProfiler();
        profiler.setEnabled(true);

        assertTrue(visibility.select(List.of(pending), Vec3.ZERO, 1, null).isEmpty(),
                "a pending-network row stays hidden even when culling is disabled");
        assertEquals(1, visibility.stats().pending());
        visibility.feedSelection(profiler);
        var frame = profiler.snapshot().frame();
        assertEquals(1, frame.pending(), "telemetry bridge must forward the pending count");
        assertEquals(0, frame.selected(), "telemetry bridge must forward an empty draw count");
        assertEquals(0, frame.distanceCulled());
        assertEquals(0, frame.frustumCulled());
    }
}
