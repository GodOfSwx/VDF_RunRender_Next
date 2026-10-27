package dev.archetype.vfx.core;

/** Regular finite-core poloidal circulation; a velocity target is relaxed into acceleration. */
public final class ToroidalVortexField {
    private ToroidalVortexSpec spec;
    private final AffineFieldFrame frame=new AffineFieldFrame();
    public ToroidalVortexField(ToroidalVortexSpec spec){this.spec=spec;setTransform(0,0,0,1,0,0,0,1,0,0,0,1);}
    public void reconfigure(ToroidalVortexSpec next){spec=next;}
    public void setTransform(double x,double y,double z,double a,double b,double c,double d,double e,double f,double g,double h,double i) {
        frame.set(spec.space()==Model.Space.LOCAL,x,y,z,a,b,c,d,e,f,g,h,i);
    }
    public void accelerationInto(double x,double y,double z,double vx,double vy,double vz,double time,double[] out) {
        if(!frame.valid){out[0]=out[1]=out[2]=0;return;}
        double[] m=frame.matrix,inv=frame.inverse;
        double px=x-frame.x,py=y-frame.y,pz=z-frame.z;
        x=inv[0]*px+inv[1]*py+inv[2]*pz;y=inv[3]*px+inv[4]*py+inv[5]*pz;z=inv[6]*px+inv[7]*py+inv[8]*pz;
        px=vx;py=vy;pz=vz;vx=inv[0]*px+inv[1]*py+inv[2]*pz;vy=inv[3]*px+inv[4]*py+inv[5]*pz;vz=inv[6]*px+inv[7]*py+inv[8]*pz;
        double cx=spec.center().x(),cy=spec.center().y(),cz=spec.center().z(),ux=spec.axis().x(),uy=spec.axis().y(),uz=spec.axis().z();
        double t=Math.max(0,time),travel=spec.translationSpeed()*t;
        double dx=x-cx-ux*travel,dy=y-cy-uy*travel,dz=z-cz-uz*travel;
        double height=dx*ux+dy*uy+dz*uz,rx=dx-height*ux,ry=dy-height*uy,rz=dz-height*uz;
        double r=Math.sqrt(rx*rx+ry*ry+rz*rz),q=r-spec.radius()-spec.expansionSpeed()*t,core=spec.coreRadius();
        double rho2=q*q+height*height;
        if(r<1e-12||rho2>=core*core){out[0]=out[1]=out[2]=0;return;}
        double weight=1-rho2/(core*core);weight*=weight;
        double radial=-height*spec.circulation()/core+spec.expansionSpeed(),axial=q*spec.circulation()/core+spec.translationSpeed();
        double k=weight/spec.responseTime();
        double ax=(radial*rx/r+axial*ux-vx)*k,ay=(radial*ry/r+axial*uy-vy)*k,az=(radial*rz/r+axial*uz-vz)*k;
        px=ax;py=ay;pz=az;ax=m[0]*px+m[1]*py+m[2]*pz;ay=m[3]*px+m[4]*py+m[5]*pz;az=m[6]*px+m[7]*py+m[8]*pz;
        double n=Math.sqrt(ax*ax+ay*ay+az*az),limit=n>spec.maxAcceleration()?spec.maxAcceleration()/n:1;
        out[0]=ax*limit;out[1]=ay*limit;out[2]=az*limit;
    }
}
