package dev.archetype.vfx.core;
import java.util.Arrays;

/** Quaternion material directors with coupled 3x3 XPBD stretch/shear and bend/twist blocks. */
final class CosseratRodSolver {
    final double[] orientation,angularVelocity;
    private final double[] previous,stretchLambda,bendLambda,stretchCompliance=new double[9],bendCompliance=new double[9];
    private final double[] r=new double[9],g0=new double[9],g1=new double[9],system=new double[9],rhs=new double[3],delta=new double[3],value=new double[3],rotation=new double[3];
    private RodSpec spec;
    CosseratRodSolver(RodSpec spec){int n=spec.nodes()-1;orientation=new double[n*4];angularVelocity=new double[n*3];previous=new double[n*4];stretchLambda=new double[n*3];bendLambda=new double[Math.max(0,n-1)*3];for(int i=3;i<orientation.length;i+=4)orientation[i]=previous[i]=1;configure(spec);}
    void configure(RodSpec s){spec=s;s.cosserat().stretchShear().inverseInto(stretchCompliance);s.cosserat().bendTwist().inverseInto(bendCompliance);}
    private void basis(double dx,double dy,double dz,double ux,double uy,double uz) {
        double dot=dx*ux+dy*uy+dz*uz;ux-=dot*dx;uy-=dot*dy;uz-=dot*dz;double len=Math.sqrt(ux*ux+uy*uy+uz*uz);
        if(len<1e-12){ux=Math.abs(dx)<.9?1:0;uy=Math.abs(dx)<.9?0:1;uz=0;dot=ux*dx+uy*dy;ux-=dot*dx;uy-=dot*dy;uz-=dot*dz;len=Math.sqrt(ux*ux+uy*uy+uz*uz);}
        ux/=len;uy/=len;uz/=len;double vx=dy*uz-dz*uy,vy=dz*ux-dx*uz,vz=dx*uy-dy*ux;
        r[0]=ux;r[3]=uy;r[6]=uz;r[1]=vx;r[4]=vy;r[7]=vz;r[2]=dx;r[5]=dy;r[8]=dz;
    }
    void reset(double dx,double dy,double dz,double ux,double uy,double uz) {
        basis(dx,dy,dz,ux,uy,uz);QuaternionRodMath.fromMatrix(r,orientation,0);
        for(int i=1;i<spec.nodes()-1;i++){System.arraycopy(orientation,0,orientation,i*4,4);QuaternionRodMath.rotate(orientation,i*4,0,0,spec.restTwist()*i);}
        Arrays.fill(angularVelocity,0);
    }
    void predict(double dt,double dx,double dy,double dz,double ux,double uy,double uz) {
        System.arraycopy(orientation,0,previous,0,orientation.length);basis(dx,dy,dz,ux,uy,uz);QuaternionRodMath.fromMatrix(r,orientation,0);
        double damping=Math.exp(-spec.damping()*dt);
        for(int i=1;i<spec.nodes()-1;i++){int o=i*3;angularVelocity[o]*=damping;angularVelocity[o+1]*=damping;angularVelocity[o+2]=(angularVelocity[o+2]+spec.torque()/spec.angularInertia()*dt)*damping;QuaternionRodMath.rotate(orientation,i*4,angularVelocity[o]*dt,angularVelocity[o+1]*dt,angularVelocity[o+2]*dt);}
        Arrays.fill(stretchLambda,0);Arrays.fill(bendLambda,0);
    }
    void solve(double[] p,double dt) {
        double length=spec.length()/(spec.nodes()-1),invLength=1/length,invDt2=1/(dt*dt*length),mass=spec.nodes()/spec.mass(),inertia=1/spec.angularInertia();
        for(int i=0;i<spec.nodes()-1;i++) {
            QuaternionRodMath.matrix(orientation,i*4,r);int a=i*3,b=a+3;
            double x=(p[b]-p[a])*invLength,y=(p[b+1]-p[a+1])*invLength,z=(p[b+2]-p[a+2])*invLength;
            double sx=r[0]*x+r[3]*y+r[6]*z,sy=r[1]*x+r[4]*y+r[7]*z,sz=r[2]*x+r[5]*y+r[8]*z;
            Arrays.fill(g0,0);g0[1]=-sz;g0[2]=sy;g0[3]=sz;g0[5]=-sx;g0[6]=-sy;g0[7]=sx;
            double wa=i==0?0:mass,wb=mass,wq=i==0?0:inertia;
            value[0]=sx;value[1]=sy;value[2]=sz-1;
            block(value,stretchLambda,i*3,stretchCompliance,invDt2,g0,wq,null,0,(wa+wb)*invLength*invLength);
            for(int axis=0;axis<3;axis++){double shift=(r[axis*3]*delta[0]+r[axis*3+1]*delta[1]+r[axis*3+2]*delta[2])*invLength;p[a+axis]-=wa*shift;p[b+axis]+=wb*shift;}
            rotateCorrection(i,g0,wq);
        }
        for(int i=0;i<spec.nodes()-2;i++) {
            QuaternionRodMath.relativeLog(orientation,i*4,orientation,(i+1)*4,value);
            QuaternionRodMath.logJacobian(value[0],value[1],value[2],false,g0);QuaternionRodMath.logJacobian(value[0],value[1],value[2],true,g1);
            for(int j=0;j<9;j++){g0[j]*=-invLength;g1[j]*=invLength;}
            for(int j=0;j<3;j++)value[j]*=invLength;value[2]-=spec.restTwist()*invLength;
            double wa=i==0?0:inertia,wb=inertia;
            block(value,bendLambda,i*3,bendCompliance,invDt2,g0,wa,g1,wb,0);rotateCorrection(i,g0,wa);rotateCorrection(i+1,g1,wb);
        }
    }
    private void block(double[] c,double[] lambda,int o,double[] compliance,double invDt2,double[] a,double wa,double[] b,double wb,double positionTerm) {
        for(int row=0;row<3;row++) {
            rhs[row]=-c[row];for(int col=0;col<3;col++) {
                double sum=0;for(int k=0;k<3;k++)sum+=wa*a[row*3+k]*a[col*3+k]+(b==null?0:wb*b[row*3+k]*b[col*3+k]);
                system[row*3+col]=sum+compliance[row*3+col]*invDt2+(row==col?positionTerm:0);
                rhs[row]-=compliance[row*3+col]*invDt2*lambda[o+col];
            }
        }
        if(!QuaternionRodMath.solve(system,rhs,delta))Arrays.fill(delta,0);for(int j=0;j<3;j++)lambda[o+j]+=delta[j];
    }
    private void rotateCorrection(int segment,double[] gradient,double inverseInertia) {
        for(int j=0;j<3;j++)rotation[j]=inverseInertia*(gradient[j]*delta[0]+gradient[3+j]*delta[1]+gradient[6+j]*delta[2]);
        QuaternionRodMath.rotate(orientation,segment*4,rotation[0],rotation[1],rotation[2]);
    }
    void finish(double dt,double[] right,double[] up,double[] tangent) {
        for(int i=0;i<spec.nodes()-1;i++){QuaternionRodMath.relativeLog(previous,i*4,orientation,i*4,value);for(int j=0;j<3;j++)angularVelocity[i*3+j]=value[j]/dt;}
        frames(right,up,tangent);
    }
    void frames(double[] right,double[] up,double[] tangent) {
        for(int i=0;i<spec.nodes();i++){QuaternionRodMath.matrix(orientation,Math.min(i,spec.nodes()-2)*4,r);for(int j=0;j<3;j++){right[i*3+j]=r[j*3];up[i*3+j]=r[j*3+1];tangent[i*3+j]=r[j*3+2];}}
    }
    int stateSize(){return orientation.length+angularVelocity.length;}
    int save(double[] out,int o){System.arraycopy(orientation,0,out,o,orientation.length);o+=orientation.length;System.arraycopy(angularVelocity,0,out,o,angularVelocity.length);return o+angularVelocity.length;}
    void restore(double[] in,int o){System.arraycopy(in,o,orientation,0,orientation.length);o+=orientation.length;System.arraycopy(in,o,angularVelocity,0,angularVelocity.length);for(int j=0;j<orientation.length;j+=4)QuaternionRodMath.normalize(orientation,j);}
}
