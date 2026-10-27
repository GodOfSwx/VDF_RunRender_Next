package dev.archetype.vfx.core;

/** Caller-owned double-precision AABB. Incomplete bounds must never be used to cull an effect. */
public final class Bounds3 {
    public double minX,minY,minZ,maxX,maxY,maxZ;
    private boolean complete;
    public Bounds3(){clear();}
    public void clear(){minX=minY=minZ=Double.POSITIVE_INFINITY;maxX=maxY=maxZ=Double.NEGATIVE_INFINITY;complete=true;}
    public boolean isEmpty(){return minX>maxX||minY>maxY||minZ>maxZ;}
    public boolean isComplete(){return complete;}
    public void markIncomplete(){complete=false;}
    public void include(double x,double y,double z) {
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)){complete=false;return;}
        minX=Math.min(minX,x);minY=Math.min(minY,y);minZ=Math.min(minZ,z);
        maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);maxZ=Math.max(maxZ,z);
    }
    public void includeSphere(double x,double y,double z,double radius) {
        if(!Double.isFinite(radius)||radius<0){complete=false;return;}
        include(x-radius,y-radius,z-radius);include(x+radius,y+radius,z+radius);
    }
    public void include(Bounds3 other) {
        if(!other.complete)complete=false;
        if(!other.isEmpty()){include(other.minX,other.minY,other.minZ);include(other.maxX,other.maxY,other.maxZ);}
    }
    public void set(Bounds3 other) {clear();include(other);}
    public boolean contains(double x,double y,double z) {
        return x>=minX&&x<=maxX&&y>=minY&&y<=maxY&&z>=minZ&&z<=maxZ;
    }
    /** Bounds a cubic exactly per axis, including interior extrema. */
    public void includeBezier(Model.Segment s) {
        include(s.p0().x(),s.p0().y(),s.p0().z());include(s.p3().x(),s.p3().y(),s.p3().z());
        for(int axis=0;axis<3;axis++) {
            double a=coordinate(s.p0(),axis),b=coordinate(s.p1(),axis),c=coordinate(s.p2(),axis),d=coordinate(s.p3(),axis);
            double scale=Math.max(Math.max(Math.abs(a),Math.abs(b)),Math.max(Math.abs(c),Math.abs(d)));
            if(scale==0)continue;
            a/=scale;b/=scale;c/=scale;d/=scale;
            double qa=-a+3*b-3*c+d,qb=2*(a-2*b+c),qc=b-a;
            if(qa==0) {if(qb!=0)includeAt(s,-qc/qb);}
            else {
                double discriminant=qb*qb-4*qa*qc;
                if(discriminant>=0) {
                    double root=Math.sqrt(discriminant),q=-.5*(qb+Math.copySign(root,qb));
                    if(q==0)includeAt(s,-qb/(2*qa));
                    else {includeAt(s,q/qa);includeAt(s,qc/q);}
                }
            }
        }
    }
    private void includeAt(Model.Segment s,double t) {
        if(t<=0||t>=1)return;
        double v=1-t,a=v*v*v,b=3*v*v*t,c=3*v*t*t,d=t*t*t;
        include(a*s.p0().x()+b*s.p1().x()+c*s.p2().x()+d*s.p3().x(),
                a*s.p0().y()+b*s.p1().y()+c*s.p2().y()+d*s.p3().y(),
                a*s.p0().z()+b*s.p1().z()+c*s.p2().z()+d*s.p3().z());
    }
    private static double coordinate(Model.Vec3 p,int axis){return axis==0?p.x():axis==1?p.y():p.z();}
}
