package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import java.util.Arrays;

/**
 * A collision mesh shared by cloth and rod. Coincident, zero-compliance welds
 * are represented by one particle with their combined mass. Thus CCD advances
 * every member along the same trajectory, including the post-impact interval.
 * Rod segments are degenerate triangles with their own collision thickness.
 */
final class CoupledCollisionWorkspace implements DynamicXpbdCloth.ContactListener {
    private final V2SoftBodyCoupler coupler;
    private final HalfEdgeMesh proxy = new HalfEdgeMesh(32, 32);
    private final DynamicXpbdCloth collisionSolver = new DynamicXpbdCloth(proxy);
    private int[] root = new int[32], head = new int[32], next = new int[32];
    private int[] anchor = new int[32], masks = new int[32];
    private int[] treeHead = new int[32], treeParent = new int[32], parentPair = new int[32], order = new int[32];
    private int[] edgeTo = new int[64], edgeNext = new int[64], edgePair = new int[64];
    private int[] faceMask = new int[32], colliderMask = new int[32];
    private double[] mass = new double[32], groupMass = new double[32], clothMass = new double[32];
    private double[] nodeImpulseX = new double[32], nodeImpulseY = new double[32], nodeImpulseZ = new double[32];
    private double[] vertexRadius = new double[32], faceRadius = new double[32];
    double[] impulseX = new double[32], impulseY = new double[32], impulseZ = new double[32];
    private int clothCount, count, edgeCount, orderCount;

    CoupledCollisionWorkspace(V2SoftBodyCoupler coupler) {
        this.coupler = coupler;
        collisionSolver.tearStrain = 0.0;
    }

    private void ensureCapacity(int n, int faces, int pairs, int colliders) {
        if (n > root.length) {
            int cap = Math.max(n, root.length * 2);
            root = new int[cap]; head = new int[cap]; next = new int[cap];
            anchor = new int[cap]; masks = new int[cap]; treeHead = new int[cap];
            treeParent = new int[cap]; parentPair = new int[cap]; order = new int[cap];
            mass = new double[cap]; groupMass = new double[cap]; clothMass = new double[cap];
            nodeImpulseX = new double[cap]; nodeImpulseY = new double[cap]; nodeImpulseZ = new double[cap];
            vertexRadius = new double[cap];
        }
        if (faces > faceMask.length) {
            int cap = Math.max(faces, faceMask.length * 2);
            faceMask = new int[cap]; faceRadius = new double[cap];
        }
        if (pairs > impulseX.length) {
            int cap = Math.max(pairs, impulseX.length * 2);
            impulseX = new double[cap]; impulseY = new double[cap]; impulseZ = new double[cap];
        }
        if (pairs * 2 > edgeTo.length) {
            int cap = Math.max(pairs * 2, edgeTo.length * 2);
            edgeTo = new int[cap]; edgeNext = new int[cap]; edgePair = new int[cap];
        }
        if (colliders > colliderMask.length) colliderMask = new int[Math.max(colliders, colliderMask.length * 2)];
    }

    void resolve(double dt, double t0, double t1) {
        HalfEdgeMesh mesh = coupler.cloth.mesh;
        BranchingCosseratRod rod = coupler.rod;
        clothCount = mesh.vertexCount;
        count = clothCount + rod.nodeCount;
        ensureCapacity(count, mesh.faceCount + rod.segmentCount, coupler.pairCount,
                coupler.cloth.colliders.size() + rod.colliders.size());
        Arrays.fill(impulseX, 0, coupler.pairCount, 0.0);
        Arrays.fill(impulseY, 0, coupler.pairCount, 0.0);
        Arrays.fill(impulseZ, 0, coupler.pairCount, 0.0);
        if (coupler.cloth.colliders.isEmpty() && rod.colliders.isEmpty()) return;

        buildParticles(mesh, rod);
        buildFaces(mesh, rod);
        collisionSolver.colliders.clear();
        for (int i = 0; i < coupler.cloth.colliders.size(); i++) addCollider(coupler.cloth.colliders.get(i), 1);
        for (int i = 0; i < rod.colliders.size(); i++) addCollider(rod.colliders.get(i), 2);
        collisionSolver.configureCollisionGeometry(vertexRadius, faceRadius, masks, faceMask, colliderMask, this);
        collisionSolver.collisionEventBudget=coupler.cloth.collisionEventBudget;
        collisionSolver.substepResolveCollisions(dt, t0, t1);
        collisionSolver.substepUpdateVelocities(dt);

        for (int i = 0; i < count; i++) {
            int g = root[i];
            if (i < clothCount) {
                if (!mesh.vertexActive[i] || mesh.isPinned[i] || mesh.invMass[i] <= 0) continue;
                mesh.posX[i] = proxy.posX[g]; mesh.posY[i] = proxy.posY[g]; mesh.posZ[i] = proxy.posZ[g];
                mesh.velX[i] = proxy.velX[g]; mesh.velY[i] = proxy.velY[g]; mesh.velZ[i] = proxy.velZ[g];
            } else {
                int j = i - clothCount;
                if (!rod.nodeActive[j] || rod.isPinned[j] || rod.invMass[j] <= 0) continue;
                rod.posX[j] = proxy.posX[g]; rod.posY[j] = proxy.posY[g]; rod.posZ[j] = proxy.posZ[g];
                rod.velX[j] = proxy.velX[g]; rod.velY[j] = proxy.velY[g]; rod.velZ[j] = proxy.velZ[g];
            }
        }

        // Internal impulses are recovered on a deterministic spanning tree.
        // Redundant welds do not count the same transferred impulse twice.
        for (int k = orderCount - 1; k >= 0; k--) {
            int i = order[k], p = treeParent[i];
            if (p == i) continue;
            int pair = parentPair[i];
            double sign = coupler.clothVertex[pair] == i ? 1.0 : -1.0;
            impulseX[pair] = sign * nodeImpulseX[i];
            impulseY[pair] = sign * nodeImpulseY[i];
            impulseZ[pair] = sign * nodeImpulseZ[i];
            nodeImpulseX[p] += nodeImpulseX[i];
            nodeImpulseY[p] += nodeImpulseY[i];
            nodeImpulseZ[p] += nodeImpulseZ[i];
        }
    }

    private int find(int i) {
        int g = i;
        while (root[g] != g) g = root[g];
        while (root[i] != i) { int p = root[i]; root[i] = g; i = p; }
        return g;
    }

    private void addEdge(int a, int b, int pair) {
        edgeTo[edgeCount] = b; edgePair[edgeCount] = pair;
        edgeNext[edgeCount] = treeHead[a]; treeHead[a] = edgeCount++;
    }

    private void buildParticles(HalfEdgeMesh mesh, BranchingCosseratRod rod) {
        Arrays.fill(head, 0, count, -1); Arrays.fill(anchor, 0, count, -1);
        Arrays.fill(masks, 0, count, 0); Arrays.fill(treeHead, 0, count, -1);
        Arrays.fill(treeParent, 0, count, -1);
        Arrays.fill(groupMass, 0, count, 0.0); Arrays.fill(clothMass, 0, count, 0.0);
        Arrays.fill(nodeImpulseX, 0, count, 0.0);
        Arrays.fill(nodeImpulseY, 0, count, 0.0);
        Arrays.fill(nodeImpulseZ, 0, count, 0.0);
        for (int i = 0; i < count; i++) root[i] = i;
        edgeCount = 0;
        for (int i = 0; i < coupler.pairCount; i++) {
            if (!coupler.active[i]) continue;
            int a = coupler.clothVertex[i], n = coupler.rodNode[i];
            if (!mesh.vertexActive[a] || !rod.nodeActive[n] || !rod.isNodeAttached(n)) {
                coupler.active[i] = false;
                continue;
            }
            if (coupler.compliance[i] != 0.0 || coupler.restDistance[i] != 0.0) continue;
            int b = clothCount + n, ga = find(a), gb = find(b);
            if (ga == gb) continue;
            root[Math.max(ga, gb)] = Math.min(ga, gb);
            addEdge(a, b, i); addEdge(b, a, i);
        }

        proxy.vertexCount = proxy.faceCount = proxy.halfEdgeCount = 0;
        for (int i = 0; i < count; i++) {
            root[i] = find(i);
            proxy.addVertex(0, 0, 0, 0, 0, 0, false);
        }
        for (int i = 0; i < count; i++) {
            boolean cloth = i < clothCount;
            int j = cloth ? i : i - clothCount;
            boolean active = cloth ? mesh.vertexActive[j] : rod.nodeActive[j];
            double w = cloth ? mesh.invMass[j] : rod.invMass[j];
            boolean pinned = cloth ? mesh.isPinned[j] : rod.isPinned[j];
            mass[i] = active && !pinned && w > 0.0 ? 1.0 / w : 0.0;
            if (!active) continue;
            int g = root[i];
            next[i] = head[g]; head[g] = i;
            masks[g] |= cloth ? 1 : 2;
            if (pinned || w <= 0.0) anchor[g] = i;
            double m = mass[i];
            groupMass[g] += m;
            if (cloth) clothMass[g] += m;
            proxy.posX[g] += m * (cloth ? mesh.posX[j] : rod.posX[j]);
            proxy.posY[g] += m * (cloth ? mesh.posY[j] : rod.posY[j]);
            proxy.posZ[g] += m * (cloth ? mesh.posZ[j] : rod.posZ[j]);
            proxy.prevX[g] += m * (cloth ? mesh.prevX[j] : rod.prevX[j]);
            proxy.prevY[g] += m * (cloth ? mesh.prevY[j] : rod.prevY[j]);
            proxy.prevZ[g] += m * (cloth ? mesh.prevZ[j] : rod.prevZ[j]);
        }
        orderCount = 0;
        for (int i = 0; i < count; i++) {
            proxy.vertexActive[i] = root[i] == i && masks[i] != 0;
            if (!proxy.vertexActive[i]) continue;
            if (anchor[i] >= 0) {
                int a = anchor[i]; boolean cloth = a < clothCount; int j = cloth ? a : a - clothCount;
                proxy.posX[i] = proxy.prevX[i] = cloth ? mesh.posX[j] : rod.posX[j];
                proxy.posY[i] = proxy.prevY[i] = cloth ? mesh.posY[j] : rod.posY[j];
                proxy.posZ[i] = proxy.prevZ[i] = cloth ? mesh.posZ[j] : rod.posZ[j];
                proxy.isPinned[i] = true; proxy.invMass[i] = 0.0;
            } else {
                double inv = 1.0 / groupMass[i];
                proxy.posX[i] *= inv; proxy.posY[i] *= inv; proxy.posZ[i] *= inv;
                proxy.prevX[i] *= inv; proxy.prevY[i] *= inv; proxy.prevZ[i] *= inv;
                proxy.invMass[i] = inv;
            }
            proxy.velX[i] = proxy.velY[i] = proxy.velZ[i] = 0.0;
            treeParent[i] = i;
            int start = orderCount;
            order[orderCount++] = i;
            for (int k = start; k < orderCount; k++) {
                int a = order[k];
                for (int e = treeHead[a]; e >= 0; e = edgeNext[e]) {
                    int b = edgeTo[e];
                    if (treeParent[b] >= 0) continue;
                    treeParent[b] = a; parentPair[b] = edgePair[e]; order[orderCount++] = b;
                }
            }
        }
    }

    private void buildFaces(HalfEdgeMesh mesh, BranchingCosseratRod rod) {
        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;
            int e = mesh.faceHalfEdge[f];
            int a = root[mesh.edgeOrigin[e]];
            int b = root[mesh.edgeOrigin[mesh.edgeNext[e]]];
            int c = root[mesh.edgeOrigin[mesh.edgePrev[e]]];
            if (a == b && b == c) continue;
            int p = proxy.addTriangle(a, b, c); faceMask[p] = 1; faceRadius[p] = 0.0;
        }
        for (int s = 0; s < rod.segmentCount; s++) {
            if (!rod.segActive[s]) continue;
            int a = root[clothCount + rod.segNodeA[s]], b = root[clothCount + rod.segNodeB[s]];
            if (a == b) continue;
            int p = proxy.addTriangle(a, b, b); faceMask[p] = 2; faceRadius[p] = rod.segRadius[s];
        }
    }

    private void addCollider(V2ContinuousCollider collider, int mask) {
        for (int i = 0; i < collisionSolver.colliders.size(); i++) {
            if (collisionSolver.colliders.get(i) == collider) { colliderMask[i] |= mask; return; }
        }
        int i = collisionSolver.colliders.size();
        collisionSolver.colliders.add(collider); colliderMask[i] = mask;
    }

    @Override
    public void onImpulse(int vertex, int sourceMask, double dx, double dy, double dz) {
        double sourceMass = ((sourceMask & 1) != 0 ? clothMass[vertex] : 0.0)
                + ((sourceMask & 2) != 0 ? groupMass[vertex] - clothMass[vertex] : 0.0);
        if (sourceMass <= 0.0) return;
        for (int i = head[vertex]; i >= 0; i = next[i]) {
            int kind = i < clothCount ? 1 : 2;
            double transferredMass = mass[i] * ((kind & sourceMask) == 0 ? 1.0 : 1.0 - groupMass[vertex] / sourceMass);
            nodeImpulseX[i] += transferredMass * dx;
            nodeImpulseY[i] += transferredMass * dy;
            nodeImpulseZ[i] += transferredMass * dz;
        }
    }
}
