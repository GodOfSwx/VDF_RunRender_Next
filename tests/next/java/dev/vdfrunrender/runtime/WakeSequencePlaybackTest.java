package dev.vdfrunrender.runtime;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.vdfrunrender.render.QuadricDomeRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WakeSequencePlaybackTest {

    private static final class TestConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();

        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { vertices.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Subtick birth and death: dome at t=0.03 not visible at t=0.01, visible at t=0.035")
    void testSubtickBirthAndDeathPresentation() {
        // Spacing = 2.0, maxSlots = 8, lifetime = 0.5s, maxSpawns = 8, teleport = 20.0
        var wake = new WakeSequencePlayback(2.0, 8, 0.5, 8, 20.0);

        // Tick 1: [0.00, 0.05]. Speed = 100 blocks/s (dx = 5.0).
        // Candidate spawns: at d = 2.0 (t = 0.02) and d = 4.0 (t = 0.04).
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        assertEquals(2, wake.getActiveDomeCount());

        // Subtick at t = 0.01: neither dome born yet
        wake.prepareSubtick(0.01);
        assertEquals(0, wake.getVisibleDomeCount(), "At t=0.01 neither dome should be visible");

        // Subtick at t = 0.03: dome 1 (born t=0.02) is visible, dome 2 (born t=0.04) not born yet
        wake.prepareSubtick(0.03);
        assertEquals(1, wake.getVisibleDomeCount(), "At t=0.03 only dome 1 should be visible");
        assertEquals(2.0, wake.getVisibleDomePosX(0), 1e-4);
        assertEquals(0.01, wake.getVisibleDomeAge(0), 1e-4);

        // Subtick at t = 0.045: both dome 1 and dome 2 are visible
        wake.prepareSubtick(0.045);
        assertEquals(2, wake.getVisibleDomeCount(), "At t=0.045 both domes should be visible");
    }

    @Test
    @DisplayName("Dome born and dying in the same tick: visible only during its active window")
    void testDomeBornAndExpiringWithinSameTick() {
        // Short lifetime = 0.02s in a 0.05s tick
        var wake = new WakeSequencePlayback(2.0, 8, 0.02, 8, 20.0);

        wake.beginTick(0.00, 0.05);
        // Speed = 100 blocks/s, spawn at d = 2.0 (t = 0.02)
        wake.addSegment(0, 0, 0, 3, 0, 0, 0.00, 0.03);
        wake.endTick();

        // Dome born at t = 0.02, lifetime = 0.02s -> active in [0.02, 0.04)
        wake.prepareSubtick(0.015);
        assertEquals(0, wake.getVisibleDomeCount(), "Before birth (t=0.015) must not be visible");

        wake.prepareSubtick(0.025);
        assertEquals(1, wake.getVisibleDomeCount(), "During lifetime (t=0.025) must be visible");
        assertEquals(0.005, wake.getVisibleDomeAge(0), 1e-4);

        wake.prepareSubtick(0.045);
        assertEquals(0, wake.getVisibleDomeCount(), "After expiry (t=0.045) must not be visible");
    }

    @Test
    @DisplayName("FIFO slot eviction updates birthSequenceId and birthTime without stale state")
    void testFifoSlotOverwritePreservesIdentityAndBirthTime() {
        // Only 2 slots
        var wake = new WakeSequencePlayback(2.0, 2, 0.5, 4, 20.0);

        // Tick 1: Spawns dome 1 (seq 1, x=2, t=0.02) and dome 2 (seq 2, x=4, t=0.04)
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        long seq1 = wake.getSlotBirthSequenceId(0);
        long seq2 = wake.getSlotBirthSequenceId(1);
        assertTrue(seq1 > 0 && seq2 > seq1);

        // Tick 2: [0.05, 0.10], move from 5 to 10 (spawns dome 3 at x=6, t=0.06; dome 4 at x=8, t=0.08; dome 5 at x=10, t=0.10)
        wake.beginTick(0.05, 0.05);
        wake.addSegment(5, 0, 0, 10, 0, 0, 0.05, 0.10);
        wake.endTick();

        // Both slots should be evicted and overwritten by the newest domes
        long newSeq0 = wake.getSlotBirthSequenceId(0);
        long newSeq1 = wake.getSlotBirthSequenceId(1);
        assertTrue(newSeq0 > seq2 && newSeq1 > seq2, "Evicted slots must have updated sequence IDs");

        wake.prepareSubtick(0.10);
        assertEquals(2, wake.getVisibleDomeCount());
        for (int i = 0; i < wake.getVisibleDomeCount(); i++) {
            assertTrue(wake.getVisibleDomePosX(i) >= 6.0, "Domes must be from the new batch (x >= 6.0)");
        }
    }

    @Test
    @DisplayName("Back-to-front depth sorting orders domes farthest to nearest camera")
    void testBackToFrontDepthSorting() {
        var wake = new WakeSequencePlayback(2.0, 8, 1.0, 8, 20.0);

        // Spawn 3 domes at X = 2, 4, 6
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 7, 0, 0, 0.00, 0.05);
        wake.endTick();

        wake.prepareSubtick(0.05);
        assertEquals(3, wake.getVisibleDomeCount());

        // Camera at origin (0, 0, 0) looking along +X: farthest is X=6, nearest is X=2
        // Sorting along camera forward must order: X=6 (idx 0), X=4 (idx 1), X=2 (idx 2)
        wake.sortBackToFront(new Vec3(0, 0, 0), new Vec3(1, 0, 0));
        assertEquals(6.0, wake.getSortedDomePosX(0), 1e-4, "First sorted dome must be farthest (x=6)");
        assertEquals(4.0, wake.getSortedDomePosX(1), 1e-4, "Second sorted dome must be middle (x=4)");
        assertEquals(2.0, wake.getSortedDomePosX(2), 1e-4, "Third sorted dome must be closest (x=2)");

        // Move camera to X = 10 looking towards -X: farthest is X=2 (dist=8), nearest is X=6 (dist=4)
        wake.sortBackToFront(new Vec3(10, 0, 0), new Vec3(-1, 0, 0));
        assertEquals(2.0, wake.getSortedDomePosX(0), 1e-4, "First sorted dome must be farthest from x=10 (x=2)");
        assertEquals(4.0, wake.getSortedDomePosX(1), 1e-4, "Second sorted dome must be middle (x=4)");
        assertEquals(6.0, wake.getSortedDomePosX(2), 1e-4, "Third sorted dome must be closest to x=10 (x=6)");
    }

    @Test
    @DisplayName("[P1] Mid-tick expiry retains earlier history for rendering preceding subticks")
    void testMidTickExpiryRetainsEarlierHistory() {
        var expiry = new WakeSequencePlayback(2.0, 8, 0.05, 8, 20.0);
        expiry.beginTick(0.00, 0.05);
        expiry.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        expiry.endTick();

        // Advance to next tick: [0.05, 0.10]. At t=0.10 both domes have expired in coordinator
        expiry.beginTick(0.05, 0.05);
        expiry.endTick();

        // Subtick t=0.06 is within both domes' lifetimes (dome 1 expires at 0.07, dome 2 at 0.09)
        expiry.prepareSubtick(0.06);
        assertEquals(2, expiry.getVisibleDomeCount(), "Both domes must remain visible at t=0.06");

        // Subtick t=0.095 is after both domes expired
        expiry.prepareSubtick(0.095);
        assertEquals(0, expiry.getVisibleDomeCount(), "Both domes must be expired at t=0.095");
    }

    @Test
    @DisplayName("[P1] FIFO overwrite retains old dome until replacement is actually born")
    void testFifoOverwriteRetainsOldDomeUntilReplacementBirth() {
        var fifo = new WakeSequencePlayback(2.0, 1, 0.5, 8, 20.0);
        // Tick 1: [0.00, 0.05], dome 1 born at t=0.05 at X=2.0
        fifo.beginTick(0.00, 0.05);
        fifo.addSegment(0, 0, 0, 2, 0, 0, 0.00, 0.05);
        fifo.endTick();

        // Tick 2: [0.05, 0.10], replacement dome 2 born at t=0.10 at X=4.0
        fifo.beginTick(0.05, 0.05);
        fifo.addSegment(2, 0, 0, 4, 0, 0, 0.05, 0.10);
        fifo.endTick();

        // At subtick t=0.075: dome 1 is still alive and has not been evicted yet; dome 2 not born yet
        fifo.prepareSubtick(0.075);
        assertEquals(1, fifo.getVisibleDomeCount(), "Old dome must be visible before replacement birth");
        assertEquals(2.0, fifo.getVisibleDomePosX(0), 1e-4);

        // At subtick t=0.10: dome 1 is evicted by dome 2
        fifo.prepareSubtick(0.10);
        assertEquals(1, fifo.getVisibleDomeCount(), "New dome must be visible at replacement birth");
        assertEquals(4.0, fifo.getVisibleDomePosX(0), 1e-4);
    }

    @Test
    @DisplayName("[P1] Multiple short-lived births within same tick are all preserved in history")
    void testMultipleShortLivedBirthsWithinSameTick() {
        var shortLife = new WakeSequencePlayback(2.0, 8, 0.005, 8, 20.0);
        shortLife.beginTick(0.00, 0.05);
        shortLife.addSegment(0, 0, 0, 6, 0, 0, 0.00, 0.03);
        shortLife.endTick();

        // Dome 1 born t=0.010, dies t=0.015 -> visible at t=0.012
        shortLife.prepareSubtick(0.012);
        assertEquals(1, shortLife.getVisibleDomeCount(), "First short-lived dome must be visible at t=0.012");
        assertEquals(2.0, shortLife.getVisibleDomePosX(0), 1e-4);

        // Dome 2 born t=0.020, dies t=0.025 -> visible at t=0.022
        shortLife.prepareSubtick(0.022);
        assertEquals(1, shortLife.getVisibleDomeCount(), "Second short-lived dome must be visible at t=0.022");
        assertEquals(4.0, shortLife.getVisibleDomePosX(0), 1e-4);

        // At t=0.040 all 3 have expired
        shortLife.prepareSubtick(0.040);
        assertEquals(0, shortLife.getVisibleDomeCount(), "All short-lived domes must be expired at t=0.040");
    }

    @Test
    @DisplayName("[P2] Exact double precision boundary endpoints [tBirth, tDeath)")
    void testExactDoubleBoundaryEndpoints() {
        var birth = new WakeSequencePlayback(2.0, 8, 0.02, 8, 20.0);
        birth.beginTick(0.00, 0.05);
        birth.addSegment(0, 0, 0, 3, 0, 0, 0.00, 0.03);
        birth.endTick();

        // Exact source double timestamp: t = 0.020000000000000000
        assertEquals(0.02, birth.getSlotBirthTime(0), 1e-15);

        // Exact inclusive birth at t=0.02
        birth.prepareSubtick(0.02);
        assertEquals(1, birth.getVisibleDomeCount(), "Exact inclusive birth at t=0.02 must be visible");

        // Exact exclusive death at t=0.04
        birth.prepareSubtick(0.04);
        assertEquals(0, birth.getVisibleDomeCount(), "Exact exclusive death at t=0.04 must be invisible");
    }

    @Test
    @DisplayName("[P2] View depth sorting orders along camera look direction, not Euclidean distance")
    void testViewDepthSortingNonCollinearPath() {
        var depth = new WakeSequencePlayback(2.0, 8, 1.0, 8, 100.0);
        depth.beginTick(0.00, 0.05);
        depth.addSegment(2, 0, 5, 4, 0, 5, 0.00, 0.02);
        depth.addSegment(4, 0, 5, 0, 0, 6, 0.02, 0.04);
        depth.endTick();

        depth.prepareSubtick(0.05);
        // Camera at origin looking along +Z: forward = (0, 0, 1)
        depth.sortBackToFront(Vec3.ZERO, new Vec3(0, 0, 1));

        // The farthest-depth dome along +Z must be ordered first
        assertEquals(0.1194, depth.getSortedDomePosX(0), 1e-2, "First dome must be the one with farthest Z depth (~5.97, X~0.119)");
    }


    @Test
    @DisplayName("Multi-segment zigzag flight feeding preserves distinct segment directions")
    void testMultiSegmentFlightFeedingZigzag() {
        var wake = new WakeSequencePlayback(2.0, 8, 1.0, 8, 20.0);

        // Tick: [0.00, 0.05].
        // Segment 1: [0.00, 0.025], move along +X: (0,0,0) -> (3,0,0) (length=3, spawns 1 dome at x=2)
        // Segment 2: [0.025, 0.050], 90 degree turn along +Y: (3,0,0) -> (3,4,0) (length=4 + 1 res = 5, spawns 2 domes)
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 3, 0, 0, 0.00, 0.025);
        wake.addSegment(3, 0, 0, 3, 4, 0, 0.025, 0.050);
        wake.endTick();

        wake.prepareSubtick(0.05);
        assertEquals(3, wake.getVisibleDomeCount(), "Total 3 domes (1 on seg1, 2 on seg2)");

        // First dome (spawned on segment 1) must have direction +X (1, 0, 0)
        assertEquals(1.0f, wake.getVisibleDomeDirX(0), 1e-4f);
        assertEquals(0.0f, wake.getVisibleDomeDirY(0), 1e-4f);

        // Second and third domes (spawned on segment 2) must have direction +Y (0, 1, 0)
        assertEquals(0.0f, wake.getVisibleDomeDirX(1), 1e-4f);
        assertEquals(1.0f, wake.getVisibleDomeDirY(1), 1e-4f);
        assertEquals(0.0f, wake.getVisibleDomeDirX(2), 1e-4f);
        assertEquals(1.0f, wake.getVisibleDomeDirY(2), 1e-4f);
    }

    @Test
    @DisplayName("Checkpoint and restore gives bitwise-identical simulation and presentation state")
    void testCheckpointAndRestoreParity() {
        var wake = new WakeSequencePlayback(2.0, 8, 0.5, 8, 20.0);

        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        var cp = wake.createCheckpoint();

        // Advance 2 more ticks
        wake.beginTick(0.05, 0.05);
        wake.addSegment(5, 0, 0, 10, 0, 0, 0.05, 0.10);
        wake.endTick();

        wake.beginTick(0.10, 0.05);
        wake.addSegment(10, 0, 0, 15, 0, 0, 0.10, 0.15);
        wake.endTick();

        // Restore checkpoint
        wake.restoreCheckpoint(cp);

        // State must match the tick 1 checkpoint exactly
        assertEquals(2, wake.getActiveDomeCount());
        wake.prepareSubtick(0.03);
        assertEquals(1, wake.getVisibleDomeCount());
        assertEquals(2.0, wake.getVisibleDomePosX(0), 1e-4);
    }

    @Test
    @DisplayName("clear() immediately purges all active domes and reset presentation state")
    void testImmediateClearPurgesAllDomes() {
        var wake = new WakeSequencePlayback(2.0, 8, 0.5, 8, 20.0);

        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        assertTrue(wake.hasActiveTail());
        assertEquals(2, wake.getActiveDomeCount());

        wake.clear();

        assertFalse(wake.hasActiveTail());
        assertEquals(0, wake.getActiveDomeCount());
        wake.prepareSubtick(0.03);
        assertEquals(0, wake.getVisibleDomeCount());
    }

    @Test
    @DisplayName("Zero allocation during steady-state subtick preparation, sorting, and render submission")
    void testZeroAllocationDuringPlaybackLoop() {
        var wake = new WakeSequencePlayback(2.0, 8, 0.5, 8, 20.0);
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 7, 0, 0, 0.00, 0.05);
        wake.endTick();

        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(4, 8);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 4, 8, 1, 1, 1, 0.2f, 1.0f);

        var consumer = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        Vec3 camera = new Vec3(5, 5, 5);
        Matrix4f view = new Matrix4f();

        // Warm up JIT
        for (int i = 0; i < 20_000; i++) {
            wake.prepareSubtick(0.03);
            wake.sortBackToFront(camera);
            wake.render(consumer, renderer, mesh, camera, view, 1.0, 1.0, 1.0f, false);
        }

        java.lang.management.ThreadMXBean mxBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(mxBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();

        for (int i = 0; i < 1_000; i++) {
            wake.prepareSubtick(0.03);
            wake.sortBackToFront(camera);
            wake.render(consumer, renderer, mesh, camera, view, 1.0, 1.0, 1.0f, false);
        }

        long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(beforeBytes >= 0L, "Allocation counter returned no reading");
        long allocated = afterBytes - beforeBytes;

        assertEquals(0L, allocated, "Playback loop must allocate 0 bytes in steady state, but allocated: " + allocated);
    }

    @Test
    @DisplayName("[P1 Fix] Free capacity: two overlapping short-lived domes with 8 slots both remain visible")
    void testTwoOverlappingShortLivedDomesWithSpareCapacity() {
        var wake = new WakeSequencePlayback(2.0, 8, 0.02, 8, 100.0);
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 4, 0, 0, 0.00, 0.02);
        wake.endTick();

        // At subtick t=0.025, dome 1 (born 0.01, dies 0.03) and dome 2 (born 0.02, dies 0.04) are both alive
        wake.prepareSubtick(0.025);
        assertEquals(2, wake.getVisibleDomeCount(), "Both overlapping domes must be visible when capacity is available");
        assertEquals(2.0, wake.getVisibleDomePosX(0), 1e-4);
        assertEquals(4.0, wake.getVisibleDomePosX(1), 1e-4);

        // Checkpoint restore must retain both overlapping domes
        var cp = wake.createCheckpoint();
        wake.clear();
        assertEquals(0, wake.getVisibleDomeCount());
        wake.restoreCheckpoint(cp);
        wake.prepareSubtick(0.025);
        assertEquals(2, wake.getVisibleDomeCount(), "Restored checkpoint must preserve both overlapping domes");
    }

    @Test
    @DisplayName("[P1 Fix] Free slot across ticks: older dome alive at birth time must not be evicted")
    void testFreeSlotDoesNotEvictOlderLiveDomeAcrossTicks() {
        var wake = new WakeSequencePlayback(2.0, 8, 0.05, 8, 100.0);
        // Tick 1 [0, 0.05]: births at 0.02 (X=2, dies 0.07) and 0.04 (X=4, dies 0.09)
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        // Tick 2 [0.05, 0.10]: birth at 0.06 (X=6, dies 0.11)
        wake.beginTick(0.05, 0.05);
        wake.addSegment(5, 0, 0, 7, 0, 0, 0.05, 0.07);
        wake.endTick();

        // At subtick 0.065: all 3 domes (X=2, X=4, X=6) are alive
        wake.prepareSubtick(0.065);
        assertEquals(3, wake.getVisibleDomeCount(), "All 3 domes must be visible at subtick 0.065");
        assertEquals(2.0, wake.getVisibleDomePosX(0), 1e-4);
        assertEquals(4.0, wake.getVisibleDomePosX(1), 1e-4);
        assertEquals(6.0, wake.getVisibleDomePosX(2), 1e-4);
    }

    @Test
    @DisplayName("[P2 Fix] Sized history: 80 accepted births in single tick retain both early and late history")
    void testBurstAcceptedBirthsRetainedInSizedHistory() {
        var burst = new WakeSequencePlayback(1.0, 1, 0.0001, 80, 1000.0);
        burst.beginTick(0.00, 0.05);
        burst.addSegment(0, 0, 0, 80, 0, 0, 0.00, 0.04);
        burst.endTick();

        // Early birth at t=0.0005, lifetime 0.0001 -> visible at 0.00055
        burst.prepareSubtick(0.00055);
        assertEquals(1, burst.getVisibleDomeCount(), "First dome must be retained in history");
        assertEquals(1.0, burst.getVisibleDomePosX(0), 1e-4);

        // Late birth at t=0.0395, lifetime 0.0001 -> visible at 0.03955
        burst.prepareSubtick(0.03955);
        assertEquals(1, burst.getVisibleDomeCount(), "Late dome must be retained in history");
        assertEquals(79.0, burst.getVisibleDomePosX(0), 1e-4);

        // Checkpoint restore parity
        var cp = burst.createCheckpoint();
        burst.clear();
        burst.restoreCheckpoint(cp);
        burst.prepareSubtick(0.00055);
        assertEquals(1, burst.getVisibleDomeCount(), "Restored checkpoint must preserve early birth history");
        assertEquals(1.0, burst.getVisibleDomePosX(0), 1e-4);
    }

    @Test
    @DisplayName("Prior live dome plus new burst and circular buffer wraparound")
    void testPriorLivePlusNewBurstAndWraparound() {
        // maxSlots=2, maxSpawnsPerTick=10 -> historyCapacity=Math.max(64, (2+10)*4)=64
        var wake = new WakeSequencePlayback(1.0, 2, 2.0, 10, 1000.0);

        // Tick 1: spawn 1 long-lived dome at X=1 (dies at t=2.01)
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 1.5, 0, 0, 0.00, 0.01);
        wake.endTick();

        // Run 8 ticks with 10 short-lived bursts each (total 80 spawns, wrapping around the 64-entry buffer)
        for (int t = 1; t <= 8; t++) {
            double tStart = t * 0.05;
            wake.beginTick(tStart, 0.05);
            // Spawn 10 short-lived domes (lifetime 0.001) along X=10 to 20
            wake.addSegment(10, 0, 0, 20, 0, 0, tStart, tStart + 0.04);
            wake.endTick();
        }

        // The short-lived domes from tick 8 are at X=10..20, and the long-lived dome at X=1 was evicted by FIFO capacity
        // Verify capacity limit: at most 2 domes alive at any time
        wake.prepareSubtick(0.40);
        assertTrue(wake.getVisibleDomeCount() <= 2, "Active count must be bounded by maxSlots");

        // Checkpoint roundtrip preserves consistency
        var cp = wake.createCheckpoint();
        wake.clear();
        wake.restoreCheckpoint(cp);
        wake.prepareSubtick(0.40);
        assertTrue(wake.getVisibleDomeCount() <= 2);
    }

    @Test
    @DisplayName("keepsAlive returns true during active spawning and retains final interpolation interval when coordinator reaches zero")
    void testKeepsAlivePreservesFinalInterpolationInterval() {
        var wake = new WakeSequencePlayback(2.0, 4, 0.06, 4, 10.0);

        // Tick 1 [0.00, 0.05]: Spawns dome at X=2 (birthTime = 0.02, deathTime = 0.02 + 0.06 = 0.08)
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 3, 0, 0, 0.00, 0.03);
        wake.endTick();

        assertTrue(wake.keepsAlive(), "keepsAlive must be true when coordinator has active domes");
        assertEquals(1, wake.getActiveDomeCount());

        // Tick 2 [0.05, 0.10]: No more motion added (flight completed or impacted)
        wake.beginTick(0.05, 0.05);
        wake.endTick();

        // At end of Tick 2 (t=0.10), deathTime 0.08 <= 0.10, so coordinator marks it expired:
        assertEquals(0, wake.getActiveDomeCount(), "Coordinator end-of-tick active count drops to 0");

        // BUT the dome was alive in [0.05, 0.08), which is part of the Tick 2 presentation interval!
        // keepsAlive MUST remain true so the instance is not killed before subticks of Tick 2 can render!
        assertTrue(wake.keepsAlive(), "keepsAlive must remain true during the final tick where dome was alive");

        // Tick 3 [0.10, 0.15]: Next tick starts at 0.10. Dome died at 0.08 < 0.10.
        wake.beginTick(0.10, 0.05);
        wake.endTick();

        assertEquals(0, wake.getActiveDomeCount());
        assertFalse(wake.keepsAlive(), "keepsAlive must return false once a full tick starts after all domes died");
    }

    @Test
    @DisplayName("clear immediately purges all domes and keepsAlive returns false immediately (Forced Stop Invariance)")
    void testClearForcedStopImmediatePurge() {
        var wake = new WakeSequencePlayback(2.0, 4, 1.0, 4, 10.0);
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 5, 0, 0, 0.00, 0.05);
        wake.endTick();

        assertTrue(wake.keepsAlive());
        assertEquals(2, wake.getActiveDomeCount());

        // Forced stop invoked
        wake.clear();

        assertEquals(0, wake.getActiveDomeCount(), "Active dome count must be 0 immediately");
        assertFalse(wake.keepsAlive(), "keepsAlive must be false immediately upon forced stop");
        assertFalse(wake.hasActiveTail(), "hasActiveTail must be false immediately upon forced stop");

        wake.prepareSubtick(0.03);
        assertEquals(0, wake.getVisibleDomeCount(), "No visible domes after clear");
    }

    @Test
    @DisplayName("accumulateBounds produces conservative bounding containing dome apex and base spheres")
    void testAccumulateBounds() {
        var wake = new WakeSequencePlayback(2.0, 4, 0.5, 4, 10.0);
        wake.beginTick(0.00, 0.05);
        wake.addSegment(0, 0, 0, 3, 0, 0, 0.00, 0.03);
        wake.endTick();

        wake.prepareSubtick(0.025);
        assertEquals(1, wake.getVisibleDomeCount());

        final double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        final double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};

        wake.accumulateBounds((x, y, z, r) -> {
            min[0] = Math.min(min[0], x - r);
            min[1] = Math.min(min[1], y - r);
            min[2] = Math.min(min[2], z - r);
            max[0] = Math.max(max[0], x + r);
            max[1] = Math.max(max[1], y + r);
            max[2] = Math.max(max[2], z + r);
        }, 1.0, 1.0, 1.2, 2.0);

        // Apex is at (2.0, 0.0, 0.0) facing +X. Rearward is -X, so base is at (0.0, 0.0, 0.0).
        // Dynamic radius >= 1.0, maxMeshRadius = 1.2 -> r >= 1.2.
        // Bounding box must contain [0.0 - r, 2.0 + r] along X
        assertTrue(min[0] <= -1.2, "Min X must cover base sphere: " + min[0]);
        assertTrue(max[0] >= 3.2, "Max X must cover apex sphere: " + max[0]);
        assertTrue(min[1] <= -1.2 && max[1] >= 1.2, "Y bounds must cover radial extent");
        assertTrue(min[2] <= -1.2 && max[2] >= 1.2, "Z bounds must cover radial extent");
    }
}


