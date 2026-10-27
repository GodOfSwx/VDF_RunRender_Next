package dev.archetype.vfx.core;

/** Reusable RMF tables. Root roll follows checkpointed tick seeds, never render call order. */
final class SplineGraphOrbitFrames {
    private final int rings;
    private final double[] tangent, right, positions, localTangent, localRight, localUp;
    private final boolean[] valid;
    private final double[] seed = new double[6];

    SplineGraphOrbitFrames(int edges, int rings) {
        this.rings = rings;
        tangent = new double[edges * rings * 3]; right = new double[tangent.length];
        positions = new double[rings * 3]; localTangent = new double[positions.length];
        localRight = new double[positions.length]; localUp = new double[positions.length];
        valid = new boolean[edges];
    }
    boolean valid(int edge) { return valid[edge]; }

    void build(double[] centers, int[] parents, double[] rootSeeds) {
        for (int edge = 0; edge < parents.length; edge++) {
            int base = edge * rings * 3;
            System.arraycopy(centers, base, positions, 0, positions.length);
            valid[edge] = true;
            for (int ring = 0; ring < rings; ring++) {
                int lo = Math.max(0, ring - 1) * 3, hi = Math.min(rings - 1, ring + 1) * 3;
                double x = positions[hi] - positions[lo], y = positions[hi + 1] - positions[lo + 1], z = positions[hi + 2] - positions[lo + 2];
                double n = Math.hypot(Math.hypot(x, y), z);
                // A sampled cusp has no unique tangent. Use a nonzero adjacent segment consistently.
                if (n <= 1e-12) {
                    lo = ring * 3; hi = (ring < rings - 1 ? ring + 1 : ring - 1) * 3;
                    double sign = ring < rings - 1 ? 1 : -1;
                    x = sign * (positions[hi] - positions[lo]); y = sign * (positions[hi + 1] - positions[lo + 1]); z = sign * (positions[hi + 2] - positions[lo + 2]);
                    n = Math.hypot(Math.hypot(x, y), z);
                }
                if (n <= 1e-12) { valid[edge] = false; break; }
                localTangent[ring * 3] = x / n; localTangent[ring * 3 + 1] = y / n; localTangent[ring * 3 + 2] = z / n;
            }
            if (!valid[edge]) continue;
            int parent = parents[edge];
            if (parent >= 0 && valid[parent]) {
                int end = (parent * rings + rings - 1) * 3;
                System.arraycopy(tangent, end, seed, 0, 3); System.arraycopy(right, end, seed, 3, 3);
            } else {
                System.arraycopy(rootSeeds, edge * 6, seed, 0, 6);
            }
            transport(seed, localTangent, localRight);
            RotationMinimizingFrames.build(positions, localTangent, localRight, localUp, rings, false);
            System.arraycopy(localTangent, 0, tangent, base, positions.length); System.arraycopy(localRight, 0, right, base, positions.length);
        }
    }

    /** Incremental root transport at the simulation boundary; safe with the same input/output seed array. */
    static void updateRoot(double[] centers, int base, double[] source, int seedOffset, double[] out) {
        double bx=centers[base+3]-centers[base],by=centers[base+4]-centers[base+1],bz=centers[base+5]-centers[base+2];
        double n=Math.hypot(Math.hypot(bx,by),bz);if(n<=1e-12)return;
        bx/=n;by/=n;bz/=n;
        double ax=source[seedOffset],ay=source[seedOffset+1],az=source[seedOffset+2];
        double x=source[seedOffset+3],y=source[seedOffset+4],z=source[seedOffset+5];
        double vx=ay*bz-az*by,vy=az*bx-ax*bz,vz=ax*by-ay*bx,dot=Math.clamp(ax*bx+ay*by+az*bz,-1,1);
        if(dot>-1+1e-12){double cx=vy*z-vz*y,cy=vz*x-vx*z,cz=vx*y-vy*x,q=1/(1+dot);
            x+=cx+(vy*cz-vz*cy)*q;y+=cy+(vz*cx-vx*cz)*q;z+=cz+(vx*cy-vy*cx)*q;}
        dot=x*bx+y*by+z*bz;x-=dot*bx;y-=dot*by;z-=dot*bz;n=Math.hypot(Math.hypot(x,y),z);
        if(n<=1e-12)return;
        out[seedOffset]=bx;out[seedOffset+1]=by;out[seedOffset+2]=bz;out[seedOffset+3]=x/n;out[seedOffset+4]=y/n;out[seedOffset+5]=z/n;
    }

    private static void transport(double[] seed, double[] t, double[] out) {
        double ax = seed[0], ay = seed[1], az = seed[2], bx = t[0], by = t[1], bz = t[2];
        double x = seed[3], y = seed[4], z = seed[5];
        double vx = ay * bz - az * by, vy = az * bx - ax * bz, vz = ax * by - ay * bx;
        double dot = Math.clamp(ax * bx + ay * by + az * bz, -1, 1);
        // At the antipode, rotate 180 degrees about the authored right axis; right is unchanged.
        if (dot > -1 + 1e-12) {
            double cx = vy * z - vz * y, cy = vz * x - vx * z, cz = vx * y - vy * x;
            double q = 1 / (1 + dot);
            x += cx + (vy * cz - vz * cy) * q; y += cy + (vz * cx - vx * cz) * q; z += cz + (vx * cy - vy * cx) * q;
        }
        out[0] = x; out[1] = y; out[2] = z;
    }

    /** Writes orthonormal right/up/tangent; interpolates axes then reprojects to the tangent plane. */
    boolean sample(int edge, int hi, double blend, double[] out) {
        if (!valid[edge]) return false;
        int end = hi * 3, start = end - 3;
        double tx = tangent[start] + (tangent[end] - tangent[start]) * blend;
        double ty = tangent[start + 1] + (tangent[end + 1] - tangent[start + 1]) * blend;
        double tz = tangent[start + 2] + (tangent[end + 2] - tangent[start + 2]) * blend;
        double n = Math.hypot(Math.hypot(tx, ty), tz);
        if (n <= 1e-12) { int p = blend < .5 ? start : end; tx = tangent[p]; ty = tangent[p + 1]; tz = tangent[p + 2]; n = 1; }
        tx /= n; ty /= n; tz /= n;
        double rx = right[start] + (right[end] - right[start]) * blend, ry = right[start + 1] + (right[end + 1] - right[start + 1]) * blend, rz = right[start + 2] + (right[end + 2] - right[start + 2]) * blend;
        double dot = rx * tx + ry * ty + rz * tz; rx -= dot * tx; ry -= dot * ty; rz -= dot * tz;
        n = Math.hypot(Math.hypot(rx, ry), rz);
        if (n <= 1e-12) {
            int p = blend < .5 ? start : end; rx = right[p]; ry = right[p + 1]; rz = right[p + 2];
            dot = rx * tx + ry * ty + rz * tz; rx -= dot * tx; ry -= dot * ty; rz -= dot * tz;
            n = Math.hypot(Math.hypot(rx, ry), rz);
        }
        if (n <= 1e-12) return false;
        out[0] = rx / n; out[1] = ry / n; out[2] = rz / n;
        out[3] = ty * out[2] - tz * out[1]; out[4] = tz * out[0] - tx * out[2]; out[5] = tx * out[1] - ty * out[0];
        out[6] = tx; out[7] = ty; out[8] = tz; return true;
    }
}
