package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.AnalyticalCollider;
import dev.archetype.vfx.core.RodSpec;
import dev.archetype.vfx.core.SpatialRiftSolver;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.physics.BranchingRodMaterialFrames;
import dev.archetype.vfx.core.StiffnessTensor;
import dev.archetype.vfx.core.v2.render.DynamicTubeRenderBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * High-Level V2 Rod & Cable Runtime Instance.
 * Encapsulates positional XPBD branching topology, junction bending,
 * continuous collisions, real-time blade cutters, and reusable native tube buffers.
 * Tensor junctions own quaternion material directors; snapshots preserve their angular state.
 * Adapters upload mesh data to the GPU.
 */
public final class V2RodInstance {
    public final BranchingCosseratRod rod;
    public final DynamicTubeRenderBuffer renderBuffer;
    private final double[] restBasis = new double[9];

    public V2RodInstance(int initialNodes, int initialSegments, int radialSegments) {
        this.rod = new BranchingCosseratRod(initialNodes, initialSegments);
        this.renderBuffer = new DynamicTubeRenderBuffer(initialSegments, radialSegments);
    }

    /**
     * Initializes rod topology and physics from a declarative RodSpec specification.
     */
    public void initFromSpec(RodSpec spec) {
        if (spec.cosserat() != null || spec.twistCompliance() != 0 || spec.restTwist() != 0
                || spec.torque() != 0 || spec.angularInertia() != 1)
            throw new IllegalArgumentException("V2 RodSpec does not map torque/rest twist/stretch-shear tensors; programmatic tensor junctions use materialFrames");
        if (spec.branchDepth() > 1) {
            initTree(spec.branchDepth(), spec.branchFactor(), spec.length() / spec.branchDepth(), spec.mass(), spec.radius(), spec.pin());
        } else {
            initChain(spec.nodes(), spec.length(), spec.mass(), spec.radius(), spec.pin());
        }
        rod.stretchCompliance = spec.stretchCompliance();
        rod.bendCompliance = spec.bendCompliance();
        rod.damping = spec.damping();
        rod.gravX = spec.acceleration().x();
        rod.gravY = spec.acceleration().y();
        rod.gravZ = spec.acceleration().z();
        rod.iterations = spec.iterations();
        // Authored tear_strain is a stretch ratio (length/rest, 0 disables);
        // the V2 rod solver consumes relative strain. Convert once here — G1-CONTRACT §1.
        rod.tearStrain = (spec.softBody().tearing() && spec.softBody().tearStrain() > 0)
                ? spec.softBody().tearStrain() - 1.0 : 0.0;
        spec.restBasisInto(restBasis);
        for(int n=0;n<rod.nodeCount;n++) {
            double x=rod.localX[n],y=rod.localY[n],z=rod.localZ[n];
            rod.posX[n]=rod.prevX[n]=restBasis[0]*x+restBasis[3]*y+restBasis[6]*z;
            rod.posY[n]=rod.prevY[n]=restBasis[1]*x+restBasis[4]*y+restBasis[7]*z;
            rod.posZ[n]=rod.prevZ[n]=restBasis[2]*x+restBasis[5]*y+restBasis[8]*z;
        }
        renderBuffer.update(rod);
        rod.setForceFields(spec.forceFields());
        rod.colliders.clear();
        for (var c : spec.colliders()) {
            if (c.type() == AnalyticalCollider.Type.PLANE) {
                addCollider(V2ContinuousCollider.plane(c.point().x(), c.point().y(), c.point().z(), c.normalOrEnd().x(), c.normalOrEnd().y(), c.normalOrEnd().z(), c.friction(), c.restitution()));
            } else if (c.type() == AnalyticalCollider.Type.SPHERE) {
                addCollider(V2ContinuousCollider.sphere(c.point().x(), c.point().y(), c.point().z(), c.radius(), c.friction(), c.restitution()));
            } else if (c.type() == AnalyticalCollider.Type.CAPSULE) {
                addCollider(V2ContinuousCollider.capsule(c.point().x(), c.point().y(), c.point().z(), c.normalOrEnd().x(), c.normalOrEnd().y(), c.normalOrEnd().z(), c.radius(), c.friction(), c.restitution()));
            }
        }
    }

    /**
     * Initializes a linear hanging chain of nodes.
     */
    public void initChain(int nodes, double totalLength, double totalMass, double radius, boolean pinRoot) {
        if (nodes < 2 || nodes > 256) throw new IllegalArgumentException("2..256 chain nodes required");
        rod.reset();
        double dy = totalLength / (nodes - 1);
        double massPerNode = totalMass / nodes;

        int prevNode = rod.addNode(0, 0, 0, massPerNode, pinRoot);
        int prevSeg = BranchingCosseratRod.NULL_INDEX;

        for (int i = 1; i < nodes; i++) {
            int currNode = rod.addNode(0, -i * dy, 0, massPerNode, false);
            int currSeg = rod.addSegment(prevNode, currNode, radius);

            if (prevSeg != BranchingCosseratRod.NULL_INDEX) {
                rod.addJunction(prevSeg, currSeg);
            }

            prevNode = currNode;
            prevSeg = currSeg;
        }

        renderBuffer.update(rod);
    }

    /**
     * Initializes a branching tree / lightning fork structure.
     */
    public void initTree(int depth, int branchFactor, double branchLength, double totalMass, double radius, boolean pinRoot) {
        int totalNodes = RodSpec.treeNodeCount(depth, branchFactor);
        rod.reset();
        double massPerNode = totalMass / totalNodes;
        int rootNode = rod.addNode(0, 0, 0, massPerNode, pinRoot);
        int baseNode = rod.addNode(0, -branchLength, 0, massPerNode, false);
        int trunkSeg = rod.addSegment(rootNode, baseNode, radius * 1.5);

        buildBranchRecursive(baseNode, trunkSeg, depth, branchFactor, branchLength * 0.8, massPerNode, radius, 0.0, -1.0, 0.0);
        renderBuffer.update(rod);
    }

    private void buildBranchRecursive(int parentNode, int parentSeg, int currentDepth, int branchFactor,
                                       double len, double mass, double rad,
                                       double dirX, double dirY, double dirZ) {
        if (currentDepth <= 0) return;

        double dLen = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (dLen < 1e-9) { dirY = -1.0; dLen = 1.0; }
        double ndx = dirX / dLen, ndy = dirY / dLen, ndz = dirZ / dLen;

        // Construct orthonormal basis (u, v) perpendicular to nd
        double ux, uy, uz;
        if (Math.abs(ndy) < 0.9) {
            ux = ndz; uy = 0; uz = -ndx;
        } else {
            ux = 0; uy = ndz; uz = -ndy;
        }
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;

        double vx = ndy * uz - ndz * uy;
        double vy = ndz * ux - ndx * uz;
        double vz = ndx * uy - ndy * ux;

        for (int b = 0; b < branchFactor; b++) {
            double phi;
            double theta;
            if (branchFactor == 1) {
                phi = currentDepth * 2.399963229728653; // golden angle
                theta = 0.28;
            } else {
                phi = (2.0 * Math.PI * b) / branchFactor + currentDepth * 1.61803398875;
                theta = 0.42 + 0.08 * Math.sin(currentDepth * 1.7 + b * 2.3);
            }

            double sinT = Math.sin(theta);
            double cosT = Math.cos(theta);
            double cosP = Math.cos(phi);
            double sinP = Math.sin(phi);

            double latX = ux * cosP + vx * sinP;
            double latY = uy * cosP + vy * sinP;
            double latZ = uz * cosP + vz * sinP;

            double childDirX = ndx * cosT + latX * sinT;
            double childDirY = ndy * cosT + latY * sinT;
            double childDirZ = ndz * cosT + latZ * sinT;

            // Lateral jagged zigzag jitter for electric lightning tendril look
            double jitterPhase = currentDepth * 7.13 + b * 13.37;
            double jitterAmt = len * 0.15;
            double jitterU = Math.sin(jitterPhase) * jitterAmt;
            double jitterV = Math.cos(jitterPhase * 1.31) * jitterAmt;

            double px = rod.posX[parentNode] + childDirX * len + ux * jitterU + vx * jitterV;
            double py = rod.posY[parentNode] + childDirY * len + uy * jitterU + vy * jitterV;
            double pz = rod.posZ[parentNode] + childDirZ * len + uz * jitterU + vz * jitterV;

            int childNode = rod.addNode(px, py, pz, mass, false);
            int childSeg = rod.addSegment(parentNode, childNode, rad);

            if (parentSeg != BranchingCosseratRod.NULL_INDEX) {
                rod.addJunction(parentSeg, childSeg);
            }

            buildBranchRecursive(childNode, childSeg, currentDepth - 1, branchFactor, len * 0.75, mass, rad * 0.8, childDirX, childDirY, childDirZ);
        }
    }

    public void addCollider(V2ContinuousCollider collider) {
        rod.addCollider(collider);
    }

    private final SweptBladeCutter riftBladeCutter = new SweptBladeCutter(0, 0, 0, 0, 0, 0);

    public int slice(SweptBladeCutter blade) {
        return rod.cut(blade);
    }

    /**
     * Slices rod segments along the opening aperture of a spatial rift.
     * Sweeps blade segments between adjacent sample points on the rift ribbon mesh.
     * Zero steady-state heap allocations.
     *
     * @param rift Active spatial rift solver
     * @return Number of severed rod segments
     */
    public int sliceWithRift(SpatialRiftSolver rift) {
        if (rift == null || rift.sampleCount() < 2 || rift.currentOpeningRatio() <= 1e-4) {
            return 0;
        }
        double[] pos = rift.aperturePositions();
        int sampleCount = rift.sampleCount();
        int cuts = 0;
        for (int i = 0; i < sampleCount - 1; i++) {
            int vTop0 = (i * 2) * 3;
            int vBot0 = (i * 2 + 1) * 3;
            int vTop1 = ((i + 1) * 2) * 3;
            int vBot1 = ((i + 1) * 2 + 1) * 3;
            riftBladeCutter.setBlade(
                    pos[vBot0], pos[vBot0 + 1], pos[vBot0 + 2],
                    pos[vTop0], pos[vTop0 + 1], pos[vTop0 + 2]
            );
            riftBladeCutter.updateBlade(
                    pos[vBot1], pos[vBot1 + 1], pos[vBot1 + 2],
                    pos[vTop1], pos[vTop1 + 1], pos[vTop1 + 2]
            );
            cuts += slice(riftBladeCutter);
        }
        return cuts;
    }


    public boolean sever(int segmentIndex) {
        return rod.severSegment(segmentIndex);
    }

    public void updateRenderBuffer() {
        renderBuffer.update(rod);
    }

    public void solve(double dt) {
        rod.step(dt);
    }

    public void publish() {
        updateRenderBuffer();
    }

    public void step(double dt) {
        solve(dt);
        publish();
    }

    public double minX() { return renderBuffer.minX(); }
    public double minY() { return renderBuffer.minY(); }
    public double minZ() { return renderBuffer.minZ(); }
    public double maxX() { return renderBuffer.maxX(); }
    public double maxY() { return renderBuffer.maxY(); }
    public double maxZ() { return renderBuffer.maxZ(); }
    public long poseRevision() { return renderBuffer.poseRevision(); }
    public long topologyRevision() { return renderBuffer.topologyRevision(); }

    public FloatBuffer getVertexBuffer() {
        return renderBuffer.getVertexBuffer();
    }

    public IntBuffer getIndexBuffer() {
        return renderBuffer.getIndexBuffer();
    }

    public int getIndexCount() {
        return renderBuffer.getIndexCount();
    }

    public int getActiveVertexCount() {
        return renderBuffer.activeVertexCount;
    }

    public int getActiveTriangleCount() {
        return renderBuffer.activeTriangleCount;
    }

    public int copyUnindexedVertices(float[] destination) {
        return renderBuffer.copyUnindexedVertices(destination);
    }

    public static final class Snapshot {
        public final int nodeCount, segmentCount, junctionCount;
        public final double simulationTime;
        public final double fieldOriginX, fieldOriginY, fieldOriginZ;
        public final double[] posX, posY, posZ;
        public final double[] localX, localY, localZ;
        public final double[] prevX, prevY, prevZ;
        public final double[] velX, velY, velZ;
        public final double[] invMass;
        public final boolean[] isPinned, nodeActive;

        public final int[] segNodeA, segNodeB;
        public final double[] segRestLength;
        public final boolean[] segActive;
        public final double[] segRadius;
        public final double[] segLambda;

        public final int[] junctionNode1, junctionNode2, junctionNode3;
        public final int[] junctionSegA, junctionSegB;
        public final double[] junctionRestAngle;
        public final double[] junctionLambda;
        public final boolean[] junctionActive;
        public final StiffnessTensor[] junctionStiffness;
        public final double[] junctionCompliance, junctionRestNormal, junctionLambda3D;
        public final BranchingRodMaterialFrames.State materialState;
        public final boolean hasSeed;
        public final double seedRightX, seedRightY, seedRightZ;

        public Snapshot(BranchingCosseratRod rod) {
            this(rod, null);
        }

        public Snapshot(BranchingCosseratRod rod, DynamicTubeRenderBuffer tubeBuffer) {
            this.nodeCount = rod.nodeCount;
            this.segmentCount = rod.segmentCount;
            this.junctionCount = rod.junctionCount;
            this.simulationTime = rod.simulationTime;
            fieldOriginX=rod.fieldOriginX;fieldOriginY=rod.fieldOriginY;fieldOriginZ=rod.fieldOriginZ;

            if (tubeBuffer != null && tubeBuffer.hasSeedRight()) {
                this.hasSeed = true;
                double[] sRight = new double[3];
                tubeBuffer.getSeedRight(sRight);
                this.seedRightX = sRight[0];
                this.seedRightY = sRight[1];
                this.seedRightZ = sRight[2];
            } else {
                this.hasSeed = false;
                this.seedRightX = 0;
                this.seedRightY = 0;
                this.seedRightZ = 0;
            }

            this.posX = java.util.Arrays.copyOf(rod.posX, nodeCount);
            this.posY = java.util.Arrays.copyOf(rod.posY, nodeCount);
            this.posZ = java.util.Arrays.copyOf(rod.posZ, nodeCount);
            this.localX = java.util.Arrays.copyOf(rod.localX, nodeCount);
            this.localY = java.util.Arrays.copyOf(rod.localY, nodeCount);
            this.localZ = java.util.Arrays.copyOf(rod.localZ, nodeCount);
            this.prevX = java.util.Arrays.copyOf(rod.prevX, nodeCount);
            this.prevY = java.util.Arrays.copyOf(rod.prevY, nodeCount);
            this.prevZ = java.util.Arrays.copyOf(rod.prevZ, nodeCount);
            this.velX = java.util.Arrays.copyOf(rod.velX, nodeCount);
            this.velY = java.util.Arrays.copyOf(rod.velY, nodeCount);
            this.velZ = java.util.Arrays.copyOf(rod.velZ, nodeCount);
            this.invMass = java.util.Arrays.copyOf(rod.invMass, nodeCount);
            this.isPinned = java.util.Arrays.copyOf(rod.isPinned, nodeCount);
            this.nodeActive = java.util.Arrays.copyOf(rod.nodeActive, nodeCount);

            this.segNodeA = java.util.Arrays.copyOf(rod.segNodeA, segmentCount);
            this.segNodeB = java.util.Arrays.copyOf(rod.segNodeB, segmentCount);
            this.segRestLength = java.util.Arrays.copyOf(rod.segRestLength, segmentCount);
            this.segActive = java.util.Arrays.copyOf(rod.segActive, segmentCount);
            this.segRadius = java.util.Arrays.copyOf(rod.segRadius, segmentCount);
            this.segLambda = java.util.Arrays.copyOf(rod.segLambda, segmentCount);

            this.junctionNode1 = java.util.Arrays.copyOf(rod.junctionNode1, junctionCount);
            this.junctionNode2 = java.util.Arrays.copyOf(rod.junctionNode2, junctionCount);
            this.junctionNode3 = java.util.Arrays.copyOf(rod.junctionNode3, junctionCount);
            this.junctionSegA = java.util.Arrays.copyOf(rod.junctionSegA, junctionCount);
            this.junctionSegB = java.util.Arrays.copyOf(rod.junctionSegB, junctionCount);
            this.junctionRestAngle = java.util.Arrays.copyOf(rod.junctionRestAngle, junctionCount);
            this.junctionLambda = java.util.Arrays.copyOf(rod.junctionLambda, junctionCount);
            this.junctionActive = java.util.Arrays.copyOf(rod.junctionActive, junctionCount);
            materialState=rod.materialFrames.save(segmentCount,junctionCount);
            // Scalar rods do not pay for unused tensor/director checkpoint arrays.
            junctionStiffness=materialState==null?null:java.util.Arrays.copyOf(rod.junctionStiffness,junctionCount);
            junctionCompliance=materialState==null?null:java.util.Arrays.copyOf(rod.junctionCompliance,junctionCount*9);
            junctionRestNormal=materialState==null?null:java.util.Arrays.copyOf(rod.junctionRestNormal,junctionCount*3);
            junctionLambda3D=materialState==null?null:java.util.Arrays.copyOf(rod.junctionLambda3D,junctionCount*3);
        }

        public Snapshot(
                int nodeCount, int segmentCount, int junctionCount, double simulationTime,
                double fieldOriginX, double fieldOriginY, double fieldOriginZ,
                boolean hasSeed, double seedRightX, double seedRightY, double seedRightZ,
                double[] posX, double[] posY, double[] posZ,
                double[] localX, double[] localY, double[] localZ,
                double[] prevX, double[] prevY, double[] prevZ,
                double[] velX, double[] velY, double[] velZ,
                double[] invMass, boolean[] isPinned, boolean[] nodeActive,
                int[] segNodeA, int[] segNodeB, double[] segRestLength,
                boolean[] segActive, double[] segRadius, double[] segLambda,
                int[] junctionNode1, int[] junctionNode2, int[] junctionNode3,
                int[] junctionSegA, int[] junctionSegB, double[] junctionRestAngle,
                double[] junctionLambda, boolean[] junctionActive,
                BranchingRodMaterialFrames.State materialState,
                StiffnessTensor[] junctionStiffness, double[] junctionCompliance,
                double[] junctionRestNormal, double[] junctionLambda3D) {
            this.nodeCount = nodeCount;
            this.segmentCount = segmentCount;
            this.junctionCount = junctionCount;
            this.simulationTime = simulationTime;
            this.fieldOriginX = fieldOriginX; this.fieldOriginY = fieldOriginY; this.fieldOriginZ = fieldOriginZ;
            this.hasSeed = hasSeed;
            this.seedRightX = seedRightX; this.seedRightY = seedRightY; this.seedRightZ = seedRightZ;
            this.posX = posX; this.posY = posY; this.posZ = posZ;
            this.localX = localX; this.localY = localY; this.localZ = localZ;
            this.prevX = prevX; this.prevY = prevY; this.prevZ = prevZ;
            this.velX = velX; this.velY = velY; this.velZ = velZ;
            this.invMass = invMass; this.isPinned = isPinned; this.nodeActive = nodeActive;
            this.segNodeA = segNodeA; this.segNodeB = segNodeB; this.segRestLength = segRestLength;
            this.segActive = segActive; this.segRadius = segRadius; this.segLambda = segLambda;
            this.junctionNode1 = junctionNode1; this.junctionNode2 = junctionNode2; this.junctionNode3 = junctionNode3;
            this.junctionSegA = junctionSegA; this.junctionSegB = junctionSegB; this.junctionRestAngle = junctionRestAngle;
            this.junctionLambda = junctionLambda; this.junctionActive = junctionActive;
            this.materialState = materialState;
            this.junctionStiffness = junctionStiffness;
            this.junctionCompliance = junctionCompliance;
            this.junctionRestNormal = junctionRestNormal;
            this.junctionLambda3D = junctionLambda3D;
        }

        public long estimatedBytes() {
            return (nodeCount * (13L * 8 + 2) +
                    segmentCount * (2L * 4 + 3L * 8 + 1) +
                    junctionCount * (5L * 4 + 2L * 8 + 1) + 96 +
                    (materialState==null?0:junctionCount*128L+materialState.estimatedBytes()));
        }
    }

    public Snapshot saveSnapshot() {
        return new Snapshot(rod, renderBuffer);
    }

    public void restoreSnapshot(Snapshot s) {
        rod.restoreState(
            s.nodeCount, s.segmentCount, s.junctionCount,
            s.posX, s.posY, s.posZ,
            s.localX, s.localY, s.localZ,
            s.prevX, s.prevY, s.prevZ,
            s.velX, s.velY, s.velZ,
            s.invMass, s.isPinned, s.nodeActive,
            s.segNodeA, s.segNodeB, s.segRestLength,
            s.segActive, s.segRadius, s.segLambda,
            s.junctionNode1, s.junctionNode2, s.junctionNode3,
            s.junctionSegA, s.junctionSegB, s.junctionRestAngle,
            s.junctionLambda, s.junctionActive
        );
        if(s.materialState!=null) {
            System.arraycopy(s.junctionStiffness,0,rod.junctionStiffness,0,s.junctionCount);
            System.arraycopy(s.junctionCompliance,0,rod.junctionCompliance,0,s.junctionCount*9);
            System.arraycopy(s.junctionRestNormal,0,rod.junctionRestNormal,0,s.junctionCount*3);
            System.arraycopy(s.junctionLambda3D,0,rod.junctionLambda3D,0,s.junctionCount*3);
            rod.materialFrames.restore(s.materialState);
        }
        rod.simulationTime = s.simulationTime;
        rod.setForceFieldOrigin(s.fieldOriginX,s.fieldOriginY,s.fieldOriginZ);
        renderBuffer.setSeedRight(s.seedRightX, s.seedRightY, s.seedRightZ, s.hasSeed);
        renderBuffer.update(rod);
    }
}
