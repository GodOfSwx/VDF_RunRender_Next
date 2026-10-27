package dev.archetype.vfx.core.v2.collision;

/**
 * Robust, zero-allocation static distance computation between a 3D line segment and a 3D triangle.
 * Evaluates face interior crossings, endpoint projections, and edge-edge closest approaches
 * in a local relative frame to prevent floating-point catastrophic cancellation.
 */
public final class SegmentTriangleDistance {

    private SegmentTriangleDistance() {}

    /**
     * Computes the minimum distance and witness points between segment [S, E] and triangle [A, B, C].
     * Fills {@code outResult} with witness points, barycentric coordinates, capsule parameter u,
     * normal, and distance. Uses {@code scratch} buffer to ensure 0-heap allocation.
     *
     * @return minimum distance between segment and triangle.
     */
    public static double computeDistance(
            double sx, double sy, double sz,
            double ex, double ey, double ez,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            ContinuousCapsuleResult outResult,
            double[] scratch) {

        // Relative frame: origin at A
        double bxRel = bx - ax, byRel = by - ay, bzRel = bz - az;
        double cxRel = cx - ax, cyRel = cy - ay, czRel = cz - az;
        double sxRel = sx - ax, syRel = sy - ay, szRel = sz - az;
        double exRel = ex - ax, eyRel = ey - ay, ezRel = ez - az;
        boolean point = exRel == sxRel && eyRel == syRel && ezRel == szRel;

        // [A,B,A] is exactly a segment. Retain the existing point path when A=B:
        // its endpoint projections are important at very large CCD scales.
        // Do not evaluate its duplicate edges and endpoint/triangle projections.
        if (cxRel == 0 && cyRel == 0 && czRel == 0
                && (bxRel != 0 || byRel != 0 || bzRel != 0)) {
            double squared = segmentSegmentDistanceRel(sxRel, syRel, szRel, exRel, eyRel, ezRel,
                    0, 0, 0, bxRel, byRel, bzRel, scratch);
            double dist = Math.sqrt(Math.max(0, squared));
            outResult.distance = dist; outResult.capsuleU = scratch[6];
            outResult.triW0 = 1 - scratch[7]; outResult.triW1 = scratch[7]; outResult.triW2 = 0;
            outResult.witnessCapsuleX = scratch[0] + ax; outResult.witnessCapsuleY = scratch[1] + ay;
            outResult.witnessCapsuleZ = scratch[2] + az;
            outResult.witnessTriangleX = scratch[3] + ax; outResult.witnessTriangleY = scratch[4] + ay;
            outResult.witnessTriangleZ = scratch[5] + az;
            outResult.normalX = dist > 1e-12 ? (scratch[0] - scratch[3]) / dist : 0;
            outResult.normalY = dist > 1e-12 ? (scratch[1] - scratch[4]) / dist : 1;
            outResult.normalZ = dist > 1e-12 ? (scratch[2] - scratch[5]) / dist : 0;
            return dist;
        }

        // Triangle normal
        double fnx = byRel * czRel - bzRel * cyRel;
        double fny = bzRel * cxRel - bxRel * czRel;
        double fnz = bxRel * cyRel - byRel * cxRel;
        double fnLen2 = fnx * fnx + fny * fny + fnz * fnz;

        double d00 = bxRel * bxRel + byRel * byRel + bzRel * bzRel;
        double d01 = bxRel * cxRel + byRel * cyRel + bzRel * czRel;
        double d11 = cxRel * cxRel + cyRel * cyRel + czRel * czRel;
        double scale2 = d00 * d11;

        double unx = 0.0, uny = 1.0, unz = 0.0;
        boolean hasPlane = false;
        if (fnLen2 > 1e-28 && (scale2 <= 1e-28 || fnLen2 > 1e-14 * scale2)) {
            hasPlane = true;
            if (!point) {
                double invLen = 1.0 / Math.sqrt(fnLen2);
                unx = fnx * invLen;
                uny = fny * invLen;
                unz = fnz * invLen;
            }
        }

        // 1. Direct plane crossing check
        if (hasPlane && !point) {
            double ds = sxRel * unx + syRel * uny + szRel * unz;
            double de = exRel * unx + eyRel * uny + ezRel * unz;

            if (ds * de <= 0.0 && Math.abs(ds - de) > 1e-20) {
                double tPlane = ds / (ds - de);
                tPlane = Math.max(0.0, Math.min(1.0, tPlane));
                double px = sxRel + tPlane * (exRel - sxRel);
                double py = syRel + tPlane * (eyRel - syRel);
                double pz = szRel + tPlane * (ezRel - szRel);

                // Barycentric test of px, py, pz against triangle (0, 0, 0), bRel, cRel
                double d20 = px * bxRel + py * byRel + pz * bzRel;
                double d21 = px * cxRel + py * cyRel + pz * czRel;
                double denom = d00 * d11 - d01 * d01;

                if (denom > 1e-28 && (scale2 <= 1e-28 || denom > 1e-14 * scale2)) {
                    double invDenom = 1.0 / denom;
                    double w1 = (d11 * d20 - d01 * d21) * invDenom;
                    double w2 = (d00 * d21 - d01 * d20) * invDenom;
                    double w0 = 1.0 - w1 - w2;

                    if (w0 >= -1e-8 && w1 >= -1e-8 && w2 >= -1e-8) {
                        // Interior piercing: distance = 0
                        outResult.distance = 0.0;
                        outResult.capsuleU = tPlane;
                        outResult.triW0 = Math.max(0.0, Math.min(1.0, w0));
                        outResult.triW1 = Math.max(0.0, Math.min(1.0, w1));
                        outResult.triW2 = Math.max(0.0, Math.min(1.0, w2));

                        outResult.witnessCapsuleX = px + ax;
                        outResult.witnessCapsuleY = py + ay;
                        outResult.witnessCapsuleZ = pz + az;

                        outResult.witnessTriangleX = px + ax;
                        outResult.witnessTriangleY = py + ay;
                        outResult.witnessTriangleZ = pz + az;

                        double sign = (de >= ds) ? 1.0 : -1.0;
                        outResult.normalX = unx * sign;
                        outResult.normalY = uny * sign;
                        outResult.normalZ = unz * sign;
                        return 0.0;
                    }
                }
            }
        }

        double bestDist2 = Double.POSITIVE_INFINITY;
        double bestPx = sxRel, bestPy = syRel, bestPz = szRel;
        double bestQx = 0.0, bestQy = 0.0, bestQz = 0.0;
        double bestU = 0.0;
        double bestW0 = 1.0, bestW1 = 0.0, bestW2 = 0.0;

        // 2. Segment endpoint S to triangle
        closestPointOnTriangleRel(sxRel, syRel, szRel, bxRel, byRel, bzRel, cxRel, cyRel, czRel, scratch);
        double qsx = scratch[0], qsy = scratch[1], qsz = scratch[2];
        double dx = sxRel - qsx, dy = syRel - qsy, dz = szRel - qsz;
        double d2S = dx * dx + dy * dy + dz * dz;
        if (d2S < bestDist2) {
            bestDist2 = d2S;
            bestPx = sxRel; bestPy = syRel; bestPz = szRel;
            bestQx = qsx; bestQy = qsy; bestQz = qsz;
            bestU = 0.0;
            bestW0 = scratch[3]; bestW1 = scratch[4]; bestW2 = scratch[5];
        }

        // 3. Segment endpoint E to triangle. For a point capsule this is
        // exactly the already evaluated S, including all rounded intermediates.
        // Keep the three edge probes below: ill-conditioned triangles may need
        // their more accurate witnesses even when the capsule is a point.
        if (exRel != sxRel || eyRel != syRel || ezRel != szRel) {
            closestPointOnTriangleRel(exRel, eyRel, ezRel, bxRel, byRel, bzRel, cxRel, cyRel, czRel, scratch);
            double qex = scratch[0], qey = scratch[1], qez = scratch[2];
            dx = exRel - qex; dy = eyRel - qey; dz = ezRel - qez;
            double d2E = dx * dx + dy * dy + dz * dz;
            if (d2E < bestDist2) {
                bestDist2 = d2E;
                bestPx = exRel; bestPy = eyRel; bestPz = ezRel;
                bestQx = qex; bestQy = qey; bestQz = qez;
                bestU = 1.0;
                bestW0 = scratch[3]; bestW1 = scratch[4]; bestW2 = scratch[5];
            }
        }

        // 4. Segment [S, E] vs Edge 0: (0,0,0) -> B
        double d2Edge0 = segmentSegmentDistanceRel(
                sxRel, syRel, szRel, exRel, eyRel, ezRel,
                0.0, 0.0, 0.0, bxRel, byRel, bzRel, scratch);
        if (d2Edge0 < bestDist2) {
            bestDist2 = d2Edge0;
            bestPx = scratch[0]; bestPy = scratch[1]; bestPz = scratch[2];
            bestQx = scratch[3]; bestQy = scratch[4]; bestQz = scratch[5];
            bestU = scratch[6];
            double tEdge = scratch[7];
            bestW0 = 1.0 - tEdge; bestW1 = tEdge; bestW2 = 0.0;
        }

        // 5. Segment [S, E] vs Edge 1: B -> C
        double d2Edge1 = segmentSegmentDistanceRel(
                sxRel, syRel, szRel, exRel, eyRel, ezRel,
                bxRel, byRel, bzRel, cxRel, cyRel, czRel, scratch);
        if (d2Edge1 < bestDist2) {
            bestDist2 = d2Edge1;
            bestPx = scratch[0]; bestPy = scratch[1]; bestPz = scratch[2];
            bestQx = scratch[3]; bestQy = scratch[4]; bestQz = scratch[5];
            bestU = scratch[6];
            double tEdge = scratch[7];
            bestW0 = 0.0; bestW1 = 1.0 - tEdge; bestW2 = tEdge;
        }

        // 6. Segment [S, E] vs Edge 2: C -> (0,0,0)
        double d2Edge2 = segmentSegmentDistanceRel(
                sxRel, syRel, szRel, exRel, eyRel, ezRel,
                cxRel, cyRel, czRel, 0.0, 0.0, 0.0, scratch);
        if (d2Edge2 < bestDist2) {
            bestDist2 = d2Edge2;
            bestPx = scratch[0]; bestPy = scratch[1]; bestPz = scratch[2];
            bestQx = scratch[3]; bestQy = scratch[4]; bestQz = scratch[5];
            bestU = scratch[6];
            double tEdge = scratch[7];
            bestW0 = tEdge; bestW1 = 0.0; bestW2 = 1.0 - tEdge;
        }

        double dist = Math.sqrt(Math.max(0.0, bestDist2));
        outResult.distance = dist;
        outResult.capsuleU = bestU;
        outResult.triW0 = bestW0;
        outResult.triW1 = bestW1;
        outResult.triW2 = bestW2;

        outResult.witnessCapsuleX = bestPx + ax;
        outResult.witnessCapsuleY = bestPy + ay;
        outResult.witnessCapsuleZ = bestPz + az;

        outResult.witnessTriangleX = bestQx + ax;
        outResult.witnessTriangleY = bestQy + ay;
        outResult.witnessTriangleZ = bestQz + az;

        if (dist > 1e-12) {
            double invD = 1.0 / dist;
            outResult.normalX = (bestPx - bestQx) * invD;
            outResult.normalY = (bestPy - bestQy) * invD;
            outResult.normalZ = (bestPz - bestQz) * invD;
        } else if (hasPlane) {
            // A point cannot pierce the plane along a nonzero segment. Its
            // plane normal is needed only for the zero-distance fallback;
            // retain exactly the same normalization in that case.
            if (point) {
                double invLen = 1.0 / Math.sqrt(fnLen2);
                unx = fnx * invLen;
                uny = fny * invLen;
                unz = fnz * invLen;
            }
            outResult.normalX = unx;
            outResult.normalY = uny;
            outResult.normalZ = unz;
        } else {
            outResult.normalX = 0.0;
            outResult.normalY = 1.0;
            outResult.normalZ = 0.0;
        }

        return dist;
    }

    private static void closestPointOnTriangleRel(
            double px, double py, double pz,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            double[] outBuffer) {

        double d1 = bx * px + by * py + bz * pz;
        double d2 = cx * px + cy * py + cz * pz;
        if (d1 <= 0.0 && d2 <= 0.0) {
            outBuffer[0] = 0.0; outBuffer[1] = 0.0; outBuffer[2] = 0.0;
            outBuffer[3] = 1.0; outBuffer[4] = 0.0; outBuffer[5] = 0.0;
            return;
        }

        double bpx = px - bx, bpy = py - by, bpz = pz - bz;
        double d3 = bx * bpx + by * bpy + bz * bpz;
        double d4 = cx * bpx + cy * bpy + cz * bpz;
        if (d3 >= 0.0 && d4 <= d3) {
            outBuffer[0] = bx; outBuffer[1] = by; outBuffer[2] = bz;
            outBuffer[3] = 0.0; outBuffer[4] = 1.0; outBuffer[5] = 0.0;
            return;
        }

        double vc = d1 * d4 - d3 * d2;
        if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
            double v = d1 / (d1 - d3);
            outBuffer[0] = v * bx; outBuffer[1] = v * by; outBuffer[2] = v * bz;
            outBuffer[3] = 1.0 - v; outBuffer[4] = v; outBuffer[5] = 0.0;
            return;
        }

        double cpx = px - cx, cpy = py - cy, cpz = pz - cz;
        double d5 = bx * cpx + by * cpy + bz * cpz;
        double d6 = cx * cpx + cy * cpy + cz * cpz;
        if (d6 >= 0.0 && d5 <= d6) {
            outBuffer[0] = cx; outBuffer[1] = cy; outBuffer[2] = cz;
            outBuffer[3] = 0.0; outBuffer[4] = 0.0; outBuffer[5] = 1.0;
            return;
        }

        double vb = d5 * d2 - d1 * d6;
        if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
            double w = d2 / (d2 - d6);
            outBuffer[0] = w * cx; outBuffer[1] = w * cy; outBuffer[2] = w * cz;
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
        outBuffer[0] = v * bx + w * cx;
        outBuffer[1] = v * by + w * cy;
        outBuffer[2] = v * bz + w * cz;
        outBuffer[3] = u; outBuffer[4] = v; outBuffer[5] = w;
    }

    private static double segmentSegmentDistanceRel(
            double p1x, double p1y, double p1z,
            double q1x, double q1y, double q1z,
            double p2x, double p2y, double p2z,
            double q2x, double q2y, double q2z,
            double[] outBuffer) {

        double d1x = q1x - p1x, d1y = q1y - p1y, d1z = q1z - p1z;
        double d2x = q2x - p2x, d2y = q2y - p2y, d2z = q2z - p2z;
        double rx = p1x - p2x, ry = p1y - p2y, rz = p1z - p2z;

        double a = d1x * d1x + d1y * d1y + d1z * d1z;
        double e = d2x * d2x + d2y * d2y + d2z * d2z;
        double f = d2x * rx + d2y * ry + d2z * rz;

        double s = 0.0, t = 0.0;

        if (a <= 1e-28 && e <= 1e-28) {
            // Both degenerate to points
            s = 0.0; t = 0.0;
        } else if (a <= 1e-28) {
            s = 0.0;
            t = Math.max(0.0, Math.min(1.0, f / e));
        } else {
            double c = d1x * rx + d1y * ry + d1z * rz;
            if (e <= 1e-28) {
                t = 0.0;
                s = Math.max(0.0, Math.min(1.0, -c / a));
            } else {
                double b = d1x * d2x + d1y * d2y + d1z * d2z;
                // |d1 x d2|² avoids cancellation in a*e-b*b for almost parallel
                // edges. Their interior closest pair must not be discarded.
                double crossX = differenceOfProducts(d1y,d2z,d1z,d2y);
                double crossY = differenceOfProducts(d1z,d2x,d1x,d2z);
                double crossZ = differenceOfProducts(d1x,d2y,d1y,d2x);
                double denom = crossX*crossX + crossY*crossY + crossZ*crossZ;

                if (denom > 0.0) {
                    double rxCross = differenceOfProducts(d2y,rz,d2z,ry);
                    double ryCross = differenceOfProducts(d2z,rx,d2x,rz);
                    double rzCross = differenceOfProducts(d2x,ry,d2y,rx);
                    double numerator = rxCross*crossX + ryCross*crossY + rzCross*crossZ;
                    s = Math.max(0.0, Math.min(1.0, numerator / denom));
                } else {
                    s = 0.0;
                }

                t = (b * s + f) / e;
                if (t < 0.0) {
                    t = 0.0;
                    s = Math.max(0.0, Math.min(1.0, -c / a));
                } else if (t > 1.0) {
                    t = 1.0;
                    s = Math.max(0.0, Math.min(1.0, (b - c) / a));
                }
            }
        }

        double c1x = p1x + s * d1x, c1y = p1y + s * d1y, c1z = p1z + s * d1z;
        double c2x = p2x + t * d2x, c2y = p2y + t * d2y, c2z = p2z + t * d2z;
        double dx = c1x - c2x, dy = c1y - c2y, dz = c1z - c2z;

        outBuffer[0] = c1x; outBuffer[1] = c1y; outBuffer[2] = c1z;
        outBuffer[3] = c2x; outBuffer[4] = c2y; outBuffer[5] = c2z;
        outBuffer[6] = s;
        outBuffer[7] = t;

        return dx * dx + dy * dy + dz * dz;
    }

    private static double differenceOfProducts(double a,double b,double c,double d) {
        double ab=a*b, cd=c*d;
        return (ab-cd) + (Math.fma(a,b,-ab)-Math.fma(c,d,-cd));
    }
}
