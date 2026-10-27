package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Analytic and force-field motion, local/world transforms and spline following. */
final class CoreParticleMotion {
    private final double[] forceSampleState=new double[6];
    private int forceSampleSlot=-1;
    private double forceSampleTime;
    private boolean forceSampleValid;

    void beginParticleSampling(int slot) { forceSampleSlot=slot;forceSampleValid=false; }
    void endParticleSampling() { forceSampleSlot=-1;forceSampleValid=false; }

    private final CorePlaybackContext context;
    private final CoreParticleStore store;
    private final CoreParticlePool pool;
    private final CoreComponentTiming timing;
    private final CorePresentationEvaluator presentation;
    final CoreFluidSimulation fluid;

    CoreParticleMotion(CorePlaybackContext context, CoreParticleStore store, CoreParticlePool pool, CoreComponentTiming timing, CorePresentationEvaluator presentation) {
        this.context=context; this.store=store; this.pool=pool; this.timing=timing; this.presentation=presentation;
        this.fluid=new CoreFluidSimulation(context,store);
    }

    void evaluateParticleAxes(int slot,double atEffectTime,ParticleSimulationSpec simulation,boolean followsSpline,ParticleFrameData out,int index) {
        if(followsSpline) {
            evaluateSplineFollowState(slot,atEffectTime,this.store.splineFollowStateScratch);
            out.x[index]=this.store.splineFollowStateScratch[0];out.y[index]=this.store.splineFollowStateScratch[1];out.z[index]=this.store.splineFollowStateScratch[2];
            out.velocityX[index]=this.store.splineFollowStateScratch[3];out.velocityY[index]=this.store.splineFollowStateScratch[4];out.velocityZ[index]=this.store.splineFollowStateScratch[5];return;
        }
        if(!fluid.isFluidComponent(store.particleComponentIndexBySlot[slot]) && simulation.forceFields().isEmpty() && simulation.simulationSpace()==ParticleSimulationSpace.WORLD) {
            double age=Math.max(0.0,atEffectTime-this.store.particleSegmentStartTimes[slot]);
            double drag=this.store.particleDrags[slot];
            if(drag<1e-8) {
                out.x[index]=this.store.particleX0[slot]+this.store.particleVx0[slot]*age+0.5*this.store.particleAx[slot]*age*age;
                out.y[index]=this.store.particleY0[slot]+this.store.particleVy0[slot]*age+0.5*this.store.particleAy[slot]*age*age;
                out.z[index]=this.store.particleZ0[slot]+this.store.particleVz0[slot]*age+0.5*this.store.particleAz[slot]*age*age;
                out.velocityX[index]=this.store.particleVx0[slot]+this.store.particleAx[slot]*age;
                out.velocityY[index]=this.store.particleVy0[slot]+this.store.particleAy[slot]*age;
                out.velocityZ[index]=this.store.particleVz0[slot]+this.store.particleAz[slot]*age;
            } else {
                double decay=Math.exp(-drag*age),oneMinus=1.0-decay,velocityIntegral=oneMinus/drag;
                double accelerationIntegral=age/drag-oneMinus/(drag*drag);
                out.x[index]=this.store.particleX0[slot]+this.store.particleVx0[slot]*velocityIntegral+this.store.particleAx[slot]*accelerationIntegral;
                out.y[index]=this.store.particleY0[slot]+this.store.particleVy0[slot]*velocityIntegral+this.store.particleAy[slot]*accelerationIntegral;
                out.z[index]=this.store.particleZ0[slot]+this.store.particleVz0[slot]*velocityIntegral+this.store.particleAz[slot]*accelerationIntegral;
                out.velocityX[index]=this.store.particleVx0[slot]*decay+this.store.particleAx[slot]*velocityIntegral;
                out.velocityY[index]=this.store.particleVy0[slot]*decay+this.store.particleAy[slot]*velocityIntegral;
                out.velocityZ[index]=this.store.particleVz0[slot]*decay+this.store.particleAz[slot]*velocityIntegral;
            }
            return;
        }
        evaluateParticleStateAt(slot,atEffectTime,simulation,followsSpline,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
        out.x[index]=this.store.particleEventPositionScratch[0]; out.y[index]=this.store.particleEventPositionScratch[1]; out.z[index]=this.store.particleEventPositionScratch[2];
        out.velocityX[index]=this.store.particleEventVelocityScratch[0]; out.velocityY[index]=this.store.particleEventVelocityScratch[1]; out.velocityZ[index]=this.store.particleEventVelocityScratch[2];
    }

    void evaluateParticleStateAt(int slot,double atEffectTime,double[] position,double[] velocity) {
        Component component=this.context.definition.components().get(this.store.particleComponentIds[this.store.particleComponentIndexBySlot[slot]]);
        evaluateParticleStateAt(slot,atEffectTime,component.emission().particleSimulation(),followsSpline(component),position,velocity);
    }

    void evaluateParticleStateAt(int slot,double atEffectTime,ParticleSimulationSpec simulation,double[] position,double[] velocity) {
        evaluateParticleStateAt(slot,atEffectTime,simulation,particleFollowsSpline(slot),position,velocity);
    }

    void evaluateParticleStateAt(int slot,double atEffectTime,ParticleSimulationSpec simulation,boolean followsSpline,double[] position,double[] velocity) {
        if(fluid.isFluidComponent(store.particleComponentIndexBySlot[slot])) {
            fluid.sample(slot,atEffectTime,position,velocity);
            if(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL)particleStateToWorld(position,velocity);
            return;
        }
        if(followsSpline) {
            evaluateSplineFollowState(slot,atEffectTime,this.store.splineFollowStateScratch);
            System.arraycopy(this.store.splineFollowStateScratch,0,position,0,3);System.arraycopy(this.store.splineFollowStateScratch,3,velocity,0,3);return;
        }
        if(simulation.forceFields().isEmpty()) {
            double age=Math.max(0.0,atEffectTime-this.store.particleSegmentStartTimes[slot]);
            // Drag and age are shared across all three axes; preserve each axis's arithmetic order.
            double drag=this.store.particleDrags[slot];
            if(drag<1e-8) {
                position[0]=this.store.particleX0[slot]+this.store.particleVx0[slot]*age+0.5*this.store.particleAx[slot]*age*age;
                position[1]=this.store.particleY0[slot]+this.store.particleVy0[slot]*age+0.5*this.store.particleAy[slot]*age*age;
                position[2]=this.store.particleZ0[slot]+this.store.particleVz0[slot]*age+0.5*this.store.particleAz[slot]*age*age;
                velocity[0]=this.store.particleVx0[slot]+this.store.particleAx[slot]*age;
                velocity[1]=this.store.particleVy0[slot]+this.store.particleAy[slot]*age;
                velocity[2]=this.store.particleVz0[slot]+this.store.particleAz[slot]*age;
            } else {
                double decay=Math.exp(-drag*age),oneMinus=1.0-decay,velocityIntegral=oneMinus/drag;
                double accelerationIntegral=age/drag-oneMinus/(drag*drag);
                position[0]=this.store.particleX0[slot]+this.store.particleVx0[slot]*velocityIntegral+this.store.particleAx[slot]*accelerationIntegral;
                position[1]=this.store.particleY0[slot]+this.store.particleVy0[slot]*velocityIntegral+this.store.particleAy[slot]*accelerationIntegral;
                position[2]=this.store.particleZ0[slot]+this.store.particleVz0[slot]*velocityIntegral+this.store.particleAz[slot]*accelerationIntegral;
                velocity[0]=this.store.particleVx0[slot]*decay+this.store.particleAx[slot]*velocityIntegral;
                velocity[1]=this.store.particleVy0[slot]*decay+this.store.particleAy[slot]*velocityIntegral;
                velocity[2]=this.store.particleVz0[slot]*decay+this.store.particleAz[slot]*velocityIntegral;
            }
            if(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL)particleStateToWorld(position,velocity);
            return;
        }
        double target=Math.min(atEffectTime,this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot]);
        double cursor;
        if(target+CorePhaseMachine.EPSILON>=this.store.particleIntegratedTimes[slot]) {
            this.store.forceStateScratch[0]=this.store.particleForceX[slot]; this.store.forceStateScratch[1]=this.store.particleForceY[slot]; this.store.forceStateScratch[2]=this.store.particleForceZ[slot];
            this.store.forceStateScratch[3]=this.store.particleForceVx[slot]; this.store.forceStateScratch[4]=this.store.particleForceVy[slot]; this.store.forceStateScratch[5]=this.store.particleForceVz[slot];
            cursor=this.store.particleIntegratedTimes[slot];
        } else {
            this.store.forceStateScratch[0]=this.store.particleX0[slot]; this.store.forceStateScratch[1]=this.store.particleY0[slot]; this.store.forceStateScratch[2]=this.store.particleZ0[slot];
            this.store.forceStateScratch[3]=this.store.particleVx0[slot]; this.store.forceStateScratch[4]=this.store.particleVy0[slot]; this.store.forceStateScratch[5]=this.store.particleVz0[slot];
            cursor=this.store.particleSegmentStartTimes[slot];
        }
        if(forceSampleSlot==slot&&forceSampleValid&&forceSampleTime>=cursor&&forceSampleTime<=target+CorePhaseMachine.EPSILON) {
            System.arraycopy(forceSampleState,0,this.store.forceStateScratch,0,6);cursor=forceSampleTime;
        }
        target=Math.max(cursor,target);
        {
            while(cursor+CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS<=target+CorePhaseMachine.EPSILON) {
                integrateForceState(this.store.forceStateScratch,CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS,cursor,simulation.forceFields(),this.store.particleDrags[slot],
                        this.store.particleAx[slot],this.store.particleAy[slot],this.store.particleAz[slot]);
                cursor+=CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS;
            }
            // Only canonical full RK4 nodes are memoized. Partial samples never change particle state.
            if(forceSampleSlot==slot&&(!forceSampleValid||cursor>=forceSampleTime)) {
                System.arraycopy(this.store.forceStateScratch,0,forceSampleState,0,6);
                forceSampleTime=cursor;forceSampleValid=true;
            }
            double remainder=target-cursor;
            if(remainder>CorePhaseMachine.EPSILON)integrateForceState(this.store.forceStateScratch,remainder,cursor,simulation.forceFields(),this.store.particleDrags[slot],
                    this.store.particleAx[slot],this.store.particleAy[slot],this.store.particleAz[slot]);
        }
        position[0]=this.store.forceStateScratch[0]; position[1]=this.store.forceStateScratch[1]; position[2]=this.store.forceStateScratch[2];
        velocity[0]=this.store.forceStateScratch[3]; velocity[1]=this.store.forceStateScratch[4]; velocity[2]=this.store.forceStateScratch[5];
        if(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL)particleStateToWorld(position,velocity);
    }

    boolean particleFollowsSpline(int slot) {
        return followsSpline(this.context.definition.components().get(this.store.particleComponentIds[this.store.particleComponentIndexBySlot[slot]]));
    }

    static boolean followsSpline(Component component) {
        var motion=component.emission().motion();
        return motion!=null && motion.spline()!=null && motion.spline().follow()!=null;
    }

    void evaluateSplineFollowState(int slot,double atTime,double[] out) {
        var component=this.context.definition.components().get(this.store.particleComponentIds[this.store.particleComponentIndexBySlot[slot]]);
        var spline=component.emission().motion().spline();var follow=spline.follow();
        if(follow.hasDistanceFollow()){evaluateSplineDistanceFollowState(slot,atTime,spline,out);return;}
        boolean metric=follow.hasMetricWinding(),exactAngular=!spline.radiusProfile().isEmpty()||metric;
        double age=Math.max(0,atTime-this.store.particleBirthTimes[slot]),raw=this.store.particleSplineFractions[slot]+follow.cyclesPerSecond()*age;
        double f=follow.fraction(this.store.particleSplineFractions[slot],age);
        double length=metric?splineFollowLength(slot,atTime,0):0;
        double angle=follow.angle(this.store.particleSplineAngles[slot],age,f,f*length);
        // Differentiate on this branch, not across an open-path LOOP teleport.
        double rate=follow.cyclesPerSecond()*follow.branchSign(raw,follow.cyclesPerSecond());
        if(follow.endMode()==SplineFollowEnd.CLAMP && (raw<=0&&rate<0 || raw>=1&&rate>0))rate=0;
        // Reverse travel leaves the seam through the end of the selected branch.
        double velocityFraction=follow.endMode()==SplineFollowEnd.LOOP && rate<0 && f==0?1:f;
        double velocityAngle=velocityFraction==f?angle:follow.angle(this.store.particleSplineAngles[slot],age,velocityFraction,velocityFraction*length);
        double angularRate=Math.toRadians(follow.orbitDegreesPerSecond())+2*Math.PI*follow.turnsAlongSpline()*rate;
        double before=Math.max(Math.max(0,this.context.phaseState.effectTime-this.context.phaseState.phaseTime),atTime-1e-4),after=atTime+1e-4;
        if(!(after>atTime))after=Math.nextUp(atTime);
        if(before>atTime)before=atTime;
        // At a LOOP endpoint use the derivative from the selected branch. Clamping
        // one of two samples would otherwise halve the reported travel velocity.
        if(velocityFraction+rate*(before-atTime)<0 || velocityFraction+rate*(before-atTime)>1)before=atTime;
        if(velocityFraction+rate*(after-atTime)<0 || velocityFraction+rate*(after-atTime)>1)after=atTime;
        if(metric) {
            double lengthRate=(splineFollowLength(slot,after,2)-splineFollowLength(slot,before,1))/(after-before);
            // d(f*L)/dt = L*df/dt + f*dL/dt, including a growing clamped endpoint.
            angularRate+=2*Math.PI*follow.turnsPerUnit()*(length*rate+velocityFraction*lengthRate);
        }
        // Profiles and metric phase use the angular derivative at the requested time/branch.
        splineFollowPoint(slot,atTime,f,angle,exactAngular?angularRate:0,0,out,exactAngular?this.store.splineFollowBeforeOrbitScratch:null);
        if(exactAngular&&velocityFraction!=f)
            splineFollowPoint(slot,atTime,velocityFraction,velocityAngle,angularRate,0,this.store.splineFollowBeforeScratch,this.store.splineFollowBeforeOrbitScratch);
        // Hold angle fixed when differentiating deformation/progress. The analytic
        // angular term avoids chord error at high spin rates and angular wrap seams.
        splineFollowPoint(slot,before,Math.clamp(velocityFraction+rate*(before-atTime),0,1),velocityAngle,exactAngular?0:angularRate,1,this.store.splineFollowBeforeScratch,exactAngular?null:this.store.splineFollowBeforeOrbitScratch);
        splineFollowPoint(slot,after,Math.clamp(velocityFraction+rate*(after-atTime),0,1),velocityAngle,exactAngular?0:angularRate,2,this.store.splineFollowAfterScratch,exactAngular?null:this.store.splineFollowAfterOrbitScratch);
        for(int a=0;a<3;a++)out[3+a]=(this.store.splineFollowAfterScratch[a]-this.store.splineFollowBeforeScratch[a])/(after-before)
                +(exactAngular?this.store.splineFollowBeforeOrbitScratch[a]:(this.store.splineFollowBeforeOrbitScratch[a]+this.store.splineFollowAfterOrbitScratch[a])*.5);
    }

    void evaluateSplineDistanceFollowState(int slot,double atTime,SplineSpawnSpec spline,double[] out) {
        var follow=spline.follow();double initial=this.store.particleSplineFractions[slot];
        double age=Math.max(0,atTime-this.store.particleBirthTimes[slot]),length=splineFollowLength(slot,atTime,0);
        double raw=follow.rawFraction(initial,age,length);
        double f=follow.mapFraction(raw);
        double before=Math.max(Math.max(this.store.particleBirthTimes[slot],this.context.phaseState.effectTime-this.context.phaseState.phaseTime),atTime-1e-4),after=atTime+1e-4;
        if(before>atTime)before=atTime;
        if(!(after>atTime))after=Math.nextUp(atTime);
        double lb=splineFollowLength(slot,before,1),la=splineFollowLength(slot,after,2);
        double rb=follow.rawFraction(initial,Math.max(0,before-this.store.particleBirthTimes[slot]),lb);
        double ra=follow.rawFraction(initial,Math.max(0,after-this.store.particleBirthTimes[slot]),la);
        double rate=(ra-rb)/(after-before);
        double branchSign=follow.branchSign(raw,rate);rate*=branchSign;
        // Differentiate the departing LOOP branch, excluding the endpoint teleport.
        double vf=follow.endMode()==SplineFollowEnd.LOOP&&f==0&&rate<0?1:f,fb,fa;
        if(follow.endMode()==SplineFollowEnd.CLAMP&&(raw<0||raw>1||raw==0&&rate<0||raw==1&&rate>0)) {
            fb=fa=f;
        } else {
            // Shorten the stencil for high speed / short curves instead of sampling
            // across a whole branch. Position wrapping never enters the derivative.
            if(rate!=0) {
                double backwardRoom=rate>0?vf:1-vf,forwardRoom=rate>0?1-vf:vf;
                before=atTime-Math.min(atTime-before,backwardRoom/(Math.abs(rate)*1.01));
                after=atTime+Math.min(after-atTime,forwardRoom/(Math.abs(rate)*1.01));
                lb=splineFollowLength(slot,before,1);la=splineFollowLength(slot,after,2);
                rb=follow.rawFraction(initial,Math.max(0,before-this.store.particleBirthTimes[slot]),lb);
                ra=follow.rawFraction(initial,Math.max(0,after-this.store.particleBirthTimes[slot]),la);
            }
            fb=vf+branchSign*(rb-raw);fa=vf+branchSign*(ra-raw);
            if(fb<0||fb>1){before=atTime;lb=length;fb=vf;}
            if(fa<0||fa>1){after=atTime;la=length;fa=vf;}
        }
        if(!(after>before))throw new CoreException("CORE_SPLINE_FOLLOW","units_per_second","Travel is not resolvable at this sampled length and clock");
        double dt=after-before;
        double angularRate=Math.toRadians(follow.orbitDegreesPerSecond())+2*Math.PI*(follow.turnsAlongSpline()*(fa-fb)/dt
                +follow.turnsPerUnit()*(fa*la-fb*lb)/dt);
        double angle=follow.angle(this.store.particleSplineAngles[slot],age,f,f*length);
        double velocityAngle=vf==f?angle:follow.angle(this.store.particleSplineAngles[slot],age,vf,vf*length);
        splineFollowPoint(slot,atTime,f,angle,angularRate,0,out,this.store.splineFollowBeforeOrbitScratch);
        if(vf!=f)splineFollowPoint(slot,atTime,vf,velocityAngle,angularRate,0,this.store.splineFollowBeforeScratch,this.store.splineFollowBeforeOrbitScratch);
        splineFollowPoint(slot,before,fb,velocityAngle,0,1,this.store.splineFollowBeforeScratch,null);
        splineFollowPoint(slot,after,fa,velocityAngle,0,2,this.store.splineFollowAfterScratch,null);
        for(int axis=0;axis<3;axis++)out[axis+3]=(this.store.splineFollowAfterScratch[axis]-this.store.splineFollowBeforeScratch[axis])/dt+this.store.splineFollowBeforeOrbitScratch[axis];
    }

    SplineSpawnSampler prepareSplineFollowSampler(int index,Component component,SplineSpawnSpec spec,int table) {
        var geometry=(SplineMeshGeometry)this.context.definition.geometries().get(spec.geometry()).spec();
        SplineSpawnSampler sampler=table==0?this.store.particleSplineSamplers[index]:this.store.particleSplineFollowSamplers[index][table-1];
        if(!sampler.accepts(geometry,spec.requiresFrame(),spec.section()==SplineSpawnSection.MESH_SURFACE)) {
            sampler=new SplineSpawnSampler(geometry,spec.requiresFrame(),spec.section()==SplineSpawnSection.MESH_SURFACE);
            if(table==0)this.store.particleSplineSamplers[index]=sampler;else this.store.particleSplineFollowSamplers[index][table-1]=sampler;
        }
        this.context.setTimeContext(component);sampler.prepare(geometry,this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,splineMorphProgress(component));return sampler;
    }

    double splineMorphProgress(Component component) {
        double duration=this.timing.componentLifetime(component),age=Math.max(0,this.context.phaseState.phaseTime-component.activationSeconds());
        return (float)(duration==0?1:Math.min(1,age/duration));
    }

    double splineFollowLength(int slot,double atTime,int table) {
        double savedPhase=this.context.phaseState.phaseTime,savedEffect=this.context.phaseState.effectTime;
        try {
            this.context.phaseState.phaseTime=Math.max(0,savedPhase+atTime-savedEffect);this.context.phaseState.effectTime=atTime;
            int index=this.store.particleComponentIndexBySlot[slot];var component=this.context.definition.components().get(this.store.particleComponentIds[index]);
            return prepareSplineFollowSampler(index,component,component.emission().motion().spline(),table).sampledLength();
        } finally {this.context.phaseState.phaseTime=savedPhase;this.context.phaseState.effectTime=savedEffect;}
    }

    void splineFollowPoint(int slot,double atTime,double fraction,double angle,double angularRate,int table,double[] out,double[] orbitVelocity) {
        double savedPhase=this.context.phaseState.phaseTime,savedEffect=this.context.phaseState.effectTime;
        try {
            this.context.phaseState.phaseTime=Math.max(0,savedPhase+atTime-savedEffect);this.context.phaseState.effectTime=atTime;
            int index=this.store.particleComponentIndexBySlot[slot];var component=this.context.definition.components().get(this.store.particleComponentIds[index]);
            var spec=component.emission().motion().spline();
            this.presentation.evaluateEmitterInto(component,this.presentation.scratch,0);double x=this.presentation.scratch.x[0],y=this.presentation.scratch.y[0],z=this.presentation.scratch.z[0];
            this.presentation.fullTransformInto(component,this.presentation.hierarchyTransform,0);
            SplineSpawnSampler sampler=prepareSplineFollowSampler(index,component,spec,table);
            sampler.sampleInto(spec,fraction,angle,this.store.particleSplineRadii[slot],angularRate,this.store.particleSplineSampleScratch);
            double ox=this.store.particleSplineSampleScratch[0]*this.presentation.hierarchyTransform[9],oy=this.store.particleSplineSampleScratch[1]*this.presentation.hierarchyTransform[10],oz=this.store.particleSplineSampleScratch[2]*this.presentation.hierarchyTransform[11];
            double wx=this.presentation.hierarchyTransform[0]*ox+this.presentation.hierarchyTransform[3]*oy+this.presentation.hierarchyTransform[6]*oz;
            double wy=this.presentation.hierarchyTransform[1]*ox+this.presentation.hierarchyTransform[4]*oy+this.presentation.hierarchyTransform[7]*oz;
            double wz=this.presentation.hierarchyTransform[2]*ox+this.presentation.hierarchyTransform[5]*oy+this.presentation.hierarchyTransform[8]*oz;
            if(this.presentation.orientationSpace(component)!=Space.WORLD){this.presentation.resolveVector(this.presentation.orientationSpace(component),wx,wy,wz);wx=this.presentation.resolveScratch[0];wy=this.presentation.resolveScratch[1];wz=this.presentation.resolveScratch[2];}
            out[0]=x+wx;out[1]=y+wy;out[2]=z+wz;
            if(orbitVelocity!=null) {
                if(angularRate==0){orbitVelocity[0]=orbitVelocity[1]=orbitVelocity[2]=0;return;}
                double vx=this.store.particleSplineSampleScratch[6]*this.presentation.hierarchyTransform[9],vy=this.store.particleSplineSampleScratch[7]*this.presentation.hierarchyTransform[10],vz=this.store.particleSplineSampleScratch[8]*this.presentation.hierarchyTransform[11];
                double ax=this.presentation.hierarchyTransform[0]*vx+this.presentation.hierarchyTransform[3]*vy+this.presentation.hierarchyTransform[6]*vz;
                double ay=this.presentation.hierarchyTransform[1]*vx+this.presentation.hierarchyTransform[4]*vy+this.presentation.hierarchyTransform[7]*vz;
                double az=this.presentation.hierarchyTransform[2]*vx+this.presentation.hierarchyTransform[5]*vy+this.presentation.hierarchyTransform[8]*vz;
                if(this.presentation.orientationSpace(component)!=Space.WORLD){this.presentation.resolveVector(this.presentation.orientationSpace(component),ax,ay,az);ax=this.presentation.resolveScratch[0];ay=this.presentation.resolveScratch[1];az=this.presentation.resolveScratch[2];}
                orbitVelocity[0]=ax;orbitVelocity[1]=ay;orbitVelocity[2]=az;
            }
        } finally {this.context.phaseState.phaseTime=savedPhase;this.context.phaseState.effectTime=savedEffect;}
    }

    void particleStateToWorld(double[] position,double[] velocity) {
        rootParticleFrameInto();
        double px=position[0],py=position[1],pz=position[2];
        position[0]=this.context.phaseState.anchor.x()+this.store.particleRootRightScratch[0]*px+this.store.particleRootUpScratch[0]*py+this.store.particleRootForwardScratch[0]*pz;
        position[1]=this.context.phaseState.anchor.y()+this.store.particleRootRightScratch[1]*px+this.store.particleRootUpScratch[1]*py+this.store.particleRootForwardScratch[1]*pz;
        position[2]=this.context.phaseState.anchor.z()+this.store.particleRootRightScratch[2]*px+this.store.particleRootUpScratch[2]*py+this.store.particleRootForwardScratch[2]*pz;
        double vx=velocity[0],vy=velocity[1],vz=velocity[2];
        velocity[0]=this.store.particleRootRightScratch[0]*vx+this.store.particleRootUpScratch[0]*vy+this.store.particleRootForwardScratch[0]*vz;
        velocity[1]=this.store.particleRootRightScratch[1]*vx+this.store.particleRootUpScratch[1]*vy+this.store.particleRootForwardScratch[1]*vz;
        velocity[2]=this.store.particleRootRightScratch[2]*vx+this.store.particleRootUpScratch[2]*vy+this.store.particleRootForwardScratch[2]*vz;
    }

    void particleWorldToLocal(double[] position,double[] velocity,boolean includePosition) {
        rootParticleFrameInto();
        double x=position[0]-(includePosition?this.context.phaseState.anchor.x():0.0),y=position[1]-(includePosition?this.context.phaseState.anchor.y():0.0),z=position[2]-(includePosition?this.context.phaseState.anchor.z():0.0);
        position[0]=x*this.store.particleRootRightScratch[0]+y*this.store.particleRootRightScratch[1]+z*this.store.particleRootRightScratch[2];
        position[1]=x*this.store.particleRootUpScratch[0]+y*this.store.particleRootUpScratch[1]+z*this.store.particleRootUpScratch[2];
        position[2]=x*this.store.particleRootForwardScratch[0]+y*this.store.particleRootForwardScratch[1]+z*this.store.particleRootForwardScratch[2];
        double vx=velocity[0],vy=velocity[1],vz=velocity[2];
        velocity[0]=vx*this.store.particleRootRightScratch[0]+vy*this.store.particleRootRightScratch[1]+vz*this.store.particleRootRightScratch[2];
        velocity[1]=vx*this.store.particleRootUpScratch[0]+vy*this.store.particleRootUpScratch[1]+vz*this.store.particleRootUpScratch[2];
        velocity[2]=vx*this.store.particleRootForwardScratch[0]+vy*this.store.particleRootForwardScratch[1]+vz*this.store.particleRootForwardScratch[2];
    }

    void rootParticleFrameInto() {
        this.store.particleRootForwardScratch[0]=this.context.phaseState.anchorDirection.x();this.store.particleRootForwardScratch[1]=this.context.phaseState.anchorDirection.y();this.store.particleRootForwardScratch[2]=this.context.phaseState.anchorDirection.z();
        CorePlaybackMath.normalizeForward(this.store.particleRootForwardScratch);
        CorePlaybackMath.basisFromForward(this.store.particleRootForwardScratch,this.store.particleRootRightScratch,this.store.particleRootUpScratch);
    }

    void integrateForceParticlesTo(double targetEffectTime) {
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            Component component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
            if(component==null||fluid.isFluidComponent(componentIndex)||component.emission()==null)continue;
            ParticleSimulationSpec simulation=component.emission().particleSimulation();
            if(simulation==null||simulation.forceFields().isEmpty())continue;
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    long bit=1L<<(slot&63);
                    candidates&=candidates-1;
                    if(this.store.particleSpawnIndices[slot]<0)continue;
                    double deathTime=this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot];
                    double target=Math.min(targetEffectTime,deathTime);
                    {
                        while(this.store.particleIntegratedTimes[slot]+CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS<=target+CorePhaseMachine.EPSILON) {
                            this.store.forceStateScratch[0]=this.store.particleForceX[slot]; this.store.forceStateScratch[1]=this.store.particleForceY[slot]; this.store.forceStateScratch[2]=this.store.particleForceZ[slot];
                            this.store.forceStateScratch[3]=this.store.particleForceVx[slot]; this.store.forceStateScratch[4]=this.store.particleForceVy[slot]; this.store.forceStateScratch[5]=this.store.particleForceVz[slot];
                            integrateForceState(this.store.forceStateScratch,CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS,this.store.particleIntegratedTimes[slot],simulation.forceFields(),this.store.particleDrags[slot],
                                    this.store.particleAx[slot],this.store.particleAy[slot],this.store.particleAz[slot]);
                            this.store.particleForceX[slot]=this.store.forceStateScratch[0]; this.store.particleForceY[slot]=this.store.forceStateScratch[1]; this.store.particleForceZ[slot]=this.store.forceStateScratch[2];
                            this.store.particleForceVx[slot]=this.store.forceStateScratch[3]; this.store.particleForceVy[slot]=this.store.forceStateScratch[4]; this.store.particleForceVz[slot]=this.store.forceStateScratch[5];
                            this.store.particleIntegratedTimes[slot]+=CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS;
                        }
                    }
                    if(targetEffectTime+CorePhaseMachine.EPSILON>=deathTime)
                        this.store.particleSnapshotSlotWords[word]&=~bit;
                }
            }
        }
    }

    double nextParticleForceBoundary() {
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            Component component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
            if(component==null||fluid.isFluidComponent(componentIndex)||component.emission()==null)continue;
            ParticleSimulationSpec simulation=component.emission().particleSimulation();
            if(simulation==null||simulation.forceFields().isEmpty())continue;
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    candidates&=candidates-1;
                    if(!this.pool.particleVisibleAt(slot,this.context.phaseState.effectTime))continue;
                    return nextForceGridBoundary(this.context.phaseState.effectTime);
                }
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Effect scheduling uses a common grid; each particle keeps its birth/collision-relative RK4 steps. */
    static double nextForceGridBoundary(double effectTime) {
        double step=CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS;
        double index=Math.floor(effectTime/step)+1.0;
        double next=index*step;
        // Rounded phase clocks can sit just before a grid line already consumed within EPSILON.
        if(next<=effectTime+CorePhaseMachine.EPSILON)next=(index+1.0)*step;
        require(Double.isFinite(next)&&next>effectTime+CorePhaseMachine.EPSILON,
                "CORE_CLOCK_STALL","effectTime","Force grid cannot advance the effect clock");
        return next;
    }

    void integrateForceState(double[] state,double step,double startTime,List<ParticleForceField> fields,double drag,double ax,double ay,double az) {
        forceDerivative(state,0,startTime,fields,drag,ax,ay,az,this.store.forceRkScratch,0);
        for(int i=0;i<6;i++)this.store.forceRkScratch[24+i]=state[i]+0.5*step*this.store.forceRkScratch[i];
        forceDerivative(this.store.forceRkScratch,24,startTime+0.5*step,fields,drag,ax,ay,az,this.store.forceRkScratch,6);
        for(int i=0;i<6;i++)this.store.forceRkScratch[24+i]=state[i]+0.5*step*this.store.forceRkScratch[6+i];
        forceDerivative(this.store.forceRkScratch,24,startTime+0.5*step,fields,drag,ax,ay,az,this.store.forceRkScratch,12);
        for(int i=0;i<6;i++)this.store.forceRkScratch[24+i]=state[i]+step*this.store.forceRkScratch[12+i];
        forceDerivative(this.store.forceRkScratch,24,startTime+step,fields,drag,ax,ay,az,this.store.forceRkScratch,18);
        for(int i=0;i<6;i++)state[i]+=step*(this.store.forceRkScratch[i]+2.0*this.store.forceRkScratch[6+i]+2.0*this.store.forceRkScratch[12+i]+this.store.forceRkScratch[18+i])/6.0;
        for(double value:state)require(Double.isFinite(value)&&Math.abs(value)<=1.0e12,"CORE_PARTICLE_FORCE_RANGE","emission.particle_simulation.force_fields","Force integration exceeded the supported numeric range");
    }

    void forceDerivative(double[] source,int sourceOffset,double time,List<ParticleForceField> fields,double drag,
                                 double ax,double ay,double az,double[] result,int resultOffset) {
        double x=source[sourceOffset],y=source[sourceOffset+1],z=source[sourceOffset+2];
        double vx=source[sourceOffset+3],vy=source[sourceOffset+4],vz=source[sourceOffset+5];
        double fx=ax-drag*vx,fy=ay-drag*vy,fz=az-drag*vz;
        ForceFieldSampler.accelerationInto(fields,x,y,z,time,this.store.forceFieldAccelerationScratch,this.store.forceNoiseScratch);
        fx+=this.store.forceFieldAccelerationScratch[0];fy+=this.store.forceFieldAccelerationScratch[1];fz+=this.store.forceFieldAccelerationScratch[2];
        result[resultOffset]=vx;result[resultOffset+1]=vy;result[resultOffset+2]=vz;
        result[resultOffset+3]=fx;result[resultOffset+4]=fy;result[resultOffset+5]=fz;
    }

}
