package dev.archetype.vfx.core.v2.collision;

/**
 * Unified Continuous Collision Detection (CCD) engine for moving capsule against moving triangle.
 * Advances only through intervals certified by outward-rounded separating projections.
 * Operates on normalized time t in [0, 1].
 *
 * Guarantees zero heap allocation when called with a reusable workspace and result container.
 */
public final class ContinuousCapsuleQuery {

    public static final int DEFAULT_MAX_ITERATIONS = 128;
    public static final double TIME_TOLERANCE = 1e-7;
    public static final double DISTANCE_TOLERANCE = 1e-6;

    private ContinuousCapsuleQuery() {}

    /**
     * Tries a caller's candidate separating direction against CURRENT endpoint
     * inputs. This caches no collision result: every convex pair is certified
     * again over [0,1]. An old normal is only a search hint, so topology edits,
     * deformation and rewind cannot make a stale separation authoritative.
     */
    public static boolean trySeparateAlong(double nx,double ny,double nz,
            double s0x,double s0y,double s0z,double e0x,double e0y,double e0z,
            double s1x,double s1y,double s1z,double e1x,double e1y,double e1z,double radius,
            double a0x,double a0y,double a0z,double b0x,double b0y,double b0z,double c0x,double c0y,double c0z,
            double a1x,double a1y,double a1z,double b1x,double b1y,double b1z,double c1x,double c1y,double c1z,
            ContinuousCapsuleResult out) {
        // Self-collision encodes an edge as [A,B,A]. Other degenerate triangle
        // layouts keep the general certificate below.
        boolean segment=a0x==c0x && a0y==c0y && a0z==c0z && a1x==c1x && a1y==c1y && a1z==c1z;
        double effRadius = Math.max(1e-6, radius);
        boolean separated=segment ? ProjectedCapsuleBound.segmentsSeparatedWhole(effRadius,nx,ny,nz,
                s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,a1x,a1y,a1z,b1x,b1y,b1z)
                : ProjectedCapsuleBound.separatedUntil(0,1,effRadius,nx,ny,nz,
                s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,
                a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z) == 1;
        if (!separated) return false;
        out.reset();out.status=QueryStatus.SEPARATED;out.toi=1;
        double scale = Math.max(
                Math.max(Math.max(Math.abs(s0x), Math.abs(s1x)), Math.max(Math.abs(e0x), Math.abs(e1x))),
                Math.max(Math.max(Math.abs(a0x), Math.abs(a1x)), Math.max(Math.abs(b0x), Math.abs(b1x))));
        scale = Math.max(scale, Math.max(Math.abs(c0x), Math.abs(c1x)));
        double effReuseRadius = Math.nextUp(effRadius + Math.max(1e-9, 1024 * Math.ulp(scale)));
        out.reusableSeparation = segment ? ProjectedCapsuleBound.segmentsSeparatedWhole(effReuseRadius,nx,ny,nz,
                s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,a1x,a1y,a1z,b1x,b1y,b1z)
                : ProjectedCapsuleBound.separatedUntil(0,1,effReuseRadius,nx,ny,nz,
                s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,
                a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z) == 1;
        return true;
    }

    /**
     * Performs continuous collision detection between a moving capsule and a moving triangle
     * over normalized time interval t in [0, 1].
     *
     * @param s0x, s0y, s0z Capsule start at t=0
     * @param e0x, e0y, e0z Capsule end at t=0
     * @param s1x, s1y, s1z Capsule start at t=1
     * @param e1x, e1y, e1z Capsule end at t=1
     * @param radius Capsule radius
     * @param a0x, a0y, a0z Triangle vertex A at t=0
     * @param b0x, b0y, b0z Triangle vertex B at t=0
     * @param c0x, c0y, c0z Triangle vertex C at t=0
     * @param a1x, a1y, a1z Triangle vertex A at t=1
     * @param b1x, b1y, b1z Triangle vertex B at t=1
     * @param c1x, c1y, c1z Triangle vertex C at t=1
     * @param workspace Reusable workspace scratch memory
     * @param outResult Result container populated with query outcome
     * @return outResult populated with status (CONTACT, SEPARATED, or UNRESOLVED)
     */
    public static ContinuousCapsuleResult queryContinuous(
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
            ContinuousCapsuleWorkspace workspace,
            ContinuousCapsuleResult outResult) {

        outResult.reset();
        workspace.reset();

        double effRadius = Math.max(1e-6, radius);

        // 1. Broad-phase swept AABB overlap check
        double rawMinX = Math.min(Math.min(s0x, s1x), Math.min(e0x, e1x));
        double rawMaxX = Math.max(Math.max(s0x, s1x), Math.max(e0x, e1x));
        double rawMinY = Math.min(Math.min(s0y, s1y), Math.min(e0y, e1y));
        double rawMaxY = Math.max(Math.max(s0y, s1y), Math.max(e0y, e1y));
        double rawMinZ = Math.min(Math.min(s0z, s1z), Math.min(e0z, e1z));
        double rawMaxZ = Math.max(Math.max(s0z, s1z), Math.max(e0z, e1z));
        double capMinX = Math.nextDown(rawMinX - effRadius), capMaxX = Math.nextUp(rawMaxX + effRadius);
        double capMinY = Math.nextDown(rawMinY - effRadius), capMaxY = Math.nextUp(rawMaxY + effRadius);
        double capMinZ = Math.nextDown(rawMinZ - effRadius), capMaxZ = Math.nextUp(rawMaxZ + effRadius);

        double triMinX = Math.min(Math.min(Math.min(a0x, a1x), Math.min(b0x, b1x)), Math.min(c0x, c1x));
        double triMaxX = Math.max(Math.max(Math.max(a0x, a1x), Math.max(b0x, b1x)), Math.max(c0x, c1x));
        double triMinY = Math.min(Math.min(Math.min(a0y, a1y), Math.min(b0y, b1y)), Math.min(c0y, c1y));
        double triMaxY = Math.max(Math.max(Math.max(a0y, a1y), Math.max(b0y, b1y)), Math.max(c0y, c1y));
        double triMinZ = Math.min(Math.min(Math.min(a0z, a1z), Math.min(b0z, b1z)), Math.min(c0z, c1z));
        double triMaxZ = Math.max(Math.max(Math.max(a0z, a1z), Math.max(b0z, b1z)), Math.max(c0z, c1z));

        if (capMaxX < triMinX || capMinX > triMaxX ||
            capMaxY < triMinY || capMinY > triMaxY ||
            capMaxZ < triMinZ || capMinZ > triMaxZ) {
            if (workspace != null) workspace.pathAabb++;
            outResult.status = QueryStatus.SEPARATED;
            outResult.toi = 1.0;
            // The AABB proves this query, but carries no extra margin for the
            // rounded trajectory advances performed by the presentation solver.
            outResult.reusableSeparation = false;
            return outResult;
        }

        // An inflated AABB accepts corner pairs outside the spherical contact
        // radius. The Euclidean distance of the uninflated swept boxes certifies
        // these pairs without closest-point work. Use the same extra margin as
        // projection certificates before allowing reuse across time advances.
        double effReuseRadius = 0;
        // For point/sphere capsules the closest-point kernel is cheap enough
        // that the extra box certificate loses on contact-heavy cloth scenes.
        // Keep the filter for extended capsules (including self edge pairs).
        boolean extended = s0x!=e0x || s0y!=e0y || s0z!=e0z || s1x!=e1x || s1y!=e1y || s1z!=e1z;
        if (extended && ProjectedCapsuleBound.boxesSeparated(effRadius,
                rawMinX,rawMinY,rawMinZ,rawMaxX,rawMaxY,rawMaxZ,
                triMinX,triMinY,triMinZ,triMaxX,triMaxY,triMaxZ)) {
            effReuseRadius = reuseRadius(effRadius,capMinX,capMinY,capMinZ,capMaxX,capMaxY,capMaxZ,
                triMinX,triMinY,triMinZ,triMaxX,triMaxY,triMaxZ);
            if (ProjectedCapsuleBound.boxesSeparated(effReuseRadius,
                    rawMinX,rawMinY,rawMinZ,rawMaxX,rawMaxY,rawMaxZ,
                    triMinX,triMinY,triMinZ,triMaxX,triMaxY,triMaxZ)) {
                if (workspace != null) workspace.pathBoxDistance++;
                outResult.status = QueryStatus.SEPARATED; outResult.toi = 1;
                outResult.reusableSeparation = true;
                return outResult;
            }
        }

        // 2. Velocities used only to sample geometry and candidate witnesses.
        double dSx = s1x - s0x, dSy = s1y - s0y, dSz = s1z - s0z;
        double dEx = e1x - e0x, dEy = e1y - e0y, dEz = e1z - e0z;
        double dAx = a1x - a0x, dAy = a1y - a0y, dAz = a1z - a0z;
        double dBx = b1x - b0x, dBy = b1y - b0y, dBz = b1z - b0z;
        double dCx = c1x - c0x, dCy = c1y - c0y, dCz = c1z - c0z;

        // Immediate contact check at t = 0
        double d0 = evalDist(
                s0x, s0y, s0z, e0x, e0y, e0z,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z,
                outResult, workspace);
        outResult.iterations = 1;
        if (d0 <= effRadius) {
            if (workspace != null) workspace.pathImmContact++;
            outResult.status = QueryStatus.CONTACT;
            outResult.toi = 0.0;
            orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                    a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
            return outResult;
        }

        // Most queries in an event rescan are separated. Certify the entire
        // interval before performing closest-approach probes. The extra margin
        // covers rounding in up to 64 chronological trajectory advances, allowing
        // the cloth solver to reuse this certificate until a response changes it.
        if (effReuseRadius == 0) effReuseRadius = reuseRadius(effRadius,
                capMinX,capMinY,capMinZ,capMaxX,capMaxY,capMaxZ,
                triMinX,triMinY,triMinZ,triMaxX,triMaxY,triMaxZ);
        double sepTime = ProjectedCapsuleBound.separatedUntil(0,1,effReuseRadius,
                outResult.normalX,outResult.normalY,outResult.normalZ,
                s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,
                a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z);
        if (sepTime == 1.0) {
            if (workspace != null) workspace.pathSeparatedUntil++;
            outResult.status=QueryStatus.SEPARATED;outResult.toi=1;
            outResult.reusableSeparation=true;
            return outResult;
        }



        // All later certificates use the same ORIGINAL vertex trajectories.
        // Cache their directed-rounding differences only within this query;
        // current normals, radius and time intervals are still checked afresh.
        var projectionMotion = workspace.projectionMotion;
        projectionMotion.prepare(s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z);

        // Sub-interval advancement: prefix [0, sepTime] is already certified separated.
        // Re-evaluate separating normal at sepTime on the remaining sub-interval [sepTime, 1].
        double certifiedPrefixEnd = 0.0;
        double lastSampleTime = -1.0, lastSampleDistance = 0.0;
        if (sepTime > 0.0) {
            double tSub = sepTime;
            for (int subIter = 0; subIter < 24; subIter++) {
                double sAx = s0x + tSub * dSx, sAy = s0y + tSub * dSy, sAz = s0z + tSub * dSz;
                double eAx = e0x + tSub * dEx, eAy = e0y + tSub * dEy, eAz = e0z + tSub * dEz;
                double aAx = a0x + tSub * dAx, aAy = a0y + tSub * dAy, aAz = a0z + tSub * dAz;
                double bAx = b0x + tSub * dBx, bAy = b0y + tSub * dBy, bAz = b0z + tSub * dBz;
                double cAx = c0x + tSub * dCx, cAy = c0y + tSub * dCy, cAz = c0z + tSub * dCz;

                double dSub = evalDist(sAx, sAy, sAz, eAx, eAy, eAz,
                        aAx, aAy, aAz, bAx, bAy, bAz, cAx, cAy, cAz,
                        outResult, workspace);
                lastSampleTime = tSub;
                lastSampleDistance = dSub;
                if (dSub <= effRadius) {
                    outResult.status = QueryStatus.CONTACT;
                    outResult.toi = tSub;
                    orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                            a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
                    return outResult;
                }

                // Certify the remaining interval using the original endpoints. Rebased,
                // rounded geometry must not weaken the separation certificate.
                double nextSub = projectionMotion.separatedUntil(tSub, 1, effReuseRadius,
                        outResult.normalX, outResult.normalY, outResult.normalZ);
                if (nextSub == 1.0) {
                    if (workspace != null) workspace.pathSeparatedUntil++;
                    outResult.status = QueryStatus.SEPARATED;
                    outResult.toi = 1.0;
                    outResult.reusableSeparation = true;
                    return outResult;
                }
                if (!(nextSub > tSub)) {
                    break;
                }
                // Even a tiny unproved tail can contain contact. Continue evaluation
                // or fall back to CA; proximity to t=1 is not proof of separation.
                tSub = nextSub;
            }
            certifiedPrefixEnd = tSub;
        }

        if (workspace != null) workspace.pathFallthrough++;

        // 3. Continue from the already certified prefix, using the ORIGINAL
        // trajectories. Replaying [0, certifiedPrefixEnd] repeats the same
        // distance/projection work and cannot discover an earlier contact:
        // each advancement above certified all pairs with effReuseRadius.
        double bestTCand = -1.0;
        double t = certifiedPrefixEnd;
        int iter = 0;

        while (iter < DEFAULT_MAX_ITERATIONS) {
            iter++;

            // Evaluate geometry at instant t
            double stX = s0x + t * dSx, stY = s0y + t * dSy, stZ = s0z + t * dSz;
            double etX = e0x + t * dEx, etY = e0y + t * dEy, etZ = e0z + t * dEz;
            double atX = a0x + t * dAx, atY = a0y + t * dAy, atZ = a0z + t * dAz;
            double btX = b0x + t * dBx, btY = b0y + t * dBy, btZ = b0z + t * dBz;
            double ctX = c0x + t * dCx, ctY = c0y + t * dCy, ctZ = c0z + t * dCz;

            // The sub-interval loop can stop on the very sample at which CA
            // resumes. Its witnesses are still in outResult; do not evaluate
            // the identical rounded geometry twice.
            double dist = t == lastSampleTime ? lastSampleDistance : evalDist(
                    stX, stY, stZ, etX, etY, etZ,
                    atX, atY, atZ, btX, btY, btZ, ctX, ctY, ctZ,
                    outResult, workspace);

            if (dist <= effRadius) {
                if (workspace != null) workspace.finalContact++;
                outResult.status = QueryStatus.CONTACT;
                outResult.toi = t;
                outResult.iterations = iter;
                orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                        a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
                return outResult;
            }

            // Kernel distance is an upper estimate, not a safe advancement bound.
            // Every one of the six pair projections must certify this prefix.
            double nextT = projectionMotion.separatedUntil(t,1.0,effRadius,
                    outResult.normalX,outResult.normalY,outResult.normalZ);
            if (!(nextT > t) || nextT-t <= 256*Math.ulp(t)) {
                // Rounding can stop the certificate just before contact. Probe a
                // small interval without claiming it is separated. A verified hit
                // is valid only because the whole earlier prefix was certified.
                double increment=16*Math.ulp(t);
                for (int probe=0;probe<52;probe++,increment*=2) {
                    // Dyadic samples approach a nearby boundary; a short uniform
                    // pass also catches windows lying between successive samples.
                    double offset=probe<20 ? increment : (probe-19)*(1e-9/32);
                    double probeTime=Math.min(1.0,Math.nextUp(t+offset));
                    if (!(probeTime>t) || probeTime-t>1e-9) break;
                    double probeDistance=evalDist(
                            s0x+probeTime*dSx,s0y+probeTime*dSy,s0z+probeTime*dSz,
                            e0x+probeTime*dEx,e0y+probeTime*dEy,e0z+probeTime*dEz,
                            a0x+probeTime*dAx,a0y+probeTime*dAy,a0z+probeTime*dAz,
                            b0x+probeTime*dBx,b0y+probeTime*dBy,b0z+probeTime*dBz,
                            c0x+probeTime*dCx,c0y+probeTime*dCy,c0z+probeTime*dCz,
                            workspace.tempResult,workspace);
                    if (probeDistance<=effRadius) {
                        if (workspace != null) workspace.finalContact++;
                        outResult.copyFrom(workspace.tempResult);
                        outResult.status=QueryStatus.CONTACT;
                        outResult.toi=probeTime;
                        outResult.tIntervalMin=t;
                        outResult.tIntervalMax=probeTime;
                        outResult.iterations=iter+probe+1;
                        orientContactNormal(outResult,s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z);
                        return outResult;
                    }
                    if (probeTime==1.0) break;
                }
                // At large motion scales a contact window can be narrower than
                // the fixed probe spacing. Linearize the two CURRENT witnesses
                // to propose a sample near their closest approach. This is only
                // a candidate, never an advancement or separation certificate.
                // A verified hit is admissible because [0,t] is certified and
                // the entire unproved gap fits the existing TOI tolerance.
                double u = outResult.capsuleU;
                double relVx = (1-u)*dSx + u*dEx
                        - (outResult.triW0*dAx + outResult.triW1*dBx + outResult.triW2*dCx);
                double relVy = (1-u)*dSy + u*dEy
                        - (outResult.triW0*dAy + outResult.triW1*dBy + outResult.triW2*dCy);
                double relVz = (1-u)*dSz + u*dEz
                        - (outResult.triW0*dAz + outResult.triW1*dBz + outResult.triW2*dCz);
                double closing = -(relVx*outResult.normalX + relVy*outResult.normalY + relVz*outResult.normalZ);
                double witnessTime = t + dist/closing;
                if (closing > 0 && Double.isFinite(witnessTime)
                        && witnessTime > t && witnessTime <= 1.0
                        && witnessTime-t <= TIME_TOLERANCE) {
                    double witnessDistance=evalDist(
                            s0x+witnessTime*dSx,s0y+witnessTime*dSy,s0z+witnessTime*dSz,
                            e0x+witnessTime*dEx,e0y+witnessTime*dEy,e0z+witnessTime*dEz,
                            a0x+witnessTime*dAx,a0y+witnessTime*dAy,a0z+witnessTime*dAz,
                            b0x+witnessTime*dBx,b0y+witnessTime*dBy,b0z+witnessTime*dBz,
                            c0x+witnessTime*dCx,c0y+witnessTime*dCy,c0z+witnessTime*dCz,
                            workspace.tempResult,workspace);
                    if (witnessDistance <= effRadius) {
                        if (workspace != null) workspace.finalContact++;
                        outResult.copyFrom(workspace.tempResult);
                        outResult.status=QueryStatus.CONTACT;
                        outResult.toi=witnessTime;
                        outResult.tIntervalMin=t;
                        outResult.tIntervalMax=witnessTime;
                        outResult.iterations=iter+53;
                        orientContactNormal(outResult,s0x,s0y,s0z,e0x,e0y,e0z,s1x,s1y,s1z,e1x,e1y,e1z,
                                a0x,a0y,a0z,b0x,b0y,b0z,c0x,c0y,c0z,a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z);
                        return outResult;
                    }
                }
                break;
            }
            t = nextT;
            if (t == 1.0) {
                if (workspace != null) workspace.finalSeparated++;
                outResult.status = QueryStatus.SEPARATED;
                outResult.toi = 1.0;
                if (effReuseRadius == 0) effReuseRadius = reuseRadius(effRadius,
                        capMinX,capMinY,capMinZ,capMaxX,capMaxY,capMaxZ,
                        triMinX,triMinY,triMinZ,triMaxX,triMaxY,triMaxZ);
                outResult.reusableSeparation = projectionMotion.separatedUntil(0, 1.0, effReuseRadius,
                        outResult.normalX, outResult.normalY, outResult.normalZ) == 1.0;
                outResult.iterations = iter;
                return outResult;
            }
        }

        // 4. Budget exhausted: search before a known contact, retaining every uncertified interval.
        // Candidate closest approach probe across 3 capsule features (start, midpoint, end)
        // and 7 triangle geometric features (centroid, 3 vertices, 3 edge midpoints)
        double endDistance = evalDist(s1x,s1y,s1z,e1x,e1y,e1z,
                a1x,a1y,a1z,b1x,b1y,b1z,c1x,c1y,c1z,workspace.tempResult,workspace);
        if (endDistance <= effRadius) bestTCand = 1.0;

        int capsuleFeatureCount = s0x==e0x && s0y==e0y && s0z==e0z
                && s1x==e1x && s1y==e1y && s1z==e1z ? 1 : 3;
        for (int capFeat = 0; capFeat < capsuleFeatureCount; capFeat++) {
            double cap0x, cap0y, cap0z;
            double cap1x, cap1y, cap1z;
            if (capFeat == 0) {
                cap0x = s0x; cap0y = s0y; cap0z = s0z;
                cap1x = s1x; cap1y = s1y; cap1z = s1z;
            } else if (capFeat == 1) {
                cap0x = 0.5 * (s0x + e0x); cap0y = 0.5 * (s0y + e0y); cap0z = 0.5 * (s0z + e0z);
                cap1x = 0.5 * (s1x + e1x); cap1y = 0.5 * (s1y + e1y); cap1z = 0.5 * (s1z + e1z);
            } else {
                cap0x = e0x; cap0y = e0y; cap0z = e0z;
                cap1x = e1x; cap1y = e1y; cap1z = e1z;
            }

            for (int triFeat = 0; triFeat < 7; triFeat++) {
                double tri0x, tri0y, tri0z;
                double tri1x, tri1y, tri1z;
                switch (triFeat) {
                    case 0 -> { // Centroid
                        tri0x = (a0x + b0x + c0x) / 3.0; tri0y = (a0y + b0y + c0y) / 3.0; tri0z = (a0z + b0z + c0z) / 3.0;
                        tri1x = (a1x + b1x + c1x) / 3.0; tri1y = (a1y + b1y + c1y) / 3.0; tri1z = (a1z + b1z + c1z) / 3.0;
                    }
                    case 1 -> { // Vertex A
                        tri0x = a0x; tri0y = a0y; tri0z = a0z;
                        tri1x = a1x; tri1y = a1y; tri1z = a1z;
                    }
                    case 2 -> { // Vertex B
                        tri0x = b0x; tri0y = b0y; tri0z = b0z;
                        tri1x = b1x; tri1y = b1y; tri1z = b1z;
                    }
                    case 3 -> { // Vertex C
                        tri0x = c0x; tri0y = c0y; tri0z = c0z;
                        tri1x = c1x; tri1y = c1y; tri1z = c1z;
                    }
                    case 4 -> { // Edge AB midpoint
                        tri0x = 0.5 * (a0x + b0x); tri0y = 0.5 * (a0y + b0y); tri0z = 0.5 * (a0z + b0z);
                        tri1x = 0.5 * (a1x + b1x); tri1y = 0.5 * (a1y + b1y); tri1z = 0.5 * (a1z + b1z);
                    }
                    case 5 -> { // Edge BC midpoint
                        tri0x = 0.5 * (b0x + c0x); tri0y = 0.5 * (b0y + c0y); tri0z = 0.5 * (b0z + c0z);
                        tri1x = 0.5 * (b1x + c1x); tri1y = 0.5 * (b1y + c1y); tri1z = 0.5 * (b1z + c1z);
                    }
                    default -> { // Edge CA midpoint
                        tri0x = 0.5 * (c0x + a0x); tri0y = 0.5 * (c0y + a0y); tri0z = 0.5 * (c0z + a0z);
                        tri1x = 0.5 * (c1x + a1x); tri1y = 0.5 * (c1y + a1y); tri1z = 0.5 * (c1z + a1z);
                    }
                }

                double r0x = cap0x - tri0x, r0y = cap0y - tri0y, r0z = cap0z - tri0z;
                double r1x = cap1x - tri1x, r1y = cap1y - tri1y, r1z = cap1z - tri1z;
                double rVx = r1x - r0x, rVy = r1y - r0y, rVz = r1z - r0z;
                double rV2 = rVx * rVx + rVy * rVy + rVz * rVz;

                if (rV2 > 1e-12) {
                    double tCand = -(r0x * rVx + r0y * rVy + r0z * rVz) / rV2;
                    if (tCand > t && tCand < 1.0) {
                        if (bestTCand > 0.0 && tCand >= bestTCand) continue;
                        double stCandX = s0x + tCand * dSx, stCandY = s0y + tCand * dSy, stCandZ = s0z + tCand * dSz;
                        double etCandX = e0x + tCand * dEx, etCandY = e0y + tCand * dEy, etCandZ = e0z + tCand * dEz;
                        double atCandX = a0x + tCand * dAx, atCandY = a0y + tCand * dAy, atCandZ = a0z + tCand * dAz;
                        double btCandX = b0x + tCand * dBx, btCandY = b0y + tCand * dBy, btCandZ = b0z + tCand * dBz;
                        double ctCandX = c0x + tCand * dCx, ctCandY = c0y + tCand * dCy, ctCandZ = c0z + tCand * dCz;

                        double dCand = evalDist(
                                stCandX, stCandY, stCandZ, etCandX, etCandY, etCandZ,
                                atCandX, atCandY, atCandZ, btCandX, btCandY, btCandZ, ctCandX, ctCandY, ctCandZ,
                                workspace.tempResult, workspace);

                        if (dCand <= effRadius) {
                            if (bestTCand < 0.0 || tCand < bestTCand) {
                                bestTCand = tCand;
                            }
                        }
                    }
                }
            }
        }

        // Intermediate candidate samples across the time interval
        for (int i = 1; i <= 9; i++) {
            double tSample = i * 0.1;
            if (tSample <= t) continue;
            if (bestTCand > 0.0 && tSample >= bestTCand) break;
            double sSampleX = s0x + tSample * dSx, sSampleY = s0y + tSample * dSy, sSampleZ = s0z + tSample * dSz;
            double eSampleX = e0x + tSample * dEx, eSampleY = e0y + tSample * dEy, eSampleZ = e0z + tSample * dEz;
            double aSampleX = a0x + tSample * dAx, aSampleY = a0y + tSample * dAy, aSampleZ = a0z + tSample * dAz;
            double bSampleX = b0x + tSample * dBx, bSampleY = b0y + tSample * dBy, bSampleZ = b0z + tSample * dBz;
            double cSampleX = c0x + tSample * dCx, cSampleY = c0y + tSample * dCy, cSampleZ = c0z + tSample * dCz;

            double dSample = evalDist(
                    sSampleX, sSampleY, sSampleZ, eSampleX, eSampleY, eSampleZ,
                    aSampleX, aSampleY, aSampleZ, bSampleX, bSampleY, bSampleZ, cSampleX, cSampleY, cSampleZ,
                    workspace.tempResult, workspace);

            if (dSample <= effRadius) {
                if (bestTCand < 0.0 || tSample < bestTCand) {
                    bestTCand = tSample;
                }
            }
        }

        // 4. Budget exhausted: search before a known contact, retaining every uncertified interval.
        if (bestTCand > 0.0 && bestTCand > t) {
            double stHighX = s0x + bestTCand * dSx, stHighY = s0y + bestTCand * dSy, stHighZ = s0z + bestTCand * dSz;
            double etHighX = e0x + bestTCand * dEx, etHighY = e0y + bestTCand * dEy, etHighZ = e0z + bestTCand * dEz;
            double atHighX = a0x + bestTCand * dAx, atHighY = a0y + bestTCand * dAy, atHighZ = a0z + bestTCand * dAz;
            double btHighX = b0x + bestTCand * dBx, btHighY = b0y + bestTCand * dBy, btHighZ = b0z + bestTCand * dBz;
            double ctHighX = c0x + bestTCand * dCx, ctHighY = c0y + bestTCand * dCy, ctHighZ = c0z + bestTCand * dCz;
            evalDist(
                    stHighX, stHighY, stHighZ, etHighX, etHighY, etHighZ,
                    atHighX, atHighY, atHighZ, btHighX, btHighY, btHighZ, ctHighX, ctHighY, ctHighZ,
                    workspace.tempResult, workspace);

            workspace.pushInterval(t, bestTCand);

            double refinedContact = bestTCand;
            double minUnresolved = Double.POSITIVE_INFINITY;
            int fbIter = 0;
            int maxFbIter = 32;

            while (workspace.stackPtr > 0 && fbIter < maxFbIter) {
                // Right children are pushed first, so the next interval is always the earliest.
                int interval = --workspace.stackPtr;
                double ta = workspace.tMinStack[interval];
                double tb = workspace.tMaxStack[interval];

                if (tb > refinedContact) tb = refinedContact;
                if (ta >= refinedContact) continue;
                // Such an interval can affect earliest TOI only within the declared time tolerance.
                if (refinedContact - ta <= TIME_TOLERANCE) {
                    minUnresolved = Math.min(minUnresolved, ta);
                    continue;
                }

                fbIter++;
                double tm = 0.5 * (ta + tb);
                double stMidX = s0x + tm * dSx, stMidY = s0y + tm * dSy, stMidZ = s0z + tm * dSz;
                double etMidX = e0x + tm * dEx, etMidY = e0y + tm * dEy, etMidZ = e0z + tm * dEz;
                double atMidX = a0x + tm * dAx, atMidY = a0y + tm * dAy, atMidZ = a0z + tm * dAz;
                double btMidX = b0x + tm * dBx, btMidY = b0y + tm * dBy, btMidZ = b0z + tm * dBz;
                double ctMidX = c0x + tm * dCx, ctMidY = c0y + tm * dCy, ctMidZ = c0z + tm * dCz;

                double dMid = evalDist(
                        stMidX, stMidY, stMidZ, etMidX, etMidY, etMidZ,
                        atMidX, atMidY, atMidZ, btMidX, btMidY, btMidZ, ctMidX, ctMidY, ctMidZ,
                        outResult, workspace);

                if (dMid <= effRadius) {
                    if (tm < refinedContact) {
                        refinedContact = tm;
                        workspace.tempResult.copyFrom(outResult);
                    }
                    if (tm > ta && workspace.stackPtr < ContinuousCapsuleWorkspace.MAX_STACK_DEPTH) {
                        workspace.pushInterval(ta, tm);
                    } else {
                        minUnresolved = Math.min(minUnresolved, ta);
                    }
                    continue;
                }

                // Certify the entire interval from endpoint inputs. A large sampled
                // distance alone cannot exclude an earlier, narrow contact window.
                double certifiedEnd = projectionMotion.separatedUntil(ta,tb,effRadius,
                        outResult.normalX,outResult.normalY,outResult.normalZ);
                if (certifiedEnd >= tb) continue;
                if (tb - ta <= TIME_TOLERANCE || tm == ta || tm == tb) {
                    // A small unresolved interval far before the candidate is still significant.
                    minUnresolved = Math.min(minUnresolved, ta);
                    continue;
                }

                if (workspace.stackPtr + 2 <= ContinuousCapsuleWorkspace.MAX_STACK_DEPTH) {
                    workspace.pushInterval(tm, tb);
                    workspace.pushInterval(ta, tm);
                } else {
                    minUnresolved = Math.min(minUnresolved, ta);
                }
            }

            // Check if uncertified intervals remain before refinedContact
            for (int curr = 0; curr < workspace.stackPtr; curr++) {
                double ta = workspace.tMinStack[curr];
                if (ta < refinedContact) {
                    minUnresolved = Math.min(minUnresolved, ta);
                }
            }

            if (refinedContact - minUnresolved > TIME_TOLERANCE) {
                if (workspace != null) workspace.finalUnresolved++;
                // Improving an upper bound does not certify the prefix before it.
                outResult.status = QueryStatus.UNRESOLVED;
                outResult.toi = minUnresolved;
                outResult.tIntervalMin = outResult.toi;
                outResult.tIntervalMax = refinedContact;
                outResult.iterations = iter + fbIter;
                orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                        a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
                return outResult;
            }

            // All uncertified times are within TIME_TOLERANCE of this verified contact.
            // Do not bisect a wider bracket using an unproven monotonicity assumption.
            outResult.copyFrom(workspace.tempResult);
            if (workspace != null) workspace.finalContact++;
            outResult.status = QueryStatus.CONTACT;
            outResult.toi = refinedContact;
            outResult.tIntervalMin = Math.min(minUnresolved, refinedContact);
            outResult.tIntervalMax = refinedContact;
            outResult.iterations = iter + fbIter;
            orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                    a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
            return outResult;
        }

        // Budget exhausted without certifying contact or separation: return UNRESOLVED
        if (workspace != null) workspace.finalUnresolved++;
        outResult.status = QueryStatus.UNRESOLVED;
        outResult.toi = Math.min(1.0, t);
        outResult.tIntervalMin = t;
        outResult.tIntervalMax = 1.0;
        outResult.iterations = iter;
        orientContactNormal(outResult, s0x, s0y, s0z, e0x, e0y, e0z, s1x, s1y, s1z, e1x, e1y, e1z,
                a0x, a0y, a0z, b0x, b0y, b0z, c0x, c0y, c0z, a1x, a1y, a1z, b1x, b1y, b1z, c1x, c1y, c1z);
        return outResult;
    }

    private static double reuseRadius(double radius,
            double px0,double py0,double pz0,double px1,double py1,double pz1,
            double qx0,double qy0,double qz0,double qx1,double qy1,double qz1) {
        double scale=Math.max(Math.max(Math.abs(px0),Math.abs(px1)),
                Math.max(Math.max(Math.abs(py0),Math.abs(py1)),Math.max(Math.abs(pz0),Math.abs(pz1))));
        scale=Math.max(scale,Math.max(Math.max(Math.abs(qx0),Math.abs(qx1)),
                Math.max(Math.max(Math.abs(qy0),Math.abs(qy1)),Math.max(Math.abs(qz0),Math.abs(qz1)))));
        return Math.nextUp(radius+Math.max(1e-9,1024*Math.ulp(scale)));
    }

    private static void orientContactNormal(
            ContinuousCapsuleResult res,
            double s0x, double s0y, double s0z,
            double e0x, double e0y, double e0z,
            double s1x, double s1y, double s1z,
            double e1x, double e1y, double e1z,
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z) {

        double capMid0X = 0.5 * (s0x + e0x);
        double capMid0Y = 0.5 * (s0y + e0y);
        double capMid0Z = 0.5 * (s0z + e0z);
        double triMid0X = (a0x + b0x + c0x) / 3.0;
        double triMid0Y = (a0y + b0y + c0y) / 3.0;
        double triMid0Z = (a0z + b0z + c0z) / 3.0;

        double relX = capMid0X - triMid0X;
        double relY = capMid0Y - triMid0Y;
        double relZ = capMid0Z - triMid0Z;
        double relLen2 = relX * relX + relY * relY + relZ * relZ;

        if (relLen2 > 1e-12) {
            double dot = relX * res.normalX + relY * res.normalY + relZ * res.normalZ;
            if (dot < -1e-12) {
                res.normalX = -res.normalX;
                res.normalY = -res.normalY;
                res.normalZ = -res.normalZ;
            } else if (Math.abs(dot) <= 1e-12) {
                double invRel = 1.0 / Math.sqrt(relLen2);
                res.normalX = relX * invRel;
                res.normalY = relY * invRel;
                res.normalZ = relZ * invRel;
            }
        } else {
            // Initial relative overlap: determine approach direction from relative velocity
            double vCapMidX = 0.5 * ((s1x - s0x) + (e1x - e0x));
            double vCapMidY = 0.5 * ((s1y - s0y) + (e1y - e0y));
            double vCapMidZ = 0.5 * ((s1z - s0z) + (e1z - e0z));
            double vTriMidX = (a1x - a0x + b1x - b0x + c1x - c0x) / 3.0;
            double vTriMidY = (a1y - a0y + b1y - b0y + c1y - c0y) / 3.0;
            double vTriMidZ = (a1z - a0z + b1z - b0z + c1z - c0z) / 3.0;
            double vRelX = vCapMidX - vTriMidX;
            double vRelY = vCapMidY - vTriMidY;
            double vRelZ = vCapMidZ - vTriMidZ;
            double vRelLen2 = vRelX * vRelX + vRelY * vRelY + vRelZ * vRelZ;
            if (vRelLen2 > 1e-12) {
                double invV = 1.0 / Math.sqrt(vRelLen2);
                res.normalX = -vRelX * invV;
                res.normalY = -vRelY * invV;
                res.normalZ = -vRelZ * invV;
            }
        }
    }

    private static double evalDist(
            double sx, double sy, double sz,
            double ex, double ey, double ez,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            ContinuousCapsuleResult result,
            ContinuousCapsuleWorkspace workspace) {
        if (workspace.trackEvaluations) {
            workspace.distanceEvaluations++;
        }
        return SegmentTriangleDistance.computeDistance(
                sx, sy, sz, ex, ey, ez,
                ax, ay, az, bx, by, bz, cx, cy, cz,
                result, workspace.scratch);
    }
}
