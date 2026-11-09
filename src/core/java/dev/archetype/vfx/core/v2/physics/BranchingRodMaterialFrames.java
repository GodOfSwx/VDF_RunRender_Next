package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.QuaternionRodMath;
import java.util.Arrays;

/** Segment material directors and body angular velocities for tensor junctions.
 * Point pinning does not clamp a material frame: call pin() for a welded orientation anchor.
 */
public final class BranchingRodMaterialFrames {
    private double[] orientation = new double[64], previous = new double[64], angularVelocity = new double[48];
    private double[] stretchLambda = new double[48], restRelative = new double[64];
    private boolean[] enabled = new boolean[16], pinned = new boolean[16];
    private int[] component = new int[16], queue = new int[16];
    private boolean bootstrapped;
    private boolean hasMaterial;
    private final double[] r = new double[9], a = new double[9], b = new double[9];
    private final double[] system = new double[9], rhs = new double[3], delta = new double[3], value = new double[3];
    private final double[] rotation = new double[3], quaternion = new double[4];
    private double invDt2;

    private void ensure(int segments, int junctions) {
        if (enabled.length < segments) {
            int n=Math.max(segments, enabled.length*2);
            enabled=Arrays.copyOf(enabled,n); pinned=Arrays.copyOf(pinned,n);
            component=Arrays.copyOf(component,n);queue=Arrays.copyOf(queue,n);
            orientation=Arrays.copyOf(orientation,n*4); previous=Arrays.copyOf(previous,n*4);
            angularVelocity=Arrays.copyOf(angularVelocity,n*3); stretchLambda=Arrays.copyOf(stretchLambda,n*3);
        }
        if(restRelative.length<junctions*4) restRelative=Arrays.copyOf(restRelative,Math.max(junctions*4,restRelative.length*2));
    }

    void reset() { Arrays.fill(enabled,false); Arrays.fill(pinned,false); bootstrapped=false;hasMaterial=false; }

    void addJunction(BranchingCosseratRod rod, int junction) {
        ensure(rod.segmentCount,rod.junctionCount);
        int offset=junction*3;
        enable(rod,rod.junctionSegA[junction],rod.junctionRestNormal[offset],rod.junctionRestNormal[offset+1],rod.junctionRestNormal[offset+2]);
        enable(rod,rod.junctionSegB[junction],rod.junctionRestNormal[offset],rod.junctionRestNormal[offset+1],rod.junctionRestNormal[offset+2]);
        relativeQuaternion(rod.junctionSegA[junction],rod.junctionSegB[junction]);
        System.arraycopy(quaternion,0,restRelative,junction*4,4);
    }

    private void enable(BranchingCosseratRod rod,int segment,double nx,double ny,double nz) {
        if(enabled[segment]) return;
        int i=rod.segNodeA[segment],j=rod.segNodeB[segment];
        basis(rod.posX[j]-rod.posX[i],rod.posY[j]-rod.posY[i],rod.posZ[j]-rod.posZ[i],nx,ny,nz,r);
        QuaternionRodMath.fromMatrix(r,orientation,segment*4);
        System.arraycopy(orientation,segment*4,previous,segment*4,4);
        Arrays.fill(angularVelocity,segment*3,segment*3+3,0);
        enabled[segment]=true;
        hasMaterial=true;
    }

    // Columns: in-plane bend axis, second transverse axis, tangent.
    private static void basis(double dx,double dy,double dz,double nx,double ny,double nz,double[] out) {
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(length<1e-12) throw new IllegalArgumentException("Material frame requires a nonzero segment");
        dx/=length;dy/=length;dz/=length;
        double dot=nx*dx+ny*dy+nz*dz;nx-=dot*dx;ny-=dot*dy;nz-=dot*dz;
        length=Math.sqrt(nx*nx+ny*ny+nz*nz);
        if(length<1e-12) {
            nx=Math.abs(dx)<.9?1:0;ny=Math.abs(dx)<.9?0:1;nz=0;
            dot=nx*dx+ny*dy;nx-=dot*dx;ny-=dot*dy;nz-=dot*dz;
            length=Math.sqrt(nx*nx+ny*ny+nz*nz);
        }
        nx/=length;ny/=length;nz/=length;
        out[0]=nx;out[3]=ny;out[6]=nz;
        out[1]=dy*nz-dz*ny;out[4]=dz*nx-dx*nz;out[7]=dx*ny-dy*nx;
        out[2]=dx;out[5]=dy;out[8]=dz;
    }

    public void pin(int segment,boolean clamp) {
        if(segment<0 || segment>=enabled.length || !enabled[segment]) throw new IllegalArgumentException("No material frame for segment");
        pinned[segment]=clamp;
    }
    public double quaternion(int segment,int component) { return orientation[segment*4+component]; }
    public double angularVelocity(int segment,int axis) { return angularVelocity[segment*3+axis]; }
    /** Applies a material-local orientation perturbation, including twist about local Z. */
    public void rotateLocal(int segment,double x,double y,double z) {
        if(segment<0 || segment>=enabled.length || !enabled[segment]) throw new IllegalArgumentException("No material frame for segment");
        QuaternionRodMath.rotate(orientation,segment*4,x,y,z);
    }

    /** Rotates all material frames in world space. Use alongside a rigid transform of node state. */
    public void rotateWorld(double x,double y,double z) {
        quaternion[0]=quaternion[1]=quaternion[2]=0;quaternion[3]=1;
        QuaternionRodMath.rotate(quaternion,0,x,y,z);
        for(int s=0;s<enabled.length;s++) if(enabled[s]) {
            leftMultiply(quaternion,orientation,s*4);leftMultiply(quaternion,previous,s*4);
        }
    }
    private static void leftMultiply(double[] q,double[] target,int o) {
        double x=target[o],y=target[o+1],z=target[o+2],w=target[o+3];
        target[o]=q[3]*x+q[0]*w+q[1]*z-q[2]*y;
        target[o+1]=q[3]*y-q[0]*z+q[1]*w+q[2]*x;
        target[o+2]=q[3]*z+q[0]*y-q[1]*x+q[2]*w;
        target[o+3]=q[3]*w-q[0]*x-q[1]*y-q[2]*z;
        QuaternionRodMath.normalize(target,o);
    }

    // Infer each connected component's initial placement. Thereafter directors
    // are independent simulation state; node-only edits do not encode material twist.
    private void bootstrap(BranchingCosseratRod rod) {
        if(bootstrapped) return;
        Arrays.fill(component,0,rod.segmentCount,-1);
        for(int seed=0;seed<rod.segmentCount;seed++) if(rod.segActive[seed] && component[seed]<0) {
            int count=1;queue[0]=seed;component[seed]=seed;
            for(int read=0;read<count;read++) {
                int s=queue[read],na=rod.segNodeA[s],nb=rod.segNodeB[s];
                for(int t=0;t<rod.segmentCount;t++) if(rod.segActive[t] && component[t]<0
                        && (rod.segNodeA[t]==na || rod.segNodeA[t]==nb || rod.segNodeB[t]==na || rod.segNodeB[t]==nb)) {
                    component[t]=seed;queue[count++]=t;
                }
            }
            boolean clamped=false;
            for(int i=0;i<count;i++) clamped|=enabled[queue[i]] && pinned[queue[i]];
            if(clamped) continue;
            boolean fitted=false;
            for(int j=0;j<rod.junctionCount;j++) if(rod.junctionActive[j] && rod.junctionStiffness[j]!=null
                    && component[rod.junctionSegA[j]]==seed && fitJunctionRotation(rod,j)) { fitted=true;break; }
            if(!fitted) {
                for(int i=0;i<count;i++) if(enabled[queue[i]] && fitSegmentRotation(rod,queue[i])) { fitted=true;break; }
            }
            if(fitted) for(int i=0;i<count;i++) if(enabled[queue[i]]) leftMultiply(quaternion,orientation,queue[i]*4);
        }
        bootstrapped=true;
    }

    private boolean fitJunctionRotation(BranchingCosseratRod rod,int j) {
            int sa=rod.junctionSegA[j],sb=rod.junctionSegB[j];
            QuaternionRodMath.matrix(orientation,sa*4,a);QuaternionRodMath.matrix(orientation,sb*4,b);
            double ax=a[2],ay=a[5],az=a[8],bx=b[2],by=b[5],bz=b[8];
            double nx=ay*bz-az*by,ny=az*bx-ax*bz,nz=ax*by-ay*bx;
            if(nx*nx+ny*ny+nz*nz<1e-20) return false;
            basis(ax,ay,az,nx,ny,nz,a);
            int ia=rod.segNodeA[sa],ja=rod.segNodeB[sa],ib=rod.segNodeA[sb],jb=rod.segNodeB[sb];
            ax=rod.posX[ja]-rod.posX[ia];ay=rod.posY[ja]-rod.posY[ia];az=rod.posZ[ja]-rod.posZ[ia];
            bx=rod.posX[jb]-rod.posX[ib];by=rod.posY[jb]-rod.posY[ib];bz=rod.posZ[jb]-rod.posZ[ib];
            nx=ay*bz-az*by;ny=az*bx-ax*bz;nz=ax*by-ay*bx;
            if(nx*nx+ny*ny+nz*nz<1e-20) return false;
            basis(ax,ay,az,nx,ny,nz,b);
            for(int row=0;row<3;row++) for(int col=0;col<3;col++) {
                r[row*3+col]=0;
                for(int k=0;k<3;k++) r[row*3+col]+=b[row*3+k]*a[col*3+k];
            }
            QuaternionRodMath.fromMatrix(r,quaternion,0);
            return true;
    }

    private boolean fitSegmentRotation(BranchingCosseratRod rod,int s) {
        QuaternionRodMath.matrix(orientation,s*4,r);
        int i=rod.segNodeA[s],j=rod.segNodeB[s];
        double x=rod.posX[j]-rod.posX[i],y=rod.posY[j]-rod.posY[i],z=rod.posZ[j]-rod.posZ[i];
        double length=Math.sqrt(x*x+y*y+z*z);if(length<1e-12) return false;
        x/=length;y/=length;z/=length;
        quaternion[0]=r[5]*z-r[8]*y;quaternion[1]=r[8]*x-r[2]*z;quaternion[2]=r[2]*y-r[5]*x;
        quaternion[3]=1+r[2]*x+r[5]*y+r[8]*z;
        if(quaternion[3]<1e-12) { quaternion[0]=r[0];quaternion[1]=r[3];quaternion[2]=r[6];quaternion[3]=0; }
        QuaternionRodMath.normalize(quaternion,0);return true;
    }

    void predict(BranchingCosseratRod rod,double dt) {
        if(!hasMaterial) return;
        if(rod.segmentCount>enabled.length) ensure(rod.segmentCount,rod.junctionCount);
        boolean any=false;for(int s=0;s<rod.segmentCount;s++) any|=enabled[s];
        if(!any) return;
        bootstrap(rod);invDt2=1/(dt*dt);
        double damping=Math.exp(-rod.damping*dt);
        for(int s=0;s<rod.segmentCount;s++) if(enabled[s] && rod.segActive[s]) {
            System.arraycopy(orientation,s*4,previous,s*4,4);
            for(int axis=0;axis<3;axis++) angularVelocity[s*3+axis]=pinned[s]?0:angularVelocity[s*3+axis]*damping;
            if(!pinned[s]) QuaternionRodMath.rotate(orientation,s*4,angularVelocity[s*3]*dt,angularVelocity[s*3+1]*dt,angularVelocity[s*3+2]*dt);
        }
    }
    void resetLambdas() { if(hasMaterial) Arrays.fill(stretchLambda,0); }

    private double inverseInertia(BranchingCosseratRod rod,int s) {
        if(pinned[s]) return 0;
        double length=rod.segRestLength[s];
        return 6*(rod.invMass[rod.segNodeA[s]]+rod.invMass[rod.segNodeB[s]])/(length*length);
    }

    void solveDirectors(BranchingCosseratRod rod) {
        if(!hasMaterial) return;
        for(int s=0;s<rod.segmentCount;s++) if(enabled[s] && rod.segActive[s]) {
            int i=rod.segNodeA[s],j=rod.segNodeB[s];
            double length=rod.segRestLength[s];if(length<1e-12) continue;
            QuaternionRodMath.matrix(orientation,s*4,r);
            double x=(rod.posX[j]-rod.posX[i])/length,y=(rod.posY[j]-rod.posY[i])/length,z=(rod.posZ[j]-rod.posZ[i])/length;
            double sx=r[0]*x+r[3]*y+r[6]*z,sy=r[1]*x+r[4]*y+r[7]*z,sz=r[2]*x+r[5]*y+r[8]*z;
            Arrays.fill(a,0);a[1]=-sz;a[2]=sy;a[3]=sz;a[5]=-sx;a[6]=-sy;a[7]=sx;
            value[0]=sx;value[1]=sy;value[2]=sz-1;
            double wa=rod.invMass[i],wb=rod.invMass[j],wq=inverseInertia(rod,s);
            double alpha=Math.max(1e-10,rod.stretchCompliance)*invDt2;
            for(int row=0;row<3;row++) {
                rhs[row]=-value[row]-alpha*stretchLambda[s*3+row];
                for(int col=0;col<3;col++) {
                    double sum=0;for(int k=0;k<3;k++) sum+=wq*a[row*3+k]*a[col*3+k];
                    system[row*3+col]=sum+(row==col?(wa+wb)/(length*length)+alpha:0);
                }
            }
            if(!QuaternionRodMath.solve(system,rhs,delta)) continue;
            for(int k=0;k<3;k++) stretchLambda[s*3+k]+=delta[k];
            for(int k=0;k<3;k++) rotation[k]=(r[k*3]*delta[0]+r[k*3+1]*delta[1]+r[k*3+2]*delta[2])/length;
            rod.posX[i]-=wa*rotation[0];rod.posY[i]-=wa*rotation[1];rod.posZ[i]-=wa*rotation[2];
            rod.posX[j]+=wb*rotation[0];rod.posY[j]+=wb*rotation[1];rod.posZ[j]+=wb*rotation[2];
            correctOrientation(s,a,wq);
        }
    }

    void solveJunction(BranchingCosseratRod rod,int j) {
        int sa=rod.junctionSegA[j],sb=rod.junctionSegB[j],o=j*3,co=j*9;
        relativeQuaternion(sa,sb);
        // Error rotation = relative * inverse(restRelative), expressed in segment A's frame.
        // Taking its log avoids subtracting principal logs across the +/-pi branch.
        int qo=j*4;
        double x=quaternion[0],y=quaternion[1],z=quaternion[2],w=quaternion[3];
        double rx=-restRelative[qo],ry=-restRelative[qo+1],rz=-restRelative[qo+2],rw=restRelative[qo+3];
        quaternion[0]=w*rx+x*rw+y*rz-z*ry;
        quaternion[1]=w*ry-x*rz+y*rw+z*rx;
        quaternion[2]=w*rz+x*ry-y*rx+z*rw;
        quaternion[3]=w*rw-x*rx-y*ry-z*rz;
        QuaternionRodMath.normalize(quaternion,0);
        double sign=quaternion[3]<0?-1:1;
        x=quaternion[0]*sign;y=quaternion[1]*sign;z=quaternion[2]*sign;w=quaternion[3]*sign;
        double norm=Math.sqrt(x*x+y*y+z*z),scale=norm>1e-12?2*Math.atan2(norm,w)/norm:2;
        value[0]=x*scale;value[1]=y*scale;value[2]=z*scale;
        QuaternionRodMath.logJacobian(value[0],value[1],value[2],false,a);
        QuaternionRodMath.logJacobian(value[0],value[1],value[2],true,b);
        QuaternionRodMath.matrix(restRelative,qo,r);
        for(int row=0;row<3;row++) for(int col=0;col<3;col++) {
            system[row*3+col]=0;
            for(int k=0;k<3;k++) system[row*3+col]+=b[row*3+k]*r[k*3+col];
        }
        System.arraycopy(system,0,b,0,9);
        for(int k=0;k<9;k++) a[k]=-a[k];
        double wa=inverseInertia(rod,sa),wb=inverseInertia(rod,sb);
        for(int row=0;row<3;row++) {
            rhs[row]=-value[row];
            for(int col=0;col<3;col++) {
                double sum=0;for(int k=0;k<3;k++) sum+=wa*a[row*3+k]*a[col*3+k]+wb*b[row*3+k]*b[col*3+k];
                double alpha=rod.junctionCompliance[co+row*3+col]*invDt2;
                system[row*3+col]=sum+alpha;
                rhs[row]-=alpha*rod.junctionLambda3D[o+col];
            }
        }
        if(!QuaternionRodMath.solve(system,rhs,delta)) return;
        for(int k=0;k<3;k++) rod.junctionLambda3D[o+k]+=delta[k];
        correctOrientation(sa,a,wa);correctOrientation(sb,b,wb);
    }

    private void relativeQuaternion(int sa,int sb) {
        int ao=sa*4,bo=sb*4;
        double ax=-orientation[ao],ay=-orientation[ao+1],az=-orientation[ao+2],aw=orientation[ao+3];
        double bx=orientation[bo],by=orientation[bo+1],bz=orientation[bo+2],bw=orientation[bo+3];
        quaternion[0]=aw*bx+ax*bw+ay*bz-az*by;
        quaternion[1]=aw*by-ax*bz+ay*bw+az*bx;
        quaternion[2]=aw*bz+ax*by-ay*bx+az*bw;
        quaternion[3]=aw*bw-ax*bx-ay*by-az*bz;
        QuaternionRodMath.normalize(quaternion,0);
    }
    private void correctOrientation(int s,double[] gradient,double inverseInertia) {
        if(inverseInertia==0) return;
        for(int k=0;k<3;k++) rotation[k]=inverseInertia*(gradient[k]*delta[0]+gradient[3+k]*delta[1]+gradient[6+k]*delta[2]);
        QuaternionRodMath.rotate(orientation,s*4,rotation[0],rotation[1],rotation[2]);
    }
    void finish(BranchingCosseratRod rod,double dt) {
        if(!hasMaterial) return;
        for(int s=0;s<rod.segmentCount;s++) if(enabled[s] && rod.segActive[s]) {
            QuaternionRodMath.relativeLog(previous,s*4,orientation,s*4,value);
            for(int k=0;k<3;k++) angularVelocity[s*3+k]=pinned[s]?0:value[k]/dt;
        }
    }
    public State save(int segments,int junctions) { return hasMaterial ? new State(this,segments,junctions) : null; }
    public void restore(State state) {
        ensure(state.enabled.length,state.restRelative.length/4);
        Arrays.fill(enabled,false);Arrays.fill(pinned,false);
        System.arraycopy(state.enabled,0,enabled,0,state.enabled.length);System.arraycopy(state.pinned,0,pinned,0,state.pinned.length);
        System.arraycopy(state.orientation,0,orientation,0,state.orientation.length);
        System.arraycopy(state.previous,0,previous,0,state.previous.length);
        System.arraycopy(state.angularVelocity,0,angularVelocity,0,state.angularVelocity.length);
        System.arraycopy(state.stretchLambda,0,stretchLambda,0,state.stretchLambda.length);
        System.arraycopy(state.restRelative,0,restRelative,0,state.restRelative.length);bootstrapped=state.bootstrapped;
        hasMaterial=false;for(boolean active:enabled) hasMaterial|=active;
    }
    public static final class State {
        private final double[] orientation,previous,angularVelocity,stretchLambda,restRelative;
        private final boolean[] enabled,pinned;
        private final boolean bootstrapped;
        private State(BranchingRodMaterialFrames f,int s,int j) {
            f.ensure(s,j);
            orientation=Arrays.copyOf(f.orientation,s*4);previous=Arrays.copyOf(f.previous,s*4);
            angularVelocity=Arrays.copyOf(f.angularVelocity,s*3);stretchLambda=Arrays.copyOf(f.stretchLambda,s*3);
            restRelative=Arrays.copyOf(f.restRelative,j*4);enabled=Arrays.copyOf(f.enabled,s);pinned=Arrays.copyOf(f.pinned,s);bootstrapped=f.bootstrapped;
        }
        public long estimatedBytes() { return orientation.length*8L+previous.length*8L+angularVelocity.length*8L+stretchLambda.length*8L+restRelative.length*8L+enabled.length+pinned.length+1; }

        /**
         * Writes this material state into a caller-owned diagnostic sink.
         *
         * <p>{@link #restore(State)} reads these arrays back when a rod is restored, so the
         * determinism comparator must be able to see them. Values are delivered one element at a
         * time: handing the arrays themselves to the caller would let a diagnostic path mutate
         * live checkpoint state through an otherwise private field. On-demand use only.
         */
        public void writeDiagnostics(DiagnosticSink sink) {
            java.util.Objects.requireNonNull(sink, "sink");
            writeDoubles(sink, "orientation", orientation);
            writeDoubles(sink, "previous", previous);
            writeDoubles(sink, "angularVelocity", angularVelocity);
            writeDoubles(sink, "stretchLambda", stretchLambda);
            writeDoubles(sink, "restRelative", restRelative);
            writeBooleans(sink, "enabled", enabled);
            writeBooleans(sink, "pinned", pinned);
            sink.bool("bootstrapped", bootstrapped);
        }

        private static void writeDoubles(DiagnosticSink sink, String name, double[] values) {
            sink.startDoubles(name, values.length);
            for (int i = 0; i < values.length; i++) sink.doubleValue(name, i, values[i]);
            sink.endDoubles(name);
        }

        private static void writeBooleans(DiagnosticSink sink, String name, boolean[] values) {
            sink.startBooleans(name, values.length);
            for (int i = 0; i < values.length; i++) sink.booleanValue(name, i, values[i]);
            sink.endBooleans(name);
        }
    }

    /**
     * Minimal value-only sink so {@link State} can be captured without exposing its arrays.
     *
     * <p>Every element arrives as a scalar, so an implementation cannot retain or mutate the
     * source storage.
     */
    public interface DiagnosticSink {
        void startDoubles(String name, int count);
        void doubleValue(String name, int index, double value);
        void endDoubles(String name);
        void startBooleans(String name, int count);
        void booleanValue(String name, int index, boolean value);
        void endBooleans(String name);
        void bool(String name, boolean value);
    }
}
