package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.GpuParticleSimulator;
import dev.archetype.vfx.core.ExpressionEvaluator;
import dev.archetype.vfx.core.Model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static dev.archetype.vfx.core.validation.JsonValidation.require;

/**
 * Pure Core simulation owner for GPU_PARTICLE components.
 * Manages multi-emitter simulation playback, deterministic origin rebase,
 * lifecycle activation and phase visits, and checkpoint save/restore.
 */
public final class CoreGpuParticlePlayback {
    public static final double REBASE_DISTANCE_THRESHOLD = 1024.0;
    public static final double MAX_SUPPORTED_RANGE = 32768.0;
    public static final int MAX_AUTHORING_CAPACITY = 4096;

    public record Diagnostic(String code, String componentId, double relX, double relY, double relZ,
                             double originX, double originY, double originZ) {}

    public interface DiagnosticListener {
        void onDiagnostic(Diagnostic diagnostic);
    }

    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;
    private final CorePresentationEvaluator presentation;

    public final int count;
    public final String[] componentIds;
    public final Model.GpuParticleGeometry[] specs;
    public final GpuParticleBuffer[] pools;
    public final GpuParticleSimulator[] simulators;
    public final double[] originX;
    public final double[] originY;
    public final double[] originZ;
    public final double[] simTimes;
    public final long[] phaseVisits;
    public final boolean[] active;
    public final double[] componentLifetimes;
    public final double[] componentActivations;
    public final double[] unprocessedEmission;
    public final boolean[] burstEmitted;

    // Pre-allocated candidate buffers and state variables for zero steady-state allocation during pre-validation
    private final GpuParticleBuffer[] candidatePools;
    private final double[] candOriginX;
    private final double[] candOriginY;
    private final double[] candOriginZ;
    private final double[] candSimTimes;
    private final double[] candUnprocessedEmission;
    private final boolean[] candBurstEmitted;
    private final boolean[] candActive;
    private final long[] candPhaseVisits;
    private final long[] candSpawnSequences;
    private final long[] originalSpawnSequences;
    private boolean candidatePrepared;
    private double candidateTargetEffectTime;

    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private DiagnosticListener diagnosticListener;

    private final double[] emitterPosScratch;
    private final double[] transformScratch;
    private long particleRandomSeed;

    public CoreGpuParticlePlayback(CorePlaybackContext context, CoreComponentTiming timing,
                                   CorePresentationEvaluator presentation) {
        this.context = Objects.requireNonNull(context, "context");
        this.timing = Objects.requireNonNull(timing, "timing");
        this.presentation = Objects.requireNonNull(presentation, "presentation");

        int hierarchyLevels = context.definition.components().size() + 2;
        this.emitterPosScratch = new double[hierarchyLevels * 3];
        this.transformScratch = new double[hierarchyLevels * 15];

        var compMap = context.definition.components();
        List<String> ids = new ArrayList<>();
        List<Model.GpuParticleGeometry> specList = new ArrayList<>();

        for (var c : compMap.values()) {
            var geomId = c.geometry();
            var geom = geomId != null ? context.definition.geometries().get(geomId) : null;
            if (geom != null && geom.spec() instanceof Model.GpuParticleGeometry gpuSpec) {
                // Exclusion rule: cannot combine GPU_PARTICLE with particleSimulation
                if (c.emission() != null && c.emission().particleSimulation() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(),
                            "Component cannot combine GPU_PARTICLE geometry with emission.particle_simulation; choose exactly one particle authoring model: " + c.id());
                }
                // Authoring ceiling
                if (gpuSpec.capacity() > MAX_AUTHORING_CAPACITY) {
                    throw new CoreException("CORE_CAPACITY_LIMIT", c.id(),
                            "GPU_PARTICLE capacity exceeds maximum allowed authoring ceiling (" + MAX_AUTHORING_CAPACITY + "): " + gpuSpec.capacity());
                }
                // Subset 1 & unsupported advanced physics validation
                if (gpuSpec.fluid() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE SPH fluid is not supported in playback engine");
                }
                if (gpuSpec.surfaceFlow() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE surface flow is not supported in playback engine");
                }
                if (gpuSpec.boids() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE boids solver is not supported in playback engine");
                }
                if (gpuSpec.flowField() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE flow field is not supported in playback engine");
                }
                if (gpuSpec.toroidalVortex() != null) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE toroidal vortex is not supported in playback engine");
                }
                if (!gpuSpec.colliders().isEmpty()) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE colliders are not supported in playback engine");
                }
                if (!gpuSpec.forceFields().isEmpty()) {
                    throw new CoreException("CORE_VALIDATION", c.id(), "GPU_PARTICLE force fields are not supported in playback engine");
                }
                if (gpuSpec.curlStrength() != 0.0) {
                    throw new CoreException("CORE_VALIDATION", c.id(),
                            "GPU_PARTICLE Subset 1 does not support curl noise (curlStrength must be 0)");
                }
                if (gpuSpec.facing() != Model.ParticleFacing.CAMERA) {
                    throw new CoreException("CORE_VALIDATION", c.id(),
                            "GPU_PARTICLE Subset 1 requires ParticleFacing.CAMERA; found: " + gpuSpec.facing());
                }
                if (gpuSpec.particleShape() != null && gpuSpec.particleShape() != Model.ParticleSilhouette.TEXTURE) {
                    throw new CoreException("CORE_VALIDATION", c.id(),
                            "GPU_PARTICLE Subset 1 requires ParticleSilhouette.TEXTURE; found: " + gpuSpec.particleShape());
                }
                var matId = c.material();
                var mat = matId != null ? context.definition.materials().get(matId) : null;
                if (mat != null) {
                    if (mat.spec().lighting() != Model.Lighting.FULLBRIGHT) {
                        throw new CoreException("CORE_VALIDATION", c.id(),
                                "GPU_PARTICLE Subset 1 requires Lighting.FULLBRIGHT; found: " + mat.spec().lighting());
                    }
                    if (mat.dissolve() != 0.0 || (mat.dissolveProgram() != null && mat.dissolveProgram().hasTimeReference())) {
                        throw new CoreException("CORE_VALIDATION", c.id(),
                                "GPU_PARTICLE Subset 1 does not support dissolve effects");
                    }
                    if (mat.spec().blend() == Model.Blend.OPAQUE) {
                        throw new CoreException("CORE_VALIDATION", c.id(),
                                "GPU_PARTICLE Subset 1 does not support Blend.OPAQUE; use ALPHA or ADDITIVE");
                    }
                }
                ids.add(c.id());
                specList.add(gpuSpec);
            }
        }

        this.count = ids.size();
        this.componentIds = ids.toArray(new String[0]);
        this.specs = specList.toArray(new Model.GpuParticleGeometry[0]);
        this.pools = new GpuParticleBuffer[count];
        this.simulators = new GpuParticleSimulator[count];
        this.originX = new double[count];
        this.originY = new double[count];
        this.originZ = new double[count];
        this.simTimes = new double[count];
        this.phaseVisits = new long[count];
        this.active = new boolean[count];
        this.componentLifetimes = new double[count];
        this.componentActivations = new double[count];
        this.unprocessedEmission = new double[count];
        this.burstEmitted = new boolean[count];

        this.candidatePools = new GpuParticleBuffer[count];
        this.candOriginX = new double[count];
        this.candOriginY = new double[count];
        this.candOriginZ = new double[count];
        this.candSimTimes = new double[count];
        this.candUnprocessedEmission = new double[count];
        this.candBurstEmitted = new boolean[count];
        this.candActive = new boolean[count];
        this.candPhaseVisits = new long[count];
        this.candSpawnSequences = new long[count];
        this.originalSpawnSequences = new long[count];

        for (int i = 0; i < count; i++) {
            String cid = componentIds[i];
            var c = compMap.get(cid);
            this.componentLifetimes[i] = timing.componentLifetime(c);
            this.componentActivations[i] = c.activationSeconds();
            this.pools[i] = new GpuParticleBuffer(specs[i].capacity());
            this.candidatePools[i] = new GpuParticleBuffer(specs[i].capacity());
            this.simulators[i] = new GpuParticleSimulator(specs[i], context.instancePaths);
            this.originX[i] = context.phaseState.anchor.x();
            this.originY[i] = context.phaseState.anchor.y();
            this.originZ[i] = context.phaseState.anchor.z();
            this.simTimes[i] = context.phaseState.effectTime;
            this.phaseVisits[i] = context.phaseState.phaseVisit;
            this.active[i] = false;
            this.burstEmitted[i] = false;
            this.unprocessedEmission[i] = 0.0;
        }

        if (count > 0) {
            updateActiveStates(context.phaseState.effectTime, context.phaseState.phaseTime);
        }
    }

    public boolean hasParticles() {
        return count > 0;
    }

    public void setParticleRandomSeed(long seed) {
        this.particleRandomSeed = seed;
    }

    public long particleRandomSeed() {
        return particleRandomSeed;
    }

    public void setDiagnosticListener(DiagnosticListener listener) {
        this.diagnosticListener = listener;
    }

    public List<Diagnostic> diagnostics() {
        return Collections.unmodifiableList(diagnostics);
    }

    public void clearDiagnostics() {
        diagnostics.clear();
    }

    private void reportDiagnostic(String code, String cid, double rx, double ry, double rz, double ox, double oy, double oz) {
        Diagnostic d = new Diagnostic(code, cid, rx, ry, rz, ox, oy, oz);
        diagnostics.add(d);
        if (diagnosticListener != null) {
            diagnosticListener.onDiagnostic(d);
        }
    }

    public boolean rebaseEmitter(int i, double newOriginX, double newOriginY, double newOriginZ) {
        if (i < 0 || i >= count) return false;
        double dx = newOriginX - originX[i];
        double dy = newOriginY - originY[i];
        double dz = newOriginZ - originZ[i];
        GpuParticleBuffer pool = pools[i];
        int alive = pool.aliveCount;
        for (int j = 0; j < alive; j++) {
            double candX = (double) pool.posX[j] - dx;
            double candY = (double) pool.posY[j] - dy;
            double candZ = (double) pool.posZ[j] - dz;
            if (Math.abs(candX) > MAX_SUPPORTED_RANGE || Math.abs(candY) > MAX_SUPPORTED_RANGE || Math.abs(candZ) > MAX_SUPPORTED_RANGE) {
                reportDiagnostic("CORE_PARTICLE_RANGE", componentIds[i], candX, candY, candZ, newOriginX, newOriginY, newOriginZ);
                return false;
            }
        }
        for (int j = 0; j < alive; j++) {
            pool.posX[j] = (float) ((double) pool.posX[j] - dx);
            pool.posY[j] = (float) ((double) pool.posY[j] - dy);
            pool.posZ[j] = (float) ((double) pool.posZ[j] - dz);
            pool.previousPosX[j] = (float) ((double) pool.previousPosX[j] - dx);
            pool.previousPosY[j] = (float) ((double) pool.previousPosY[j] - dy);
            pool.previousPosZ[j] = (float) ((double) pool.previousPosZ[j] - dz);
        }
        originX[i] = newOriginX;
        originY[i] = newOriginY;
        originZ[i] = newOriginZ;
        return true;
    }

    public static final double TICK_DELTA = 0.05;

    public double nextBoundary() {
        if (count == 0) return Double.POSITIVE_INFINITY;
        double minNext = Double.POSITIVE_INFINITY;
        double current = context.phaseState.effectTime;
        double phaseStartEffectTime = context.phaseState.effectTime - context.phaseState.phaseTime;
        for (int i = 0; i < count; i++) {
            double tActStart = phaseStartEffectTime + componentActivations[i];
            double tActEnd = tActStart + componentLifetimes[i];
            if (!active[i]) {
                if (pools[i].aliveCount > 0) {
                    double nextGrid = (Math.floor((current + CorePhaseMachine.EPSILON) / TICK_DELTA) + 1.0) * TICK_DELTA;
                    if (nextGrid < minNext) {
                        minNext = nextGrid;
                    }
                } else if (tActStart > current + CorePhaseMachine.EPSILON && tActStart < minNext) {
                    minNext = tActStart;
                }
            } else {
                if (tActEnd > current + CorePhaseMachine.EPSILON && tActEnd < minNext) {
                    minNext = tActEnd;
                }
                double nextGrid = (Math.floor((current + CorePhaseMachine.EPSILON) / TICK_DELTA) + 1.0) * TICK_DELTA;
                if (nextGrid < minNext) {
                    minNext = nextGrid;
                }
            }
        }
        var outgoing = context.phaseState.outgoing();
        int outSize = outgoing.size();
        for (int tIdx = 0; tIdx < outSize; tIdx++) {
            var t = outgoing.get(tIdx);
            if ("TIME_REACHED".equals(t.trigger())) {
                double tTrans = phaseStartEffectTime + timing.transitionSeconds(t);
                if (tTrans > current + CorePhaseMachine.EPSILON && tTrans < minNext) {
                    minNext = tTrans;
                }
            }
        }
        double phaseDur = timing.currentPhaseDuration(context.definition);
        if (Double.isFinite(phaseDur)) {
            double tPhaseComp = phaseStartEffectTime + phaseDur;
            if (tPhaseComp > current + CorePhaseMachine.EPSILON && tPhaseComp < minNext) {
                minNext = tPhaseComp;
            }
        }
        return minNext;
    }

    private double nextSliceBoundary(int i, double cursor, double targetEffectTime) {
        double phaseStartEffectTime = context.phaseState.effectTime - context.phaseState.phaseTime;
        double tActStart = phaseStartEffectTime + componentActivations[i];
        double tActEnd = tActStart + componentLifetimes[i];

        double nextGrid = (Math.floor((cursor + CorePhaseMachine.EPSILON) / TICK_DELTA) + 1.0) * TICK_DELTA;
        double cand = nextGrid;

        if (tActStart > cursor + CorePhaseMachine.EPSILON && tActStart < cand) {
            cand = tActStart;
        }
        if (tActEnd > cursor + CorePhaseMachine.EPSILON && tActEnd < cand) {
            cand = tActEnd;
        }

        var outgoing = context.phaseState.outgoing();
        int outSize = outgoing.size();
        for (int tIdx = 0; tIdx < outSize; tIdx++) {
            var t = outgoing.get(tIdx);
            if ("TIME_REACHED".equals(t.trigger())) {
                double tTrans = phaseStartEffectTime + timing.transitionSeconds(t);
                if (tTrans > cursor + CorePhaseMachine.EPSILON && tTrans < cand) {
                    cand = tTrans;
                }
            }
        }

        double phaseDur = timing.currentPhaseDuration(context.definition);
        if (Double.isFinite(phaseDur)) {
            double tPhaseComp = phaseStartEffectTime + phaseDur;
            if (tPhaseComp > cursor + CorePhaseMachine.EPSILON && tPhaseComp < cand) {
                cand = tPhaseComp;
            }
        }

        return cand;
    }

    public void updateActiveStates(double effectTime, double phaseTime) {
        long currentPhaseVisit = context.phaseState.phaseVisit;
        List<String> phaseComponents = context.phaseState.phase().components();
        for (int i = 0; i < count; i++) {
            boolean inPhase = context.phaseState.status != Model.EffectStatus.COMPLETED && phaseComponents.contains(componentIds[i]);
            double lifetime = componentLifetimes[i];
            double activation = componentActivations[i];
            boolean currentlyActive = inPhase
                    && (phaseTime + CorePhaseMachine.EPSILON >= activation)
                    && (phaseTime - activation < lifetime - CorePhaseMachine.EPSILON);

            if (phaseVisits[i] != currentPhaseVisit) {
                phaseVisits[i] = currentPhaseVisit;
                burstEmitted[i] = false;
                unprocessedEmission[i] = 0.0;
            }
            active[i] = currentlyActive;
        }
    }

    private void rollbackSimulators() {
        for (int k = 0; k < count; k++) {
            simulators[k].setSpawnSequence(originalSpawnSequences[k]);
        }
    }

    public boolean preValidate(double targetEffectTime) {
        if (count == 0) return true;
        diagnostics.clear();
        candidatePrepared = false;

        long currentPhaseVisit = context.phaseState.phaseVisit;
        List<String> phaseComponents = context.phaseState.phase().components();
        double currentPhaseTime = context.phaseState.phaseTime;

        for (int i = 0; i < count; i++) {
            originalSpawnSequences[i] = simulators[i].spawnSequence();
            candidatePools[i].copyFrom(pools[i]);
            candOriginX[i] = originX[i];
            candOriginY[i] = originY[i];
            candOriginZ[i] = originZ[i];
            candSimTimes[i] = simTimes[i];
            candUnprocessedEmission[i] = unprocessedEmission[i];
            candBurstEmitted[i] = burstEmitted[i];
            candPhaseVisits[i] = phaseVisits[i];
            candActive[i] = active[i];
            if (candPhaseVisits[i] != currentPhaseVisit) {
                candPhaseVisits[i] = currentPhaseVisit;
                candBurstEmitted[i] = false;
                candUnprocessedEmission[i] = 0.0;
            }
            boolean inPhase = context.phaseState.status != Model.EffectStatus.COMPLETED && phaseComponents.contains(componentIds[i]);
            double lifetime = componentLifetimes[i];
            double activation = componentActivations[i];
            candActive[i] = inPhase
                    && (currentPhaseTime + CorePhaseMachine.EPSILON >= activation)
                    && (currentPhaseTime - activation < lifetime - CorePhaseMachine.EPSILON);
        }

        for (int i = 0; i < count; i++) {
            String cid = componentIds[i];
            var c = context.definition.components().get(cid);
            GpuParticleBuffer candPool = candidatePools[i];
            GpuParticleSimulator sim = simulators[i];

            double phaseStartEffectTime = context.phaseState.effectTime - context.phaseState.phaseTime;
            double tActStart = phaseStartEffectTime + componentActivations[i];
            double tActEnd = tActStart + componentLifetimes[i];

            while (candSimTimes[i] + CorePhaseMachine.EPSILON < targetEffectTime) {
                double cursor = candSimTimes[i];
                double cand = nextSliceBoundary(i, cursor, targetEffectTime);
                if (cand > targetEffectTime + CorePhaseMachine.EPSILON) {
                    break;
                }

                double sliceStart = cursor;
                double sliceEnd = cand;
                float dt = (float) (sliceEnd - sliceStart);

                // 1. Rebase if needed at sliceEnd
                presentation.positionAt(c, sliceEnd, emitterPosScratch, 0);
                double emitterX = emitterPosScratch[0];
                double emitterY = emitterPosScratch[1];
                double emitterZ = emitterPosScratch[2];
                double dx = emitterX - candOriginX[i];
                double dy = emitterY - candOriginY[i];
                double dz = emitterZ - candOriginZ[i];
                if (dx * dx + dy * dy + dz * dz > REBASE_DISTANCE_THRESHOLD * REBASE_DISTANCE_THRESHOLD) {
                    int alive = candPool.aliveCount;
                    for (int j = 0; j < alive; j++) {
                        double rx = (double) candPool.posX[j] - dx;
                        double ry = (double) candPool.posY[j] - dy;
                        double rz = (double) candPool.posZ[j] - dz;
                        if (Math.abs(rx) > MAX_SUPPORTED_RANGE || Math.abs(ry) > MAX_SUPPORTED_RANGE || Math.abs(rz) > MAX_SUPPORTED_RANGE) {
                            reportDiagnostic("CORE_PARTICLE_RANGE", cid, rx, ry, rz, emitterX, emitterY, emitterZ);
                            rollbackSimulators();
                            return false;
                        }
                    }
                    for (int j = 0; j < alive; j++) {
                        candPool.posX[j] = (float) ((double) candPool.posX[j] - dx);
                        candPool.posY[j] = (float) ((double) candPool.posY[j] - dy);
                        candPool.posZ[j] = (float) ((double) candPool.posZ[j] - dz);
                        candPool.previousPosX[j] = (float) ((double) candPool.previousPosX[j] - dx);
                        candPool.previousPosY[j] = (float) ((double) candPool.previousPosY[j] - dy);
                        candPool.previousPosZ[j] = (float) ((double) candPool.previousPosZ[j] - dz);
                    }
                    candOriginX[i] = emitterX;
                    candOriginY[i] = emitterY;
                    candOriginZ[i] = emitterZ;
                }

                // 2. Step existing particles with origin-relative emitter transform
                if (candPool.aliveCount > 0) {
                    presentation.fullTransformAt(c, sliceEnd, transformScratch, 0);
                    double relEmitterX = emitterX - candOriginX[i];
                    double relEmitterY = emitterY - candOriginY[i];
                    double relEmitterZ = emitterZ - candOriginZ[i];
                    sim.setEmitterTransform(relEmitterX, relEmitterY, relEmitterZ,
                            transformScratch[0], transformScratch[3], transformScratch[6],
                            transformScratch[1], transformScratch[4], transformScratch[7],
                            transformScratch[2], transformScratch[5], transformScratch[8]);
                    sim.step(candPool, dt, (float) sliceEnd);
                    for (int j = 0; j < candPool.aliveCount; j++) {
                        if (Math.abs(candPool.posX[j]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posY[j]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posZ[j]) > MAX_SUPPORTED_RANGE) {
                            reportDiagnostic("CORE_PARTICLE_RANGE", cid, candPool.posX[j], candPool.posY[j], candPool.posZ[j], candOriginX[i], candOriginY[i], candOriginZ[i]);
                            rollbackSimulators();
                            return false;
                        }
                    }
                }

                // 3. Birth particles
                boolean inPhase = context.phaseState.status != Model.EffectStatus.COMPLETED && phaseComponents.contains(cid);
                if (inPhase) {
                    // Burst
                    if (!candBurstEmitted[i] && sliceEnd + CorePhaseMachine.EPSILON >= tActStart && sliceStart <= tActEnd + CorePhaseMachine.EPSILON) {
                        int burst = (int) c.emission().burstCount();
                        if (burst > 0) {
                            double tBurst = Math.max(sliceStart, tActStart);
                            float dtBurst = (float) Math.max(0.0, sliceEnd - tBurst);
                            presentation.positionAt(c, tBurst, emitterPosScratch, 0);
                            presentation.fullTransformAt(c, tBurst, transformScratch, 0);
                            double burstEmitterX = emitterPosScratch[0];
                            double burstEmitterY = emitterPosScratch[1];
                            double burstEmitterZ = emitterPosScratch[2];
                            float burstBaseX = (float) (burstEmitterX - candOriginX[i]);
                            float burstBaseY = (float) (burstEmitterY - candOriginY[i]);
                            float burstBaseZ = (float) (burstEmitterZ - candOriginZ[i]);
                            sim.setEmitterTransform(burstBaseX, burstBaseY, burstBaseZ,
                                    transformScratch[0], transformScratch[3], transformScratch[6],
                                    transformScratch[1], transformScratch[4], transformScratch[7],
                                    transformScratch[2], transformScratch[5], transformScratch[8]);

                            float m00 = (float) transformScratch[0];
                            float m10 = (float) transformScratch[1];
                            float m20 = (float) transformScratch[2];
                            float m01 = (float) transformScratch[3];
                            float m11 = (float) transformScratch[4];
                            float m21 = (float) transformScratch[5];
                            float m02 = (float) transformScratch[6];
                            float m12 = (float) transformScratch[7];
                            float m22 = (float) transformScratch[8];
                            float baseScale = (float) transformScratch[9];

                            int prevAlive = candPool.aliveCount;
                            int spawned = sim.spawn(candPool, burst, this.particleRandomSeed, cid.hashCode(), candPhaseVisits[i],
                                    burstBaseX, burstBaseY, burstBaseZ,
                                    m00, m01, m02, m10, m11, m12, m20, m21, m22, baseScale);
                            if (spawned > 0 && dtBurst > 0.0f) {
                                for (int k = spawned - 1; k >= 0; k--) {
                                    sim.stepParticle(candPool, prevAlive + k, dtBurst, (float) sliceEnd);
                                }
                            }
                            for (int k = 0; k < spawned; k++) {
                                int idx = prevAlive + k;
                                if (Math.abs(candPool.posX[idx]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posY[idx]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posZ[idx]) > MAX_SUPPORTED_RANGE) {
                                    reportDiagnostic("CORE_PARTICLE_RANGE", cid, candPool.posX[idx], candPool.posY[idx], candPool.posZ[idx], candOriginX[i], candOriginY[i], candOriginZ[i]);
                                    rollbackSimulators();
                                    return false;
                                }
                            }
                        }
                        candBurstEmitted[i] = true;
                    }

                    // Continuous
                    double sliceOvStart = Math.max(sliceStart, tActStart);
                    double sliceOvEnd = Math.min(sliceEnd, tActEnd);
                    double sliceActiveDt = Math.max(0.0, sliceOvEnd - sliceOvStart);
                    if (sliceActiveDt > 0.0) {
                        double rate = c.emission().ratePerSecond();
                        if (c.emission().rateProgram() != null) {
                            context.setTimeContext(c);
                            rate = ExpressionEvaluator.evaluate(c.emission().rateProgram(),
                                    context.parameters.parameterValues, context.parameters.exprStack);
                        }
                        if (rate > 0.0) {
                            double deltaEmission = rate * sliceActiveDt;
                            double prevEmission = candUnprocessedEmission[i];
                            double totalEmission = prevEmission + deltaEmission;
                            int countToSpawn = (int) totalEmission;
                            if (countToSpawn > 0) {
                                for (int k = 1; k <= countToSpawn; k++) {
                                    double alpha = (k - prevEmission) / deltaEmission;
                                    alpha = Math.clamp(alpha, 0.0, 1.0);
                                    double birthTime = sliceOvStart + alpha * (sliceOvEnd - sliceOvStart);
                                    float dtSub = (float) Math.max(0.0, sliceEnd - birthTime);

                                    presentation.positionAt(c, birthTime, emitterPosScratch, 0);
                                    presentation.fullTransformAt(c, birthTime, transformScratch, 0);
                                    double contEmitterX = emitterPosScratch[0];
                                    double contEmitterY = emitterPosScratch[1];
                                    double contEmitterZ = emitterPosScratch[2];
                                    float contBaseX = (float) (contEmitterX - candOriginX[i]);
                                    float contBaseY = (float) (contEmitterY - candOriginY[i]);
                                    float contBaseZ = (float) (contEmitterZ - candOriginZ[i]);
                                    sim.setEmitterTransform(contBaseX, contBaseY, contBaseZ,
                                            transformScratch[0], transformScratch[3], transformScratch[6],
                                            transformScratch[1], transformScratch[4], transformScratch[7],
                                            transformScratch[2], transformScratch[5], transformScratch[8]);

                                    float m00 = (float) transformScratch[0];
                                    float m10 = (float) transformScratch[1];
                                    float m20 = (float) transformScratch[2];
                                    float m01 = (float) transformScratch[3];
                                    float m11 = (float) transformScratch[4];
                                    float m21 = (float) transformScratch[5];
                                    float m02 = (float) transformScratch[6];
                                    float m12 = (float) transformScratch[7];
                                    float m22 = (float) transformScratch[8];
                                    float baseScale = (float) transformScratch[9];

                                    int prevAlive = candPool.aliveCount;
                                    int spawned = sim.spawn(candPool, 1, this.particleRandomSeed, cid.hashCode(), candPhaseVisits[i],
                                            contBaseX, contBaseY, contBaseZ,
                                            m00, m01, m02, m10, m11, m12, m20, m21, m22, baseScale);
                                    if (spawned > 0 && dtSub > 0.0f) {
                                        sim.stepParticle(candPool, prevAlive, dtSub, (float) sliceEnd);
                                    }
                                    if (spawned > 0) {
                                        if (Math.abs(candPool.posX[prevAlive]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posY[prevAlive]) > MAX_SUPPORTED_RANGE || Math.abs(candPool.posZ[prevAlive]) > MAX_SUPPORTED_RANGE) {
                                            reportDiagnostic("CORE_PARTICLE_RANGE", cid, candPool.posX[prevAlive], candPool.posY[prevAlive], candPool.posZ[prevAlive], candOriginX[i], candOriginY[i], candOriginZ[i]);
                                            rollbackSimulators();
                                            return false;
                                        }
                                    }
                                }
                                candUnprocessedEmission[i] = totalEmission - countToSpawn;
                            } else {
                                candUnprocessedEmission[i] = totalEmission;
                            }
                        }
                    }
                }

                candSimTimes[i] = sliceEnd;
            }

            candSpawnSequences[i] = sim.spawnSequence();
        }

        rollbackSimulators();
        candidatePrepared = true;
        candidateTargetEffectTime = targetEffectTime;
        return true;
    }

    public boolean stepTo(double targetEffectTime) {
        if (count == 0) return true;
        if (!candidatePrepared || Math.abs(candidateTargetEffectTime - targetEffectTime) > CorePhaseMachine.EPSILON) {
            if (!preValidate(targetEffectTime)) {
                return false;
            }
        }

        // Commit candidate state to authoritative state
        double committedPhaseTime = context.phaseState.phaseTime;
        List<String> currentPhaseComponents = context.phaseState.phase().components();
        for (int i = 0; i < count; i++) {
            pools[i].copyFrom(candidatePools[i]);
            originX[i] = candOriginX[i];
            originY[i] = candOriginY[i];
            originZ[i] = candOriginZ[i];
            simTimes[i] = candSimTimes[i];
            unprocessedEmission[i] = candUnprocessedEmission[i];
            burstEmitted[i] = candBurstEmitted[i];
            phaseVisits[i] = candPhaseVisits[i];
            boolean inPhase = context.phaseState.status != Model.EffectStatus.COMPLETED && currentPhaseComponents.contains(componentIds[i]);
            double lifetime = componentLifetimes[i];
            double activation = componentActivations[i];
            active[i] = inPhase
                    && (committedPhaseTime + CorePhaseMachine.EPSILON >= activation)
                    && (committedPhaseTime - activation < lifetime - CorePhaseMachine.EPSILON);
            simulators[i].setSpawnSequence(candSpawnSequences[i]);
        }
        candidatePrepared = false;
        return true;
    }

    /** Camera-relative position interpolation in double precision to eliminate 30M loss. */
    public static void interpolateCameraRelative(
            double originPrevX, double originPrevY, double originPrevZ,
            float posPrevX, float posPrevY, float posPrevZ,
            double originCurrX, double originCurrY, double originCurrZ,
            float posCurrX, float posCurrY, float posCurrZ,
            double camX, double camY, double camZ,
            float alpha,
            float[] outVertex, int offset
    ) {
        double prevCamX = (originPrevX - camX) + (double) posPrevX;
        double prevCamY = (originPrevY - camY) + (double) posPrevY;
        double prevCamZ = (originPrevZ - camZ) + (double) posPrevZ;

        double currCamX = (originCurrX - camX) + (double) posCurrX;
        double currCamY = (originCurrY - camY) + (double) posCurrY;
        double currCamZ = (originCurrZ - camZ) + (double) posCurrZ;

        double lerpX = (1.0 - alpha) * prevCamX + alpha * currCamX;
        double lerpY = (1.0 - alpha) * prevCamY + alpha * currCamY;
        double lerpZ = (1.0 - alpha) * prevCamZ + alpha * currCamZ;

        outVertex[offset] = (float) lerpX;
        outVertex[offset + 1] = (float) lerpY;
        outVertex[offset + 2] = (float) lerpZ;
    }

    public static final class State {
        public final int componentCount;
        public final String[] componentIds;
        public final ComponentSnapshot[] components;

        public State(int componentCount, String[] componentIds, ComponentSnapshot[] components) {
            this.componentCount = componentCount;
            this.componentIds = Arrays.copyOf(componentIds, componentCount);
            this.components = Arrays.copyOf(components, componentCount);
        }
    }

    public static final class ComponentSnapshot {
        public final String componentId;
        public final int aliveCount;
        public final long spawnSequence;
        public final double originX, originY, originZ;
        public final double simTime;
        public final long phaseVisit;
        public final boolean active;
        public final boolean burstEmitted;
        public final double unprocessedEmission;

        public final float[] posX, posY, posZ;
        public final float[] previousPosX, previousPosY, previousPosZ;
        public final float[] velX, velY, velZ;
        public final float[] age, previousAge, lifetime;
        public final float[] size, baseSize;
        public final float[] colorR, colorG, colorB, colorA, baseAlpha;
        public final float[] flipbookPosition;
        public final long[] seed;
        public final long[] spawnIndices;
        public final long[] phaseVisits;
        public final float[] rotation;

        public ComponentSnapshot(
                String componentId, int aliveCount, long spawnSequence,
                double originX, double originY, double originZ,
                double simTime, long phaseVisit, boolean active, boolean burstEmitted, double unprocessedEmission,
                float[] posX, float[] posY, float[] posZ,
                float[] previousPosX, float[] previousPosY, float[] previousPosZ,
                float[] velX, float[] velY, float[] velZ,
                float[] age, float[] previousAge, float[] lifetime,
                float[] size, float[] baseSize,
                float[] colorR, float[] colorG, float[] colorB, float[] colorA, float[] baseAlpha,
                float[] flipbookPosition,
                long[] seed, long[] spawnIndices, long[] phaseVisits,
                float[] rotation
        ) {
            this.componentId = componentId;
            this.aliveCount = aliveCount;
            this.spawnSequence = spawnSequence;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.simTime = simTime;
            this.phaseVisit = phaseVisit;
            this.active = active;
            this.burstEmitted = burstEmitted;
            this.unprocessedEmission = unprocessedEmission;
            this.posX = Arrays.copyOf(posX, aliveCount);
            this.posY = Arrays.copyOf(posY, aliveCount);
            this.posZ = Arrays.copyOf(posZ, aliveCount);
            this.previousPosX = Arrays.copyOf(previousPosX, aliveCount);
            this.previousPosY = Arrays.copyOf(previousPosY, aliveCount);
            this.previousPosZ = Arrays.copyOf(previousPosZ, aliveCount);
            this.velX = Arrays.copyOf(velX, aliveCount);
            this.velY = Arrays.copyOf(velY, aliveCount);
            this.velZ = Arrays.copyOf(velZ, aliveCount);
            this.age = Arrays.copyOf(age, aliveCount);
            this.previousAge = Arrays.copyOf(previousAge, aliveCount);
            this.lifetime = Arrays.copyOf(lifetime, aliveCount);
            this.size = Arrays.copyOf(size, aliveCount);
            this.baseSize = Arrays.copyOf(baseSize, aliveCount);
            this.colorR = Arrays.copyOf(colorR, aliveCount);
            this.colorG = Arrays.copyOf(colorG, aliveCount);
            this.colorB = Arrays.copyOf(colorB, aliveCount);
            this.colorA = Arrays.copyOf(colorA, aliveCount);
            this.baseAlpha = Arrays.copyOf(baseAlpha, aliveCount);
            this.flipbookPosition = Arrays.copyOf(flipbookPosition, aliveCount);
            this.seed = Arrays.copyOf(seed, aliveCount);
            this.spawnIndices = Arrays.copyOf(spawnIndices, aliveCount);
            this.phaseVisits = Arrays.copyOf(phaseVisits, aliveCount);
            this.rotation = Arrays.copyOf(rotation, aliveCount);
        }
    }

    public State saveState() {
        if (count == 0) return null;
        ComponentSnapshot[] snaps = new ComponentSnapshot[count];
        for (int i = 0; i < count; i++) {
            GpuParticleBuffer pool = pools[i];
            int alive = pool.aliveCount;
            snaps[i] = new ComponentSnapshot(
                    componentIds[i], alive, simulators[i].spawnSequence(),
                    originX[i], originY[i], originZ[i],
                    simTimes[i], phaseVisits[i], active[i], burstEmitted[i], unprocessedEmission[i],
                    pool.posX, pool.posY, pool.posZ,
                    pool.previousPosX, pool.previousPosY, pool.previousPosZ,
                    pool.velX, pool.velY, pool.velZ,
                    pool.age, pool.previousAge, pool.lifetime,
                    pool.size, pool.baseSize,
                    pool.colorR, pool.colorG, pool.colorB, pool.colorA, pool.baseAlpha,
                    pool.flipbookPosition,
                    pool.seed, pool.spawnIndices, pool.phaseVisits,
                    pool.rotation
            );
        }
        return new State(count, componentIds, snaps);
    }

    public void restoreState(State state) {
        if (state == null) return;
        this.candidatePrepared = false;
        require(state.componentCount == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.gpuParticleState.componentCount",
                "Component count mismatch: expected " + count + ", got " + state.componentCount);
        for (int i = 0; i < count; i++) {
            ComponentSnapshot snap = state.components[i];
            require(componentIds[i].equals(snap.componentId), "CORE_CHECKPOINT_LAYOUT",
                    "checkpoint.state.gpuParticleState.components[" + i + "].componentId",
                    "Component ID mismatch: expected " + componentIds[i] + ", got " + snap.componentId);

            long maxIdx = 0;
            for (int j = 0; j < snap.aliveCount; j++) {
                long id = snap.spawnIndices[j];
                require(id > 0, "CORE_CHECKPOINT_STATE", "snap.spawnIndices", "Particle spawnIndex must be positive");
                if (id > maxIdx) maxIdx = id;
                for (int k = j + 1; k < snap.aliveCount; k++) {
                    require(snap.spawnIndices[k] != id, "CORE_CHECKPOINT_STATE", "snap.spawnIndices", "Duplicate particle spawnIndex: " + id);
                }
            }
            require(snap.spawnSequence >= maxIdx, "CORE_CHECKPOINT_STATE", "snap.spawnSequence", "spawnSequence must be >= max(spawnIndices)");

            GpuParticleBuffer pool = pools[i];
            pool.clear();
            pool.aliveCount = snap.aliveCount;
            System.arraycopy(snap.posX, 0, pool.posX, 0, snap.aliveCount);
            System.arraycopy(snap.posY, 0, pool.posY, 0, snap.aliveCount);
            System.arraycopy(snap.posZ, 0, pool.posZ, 0, snap.aliveCount);
            System.arraycopy(snap.previousPosX, 0, pool.previousPosX, 0, snap.aliveCount);
            System.arraycopy(snap.previousPosY, 0, pool.previousPosY, 0, snap.aliveCount);
            System.arraycopy(snap.previousPosZ, 0, pool.previousPosZ, 0, snap.aliveCount);
            System.arraycopy(snap.velX, 0, pool.velX, 0, snap.aliveCount);
            System.arraycopy(snap.velY, 0, pool.velY, 0, snap.aliveCount);
            System.arraycopy(snap.velZ, 0, pool.velZ, 0, snap.aliveCount);
            System.arraycopy(snap.age, 0, pool.age, 0, snap.aliveCount);
            System.arraycopy(snap.previousAge, 0, pool.previousAge, 0, snap.aliveCount);
            System.arraycopy(snap.lifetime, 0, pool.lifetime, 0, snap.aliveCount);
            System.arraycopy(snap.size, 0, pool.size, 0, snap.aliveCount);
            System.arraycopy(snap.baseSize, 0, pool.baseSize, 0, snap.aliveCount);
            System.arraycopy(snap.colorR, 0, pool.colorR, 0, snap.aliveCount);
            System.arraycopy(snap.colorG, 0, pool.colorG, 0, snap.aliveCount);
            System.arraycopy(snap.colorB, 0, pool.colorB, 0, snap.aliveCount);
            System.arraycopy(snap.colorA, 0, pool.colorA, 0, snap.aliveCount);
            System.arraycopy(snap.baseAlpha, 0, pool.baseAlpha, 0, snap.aliveCount);
            System.arraycopy(snap.flipbookPosition, 0, pool.flipbookPosition, 0, snap.aliveCount);
            System.arraycopy(snap.seed, 0, pool.seed, 0, snap.aliveCount);
            System.arraycopy(snap.spawnIndices, 0, pool.spawnIndices, 0, snap.aliveCount);
            System.arraycopy(snap.phaseVisits, 0, pool.phaseVisits, 0, snap.aliveCount);
            System.arraycopy(snap.rotation, 0, pool.rotation, 0, snap.aliveCount);

            simulators[i].setSpawnSequence(snap.spawnSequence);
            originX[i] = snap.originX;
            originY[i] = snap.originY;
            originZ[i] = snap.originZ;
            simTimes[i] = snap.simTime;
            phaseVisits[i] = snap.phaseVisit;
            active[i] = snap.active;
            burstEmitted[i] = snap.burstEmitted;
            unprocessedEmission[i] = snap.unprocessedEmission;
        }
    }
}
