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

        // Two lanes expose the independent pair kernels to the JIT. Contributions are still applied in
        // ascending partner order (lower lane first), so the accumulation order and every bit are unchanged.
        int lowerLaneEnd = particle & ~1;
        for (int i = 0; i < lowerLaneEnd; i += 2) {
            float rx0 = positionX[i] - particleX;
            float ry0 = positionY[i] - particleY;
            float rz0 = positionZ[i] - particleZ;
            float r20 = rx0 * rx0 + ry0 * ry0 + rz0 * rz0;
            float rx1 = positionX[i + 1] - particleX;
            float ry1 = positionY[i + 1] - particleY;
            float rz1 = positionZ[i + 1] - particleZ;
            float r21 = rx1 * rx1 + ry1 * ry1 + rz1 * rz1;
            boolean hit0 = r20 < smoothingRadiusSquared && r20 > 1e-8f;
            boolean hit1 = r21 < smoothingRadiusSquared && r21 > 1e-8f;
            float fx0 = 0.0f;
            float fy0 = 0.0f;
            float fz0 = 0.0f;
            float fx1 = 0.0f;
            float fy1 = 0.0f;
            float fz1 = 0.0f;
            if (hit0) {
                float r = (float) Math.sqrt(r20);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                fx0 = 0.0f * rx0 + visc * (particleVelocityX - velocityX[i]);
                fy0 = 0.0f * ry0 + visc * (particleVelocityY - velocityY[i]);
                fz0 = 0.0f * rz0 + visc * (particleVelocityZ - velocityZ[i]);
            }
            if (hit1) {
                float r = (float) Math.sqrt(r21);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                fx1 = 0.0f * rx1 + visc * (particleVelocityX - velocityX[i + 1]);
                fy1 = 0.0f * ry1 + visc * (particleVelocityY - velocityY[i + 1]);
                fz1 = 0.0f * rz1 + visc * (particleVelocityZ - velocityZ[i + 1]);
            }
            if (hit0) {
                sumX -= fx0;
                sumY -= fy0;
                sumZ -= fz0;
            }
            if (hit1) {
                sumX -= fx1;
                sumY -= fy1;
                sumZ -= fz1;
            }
        }
        if ((particle & 1) != 0) {
            int i = particle - 1;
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

        int upperLaneEnd = particleCount - ((particleCount - particle - 1) & 1);
        for (int j = particle + 1; j < upperLaneEnd; j += 2) {
            float rx0 = particleX - positionX[j];
            float ry0 = particleY - positionY[j];
            float rz0 = particleZ - positionZ[j];
            float r20 = rx0 * rx0 + ry0 * ry0 + rz0 * rz0;
            float rx1 = particleX - positionX[j + 1];
            float ry1 = particleY - positionY[j + 1];
            float rz1 = particleZ - positionZ[j + 1];
            float r21 = rx1 * rx1 + ry1 * ry1 + rz1 * rz1;
            boolean hit0 = r20 < smoothingRadiusSquared && r20 > 1e-8f;
            boolean hit1 = r21 < smoothingRadiusSquared && r21 > 1e-8f;
            float fx0 = 0.0f;
            float fy0 = 0.0f;
            float fz0 = 0.0f;
            float fx1 = 0.0f;
            float fy1 = 0.0f;
            float fz1 = 0.0f;
            if (hit0) {
                float r = (float) Math.sqrt(r20);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                fx0 = 0.0f * rx0 + visc * (velocityX[j] - particleVelocityX);
                fy0 = 0.0f * ry0 + visc * (velocityY[j] - particleVelocityY);
                fz0 = 0.0f * rz0 + visc * (velocityZ[j] - particleVelocityZ);
            }
            if (hit1) {
                float r = (float) Math.sqrt(r21);
                float hr = smoothingRadius - r;
                float numerator = viscosityScale * hr;
                float visc = numerator / densityProduct;
                fx1 = 0.0f * rx1 + visc * (velocityX[j + 1] - particleVelocityX);
                fy1 = 0.0f * ry1 + visc * (velocityY[j + 1] - particleVelocityY);
                fz1 = 0.0f * rz1 + visc * (velocityZ[j + 1] - particleVelocityZ);
            }
            if (hit0) {
                sumX += fx0;
                sumY += fy0;
                sumZ += fz0;
            }
            if (hit1) {
                sumX += fx1;
                sumY += fy1;
                sumZ += fz1;
            }
        }
        if (upperLaneEnd < particleCount) {
            int j = particleCount - 1;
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
