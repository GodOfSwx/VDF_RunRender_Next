package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.SpatialRiftSolver;
import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * High-Level V2 Cloth Runtime Instance.
 * Encapsulates dynamic half-edge topology, XPBD physical solver, continuous collisions,
 * real-time blade/projectile cutters, and zero-copy GPU render buffers into a unified lifecycle.
 */
public final class V2ClothInstance {
    public final HalfEdgeMesh mesh;
    public final DynamicXpbdCloth solver;
    public final DynamicMeshRenderBuffer renderBuffer;

    private boolean needsConstraintRebuild = false;
    private boolean needsRenderUpdate = false;
    private int mutationBatchDepth = 0;

    public V2ClothInstance(int initialVertices, int initialFaces) {
        this.mesh = new HalfEdgeMesh(initialVertices, initialFaces);
        this.solver = new DynamicXpbdCloth(mesh);
        this.renderBuffer = new DynamicMeshRenderBuffer(initialVertices, initialFaces);
    }

    public void beginMutationBatch() {
        mutationBatchDepth++;
    }

    public void endMutationBatch() {
        if (mutationBatchDepth > 0) {
            mutationBatchDepth--;
            if (mutationBatchDepth == 0) {
                if (needsConstraintRebuild) {
                    rebuildConstraintsIfNeeded();
                }
                if (needsRenderUpdate) {
                    updateRenderBuffer();
                }
            }
        }
    }

    public boolean isBatchingMutations() {
        return mutationBatchDepth > 0;
    }

    /**
     * Initializes a regular cloth grid in the XY plane.
     */
    public void initGrid(int gridW, int gridH, double width, double height, double mass, boolean pinTop) {
        initGrid(gridW, gridH, width, height, mass, pinTop ? dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE : dev.archetype.vfx.core.ClothSpec.PinningMode.NONE);
    }

    public void initGrid(int gridW, int gridH, double width, double height, double mass, dev.archetype.vfx.core.ClothSpec.PinningMode pin) {
        mesh.buildGrid(gridW, gridH, width, height, mass, pin);
        solver.setSimulationTime(0);
        solver.setForceFieldOrigin(0,0,0);
        solver.rebuildConstraints();
        solver.prepareContactState();
        renderBuffer.update(mesh);
        needsConstraintRebuild = false;
        needsRenderUpdate = false;
    }

    public void addCollider(V2ContinuousCollider collider) {
        solver.addCollider(collider);
    }

    private final SweptBladeCutter riftBladeCutter = new SweptBladeCutter(0, 0, 0, 0, 0, 0);

    /**
     * Slices the cloth mesh with a swept blade in real-time.
     */
    public int slice(SweptBladeCutter blade) {
        int cuts = blade.cut(mesh);
        if (cuts > 0) {
            needsConstraintRebuild = true;
            needsRenderUpdate = true;
            if (mutationBatchDepth == 0) {
                rebuildConstraintsIfNeeded();
                updateRenderBuffer();
            }
        }
        return cuts;
    }

    /**
     * Slices the cloth mesh along the opening aperture of a spatial rift.
     * Sweeps blade segments between adjacent sample points on the rift ribbon mesh.
     * Batches all slice operations across aperture samples into a single topology rebuild.
     * Zero steady-state heap allocations.
     *
     * @param rift Active spatial rift solver
     * @return Number of cuts produced across the cloth mesh
     */
    public int sliceWithRift(SpatialRiftSolver rift) {
        if (rift == null || rift.sampleCount() < 2 || rift.currentOpeningRatio() <= 1e-4) {
            return 0;
        }
        beginMutationBatch();
        try {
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
        } finally {
            endMutationBatch();
        }
    }


    /**
     * Slices the cloth mesh with an arbitrary 3D plane.
     */
    public int slicePlane(double px, double py, double pz, double nx, double ny, double nz) {
        int cuts = mesh.slicePlane(px, py, pz, nx, ny, nz);
        if (cuts > 0) {
            needsConstraintRebuild = true;
            needsRenderUpdate = true;
            if (mutationBatchDepth == 0) {
                rebuildConstraintsIfNeeded();
                updateRenderBuffer();
            }
        }
        return cuts;
    }

    /**
     * Punctures the cloth with a high-speed projectile, creating a physical hole and radial tears.
     */
    public int puncture(BallisticPunctureCutter projectile) {
        int modifications = projectile.puncture(mesh);
        if (modifications > 0) {
            needsConstraintRebuild = true;
            needsRenderUpdate = true;
            if (mutationBatchDepth == 0) {
                rebuildConstraintsIfNeeded();
                updateRenderBuffer();
            }
        }
        return modifications;
    }

    /**
     * Manually tears a specific half-edge.
     */
    public boolean tear(int halfEdge) {
        boolean torn = mesh.tearEdge(halfEdge);
        if (torn) {
            needsConstraintRebuild = true;
            needsRenderUpdate = true;
            if (mutationBatchDepth == 0) {
                rebuildConstraintsIfNeeded();
                updateRenderBuffer();
            }
        }
        return torn;
    }

    public boolean needsConstraintRebuild() {
        return needsConstraintRebuild;
    }

    public void markNeedsConstraintRebuild() {
        needsConstraintRebuild = true;
    }

    public void rebuildConstraintsIfNeeded() {
        if (needsConstraintRebuild || (solver.getConstraintCount() == 0 && mesh.faceCount > 0)) {
            mesh.linkTwins();
            solver.rebuildConstraints();
            solver.prepareContactState();
            needsConstraintRebuild = false;
        }
    }

    /**
     * Finalizes and builds topology constraints and render buffers after manual vertex/face creation.
     */
    public void initCustomMesh() {
        mesh.linkTwins();
        solver.rebuildConstraints();
        solver.prepareContactState();
        renderBuffer.update(mesh);
        needsConstraintRebuild = false;
        needsRenderUpdate = false;
    }

    public void updateRenderBuffer() {
        renderBuffer.update(mesh);
        needsRenderUpdate = false;
    }

    /**
     * Advances physical simulation by dt seconds without publishing render buffers.
     */
    public void solve(double dt) {
        rebuildConstraintsIfNeeded();
        solver.step(dt);
        needsRenderUpdate = true;
    }

    /**
     * Commits the latest physical pose to GPU render buffers.
     */
    public void publish() {
        if (needsRenderUpdate) {
            updateRenderBuffer();
        }
    }

    /**
     * Advances simulation by dt seconds and refreshes GPU render buffers.
     */
    public void step(double dt) {
        solve(dt);
        publish();
    }

    public double minX() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.minX(); }
    public double minY() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.minY(); }
    public double minZ() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.minZ(); }
    public double maxX() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.maxX(); }
    public double maxY() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.maxY(); }
    public double maxZ() { if (needsRenderUpdate) updateRenderBuffer(); return renderBuffer.maxZ(); }
    public long poseRevision() { return renderBuffer.poseRevision(); }
    public long topologyRevision() { return renderBuffer.topologyRevision(); }

    public FloatBuffer getVertexBuffer() {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.getVertexBuffer();
    }

    public IntBuffer getIndexBuffer() {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.getIndexBuffer();
    }

    public int getIndexCount() {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.getIndexCount();
    }

    public int getActiveVertexCount() {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.activeVertexCount;
    }

    public int getActiveTriangleCount() {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.activeTriangleCount;
    }

    public void setDoubleSided(boolean doubleSided) {
        renderBuffer.doubleSided = doubleSided;
    }

    public int copyUnindexedVertices(float[] destination) {
        if (needsRenderUpdate) updateRenderBuffer();
        return renderBuffer.copyUnindexedVertices(destination);
    }

    public static final class Snapshot {
        public final double simulationTime;
        public final double fieldOriginX, fieldOriginY, fieldOriginZ;
        public final int vertexCount, halfEdgeCount, faceCount;
        public final double[] posX, posY, posZ, localX, localY, localZ, prevX, prevY, prevZ, velX, velY, velZ, invMass;
        public final float[] u, v;
        public final int[] vertexHalfEdge;
        public final boolean[] isPinned, vertexActive;
        public final int[] edgeOrigin, edgeTwin, edgeNext, edgePrev, edgeFace;
        public final double[] edgeRestLength;
        public final boolean[] edgeActive, edgeCutBoundary, edgeIsShear;
        public final int[] faceHalfEdge;
        public final boolean[] faceActive;
        public final double[] faceRestArea;

        public Snapshot(HalfEdgeMesh mesh) {
            this(mesh, 0, 0, 0, 0);
        }
        public Snapshot(
                double simulationTime, double fieldOriginX, double fieldOriginY, double fieldOriginZ,
                int vertexCount, int halfEdgeCount, int faceCount,
                double[] posX, double[] posY, double[] posZ,
                double[] localX, double[] localY, double[] localZ,
                double[] prevX, double[] prevY, double[] prevZ,
                double[] velX, double[] velY, double[] velZ,
                double[] invMass, float[] u, float[] v,
                int[] vertexHalfEdge, boolean[] isPinned, boolean[] vertexActive,
                int[] edgeOrigin, int[] edgeTwin, int[] edgeNext, int[] edgePrev, int[] edgeFace,
                double[] edgeRestLength, boolean[] edgeActive, boolean[] edgeCutBoundary, boolean[] edgeIsShear,
                int[] faceHalfEdge, boolean[] faceActive, double[] faceRestArea) {
            this.simulationTime = simulationTime;
            this.fieldOriginX = fieldOriginX; this.fieldOriginY = fieldOriginY; this.fieldOriginZ = fieldOriginZ;
            this.vertexCount = vertexCount;
            this.halfEdgeCount = halfEdgeCount;
            this.faceCount = faceCount;
            this.posX = posX; this.posY = posY; this.posZ = posZ;
            this.localX = localX; this.localY = localY; this.localZ = localZ;
            this.prevX = prevX; this.prevY = prevY; this.prevZ = prevZ;
            this.velX = velX; this.velY = velY; this.velZ = velZ;
            this.invMass = invMass; this.u = u; this.v = v;
            this.vertexHalfEdge = vertexHalfEdge; this.isPinned = isPinned; this.vertexActive = vertexActive;
            this.edgeOrigin = edgeOrigin; this.edgeTwin = edgeTwin; this.edgeNext = edgeNext;
            this.edgePrev = edgePrev; this.edgeFace = edgeFace;
            this.edgeRestLength = edgeRestLength; this.edgeActive = edgeActive; this.edgeCutBoundary = edgeCutBoundary;
            this.edgeIsShear = edgeIsShear;
            this.faceHalfEdge = faceHalfEdge; this.faceActive = faceActive; this.faceRestArea = faceRestArea;
        }
        private Snapshot(HalfEdgeMesh mesh, double time, double originX, double originY, double originZ) {
            simulationTime = time;
            fieldOriginX = originX; fieldOriginY = originY; fieldOriginZ = originZ;
            this.vertexCount = mesh.vertexCount;
            this.halfEdgeCount = mesh.halfEdgeCount;
            this.faceCount = mesh.faceCount;

            this.posX = java.util.Arrays.copyOf(mesh.posX, mesh.vertexCount);
            this.posY = java.util.Arrays.copyOf(mesh.posY, mesh.vertexCount);
            this.posZ = java.util.Arrays.copyOf(mesh.posZ, mesh.vertexCount);
            this.localX = java.util.Arrays.copyOf(mesh.localX, mesh.vertexCount);
            this.localY = java.util.Arrays.copyOf(mesh.localY, mesh.vertexCount);
            this.localZ = java.util.Arrays.copyOf(mesh.localZ, mesh.vertexCount);
            this.prevX = java.util.Arrays.copyOf(mesh.prevX, mesh.vertexCount);
            this.prevY = java.util.Arrays.copyOf(mesh.prevY, mesh.vertexCount);
            this.prevZ = java.util.Arrays.copyOf(mesh.prevZ, mesh.vertexCount);
            this.velX = java.util.Arrays.copyOf(mesh.velX, mesh.vertexCount);
            this.velY = java.util.Arrays.copyOf(mesh.velY, mesh.vertexCount);
            this.velZ = java.util.Arrays.copyOf(mesh.velZ, mesh.vertexCount);
            this.invMass = java.util.Arrays.copyOf(mesh.invMass, mesh.vertexCount);
            this.u = java.util.Arrays.copyOf(mesh.u, mesh.vertexCount);
            this.v = java.util.Arrays.copyOf(mesh.v, mesh.vertexCount);
            this.vertexHalfEdge = java.util.Arrays.copyOf(mesh.vertexHalfEdge, mesh.vertexCount);
            this.isPinned = java.util.Arrays.copyOf(mesh.isPinned, mesh.vertexCount);
            this.vertexActive = java.util.Arrays.copyOf(mesh.vertexActive, mesh.vertexCount);

            this.edgeOrigin = java.util.Arrays.copyOf(mesh.edgeOrigin, mesh.halfEdgeCount);
            this.edgeTwin = java.util.Arrays.copyOf(mesh.edgeTwin, mesh.halfEdgeCount);
            this.edgeNext = java.util.Arrays.copyOf(mesh.edgeNext, mesh.halfEdgeCount);
            this.edgePrev = java.util.Arrays.copyOf(mesh.edgePrev, mesh.halfEdgeCount);
            this.edgeFace = java.util.Arrays.copyOf(mesh.edgeFace, mesh.halfEdgeCount);
            this.edgeRestLength = java.util.Arrays.copyOf(mesh.edgeRestLength, mesh.halfEdgeCount);
            this.edgeActive = java.util.Arrays.copyOf(mesh.edgeActive, mesh.halfEdgeCount);
            this.edgeCutBoundary = mesh.edgeCutBoundary != null ? java.util.Arrays.copyOf(mesh.edgeCutBoundary, mesh.halfEdgeCount) : null;
            this.edgeIsShear = mesh.edgeIsShear != null ? java.util.Arrays.copyOf(mesh.edgeIsShear, mesh.halfEdgeCount) : null;

            this.faceHalfEdge = java.util.Arrays.copyOf(mesh.faceHalfEdge, mesh.faceCount);
            this.faceActive = java.util.Arrays.copyOf(mesh.faceActive, mesh.faceCount);
            this.faceRestArea = mesh.faceRestArea != null ? java.util.Arrays.copyOf(mesh.faceRestArea, mesh.faceCount) : null;
        }

        public long estimatedBytes() {
            return (vertexCount * (13L * 8 + 2 * 4 + 4 + 2) +
                    halfEdgeCount * (5L * 4 + 8 + 2) +
                    faceCount * (4L + 1 + 8) + 96);
        }
    }

    public Snapshot saveSnapshot() {
        return new Snapshot(mesh, solver.simulationTime(), solver.forceFieldOriginX(), solver.forceFieldOriginY(), solver.forceFieldOriginZ());
    }

    public void restoreSnapshot(Snapshot s) {
        solver.setSimulationTime(s.simulationTime);
        solver.setForceFieldOrigin(s.fieldOriginX, s.fieldOriginY, s.fieldOriginZ);
        mesh.restoreSnapshot(
                s.vertexCount, s.halfEdgeCount, s.faceCount,
                s.posX, s.posY, s.posZ,
                s.localX, s.localY, s.localZ,
                s.prevX, s.prevY, s.prevZ,
                s.velX, s.velY, s.velZ,
                s.invMass, s.u, s.v,
                s.vertexHalfEdge, s.isPinned, s.vertexActive,
                s.edgeOrigin, s.edgeTwin, s.edgeNext, s.edgePrev, s.edgeFace,
                s.edgeRestLength, s.edgeActive, s.edgeCutBoundary, s.edgeIsShear,
                s.faceHalfEdge, s.faceActive, s.faceRestArea);
        mesh.linkTwins();
        solver.rebuildConstraints();
        renderBuffer.update(mesh);
        needsConstraintRebuild = false;
    }
}
