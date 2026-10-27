package dev.archetype.vfx.core.v2.collision;

/** Allocation-free outward-rounded projection bounds for linearly moving vertices. */
final class ProjectedCapsuleBound {
    private ProjectedCapsuleBound() {}

    /**
     * Bit-identical to Math.nextDown/nextUp, with a branchless sign adjustment
     * on the hot finite, nonzero path. Positive IEEE-754 encodings increase with
     * value; negative encodings run in reverse. Zeros and nonfinite values use
     * their specified special cases. No rounding step or enclosure is omitted.
     */
    static double down(double value) {
        long bits=Double.doubleToRawLongBits(value), magnitude=bits&Long.MAX_VALUE;
        if(magnitude==0) return -Double.MIN_VALUE;
        if(magnitude>=0x7ff0000000000000L) return Math.nextDown(value);
        return Double.longBitsToDouble(bits+((bits>>>63)*2-1));
    }

    static double up(double value) {
        long bits=Double.doubleToRawLongBits(value), magnitude=bits&Long.MAX_VALUE;
        if(magnitude==0) return Double.MIN_VALUE;
        if(magnitude>=0x7ff0000000000000L) return Math.nextUp(value);
        return Double.longBitsToDouble(bits+(1-(bits>>>63)*2));
    }

    // Each nonzero product and each sum is enclosed separately. In particular the
    // error is not estimated from the small result of a cancelling dot product.
    static double dotLower(double x, double y, double z, double nx, double ny, double nz) {
        return down(down(productLower(x, nx) + productLower(y, ny)) + productLower(z, nz));
    }

    static double dotUpper(double x, double y, double z, double nx, double ny, double nz) {
        return up(up(productUpper(x, nx) + productUpper(y, ny)) + productUpper(z, nz));
    }

    private static double productLower(double a, double b) {
        return a == 0 || b == 0 ? 0 : down(a * b);
    }

    private static double productUpper(double a, double b) {
        return a == 0 || b == 0 ? 0 : up(a * b);
    }

    static double radiusUpper(double radius, double nx, double ny, double nz) {
        double normSq = up(up(productUpper(nx,nx) + productUpper(ny,ny)) + productUpper(nz,nz));
        return productUpper(radius, up(Math.sqrt(normSq)));
    }

    private static double relativeLower(double p, double q, double n) {
        if (n == 0) return 0;
        double difference = n > 0 ? down(p-q) : up(p-q);
        return productLower(difference,n);
    }

    private static double relativeUpper(double p, double q, double n) {
        if (n == 0) return 0;
        double difference = n > 0 ? up(p-q) : down(p-q);
        return productUpper(difference,n);
    }

    private static double projectionLower(double px,double py,double pz,double qx,double qy,double qz,
            double nx,double ny,double nz) {
        return down(down(relativeLower(px,qx,nx)+relativeLower(py,qy,ny))
                +relativeLower(pz,qz,nz));
    }

    private static double projectionUpper(double px,double py,double pz,double qx,double qy,double qz,
            double nx,double ny,double nz) {
        return up(up(relativeUpper(px,qx,nx)+relativeUpper(py,qy,ny))
                +relativeUpper(pz,qz,nz));
    }

    /**
     * Support intervals certify two swept segments with three projections per
     * endpoint time instead of four endpoint pairs. Coordinates are relative to
     * A at each time, preserving the small gap under large world translations.
     * Each pairwise projection is affine, so separation at both endpoint times
     * proves separation throughout the linear sweep.
     */
    static boolean segmentsSeparatedWhole(double radius,double nx,double ny,double nz,
            double sx0,double sy0,double sz0,double ex0,double ey0,double ez0,
            double sx1,double sy1,double sz1,double ex1,double ey1,double ez1,
            double ax0,double ay0,double az0,double bx0,double by0,double bz0,
            double ax1,double ay1,double az1,double bx1,double by1,double bz1) {
        double r=radiusUpper(radius,nx,ny,nz);
        return r>0 && Double.isFinite(r)
                && segmentsSeparatedAt(r,nx,ny,nz,sx0,sy0,sz0,ex0,ey0,ez0,ax0,ay0,az0,bx0,by0,bz0)
                && segmentsSeparatedAt(r,nx,ny,nz,sx1,sy1,sz1,ex1,ey1,ez1,ax1,ay1,az1,bx1,by1,bz1);
    }

    private static boolean segmentsSeparatedAt(double r,double nx,double ny,double nz,
            double sx,double sy,double sz,double ex,double ey,double ez,
            double ax,double ay,double az,double bx,double by,double bz) {
        double p=Math.min(projectionLower(sx,sy,sz,ax,ay,az,nx,ny,nz),
                projectionLower(ex,ey,ez,ax,ay,az,nx,ny,nz));
        double q=Math.max(0,projectionUpper(bx,by,bz,ax,ay,az,nx,ny,nz));
        double threshold=up(q+r);
        return p>threshold && Double.isFinite(p) && Double.isFinite(threshold);
    }

    static double pairEnd(double t,double limit,double radiusProjection,double nx,double ny,double nz,
            double px0,double py0,double pz0,double px1,double py1,double pz1,
            double qx0,double qy0,double qz0,double qx1,double qy1,double qz1) {
        double lo0=projectionLower(px0,py0,pz0,qx0,qy0,qz0,nx,ny,nz);
        if (t == 0.0 && !(lo0 > radiusProjection)) return t;
        double lo1=projectionLower(px1,py1,pz1,qx1,qy1,qz1,nx,ny,nz);
        // Relative projection is affine over the original [0,1] trajectory.
        // Its minimum is at an endpoint. These two outward-rounded lower
        // bounds suffice to prove the whole interval without forming a speed.
        if (t == 0.0 && limit == 1.0 && lo0 > radiusProjection && lo1 > radiusProjection
                && Double.isFinite(lo0) && Double.isFinite(lo1)) return limit;
        double hi0=projectionUpper(px0,py0,pz0,qx0,qy0,qz0,nx,ny,nz);
        double speedLower=down(lo1-hi0);
        double gap=down(down(lo0+productLower(t,speedLower))-radiusProjection);
        if (!(gap>0) || !Double.isFinite(gap) || !Double.isFinite(speedLower)) return t;
        if (speedLower>=0) return limit;
        double atLimit=down(down(lo0+productLower(limit,speedLower))-radiusProjection);
        if (atLimit>0) return limit;
        double step=down(gap/(-speedLower));
        double end=down(t+step);
        return end>t ? Math.min(limit,end) : t;
    }

    /** Distance between swept boxes is a lower bound on every geometry pair. */
    static boolean boxesSeparated(double radius,
            double px0,double py0,double pz0,double px1,double py1,double pz1,
            double qx0,double qy0,double qz0,double qx1,double qy1,double qz1) {
        double x=axisGap(px0,px1,qx0,qx1), y=axisGap(py0,py1,qy0,qy1), z=axisGap(pz0,pz1,qz0,qz1);
        double lower=down(down(squareLower(x)+squareLower(y))+squareLower(z));
        double upper=productUpper(radius,radius);
        return lower > upper && Double.isFinite(lower) && Double.isFinite(upper);
    }

    private static double axisGap(double minP,double maxP,double minQ,double maxQ) {
        return Math.max(0,down(Math.max(minQ-maxP,minP-maxQ)));
    }

    private static double squareLower(double x) {
        return x == 0 ? 0 : down(x*x);
    }

    /** Every convex endpoint/vertex combination stays separated up to the returned time. */
    static double separatedUntil(double t,double limit,double radius,double nx,double ny,double nz,
            double sx0,double sy0,double sz0,double ex0,double ey0,double ez0,
            double sx1,double sy1,double sz1,double ex1,double ey1,double ez1,
            double ax0,double ay0,double az0,double bx0,double by0,double bz0,double cx0,double cy0,double cz0,
            double ax1,double ay1,double az1,double bx1,double by1,double bz1,double cx1,double cy1,double cz1) {
        double r=radiusUpper(radius,nx,ny,nz);
        if (!(r>0) || !Double.isFinite(r)) return t;
        double end=pairEnd(t,limit,r,nx,ny,nz,sx0,sy0,sz0,sx1,sy1,sz1,ax0,ay0,az0,ax1,ay1,az1);
        if (end<=t) return t;
        // Identical vertex trajectories impose identical inequalities. Evaluate
        // each once; this preserves all six combinations for distinct vertices.
        boolean distinctB=!sameMotion(ax0,ay0,az0,ax1,ay1,az1,bx0,by0,bz0,bx1,by1,bz1);
        boolean distinctC=!sameMotion(ax0,ay0,az0,ax1,ay1,az1,cx0,cy0,cz0,cx1,cy1,cz1)
                && !sameMotion(bx0,by0,bz0,bx1,by1,bz1,cx0,cy0,cz0,cx1,cy1,cz1);
        if (distinctB) end=Math.min(end,pairEnd(t,limit,r,nx,ny,nz,sx0,sy0,sz0,sx1,sy1,sz1,bx0,by0,bz0,bx1,by1,bz1));
        if (end<=t) return t;
        if (distinctC) end=Math.min(end,pairEnd(t,limit,r,nx,ny,nz,sx0,sy0,sz0,sx1,sy1,sz1,cx0,cy0,cz0,cx1,cy1,cz1));
        if (end<=t || sameMotion(sx0,sy0,sz0,sx1,sy1,sz1,ex0,ey0,ez0,ex1,ey1,ez1)) return end;
        end=Math.min(end,pairEnd(t,limit,r,nx,ny,nz,ex0,ey0,ez0,ex1,ey1,ez1,ax0,ay0,az0,ax1,ay1,az1));
        if (end<=t) return t;
        if (distinctB) end=Math.min(end,pairEnd(t,limit,r,nx,ny,nz,ex0,ey0,ez0,ex1,ey1,ez1,bx0,by0,bz0,bx1,by1,bz1));
        if (end<=t) return t;
        if (distinctC) end=Math.min(end,pairEnd(t,limit,r,nx,ny,nz,ex0,ey0,ez0,ex1,ey1,ez1,cx0,cy0,cz0,cx1,cy1,cz1));
        return end;
    }

    private static boolean sameMotion(double x0,double y0,double z0,double x1,double y1,double z1,
            double otherX0,double otherY0,double otherZ0,double otherX1,double otherY1,double otherZ1) {
        return x0==otherX0 && y0==otherY0 && z0==otherZ0 && x1==otherX1 && y1==otherY1 && z1==otherZ1;
    }

    /** Query-local relative-coordinate enclosures. Directions are never cached. */
    static final class PreparedMotion {
        private final double[] lower = new double[36];
        private final double[] upper = new double[36];
        private boolean distinctB, distinctC, distinctE;

        void prepare(double sx0,double sy0,double sz0,double ex0,double ey0,double ez0,
                double sx1,double sy1,double sz1,double ex1,double ey1,double ez1,
                double ax0,double ay0,double az0,double bx0,double by0,double bz0,double cx0,double cy0,double cz0,
                double ax1,double ay1,double az1,double bx1,double by1,double bz1,double cx1,double cy1,double cz1) {
            distinctB=!sameMotion(ax0,ay0,az0,ax1,ay1,az1,bx0,by0,bz0,bx1,by1,bz1);
            distinctC=!sameMotion(ax0,ay0,az0,ax1,ay1,az1,cx0,cy0,cz0,cx1,cy1,cz1)
                    && !sameMotion(bx0,by0,bz0,bx1,by1,bz1,cx0,cy0,cz0,cx1,cy1,cz1);
            distinctE=!sameMotion(sx0,sy0,sz0,sx1,sy1,sz1,ex0,ey0,ez0,ex1,ey1,ez1);
            preparePair(0,sx0,sy0,sz0,sx1,sy1,sz1,ax0,ay0,az0,ax1,ay1,az1);
            if(distinctB) preparePair(6,sx0,sy0,sz0,sx1,sy1,sz1,bx0,by0,bz0,bx1,by1,bz1);
            if(distinctC) preparePair(12,sx0,sy0,sz0,sx1,sy1,sz1,cx0,cy0,cz0,cx1,cy1,cz1);
            if(distinctE) {
                preparePair(18,ex0,ey0,ez0,ex1,ey1,ez1,ax0,ay0,az0,ax1,ay1,az1);
                if(distinctB) preparePair(24,ex0,ey0,ez0,ex1,ey1,ez1,bx0,by0,bz0,bx1,by1,bz1);
                if(distinctC) preparePair(30,ex0,ey0,ez0,ex1,ey1,ez1,cx0,cy0,cz0,cx1,cy1,cz1);
            }
        }

        private void preparePair(int o,double px0,double py0,double pz0,double px1,double py1,double pz1,
                double qx0,double qy0,double qz0,double qx1,double qy1,double qz1) {
            enclose(o,px0-qx0);enclose(o+1,py0-qy0);enclose(o+2,pz0-qz0);
            enclose(o+3,px1-qx1);enclose(o+4,py1-qy1);enclose(o+5,pz1-qz1);
        }

        private void enclose(int o,double difference) {
            lower[o]=down(difference);upper[o]=up(difference);
        }

        private double relativeLower(int o,double n) {
            return n==0 ? 0 : productLower(n>0 ? lower[o] : upper[o],n);
        }

        private double relativeUpper(int o,double n) {
            return n==0 ? 0 : productUpper(n>0 ? upper[o] : lower[o],n);
        }

        private double projectionLower(int o,double nx,double ny,double nz) {
            return down(down(relativeLower(o,nx)+relativeLower(o+1,ny))+relativeLower(o+2,nz));
        }

        private double projectionUpper(int o,double nx,double ny,double nz) {
            return up(up(relativeUpper(o,nx)+relativeUpper(o+1,ny))+relativeUpper(o+2,nz));
        }

        private double pairEnd(int o,double t,double limit,double r,double nx,double ny,double nz) {
            double lo0=projectionLower(o,nx,ny,nz);
            if(t==0 && !(lo0>r)) return t;
            double lo1=projectionLower(o+3,nx,ny,nz);
            if(t==0 && limit==1 && lo0>r && lo1>r && Double.isFinite(lo0) && Double.isFinite(lo1)) return limit;
            double speedLower=down(lo1-projectionUpper(o,nx,ny,nz));
            double gap=down(down(lo0+productLower(t,speedLower))-r);
            if(!(gap>0) || !Double.isFinite(gap) || !Double.isFinite(speedLower)) return t;
            if(speedLower>=0) return limit;
            double atLimit=down(down(lo0+productLower(limit,speedLower))-r);
            if(atLimit>0) return limit;
            double step=down(gap/(-speedLower));
            double end=down(t+step);
            return end>t ? Math.min(limit,end) : t;
        }

        double separatedUntil(double t,double limit,double radius,double nx,double ny,double nz) {
            double r=radiusUpper(radius,nx,ny,nz);
            if(!(r>0) || !Double.isFinite(r)) return t;
            double end=pairEnd(0,t,limit,r,nx,ny,nz);
            if(end<=t) return t;
            if(distinctB) end=Math.min(end,pairEnd(6,t,limit,r,nx,ny,nz));
            if(end<=t) return t;
            if(distinctC) end=Math.min(end,pairEnd(12,t,limit,r,nx,ny,nz));
            if(end<=t || !distinctE) return end;
            end=Math.min(end,pairEnd(18,t,limit,r,nx,ny,nz));
            if(end<=t) return t;
            if(distinctB) end=Math.min(end,pairEnd(24,t,limit,r,nx,ny,nz));
            if(end<=t) return t;
            if(distinctC) end=Math.min(end,pairEnd(30,t,limit,r,nx,ny,nz));
            return end;
        }
    }
}
