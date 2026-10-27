package dev.archetype.vfx.core;

import java.util.List;

/** Shared bounded wind, vortex, attract/repel and divergence-free turbulence accelerations. */
public final class ForceFieldSampler {
    private ForceFieldSampler() { }
    public static void accelerationInto(List<Model.ParticleForceField> fields,double x,double y,double z,double time,double[] out,double[] noiseScratch) {
        accelerationInto(fields,x,y,z,time,out,noiseScratch,true);
    }
    /** Cloth air fields are velocities; other simulation models retain acceleration semantics. */
    public static void accelerationInto(List<Model.ParticleForceField> fields,double x,double y,double z,double time,double[] out,double[] noiseScratch,boolean includeAir) {
        out[0]=out[1]=out[2]=0;
        for(int index=0;index<fields.size();index++) {
            var field=fields.get(index);
            if(!includeAir&&(field.type()==Model.ParticleForceFieldType.WIND||field.type()==Model.ParticleForceFieldType.TURBULENCE||field.type()==Model.ParticleForceFieldType.SUPERSONIC_WAKE))continue;
            accumulateAcceleration(field.type(),field.position().x()-x,field.position().y()-y,field.position().z()-z,
                time,field.axis().x(),field.axis().y(),field.axis().z(),field.radius(),field.strength(),
                field.frequency(),field.temporalSpeed(),field.seed(),out,noiseScratch);
        }
    }
    /** Shared primitive kernel for packed compute buffers; d points from particle to field. */
    public static void accumulateAcceleration(Model.ParticleForceFieldType type,double dx,double dy,double dz,
            double time,double axisX,double axisY,double axisZ,double radius,double magnitude,
            double frequency,double temporalSpeed,int seed,double[] out,double[] noiseScratch) {
        if(type==Model.ParticleForceFieldType.SUPERSONIC_WAKE) {
            CompactWakeField.sample(-dx,-dy,-dz,time,axisX,axisY,axisZ,radius,magnitude,frequency,temporalSpeed,seed,noiseScratch);
            out[0]+=noiseScratch[0];out[1]+=noiseScratch[1];out[2]+=noiseScratch[2];return;
        }
        double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(distance>=radius)return;
        double fall=1-distance/radius,strength=magnitude*fall;
        double tx=-axisY*dz+axisZ*dy,ty=-axisZ*dx+axisX*dz,tz=-axisX*dy+axisY*dx;
        switch(type) {
            case WIND -> {out[0]+=strength*axisX;out[1]+=strength*axisY;out[2]+=strength*axisZ;}
            case TURBULENCE -> {
                DivergenceFreeTurbulence.sample(-dx,-dy,-dz,time,frequency,temporalSpeed,seed,radius,noiseScratch);
                out[0]+=magnitude*noiseScratch[0];out[1]+=magnitude*noiseScratch[1];out[2]+=magnitude*noiseScratch[2];
            }
            case VORTEX -> {
                double n=Math.sqrt(tx*tx+ty*ty+tz*tz);
                if(n>1e-12){out[0]+=strength*tx/n;out[1]+=strength*ty/n;out[2]+=strength*tz/n;}
            }
            case RIFT_SUCTION -> {
                double denom=distance*distance+1e-4,s=magnitude*fall*fall/denom,swirl=frequency*fall*fall/denom;
                out[0]+=s*dx+swirl*tx;out[1]+=s*dy+swirl*ty;out[2]+=s*dz+swirl*tz;
            }
            case SUPERSONIC_WAKE -> throw new AssertionError("Handled by compact wake kernel");
            case ATTRACT, REPEL -> {
                if(distance>1e-12){double s=(type==Model.ParticleForceFieldType.ATTRACT?1:-1)*strength/distance;out[0]+=s*dx;out[1]+=s*dy;out[2]+=s*dz;}
            }
        }
    }
    public static void airVelocityInto(List<Model.ParticleForceField> fields,double x,double y,double z,double time,double[] out,double[] noiseScratch) {
        double vx=0,vy=0,vz=0;
        for(int i=0;i<fields.size();i++) {
            var f=fields.get(i);
            if(f.type()!=Model.ParticleForceFieldType.WIND&&f.type()!=Model.ParticleForceFieldType.TURBULENCE&&f.type()!=Model.ParticleForceFieldType.SUPERSONIC_WAKE)continue;
            double dx=x-f.position().x(),dy=y-f.position().y(),dz=z-f.position().z();
            if(f.type()==Model.ParticleForceFieldType.SUPERSONIC_WAKE) {
                CompactWakeField.sample(dx,dy,dz,time,f.axis().x(),f.axis().y(),f.axis().z(),f.radius(),f.strength(),f.frequency(),f.temporalSpeed(),f.seed(),noiseScratch);
                vx+=noiseScratch[0];vy+=noiseScratch[1];vz+=noiseScratch[2];continue;
            }
            double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(distance>=f.radius())continue;
            if(f.type()==Model.ParticleForceFieldType.WIND) {
                double speed=f.strength()*(1-distance/f.radius());
                vx+=speed*f.axis().x();vy+=speed*f.axis().y();vz+=speed*f.axis().z();
            } else {
                DivergenceFreeTurbulence.sample(dx,dy,dz,time,f.frequency(),f.temporalSpeed(),f.seed(),f.radius(),noiseScratch);
                vx+=f.strength()*noiseScratch[0];vy+=f.strength()*noiseScratch[1];vz+=f.strength()*noiseScratch[2];
            }
        }
        out[0]=vx;out[1]=vy;out[2]=vz;
    }
}
