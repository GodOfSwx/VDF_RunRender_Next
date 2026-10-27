package dev.archetype.vfx.core.compute;

/**
 * Synchronously gathers each WCSPH particle's pair forces in the original floating-point order.
 * Workers write disjoint result slots; the caller commits them only after the full generation ends.
 */
final class FluidParticleForceGatherPool implements AutoCloseable {
    static final int MIN_PARTICLES = 256;
    static final int MAX_PARTICLES = 1024;
    static final int MAX_WORKERS = 3;
    private static final String WORKER_PREFIX = "vdf-fluid-gather-";

    @FunctionalInterface
    interface RangeHook {
        void beforeRange(int start, int end);
    }

    private final int configuredWorkerCount;
    private final RangeHook rangeHook;
    private final float[] resultSumX = new float[MAX_PARTICLES];
    private final float[] resultSumY = new float[MAX_PARTICLES];
    private final float[] resultSumZ = new float[MAX_PARTICLES];
    private final Object monitor = new Object();

    private FluidGatherWorker[] workers;
    private int workerCount;
    private long generation;
    private int completedWorkers;
    private boolean shutdownRequested;
    private boolean healthy = true;
    private Throwable workerFailure;

    private int particleCount;
    private int callerStart;
    private int callerEnd;
    private float[] positionX;
    private float[] positionY;
    private float[] positionZ;
    private float[] velocityX;
    private float[] velocityY;
    private float[] velocityZ;
    private float[] sourceAccelerationX;
    private float[] sourceAccelerationY;
    private float[] sourceAccelerationZ;
    private float smoothingRadius;
    private float smoothingRadiusSquared;
    private float viscosityScale;
    private float densityProduct;

    FluidParticleForceGatherPool(int workerCount) {
        this(workerCount, null);
    }

    FluidParticleForceGatherPool(int workerCount, RangeHook rangeHook) {
        if (workerCount < 1 || workerCount > MAX_WORKERS) {
            throw new IllegalArgumentException("Fluid gather worker count must be 1.." + MAX_WORKERS);
        }
        this.configuredWorkerCount = workerCount;
        this.rangeHook = rangeHook;
    }

    static int recommendedWorkerCount() {
        return Math.min(MAX_WORKERS, Math.max(0, Runtime.getRuntime().availableProcessors() - 1));
    }

    static long scratchBytesAtMaximumCapacity() {
        return (long) MAX_PARTICLES * 3L * Float.BYTES;
    }

    synchronized boolean gatherAndAccumulate(int n,
                                             float[] px, float[] py, float[] pz,
                                             float[] vx, float[] vy, float[] vz,
                                             float[] ax, float[] ay, float[] az,
                                             float h, float h2, float viscosityScale,
                                             float densityProduct) {
        if (!healthy || n < MIN_PARTICLES || n > MAX_PARTICLES || configuredWorkerCount < 1) return false;
        if (!hasCapacity(px, n) || !hasCapacity(py, n) || !hasCapacity(pz, n)
                || !hasCapacity(vx, n) || !hasCapacity(vy, n) || !hasCapacity(vz, n)
                || !hasCapacity(ax, n) || !hasCapacity(ay, n) || !hasCapacity(az, n)) return false;
        if (!ensureWorkers()) return false;

        particleCount = n;
        positionX = px;
        positionY = py;
        positionZ = pz;
        velocityX = vx;
        velocityY = vy;
        velocityZ = vz;
        sourceAccelerationX = ax;
        sourceAccelerationY = ay;
        sourceAccelerationZ = az;
        smoothingRadius = h;
        smoothingRadiusSquared = h2;
        this.viscosityScale = viscosityScale;
        this.densityProduct = densityProduct;

        configureParticlePartitions(n, workerCount + 1);
        Throwable failure = executeGeneration();
        if (failure != null) return failAndDrain(failure);

        for (int i = 0; i < n; i++) {
            ax[i] = resultSumX[i];
            ay[i] = resultSumY[i];
            az[i] = resultSumZ[i];
        }
        return true;
    }

    private static boolean hasCapacity(float[] values, int n) {
        return values != null && values.length >= n;
    }

    private void configureParticlePartitions(int n, int partitions) {
        callerStart = 0;
        callerEnd = n / partitions;
        int previousEnd = callerEnd;
        for (int worker = 0; worker < workerCount; worker++) {
            int end = (int) ((long) n * (worker + 2) / partitions);
            workers[worker].startIndex = previousEnd;
            workers[worker].endIndex = end;
            previousEnd = end;
        }
    }

    private Throwable executeGeneration() {
        synchronized (monitor) {
            completedWorkers = 0;
            workerFailure = null;
            generation++;
            monitor.notifyAll();
        }

        Throwable callerFailure = null;
        try {
            computeRange(callerStart, callerEnd);
        } catch (Throwable failure) {
            callerFailure = failure;
        }

        boolean interrupted = false;
        Throwable observedWorkerFailure;
        synchronized (monitor) {
            while (completedWorkers < workerCount) {
                try {
                    monitor.wait();
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            observedWorkerFailure = workerFailure;
        }
        if (interrupted) Thread.currentThread().interrupt();
        return preferredFailure(callerFailure, observedWorkerFailure);
    }

    private boolean failAndDrain(Throwable failure) {
        healthy = false;
        stopWorkers();
        if (failure instanceof Error error) throw error;
        return false;
    }

    private boolean ensureWorkers() {
        if (workers != null) return workerCount == configuredWorkerCount;

        FluidGatherWorker[] created = new FluidGatherWorker[configuredWorkerCount];
        Throwable startFailure = null;
        synchronized (monitor) {
            shutdownRequested = false;
            try {
                for (int i = 0; i < configuredWorkerCount; i++) {
                    FluidGatherWorker worker = new FluidGatherWorker(generation);
                    Thread thread = new Thread(worker, WORKER_PREFIX + (i + 1));
                    thread.setDaemon(true);
                    worker.thread = thread;
                    created[i] = worker;
                    thread.start();
                }
                workers = created;
                workerCount = created.length;
            } catch (RuntimeException | Error failure) {
                startFailure = failure;
                shutdownRequested = true;
                monitor.notifyAll();
            }
        }

        if (startFailure == null) return true;
        boolean interrupted = joinWorkers(created);
        synchronized (monitor) {
            shutdownRequested = false;
        }
        healthy = false;
        if (interrupted) Thread.currentThread().interrupt();
        if (startFailure instanceof Error error) throw error;
        return false;
    }

    static Throwable preferredFailure(Throwable first, Throwable second) {
        if (first instanceof Error) return first;
        if (second instanceof Error) return second;
        return first != null ? first : second;
    }

    private void computeRange(int start, int end) {
        if (rangeHook != null) rangeHook.beforeRange(start, end);
        for (int particle = start; particle < end; particle++) gatherParticle(particle);
    }

    private void gatherParticle(int particle) {
        float sumX = sourceAccelerationX[particle];
        float sumY = sourceAccelerationY[particle];
        float sumZ = sourceAccelerationZ[particle];

        float particleX = positionX[particle];
        float particleY = positionY[particle];
        float particleZ = positionZ[particle];
        float particleVelocityX = velocityX[particle];
        float particleVelocityY = velocityY[particle];
        float particleVelocityZ = velocityZ[particle];

        for (int i = 0; i < particle; i++) {
            float rx = positionX[i] - particleX;
            float ry = positionY[i] - particleY;
            float rz = positionZ[i] - particleZ;
            float r2 = rx * rx + ry * ry + rz * rz;
            if (r2 < smoothingRadiusSquared && r2 > 1e-8f) {
                float r = (float) Math.sqrt(r2);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                float fx = 0.0f * rx + visc * (particleVelocityX - velocityX[i]);
                float fy = 0.0f * ry + visc * (particleVelocityY - velocityY[i]);
                float fz = 0.0f * rz + visc * (particleVelocityZ - velocityZ[i]);
                sumX -= fx;
                sumY -= fy;
                sumZ -= fz;
            }
        }

        for (int j = particle + 1; j < particleCount; j++) {
            float rx = particleX - positionX[j];
            float ry = particleY - positionY[j];
            float rz = particleZ - positionZ[j];
            float r2 = rx * rx + ry * ry + rz * rz;
            if (r2 < smoothingRadiusSquared && r2 > 1e-8f) {
                float r = (float) Math.sqrt(r2);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                float fx = 0.0f * rx + visc * (velocityX[j] - particleVelocityX);
                float fy = 0.0f * ry + visc * (velocityY[j] - particleVelocityY);
                float fz = 0.0f * rz + visc * (velocityZ[j] - particleVelocityZ);
                sumX += fx;
                sumY += fy;
                sumZ += fz;
            }
        }

        resultSumX[particle] = sumX;
        resultSumY[particle] = sumY;
        resultSumZ[particle] = sumZ;
    }

    private void workerLoop(FluidGatherWorker worker) {
        long observedGeneration = worker.initialGeneration;
        while (true) {
            int start;
            int end;
            synchronized (monitor) {
                while (!shutdownRequested && generation == observedGeneration) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException ignored) {
                        // Internal workers wait for the next synchronous generation or close signal.
                    }
                }
                if (shutdownRequested) return;
                observedGeneration = generation;
                start = worker.startIndex;
                end = worker.endIndex;
            }

            Throwable failure = null;
            try {
                computeRange(start, end);
            } catch (Throwable thrown) {
                failure = thrown;
            }
            synchronized (monitor) {
                if (failure != null) workerFailure = preferredFailure(workerFailure, failure);
                completedWorkers++;
                monitor.notifyAll();
            }
            if (failure != null) return;
        }
    }

    private void stopWorkers() {
        FluidGatherWorker[] current = workers;
        if (current == null) {
            workerCount = 0;
            return;
        }
        synchronized (monitor) {
            shutdownRequested = true;
            generation++;
            monitor.notifyAll();
        }
        boolean interrupted = joinWorkers(current);
        synchronized (monitor) {
            workers = null;
            workerCount = 0;
            completedWorkers = 0;
            workerFailure = null;
            shutdownRequested = false;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private boolean joinWorkers(FluidGatherWorker[] joining) {
        boolean interrupted = false;
        for (FluidGatherWorker worker : joining) {
            if (worker == null || worker.thread == null) continue;
            while (worker.thread.isAlive()) {
                try {
                    worker.thread.join();
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
        }
        return interrupted;
    }

    @Override
    public synchronized void close() {
        stopWorkers();
        healthy = true;
    }

    private final class FluidGatherWorker implements Runnable {
        private final long initialGeneration;
        private Thread thread;
        private int startIndex;
        private int endIndex;

        private FluidGatherWorker(long initialGeneration) {
            this.initialGeneration = initialGeneration;
        }

        @Override
        public void run() {
            workerLoop(this);
        }
    }
}
