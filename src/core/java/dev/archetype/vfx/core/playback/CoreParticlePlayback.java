package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Coordinates particle emission, spawning and snapshots using one authoritative particle store. */
final class CoreParticlePlayback {
    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;
    private final CoreEmissionPlayback emission;
    private final CorePresentationEvaluator presentation;
    static final double PARTICLE_FORCE_STEP_SECONDS=1.0 / 60.0;
    static final int PARTICLE_EVENT_QUEUE_CAPACITY=8192;
    static final int PARTICLE_TRIGGER_DISTANCE_SAMPLES=8;
    static final int MAX_DISTANCE_EVENTS_PER_PARTICLE_ADVANCE=32;
    static final long MAX_PARTICLE_EVENTS_PER_ADVANCE=65536;

    private final double[] emitterPositionScratch=new double[3];
    private double kinematicIntervalStart;
    final CoreParticleStore store;
    final CoreParticlePool pool;
    final CoreParticleMotion motion;
    final CoreParticleTrails trails;
    final CoreParticleLifecycle lifecycle;

    CoreParticlePlayback(CorePlaybackContext context, CoreComponentTiming timing, CoreEmissionPlayback emission,
                         CorePresentationEvaluator presentation) {
        this.context=context; this.timing=timing; this.emission=emission; this.presentation=presentation;
        this.store=new CoreParticleStore(context);
        this.pool=new CoreParticlePool(context,store);
        this.motion=new CoreParticleMotion(context,store,pool,timing,presentation);
        this.trails=new CoreParticleTrails(context,store,motion);
        this.lifecycle=new CoreParticleLifecycle(context,store,pool,motion,trails);
    }

    void snapshotParticleTrailsInto(ParticleTrailBuffer out) {
        Objects.requireNonNull(out, "out");
        if (this.context.phaseState.status != EffectStatus.CREATED)
            processParticleEvents(this.context.phaseState.phaseTime, this.context.phaseState.effectTime,
                    this.context.phaseState.phaseTime, this.context.phaseState.effectTime);
        this.trails.snapshotParticleTrailsInto(out);
    }

    ParticleFrameBuffer newParticleFrameBuffer() {
        int capacity = this.store.particleSpawnIndices.length;
        return new ParticleFrameBuffer(Math.max(1, capacity));
    }

    ParticleRenderBuffer newParticleRenderBuffer() { return new ParticleRenderBuffer(Math.max(1,this.store.particleSpawnIndices.length)); }

    long particleRandomSeed() { return this.store.particleRandomSeed; }

    void setParticleRandomSeed(long seed) { this.store.particleRandomSeed=seed; }

    void bindSurfaceProvider(String componentId,TriangleSurfaceSampler provider) {
        Integer index=this.context.componentIndices.get(componentId);
        require(index!=null,"CORE_COMPONENT_UNKNOWN",componentId,"Unknown component");
        var component=this.context.definition.components().get(componentId);
        var motion=component.emission().motion();
        require(provider!=null&&motion!=null&&motion.surface()!=null,
                "CORE_GEOMETRY_SPAWN",componentId,"Surface controls and immutable mesh provider required");
        require(this.context.phaseState.effectTime==0&&this.emission.particleProcessedTotals[index]==0&&!this.context.surfaceProviders.containsKey(componentId),
                "CORE_GEOMETRY_SPAWN",componentId,"Bind once, before the first particle birth");
        this.context.setTimeContext(component);this.presentation.fullTransformInto(component,this.presentation.hierarchyTransform,0);
        require(provider.matchesScale(this.presentation.hierarchyTransform[9],this.presentation.hierarchyTransform[10],this.presentation.hierarchyTransform[11]),
                "CORE_GEOMETRY_SPAWN",componentId,"Provider area weights must use the emitter scale");
        this.context.surfaceProviders.put(componentId,provider);
    }

    void advanceParticleSimulation(double deltaSeconds) {
        require(this.context.phaseState.status == EffectStatus.COMPLETED, "CORE_PARTICLE_CLOCK", "instance.status",
                "Particle-only advancement is available only after the effect has completed");
        require(Double.isFinite(deltaSeconds) && deltaSeconds >= 0.0,
                "CORE_DELTA", "deltaSeconds", "Finite nonnegative time required");
        require(Double.isFinite(this.context.phaseState.effectTime + deltaSeconds), "CORE_DELTA", "deltaSeconds", "Clock overflow");
        double remaining=deltaSeconds;
        while(remaining>0.0) {
            double forceBoundary=this.motion.nextParticleForceBoundary();
            double step=Double.isFinite(forceBoundary)?Math.min(remaining,Math.max(0.0,forceBoundary-this.context.phaseState.effectTime)):remaining;
            if(step<=0.0)step=remaining;
            double fromEffect=this.context.phaseState.effectTime;
            this.context.phaseState.effectTime=CorePlaybackMath.clean(fromEffect+step);
            processParticleEvents(this.context.phaseState.phaseTime,fromEffect,
                    this.context.phaseState.phaseTime,this.context.phaseState.effectTime);
            this.motion.integrateForceParticlesTo(this.context.phaseState.effectTime);
            remaining=Math.max(0.0,CorePlaybackMath.clean(remaining-step));
        }
    }

    int packParticleCompute(dev.archetype.vfx.core.compute.ParticleComputeLayout layout) {
        Objects.requireNonNull(layout, "layout");
        int live = this.pool.compactExpiredParticleSnapshotSlots();
        layout.ensureCapacity(live);
        layout.particleCount = live;
        layout.integrateAge = false;
        layout.dampingIsStepFactor = true;
        if (live == 0) return 0;

        var posView = layout.positionFloatView;
        var velView = layout.velocityFloatView;
        posView.position(0);
        velView.position(0);

        int count = 0;
        double effectTime = this.context.phaseState.effectTime;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (isFluidComponent(componentIndex)) continue;
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if (start == end) continue;
            int firstWord = start >>> 6, lastWord = (end - 1) >>> 6;
            for (int word = firstWord; word <= lastWord; word++) {
                long candidates = this.store.particleSnapshotSlotWords[word];
                if (word == firstWord) candidates &= (-1L << (start & 63));
                if (word == lastWord && (end & 63) != 0) candidates &= (1L << (end & 63)) - 1L;
                while (candidates != 0) {
                    int slot = (word << 6) + Long.numberOfTrailingZeros(candidates);
                    candidates &= candidates - 1;
                    if (this.store.particleSpawnIndices[slot] < 0) continue;
                    double age = Math.max(0.0, effectTime - this.store.particleBirthTimes[slot]);
                    double lifetime = this.store.particleLifetimes[slot];
                    int p = count * 4;
                    posView.put(p, (float) this.store.particleForceX[slot]);
                    posView.put(p + 1, (float) this.store.particleForceY[slot]);
                    posView.put(p + 2, (float) this.store.particleForceZ[slot]);
                    posView.put(p + 3, (float) age);

                    velView.put(p, (float) this.store.particleForceVx[slot]);
                    velView.put(p + 1, (float) this.store.particleForceVy[slot]);
                    velView.put(p + 2, (float) this.store.particleForceVz[slot]);
                    velView.put(p + 3, (float) lifetime);
                    count++;
                }
            }
        }
        layout.particleCount = count;
        return count;
    }

    void commitParticleForceState(dev.archetype.vfx.core.compute.ParticleComputeLayout layout, double effectTime) {
        if (layout == null || layout.particleCount == 0) return;
        var posView = layout.positionFloatView;
        var velView = layout.velocityFloatView;
        int count = 0;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (isFluidComponent(componentIndex)) continue;
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if (start == end) continue;
            int firstWord = start >>> 6, lastWord = (end - 1) >>> 6;
            for (int word = firstWord; word <= lastWord; word++) {
                long candidates = this.store.particleSnapshotSlotWords[word];
                if (word == firstWord) candidates &= (-1L << (start & 63));
                if (word == lastWord && (end & 63) != 0) candidates &= (1L << (end & 63)) - 1L;
                while (candidates != 0) {
                    int slot = (word << 6) + Long.numberOfTrailingZeros(candidates);
                    candidates &= candidates - 1;
                    if (this.store.particleSpawnIndices[slot] < 0) continue;
                    if (count < layout.particleCount) {
                        int p = count * 4;
                        this.store.particleForceX[slot] = posView.get(p);
                        this.store.particleForceY[slot] = posView.get(p + 1);
                        this.store.particleForceZ[slot] = posView.get(p + 2);
                        this.store.particleForceVx[slot] = velView.get(p);
                        this.store.particleForceVy[slot] = velView.get(p + 1);
                        this.store.particleForceVz[slot] = velView.get(p + 2);
                        this.store.particleIntegratedTimes[slot] = effectTime;
                        count++;
                    }
                }
            }
        }
    }

    boolean isFluidComponent(int componentIndex) {
        if (componentIndex < 0 || componentIndex >= this.store.particleComponentIds.length) return false;
        String compId = this.store.particleComponentIds[componentIndex];
        if (compId == null) return false;
        Component component = this.context.definition.components().get(compId);
        if (component == null || component.emission() == null) return false;
        var sim = component.emission().particleSimulation();
        if (sim != null && sim.fluid() != null) return true;
        var geom = this.context.definition.geometries().get(component.geometry());
        return geom != null && geom.spec() instanceof GpuParticleGeometry pg && pg.fluid() != null;
    }

    /**
     * Re-anchors live ordinary particles before a runtime-bound force-field definition is swapped.
     * All samples are staged first, so a failed sample leaves authoritative particle state untouched.
     * This runs only on parameter updates; reusable scratch is allocated on its first applicable update.
     */
    void rebaseChangedForceParticles(Definition previous, Definition candidate, double effectTime) {
        boolean hasChangedOrdinaryForceComponent = false;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (this.store.particlePoolCapacities[componentIndex] == 0 || isFluidComponent(componentIndex)) continue;
            String componentId = this.store.particleComponentIds[componentIndex];
            Component oldComponent = previous.components().get(componentId);
            Component newComponent = candidate.components().get(componentId);
            if (oldComponent == null || newComponent == null || CoreParticleMotion.followsSpline(oldComponent)) continue;
            ParticleSimulationSpec oldSimulation = oldComponent.emission().particleSimulation();
            ParticleSimulationSpec newSimulation = newComponent.emission().particleSimulation();
            if (oldSimulation != null && newSimulation != null
                    && !oldSimulation.forceFields().equals(newSimulation.forceFields())) {
                hasChangedOrdinaryForceComponent = true;
                break;
            }
        }
        if (!hasChangedOrdinaryForceComponent) return;

        this.store.ensureParticleForceRebaseScratch();
        Arrays.fill(this.store.particleForceRebaseSlots, false);
        try {
            for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
                int start = this.store.particlePoolOffsets[componentIndex];
                int end = start + this.store.particlePoolCapacities[componentIndex];
                if (start == end || isFluidComponent(componentIndex)) continue;

                String componentId = this.store.particleComponentIds[componentIndex];
                Component oldComponent = previous.components().get(componentId);
                Component newComponent = candidate.components().get(componentId);
                if (oldComponent == null || newComponent == null
                        || CoreParticleMotion.followsSpline(oldComponent)) continue;
                ParticleSimulationSpec oldSimulation = oldComponent.emission().particleSimulation();
                ParticleSimulationSpec newSimulation = newComponent.emission().particleSimulation();
                if (oldSimulation == null || newSimulation == null
                        || oldSimulation.forceFields().equals(newSimulation.forceFields())) continue;

                for (int slot = start; slot < end; slot++) {
                    if (this.store.particleSpawnIndices[slot] < 0
                            || this.store.particleBirthTimes[slot] > effectTime + CorePhaseMachine.EPSILON
                            || !this.pool.particleVisibleAt(slot, effectTime)) continue;
                    this.motion.beginParticleSampling(slot);
                    try {
                        this.motion.evaluateParticleStateAt(slot, effectTime, oldSimulation, false,
                                this.store.particleEventPositionScratch, this.store.particleEventVelocityScratch);
                    } finally {
                        this.motion.endParticleSampling();
                    }
                    if (oldSimulation.simulationSpace() == ParticleSimulationSpace.LOCAL) {
                        this.motion.particleWorldToLocal(this.store.particleEventPositionScratch,
                                this.store.particleEventVelocityScratch, true);
                    }

                    int stateOffset = slot * 6;
                    this.store.particleForceRebaseState[stateOffset] = this.store.particleEventPositionScratch[0];
                    this.store.particleForceRebaseState[stateOffset + 1] = this.store.particleEventPositionScratch[1];
                    this.store.particleForceRebaseState[stateOffset + 2] = this.store.particleEventPositionScratch[2];
                    this.store.particleForceRebaseState[stateOffset + 3] = this.store.particleEventVelocityScratch[0];
                    this.store.particleForceRebaseState[stateOffset + 4] = this.store.particleEventVelocityScratch[1];
                    this.store.particleForceRebaseState[stateOffset + 5] = this.store.particleEventVelocityScratch[2];
                    this.store.particleForceRebaseSlots[slot] = true;
                }
            }

            for (int slot = 0; slot < this.store.particleForceRebaseSlots.length; slot++) {
                if (!this.store.particleForceRebaseSlots[slot]) continue;
                int stateOffset = slot * 6;
                double x = this.store.particleForceRebaseState[stateOffset];
                double y = this.store.particleForceRebaseState[stateOffset + 1];
                double z = this.store.particleForceRebaseState[stateOffset + 2];
                double vx = this.store.particleForceRebaseState[stateOffset + 3];
                double vy = this.store.particleForceRebaseState[stateOffset + 4];
                double vz = this.store.particleForceRebaseState[stateOffset + 5];

                this.store.particleSegmentStartTimes[slot] = effectTime;
                this.store.particleIntegratedTimes[slot] = effectTime;
                this.store.particleX0[slot] = x;
                this.store.particleY0[slot] = y;
                this.store.particleZ0[slot] = z;
                this.store.particleVx0[slot] = vx;
                this.store.particleVy0[slot] = vy;
                this.store.particleVz0[slot] = vz;
                this.store.particleForceX[slot] = x;
                this.store.particleForceY[slot] = y;
                this.store.particleForceZ[slot] = z;
                this.store.particleForceVx[slot] = vx;
                this.store.particleForceVy[slot] = vy;
                this.store.particleForceVz[slot] = vz;
            }
        } finally {
            Arrays.fill(this.store.particleForceRebaseSlots, false);
        }
    }

    int packFluidCompute(dev.archetype.vfx.core.compute.FluidComputeLayout layout) {
        Objects.requireNonNull(layout, "layout");
        this.pool.compactExpiredParticleSnapshotSlots();

        int fluidLive = 0;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (!isFluidComponent(componentIndex)) continue;
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if (start == end) continue;
            int firstWord = start >>> 6, lastWord = (end - 1) >>> 6;
            for (int word = firstWord; word <= lastWord; word++) {
                long candidates = this.store.particleSnapshotSlotWords[word];
                if (word == firstWord) candidates &= (-1L << (start & 63));
                if (word == lastWord && (end & 63) != 0) candidates &= (1L << (end & 63)) - 1L;
                while (candidates != 0) {
                    int slot = (word << 6) + Long.numberOfTrailingZeros(candidates);
                    candidates &= candidates - 1;
                    if (this.store.particleSpawnIndices[slot] >= 0) fluidLive++;
                }
            }
        }

        layout.ensureCapacity(fluidLive);
        layout.particleCount = fluidLive;
        if (fluidLive == 0) return 0;

        var posView = layout.positionFloatView;
        var velView = layout.velocityFloatView;
        posView.position(0);
        velView.position(0);

        int count = 0;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (!isFluidComponent(componentIndex)) continue;
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if (start == end) continue;
            int firstWord = start >>> 6, lastWord = (end - 1) >>> 6;
            for (int word = firstWord; word <= lastWord; word++) {
                long candidates = this.store.particleSnapshotSlotWords[word];
                if (word == firstWord) candidates &= (-1L << (start & 63));
                if (word == lastWord && (end & 63) != 0) candidates &= (1L << (end & 63)) - 1L;
                while (candidates != 0) {
                    int slot = (word << 6) + Long.numberOfTrailingZeros(candidates);
                    candidates &= candidates - 1;
                    if (this.store.particleSpawnIndices[slot] < 0) continue;
                    int p = count * 4;
                    posView.put(p, (float) this.store.particleForceX[slot]);
                    posView.put(p + 1, (float) this.store.particleForceY[slot]);
                    posView.put(p + 2, (float) this.store.particleForceZ[slot]);
                    posView.put(p + 3, 1000.0f);

                    velView.put(p, (float) this.store.particleForceVx[slot]);
                    velView.put(p + 1, (float) this.store.particleForceVy[slot]);
                    velView.put(p + 2, (float) this.store.particleForceVz[slot]);
                    velView.put(p + 3, 0.0f);
                    count++;
                }
            }
        }
        layout.particleCount = count;
        layout.positionBuffer.position(0).limit(count * dev.archetype.vfx.core.compute.FluidComputeLayout.BYTES_PER_PARTICLE_POS);
        layout.velocityBuffer.position(0).limit(count * dev.archetype.vfx.core.compute.FluidComputeLayout.BYTES_PER_PARTICLE_VEL);
        if (layout.gridBuffer != null) {
            layout.gridBuffer.clear().limit(count * dev.archetype.vfx.core.compute.FluidComputeLayout.BYTES_PER_PARTICLE_GRID);
        }
        return count;
    }

    void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime) {
        commitFluidState(layout, effectTime, 0.0);
    }

    void commitFluidState(dev.archetype.vfx.core.compute.FluidComputeLayout layout, double effectTime, double dt) {
        if (layout == null || layout.particleCount == 0) return;
        var posView = layout.positionFloatView;
        var velView = layout.velocityFloatView;
        int count = 0;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            if (!isFluidComponent(componentIndex)) continue;
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if (start == end) continue;
            int firstWord = start >>> 6, lastWord = (end - 1) >>> 6;
            for (int word = firstWord; word <= lastWord; word++) {
                long candidates = this.store.particleSnapshotSlotWords[word];
                if (word == firstWord) candidates &= (-1L << (start & 63));
                if (word == lastWord && (end & 63) != 0) candidates &= (1L << (end & 63)) - 1L;
                while (candidates != 0) {
                    int slot = (word << 6) + Long.numberOfTrailingZeros(candidates);
                    candidates &= candidates - 1;
                    if (this.store.particleSpawnIndices[slot] < 0) continue;
                    if (count < layout.particleCount) {
                        int p = count * 4;
                        // Callers commit a solver step already limited to the particle's live interval.
                        // Scaling a completed SPH displacement by age/dt is not physical integration.
                        this.store.particleForceX[slot] = posView.get(p);
                        this.store.particleForceY[slot] = posView.get(p + 1);
                        this.store.particleForceZ[slot] = posView.get(p + 2);
                        this.store.particleForceVx[slot] = velView.get(p);
                        this.store.particleForceVy[slot] = velView.get(p + 1);
                        this.store.particleForceVz[slot] = velView.get(p + 2);
                        this.store.particleIntegratedTimes[slot] = effectTime;
                        count++;
                    }
                }
            }
        }
    }

    void snapshotParticlesInto(ParticleFrameData out) {
        Objects.requireNonNull(out, "out");
        if (this.context.phaseState.status != EffectStatus.CREATED) processParticleEvents(this.context.phaseState.phaseTime, this.context.phaseState.effectTime, this.context.phaseState.phaseTime, this.context.phaseState.effectTime);
        int live=this.pool.compactExpiredParticleSnapshotSlots();
        require(out.componentIds.length >= live, "CORE_BUFFER_SIZE", "particleBuffer", "Insufficient particle capacity");
        out.count = 0; out.droppedCount = this.store.particleDroppedCount; out.effectTime = this.context.phaseState.effectTime;
        for (int componentIndex = 0; componentIndex < this.store.particlePoolCapacities.length; componentIndex++) {
            int start = this.store.particlePoolOffsets[componentIndex], end = start + this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            var component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
            String componentId=component.id();
            String particleType=component.emission().motion().particleType();
            var appearance=component.emission().particleSimulation();
            boolean followsSpline=CoreParticleMotion.followsSpline(component);
            var flipbook=appearance.flipbook();
            var atlas=flipbook==null?null:this.context.definition.materials().get(component.material()).spec().surface().flipbook();
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    candidates&=candidates-1;
                    long spawnIndex=this.store.particleSpawnIndices[slot];
                    double age=Math.max(0.0,this.context.phaseState.effectTime-this.store.particleBirthTimes[slot]);
                    double lifetime=this.store.particleLifetimes[slot];
                    int i = out.count++;
                    out.componentIds[i] = componentId;
                    out.particleTypes[i] = particleType;
                    out.spawnIndices[i] = spawnIndex; out.phaseVisits[i] = this.store.particlePhaseVisits[slot];
                    out.age[i] = age; out.lifetime[i] = lifetime;
                    double normalizedAge=lifetime <= 0 ? 1 : Math.clamp(age / lifetime, 0.0, 1.0);
                    float normalized=(float)normalizedAge;
                    double size=appearance.sizeOverLife().sample(normalized),opacity=appearance.opacityOverLife().sample(normalized);
                    double rotation=this.store.particleInitialRotations[slot]+this.store.particleAngularVelocities[slot]*age;
                    out.flipbookFrame[i]=0; out.flipbookNextFrame[i]=0; double blend=0.0;
                    if (flipbook != null) {
                        int frameCount=atlas.frameCount();
                        double position=age*atlas.fps()+this.store.particleFlipbookOffsets[slot];
                        if (flipbook.mode()==ParticleFlipbookMode.LOOP) {
                            position-=Math.floor(position/frameCount)*frameCount;
                        } else {
                            position=Math.min(position,frameCount-1.0);
                        }
                        int frame=(int)Math.floor(position);
                        int next=flipbook.mode()==ParticleFlipbookMode.LOOP
                                ?(frame+1)%frameCount:Math.min(frame+1,frameCount-1);
                        out.flipbookFrame[i]=frame;
                        out.flipbookNextFrame[i]=atlas.interpolateFrames()?next:frame;
                        blend=atlas.interpolateFrames()?position-frame:0.0;
                    }
                    appearance.colorOverLife().sample(normalized, this.store.particleColorScratch, 0);
                    out.writeAppearance(i,normalizedAge,size,opacity,rotation,this.store.particleColorScratch[0],this.store.particleColorScratch[1],
                            this.store.particleColorScratch[2],this.store.particleColorScratch[3],blend);
                    this.motion.evaluateParticleAxes(slot,this.context.phaseState.effectTime,appearance,followsSpline,out,i);
                }
            }
        }
    }

    boolean sampleSplineFollowState(String componentId,long spawnIndex,long visit,double atEffectTime,double[] out) {
        if(out==null || out.length<6 || !Double.isFinite(atEffectTime) || atEffectTime<0 || atEffectTime>this.context.phaseState.effectTime+CorePhaseMachine.EPSILON)return false;
        Integer componentIndex=this.context.componentIndices.get(componentId);if(componentIndex==null)return false;
        int slot=this.pool.findParticleSlotForCollision(componentIndex,spawnIndex,visit,atEffectTime);
        if(slot<0 || !this.motion.particleFollowsSpline(slot))return false;
        this.motion.evaluateSplineFollowState(slot,atEffectTime,out);return true;
    }

    void processParticleEvents(double fromPhase, double fromEffect, double toPhase, double toEffect) {
        if (!this.motion.fluid.enabled() || !(toEffect > fromEffect)) {
            processParticleEventsAt(fromPhase,fromEffect,toPhase,toEffect);
            return;
        }
        // Advance the authoritative fluid store before events sample it. Each interval ends
        // at a birth, death or required sample; future births never join an
        // earlier neighbor pass. Ordinary particles keep their existing analytic/RK4 owner.
        double savedPhase=this.context.phaseState.phaseTime,savedEffect=this.context.phaseState.effectTime;
        double phaseRate=(toPhase-fromPhase)/(toEffect-fromEffect);
        try {
            this.context.phaseState.phaseTime=fromPhase;this.context.phaseState.effectTime=fromEffect;
            processParticleEventsAt(fromPhase,fromEffect,fromPhase,fromEffect);
            double cursor=fromEffect;int intervals=0;
            while(cursor < toEffect-CorePhaseMachine.EPSILON) {
                require(++intervals<=8192,"CORE_FLUID_STEP","deltaSeconds","Fluid update exceeded the bounded interval budget; advance in smaller increments");
                double cursorPhase=fromPhase+(cursor-fromEffect)*phaseRate;
                double next=nextFluidBoundary(cursorPhase,cursor,toPhase,toEffect);
                require(next>cursor,"CORE_CLOCK_STALL","fluid","Fluid clock cannot advance");
                double nextPhase=fromPhase+(next-fromEffect)*phaseRate;
                this.context.phaseState.phaseTime=nextPhase;this.context.phaseState.effectTime=next;
                this.motion.fluid.advance(cursor,next);
                processParticleEventsAt(cursorPhase,cursor,nextPhase,next);
                cursor=next;
            }
        } finally {
            this.context.phaseState.phaseTime=savedPhase;this.context.phaseState.effectTime=savedEffect;
        }
    }

    private double nextFluidBoundary(double fromPhase,double fromEffect,double toPhase,double toEffect) {
        double next=toEffect;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            if(!this.motion.fluid.isFluidComponent(componentIndex))continue;
            var component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
            var simulation=component.emission().particleSimulation();
            SphFluidSpec fluid=simulation.fluid();
            if(fluid==null)fluid=((GpuParticleGeometry)this.context.definition.geometries().get(component.geometry()).spec()).fluid();
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            for(int slot=start;slot<end;slot++) {
                if(this.store.particleSpawnIndices[slot]<0)continue;
                double death=this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot];
                if(death<=fromEffect+CorePhaseMachine.EPSILON)continue;
                // The backend subdivides ordinary intervals by max_step_seconds without
                // an upload/readback per substep. Kinematic events need shorter history
                // intervals so their intermediate-time samples remain meaningful.
                if(this.store.particleEventQueue!=null&&(simulation.subEmitters().onDistanceStep()!=null
                        ||simulation.subEmitters().onSpeedBelow()!=null))
                    next=Math.min(next,fromEffect+fluid.maxStepSeconds());
                next=Math.min(next,death);
                if(this.store.particleTrailMaxPoints[componentIndex]>0) {
                    long sample=this.store.particleTrailNextSampleIndices[slot];
                    if(sample!=Long.MAX_VALUE) {
                        double sampleTime=this.store.particleBirthTimes[slot]+sample*simulation.trail().sampleSpacingSeconds();
                        if(sampleTime>fromEffect+CorePhaseMachine.EPSILON)next=Math.min(next,sampleTime);
                    }
                }
            }
            if(this.context.phaseState.status!=EffectStatus.RUNNING || !(toPhase>fromPhase)
                    || !this.context.phaseState.phase().components().contains(component.id()))continue;
            double processed=this.emission.particleProcessedTotals[componentIndex];
            long threshold=(long)Math.floor(processed+CorePhaseMachine.EPSILON)+1;
            double total=this.emission.particleEmissionTotalAt(component,toPhase,toEffect)+this.emission.emissionOffsets[componentIndex];
            if(total+CorePhaseMachine.EPSILON>=threshold) {
                double birthPhase=this.emission.particleBirthPhaseTime(component,threshold,fromPhase,fromEffect,toPhase,toEffect);
                double birth=fromEffect+(birthPhase-fromPhase)*(toEffect-fromEffect)/(toPhase-fromPhase);
                if(birth>fromEffect+CorePhaseMachine.EPSILON)next=Math.min(next,birth);
            }
        }
        return Math.min(next,toEffect);
    }

    private void processParticleEventsAt(double fromPhase,double fromEffect,double toPhase,double toEffect) {
        this.kinematicIntervalStart=fromEffect;
        if (this.context.phaseState.status == EffectStatus.COMPLETED || this.context.phaseState.status == EffectStatus.STOPPED) {
            this.lifecycle.processParticleKinematicEvents(fromEffect,toEffect);
            this.lifecycle.processParticleDeaths(toEffect);
            this.trails.sampleParticleTrails(toEffect);
            return;
        }
        this.lifecycle.processParticleDeaths(toEffect);
        var activeComponents = this.context.phaseState.phase().components();
        for (int n = 0; n < activeComponents.size(); n++) {
            Component component = this.context.definition.components().get(activeComponents.get(n));
            ParticleSimulationSpec simulation = component.emission().particleSimulation();
            if (simulation == null) continue;
            int componentIndex = this.context.componentIndices.get(component.id());
            double previous = this.emission.particleProcessedTotals[componentIndex];
            double current = this.emission.particleEmissionTotalAt(component, toPhase, toEffect) + this.emission.emissionOffsets[componentIndex];
            require(Double.isFinite(current) && current >= 0 && current < Long.MAX_VALUE,
                    "CORE_EMISSION_OVERFLOW", component.id(), "Simulated emission count exceeds supported integer range");
            if (current <= previous + CorePhaseMachine.EPSILON) {
                this.emission.particleProcessedTotals[componentIndex] = Math.max(previous, current);
                continue;
            }
            long first = (long) Math.floor(previous + CorePhaseMachine.EPSILON) + 1;
            long last = (long) Math.floor(current + CorePhaseMachine.EPSILON);
            if (last >= first) {
                long events = last - first + 1;
                // Large authored bursts are safely reduced to the bounded pool's selected overflow policy.
                if (events > CoreParticlePlayback.MAX_PARTICLE_EVENTS_PER_ADVANCE && component.emission().burstCount() >= events) {
                    long keep = Math.min(events, simulation.capacity());
                    if (simulation.overflowPolicy() == ParticleOverflowPolicy.DROP_OLDEST) {
                        this.store.particleDroppedCount += events - keep;
                        first = last - keep + 1;
                    } else {
                        this.store.particleDroppedCount += events - keep;
                        last = first + keep - 1;
                    }
                    events = keep;
                }
                require(events <= CoreParticlePlayback.MAX_PARTICLE_EVENTS_PER_ADVANCE, "CORE_PARTICLE_EVENT_LIMIT", component.id(),
                        "One advance would create more than 65536 simulated particles; use smaller time steps or a lower emission rate");
                for (long threshold = first; threshold <= last; threshold++) {
                    double birthPhase = this.emission.particleBirthPhaseTime(component, threshold, fromPhase, fromEffect, toPhase, toEffect);
                    double birthEffect = fromEffect + (birthPhase - fromPhase);
                    spawnParticle(component, componentIndex, threshold - 1, birthPhase, birthEffect);
                }
            }
            this.emission.particleProcessedTotals[componentIndex] = current;
        }
        this.lifecycle.processParticleKinematicEvents(fromEffect,toEffect);
        this.lifecycle.processParticleDeaths(toEffect);
        this.trails.sampleParticleTrails(toEffect);
    }

    void componentVelocityAt(Component component,double atPhase,double atEffect,double[] result) {
        double savedPhase=this.context.phaseState.phaseTime,savedEffect=this.context.phaseState.effectTime,delta=1.0e-4;
        double firstPhase=atPhase,lastPhase=atPhase+delta;
        double start=component.activationSeconds(),duration=this.timing.componentLifetime(component),end=start+duration;
        if(duration>0.0&&atPhase>=start&&atPhase<=end&&lastPhase>end) {
            // Launches at the final path point inherit the left-hand velocity, without sampling past the clamp.
            if(atPhase>start)firstPhase=Math.max(start,atPhase-delta);
            lastPhase=atPhase>start?atPhase:end;
        }
        double span=lastPhase-firstPhase;
        if(!(span>0.0)) { Arrays.fill(result,0.0);return; }
        // Outside a positive-duration active interval, preserve forward sampling of attachment/parent motion.
        double t0=this.context.timeContext[0],t1=this.context.timeContext[1],t2=this.context.timeContext[2];
        try {
            this.context.phaseState.phaseTime=firstPhase;this.context.phaseState.effectTime=atEffect+(firstPhase-atPhase);this.presentation.positionOnlyInto(component,this.emitterPositionScratch);
            double x0=this.emitterPositionScratch[0],y0=this.emitterPositionScratch[1],z0=this.emitterPositionScratch[2];
            this.context.phaseState.phaseTime=lastPhase;this.context.phaseState.effectTime=atEffect+(lastPhase-atPhase);this.presentation.positionOnlyInto(component,this.emitterPositionScratch);
            result[0]=(this.emitterPositionScratch[0]-x0)/span;result[1]=(this.emitterPositionScratch[1]-y0)/span;result[2]=(this.emitterPositionScratch[2]-z0)/span;
            for(double value:result)require(Double.isFinite(value)&&Math.abs(value)<=4096,"CORE_PARTICLE_INHERITANCE",component.id(),"Emitter velocity exceeds the supported range");
        } finally {
            this.context.phaseState.phaseTime=savedPhase;this.context.phaseState.effectTime=savedEffect;
            this.context.timeContext[0]=t0;this.context.timeContext[1]=t1;this.context.timeContext[2]=t2;
        }
    }

    void spawnParticle(Component component, int componentIndex, long spawnIndex, double birthPhase, double birthEffect) {
        double savedPhase = this.context.phaseState.phaseTime, savedEffect = this.context.phaseState.effectTime;
        try {
            this.context.phaseState.phaseTime = birthPhase; this.context.phaseState.effectTime = birthEffect;
            this.presentation.evaluateEmitterInto(component, this.presentation.scratch, 0);
            this.presentation.fullTransformInto(component,this.presentation.hierarchyTransform,0);
            double emitterScaleX=this.presentation.hierarchyTransform[9],emitterScaleY=this.presentation.hierarchyTransform[10],emitterScaleZ=this.presentation.hierarchyTransform[11];
            double emitterDrag=this.presentation.scratch.motionDrag[0];
            ParticleMotion motion = component.emission().motion();
            long randomSeed=CoreParticlePlayback.particleSeed(motion.seed(),this.store.particleRandomSeed);
            var simulation=component.emission().particleSimulation();
            double lifetime = simulation.particleLifetimeSeconds()>=0?simulation.particleLifetimeSeconds()
                    :ExpressionEvaluator.evaluate(component.emission().lifetimeProgram(), this.context.parameters.parameterValues, this.context.parameters.exprStack);
            lifetime *= 1.0 + (2.0 * CoreParticlePlayback.randomUnit(randomSeed, spawnIndex, 6) - 1.0) * simulation.particleLifetimeVariation();
            require(Double.isFinite(lifetime) && lifetime >= 0.0, "CORE_RANGE", component.id(), "Particle lifetime must be nonnegative and finite");
            double initialRotation=motion.initialRotationRadians()
                    +(2.0*CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,7)-1.0)*motion.initialRotationVariationRadians();
            double angularVelocity=motion.angularVelocityRadiansPerSecond()
                    +(2.0*CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,8)-1.0)*motion.angularVelocityVariationRadiansPerSecond();
            int flipbookOffset=0;
            if(simulation.flipbook()!=null&&simulation.flipbook().randomStart()) {
                var atlas=this.context.definition.materials().get(component.material()).spec().surface().flipbook();
                flipbookOffset=(int)(CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,9)*atlas.frameCount());
            }
            double ux = CoreParticlePlayback.randomUnit(randomSeed, spawnIndex, 0), uy = CoreParticlePlayback.randomUnit(randomSeed, spawnIndex, 1), uz = CoreParticlePlayback.randomUnit(randomSeed, spawnIndex, 2);
            double ox = 0, oy = 0, oz = 0;
            switch (motion.spawnShape()) {
                case SPHERE -> {
                    double z = 2 * uy - 1, angle = 2 * Math.PI * ux, radius = StrictMath.cbrt(uz), radial = Math.sqrt(Math.max(0, 1 - z * z));
                    ox = motion.dimensionsProgram() == null ? motion.dimensions().x() * 0.5 : this.presentation.scratch.motionDimX[0] * 0.5;
                    oy = motion.dimensionsProgram() == null ? motion.dimensions().y() * 0.5 : this.presentation.scratch.motionDimY[0] * 0.5;
                    oz = motion.dimensionsProgram() == null ? motion.dimensions().z() * 0.5 : this.presentation.scratch.motionDimZ[0] * 0.5;
                    ox *= radius * radial * Math.cos(angle); oy *= radius * z; oz *= radius * radial * Math.sin(angle);
                }
                case BOX -> {
                    ox = (ux - 0.5) * this.presentation.scratch.motionDimX[0]; oy = (uy - 0.5) * this.presentation.scratch.motionDimY[0]; oz = (uz - 0.5) * this.presentation.scratch.motionDimZ[0];
                }
                case RING -> {
                    double angle = 2 * Math.PI * ux;
                    ox = Math.cos(angle) * this.presentation.scratch.motionDimX[0] * 0.5;
                    oz = Math.sin(angle) * this.presentation.scratch.motionDimZ[0] * 0.5;
                }
                case CYLINDER -> {
                    double angle=2*Math.PI*ux, radius=Math.sqrt(uy);
                    ox=Math.cos(angle)*radius*this.presentation.scratch.motionDimX[0]*0.5;
                    oy=(uz-0.5)*this.presentation.scratch.motionDimY[0];
                    oz=Math.sin(angle)*radius*this.presentation.scratch.motionDimZ[0]*0.5;
                }
                case DISC -> {
                    double angle=2*Math.PI*ux, radius=Math.sqrt(uy);
                    ox=Math.cos(angle)*radius*this.presentation.scratch.motionDimX[0]*0.5;
                    oz=Math.sin(angle)*radius*this.presentation.scratch.motionDimZ[0]*0.5;
                }
                case CONE -> {
                    // Uniform-volume elliptical cone: base is at local -Y, tip at local +Y.
                    double along=1.0-StrictMath.cbrt(1.0-uz), radius=Math.sqrt(uy)*(1.0-along), angle=2*Math.PI*ux;
                    ox=Math.cos(angle)*radius*this.presentation.scratch.motionDimX[0]*0.5;
                    oy=(along-0.5)*this.presentation.scratch.motionDimY[0];
                    oz=Math.sin(angle)*radius*this.presentation.scratch.motionDimZ[0]*0.5;
                }
                case POINT -> { }
                case SPLINE -> {
                    var spec=motion.spline();
                    var geometry=(SplineMeshGeometry)this.context.definition.geometries().get(spec.geometry()).spec();
                    var sampler=this.store.particleSplineSamplers[componentIndex];
                    if(sampler==null || !sampler.accepts(geometry,spec.requiresFrame(),spec.section()==SplineSpawnSection.MESH_SURFACE)) {
                        sampler=new SplineSpawnSampler(geometry,spec.requiresFrame(),spec.section()==SplineSpawnSection.MESH_SURFACE);this.store.particleSplineSamplers[componentIndex]=sampler;
                    }
                    this.context.setTimeContext(component);
                    sampler.prepare(geometry,this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,this.motion.splineMorphProgress(component));
                    if(spec.surfaceDistribution()==SplineSurfaceDistribution.AREA)
                        sampler.sampleAreaInto(spec,spec.sampleFraction(spawnIndex,ux),uy,uz,this.store.particleSplineSampleScratch,this.store.particleSplineMaterialScratch);
                    else sampler.sampleInto(spec,spec.sampleFraction(spawnIndex,ux),uy,uz,this.store.particleSplineSampleScratch);
                    ox=this.store.particleSplineSampleScratch[0];oy=this.store.particleSplineSampleScratch[1];oz=this.store.particleSplineSampleScratch[2];
                }
                case GEOMETRY_SURFACE -> {
                    var provider=this.context.surfaceProviders.get(component.id());
                    if(provider!=null){

                        require(provider.matchesScale(emitterScaleX,emitterScaleY,emitterScaleZ),
                                "CORE_GEOMETRY_SPAWN",component.id(),"Mesh provider scale changed; static snapshots cannot follow animated scale");
                        provider.sampleInto(randomSeed,spawnIndex,this.store.particleSurfaceSampleScratch);
                        ox=this.store.particleSurfaceSampleScratch[0];oy=this.store.particleSurfaceSampleScratch[1];oz=this.store.particleSurfaceSampleScratch[2];
                        break;
                    }
                    Geometry geometry=this.context.definition.geometries().get(motion.surface()!=null&&motion.surface().geometry()!=null?motion.surface().geometry():component.geometry());
                    GeometrySpec shape=geometry.spec();
                    double first,second;
                    if(shape instanceof AnnulusGeometry annulus) {
                        first=ExpressionEvaluator.evaluate(annulus.innerRadiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=ExpressionEvaluator.evaluate(annulus.outerRadiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                    } else if(shape instanceof ArcBladeGeometry blade) {
                        first=ExpressionEvaluator.evaluate(blade.centerlineRadiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=ExpressionEvaluator.evaluate(blade.widthProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                    } else if(shape instanceof RingShellGeometry shell) {
                        first=ExpressionEvaluator.evaluate(shell.centerlineRadiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=ExpressionEvaluator.evaluate(shell.widthProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                    } else if(shape instanceof SphereGeometry sphere) {
                        first=ExpressionEvaluator.evaluate(sphere.radiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=0;
                    } else if(shape instanceof CubeGeometry cube) {
                        first=ExpressionEvaluator.evaluate(cube.sizeProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=0;
                    } else if(shape instanceof PyramidGeometry pyramid) {
                        first=ExpressionEvaluator.evaluate(pyramid.baseSizeProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=ExpressionEvaluator.evaluate(pyramid.heightProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                    } else if(shape instanceof ConeGeometry cone) {
                        first=ExpressionEvaluator.evaluate(cone.radiusProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                        second=ExpressionEvaluator.evaluate(cone.heightProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
                    } else {
                        throw new CoreException("CORE_GEOMETRY_SPAWN",component.id(),"Attached geometry does not expose a supported surface");
                    }
                    if(motion.surface()!=null) {

                        GeometrySurfaceFrameSampler.sampleScaledInto(shape,first,second,motion.surface(),
                                emitterScaleX,emitterScaleY,emitterScaleZ,randomSeed,spawnIndex,this.store.particleSurfaceSampleScratch);
                        ox=this.store.particleSurfaceSampleScratch[0];oy=this.store.particleSurfaceSampleScratch[1];oz=this.store.particleSurfaceSampleScratch[2];
                    } else {
                        GeometrySurfaceSpawnSampler.sampleInto(shape,first,second,randomSeed,spawnIndex,this.store.particleSplineSampleScratch);
                        ox=this.store.particleSplineSampleScratch[0];oy=this.store.particleSplineSampleScratch[1];oz=this.store.particleSplineSampleScratch[2];
                    }
                }
            }
            // FrameBuffer directions are in the path's authoring space and do
            // not include the component's Euler rotation. Particle state is
            // born in world space: use the complete emitter rotation, then
            // resolve vectors without translating them by the effect anchor.

            // Spline points are authored mesh coordinates; match the emitter's mesh scale.
            // Legacy primitive spawn dimensions keep their existing independent size contract.
            if(motion.spline()!=null) {ox*=emitterScaleX;oy*=emitterScaleY;oz*=emitterScaleZ;}
            double rightX=this.presentation.hierarchyTransform[0], rightY=this.presentation.hierarchyTransform[1], rightZ=this.presentation.hierarchyTransform[2];
            double upX=this.presentation.hierarchyTransform[3], upY=this.presentation.hierarchyTransform[4], upZ=this.presentation.hierarchyTransform[5];
            double forwardX=this.presentation.hierarchyTransform[6], forwardY=this.presentation.hierarchyTransform[7], forwardZ=this.presentation.hierarchyTransform[8];
            var emitterPath=this.context.pathFor(component);
            if(this.presentation.orientationSpace(component)!=Space.WORLD) {
                this.presentation.resolveVector(this.presentation.orientationSpace(component),rightX,rightY,rightZ);
                rightX=this.presentation.resolveScratch[0];rightY=this.presentation.resolveScratch[1];rightZ=this.presentation.resolveScratch[2];
                this.presentation.resolveVector(this.presentation.orientationSpace(component),upX,upY,upZ);
                upX=this.presentation.resolveScratch[0];upY=this.presentation.resolveScratch[1];upZ=this.presentation.resolveScratch[2];
                this.presentation.resolveVector(this.presentation.orientationSpace(component),forwardX,forwardY,forwardZ);
                forwardX=this.presentation.resolveScratch[0];forwardY=this.presentation.resolveScratch[1];forwardZ=this.presentation.resolveScratch[2];
            }
            if(simulation.inheritEmitterVelocity())componentVelocityAt(component,birthPhase,birthEffect,this.store.particleEmitterVelocityScratch);
            else Arrays.fill(this.store.particleEmitterVelocityScratch,0.0);
            double x=this.presentation.scratch.x[0]+rightX*ox+upX*oy+forwardX*oz;
            double y=this.presentation.scratch.y[0]+rightY*ox+upY*oy+forwardY*oz;
            double z=this.presentation.scratch.z[0]+rightZ*ox+upZ*oy+forwardZ*oz;
            ExpressionEvaluator.evaluateVector(motion.velocityProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,this.presentation.motionDimScratch);
            require(Double.isFinite(this.presentation.motionDimScratch[0])&&Math.abs(this.presentation.motionDimScratch[0])<=4096
                            &&Double.isFinite(this.presentation.motionDimScratch[1])&&Math.abs(this.presentation.motionDimScratch[1])<=4096
                            &&Double.isFinite(this.presentation.motionDimScratch[2])&&Math.abs(this.presentation.motionDimScratch[2])<=4096,
                    "CORE_PARTICLE_MOTION",component.id(),"Particle velocity expression is outside [-4096, 4096]");
            double vx=this.presentation.motionDimScratch[0]+(2*CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,3)-1)*motion.velocityVariation().x();
            double vy=this.presentation.motionDimScratch[1]+(2*CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,4)-1)*motion.velocityVariation().y();
            double vz=this.presentation.motionDimScratch[2]+(2*CoreParticlePlayback.randomUnit(randomSeed,spawnIndex,5)-1)*motion.velocityVariation().z();
            if(motion.surface()!=null) {
                double normal=motion.surface().normalSpeed(),tangent=motion.surface().tangentSpeed();
                vx+=normal*this.store.particleSurfaceSampleScratch[3]+tangent*this.store.particleSurfaceSampleScratch[6];
                vy+=normal*this.store.particleSurfaceSampleScratch[4]+tangent*this.store.particleSurfaceSampleScratch[7];
                vz+=normal*this.store.particleSurfaceSampleScratch[5]+tangent*this.store.particleSurfaceSampleScratch[8];
            }
            if(motion.spline()!=null && motion.spline().tangentSpeed()!=0) {
                double tx=this.store.particleSplineSampleScratch[3]*emitterScaleX,ty=this.store.particleSplineSampleScratch[4]*emitterScaleY,tz=this.store.particleSplineSampleScratch[5]*emitterScaleZ;
                double length=Math.hypot(Math.hypot(tx,ty),tz);
                // A zero scale can collapse the projected tangent during a fade-out.
                // Keep the authored launch direction instead of dividing by zero.
                if(length==0){tx=this.store.particleSplineSampleScratch[3];ty=this.store.particleSplineSampleScratch[4];tz=this.store.particleSplineSampleScratch[5];length=1;}
                require(length>0 && Double.isFinite(length),"CORE_SPLINE_SPAWN",component.id(),"Scaled spline tangent is degenerate");
                double speed=motion.spline().tangentSpeed();vx+=(tx/length)*speed;vy+=(ty/length)*speed;vz+=(tz/length)*speed;
            }
            if (motion.radialSpeed() != 0.0) {
                double radialLength=Math.sqrt(ox*ox+oy*oy+oz*oz);
                if (radialLength < 1e-12) { vy += motion.radialSpeed(); }
                else {
                    double radialScale=motion.radialSpeed()/radialLength;
                    vx+=ox*radialScale; vy+=oy*radialScale; vz+=oz*radialScale;
                }
            }
            double wx=rightX*vx+upX*vy+forwardX*vz+this.store.particleEmitterVelocityScratch[0];
            double wy=rightY*vx+upY*vy+forwardY*vz+this.store.particleEmitterVelocityScratch[1];
            double wz=rightZ*vx+upZ*vy+forwardZ*vz+this.store.particleEmitterVelocityScratch[2];
            ExpressionEvaluator.evaluateVector(motion.accelerationProgram(),this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,this.presentation.motionDimScratch);
            require(Double.isFinite(this.presentation.motionDimScratch[0])&&Math.abs(this.presentation.motionDimScratch[0])<=4096
                            &&Double.isFinite(this.presentation.motionDimScratch[1])&&Math.abs(this.presentation.motionDimScratch[1])<=4096
                            &&Double.isFinite(this.presentation.motionDimScratch[2])&&Math.abs(this.presentation.motionDimScratch[2])<=4096,
                    "CORE_PARTICLE_MOTION",component.id(),"Particle acceleration expression is outside [-4096, 4096]");
            double ax=this.presentation.motionDimScratch[0], ay=this.presentation.motionDimScratch[1], az=this.presentation.motionDimScratch[2];
            double wax=rightX*ax+upX*ay+forwardX*az, way=rightY*ax+upY*ay+forwardY*az, waz=rightZ*ax+upZ*ay+forwardZ*az;
            double eventX=x,eventY=y,eventZ=z,eventVx=wx,eventVy=wy,eventVz=wz;
            if(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL) {
                this.store.particleEventPositionScratch[0]=x;this.store.particleEventPositionScratch[1]=y;this.store.particleEventPositionScratch[2]=z;
                this.store.particleEventVelocityScratch[0]=wx;this.store.particleEventVelocityScratch[1]=wy;this.store.particleEventVelocityScratch[2]=wz;
                this.motion.particleWorldToLocal(this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch,true);
                x=this.store.particleEventPositionScratch[0];y=this.store.particleEventPositionScratch[1];z=this.store.particleEventPositionScratch[2];
                wx=this.store.particleEventVelocityScratch[0];wy=this.store.particleEventVelocityScratch[1];wz=this.store.particleEventVelocityScratch[2];
                this.store.particleEventPositionScratch[0]=wax;this.store.particleEventPositionScratch[1]=way;this.store.particleEventPositionScratch[2]=waz;
                Arrays.fill(this.store.particleEventVelocityScratch,0.0);
                this.motion.particleWorldToLocal(this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch,false);
                wax=this.store.particleEventPositionScratch[0];way=this.store.particleEventPositionScratch[1];waz=this.store.particleEventPositionScratch[2];
            }
            boolean splineFollow=motion.spline()!=null&&motion.spline().follow()!=null;
            double splineFraction=splineFollow?(motion.spline().surfaceDistribution()==SplineSurfaceDistribution.AREA
                    ?this.store.particleSplineMaterialScratch[0]:motion.spline().sampleFraction(spawnIndex,ux)):0;
            double splineAngle=splineFollow&&motion.spline().surfaceDistribution()==SplineSurfaceDistribution.AREA?this.store.particleSplineMaterialScratch[1]:uy;
            int slot = this.pool.reserveParticleSlot(componentIndex, birthEffect);
            if (slot < 0) { this.store.particleDroppedCount++; return; }
            // Preserve an expired particle's death and final trigger interval before replacing its state.
            if(this.store.particleEventQueue!=null&&this.store.particleSpawnIndices[slot]>=0&&!this.store.particleDeathReported[slot]
                    &&this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot]<=birthEffect+CorePhaseMachine.EPSILON)
                this.lifecycle.processParticleDeaths(birthEffect);
            this.lifecycle.processParticleKinematicSlot(component,simulation,slot,this.kinematicIntervalStart,birthEffect);
            if(this.store.particleEventQueue!=null)this.pool.removeParticleDeathDeadline(componentIndex,slot);
            this.pool.removeParticleSlotLookup(componentIndex,slot);
            this.store.particleSpawnIndices[slot]=spawnIndex; this.store.particlePhaseVisits[slot]=this.context.phaseState.phaseVisit; this.store.particleBirthTimes[slot]=birthEffect; this.store.particleLifetimes[slot]=lifetime;
            this.pool.insertParticleSlotLookup(componentIndex,slot);
            this.store.particleSnapshotSlotWords[slot>>>6]|=1L<<(slot&63);
            this.store.particleTrailSnapshotSlotWords[slot>>>6]&=~(1L<<(slot&63));
            this.store.particleTrailSamplingSlotWords[slot>>>6]&=~(1L<<(slot&63));
            this.store.particleSegmentStartTimes[slot]=birthEffect;
            this.store.particleIntegratedTimes[slot]=birthEffect;
            this.store.particleInitialRotations[slot]=initialRotation; this.store.particleAngularVelocities[slot]=angularVelocity;
            this.store.particleFlipbookOffsets[slot]=flipbookOffset;
            this.store.particleTrailHeads[slot]=0;this.store.particleTrailCounts[slot]=0;this.store.particleTrailNextSampleIndices[slot]=0;
            this.store.particleDeathReported[slot]=false;
            this.store.particleSpeedBelowReported[slot]=false;this.store.particleDistanceTravelled[slot]=0;
            this.store.particleX0[slot]=x; this.store.particleY0[slot]=y; this.store.particleZ0[slot]=z;
            this.store.particleVx0[slot]=wx; this.store.particleVy0[slot]=wy; this.store.particleVz0[slot]=wz;
            this.store.particleForceX[slot]=x;this.store.particleForceY[slot]=y;this.store.particleForceZ[slot]=z;
            this.store.particleForceVx[slot]=wx;this.store.particleForceVy[slot]=wy;this.store.particleForceVz[slot]=wz;
            if(motion.spline()!=null && motion.spline().follow()!=null) {
                this.store.particleSplineFractions[slot]=splineFraction;
                this.store.particleSplineAngles[slot]=splineAngle;this.store.particleSplineRadii[slot]=uz;
                this.motion.evaluateSplineFollowState(slot,birthEffect,this.store.splineFollowStateScratch);
                eventX=this.store.splineFollowStateScratch[0];eventY=this.store.splineFollowStateScratch[1];eventZ=this.store.splineFollowStateScratch[2];
                eventVx=this.store.splineFollowStateScratch[3];eventVy=this.store.splineFollowStateScratch[4];eventVz=this.store.splineFollowStateScratch[5];
            }
            this.store.particleAx[slot]=wax; this.store.particleAy[slot]=way; this.store.particleAz[slot]=waz;
            this.store.particleDrags[slot]=emitterDrag;
            if(simulation.overflowPolicy()==ParticleOverflowPolicy.DROP_NEWEST)
                this.pool.addParticleExpiry(componentIndex,slot);
            if(this.store.particleEventQueue!=null) {
                this.pool.addParticleDeathDeadline(componentIndex,slot);
                this.lifecycle.trackParticleKinematics(slot);
                var triggers=simulation.subEmitters();
                if(triggers.onDistanceStep()!=null||triggers.onSpeedBelow()!=null)
                    this.store.particleKinematicSlotWords[slot>>>6]|=1L<<(slot&63);
            }
            if(this.store.particleTrailMaxPoints[componentIndex]>0)
                this.store.particleTrailSamplingSlotWords[slot>>>6]|=1L<<(slot&63);
        this.lifecycle.enqueueParticleEvent(ParticleEventType.BIRTH,component.id(),motion.particleType(),simulation.subEmitters().onBirth(),spawnIndex,this.context.phaseState.phaseVisit,0,
                    birthEffect,0.0,lifetime,eventX,eventY,eventZ,eventVx,eventVy,eventVz,0,0,0);
        } finally { this.context.phaseState.phaseTime = savedPhase; this.context.phaseState.effectTime = savedEffect; }
    }

    void rebuildParticlePoolAllocationState() {
        if(this.store.particleEventQueue!=null) {
            this.store.ensureParticleDeathSchedule();this.store.ensureParticleKinematicSchedule();
        }
        Arrays.fill(this.store.particleKinematicSlotWords,0L);
        Arrays.fill(this.store.particleExpiryHeapSizes,0);
        Arrays.fill(this.store.particleFreeSlotWords,0L);
        Arrays.fill(this.store.particleSnapshotSlotWords,0L);
        Arrays.fill(this.store.particleTrailSnapshotSlotWords,0L);
        Arrays.fill(this.store.particleTrailSamplingSlotWords,0L);
        this.store.particleSlots.clear();
        Arrays.fill(this.store.particleDeathHeapSizes,0);
        Arrays.fill(this.store.particleDeathHeapPositions,-1);
        Arrays.fill(this.store.particleDeathDueWords,0L);
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            Component component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
            ParticleSimulationSpec simulation=component.emission().particleSimulation();
            if(simulation==null)continue;
            boolean dropNewest=simulation.overflowPolicy()==ParticleOverflowPolicy.DROP_NEWEST;
            for(int slot=start;slot<end;slot++) {
                boolean allocated=this.store.particleSpawnIndices[slot]>=0&&!this.pool.particleExpiredAt(slot,this.context.phaseState.effectTime);
                if(!allocated&&dropNewest)
                    this.store.particleFreeSlotWords[slot>>>6]|=1L<<(slot&63);
                if(this.pool.particleVisibleAt(slot,this.context.phaseState.effectTime))
                    this.store.particleSnapshotSlotWords[slot>>>6]|=1L<<(slot&63);
                if(this.store.particleTrailMaxPoints[componentIndex]>0&&this.store.particleTrailCounts[slot]>0)
                    this.store.particleTrailSnapshotSlotWords[slot>>>6]|=1L<<(slot&63);
                if(this.trails.particleTrailHasFutureSamples(slot,componentIndex))
                    this.store.particleTrailSamplingSlotWords[slot>>>6]|=1L<<(slot&63);
                if(allocated&&dropNewest)this.pool.addParticleExpiry(componentIndex,slot);
                if(this.store.particleEventQueue!=null&&this.store.particleSpawnIndices[slot]>=0&&!this.store.particleDeathReported[slot])
                    this.pool.addParticleDeathDeadline(componentIndex,slot);
                if(this.store.particleSpawnIndices[slot]>=0)this.pool.insertParticleSlotLookup(componentIndex,slot);
                if(this.store.particleEventQueue!=null)this.lifecycle.trackParticleKinematics(slot);
            }
        }
    }

    static double randomUnit(long seed, long spawnIndex, int channel) {
        long z=seed+0x9E3779B97F4A7C15L*(spawnIndex+1)+0xD1B54A32D192ED03L*(channel+1L);
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L; z=(z^(z>>>27))*0x94D049BB133111EBL; z^=z>>>31;
        return (z>>>11)*0x1.0p-53;
    }

    static long particleSeed(long authoredSeed,long instanceSeed) {
        if(instanceSeed==0L)return authoredSeed;
        long z=instanceSeed+0x9E3779B97F4A7C15L;
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L; z=(z^(z>>>27))*0x94D049BB133111EBL; z^=z>>>31;
        return authoredSeed^z;
    }
}
