package dev.archetype.vfx.core.v2.benchmark;

import com.sun.management.ThreadMXBean;
import dev.archetype.vfx.core.v2.physics.DynamicClothSelfCollision;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

/**
 * Dedicated Benchmark for DynamicClothSelfCollision & DynamicXpbdCloth with Self-Collision ENABLED.
 * Reports p50/p95/p99 latency, breakdown, fine-grained cache/traversal counters, and memory allocation.
 */
public final class SelfCollisionBenchmark {

    public record BenchmarkResult(
            String workloadName,
            int vertexCount,
            int faceCount,
            double meanMs,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            double maxMs,
            double meanBuildNeighborsMs,
            double meanSweptBoxesMs,
            double meanBvhUpdateMs,
            double meanTraversalMs,
            double meanFilteringMs,
            double meanCcdMs,
            double meanCorrectionMs,
            long bvhRebuilds,
            long bvhRefits,
            long queries,
            long cacheProbes,
            long cacheKeyHits,
            long cacheCertifiedHits,
            long cacheSlotCollisions,
            long geomMidpointHits,
            long geomNormalHits,
            long fullCcdCalls,
            long contacts,
            long unresolved,
            long corrections,
            long vertexTested,
            long vertexRejectedOneRing,
            long edgeTested,
            long edgeRejectedCanonical,
            long edgeRejectedOneRing,
            long steadyStateAllocBytes,
            long topologyAllocBytes,
            long positionChecksum
    ) {}

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("      DEDICATED CLOTH SELF-COLLISION SOLVER BENCHMARK (VFXRebuild Core)        ");
        System.out.println("================================================================================");

        var threadBean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!threadBean.isThreadAllocatedMemorySupported()) {
            throw new UnsupportedOperationException("ThreadAllocatedMemory not supported");
        }
        if (!threadBean.isThreadAllocatedMemoryEnabled()) {
            threadBean.setThreadAllocatedMemoryEnabled(true);
        }
        allocatedBytes(threadBean,Thread.currentThread().threadId());

        // Run 4 distinct workloads
        var r1 = runWorkload("1. Slanted Falling Sheet", 16, 16, 0.04, 0.2, WorkloadType.SLANTED_FALL, threadBean);
        printResult(r1);

        var r2 = runWorkload("2. Accordion Folding Cloth", 16, 16, 0.04, 0.2, WorkloadType.ACCORDION_FOLD, threadBean);
        printResult(r2);

        var r3 = runWorkload("3. Dual Sheets Colliding", 12, 12, 0.04, 0.2, WorkloadType.DUAL_SHEETS, threadBean);
        printResult(r3);

        var r4 = runWorkload("4. Cloth Post-Puncture/Tearing", 16, 16, 0.04, 0.2, WorkloadType.PUNCTURE_TEARING, threadBean);
        printResult(r4);

        measureInstrumentationOverhead(threadBean);

        System.out.println("================================================================================");
        System.out.println("Benchmark completed successfully.");
    }

    public enum WorkloadType {
        SLANTED_FALL,
        ACCORDION_FOLD,
        DUAL_SHEETS,
        PUNCTURE_TEARING
    }

    public static BenchmarkResult runWorkload(
            String name,
            int gridW,
            int gridH,
            double thickness,
            double friction,
            WorkloadType type,
            ThreadMXBean threadBean
    ) {
        HalfEdgeMesh mesh = buildMesh(gridW, gridH, type);
        var cloth = new DynamicXpbdCloth(mesh);
        for(int v=0;v<mesh.vertexCount;v++) {
            if(!Double.isFinite(mesh.invMass[v]) || (!mesh.isPinned[v] && mesh.invMass[v]<=0))
                throw new IllegalArgumentException("Invalid inverse mass in workload at vertex "+v);
        }
        cloth.selfCollisionThickness = thickness;
        cloth.selfCollisionFriction = friction;
        cloth.damping = 0.02;
        // Topology changes are explicit below, not automatic strain rupture.
        cloth.tearStrain = 0.0;

        DynamicClothSelfCollision self = cloth.getSelfCollision();
        self.profilingEnabled = true;

        long threadId = Thread.currentThread().threadId();

        // 1. Scene warmup; this does not assert a particular JIT compilation tier.
        self.profilingEnabled = true;
        int warmupFrames=type==WorkloadType.DUAL_SHEETS?100:50;
        for (int frame = 0; frame < warmupFrames; frame++) {
            applyForces(cloth, frame, type);
            cloth.step(0.016);
        }
        if(type==WorkloadType.DUAL_SHEETS && self.fullCcdCalls==0)
            throw new AssertionError("Warmup must reach contact paths before measuring steady state");
        self.resetProfiling();

        // 2. Measure steady-state (100 frames)
        int frames = 100;
        double[] frameTimesMs = new double[frames];
        long steadyAllocBytesTotal = 0;
        long topologyAllocBytes = 0;

        StringBuilder allocDetails = new StringBuilder();

        for (int frame = 0; frame < frames; frame++) {
            // Apply dynamic scenario motions
            applyForces(cloth, frame, type);
            long allocBefore = allocatedBytes(threadBean,threadId);
            long t0 = System.nanoTime();

            // If puncture workload, cut faces at frame 30 to measure topology reallocation
            if (type == WorkloadType.PUNCTURE_TEARING && frame == 30) {
                // Deactivate middle 8 faces
                int mid = mesh.faceCount / 2;
                for (int f = mid - 4; f < mid + 4 && f < mesh.faceCount; f++) {
                    mesh.faceActive[f] = false;
                }
                cloth.rebuildConstraints();
            }

            cloth.step(0.016);

            long t1 = System.nanoTime();
            long allocAfter = allocatedBytes(threadBean,threadId);

            frameTimesMs[frame] = (t1 - t0) / 1_000_000.0;
            long delta = allocAfter - allocBefore;
            if (delta != 0) {
                allocDetails.append("[f").append(frame).append(":").append(delta).append("B]");
            }
            if (!(type == WorkloadType.PUNCTURE_TEARING && frame == 30)) {
                steadyAllocBytesTotal += delta;
            } else {
                topologyAllocBytes += delta;
            }
        }

        if(type==WorkloadType.DUAL_SHEETS && (self.fullCcdCalls==0 || self.correctedContacts==0))
            throw new AssertionError("Dual sheets must exercise full CCD and contact correction");
        if(steadyAllocBytesTotal!=0)
            throw new AssertionError("Steady-state allocated "+steadyAllocBytesTotal+" bytes in "+name+" details: "+allocDetails);

        Arrays.sort(frameTimesMs);
        double mean = Arrays.stream(frameTimesMs).average().orElse(0.0);
        double p50 = frameTimesMs[50];
        double p95 = frameTimesMs[95];
        double p99 = frameTimesMs[99];
        double max = frameTimesMs[frames - 1];

        // Checksum of final vertex coordinates
        long checksum = 0;
        for (int v = 0; v < mesh.vertexCount; v++) {
            checksum = checksum * 31 + Double.doubleToLongBits(mesh.posX[v]);
            checksum = checksum * 31 + Double.doubleToLongBits(mesh.posY[v]);
            checksum = checksum * 31 + Double.doubleToLongBits(mesh.posZ[v]);
        }

        return new BenchmarkResult(
                name,
                mesh.vertexCount,
                mesh.faceCount,
                mean,
                p50,
                p95,
                p99,
                max,
                (self.nanoBuildNeighbors / 1_000_000.0) / frames,
                (self.nanoSweptBoxes / 1_000_000.0) / frames,
                (self.nanoBvhUpdate / 1_000_000.0) / frames,
                (self.nanoTraversal / 1_000_000.0) / frames,
                (self.nanoFiltering / 1_000_000.0) / frames,
                (self.nanoCcdExecution / 1_000_000.0) / frames,
                (self.nanoContactCorrection / 1_000_000.0) / frames,
                self.bvhRebuildCount,
                self.bvhRefitCount,
                self.queryCount,
                self.cacheProbeCount,
                self.cacheKeyHit,
                self.cacheCertifiedHit,
                self.cacheSlotCollision,
                self.geomMidpointHit,
                self.geomNormalHit,
                self.fullCcdCalls,
                self.contactCount,
                self.unresolvedCount,
                self.correctedContacts,
                self.vertexCandidatesTested,
                self.vertexCandidatesRejectedOneRing,
                self.edgeCandidatesTested,
                self.edgeCandidatesRejectedCanonical,
                self.edgeCandidatesRejectedOneRing,
                steadyAllocBytesTotal,
                topologyAllocBytes,
                checksum
        );
    }

    private static HalfEdgeMesh buildMesh(int w, int h, WorkloadType type) {
        if (type == WorkloadType.DUAL_SHEETS) {
            // Two separate planar meshes
            int verts = w * h * 2;
            int faces = (w - 1) * (h - 1) * 4;
            var mesh = new HalfEdgeMesh(faces * 2, verts * 2);
            // Sheet 1 at Z = -0.5 moving +Z
            int[][] g1 = new int[w][h];
            for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
                g1[i][j] = mesh.addVertex(i * 0.2 - (w * 0.1), j * 0.2, -0.5, 0, 0, 1, false);
            }
            for (int i = 0; i < w - 1; i++) for (int j = 0; j < h - 1; j++) {
                mesh.addTriangle(g1[i][j], g1[i + 1][j], g1[i][j + 1]);
                mesh.addTriangle(g1[i + 1][j], g1[i + 1][j + 1], g1[i][j + 1]);
            }
            // Sheet 2 at Z = +0.5 moving -Z
            int[][] g2 = new int[w][h];
            for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
                g2[i][j] = mesh.addVertex(i * 0.2 - (w * 0.1), j * 0.2, 0.5, 0, 0, 1, false);
            }
            for (int i = 0; i < w - 1; i++) for (int j = 0; j < h - 1; j++) {
                mesh.addTriangle(g2[i][j], g2[i + 1][j], g2[i][j + 1]);
                mesh.addTriangle(g2[i + 1][j], g2[i + 1][j + 1], g2[i][j + 1]);
            }
            mesh.linkTwins();
            return mesh;
        }

        int verts = w * h;
        int faces = (w - 1) * (h - 1) * 2;
        var mesh = new HalfEdgeMesh(faces * 2, verts * 2);
        int[][] g = new int[w][h];
        for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
            boolean pinned = (j == h - 1);
            if (type == WorkloadType.ACCORDION_FOLD) {
                pinned = (j == 0 || j == h - 1);
            }
            double z = (type == WorkloadType.SLANTED_FALL) ? i * 0.1 : 0.0;
            g[i][j] = mesh.addVertex(i * 0.2 - (w * 0.1), j * 0.2, z, 0, 0, 1, pinned);
        }
        for (int i = 0; i < w - 1; i++) for (int j = 0; j < h - 1; j++) {
            mesh.addTriangle(g[i][j], g[i + 1][j], g[i][j + 1]);
            mesh.addTriangle(g[i + 1][j], g[i + 1][j + 1], g[i][j + 1]);
        }
        mesh.linkTwins();
        return mesh;
    }

    private static void applyForces(DynamicXpbdCloth cloth, int frame, WorkloadType type) {
        var m = cloth.mesh;
        if (type == WorkloadType.ACCORDION_FOLD) {
            // Compress bottom pinned row towards top row
            for (int v = 0; v < m.vertexCount; v++) {
                if (m.isPinned[v] && m.posY[v] < 0.5) {
                    m.posY[v] += 0.01;
                }
            }
        } else if (type == WorkloadType.DUAL_SHEETS) {
            // Move sheet 1 along +Z, sheet 2 along -Z
            int half = m.vertexCount / 2;
            for (int v = 0; v < half; v++) {
                m.velZ[v] = 0.5;
            }
            for (int v = half; v < m.vertexCount; v++) {
                m.velZ[v] = -0.5;
            }
        }
    }

    private static void measureInstrumentationOverhead(ThreadMXBean threadBean) {
        System.out.println("\n--- Instrumentation Overhead Evaluation ---");
        double[] off=new double[5],on=new double[5],delta=new double[5];
        for(int trial=0;trial<5;trial++) {
            if((trial&1)==0){off[trial]=timedProfileRun(false);on[trial]=timedProfileRun(true);}
            else {on[trial]=timedProfileRun(true);off[trial]=timedProfileRun(false);}
            delta[trial]=on[trial]-off[trial];
        }
        Arrays.sort(off);Arrays.sort(on);Arrays.sort(delta);
        System.out.printf(Locale.ROOT,"  Five alternating trials: median OFF %.3f, ON %.3f ms/step; paired delta median %.3f [%.3f, %.3f]\n",off[2],on[2],delta[2],delta[0],delta[4]);
        System.out.println("  Scope: additional timer overhead; counters remain enabled in both modes.");
    }

    private static long allocatedBytes(ThreadMXBean bean,long id) {
        long bytes=bean.getThreadAllocatedBytes(id);
        if(bytes<0)throw new IllegalStateException("Allocation counter unavailable");
        return bytes;
    }

    private static double timedProfileRun(boolean enabled) {
        HalfEdgeMesh mOff = buildMesh(16, 16, WorkloadType.SLANTED_FALL);
        var clothOff = new DynamicXpbdCloth(mOff);
        clothOff.selfCollisionThickness = 0.04;
        clothOff.tearStrain=0;
        clothOff.getSelfCollision().profilingEnabled = enabled;
        for (int i = 0; i < 100; i++) clothOff.step(0.016);
        long startOff = System.nanoTime();
        for (int i = 0; i < 100; i++) clothOff.step(0.016);
        return (System.nanoTime() - startOff) / 1_000_000.0 / 100.0;
    }

    public static void printResult(BenchmarkResult r) {
        System.out.printf(Locale.ROOT, "\n--- %s ---\n", r.workloadName);
        System.out.printf(Locale.ROOT, "  Topology: %d vertices, %d faces\n", r.vertexCount, r.faceCount);
        System.out.printf(Locale.ROOT, "  Step Timings (ms): Mean = %.3f | p50 = %.3f | p95 = %.3f | p99 = %.3f | Max = %.3f\n",
                r.meanMs, r.p50Ms, r.p95Ms, r.p99Ms, r.maxMs);
        System.out.printf(Locale.ROOT, "  Subsystem Breakdown (ms/step):\n");
        System.out.printf(Locale.ROOT, "    - buildNeighbors : %.3f ms (%.1f%%)\n", r.meanBuildNeighborsMs, 100.0 * r.meanBuildNeighborsMs / r.meanMs);
        System.out.printf(Locale.ROOT, "    - sweptBoxes     : %.3f ms (%.1f%%)\n", r.meanSweptBoxesMs, 100.0 * r.meanSweptBoxesMs / r.meanMs);
        System.out.printf(Locale.ROOT, "    - bvhUpdate      : %.3f ms (%.1f%%) [rebuilds=%d, refits=%d]\n",
                r.meanBvhUpdateMs, 100.0 * r.meanBvhUpdateMs / r.meanMs, r.bvhRebuilds, r.bvhRefits);
        System.out.printf(Locale.ROOT, "    - traversal      : %.3f ms (%.1f%%)\n", r.meanTraversalMs, 100.0 * r.meanTraversalMs / r.meanMs);
        System.out.printf(Locale.ROOT, "    - candidateFilter: %.3f ms (%.1f%%)\n", r.meanFilteringMs, 100.0 * r.meanFilteringMs / r.meanMs);
        System.out.printf(Locale.ROOT, "    - ccdExecution   : %.3f ms (%.1f%%)\n", r.meanCcdMs, 100.0 * r.meanCcdMs / r.meanMs);
        System.out.printf(Locale.ROOT, "    - contactCorrect : %.3f ms (%.1f%%)\n", r.meanCorrectionMs, 100.0 * r.meanCorrectionMs / r.meanMs);
        System.out.printf(Locale.ROOT, "  Cache & Narrowphase Counters:\n");
        System.out.printf(Locale.ROOT, "    - queryCount          : %d\n", r.queries);
        System.out.printf(Locale.ROOT, "    - cacheProbes         : %d\n", r.cacheProbes);
        System.out.printf(Locale.ROOT, "    - cacheKeyHits        : %d (%.1f%%)\n", r.cacheKeyHits, r.cacheProbes > 0 ? 100.0 * r.cacheKeyHits / r.cacheProbes : 0.0);
        System.out.printf(Locale.ROOT, "    - cacheCertifiedHits  : %d (%.1f%% of probes)\n", r.cacheCertifiedHits, r.cacheProbes > 0 ? 100.0 * r.cacheCertifiedHits / r.cacheProbes : 0.0);
        System.out.printf(Locale.ROOT, "    - cacheSlotCollisions : %d (%.1f%% of probes)\n", r.cacheSlotCollisions, r.cacheProbes > 0 ? 100.0 * r.cacheSlotCollisions / r.cacheProbes : 0.0);
        System.out.printf(Locale.ROOT, "    - geomMidpointHits    : %d\n", r.geomMidpointHits);
        System.out.printf(Locale.ROOT, "    - geomNormalHits      : %d\n", r.geomNormalHits);
        System.out.printf(Locale.ROOT, "    - fullCcdCalls        : %d (%.1f%% of queries)\n", r.fullCcdCalls, r.queries > 0 ? 100.0 * r.fullCcdCalls / r.queries : 0.0);
        System.out.printf(Locale.ROOT, "    - contacts / barriers / corrections : %d / %d / %d\n", r.contacts,r.unresolved,r.corrections);
        System.out.printf(Locale.ROOT, "  Broadphase Candidate Rejection:\n");
        System.out.printf(Locale.ROOT, "    - vertex candidates   : tested = %d, rejectedOneRing = %d (%.1f%%)\n",
                r.vertexTested, r.vertexRejectedOneRing, r.vertexTested > 0 ? 100.0 * r.vertexRejectedOneRing / r.vertexTested : 0.0);
        System.out.printf(Locale.ROOT, "    - edge candidates     : tested = %d, rejectedCanonical = %d (%.1f%%), rejectedOneRing = %d (%.1f%%)\n",
                r.edgeTested, r.edgeRejectedCanonical, r.edgeTested > 0 ? 100.0 * r.edgeRejectedCanonical / r.edgeTested : 0.0,
                r.edgeRejectedOneRing, r.edgeTested > 0 ? 100.0 * r.edgeRejectedOneRing / r.edgeTested : 0.0);
        System.out.printf(Locale.ROOT, "  Memory Allocations:\n");
        System.out.printf(Locale.ROOT, "    - Steady-state allocation : %d bytes (0-byte contract: %s)\n",
                r.steadyStateAllocBytes, r.steadyStateAllocBytes == 0 ? "PASSED" : "FAILED");
        System.out.printf(Locale.ROOT, "    - Topology-change alloc   : %d bytes\n", r.topologyAllocBytes);
        System.out.printf(Locale.ROOT, "  Deterministic Checksum      : 0x%016X\n", r.positionChecksum);
    }
}
