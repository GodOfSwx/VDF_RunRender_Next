package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Implementation gateway for the stable CoreEffectInstance API. Owns all live playback modules. */
public final class PlaybackEngine {

    private static final double EPSILON = CorePhaseMachine.EPSILON;

    private final double[] targetPositionScratch=new double[3],targetDerivativeScratch=new double[3],
            targetRightScratch=new double[3],targetUpScratch=new double[3],targetForwardScratch=new double[3];
    final CorePlaybackContext state;
    final CoreComponentTiming timing;
    final CoreEmissionPlayback emission;
    final CorePresentationEvaluator presentation;
    final CoreParticlePlayback particles;
    final CoreParameterUpdates parameterUpdates;
    final CoreMeshPlayback meshes;
    final CoreGpuParticlePlayback gpuParticles;
    // Internal gateway for validating staged instances without exposing live module state publicly.
    final CoreCheckpointRestore checkpoints;

    private static final SpaceResolver WORLD_ONLY = (space, point, anchor, time) -> {
        require(space == Space.WORLD,"CORE_SPACE_UNSUPPORTED","path.space","Supply a resolver for local or attachment coordinates");
        return anchor.add(point);
    };


    public FrameBuffer newFrameBuffer() { return presentation.newFrameBuffer(); }
    /**
     * Allocates a mesh frame buffer sized to this definition's mesh component count.
     *
     * <p>{@link MeshFrameBuffer} has had a {@code Definition} constructor that sizes itself to the
     * actual cloth/rod count for some time, but this factory kept calling the no-argument one, which
     * always reserves all 32 entries. An effect with one cloth paid 32 entries of 16 KiB instead of
     * one — 512 KiB per buffer, 1 MiB for the interpolating pair.
     */
    public MeshFrameBuffer newMeshFrameBuffer() { return new MeshFrameBuffer(state.definition); }
    /** True when the definition has at least one cloth or rod component. */
    public boolean hasMeshes() { return this.meshes != null && this.meshes.hasMeshes(); }
    public void snapshotMeshInto(MeshFrameBuffer out) { meshes.snapshotMeshInto(out); }
    public CoreGpuParticlePlayback gpuParticles() { return gpuParticles; }
    public ParticleFrameBuffer newParticleFrameBuffer() { return particles.newParticleFrameBuffer(); }
    public ParticleRenderBuffer newParticleRenderBuffer() { return particles.newParticleRenderBuffer(); }
    public ParticleTrailBuffer newParticleTrailBuffer() { return particles.trails.newParticleTrailBuffer(); }
    /** Enables bounded lifecycle-event capture and allocates a reusable destination buffer. */
    public ParticleEventBuffer newParticleEventBuffer() { return particles.lifecycle.newParticleEventBuffer(); }
    public ParticleEventBuffer newParticleEventBuffer(int capacity) { return particles.lifecycle.newParticleEventBuffer(capacity); }
    public int pendingParticleEventCount() { return particles.lifecycle.pendingParticleEventCount(); }
    /** Copies pending events in deterministic timestamp order, then drains the internal queue. */
    public void drainParticleEventsInto(ParticleEventBuffer out) { particles.lifecycle.drainParticleEventsInto(out); }
    /** Records an adapter-resolved world-space collision without making Core query the game world. */
    public void reportParticleCollision(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 hitPosition,Vec3 normal) { particles.lifecycle.reportParticleCollision(componentId,spawnIndex,particlePhaseVisit,hitPosition,normal); }
    /**
     * Records a world-space collision at its exact effect-time and optionally applies the authored response.
     * For BOUNCE or SLIDE, the normal must point out of the contacted surface so an incoming velocity has a negative dot product.
     */
    public void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                         Vec3 hitPosition,Vec3 normal) { particles.lifecycle.reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,hitPosition,normal); }
    /** Primitive-coordinate variant for adapters that already keep contacts in reusable scratch storage. */
    public void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                         double hitX,double hitY,double hitZ,double normalX,double normalY,double normalZ) {
        particles.lifecycle.reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,hitX,hitY,hitZ,normalX,normalY,normalZ);
    }
    /** Corrects a SLIDE contact only after the adapter confirms support at the current endpoint. */
    public void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 planePoint,Vec3 normal) {
        particles.lifecycle.constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planePoint,normal);
    }
    /** Primitive-coordinate variant that avoids allocating temporary vectors in runtime adapters. */
    public void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,
                                         double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        particles.lifecycle.constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ);
    }
    /** Removes residual penetration after the adapter confirms a still-supported surface contact. */
    public void correctParticlePenetration(String componentId,long spawnIndex,long particlePhaseVisit,
                                           double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        particles.lifecycle.correctParticlePenetration(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ);
    }

    public Definition definition() { return this.state.definition; }
    /** Snapshot of parameter-resolved reusable paths for adapter-owned geometry simulations. */
    public Map<String,Path> resolvedPaths() {return Map.copyOf(this.state.instancePaths);}
    /** Read-only lookup without copying the instance path map. */
    public Path resolvedPath(String id) { return this.state.instancePaths.get(id); }
    /** Evaluated lifetime, including dynamic parameter/time expressions. */
    public double componentLifetimeSeconds(String id) {
        Component component=this.state.definition.components().get(id);
        if(component==null) throw new IllegalArgumentException("Unknown component: " + id);
        return this.timing.componentLifetime(component);
    }
    /** Next authored phase/component boundary, relative to the current phase clock. */
    public double secondsUntilNextBoundary() { return Math.max(0,this.state.phaseState.nextBoundary()-this.state.phaseState.phaseTime); }
    public EffectStatus status() { return this.state.phaseState.status; }
    public double effectTimeSeconds() { return this.state.phaseState.effectTime; }
    /** Returns the per-instance seed used for future particle births. */
    public long particleRandomSeed() { return particles.particleRandomSeed(); }
    /**
     * Sets the deterministic per-instance particle seed. The default value 0 preserves the
     * authored-seed sequence exactly; changing it affects future particle births only.
     */
    public void setParticleRandomSeed(long seed) {
        particles.setParticleRandomSeed(seed);
        if (gpuParticles != null) {
            gpuParticles.setParticleRandomSeed(seed);
        }
    }
    /** Binds an immutable, already scaled mesh snapshot before the first birth. No game/GPU callbacks. */
    public void bindSurfaceProvider(String componentId,TriangleSurfaceSampler provider) { particles.bindSurfaceProvider(componentId,provider); }
    public long transitionCount() { return this.state.phaseState.transitionCount; }
    public long phaseVisit() { return this.state.phaseState.phaseVisit; }
    public SignalPayload lastSignal() { return this.state.phaseState.lastSignal; }
    public Vec3 anchor() { return this.state.phaseState.anchor; }
    public Vec3 anchorNormal() { return this.state.phaseState.anchorNormal; }
    public Vec3 anchorDirection() { return this.state.phaseState.anchorDirection; }
    /** Captures the complete mutable Core state for deterministic in-process replay. */
    public PlaybackCheckpoint checkpoint() { return new PlaybackCheckpoint(this, true); }
    /** Restores an immutable checkpoint produced from the same authored VDF definition. */
    public void restore(PlaybackCheckpoint checkpoint) { checkpoints.restore(checkpoint); }
    /** Exports a versioned JSON checkpoint tied to this exact authored VDF definition. */
    public String exportCheckpointJson() { return encodeCheckpoint(checkpoint()); }
    /** Validates and restores a durable JSON checkpoint without mutating this instance on parse failure. */
    public void restoreCheckpointJson(String json) {
        PlaybackCheckpoint checkpoint;
        try { checkpoint=decodeCheckpoint(json); }
        catch(CoreException error) { throw error; }
        catch(RuntimeException error) {
            throw new CoreException("CORE_CHECKPOINT_JSON","checkpoint","Malformed checkpoint JSON: "+error.getMessage());
        }
        restore(checkpoint);
    }
    private String encodeCheckpoint(PlaybackCheckpoint checkpoint) { return CoreCheckpointCodec.encode(checkpoint); }

    private PlaybackCheckpoint decodeCheckpoint(String json) { return checkpoints.decodeCheckpoint(json); }

    public static PlaybackEngine start(Definition definition, Map<String,Double> parameters) {
        return start(definition,Vec3.ZERO,parameters);
    }
    public static PlaybackEngine start(Definition definition, Vec3 origin, Map<String,Double> parameters) {
        Map<String,Double> params = parameters == null ? Map.of() : parameters;
        Definition bound = VdfLoader.bind(definition,params);
        PlaybackEngine instance = start(bound,origin);
        if (parameters != null) {
            for (var entry : parameters.entrySet()) {
                Model.ParameterSpec spec = bound.parameterSpecs().get(entry.getKey());
                double clamped = spec != null ? spec.clamp(entry.getValue()) : entry.getValue();
                instance.state.parameters.activeParameters.put(entry.getKey(), clamped);
            }
        }
        return instance;
    }
    public static PlaybackEngine start(Definition definition, Vec3 origin, SpaceResolver resolver, Map<String,Double> parameters) {
        Map<String,Double> params = parameters == null ? Map.of() : parameters;
        Definition bound = VdfLoader.bind(definition,params);
        PlaybackEngine instance = start(bound,origin,resolver);
        if (parameters != null) {
            for (var entry : parameters.entrySet()) {
                Model.ParameterSpec spec = bound.parameterSpecs().get(entry.getKey());
                double clamped = spec != null ? spec.clamp(entry.getValue()) : entry.getValue();
                instance.state.parameters.activeParameters.put(entry.getKey(), clamped);
            }
        }
        return instance;
    }
    public static PlaybackEngine create(Definition definition) { return create(definition, Vec3.ZERO); }
    public static PlaybackEngine create(Definition definition, Vec3 origin) {
        for(var p:definition.paths().values()) require(p.space()==Space.WORLD,"CORE_SPACE_UNSUPPORTED",p.id(),"A space resolver is required for "+p.space());
        PlaybackEngine inst = new PlaybackEngine(definition, origin, WORLD_ONLY);
        inst.state.phaseState.status = EffectStatus.CREATED;
        return inst;
    }
    public static PlaybackEngine create(Definition definition, Vec3 origin, SpaceResolver resolver) {
        PlaybackEngine inst = new PlaybackEngine(definition, origin, resolver);
        inst.state.phaseState.status = EffectStatus.CREATED;
        return inst;
    }
    public static PlaybackEngine create(Definition definition, Map<String,Double> parameters) {
        return create(definition, Vec3.ZERO, parameters);
    }
    public static PlaybackEngine create(Definition definition, Vec3 origin, Map<String,Double> parameters) {
        return create(definition, origin, WORLD_ONLY, parameters);
    }
    public static PlaybackEngine create(Definition definition, Vec3 origin, SpaceResolver resolver, Map<String,Double> parameters) {
        Map<String,Double> params = parameters == null ? Map.of() : parameters;
        Definition bound = VdfLoader.bind(definition,params);
        PlaybackEngine instance = create(bound, origin, resolver);
        if (parameters != null) {
            for (var entry : parameters.entrySet()) {
                Model.ParameterSpec spec = bound.parameterSpecs().get(entry.getKey());
                double clamped = spec != null ? spec.clamp(entry.getValue()) : entry.getValue();
                instance.state.parameters.activeParameters.put(entry.getKey(), clamped);
            }
        }
        return instance;
    }

    private PlaybackEngine(Definition definition,Vec3 origin,SpaceResolver resolver) {
        this.state=new CorePlaybackContext(definition,origin,resolver,WORLD_ONLY,new CorePhaseMachine.Runtime() {
            @Override public double componentLifetime(Component component) { return PlaybackEngine.this.timing.componentLifetime(component); }
            @Override public double componentCompletionHorizon(Component component) { return PlaybackEngine.this.timing.componentCompletionHorizon(component); }
            @Override public double transitionSeconds(Transition transition) { return PlaybackEngine.this.timing.transitionSeconds(transition); }
            @Override public Vec3 anchorPose(Transition transition) { return PlaybackEngine.this.presentation.anchorPose(transition); }
            @Override public void resetEmissionState() { PlaybackEngine.this.emission.resetEmissionState(); }
            @Override public boolean preValidateSimulation(double targetEffectTime) {
                if (PlaybackEngine.this.gpuParticles != null && PlaybackEngine.this.gpuParticles.count > 0) {
                    return PlaybackEngine.this.gpuParticles.preValidate(targetEffectTime);
                }
                return true;
            }
            @Override public void processParticleEvents(double fromPhase,double fromEffect,double toPhase,double toEffect) {
                PlaybackEngine.this.particles.processParticleEvents(fromPhase,fromEffect,toPhase,toEffect);
            }
            @Override public boolean integrateForceParticlesTo(double time) {
                if (PlaybackEngine.this.gpuParticles != null && PlaybackEngine.this.gpuParticles.count > 0) {
                    if (!PlaybackEngine.this.gpuParticles.stepTo(time)) return false;
                }
                PlaybackEngine.this.particles.motion.integrateForceParticlesTo(time);
                if (PlaybackEngine.this.meshes != null && PlaybackEngine.this.meshes.count > 0)
                    PlaybackEngine.this.meshes.stepTo(time);
                return true;
            }
            @Override public double nextParticleForceBoundary() {
                double pb = PlaybackEngine.this.particles.motion.nextParticleForceBoundary();
                if (PlaybackEngine.this.meshes != null && PlaybackEngine.this.meshes.count > 0) pb = Math.min(pb, PlaybackEngine.this.meshes.nextBoundary());
                if (PlaybackEngine.this.gpuParticles != null && PlaybackEngine.this.gpuParticles.count > 0) pb = Math.min(pb, PlaybackEngine.this.gpuParticles.nextBoundary());
                return pb;
            }
        });
        this.timing=new CoreComponentTiming(state);
        this.emission=new CoreEmissionPlayback(state,timing);
        this.presentation=new CorePresentationEvaluator(state,timing,emission);
        this.particles=new CoreParticlePlayback(state,timing,emission,presentation);
        this.meshes=new CoreMeshPlayback(state,timing);
        this.gpuParticles=new CoreGpuParticlePlayback(state,timing,presentation);
        this.gpuParticles.setParticleRandomSeed(particles.particleRandomSeed());
        this.parameterUpdates=new CoreParameterUpdates(state,timing,emission,presentation,particles);
        this.checkpoints=new CoreCheckpointRestore(state,emission,particles,parameterUpdates,meshes,gpuParticles);
    }
    public static PlaybackEngine start(Definition definition) { return start(definition,Vec3.ZERO); }
    public static PlaybackEngine start(Definition definition, Vec3 origin) {
        for(var p:definition.paths().values()) require(p.space()==Space.WORLD,"CORE_SPACE_UNSUPPORTED",p.id(),"A space resolver is required for "+p.space());
        return new PlaybackEngine(definition,origin,WORLD_ONLY);
    }
    public static PlaybackEngine start(Definition definition, Vec3 origin, SpaceResolver resolver) {
        return new PlaybackEngine(definition,origin,resolver);
    }
    public Map<String, Double> activeParameters() { return state.parameters.activeParameters(); }
    public long parameterVersion() { return state.parameters.parameterVersion(); }
    public double[] parameterValues() { return state.parameters.parameterValues(); }
    public double parameter(int slot) { return state.parameters.parameter(slot); }
    /**
     * Retargets one component's path in the path's authoring coordinate space.
     * The current path position and remaining completion time are preserved; speed adapts
     * to the new remaining distance. This instance never queries entities or the adapter.
     */
    public void updatePathTarget(String componentId,Vec3 destination) {
        updatePathTarget(componentId,destination,PathTargetPolicy.PRESERVE_CURRENT_POSITION_AND_REMAINING_TIME);
    }
    public void updatePathTarget(String componentId,Vec3 destination,PathTargetPolicy policy) {
        Objects.requireNonNull(destination,"destination");Objects.requireNonNull(policy,"policy");
        require(!this.state.phaseState.status.isTerminal(),"CORE_PATH_TARGET_STATE",componentId,"Cannot retarget a terminal effect instance");
        Component component=this.state.definition.components().get(componentId);
        require(component!=null,"CORE_COMPONENT_UNKNOWN",componentId,"Unknown component");
        require(component.path()!=null,"CORE_PATH_TARGET_MISSING",componentId,"Component has no path to retarget");
        Path path=this.state.pathFor(component);
        double progress=this.timing.componentProgress(component);
        require(progress<1.0,"CORE_PATH_TARGET_PROGRESS",componentId,"Cannot retarget a completed component path");
        double[] position=targetPositionScratch,right=targetRightScratch,up=targetUpScratch,forward=targetForwardScratch,endForward=targetDerivativeScratch;
        path.evaluateInto(progress,position);
        path.frameInto(progress,right,up,forward);
        path.tangentInto(1.0,endForward);
        Path retargeted=Path.retarget(path.id(),path.space(),new Vec3(position[0],position[1],position[2]),destination,progress,
                new Vec3(forward[0],forward[1],forward[2]),new Vec3(endForward[0],endForward[1],endForward[2]),
                new Vec3(right[0],right[1],right[2]),new Vec3(up[0],up[1],up[2]),path.arcLength());
        this.state.componentTargetPaths.put(componentId,retargeted);
    }

    /** Synchronous gameplay sample in authored path space. Late samples are rejected without changing the trajectory. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double sampleEffectTime,double predictionSeconds) {
        return updateMovingTarget(componentId,destination,velocity,sampleEffectTime,predictionSeconds,Double.POSITIVE_INFINITY);
    }
    /** Bounds the extrapolated lead, in authored path units; does not limit projectile turn rate. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double sampleEffectTime,double predictionSeconds,double maxPredictionDistance) {
        require(maxPredictionDistance>=0&&!Double.isNaN(maxPredictionDistance),
                "CORE_MOVING_TARGET",componentId,"Nonnegative prediction distance required");
        require(destination!=null&&velocity!=null&&Double.isFinite(destination.x()+destination.y()+destination.z()+velocity.x()+velocity.y()+velocity.z())
                &&velocity.length()<=4096&&Double.isFinite(sampleEffectTime)&&Double.isFinite(predictionSeconds)&&predictionSeconds>=0&&predictionSeconds<=10,
                "CORE_MOVING_TARGET",componentId,"Finite target, bounded velocity and prediction required");
        if(sampleEffectTime<this.state.phaseState.effectTime-EPSILON)return false;
        require(Math.abs(sampleEffectTime-this.state.phaseState.effectTime)<=EPSILON,"CORE_MOVING_TARGET_TIME",componentId,"Target sample must use the current effect clock");
        require(!this.state.phaseState.status.isTerminal(),"CORE_PATH_TARGET_STATE",componentId,"Cannot track on terminal instance");
        var c=this.state.definition.components().get(componentId);require(c!=null&&c.path()!=null,"CORE_PATH_TARGET_MISSING",componentId,"Component path required");
        double progress=this.timing.componentProgress(c);if(progress>=1)return false;
        Path path=this.state.pathFor(c);double[] p=targetPositionScratch,d=targetDerivativeScratch,r=targetRightScratch,u=targetUpScratch,f=targetForwardScratch;
        path.evaluateInto(progress,p);path.derivativeInto(progress,d);path.frameInto(progress,r,u,f);
        double duration=this.timing.componentLifetime(c),prediction=Math.min(predictionSeconds,duration*(1-progress));
        double speed=velocity.length();
        if(speed>0)prediction=Math.min(prediction,maxPredictionDistance/speed);
        this.state.componentTargetPaths.put(componentId,Path.retargetC1(path.id(),path.space(),new Vec3(p[0],p[1],p[2]),destination.add(velocity.scale(prediction)),progress,
                new Vec3(d[0],d[1],d[2]),velocity.scale(duration),new Vec3(r[0],r[1],r[2]),new Vec3(u[0],u[1],u[2]),new Vec3(f[0],f[1],f[2])));
        return true;
    }
    public Path resolvedComponentPath(String componentId) {
        var c=this.state.definition.components().get(componentId);if(c==null)throw new CoreException("CORE_COMPONENT_UNKNOWN",componentId,"Unknown component");return this.state.pathFor(c);
    }
    public double parameter(String name, double defaultValue) { return state.parameters.parameter(name,defaultValue); }
    public Snapshot update(double deltaSeconds) { advance(deltaSeconds); try{return this.presentation.snapshot();}catch(CoreException e){this.state.phaseState.status=EffectStatus.FAILED;throw e;} }
    /** Applies validated numeric gameplay overrides without reparsing the authored JSON text. */
    public void updateParameters(Map<String,Double> parameters) { parameterUpdates.updateParameters(parameters); }
    public void updateParameters(Map<String,Double> parameters, ParameterUpdatePolicy policy) { parameterUpdates.updateParameters(parameters,policy); }

    /** Advances clocks without allocating an immutable snapshot. */
    public void advance(double deltaSeconds) { this.state.phaseState.advance(deltaSeconds); }
    /**
     * Samples the current phase at a future clock up to its next authored boundary,
     * without advancing simulation, changing phases or creating particles/events.
     * Caller owns the reusable frame. Like snapshotInto, this is not a concurrent API.
     */
    public void sampleCurrentPhaseInto(double atEffectTime,FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame,"outFrame");
        double effectTime=this.state.phaseState.effectTime,phaseTime=this.state.phaseState.phaseTime;
        double delta=atEffectTime-effectTime,boundary=secondsUntilNextBoundary();
        require(Double.isFinite(atEffectTime)&&delta>=0&&delta<=boundary+CorePhaseMachine.EPSILON,
                "CORE_SAMPLE_TIME","atEffectTime","Sample must stay within the current phase boundary");
        double t0=this.state.timeContext[0],t1=this.state.timeContext[1],t2=this.state.timeContext[2];
        var status=this.state.phaseState.status;
        try {
            this.state.phaseState.effectTime=atEffectTime;
            this.state.phaseState.phaseTime=clean(phaseTime+delta);
            this.presentation.snapshotInto(outFrame);
        } finally {
            this.state.phaseState.effectTime=effectTime;this.state.phaseState.phaseTime=phaseTime;
            this.state.phaseState.status=status;
            this.state.timeContext[0]=t0;this.state.timeContext[1]=t1;this.state.timeContext[2]=t2;
        }
    }
    /**
     * Commits simulation up to a factual signal, giving it priority over an automatic
     * transition at the same clock. The caller must split at the next authored boundary
     * and advance any remainder separately. No checkpoint or render snapshot is allocated.
     */
    public void advanceAndSignalInto(double deltaSeconds,String signal,SignalPayload payload,FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame,"outFrame");
        require(signal!=null&&!signal.isBlank(),"CORE_SIGNAL","signal","Nonempty signal required");
        require(Double.isFinite(deltaSeconds)&&deltaSeconds>=0&&deltaSeconds<=secondsUntilNextBoundary()+CorePhaseMachine.EPSILON,
                "CORE_SIGNAL_TIME","deltaSeconds","Signal must not cross the next authored boundary");
        boolean available=false;
        for(var transition:this.state.phaseState.outgoing())if("SIGNAL".equals(transition.trigger())&&signal.equals(transition.signal())){available=true;break;}
        require(available,"CORE_SIGNAL_TRANSITION","signal","Signal is not handled by the current phase");
        this.state.phaseState.advance(deltaSeconds,true);
        signalInto(signal,payload,outFrame);
    }
    /**
     * Advances only already-created particles after the effect graph has completed.
     * This keeps particle lifetime, death events, and trail expiration moving without
     * evaluating completed emitters or creating new particles.
     * G6-D: GPU particle pools cùng được bước theo tail — hạt GPU hết lifetime đúng giờ.
     * Atomicity & Synchronization: Pre-validates simulation (bao gồm CORE_PARTICLE_RANGE)
     * trước khi đột biến clock hay trạng thái hạt. Nếu bước bị từ chối, clock và toàn bộ state
     * dừng lại cùng nhau, giữ đồng bộ tuyệt đối không bị trôi clock.
     */
    public void advanceParticleSimulation(double deltaSeconds) {
        require(this.state.phaseState.status == EffectStatus.COMPLETED, "CORE_PARTICLE_CLOCK", "instance.status",
                "Particle-only advancement is available only after the effect has completed");
        require(Double.isFinite(deltaSeconds) && deltaSeconds >= 0.0,
                "CORE_DELTA", "deltaSeconds", "Finite nonnegative time required");
        require(Double.isFinite(this.state.phaseState.effectTime + deltaSeconds), "CORE_DELTA", "deltaSeconds", "Clock overflow");

        double remaining = deltaSeconds;
        while (remaining > 0.0) {
            double forceBoundary = this.particles.motion.nextParticleForceBoundary();
            if (this.meshes != null && this.meshes.count > 0) {
                forceBoundary = Math.min(forceBoundary, this.meshes.nextBoundary());
            }
            if (this.gpuParticles != null && this.gpuParticles.count > 0) {
                forceBoundary = Math.min(forceBoundary, this.gpuParticles.nextBoundary());
            }
            double step = Double.isFinite(forceBoundary)
                    ? Math.min(remaining, Math.max(0.0, forceBoundary - this.state.phaseState.effectTime))
                    : remaining;
            if (step <= 0.0) step = remaining;

            double targetEffect = clean(this.state.phaseState.effectTime + step);
            if (targetEffect <= this.state.phaseState.effectTime) {
                break;
            }

            // 1. Pre-validate simulation trước khi thay đổi bất kỳ clock hay state nào
            if (this.gpuParticles != null && this.gpuParticles.count > 0) {
                if (!this.gpuParticles.preValidate(targetEffect)) {
                    break;
                }
            }

            double fromEffect = this.state.phaseState.effectTime;
            this.state.phaseState.effectTime = targetEffect;
            this.particles.processParticleEvents(this.state.phaseState.phaseTime, fromEffect,
                    this.state.phaseState.phaseTime, this.state.phaseState.effectTime);

            boolean ok = true;
            if (this.gpuParticles != null && this.gpuParticles.count > 0) {
                if (!this.gpuParticles.stepTo(this.state.phaseState.effectTime)) {
                    ok = false;
                }
            }
            if (ok) {
                this.particles.motion.integrateForceParticlesTo(this.state.phaseState.effectTime);
                if (this.meshes != null && this.meshes.count > 0) {
                    this.meshes.stepTo(this.state.phaseState.effectTime);
                }
                remaining = Math.max(0.0, clean(remaining - step));
            } else {
                this.state.phaseState.effectTime = fromEffect;
                break;
            }
        }
    }
    private void applySignalInternal(String signal, SignalPayload payload) {
        Transition selected = null;
        for (var t : this.state.phaseState.outgoing()) {
            if (t.trigger().equals("SIGNAL") && t.signal().equals(signal)) {
                selected = t;
                break;
            }
        }
        if (selected != null) {
            try {
                if (payload != null && !payload.parameters().isEmpty()) this.parameterUpdates.updateParameters(payload.parameters());
                this.state.phaseState.lastSignal = payload;
                this.state.phaseState.enter(selected, payload);
            } catch (CoreException e) {
                this.state.phaseState.status = EffectStatus.FAILED;
                clearPendingSignals();
                throw e;
            }
        }
        if (this.state.phaseState.status == EffectStatus.RUNNING) {
            advance(0);
        }
    }
    public Snapshot signal(String signal) { return signal(signal,(SignalPayload)null); }
    /** Optional hitPosition is factual world data supplied by Runtime after a collision query. */
    public Snapshot signal(String signal, Vec3 hitPosition) { return signal(signal,hitPosition==null?null:SignalPayload.at(hitPosition)); }
    /** Consumes a semantic signal together with authoritative presentation data supplied by gameplay. */
    public Snapshot signal(String signal, SignalPayload payload) {
        if (this.state.phaseState.status.isTerminal()) return this.presentation.snapshot();
        require(signal!=null&&!signal.isBlank(),"CORE_SIGNAL","signal","Nonempty signal required");
        if (this.state.phaseState.status == EffectStatus.PAUSED) {
            require(this.state.phaseState.pendingSignalCount < this.state.phaseState.pendingSignals.length, "CORE_SIGNAL_QUEUE_FULL", signal,
                    "Signal queue capacity (16) exceeded while paused");
            this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalTail] = signal;
            this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalTail] = payload;
            this.state.phaseState.pendingSignalTail = (this.state.phaseState.pendingSignalTail + 1) % this.state.phaseState.pendingSignals.length;
            this.state.phaseState.pendingSignalCount++;
            return this.presentation.snapshot();
        }
        applySignalInternal(signal, payload);
        return this.presentation.snapshot();
    }
    public void signalInto(String signal, FrameBuffer outFrame) {
        signalInto(signal, (SignalPayload) null, outFrame);
    }
    public void signalInto(String signal, Vec3 hitPosition, FrameBuffer outFrame) {
        signalInto(signal, hitPosition == null ? null : SignalPayload.at(hitPosition), outFrame);
    }
    /**
     * Zero-allocation signal API that applies a signal and writes the resulting frame directly into outFrame.
     */
    public void signalInto(String signal, SignalPayload payload, FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (this.state.phaseState.status.isTerminal()) {
            this.presentation.snapshotInto(outFrame);
            return;
        }
        require(signal != null && !signal.isBlank(), "CORE_SIGNAL", "signal", "Nonempty signal required");
        if (this.state.phaseState.status == EffectStatus.PAUSED) {
            require(this.state.phaseState.pendingSignalCount < this.state.phaseState.pendingSignals.length, "CORE_SIGNAL_QUEUE_FULL", signal,
                    "Signal queue capacity (16) exceeded while paused");
            this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalTail] = signal;
            this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalTail] = payload;
            this.state.phaseState.pendingSignalTail = (this.state.phaseState.pendingSignalTail + 1) % this.state.phaseState.pendingSignals.length;
            this.state.phaseState.pendingSignalCount++;
            this.presentation.snapshotInto(outFrame);
            return;
        }
        applySignalInternal(signal, payload);
        this.presentation.snapshotInto(outFrame);
    }
    public int pendingSignalCount() { return this.state.phaseState.pendingSignalCount; }
    public Snapshot start() {
        if (this.state.phaseState.status == EffectStatus.CREATED) {
            this.state.phaseState.status = EffectStatus.RUNNING;
        }
        return this.presentation.snapshot();
    }
    public void startInto(FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (this.state.phaseState.status == EffectStatus.CREATED) {
            this.state.phaseState.status = EffectStatus.RUNNING;
        }
        this.presentation.snapshotInto(outFrame);
    }
    public Snapshot pause() {
        if (this.state.phaseState.status == EffectStatus.RUNNING) {
            this.state.phaseState.status = EffectStatus.PAUSED;
        }
        return this.presentation.snapshot();
    }
    public void pauseInto(FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (this.state.phaseState.status == EffectStatus.RUNNING) {
            this.state.phaseState.status = EffectStatus.PAUSED;
        }
        this.presentation.snapshotInto(outFrame);
    }
    public Snapshot resume() {
        if (this.state.phaseState.status == EffectStatus.PAUSED) {
            this.state.phaseState.status = EffectStatus.RUNNING;
            while (this.state.phaseState.pendingSignalCount > 0 && this.state.phaseState.status == EffectStatus.RUNNING) {
                String sig = this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalHead];
                SignalPayload pay = this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalHead];
                this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalHead] = null;
                this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalHead] = null;
                this.state.phaseState.pendingSignalHead = (this.state.phaseState.pendingSignalHead + 1) % this.state.phaseState.pendingSignals.length;
                this.state.phaseState.pendingSignalCount--;
                applySignalInternal(sig, pay);
            }
            if (this.state.phaseState.status != EffectStatus.RUNNING) {
                clearPendingSignals();
            }
        }
        return this.presentation.snapshot();
    }
    public void resumeInto(FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (this.state.phaseState.status == EffectStatus.PAUSED) {
            this.state.phaseState.status = EffectStatus.RUNNING;
            while (this.state.phaseState.pendingSignalCount > 0 && this.state.phaseState.status == EffectStatus.RUNNING) {
                String sig = this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalHead];
                SignalPayload pay = this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalHead];
                this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalHead] = null;
                this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalHead] = null;
                this.state.phaseState.pendingSignalHead = (this.state.phaseState.pendingSignalHead + 1) % this.state.phaseState.pendingSignals.length;
                this.state.phaseState.pendingSignalCount--;
                applySignalInternal(sig, pay);
            }
            if (this.state.phaseState.status != EffectStatus.RUNNING) {
                clearPendingSignals();
            }
        }
        this.presentation.snapshotInto(outFrame);
    }
    private void clearPendingSignals() { this.state.phaseState.clearPendingSignals(); }
    public Snapshot cancel() {
        if (!this.state.phaseState.status.isTerminal()) {
            this.state.phaseState.status = EffectStatus.CANCELLED;
        }
        clearPendingSignals();
        return this.presentation.snapshot();
    }
    public void cancelInto(FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (!this.state.phaseState.status.isTerminal()) {
            this.state.phaseState.status = EffectStatus.CANCELLED;
        }
        clearPendingSignals();
        this.presentation.snapshotInto(outFrame);
    }
    public Snapshot stop() {
        if (!this.state.phaseState.status.isTerminal()) {
            this.state.phaseState.status = EffectStatus.STOPPED;
        }
        clearPendingSignals();
        return this.presentation.snapshot();
    }
    public void stopInto(FrameBuffer outFrame) {
        Objects.requireNonNull(outFrame, "outFrame");
        if (!this.state.phaseState.status.isTerminal()) {
            this.state.phaseState.status = EffectStatus.STOPPED;
        }
        clearPendingSignals();
        this.presentation.snapshotInto(outFrame);
    }
    public Snapshot snapshot() { return presentation.snapshot(); }

    public void snapshotInto(FrameBuffer out) { presentation.snapshotInto(out); }
    /** Writes current live particle states into a reusable caller-owned buffer. */
    public void snapshotParticlesInto(ParticleFrameBuffer out) { particles.snapshotParticlesInto(out); }
    /** Direct mixed precision output; does not modify the authoritative particle store. */
    public void snapshotParticleRenderInto(ParticleRenderBuffer out) { particles.snapshotParticlesInto(out); }

    /** Read-only kinematic sampling for render adapters. Does not advance clocks or emit events. */
    /**
     * Samples an already-live spline follower into caller-owned XYZ/velocity storage.
     * Does not advance playback or emit events. Uses current parameters/root pose and
     * the current phase translated to the requested effect clock; callers must split
     * interpolation at phase, parameter and root-pose update boundaries. Like other
     * instance scratch-buffer APIs, this method is not safe for concurrent callers.
     */
    public boolean sampleSplineFollowState(String componentId,long spawnIndex,long visit,double atEffectTime,double[] out) { return particles.sampleSplineFollowState(componentId,spawnIndex,visit,atEffectTime,out); }

    /** Writes bounded live-particle trail histories in chronological point order. */
    public void snapshotParticleTrailsInto(ParticleTrailBuffer out) { particles.snapshotParticleTrailsInto(out); }

    /** @deprecated Ordinary particles retain Core integration; fluid is scheduled per component. */
    @Deprecated
    public void setComputeForceIntegrationActive(boolean active) { this.state.computeForceIntegrationActive = false; }
    /** @deprecated There is no global integration override. */
    @Deprecated
    public boolean isComputeForceIntegrationActive() { return false; }
    /** Stable Core-owned diagnostic buffer for one fluid component; callers must not mutate it. */
    public dev.archetype.vfx.core.compute.FluidComputeLayout fluidComputeLayout(String componentId) {
        Integer index=this.state.componentIndices.get(componentId);
        return index==null?null:this.particles.motion.fluid.layout(index);
    }
    public int packParticleCompute(dev.archetype.vfx.core.compute.ParticleComputeLayout layout) { return particles.packParticleCompute(layout); }
    public void commitParticleForceState(dev.archetype.vfx.core.compute.ParticleComputeLayout layout, double effectTime) { particles.commitParticleForceState(layout, effectTime); }
    public int packFluidCompute(dev.archetype.vfx.core.compute.FluidComputeLayout layout) { return particles.packFluidCompute(layout); }
    public void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime) { particles.commitFluidState(layout, effectTime); }
    public void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime, double dt) { particles.commitFluidState(layout, effectTime, dt); }

    /** Evaluate nonlinear presentation expressions at render time without advancing playback.
     * Parameter edits and phase changes retain snapshot interpolation until a consistent pair exists. */
    public boolean refinePresentationControls(FrameBuffer previous, FrameBuffer current, int row,
                                               CoreFrameInterpolator.ComponentSample sample) { return presentation.refinePresentationControls(previous,current,row,sample); }

    /** Presentation drivers use fractional clocks; emission integration and events remain tick-owned. */

    /** Temporal appearance must use the same render clock as spline width/UV, without overriding drivers. */

    /**
     * Refines a snapshot interpolation on an immutable procedural path without advancing time,
     * emission, signals or physics. Caller must keep the emitter basis stable across this tick.
     * Dynamic targets, parameterized paths, hierarchy and animated offsets retain snapshot blending.
     */
    public boolean refinePresentationPath(FrameBuffer previous, FrameBuffer current, int row,
                                          double fraction, CoreFrameInterpolator.ComponentSample sample) { return presentation.refinePresentationPath(previous,current,row,fraction,sample); }

    /** Coordinate space of the orientation basis, independent of the position path. */
    public Space orientationSpace(Component component) { return presentation.orientationSpace(component); }

    private void enter(Transition transition,SignalPayload payload) { this.state.phaseState.enter(transition,payload); }
    private double nextBoundary() { return this.state.phaseState.nextBoundary(); }
    private Phase phase() { return this.state.phaseState.phase(); }
    private List<Transition> outgoing() { return this.state.phaseState.outgoing(); }
    private void running() { this.state.phaseState.running(); }
    static double clean(double value) { return CorePlaybackMath.clean(value); }
    private void rebuildOutgoing() { state.rebuildOutgoing(); }
}
