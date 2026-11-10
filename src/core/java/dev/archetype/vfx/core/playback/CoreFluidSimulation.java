package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import java.util.Arrays;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Per-emitter fluid ownership on Core's event clock. All coordinates here stay in simulation space. */
final class CoreFluidSimulation {
    private final CorePlaybackContext context;
    private final CoreParticleStore store;
    private final SphFluidSpec[] specs;
    private final FluidComputeLayout[] layouts;
    private final int[][] slots;
    private final boolean[] localSpace;
    private final double[] right=new double[3],up=new double[3],forward=new double[3];
    private final boolean enabled;
    private final double[] previous, current, fromTimes, toTimes;
    private final long[] spawnIndices, phaseVisits;

    CoreFluidSimulation(CorePlaybackContext context, CoreParticleStore store) {
        this.context=context;this.store=store;
        int components=store.particlePoolCapacities.length;
        specs=new SphFluidSpec[components];layouts=new FluidComputeLayout[components];slots=new int[components][];localSpace=new boolean[components];
        boolean found=false;
        for(int component=0;component<components;component++) {
            Component c=context.definition.components().get(store.particleComponentIds[component]);
            if(c==null||c.emission()==null)continue;
            var simulation=c.emission().particleSimulation();
            SphFluidSpec spec=simulation==null?null:simulation.fluid();
            if(spec==null) {
                var geometry=context.definition.geometries().get(c.geometry());
                if(geometry!=null&&geometry.spec() instanceof GpuParticleGeometry particles)spec=particles.fluid();
            }
            if(spec==null||store.particlePoolCapacities[component]==0)continue;
            // Authored fluid->cloth coupling is decoded but no playback path applies it, so a
            // definition that names a coupling group would silently simulate the two bodies
            // independently. Refuse it here instead of pretending: the message names the component
            // and both field paths so the author can remove or wait for support. The parser and
            // FluidSolidCoupler stay untouched - they are still used by standalone experiments.
            if(spec.coupling()!=null) {
                String id=store.particleComponentIds[component];
                Component authored=context.definition.components().get(id);
                String clothSide=null;
                for(var other:context.definition.components().values()) {
                    if(other.emission()==null)continue;
                    var otherGeometry=context.definition.geometries().get(other.geometry());
                    if(otherGeometry==null)continue;
                    SoftBodySpec soft;
                    if(otherGeometry.spec() instanceof ClothGeometry cloth) soft=cloth.cloth().softBody();
                    else if(otherGeometry.spec() instanceof RodGeometry rod) soft=rod.rod().softBody();
                    else continue;
                    if(soft!=null && spec.coupling().group().equals(soft.couplingGroup())) { clothSide=other.id(); break; }
                }
                throw new CoreException("CORE_VALIDATION", id,
                        "fluid.coupling.group is not applied by the playback engine"
                        + (clothSide==null?"":", and "+clothSide+" sets soft_body.coupling_group=\""+spec.coupling().group()+"\"")
                        + "; author no fluid.coupling, or expect the fluid and the solid to be simulated independently");
            }
            specs[component]=spec;found=true;
            localSpace[component]=simulation!=null&&simulation.simulationSpace()==ParticleSimulationSpace.LOCAL;
            layouts[component]=new FluidComputeLayout(store.particlePoolCapacities[component]);
            slots[component]=new int[store.particlePoolCapacities[component]];
        }
        enabled=found;
        int capacity=found?store.particleSpawnIndices.length:0;
        previous=new double[capacity*6];current=new double[capacity*6];
        fromTimes=new double[capacity];toTimes=new double[capacity];
        spawnIndices=new long[capacity];phaseVisits=new long[capacity];
        Arrays.fill(fromTimes,Double.NaN);Arrays.fill(toTimes,Double.NaN);
    }

    boolean enabled(){return enabled;}
    boolean isFluidComponent(int component){return component>=0&&component<specs.length&&specs[component]!=null;}
    SphFluidSpec spec(int component){return component>=0&&component<specs.length?specs[component]:null;}
    FluidComputeLayout layout(int component){return component>=0&&component<layouts.length?layouts[component]:null;}

    /**
     * Rebase a valid solved interval at an adapter-reported collision and carry its response through
     * the already-integrated remainder. The solver is not rerun; the velocity change is applied as
     * a constant correction to this particle while its solved SPH motion and the other rows remain.
     */
    boolean continueAfterCollision(int slot,double atEffect,double x,double y,double z,double vx,double vy,double vz) {
        if(!hasHistory(slot)||atEffect<fromTimes[slot]-CorePhaseMachine.EPSILON
                ||atEffect>toTimes[slot]+CorePhaseMachine.EPSILON
                ||toTimes[slot]<=atEffect+CorePhaseMachine.EPSILON
                ||Math.abs(toTimes[slot]-context.phaseState.effectTime)>CorePhaseMachine.EPSILON)return false;
        int h=slot*6;
        double interval=toTimes[slot]-fromTimes[slot];
        if(interval<=CorePhaseMachine.EPSILON)return false;
        double fraction=Math.clamp((atEffect-fromTimes[slot])/interval,0,1);
        double remaining=toTimes[slot]-atEffect;
        double deltaX=x-(previous[h]+(current[h]-previous[h])*fraction);
        double deltaY=y-(previous[h+1]+(current[h+1]-previous[h+1])*fraction);
        double deltaZ=z-(previous[h+2]+(current[h+2]-previous[h+2])*fraction);
        double deltaVx=vx-(previous[h+3]+(current[h+3]-previous[h+3])*fraction);
        double deltaVy=vy-(previous[h+4]+(current[h+4]-previous[h+4])*fraction);
        double deltaVz=vz-(previous[h+5]+(current[h+5]-previous[h+5])*fraction);

        previous[h]=x;previous[h+1]=y;previous[h+2]=z;
        previous[h+3]=vx;previous[h+4]=vy;previous[h+5]=vz;
        current[h]+=deltaX+deltaVx*remaining;
        current[h+1]+=deltaY+deltaVy*remaining;
        current[h+2]+=deltaZ+deltaVz*remaining;
        current[h+3]+=deltaVx;current[h+4]+=deltaVy;current[h+5]+=deltaVz;
        for(int axis=0;axis<6;axis++)require(Double.isFinite(current[h+axis])&&Math.abs(current[h+axis])<=1e12,
                "CORE_FLUID_RANGE","fluid","Collision response exceeded the supported numeric range");

        fromTimes[slot]=atEffect;
        store.particleForceX[slot]=current[h];store.particleForceY[slot]=current[h+1];store.particleForceZ[slot]=current[h+2];
        store.particleForceVx[slot]=current[h+3];store.particleForceVy[slot]=current[h+4];store.particleForceVz[slot]=current[h+5];
        store.particleIntegratedTimes[slot]=toTimes[slot];
        return true;
    }

    /** The coordinator splits at births/deaths before calling; exact-death rows must still be solved. */
    void advance(double fromEffect,double toEffect) {
        if(!enabled||toEffect<=fromEffect)return;
        require(Double.isFinite(fromEffect)&&Double.isFinite(toEffect),"CORE_FLUID_STEP","effectTime","Finite fluid clocks required");
        double duration=toEffect-fromEffect;
        forward[0]=context.phaseState.anchorDirection.x();forward[1]=context.phaseState.anchorDirection.y();forward[2]=context.phaseState.anchorDirection.z();
        CorePlaybackMath.normalizeForward(forward);CorePlaybackMath.basisFromForward(forward,right,up);
        for(int component=0;component<specs.length;component++) {
            SphFluidSpec spec=specs[component];if(spec==null)continue;
            FluidComputeLayout layout=layouts[component];int[] map=slots[component];
            int count=0,start=store.particlePoolOffsets[component],end=start+store.particlePoolCapacities[component];
            for(int slot=start;slot<end;slot++) {
                if(store.particleSpawnIndices[slot]<0||store.particleBirthTimes[slot]>fromEffect+CorePhaseMachine.EPSILON)continue;
                double death=store.particleBirthTimes[slot]+store.particleLifetimes[slot];
                if(death<=fromEffect+CorePhaseMachine.EPSILON||death+CorePhaseMachine.EPSILON<toEffect)continue;
                map[count++]=slot;
            }
            layout.particleCount=count;if(count==0)continue;
            layout.positionBuffer.clear();layout.velocityBuffer.clear();layout.gridBuffer.clear();
            layout.positionFloatView.clear();layout.velocityFloatView.clear();layout.gridIntView.clear();
            // Relative positions retain precision far from the world origin, without mixing emitter spaces.
            int first=map[0];double ox=store.particleForceX[first],oy=store.particleForceY[first],oz=store.particleForceZ[first];
            for(int row=0;row<count;row++) {
                int slot=map[row],p=row*4,h=slot*6;
                previous[h]=store.particleForceX[slot];previous[h+1]=store.particleForceY[slot];previous[h+2]=store.particleForceZ[slot];
                previous[h+3]=store.particleForceVx[slot];previous[h+4]=store.particleForceVy[slot];previous[h+5]=store.particleForceVz[slot];
                double dx=previous[h]-ox,dy=previous[h+1]-oy,dz=previous[h+2]-oz;
                if(localSpace[component]) {
                    for(int axis=0;axis<3;axis++) {
                        layout.positionFloatView.put(p+axis,(float)(right[axis]*dx+up[axis]*dy+forward[axis]*dz));
                        layout.velocityFloatView.put(p+axis,(float)(right[axis]*previous[h+3]+up[axis]*previous[h+4]+forward[axis]*previous[h+5]));
                    }
                    layout.positionFloatView.put(p+3,(float)spec.restDensity());layout.velocityFloatView.put(p+3,0);
                } else {
                    layout.positionFloatView.put(p,(float)dx).put(p+1,(float)dy).put(p+2,(float)dz).put(p+3,(float)spec.restDensity());
                    layout.velocityFloatView.put(p,(float)previous[h+3]).put(p+1,(float)previous[h+4]).put(p+2,(float)previous[h+5]).put(p+3,0);
                }
            }
            double hVal = spec.smoothingRadius();
            double stableStep = spec.maxStepSeconds();
            if (spec.viscosity() > 0) {
                double viscStep = 0.1 * spec.restDensity() * hVal * hVal / spec.viscosity();
                stableStep = Math.min(stableStep, viscStep);
            }
            if (spec.surfaceTension() > 0) {
                double capillaryStep = 0.1 * Math.sqrt(spec.restDensity() * hVal * hVal * hVal / spec.surfaceTension());
                stableStep = Math.min(stableStep, capillaryStep);
            }
            long required = (long) Math.ceil(duration / stableStep);
            require(required <= 8192, "CORE_FLUID_STEP", "fluid.max_step_seconds", "Fluid timestep exceeded the bounded integration budget");
            int substeps = (int) Math.max(1, required);
            boolean success=ComputeRegistry.stepFluid(layout,(float)duration,substeps,spec);
            require(success,"CORE_FLUID_STEP","fluid","Fluid backend did not produce a result");
            // Validate the complete result before publishing any row to authoritative Core state.
            for(int row=0;row<count;row++) {
                int h=map[row]*6,p=row*4;
                double x=layout.positionFloatView.get(p),y=layout.positionFloatView.get(p+1),z=layout.positionFloatView.get(p+2);
                double vx=layout.velocityFloatView.get(p),vy=layout.velocityFloatView.get(p+1),vz=layout.velocityFloatView.get(p+2);
                if(localSpace[component]) {
                    current[h]=ox+right[0]*x+right[1]*y+right[2]*z;
                    current[h+1]=oy+up[0]*x+up[1]*y+up[2]*z;
                    current[h+2]=oz+forward[0]*x+forward[1]*y+forward[2]*z;
                    current[h+3]=right[0]*vx+right[1]*vy+right[2]*vz;
                    current[h+4]=up[0]*vx+up[1]*vy+up[2]*vz;
                    current[h+5]=forward[0]*vx+forward[1]*vy+forward[2]*vz;
                } else {
                    current[h]=ox+x;current[h+1]=oy+y;current[h+2]=oz+z;
                    current[h+3]=vx;current[h+4]=vy;current[h+5]=vz;
                }
                for(int axis=0;axis<6;axis++)require(Double.isFinite(current[h+axis])&&Math.abs(current[h+axis])<=1e12,"CORE_FLUID_RANGE","fluid","Fluid state exceeded the supported numeric range");
            }
            for(int row=0;row<count;row++) {
                int slot=map[row],h=slot*6;
                store.particleForceX[slot]=current[h];store.particleForceY[slot]=current[h+1];store.particleForceZ[slot]=current[h+2];
                store.particleForceVx[slot]=current[h+3];store.particleForceVy[slot]=current[h+4];store.particleForceVz[slot]=current[h+5];
                store.particleIntegratedTimes[slot]=toEffect;
                fromTimes[slot]=fromEffect;toTimes[slot]=toEffect;spawnIndices[slot]=store.particleSpawnIndices[slot];phaseVisits[slot]=store.particlePhaseVisits[slot];
            }
        }
    }

    /** Samples the latest solved interval; checkpoint/collision changes invalidate transient history. */
    void sample(int slot,double atEffect,double[] position,double[] velocity) {
        int h=slot*6;
        boolean history=hasHistory(slot)&&atEffect>=fromTimes[slot]-CorePhaseMachine.EPSILON
                &&atEffect<=toTimes[slot]+CorePhaseMachine.EPSILON;
        if(history) {
            double f=Math.clamp((atEffect-fromTimes[slot])/(toTimes[slot]-fromTimes[slot]),0,1);
            for(int axis=0;axis<3;axis++) {
                position[axis]=previous[h+axis]+(current[h+axis]-previous[h+axis])*f;
                velocity[axis]=previous[h+3+axis]+(current[h+3+axis]-previous[h+3+axis])*f;
            }
        } else {
            position[0]=store.particleForceX[slot];position[1]=store.particleForceY[slot];position[2]=store.particleForceZ[slot];
            velocity[0]=store.particleForceVx[slot];velocity[1]=store.particleForceVy[slot];velocity[2]=store.particleForceVz[slot];
        }
    }

    private boolean hasHistory(int slot) {
        if(slot<0||slot>=toTimes.length)return false;
        int h=slot*6;
        return Double.isFinite(fromTimes[slot])&&toTimes[slot]>fromTimes[slot]
                &&spawnIndices[slot]==store.particleSpawnIndices[slot]&&phaseVisits[slot]==store.particlePhaseVisits[slot]
                &&toTimes[slot]==store.particleIntegratedTimes[slot]
                &&store.particleSegmentStartTimes[slot]<=fromTimes[slot]+CorePhaseMachine.EPSILON
                &&current[h]==store.particleForceX[slot]&&current[h+1]==store.particleForceY[slot]&&current[h+2]==store.particleForceZ[slot]
                &&current[h+3]==store.particleForceVx[slot]&&current[h+4]==store.particleForceVy[slot]&&current[h+5]==store.particleForceVz[slot];
    }
}
