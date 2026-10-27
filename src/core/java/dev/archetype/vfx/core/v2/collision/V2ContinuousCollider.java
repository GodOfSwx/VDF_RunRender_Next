package dev.archetype.vfx.core.v2.collision;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;

/**
 * Next-Gen V2 Continuous Collider for Soft-Bodies & Cloth.
 * Resolves collisions against vertices, edges, and full triangle interiors (barycentric projection),
 * eliminating discrete node tunneling.
 */
public final class V2ContinuousCollider {
    public enum Type { SPHERE, CAPSULE, MOVING_SPHERE, MOVING_CAPSULE, PLANE }

    public final Type type;
    private final boolean planeCollider;
    private final boolean staticPointCollider;
    public double x0, y0, z0; // Center or Start point (current)
    public double x1, y1, z1; // End point (for capsule)
    public double prevX0, prevY0, prevZ0; // Previous tick for CCD
    public double prevX1, prevY1, prevZ1;
    public double radius;
    public double friction = 0.3;
    public double restitution = 0.0;

    // Preallocated work buffers to ensure 0-heap allocation
    public final ContinuousCapsuleWorkspace ccdWorkspace = new ContinuousCapsuleWorkspace();
    private final ContinuousCapsuleResult ccdResult = new ContinuousCapsuleResult();
    private final double[] vertexResponseScratch = new double[9];
    private final double[] triangleResponseScratch = new double[27];
    private double s0x, s0y, s0z, e0x, e0y, e0z;
    private double s1x, s1y, s1z, e1x, e1y, e1z;
    public double mid0x, mid0y, mid0z, mid1x, mid1y, mid1z, maxHl;

    public ContinuousCapsuleResult getCcdResult() {
        return ccdResult;
    }

    public ContinuousCapsuleWorkspace getCcdWorkspace() {
        return ccdWorkspace;
    }

    private V2ContinuousCollider(Type type, double x0, double y0, double z0, double x1, double y1, double z1, double radius, double friction, double restitution) {
        this.type = type;
        planeCollider = type == Type.PLANE;
        staticPointCollider = type == Type.SPHERE || planeCollider;
        this.x0 = prevX0 = x0;
        this.y0 = prevY0 = y0;
        this.z0 = prevZ0 = z0;
        this.x1 = prevX1 = x1;
        this.y1 = prevY1 = y1;
        this.z1 = prevZ1 = z1;
        this.radius = planeCollider ? 0.0 : Math.max(1e-4, radius);
        this.friction = Math.max(0.0, Math.min(1.0, friction));
        this.restitution = Math.max(0.0, Math.min(1.0, restitution));
    }

    public static V2ContinuousCollider sphere(double cx, double cy, double cz, double radius, double friction, double restitution) {
        return new V2ContinuousCollider(Type.SPHERE, cx, cy, cz, cx, cy, cz, radius, friction, restitution);
    }

    /** Static, one-sided half-space; the normal points into the allowed region. */
    public static V2ContinuousCollider plane(double px,double py,double pz,double nx,double ny,double nz,double friction,double restitution) {
        double length=Math.hypot(Math.hypot(nx,ny),nz);
        if (!Double.isFinite(length) || length==0) throw new IllegalArgumentException("Nonzero finite plane normal required");
        return new V2ContinuousCollider(Type.PLANE,px,py,pz,nx/length,ny/length,nz/length,0,friction,restitution);
    }

    private double planeDistance(double x,double y,double z) {
        return (x-x0)*x1+(y-y0)*y1+(z-z0)*z1;
    }
    private double planeToi(double sx,double sy,double sz,double ex,double ey,double ez) {
        double a=planeDistance(sx,sy,sz)-radius, b=planeDistance(ex,ey,ez)-radius;
        if (a<=0) return 0;
        return b<=0 ? a/(a-b) : Double.POSITIVE_INFINITY;
    }
    private ContinuousCapsuleResult queryPlaneVertex(double sx,double sy,double sz,double ex,double ey,double ez) {
        ccdResult.reset();
        double toi=planeToi(sx,sy,sz,ex,ey,ez);
        if (!Double.isFinite(toi)) return ccdResult;
        double x=sx+toi*(ex-sx), y=sy+toi*(ey-sy), z=sz+toi*(ez-sz);
        double distance=planeDistance(x,y,z);
        ccdResult.status=QueryStatus.CONTACT;ccdResult.toi=toi;
        ccdResult.tIntervalMin=ccdResult.tIntervalMax=toi;
        ccdResult.normalX=-x1;ccdResult.normalY=-y1;ccdResult.normalZ=-z1;
        ccdResult.distance=distance;
        ccdResult.witnessTriangleX=x;ccdResult.witnessTriangleY=y;ccdResult.witnessTriangleZ=z;
        ccdResult.witnessCapsuleX=x-distance*x1;ccdResult.witnessCapsuleY=y-distance*y1;ccdResult.witnessCapsuleZ=z-distance*z1;
        return ccdResult;
    }

    public static V2ContinuousCollider capsule(double sx, double sy, double sz, double ex, double ey, double ez, double radius, double friction, double restitution) {
        return new V2ContinuousCollider(Type.CAPSULE, sx, sy, sz, ex, ey, ez, radius, friction, restitution);
    }

    public static V2ContinuousCollider movingSphere(double cx, double cy, double cz, double prevCx, double prevCy, double prevCz, double radius, double friction, double restitution) {
        V2ContinuousCollider c = new V2ContinuousCollider(Type.MOVING_SPHERE, cx, cy, cz, cx, cy, cz, radius, friction, restitution);
        c.prevX0 = prevCx; c.prevY0 = prevCy; c.prevZ0 = prevCz;
        return c;
    }

    public static V2ContinuousCollider movingCapsule(double sx, double sy, double sz, double ex, double ey, double ez,
                                                    double psx, double psy, double psz, double pex, double pey, double pez,
                                                    double radius, double friction, double restitution) {
        V2ContinuousCollider c = new V2ContinuousCollider(Type.MOVING_CAPSULE, sx, sy, sz, ex, ey, ez, radius, friction, restitution);
        c.prevX0 = psx; c.prevY0 = psy; c.prevZ0 = psz;
        c.prevX1 = pex; c.prevY1 = pey; c.prevZ1 = pez;
        return c;
    }

    public void updatePosition(double newX0, double newY0, double newZ0, double newX1, double newY1, double newZ1) {
        prevX0 = x0; prevY0 = y0; prevZ0 = z0;
        prevX1 = x1; prevY1 = y1; prevZ1 = z1;
        x0 = newX0; y0 = newY0; z0 = newZ0;
        x1 = newX1; y1 = newY1; z1 = newZ1;
    }

    public void computeColliderEndpoints(double t0, double t1) {
        if (staticPointCollider) {
            s0x = s1x = e0x = e1x = x0;
            s0y = s1y = e0y = e1y = y0;
            s0z = s1z = e0z = e1z = z0;
        } else if (type == Type.MOVING_SPHERE) {
            s0x = e0x = (1.0 - t0) * prevX0 + t0 * x0;
            s0y = e0y = (1.0 - t0) * prevY0 + t0 * y0;
            s0z = e0z = (1.0 - t0) * prevZ0 + t0 * z0;
            s1x = e1x = (1.0 - t1) * prevX0 + t1 * x0;
            s1y = e1y = (1.0 - t1) * prevY0 + t1 * y0;
            s1z = e1z = (1.0 - t1) * prevZ0 + t1 * z0;
        } else if (type == Type.CAPSULE) {
            s0x = s1x = x0; s0y = s1y = y0; s0z = s1z = z0;
            e0x = e1x = x1; e0y = e1y = y1; e0z = e1z = z1;
        } else { // MOVING_CAPSULE
            s0x = (1.0 - t0) * prevX0 + t0 * x0;
            s0y = (1.0 - t0) * prevY0 + t0 * y0;
            s0z = (1.0 - t0) * prevZ0 + t0 * z0;
            e0x = (1.0 - t0) * prevX1 + t0 * x1;
            e0y = (1.0 - t0) * prevY1 + t0 * y1;
            e0z = (1.0 - t0) * prevZ1 + t0 * z1;

            s1x = (1.0 - t1) * prevX0 + t1 * x0;
            s1y = (1.0 - t1) * prevY0 + t1 * y0;
            s1z = (1.0 - t1) * prevZ0 + t1 * z0;
            e1x = (1.0 - t1) * prevX1 + t1 * x1;
            e1y = (1.0 - t1) * prevY1 + t1 * y1;
            e1z = (1.0 - t1) * prevZ1 + t1 * z1;
        }

        mid0x = 0.5 * (s0x + e0x); mid0y = 0.5 * (s0y + e0y); mid0z = 0.5 * (s0z + e0z);
        mid1x = 0.5 * (s1x + e1x); mid1y = 0.5 * (s1y + e1y); mid1z = 0.5 * (s1z + e1z);
        if (s0x == e0x && s0y == e0y && s0z == e0z && s1x == e1x && s1y == e1y && s1z == e1z) {
            maxHl = 0.0;
        } else {
            double hl0Sq = 0.25 * ((e0x - s0x) * (e0x - s0x) + (e0y - s0y) * (e0y - s0y) + (e0z - s0z) * (e0z - s0z));
            double hl1Sq = 0.25 * ((e1x - s1x) * (e1x - s1x) + (e1y - s1y) * (e1y - s1y) + (e1z - s1z) * (e1z - s1z));
            maxHl = Math.max(Math.sqrt(hl0Sq), Math.sqrt(hl1Sq));
        }
    }

    public void computeSweptAabb(double t0, double t1, double extraRadius,
                                 double[] minX, double[] maxX,
                                 double[] minY, double[] maxY,
                                 double[] minZ, double[] maxZ, int index) {
        computeColliderEndpoints(t0, t1);
        if (planeCollider) {
            minX[index]=minY[index]=minZ[index]=Double.NEGATIVE_INFINITY;
            maxX[index]=maxY[index]=maxZ[index]=Double.POSITIVE_INFINITY;
            return;
        }
        double r = radius + extraRadius;
        minX[index] = Math.nextDown(Math.min(Math.min(s0x, s1x), Math.min(e0x, e1x)) - r);
        maxX[index] = Math.nextUp(Math.max(Math.max(s0x, s1x), Math.max(e0x, e1x)) + r);
        minY[index] = Math.nextDown(Math.min(Math.min(s0y, s1y), Math.min(e0y, e1y)) - r);
        maxY[index] = Math.nextUp(Math.max(Math.max(s0y, s1y), Math.max(e0y, e1y)) + r);
        minZ[index] = Math.nextDown(Math.min(Math.min(s0z, s1z), Math.min(e0z, e1z)) - r);
        maxZ[index] = Math.nextUp(Math.max(Math.max(s0z, s1z), Math.max(e0z, e1z)) + r);
    }

    public boolean fastVertexBroadphaseCheck(
            double vx0, double vy0, double vz0,
            double vx1, double vy1, double vz1,
            double extraRadius) {
        if (planeCollider) return true;
        double rCap = radius + extraRadius + maxHl + 1e-5;

        double d0x = vx0 - mid0x, d0y = vy0 - mid0y, d0z = vz0 - mid0z;
        double d1x = vx1 - mid1x, d1y = vy1 - mid1y, d1z = vz1 - mid1z;

        double vx = d1x - d0x, vy = d1y - d0y, vz = d1z - d0z;
        double vLenSq = vx * vx + vy * vy + vz * vz;

        double tClose = 0.0;
        if (vLenSq > 1e-30) {
            tClose = -(d0x * vx + d0y * vy + d0z * vz) / vLenSq;
            if (tClose < 0.0) tClose = 0.0;
            else if (tClose > 1.0) tClose = 1.0;
        }

        double closeX = d0x + tClose * vx;
        double closeY = d0y + tClose * vy;
        double closeZ = d0z + tClose * vz;
        double minDistSq = closeX * closeX + closeY * closeY + closeZ * closeZ;

        return minDistSq <= rCap * rCap;
    }

    public boolean fastTriangleBroadphaseCheck(
            double ax0, double ay0, double az0,
            double bx0, double by0, double bz0,
            double cx0, double cy0, double cz0,
            double ax1, double ay1, double az1,
            double bx1, double by1, double bz1,
            double cx1, double cy1, double cz1,
            double extraRadius) {
        if (planeCollider) return true;
        double g0x = (ax0 + bx0 + cx0) * (1.0 / 3.0);
        double g0y = (ay0 + by0 + cy0) * (1.0 / 3.0);
        double g0z = (az0 + bz0 + cz0) * (1.0 / 3.0);

        double g1x = (ax1 + bx1 + cx1) * (1.0 / 3.0);
        double g1y = (ay1 + by1 + cy1) * (1.0 / 3.0);
        double g1z = (az1 + bz1 + cz1) * (1.0 / 3.0);

        double da0 = (ax0 - g0x) * (ax0 - g0x) + (ay0 - g0y) * (ay0 - g0y) + (az0 - g0z) * (az0 - g0z);
        double db0 = (bx0 - g0x) * (bx0 - g0x) + (by0 - g0y) * (by0 - g0y) + (bz0 - g0z) * (bz0 - g0z);
        double dc0 = (cx0 - g0x) * (cx0 - g0x) + (cy0 - g0y) * (cy0 - g0y) + (cz0 - g0z) * (cz0 - g0z);

        double da1 = (ax1 - g1x) * (ax1 - g1x) + (ay1 - g1y) * (ay1 - g1y) + (az1 - g1z) * (az1 - g1z);
        double db1 = (bx1 - g1x) * (bx1 - g1x) + (by1 - g1y) * (by1 - g1y) + (bz1 - g1z) * (bz1 - g1z);
        double dc1 = (cx1 - g1x) * (cx1 - g1x) + (cy1 - g1y) * (cy1 - g1y) + (cz1 - g1z) * (cz1 - g1z);

        double rTriSq = Math.max(Math.max(da0, Math.max(db0, dc0)), Math.max(da1, Math.max(db1, dc1)));
        double rTri = Math.sqrt(rTriSq);

        double rCap = radius + extraRadius + maxHl + 1e-5;

        double d0x = g0x - mid0x, d0y = g0y - mid0y, d0z = g0z - mid0z;
        double d1x = g1x - mid1x, d1y = g1y - mid1y, d1z = g1z - mid1z;

        double vx = d1x - d0x, vy = d1y - d0y, vz = d1z - d0z;
        double vLenSq = vx * vx + vy * vy + vz * vz;

        double tClose = 0.0;
        if (vLenSq > 1e-30) {
            tClose = -(d0x * vx + d0y * vy + d0z * vz) / vLenSq;
            if (tClose < 0.0) tClose = 0.0;
            else if (tClose > 1.0) tClose = 1.0;
        }

        double closeX = d0x + tClose * vx;
        double closeY = d0y + tClose * vy;
        double closeZ = d0z + tClose * vz;
        double minDistSq = closeX * closeX + closeY * closeY + closeZ * closeZ;

        double maxDist = rCap + rTri;
        return minDistSq <= maxDist * maxDist;
    }

    public ContinuousCapsuleResult queryVertexMotion(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double t0, double t1) {

        computeColliderEndpoints(t0, t1);
        if (planeCollider) return queryPlaneVertex(startX,startY,startZ,endX,endY,endZ);

        return ContinuousCapsuleQuery.queryContinuous(
                s0x, s0y, s0z, e0x, e0y, e0z,
                s1x, s1y, s1z, e1x, e1y, e1z,
                radius,
                startX, startY, startZ, startX, startY, startZ, startX, startY, startZ,
                endX, endY, endZ, endX, endY, endZ, endX, endY, endZ,
                ccdWorkspace, ccdResult
        );
    }

    public boolean trySeparateVertexAlong(
            double nx, double ny, double nz,
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double t0, double t1,
            ContinuousCapsuleResult outResult) {
        if (planeCollider) return false;
        computeColliderEndpoints(t0, t1);
        boolean separated = ContinuousCapsuleQuery.trySeparateAlong(
                nx, ny, nz,
                s0x, s0y, s0z, e0x, e0y, e0z,
                s1x, s1y, s1z, e1x, e1y, e1z,
                radius,
                startX, startY, startZ, startX, startY, startZ, startX, startY, startZ,
                endX, endY, endZ, endX, endY, endZ, endX, endY, endZ,
                outResult);
        if (separated) {
            outResult.normalX = nx;
            outResult.normalY = ny;
            outResult.normalZ = nz;
            return true;
        }
        return false;
    }

    public boolean isContactApproaching(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double t0, double t1, double physicalDt,
            ContinuousCapsuleResult res) {

        if (res.toi > 1e-7) return true;

        double toi = Math.max(0.0, Math.min(1.0, res.toi));
        double u = Math.max(0.0, Math.min(1.0, res.capsuleU));

        double intervalDt = physicalDt;
        if (intervalDt <= 1e-15) intervalDt = 1e-15;

        double vColX = ((1.0 - u) * (s1x - s0x) + u * (e1x - e0x)) / intervalDt;
        double vColY = ((1.0 - u) * (s1y - s0y) + u * (e1y - e0y)) / intervalDt;
        double vColZ = ((1.0 - u) * (s1z - s0z) + u * (e1z - e0z)) / intervalDt;

        double vClothX = (endX - startX) / intervalDt;
        double vClothY = (endY - startY) / intervalDt;
        double vClothZ = (endZ - startZ) / intervalDt;

        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;
        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;
        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;
        double vToiX = (1.0 - toi) * startX + toi * endX;
        double vToiY = (1.0 - toi) * startY + toi * endY;
        double vToiZ = (1.0 - toi) * startZ + toi * endZ;

        double dx = vToiX - pToiX;
        double dy = vToiY - pToiY;
        double dz = vToiZ - pToiZ;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double pen = radius - (planeCollider ? planeDistance(vToiX,vToiY,vToiZ) : dist);
        if (pen > 1e-6) {
            return true;
        }

        double nx = -res.normalX;
        double ny = -res.normalY;
        double nz = -res.normalZ;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
        } else {
            nx = dx;
            ny = dy;
            nz = dz;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) { nx /= nLen; ny /= nLen; nz /= nLen; } else { nx = 0.0; ny = 1.0; nz = 0.0; }
        }

        double vRelX = vClothX - vColX;
        double vRelY = vClothY - vColY;
        double vRelZ = vClothZ - vColZ;
        double vRelN = vRelX * nx + vRelY * ny + vRelZ * nz;

        return vRelN < -1e-6;
    }

    public void computeVertexResponse(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double t0, double t1, double physicalDt,
            ContinuousCapsuleResult res,
            double[] outResponse) {

        double toi = Math.max(0.0, Math.min(1.0, res.toi));
        double u = Math.max(0.0, Math.min(1.0, res.capsuleU));

        // Collider position and velocity at TOI
        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;

        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;

        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;

        double intervalDt = physicalDt;
        if (intervalDt <= 1e-15) intervalDt = 1e-15;

        double vColX = ((1.0 - u) * (s1x - s0x) + u * (e1x - e0x)) / intervalDt;
        double vColY = ((1.0 - u) * (s1y - s0y) + u * (e1y - e0y)) / intervalDt;
        double vColZ = ((1.0 - u) * (s1z - s0z) + u * (e1z - e0z)) / intervalDt;

        // Vertex incoming velocity over the interval
        double vClothX = (endX - startX) / intervalDt;
        double vClothY = (endY - startY) / intervalDt;
        double vClothZ = (endZ - startZ) / intervalDt;
        if (planeCollider) {
            double x=startX+toi*(endX-startX), y=startY+toi*(endY-startY), z=startZ+toi*(endZ-startZ);
            double distance=planeDistance(x,y,z);
            pToiX=x-distance*x1;pToiY=y-distance*y1;pToiZ=z-distance*z1;
        }

        // Normal pointing from collider towards vertex
        double nx = -res.normalX;
        double ny = -res.normalY;
        double nz = -res.normalZ;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
        } else {
            double vToiX = (1.0 - toi) * startX + toi * endX;
            double vToiY = (1.0 - toi) * startY + toi * endY;
            double vToiZ = (1.0 - toi) * startZ + toi * endZ;
            nx = vToiX - pToiX;
            ny = vToiY - pToiY;
            nz = vToiZ - pToiZ;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) {
                nx /= nLen; ny /= nLen; nz /= nLen;
            } else {
                nx = 0.0; ny = 1.0; nz = 0.0;
            }
        }

        // Relative velocity
        double vRelX = vClothX - vColX;
        double vRelY = vClothY - vColY;
        double vRelZ = vClothZ - vColZ;
        double vRelN = vRelX * nx + vRelY * ny + vRelZ * nz;

        // Restitution response in normal direction
        double postRelN;
        if (vRelN < 0.0) {
            postRelN = -restitution * vRelN;
        } else {
            postRelN = vRelN;
        }

        // Tangential friction response
        double vRelTx = vRelX - vRelN * nx;
        double vRelTy = vRelY - vRelN * ny;
        double vRelTz = vRelZ - vRelN * nz;
        double vRelTLen = Math.sqrt(vRelTx * vRelTx + vRelTy * vRelTy + vRelTz * vRelTz);

        double postRelTx = vRelTx;
        double postRelTy = vRelTy;
        double postRelTz = vRelTz;
        if (friction > 0.0 && vRelTLen > 1e-12) {
            double impulseN = (1.0 + restitution) * Math.max(0.0, -vRelN);
            double frictionScale = Math.min(1.0, friction * impulseN / vRelTLen);
            postRelTx *= (1.0 - frictionScale);
            postRelTy *= (1.0 - frictionScale);
            postRelTz *= (1.0 - frictionScale);
        }

        // Post-impact vertex velocity
        double postVx = vColX + postRelN * nx + postRelTx;
        double postVy = vColY + postRelN * ny + postRelTy;
        double postVz = vColZ + postRelN * nz + postRelTz;

        // Contact position on collider boundary at TOI
        double contactX = pToiX + nx * radius;
        double contactY = pToiY + ny * radius;
        double contactZ = pToiZ + nz * radius;

        // Integrate remaining time step in this interval
        double remDt = (1.0 - toi) * intervalDt;
        double finalX = contactX + postVx * remDt;
        double finalY = contactY + postVy * remDt;
        double finalZ = contactZ + postVz * remDt;

        outResponse[0] = contactX;
        outResponse[1] = contactY;
        outResponse[2] = contactZ;
        outResponse[3] = postVx;
        outResponse[4] = postVy;
        outResponse[5] = postVz;
        outResponse[6] = finalX;
        outResponse[7] = finalY;
        outResponse[8] = finalZ;
    }

    public boolean applyUnresolvedVertexBarrier(
            HalfEdgeMesh mesh, int vIdx,
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double t0, double t1) {

        double toi = Math.max(0.0, Math.min(1.0, ccdResult.toi));
        double u = Math.max(0.0, Math.min(1.0, ccdResult.capsuleU));

        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;
        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;

        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;

        double vToiX = (1.0 - toi) * startX + toi * endX;
        double vToiY = (1.0 - toi) * startY + toi * endY;
        double vToiZ = (1.0 - toi) * startZ + toi * endZ;

        double dx = vToiX - pToiX;
        double dy = vToiY - pToiY;
        double dz = vToiZ - pToiZ;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double pen = radius - dist;
        if (pen <= 1e-12 && ccdResult.tIntervalMax > toi) {
            double toiMax = Math.max(0.0, Math.min(1.0, ccdResult.tIntervalMax));
            double sToiMaxX = (1.0 - toiMax) * s0x + toiMax * s1x;
            double sToiMaxY = (1.0 - toiMax) * s0y + toiMax * s1y;
            double sToiMaxZ = (1.0 - toiMax) * s0z + toiMax * s1z;
            double eToiMaxX = (1.0 - toiMax) * e0x + toiMax * e1x;
            double eToiMaxY = (1.0 - toiMax) * e0y + toiMax * e1y;
            double eToiMaxZ = (1.0 - toiMax) * e0z + toiMax * e1z;

            double pToiMaxX = (1.0 - u) * sToiMaxX + u * eToiMaxX;
            double pToiMaxY = (1.0 - u) * sToiMaxY + u * eToiMaxY;
            double pToiMaxZ = (1.0 - u) * sToiMaxZ + u * eToiMaxZ;

            double vToiMaxX = (1.0 - toiMax) * startX + toiMax * endX;
            double vToiMaxY = (1.0 - toiMax) * startY + toiMax * endY;
            double vToiMaxZ = (1.0 - toiMax) * startZ + toiMax * endZ;

            double dxMax = vToiMaxX - pToiMaxX;
            double dyMax = vToiMaxY - pToiMaxY;
            double dzMax = vToiMaxZ - pToiMaxZ;
            double distMax = Math.sqrt(dxMax * dxMax + dyMax * dyMax + dzMax * dzMax);
            double penMax = radius - distMax;
            if (penMax > pen) {
                dx = dxMax;
                dy = dyMax;
                dz = dzMax;
                dist = distMax;
                pen = penMax;
            }
        }
        if (pen <= 1e-12) {
            return false; // No penetration: true near-miss
        }

        // Kinematic barrier projection only (no velocity impulse)
        double invD = dist > 1e-12 ? 1.0 / dist : 0.0;
        double nx = dx * invD;
        double ny = dy * invD;
        double nz = dz * invD;
        if (dist <= 1e-12) {
            nx = 0.0; ny = 1.0; nz = 0.0;
        }

        mesh.posX[vIdx] = endX + nx * pen;
        mesh.posY[vIdx] = endY + ny * pen;
        mesh.posZ[vIdx] = endZ + nz * pen;
        return true;
    }

    /**
     * Resolves continuous collision against an individual vertex.
     */
    public boolean resolveVertex(HalfEdgeMesh mesh, int vIdx, double dt) {
        return resolveVertex(mesh, vIdx, dt, 0.0, 1.0);
    }

    public boolean resolveVertex(HalfEdgeMesh mesh, int vIdx, double dt, double t0, double t1) {
        if (!mesh.vertexActive[vIdx] || mesh.isPinned[vIdx] || mesh.invMass[vIdx] <= 0) return false;

        double a0x = mesh.prevX[vIdx], a0y = mesh.prevY[vIdx], a0z = mesh.prevZ[vIdx];
        double a1x = mesh.posX[vIdx], a1y = mesh.posY[vIdx], a1z = mesh.posZ[vIdx];

        ContinuousCapsuleResult res = queryVertexMotion(a0x, a0y, a0z, a1x, a1y, a1z, t0, t1);

        if (res.status == QueryStatus.SEPARATED) return false;

        if (res.status == QueryStatus.UNRESOLVED) {
            return applyUnresolvedVertexBarrier(mesh, vIdx, a0x, a0y, a0z, a1x, a1y, a1z, t0, t1);
        }

        if (!isContactApproaching(a0x, a0y, a0z, a1x, a1y, a1z, t0, t1, dt, res)) {
            return false;
        }

        computeVertexResponse(a0x, a0y, a0z, a1x, a1y, a1z, t0, t1, dt, res, vertexResponseScratch);

        mesh.posX[vIdx] = vertexResponseScratch[6];
        mesh.posY[vIdx] = vertexResponseScratch[7];
        mesh.posZ[vIdx] = vertexResponseScratch[8];

        mesh.velX[vIdx] = vertexResponseScratch[3];
        mesh.velY[vIdx] = vertexResponseScratch[4];
        mesh.velZ[vIdx] = vertexResponseScratch[5];

        // mesh.prev is NOT mutated!

        return true;
    }

    public boolean applyUnresolvedTriangleBarrier(
            HalfEdgeMesh mesh, int v0, int v1, int v2,
            double a0x, double a0y, double a0z, double b0x, double b0y, double b0z, double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z, double b1x, double b1y, double b1z, double c1x, double c1y, double c1z,
            ContinuousCapsuleResult res) {

        double toi = Math.max(0.0, Math.min(1.0, res.toi));
        double u = Math.max(0.0, Math.min(1.0, res.capsuleU));
        double w0 = res.triW0, w1 = res.triW1, w2 = res.triW2;
        if (v0 == v1) { w0 += w1; w1 = 0.0; }
        if (v0 == v2) { w0 += w2; w2 = 0.0; }
        if (v1 == v2) { w1 += w2; w2 = 0.0; }

        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;
        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;

        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;

        double aToiX = (1.0 - toi) * a0x + toi * a1x;
        double aToiY = (1.0 - toi) * a0y + toi * a1y;
        double aToiZ = (1.0 - toi) * a0z + toi * a1z;
        double bToiX = (1.0 - toi) * b0x + toi * b1x;
        double bToiY = (1.0 - toi) * b0y + toi * b1y;
        double bToiZ = (1.0 - toi) * b0z + toi * b1z;
        double cToiX = (1.0 - toi) * c0x + toi * c1x;
        double cToiY = (1.0 - toi) * c0y + toi * c1y;
        double cToiZ = (1.0 - toi) * c0z + toi * c1z;

        double qToiX = w0 * aToiX + w1 * bToiX + w2 * cToiX;
        double qToiY = w0 * aToiY + w1 * bToiY + w2 * cToiY;
        double qToiZ = w0 * aToiZ + w1 * bToiZ + w2 * cToiZ;

        double nx = -res.normalX;
        double ny = -res.normalY;
        double nz = -res.normalZ;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
        } else {
            nx = qToiX - pToiX;
            ny = qToiY - pToiY;
            nz = qToiZ - pToiZ;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) {
                nx /= nLen; ny /= nLen; nz /= nLen;
            } else {
                nx = 0.0; ny = 1.0; nz = 0.0;
            }
        }

        double dotDist = (qToiX - pToiX) * nx + (qToiY - pToiY) * ny + (qToiZ - pToiZ) * nz;
        double pen = radius - dotDist;
        if (pen <= 1e-12 && res.tIntervalMax > toi) {
            double toiMax = Math.max(0.0, Math.min(1.0, res.tIntervalMax));
            double sToiMaxX = (1.0 - toiMax) * s0x + toiMax * s1x;
            double sToiMaxY = (1.0 - toiMax) * s0y + toiMax * s1y;
            double sToiMaxZ = (1.0 - toiMax) * s0z + toiMax * s1z;
            double eToiMaxX = (1.0 - toiMax) * e0x + toiMax * e1x;
            double eToiMaxY = (1.0 - toiMax) * e0y + toiMax * e1y;
            double eToiMaxZ = (1.0 - toiMax) * e0z + toiMax * e1z;

            double pToiMaxX = (1.0 - u) * sToiMaxX + u * eToiMaxX;
            double pToiMaxY = (1.0 - u) * sToiMaxY + u * eToiMaxY;
            double pToiMaxZ = (1.0 - u) * sToiMaxZ + u * eToiMaxZ;

            double aToiMaxX = (1.0 - toiMax) * a0x + toiMax * a1x;
            double aToiMaxY = (1.0 - toiMax) * a0y + toiMax * a1y;
            double aToiMaxZ = (1.0 - toiMax) * a0z + toiMax * a1z;
            double bToiMaxX = (1.0 - toiMax) * b0x + toiMax * b1x;
            double bToiMaxY = (1.0 - toiMax) * b0y + toiMax * b1y;
            double bToiMaxZ = (1.0 - toiMax) * b0z + toiMax * b1z;
            double cToiMaxX = (1.0 - toiMax) * c0x + toiMax * c1x;
            double cToiMaxY = (1.0 - toiMax) * c0y + toiMax * c1y;
            double cToiMaxZ = (1.0 - toiMax) * c0z + toiMax * c1z;

            double qToiMaxX = w0 * aToiMaxX + w1 * bToiMaxX + w2 * cToiMaxX;
            double qToiMaxY = w0 * aToiMaxY + w1 * bToiMaxY + w2 * cToiMaxY;
            double qToiMaxZ = w0 * aToiMaxZ + w1 * bToiMaxZ + w2 * cToiMaxZ;

            double dotDistMax = (qToiMaxX - pToiMaxX) * nx + (qToiMaxY - pToiMaxY) * ny + (qToiMaxZ - pToiMaxZ) * nz;
            double penMax = radius - dotDistMax;
            if (penMax > pen) {
                pen = penMax;
            }
        }
        if (pen <= 1e-12) {
            return false;
        }

        double m0 = mesh.invMass[v0], m1 = mesh.invMass[v1], m2 = mesh.invMass[v2];
        double denom = m0 * w0 * w0 + m1 * w1 * w1 + m2 * w2 * w2;
        if (denom <= 1e-12) return false;

        if (!mesh.isPinned[v0] && m0 > 0.0) {
            double weightRatio = (m0 * w0) / denom;
            mesh.posX[v0] += nx * pen * weightRatio;
            mesh.posY[v0] += ny * pen * weightRatio;
            mesh.posZ[v0] += nz * pen * weightRatio;
        }
        if (!mesh.isPinned[v1] && m1 > 0.0) {
            double weightRatio = (m1 * w1) / denom;
            mesh.posX[v1] += nx * pen * weightRatio;
            mesh.posY[v1] += ny * pen * weightRatio;
            mesh.posZ[v1] += nz * pen * weightRatio;
        }
        if (!mesh.isPinned[v2] && m2 > 0.0) {
            double weightRatio = (m2 * w2) / denom;
            mesh.posX[v2] += nx * pen * weightRatio;
            mesh.posY[v2] += ny * pen * weightRatio;
            mesh.posZ[v2] += nz * pen * weightRatio;
        }
        return true;
    }

    /**
     * Resolves continuous collision against a triangle face interior, edges, and vertices using unified CCD.
     */
    public boolean resolveTriangle(HalfEdgeMesh mesh, int faceIdx, double dt) {
        return resolveTriangle(mesh, faceIdx, dt, 0.0, 1.0);
    }

    public boolean resolveTriangle(HalfEdgeMesh mesh, int faceIdx, double dt, double t0, double t1) {
        if (!mesh.faceActive[faceIdx]) return false;

        int e0 = mesh.faceHalfEdge[faceIdx];
        int e1 = mesh.edgeNext[e0];
        int e2 = mesh.edgeNext[e1];

        int v0 = mesh.edgeOrigin[e0];
        int v1 = mesh.edgeOrigin[e1];
        int v2 = mesh.edgeOrigin[e2];

        double a0x = mesh.prevX[v0], a0y = mesh.prevY[v0], a0z = mesh.prevZ[v0];
        double b0x = mesh.prevX[v1], b0y = mesh.prevY[v1], b0z = mesh.prevZ[v1];
        double c0x = mesh.prevX[v2], c0y = mesh.prevY[v2], c0z = mesh.prevZ[v2];

        double a1x = mesh.posX[v0], a1y = mesh.posY[v0], a1z = mesh.posZ[v0];
        double b1x = mesh.posX[v1], b1y = mesh.posY[v1], b1z = mesh.posZ[v1];
        double c1x = mesh.posX[v2], c1y = mesh.posY[v2], c1z = mesh.posZ[v2];

        ContinuousCapsuleResult res = queryTriangleMotion(
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z,
                t0, t1);

        if (res.status == QueryStatus.SEPARATED) return false;

        if (res.status == QueryStatus.UNRESOLVED) {
            return applyUnresolvedTriangleBarrier(mesh, v0, v1, v2,
                    a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                    a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z, res);
        }

        if (!isTriangleContactApproaching(
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z,
                t0, t1, dt, res)) {
            return false;
        }

        computeTriangleResponse(
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z,
                t0, t1, dt, res,
                mesh, v0, v1, v2, triangleResponseScratch);

        if (!mesh.isPinned[v0] && mesh.invMass[v0] > 0) {
            mesh.posX[v0] = triangleResponseScratch[6];
            mesh.posY[v0] = triangleResponseScratch[7];
            mesh.posZ[v0] = triangleResponseScratch[8];
            mesh.velX[v0] = triangleResponseScratch[3];
            mesh.velY[v0] = triangleResponseScratch[4];
            mesh.velZ[v0] = triangleResponseScratch[5];
        }
        if (v1 != v0 && !mesh.isPinned[v1] && mesh.invMass[v1] > 0) {
            mesh.posX[v1] = triangleResponseScratch[15];
            mesh.posY[v1] = triangleResponseScratch[16];
            mesh.posZ[v1] = triangleResponseScratch[17];
            mesh.velX[v1] = triangleResponseScratch[12];
            mesh.velY[v1] = triangleResponseScratch[13];
            mesh.velZ[v1] = triangleResponseScratch[14];
        }
        if (v2 != v0 && v2 != v1 && !mesh.isPinned[v2] && mesh.invMass[v2] > 0) {
            mesh.posX[v2] = triangleResponseScratch[24];
            mesh.posY[v2] = triangleResponseScratch[25];
            mesh.posZ[v2] = triangleResponseScratch[26];
            mesh.velX[v2] = triangleResponseScratch[21];
            mesh.velY[v2] = triangleResponseScratch[22];
            mesh.velZ[v2] = triangleResponseScratch[23];
        }

        return true;
    }

    public ContinuousCapsuleResult queryTriangleMotion(
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            double t0, double t1) {

        computeColliderEndpoints(t0, t1);
        if (planeCollider) {
            double ta=planeToi(a0x,a0y,a0z,a1x,a1y,a1z);
            double tb=planeToi(b0x,b0y,b0z,b1x,b1y,b1z);
            double tc=planeToi(c0x,c0y,c0z,c1x,c1y,c1z);
            if (ta<=tb && ta<=tc) return queryPlaneVertex(a0x,a0y,a0z,a1x,a1y,a1z);
            if (tb<=tc) {
                queryPlaneVertex(b0x,b0y,b0z,b1x,b1y,b1z);ccdResult.triW0=0;ccdResult.triW1=1;
            } else {
                queryPlaneVertex(c0x,c0y,c0z,c1x,c1y,c1z);ccdResult.triW0=0;ccdResult.triW2=1;
            }
            return ccdResult;
        }

        return ContinuousCapsuleQuery.queryContinuous(
                s0x, s0y, s0z, e0x, e0y, e0z,
                s1x, s1y, s1z, e1x, e1y, e1z,
                radius,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z,
                ccdWorkspace, ccdResult
        );
    }

    public boolean trySeparateTriangleAlong(
            double nx, double ny, double nz,
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            double t0, double t1,
            ContinuousCapsuleResult outResult) {
        if (planeCollider) return false;
        computeColliderEndpoints(t0, t1);
        boolean separated = ContinuousCapsuleQuery.trySeparateAlong(
                nx, ny, nz,
                s0x, s0y, s0z, e0x, e0y, e0z,
                s1x, s1y, s1z, e1x, e1y, e1z,
                radius,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z,
                outResult);
        if (separated) {
            outResult.normalX = nx;
            outResult.normalY = ny;
            outResult.normalZ = nz;
            return true;
        }
        return false;
    }

    public boolean isTriangleContactApproaching(
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            double t0, double t1, double physicalDt,
            ContinuousCapsuleResult res) {

        if (res.toi > 1e-7) return true;

        double toi = Math.max(0.0, Math.min(1.0, res.toi));
        double u = Math.max(0.0, Math.min(1.0, res.capsuleU));
        double w0 = res.triW0, w1 = res.triW1, w2 = res.triW2;

        double intervalDt = physicalDt;
        if (intervalDt <= 1e-15) intervalDt = 1e-15;

        double vColX = ((1.0 - u) * (s1x - s0x) + u * (e1x - e0x)) / intervalDt;
        double vColY = ((1.0 - u) * (s1y - s0y) + u * (e1y - e0y)) / intervalDt;
        double vColZ = ((1.0 - u) * (s1z - s0z) + u * (e1z - e0z)) / intervalDt;

        double v0x = (a1x - a0x) / intervalDt, v0y = (a1y - a0y) / intervalDt, v0z = (a1z - a0z) / intervalDt;
        double v1x = (b1x - b0x) / intervalDt, v1y = (b1y - b0y) / intervalDt, v1z = (b1z - b0z) / intervalDt;
        double v2x = (c1x - c0x) / intervalDt, v2y = (c1y - c0y) / intervalDt, v2z = (c1z - c0z) / intervalDt;

        double vClothX = w0 * v0x + w1 * v1x + w2 * v2x;
        double vClothY = w0 * v0y + w1 * v1y + w2 * v2y;
        double vClothZ = w0 * v0z + w1 * v1z + w2 * v2z;

        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;
        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;
        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;

        double aToiX = (1.0 - toi) * a0x + toi * a1x;
        double aToiY = (1.0 - toi) * a0y + toi * a1y;
        double aToiZ = (1.0 - toi) * a0z + toi * a1z;
        double bToiX = (1.0 - toi) * b0x + toi * b1x;
        double bToiY = (1.0 - toi) * b0y + toi * b1y;
        double bToiZ = (1.0 - toi) * b0z + toi * b1z;
        double cToiX = (1.0 - toi) * c0x + toi * c1x;
        double cToiY = (1.0 - toi) * c0y + toi * c1y;
        double cToiZ = (1.0 - toi) * c0z + toi * c1z;

        double qToiX = w0 * aToiX + w1 * bToiX + w2 * cToiX;
        double qToiY = w0 * aToiY + w1 * bToiY + w2 * cToiY;
        double qToiZ = w0 * aToiZ + w1 * bToiZ + w2 * cToiZ;

        double nx = -res.normalX;
        double ny = -res.normalY;
        double nz = -res.normalZ;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
        } else {
            nx = qToiX - pToiX; ny = qToiY - pToiY; nz = qToiZ - pToiZ;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) { nx /= nLen; ny /= nLen; nz /= nLen; } else { nx = 0.0; ny = 1.0; nz = 0.0; }
        }

        double dotDist = (qToiX - pToiX) * nx + (qToiY - pToiY) * ny + (qToiZ - pToiZ) * nz;
        double pen = radius - dotDist;
        if (pen > 1e-6) return true;

        double vRelX = vClothX - vColX;
        double vRelY = vClothY - vColY;
        double vRelZ = vClothZ - vColZ;
        double vRelN = vRelX * nx + vRelY * ny + vRelZ * nz;

        return vRelN < -1e-6;
    }

    public void computeTriangleResponse(
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            double t0, double t1, double physicalDt,
            ContinuousCapsuleResult res,
            HalfEdgeMesh mesh, int v0, int v1, int v2,
            double[] outResponse) {

        double toi = Math.max(0.0, Math.min(1.0, res.toi));
        double u = Math.max(0.0, Math.min(1.0, res.capsuleU));
        double w0 = res.triW0, w1 = res.triW1, w2 = res.triW2;
        // A segment uses (a,b,b): combine barycentric weights before computing
        // effective mass, so a repeated vertex receives one impulse only.
        if (v0 == v1) { w0 += w1; w1 = 0.0; }
        if (v0 == v2) { w0 += w2; w2 = 0.0; }
        if (v1 == v2) { w1 += w2; w2 = 0.0; }

        // Collider position & velocity at TOI
        double sToiX = (1.0 - toi) * s0x + toi * s1x;
        double sToiY = (1.0 - toi) * s0y + toi * s1y;
        double sToiZ = (1.0 - toi) * s0z + toi * s1z;

        double eToiX = (1.0 - toi) * e0x + toi * e1x;
        double eToiY = (1.0 - toi) * e0y + toi * e1y;
        double eToiZ = (1.0 - toi) * e0z + toi * e1z;

        double pToiX = (1.0 - u) * sToiX + u * eToiX;
        double pToiY = (1.0 - u) * sToiY + u * eToiY;
        double pToiZ = (1.0 - u) * sToiZ + u * eToiZ;

        double intervalDt = physicalDt;
        if (intervalDt <= 1e-15) intervalDt = 1e-15;

        double vColX = ((1.0 - u) * (s1x - s0x) + u * (e1x - e0x)) / intervalDt;
        double vColY = ((1.0 - u) * (s1y - s0y) + u * (e1y - e0y)) / intervalDt;
        double vColZ = ((1.0 - u) * (s1z - s0z) + u * (e1z - e0z)) / intervalDt;

        // Triangle vertex velocities before collision
        double v0x = (a1x - a0x) / intervalDt, v0y = (a1y - a0y) / intervalDt, v0z = (a1z - a0z) / intervalDt;
        double v1x = (b1x - b0x) / intervalDt, v1y = (b1y - b0y) / intervalDt, v1z = (b1z - b0z) / intervalDt;
        double v2x = (c1x - c0x) / intervalDt, v2y = (c1y - c0y) / intervalDt, v2z = (c1z - c0z) / intervalDt;

        // Triangle contact witness velocity
        double vClothX = w0 * v0x + w1 * v1x + w2 * v2x;
        double vClothY = w0 * v0y + w1 * v1y + w2 * v2y;
        double vClothZ = w0 * v0z + w1 * v1z + w2 * v2z;

        // Triangle vertices and witness position at TOI
        double aToiX = (1.0 - toi) * a0x + toi * a1x;
        double aToiY = (1.0 - toi) * a0y + toi * a1y;
        double aToiZ = (1.0 - toi) * a0z + toi * a1z;

        double bToiX = (1.0 - toi) * b0x + toi * b1x;
        double bToiY = (1.0 - toi) * b0y + toi * b1y;
        double bToiZ = (1.0 - toi) * b0z + toi * b1z;

        double cToiX = (1.0 - toi) * c0x + toi * c1x;
        double cToiY = (1.0 - toi) * c0y + toi * c1y;
        double cToiZ = (1.0 - toi) * c0z + toi * c1z;

        double qToiX = w0 * aToiX + w1 * bToiX + w2 * cToiX;
        double qToiY = w0 * aToiY + w1 * bToiY + w2 * cToiY;
        double qToiZ = w0 * aToiZ + w1 * bToiZ + w2 * cToiZ;

        // Normal pointing from collider towards triangle
        double nx = -res.normalX;
        double ny = -res.normalY;
        double nz = -res.normalZ;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
        } else {
            nx = qToiX - pToiX;
            ny = qToiY - pToiY;
            nz = qToiZ - pToiZ;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) {
                nx /= nLen; ny /= nLen; nz /= nLen;
            } else {
                nx = 0.0; ny = 1.0; nz = 0.0;
            }
        }

        // Relative velocity at witness
        double vRelX = vClothX - vColX;
        double vRelY = vClothY - vColY;
        double vRelZ = vClothZ - vColZ;
        double vRelN = vRelX * nx + vRelY * ny + vRelZ * nz;

        // Penetration depth at contact
        double dotDist = (qToiX - pToiX) * nx + (qToiY - pToiY) * ny + (qToiZ - pToiZ) * nz;
        double pen = radius - dotDist;
        if (pen < 0.0) pen = 0.0;

        double deltaVN = (vRelN < 0.0) ? (-(1.0 + restitution) * vRelN) : 0.0;

        // Tangential friction
        double vRelTx = vRelX - vRelN * nx;
        double vRelTy = vRelY - vRelN * ny;
        double vRelTz = vRelZ - vRelN * nz;
        double vRelTLen = Math.sqrt(vRelTx * vRelTx + vRelTy * vRelTy + vRelTz * vRelTz);

        double deltaVTx = 0.0, deltaVTy = 0.0, deltaVTz = 0.0;
        if (friction > 0.0 && vRelTLen > 1e-12 && vRelN < 0.0) {
            double impulseN = (1.0 + restitution) * (-vRelN);
            double frictionScale = Math.min(1.0, friction * impulseN / vRelTLen);
            deltaVTx = -vRelTx * frictionScale;
            deltaVTy = -vRelTy * frictionScale;
            deltaVTz = -vRelTz * frictionScale;
        }

        double deltaTotalVx = deltaVN * nx + deltaVTx;
        double deltaTotalVy = deltaVN * ny + deltaVTy;
        double deltaTotalVz = deltaVN * nz + deltaVTz;

        double m0 = mesh.invMass[v0], m1 = mesh.invMass[v1], m2 = mesh.invMass[v2];
        double denom = m0 * w0 * w0 + m1 * w1 * w1 + m2 * w2 * w2;
        if (denom <= 1e-12) denom = 1.0;

        double r0 = (!mesh.isPinned[v0] && m0 > 0.0) ? (m0 * w0) / denom : 0.0;
        double r1 = (!mesh.isPinned[v1] && m1 > 0.0) ? (m1 * w1) / denom : 0.0;
        double r2 = (!mesh.isPinned[v2] && m2 > 0.0) ? (m2 * w2) / denom : 0.0;
        if (toi == 0.0 && !planeCollider && pen > 0.0) {
            // Near pinned edges or very light cut vertices, effective barycentric
            // mass can approach zero. Initial overlap is not a swept crossing:
            // resolve it over successive passes instead of sending a node many
            // metres away in a single projection. Scale all position corrections
            // together, retaining their inverse-mass ratios. Swept contacts and
            // the velocity impulse remain unchanged.
            double maxRatio = Math.max(Math.abs(r0),Math.max(Math.abs(r1),Math.abs(r2)));
            if (maxRatio > 0.0) pen = Math.min(pen,radius/maxRatio);
        }

        double remDt = (1.0 - toi) * intervalDt;

        // Vertex 0
        double newV0x = v0x + deltaTotalVx * r0;
        double newV0y = v0y + deltaTotalVy * r0;
        double newV0z = v0z + deltaTotalVz * r0;
        double contact0x = aToiX + nx * pen * r0;
        double contact0y = aToiY + ny * pen * r0;
        double contact0z = aToiZ + nz * pen * r0;
        outResponse[0] = contact0x; outResponse[1] = contact0y; outResponse[2] = contact0z;
        outResponse[3] = newV0x; outResponse[4] = newV0y; outResponse[5] = newV0z;
        outResponse[6] = contact0x + newV0x * remDt;
        outResponse[7] = contact0y + newV0y * remDt;
        outResponse[8] = contact0z + newV0z * remDt;

        // Vertex 1
        double newV1x = v1x + deltaTotalVx * r1;
        double newV1y = v1y + deltaTotalVy * r1;
        double newV1z = v1z + deltaTotalVz * r1;
        double contact1x = bToiX + nx * pen * r1;
        double contact1y = bToiY + ny * pen * r1;
        double contact1z = bToiZ + nz * pen * r1;
        outResponse[9] = contact1x; outResponse[10] = contact1y; outResponse[11] = contact1z;
        outResponse[12] = newV1x; outResponse[13] = newV1y; outResponse[14] = newV1z;
        outResponse[15] = contact1x + newV1x * remDt;
        outResponse[16] = contact1y + newV1y * remDt;
        outResponse[17] = contact1z + newV1z * remDt;

        // Vertex 2
        double newV2x = v2x + deltaTotalVx * r2;
        double newV2y = v2y + deltaTotalVy * r2;
        double newV2z = v2z + deltaTotalVz * r2;
        double contact2x = cToiX + nx * pen * r2;
        double contact2y = cToiY + ny * pen * r2;
        double contact2z = cToiZ + nz * pen * r2;
        outResponse[18] = contact2x; outResponse[19] = contact2y; outResponse[20] = contact2z;
        outResponse[21] = newV2x; outResponse[22] = newV2y; outResponse[23] = newV2z;
        outResponse[24] = contact2x + newV2x * remDt;
        outResponse[25] = contact2y + newV2y * remDt;
        outResponse[26] = contact2z + newV2z * remDt;
    }

    private static double checkSegmentEdge(double p0x, double p0y, double p0z, double p1x, double p1y, double p1z,
                                           double e0x, double e0y, double e0z, double e1x, double e1y, double e1z,
                                           double currentBestDist2, double[] outBuffer) {
        double d1x = p1x - p0x, d1y = p1y - p0y, d1z = p1z - p0z;
        double d2x = e1x - e0x, d2y = e1y - e0y, d2z = e1z - e0z;
        double rx = p0x - e0x, ry = p0y - e0y, rz = p0z - e0z;

        double a = d1x * d1x + d1y * d1y + d1z * d1z;
        double e = d2x * d2x + d2y * d2y + d2z * d2z;
        double f = d2x * rx + d2y * ry + d2z * rz;
        double c = d1x * rx + d1y * ry + d1z * rz;
        double b = d1x * d2x + d1y * d2y + d1z * d2z;

        double denom = a * e - b * b;
        double s = 0.0, t = 0.0;
        if (denom > 1e-12) {
            s = Math.max(0.0, Math.min(1.0, (b * f - c * e) / denom));
        }
        if (e > 1e-12) {
            t = Math.max(0.0, Math.min(1.0, (b * s + f) / e));
        }
        if (a > 1e-12) {
            s = Math.max(0.0, Math.min(1.0, (b * t - c) / a));
        }

        double px = p0x + s * d1x, py = p0y + s * d1y, pz = p0z + s * d1z;
        double qx = e0x + t * d2x, qy = e0y + t * d2y, qz = e0z + t * d2z;
        double dX = qx - px, dY = qy - py, dZ = qz - pz;
        double dist2 = dX * dX + dY * dY + dZ * dZ;

        if (dist2 < currentBestDist2) {
            outBuffer[0] = px; outBuffer[1] = py; outBuffer[2] = pz;
            outBuffer[3] = qx; outBuffer[4] = qy; outBuffer[5] = qz;
            outBuffer[6] = t;
            outBuffer[7] = 1.0;
            return dist2;
        }
        outBuffer[7] = 0.0;
        return currentBestDist2;
    }

    /**
     * Christer Ericson closest point on triangle algorithm.
     * Fills outBuffer with [qx, qy, qz, wA, wB, wC].
     */
    public static void closestPointOnTriangle(
            double px, double py, double pz,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            double[] outBuffer) {

        double abx = bx - ax, aby = by - ay, abz = bz - az;
        double acx = cx - ax, acy = cy - ay, acz = cz - az;
        double apx = px - ax, apy = py - ay, apz = pz - az;

        double d1 = abx * apx + aby * apy + abz * apz;
        double d2 = acx * apx + acy * apy + acz * apz;
        if (d1 <= 0.0 && d2 <= 0.0) {
            outBuffer[0] = ax; outBuffer[1] = ay; outBuffer[2] = az;
            outBuffer[3] = 1.0; outBuffer[4] = 0.0; outBuffer[5] = 0.0;
            return;
        }

        double bpx = px - bx, bpy = py - by, bpz = pz - bz;
        double d3 = abx * bpx + aby * bpy + abz * bpz;
        double d4 = acx * bpx + acy * bpy + acz * bpz;
        if (d3 >= 0.0 && d4 <= d3) {
            outBuffer[0] = bx; outBuffer[1] = by; outBuffer[2] = bz;
            outBuffer[3] = 0.0; outBuffer[4] = 1.0; outBuffer[5] = 0.0;
            return;
        }

        double vc = d1 * d4 - d3 * d2;
        if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
            double v = d1 / (d1 - d3);
            outBuffer[0] = ax + v * abx; outBuffer[1] = ay + v * aby; outBuffer[2] = az + v * abz;
            outBuffer[3] = 1.0 - v; outBuffer[4] = v; outBuffer[5] = 0.0;
            return;
        }

        double cpx = px - cx, cpy = py - cy, cpz = pz - cz;
        double d5 = abx * cpx + aby * cpy + abz * cpz;
        double d6 = acx * cpx + acy * cpy + acz * cpz;
        if (d6 >= 0.0 && d5 <= d6) {
            outBuffer[0] = cx; outBuffer[1] = cy; outBuffer[2] = cz;
            outBuffer[3] = 0.0; outBuffer[4] = 0.0; outBuffer[5] = 1.0;
            return;
        }

        double vb = d5 * d2 - d1 * d6;
        if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
            double w = d2 / (d2 - d6);
            outBuffer[0] = ax + w * acx; outBuffer[1] = ay + w * acy; outBuffer[2] = az + w * acz;
            outBuffer[3] = 1.0 - w; outBuffer[4] = 0.0; outBuffer[5] = w;
            return;
        }

        double va = d3 * d6 - d5 * d4;
        if (va <= 0.0 && (d4 - d3) >= 0.0 && (d5 - d6) >= 0.0) {
            double w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            outBuffer[0] = bx + w * (cx - bx);
            outBuffer[1] = by + w * (cy - by);
            outBuffer[2] = bz + w * (cz - bz);
            outBuffer[3] = 0.0; outBuffer[4] = 1.0 - w; outBuffer[5] = w;
            return;
        }

        double denom = 1.0 / (va + vb + vc);
        double v = vb * denom;
        double w = vc * denom;
        double u = 1.0 - v - w;
        outBuffer[0] = u * ax + v * bx + w * cx;
        outBuffer[1] = u * ay + v * by + w * cy;
        outBuffer[2] = u * az + v * bz + w * cz;
        outBuffer[3] = u; outBuffer[4] = v; outBuffer[5] = w;
    }
}
