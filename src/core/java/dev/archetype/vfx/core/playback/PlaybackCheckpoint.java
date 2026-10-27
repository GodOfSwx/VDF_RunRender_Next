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
}
