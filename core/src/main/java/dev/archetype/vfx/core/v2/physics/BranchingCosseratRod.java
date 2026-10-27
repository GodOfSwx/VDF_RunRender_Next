package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.QuaternionRodMath;
import dev.archetype.vfx.core.ForceFieldSampler;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.StiffnessTensor;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Next-Gen Branching Cosserat Rod & Cable Physics.
 * Supports arbitrary tree/graph topologies with branching junctions, bend elasticity,
 * anisotropic 3D material stiffness tensors, dynamic segment severing/snapping,
 * and continuous volume collision.
 * Free from legacy linear-chain constraints.
 */
public final class BranchingCosseratRod {
    public static final int NULL_INDEX = -1;

    private int capacityNodes;
    private int capacitySegments;
    private int capacityJunctions;

    public int nodeCount;
    public int segmentCount;
    public int junctionCount;
    public long topologyRevision = 1;

    // Node arrays
    public double[] posX, posY, posZ;
    public double[] localX, localY, localZ;
    public double[] prevX, prevY, prevZ;
    public double[] velX, velY, velZ;
    public double[] invMass;
    public boolean[] isPinned;
    public boolean[] nodeActive;

    // Segment arrays
    public int[] segNodeA, segNodeB;
    public double[] segRestLength;
    public boolean[] segActive;
    public double[] segRadius;
    public double[] segLambda;

    // Junction arrays (bend elasticity at shared junction nodes)
    public int[] junctionNode1; // Node before junction
    public int[] junctionNode2; // Junction node
    public int[] junctionNode3; // Node after junction
    public int[] junctionSegA;
    public int[] junctionSegB;
    public double[] junctionRestAngle;
    public double[] junctionLambda;
    public boolean[] junctionActive;

    // 3D Cosserat material stiffness tensor arrays
    public StiffnessTensor[] junctionStiffness;
    public double[] junctionCompliance; // capacityJunctions * 9
    public double[] junctionRestNormal; // capacityJunctions * 3
    public double[] junctionLambda3D;   // capacityJunctions * 3
    public final BranchingRodMaterialFrames materialFrames = new BranchingRodMaterialFrames();

    // Scratch buffers for 3x3 XPBD block solve (zero-allocation)
    private final double[] junctionScratch9 = new double[9];
    private final double[] rigidQuaternion = new double[4];

    // Physics parameters
    public double stretchCompliance = 0.0;
    public double bendCompliance = 0.01;
    public double damping = 1.0;
    public double gravX = 0, gravY = -9.81, gravZ = 0;
    public int iterations = 10;
    public double tearStrain = 0.0; // Strain threshold for automatic rupture (0 = disabled)

    public final List<V2ContinuousCollider> colliders = new ArrayList<>();
    public final List<Model.ParticleForceField> forceFields = new ArrayList<>();
    public double simulationTime = 0.0;
    public double fieldOriginX = 0, fieldOriginY = 0, fieldOriginZ = 0;
    private final double[] fieldScratch = new double[3];
    private final double[] noiseScratch = new double[3];

    public BranchingCosseratRod(int initialNodes, int initialSegments) {
        this.capacityNodes = Math.max(16, initialNodes);
        this.capacitySegments = Math.max(16, initialSegments);
        this.capacityJunctions = Math.max(16, initialSegments * 2);

        allocateArrays();
    }

    public void reset() {
        materialFrames.reset();
        nodeCount = 0;
        segmentCount = 0;
        junctionCount = 0;
        topologyRevision++;
        colliders.clear();
        simulationTime = 0.0;
        setForceFieldOrigin(0,0,0);
    }

    public void setForceFields(List<Model.ParticleForceField> fields) {
        this.forceFields.clear();
        if (fields != null) {
            this.forceFields.addAll(fields);
        }
    }

    public void setForceFieldOrigin(double x, double y, double z) {
        this.fieldOriginX = x;
        this.fieldOriginY = y;
        this.fieldOriginZ = z;
    }

    private void allocateArrays() {
        posX = new double[capacityNodes];
        posY = new double[capacityNodes];
        posZ = new double[capacityNodes];
        localX = new double[capacityNodes];
        localY = new double[capacityNodes];
        localZ = new double[capacityNodes];
        prevX = new double[capacityNodes];
        prevY = new double[capacityNodes];
        prevZ = new double[capacityNodes];
        velX = new double[capacityNodes];
        velY = new double[capacityNodes];
        velZ = new double[capacityNodes];
        invMass = new double[capacityNodes];
        isPinned = new boolean[capacityNodes];
        nodeActive = new boolean[capacityNodes];

        segNodeA = new int[capacitySegments];
        segNodeB = new int[capacitySegments];
        segRestLength = new double[capacitySegments];
        segActive = new boolean[capacitySegments];
        segRadius = new double[capacitySegments];
        segLambda = new double[capacitySegments];

        junctionNode1 = new int[capacityJunctions];
        junctionNode2 = new int[capacityJunctions];
        junctionNode3 = new int[capacityJunctions];
        junctionSegA = new int[capacityJunctions];
        junctionSegB = new int[capacityJunctions];
        junctionRestAngle = new double[capacityJunctions];
        junctionLambda = new double[capacityJunctions];
        junctionActive = new boolean[capacityJunctions];
        junctionStiffness = new StiffnessTensor[capacityJunctions];
        junctionCompliance = new double[capacityJunctions * 9];
        junctionRestNormal = new double[capacityJunctions * 3];
        junctionLambda3D = new double[capacityJunctions * 3];
    }

    private void ensureNodeCapacity(int req) {
        if (req <= capacityNodes) return;
        int next = Math.max(capacityNodes * 2, req + 64);
        posX = Arrays.copyOf(posX, next);
        posY = Arrays.copyOf(posY, next);
        posZ = Arrays.copyOf(posZ, next);
        localX = Arrays.copyOf(localX, next);
        localY = Arrays.copyOf(localY, next);
        localZ = Arrays.copyOf(localZ, next);
        prevX = Arrays.copyOf(prevX, next);
        prevY = Arrays.copyOf(prevY, next);
        prevZ = Arrays.copyOf(prevZ, next);
        velX = Arrays.copyOf(velX, next);
        velY = Arrays.copyOf(velY, next);
        velZ = Arrays.copyOf(velZ, next);
        invMass = Arrays.copyOf(invMass, next);
        isPinned = Arrays.copyOf(isPinned, next);
        nodeActive = Arrays.copyOf(nodeActive, next);
        capacityNodes = next;
    }

    private void ensureSegmentCapacity(int req) {
        if (req <= capacitySegments) return;
        int next = Math.max(capacitySegments * 2, req + 64);
        segNodeA = Arrays.copyOf(segNodeA, next);
        segNodeB = Arrays.copyOf(segNodeB, next);
        segRestLength = Arrays.copyOf(segRestLength, next);
        segActive = Arrays.copyOf(segActive, next);
        segRadius = Arrays.copyOf(segRadius, next);
        segLambda = Arrays.copyOf(segLambda, next);
        capacitySegments = next;
    }

    private void ensureJunctionCapacity(int req) {
        if (req <= capacityJunctions) return;
        int next = Math.max(capacityJunctions * 2, req + 64);
        junctionNode1 = Arrays.copyOf(junctionNode1, next);
        junctionNode2 = Arrays.copyOf(junctionNode2, next);
        junctionNode3 = Arrays.copyOf(junctionNode3, next);
        junctionSegA = Arrays.copyOf(junctionSegA, next);
        junctionSegB = Arrays.copyOf(junctionSegB, next);
        junctionRestAngle = Arrays.copyOf(junctionRestAngle, next);
        junctionLambda = Arrays.copyOf(junctionLambda, next);
        junctionActive = Arrays.copyOf(junctionActive, next);
        junctionStiffness = Arrays.copyOf(junctionStiffness, next);
        junctionCompliance = Arrays.copyOf(junctionCompliance, next * 9);
        junctionRestNormal = Arrays.copyOf(junctionRestNormal, next * 3);
        junctionLambda3D = Arrays.copyOf(junctionLambda3D, next * 3);
        capacityJunctions = next;
    }

    public int addNode(double x, double y, double z, double mass, boolean pinned) {
        ensureNodeCapacity(nodeCount + 1);
        int id = nodeCount++;
        posX[id] = prevX[id] = localX[id] = x;
        posY[id] = prevY[id] = localY[id] = y;
        posZ[id] = prevZ[id] = localZ[id] = z;
        velX[id] = velY[id] = velZ[id] = 0;
        invMass[id] = (pinned || mass <= 0) ? 0 : (1.0 / mass);
        isPinned[id] = pinned;
        nodeActive[id] = true;
        topologyRevision++;
        return id;
    }

    public void restoreState(
            int nodeCount, int segmentCount, int junctionCount,
            double[] posX, double[] posY, double[] posZ,
            double[] localX, double[] localY, double[] localZ,
            double[] prevX, double[] prevY, double[] prevZ,
            double[] velX, double[] velY, double[] velZ,
            double[] invMass, boolean[] isPinned, boolean[] nodeActive,
            int[] segNodeA, int[] segNodeB, double[] segRestLength,
            boolean[] segActive, double[] segRadius, double[] segLambda,
            int[] junctionNode1, int[] junctionNode2, int[] junctionNode3,
            int[] junctionSegA, int[] junctionSegB, double[] junctionRestAngle,
            double[] junctionLambda, boolean[] junctionActive) {
        ensureNodeCapacity(nodeCount);
        ensureSegmentCapacity(segmentCount);
        ensureJunctionCapacity(junctionCount);
        this.nodeCount = nodeCount;
        this.segmentCount = segmentCount;
        this.junctionCount = junctionCount;
        System.arraycopy(posX, 0, this.posX, 0, nodeCount);
        System.arraycopy(posY, 0, this.posY, 0, nodeCount);
        System.arraycopy(posZ, 0, this.posZ, 0, nodeCount);
        if (localX != null) System.arraycopy(localX, 0, this.localX, 0, nodeCount);
        if (localY != null) System.arraycopy(localY, 0, this.localY, 0, nodeCount);
        if (localZ != null) System.arraycopy(localZ, 0, this.localZ, 0, nodeCount);
        System.arraycopy(prevX, 0, this.prevX, 0, nodeCount);
        System.arraycopy(prevY, 0, this.prevY, 0, nodeCount);
        System.arraycopy(prevZ, 0, this.prevZ, 0, nodeCount);
        System.arraycopy(velX, 0, this.velX, 0, nodeCount);
        System.arraycopy(velY, 0, this.velY, 0, nodeCount);
        System.arraycopy(velZ, 0, this.velZ, 0, nodeCount);
        System.arraycopy(invMass, 0, this.invMass, 0, nodeCount);
        System.arraycopy(isPinned, 0, this.isPinned, 0, nodeCount);
        System.arraycopy(nodeActive, 0, this.nodeActive, 0, nodeCount);

        System.arraycopy(segNodeA, 0, this.segNodeA, 0, segmentCount);
        System.arraycopy(segNodeB, 0, this.segNodeB, 0, segmentCount);
        System.arraycopy(segRestLength, 0, this.segRestLength, 0, segmentCount);
        System.arraycopy(segActive, 0, this.segActive, 0, segmentCount);
        System.arraycopy(segRadius, 0, this.segRadius, 0, segmentCount);
        System.arraycopy(segLambda, 0, this.segLambda, 0, segmentCount);

        System.arraycopy(junctionNode1, 0, this.junctionNode1, 0, junctionCount);
        System.arraycopy(junctionNode2, 0, this.junctionNode2, 0, junctionCount);
        System.arraycopy(junctionNode3, 0, this.junctionNode3, 0, junctionCount);
        System.arraycopy(junctionSegA, 0, this.junctionSegA, 0, junctionCount);
        System.arraycopy(junctionSegB, 0, this.junctionSegB, 0, junctionCount);
        System.arraycopy(junctionRestAngle, 0, this.junctionRestAngle, 0, junctionCount);
        System.arraycopy(junctionLambda, 0, this.junctionLambda, 0, junctionCount);
        System.arraycopy(junctionActive, 0, this.junctionActive, 0, junctionCount);
        // Legacy positional restore has no material-frame state. Snapshot restore supplies it below.
        materialFrames.reset();
        Arrays.fill(junctionStiffness, null);
        Arrays.fill(junctionCompliance, 0);
        Arrays.fill(junctionRestNormal, 0);
        Arrays.fill(junctionLambda3D, 0);
        topologyRevision++;
    }

    /** Rigid world rotation about the origin, in radians, including previous state and directors.
     * Attachment-local coordinates remain in their authoring space.
     */
    public void rotateRigid(double x, double y, double z) {
        rigidQuaternion[0]=rigidQuaternion[1]=rigidQuaternion[2]=0;rigidQuaternion[3]=1;
        QuaternionRodMath.rotate(rigidQuaternion,0,x,y,z);
        QuaternionRodMath.matrix(rigidQuaternion,0,junctionScratch9);
        rotateVectors(posX,posY,posZ);rotateVectors(prevX,prevY,prevZ);rotateVectors(velX,velY,velZ);
        materialFrames.rotateWorld(x,y,z);
    }

    private void rotateVectors(double[] x,double[] y,double[] z) {
        for(int i=0;i<nodeCount;i++) {
            double vx=x[i],vy=y[i],vz=z[i];
            x[i]=junctionScratch9[0]*vx+junctionScratch9[1]*vy+junctionScratch9[2]*vz;
            y[i]=junctionScratch9[3]*vx+junctionScratch9[4]*vy+junctionScratch9[5]*vz;
            z[i]=junctionScratch9[6]*vx+junctionScratch9[7]*vy+junctionScratch9[8]*vz;
        }
    }

    public int addSegment(int nodeA, int nodeB, double radius) {
        ensureSegmentCapacity(segmentCount + 1);
        int id = segmentCount++;
        segNodeA[id] = nodeA;
        segNodeB[id] = nodeB;
        segRestLength[id] = distance(nodeA, nodeB);
        segRadius[id] = Math.max(1e-4, radius);
        segActive[id] = true;
        segLambda[id] = 0;
        topologyRevision++;
        return id;
    }

    public int addJunction(int segA, int segB) {
        return addJunction(segA, segB, null);
    }

    public int addJunction(int segA, int segB, StiffnessTensor stiffness) {
        int a1 = segNodeA[segA], a2 = segNodeB[segA];
        int b1 = segNodeA[segB], b2 = segNodeB[segB];

        int shared, n1, n3;
        if (a2 == b1) {
            shared = a2; n1 = a1; n3 = b2;
        } else if (a1 == b2) {
            shared = a1; n1 = a2; n3 = b1;
        } else if (a2 == b2) {
            shared = a2; n1 = a1; n3 = b1;
        } else if (a1 == b1) {
            shared = a1; n1 = a2; n3 = b2;
        } else {
            return NULL_INDEX; // Segments do not share a junction node
        }

        ensureJunctionCapacity(junctionCount + 1);
        int id = junctionCount++;
        junctionNode1[id] = n1;
        junctionNode2[id] = shared;
        junctionNode3[id] = n3;
        junctionSegA[id] = segA;
        junctionSegB[id] = segB;
        junctionRestAngle[id] = computeAngle(n1, shared, n3);
        junctionLambda[id] = 0;
        junctionActive[id] = true;

        // Compute rest normal for out-of-plane and torsion constraints
        double u1 = posX[n1] - posX[shared], u2 = posY[n1] - posY[shared], u3 = posZ[n1] - posZ[shared];
        double v1 = posX[n3] - posX[shared], v2 = posY[n3] - posY[shared], v3 = posZ[n3] - posZ[shared];
        double nx = u2 * v3 - u3 * v2;
        double ny = u3 * v1 - u1 * v3;
        double nz = u1 * v2 - u2 * v1;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-12) { nx /= nLen; ny /= nLen; nz /= nLen; }
        else { nx = 0; ny = 1; nz = 0; }
        junctionRestNormal[id * 3] = nx;
        junctionRestNormal[id * 3 + 1] = ny;
        junctionRestNormal[id * 3 + 2] = nz;

        junctionStiffness[id] = stiffness;
        if (stiffness != null) {
            stiffness.inverseInto(junctionScratch9);
            System.arraycopy(junctionScratch9, 0, junctionCompliance, id * 9, 9);
            materialFrames.addJunction(this, id);
        }
        return id;
    }

    public double distance(int nA, int nB) {
        double dx = posX[nB] - posX[nA];
        double dy = posY[nB] - posY[nA];
        double dz = posZ[nB] - posZ[nA];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private double computeAngle(int n1, int n2, int n3) {
        double u1 = posX[n1] - posX[n2], u2 = posY[n1] - posY[n2], u3 = posZ[n1] - posZ[n2];
        double v1 = posX[n3] - posX[n2], v2 = posY[n3] - posY[n2], v3 = posZ[n3] - posZ[n2];
        double uLen = Math.sqrt(u1 * u1 + u2 * u2 + u3 * u3);
        double vLen = Math.sqrt(v1 * v1 + v2 * v2 + v3 * v3);
        if (uLen < 1e-12 || vLen < 1e-12) return 0;
        double dot = (u1 * v1 + u2 * v2 + u3 * v3) / (uLen * vLen);
        dot = Math.max(-1.0, Math.min(1.0, dot));
        return Math.acos(dot);
    }

    public void addCollider(V2ContinuousCollider collider) {
        colliders.add(collider);
    }

    public boolean severSegment(int segmentIndex) {
        if (segmentIndex < 0 || segmentIndex >= segmentCount || !segActive[segmentIndex]) return false;
        segActive[segmentIndex] = false;

        // Deactivate associated junctions
        for (int j = 0; j < junctionCount; j++) {
            if (junctionActive[j] && (junctionSegA[j] == segmentIndex || junctionSegB[j] == segmentIndex)) {
                junctionActive[j] = false;
            }
        }
        topologyRevision++;
        return true;
    }

    /** Maximum substeps one direct step() call may schedule — matches V1 CORE_ROD_STEP (G1-CONTRACT §6). */
    public static final int MAX_SUBSTEPS = 4096;

    public void step(double dt) {
        if (dt <= 0 || !Double.isFinite(dt)) return;

        int steps = Math.max(1, (int) Math.ceil(dt * 60.0));
        if (steps > MAX_SUBSTEPS)
            throw new dev.archetype.vfx.core.CoreException("CORE_ROD_V2_STEP", "rod",
                    "Rod substep budget exceeded (dt=" + dt + " requires " + steps + " substeps, max " + MAX_SUBSTEPS + ")");
        double h = dt / steps;
        for (int s = 0; s < steps; s++) {
            substep(h);
        }
    }

    public void substep(double dt) {
        substepPredict(dt);
        resetLambdas();

        double invDt2 = 1.0 / (dt * dt);
        double stretchAlpha = stretchCompliance * invDt2;
        double bendAlpha = bendCompliance * invDt2;

        for (int iter = 0; iter < iterations; iter++) {
            solveConstraintsIteration(stretchAlpha, bendAlpha);
        }

        substepResolveCollisions(dt);
        substepUpdateVelocities(dt);
    }

    public void substepPredict(double dt) {
        materialFrames.predict(this, dt);
        simulationTime += dt;
        double dampFactor = Math.exp(-damping * dt);

        // 1. External forces & Semi-implicit Euler
        for (int i = 0; i < nodeCount; i++) {
            if (!nodeActive[i] || isPinned[i] || invMass[i] <= 0) continue;

            prevX[i] = posX[i];
            prevY[i] = posY[i];
            prevZ[i] = posZ[i];

            double ax = gravX;
            double ay = gravY;
            double az = gravZ;

            if (!forceFields.isEmpty()) {
                ForceFieldSampler.accelerationInto(forceFields,
                        posX[i] - fieldOriginX,
                        posY[i] - fieldOriginY,
                        posZ[i] - fieldOriginZ,
                        simulationTime, fieldScratch, noiseScratch, true);
                ax += fieldScratch[0];
                ay += fieldScratch[1];
                az += fieldScratch[2];
            }

            velX[i] = (velX[i] + ax * dt) * dampFactor;
            velY[i] = (velY[i] + ay * dt) * dampFactor;
            velZ[i] = (velZ[i] + az * dt) * dampFactor;

            posX[i] += velX[i] * dt;
            posY[i] += velY[i] * dt;
            posZ[i] += velZ[i] * dt;
        }

        // Check dynamic strain rupture
        if (tearStrain > 0.0) {
            checkAndApplyRupture();
        }
    }

    public void resetLambdas() {
        materialFrames.resetLambdas();
        Arrays.fill(segLambda, 0, segmentCount, 0.0);
        Arrays.fill(junctionLambda, 0, junctionCount, 0.0);
        if (junctionLambda3D != null) {
            Arrays.fill(junctionLambda3D, 0, junctionCount * 3, 0.0);
        }
    }

    public void solveConstraintsIteration(double stretchAlpha, double bendAlpha) {
        // Distance stretch constraints
        for (int s = 0; s < segmentCount; s++) {
            if (!segActive[s]) continue;
            int a = segNodeA[s], b = segNodeB[s];
            double rest = segRestLength[s];

            double dx = posX[b] - posX[a];
            double dy = posY[b] - posY[a];
            double dz = posZ[b] - posZ[a];
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-12) continue;

            double wA = invMass[a], wB = invMass[b];
            double wSum = wA + wB;
            if (wSum <= 0) continue;

            double cVal = len - rest;
            double dLambda = (-cVal - stretchAlpha * segLambda[s]) / (wSum + stretchAlpha);
            segLambda[s] += dLambda;

            double scale = dLambda / len;
            posX[a] -= wA * dx * scale;
            posY[a] -= wA * dy * scale;
            posZ[a] -= wA * dz * scale;

            posX[b] += wB * dx * scale;
            posY[b] += wB * dy * scale;
            posZ[b] += wB * dz * scale;
        }

        // Junction bend constraints
        if (junctionCount > 0) {
            for (int j = 0; j < junctionCount; j++) {
                if (!junctionActive[j]) continue;
                if (junctionStiffness[j] != null || bendCompliance < 1000.0) {
                    solveJunctionBend(j, bendAlpha);
                }
            }
        }
        materialFrames.solveDirectors(this);
    }

    public void substepResolveCollisions(double dt) {
        if (!colliders.isEmpty()) {
            resolveCollisions(dt);
        }
    }

    public void substepUpdateVelocities(double dt) {
        materialFrames.finish(this, dt);
        double invDt = 1.0 / dt;
        for (int i = 0; i < nodeCount; i++) {
            if (!nodeActive[i] || isPinned[i] || invMass[i] <= 0) continue;

            velX[i] = (posX[i] - prevX[i]) * invDt;
            velY[i] = (posY[i] - prevY[i]) * invDt;
            velZ[i] = (posZ[i] - prevZ[i]) * invDt;
        }
    }

    private void solveJunctionBend(int jIdx, double alpha) {
        if (junctionStiffness[jIdx] != null) {
            materialFrames.solveJunction(this, jIdx);
            return;
        }
        int n1 = junctionNode1[jIdx];
        int n2 = junctionNode2[jIdx];
        int n3 = junctionNode3[jIdx];

        double u1 = posX[n1] - posX[n2], u2 = posY[n1] - posY[n2], u3 = posZ[n1] - posZ[n2];
        double v1 = posX[n3] - posX[n2], v2 = posY[n3] - posY[n2], v3 = posZ[n3] - posZ[n2];

        double uLen = Math.sqrt(u1 * u1 + u2 * u2 + u3 * u3);
        double vLen = Math.sqrt(v1 * v1 + v2 * v2 + v3 * v3);
        if (uLen < 1e-12 || vLen < 1e-12) return;

        double dot = (u1 * v1 + u2 * v2 + u3 * v3) / (uLen * vLen);
        dot = Math.max(-1.0, Math.min(1.0, dot));
        double angle = Math.acos(dot);
        double rest = junctionRestAngle[jIdx];
        double cVal = angle - rest;

        // Cross product u x v
        double wx = u2 * v3 - u3 * v2;
        double wy = u3 * v1 - u1 * v3;
        double wz = u1 * v2 - u2 * v1;
        double wLen = Math.sqrt(wx * wx + wy * wy + wz * wz);

        if (junctionStiffness[jIdx] == null) {
            if (wLen < 1e-12) return;
            double mx = wx / wLen, my = wy / wLen, mz = wz / wLen;

            // Gradients
            double uLen2 = uLen * uLen;
            double vLen2 = vLen * vLen;

            double g1x = (u2 * mz - u3 * my) / uLen2;
            double g1y = (u3 * mx - u1 * mz) / uLen2;
            double g1z = (u1 * my - u2 * mx) / uLen2;

            double g3x = -(v2 * mz - v3 * my) / vLen2;
            double g3y = -(v3 * mx - v1 * mz) / vLen2;
            double g3z = -(v1 * my - v2 * mx) / vLen2;

            double g2x = -g1x - g3x;
            double g2y = -g1y - g3y;
            double g2z = -g1z - g3z;

            double w1 = invMass[n1], w2 = invMass[n2], w3 = invMass[n3];
            double denom = w1 * (g1x * g1x + g1y * g1y + g1z * g1z)
                    + w2 * (g2x * g2x + g2y * g2y + g2z * g2z)
                    + w3 * (g3x * g3x + g3y * g3y + g3z * g3z);

            if (denom <= 1e-12) return;

            double dLambda = (-cVal - alpha * junctionLambda[jIdx]) / (denom + alpha);
            junctionLambda[jIdx] += dLambda;

            if (!isPinned[n1]) {
                posX[n1] += w1 * g1x * dLambda; posY[n1] += w1 * g1y * dLambda; posZ[n1] += w1 * g1z * dLambda;
            }
            if (!isPinned[n2]) {
                posX[n2] += w2 * g2x * dLambda; posY[n2] += w2 * g2y * dLambda; posZ[n2] += w2 * g2z * dLambda;
            }
            if (!isPinned[n3]) {
                posX[n3] += w3 * g3x * dLambda; posY[n3] += w3 * g3y * dLambda; posZ[n3] += w3 * g3z * dLambda;
            }
            return;
        }

    }

    public boolean isNodeAttached(int nodeIndex) {
        if (nodeIndex < 0 || nodeIndex >= nodeCount || !nodeActive[nodeIndex]) return false;
        if (isPinned[nodeIndex]) return true;
        for (int s = 0; s < segmentCount; s++) {
            if (segActive[s] && (segNodeA[s] == nodeIndex || segNodeB[s] == nodeIndex)) {
                return true;
            }
        }
        return false;
    }

    private void resolveCollisions(double dt) {
        for (int c = 0; c < colliders.size(); c++) {
            V2ContinuousCollider collider = colliders.get(c);
            // 1. Node vs collider
            for (int i = 0; i < nodeCount; i++) {
                if (!nodeActive[i] || isPinned[i] || invMass[i] <= 0) continue;

                double px = posX[i], py = posY[i], pz = posZ[i];
                double cx = collider.x0, cy = collider.y0, cz = collider.z0;

                if (collider.type == V2ContinuousCollider.Type.CAPSULE || collider.type == V2ContinuousCollider.Type.MOVING_CAPSULE) {
                    double segX = collider.x1 - collider.x0, segY = collider.y1 - collider.y0, segZ = collider.z1 - collider.z0;
                    double segLen2 = segX * segX + segY * segY + segZ * segZ;
                    if (segLen2 > 1e-12) {
                        double t = ((px - collider.x0) * segX + (py - collider.y0) * segY + (pz - collider.z0) * segZ) / segLen2;
                        t = Math.max(0.0, Math.min(1.0, t));
                        cx = collider.x0 + t * segX;
                        cy = collider.y0 + t * segY;
                        cz = collider.z0 + t * segZ;
                    }
                }

                double dx = px - cx, dy = py - cy, dz = pz - cz;
                double dist2 = dx * dx + dy * dy + dz * dz;
                if (dist2 < collider.radius * collider.radius) {
                    double dist = Math.sqrt(dist2);
                    double nx = dist > 1e-12 ? dx / dist : 0;
                    double ny = dist > 1e-12 ? dy / dist : 1;
                    double nz = dist > 1e-12 ? dz / dist : 0;
                    double delta = collider.radius - dist;

                    posX[i] += nx * delta;
                    posY[i] += ny * delta;
                    posZ[i] += nz * delta;
                }
            }

            // 2. Segment vs collider (handles sphere or capsule penetrating between nodes)
            for (int s = 0; s < segmentCount; s++) {
                if (!segActive[s]) continue;
                int a = segNodeA[s], b = segNodeB[s];
                double rCombined = collider.radius + segRadius[s];
                double ax = posX[a], ay = posY[a], az = posZ[a];
                double bx = posX[b], by = posY[b], bz = posZ[b];
                double segX = bx - ax, segY = by - ay, segZ = bz - az;
                double segLen2 = segX * segX + segY * segY + segZ * segZ;
                if (segLen2 < 1e-12) continue;

                double cx = collider.x0, cy = collider.y0, cz = collider.z0;
                if (collider.type == V2ContinuousCollider.Type.CAPSULE || collider.type == V2ContinuousCollider.Type.MOVING_CAPSULE) {
                    double midX = (ax + bx) * 0.5, midY = (ay + by) * 0.5, midZ = (az + bz) * 0.5;
                    double capX = collider.x1 - collider.x0, capY = collider.y1 - collider.y0, capZ = collider.z1 - collider.z0;
                    double capLen2 = capX * capX + capY * capY + capZ * capZ;
                    if (capLen2 > 1e-12) {
                        double tc = ((midX - collider.x0) * capX + (midY - collider.y0) * capY + (midZ - collider.z0) * capZ) / capLen2;
                        tc = Math.max(0.0, Math.min(1.0, tc));
                        cx = collider.x0 + tc * capX;
                        cy = collider.y0 + tc * capY;
                        cz = collider.z0 + tc * capZ;
                    }
                }

                double t = ((cx - ax) * segX + (cy - ay) * segY + (cz - az) * segZ) / segLen2;
                t = Math.max(0.0, Math.min(1.0, t));
                double px = ax + t * segX, py = ay + t * segY, pz = az + t * segZ;

                double dx = px - cx, dy = py - cy, dz = pz - cz;
                double dist2 = dx * dx + dy * dy + dz * dz;
                if (dist2 < rCombined * rCombined) {
                    double dist = Math.sqrt(dist2);
                    double nx, ny, nz;
                    double segLen = Math.sqrt(segLen2);
                    double uSegX = segX / segLen, uSegY = segY / segLen, uSegZ = segZ / segLen;
                    if (dist > 1e-12) {
                        nx = dx / dist; ny = dy / dist; nz = dz / dist;
                        double dotSeg = nx * uSegX + ny * uSegY + nz * uSegZ;
                        nx -= dotSeg * uSegX;
                        ny -= dotSeg * uSegY;
                        nz -= dotSeg * uSegZ;
                        double pLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
                        if (pLen > 1e-12) {
                            nx /= pLen; ny /= pLen; nz /= pLen;
                        } else {
                            if (Math.abs(uSegY) < 0.9) {
                                nx = 0; ny = 1; nz = 0;
                            } else {
                                nx = 1; ny = 0; nz = 0;
                            }
                        }
                    } else {
                        if (collider.type == V2ContinuousCollider.Type.CAPSULE || collider.type == V2ContinuousCollider.Type.MOVING_CAPSULE) {
                            double capX = collider.x1 - collider.x0, capY = collider.y1 - collider.y0, capZ = collider.z1 - collider.z0;
                            double cnx = capY * uSegZ - capZ * uSegY;
                            double cny = capZ * uSegX - capX * uSegZ;
                            double cnz = capX * uSegY - capY * uSegX;
                            double cLen = Math.sqrt(cnx * cnx + cny * cny + cnz * cnz);
                            if (cLen > 1e-12) {
                                nx = cnx / cLen; ny = cny / cLen; nz = cnz / cLen;
                            } else {
                                if (Math.abs(uSegY) < 0.9) {
                                    nx = 0; ny = 1; nz = 0;
                                } else {
                                    nx = 1; ny = 0; nz = 0;
                                }
                            }
                        } else {
                            if (Math.abs(uSegY) < 0.9) {
                                nx = 0; ny = 1; nz = 0;
                            } else {
                                nx = 1; ny = 0; nz = 0;
                            }
                        }
                    }
                    double delta = rCombined - dist;
                    double wA = isPinned[a] ? 0 : invMass[a];
                    double wB = isPinned[b] ? 0 : invMass[b];
                    double wSum = (1.0 - t) * wA + t * wB;
                    if (wSum > 1e-12) {
                        double disp = delta / wSum;
                        if (wA > 0) {
                            posX[a] += nx * (1.0 - t) * wA * disp;
                            posY[a] += ny * (1.0 - t) * wA * disp;
                            posZ[a] += nz * (1.0 - t) * wA * disp;
                        }
                        if (wB > 0) {
                            posX[b] += nx * t * wB * disp;
                            posY[b] += ny * t * wB * disp;
                            posZ[b] += nz * t * wB * disp;
                        }
                    }
                }
            }
        }
    }

    private void checkAndApplyRupture() {
        for (int s = 0; s < segmentCount; s++) {
            if (!segActive[s]) continue;
            int a = segNodeA[s], b = segNodeB[s];
            double rest = segRestLength[s];
            double cur = distance(a, b);
            double strain = (cur - rest) / rest;
            if (strain > tearStrain) {
                severSegment(s);
            }
        }
    }

    /**
     * Slices any rod segment that intersects the swept blade path.
     */
    public int cut(SweptBladeCutter blade) {
        int severed = 0;
        double minX = Math.min(Math.min(blade.basePrevX, blade.tipPrevX), Math.min(blade.baseCurrX, blade.tipCurrX)) - 0.1;
        double maxX = Math.max(Math.max(blade.basePrevX, blade.tipPrevX), Math.max(blade.baseCurrX, blade.tipCurrX)) + 0.1;
        double minY = Math.min(Math.min(blade.basePrevY, blade.tipPrevY), Math.min(blade.baseCurrY, blade.tipCurrY)) - 0.1;
        double maxY = Math.max(Math.max(blade.basePrevY, blade.tipPrevY), Math.max(blade.baseCurrY, blade.tipCurrY)) + 0.1;
        double minZ = Math.min(Math.min(blade.basePrevZ, blade.tipPrevZ), Math.min(blade.baseCurrZ, blade.tipCurrZ)) - 0.1;
        double maxZ = Math.max(Math.max(blade.basePrevZ, blade.tipPrevZ), Math.max(blade.baseCurrZ, blade.tipCurrZ)) + 0.1;

        double u1x = blade.tipPrevX - blade.basePrevX, u1y = blade.tipPrevY - blade.basePrevY, u1z = blade.tipPrevZ - blade.basePrevZ;
        double v1x = blade.tipCurrX - blade.basePrevX, v1y = blade.tipCurrY - blade.basePrevY, v1z = blade.tipCurrZ - blade.basePrevZ;
        double nx = u1y * v1z - u1z * v1y, ny = u1z * v1x - u1x * v1z, nz = u1x * v1y - u1y * v1x;
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen < 1e-6) {
            double w2x = blade.baseCurrX - blade.basePrevX, w2y = blade.baseCurrY - blade.basePrevY, w2z = blade.baseCurrZ - blade.basePrevZ;
            nx = v1y * w2z - v1z * w2y; ny = v1z * w2x - v1x * w2z; nz = v1x * w2y - v1y * w2x;
            nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        }
        if (nLen < 1e-6) return 0;
        nx /= nLen; ny /= nLen; nz /= nLen;

        for (int s = 0; s < segmentCount; s++) {
            if (!segActive[s]) continue;
            int a = segNodeA[s], b = segNodeB[s];

            // AABB check
            double sMinX = Math.min(posX[a], posX[b]), sMaxX = Math.max(posX[a], posX[b]);
            double sMinY = Math.min(posY[a], posY[b]), sMaxY = Math.max(posY[a], posY[b]);
            double sMinZ = Math.min(posZ[a], posZ[b]), sMaxZ = Math.max(posZ[a], posZ[b]);
            if (sMaxX < minX || sMinX > maxX || sMaxY < minY || sMinY > maxY || sMaxZ < minZ || sMinZ > maxZ) {
                continue;
            }

            // Plane intersection check
            double da = (posX[a] - blade.baseCurrX) * nx + (posY[a] - blade.baseCurrY) * ny + (posZ[a] - blade.baseCurrZ) * nz;
            double db = (posX[b] - blade.baseCurrX) * nx + (posY[b] - blade.baseCurrY) * ny + (posZ[b] - blade.baseCurrZ) * nz;
            if ((da >= 0 && db < 0) || (da < 0 && db >= 0)) {
                severSegment(s);
                severed++;
            }
        }
        return severed;
    }
}
