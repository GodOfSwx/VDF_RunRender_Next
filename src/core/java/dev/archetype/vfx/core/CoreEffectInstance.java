package dev.archetype.vfx.core;

import java.util.*;
import dev.archetype.vfx.core.playback.PlaybackEngine;
import static dev.archetype.vfx.core.Model.*;

/** Stable playback API. Mutable simulation state is owned by the playback implementation package. */
public final class CoreEffectInstance {
    private final PlaybackEngine engine;

    private CoreEffectInstance(PlaybackEngine engine) { this.engine=engine; }

    public enum ParameterUpdatePolicy { PRESERVE_PROGRESS, PRESERVE_TIME, RESTART_PHASE }
    /** Named retarget policy: keep the current position and the existing completion time. */
    public enum PathTargetPolicy { PRESERVE_CURRENT_POSITION_AND_REMAINING_TIME }
    /** Factual gameplay data carried with a semantic signal. Null vectors mean 'not supplied'. */
    public record SignalPayload(Vec3 position, Vec3 normal, Vec3 direction, Map<String,Double> parameters) {
        public SignalPayload { parameters=parameters==null?Map.of():Map.copyOf(parameters); }
        public static SignalPayload at(Vec3 position) { return new SignalPayload(position,null,null,Map.of()); }
    }
    @FunctionalInterface
    public interface SpaceResolver {
        Vec3 toWorld(Space space, Vec3 point, Vec3 phaseAnchor, double effectTime);
    }
    /** In-place resolver for integrations that also need allocation-free coordinate transforms. */
    @FunctionalInterface
    public interface BufferedSpaceResolver extends SpaceResolver {
        void toWorldInto(Space space, double[] point, double anchorX, double anchorY, double anchorZ, double effectTime);
        @Override default Vec3 toWorld(Space space, Vec3 point, Vec3 anchor, double time) {
            double[] out={point.x(),point.y(),point.z()};
            toWorldInto(space,out,anchor.x(),anchor.y(),anchor.z(),time);
            return new Vec3(out[0],out[1],out[2]);
        }
    }
    /** Mutable caller-owned output. Never retain its contents across the next write without copying. */
    public static final class FrameBuffer {
        public final String[] ids;
        public final ComponentStatus[] states;
        public final PresentationRole[] presentationRoles;
        public final String[] geometries;
        public final String[] materials;
        public final double[] age, progress, x, y, z, endX, endY, endZ, scaleX, scaleY, scaleZ;
        public final double[] rotationX,rotationY,rotationZ,rightX,rightY,rightZ,upX,upY,upZ,forwardX,forwardY,forwardZ,opacity,dissolve,rate;
        public final double[] colorR, colorG, colorB, emission;
        public final double[] roughness, normalStrength, alphaCutoff;
        public final double[] motionDimX, motionDimY, motionDimZ, motionDrag;
        public final double[] geomParam0, geomParam1;
        /** Flat row-major presentation controls; see PresentationChannels. */
        public final double[] presentation;
        public final double[] splineControlPoints;
        public final int[] splineControlPointCounts;
        public final long[] emitted;
        public int count;
        public EffectStatus status;
        public boolean isPaused;
        public Model.EffectMetadata metadata;
        public String phaseId;
        public double effectTime, phaseTime, anchorX, anchorY, anchorZ;
        public double anchorNormalX, anchorNormalY, anchorNormalZ;
        public double anchorDirX, anchorDirY, anchorDirZ;
        public long phaseVisit,transitionCount;
        public long parameterVersion;
        public FrameBuffer(int capacity) {
            this(capacity,true);
        }
        /** Disable coordinate storage only for definitions without animated spline control points. */
        public FrameBuffer(int capacity,boolean splineControls) {
            if(capacity<1)throw new IllegalArgumentException("Positive capacity required");
            ids=new String[capacity]; states=new ComponentStatus[capacity]; emitted=new long[capacity];
            presentationRoles=new PresentationRole[capacity];
            geometries=new String[capacity];
            materials=new String[capacity];
            age=new double[capacity]; progress=new double[capacity];
            x=new double[capacity]; y=new double[capacity]; z=new double[capacity];
            endX=new double[capacity]; endY=new double[capacity]; endZ=new double[capacity];
            scaleX=new double[capacity]; scaleY=new double[capacity]; scaleZ=new double[capacity];
            rotationX=new double[capacity];rotationY=new double[capacity];rotationZ=new double[capacity];
            rightX=new double[capacity];rightY=new double[capacity];rightZ=new double[capacity];
            upX=new double[capacity];upY=new double[capacity];upZ=new double[capacity];
            forwardX=new double[capacity];forwardY=new double[capacity];forwardZ=new double[capacity];
            opacity=new double[capacity]; dissolve=new double[capacity]; rate=new double[capacity];
            colorR=new double[capacity]; colorG=new double[capacity]; colorB=new double[capacity]; emission=new double[capacity];
            roughness=new double[capacity]; normalStrength=new double[capacity]; alphaCutoff=new double[capacity];
            motionDimX=new double[capacity]; motionDimY=new double[capacity]; motionDimZ=new double[capacity]; motionDrag=new double[capacity];
            geomParam0=new double[capacity]; geomParam1=new double[capacity];
            presentation=new double[capacity*PresentationChannels.COUNT];
            splineControlPoints=new double[splineControls?capacity*SplineControlPoints.STRIDE:0];splineControlPointCounts=new int[capacity];
            status=EffectStatus.RUNNING;
            metadata=Model.EffectMetadata.EMPTY;
        }
    }
    /** Reusable caller-owned output containing the live particles at one effect time. */
    public static final class ParticleFrameBuffer extends ParticleFrameData {
        public final double[] normalizedAge, size, opacity, rotationRadians, colorR, colorG, colorB, colorA, flipbookBlend;
        public ParticleFrameBuffer(int capacity) {
            super(capacity);
            normalizedAge=new double[capacity]; size=new double[capacity]; opacity=new double[capacity];
            rotationRadians=new double[capacity]; colorR=new double[capacity]; colorG=new double[capacity];
            colorB=new double[capacity]; colorA=new double[capacity]; flipbookBlend=new double[capacity];
        }
        @Override void appearance(int row,double normalized,double sizeValue,double opacityValue,double rotation,
                                  float red,float green,float blue,float alpha,double blend) {
            normalizedAge[row]=normalized; size[row]=sizeValue; opacity[row]=opacityValue; rotationRadians[row]=rotation;
            colorR[row]=red; colorG[row]=green; colorB[row]=blue; colorA[row]=alpha; flipbookBlend[row]=blend;
        }
        @Override public double normalizedAge(int row){return normalizedAge[row];}
        @Override public double size(int row){return size[row];}
        @Override public double opacity(int row){return opacity[row];}
        @Override public double rotation(int row){return rotationRadians[row];}
        @Override public double red(int row){return colorR[row];}
        @Override public double green(int row){return colorG[row];}
        @Override public double blue(int row){return colorB[row];}
        @Override public double alpha(int row){return colorA[row];}
        @Override public double flipbookBlend(int row){return flipbookBlend[row];}
    }
    /** Reusable caller-owned output of bounded particle trails, with points flattened oldest-to-newest. */
    public static final class ParticleTrailBuffer {
        public final String[] componentIds;
        public final long[] spawnIndices, phaseVisits;
        public final int[] firstPoint, trailPointCounts;
        public final double[] pointTimes, pointAges, normalizedAges, x, y, z, width, colorR, colorG, colorB, colorA;
        public int count, pointCount;
        public double effectTime;
        public ParticleTrailBuffer(int particleCapacity, int pointCapacity) {
            if(particleCapacity<1||pointCapacity<1)throw new IllegalArgumentException("Positive trail buffer capacities required");
            componentIds=new String[particleCapacity]; spawnIndices=new long[particleCapacity]; phaseVisits=new long[particleCapacity];
            firstPoint=new int[particleCapacity]; trailPointCounts=new int[particleCapacity];
            pointTimes=new double[pointCapacity]; pointAges=new double[pointCapacity]; normalizedAges=new double[pointCapacity];
            x=new double[pointCapacity]; y=new double[pointCapacity]; z=new double[pointCapacity]; width=new double[pointCapacity];
            colorR=new double[pointCapacity]; colorG=new double[pointCapacity]; colorB=new double[pointCapacity]; colorA=new double[pointCapacity];
        }
    }
    public enum ParticleEventType { BIRTH, COLLISION, DEATH, SPEED_BELOW, DISTANCE_STEP }
    /** Reusable caller-owned destination for ordered particle lifecycle and collision events. */
    public static final class ParticleEventBuffer {
        public final ParticleEventType[] types;
        public final String[] componentIds, particleTypes, subEmitterIds;
        public final long[] spawnIndices, phaseVisits;
        public final int[] generations;
        public final double[] effectTimes, ages, lifetimes, x, y, z, velocityX, velocityY, velocityZ;
        public final double[] normalX, normalY, normalZ;
        public int count;
        public long droppedCount;
        public double effectTime;
        public ParticleEventBuffer(int capacity) {
            if(capacity<1)throw new IllegalArgumentException("Positive event capacity required");
            types=new ParticleEventType[capacity]; componentIds=new String[capacity]; particleTypes=new String[capacity]; subEmitterIds=new String[capacity];
            spawnIndices=new long[capacity]; phaseVisits=new long[capacity]; generations=new int[capacity];
            effectTimes=new double[capacity]; ages=new double[capacity]; lifetimes=new double[capacity];
            x=new double[capacity]; y=new double[capacity]; z=new double[capacity];
            velocityX=new double[capacity]; velocityY=new double[capacity]; velocityZ=new double[capacity];
            normalX=new double[capacity]; normalY=new double[capacity]; normalZ=new double[capacity];
        }
    }
    /** Immutable in-memory checkpoint. Restore it into an instance created from the same VDF. */
    public static final class Checkpoint {
        private final dev.archetype.vfx.core.playback.PlaybackCheckpoint state;

        private Checkpoint(dev.archetype.vfx.core.playback.PlaybackCheckpoint state) { this.state=state; }
        public String definitionId() { return state.definitionId(); }
        public String phaseId() { return state.phaseId(); }
        public EffectStatus status() { return state.status(); }
        public double effectTimeSeconds() { return state.effectTimeSeconds(); }
        public long phaseVisit() { return state.phaseVisit(); }
        public int particleSlotCapacity() { return state.particleSlotCapacity(); }
        public int pendingSignalCount() { return state.pendingSignalCount(); }
        public int pendingParticleEventCount() { return state.pendingParticleEventCount(); }

        /**
         * Writes a typed diagnostic capture of the state this checkpoint continues from.
         *
         * <p>Not the durable checkpoint format: floats and doubles keep their raw bits and
         * integral values keep their own types, so the determinism comparator sees differences the
         * normalized durable codec would hide. Callers own the buffer; no internal array is
         * returned or exposed, and capturing cannot change a run.
         */
        public void writeRawState(Appendable out) { state.writeRawState(out); }
    }

    public FrameBuffer newFrameBuffer() { return engine.newFrameBuffer(); }
    public MeshFrameBuffer newMeshFrameBuffer() { return engine.newMeshFrameBuffer(); }
    public void snapshotMeshInto(MeshFrameBuffer out) { engine.snapshotMeshInto(out); }
    /**
     * True when this definition has at least one cloth or rod component.
     *
     * <p>Exposed so a caller can decide whether allocating a {@link MeshFrameBuffer} pair is worth
     * 1 MiB of direct memory. A {@code MeshFrameBuffer} is 32 entries of 16.384 bytes each — 512 KiB
     * — and {@code VdfInstance} keeps a previous/current pair for interpolation. A definition with
     * no mesh component publishes nothing into it, so the pair is pure waste there.
     */
    public boolean hasMeshes() { return engine.hasMeshes(); }
    public ParticleFrameBuffer newParticleFrameBuffer() { return engine.newParticleFrameBuffer(); }
    public ParticleRenderBuffer newParticleRenderBuffer() { return engine.newParticleRenderBuffer(); }
    public ParticleTrailBuffer newParticleTrailBuffer() { return engine.newParticleTrailBuffer(); }
    /** Enables bounded lifecycle-event capture and allocates a reusable destination buffer. */
    public ParticleEventBuffer newParticleEventBuffer() { return engine.newParticleEventBuffer(); }
    public ParticleEventBuffer newParticleEventBuffer(int capacity) { return engine.newParticleEventBuffer(capacity); }
    public int pendingParticleEventCount() { return engine.pendingParticleEventCount(); }
    /** Copies pending events in deterministic timestamp order, then drains the internal queue. */
    public void drainParticleEventsInto(ParticleEventBuffer out) { engine.drainParticleEventsInto(out); }
    /** Records an adapter-resolved world-space collision without making Core query the game world. */
    public void reportParticleCollision(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 hitPosition,Vec3 normal) { engine.reportParticleCollision(componentId,spawnIndex,particlePhaseVisit,hitPosition,normal); }
    /**
     * Records a world-space collision at its exact effect-time and optionally applies the authored response.
     * For BOUNCE or SLIDE, the normal must point out of the contacted surface so an incoming velocity has a negative dot product.
     */
    public void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                         Vec3 hitPosition,Vec3 normal) { engine.reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,hitPosition,normal); }
    /** Primitive-coordinate variant for platform adapters with reusable contact scratch storage. */
    public void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                         double hitX,double hitY,double hitZ,double normalX,double normalY,double normalZ) {
        engine.reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,hitX,hitY,hitZ,normalX,normalY,normalZ);
    }
    /** Corrects a SLIDE contact only after the adapter confirms support at the current endpoint. */
    public void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 planePoint,Vec3 normal) { engine.constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planePoint,normal); }
    /** Primitive-coordinate variant for platform adapters with reusable contact scratch storage. */
    public void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,
                                         double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        engine.constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ);
    }
    /** Removes residual penetration after the adapter confirms a supported SLIDE or BOUNCE contact. */
    public void correctParticlePenetration(String componentId,long spawnIndex,long particlePhaseVisit,
                                           double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        engine.correctParticlePenetration(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ);
    }
    public Definition definition() { return engine.definition(); }
    /** G6-D: playback GPU particle multi-emitter (pools, origins, diagnostics). */
    public dev.archetype.vfx.core.playback.CoreGpuParticlePlayback gpuParticles() { return engine.gpuParticles(); }
    /** Snapshot of parameter-resolved reusable paths for adapter-owned geometry simulations. */
    public Map<String,Path> resolvedPaths() { return engine.resolvedPaths(); }
    /** Read-only lookup without copying the instance path map. */
    public Path resolvedPath(String id) { return engine.resolvedPath(id); }
    /** Evaluated lifetime, including dynamic parameter/time expressions. */
    public double componentLifetimeSeconds(String id) { return engine.componentLifetimeSeconds(id); }
    /** Next authored phase/component boundary, relative to the current phase clock. */
    public double secondsUntilNextBoundary() { return engine.secondsUntilNextBoundary(); }
    public EffectStatus status() { return engine.status(); }
    public double effectTimeSeconds() { return engine.effectTimeSeconds(); }
    /** Returns the per-instance seed used for future particle births. */
    public long particleRandomSeed() { return engine.particleRandomSeed(); }
    /**
     * Sets the deterministic per-instance particle seed. The default value 0 preserves the
     * authored-seed sequence exactly; changing it affects future particle births only.
     */
    public void setParticleRandomSeed(long seed) { engine.setParticleRandomSeed(seed); }
    /** Binds an immutable, already scaled mesh snapshot before the first birth. No game/GPU callbacks. */
    public void bindSurfaceProvider(String componentId,TriangleSurfaceSampler provider) { engine.bindSurfaceProvider(componentId,provider); }
    public long transitionCount() { return engine.transitionCount(); }
    public long phaseVisit() { return engine.phaseVisit(); }
    public SignalPayload lastSignal() { return engine.lastSignal(); }
    public Vec3 anchor() { return engine.anchor(); }
    public Vec3 anchorNormal() { return engine.anchorNormal(); }
    public Vec3 anchorDirection() { return engine.anchorDirection(); }
    /** Captures the complete mutable Core state for deterministic in-process replay. */
    public Checkpoint checkpoint() { return new Checkpoint(engine.checkpoint()); }
    /** Restores an immutable checkpoint produced from the same authored VDF definition. */
    public void restore(Checkpoint checkpoint) { engine.restore(Objects.requireNonNull(checkpoint,"checkpoint").state); }
    /** Exports a versioned JSON checkpoint tied to this exact authored VDF definition. */
    public String exportCheckpointJson() { return engine.exportCheckpointJson(); }
    /** Validates and restores a durable JSON checkpoint without mutating this instance on parse failure. */
    public void restoreCheckpointJson(String json) { engine.restoreCheckpointJson(json); }
    public static CoreEffectInstance start(Definition definition, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.start(definition,parameters)); }
    public static CoreEffectInstance start(Definition definition, Vec3 origin, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.start(definition,origin,parameters)); }
    public static CoreEffectInstance start(Definition definition, Vec3 origin, SpaceResolver resolver, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.start(definition,origin,resolver,parameters)); }
    public static CoreEffectInstance create(Definition definition) { return new CoreEffectInstance(PlaybackEngine.create(definition)); }
    public static CoreEffectInstance create(Definition definition, Vec3 origin) { return new CoreEffectInstance(PlaybackEngine.create(definition,origin)); }
    public static CoreEffectInstance create(Definition definition, Vec3 origin, SpaceResolver resolver) { return new CoreEffectInstance(PlaybackEngine.create(definition,origin,resolver)); }
    public static CoreEffectInstance create(Definition definition, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.create(definition,parameters)); }
    public static CoreEffectInstance create(Definition definition, Vec3 origin, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.create(definition,origin,parameters)); }
    public static CoreEffectInstance create(Definition definition, Vec3 origin, SpaceResolver resolver, Map<String,Double> parameters) { return new CoreEffectInstance(PlaybackEngine.create(definition,origin,resolver,parameters)); }
    public static CoreEffectInstance start(Definition definition) { return new CoreEffectInstance(PlaybackEngine.start(definition)); }
    public static CoreEffectInstance start(Definition definition, Vec3 origin) { return new CoreEffectInstance(PlaybackEngine.start(definition,origin)); }
    public static CoreEffectInstance start(Definition definition, Vec3 origin, SpaceResolver resolver) { return new CoreEffectInstance(PlaybackEngine.start(definition,origin,resolver)); }
    public Map<String, Double> activeParameters() { return engine.activeParameters(); }
    public long parameterVersion() { return engine.parameterVersion(); }
    public double[] parameterValues() { return engine.parameterValues(); }
    public double parameter(int slot) { return engine.parameter(slot); }
    /**
     * Retargets one component's path in the path's authoring coordinate space.
     * The current path position and remaining completion time are preserved; speed adapts
     * to the new remaining distance. This instance never queries entities or the adapter.
     */
    public void updatePathTarget(String componentId,Vec3 destination) { engine.updatePathTarget(componentId,destination); }
    public void updatePathTarget(String componentId,Vec3 destination,PathTargetPolicy policy) { engine.updatePathTarget(componentId,destination,policy); }
    /** Synchronous gameplay sample in authored path space. Late samples are rejected without changing the trajectory. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double sampleEffectTime,double predictionSeconds) { return engine.updateMovingTarget(componentId,destination,velocity,sampleEffectTime,predictionSeconds); }
    /** Bounds the extrapolated lead, in authored path units; does not limit projectile turn rate. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double sampleEffectTime,double predictionSeconds,double maxPredictionDistance) { return engine.updateMovingTarget(componentId,destination,velocity,sampleEffectTime,predictionSeconds,maxPredictionDistance); }
    public Path resolvedComponentPath(String componentId) { return engine.resolvedComponentPath(componentId); }
    public double parameter(String name, double defaultValue) { return engine.parameter(name,defaultValue); }
    public Snapshot update(double deltaSeconds) { return engine.update(deltaSeconds); }
    /** Applies validated numeric gameplay overrides without reparsing the authored JSON text. */
    public void updateParameters(Map<String,Double> parameters) { engine.updateParameters(parameters); }
    public void updateParameters(Map<String,Double> parameters, ParameterUpdatePolicy policy) { engine.updateParameters(parameters,policy); }
    /** Advances clocks without allocating an immutable snapshot. */
    public void advance(double deltaSeconds) { engine.advance(deltaSeconds); }
    /**
     * Samples the current phase at a future clock up to its next authored boundary,
     * without advancing simulation, changing phases or creating particles/events.
     * Caller owns the reusable frame. Like snapshotInto, this is not a concurrent API.
     */
    public void sampleCurrentPhaseInto(double atEffectTime,FrameBuffer outFrame) { engine.sampleCurrentPhaseInto(atEffectTime,outFrame); }
    /**
     * Commits simulation up to a factual signal, giving it priority over an automatic
     * transition at the same clock. The caller must split at the next authored boundary
     * and advance any remainder separately. No checkpoint or render snapshot is allocated.
     */
    public void advanceAndSignalInto(double deltaSeconds,String signal,SignalPayload payload,FrameBuffer outFrame) { engine.advanceAndSignalInto(deltaSeconds,signal,payload,outFrame); }
    /**
     * Advances only already-created particles after the effect graph has completed.
     * This keeps particle lifetime, death events, and trail expiration moving without
     * evaluating completed emitters or creating new particles.
     */
    public void advanceParticleSimulation(double deltaSeconds) { engine.advanceParticleSimulation(deltaSeconds); }
    public Snapshot signal(String signal) { return engine.signal(signal); }
    /** Optional hitPosition is factual world data supplied by Runtime after a collision query. */
    public Snapshot signal(String signal, Vec3 hitPosition) { return engine.signal(signal,hitPosition); }
    /** Consumes a semantic signal together with authoritative presentation data supplied by gameplay. */
    public Snapshot signal(String signal, SignalPayload payload) { return engine.signal(signal,payload); }
    public void signalInto(String signal, FrameBuffer outFrame) { engine.signalInto(signal,outFrame); }
    public void signalInto(String signal, Vec3 hitPosition, FrameBuffer outFrame) { engine.signalInto(signal,hitPosition,outFrame); }
    /**
     * Zero-allocation signal API that applies a signal and writes the resulting frame directly into outFrame.
     */
    public void signalInto(String signal, SignalPayload payload, FrameBuffer outFrame) { engine.signalInto(signal,payload,outFrame); }
    public int pendingSignalCount() { return engine.pendingSignalCount(); }
    public Snapshot start() { return engine.start(); }
    public void startInto(FrameBuffer outFrame) { engine.startInto(outFrame); }
    public Snapshot pause() { return engine.pause(); }
    public void pauseInto(FrameBuffer outFrame) { engine.pauseInto(outFrame); }
    public Snapshot resume() { return engine.resume(); }
    public void resumeInto(FrameBuffer outFrame) { engine.resumeInto(outFrame); }
    public Snapshot cancel() { return engine.cancel(); }
    public void cancelInto(FrameBuffer outFrame) { engine.cancelInto(outFrame); }
    public Snapshot stop() { return engine.stop(); }
    public void stopInto(FrameBuffer outFrame) { engine.stopInto(outFrame); }
    public Snapshot snapshot() { return engine.snapshot(); }
    public void snapshotInto(FrameBuffer out) { engine.snapshotInto(out); }
    /** Writes current live particle states into a reusable caller-owned buffer. */
    public void snapshotParticlesInto(ParticleFrameBuffer out) { engine.snapshotParticlesInto(out); }
    /** Direct mixed precision output; does not modify the authoritative particle store. */
    public void snapshotParticleRenderInto(ParticleRenderBuffer out) { engine.snapshotParticleRenderInto(out); }
    /**
     * Samples an already-live spline follower into caller-owned XYZ/velocity storage.
     * Does not advance playback or emit events. Uses current parameters/root pose and
     * the current phase translated to the requested effect clock; callers must split
     * interpolation at phase, parameter and root-pose update boundaries. Like other
     * instance scratch-buffer APIs, this method is not safe for concurrent callers.
     */
    public boolean sampleSplineFollowState(String componentId,long spawnIndex,long visit,double atEffectTime,double[] out) { return engine.sampleSplineFollowState(componentId,spawnIndex,visit,atEffectTime,out); }
    /** Writes bounded live-particle trail histories in chronological point order. */
    public void snapshotParticleTrailsInto(ParticleTrailBuffer out) { engine.snapshotParticleTrailsInto(out); }
    /** @deprecated Ordinary particles retain Core integration; fluid is scheduled per component. */
    @Deprecated
    public void setComputeForceIntegrationActive(boolean active) { engine.setComputeForceIntegrationActive(active); }
    /** @deprecated There is no global integration override. */
    @Deprecated
    public boolean isComputeForceIntegrationActive() { return engine.isComputeForceIntegrationActive(); }
    /** Stable Core-owned diagnostic buffer for one fluid component; callers must not mutate it. */
    public dev.archetype.vfx.core.compute.FluidComputeLayout fluidComputeLayout(String componentId) { return engine.fluidComputeLayout(componentId); }
    public int packParticleCompute(dev.archetype.vfx.core.compute.ParticleComputeLayout layout) { return engine.packParticleCompute(layout); }
    public void commitParticleForceState(dev.archetype.vfx.core.compute.ParticleComputeLayout layout, double effectTime) { engine.commitParticleForceState(layout,effectTime); }
    public int packFluidCompute(dev.archetype.vfx.core.compute.FluidComputeLayout layout) { return engine.packFluidCompute(layout); }
    public void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime) { engine.commitFluidState(layout,effectTime); }
    public void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime, double dt) { engine.commitFluidState(layout,effectTime,dt); }
    /** Evaluate nonlinear presentation expressions at render time without advancing playback.
     * Parameter edits and phase changes retain snapshot interpolation until a consistent pair exists. */
    public boolean refinePresentationControls(FrameBuffer previous, FrameBuffer current, int row,
                                               CoreFrameInterpolator.ComponentSample sample) { return engine.refinePresentationControls(previous,current,row,sample); }
    /**
     * Refines a snapshot interpolation on an immutable procedural path without advancing time,
     * emission, signals or physics. Caller must keep the emitter basis stable across this tick.
     * Dynamic targets, parameterized paths, hierarchy and animated offsets retain snapshot blending.
     */
    public boolean refinePresentationPath(FrameBuffer previous, FrameBuffer current, int row,
                                          double fraction, CoreFrameInterpolator.ComponentSample sample) { return engine.refinePresentationPath(previous,current,row,fraction,sample); }
    /** Coordinate space of the orientation basis, independent of the position path. */
    public Space orientationSpace(Component component) { return engine.orientationSpace(component); }
}
