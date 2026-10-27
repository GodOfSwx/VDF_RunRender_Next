package dev.archetype.vfx.core.v2.collision;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;

/**
 * Swept Blade Cutter for interactive cutting of dynamic meshes.
 * Tracks a blade segment (base to tip) across animation ticks, computing the swept cutting polygon
 * and slicing intersecting mesh geometry in real-time.
 */
public final class SweptBladeCutter {
    // Current blade segment: base to tip
    public double baseCurrX, baseCurrY, baseCurrZ;
    public double tipCurrX, tipCurrY, tipCurrZ;

    // Previous blade segment: base to tip
    public double basePrevX, basePrevY, basePrevZ;
    public double tipPrevX, tipPrevY, tipPrevZ;

    public double margin = 0.05;

    // Preallocated buffers for 0-heap allocation during cutting
    private final double[] quadBuf = new double[12];
    private final double[] poly1Buf = new double[9];
    private final double[] poly2Buf = new double[9];

    public SweptBladeCutter(double bx, double by, double bz, double tx, double ty, double tz) {
        setBlade(bx, by, bz, tx, ty, tz);
    }

    public void setBlade(double bx, double by, double bz, double tx, double ty, double tz) {
        basePrevX = baseCurrX = bx;
        basePrevY = baseCurrY = by;
        basePrevZ = baseCurrZ = bz;
        tipPrevX = tipCurrX = tx;
        tipPrevY = tipCurrY = ty;
        tipPrevZ = tipCurrZ = tz;
    }

    public void updateBlade(double bx, double by, double bz, double tx, double ty, double tz) {
        basePrevX = baseCurrX;
        basePrevY = baseCurrY;
        basePrevZ = baseCurrZ;
        tipPrevX = tipCurrX;
        tipPrevY = tipCurrY;
        tipPrevZ = tipCurrZ;

        baseCurrX = bx;
        baseCurrY = by;
        baseCurrZ = bz;
        tipCurrX = tx;
        tipCurrY = ty;
        tipCurrZ = tz;
    }

    /**
     * Slices the mesh along the swept blade surface if the blade swung across the mesh.
     * Constructs swept geometry from both base (hilt) and tip to accurately handle
     * pure translation, rotation around stationary hilt, rotation around tip, and general motion.
     * When motion involves simultaneous translation and rotation (non-planar ruled quad / bilinear patch),
     * applies adaptive temporal substepping to bound geometric crease errors.
     * Returns number of sliced triangles.
     */
    public int cut(HalfEdgeMesh mesh) {
        // Evaluate overall sweep curvature/warp
        double u1x = tipPrevX - basePrevX, u1y = tipPrevY - basePrevY, u1z = tipPrevZ - basePrevZ;
        double v1x = tipCurrX - basePrevX, v1y = tipCurrY - basePrevY, v1z = tipCurrZ - basePrevZ;
        double n1x = u1y * v1z - u1z * v1y;
        double n1y = u1z * v1x - u1x * v1z;
        double n1z = u1x * v1y - u1y * v1x;
        double len1 = Math.sqrt(n1x * n1x + n1y * n1y + n1z * n1z);

        double w2x = baseCurrX - basePrevX, w2y = baseCurrY - basePrevY, w2z = baseCurrZ - basePrevZ;
        double n2x = v1y * w2z - v1z * w2y;
        double n2y = v1z * w2x - v1x * w2z;
        double n2z = v1x * w2y - v1y * w2x;
        double len2 = Math.sqrt(n2x * n2x + n2y * n2y + n2z * n2z);

        if (len1 < 1e-6 && len2 < 1e-6) return 0; // Blade did not sweep an area

        // Check if the swept quad is non-planar (ruled bilinear surface)
        if (len1 > 1e-6 && len2 > 1e-6) {
            double dot = (n1x * n2x + n1y * n2y + n1z * n2z) / (len1 * len2);
            // If angle between half-quad normals exceeds tolerance (~10 degrees, cos ~= 0.985), subdivide adaptively
            if (dot < 0.985) {
                double angleRad = Math.acos(Math.max(-1.0, Math.min(1.0, dot)));
                int steps = Math.min(8, Math.max(2, (int) Math.ceil(angleRad / 0.1745)));
                int totalCuts = 0;
                for (int s = 0; s < steps; s++) {
                    double t0 = (double) s / steps;
                    double t1 = (double) (s + 1) / steps;
                    double b0x = basePrevX + t0 * (baseCurrX - basePrevX);
                    double b0y = basePrevY + t0 * (baseCurrY - basePrevY);
                    double b0z = basePrevZ + t0 * (baseCurrZ - basePrevZ);
                    double t0x = tipPrevX + t0 * (tipCurrX - tipPrevX);
                    double t0y = tipPrevY + t0 * (tipCurrY - tipPrevY);
                    double t0z = tipPrevZ + t0 * (tipCurrZ - tipPrevZ);

                    double b1x = basePrevX + t1 * (baseCurrX - basePrevX);
                    double b1y = basePrevY + t1 * (baseCurrY - basePrevY);
                    double b1z = basePrevZ + t1 * (baseCurrZ - basePrevZ);
                    double t1x = tipPrevX + t1 * (tipCurrX - tipPrevX);
                    double t1y = tipPrevY + t1 * (tipCurrY - tipPrevY);
                    double t1z = tipPrevZ + t1 * (tipCurrZ - tipPrevZ);

                    totalCuts += cutSubQuad(mesh, b0x, b0y, b0z, t0x, t0y, t0z, b1x, b1y, b1z, t1x, t1y, t1z);
                }
                return totalCuts;
            }
        }

        return cutSubQuad(mesh, basePrevX, basePrevY, basePrevZ, tipPrevX, tipPrevY, tipPrevZ,
                baseCurrX, baseCurrY, baseCurrZ, tipCurrX, tipCurrY, tipCurrZ);
    }

    private int cutSubQuad(HalfEdgeMesh mesh,
                           double bpX, double bpY, double bpZ, double tpX, double tpY, double tpZ,
                           double bcX, double bcY, double bcZ, double tcX, double tcY, double tcZ) {
        double u1x = tpX - bpX, u1y = tpY - bpY, u1z = tpZ - bpZ;
        double v1x = tcX - bpX, v1y = tcY - bpY, v1z = tcZ - bpZ;
        double n1x = u1y * v1z - u1z * v1y;
        double n1y = u1z * v1x - u1x * v1z;
        double n1z = u1x * v1y - u1y * v1x;
        double len1 = Math.sqrt(n1x * n1x + n1y * n1y + n1z * n1z);

        double w2x = bcX - bpX, w2y = bcY - bpY, w2z = bcZ - bpZ;
        double n2x = v1y * w2z - v1z * w2y;
        double n2y = v1z * w2x - v1x * w2z;
        double n2z = v1x * w2y - v1y * w2x;
        double len2 = Math.sqrt(n2x * n2x + n2y * n2y + n2z * n2z);

        if (len1 < 1e-6 && len2 < 1e-6) return 0;

        double minX = Math.min(Math.min(bpX, tpX), Math.min(bcX, tcX)) - margin;
        double maxX = Math.max(Math.max(bpX, tpX), Math.max(bcX, tcX)) + margin;
        double minY = Math.min(Math.min(bpY, tpY), Math.min(bcY, tcY)) - margin;
        double maxY = Math.max(Math.max(bpY, tpY), Math.max(bcY, tcY)) + margin;
        double minZ = Math.min(Math.min(bpZ, tpZ), Math.min(bcZ, tcZ)) - margin;
        double maxZ = Math.max(Math.max(bpZ, tpZ), Math.max(bcZ, tcZ)) + margin;

        quadBuf[0] = bpX; quadBuf[1] = bpY; quadBuf[2] = bpZ;
        quadBuf[3] = tpX; quadBuf[4] = tpY; quadBuf[5] = tpZ;
        quadBuf[6] = tcX; quadBuf[7] = tcY; quadBuf[8] = tcZ;
        quadBuf[9] = bcX; quadBuf[10] = bcY; quadBuf[11] = bcZ;

        poly1Buf[0] = bpX; poly1Buf[1] = bpY; poly1Buf[2] = bpZ;
        poly1Buf[3] = tpX; poly1Buf[4] = tpY; poly1Buf[5] = tpZ;
        poly1Buf[6] = tcX; poly1Buf[7] = tcY; poly1Buf[8] = tcZ;

        poly2Buf[0] = bpX; poly2Buf[1] = bpY; poly2Buf[2] = bpZ;
        poly2Buf[3] = tcX; poly2Buf[4] = tcY; poly2Buf[5] = tcZ;
        poly2Buf[6] = bcX; poly2Buf[7] = bcY; poly2Buf[8] = bcZ;

        int cuts = 0;
        if (len1 >= len2) {
            n1x /= len1; n1y /= len1; n1z /= len1;
            if (len2 > 1e-6) {
                n2x /= len2; n2y /= len2; n2z /= len2;
                double dot = n1x * n2x + n1y * n2y + n1z * n2z;
                if (Math.abs(dot) >= 0.999) {
                    cuts += mesh.slicePlanePolygon(bpX, bpY, bpZ, n1x, n1y, n1z, minX, minY, minZ, maxX, maxY, maxZ, margin, quadBuf);
                } else {
                    cuts += mesh.slicePlanePolygon(bpX, bpY, bpZ, n1x, n1y, n1z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly1Buf);
                    cuts += mesh.slicePlanePolygon(bcX, bcY, bcZ, n2x, n2y, n2z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly2Buf);
                }
            } else {
                cuts += mesh.slicePlanePolygon(bpX, bpY, bpZ, n1x, n1y, n1z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly1Buf);
            }
        } else {
            n2x /= len2; n2y /= len2; n2z /= len2;
            if (len1 > 1e-6) {
                n1x /= len1; n1y /= len1; n1z /= len1;
                double dot = n1x * n2x + n1y * n2y + n1z * n2z;
                if (Math.abs(dot) >= 0.999) {
                    cuts += mesh.slicePlanePolygon(bcX, bcY, bcZ, n2x, n2y, n2z, minX, minY, minZ, maxX, maxY, maxZ, margin, quadBuf);
                } else {
                    cuts += mesh.slicePlanePolygon(bcX, bcY, bcZ, n2x, n2y, n2z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly2Buf);
                    cuts += mesh.slicePlanePolygon(bpX, bpY, bpZ, n1x, n1y, n1z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly1Buf);
                }
            } else {
                cuts += mesh.slicePlanePolygon(bcX, bcY, bcZ, n2x, n2y, n2z, minX, minY, minZ, maxX, maxY, maxZ, margin, poly2Buf);
            }
        }
        return cuts;
    }
}
