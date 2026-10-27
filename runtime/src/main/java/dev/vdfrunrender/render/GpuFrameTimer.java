package dev.vdfrunrender.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.vdfrunrender.VdfRunRenderMod;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

/** Non-blocking GPU timing and hysteretic quality feedback for the VDF render pass. */
public final class GpuFrameTimer {
    private static final int QUERY_COUNT = 8;
    private static final double TARGET_GPU_MILLIS = 4.0;
    private static final double REDUCE_THRESHOLD_MILLIS = TARGET_GPU_MILLIS * 1.12;
    private static final double RECOVER_THRESHOLD_MILLIS = TARGET_GPU_MILLIS * 0.78;

    private final int[] startQueries = new int[QUERY_COUNT];
    private final int[] endQueries = new int[QUERY_COUNT];
    private final byte[] slotStates = new byte[QUERY_COUNT];
    private int writeSlot;
    private int readSlot;
    private int recordingSlot = -1;
    private boolean initialized;
    private boolean disabled;
    private boolean failureLogged;
    private int overBudgetSamples;
    private int underBudgetSamples;
    private int cooldownSamples;
    private double smoothedGpuMillis = Double.NaN;
    private volatile double latestGpuMillis = Double.NaN;
    private volatile long completedSampleCount;
    private volatile float qualityScale = 1.0f;

    /** Starts a timestamp pair if the next ring slot is free; never waits for the GPU. */
    public boolean beginFrame() {
        if (disabled || !RenderSystem.isOnRenderThread() || !ensureQueries()) return false;
        try {
            pollOldestCompleted();
            if (recordingSlot >= 0 || slotStates[writeSlot] != 0) return false;
            GL33C.glQueryCounter(startQueries[writeSlot], GL33C.GL_TIMESTAMP);
            slotStates[writeSlot] = 1;
            recordingSlot = writeSlot;
            return true;
        } catch (Throwable failure) {
            disableAfterFailure(failure);
            return false;
        }
    }

    /** Ends the active timestamp pair and opportunistically consumes an old completed sample. */
    public void endFrame() {
        if (disabled || !RenderSystem.isOnRenderThread()) return;
        try {
            if (recordingSlot >= 0) {
                int slot = recordingSlot;
                GL33C.glQueryCounter(endQueries[slot], GL33C.GL_TIMESTAMP);
                slotStates[slot] = 2;
                recordingSlot = -1;
                writeSlot = (slot + 1) % QUERY_COUNT;
            }
            pollOldestCompleted();
        } catch (Throwable failure) {
            disableAfterFailure(failure);
        }
    }

    private boolean ensureQueries() {
        if (initialized) return true;
        try {
            for (int i = 0; i < QUERY_COUNT; i++) {
                startQueries[i] = GL15C.glGenQueries();
                endQueries[i] = GL15C.glGenQueries();
                if (startQueries[i] == 0 || endQueries[i] == 0) {
                    throw new IllegalStateException("OpenGL returned query id zero");
                }
            }
            initialized = true;
            return true;
        } catch (Throwable failure) {
            disableAfterFailure(failure);
            return false;
        }
    }

    private void pollOldestCompleted() {
        int slot = readSlot;
        if (slotStates[slot] != 2) return;
        if (GL15C.glGetQueryObjecti(startQueries[slot], GL15C.GL_QUERY_RESULT_AVAILABLE) == 0
                || GL15C.glGetQueryObjecti(endQueries[slot], GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) return;

        long start = GL33C.glGetQueryObjectui64(startQueries[slot], GL15C.GL_QUERY_RESULT);
        long end = GL33C.glGetQueryObjectui64(endQueries[slot], GL15C.GL_QUERY_RESULT);
        slotStates[slot] = 0;
        readSlot = (slot + 1) % QUERY_COUNT;
        if (end >= start) acceptGpuTimeMillis((end - start) / 1_000_000.0);
    }

    /** Feeds one completed GPU sample into the slow, hysteretic quality controller. */
    public void acceptGpuTimeMillis(double gpuMillis) {
        if (!Double.isFinite(gpuMillis) || gpuMillis <= 0.0) return;
        completedSampleCount++;
        latestGpuMillis = gpuMillis;
        smoothedGpuMillis = Double.isFinite(smoothedGpuMillis)
                ? smoothedGpuMillis + 0.1 * (gpuMillis - smoothedGpuMillis)
                : gpuMillis;

        if (cooldownSamples > 0) {
            cooldownSamples--;
            overBudgetSamples = 0;
            underBudgetSamples = 0;
            return;
        }
        if (smoothedGpuMillis > REDUCE_THRESHOLD_MILLIS) {
            overBudgetSamples++;
            underBudgetSamples = 0;
            if (overBudgetSamples >= 2) {
                qualityScale = Math.max(0.5f, qualityScale - 0.05f);
                cooldownSamples = 30;
                overBudgetSamples = 0;
            }
        } else if (smoothedGpuMillis < RECOVER_THRESHOLD_MILLIS) {
            underBudgetSamples++;
            overBudgetSamples = 0;
            if (underBudgetSamples >= 4) {
                qualityScale = Math.min(1.0f, qualityScale + 0.025f);
                cooldownSamples = 30;
                underBudgetSamples = 0;
            }
        } else {
            overBudgetSamples = 0;
            underBudgetSamples = 0;
        }
    }

    private void disableAfterFailure(Throwable failure) {
        disabled = true;
        recordingSlot = -1;
        qualityScale = 1.0f;
        latestGpuMillis = Double.NaN;
        if (!failureLogged) {
            failureLogged = true;
            VdfRunRenderMod.LOGGER.warn("GPU timer queries unavailable; adaptive VDF quality is disabled", failure);
        }
        if (RenderSystem.isOnRenderThread()) deleteQueriesNow();
    }

    /** Releases query objects on shutdown. Resource reloads keep the query ring alive. */
    public void close() {
        disabled = true;
        if (RenderSystem.isOnRenderThread()) {
            deleteQueriesNow();
        } else {
            RenderSystem.recordRenderCall(this::deleteQueriesNow);
        }
    }

    private void deleteQueriesNow() {
        for (int i = 0; i < QUERY_COUNT; i++) {
            try {
                if (startQueries[i] != 0) GL15C.glDeleteQueries(startQueries[i]);
                if (endQueries[i] != 0) GL15C.glDeleteQueries(endQueries[i]);
            } catch (Throwable ignored) {}
            startQueries[i] = 0;
            endQueries[i] = 0;
            slotStates[i] = 0;
        }
        initialized = false;
        recordingSlot = -1;
        writeSlot = 0;
        readSlot = 0;
    }

    public void resetSession() {
        if(RenderSystem.isOnRenderThread())deleteQueriesNow();
        disabled=false;failureLogged=false;overBudgetSamples=underBudgetSamples=cooldownSamples=0;
        smoothedGpuMillis=latestGpuMillis=Double.NaN;completedSampleCount=0;qualityScale=1;
    }
    public String describe(){return completedSampleCount==0?"VFX GPU: no completed sample"+(disabled?" (unavailable)":""):
        String.format(java.util.Locale.ROOT,"VFX GPU interval: %.3f ms, samples=%d, adaptive scale=%.3f",latestGpuMillis,completedSampleCount,qualityScale);}
    public double latestGpuMillis() { return latestGpuMillis; }
    public long completedSampleCount() { return completedSampleCount; }
    public float qualityScale() { return qualityScale; }
    public boolean available() { return initialized && !disabled; }
}
