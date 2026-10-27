package dev.archetype.vfx.core.v2.benchmark;

import java.math.BigDecimal;

/**
 * Independent double-precision interval-search reference
 * for Continuous Collision Detection (CCD) between a moving capsule and a moving triangle.
 *
 * Key Design Principles:
 * 1. ZERO dependency on Core's SegmentTriangleDistance or pruning heuristics.
 * 2. Uses pure Euclidean feature distance from first principles.
 * 3. Bounds separation over intervals using the convex Lipschitz bound:
 *    |d(t1) - d(t2)| <= V_rel_max * |t1 - t2|.
 * 4. Returns a bracket for earliest Time-Of-Impact (TOI).
 * 5. If budget is exhausted with uncertified intervals before a candidate, returns ORACLE_UNRESOLVED.
 * This is not a general outward-rounded interval-arithmetic proof. Analytical references
 * validate known families independently; numerical boundary cases may remain unresolved.
 */
public final class IndependentIntervalOracle {

    public static final double TIME_TOLERANCE = 1e-7;
    public static final int MAX_ORACLE_ITERATIONS = 65536;
    public static final int MAX_STACK_DEPTH = 2048;

    public enum OracleStatus {
        CONTACT,
        SEPARATED,
        ORACLE_UNRESOLVED
    }

    public static final class OracleResult {
        public OracleStatus status = OracleStatus.SEPARATED;
        public double earliestToi = 1.0;
        public int nodesEvaluated = 0;
        public double minUncertified = 1.0;
        public double toiLower = 1.0;
        public double toiUpper = 1.0;

        public void reset() {
            status = OracleStatus.SEPARATED;
            earliestToi = 1.0;
            nodesEvaluated = 0;
            minUncertified = 1.0;
            toiLower = toiUpper = 1.0;
        }
    }

    private final double[] tMinStack = new double[MAX_STACK_DEPTH];
    private final double[] tMaxStack = new double[MAX_STACK_DEPTH];
    private int stackPtr = 0;

    public OracleResult solve(
            double s0x, double s0y, double s0z,
            double e0x, double e0y, double e0z,
            double s1x, double s1y, double s1z,
            double e1x, double e1y, double e1z,
            double radius,
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            OracleResult out) {

        out.reset();
        stackPtr = 0;

        double effRadius = Math.max(1e-6, radius);

        // Relative velocities across all 6 endpoint-vertex pairs
        double dSx = s1x - s0x, dSy = s1y - s0y, dSz = s1z - s0z;
        double dEx = e1x - e0x, dEy = e1y - e0y, dEz = e1z - e0z;
        double dAx = a1x - a0x, dAy = a1y - a0y, dAz = a1z - a0z;
        double dBx = b1x - b0x, dBy = b1y - b0y, dBz = b1z - b0z;
        double dCx = c1x - c0x, dCy = c1y - c0y, dCz = c1z - c0z;

        double vMaxSq = 0.0;
        vMaxSq = Math.max(vMaxSq, distSq(dSx - dAx, dSy - dAy, dSz - dAz));
        vMaxSq = Math.max(vMaxSq, distSq(dSx - dBx, dSy - dBy, dSz - dBz));
        vMaxSq = Math.max(vMaxSq, distSq(dSx - dCx, dSy - dCy, dSz - dCz));
        vMaxSq = Math.max(vMaxSq, distSq(dEx - dAx, dEy - dAy, dEz - dAz));
        vMaxSq = Math.max(vMaxSq, distSq(dEx - dBx, dEy - dBy, dEz - dBz));
        vMaxSq = Math.max(vMaxSq, distSq(dEx - dCx, dEy - dCy, dEz - dCz));
        double vRelMax = Math.sqrt(vMaxSq);

        // Immediate check at t = 0
        double d0 = computeExactDistanceAtTime(
                0.0, s0x, s0y, s0z, e0x, e0y, e0z, dSx, dSy, dSz, dEx, dEy, dEz,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, dAx, dAy, dAz, dBx, dBy, dBz, dCx, dCy, dCz);
        out.nodesEvaluated++;
        if (d0 <= effRadius) {
            out.status = OracleStatus.CONTACT;
            out.earliestToi = 0.0;
            out.toiLower = out.toiUpper = 0.0;
            return out;
        }

        if (vRelMax == 0.0) {
            out.status = OracleStatus.SEPARATED;
            out.earliestToi = 1.0;
            return out;
        }

        // Branch-and-bound interval exploration over [0, 1]
        push(0.0, 1.0);
        double bestContact = 1.0;
        boolean foundContact = false;

        // Check endpoint t = 1.0 early
        double d1 = computeExactDistanceAtTime(
                1.0, s0x, s0y, s0z, e0x, e0y, e0z, dSx, dSy, dSz, dEx, dEy, dEz,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, dAx, dAy, dAz, dBx, dBy, dBz, dCx, dCy, dCz);
        out.nodesEvaluated++;
        if (d1 <= effRadius) {
            bestContact = 1.0;
            foundContact = true;
        }

        double minUnresolved = Double.POSITIVE_INFINITY;
        boolean budgetExhausted = false;

        while (stackPtr > 0) {
            if (out.nodesEvaluated >= MAX_ORACLE_ITERATIONS) {
                budgetExhausted = true;
                break;
            }

            int idx = --stackPtr;
            double ta = tMinStack[idx];
            double tb = tMaxStack[idx];

            if (tb > bestContact) tb = bestContact;
            if (ta >= bestContact) continue;

            if (foundContact && bestContact - ta <= TIME_TOLERANCE) {
                // Interval is so close to bestContact that it cannot precede it beyond tolerance
                minUnresolved = Math.min(minUnresolved, ta);
                continue;
            }

            out.nodesEvaluated++;
            double tm = 0.5 * (ta + tb);
            double dm = computeExactDistanceAtTime(
                    tm, s0x, s0y, s0z, e0x, e0y, e0z, dSx, dSy, dSz, dEx, dEy, dEz,
                    a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, dAx, dAy, dAz, dBx, dBy, dBz, dCx, dCy, dCz);

            if (dm <= effRadius) {
                foundContact = true;
                if (tm < bestContact) {
                    bestContact = tm;
                }
                if (tm - ta > TIME_TOLERANCE && stackPtr < MAX_STACK_DEPTH) {
                    push(ta, tm);
                } else if (tm > ta) {
                    minUnresolved = Math.min(minUnresolved, ta);
                }
                continue;
            }

            double halfLen = 0.5 * (tb - ta);
            // Lipschitz lower bound with a floating-point safety margin.
            if (dm - halfLen * vRelMax - 32 * Math.ulp(dm + halfLen * vRelMax) > effRadius) {
                continue;
            }

            // Separating-plane test over swept convex hulls across [ta, tb].
            if (isIntervalSeparatedByAxes(ta, tb, tm, effRadius,
                    s0x, s0y, s0z, e0x, e0y, e0z, dSx, dSy, dSz, dEx, dEy, dEz,
                    a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, dAx, dAy, dAz, dBx, dBy, dBz, dCx, dCy, dCz)) {
                continue;
            }

            if (tb - ta <= TIME_TOLERANCE) {
                // Cannot bisect further without exceeding floating tolerance
                minUnresolved = Math.min(minUnresolved, ta);
                continue;
            }

            if (stackPtr + 2 <= MAX_STACK_DEPTH) {
                // Push right child first, then left child (left is popped first to search earlier times)
                push(tm, tb);
                push(ta, tm);
            } else {
                minUnresolved = Math.min(minUnresolved, ta);
                budgetExhausted = true;
                break;
            }
        }

        if (budgetExhausted) {
            for (int i = 0; i < stackPtr; i++) {
                if (tMinStack[i] < bestContact) {
                    minUnresolved = Math.min(minUnresolved, tMinStack[i]);
                }
            }
        }

        out.minUncertified = minUnresolved;
        out.toiLower = Math.min(minUnresolved, bestContact);
        out.toiUpper = foundContact ? bestContact : 1.0;

        if (foundContact) {
            if (minUnresolved < bestContact && (bestContact - minUnresolved) > TIME_TOLERANCE) {
                // There is an uncertified interval strictly earlier than bestContact
                out.status = OracleStatus.ORACLE_UNRESOLVED;
                out.earliestToi = minUnresolved;
            } else {
                out.status = OracleStatus.CONTACT;
                out.earliestToi = bestContact;
            }
        } else {
            if (minUnresolved < Double.POSITIVE_INFINITY || budgetExhausted) {
                out.status = OracleStatus.ORACLE_UNRESOLVED;
                out.earliestToi = minUnresolved;
            } else {
                out.status = OracleStatus.SEPARATED;
                out.earliestToi = 1.0;
            }
        }

        return out;
    }

    private void push(double ta, double tb) {
        if (stackPtr < MAX_STACK_DEPTH) {
            tMinStack[stackPtr] = ta;
            tMaxStack[stackPtr] = tb;
            stackPtr++;
        }
    }

    private static double distSq(double x, double y, double z) {
        return x * x + y * y + z * z;
    }

    /**
     * Euclidean feature distance from first principles, evaluated in double precision.
     */
    public static double computeExactDistanceAtTime(
            double t,
            double s0x, double s0y, double s0z, double e0x, double e0y, double e0z,
            double dSx, double dSy, double dSz, double dEx, double dEy, double dEz,
            double a0x, double a0y, double a0z, double b0x, double b0y, double b0z, double c0x, double c0y, double c0z,
            double dAx, double dAy, double dAz, double dBx, double dBy, double dBz, double dCx, double dCy, double dCz) {

        double sx = s0x + t * dSx, sy = s0y + t * dSy, sz = s0z + t * dSz;
        double ex = e0x + t * dEx, ey = e0y + t * dEy, ez = e0z + t * dEz;
        double ax = a0x + t * dAx, ay = a0y + t * dAy, az = a0z + t * dAz;
        double bx = b0x + t * dBx, by = b0y + t * dBy, bz = b0z + t * dBz;
        double cx = c0x + t * dCx, cy = c0y + t * dCy, cz = c0z + t * dCz;

        // 1. Direct segment-triangle plane piercing
        double abX = bx - ax, abY = by - ay, abZ = bz - az;
        double acX = cx - ax, acY = cy - ay, acZ = cz - az;
        double fnX = abY * acZ - abZ * acY;
        double fnY = abZ * acX - abX * acZ;
        double fnZ = abX * acY - abY * acX;
        double fnLenSq = fnX * fnX + fnY * fnY + fnZ * fnZ;

        if (fnLenSq > 0.0) {
            double fnInv = 1.0 / Math.sqrt(fnLenSq);
            double nx = fnX * fnInv, ny = fnY * fnInv, nz = fnZ * fnInv;
            double ds = (sx - ax) * nx + (sy - ay) * ny + (sz - az) * nz;
            double de = (ex - ax) * nx + (ey - ay) * ny + (ez - az) * nz;
            if (ds * de <= 0.0 && ds != de) {
                double uPlane = ds / (ds - de);
                if (uPlane >= 0.0 && uPlane <= 1.0) {
                    double px = sx + uPlane * (ex - sx);
                    double py = sy + uPlane * (ey - sy);
                    double pz = sz + uPlane * (ez - sz);
                    if (isPointInsideTriangle(px, py, pz, ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz)) {
                        return 0.0; // Pierces interior!
                    }
                }
            }
        }

        // 2. Minimum of 2 endpoints to triangle
        double minD = pointTriangleDistance(sx, sy, sz, ax, ay, az, bx, by, bz, cx, cy, cz);
        minD = Math.min(minD, pointTriangleDistance(ex, ey, ez, ax, ay, az, bx, by, bz, cx, cy, cz));

        // 3. Minimum of segment to 3 triangle edges
        minD = Math.min(minD, segmentSegmentDistance(sx, sy, sz, ex, ey, ez, ax, ay, az, bx, by, bz));
        minD = Math.min(minD, segmentSegmentDistance(sx, sy, sz, ex, ey, ez, bx, by, bz, cx, cy, cz));
        minD = Math.min(minD, segmentSegmentDistance(sx, sy, sz, ex, ey, ez, cx, cy, cz, ax, ay, az));

        return minD;
    }

    private static boolean isPointInsideTriangle(
            double px, double py, double pz,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            double nx, double ny, double nz) {

        // Cross product edge tests against normal
        double v0x = px - ax, v0y = py - ay, v0z = pz - az;
        double e0x = bx - ax, e0y = by - ay, e0z = bz - az;
        if (!nonnegativeEdge(e0x, e0y, e0z, v0x, v0y, v0z, nx, ny, nz)) return false;

        double v1x = px - bx, v1y = py - by, v1z = pz - bz;
        double e1x = cx - bx, e1y = cy - by, e1z = cz - bz;
        if (!nonnegativeEdge(e1x, e1y, e1z, v1x, v1y, v1z, nx, ny, nz)) return false;

        double v2x = px - cx, v2y = py - cy, v2z = pz - cz;
        double e2x = ax - cx, e2y = ay - cy, e2z = az - cz;
        return nonnegativeEdge(e2x, e2y, e2z, v2x, v2y, v2z, nx, ny, nz);
    }

    private static boolean nonnegativeEdge(double ex, double ey, double ez,
            double px, double py, double pz, double nx, double ny, double nz) {
        double a = ey * pz * nx, b = ez * py * nx;
        double c = ez * px * ny, d = ex * pz * ny;
        double e = ex * py * nz, f = ey * px * nz;
        double sign = a - b + c - d + e - f;
        double error = 32 * Math.ulp(Math.abs(a) + Math.abs(b) + Math.abs(c)
                + Math.abs(d) + Math.abs(e) + Math.abs(f));
        if (sign > error) return true;
        if (sign < -error) return false;
        // Resolve cancellation using the exact binary values of these inputs, instead
        // of enlarging a small triangle by an absolute area epsilon.
        BigDecimal x = new BigDecimal(ex), y = new BigDecimal(ey), z = new BigDecimal(ez);
        BigDecimal qx = new BigDecimal(px), qy = new BigDecimal(py), qz = new BigDecimal(pz);
        return y.multiply(qz).subtract(z.multiply(qy)).multiply(new BigDecimal(nx))
                .add(z.multiply(qx).subtract(x.multiply(qz)).multiply(new BigDecimal(ny)))
                .add(x.multiply(qy).subtract(y.multiply(qx)).multiply(new BigDecimal(nz))).signum() >= 0;
    }

    public static double pointTriangleDistance(
            double px, double py, double pz,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz) {

        double abX = bx - ax, abY = by - ay, abZ = bz - az;
        double acX = cx - ax, acY = cy - ay, acZ = cz - az;
        double fnX = abY * acZ - abZ * acY;
        double fnY = abZ * acX - abX * acZ;
        double fnZ = abX * acY - abY * acX;
        double fnLenSq = fnX * fnX + fnY * fnY + fnZ * fnZ;

        if (fnLenSq > 0.0) {
            double fnInv = 1.0 / Math.sqrt(fnLenSq);
            double nx = fnX * fnInv, ny = fnY * fnInv, nz = fnZ * fnInv;
            double dPlane = (px - ax) * nx + (py - ay) * ny + (pz - az) * nz;
            double projX = px - dPlane * nx;
            double projY = py - dPlane * ny;
            double projZ = pz - dPlane * nz;

            if (isPointInsideTriangle(projX, projY, projZ, ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz)) {
                return Math.abs(dPlane);
            }
        }

        // Distance to 3 triangle edges
        double d = pointSegmentDistance(px, py, pz, ax, ay, az, bx, by, bz);
        d = Math.min(d, pointSegmentDistance(px, py, pz, bx, by, bz, cx, cy, cz));
        d = Math.min(d, pointSegmentDistance(px, py, pz, cx, cy, cz, ax, ay, az));
        return d;
    }

    public static double pointSegmentDistance(
            double px, double py, double pz,
            double ax, double ay, double az,
            double bx, double by, double bz) {

        double abX = bx - ax, abY = by - ay, abZ = bz - az;
        double apX = px - ax, apY = py - ay, apZ = pz - az;
        double abLenSq = abX * abX + abY * abY + abZ * abZ;
        if (abLenSq == 0.0) {
            return Math.sqrt(apX * apX + apY * apY + apZ * apZ);
        }
        double u = (apX * abX + apY * abY + apZ * abZ) / abLenSq;
        u = Math.max(0.0, Math.min(1.0, u));
        double dx = px - (ax + u * abX);
        double dy = py - (ay + u * abY);
        double dz = pz - (az + u * abZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static double segmentSegmentDistance(
            double p1x, double p1y, double p1z, double p2x, double p2y, double p2z,
            double q1x, double q1y, double q1z, double q2x, double q2y, double q2z) {

        double d1x = p2x - p1x, d1y = p2y - p1y, d1z = p2z - p1z;
        double d2x = q2x - q1x, d2y = q2y - q1y, d2z = q2z - q1z;
        double rX = p1x - q1x, rY = p1y - q1y, rZ = p1z - q1z;

        double a = d1x * d1x + d1y * d1y + d1z * d1z;
        double e = d2x * d2x + d2y * d2y + d2z * d2z;
        double f = d2x * rX + d2y * rY + d2z * rZ;

        if (a == 0.0 && e == 0.0) {
            return Math.sqrt(rX * rX + rY * rY + rZ * rZ);
        }
        if (a == 0.0) {
            return pointSegmentDistance(p1x, p1y, p1z, q1x, q1y, q1z, q2x, q2y, q2z);
        }
        if (e == 0.0) {
            return pointSegmentDistance(q1x, q1y, q1z, p1x, p1y, p1z, p2x, p2y, p2z);
        }

        double c = d1x * rX + d1y * rY + d1z * rZ;
        double b = d1x * d2x + d1y * d2y + d1z * d2z;
        double denom = a * e - b * b;

        double s = 0.0;
        if (denom > 0.0) {
            s = Math.max(0.0, Math.min(1.0, (b * f - c * e) / denom));
        }

        double t = (b * s + f) / e;
        if (t < 0.0) {
            t = 0.0;
            s = Math.max(0.0, Math.min(1.0, -c / a));
        } else if (t > 1.0) {
            t = 1.0;
            s = Math.max(0.0, Math.min(1.0, (b - c) / a));
        }

        double cx = p1x + s * d1x - (q1x + t * d2x);
        double cy = p1y + s * d1y - (q1y + t * d2y);
        double cz = p1z + s * d1z - (q1z + t * d2z);
        return Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    private static boolean isIntervalSeparatedByAxes(
            double ta, double tb, double tm, double effRadius,
            double s0x, double s0y, double s0z, double e0x, double e0y, double e0z,
            double dSx, double dSy, double dSz, double dEx, double dEy, double dEz,
            double a0x, double a0y, double a0z, double b0x, double b0y, double b0z, double c0x, double c0y, double c0z,
            double dAx, double dAy, double dAz, double dBx, double dBy, double dBz, double dCx, double dCy, double dCz) {

        double staX = s0x + ta * dSx, staY = s0y + ta * dSy, staZ = s0z + ta * dSz;
        double stbX = s0x + tb * dSx, stbY = s0y + tb * dSy, stbZ = s0z + tb * dSz;
        double etaX = e0x + ta * dEx, etaY = e0y + ta * dEy, etaZ = e0z + ta * dEz;
        double etbX = e0x + tb * dEx, etbY = e0y + tb * dEy, etbZ = e0z + tb * dEz;

        double ataX = a0x + ta * dAx, ataY = a0y + ta * dAy, ataZ = a0z + ta * dAz;
        double atbX = a0x + tb * dAx, atbY = a0y + tb * dAy, atbZ = a0z + tb * dAz;
        double btaX = b0x + ta * dBx, btaY = b0y + ta * dBy, btaZ = b0z + ta * dBz;
        double btbX = b0x + tb * dBx, btbY = b0y + tb * dBy, btbZ = b0z + tb * dBz;
        double ctaX = c0x + ta * dCx, ctaY = c0y + ta * dCy, ctaZ = c0z + ta * dCz;
        double ctbX = c0x + tb * dCx, ctbY = c0y + tb * dCy, ctbZ = c0z + tb * dCz;

        // Axis 1: Face normal at tm
        double atmX = a0x + tm * dAx, atmY = a0y + tm * dAy, atmZ = a0z + tm * dAz;
        double btmX = b0x + tm * dBx, btmY = b0y + tm * dBy, btmZ = b0z + tm * dBz;
        double ctmX = c0x + tm * dCx, ctmY = c0y + tm * dCy, ctmZ = c0z + tm * dCz;
        double abmX = btmX - atmX, abmY = btmY - atmY, abmZ = btmZ - atmZ;
        double acmX = ctmX - atmX, acmY = ctmY - atmY, acmZ = ctmZ - atmZ;
        double fnX = abmY * acmZ - abmZ * acmY;
        double fnY = abmZ * acmX - abmX * acmZ;
        double fnZ = abmX * acmY - abmY * acmX;

        if (testAxis(fnX, fnY, fnZ, effRadius,
                staX, staY, staZ, stbX, stbY, stbZ, etaX, etaY, etaZ, etbX, etbY, etbZ,
                ataX, ataY, ataZ, atbX, atbY, atbZ, btaX, btaY, btaZ, btbX, btbY, btbZ, ctaX, ctaY, ctaZ, ctbX, ctbY, ctbZ)) {
            return true;
        }

        // Axes 2-4: Cross product of capsule axis and triangle edges at tm
        double stmX = s0x + tm * dSx, stmY = s0y + tm * dSy, stmZ = s0z + tm * dSz;
        double etmX = e0x + tm * dEx, etmY = e0y + tm * dEy, etmZ = e0z + tm * dEz;
        double capDirX = etmX - stmX, capDirY = etmY - stmY, capDirZ = etmZ - stmZ;

        // Edge AB
        double eabX = capDirY * abmZ - capDirZ * abmY;
        double eabY = capDirZ * abmX - capDirX * abmZ;
        double eabZ = capDirX * abmY - capDirY * abmX;
        if (testAxis(eabX, eabY, eabZ, effRadius,
                staX, staY, staZ, stbX, stbY, stbZ, etaX, etaY, etaZ, etbX, etbY, etbZ,
                ataX, ataY, ataZ, atbX, atbY, atbZ, btaX, btaY, btaZ, btbX, btbY, btbZ, ctaX, ctaY, ctaZ, ctbX, ctbY, ctbZ)) {
            return true;
        }

        // Edge BC
        double bcmX = ctmX - btmX, bcmY = ctmY - btmY, bcmZ = ctmZ - btmZ;
        double ebcX = capDirY * bcmZ - capDirZ * bcmY;
        double ebcY = capDirZ * bcmX - capDirX * bcmZ;
        double ebcZ = capDirX * bcmY - capDirY * bcmX;
        if (testAxis(ebcX, ebcY, ebcZ, effRadius,
                staX, staY, staZ, stbX, stbY, stbZ, etaX, etaY, etaZ, etbX, etbY, etbZ,
                ataX, ataY, ataZ, atbX, atbY, atbZ, btaX, btaY, btaZ, btbX, btbY, btbZ, ctaX, ctaY, ctaZ, ctbX, ctbY, ctbZ)) {
            return true;
        }

        // Edge CA
        double camX = atmX - ctmX, camY = atmY - ctmY, camZ = atmZ - ctmZ;
        double ecaX = capDirY * camZ - capDirZ * camY;
        double ecaY = capDirZ * camX - capDirX * camZ;
        double ecaZ = capDirX * camY - capDirY * camX;
        return testAxis(ecaX, ecaY, ecaZ, effRadius,
                staX, staY, staZ, stbX, stbY, stbZ, etaX, etaY, etaZ, etbX, etbY, etbZ,
                ataX, ataY, ataZ, atbX, atbY, atbZ, btaX, btaY, btaZ, btbX, btbY, btbZ, ctaX, ctaY, ctaZ, ctbX, ctbY, ctbZ);
    }

    private static boolean testAxis(
            double ax, double ay, double az, double effRadius,
            double staX, double staY, double staZ, double stbX, double stbY, double stbZ,
            double etaX, double etaY, double etaZ, double etbX, double etbY, double etbZ,
            double ataX, double ataY, double ataZ, double atbX, double atbY, double atbZ,
            double btaX, double btaY, double btaZ, double btbX, double btbY, double btbZ,
            double ctaX, double ctaY, double ctaZ, double ctbX, double ctbY, double ctbZ) {

        double lenSq = ax * ax + ay * ay + az * az;
        if (lenSq <= 1e-24) return false;
        double invLen = 1.0 / Math.sqrt(lenSq);
        double nx = ax * invLen, ny = ay * invLen, nz = az * invLen;

        double p1 = staX * nx + staY * ny + staZ * nz;
        double p2 = stbX * nx + stbY * ny + stbZ * nz;
        double p3 = etaX * nx + etaY * ny + etaZ * nz;
        double p4 = etbX * nx + etbY * ny + etbZ * nz;
        double minCap = Math.min(Math.min(p1, p2), Math.min(p3, p4));
        double maxCap = Math.max(Math.max(p1, p2), Math.max(p3, p4));

        double q1 = ataX * nx + ataY * ny + ataZ * nz;
        double q2 = atbX * nx + atbY * ny + atbZ * nz;
        double q3 = btaX * nx + btaY * ny + btaZ * nz;
        double q4 = btbX * nx + btbY * ny + btbZ * nz;
        double q5 = ctaX * nx + ctaY * ny + ctaZ * nz;
        double q6 = ctbX * nx + ctbY * ny + ctbZ * nz;
        double minTri = Math.min(Math.min(Math.min(q1, q2), Math.min(q3, q4)), Math.min(q5, q6));
        double maxTri = Math.max(Math.max(Math.max(q1, q2), Math.max(q3, q4)), Math.max(q5, q6));

        double magnitude = Math.max(Math.max(Math.abs(minCap), Math.abs(maxCap)),
                Math.max(Math.abs(minTri), Math.abs(maxTri))) + effRadius;
        double margin = 32 * Math.ulp(magnitude);
        return (minCap - maxTri > effRadius + margin) || (minTri - maxCap > effRadius + margin);
    }
}
