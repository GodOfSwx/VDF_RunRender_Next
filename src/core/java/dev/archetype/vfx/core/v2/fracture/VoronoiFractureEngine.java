package dev.archetype.vfx.core.v2.fracture;

import dev.archetype.vfx.core.AnalyticalCollider;
import dev.archetype.vfx.core.QuaternionRodMath;
import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * High-performance 6-DOF Rigid-Body Voronoi Fracturing Engine.
 * <p>
 * Evaluates impact impulses against a fracture threshold, generates deterministic 3D Voronoi cell
 * convex polyhedral fragments, and simulates 6-DOF rigid-body dynamics (gravity, angular tumbling,
 * ground plane & analytical collider contacts, Coulomb friction, restitution, sleep, and lifetime fade).
 * <p>
 * Follows the strict Core zero-heap-allocation contract during active simulation steps.
 */
public final class VoronoiFractureEngine {

    public static final int DEFAULT_MAX_FRAGMENTS = 64;
    public static final int MAX_HULL_VERTICES_PER_FRAGMENT = 16;
    private static final int MAX_PLANES = 24;

    // Configuration
    public final int maxFragments;
    public double fractureThreshold;
    public double fragmentLifetime;
    public double groundY;
    public double gravityY = -9.81;
    public double restitution = 0.35;
    public double friction = 0.45;
    public double linearDamping = 0.05;
    public double angularDamping = 0.08;
    public double sleepLinearSpeedThreshold = 0.05;
    public double sleepAngularSpeedThreshold = 0.1;
    public double sleepTimeThreshold = 0.4;

    private final List<AnalyticalCollider> colliders = new ArrayList<>();

    // Fragment Pool - SoA (Structure of Arrays)
    public int activeCount = 0;

    // Linear Kinematics
    public final double[] posX;
    public final double[] posY;
    public final double[] posZ;
    public final double[] velX;
    public final double[] velY;
    public final double[] velZ;

    // Rotational Kinematics (Quaternions [x, y, z, w] and Angular Velocity)
    public final double[] quat; // 4 * maxFragments
    public final double[] angVelX;
    public final double[] angVelY;
    public final double[] angVelZ;

    // Mass and Inertia
    public final double[] mass;
    public final double[] invMass;
    public final double[] invInertiaX;
    public final double[] invInertiaY;
    public final double[] invInertiaZ;

    // Convex Hull Geometry
    public final int[] hullVertexCount;
    // Local vertices stored as [maxFragments * MAX_HULL_VERTICES_PER_FRAGMENT]
    public final double[] localHullX;
    public final double[] localHullY;
    public final double[] localHullZ;

    // State & Lifetime
    public final double[] age;
    public final double[] lifetime;
    public final double[] sleepTimer;
    public final boolean[] sleeping;

    // Scratch buffers for zero-heap computation
    private final double[] rotMatrixScratch = new double[9];
    private final double[] scratchSeedX = new double[64];
    private final double[] scratchSeedY = new double[64];
    private final double[] scratchSeedZ = new double[64];

    // Scratch buffers for 3D Voronoi dual half-space intersection
    private final double[] planeNx = new double[MAX_PLANES];
    private final double[] planeNy = new double[MAX_PLANES];
    private final double[] planeNz = new double[MAX_PLANES];
    private final double[] planeD  = new double[MAX_PLANES];
    private final double[] candX   = new double[128];
    private final double[] candY   = new double[128];
    private final double[] candZ   = new double[128];

    public VoronoiFractureEngine() {
        this(DEFAULT_MAX_FRAGMENTS, 50.0, 4.0, 0.0);
    }

    public VoronoiFractureEngine(int maxFragments, double fractureThreshold, double fragmentLifetime, double groundY) {
        if (maxFragments <= 0 || maxFragments > 512) {
            throw new IllegalArgumentException("maxFragments must be within [1, 512]");
        }
        this.maxFragments = maxFragments;
        this.fractureThreshold = fractureThreshold;
        this.fragmentLifetime = fragmentLifetime;
        this.groundY = groundY;

        this.posX = new double[maxFragments];
        this.posY = new double[maxFragments];
        this.posZ = new double[maxFragments];
        this.velX = new double[maxFragments];
        this.velY = new double[maxFragments];
        this.velZ = new double[maxFragments];

        this.quat = new double[maxFragments * 4];
        this.angVelX = new double[maxFragments];
        this.angVelY = new double[maxFragments];
        this.angVelZ = new double[maxFragments];

        this.mass = new double[maxFragments];
        this.invMass = new double[maxFragments];
        this.invInertiaX = new double[maxFragments];
        this.invInertiaY = new double[maxFragments];
        this.invInertiaZ = new double[maxFragments];

        this.hullVertexCount = new int[maxFragments];
        int totalHullCapacity = maxFragments * MAX_HULL_VERTICES_PER_FRAGMENT;
        this.localHullX = new double[totalHullCapacity];
        this.localHullY = new double[totalHullCapacity];
        this.localHullZ = new double[totalHullCapacity];

        this.age = new double[maxFragments];
        this.lifetime = new double[maxFragments];
        this.sleepTimer = new double[maxFragments];
        this.sleeping = new boolean[maxFragments];
    }

    public void addCollider(AnalyticalCollider collider) {
        if (collider != null) {
            colliders.add(collider);
        }
    }

    public void clearColliders() {
        colliders.clear();
    }

    public void clearFragments() {
        activeCount = 0;
    }

    /**
     * Checks if the given impact impulse exceeds the fracture threshold, and if so,
     * triggers deterministic 3D Voronoi cell fracturing around the impact point.
     *
     * @return number of new fragments spawned, or 0 if impulse below threshold.
     */
    public int checkAndTriggerFracture(double impactX, double impactY, double impactZ,
                                       double impulseX, double impulseY, double impulseZ,
                                       double radius, int requestedCount, long seed) {
        double impulseMag = Math.sqrt(impulseX * impulseX + impulseY * impulseY + impulseZ * impulseZ);
        if (impulseMag < fractureThreshold) {
            return 0;
        }
        return triggerFracture(impactX, impactY, impactZ, impulseX, impulseY, impulseZ, radius, requestedCount, seed);
    }

    /**
     * Spawns Voronoi fragments deterministically without threshold check.
     */
    public int triggerFracture(double impactX, double impactY, double impactZ,
                               double impulseX, double impulseY, double impulseZ,
                               double radius, int requestedCount, long seed) {
        int available = Math.min(64, maxFragments - activeCount);
        if (available < 2) {
            return 0;
        }
        int count = Math.clamp(requestedCount, 2, available);
        if (radius < 0.05) radius = 0.5;

        double impulseMag = Math.sqrt(impulseX * impulseX + impulseY * impulseY + impulseZ * impulseZ);
        double normImpX = impulseMag > 1e-9 ? impulseX / impulseMag : 0.0;
        double normImpY = impulseMag > 1e-9 ? impulseY / impulseMag : 1.0;
        double normImpZ = impulseMag > 1e-9 ? impulseZ / impulseMag : 0.0;

        // 1. Generate deterministic 3D seed points within bounding sphere
        long rng = seed ^ 0x5DEECE66DL;
        for (int i = 0; i < count; i++) {
            rng = (rng * 0x5DEECE66DL + 0xBL) & 0xFFFFFFFFFFFFL;
            double u = (rng >>> 16) / (double) 0x100000000L;
            rng = (rng * 0x5DEECE66DL + 0xBL) & 0xFFFFFFFFFFFFL;
            double v = (rng >>> 16) / (double) 0x100000000L;
            rng = (rng * 0x5DEECE66DL + 0xBL) & 0xFFFFFFFFFFFFL;
            double w = (rng >>> 16) / (double) 0x100000000L;

            double theta = u * 2.0 * Math.PI;
            double phi = StrictMath.acos(2.0 * v - 1.0);
            double r = radius * StrictMath.cbrt(0.1 + 0.9 * w);

            scratchSeedX[i] = impactX + r * Math.sin(phi) * Math.cos(theta);
            scratchSeedY[i] = impactY + r * Math.sin(phi) * Math.sin(theta);
            scratchSeedZ[i] = impactZ + r * Math.cos(phi);
        }

        // 2. Construct Voronoi cells via half-space intersection for each seed
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            int slot = activeCount++;
            double sx = scratchSeedX[i];
            double sy = scratchSeedY[i];
            double sz = scratchSeedZ[i];

            // Define bounding box half-spaces centered at seed
            int planeCount = 0;
            double b = radius * 1.2;
            planeCount = addPlane(planeCount,  1,  0,  0, b);
            planeCount = addPlane(planeCount, -1,  0,  0, b);
            planeCount = addPlane(planeCount,  0,  1,  0, b);
            planeCount = addPlane(planeCount,  0, -1,  0, b);
            planeCount = addPlane(planeCount,  0,  0,  1, b);
            planeCount = addPlane(planeCount,  0,  0, -1, b);

            // Add perpendicular bisector planes for closest neighbors
            for (int j = 0; j < count; j++) {
                if (j == i || planeCount >= MAX_PLANES) continue;
                double dx = scratchSeedX[j] - sx;
                double dy = scratchSeedY[j] - sy;
                double dz = scratchSeedZ[j] - sz;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist > 1e-6 && dist < radius * 2.2) {
                    double nx = dx / dist;
                    double ny = dy / dist;
                    double nz = dz / dist;
                    double d = dist * 0.5; // distance from seed to midpoint along normal
                    planeCount = addPlane(planeCount, nx, ny, nz, d);
                }
            }

            // Compute polyhedron vertices by intersecting plane triplets
            int vCount = computeDualPolyhedronVertices(planeCount, slot);
            if (vCount < 4) {
                // Fallback to minimal regular octahedron / box around seed
                vCount = setupFallbackConvexHull(slot, radius * 0.3);
            }

            // Compute center of mass & shift vertices to local space
            int baseV = slot * MAX_HULL_VERTICES_PER_FRAGMENT;
            double comX = 0, comY = 0, comZ = 0;
            for (int v = 0; v < vCount; v++) {
                comX += localHullX[baseV + v];
                comY += localHullY[baseV + v];
                comZ += localHullZ[baseV + v];
            }
            comX /= vCount;
            comY /= vCount;
            comZ /= vCount;

            // Shift local vertices so center of mass is at (0, 0, 0)
            double maxR2 = 0;
            double sumXX = 0, sumYY = 0, sumZZ = 0;
            for (int v = 0; v < vCount; v++) {
                localHullX[baseV + v] -= comX;
                localHullY[baseV + v] -= comY;
                localHullZ[baseV + v] -= comZ;
                double lx = localHullX[baseV + v];
                double ly = localHullY[baseV + v];
                double lz = localHullZ[baseV + v];
                maxR2 = Math.max(maxR2, lx * lx + ly * ly + lz * lz);
                sumXX += ly * ly + lz * lz;
                sumYY += lx * lx + lz * lz;
                sumZZ += lx * lx + ly * ly;
            }

            // World position starts at seed + center of mass offset
            posX[slot] = sx + comX;
            posY[slot] = sy + comY;
            posZ[slot] = sz + comZ;

            // Physical Mass & Inertia Tensor for VFX debris fragments
            double totalSphereVol = (4.0 / 3.0) * Math.PI * radius * radius * radius;
            double fragVolume = Math.max(0.001, totalSphereVol / (double) count);
            double fragMass = Math.clamp(fragVolume * 1500.0, 0.2, 50.0); // Stone density ~1500 kg/m^3
            mass[slot] = fragMass;
            invMass[slot] = 1.0 / fragMass;

            double effR2 = Math.max(0.01, maxR2);
            double ixx = Math.max(1e-4, 0.4 * fragMass * effR2);
            double iyy = Math.max(1e-4, 0.4 * fragMass * effR2);
            double izz = Math.max(1e-4, 0.4 * fragMass * effR2);
            invInertiaX[slot] = 1.0 / ixx;
            invInertiaY[slot] = 1.0 / iyy;
            invInertiaZ[slot] = 1.0 / izz;

            // Initial Linear & Angular Velocity
            double blastDx = posX[slot] - impactX;
            double blastDy = posY[slot] - impactY;
            double blastDz = posZ[slot] - impactZ;
            double blastDist = Math.sqrt(blastDx * blastDx + blastDy * blastDy + blastDz * blastDz);
            double blastNx = blastDist > 1e-6 ? blastDx / blastDist : 0.0;
            double blastNy = blastDist > 1e-6 ? blastDy / blastDist : 1.0;
            double blastNz = blastDist > 1e-6 ? blastDz / blastDist : 0.0;

            double speed = (impulseMag * invMass[slot]) * 0.2 + 2.0;
            velX[slot] = (0.7 * blastNx + 0.3 * normImpX) * speed;
            velY[slot] = (0.7 * blastNy + 0.3 * normImpY) * speed + 1.5;
            velZ[slot] = (0.7 * blastNz + 0.3 * normImpZ) * speed;

            // Initial orientation = identity quaternion [0, 0, 0, 1]
            int qOff = slot * 4;
            quat[qOff] = 0.0;
            quat[qOff + 1] = 0.0;
            quat[qOff + 2] = 0.0;
            quat[qOff + 3] = 1.0;

            // Initial angular velocity from off-center blast torque + spin dispersion
            double torqueX = blastDy * impulseZ - blastDz * impulseY;
            double torqueY = blastDz * impulseX - blastDx * impulseZ;
            double torqueZ = blastDx * impulseY - blastDy * impulseX;
            double spinSign = ((i & 1) == 0) ? 1.0 : -1.0;
            angVelX[slot] = torqueX * invInertiaX[slot] * 0.05 + spinSign * 2.5 * blastNz;
            angVelY[slot] = torqueY * invInertiaY[slot] * 0.05 + spinSign * 3.0;
            angVelZ[slot] = torqueZ * invInertiaZ[slot] * 0.05 - spinSign * 2.5 * blastNx;

            age[slot] = 0.0;
            lifetime[slot] = fragmentLifetime;
            sleepTimer[slot] = 0.0;
            sleeping[slot] = false;
            hullVertexCount[slot] = vCount;

            spawned++;
        }

        return spawned;
    }

    private int addPlane(int count, double nx, double ny, double nz, double d) {
        if (count >= MAX_PLANES) return count;
        planeNx[count] = nx;
        planeNy[count] = ny;
        planeNz[count] = nz;
        planeD[count] = d;
        return count + 1;
    }

    /**
     * Solves triplets of bounding half-spaces to find valid convex polyhedron vertices.
     */
    private int computeDualPolyhedronVertices(int pCount, int slot) {
        int candCount = 0;
        for (int i = 0; i < pCount; i++) {
            for (int j = i + 1; j < pCount; j++) {
                for (int k = j + 1; k < pCount; k++) {
                    double n1x = planeNx[i], n1y = planeNy[i], n1z = planeNz[i], d1 = planeD[i];
                    double n2x = planeNx[j], n2y = planeNy[j], n2z = planeNz[j], d2 = planeD[j];
                    double n3x = planeNx[k], n3y = planeNy[k], n3z = planeNz[k], d3 = planeD[k];

                    // Cross products
                    double c12x = n1y * n2z - n1z * n2y;
                    double c12y = n1z * n2x - n1x * n2z;
                    double c12z = n1x * n2y - n1y * n2x;

                    double det = n3x * c12x + n3y * c12y + n3z * c12z;
                    if (Math.abs(det) < 1e-5) continue;

                    double c23x = n2y * n3z - n2z * n3y;
                    double c23y = n2z * n3x - n2x * n3z;
                    double c23z = n2x * n3y - n2y * n3x;

                    double c31x = n3y * n1z - n3z * n1y;
                    double c31y = n3z * n1x - n3x * n1z;
                    double c31z = n3x * n1y - n3y * n1x;

                    double invDet = 1.0 / det;
                    double px = (d1 * c23x + d2 * c31x + d3 * c12x) * invDet;
                    double py = (d1 * c23y + d2 * c31y + d3 * c12y) * invDet;
                    double pz = (d1 * c23z + d2 * c31z + d3 * c12z) * invDet;

                    // Check satisfaction against ALL other planes
                    boolean inside = true;
                    for (int m = 0; m < pCount; m++) {
                        if (planeNx[m] * px + planeNy[m] * py + planeNz[m] * pz > planeD[m] + 1e-4) {
                            inside = false;
                            break;
                        }
                    }

                    if (inside) {
                        // Deduplicate close candidates
                        boolean dup = false;
                        for (int c = 0; c < candCount; c++) {
                            double ddx = px - candX[c], ddy = py - candY[c], ddz = pz - candZ[c];
                            if (ddx * ddx + ddy * ddy + ddz * ddz < 1e-6) {
                                dup = true;
                                break;
                            }
                        }
                        if (!dup && candCount < candX.length) {
                            candX[candCount] = px;
                            candY[candCount] = py;
                            candZ[candCount] = pz;
                            candCount++;
                        }
                    }
                }
            }
        }

        int finalCount = Math.min(candCount, MAX_HULL_VERTICES_PER_FRAGMENT);
        int baseV = slot * MAX_HULL_VERTICES_PER_FRAGMENT;
        for (int v = 0; v < finalCount; v++) {
            localHullX[baseV + v] = candX[v];
            localHullY[baseV + v] = candY[v];
            localHullZ[baseV + v] = candZ[v];
        }
        return finalCount;
    }

    private int setupFallbackConvexHull(int slot, double s) {
        int baseV = slot * MAX_HULL_VERTICES_PER_FRAGMENT;
        // 8 box vertices
        double[] ox = {-s, s,  s, -s, -s,  s,  s, -s};
        double[] oy = {-s, -s, s,  s, -s, -s,  s,  s};
        double[] oz = {-s, -s, -s, -s,  s,  s,  s,  s};
        for (int v = 0; v < 8; v++) {
            localHullX[baseV + v] = ox[v];
            localHullY[baseV + v] = oy[v];
            localHullZ[baseV + v] = oz[v];
        }
        return 8;
    }

    /**
     * Advances the 6-DOF physical simulation by timestep dt.
     * Guaranteed zero-heap allocation during execution.
     */
    public void step(double dt) {
        if (dt <= 0 || activeCount == 0) return;

        double linDampFactor = Math.max(0.0, 1.0 - linearDamping * dt);
        double angDampFactor = Math.max(0.0, 1.0 - angularDamping * dt);

        int i = 0;
        while (i < activeCount) {
            // Update lifetime
            age[i] += dt;
            if (age[i] >= lifetime[i]) {
                removeFragmentSwapBack(i);
                continue;
            }

            if (sleeping[i]) {
                i++;
                continue;
            }

            // 1. External forces (Gravity & damping)
            velY[i] += gravityY * dt;
            velX[i] *= linDampFactor;
            velY[i] *= linDampFactor;
            velZ[i] *= linDampFactor;

            angVelX[i] *= angDampFactor;
            angVelY[i] *= angDampFactor;
            angVelZ[i] *= angDampFactor;

            // 2. Collision Detection & Resolution with Ground Plane & Colliders
            int qOff = i * 4;
            QuaternionRodMath.matrix(quat, qOff, rotMatrixScratch);

            // Compute Inverse World Inertia: I_world^-1 = R * diag(invInertia) * R^T
            double ix = invInertiaX[i], iy = invInertiaY[i], iz = invInertiaZ[i];
            double m00 = rotMatrixScratch[0], m01 = rotMatrixScratch[1], m02 = rotMatrixScratch[2];
            double m10 = rotMatrixScratch[3], m11 = rotMatrixScratch[4], m12 = rotMatrixScratch[5];
            double m20 = rotMatrixScratch[6], m21 = rotMatrixScratch[7], m22 = rotMatrixScratch[8];

            // Collision with Ground Plane (y = groundY)
            int vCount = hullVertexCount[i];
            int baseV = i * MAX_HULL_VERTICES_PER_FRAGMENT;
            boolean hasContact = false;

            for (int v = 0; v < vCount; v++) {
                double lx = localHullX[baseV + v];
                double ly = localHullY[baseV + v];
                double lz = localHullZ[baseV + v];

                // World offset r
                double rx = m00 * lx + m01 * ly + m02 * lz;
                double ry = m10 * lx + m11 * ly + m12 * lz;
                double rz = m20 * lx + m21 * ly + m22 * lz;

                double vtxY = posY[i] + ry;
                if (vtxY < groundY) {
                    hasContact = true;
                    double penetration = groundY - vtxY;

                    // Point velocity: v_pt = v + omega x r
                    double vptX = velX[i] + (angVelY[i] * rz - angVelZ[i] * ry);
                    double vptY = velY[i] + (angVelZ[i] * rx - angVelX[i] * rz);
                    double vptZ = velZ[i] + (angVelX[i] * ry - angVelY[i] * rx);

                    // Normal n = (0, 1, 0)
                    double vn = vptY;
                    if (vn < 0) {
                        // Effective mass along normal: 1/m_eff = 1/m + ( (I^-1 (r x n)) x r ) . n
                        // r x n = (rz, 0, -rx)
                        double rxn_x = rz;
                        double rxn_y = 0.0;
                        double rxn_z = -rx;

                        // World I^-1 * (r x n)
                        double i_rxn_x = m00*ix*(m00*rxn_x + m10*rxn_y + m20*rxn_z)
                                       + m01*iy*(m01*rxn_x + m11*rxn_y + m21*rxn_z)
                                       + m02*iz*(m02*rxn_x + m12*rxn_y + m22*rxn_z);
                        double i_rxn_y = m10*ix*(m00*rxn_x + m10*rxn_y + m20*rxn_z)
                                       + m11*iy*(m01*rxn_x + m11*rxn_y + m21*rxn_z)
                                       + m12*iz*(m02*rxn_x + m12*rxn_y + m22*rxn_z);
                        double i_rxn_z = m20*ix*(m00*rxn_x + m10*rxn_y + m20*rxn_z)
                                       + m21*iy*(m01*rxn_x + m11*rxn_y + m21*rxn_z)
                                       + m22*iz*(m02*rxn_x + m12*rxn_y + m22*rxn_z);

                        // ((I^-1 (r x n)) x r) . n -> (i_rxn_z * rx - i_rxn_x * rz)
                        double angFactor = i_rxn_z * rx - i_rxn_x * rz;
                        double invEffMass = invMass[i] + Math.max(0.0, angFactor);

                        double jn = -(1.0 + restitution) * vn / invEffMass;

                        // Apply normal impulse
                        velY[i] += jn * invMass[i];
                        // delta omega = I^-1 * (r x (jn * n)) = jn * I^-1 * (r x n)
                        angVelX[i] += jn * i_rxn_x;
                        angVelY[i] += jn * i_rxn_y;
                        angVelZ[i] += jn * i_rxn_z;

                        // Tangential Coulomb friction
                        double vtX = vptX;
                        double vtZ = vptZ;
                        double vtLen = Math.sqrt(vtX * vtX + vtZ * vtZ);
                        if (vtLen > 1e-6) {
                            double tx = vtX / vtLen;
                            double tz = vtZ / vtLen;
                            // Friction impulse clamped by mu * jn
                            double jt = -Math.min(friction * jn, vtLen / invEffMass);
                            velX[i] += jt * tx * invMass[i];
                            velZ[i] += jt * tz * invMass[i];

                            // r x t = (ry * tz, rz * tx - rx * tz, -ry * tx)
                            double rxt_x = ry * tz;
                            double rxt_y = rz * tx - rx * tz;
                            double rxt_z = -ry * tx;
                            double i_rxt_x = m00*ix*(m00*rxt_x + m10*rxt_y + m20*rxt_z)
                                           + m01*iy*(m01*rxt_x + m11*rxt_y + m21*rxt_z)
                                           + m02*iz*(m02*rxt_x + m12*rxt_y + m22*rxt_z);
                            double i_rxt_y = m10*ix*(m00*rxt_x + m10*rxt_y + m20*rxt_z)
                                           + m11*iy*(m01*rxt_x + m11*rxt_y + m21*rxt_z)
                                           + m12*iz*(m02*rxt_x + m12*rxt_y + m22*rxt_z);
                            double i_rxt_z = m20*ix*(m00*rxt_x + m10*rxt_y + m20*rxt_z)
                                           + m21*iy*(m01*rxt_x + m11*rxt_y + m21*rxt_z)
                                           + m22*iz*(m02*rxt_x + m12*rxt_y + m22*rxt_z);
                            angVelX[i] += jt * i_rxt_x;
                            angVelY[i] += jt * i_rxt_y;
                            angVelZ[i] += jt * i_rxt_z;
                        }
                    }

                    // Positional penetration resolution
                    posY[i] += penetration * 0.8;
                }
            }

            // Analytical Colliders Resolution (Sphere / Capsule / Plane)
            int numColliders = colliders.size();
            for (int c = 0; c < numColliders; c++) {
                AnalyticalCollider collider = colliders.get(c);
                for (int v = 0; v < vCount; v++) {
                    double lx = localHullX[baseV + v];
                    double ly = localHullY[baseV + v];
                    double lz = localHullZ[baseV + v];

                    double rx = m00 * lx + m01 * ly + m02 * lz;
                    double ry = m10 * lx + m11 * ly + m12 * lz;
                    double rz = m20 * lx + m21 * ly + m22 * lz;

                    double vtxX = posX[i] + rx;
                    double vtxY = posY[i] + ry;
                    double vtxZ = posZ[i] + rz;

                    double nx = 0, ny = 1, nz = 0, depth = 0;
                    if (collider.type() == AnalyticalCollider.Type.SPHERE) {
                        double dx = vtxX - collider.point().x();
                        double dy = vtxY - collider.point().y();
                        double dz = vtxZ - collider.point().z();
                        double r = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (r < collider.radius()) {
                            depth = collider.radius() - r;
                            if (r > 1e-6) {
                                nx = dx / r; ny = dy / r; nz = dz / r;
                            }
                        }
                    } else if (collider.type() == AnalyticalCollider.Type.PLANE) {
                        double dot = (vtxX - collider.point().x()) * collider.normalOrEnd().x()
                                   + (vtxY - collider.point().y()) * collider.normalOrEnd().y()
                                   + (vtxZ - collider.point().z()) * collider.normalOrEnd().z();
                        if (dot < 0) {
                            depth = -dot;
                            nx = collider.normalOrEnd().x();
                            ny = collider.normalOrEnd().y();
                            nz = collider.normalOrEnd().z();
                        }
                    }

                    if (depth > 0) {
                        hasContact = true;
                        posX[i] += nx * depth * 0.5;
                        posY[i] += ny * depth * 0.5;
                        posZ[i] += nz * depth * 0.5;

                        double vptX = velX[i] + (angVelY[i] * rz - angVelZ[i] * ry);
                        double vptY = velY[i] + (angVelZ[i] * rx - angVelX[i] * rz);
                        double vptZ = velZ[i] + (angVelX[i] * ry - angVelY[i] * rx);
                        double vn = vptX * nx + vptY * ny + vptZ * nz;
                        if (vn < 0) {
                            double jn = -(1.0 + collider.restitution()) * vn * mass[i];
                            velX[i] += jn * nx * invMass[i];
                            velY[i] += jn * ny * invMass[i];
                            velZ[i] += jn * nz * invMass[i];
                        }
                    }
                }
            }

            // 3. Integrate Linear Position
            posX[i] += velX[i] * dt;
            posY[i] += velY[i] * dt;
            posZ[i] += velZ[i] * dt;

            // 4. Integrate Orientation Quaternion: q += 0.5 * dt * [w, 0] * q
            double wx = angVelX[i], wy = angVelY[i], wz = angVelZ[i];
            double qx = quat[qOff], qy = quat[qOff + 1], qz = quat[qOff + 2], qw = quat[qOff + 3];

            double dqx = 0.5 * ( qw * wx + qy * wz - qz * wy);
            double dqy = 0.5 * ( qw * wy + qz * wx - qx * wz);
            double dqz = 0.5 * ( qw * wz + qx * wy - qy * wx);
            double dqw = 0.5 * (-qx * wx - qy * wy - qz * wz);

            qx += dqx * dt;
            qy += dqy * dt;
            qz += dqz * dt;
            qw += dqw * dt;

            // Normalize quaternion
            double qLen = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
            if (qLen > 1e-12) {
                quat[qOff]     = qx / qLen;
                quat[qOff + 1] = qy / qLen;
                quat[qOff + 2] = qz / qLen;
                quat[qOff + 3] = qw / qLen;
            }

            // 5. Sleep State Management
            double linSpeedSq = velX[i] * velX[i] + velY[i] * velY[i] + velZ[i] * velZ[i];
            double angSpeedSq = angVelX[i] * angVelX[i] + angVelY[i] * angVelY[i] + angVelZ[i] * angVelZ[i];
            if (hasContact && linSpeedSq < sleepLinearSpeedThreshold * sleepLinearSpeedThreshold
                           && angSpeedSq < sleepAngularSpeedThreshold * sleepAngularSpeedThreshold) {
                sleepTimer[i] += dt;
                if (sleepTimer[i] >= sleepTimeThreshold) {
                    sleeping[i] = true;
                    velX[i] = 0; velY[i] = 0; velZ[i] = 0;
                    angVelX[i] = 0; angVelY[i] = 0; angVelZ[i] = 0;
                }
            } else {
                sleepTimer[i] = 0.0;
            }

            i++;
        }
    }

    private void removeFragmentSwapBack(int index) {
        int last = activeCount - 1;
        if (index != last) {
            posX[index] = posX[last];
            posY[index] = posY[last];
            posZ[index] = posZ[last];
            velX[index] = velX[last];
            velY[index] = velY[last];
            velZ[index] = velZ[last];

            int qFrom = last * 4;
            int qTo = index * 4;
            quat[qTo] = quat[qFrom];
            quat[qTo + 1] = quat[qFrom + 1];
            quat[qTo + 2] = quat[qFrom + 2];
            quat[qTo + 3] = quat[qFrom + 3];

            angVelX[index] = angVelX[last];
            angVelY[index] = angVelY[last];
            angVelZ[index] = angVelZ[last];

            mass[index] = mass[last];
            invMass[index] = invMass[last];
            invInertiaX[index] = invInertiaX[last];
            invInertiaY[index] = invInertiaY[last];
            invInertiaZ[index] = invInertiaZ[last];

            hullVertexCount[index] = hullVertexCount[last];
            int vFrom = last * MAX_HULL_VERTICES_PER_FRAGMENT;
            int vTo = index * MAX_HULL_VERTICES_PER_FRAGMENT;
            for (int v = 0; v < MAX_HULL_VERTICES_PER_FRAGMENT; v++) {
                localHullX[vTo + v] = localHullX[vFrom + v];
                localHullY[vTo + v] = localHullY[vFrom + v];
                localHullZ[vTo + v] = localHullZ[vFrom + v];
            }

            age[index] = age[last];
            lifetime[index] = lifetime[last];
            sleepTimer[index] = sleepTimer[last];
            sleeping[index] = sleeping[last];
        }
        activeCount--;
    }

    public double alpha(int index) {
        if (index < 0 || index >= activeCount) return 0.0;
        double progress = age[index] / lifetime[index];
        if (progress >= 1.0) return 0.0;
        if (progress > 0.75) {
            return (1.0 - progress) / 0.25; // Smooth fade-out in last 25% of life
        }
        return 1.0;
    }

    public void worldHullVertex(int fragmentIdx, int vertexIdx, double[] out) {
        int baseV = fragmentIdx * MAX_HULL_VERTICES_PER_FRAGMENT + vertexIdx;
        double lx = localHullX[baseV];
        double ly = localHullY[baseV];
        double lz = localHullZ[baseV];

        int qOff = fragmentIdx * 4;
        QuaternionRodMath.matrix(quat, qOff, rotMatrixScratch);

        out[0] = posX[fragmentIdx] + (rotMatrixScratch[0]*lx + rotMatrixScratch[1]*ly + rotMatrixScratch[2]*lz);
        out[1] = posY[fragmentIdx] + (rotMatrixScratch[3]*lx + rotMatrixScratch[4]*ly + rotMatrixScratch[5]*lz);
        out[2] = posZ[fragmentIdx] + (rotMatrixScratch[6]*lx + rotMatrixScratch[7]*ly + rotMatrixScratch[8]*lz);
    }

    /**
     * Exports active 3D Voronoi fragments into a dynamic HalfEdgeMesh for direct GPU rendering.
     *
     * @param mesh target mesh (cleared before export)
     * @return number of exported fragments
     */
    public int exportToMesh(dev.archetype.vfx.core.v2.topology.HalfEdgeMesh mesh) {
        if (mesh == null) return 0;
        mesh.vertexCount = 0;
        mesh.halfEdgeCount = 0;
        mesh.faceCount = 0;
        double[] vWorld = new double[3];

        for (int i = 0; i < activeCount; i++) {
            int vCount = hullVertexCount[i];
            if (vCount < 3) continue;

            // Center vertex
            int cIdx = mesh.addVertex(posX[i], posY[i], posZ[i], 0.5f, 0.5f, 0.0, false);

            int startV = mesh.vertexCount;
            for (int v = 0; v < vCount; v++) {
                worldHullVertex(i, v, vWorld);
                mesh.addVertex(vWorld[0], vWorld[1], vWorld[2], (float) v / (float) vCount, 0.0f, 0.0, false);
            }

            // Triangulate faces connecting center to adjacent hull vertices
            for (int v = 0; v < vCount; v++) {
                int nextV = (v + 1) % vCount;
                mesh.addTriangle(cIdx, startV + v, startV + nextV);
            }
        }
        mesh.linkTwins();
        return activeCount;
    }
}

