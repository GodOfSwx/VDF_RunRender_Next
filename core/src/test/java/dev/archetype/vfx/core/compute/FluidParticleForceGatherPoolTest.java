package dev.archetype.vfx.core.compute;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FluidParticleForceGatherPoolTest {
    private static final String WORKER_PREFIX = "vdf-fluid-gather-";

    @Test
    void directParticleGatherMatchesScalarRawBitsAcrossPartitions() {
        for (int workerCount = 1; workerCount <= FluidParticleForceGatherPool.MAX_WORKERS; workerCount++) {
            try (FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(workerCount)) {
                for (int count : new int[]{255, 256, 257, 512, 1024}) {
                    float[][] inputs = inputs(count, 0x71_2A_539DL + count);
                    float[][] actual = accumulators(count);
                    float[][] expected = accumulators(count);

                    boolean gathered = pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3],
                            inputs[4], inputs[5], actual[0], actual[1], actual[2],
                            0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f);
                    if (count == 255) {
                        assertFalse(gathered, "below-threshold input must remain on the scalar path");
                        continue;
                    }

                    assertTrue(gathered);
                    scalarReference(count, inputs, expected, 0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f);

                    assertRawEqual(expected[0], actual[0], "x acceleration n=" + count + " workers=" + workerCount);
                    assertRawEqual(expected[1], actual[1], "y acceleration n=" + count + " workers=" + workerCount);
                    assertRawEqual(expected[2], actual[2], "z acceleration n=" + count + " workers=" + workerCount);
                }
                float[] tooLarge = new float[1025];
                assertFalse(pool.gatherAndAccumulate(1025, tooLarge, tooLarge, tooLarge, tooLarge, tooLarge,
                        tooLarge, tooLarge, tooLarge, tooLarge, 0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f),
                        "oversize input must leave the bounded scratch path");
            }
        }
    }

    @Test
    void directParticleGatherPreservesAxisCutoffAndSignedZeroCases() {
        for (int workerCount = 1; workerCount <= FluidParticleForceGatherPool.MAX_WORKERS; workerCount++) {
            int count = 257;
            float[][] inputs = axisBoundaryInputs(count);
            float[][] actual = accumulators(count);
            float[][] expected = accumulators(count);
            try (FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(workerCount)) {
                assertTrue(pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3],
                        inputs[4], inputs[5], actual[0], actual[1], actual[2],
                        0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
            }
            scalarReference(count, inputs, expected, 0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f);
            assertRawEqual(expected[0], actual[0], "axis/cutoff gather x, workers=" + workerCount);
            assertRawEqual(expected[1], actual[1], "axis/cutoff gather y, workers=" + workerCount);
            assertRawEqual(expected[2], actual[2], "axis/cutoff gather z, workers=" + workerCount);
        }
    }

    @Test
    void closedPoolRestartsAndCloseIsIdempotent() {
        int baselineWorkers = workerCount();
        FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2);
        float[][] inputs = inputs(257, 0x4D_19L);
        try {
            float[][] acceleration = accumulators(257);
            assertTrue(pool.gatherAndAccumulate(257, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                    inputs[5], acceleration[0], acceleration[1], acceleration[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
            assertTrue(workerCount() >= baselineWorkers + 2);

            pool.close();
            assertEquals(baselineWorkers, workerCount(), "close must join every persistent preparation worker");
            pool.close();

            assertTrue(pool.gatherAndAccumulate(257, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                    inputs[5], acceleration[0], acceleration[1], acceleration[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
            assertTrue(workerCount() >= baselineWorkers + 2, "a closed pool must lazily restart on its next use");
        } finally {
            pool.close();
        }
        assertEquals(baselineWorkers, workerCount());
    }

    @Test
    void interruptedCallerWaitsForWorkersAndRestoresItsInterruptFlag() {
        try (FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2)) {
            int count = 1024;
            float[][] inputs = inputs(count, 0x29_77A1L);
            float[][] acceleration = accumulators(count);
            Thread.currentThread().interrupt();
            try {
                assertTrue(pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                        inputs[5], acceleration[0], acceleration[1], acceleration[2],
                        0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
                assertTrue(Thread.currentThread().isInterrupted(),
                        "the synchronous barrier must restore a caller interrupt after draining workers");
            } finally {
                Thread.interrupted();
            }
        }
    }

    @Test
    void shortInputFallsBackBeforeWorkerStartupWithoutPoisoningPool() {
        int baselineWorkers = workerCount();
        FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2);
        float[][] validInputs = inputs(257, 0x3A_1C4L);
        float[][] acceleration = accumulators(257);
        float[] shortInput = new float[200];
        try {
            assertFalse(pool.gatherAndAccumulate(257, shortInput, validInputs[1], validInputs[2],
                    validInputs[3], validInputs[4], validInputs[5],
                    acceleration[0], acceleration[1], acceleration[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
            assertEquals(baselineWorkers, workerCount(),
                    "invalid input must be rejected before worker startup");
            assertTrue(pool.gatherAndAccumulate(257, validInputs[0], validInputs[1], validInputs[2],
                    validInputs[3], validInputs[4], validInputs[5],
                    acceleration[0], acceleration[1], acceleration[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f),
                    "validation failure must not poison a healthy worker team");
        } finally {
            pool.close();
        }
        assertEquals(baselineWorkers, workerCount());
    }

    @Test
    void gatherFailureDrainsWorkersAndDoesNotCommitPartialAccelerations() {
        int baselineWorkers = workerCount();
        FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2, (start, end) -> {
            if (start > 0) throw new IllegalStateException("injected gather failure");
        });
        float[][] inputs = inputs(257, 0x5B_28L);
        float[][] actual = accumulators(257);
        float[][] before = {actual[0].clone(), actual[1].clone(), actual[2].clone()};
        try {
            assertFalse(pool.gatherAndAccumulate(257, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                    inputs[5], actual[0], actual[1], actual[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f),
                    "a failed gather must allow the backend's scalar fallback");
            assertRawEqual(before[0], actual[0], "failed gather x must remain untouched before fallback");
            assertRawEqual(before[1], actual[1], "failed gather y must remain untouched before fallback");
            assertRawEqual(before[2], actual[2], "failed gather z must remain untouched before fallback");
            assertEquals(baselineWorkers, workerCount(), "failure must drain and join every worker");
            assertFalse(pool.gatherAndAccumulate(257, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                    inputs[5], actual[0], actual[1], actual[2],
                    0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f),
                    "failed worker team must stay disabled until close");
        } finally {
            pool.close();
        }
        assertEquals(baselineWorkers, workerCount());
    }

    @Test
    void fatalWorkerErrorTakesPrecedenceOverCallerRuntimeFailureAfterDrain() {
        int baselineWorkers = workerCount();
        RuntimeException callerFailure = new IllegalStateException("caller failure");
        Error workerFailure = new LinkageError("worker failure");
        FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2, (start, end) -> {
            if (start == 0) throw callerFailure;
            throw workerFailure;
        });
        float[][] inputs = inputs(257, 0x41_7C);
        float[][] actual = accumulators(257);
        float[][] before = {actual[0].clone(), actual[1].clone(), actual[2].clone()};
        try {
            assertSame(workerFailure, org.junit.jupiter.api.Assertions.assertThrows(Error.class,
                    () -> pool.gatherAndAccumulate(257, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                            inputs[5], actual[0], actual[1], actual[2],
                            0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f)));
            assertRawEqual(before[0], actual[0], "fatal failure x must not be committed");
            assertRawEqual(before[1], actual[1], "fatal failure y must not be committed");
            assertRawEqual(before[2], actual[2], "fatal failure z must not be committed");
            assertEquals(baselineWorkers, workerCount(), "fatal failure must drain all workers before throwing");
        } finally {
            pool.close();
        }
        assertEquals(baselineWorkers, workerCount());
    }

    @Test
    void shortDestinationFallsBackBeforeCommittingAnyParticleAcceleration() {
        int count = 257;
        FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2);
        float[][] inputs = inputs(count, 0x5A_77L);
        float[][] expected = accumulators(count);
        float[] shortX = Arrays.copyOf(expected[0], count - 1);
        float[] y = expected[1].clone();
        float[] z = expected[2].clone();
        int baselineWorkers = workerCount();
        try {
            assertFalse(pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                    inputs[5], shortX, y, z, 0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f),
                    "invalid result storage must select the scalar fallback before any result commit");
            assertRawEqual(Arrays.copyOf(expected[0], count - 1), shortX, "short x destination");
            assertRawEqual(expected[1], y, "unmodified y destination");
            assertRawEqual(expected[2], z, "unmodified z destination");
            assertEquals(baselineWorkers, workerCount(),
                    "validation must happen before worker startup or force gathering");
        } finally {
            pool.close();
        }
    }

    @Test
    void maximumGatherScratchStaysWithinTwentyKibibytesWithoutPairCache() {
        assertTrue(FluidParticleForceGatherPool.scratchBytesAtMaximumCapacity() + 4096L < 20L * 1024L,
                "the gather path must use only three fixed per-particle result arrays and bounded metadata");
    }

    @Test
    void fatalErrorTakesPrecedenceOverRuntimeFailureDuringDrain() {
        RuntimeException runtimeFailure = new IllegalStateException("runtime failure");
        Error callerError = new AssertionError("caller error");
        Error workerError = new LinkageError("worker error");

        assertSame(workerError, FluidParticleForceGatherPool.preferredFailure(runtimeFailure, workerError));
        assertSame(callerError, FluidParticleForceGatherPool.preferredFailure(callerError, runtimeFailure));
        assertSame(runtimeFailure, FluidParticleForceGatherPool.preferredFailure(runtimeFailure,
                new IllegalArgumentException("second runtime failure")));
        assertSame(workerError, FluidParticleForceGatherPool.preferredFailure(null, workerError));
    }

    @Test
    void warmedGatherAllocatesNoHeapOnCallerOrWorkers() {
        var genericBean = ManagementFactory.getThreadMXBean();
        assertTrue(genericBean instanceof com.sun.management.ThreadMXBean);
        var bean = (com.sun.management.ThreadMXBean) genericBean;
        assertTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);

        long[] baselineWorkerIds = workerThreadIds();
        try (FluidParticleForceGatherPool pool = new FluidParticleForceGatherPool(2)) {
            int count = 512;
            float[][] inputs = inputs(count, 0x71_2A_539DL);
            float[][] acceleration = accumulators(count);
            for (int i = 0; i < 24; i++) {
                Arrays.fill(acceleration[0], 0.0f);
                Arrays.fill(acceleration[1], -9.81f);
                Arrays.fill(acceleration[2], 0.0f);
                assertTrue(pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                        inputs[5], acceleration[0], acceleration[1], acceleration[2],
                        0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f));
            }

            long[] workerIds = workerThreadIds();
            long[] measuredIds = new long[workerIds.length + 1];
            measuredIds[0] = Thread.currentThread().threadId();
            int measuredCount = 1;
            for (long workerId : workerIds) {
                if (!contains(baselineWorkerIds, workerId)) {
                    measuredIds[measuredCount++] = workerId;
                }
            }
            assertTrue(measuredCount >= 3, "caller and both persistent workers must be present after warmup");
            long[] before = new long[measuredCount];
            long[] after = new long[measuredCount];
            for (int i = 1; i < measuredCount; i++) bean.getThreadAllocatedBytes(measuredIds[i]);
            for (int i = 1; i < measuredCount; i++) before[i] = bean.getThreadAllocatedBytes(measuredIds[i]);
            before[0] = bean.getThreadAllocatedBytes(measuredIds[0]);

            boolean gatheredEveryTick = true;
            for (int i = 0; i < 100; i++) {
                Arrays.fill(acceleration[0], 0.0f);
                Arrays.fill(acceleration[1], -9.81f);
                Arrays.fill(acceleration[2], 0.0f);
                gatheredEveryTick &= pool.gatherAndAccumulate(count, inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                        inputs[5], acceleration[0], acceleration[1], acceleration[2],
                        0.35f, 0.35f * 0.35f, 0.0175f, 250_000.0f);
            }
            after[0] = bean.getThreadAllocatedBytes(measuredIds[0]);
            for (int i = 1; i < measuredCount; i++) after[i] = bean.getThreadAllocatedBytes(measuredIds[i]);

            boolean zeroAllocation = gatheredEveryTick;
            long allocatedThreadId = -1L;
            long allocatedBytes = 0L;
            for (int i = 0; i < measuredCount; i++) {
                long delta = after[i] - before[i];
                if (delta != 0L) {
                    zeroAllocation = false;
                    allocatedThreadId = measuredIds[i];
                    allocatedBytes = delta;
                }
            }
            var allocatedThreadInfo = allocatedThreadId < 0L ? null : bean.getThreadInfo(allocatedThreadId);
            String allocatedThreadName = allocatedThreadInfo == null ? "unknown" : allocatedThreadInfo.getThreadName();
            assertTrue(zeroAllocation, "gathered=" + gatheredEveryTick + ", thread=" + allocatedThreadId
                    + " (" + allocatedThreadName + "), allocatedBytes=" + allocatedBytes);
        }
    }

    private static float[][] inputs(int count, long seed) {
        float[][] input = new float[6][count];
        Random random = new Random(seed);
        for (int i = 0; i < count; i++) {
            input[0][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.30f;
            input[1][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.30f;
            input[2][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.30f;
            input[3][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.05f;
            input[4][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.05f;
            input[5][i] = (random.nextFloat() * 2.0f - 1.0f) * 0.05f;
        }
        input[0][0] = 0.0f;
        input[1][0] = 0.0f;
        input[2][0] = 0.0f;
        input[0][1] = 0.35f;
        input[1][1] = 0.0f;
        input[2][1] = 0.0f;
        input[0][2] = Math.nextDown(0.35f);
        input[1][2] = 0.0f;
        input[2][2] = 0.0f;
        input[0][3] = 0.00005f;
        input[1][3] = 0.0f;
        input[2][3] = 0.0f;
        input[0][4] = 0.2f;
        input[1][4] = 0.2f;
        input[2][4] = 0.2f;
        input[0][5] = 0.0f;
        input[1][5] = 0.0f;
        input[2][5] = 0.0f;
        input[0][6] = -0.0f;
        input[1][6] = 0.0f;
        input[2][6] = -0.0f;
        input[0][count - 1] = 10.0f;
        input[1][count - 1] = 0.0f;
        input[2][count - 1] = 0.0f;
        return input;
    }

    private static float[][] axisBoundaryInputs(int count) {
        float[][] input = inputs(count, 0x26_10_23L);
        float[][] positions = {input[0], input[1], input[2]};
        float[][] velocities = {input[3], input[4], input[5]};
        for (int axis = 0; axis < 3; axis++) {
            Arrays.fill(positions[axis], 20.0f + axis);
            Arrays.fill(velocities[axis], 0.0f);
        }
        setPoint(positions, 0, -0.0f, +0.0f, -0.0f);
        setPoint(positions, 1, 0.0f, 0.0f, 0.0f); // Coincident: density accepts, force gather rejects.
        setPoint(positions, 2, 0.35f, 0.0f, 0.0f); // Exact x cutoff.
        setPoint(positions, 3, 0.0f, 0.35f, 0.0f); // Exact y cutoff.
        setPoint(positions, 4, 0.0f, 0.0f, 0.35f); // Exact z cutoff.
        setPoint(positions, 5, Math.nextDown(0.35f), 0.0f, 0.0f);
        setPoint(positions, 6, 0.0f, Math.nextDown(0.35f), 0.0f);
        setPoint(positions, 7, 0.0f, 0.0f, Math.nextDown(0.35f));
        setPoint(positions, 8, 0.00005f, 0.0f, 0.0f); // Below the force epsilon.
        setPoint(positions, 9, 0.0f, 0.00005f, 0.0f);
        setPoint(positions, 10, 0.0f, 0.0f, 0.00005f);
        setPoint(positions, 11, -0.17f, 0.18f, 0.0f);
        setPoint(positions, 12, 0.0f, -0.17f, 0.18f);
        setPoint(positions, 13, 0.18f, 0.0f, -0.17f);
        setPoint(positions, 14, -0.0f, -0.0f, +0.0f);

        input[3][0] = -0.0f;
        input[4][0] = +0.0f;
        input[5][0] = -0.0f;
        for (int i = 1; i < 15; i++) {
            input[3][i] = (i % 3 - 1) * 0.013f;
            input[4][i] = (i % 4 - 2) * -0.017f;
            input[5][i] = (i % 5 - 2) * 0.019f;
        }
        return input;
    }

    private static void setPoint(float[][] positions, int index, float x, float y, float z) {
        positions[0][index] = x;
        positions[1][index] = y;
        positions[2][index] = z;
    }

    private static float[][] accumulators(int count) {
        float[][] values = new float[3][count];
        for (int i = 0; i < count; i++) {
            values[0][i] = (i % 31 - 15) * 0.001f;
            values[1][i] = -9.81f + (i % 17 - 8) * 0.001f;
            values[2][i] = (i % 23 - 11) * 0.001f;
        }
        values[0][count - 1] = -0.0f;
        values[1][count - 1] = -0.0f;
        return values;
    }

    private static void scalarReference(int count, float[][] inputs, float[][] acceleration,
                                        float h, float h2, float viscosityScale, float densityProduct) {
        float[] px = inputs[0], py = inputs[1], pz = inputs[2];
        float[] vx = inputs[3], vy = inputs[4], vz = inputs[5];
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                float rx = px[i] - px[j];
                float ry = py[i] - py[j];
                float rz = pz[i] - pz[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2 && r2 > 1e-8f) {
                    float r = (float) Math.sqrt(r2);
                    float hr = h - r;
                    float viscosityNumerator = viscosityScale * hr;
                    float visc = viscosityNumerator / densityProduct;
                    float fx = 0.0f * rx + visc * (vx[j] - vx[i]);
                    float fy = 0.0f * ry + visc * (vy[j] - vy[i]);
                    float fz = 0.0f * rz + visc * (vz[j] - vz[i]);
                    acceleration[0][i] += fx;
                    acceleration[1][i] += fy;
                    acceleration[2][i] += fz;
                    acceleration[0][j] -= fx;
                    acceleration[1][j] -= fy;
                    acceleration[2][j] -= fz;
                }
            }
        }
    }

    private static void assertRawEqual(float[] expected, float[] actual, String label) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(actual[i]),
                    label + " at " + i);
        }
    }

    private static int workerCount() {
        int count = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.isAlive() && thread.getName().startsWith(WORKER_PREFIX)) count++;
        }
        return count;
    }

    private static long[] workerThreadIds() {
        long[] allIds = ManagementFactory.getThreadMXBean().getAllThreadIds();
        var infos = ManagementFactory.getThreadMXBean().getThreadInfo(allIds, 0);
        long[] ids = new long[allIds.length];
        int count = 0;
        for (int i = 0; i < allIds.length; i++) {
            if (infos[i] != null && infos[i].getThreadName().startsWith(WORKER_PREFIX)) ids[count++] = allIds[i];
        }
        return Arrays.copyOf(ids, count);
    }

    private static boolean contains(long[] values, long target) {
        for (long value : values) if (value == target) return true;
        return false;
    }
}
