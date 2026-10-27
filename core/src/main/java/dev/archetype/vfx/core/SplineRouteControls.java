package dev.archetype.vfx.core;

/** Fixed knot budget for a variable waypoint route, retaining every waypoint exactly. */
public final class SplineRouteControls {
    private static final int ARC_LENGTH_SUBDIVISIONS=16;
    private SplineRouteControls() {}
    public static void write(double[] route,int routeOffset,int count,double[] out,int offset,int knots) {
        if(route==null || out==null || count<2 || count>knots || knots>SplineControlPoints.MAX_POINTS
                || routeOffset<0 || routeOffset>route.length-count*3 || offset<0 || offset>out.length-knots*3
                || route==out)
            throw new IllegalArgumentException("Distinct buffers and 2..24 waypoints within the knot budget required");
        for(int i=0;i<count;i++) {
            int p=routeOffset+i*3;
            for(int a=0;a<3;a++)if(!Double.isFinite(route[p+a]))throw new IllegalArgumentException("Finite route required");
            if(i>0) {
                double d=Math.hypot(Math.hypot(route[p]-route[p-3],route[p+1]-route[p-2]),route[p+2]-route[p-1]);
                if(!Double.isFinite(d)||d<1e-4)throw new IllegalArgumentException("Adjacent waypoints must be separated by at least 0.0001");
            }
        }
        double chord=Math.hypot(Math.hypot(route[routeOffset+(count-1)*3]-route[routeOffset],
                route[routeOffset+(count-1)*3+1]-route[routeOffset+1]),route[routeOffset+(count-1)*3+2]-route[routeOffset+2]);
        if(!Double.isFinite(chord)||chord<1e-4)throw new IllegalArgumentException("Open route with distinct endpoints required");
        int segments=count-1,totalIntervals=knots-1,extraIntervals=totalIntervals-segments;
        double maxLength=0,totalWeight=0;
        for(int leg=0;leg<segments;leg++)maxLength=Math.max(maxLength,estimatedCatmullLength(route,routeOffset,count,leg));
        for(int leg=0;leg<segments;leg++)totalWeight+=estimatedCatmullLength(route,routeOffset,count,leg)/maxLength;

        int assignedExtra=0,written=1;
        double cumulativeWeight=0;
        System.arraycopy(route,routeOffset,out,offset,3);
        for(int leg=0;leg<segments;leg++) {
            cumulativeWeight+=estimatedCatmullLength(route,routeOffset,count,leg)/maxLength;
            int cumulativeTarget=leg==segments-1?extraIntervals:
                    (int)Math.floor(extraIntervals*cumulativeWeight/totalWeight+0.5);
            cumulativeTarget=Math.min(extraIntervals,cumulativeTarget);
            int intervals=1+cumulativeTarget-assignedExtra,p=routeOffset+leg*3;
            assignedExtra=cumulativeTarget;
            for(int j=1;j<=intervals;j++,written++)for(int a=0;a<3;a++)
                out[offset+written*3+a]=j==intervals?route[p+3+a]:route[p+a]+(route[p+3+a]-route[p+a])*((double)j/intervals);
        }
    }

    /** Fixed quadrature of the waypoint Catmull-Rom span; bounded work and no per-update allocation. */
    private static double estimatedCatmullLength(double[] route,int offset,int count,int leg) {
        int p1=offset+leg*3,p2=p1+3;
        double x1=route[p1],y1=route[p1+1],z1=route[p1+2];
        double q2x=route[p2]-x1,q2y=route[p2+1]-y1,q2z=route[p2+2]-z1;
        double q0x=leg==0?-q2x:route[p1-3]-x1;
        double q0y=leg==0?-q2y:route[p1-2]-y1;
        double q0z=leg==0?-q2z:route[p1-1]-z1;
        double q3x=leg==count-2?q2x*2.0:route[p2+3]-x1;
        double q3y=leg==count-2?q2y*2.0:route[p2+4]-y1;
        double q3z=leg==count-2?q2z*2.0:route[p2+5]-z1;
        double previousX=0,previousY=0,previousZ=0,length=0;
        for(int sample=1;sample<=ARC_LENGTH_SUBDIVISIONS;sample++) {
            double t=(double)sample/ARC_LENGTH_SUBDIVISIONS,t2=t*t,t3=t2*t;
            double x=0.5*((-q0x+q2x)*t+(2*q0x+4*q2x-q3x)*t2+(-q0x-3*q2x+q3x)*t3);
            double y=0.5*((-q0y+q2y)*t+(2*q0y+4*q2y-q3y)*t2+(-q0y-3*q2y+q3y)*t3);
            double z=0.5*((-q0z+q2z)*t+(2*q0z+4*q2z-q3z)*t2+(-q0z-3*q2z+q3z)*t3);
            length+=Math.hypot(Math.hypot(x-previousX,y-previousY),z-previousZ);
            previousX=x;previousY=y;previousZ=z;
        }
        return length;
    }
}
