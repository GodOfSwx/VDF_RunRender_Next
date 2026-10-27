package dev.archetype.vfx.core;

import java.util.Arrays;

/** Fixed-topology 1D XPBD solver. Material twist is an independent rotational degree of freedom. */
public final class XpbdRodSolver {
    private RodSpec spec;
    public final double[] positions,velocities,right,up,tangents,twist,angularVelocity;
    private final double[] previous,previousTwist,stretchLambda,bendLambda,twistLambda,force=new double[3],noise=new double[3];
    private double anchorX,anchorY,anchorZ,dirX,dirY,dirZ,upX=1,upY,upZ,time;
    private boolean initialized;
    private final CosseratRodSolver cosserat;
    private SoftCollisionScene worldCollisions;
    public XpbdRodSolver(RodSpec spec) {
        this.spec=spec;int n=spec.nodes();positions=new double[n*3];velocities=new double[n*3];previous=new double[n*3];
        right=new double[n*3];up=new double[n*3];tangents=new double[n*3];twist=new double[n-1];angularVelocity=new double[n-1];previousTwist=new double[n-1];
        stretchLambda=new double[n-1];bendLambda=new double[n-2];twistLambda=new double[Math.max(0,n-2)];
        dirX=spec.direction().x();dirY=spec.direction().y();dirZ=spec.direction().z();
        cosserat=spec.cosserat()==null?null:new CosseratRodSolver(spec);
    }
    public void reconfigure(RodSpec next){if(next.nodes()!=spec.nodes()||(next.cosserat()==null)!=(spec.cosserat()==null))throw new CoreException("CORE_LAYOUT_UPDATE","rod","Rod topology/mode cannot change live");spec=next;if(cosserat!=null)cosserat.configure(next);}
    public RodSpec spec(){return spec;}
    public void setWorldCollisions(SoftCollisionScene scene){worldCollisions=scene;}
    public double inverseMass(int node){return node==0?0:spec.nodes()/spec.mass();}
    public double[] orientationQuaternions(){return cosserat==null?null:cosserat.orientation;}
    public boolean initialized(){return initialized;}
    public void clear(){initialized=false;time=0;Arrays.fill(velocities,0);Arrays.fill(angularVelocity,0);}
    public void setBasis(double dx,double dy,double dz,double nx,double ny,double nz){double length=Math.hypot(Math.hypot(dx,dy),dz);if(!Double.isFinite(length)||length<1e-12||!Double.isFinite(nx)||!Double.isFinite(ny)||!Double.isFinite(nz))throw new IllegalArgumentException("Finite nonzero rod basis required");dirX=dx/length;dirY=dy/length;dirZ=dz/length;upX=nx;upY=ny;upZ=nz;}
    public void setAnchor(double x,double y,double z) {
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))throw new IllegalArgumentException("Finite rod anchor required");
        double dx=x-anchorX,dy=y-anchorY,dz=z-anchorZ;boolean reset=!initialized||dx*dx+dy*dy+dz*dz>spec.length()*spec.length()*16;
        anchorX=x;anchorY=y;anchorZ=z;
        if(reset){double h=spec.length()/(spec.nodes()-1);for(int i=0;i<spec.nodes();i++){positions[i*3]=x+dirX*h*i;positions[i*3+1]=y+dirY*h*i;positions[i*3+2]=z+dirZ*h*i;}for(int i=0;i<twist.length;i++)twist[i]=spec.restTwist()*i;Arrays.fill(velocities,0);Arrays.fill(angularVelocity,0);if(cosserat!=null)cosserat.reset(dirX,dirY,dirZ,upX,upY,upZ);initialized=true;updateFrames();}
    }
    public void step(double dt) {
        if(!Double.isFinite(dt)||dt<0)throw new IllegalArgumentException("Finite nonnegative rod step");if(!initialized||dt==0)return;
        int steps=(int)Math.ceil(dt*60);if(steps>4096)throw new CoreException("CORE_ROD_STEP","rod","Rod substep budget exceeded");
        double h=dt/steps;for(int i=0;i<steps;i++)substep(h);updateFrames();
    }
    private void substep(double dt) {
        int n=spec.nodes();double damping=Math.exp(-spec.damping()*dt);time+=dt;
        System.arraycopy(positions,0,previous,0,positions.length);System.arraycopy(twist,0,previousTwist,0,twist.length);
        if(cosserat!=null)cosserat.predict(dt,dirX,dirY,dirZ,upX,upY,upZ);
        for(int i=1;i<n;i++){int o=i*3;ForceFieldSampler.accelerationInto(spec.forceFields(),positions[o]-anchorX,positions[o+1]-anchorY,positions[o+2]-anchorZ,time,force,noise);velocities[o]=(velocities[o]+(spec.acceleration().x()+force[0])*dt)*damping;velocities[o+1]=(velocities[o+1]+(spec.acceleration().y()+force[1])*dt)*damping;velocities[o+2]=(velocities[o+2]+(spec.acceleration().z()+force[2])*dt)*damping;for(int a=0;a<3;a++)positions[o+a]+=velocities[o+a]*dt;}
        positions[0]=anchorX;positions[1]=anchorY;positions[2]=anchorZ;
        if(cosserat==null)for(int i=1;i<twist.length;i++){angularVelocity[i]=(angularVelocity[i]+spec.torque()/spec.angularInertia()*dt)*damping;twist[i]+=angularVelocity[i]*dt;}twist[0]=0;
        Arrays.fill(stretchLambda,0);Arrays.fill(bendLambda,0);Arrays.fill(twistLambda,0);
        double length=spec.length()/(n-1),sa=spec.stretchCompliance()/(dt*dt),ba=spec.bendCompliance()/(dt*dt),ta=spec.twistCompliance()/(dt*dt);
        for(int iteration=0;iteration<spec.iterations();iteration++) {
            if(cosserat!=null)cosserat.solve(positions,dt);
            else {
            for(int i=0;i<n-1;i++)distanceConstraint(i,i+1,length,sa,stretchLambda,i);
            for(int i=0;i<n-2;i++)distanceConstraint(i,i+2,length*2,ba,bendLambda,i);
            for(int i=0;i<twist.length-1;i++){double wa=i==0?0:1/spec.angularInertia(),wb=1/spec.angularInertia();double c=twist[i+1]-twist[i]-spec.restTwist(),dl=(-c-ta*twistLambda[i])/(wa+wb+ta);twistLambda[i]+=dl;twist[i]-=wa*dl;twist[i+1]+=wb*dl;}
            }
            if(spec.softBody().worldCollision()&&worldCollisions!=null)for(int i=1;i<n;i++)worldCollisions.resolve(positions,previous,i*3,spec.softBody().thickness(),spec.softBody().friction());
            if(!spec.colliders().isEmpty()){var colliders=spec.colliders();int cCount=colliders.size();for(int i=1;i<n;i++){int o=i*3;for(int c=0;c<cCount;c++)colliders.get(c).resolveXpbd(positions,previous,o);}}
        }
        for(int i=1;i<n;i++)for(int a=0;a<3;a++){int o=i*3+a;velocities[o]=(positions[o]-previous[o])/dt;}
        for(int i=1;i<twist.length;i++)angularVelocity[i]=(twist[i]-previousTwist[i])/dt;
        if(cosserat!=null){cosserat.finish(dt,right,up,tangents);for(int i=0;i<twist.length;i++)angularVelocity[i]=cosserat.angularVelocity[i*3+2];}
    }
    private void distanceConstraint(int a,int b,double rest,double compliance,double[] lambdas,int index) {
        int p=a*3,q=b*3;double x=positions[q]-positions[p],y=positions[q+1]-positions[p+1],z=positions[q+2]-positions[p+2],d=Math.sqrt(x*x+y*y+z*z);
        if(d<1e-12)return;double wa=inverseMass(a),wb=inverseMass(b),dl=(-(d-rest)-compliance*lambdas[index])/(wa+wb+compliance);lambdas[index]+=dl;
        double s=dl/d;positions[p]-=wa*x*s;positions[p+1]-=wa*y*s;positions[p+2]-=wa*z*s;positions[q]+=wb*x*s;positions[q+1]+=wb*y*s;positions[q+2]+=wb*z*s;
    }
    private void updateFrames() {
        if(cosserat!=null){cosserat.frames(right,up,tangents);return;}
        int n=spec.nodes();for(int i=0;i<n;i++){int a=Math.max(0,i-1)*3,b=Math.min(n-1,i+1)*3,o=i*3;double x=positions[b]-positions[a],y=positions[b+1]-positions[a+1],z=positions[b+2]-positions[a+2],d=Math.sqrt(x*x+y*y+z*z);tangents[o]=d>1e-12?x/d:dirX;tangents[o+1]=d>1e-12?y/d:dirY;tangents[o+2]=d>1e-12?z/d:dirZ;}
        right[0]=upX;right[1]=upY;right[2]=upZ;RotationMinimizingFrames.build(positions,tangents,right,up,n,false);
        for(int i=0;i<n;i++){int o=i*3;double a=twist[Math.min(i,twist.length-1)],c=Math.cos(a),s=Math.sin(a),x=right[o],y=right[o+1],z=right[o+2];right[o]=c*x+s*up[o];right[o+1]=c*y+s*up[o+1];right[o+2]=c*z+s*up[o+2];up[o]=c*up[o]-s*x;up[o+1]=c*up[o+1]-s*y;up[o+2]=c*up[o+2]-s*z;}
    }
    /** Caller-owned complete adapter state, including attachment basis and pending anchor. */
    public int stateSize(){return positions.length*2+twist.length*2+11+(cosserat==null?0:cosserat.stateSize());}
    public double[] saveState(){double[] out=new double[stateSize()];saveState(out);return out;}
    public void saveState(double[] out){
        if(out.length!=stateSize())throw new IllegalArgumentException("Rod state layout");int o=0;
        System.arraycopy(positions,0,out,o,positions.length);o+=positions.length;System.arraycopy(velocities,0,out,o,velocities.length);o+=velocities.length;
        System.arraycopy(twist,0,out,o,twist.length);o+=twist.length;System.arraycopy(angularVelocity,0,out,o,angularVelocity.length);o+=angularVelocity.length;
        out[o++]=anchorX;out[o++]=anchorY;out[o++]=anchorZ;out[o++]=dirX;out[o++]=dirY;out[o++]=dirZ;out[o++]=upX;out[o++]=upY;out[o++]=upZ;out[o++]=time;out[o]=initialized?1:0;
        if(cosserat!=null)cosserat.save(out,o+1);
    }
    public void restoreState(double[] in){
        if(in.length!=stateSize())throw new IllegalArgumentException("Rod state layout");for(double v:in)if(!Double.isFinite(v))throw new IllegalArgumentException("Finite rod state required");
        int header=positions.length*2+twist.length*2;if(in[header+9]<0||(in[header+10]!=0&&in[header+10]!=1))throw new IllegalArgumentException("Invalid rod clock or initialization flag");
        setBasis(in[header+3],in[header+4],in[header+5],in[header+6],in[header+7],in[header+8]);int o=0;
        System.arraycopy(in,o,positions,0,positions.length);o+=positions.length;System.arraycopy(in,o,velocities,0,velocities.length);o+=velocities.length;
        System.arraycopy(in,o,twist,0,twist.length);o+=twist.length;System.arraycopy(in,o,angularVelocity,0,angularVelocity.length);o+=angularVelocity.length;
        anchorX=in[o++];anchorY=in[o++];anchorZ=in[o++];time=in[o+6];initialized=in[o+7]==1;if(cosserat!=null)cosserat.restore(in,o+8);if(initialized)updateFrames();
    }
}
