package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Bounds3;
import dev.archetype.vfx.core.ConformingTetrahedronMesher;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-E/F Phase 2: ProceduralMeshCache and Lifecycle Regression Suite.
 *
 * Verifies:
 * 1. Immutability and byte size tracking of ProceduralMeshData.
 * 2. Deep structural content equality of MeshCacheKey (preventing 64-bit hash collisions).
 * 3. LRU eviction by entry count and byte capacity.
 * 4. Instance Pinning safety (pinned meshes cannot be evicted by LRU and are excluded from unpinned quota).
 * 5. Bounded ThreadPoolExecutor and queue saturation rejection.
 * 6. In-flight task deduplication and guaranteed cleanup in all scenarios (success, error, cancel).
 * 7. Revision invalidation and atomic synchronized publication (discarding stale builds).
 */
class ProceduralMeshCacheTest {

    private ProceduralMeshCache cache;

    @BeforeEach
    void setUp() {
        cache = new ProceduralMeshCache();
    }

    @AfterEach
    void tearDown() {
        if (cache != null) {
            cache.close();
        }
    }

    private static Model.MetaballMeshGeometry metaballGeom(double x1, double r1, double x2, double r2, double smoothness) {
        var b1 = new Model.MetaballBall(new Model.Vec3(x1, 0, 0), r1);
        var b2 = new Model.MetaballBall(new Model.Vec3(x2, 0, 0), r2);
        return new Model.MetaballMeshGeometry(List.of(b1, b2), smoothness, 16);
    }

    private static ProceduralMeshCache.MeshCacheKey key(long rev, long hash, Model.GeometrySpec geom) {
        return new ProceduralMeshCache.MeshCacheKey(rev, hash, 16, Model.SdfNormalMode.SMOOTH, geom);
    }

    @Test
    void payloadImmutabilityAndAccessors() {
        int triangles = 2;
        float[] v = new float[triangles * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX];
        v[0] = 1.0f; v[1] = 2.0f; v[2] = 3.0f; // pos 0
        v[3] = 0.0f; v[4] = 1.0f; v[5] = 0.0f; // norm 0
        v[6] = 0.5f; v[7] = 0.25f; // uv 0

        Bounds3 bounds = new Bounds3();
        bounds.include(1.0, 2.0, 3.0);
        ProceduralMeshData data = new ProceduralMeshData(v, triangles, bounds);

        // Mutating external array must NOT affect internal data
        v[0] = 999.0f;
        assertEquals(1.0f, data.positionX(0, 0), 1e-6f, "Internal positionX must remain immutable");
        assertEquals(2.0f, data.positionY(0, 0), 1e-6f);
        assertEquals(3.0f, data.positionZ(0, 0), 1e-6f);
        assertEquals(0.0f, data.normalX(0, 0), 1e-6f);
        assertEquals(1.0f, data.normalY(0, 0), 1e-6f);
        assertEquals(0.0f, data.normalZ(0, 0), 1e-6f);
        assertEquals(0.5f, data.u(0, 0), 1e-6f);
        assertEquals(0.25f, data.v(0, 0), 1e-6f);

        long expectedBytes = (long) triangles * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX * Float.BYTES;
        assertEquals(expectedBytes, data.byteSize());
    }

    @Test
    void cacheKeyStructuralContentEquality() {
        var geomA = metaballGeom(0.0, 1.0, 2.0, 1.0, 0.5);
        var geomB = metaballGeom(0.0, 1.0, 2.0, 1.0, 0.5); // Identical structure
        var geomC = metaballGeom(0.0, 1.0, 2.5, 1.0, 0.5); // Different ball position

        var keyA = key(1L, 100L, geomA);
        var keyB = key(1L, 100L, geomB);
        var keyC_sameHash = key(1L, 100L, geomC); // Simulated 64-bit hash collision!

        assertEquals(keyA, keyB, "Keys with identical structural content must be equal");
        assertEquals(keyA.hashCode(), keyB.hashCode());

        assertNotEquals(keyA, keyC_sameHash, "Keys with same hash but different structural content must NOT be equal");

        var keyDiffRev = key(2L, 100L, geomA);
        assertNotEquals(keyA, keyDiffRev, "Different revision must not be equal");

        var keyDiffRes = new ProceduralMeshCache.MeshCacheKey(1L, 100L, 24, Model.SdfNormalMode.SMOOTH, geomA);
        assertNotEquals(keyA, keyDiffRes, "Different resolution must not be equal");

        var keyDiffMode = new ProceduralMeshCache.MeshCacheKey(1L, 100L, 16, Model.SdfNormalMode.FLAT, geomA);
        assertNotEquals(keyA, keyDiffMode, "Different normal mode must not be equal");
    }

    @Test
    void unpinnedLruEvictionByEntryCount() {
        // Cache with max 3 entries
        try (var smallCache = new ProceduralMeshCache(10_000_000L, 3, 1L)) {
            var k1 = key(1L, 1L, metaballGeom(1, 1, 2, 1, 0.1));
            var k2 = key(1L, 2L, metaballGeom(2, 1, 3, 1, 0.1));
            var k3 = key(1L, 3L, metaballGeom(3, 1, 4, 1, 0.1));
            var k4 = key(1L, 4L, metaballGeom(4, 1, 5, 1, 0.1));

            var m1 = ProceduralMeshData.fixtureMesh(1);
            var m2 = ProceduralMeshData.fixtureMesh(1);
            var m3 = ProceduralMeshData.fixtureMesh(1);
            var m4 = ProceduralMeshData.fixtureMesh(1);

            smallCache.put(k1, m1);
            smallCache.put(k2, m2);
            smallCache.put(k3, m3);
            assertEquals(3, smallCache.unpinnedEntryCount());

            // Adding 4th entry evicts k1 (the LRU entry)
            smallCache.put(k4, m4);
            assertEquals(3, smallCache.unpinnedEntryCount());
            assertNull(smallCache.get(k1), "k1 should have been evicted by LRU");
            assertNotNull(smallCache.get(k2));
            assertNotNull(smallCache.get(k3));
            assertNotNull(smallCache.get(k4));

            // Accessing k2 makes it MRU
            smallCache.get(k2);

            // Adding k5 should evict k3 (now the oldest LRU), not k2
            var k5 = key(1L, 5L, metaballGeom(5, 1, 6, 1, 0.1));
            smallCache.put(k5, ProceduralMeshData.fixtureMesh(1));

            assertNull(smallCache.get(k3), "k3 should have been evicted instead of accessed k2");
            assertNotNull(smallCache.get(k2), "k2 was accessed and must remain");
            assertNotNull(smallCache.get(k4));
            assertNotNull(smallCache.get(k5));
        }
    }

    @Test
    void unpinnedLruEvictionByByteLimit() {
        var m1 = ProceduralMeshData.fixtureMesh(10); // 10 * 3 * 8 * 4 = 960 bytes
        long singleSize = m1.byteSize();
        long maxBytes = singleSize * 2L + 50L; // can hold at most 2 meshes

        try (var smallCache = new ProceduralMeshCache(maxBytes, 10, 1L)) {
            var k1 = key(1L, 1L, metaballGeom(1, 1, 2, 1, 0.1));
            var k2 = key(1L, 2L, metaballGeom(2, 1, 3, 1, 0.1));
            var k3 = key(1L, 3L, metaballGeom(3, 1, 4, 1, 0.1));

            smallCache.put(k1, m1);
            smallCache.put(k2, ProceduralMeshData.fixtureMesh(10));
            assertEquals(singleSize * 2, smallCache.unpinnedBytes());

            // Adding 3rd mesh causes total to exceed maxBytes, so k1 is evicted
            smallCache.put(k3, ProceduralMeshData.fixtureMesh(10));
            assertTrue(smallCache.unpinnedBytes() <= maxBytes, "Unpinned bytes must be within limit");
            assertNull(smallCache.get(k1), "k1 must be evicted to satisfy byte capacity");
            assertNotNull(smallCache.get(k2));
            assertNotNull(smallCache.get(k3));
        }
    }

    @Test
    void pinningProtectsFromLruEviction() {
        try (var smallCache = new ProceduralMeshCache(10_000_000L, 2, 1L)) {
            var k1 = key(1L, 1L, metaballGeom(1, 1, 2, 1, 0.1));
            var k2 = key(1L, 2L, metaballGeom(2, 1, 3, 1, 0.1));
            var k3 = key(1L, 3L, metaballGeom(3, 1, 4, 1, 0.1));
            var k4 = key(1L, 4L, metaballGeom(4, 1, 5, 1, 0.1));

            smallCache.put(k1, ProceduralMeshData.fixtureMesh(5));
            smallCache.pin(k1);
            assertTrue(smallCache.isPinned(k1));
            assertEquals(0, smallCache.unpinnedEntryCount(), "Pinned mesh is excluded from unpinned entry count");
            assertEquals(0L, smallCache.unpinnedBytes(), "Pinned mesh is excluded from unpinned byte budget");
            assertEquals(1, smallCache.totalEntryCount());

            // Add k2, k3, k4. Capacity for unpinned is 2.
            smallCache.put(k2, ProceduralMeshData.fixtureMesh(5));
            smallCache.put(k3, ProceduralMeshData.fixtureMesh(5));
            smallCache.put(k4, ProceduralMeshData.fixtureMesh(5));

            // k1 must NOT be evicted because it is PINNED!
            assertNotNull(smallCache.get(k1), "Pinned mesh must never be evicted by unpinned LRU");
            assertEquals(1, smallCache.totalEntryCount() - smallCache.unpinnedEntryCount());

            // Unpin k1: now transitions back to unpinned pool
            smallCache.unpin(k1);
            assertFalse(smallCache.isPinned(k1));
            // Since k1 returned to unpinned pool and unpinned limit is 2, it is evaluated by LRU
            assertTrue(smallCache.unpinnedEntryCount() <= 2);
        }
    }

    @Test
    void boundedQueueSaturationRejectsWhenFull() throws Exception {
        CountDownLatch workerBlocker = new CountDownLatch(1);
        CountDownLatch startedLatch = new CountDownLatch(ProceduralMeshCache.WORKER_THREADS);

        try {
            // Fill 2 worker threads with blocking tasks
            for (int i = 0; i < ProceduralMeshCache.WORKER_THREADS; i++) {
                final int idx = i;
                cache.getOrBuildAsync(key(1L, idx, metaballGeom(idx, 1, idx + 1, 1, 0.1)), () -> {
                    startedLatch.countDown();
                    try {
                        workerBlocker.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {}
                    return ProceduralMeshData.fixtureMesh(1);
                });
            }

            assertTrue(startedLatch.await(2, TimeUnit.SECONDS), "Workers should start executing");

            // Fill the queue capacity (16 slots)
            for (int i = 0; i < ProceduralMeshCache.QUEUE_CAPACITY; i++) {
                final int idx = i + 10;
                cache.getOrBuildAsync(key(1L, idx, metaballGeom(idx, 1, idx + 1, 1, 0.1)), () ->
                        ProceduralMeshData.fixtureMesh(1));
            }

            // The 19th task (2 workers + 16 queue = 18 full) must be rejected with saturation exception
            var overflowKey = key(1L, 999L, metaballGeom(40, 1, 41, 1, 0.1));
            CompletableFuture<ProceduralMeshData> overflowFuture = cache.getOrBuildAsync(overflowKey, () ->
                    ProceduralMeshData.fixtureMesh(1));

            ExecutionException ex = assertThrows(ExecutionException.class, () ->
                    overflowFuture.get(1, TimeUnit.SECONDS));
            assertInstanceOf(RejectedExecutionException.class, ex.getCause());
            assertTrue(ex.getCause().getMessage().contains("MESH_QUEUE_SATURATED"),
                    "Rejection must indicate MESH_QUEUE_SATURATED");
        } finally {
            workerBlocker.countDown();
        }
    }

    @Test
    void inFlightDeduplicationAndGuaranteedCleanup() throws Exception {
        CountDownLatch holdLatch = new CountDownLatch(1);
        var k = key(1L, 50L, metaballGeom(50, 1, 51, 1, 0.1));
        AtomicInteger buildCalls = new AtomicInteger(0);

        // Multiple concurrent async calls for the same key
        CompletableFuture<ProceduralMeshData> f1 = cache.getOrBuildAsync(k, () -> {
            buildCalls.incrementAndGet();
            try {
                holdLatch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return ProceduralMeshData.fixtureMesh(2);
        });

        CompletableFuture<ProceduralMeshData> f2 = cache.getOrBuildAsync(k, () -> {
            buildCalls.incrementAndGet();
            return ProceduralMeshData.fixtureMesh(2);
        });

        assertSame(f1, f2, "Concurrent requests for same key must share the identical Future");
        assertEquals(1, cache.inFlightCount(), "Exactly 1 in-flight build should be registered");

        holdLatch.countDown();
        ProceduralMeshData res1 = f1.get(2, TimeUnit.SECONDS);
        ProceduralMeshData res2 = f2.get(2, TimeUnit.SECONDS);
        assertSame(res1, res2);
        assertEquals(1, buildCalls.get(), "Builder must be invoked exactly once");

        // After completion, in-flight build map must be clean
        assertEquals(0, cache.inFlightCount(), "In-flight map must be cleaned up on completion");
    }

    @Test
    void inFlightCleanupOnException() throws Exception {
        var kErr = key(1L, 60L, metaballGeom(60, 1, 61, 1, 0.1));
        CompletableFuture<ProceduralMeshData> fErr = cache.getOrBuildAsync(kErr, () -> {
            throw new RuntimeException("Simulated meshing error");
        });

        assertThrows(ExecutionException.class, () -> fErr.get(2, TimeUnit.SECONDS));
        assertEquals(0, cache.inFlightCount(), "In-flight map must clean up on exception");
    }

    @Test
    void inFlightCleanupOnCancellation() throws Exception {
        CountDownLatch pause = new CountDownLatch(1);
        var kCancel = key(1L, 65L, metaballGeom(65, 1, 66, 1, 0.1));
        CompletableFuture<ProceduralMeshData> fCancel = cache.getOrBuildAsync(kCancel, () -> {
            try {
                pause.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return ProceduralMeshData.fixtureMesh(1);
        });

        assertEquals(1, cache.inFlightCount(), "Task should be in-flight");
        fCancel.cancel(true);
        assertTrue(fCancel.isCancelled(), "Future must be cancelled");
        assertEquals(0, cache.inFlightCount(), "In-flight map must clean up on cancellation");
        pause.countDown();
    }

    @Test
    void cancelledTaskCannotOverwriteNewerBuildOnSameKey() throws Exception {
        CountDownLatch latchA = new CountDownLatch(1);
        CountDownLatch startedA = new CountDownLatch(1);
        var k = key(1L, 68L, metaballGeom(68, 1, 69, 1, 0.1));

        ProceduralMeshData meshA = ProceduralMeshData.fixtureMesh(1);
        ProceduralMeshData meshB = ProceduralMeshData.fixtureMesh(2);

        // 1. Start build A (blocking inside builder)
        CompletableFuture<ProceduralMeshData> futureA = cache.getOrBuildAsync(k, () -> {
            startedA.countDown();
            try {
                latchA.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return meshA;
        });

        assertTrue(startedA.await(2, TimeUnit.SECONDS), "Build A must start");

        // 2. Cancel build A
        futureA.cancel(true);
        assertTrue(futureA.isCancelled());

        // 3. Start build B on the same key and let it complete
        CompletableFuture<ProceduralMeshData> futureB = cache.getOrBuildAsync(k, () -> meshB);
        ProceduralMeshData resB = futureB.get(2, TimeUnit.SECONDS);
        assertSame(meshB, resB, "Future B must return mesh B");
        assertSame(meshB, cache.get(k), "Cache must contain mesh B from build B");

        // 4. Release build A so it finishes
        latchA.countDown();

        // Wait until worker A thread has completely executed its finally block
        if (futureA instanceof ProceduralMeshCache.BuildFuture bf) {
            bf.workerDone().get(5, TimeUnit.SECONDS);
        }
        assertTrue(cache.awaitAllWorkersDone(5, TimeUnit.SECONDS), "Worker A must finish execution");

        // Build A must NOT overwrite mesh B in the cache!
        assertSame(meshB, cache.get(k), "Cache must NOT be overwritten by cancelled build A");
        assertTrue(futureA.isCancelled());
    }

    @Test
    void cancelRightBeforeCommitRevokesPublication() throws Exception {
        CountDownLatch builderFinished = new CountDownLatch(1);
        CountDownLatch allowWorkerCommit = new CountDownLatch(1);
        var k = key(1L, 101L, metaballGeom(10, 1, 11, 1, 0.1));

        CompletableFuture<ProceduralMeshData> future = cache.getOrBuildAsync(k, () -> {
            ProceduralMeshData data = ProceduralMeshData.fixtureMesh(1);
            builderFinished.countDown();
            try {
                allowWorkerCommit.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return data;
        });

        // Wait until builder has completed and is waiting at the commit door
        assertTrue(builderFinished.await(2, TimeUnit.SECONDS), "Builder must produce mesh");

        // Cancel while worker is at the commit door
        boolean cancelled = future.cancel(true);
        assertTrue(cancelled, "Cancel must return true before commit");
        assertTrue(future.isCancelled(), "Future must be marked cancelled");

        // Allow worker to proceed to publication block
        allowWorkerCommit.countDown();

        // Await worker thread completion
        if (future instanceof ProceduralMeshCache.BuildFuture bf) {
            bf.workerDone().get(5, TimeUnit.SECONDS);
        }
        assertTrue(cache.awaitAllWorkersDone(5, TimeUnit.SECONDS), "Worker must finish");

        // Assert cancel won: no publication in cache!
        assertNull(cache.get(k), "Cancelled task must NOT publish to cache");
        assertEquals(0, cache.inFlightCount(), "inFlightCount must be 0");
    }

    @Test
    void commitWinsRacePreventsSubsequentCancelFromSucceeding() throws Exception {
        var k = key(1L, 102L, metaballGeom(12, 1, 13, 1, 0.1));
        CompletableFuture<ProceduralMeshData> future = cache.getOrBuildAsync(k, () ->
                ProceduralMeshData.fixtureMesh(1));

        ProceduralMeshData res = future.get(2, TimeUnit.SECONDS);
        assertNotNull(res);
        assertNotNull(cache.get(k));

        // When commit won, subsequent cancel MUST return false and must NOT cancel future
        boolean cancelled = future.cancel(true);
        assertFalse(cancelled, "Cancel must return false when commit already won");
        assertFalse(future.isCancelled(), "Future must not be marked cancelled when commit won");
        assertNotNull(cache.get(k), "Cached payload must remain in cache");
    }

    @Test
    void futureCompletionCallbacksDoNotHoldPublicationLock() throws Exception {
        var k = key(1L, 103L, metaballGeom(14, 1, 15, 1, 0.1));
        CountDownLatch builderStarted = new CountDownLatch(1);
        CountDownLatch allowBuilderFinish = new CountDownLatch(1);

        CompletableFuture<ProceduralMeshData> future = cache.getOrBuildAsync(k, () -> {
            builderStarted.countDown();
            try {
                allowBuilderFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return ProceduralMeshData.fixtureMesh(1);
        });

        assertTrue(builderStarted.await(2, TimeUnit.SECONDS), "Builder must start execution");

        CountDownLatch callbackFinished = new CountDownLatch(1);
        CountDownLatch otherThreadFinished = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean otherThreadFinishedInsideCallback = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean otherThreadSucceeded = new java.util.concurrent.atomic.AtomicBoolean(false);

        future.thenAccept(data -> {
            try {
                // Verify from a DIFFERENT thread that publication lock is NOT held during completion callback
                Thread other = new Thread(() -> {
                    try {
                        cache.get(k);
                        otherThreadSucceeded.set(true);
                    } finally {
                        otherThreadFinished.countDown();
                    }
                });
                other.start();
                try {
                    // Must record await result INSIDE callback while callback is still executing!
                    boolean finished = otherThreadFinished.await(1, TimeUnit.SECONDS);
                    otherThreadFinishedInsideCallback.set(finished);
                    if (!finished) {
                        other.interrupt();
                    }
                } catch (InterruptedException ignored) {}
            } finally {
                callbackFinished.countDown();
            }
        });

        // Release builder to complete future and fire thenAccept
        allowBuilderFinish.countDown();

        future.get(3, TimeUnit.SECONDS);
        assertTrue(callbackFinished.await(3, TimeUnit.SECONDS), "Callback must execute and finish");
        assertTrue(otherThreadFinishedInsideCallback.get(),
                "Other thread MUST finish while INSIDE callback (publication lock must NOT be held during callback)");
        assertTrue(otherThreadSucceeded.get(), "Other thread must successfully acquire lock and query cache");
    }

    @Test
    void cancelCallbackRunsOutsidePublicationLock() throws Exception {
        var k = key(1L, 105L, metaballGeom(16, 1, 17, 1, 0.1));
        CountDownLatch builderStarted = new CountDownLatch(1);
        CountDownLatch allowBuilderFinish = new CountDownLatch(1);

        CompletableFuture<ProceduralMeshData> future = cache.getOrBuildAsync(k, () -> {
            builderStarted.countDown();
            try {
                allowBuilderFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return ProceduralMeshData.fixtureMesh(1);
        });

        assertTrue(builderStarted.await(2, TimeUnit.SECONDS), "Builder must start execution");

        CountDownLatch callbackFinished = new CountDownLatch(1);
        CountDownLatch otherThreadFinished = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean otherThreadFinishedInsideCallback = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean otherThreadSucceeded = new java.util.concurrent.atomic.AtomicBoolean(false);

        future.whenComplete((res, err) -> {
            try {
                // Verify from a DIFFERENT thread that publication lock is NOT held during cancellation callback
                Thread other = new Thread(() -> {
                    try {
                        cache.get(k);
                        otherThreadSucceeded.set(true);
                    } finally {
                        otherThreadFinished.countDown();
                    }
                });
                other.start();
                try {
                    // Must record await result INSIDE callback while callback is still executing!
                    boolean finished = otherThreadFinished.await(1, TimeUnit.SECONDS);
                    otherThreadFinishedInsideCallback.set(finished);
                    if (!finished) {
                        other.interrupt();
                    }
                } catch (InterruptedException ignored) {}
            } finally {
                callbackFinished.countDown();
            }
        });

        // Cancel the future on main thread
        boolean cancelled = future.cancel(true);
        assertTrue(cancelled, "Future cancel must return true");

        // Allow builder to exit after cancel
        allowBuilderFinish.countDown();

        assertTrue(callbackFinished.await(3, TimeUnit.SECONDS), "whenComplete callback must finish");
        assertTrue(otherThreadFinishedInsideCallback.get(),
                "Other thread MUST finish while INSIDE callback (publication lock must NOT be held during cancel callback)");
        assertTrue(otherThreadSucceeded.get(), "Other thread must successfully acquire lock and query cache during cancel callback");
    }

    @Test
    void closeCancelsInFlightAndQueuedTasksAndPreventsPostCloseWrites() throws Exception {
        CountDownLatch workerBlocker = new CountDownLatch(1);
        CountDownLatch workersStarted = new CountDownLatch(ProceduralMeshCache.WORKER_THREADS);

        // 1. Fill 2 workers with blocked tasks
        for (int i = 0; i < ProceduralMeshCache.WORKER_THREADS; i++) {
            final int idx = i;
            cache.getOrBuildAsync(key(1L, idx, metaballGeom(idx, 1, idx + 1, 1, 0.1)), () -> {
                workersStarted.countDown();
                try {
                    workerBlocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {}
                return ProceduralMeshData.fixtureMesh(1);
            });
        }

        assertTrue(workersStarted.await(2, TimeUnit.SECONDS), "Workers must be running");

        // 2. Submit a queued task
        var queuedKey = key(1L, 99L, metaballGeom(90, 1, 91, 1, 0.1));
        CompletableFuture<ProceduralMeshData> queuedFuture = cache.getOrBuildAsync(queuedKey, () ->
                ProceduralMeshData.fixtureMesh(1));

        assertFalse(queuedFuture.isDone(), "Queued task must not be done yet");

        // Unblock workers so they can terminate cleanly when close() interrupts and shuts down
        workerBlocker.countDown();

        // 3. Close the cache (awaits executor termination internally)
        cache.close();
        assertTrue(cache.isClosed());
        assertTrue(cache.awaitAllWorkersDone(5, TimeUnit.SECONDS), "All workers must be terminated");

        // Queued task must immediately be cancelled/done!
        assertTrue(queuedFuture.isDone(), "Queued task must be completed/cancelled upon close()");
        assertTrue(queuedFuture.isCancelled(), "Queued task must be cancelled upon close()");
        assertEquals(0, cache.inFlightCount(), "inFlightCount must be 0 after close()");
        assertEquals(0, cache.totalEntryCount(), "totalEntryCount must be 0 after close()");

        // 4. Post-close requests and writes must be rejected
        var postCloseKey = key(1L, 88L, metaballGeom(88, 1, 89, 1, 0.1));
        cache.put(postCloseKey, ProceduralMeshData.fixtureMesh(1));
        assertNull(cache.get(postCloseKey), "put() after close must be rejected");

        CompletableFuture<ProceduralMeshData> postCloseFuture = cache.getOrBuildAsync(postCloseKey, () ->
                ProceduralMeshData.fixtureMesh(1));
        assertTrue(postCloseFuture.isCompletedExceptionally(), "getOrBuildAsync after close must fail");
    }

    @Test
    void unpinWhenNotPinnedIsNoOpAndDoesNotCorruptAccounting() {
        var k = key(1L, 80L, metaballGeom(80, 1, 81, 1, 0.1));
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(1); // 96 bytes
        long meshBytes = mesh.byteSize();

        cache.put(k, mesh);
        assertEquals(meshBytes, cache.unpinnedBytes(), "Initial unpinned bytes must match mesh size");

        // Calling unpin() on an unpinned entry must be a strict no-op
        for (int i = 0; i < 5; i++) {
            cache.unpin(k);
            assertEquals(meshBytes, cache.unpinnedBytes(), "unpin() when count is 0 must NOT add bytes");
        }

        // Calling unpin() on a non-existent key must be a strict no-op
        var nonExistentKey = key(1L, 81L, metaballGeom(82, 1, 83, 1, 0.1));
        cache.unpin(nonExistentKey);
        assertEquals(meshBytes, cache.unpinnedBytes());

        // Pin the entry: unpinned bytes drops to 0
        cache.pin(k);
        assertTrue(cache.isPinned(k));
        assertEquals(0L, cache.unpinnedBytes());

        // Unpin once: transitions 1 -> 0, unpinned bytes restored to meshBytes
        cache.unpin(k);
        assertFalse(cache.isPinned(k));
        assertEquals(meshBytes, cache.unpinnedBytes());

        // Unpin again: count was 0, must be no-op!
        cache.unpin(k);
        assertEquals(meshBytes, cache.unpinnedBytes());
    }

    @Test
    void revisionInvalidationAndStalePublicationRejection() throws Exception {
        var kRev1 = key(1L, 70L, metaballGeom(70, 1, 71, 1, 0.1));
        cache.put(kRev1, ProceduralMeshData.fixtureMesh(1));
        assertNotNull(cache.get(kRev1));

        // Advance revision to 2
        cache.invalidateRevision(2L);
        assertEquals(2L, cache.currentRevision());

        // Previous unpinned meshes are purged
        assertNull(cache.get(kRev1), "Meshes from old revision must be purged on reload");

        // Attempting to put data with old revision is rejected
        cache.put(kRev1, ProceduralMeshData.fixtureMesh(1));
        assertNull(cache.get(kRev1), "Stale revision mesh put must be rejected");

        // Confirm task begins when revision is valid, then reload occurs, and completion is rejected
        CountDownLatch builderStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        var kStaleAsync = key(2L, 72L, metaballGeom(72, 1, 73, 1, 0.1));

        CompletableFuture<ProceduralMeshData> staleFuture = cache.getOrBuildAsync(kStaleAsync, () -> {
            builderStarted.countDown();
            try {
                allowFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return ProceduralMeshData.fixtureMesh(1);
        });

        // Latch confirms builder actually started under revision 2
        assertTrue(builderStarted.await(2, TimeUnit.SECONDS), "Builder must start execution");

        // Bump revision to 3 while builder was actively computing
        cache.invalidateRevision(3L);

        // Allow builder to finish
        allowFinish.countDown();

        assertThrows(CancellationException.class, () -> staleFuture.get(2, TimeUnit.SECONDS));
        assertNull(cache.get(kStaleAsync), "Stale build must not be published into the cache");
    }
}
