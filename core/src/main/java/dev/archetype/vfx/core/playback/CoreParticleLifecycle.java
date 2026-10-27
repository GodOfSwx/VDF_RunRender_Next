package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

import static dev.archetype.vfx.core.playback.CoreParticleEvents.sortParticleEvents;

/** Particle event capture, collision updates, death and kinematic trigger ordering. */
final class CoreParticleLifecycle {
    private final CorePlaybackContext context;
    private final CoreParticleStore store;
    private final CoreParticlePool pool;
    private final CoreParticleMotion motion;
    private final CoreParticleTrails trails;

    CoreParticleLifecycle(CorePlaybackContext context, CoreParticleStore store, CoreParticlePool pool, CoreParticleMotion motion, CoreParticleTrails trails) {
        this.context=context; this.store=store; this.pool=pool; this.motion=motion; this.trails=trails;
    }

    ParticleEventBuffer newParticleEventBuffer() {
        var buffer=new ParticleEventBuffer(CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY);
        enableParticleEventCapture();
        return buffer;
    }

    ParticleEventBuffer newParticleEventBuffer(int capacity) {
        var buffer=new ParticleEventBuffer(capacity);
        enableParticleEventCapture();
        return buffer;
    }

    int pendingParticleEventCount() { return this.store.particleEventQueue==null?0:this.store.particleEventQueue.count; }

    void drainParticleEventsInto(ParticleEventBuffer out) {
        Objects.requireNonNull(out,"out");
        if(this.store.particleEventQueue==null) { out.count=0; out.droppedCount=0; out.effectTime=this.context.phaseState.effectTime; return; }
        processParticleDeaths(this.context.phaseState.effectTime);
        var queue=this.store.particleEventQueue;
        require(out.types.length>=queue.count,"CORE_BUFFER_SIZE","particleEvents","Insufficient event buffer capacity");
        out.count=queue.count; out.droppedCount=queue.droppedCount; out.effectTime=this.context.phaseState.effectTime;
        for(int i=0;i<queue.count;i++) {
            int source=(queue.head+i)%CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY;
            out.types[i]=queue.types[source]; out.componentIds[i]=queue.componentIds[source]; out.particleTypes[i]=queue.particleTypes[source]; out.subEmitterIds[i]=queue.subEmitterIds[source];
            out.spawnIndices[i]=queue.spawnIndices[source]; out.phaseVisits[i]=queue.phaseVisits[source]; out.generations[i]=queue.generations[source];
            out.effectTimes[i]=queue.effectTimes[source]; out.ages[i]=queue.ages[source]; out.lifetimes[i]=queue.lifetimes[source];
            out.x[i]=queue.x[source]; out.y[i]=queue.y[source]; out.z[i]=queue.z[source];
            out.velocityX[i]=queue.velocityX[source]; out.velocityY[i]=queue.velocityY[source]; out.velocityZ[i]=queue.velocityZ[source];
            out.normalX[i]=queue.normalX[source]; out.normalY[i]=queue.normalY[source]; out.normalZ[i]=queue.normalZ[source];
        }
        sortParticleEvents(out);
        for(int i=0;i<queue.count;i++) {
            int slot=(queue.head+i)%CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY;
            queue.types[slot]=null; queue.componentIds[slot]=null; queue.particleTypes[slot]=null; queue.subEmitterIds[slot]=null;
        }
        queue.head=(queue.head+queue.count)%CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY; queue.count=0;
    }

    void reportParticleCollision(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 hitPosition,Vec3 normal) {
        reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,this.context.phaseState.effectTime,hitPosition,normal);
    }

    void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                         Vec3 hitPosition,Vec3 normal) {
        Objects.requireNonNull(hitPosition,"hitPosition");
        if(normal!=null) reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,
                hitPosition.x(),hitPosition.y(),hitPosition.z(),normal.x(),normal.y(),normal.z());
        else reportParticleCollisionAt(componentId,spawnIndex,particlePhaseVisit,collisionEffectTime,
                hitPosition.x(),hitPosition.y(),hitPosition.z(),0,0,0);
    }

    void reportParticleCollisionAt(String componentId,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,
                                   double hitX,double hitY,double hitZ,double normalX,double normalY,double normalZ) {
        require(Double.isFinite(hitX)&&Double.isFinite(hitY)&&Double.isFinite(hitZ),"CORE_PARTICLE_COLLISION_RANGE",componentId,
                "Collision position must be finite");
        require(Double.isFinite(normalX)&&Double.isFinite(normalY)&&Double.isFinite(normalZ),"CORE_PARTICLE_COLLISION_RANGE",componentId,
                "Collision normal must be finite");
        require(Double.isFinite(collisionEffectTime)&&collisionEffectTime>=0.0&&collisionEffectTime<=this.context.phaseState.effectTime+CorePhaseMachine.EPSILON,
                "CORE_PARTICLE_COLLISION_TIME",componentId,"Collision time must be finite and no later than the current effect time");
        collisionEffectTime=Math.min(collisionEffectTime,this.context.phaseState.effectTime);
        Integer componentIndex=this.context.componentIndices.get(componentId);
        require(componentIndex!=null,"CORE_COMPONENT_UNKNOWN",componentId,"Unknown particle component");
        Component component=this.context.definition.components().get(componentId);
        require(component.emission().particleSimulation()!=null,"CORE_PARTICLE_EVENT","collision","Component has no per-particle simulation");
        int found=this.pool.findParticleSlotForCollision(componentIndex,spawnIndex,particlePhaseVisit,collisionEffectTime);
        require(found>=0,"CORE_PARTICLE_UNKNOWN",componentId,"Particle is no longer live in this instance");
        require(collisionEffectTime+CorePhaseMachine.EPSILON>=this.store.particleSegmentStartTimes[found],"CORE_PARTICLE_COLLISION_ORDER",componentId,
                "Particle collisions must be reported in chronological order");
        var response=component.emission().particleSimulation().collisionResponse();
        double nx=0.0,ny=0.0,nz=0.0;
        if(response.enabled()) {
            double normalLength=Math.hypot(Math.hypot(normalX,normalY),normalZ);
            require(Double.isFinite(normalLength)&&normalLength>=1e-12,"CORE_PARTICLE_COLLISION_NORMAL",componentId,
                    "A nonzero collision normal is required for the configured response");
            nx=normalX/normalLength; ny=normalY/normalLength; nz=normalZ/normalLength;
        }
        double age=Math.max(0.0,collisionEffectTime-this.store.particleBirthTimes[found]);
        this.motion.evaluateParticleStateAt(found,collisionEffectTime,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
        boolean applyResponse=false;
        double incomingVx=this.store.particleEventVelocityScratch[0],incomingVy=this.store.particleEventVelocityScratch[1],incomingVz=this.store.particleEventVelocityScratch[2];
        double responseVx=incomingVx,responseVy=incomingVy,responseVz=incomingVz;
        if(response.enabled()) {
            double incomingNormal=this.store.particleEventVelocityScratch[0]*nx+this.store.particleEventVelocityScratch[1]*ny+this.store.particleEventVelocityScratch[2]*nz;
            require(Double.isFinite(incomingNormal),"CORE_PARTICLE_COLLISION_RANGE",componentId,"Collision velocity is outside the supported range");
            if(incomingNormal<0.0) {
                double tangentScale=1.0-response.friction();
                double normalVelocity=response.mode()==ParticleCollisionMode.BOUNCE?-response.restitution()*incomingNormal:0.0;
                double tangentX=(this.store.particleEventVelocityScratch[0]-incomingNormal*nx)*tangentScale;
                double tangentY=(this.store.particleEventVelocityScratch[1]-incomingNormal*ny)*tangentScale;
                double tangentZ=(this.store.particleEventVelocityScratch[2]-incomingNormal*nz)*tangentScale;
                responseVx=tangentX+normalVelocity*nx;
                responseVy=tangentY+normalVelocity*ny;
                responseVz=tangentZ+normalVelocity*nz;
                var fluid=this.motion.fluid.spec(componentIndex);
                if(fluid!=null&&fluid.impactSplash()!=null) {
                    long randomSeed=CoreParticlePlayback.particleSeed(component.emission().motion().seed(),this.store.particleRandomSeed);
                    FluidImpactSplash.apply(incomingVx,incomingVy,incomingVz,responseVx,responseVy,responseVz,
                            nx,ny,nz,fluid.impactSplash(),randomSeed,spawnIndex,particlePhaseVisit,
                            this.store.particleEventPositionScratch);
                    responseVx=this.store.particleEventPositionScratch[0];
                    responseVy=this.store.particleEventPositionScratch[1];
                    responseVz=this.store.particleEventPositionScratch[2];
                }
                require(Double.isFinite(responseVx)&&Double.isFinite(responseVy)&&Double.isFinite(responseVz),
                        "CORE_PARTICLE_COLLISION_RANGE",componentId,"Collision response produced non-finite velocity");
                applyResponse=true;
            }
        }
        enableParticleEventCapture();
        if(applyResponse) {
            if(this.store.particleTrailMaxPoints[componentIndex]>0) {
                this.trails.sampleParticleTrailThrough(found,componentIndex,collisionEffectTime);
                this.trails.truncateParticleTrailAfter(found,componentIndex,collisionEffectTime);
            }
            double stateX=hitX,stateY=hitY,stateZ=hitZ;
            double stateVx=responseVx,stateVy=responseVy,stateVz=responseVz;
            if(component.emission().particleSimulation().simulationSpace()==ParticleSimulationSpace.LOCAL) {
                this.store.particleEventPositionScratch[0]=stateX;this.store.particleEventPositionScratch[1]=stateY;this.store.particleEventPositionScratch[2]=stateZ;
                this.store.particleEventVelocityScratch[0]=stateVx;this.store.particleEventVelocityScratch[1]=stateVy;this.store.particleEventVelocityScratch[2]=stateVz;
                this.motion.particleWorldToLocal(this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch,true);
                stateX=this.store.particleEventPositionScratch[0];stateY=this.store.particleEventPositionScratch[1];stateZ=this.store.particleEventPositionScratch[2];
                stateVx=this.store.particleEventVelocityScratch[0];stateVy=this.store.particleEventVelocityScratch[1];stateVz=this.store.particleEventVelocityScratch[2];
            }
            boolean continuedFluid=this.motion.fluid.isFluidComponent(componentIndex)
                    &&this.motion.fluid.continueAfterCollision(found,collisionEffectTime,stateX,stateY,stateZ,stateVx,stateVy,stateVz);
            // Collision reports apply an instantaneous impulse, not indefinite surface support.
            // Preserve authored acceleration so released particles fall again; the adapter renews contacts.
            this.store.particleX0[found]=stateX; this.store.particleY0[found]=stateY; this.store.particleZ0[found]=stateZ;
            this.store.particleVx0[found]=stateVx; this.store.particleVy0[found]=stateVy; this.store.particleVz0[found]=stateVz;
            if(!continuedFluid) {
                this.store.particleForceX[found]=stateX;this.store.particleForceY[found]=stateY;this.store.particleForceZ[found]=stateZ;
                this.store.particleForceVx[found]=stateVx;this.store.particleForceVy[found]=stateVy;this.store.particleForceVz[found]=stateVz;
                this.store.particleIntegratedTimes[found]=collisionEffectTime;
            }
            this.store.particleSegmentStartTimes[found]=collisionEffectTime;
            if(this.store.particleTrailMaxPoints[componentIndex]>0) {
                this.trails.appendParticleTrailPoint(found,componentIndex,collisionEffectTime,hitX,hitY,hitZ);
                this.store.particleTrailNextSampleIndices[found]=this.trails.nextParticleTrailSampleAfter(found,componentIndex,collisionEffectTime);
                this.trails.sampleParticleTrailThrough(found,componentIndex,this.context.phaseState.effectTime);
            }
        }
        enqueueParticleEvent(ParticleEventType.COLLISION,componentId,component.emission().motion().particleType(),
                component.emission().particleSimulation().subEmitters().onCollision(),spawnIndex,
                this.store.particlePhaseVisits[found],0,collisionEffectTime,age,this.store.particleLifetimes[found],hitX,hitY,hitZ,
                incomingVx,incomingVy,incomingVz,
                normalX,normalY,normalZ);
    }

    void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,Vec3 planePoint,Vec3 normal) {
        Objects.requireNonNull(planePoint,"planePoint");Objects.requireNonNull(normal,"normal");
        constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planePoint.x(),planePoint.y(),planePoint.z(),normal.x(),normal.y(),normal.z());
    }

    void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,
                                  double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ,false);
    }

    void correctParticlePenetration(String componentId,long spawnIndex,long particlePhaseVisit,
                                    double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ) {
        constrainParticleContact(componentId,spawnIndex,particlePhaseVisit,planeX,planeY,planeZ,normalX,normalY,normalZ,true);
    }

    private void constrainParticleContact(String componentId,long spawnIndex,long particlePhaseVisit,
                                          double planeX,double planeY,double planeZ,double normalX,double normalY,double normalZ,
                                          boolean allowBounce) {
        double length=Math.hypot(Math.hypot(normalX,normalY),normalZ);
        require(Double.isFinite(length)&&length>=1e-12,"CORE_PARTICLE_COLLISION_NORMAL",componentId,"A nonzero support normal is required");
        require(Double.isFinite(planeX)&&Double.isFinite(planeY)&&Double.isFinite(planeZ)
                        &&Double.isFinite(normalX)&&Double.isFinite(normalY)&&Double.isFinite(normalZ),
                "CORE_PARTICLE_COLLISION_RANGE",componentId,"Support plane must be finite");
        Integer componentIndex=this.context.componentIndices.get(componentId);
        require(componentIndex!=null,"CORE_COMPONENT_UNKNOWN",componentId,"Unknown particle component");
        var simulation=this.context.definition.components().get(componentId).emission().particleSimulation();
        require(simulation!=null&&(simulation.collisionResponse().mode()==ParticleCollisionMode.SLIDE
                        ||allowBounce&&simulation.collisionResponse().mode()==ParticleCollisionMode.BOUNCE),
                "CORE_PARTICLE_COLLISION_RESPONSE",componentId,allowBounce
                        ?"Contact correction requires SLIDE or BOUNCE response":"Support correction requires SLIDE response");
        double time=this.context.phaseState.effectTime;
        int slot=this.pool.findParticleSlotForCollision(componentIndex,spawnIndex,particlePhaseVisit,time);
        require(slot>=0,"CORE_PARTICLE_UNKNOWN",componentId,"Particle is no longer live in this instance");
        double nx=normalX/length,ny=normalY/length,nz=normalZ/length;
        this.motion.evaluateParticleStateAt(slot,time,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
        double x=this.store.particleEventPositionScratch[0],y=this.store.particleEventPositionScratch[1],z=this.store.particleEventPositionScratch[2];
        double vx=this.store.particleEventVelocityScratch[0],vy=this.store.particleEventVelocityScratch[1],vz=this.store.particleEventVelocityScratch[2];
        double distance=(x-planeX)*nx+(y-planeY)*ny+(z-planeZ)*nz;
        if(distance>CorePhaseMachine.EPSILON)return;
        x-=distance*nx;y-=distance*ny;z-=distance*nz;
        double inward=Math.min(0,vx*nx+vy*ny+vz*nz);
        vx-=inward*nx;vy-=inward*ny;vz-=inward*nz;
        if(this.store.particleTrailMaxPoints[componentIndex]>0) {
            this.trails.sampleParticleTrailThrough(slot,componentIndex,time);
            int maxPoints=this.store.particleTrailMaxPoints[componentIndex],count=this.store.particleTrailCounts[slot];
            int base=this.trails.trailParticleBase(componentIndex,slot),oldest=count==maxPoints?this.store.particleTrailHeads[slot]:0;
            double contactStart=this.store.particleSegmentStartTimes[slot];
            for(int point=0;point<count;point++) {
                int index=base+(oldest+point)%maxPoints;
                if(this.store.particleTrailTimes[index]+CorePhaseMachine.EPSILON<contactStart)continue;
                double d=(this.store.particleTrailX[index]-planeX)*nx+(this.store.particleTrailY[index]-planeY)*ny+(this.store.particleTrailZ[index]-planeZ)*nz;
                if(d<0) {
                    this.store.particleTrailX[index]-=d*nx;this.store.particleTrailY[index]-=d*ny;this.store.particleTrailZ[index]-=d*nz;
                }
            }
            this.trails.appendParticleTrailPoint(slot,componentIndex,time,x,y,z);
        }
        this.store.particleEventPositionScratch[0]=x;this.store.particleEventPositionScratch[1]=y;this.store.particleEventPositionScratch[2]=z;
        this.store.particleEventVelocityScratch[0]=vx;this.store.particleEventVelocityScratch[1]=vy;this.store.particleEventVelocityScratch[2]=vz;
        if(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL)
            this.motion.particleWorldToLocal(this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch,true);
        this.store.particleX0[slot]=this.store.particleForceX[slot]=this.store.particleEventPositionScratch[0];
        this.store.particleY0[slot]=this.store.particleForceY[slot]=this.store.particleEventPositionScratch[1];
        this.store.particleZ0[slot]=this.store.particleForceZ[slot]=this.store.particleEventPositionScratch[2];
        this.store.particleVx0[slot]=this.store.particleForceVx[slot]=this.store.particleEventVelocityScratch[0];
        this.store.particleVy0[slot]=this.store.particleForceVy[slot]=this.store.particleEventVelocityScratch[1];
        this.store.particleVz0[slot]=this.store.particleForceVz[slot]=this.store.particleEventVelocityScratch[2];
        this.store.particleSegmentStartTimes[slot]=time;this.store.particleIntegratedTimes[slot]=time;
    }

    void enableParticleEventCapture() {
        if(this.store.particleEventQueue!=null)return;
        this.store.ensureParticleDeathSchedule();
        this.store.particleEventQueue=new ParticleEventQueue();
        this.store.ensureParticleKinematicSchedule();
        for(int slot=0;slot<this.store.particleSpawnIndices.length;slot++)trackParticleKinematics(slot);
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            for(int slot=start;slot<end;slot++) {
                if(this.store.particleSpawnIndices[slot]<0||this.store.particleDeathReported[slot])continue;
                if(this.context.phaseState.effectTime-this.store.particleBirthTimes[slot]>=this.store.particleLifetimes[slot])this.store.particleDeathReported[slot]=true;
                else this.pool.addParticleDeathDeadline(componentIndex,slot);
            }
        }
    }

    void trackParticleKinematics(int slot) {
        if(this.store.particleEventQueue==null||this.store.particleSpawnIndices[slot]<0)return;
        this.store.ensureParticleKinematicSchedule();
        long bit=1L<<(slot&63);
        var simulation=this.context.definition.components().get(this.store.particleComponentIds[this.store.particleComponentIndexBySlot[slot]]).emission().particleSimulation();
        var triggers=simulation.subEmitters();
        boolean needed=triggers.onDistanceStep()!=null||triggers.onSpeedBelow()!=null&&!this.store.particleSpeedBelowReported[slot];
        if(needed&&this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot]+CorePhaseMachine.EPSILON>=this.context.phaseState.effectTime)
            this.store.particleKinematicSlotWords[slot>>>6]|=bit;
        else this.store.particleKinematicSlotWords[slot>>>6]&=~bit;
    }

    void enqueueParticleEvent(ParticleEventType type,String componentId,String particleType,String subEmitterId,long spawnIndex,
                                     long particlePhaseVisit,int generation,double eventTime,double age,double lifetime,
                                     double x,double y,double z,double vx,double vy,double vz,double nx,double ny,double nz) {
        var queue=this.store.particleEventQueue;
        if(queue==null)return;
        if(queue.count==CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY) { queue.droppedCount++; return; }
        int slot=(queue.head+queue.count)%CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY;
        queue.types[slot]=type; queue.componentIds[slot]=componentId; queue.particleTypes[slot]=particleType; queue.subEmitterIds[slot]=subEmitterId;
        queue.spawnIndices[slot]=spawnIndex; queue.phaseVisits[slot]=particlePhaseVisit; queue.generations[slot]=generation;
        queue.effectTimes[slot]=eventTime; queue.ages[slot]=age; queue.lifetimes[slot]=lifetime;
        queue.x[slot]=x; queue.y[slot]=y; queue.z[slot]=z;
        queue.velocityX[slot]=vx; queue.velocityY[slot]=vy; queue.velocityZ[slot]=vz;
        queue.normalX[slot]=nx; queue.normalY[slot]=ny; queue.normalZ[slot]=nz;
        queue.count++;
    }

    void processParticleDeaths(double throughEffectTime) {
        if(this.store.particleEventQueue==null)return;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end||this.store.particleDeathHeapSizes[componentIndex]==0)continue;
            int heapBase=start;
            boolean hasDue=false;
            while(this.store.particleDeathHeapSizes[componentIndex]>0) {
                int slot=this.store.particleDeathHeapSlots[heapBase];
                double deathTime=this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot];
                if(deathTime>throughEffectTime+CorePhaseMachine.EPSILON)break;
                this.pool.removeParticleDeathDeadlineAt(componentIndex,heapBase);
                this.store.particleDeathDueWords[slot>>>6]|=1L<<(slot&63);
                hasDue=true;
            }
            if(!hasDue)continue;
            String componentId=this.store.particleComponentIds[componentIndex];
            String particleType=this.context.definition.components().get(componentId).emission().motion().particleType();
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long due=this.store.particleDeathDueWords[word];
                if(word==firstWord)due&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)due&=(1L<<(end&63))-1L;
                while(due!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(due);
                    long bit=1L<<(slot&63);
                    due&=due-1;
                    this.store.particleDeathDueWords[word]&=~bit;
                    this.store.particleDeathReported[slot]=true;
                    long spawnIndex=this.store.particleSpawnIndices[slot];
                    double lifetime=this.store.particleLifetimes[slot],deathTime=this.store.particleBirthTimes[slot]+lifetime;
                    this.motion.evaluateParticleStateAt(slot,deathTime,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
                    var simulation=this.context.definition.components().get(componentId).emission().particleSimulation();
                    enqueueParticleEvent(ParticleEventType.DEATH,componentId,particleType,simulation.subEmitters().onDeath(),spawnIndex,this.store.particlePhaseVisits[slot],0,
                            deathTime,lifetime,lifetime,this.store.particleEventPositionScratch[0],this.store.particleEventPositionScratch[1],this.store.particleEventPositionScratch[2],
                            this.store.particleEventVelocityScratch[0],this.store.particleEventVelocityScratch[1],this.store.particleEventVelocityScratch[2],0,0,0);
                }
            }
        }
    }

    void processParticleKinematicEvents(double fromEffectTime,double toEffectTime) {
        if(this.store.particleEventQueue==null||!(toEffectTime>fromEffectTime))return;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int capacity=this.store.particlePoolCapacities[componentIndex];
            if(capacity==0)continue;
            String componentId=this.store.particleComponentIds[componentIndex];
            Component component=this.context.definition.components().get(componentId);
            ParticleSimulationSpec simulation=component.emission().particleSimulation();
            if(simulation==null)continue;
            ParticleSubEmitters triggers=simulation.subEmitters();
            if(triggers.onSpeedBelow()==null&&triggers.onDistanceStep()==null)continue;
            int begin=this.store.particlePoolOffsets[componentIndex],end=begin+capacity;
            int firstWord=begin>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleKinematicSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(begin&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    candidates&=candidates-1;
                    processParticleKinematicSlot(component,simulation,slot,fromEffectTime,toEffectTime);
                }
            }
        }
    }
    void processParticleKinematicSlot(Component component,ParticleSimulationSpec simulation,int slot,double fromEffectTime,double toEffectTime) {
        if(this.store.particleEventQueue==null||this.store.particleKinematicSlotWords.length==0)return;
        int word=slot>>>6;long bit=1L<<(slot&63);
        if((this.store.particleKinematicSlotWords[word]&bit)==0)return;
        String componentId=component.id();ParticleSubEmitters triggers=simulation.subEmitters();
        if(this.store.particleSpawnIndices[slot]<0) {this.store.particleKinematicSlotWords[word]&=~bit;return;}
        double birth=this.store.particleBirthTimes[slot],start=Math.max(fromEffectTime,birth);
        double stop=Math.min(toEffectTime,birth+this.store.particleLifetimes[slot]);
        if(stop+CorePhaseMachine.EPSILON<start) {this.store.particleKinematicSlotWords[word]&=~bit;return;}
        double span=Math.max(0.0,stop-start);
        boolean trackDistance=triggers.onDistanceStep()!=null;
        boolean trackSpeed=triggers.onSpeedBelow()!=null&&!this.store.particleSpeedBelowReported[slot];
        if(!trackDistance&&!trackSpeed) {this.store.particleKinematicSlotWords[word]&=~bit;return;}
        this.motion.beginParticleSampling(slot);
        try {
            this.store.particleTriggerTimes[0]=start;
            if(trackDistance)this.store.particleTriggerDistances[0]=0;
            this.motion.evaluateParticleStateAt(slot,start,simulation,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
            if(trackDistance||trackSpeed)System.arraycopy(this.store.particleEventPositionScratch,0,this.store.particleTriggerPositions,0,3);
            if(trackSpeed)System.arraycopy(this.store.particleEventVelocityScratch,0,this.store.particleTriggerVelocities,0,3);
            double previousX=trackDistance?this.store.particleEventPositionScratch[0]:0;
            double previousY=trackDistance?this.store.particleEventPositionScratch[1]:0;
            double previousZ=trackDistance?this.store.particleEventPositionScratch[2]:0;
            double distance=0;
            for(int sample=1;sample<=CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES;sample++) {
                double at=start+span*((double)sample/CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES);
                this.store.particleTriggerTimes[sample]=at;
                this.motion.evaluateParticleStateAt(slot,at,simulation,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
                int position=sample*3;
                if(trackDistance||trackSpeed) {
                    this.store.particleTriggerPositions[position]=this.store.particleEventPositionScratch[0];
                    this.store.particleTriggerPositions[position+1]=this.store.particleEventPositionScratch[1];
                    this.store.particleTriggerPositions[position+2]=this.store.particleEventPositionScratch[2];
                    if(trackDistance) {
                        double dx=this.store.particleEventPositionScratch[0]-previousX,dy=this.store.particleEventPositionScratch[1]-previousY,dz=this.store.particleEventPositionScratch[2]-previousZ;
                        distance+=Math.hypot(Math.hypot(dx,dy),dz);this.store.particleTriggerDistances[sample]=distance;
                        previousX=this.store.particleEventPositionScratch[0];previousY=this.store.particleEventPositionScratch[1];previousZ=this.store.particleEventPositionScratch[2];
                    }
                }
                if(trackSpeed)System.arraycopy(this.store.particleEventVelocityScratch,0,this.store.particleTriggerVelocities,position,3);
            }
            if(trackDistance&&distance>0) {
                double step=triggers.distanceStep(),total=this.store.particleDistanceTravelled[slot]+distance;
                long first=(long)Math.floor(this.store.particleDistanceTravelled[slot]/step+CorePhaseMachine.EPSILON)+1;
                long last=(long)Math.floor(total/step+CorePhaseMachine.EPSILON);
                if(last>=first) {
                    long keptFirst=Math.max(first,last-CoreParticlePlayback.MAX_DISTANCE_EVENTS_PER_PARTICLE_ADVANCE+1L);
                    if(keptFirst>first)this.store.particleEventQueue.droppedCount+=keptFirst-first;
                    for(long ordinal=keptFirst;ordinal<=last;ordinal++) {
                        double targetDistance=ordinal*step-this.store.particleDistanceTravelled[slot];
                        int sample=1;
                        while(sample<CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES&&this.store.particleTriggerDistances[sample]<targetDistance)sample++;
                        double segmentDistance=this.store.particleTriggerDistances[sample]-this.store.particleTriggerDistances[sample-1];
                        double fraction=segmentDistance>0?(targetDistance-this.store.particleTriggerDistances[sample-1])/segmentDistance:0;
                        fraction=Math.clamp(fraction,0,1);
                        double eventTime=this.store.particleTriggerTimes[sample-1]
                                +(this.store.particleTriggerTimes[sample]-this.store.particleTriggerTimes[sample-1])*fraction;
                        int a=(sample-1)*3,b=sample*3;
                        double x=this.store.particleTriggerPositions[a]+(this.store.particleTriggerPositions[b]-this.store.particleTriggerPositions[a])*fraction;
                        double y=this.store.particleTriggerPositions[a+1]+(this.store.particleTriggerPositions[b+1]-this.store.particleTriggerPositions[a+1])*fraction;
                        double z=this.store.particleTriggerPositions[a+2]+(this.store.particleTriggerPositions[b+2]-this.store.particleTriggerPositions[a+2])*fraction;
                        this.motion.evaluateParticleStateAt(slot,eventTime,simulation,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
                        enqueueParticleEvent(ParticleEventType.DISTANCE_STEP,componentId,component.emission().motion().particleType(),
                                triggers.onDistanceStep(),this.store.particleSpawnIndices[slot],this.store.particlePhaseVisits[slot],0,eventTime,
                                Math.max(0,eventTime-birth),this.store.particleLifetimes[slot],x,y,z,
                                this.store.particleEventVelocityScratch[0],this.store.particleEventVelocityScratch[1],this.store.particleEventVelocityScratch[2],0,0,0);
                    }
                }
                this.store.particleDistanceTravelled[slot]=total;
            }
            if(trackSpeed) {
                double threshold=triggers.speedBelowThreshold(),thresholdSquared=threshold*threshold;
                double foundTime=Double.NaN;
                double previousTime=start;
                for(int sample=0;sample<=CoreParticlePlayback.PARTICLE_TRIGGER_DISTANCE_SAMPLES;sample++) {
                    double sampleTime=this.store.particleTriggerTimes[sample];
                    int velocity=sample*3;
                    double vx=this.store.particleTriggerVelocities[velocity],vy=this.store.particleTriggerVelocities[velocity+1],vz=this.store.particleTriggerVelocities[velocity+2];
                    double speedSquared=vx*vx+vy*vy+vz*vz;
                    if(speedSquared<thresholdSquared) {
                        System.arraycopy(this.store.particleTriggerPositions,velocity,this.store.particleSpeedBelowStateScratch,0,3);
                        System.arraycopy(this.store.particleTriggerVelocities,velocity,this.store.particleSpeedBelowStateScratch,3,3);
                        if(sample==0)foundTime=start;
                        else {
                            double low=previousTime,high=sampleTime;
                            for(int iteration=0;iteration<24;iteration++) {
                                double middle=(low+high)*0.5;
                                this.motion.evaluateParticleStateAt(slot,middle,simulation,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
                                double rootVx=this.store.particleEventVelocityScratch[0],rootVy=this.store.particleEventVelocityScratch[1],rootVz=this.store.particleEventVelocityScratch[2];
                                if(rootVx*rootVx+rootVy*rootVy+rootVz*rootVz<thresholdSquared) {
                                    high=middle;
                                    System.arraycopy(this.store.particleEventPositionScratch,0,this.store.particleSpeedBelowStateScratch,0,3);
                                    System.arraycopy(this.store.particleEventVelocityScratch,0,this.store.particleSpeedBelowStateScratch,3,3);
                                } else low=middle;
                            }
                            foundTime=high;
                        }
                        break;
                    }
                    previousTime=sampleTime;
                }
                if(Double.isFinite(foundTime)) {
                    this.store.particleSpeedBelowReported[slot]=true;
                    System.arraycopy(this.store.particleSpeedBelowStateScratch,0,this.store.particleEventPositionScratch,0,3);
                    System.arraycopy(this.store.particleSpeedBelowStateScratch,3,this.store.particleEventVelocityScratch,0,3);
                    enqueueParticleEvent(ParticleEventType.SPEED_BELOW,componentId,component.emission().motion().particleType(),
                            triggers.onSpeedBelow(),this.store.particleSpawnIndices[slot],this.store.particlePhaseVisits[slot],0,foundTime,
                            Math.max(0,foundTime-birth),this.store.particleLifetimes[slot],this.store.particleEventPositionScratch[0],this.store.particleEventPositionScratch[1],this.store.particleEventPositionScratch[2],
                            this.store.particleEventVelocityScratch[0],this.store.particleEventVelocityScratch[1],this.store.particleEventVelocityScratch[2],0,0,0);
                }
            }
        } finally { this.motion.endParticleSampling(); }
        if(toEffectTime>=birth+this.store.particleLifetimes[slot]||!trackDistance&&this.store.particleSpeedBelowReported[slot])
            this.store.particleKinematicSlotWords[word]&=~bit;
    }

}
