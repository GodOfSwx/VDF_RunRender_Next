package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ownership regression for the registry-owned procedural mesh cache.
 *
 * <p>The registry owns {@link ProceduralMeshCache}; shutting the client down must
 * release its build workers, queued work and retained payloads. The production hook
 * is source-verified in {@code VdfRunRenderClient.GameEvents.shutdown}; existing
 * lifecycle suites invoke that handler headlessly, but neither they nor this test prove
 * Minecraft delivered the event in a real client.
 *
 * <p>An independent registry instance is used so {@link VdfDefinitionRegistry#INSTANCE}
 * is never closed inside the suite.
 */
class VdfDefinitionRegistryCloseTest {

    private static Model.MetaballMeshGeometry metaballGeom() {
        return new Model.MetaballMeshGeometry(List.of(
                new Model.MetaballBall(new Model.Vec3(0, 0, 0), 1.0),
                new Model.MetaballBall(new Model.Vec3(2, 0, 0), 1.0)), 0.5, 16);
    }

    private static ProceduralMeshCache.MeshCacheKey key(long contentHash) {
        // The registry cache starts at revision 0, so a publishable key must carry 0.
        return new ProceduralMeshCache.MeshCacheKey(0L, contentHash, 16, Model.SdfNormalMode.SMOOTH, metaballGeom());
    }

    /**
     * Invokes the owner lifecycle through reflection so this regression compiles against
     * the pre-fix owner as well; the assertion below, not a missing symbol, is the red.
     */
    private static void closeOwner(VdfDefinitionRegistry registry) throws Exception {
        assertInstanceOf(AutoCloseable.class, (Object) registry,
                "the registry must expose owner lifecycle cleanup for the cache it owns");
        var close = registry.getClass().getMethod("close");
        close.invoke(registry);
    }

    @Test
    void ownerCloseStopsOwnedProceduralMeshCacheAndIsIdempotent() throws Exception {
        var registry = new VdfDefinitionRegistry();
        var cache = registry.proceduralMeshCache();
        var workerStarted = new CountDownLatch(1);
        var releaseWorker = new CountDownLatch(1);
        try {
            var inFlightKey = key(1L);
            CompletableFuture<ProceduralMeshData> inFlight = cache.getOrBuildAsync(inFlightKey, () -> {
                workerStarted.countDown();
                try {
                    releaseWorker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    // close() interrupts the worker; the fixture still returns a payload
                    // so the publication/cancellation path is exercised, not bypassed.
                }
                return ProceduralMeshData.fixtureMesh(1);
            });
            assertTrue(workerStarted.await(2, TimeUnit.SECONDS),
                    "the real cache worker must start and block inside the builder");
            assertEquals(1, cache.inFlightCount(), "the build must be registered as in flight");

            // RED on the old owner: no lifecycle hook existed, so the cache, its two
            // daemon workers and any in-flight build survived client shutdown.
            closeOwner(registry);

            assertTrue(cache.isClosed(), "owner close must close the owned cache");
            assertTrue(inFlight.isCancelled(),
                    "close must revoke the in-flight build's publication rights before the worker returns");
            assertTrue(cache.awaitAllWorkersDone(5, TimeUnit.SECONDS),
                    "the interrupted worker must finish and exit its finally block");
            assertEquals(0, cache.inFlightCount(), "no build may remain registered after close");
            assertEquals(0, cache.totalEntryCount(), "close must purge retained payloads");

            var postClose = cache.getOrBuildAsync(key(2L), () -> ProceduralMeshData.fixtureMesh(1));
            assertTrue(postClose.isCompletedExceptionally(), "a build requested after close must be rejected");
            assertFalse(postClose.isCancelled(), "rejection is a failed future, not a cancellation");

            closeOwner(registry); // repeated owner close must remain safe
            assertTrue(cache.isClosed(), "repeated owner close must stay a no-op");        } finally {
            releaseWorker.countDown();
            cache.close();
        }
    }

    @Test
    void ownerCloseDrainsQueuedWorkThatNeverRan() throws Exception {
        var registry = new VdfDefinitionRegistry();
        var cache = registry.proceduralMeshCache();
        var firstStarted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        try {
            // Two real workers plus one queued task: the queued task must never publish.
            for (int i = 0; i < ProceduralMeshCache.WORKER_THREADS; i++) {
                int id = i;
                cache.getOrBuildAsync(key(10L + id), () -> {
                    if (id == 0) firstStarted.countDown();
                    try {
                        releaseFirst.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    return ProceduralMeshData.fixtureMesh(1);
                });
            }
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS), "a worker must start");

            var queued = cache.getOrBuildAsync(key(20L), () -> {
                throw new AssertionError("queued build must never run after owner close");
            });
            assertFalse(queued.isDone(), "the queued task must still be pending before close");

            closeOwner(registry);

            assertTrue(queued.isDone(), "queued work must be completed by close");
            assertTrue(queued.isCancelled(), "queued work must be cancelled by close");
            assertTrue(cache.awaitAllWorkersDone(5, TimeUnit.SECONDS), "all workers must exit");
            assertEquals(0, cache.totalEntryCount());
        } finally {
            releaseFirst.countDown();
            cache.close();
        }
    }
}
