package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;

/** Opaque immutable playback snapshot; mutable storage is never exposed through this gateway. */
public final class PlaybackCheckpoint {
    // Snapshot storage is package-visible only for the codec. Construction
    // still copies mutable instance data, and the public API exposes no arrays.
    record QueuedSignal(String name, SignalPayload payload) {}
    final Definition definition;
    final String sourceJson, phaseId;
    final EffectStatus status;
    final double effectTime, phaseTime;
    final long phaseVisit, transitionCount, parameterVersion, particleDroppedCount, particleRandomSeed;
    final Vec3 anchor, anchorNormal, anchorDirection;
    final SignalPayload lastSignal;
    final Map<String, Double> activeParameters;
    final Map<String, Path> instancePaths, componentTargetPaths;
    final List<String> transitionsTaken;
    final Map<String,TriangleSurfaceSampler> surfaceProviders;
    final List<QueuedSignal> queuedSignals;
    final double[] parameterValues, emissionOffsets, particleProcessedTotals;
    final int[] particlePoolCursors, particleFlipbookOffsets, particleTrailHeads, particleTrailCounts;
    final long[] particleTrailNextSampleIndices;
    final double[] particleTrailTimes, particleTrailX, particleTrailY, particleTrailZ;
    final long[] particleSpawnIndices, particlePhaseVisits;
    final boolean[] particleDeathReported;
    final boolean[] particleSpeedBelowReported;
    final double[] particleDistanceTravelled;
    final ParticleEventQueue particleEventQueue;
    final double[] particleBirthTimes, particleLifetimes, particleSegmentStartTimes, particleIntegratedTimes, particleInitialRotations, particleAngularVelocities, particleX0, particleY0, particleZ0;
    final double[] particleVx0, particleVy0, particleVz0, particleAx, particleAy, particleAz, particleDrags;
    final double[] particleForceX,particleForceY,particleForceZ,particleForceVx,particleForceVy,particleForceVz;
    final double[] particleSplineFractions,particleSplineAngles,particleSplineRadii;
    final CoreMeshPlayback.State meshState;
    final CoreGpuParticlePlayback.State gpuParticleState;


    /**
     * Diagnostic-only checkpoint carrying mesh state, for exercising the raw-state writer.
     *
     * <p>Production checkpoints always come from a live {@link PlaybackEngine}. This constructor
     * exists because some snapshot state (rod material frames) can only be produced through the
     * physics API rather than a VDF document, so a writer regression cannot otherwise reach it.
     * Everything outside the mesh section is left empty and is not claimed to be a valid
     * continuation checkpoint.
     */
    PlaybackCheckpoint(CoreMeshPlayback.State meshState) {
        this.meshState = meshState;
        this.gpuParticleState = null;
        this.surfaceProviders = Map.of();
        this.definition = null; this.sourceJson = null; this.phaseId = "";
        this.status = EffectStatus.RUNNING;
        this.effectTime = 0; this.phaseTime = 0; this.phaseVisit = 0;
        this.transitionCount = 0; this.parameterVersion = 0;
        this.particleDroppedCount = 0; this.particleRandomSeed = 0;
        this.particleEventQueue = null;
        this.anchor = Model.Vec3.ZERO; this.anchorNormal = Model.Vec3.ZERO;
        this.anchorDirection = Model.Vec3.ZERO;
        this.lastSignal = null;
        this.activeParameters = Map.of();
        this.instancePaths = Map.of(); this.componentTargetPaths = Map.of();
        this.transitionsTaken = List.of();
        this.queuedSignals = List.of();
        this.parameterValues = new double[0];
        this.emissionOffsets = new double[0];
        this.particleProcessedTotals = new double[0];
        this.particlePoolCursors = new int[0];
        this.particleFlipbookOffsets = new int[0];
        this.particleTrailHeads = new int[0];
        this.particleTrailCounts = new int[0];
        this.particleTrailNextSampleIndices = new long[0];
        this.particleTrailTimes = new double[0];
        this.particleTrailX = new double[0];
        this.particleTrailY = new double[0];
        this.particleTrailZ = new double[0];
        this.particleSpawnIndices = new long[0];
        this.particlePhaseVisits = new long[0];
        this.particleDeathReported = new boolean[0];
        this.particleSpeedBelowReported = new boolean[0];
        this.particleDistanceTravelled = new double[0];
        this.particleBirthTimes = new double[0];
        this.particleLifetimes = new double[0];
        this.particleSegmentStartTimes = new double[0];
        this.particleIntegratedTimes = new double[0];
        this.particleInitialRotations = new double[0];
        this.particleAngularVelocities = new double[0];
        this.particleX0 = new double[0]; this.particleY0 = new double[0]; this.particleZ0 = new double[0];
        this.particleVx0 = new double[0]; this.particleVy0 = new double[0]; this.particleVz0 = new double[0];
        this.particleAx = new double[0]; this.particleAy = new double[0]; this.particleAz = new double[0];
        this.particleDrags = new double[0];
        this.particleForceX = new double[0]; this.particleForceY = new double[0]; this.particleForceZ = new double[0];
        this.particleForceVx = new double[0]; this.particleForceVy = new double[0]; this.particleForceVz = new double[0];
        this.particleSplineFractions = new double[0];
        this.particleSplineAngles = new double[0];
        this.particleSplineRadii = new double[0];
    }

    // A private validated staging instance transfers its arrays; ordinary checkpoints always copy.
    PlaybackCheckpoint(PlaybackEngine instance,boolean copyArrays) {
        meshState=instance.meshes!=null?instance.meshes.saveState():null;
        gpuParticleState=instance.gpuParticles!=null?instance.gpuParticles.saveState():null;
        surfaceProviders=Map.copyOf(instance.state.surfaceProviders);
        definition=instance.state.definition; sourceJson=definition.toVdfJson(); phaseId=instance.state.phaseState.phaseId; status=instance.state.phaseState.status;
        effectTime=instance.state.phaseState.effectTime; phaseTime=instance.state.phaseState.phaseTime; phaseVisit=instance.state.phaseState.phaseVisit;
        transitionCount=instance.state.phaseState.transitionCount; parameterVersion=instance.state.parameters.parameterVersion;
        particleDroppedCount=instance.particles.store.particleDroppedCount; particleRandomSeed=instance.particles.store.particleRandomSeed;
        particleEventQueue=instance.particles.store.particleEventQueue==null?null:copyArrays?new ParticleEventQueue(instance.particles.store.particleEventQueue):instance.particles.store.particleEventQueue;
        anchor=instance.state.phaseState.anchor; anchorNormal=instance.state.phaseState.anchorNormal; anchorDirection=instance.state.phaseState.anchorDirection;
        lastSignal=instance.state.phaseState.lastSignal;
        activeParameters=Collections.unmodifiableMap(new LinkedHashMap<>(instance.state.parameters.activeParameters));
        instancePaths=Collections.unmodifiableMap(new LinkedHashMap<>(instance.state.instancePaths));
        componentTargetPaths=Collections.unmodifiableMap(new LinkedHashMap<>(instance.state.componentTargetPaths));
        transitionsTaken=List.copyOf(instance.state.phaseState.transitionsTaken);
        var queued=new ArrayList<QueuedSignal>(instance.state.phaseState.pendingSignalCount);
        for(int i=0;i<instance.state.phaseState.pendingSignalCount;i++) {
            int slot=(instance.state.phaseState.pendingSignalHead+i)%instance.state.phaseState.pendingSignals.length;
            queued.add(new QueuedSignal(instance.state.phaseState.pendingSignals[slot],instance.state.phaseState.pendingPayloads[slot]));
        }
        queuedSignals=List.copyOf(queued);
        parameterValues=(copyArrays?instance.state.parameters.parameterValues.clone():instance.state.parameters.parameterValues); emissionOffsets=(copyArrays?instance.emission.emissionOffsets.clone():instance.emission.emissionOffsets);
        particleProcessedTotals=(copyArrays?instance.emission.particleProcessedTotals.clone():instance.emission.particleProcessedTotals); particlePoolCursors=(copyArrays?instance.particles.store.particlePoolCursors.clone():instance.particles.store.particlePoolCursors);
        particleFlipbookOffsets=(copyArrays?instance.particles.store.particleFlipbookOffsets.clone():instance.particles.store.particleFlipbookOffsets);
        particleTrailHeads=(copyArrays?instance.particles.store.particleTrailHeads.clone():instance.particles.store.particleTrailHeads); particleTrailCounts=(copyArrays?instance.particles.store.particleTrailCounts.clone():instance.particles.store.particleTrailCounts);
        particleTrailNextSampleIndices=(copyArrays?instance.particles.store.particleTrailNextSampleIndices.clone():instance.particles.store.particleTrailNextSampleIndices);
        particleTrailTimes=(copyArrays?instance.particles.store.particleTrailTimes.clone():instance.particles.store.particleTrailTimes); particleTrailX=(copyArrays?instance.particles.store.particleTrailX.clone():instance.particles.store.particleTrailX);
        particleTrailY=(copyArrays?instance.particles.store.particleTrailY.clone():instance.particles.store.particleTrailY); particleTrailZ=(copyArrays?instance.particles.store.particleTrailZ.clone():instance.particles.store.particleTrailZ);
        particleSpawnIndices=(copyArrays?instance.particles.store.particleSpawnIndices.clone():instance.particles.store.particleSpawnIndices); particlePhaseVisits=(copyArrays?instance.particles.store.particlePhaseVisits.clone():instance.particles.store.particlePhaseVisits);
        particleDeathReported=(copyArrays?instance.particles.store.particleDeathReported.clone():instance.particles.store.particleDeathReported);
        particleSpeedBelowReported=(copyArrays?instance.particles.store.particleSpeedBelowReported.clone():instance.particles.store.particleSpeedBelowReported);particleDistanceTravelled=(copyArrays?instance.particles.store.particleDistanceTravelled.clone():instance.particles.store.particleDistanceTravelled);
        particleBirthTimes=(copyArrays?instance.particles.store.particleBirthTimes.clone():instance.particles.store.particleBirthTimes); particleLifetimes=(copyArrays?instance.particles.store.particleLifetimes.clone():instance.particles.store.particleLifetimes);
        particleSegmentStartTimes=(copyArrays?instance.particles.store.particleSegmentStartTimes.clone():instance.particles.store.particleSegmentStartTimes); particleIntegratedTimes=(copyArrays?instance.particles.store.particleIntegratedTimes.clone():instance.particles.store.particleIntegratedTimes);
        particleInitialRotations=(copyArrays?instance.particles.store.particleInitialRotations.clone():instance.particles.store.particleInitialRotations); particleAngularVelocities=(copyArrays?instance.particles.store.particleAngularVelocities.clone():instance.particles.store.particleAngularVelocities);
        particleX0=(copyArrays?instance.particles.store.particleX0.clone():instance.particles.store.particleX0); particleY0=(copyArrays?instance.particles.store.particleY0.clone():instance.particles.store.particleY0); particleZ0=(copyArrays?instance.particles.store.particleZ0.clone():instance.particles.store.particleZ0);
        particleVx0=(copyArrays?instance.particles.store.particleVx0.clone():instance.particles.store.particleVx0); particleVy0=(copyArrays?instance.particles.store.particleVy0.clone():instance.particles.store.particleVy0); particleVz0=(copyArrays?instance.particles.store.particleVz0.clone():instance.particles.store.particleVz0);
        particleForceX=(copyArrays?instance.particles.store.particleForceX.clone():instance.particles.store.particleForceX);particleForceY=(copyArrays?instance.particles.store.particleForceY.clone():instance.particles.store.particleForceY);particleForceZ=(copyArrays?instance.particles.store.particleForceZ.clone():instance.particles.store.particleForceZ);
        particleForceVx=(copyArrays?instance.particles.store.particleForceVx.clone():instance.particles.store.particleForceVx);particleForceVy=(copyArrays?instance.particles.store.particleForceVy.clone():instance.particles.store.particleForceVy);particleForceVz=(copyArrays?instance.particles.store.particleForceVz.clone():instance.particles.store.particleForceVz);
        particleSplineFractions=(copyArrays?instance.particles.store.particleSplineFractions.clone():instance.particles.store.particleSplineFractions);particleSplineAngles=(copyArrays?instance.particles.store.particleSplineAngles.clone():instance.particles.store.particleSplineAngles);particleSplineRadii=(copyArrays?instance.particles.store.particleSplineRadii.clone():instance.particles.store.particleSplineRadii);
        particleAx=(copyArrays?instance.particles.store.particleAx.clone():instance.particles.store.particleAx); particleAy=(copyArrays?instance.particles.store.particleAy.clone():instance.particles.store.particleAy); particleAz=(copyArrays?instance.particles.store.particleAz.clone():instance.particles.store.particleAz);
        particleDrags=(copyArrays?instance.particles.store.particleDrags.clone():instance.particles.store.particleDrags);
    }
    public String definitionId() { return definition.id(); }
    public String phaseId() { return phaseId; }
    public EffectStatus status() { return status; }
    public double effectTimeSeconds() { return effectTime; }
    public long phaseVisit() { return phaseVisit; }
    public int particleSlotCapacity() { return particleSpawnIndices.length; }
    public int pendingSignalCount() { return queuedSignals.size(); }
    public int pendingParticleEventCount() { return particleEventQueue==null?0:particleEventQueue.count; }
    public CoreGpuParticlePlayback.State gpuParticleState() { return gpuParticleState; }

    /**
     * On-demand diagnostic capture of continuation state in original types.
     *
     * <p>Reads this checkpoint only: it cannot advance, restore, or consume RNG state, and it
     * exposes no internal array. The durable checkpoint codec is a different contract and is not
     * used here, because it normalizes numbers this stream must preserve.
     */
    public void writeRawState(Appendable out) { RawStateWriter.write(this, java.util.Objects.requireNonNull(out, "out")); }
}
