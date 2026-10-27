package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * G6-E/F Phase 2: Bounded Procedural Mesh Cache and Worker Queue.
 *
 * Requirements:
 * 1. Structural key equality: compares revision, content hash, resolution, normalMode,
 *    and deep structural content of GeometrySpec (eliminating 64-bit hash collisions).
 * 2. Unpinned capacity limits: max 64 entries and max 32 MB vertex bytes, evicted via LRU.
 * 3. Instance Pinning: active instances pin their mesh; pinned meshes are excluded from
 *    the 32 MB unpinned budget and cannot be evicted by LRU. Unpinning when count is 0 is a strict no-op.
 * 4. Bounded ThreadPoolExecutor: 2 workers, bounded ArrayBlockingQueue(16), rejecting with
 *    MESH_QUEUE_SATURATED when full.
 * 5. In-flight task deduplication & publication rights: each task has dedicated publication ownership.
 *    Cancellation atomically revokes publication rights under the publication lock. If commit wins,
 *    cancel returns false. Future completion (success, exception, cancel) is invoked strictly OUTSIDE
 *    the publication lock, preventing caller callbacks from running within the cache's critical section.
 * 6. Revision-synchronized publication & atomic close: stale tasks from older revisions are discarded.
 *    close() immediately cancels in-flight and queued tasks, marks the cache closed under the publication lock,
 *    drains and terminates the executor, and prevents post-close cache writes.
 * 7. Real worker execution tracking: tracks actual worker task execution in finally, providing exact
 *    per-task and all-task completion barriers for tests without relying on queue sentinels.
 */
public final class ProceduralMeshCache implements AutoCloseable {

    public static final long DEFAULT_MAX_UNPINNED_BYTES = 32L * 1024L * 1024L; // 32 MB
    public static final int DEFAULT_MAX_UNPINNED_ENTRIES = 64;
    public static final int WORKER_THREADS = 2;
    public static final int QUEUE_CAPACITY = 16;

    /**
     * Cache key with deep structural equality.
     */
    public record MeshCacheKey(
            long definitionRevision,
            long geometryContentHash,
            int resolution,
            Model.SdfNormalMode normalMode,
            Model.GeometrySpec geometrySpec
    ) {
        public MeshCacheKey {
            Objects.requireNonNull(normalMode, "normalMode");
            Objects.requireNonNull(geometrySpec, "geometrySpec");
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            MeshCacheKey that = (MeshCacheKey) o;
            return definitionRevision == that.definitionRevision &&
                    geometryContentHash == that.geometryContentHash &&
                    resolution == that.resolution &&
                    normalMode == that.normalMode &&
                    geometrySpec.equals(that.geometrySpec);
        }

        @Override
        public int hashCode() {
            return Objects.hash(definitionRevision, geometryContentHash, resolution, normalMode, geometrySpec);
        }
    }

    private enum TaskState {
        RUNNING,
        COMMITTED,
        CANCELLED,
        FAILED
    }

    private static final class BuildTask {
        final long taskId;
        final MeshCacheKey key;
        final BuildFuture future;
        final CompletableFuture<Void> workerDone = new CompletableFuture<>();
        TaskState state = TaskState.RUNNING;
        Thread executingThread = null;

        BuildTask(long taskId, MeshCacheKey key, Object lock,
                  Map<MeshCacheKey, Long> activeTokens,
                  Map<MeshCacheKey, CompletableFuture<ProceduralMeshData>> inFlights) {
            this.taskId = taskId;
            this.key = key;
            this.future = new BuildFuture(this, lock, activeTokens, inFlights);
        }
    }

    /**
     * CompletableFuture whose cancel() is strictly synchronized with the publication lock.
     * If commit has already won, cancel() returns false.
     * If cancel wins, publication rights are atomically revoked under the lock.
     * The actual super.cancel() invocation is performed OUTSIDE the publication lock so caller
     * callbacks run free of the cache critical section.
     */
    public static final class BuildFuture extends CompletableFuture<ProceduralMeshData> {
        private final BuildTask task;
        private final Object lock;
        private final Map<MeshCacheKey, Long> activeTokens;
        private final Map<MeshCacheKey, CompletableFuture<ProceduralMeshData>> inFlights;

        BuildFuture(BuildTask task, Object lock, Map<MeshCacheKey, Long> activeTokens,
                    Map<MeshCacheKey, CompletableFuture<ProceduralMeshData>> inFlights) {
            this.task = task;
            this.lock = lock;
            this.activeTokens = activeTokens;
            this.inFlights = inFlights;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            Thread threadToInterrupt = null;
            boolean shouldCancel = false;
            synchronized (lock) {
                if (task.state != TaskState.RUNNING) {
                    // Already COMMITTED, CANCELLED, or FAILED: cancel loses the race!
                    return false;
                }
                task.state = TaskState.CANCELLED;
                if (Objects.equals(activeTokens.get(task.key), task.taskId)) {
                    activeTokens.remove(task.key);
                    inFlights.remove(task.key, this);
                }
                threadToInterrupt = task.executingThread;
                shouldCancel = true;
            }
            if (mayInterruptIfRunning && threadToInterrupt != null) {
                threadToInterrupt.interrupt();
            }
            if (shouldCancel) {
                // Must invoke super.cancel OUTSIDE the publication lock!
                super.cancel(mayInterruptIfRunning);
                return true;
            }
            return false;
        }

        void completeCancelled() {
            super.cancel(true);
        }

        /**
         * Returns a future completing when the worker task runnable has fully exited its finally block.
         */
        public CompletableFuture<Void> workerDone() {
            return task.workerDone;
        }
    }

    private final long maxUnpinnedBytes;
    private final int maxUnpinnedEntries;

    private final Object lock = new Object();
    private final Map<MeshCacheKey, ProceduralMeshData> storage = new HashMap<>();
    private final Map<MeshCacheKey, Integer> pinCounts = new HashMap<>();
    private final LinkedHashMap<MeshCacheKey, ProceduralMeshData> unpinnedLru = new LinkedHashMap<>(16, 0.75f, true);
    private long unpinnedBytes = 0L;

    private final Map<MeshCacheKey, CompletableFuture<ProceduralMeshData>> inFlightBuilds = new HashMap<>();
    private final Map<MeshCacheKey, Long> activeBuildTokens = new HashMap<>();
    private final Set<BuildTask> activeWorkerTasks = new HashSet<>();
    private long nextTaskId = 1L;

    private boolean closed = false;
    private volatile long currentRevision;
    private final ThreadPoolExecutor executor;

    public ProceduralMeshCache() {
        this(DEFAULT_MAX_UNPINNED_BYTES, DEFAULT_MAX_UNPINNED_ENTRIES, 1L);
    }

    public ProceduralMeshCache(long maxUnpinnedBytes, int maxUnpinnedEntries, long initialRevision) {
        if (maxUnpinnedBytes <= 0) throw new IllegalArgumentException("maxUnpinnedBytes must be positive: " + maxUnpinnedBytes);
        if (maxUnpinnedEntries <= 0) throw new IllegalArgumentException("maxUnpinnedEntries must be positive: " + maxUnpinnedEntries);
        this.maxUnpinnedBytes = maxUnpinnedBytes;
        this.maxUnpinnedEntries = maxUnpinnedEntries;
        this.currentRevision = initialRevision;

        AtomicInteger workerId = new AtomicInteger(1);
        this.executor = new ThreadPoolExecutor(
                WORKER_THREADS,
                WORKER_THREADS,
                60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "vdf-procedural-mesh-worker-" + workerId.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                (r, exec) -> {
                    throw new RejectedExecutionException("MESH_QUEUE_SATURATED: worker queue capacity (16) saturated");
                }
        );
    }

    public long currentRevision() {
        return currentRevision;
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    /**
     * Atomically updates the current revision token.
     * All unpinned meshes from previous revisions are purged immediately.
     */
    public void invalidateRevision(long newRevision) {
        synchronized (lock) {
            this.currentRevision = newRevision;
            Iterator<Map.Entry<MeshCacheKey, ProceduralMeshData>> it = unpinnedLru.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<MeshCacheKey, ProceduralMeshData> entry = it.next();
                if (entry.getKey().definitionRevision() < newRevision) {
                    unpinnedBytes -= entry.getValue().byteSize();
                    storage.remove(entry.getKey());
                    it.remove();
                }
            }
        }
    }

    /**
     * Look up a mesh from the cache. Updates LRU order if unpinned.
     */
    public ProceduralMeshData get(MeshCacheKey key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            if (closed) return null;
            ProceduralMeshData data = storage.get(key);
            if (data != null && unpinnedLru.containsKey(key)) {
                unpinnedLru.get(key); // access to update LRU order
            }
            return data;
        }
    }

    /**
     * Synchronously puts a mesh into the cache.
     * If the key is already pinned, the entry is updated without counting towards unpinned quota.
     * If unpinned, enforces the 32 MB / 64 entries limit via LRU eviction.
     * Rejects writes if closed or if revision is stale.
     */
    public void put(MeshCacheKey key, ProceduralMeshData data) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(data, "data");
        synchronized (lock) {
            if (closed) return;
            putInternal(key, data);
        }
    }

    private void putInternal(MeshCacheKey key, ProceduralMeshData data) {
        if (closed || key.definitionRevision() != currentRevision) {
            return;
        }

        ProceduralMeshData existing = storage.get(key);
        boolean isPinned = pinCounts.getOrDefault(key, 0) > 0;

        if (existing != null) {
            if (!isPinned) {
                unpinnedBytes -= existing.byteSize();
                unpinnedLru.remove(key);
            }
        }

        storage.put(key, data);
        if (!isPinned) {
            unpinnedBytes += data.byteSize();
            unpinnedLru.put(key, data);
            evictUnpinnedIfNeeded();
        }
    }

    /**
     * Pins a mesh key to prevent LRU eviction.
     * While pinned, the mesh's bytes are excluded from the unpinned quota.
     */
    public void pin(MeshCacheKey key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            if (closed) return;
            int count = pinCounts.getOrDefault(key, 0);
            pinCounts.put(key, count + 1);
            if (count == 0) {
                // Transitioning from unpinned to pinned: remove from unpinned quota
                ProceduralMeshData data = unpinnedLru.remove(key);
                if (data != null) {
                    unpinnedBytes -= data.byteSize();
                }
            }
        }
    }

    /**
     * Unpins a mesh key.
     * Only transitions to unpinned when count transitions from 1 to 0.
     * If pin count is 0 or key was not pinned, this is a strict NO-OP (no accounting modification).
     */
    public void unpin(MeshCacheKey key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            if (closed) return;
            Integer count = pinCounts.get(key);
            if (count == null || count <= 0) {
                // Strict no-op: not pinned, do NOT modify accounting
                return;
            }
            if (count == 1) {
                pinCounts.remove(key);
                ProceduralMeshData data = storage.get(key);
                if (data != null) {
                    unpinnedBytes += data.byteSize();
                    unpinnedLru.put(key, data);
                    evictUnpinnedIfNeeded();
                }
            } else {
                pinCounts.put(key, count - 1);
            }
        }
    }

    public boolean isPinned(MeshCacheKey key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            return pinCounts.getOrDefault(key, 0) > 0;
        }
    }

    public int pinCount(MeshCacheKey key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            return pinCounts.getOrDefault(key, 0);
        }
    }

    /**
     * Asynchronously gets or builds a mesh.
     * Deduplicates in-flight requests for the same key.
     * Each build task holds unique publication rights: cancelled tasks or superseded tasks
     * cannot publish to the cache. If commit wins, cancel returns false.
     * CompletableFuture completion is invoked OUTSIDE the publication lock.
     */
    public CompletableFuture<ProceduralMeshData> getOrBuildAsync(MeshCacheKey key, Supplier<ProceduralMeshData> builder) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(builder, "builder");

        final BuildTask task;

        synchronized (lock) {
            if (closed) {
                CompletableFuture<ProceduralMeshData> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException("ProceduralMeshCache is closed"));
                return failed;
            }

            ProceduralMeshData cached = storage.get(key);
            if (cached != null) {
                if (unpinnedLru.containsKey(key)) {
                    unpinnedLru.get(key); // access to update LRU order
                }
                return CompletableFuture.completedFuture(cached);
            }

            CompletableFuture<ProceduralMeshData> existingFuture = inFlightBuilds.get(key);
            if (existingFuture != null && !existingFuture.isDone()) {
                return existingFuture;
            }

            long taskId = nextTaskId++;
            task = new BuildTask(taskId, key, lock, activeBuildTokens, inFlightBuilds);
            inFlightBuilds.put(key, task.future);
            activeBuildTokens.put(key, taskId);
        }

        try {
            executor.execute(() -> {
                boolean cancelEarly = false;
                synchronized (lock) {
                    activeWorkerTasks.add(task);
                    if (task.state != TaskState.RUNNING || closed || task.key.definitionRevision() != currentRevision) {
                        if (task.state == TaskState.RUNNING) {
                            task.state = TaskState.CANCELLED;
                            if (Objects.equals(activeBuildTokens.get(task.key), task.taskId)) {
                                activeBuildTokens.remove(task.key);
                                inFlightBuilds.remove(task.key, task.future);
                            }
                        }
                        cancelEarly = true;
                    } else {
                        task.executingThread = Thread.currentThread();
                    }
                }

                if (cancelEarly) {
                    try {
                        task.future.completeCancelled();
                    } finally {
                        completeWorker(task);
                    }
                    return;
                }

                ProceduralMeshData result = null;
                Throwable error = null;
                try {
                    result = builder.get();
                    if (result == null) {
                        error = new IllegalStateException("Mesh builder returned null for " + task.key);
                    }
                } catch (Throwable t) {
                    error = t;
                }

                boolean publishSuccess = false;
                synchronized (lock) {
                    task.executingThread = null;
                    if (task.state == TaskState.RUNNING) {
                        if (error != null) {
                            task.state = TaskState.FAILED;
                            if (Objects.equals(activeBuildTokens.get(task.key), task.taskId)) {
                                activeBuildTokens.remove(task.key);
                                inFlightBuilds.remove(task.key, task.future);
                            }
                        } else if (!closed && task.key.definitionRevision() == currentRevision
                                && Objects.equals(activeBuildTokens.get(task.key), task.taskId)) {
                            // COMMIT WINS THE RACE
                            task.state = TaskState.COMMITTED;
                            putInternal(task.key, result);
                            activeBuildTokens.remove(task.key);
                            inFlightBuilds.remove(task.key, task.future);
                            publishSuccess = true;
                        } else {
                            // CANCELLED or STALE or SUPERSEDED
                            task.state = TaskState.CANCELLED;
                            if (Objects.equals(activeBuildTokens.get(task.key), task.taskId)) {
                                activeBuildTokens.remove(task.key);
                                inFlightBuilds.remove(task.key, task.future);
                            }
                        }
                    }
                }

                // Complete future strictly OUTSIDE the publication lock
                try {
                    if (publishSuccess) {
                        task.future.complete(result);
                    } else if (error != null && task.state == TaskState.FAILED) {
                        task.future.completeExceptionally(error);
                    } else {
                        task.future.completeCancelled();
                    }
                } finally {
                    completeWorker(task);
                }
            });
        } catch (RejectedExecutionException rex) {
            synchronized (lock) {
                task.state = TaskState.FAILED;
                if (Objects.equals(activeBuildTokens.get(task.key), task.taskId)) {
                    activeBuildTokens.remove(task.key);
                    inFlightBuilds.remove(task.key, task.future);
                }
            }
            task.future.completeExceptionally(rex);
            task.workerDone.complete(null);
        }

        return task.future;
    }

    private void completeWorker(BuildTask task) {
        synchronized (lock) {
            activeWorkerTasks.remove(task);
            if (activeWorkerTasks.isEmpty()) {
                lock.notifyAll();
            }
        }
        task.workerDone.complete(null);
    }

    private void evictUnpinnedIfNeeded() {
        while (unpinnedLru.size() > maxUnpinnedEntries || unpinnedBytes > maxUnpinnedBytes) {
            Iterator<Map.Entry<MeshCacheKey, ProceduralMeshData>> it = unpinnedLru.entrySet().iterator();
            if (!it.hasNext()) break;
            Map.Entry<MeshCacheKey, ProceduralMeshData> oldest = it.next();
            unpinnedBytes -= oldest.getValue().byteSize();
            storage.remove(oldest.getKey());
            it.remove();
        }
    }

    public int totalEntryCount() {
        synchronized (lock) {
            return storage.size();
        }
    }

    public int unpinnedEntryCount() {
        synchronized (lock) {
            return unpinnedLru.size();
        }
    }

    public long unpinnedBytes() {
        synchronized (lock) {
            return unpinnedBytes;
        }
    }

    public int inFlightCount() {
        synchronized (lock) {
            return inFlightBuilds.size();
        }
    }

    /**
     * Waits until all currently running worker tasks have executed and finished their finally blocks.
     * Evaluated against actual active worker tasks, not queue sentinels.
     */
    public boolean awaitAllWorkersDone(long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        long deadline = System.nanoTime() + nanos;
        synchronized (lock) {
            while (!activeWorkerTasks.isEmpty()) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0) {
                    return false;
                }
                long millis = TimeUnit.NANOSECONDS.toMillis(remainingNanos);
                if (millis <= 0) millis = 1;
                lock.wait(millis);
            }
            return true;
        }
    }

    /**
     * Clears all cached meshes, cancels all in-flight builds, and resets accounting.
     */
    public void clear() {
        List<BuildFuture> futuresToCancel;
        synchronized (lock) {
            futuresToCancel = new ArrayList<>();
            for (var f : inFlightBuilds.values()) {
                if (f instanceof BuildFuture bf) {
                    futuresToCancel.add(bf);
                }
            }
            inFlightBuilds.clear();
            activeBuildTokens.clear();
            storage.clear();
            pinCounts.clear();
            unpinnedLru.clear();
            unpinnedBytes = 0L;
        }
        for (var f : futuresToCancel) {
            f.cancel(true);
        }
    }

    /**
     * Atomically marks the cache closed under the publication lock, terminates all in-flight
     * and queued futures, drains and terminates the executor, and purges all entries.
     * Prevents any subsequent writes or task publications.
     */
    @Override
    public void close() {
        List<BuildFuture> futuresToCancel;
        synchronized (lock) {
            if (closed) return;
            closed = true;
            futuresToCancel = new ArrayList<>();
            for (var f : inFlightBuilds.values()) {
                if (f instanceof BuildFuture bf) {
                    futuresToCancel.add(bf);
                }
            }
            inFlightBuilds.clear();
            activeBuildTokens.clear();
            storage.clear();
            pinCounts.clear();
            unpinnedLru.clear();
            unpinnedBytes = 0L;
        }
        for (var f : futuresToCancel) {
            f.cancel(true);
        }
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
