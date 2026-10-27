package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.AerodynamicShockwaveSolver;
import dev.archetype.vfx.core.SpatialRiftSolver;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import java.util.Arrays;

/**
 * Two-way XPBD Physical Coupler between DynamicXpbdCloth and BranchingCosseratRod.
 * Couples cloth vertices to rod nodes (e.g. banners hanging on ropes, sails on masts, vines on cables).
 * Transfers forces, velocities, and aerodynamic drag bilaterally in real-time with unified substep scheduling.
 */
public final class V2SoftBodyCoupler {
    public final DynamicXpbdCloth cloth;
    public final BranchingCosseratRod rod;

    public int pairCount = 0;
    private int capacity = 32;

    public int[] clothVertex;
    public int[] rodNode;
    public double[] restDistance;
    public double[] compliance;
    public double[] lambda;
    public double[] currentForce;
    public double[] currentForceX;
    public double[] currentForceY;
    public double[] currentForceZ;
    public double[] lastDirX;
    public double[] lastDirY;
    public double[] lastDirZ;
    public boolean[] active;
    private double[] projectedLambdaX, projectedLambdaY, projectedLambdaZ;
    private final CoupledCollisionWorkspace collisionWorkspace;
    private final double[] couplingScratch = new double[3];

    public V2SoftBodyCoupler(DynamicXpbdCloth cloth, BranchingCosseratRod rod) {
        this.cloth = cloth;
        this.rod = rod;
        allocateArrays();
        collisionWorkspace = new CoupledCollisionWorkspace(this);
    }

    private void allocateArrays() {
        clothVertex = new int[capacity];
        rodNode = new int[capacity];
        restDistance = new double[capacity];
        compliance = new double[capacity];
        lambda = new double[capacity];
        currentForce = new double[capacity];
        currentForceX = new double[capacity];
        currentForceY = new double[capacity];
        currentForceZ = new double[capacity];
        lastDirX = new double[capacity];
        lastDirY = new double[capacity];
        lastDirZ = new double[capacity];
        active = new boolean[capacity];
        projectedLambdaX = new double[capacity];
        projectedLambdaY = new double[capacity];
        projectedLambdaZ = new double[capacity];
    }

    private void ensureCapacity(int req) {
        if (req <= capacity) return;
        int next = Math.max(capacity * 2, req + 16);
        clothVertex = Arrays.copyOf(clothVertex, next);
        rodNode = Arrays.copyOf(rodNode, next);
        restDistance = Arrays.copyOf(restDistance, next);
        compliance = Arrays.copyOf(compliance, next);
        lambda = Arrays.copyOf(lambda, next);
        currentForce = Arrays.copyOf(currentForce, next);
        currentForceX = Arrays.copyOf(currentForceX, next);
        currentForceY = Arrays.copyOf(currentForceY, next);
        currentForceZ = Arrays.copyOf(currentForceZ, next);
        lastDirX = Arrays.copyOf(lastDirX, next);
        lastDirY = Arrays.copyOf(lastDirY, next);
        lastDirZ = Arrays.copyOf(lastDirZ, next);
        active = Arrays.copyOf(active, next);
        projectedLambdaX = Arrays.copyOf(projectedLambdaX, next);
        projectedLambdaY = Arrays.copyOf(projectedLambdaY, next);
        projectedLambdaZ = Arrays.copyOf(projectedLambdaZ, next);
        capacity = next;
    }

    /**
     * Attaches a cloth vertex to a rod node with a target rest distance and compliance.
     */
    public int attach(int vCloth, int nRod, double restDist, double comp) {
        ensureCapacity(pairCount + 1);
        int id = pairCount++;
        clothVertex[id] = vCloth;
        rodNode[id] = nRod;
        restDistance[id] = Math.max(0.0, restDist);
        compliance[id] = Math.max(0.0, comp);
        lambda[id] = 0;
        currentForce[id] = 0;
        currentForceX[id] = 0;
        currentForceY[id] = 0;
        currentForceZ[id] = 0;
        double d = computeDistance(vCloth, nRod);
        if (d > 1e-12) {
            lastDirX[id] = (cloth.mesh.posX[vCloth] - rod.posX[nRod]) / d;
            lastDirY[id] = (cloth.mesh.posY[vCloth] - rod.posY[nRod]) / d;
            lastDirZ[id] = (cloth.mesh.posZ[vCloth] - rod.posZ[nRod]) / d;
        } else {
            lastDirX[id] = 0;
            lastDirY[id] = 1;
            lastDirZ[id] = 0;
        }
        active[id] = true;
        return id;
    }

    /**
     * Automatically welds a cloth vertex to the rod node at its current distance.
     */
    public int weld(int vCloth, int nRod) {
        double d = computeDistance(vCloth, nRod);
        return attach(vCloth, nRod, d, 0.0);
    }

    /**
     * Magnitude of the last substep's average reaction force. For coincident
     * hard welds this includes transferred collision impulse divided by dt.
     * Redundant hard welds use a deterministic spanning-tree impulse assignment.
     */
    public double getCouplingForce(int i) {
        return (i >= 0 && i < pairCount && active[i]) ? currentForce[i] : 0.0;
    }

    /**
     * X-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceX(int i) {
        return (i >= 0 && i < pairCount && active[i]) ? currentForceX[i] : 0.0;
    }

    /**
     * Y-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceY(int i) {
        return (i >= 0 && i < pairCount && active[i]) ? currentForceY[i] : 0.0;
    }

    /**
     * Z-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceZ(int i) {
        return (i >= 0 && i < pairCount && active[i]) ? currentForceZ[i] : 0.0;
    }

    private double computeDistance(int vCloth, int nRod) {
        double dx = cloth.mesh.posX[vCloth] - rod.posX[nRod];
        double dy = cloth.mesh.posY[vCloth] - rod.posY[nRod];
        double dz = cloth.mesh.posZ[vCloth] - rod.posZ[nRod];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Advances the coupled multi-body simulation by dt seconds with unified substep scheduling.
     */
    public void step(double dt) {
        if (dt <= 0 || !Double.isFinite(dt)) return;
        int steps = Math.max(1, (int) Math.ceil(dt * 60.0));
        step(dt, steps);
    }

    /**
     * Advances the coupled multi-body simulation by dt seconds using an explicit number of substeps.
     * Coincident zero-compliance welds share CCD trajectories and collision mass.
     * Compliant and nonzero-distance attachments remain XPBD distance constraints;
     * they are not collapsed into one collision particle.
     */
    public void step(double dt, int steps) {
        if (dt <= 0 || !Double.isFinite(dt) || steps <= 0) return;
        double h = dt / steps;
        for (int s = 0; s < steps; s++) {
            double t0 = (double) s / steps;
            double t1 = (double) (s + 1) / steps;
            substep(h, t0, t1);
        }
    }

    /**
     * Executes a single unified XPBD substep across cloth, rod, and coupling constraints.
     */
    public void substep(double dt, double t0, double t1) {
        if (dt <= 0.0 || !Double.isFinite(dt)) return;
        // 1. Prediction (External forces, gravity, damping, aerodynamics)
        cloth.substepPredict(dt);
        rod.substepPredict(dt);

        // 2. Reset Lagrange multipliers for this substep
        cloth.resetLambdas();
        rod.resetLambdas();
        Arrays.fill(lambda, 0, pairCount, 0.0);
        Arrays.fill(projectedLambdaX, 0, pairCount, 0.0);
        Arrays.fill(projectedLambdaY, 0, pairCount, 0.0);
        Arrays.fill(projectedLambdaZ, 0, pairCount, 0.0);

        // 3. XPBD constraint projection iterations
        int iters = Math.max(cloth.iterations, rod.iterations);
        double invDt2 = 1.0 / (dt * dt);
        double clothStretchAlpha = cloth.stretchCompliance * invDt2;
        double clothBendAlpha = cloth.bendCompliance * invDt2;
        double rodStretchAlpha = rod.stretchCompliance * invDt2;
        double rodBendAlpha = rod.bendCompliance * invDt2;

        for (int iter = 0; iter < iters; iter++) {
            cloth.solveConstraintsIteration(clothStretchAlpha, clothBendAlpha);
            rod.solveConstraintsIteration(rodStretchAlpha, rodBendAlpha);
            solveCouplingIteration(invDt2);
        }

        // Hard point welds use one CCD particle with combined mass. Resolving each
        // body independently here would undo the weld and lose the impact impulse.
        collisionWorkspace.resolve(dt, t0, t1);
        if (cloth.colliders.isEmpty() && rod.colliders.isEmpty()) {
            cloth.substepUpdateVelocities(dt);
            rod.substepUpdateVelocities(dt);
        } else {
            cloth.finishSubstep();
        }

        // Vector sum of XPBD force and transferred collision impulse / dt.
        // This is a substep-average force; an impact is not a static tension.
        for (int i = 0; i < pairCount; i++) {
            if (active[i]) {
                double fx = projectedLambdaX[i] * invDt2 + collisionWorkspace.impulseX[i] / dt;
                double fy = projectedLambdaY[i] * invDt2 + collisionWorkspace.impulseY[i] / dt;
                double fz = projectedLambdaZ[i] * invDt2 + collisionWorkspace.impulseZ[i] / dt;
                currentForceX[i] = fx;
                currentForceY[i] = fy;
                currentForceZ[i] = fz;
                currentForce[i] = Math.sqrt(fx * fx + fy * fy + fz * fz);
            } else {
                currentForceX[i] = 0.0;
                currentForceY[i] = 0.0;
                currentForceZ[i] = 0.0;
                currentForce[i] = 0.0;
            }
        }

    }

    /**
     * Solves one Gauss-Seidel iteration of bilateral coupling constraints (XPBD position update).
     */
    public void solveCouplingIteration(double invDt2) {
        if (pairCount == 0) return;
        HalfEdgeMesh mesh = cloth.mesh;

        for (int i = 0; i < pairCount; i++) {
            if (!active[i]) continue;
            int v = clothVertex[i];
            int n = rodNode[i];

            if (!mesh.vertexActive[v] || !rod.nodeActive[n] || !rod.isNodeAttached(n)) {
                active[i] = false;
                continue;
            }

            double dx = mesh.posX[v] - rod.posX[n];
            double dy = mesh.posY[v] - rod.posY[n];
            double dz = mesh.posZ[v] - rod.posZ[n];
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);

            double wC = mesh.isPinned[v] ? 0 : mesh.invMass[v];
            double wR = rod.isPinned[n] ? 0 : rod.invMass[n];
            double wSum = wC + wR;
            if (wSum <= 1e-12) continue;

            double rest = restDistance[i];
            double cVal = len - rest;
            double alpha = compliance[i] * invDt2;

            double dLambda = (-cVal - alpha * lambda[i]) / (wSum + alpha);
            lambda[i] += dLambda;

            double dirX, dirY, dirZ;
            if (len > 1e-12) {
                dirX = dx / len; dirY = dy / len; dirZ = dz / len;
                lastDirX[i] = dirX; lastDirY[i] = dirY; lastDirZ[i] = dirZ;
            } else {
                dirX = lastDirX[i]; dirY = lastDirY[i]; dirZ = lastDirZ[i];
                if (dirX == 0 && dirY == 0 && dirZ == 0) dirY = 1.0;
            }

            double scale = (len > 1e-12) ? (dLambda / len) : 0.0;
            if (len <= 1e-12) {
                dx = dirX; dy = dirY; dz = dirZ;
                scale = dLambda;
            }
            projectedLambdaX[i] += dx * scale;
            projectedLambdaY[i] += dy * scale;
            projectedLambdaZ[i] += dz * scale;

            if (!mesh.isPinned[v]) {
                mesh.posX[v] += wC * dx * scale;
                mesh.posY[v] += wC * dy * scale;
                mesh.posZ[v] += wC * dz * scale;
            }
            if (!rod.isPinned[n]) {
                rod.posX[n] -= wR * dx * scale;
                rod.posY[n] -= wR * dy * scale;
                rod.posZ[n] -= wR * dz * scale;
            }
        }
    }

    /**
     * Applies spatial rift suction, swirl vorticity, and collapse blast forces to both
     * cloth vertices and rod nodes. Zero heap allocation during simulation steps.
     *
     * @param rift Active spatial rift solver
     * @param dt   Simulation substep or frame duration in seconds
     */
    public void applyRiftForces(SpatialRiftSolver rift, double dt) {
        if (rift == null || dt <= 0.0 || !Double.isFinite(dt)) return;
        HalfEdgeMesh mesh = cloth.mesh;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.vertexActive[v] || mesh.isPinned[v]) continue;
            rift.sampleAcceleration(mesh.posX[v], mesh.posY[v], mesh.posZ[v], couplingScratch);
            mesh.velX[v] += couplingScratch[0] * dt;
            mesh.velY[v] += couplingScratch[1] * dt;
            mesh.velZ[v] += couplingScratch[2] * dt;
        }
        for (int n = 0; n < rod.nodeCount; n++) {
            if (!rod.nodeActive[n] || rod.isPinned[n]) continue;
            rift.sampleAcceleration(rod.posX[n], rod.posY[n], rod.posZ[n], couplingScratch);
            rod.velX[n] += couplingScratch[0] * dt;
            rod.velY[n] += couplingScratch[1] * dt;
            rod.velZ[n] += couplingScratch[2] * dt;
        }
    }

    /**
     * Applies aerodynamic shockwave solenoidal wake air velocity to both
     * cloth vertices and rod nodes with physical momentum entrainment. Zero heap allocation.
     *
     * @param shock Active aerodynamic shockwave solver
     * @param time  Current global simulation time in seconds
     * @param dt    Simulation substep or frame duration in seconds
     */
    public void applyAerodynamicWake(AerodynamicShockwaveSolver shock, double time, double dt) {
        if (shock == null || dt <= 0.0 || !Double.isFinite(dt)) return;
        HalfEdgeMesh mesh = cloth.mesh;
        double entrainRate = Math.min(1.0, 5.0 * dt);
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.vertexActive[v] || mesh.isPinned[v]) continue;
            if (!shock.containsWakePoint(mesh.posX[v], mesh.posY[v], mesh.posZ[v])) continue;
            shock.sampleAirVelocity(mesh.posX[v], mesh.posY[v], mesh.posZ[v], time, couplingScratch);
            mesh.velX[v] += (couplingScratch[0] - mesh.velX[v]) * entrainRate;
            mesh.velY[v] += (couplingScratch[1] - mesh.velY[v]) * entrainRate;
            mesh.velZ[v] += (couplingScratch[2] - mesh.velZ[v]) * entrainRate;
        }
        for (int n = 0; n < rod.nodeCount; n++) {
            if (!rod.nodeActive[n] || rod.isPinned[n]) continue;
            if (!shock.containsWakePoint(rod.posX[n], rod.posY[n], rod.posZ[n])) continue;
            shock.sampleAirVelocity(rod.posX[n], rod.posY[n], rod.posZ[n], time, couplingScratch);
            rod.velX[n] += (couplingScratch[0] - rod.velX[n]) * entrainRate;
            rod.velY[n] += (couplingScratch[1] - rod.velY[n]) * entrainRate;
            rod.velZ[n] += (couplingScratch[2] - rod.velZ[n]) * entrainRate;
        }
    }
}
