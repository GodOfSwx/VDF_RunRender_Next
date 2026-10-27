package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Authoritative particle arrays, reusable workspaces and derived index storage for one instance. */
final class CoreParticleStore {
    final CoreParticleSlotIndex particleSlots;
    final int[] particlePoolOffsets;
    final int[] particlePoolCapacities;
    final int[] particlePoolCursors;
    // Derived DROP_NEWEST allocation indexes; rebuilt from particle state during checkpoint restore.
    final int[] particleExpiryHeapSizes;
    int[] particleExpiryHeapSlots;
    final long[] particleFreeSlotWords;
    // Lazily compacted slots that may still be visible in particle snapshots.
    final long[] particleSnapshotSlotWords;
    // Independent of snapshot compaction: triggers may need the final interval of a dead particle.
    long[] particleKinematicSlotWords=new long[0];
    final double[] particleSpeedBelowStateScratch=new double[6];
    // Trail histories can outlive their particles, so they use a separate sparse index.
    final long[] particleTrailSnapshotSlotWords;
    // Only particles with another possible trail sample remain in the advance index.
    final long[] particleTrailSamplingSlotWords;
    // Derived event-capture death schedule; each live slot has at most one heap entry.
    final int[] particleDeathHeapSizes;
    int[] particleDeathHeapSlots;
    int[] particleDeathHeapPositions;
    long[] particleDeathDueWords;
    final int[] particleFlipbookOffsets;
    final int[] particleTrailPoolOffsets;
    final int[] particleTrailMaxPoints;
    final int[] particleTrailHeads;
    final int[] particleTrailCounts;
    final long[] particleTrailNextSampleIndices;
    final double[] particleTrailTimes;
    final double[] particleTrailX;
    final double[] particleTrailY;
    final double[] particleTrailZ;
    final double[] particleTrailTimeScratch;
    final double[] particleTrailXScratch;
    final double[] particleTrailYScratch;
    final double[] particleTrailZScratch;
    final String[] particleComponentIds;
    final int[] particleComponentIndexBySlot;
    final long[] particleSpawnIndices;
    final long[] particlePhaseVisits;
    final boolean[] particleDeathReported;
    final boolean[] particleSpeedBelowReported;
    final double[] particleDistanceTravelled;
    final double[] particleBirthTimes;
    final double[] particleLifetimes;
    final double[] particleSegmentStartTimes;
    final double[] particleIntegratedTimes;
    final double[] particleInitialRotations;
    final double[] particleAngularVelocities;
    final double[] particleX0;
    final double[] particleY0;
    final double[] particleZ0;
    final double[] particleVx0;
    final double[] particleVy0;
    final double[] particleVz0;
    final double[] particleAx;
    final double[] particleAy;
    final double[] particleAz;
    final double[] particleDrags;
    final double[] particleForceX;
    final double[] particleForceY;
    final double[] particleForceZ;
    final double[] particleForceVx;
    final double[] particleForceVy;
    final double[] particleForceVz;
    // Scratch for atomic re-anchoring when live force-field parameters are rebound.
    double[] particleForceRebaseState;
    boolean[] particleForceRebaseSlots;
    long particleDroppedCount;
    ParticleEventQueue particleEventQueue;
    final double[] particleEventPositionScratch=new double[3];
    final double[] particleEventVelocityScratch=new double[3];
    final double[] particleTriggerPositions=new double[(CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES + 1) * 3];
    final double[] particleTriggerVelocities=new double[(CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES + 1) * 3];
    final double[] particleTriggerDistances=new double[CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES + 1];
    final double[] particleTriggerTimes=new double[CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES + 1];
    final double[] forceStateScratch=new double[6];
    final double[] forceRkScratch=new double[30];
    final double[] forceNoiseScratch=new double[3];
    final double[] forceFieldAccelerationScratch=new double[3];
    final double[] particleRootForwardScratch=new double[3];
    final double[] particleRootRightScratch=new double[3];
    final double[] particleRootUpScratch=new double[3];
    final double[] particleEmitterVelocityScratch=new double[3];
    final SplineSpawnSampler[] particleSplineSamplers;
    final SplineSpawnSampler[][] particleSplineFollowSamplers;
    final double[] particleSplineFractions;
    final double[] particleSplineAngles;
    final double[] particleSplineRadii;
    final double[] splineFollowStateScratch=new double[6];
    final double[] splineFollowBeforeScratch=new double[3];
    final double[] splineFollowAfterScratch=new double[3];
    final double[] particleSplineSampleScratch=new double[9];
    final double[] particleSurfaceSampleScratch=new double[11];
    final double[] particleSplineMaterialScratch=new double[2];
    final double[] splineFollowBeforeOrbitScratch=new double[3];
    final double[] splineFollowAfterOrbitScratch=new double[3];
    final float[] particleColorScratch=new float[4];
    long particleRandomSeed;
    void ensureParticleKinematicSchedule() {
        if(particleKinematicSlotWords.length==0&&particleSnapshotSlotWords.length>0)
            particleKinematicSlotWords=new long[particleSnapshotSlotWords.length];
    }

    CoreParticleStore(CorePlaybackContext context) {

        Definition definition=context.definition;
        this.particlePoolOffsets=new int[definition.components().size()];
        this.particlePoolCapacities=new int[definition.components().size()];
        this.particlePoolCursors=new int[definition.components().size()];
        this.particleTrailPoolOffsets=new int[definition.components().size()];
        this.particleTrailMaxPoints=new int[definition.components().size()];
        this.particleComponentIds=new String[definition.components().size()];
        this.particleSplineSamplers=new SplineSpawnSampler[definition.components().size()];
        this.particleSplineFollowSamplers=new SplineSpawnSampler[definition.components().size()][];
        int particleCapacity = 0;
        boolean hasDropNewest=false;
        for (var c : definition.components().values()) {
            if (c.emission().particleSimulation() != null) {
                int capacity=c.emission().particleSimulation().capacity();
                particleCapacity+=capacity;
                hasDropNewest|=c.emission().particleSimulation().overflowPolicy()==ParticleOverflowPolicy.DROP_NEWEST;
            }
        }
        this.particleExpiryHeapSizes=new int[definition.components().size()];
        this.particleExpiryHeapSlots=new int[hasDropNewest?particleCapacity:0];
        this.particleFreeSlotWords=new long[(particleCapacity+63)>>>6];
        this.particleSnapshotSlotWords=new long[(particleCapacity+63)>>>6];
        this.particleTrailSnapshotSlotWords=new long[(particleCapacity+63)>>>6];
        this.particleTrailSamplingSlotWords=new long[(particleCapacity+63)>>>6];
        this.particleDeathHeapSizes=new int[definition.components().size()];
        // The derived death schedule is needed only after event capture is enabled.
        this.particleDeathHeapSlots=new int[0];
        this.particleDeathHeapPositions=new int[0];
        this.particleDeathDueWords=new long[0];
        this.particleComponentIndexBySlot=new int[particleCapacity];
        Arrays.fill(this.particleFreeSlotWords,-1L);
        if(particleCapacity>0&&(particleCapacity&63)!=0)
            this.particleFreeSlotWords[this.particleFreeSlotWords.length-1]=(1L<<(particleCapacity&63))-1L;
        this.particleSpawnIndices=new long[particleCapacity];
        Arrays.fill(this.particleSpawnIndices, -1L);
        this.particleFlipbookOffsets=new int[particleCapacity];
        this.particleTrailHeads=new int[particleCapacity];
        this.particleTrailCounts=new int[particleCapacity];
        this.particleTrailNextSampleIndices=new long[particleCapacity];
        this.particlePhaseVisits=new long[particleCapacity];
        this.particleDeathReported=new boolean[particleCapacity];
        this.particleSpeedBelowReported=new boolean[particleCapacity];
        this.particleDistanceTravelled=new double[particleCapacity];
        this.particleBirthTimes=new double[particleCapacity];
        this.particleLifetimes=new double[particleCapacity];
        this.particleSegmentStartTimes=new double[particleCapacity];
        this.particleIntegratedTimes=new double[particleCapacity];
        this.particleInitialRotations=new double[particleCapacity];
        this.particleAngularVelocities=new double[particleCapacity];
        this.particleX0=new double[particleCapacity];
        this.particleY0=new double[particleCapacity];
        this.particleZ0=new double[particleCapacity];
        this.particleVx0=new double[particleCapacity];
        this.particleVy0=new double[particleCapacity];
        this.particleVz0=new double[particleCapacity];
        this.particleForceX=new double[particleCapacity];
        this.particleForceY=new double[particleCapacity];
        this.particleForceZ=new double[particleCapacity];
        this.particleForceVx=new double[particleCapacity];
        this.particleForceVy=new double[particleCapacity];
        this.particleForceVz=new double[particleCapacity];
        boolean hasSplineFollow=definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null && c.emission().motion().spline().follow()!=null);
        this.particleSplineFractions=new double[hasSplineFollow?particleCapacity:0];
        this.particleSplineAngles=new double[this.particleSplineFractions.length];
        this.particleSplineRadii=new double[this.particleSplineFractions.length];
        this.particleAx=new double[particleCapacity];
        this.particleAy=new double[particleCapacity];
        this.particleAz=new double[particleCapacity];
        this.particleDrags=new double[particleCapacity];
        this.particleSlots=new CoreParticleSlotIndex(definition,this.particleSpawnIndices,this.particlePhaseVisits,this.particleBirthTimes,this.particleLifetimes);
        int componentIndex=0, particleOffset=0, trailPointOffset=0;
        for (var c : definition.components().values()) {
            context.componentIndices.put(c.id(), componentIndex);
            this.particleComponentIds[componentIndex] = c.id();
            if(c.emission().motion()!=null && c.emission().motion().spline()!=null)
                this.particleSplineSamplers[componentIndex]=new SplineSpawnSampler((SplineMeshGeometry)definition.geometries().get(c.emission().motion().spline().geometry()).spec(),c.emission().motion().spline().requiresFrame(),c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE);
            if(c.emission().motion()!=null && c.emission().motion().spline()!=null && c.emission().motion().spline().follow()!=null) {
                var g=(SplineMeshGeometry)definition.geometries().get(c.emission().motion().spline().geometry()).spec();
                this.particleSplineFollowSamplers[componentIndex]=new SplineSpawnSampler[]{new SplineSpawnSampler(g,c.emission().motion().spline().requiresFrame(),c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE),new SplineSpawnSampler(g,c.emission().motion().spline().requiresFrame(),c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE)};
            }
            var simulation = c.emission().particleSimulation();
            this.particlePoolOffsets[componentIndex] = particleOffset;
            this.particlePoolCapacities[componentIndex] = simulation == null ? 0 : simulation.capacity();
            Arrays.fill(this.particleComponentIndexBySlot,particleOffset,particleOffset+this.particlePoolCapacities[componentIndex],componentIndex);

            particleOffset += this.particlePoolCapacities[componentIndex];
            int maxPoints=simulation==null||simulation.trail()==null?0:simulation.trail().maxPoints();
            this.particleTrailPoolOffsets[componentIndex]=trailPointOffset;
            this.particleTrailMaxPoints[componentIndex]=maxPoints;
            long nextTrailPointOffset=(long)trailPointOffset+(long)this.particlePoolCapacities[componentIndex]*maxPoints;
            require(nextTrailPointOffset<=262144,"CORE_PARTICLE_TRAIL_CAPACITY","components","Total particle trail history cannot exceed 262144 points");
            trailPointOffset=(int)nextTrailPointOffset;
            componentIndex++;
        }
        this.particleTrailTimes=new double[trailPointOffset];
        this.particleTrailX=new double[trailPointOffset];
        this.particleTrailY=new double[trailPointOffset];
        this.particleTrailZ=new double[trailPointOffset];
        int trailScratchSize=trailPointOffset>0?128:0;
        this.particleTrailTimeScratch=new double[trailScratchSize];
        this.particleTrailXScratch=new double[trailScratchSize];
        this.particleTrailYScratch=new double[trailScratchSize];
        this.particleTrailZScratch=new double[trailScratchSize];
    }

    void ensureParticleDeathSchedule() {
        int capacity=this.particleSpawnIndices.length;
        if(this.particleDeathHeapPositions.length==capacity)return;
        this.particleDeathHeapSlots=new int[capacity];
        this.particleDeathHeapPositions=new int[capacity];
        Arrays.fill(this.particleDeathHeapPositions,-1);
        this.particleDeathDueWords=new long[(capacity+63)>>>6];
    }

    void ensureParticleForceRebaseScratch() {
        int capacity=this.particleSpawnIndices.length;
        if(this.particleForceRebaseSlots!=null&&this.particleForceRebaseSlots.length==capacity)return;
        this.particleForceRebaseState=new double[capacity*6];
        this.particleForceRebaseSlots=new boolean[capacity];
    }

    void ensureParticleExpirySchedule() {
        if(this.particleExpiryHeapSlots.length!=this.particleSpawnIndices.length)
            this.particleExpiryHeapSlots=new int[this.particleSpawnIndices.length];
    }
}
