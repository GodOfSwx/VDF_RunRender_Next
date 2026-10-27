package dev.archetype.vfx.core;

/** Bounded piecewise-linear closest-point queries over a cached spline; no runtime allocations. */
public final class SplineTubeField {
    private SplineFlowSpec spec;
    private Model.Path path;
    private double closestProgress;
    private double closestDistanceSquared;
    public double closestDistanceSquared(){return closestDistanceSquared;}
    public double closestProgress(){return closestProgress;}
    private final double[] local,world;
    private final double[] transform={1,0,0,0,1,0,0,0,1,0,0,0};
    public SplineTubeField(SplineFlowSpec spec,Model.Path path) {
        this.spec=spec;local=new double[(spec.samples()+1)*3];world=new double[local.length];reconfigure(spec,path);
    }
    public void reconfigure(SplineFlowSpec value,Model.Path curve) {
        if(value.samples()!=local.length/3-1)throw new CoreException("CORE_LAYOUT_UPDATE","flow_field.samples","Sample capacity cannot change while running");
        if(curve==null)throw new CoreException("CORE_SPLINE_FLOW","flow_field.path","Unknown flow path: "+value.path());
        spec=value;path=curve;
        for(int i=0;i<=spec.samples();i++)path.evaluateInto(i/(double)spec.samples(),local,i*3);
        rebuildWorld();
    }
    public void setTransform(double x,double y,double z,double m00,double m01,double m02,double m10,double m11,double m12,double m20,double m21,double m22) {
        boolean localSpace=path.space()!=Model.Space.WORLD;
        transform[0]=localSpace?m00:1;transform[3]=localSpace?m01:0;transform[6]=localSpace?m02:0;
        transform[1]=localSpace?m10:0;transform[4]=localSpace?m11:1;transform[7]=localSpace?m12:0;
        transform[2]=localSpace?m20:0;transform[5]=localSpace?m21:0;transform[8]=localSpace?m22:1;
        transform[9]=x;transform[10]=y;transform[11]=z;rebuildWorld();
    }
    private void rebuildWorld(){for(int i=0;i<local.length;i+=3)for(int j=0;j<3;j++)world[i+j]=transform[9+j]+transform[j]*local[i]+transform[3+j]*local[i+1]+transform[6+j]*local[i+2];}
    public void accelerationInto(double px,double py,double pz,double[] out) {
        double best=Double.POSITIVE_INFINITY,qx=0,qy=0,qz=0,tx=0,ty=0,tz=1;closestProgress=0;
        for(int i=0;i<world.length-3;i+=3) {
            double dx=world[i+3]-world[i],dy=world[i+4]-world[i+1],dz=world[i+5]-world[i+2],length=dx*dx+dy*dy+dz*dz;
            if(length<1e-18)continue;
            double u=Math.clamp(((px-world[i])*dx+(py-world[i+1])*dy+(pz-world[i+2])*dz)/length,0,1);
            double x=world[i]+u*dx,y=world[i+1]+u*dy,z=world[i+2]+u*dz;
            double r2=(px-x)*(px-x)+(py-y)*(py-y)+(pz-z)*(pz-z);
            if(r2<best){best=r2;closestProgress=(i/3+u)/spec.samples();qx=x;qy=y;qz=z;double inv=1/Math.sqrt(length);tx=dx*inv;ty=dy*inv;tz=dz*inv;}
        }
        out[0]=out[1]=out[2]=0;
        closestDistanceSquared=best;
        if(best>=spec.radius()*spec.radius()||!Double.isFinite(best))return;
        double rx=px-qx,ry=py-qy,rz=pz-qz,dot=rx*tx+ry*ty+rz*tz;rx-=dot*tx;ry-=dot*ty;rz-=dot*tz;
        double falloff=1-Math.sqrt(best)/spec.radius(),spin=spec.swirl()/spec.radius();
        out[0]=falloff*(-spec.attraction()*rx+spec.forward()*tx+spin*(ty*rz-tz*ry));
        out[1]=falloff*(-spec.attraction()*ry+spec.forward()*ty+spin*(tz*rx-tx*rz));
        out[2]=falloff*(-spec.attraction()*rz+spec.forward()*tz+spin*(tx*ry-ty*rx));
        double magnitude=Math.sqrt(out[0]*out[0]+out[1]*out[1]+out[2]*out[2]);
        if(magnitude>spec.maxAcceleration())for(int j=0;j<3;j++)out[j]*=spec.maxAcceleration()/magnitude;
    }
}
