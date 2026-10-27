package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.collision.CandidateDirection;
import java.util.Arrays;
import java.util.List;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.ForceFieldSampler;

/**
 * Next-Gen XPBD Cloth Solver operating on a dynamic HalfEdgeMesh.
 * Unconstrained by fixed-topology arrays; handles dynamic arbitrary tearing,
 * CSG cutting, dihedral bending, and aerodynamic forces.
 */
public final class DynamicXpbdCloth {
    public final HalfEdgeMesh mesh;

    // Material parameters
    public double stretchCompliance = 0.0;
    public double shearCompliance = 0.0;
    public double bendCompliance = 0.01;
    public double damping = 1.0;
    public double drag = 0.5;
    public double lift = 0.2;
    public int iterations = 16;
    /** Maximum chronological CCD events per substep; overflow uses conservative barriers. */
    public int collisionEventBudget = 64;
    public double tearStrain = 0.0; // Relative strain threshold ((dist-rest)/rest) for rupture (0 = disabled)
    public double selfCollisionThickness = 0.0;
    public double selfCollisionFriction = 0.1;
    private final DynamicClothSelfCollision selfCollision;

    public double gravX = 0, gravY = -9.81, gravZ = 0;
    private List<Model.ParticleForceField> forceFields = List.of();
    private final double[] fieldScratch = new double[3], noiseScratch = new double[3];
    private double simulationTime;
    private double fieldOriginX, fieldOriginY, fieldOriginZ;
    public void setForceFieldOrigin(double x,double y,double z) {
        fieldOriginX=x;fieldOriginY=y;fieldOriginZ=z;
    }
    public double forceFieldOriginX() { return fieldOriginX; }
    public double forceFieldOriginY() { return fieldOriginY; }
    public double forceFieldOriginZ() { return fieldOriginZ; }
    public void setForceFields(List<Model.ParticleForceField> fields) {
        forceFields = List.copyOf(fields);
    }
    public double simulationTime() { return simulationTime; }
    public void setSimulationTime(double time) { simulationTime = time; }

    public final java.util.List<dev.archetype.vfx.core.v2.collision.V2ContinuousCollider> colliders = new java.util.ArrayList<>();

    public void addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider collider) {
        colliders.add(collider);
    }

    // Constraint caches
    private int[] constraintEdgeA = new int[256];
    private int[] constraintEdgeB = new int[256];
    private double[] constraintRestLength = new double[256];
    private double[] constraintLambda = new double[256];
    /** True when the constraint edge is a quad diagonal (shear) rather than a structural edge. */
    private boolean[] constraintIsShear = new boolean[256];
    private int constraintCount = 0;

    // Dihedral bending hinge caches
    private int[] hingeOppositeA = new int[256];
    private int[] hingeOppositeB = new int[256];
    private int[] hingeEdgeA = new int[256];
    private int[] hingeEdgeB = new int[256];
    private double[] hingeLambda = new double[256];
    private int hingeCount = 0;

    private final double[] hingeGradient = new double[12];
    private boolean[] hasContactVel = new boolean[256];
    private int[] vertFaceOffset = new int[256];
    private int[] vertFaceCount = new int[256];
    private int[] vertFaceList = new int[1024];
    private int[] vertFaceCursor = new int[256];
    private final double[] vertexResponseScratch = new double[9];
    private final double[] triangleResponseScratch = new double[27];
    private final double[] closestPointScratch = new double[6];
    private final dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult bestEventResult = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();

    private double[] currX = new double[256];
    private double[] currY = new double[256];
    private double[] currZ = new double[256];
    private double[] targetX = new double[256];
    private double[] targetY = new double[256];
    private double[] targetZ = new double[256];
    private int[] vertBounceCount = new int[256];
    private int[] faceBounceCount = new int[256];
    private int[] vertLastCol = new int[256];
    private int[] faceLastCol = new int[256];
    private boolean[] vertBouncedAtTau = new boolean[256];
    private boolean[] faceBouncedAtTau = new boolean[256];
    private int[] candidateVerts = new int[256];
    private int[] candidateFaces = new int[256];
    private int candidateVertCount = 0;
    private int candidateFaceCount = 0;
    private boolean[] separatedVertices = new boolean[256], separatedFaces = new boolean[256];
    private dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[] vertexContacts = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[256],
            faceContacts = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[256];
    private int separationColliderCount;
    private double[] vertexQueryTime = new double[256], faceQueryTime = new double[256];
    private final dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult separatedResult = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
    public boolean reuseCollisionQueries = true;
    private long collisionQueries, separationReuses;
    public long collisionQueryCount() { return collisionQueries; }
    public long collisionCacheReuseCount() { return separationReuses; }

    private boolean[] faceHasHint = new boolean[256];
    private double[] faceHintNx = new double[256], faceHintNy = new double[256], faceHintNz = new double[256];
    private boolean[] vertexHasHint = new boolean[256];
    private double[] vertexHintNx = new double[256], vertexHintNy = new double[256], vertexHintNz = new double[256];
    private long faceHintHits, faceHintMisses;
    private long vertexHintHits, vertexHintMisses;
    public long faceHintHitCount() { return faceHintHits; }
    public long faceHintMissCount() { return faceHintMisses; }
    public long vertexHintHitCount() { return vertexHintHits; }
    public long vertexHintMissCount() { return vertexHintMisses; }
    public void clearSeparationHints() {
        Arrays.fill(faceHasHint, false);
        Arrays.fill(vertexHasHint, false);
    }

    private int[] batchType = new int[256];
    private int[] batchIndex = new int[256];
    private int[] batchCol = new int[256];
    private double[] batchTStep = new double[256];
    private dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[] batchResult = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[256];
    private boolean[] vertUsedInBatch = new boolean[256];
    private int batchCandidateCount = 0;

    private double[] colliderMinX = new double[16];
    private double[] colliderMaxX = new double[16];
    private double[] colliderMinY = new double[16];
    private double[] colliderMaxY = new double[16];
    private double[] colliderMinZ = new double[16];
    private double[] colliderMaxZ = new double[16];

    // Optional geometry/filter data used by the coupled collision mesh. Standalone
    // cloth keeps the default point/triangle radii and tests every collider.
    private double[] vertexCollisionRadius, faceCollisionRadius;
    private int[] vertexCollisionMask, faceCollisionMask, colliderCollisionMask;
    private final V2ContinuousCollider[] expandedColliders = new V2ContinuousCollider[5];
    interface ContactListener {
        void onImpulse(int vertex, int sourceMask, double deltaVx, double deltaVy, double deltaVz);
    }
    private ContactListener contactListener;

    private double maxExtraRadius = 0.0;

    void configureCollisionGeometry(double[] vertexRadius, double[] faceRadius,
            int[] vertexMask, int[] faceMask, int[] colliderMask, ContactListener listener) {
        vertexCollisionRadius = vertexRadius;
        faceCollisionRadius = faceRadius;
        vertexCollisionMask = vertexMask;
        faceCollisionMask = faceMask;
        colliderCollisionMask = colliderMask;
        contactListener = listener;
        maxExtraRadius = 0.0;
        if (vertexRadius != null) {
            for (double r : vertexRadius) {
                if (r > maxExtraRadius) maxExtraRadius = r;
            }
        }
        if (faceRadius != null) {
            for (double r : faceRadius) {
                if (r > maxExtraRadius) maxExtraRadius = r;
            }
        }
        // Prepare thickness proxies before broad-phase filtering: the first
        // contact can occur hundreds of frames after a collider is configured.
        if (maxExtraRadius > 0.0) {
            for (int i = 0; i < colliders.size(); i++) prepareExpandedCollider(colliders.get(i));
        }
    }

    private boolean acceptsCollider(int primitive, int collider, boolean face) {
        int[] masks = face ? faceCollisionMask : vertexCollisionMask;
        return masks == null || (masks[primitive] & colliderCollisionMask[collider]) != 0;
    }

    private V2ContinuousCollider collisionCollider(int index, int primitive, boolean face, double colT0, double colT1) {
        V2ContinuousCollider original = colliders.get(index);
        double[] radii = face ? faceCollisionRadius : vertexCollisionRadius;
        double extra = radii == null ? 0.0 : radii[primitive];
        if (extra <= 0.0) {
            return original;
        }
        V2ContinuousCollider expanded = expandedColliders[original.type.ordinal()];
        expanded.x0 = original.x0; expanded.y0 = original.y0; expanded.z0 = original.z0;
        expanded.x1 = original.x1; expanded.y1 = original.y1; expanded.z1 = original.z1;
        expanded.prevX0 = original.prevX0; expanded.prevY0 = original.prevY0; expanded.prevZ0 = original.prevZ0;
        expanded.prevX1 = original.prevX1; expanded.prevY1 = original.prevY1; expanded.prevZ1 = original.prevZ1;
        expanded.radius = original.radius + extra;
        expanded.friction = original.friction; expanded.restitution = original.restitution;
        expanded.computeColliderEndpoints(colT0, colT1);
        return expanded;
    }

    private void prepareExpandedCollider(V2ContinuousCollider original) {
        int type = original.type.ordinal();
        V2ContinuousCollider expanded = expandedColliders[type];
        if (expanded == null) {
            expanded = switch (original.type) {
                case SPHERE -> V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 0);
                case PLANE -> V2ContinuousCollider.plane(0, 0, 0, 0, 1, 0, 0, 0);
                case CAPSULE -> V2ContinuousCollider.capsule(0, 0, 0, 0, 0, 0, 1, 0, 0);
                case MOVING_SPHERE -> V2ContinuousCollider.movingSphere(0, 0, 0, 0, 0, 0, 1, 0, 0);
                case MOVING_CAPSULE -> V2ContinuousCollider.movingCapsule(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0);
            };
            expandedColliders[type] = expanded;
        }
    }

    private void notifyContact(int vertex, int collider, int face,
            double vx, double vy, double vz, double intervalDt) {
        invalidateSeparation(vertex);
        if (contactListener == null) return;
        int mask = (face < 0 ? vertexCollisionMask[vertex] : faceCollisionMask[face])
                & colliderCollisionMask[collider];
        contactListener.onImpulse(vertex, mask,
                vx - (targetX[vertex] - currX[vertex]) / intervalDt,
                vy - (targetY[vertex] - currY[vertex]) / intervalDt,
                vz - (targetZ[vertex] - currZ[vertex]) / intervalDt);
    }

    private void invalidateSeparation(int vertex) {
        int stride = separationColliderCount;
        Arrays.fill(separatedVertices, vertex * stride, (vertex + 1) * stride, false);
        Arrays.fill(vertexQueryTime, vertex * stride, (vertex + 1) * stride, Double.NaN);
        for (int i = vertex * stride; i < (vertex + 1) * stride; i++) vertexContacts[i].reset();
        if (vertex < 0 || vertex >= mesh.vertexCount) return;
        int start = vertFaceOffset[vertex];
        int count = vertFaceCount[vertex];
        int end = start + count;
        for (int idx = start; idx < end; idx++) {
            int f = vertFaceList[idx];
            if (!mesh.faceActive[f]) continue;
            Arrays.fill(separatedFaces, f * stride, (f + 1) * stride, false);
            Arrays.fill(faceQueryTime, f * stride, (f + 1) * stride, Double.NaN);
            for (int i = f * stride; i < (f + 1) * stride; i++) faceContacts[i].reset();
        }
    }

    private dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult queryVertexCollision(
            int v,int c,V2ContinuousCollider collider,double t0,double t1) {
        int entry=v*separationColliderCount+c;
        if (reuseCollisionQueries && separatedVertices[entry]) { separationReuses++;separatedResult.reset();return separatedResult; }
        if (reuseCollisionQueries && reuseContact(vertexContacts[entry],vertexQueryTime[entry],t0,t1)) return separatedResult;
        if (reuseCollisionQueries) {
            if (vertexHasHint[entry] && collider.trySeparateVertexAlong(
                    vertexHintNx[entry], vertexHintNy[entry], vertexHintNz[entry],
                    currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v],
                    t0, t1, separatedResult)) {
                separationReuses++;
                vertexHintHits++;
                vertexContacts[entry].copyFrom(separatedResult);
                vertexQueryTime[entry] = t0;
                return separatedResult;
            }
            double rx = collider.mid0x - currX[v], ry = collider.mid0y - currY[v], rz = collider.mid0z - currZ[v];
            double rLen = CandidateDirection.length(rx, ry, rz);
            if (rLen > 1e-12) {
                rx /= rLen; ry /= rLen; rz /= rLen;
                if (collider.trySeparateVertexAlong(
                        rx, ry, rz,
                        currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v],
                        t0, t1, separatedResult)) {
                    separationReuses++;
                    vertexHintHits++;
                    vertexHintNx[entry] = rx; vertexHintNy[entry] = ry; vertexHintNz[entry] = rz;
                    vertexHasHint[entry] = true;
                    separatedVertices[entry] = separatedResult.reusableSeparation;
                    vertexContacts[entry].copyFrom(separatedResult);
                    vertexQueryTime[entry] = t0;
                    return separatedResult;
                }
            }
        }
        vertexHintMisses++;
        collisionQueries++;
        var result=collider.queryVertexMotion(currX[v],currY[v],currZ[v],targetX[v],targetY[v],targetZ[v],t0,t1);
        separatedVertices[entry]=result.reusableSeparation;
        vertexContacts[entry].copyFrom(result);
        vertexQueryTime[entry]=t0;
        if (result.status == dev.archetype.vfx.core.v2.collision.QueryStatus.SEPARATED
                && Double.isFinite(result.normalX) && Double.isFinite(result.normalY) && Double.isFinite(result.normalZ)
                && Math.max(Math.abs(result.normalX), Math.max(Math.abs(result.normalY), Math.abs(result.normalZ))) > 0) {
            vertexHintNx[entry] = result.normalX;
            vertexHintNy[entry] = result.normalY;
            vertexHintNz[entry] = result.normalZ;
            vertexHasHint[entry] = true;
        } else if (result.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) {
            vertexHasHint[entry] = false;
        }
        return result;
    }

    private boolean trySeparateFace(int entry, double nx, double ny, double nz,
                                    int v0, int v1, int v2, V2ContinuousCollider collider,
                                    double t0, double t1) {
        double len = CandidateDirection.length(nx, ny, nz);
        if (len <= 1e-12) return false;
        nx /= len; ny /= len; nz /= len;
        double g0x = (currX[v0] + currX[v1] + currX[v2]) * (1.0 / 3.0);
        double g0y = (currY[v0] + currY[v1] + currY[v2]) * (1.0 / 3.0);
        double g0z = (currZ[v0] + currZ[v1] + currZ[v2]) * (1.0 / 3.0);
        if (nx * (collider.mid0x - g0x) + ny * (collider.mid0y - g0y) + nz * (collider.mid0z - g0z) < 0) {
            nx = -nx; ny = -ny; nz = -nz;
        }
        if (collider.trySeparateTriangleAlong(
                nx, ny, nz,
                currX[v0], currY[v0], currZ[v0], currX[v1], currY[v1], currZ[v1], currX[v2], currY[v2], currZ[v2],
                targetX[v0], targetY[v0], targetZ[v0], targetX[v1], targetY[v1], targetZ[v1], targetX[v2], targetY[v2], targetZ[v2],
                t0, t1, separatedResult)) {
            separationReuses++;
            faceHintHits++;
            faceHintNx[entry] = nx; faceHintNy[entry] = ny; faceHintNz[entry] = nz;
            faceHasHint[entry] = true;
            separatedFaces[entry] = separatedResult.reusableSeparation;
            faceContacts[entry].copyFrom(separatedResult);
            faceQueryTime[entry] = t0;
            return true;
        }
        return false;
    }

    private dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult queryFaceCollision(
            int f,int c,int v0,int v1,int v2,V2ContinuousCollider collider,double t0,double t1) {
        int entry=f*separationColliderCount+c;
        if (reuseCollisionQueries && separatedFaces[entry]) { separationReuses++;separatedResult.reset();return separatedResult; }
        if (reuseCollisionQueries && reuseContact(faceContacts[entry],faceQueryTime[entry],t0,t1)) return separatedResult;
        if (reuseCollisionQueries) {
            if (faceHasHint[entry] && trySeparateFace(entry, faceHintNx[entry], faceHintNy[entry], faceHintNz[entry],
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Candidate 1: Face normal at t=0
            double abx = currX[v1] - currX[v0], aby = currY[v1] - currY[v0], abz = currZ[v1] - currZ[v0];
            double acx = currX[v2] - currX[v0], acy = currY[v2] - currY[v0], acz = currZ[v2] - currZ[v0];
            double fn0x = aby * acz - abz * acy, fn0y = abz * acx - abx * acz, fn0z = abx * acy - aby * acx;
            if (trySeparateFace(entry, fn0x, fn0y, fn0z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            // Candidate 2: Face normal at t=1
            double ab1x = targetX[v1] - targetX[v0], ab1y = targetY[v1] - targetY[v0], ab1z = targetZ[v1] - targetZ[v0];
            double ac1x = targetX[v2] - targetX[v0], ac1y = targetY[v2] - targetY[v0], ac1z = targetZ[v2] - targetZ[v0];
            double fn1x = ab1y * ac1z - ab1z * ac1y, fn1y = ab1z * ac1x - ab1x * ac1z, fn1z = ab1x * ac1y - ab1y * ac1x;
            if (trySeparateFace(entry, fn1x, fn1y, fn1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            // Candidate 3: Average face normal (fn0 + fn1)
            if (trySeparateFace(entry, fn0x + fn1x, fn0y + fn1y, fn0z + fn1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            // Candidate 4: Normal hints from the 3 vertices of the face (already verified in vertex pass)
            int ent0 = v0 * separationColliderCount + c;
            if (vertexHasHint[ent0] && trySeparateFace(entry,
                    vertexHintNx[ent0], vertexHintNy[ent0], vertexHintNz[ent0],
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }
            int ent1 = v1 * separationColliderCount + c;
            if (vertexHasHint[ent1] && trySeparateFace(entry,
                    vertexHintNx[ent1], vertexHintNy[ent1], vertexHintNz[ent1],
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }
            int ent2 = v2 * separationColliderCount + c;
            if (vertexHasHint[ent2] && trySeparateFace(entry,
                    vertexHintNx[ent2], vertexHintNy[ent2], vertexHintNz[ent2],
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Fast centroid-to-collider line of sight candidates
            double g0x = (currX[v0] + currX[v1] + currX[v2]) * (1.0 / 3.0);
            double g0y = (currY[v0] + currY[v1] + currY[v2]) * (1.0 / 3.0);
            double g0z = (currZ[v0] + currZ[v1] + currZ[v2]) * (1.0 / 3.0);
            double cg0x = collider.mid0x - g0x, cg0y = collider.mid0y - g0y, cg0z = collider.mid0z - g0z;
            if (trySeparateFace(entry, cg0x, cg0y, cg0z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            double g1x = (targetX[v0] + targetX[v1] + targetX[v2]) * (1.0 / 3.0);
            double g1y = (targetY[v0] + targetY[v1] + targetY[v2]) * (1.0 / 3.0);
            double g1z = (targetZ[v0] + targetZ[v1] + targetZ[v2]) * (1.0 / 3.0);
            double cg1x = collider.mid1x - g1x, cg1y = collider.mid1y - g1y, cg1z = collider.mid1z - g1z;
            if (trySeparateFace(entry, cg1x, cg1y, cg1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            if (trySeparateFace(entry, cg0x + cg1x, cg0y + cg1y, cg0z + cg1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

            // Candidate 5: Closest point on triangle to collider midpoint at t=0
            V2ContinuousCollider.closestPointOnTriangle(
                    collider.mid0x, collider.mid0y, collider.mid0z,
                    currX[v0], currY[v0], currZ[v0],
                    currX[v1], currY[v1], currZ[v1],
                    currX[v2], currY[v2], currZ[v2],
                    closestPointScratch);
            double cp0x = closestPointScratch[0], cp0y = closestPointScratch[1], cp0z = closestPointScratch[2];
            if (trySeparateFace(entry,
                    collider.mid0x - cp0x,
                    collider.mid0y - cp0y,
                    collider.mid0z - cp0z,
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Candidate 6: Closest point on triangle to collider midpoint at t=1
            V2ContinuousCollider.closestPointOnTriangle(
                    collider.mid1x, collider.mid1y, collider.mid1z,
                    targetX[v0], targetY[v0], targetZ[v0],
                    targetX[v1], targetY[v1], targetZ[v1],
                    targetX[v2], targetY[v2], targetZ[v2],
                    closestPointScratch);
            double cp1x = closestPointScratch[0], cp1y = closestPointScratch[1], cp1z = closestPointScratch[2];
            if (trySeparateFace(entry,
                    collider.mid1x - cp1x,
                    collider.mid1y - cp1y,
                    collider.mid1z - cp1z,
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Candidate 7: Midpoint closest vector (sum of t=0 and t=1 closest vectors)
            if (trySeparateFace(entry,
                    (collider.mid0x - cp0x) + (collider.mid1x - cp1x),
                    (collider.mid0y - cp0y) + (collider.mid1y - cp1y),
                    (collider.mid0z - cp0z) + (collider.mid1z - cp1z),
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Candidate 8: Closest point on triangle at midpoint t=0.5
            double midColX = 0.5 * (collider.mid0x + collider.mid1x);
            double midColY = 0.5 * (collider.mid0y + collider.mid1y);
            double midColZ = 0.5 * (collider.mid0z + collider.mid1z);
            V2ContinuousCollider.closestPointOnTriangle(
                    midColX, midColY, midColZ,
                    0.5 * (currX[v0] + targetX[v0]), 0.5 * (currY[v0] + targetY[v0]), 0.5 * (currZ[v0] + targetZ[v0]),
                    0.5 * (currX[v1] + targetX[v1]), 0.5 * (currY[v1] + targetY[v1]), 0.5 * (currZ[v1] + targetZ[v1]),
                    0.5 * (currX[v2] + targetX[v2]), 0.5 * (currY[v2] + targetY[v2]), 0.5 * (currZ[v2] + targetZ[v2]),
                    closestPointScratch);
            if (trySeparateFace(entry,
                    midColX - closestPointScratch[0],
                    midColY - closestPointScratch[1],
                    midColZ - closestPointScratch[2],
                    v0, v1, v2, collider, t0, t1)) {
                return separatedResult;
            }

            // Candidates 9 & 10: Capsule axis cross products (for non-spheres with line segment extent)
            if (collider.type != V2ContinuousCollider.Type.SPHERE
                    && collider.type != V2ContinuousCollider.Type.MOVING_SPHERE) {
                // Swept lateral edge normals (Edge x relative velocity)
                double vTx = ((targetX[v0] - currX[v0]) + (targetX[v1] - currX[v1]) + (targetX[v2] - currX[v2])) * (1.0 / 3.0);
                double vTy = ((targetY[v0] - currY[v0]) + (targetY[v1] - currY[v1]) + (targetY[v2] - currY[v2])) * (1.0 / 3.0);
                double vTz = ((targetZ[v0] - currZ[v0]) + (targetZ[v1] - currZ[v1]) + (targetZ[v2] - currZ[v2])) * (1.0 / 3.0);
                double vRelX = vTx - (collider.mid1x - collider.mid0x);
                double vRelY = vTy - (collider.mid1y - collider.mid0y);
                double vRelZ = vTz - (collider.mid1z - collider.mid0z);

                double se0x = aby * vRelZ - abz * vRelY, se0y = abz * vRelX - abx * vRelZ, se0z = abx * vRelY - aby * vRelX;
                if (trySeparateFace(entry, se0x, se0y, se0z, v0, v1, v2, collider, t0, t1)) return separatedResult;

                double bcx = currX[v2] - currX[v1], bcy = currY[v2] - currY[v1], bcz = currZ[v2] - currZ[v1];
                double se1x = bcy * vRelZ - bcz * vRelY, se1y = bcz * vRelX - bcx * vRelZ, se1z = bcx * vRelY - bcy * vRelX;
                if (trySeparateFace(entry, se1x, se1y, se1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

                double cax = currX[v0] - currX[v2], cay = currY[v0] - currY[v2], caz = currZ[v0] - currZ[v2];
                double se2x = cay * vRelZ - caz * vRelY, se2y = caz * vRelX - cax * vRelZ, se2z = cax * vRelY - cay * vRelX;
                if (trySeparateFace(entry, se2x, se2y, se2z, v0, v1, v2, collider, t0, t1)) return separatedResult;

                // Capsule axis cross products (Capsule axis x relative velocity & edges)
                double capAx = collider.x1 - collider.x0;
                double capAy = collider.y1 - collider.y0;
                double capAz = collider.z1 - collider.z0;

                double scx = capAy * vRelZ - capAz * vRelY, scy = capAz * vRelX - capAx * vRelZ, scz = capAx * vRelY - capAy * vRelX;
                if (trySeparateFace(entry, scx, scy, scz, v0, v1, v2, collider, t0, t1)) return separatedResult;

                double ce0x = aby * capAz - abz * capAy, ce0y = abz * capAx - abx * capAz, ce0z = abx * capAy - aby * capAx;
                if (trySeparateFace(entry, ce0x, ce0y, ce0z, v0, v1, v2, collider, t0, t1)) return separatedResult;

                double ce1x = bcy * capAz - bcz * capAy, ce1y = bcz * capAx - bcx * capAz, ce1z = bcx * capAy - bcy * capAx;
                if (trySeparateFace(entry, ce1x, ce1y, ce1z, v0, v1, v2, collider, t0, t1)) return separatedResult;

                double ce2x = cay * capAz - caz * capAy, ce2y = caz * capAx - cax * capAz, ce2z = cax * capAy - cay * capAx;
                if (trySeparateFace(entry, ce2x, ce2y, ce2z, v0, v1, v2, collider, t0, t1)) return separatedResult;
            }
        }
        faceHintMisses++;
        collisionQueries++;
        var result=collider.queryTriangleMotion(currX[v0],currY[v0],currZ[v0],currX[v1],currY[v1],currZ[v1],currX[v2],currY[v2],currZ[v2],
                targetX[v0],targetY[v0],targetZ[v0],targetX[v1],targetY[v1],targetZ[v1],targetX[v2],targetY[v2],targetZ[v2],t0,t1);
        separatedFaces[entry]=result.reusableSeparation;
        faceContacts[entry].copyFrom(result);
        faceQueryTime[entry]=t0;
        if ((result.status == dev.archetype.vfx.core.v2.collision.QueryStatus.SEPARATED
                || result.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT)
                && Double.isFinite(result.normalX) && Double.isFinite(result.normalY) && Double.isFinite(result.normalZ)
                && Math.max(Math.abs(result.normalX), Math.max(Math.abs(result.normalY), Math.abs(result.normalZ))) > 0) {
            faceHintNx[entry] = result.normalX;
            faceHintNy[entry] = result.normalY;
            faceHintNz[entry] = result.normalZ;
            faceHasHint[entry] = true;
        } else if (result.status == dev.archetype.vfx.core.v2.collision.QueryStatus.UNRESOLVED) {
            faceHasHint[entry] = false;
        }
        return result;
    }

    // At the same chronological time, unchanged inputs have exactly the same
    // result. A future contact on the same linear trajectory keeps its absolute
    // time and witnesses; only its normalized time changes. UNRESOLVED results
    // are never reused across time advances. Responses invalidate incident faces.
    private boolean reuseContact(dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult cached,double queryTime,double t0,double t1) {
        if (!(t1>t0) || !Double.isFinite(queryTime)) return false;
        if (queryTime!=t0) {
            if (cached.status == dev.archetype.vfx.core.v2.collision.QueryStatus.SEPARATED) {
                if (!cached.reusableSeparation) return false;
                separatedResult.reset();
                separationReuses++;
                return true;
            }
            if (cached.status != dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) return false;
            double absoluteToi=queryTime+cached.toi*(t1-queryTime);
            double relativeToi=(absoluteToi-t0)/(t1-t0);
            if (!(relativeToi>1e-7 && relativeToi<=1)) return false;
            separatedResult.copyFrom(cached);
            separatedResult.toi=relativeToi;
            separatedResult.tIntervalMin=Math.max(0,(queryTime+cached.tIntervalMin*(t1-queryTime)-t0)/(t1-t0));
            separatedResult.tIntervalMax=Math.min(1,(queryTime+cached.tIntervalMax*(t1-queryTime)-t0)/(t1-t0));
            separationReuses++;
            return true;
        }
        separatedResult.copyFrom(cached);
        separationReuses++;
        return true;
    }

    public DynamicXpbdCloth(HalfEdgeMesh mesh) {
        this.mesh = mesh;
        this.selfCollision = new DynamicClothSelfCollision(mesh);
        for (int i = 0; i < batchResult.length; i++) {
            batchResult[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
        }
        for (int i = 0; i < vertexContacts.length; i++) {
            vertexContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
        }
        for (int i = 0; i < faceContacts.length; i++) {
            faceContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
        }
        rebuildConstraints();
        prepareContactState();
    }

    public DynamicClothSelfCollision getSelfCollision() { return selfCollision; }

    public int getHingeCount() { return hingeCount; }
    public int getHingeOppositeA(int i) { return hingeOppositeA[i]; }
    public int getHingeOppositeB(int i) { return hingeOppositeB[i]; }
    public int getConstraintCount() { return constraintCount; }

    public void rebuildConstraints() {
        clearSeparationHints();
        // Collect unique structural edges
        int edgeCap = Math.max(mesh.halfEdgeCount, mesh.capacityEdges());
        if (constraintEdgeA.length < edgeCap) {
            int newCap = edgeCap + 128;
            constraintEdgeA = new int[newCap];
            constraintEdgeB = new int[newCap];
            constraintRestLength = new double[newCap];
            constraintLambda = new double[newCap];
            constraintIsShear = new boolean[newCap];
        }

        constraintCount = 0;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            // Only process each unique undirected edge once
            if (twin != HalfEdgeMesh.NULL_INDEX && e > twin) continue;

            int vA = mesh.edgeOrigin[e];
            int vB = mesh.edgeOrigin[mesh.edgeNext[e]];

            constraintEdgeA[constraintCount] = vA;
            constraintEdgeB[constraintCount] = vB;
            constraintRestLength[constraintCount] = mesh.edgeRestLength[e];
            // Shear is a TOPOLOGY property: the quad-diagonal edges flagged by the
            // tessellator (buildGrid). New edges created by slicing/cutting/tearing
            // are structural by construction. Never a length heuristic — rectangular
            // grids have unequal dx/dy (fix for probe-reported misclassification).
            constraintIsShear[constraintCount] = mesh.edgeIsShear != null && mesh.edgeIsShear[e];
            constraintCount++;
        }

        // Collect dihedral hinges across twin half-edges
        if (hingeOppositeA.length < edgeCap) {
            int newCap = edgeCap + 128;
            hingeOppositeA = new int[newCap];
            hingeOppositeB = new int[newCap];
            hingeEdgeA = new int[newCap];
            hingeEdgeB = new int[newCap];
            hingeLambda = new double[newCap];
        }

        hingeCount = 0;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            if (twin == HalfEdgeMesh.NULL_INDEX || e > twin) continue;
            if (mesh.edgeCutBoundary != null && (mesh.edgeCutBoundary[e] || mesh.edgeCutBoundary[twin])) continue;

            int f1 = mesh.edgeFace[e];
            int f2 = mesh.edgeFace[twin];
            if (f1 == HalfEdgeMesh.NULL_INDEX || f2 == HalfEdgeMesh.NULL_INDEX) continue;
            if (!mesh.faceActive[f1] || !mesh.faceActive[f2]) continue;

            int eA = mesh.edgeOrigin[e];
            int eB = mesh.edgeOrigin[mesh.edgeNext[e]];

            // Opposite vertex in face 1
            int oppA = mesh.edgeOrigin[mesh.edgePrev[e]];
            // Opposite vertex in face 2
            int oppB = mesh.edgeOrigin[mesh.edgePrev[twin]];

            hingeOppositeA[hingeCount] = oppA;
            hingeOppositeB[hingeCount] = oppB;
            hingeEdgeA[hingeCount] = eA;
            hingeEdgeB[hingeCount] = eB;
            hingeCount++;
        }

        // Build 1-ring vertex-to-face adjacency
        int capVerts = Math.max(mesh.vertexCount, mesh.capacityVertices());
        int capFaces = Math.max(mesh.faceCount, mesh.capacityFaces());
        int nVerts = mesh.vertexCount;
        int nFaces = mesh.faceCount;
        if (vertFaceOffset.length < capVerts + 1) {
            int newCap = capVerts + 128;
            vertFaceOffset = new int[newCap];
            vertFaceCount = new int[newCap];
            vertFaceCursor = new int[newCap];
        }
        int totalIncident = capFaces * 3;
        if (vertFaceList.length < totalIncident) {
            vertFaceList = new int[totalIncident + 256];
        }
        Arrays.fill(vertFaceCount, 0, nVerts, 0);
        for (int f = 0; f < nFaces; f++) {
            if (!mesh.faceActive[f]) continue;
            int e = mesh.faceHalfEdge[f];
            int v0 = mesh.edgeOrigin[e];
            int v1 = mesh.edgeOrigin[mesh.edgeNext[e]];
            int v2 = mesh.edgeOrigin[mesh.edgePrev[e]];
            if (v0 >= 0 && v0 < nVerts) vertFaceCount[v0]++;
            if (v1 >= 0 && v1 < nVerts && v1 != v0) vertFaceCount[v1]++;
            if (v2 >= 0 && v2 < nVerts && v2 != v0 && v2 != v1) vertFaceCount[v2]++;
        }
        int curOffset = 0;
        for (int v = 0; v < nVerts; v++) {
            vertFaceOffset[v] = curOffset;
            curOffset += vertFaceCount[v];
        }
        vertFaceOffset[nVerts] = curOffset;
        System.arraycopy(vertFaceOffset, 0, vertFaceCursor, 0, nVerts);
        for (int f = 0; f < nFaces; f++) {
            if (!mesh.faceActive[f]) continue;
            int e = mesh.faceHalfEdge[f];
            int v0 = mesh.edgeOrigin[e];
            int v1 = mesh.edgeOrigin[mesh.edgeNext[e]];
            int v2 = mesh.edgeOrigin[mesh.edgePrev[e]];
            if (v0 >= 0 && v0 < nVerts) vertFaceList[vertFaceCursor[v0]++] = f;
            if (v1 >= 0 && v1 < nVerts && v1 != v0) vertFaceList[vertFaceCursor[v1]++] = f;
            if (v2 >= 0 && v2 < nVerts && v2 != v0 && v2 != v1) vertFaceList[vertFaceCursor[v2]++] = f;
        }
    }

    /** Maximum substeps one direct step() call may schedule — matches V1 CORE_CLOTH_STEP (G1-CONTRACT §6). */
    public static final int MAX_SUBSTEPS = 4096;

    public void step(double dt) {
        if (dt <= 0 || !Double.isFinite(dt)) return;
        collisionQueries=0;separationReuses=0;

        int steps = Math.max(1, (int) Math.ceil(dt * 60.0));
        if (steps > MAX_SUBSTEPS)
            throw new CoreException("CORE_MESH_STEP", "cloth",
                    "Cloth substep budget exceeded (dt=" + dt + " requires " + steps + " substeps, max " + MAX_SUBSTEPS + ")");
        double h = dt / steps;
        for (int s = 0; s < steps; s++) {
            double t0 = (double) s / steps;
            double t1 = (double) (s + 1) / steps;
            substep(h, t0, t1);
        }
    }

    public long nanoPredict, nanoConstraints, nanoCollisions;
    public void resetProfiling() {
        nanoPredict = 0; nanoConstraints = 0; nanoCollisions = 0;
        nanoVertScan = 0; nanoFaceScan = 0; nanoUnresolved = 0;
        faceHintHits = 0; faceHintMisses = 0;
        vertexHintHits = 0; vertexHintMisses = 0;
        for (int i = 0; i < colliders.size(); i++) {
            colliders.get(i).ccdWorkspace.resetPathCounters();
        }
        if (expandedColliders != null) {
            for (V2ContinuousCollider c : expandedColliders) {
                if (c != null) c.ccdWorkspace.resetPathCounters();
            }
        }
        if (selfCollision != null) {
            selfCollision.resetProfiling();
        }
    }

    public long[] ccdPathCounters() {
        long[] result = new long[7];
        for (int i = 0; i < colliders.size(); i++) {
            accumulateCounters(colliders.get(i).ccdWorkspace, result);
        }
        if (expandedColliders != null) {
            for (V2ContinuousCollider c : expandedColliders) {
                if (c != null) accumulateCounters(c.ccdWorkspace, result);
            }
        }
        if (selfCollision != null) {
            accumulateCounters(selfCollision.workspace(), result);
        }
        return result;
    }

    private static void accumulateCounters(dev.archetype.vfx.core.v2.collision.ContinuousCapsuleWorkspace w, long[] out) {
        if (w == null) return;
        out[0] += w.pathAabb;
        out[1] += w.pathImmContact;
        out[2] += w.pathSeparatedUntil;
        out[3] += w.pathFallthrough;
        out[4] += w.finalContact;
        out[5] += w.finalSeparated;
        out[6] += w.finalUnresolved;
    }

    public void substep(double dt, double t0, double t1) {
        long tA = System.nanoTime();
        substepPredict(dt);
        resetLambdas();
        long tB = System.nanoTime();
        nanoPredict += (tB - tA);

        double invDt2 = 1.0 / (dt * dt);
        double stretchAlpha = stretchCompliance * invDt2;
        double bendAlpha = bendCompliance * invDt2;
        double shearAlpha = shearCompliance * invDt2;

        for (int iter = 0; iter < iterations; iter++) {
            solveConstraintsIteration(stretchAlpha, shearAlpha, bendAlpha);
        }
        if (selfCollisionThickness > 0.0) {
            selfCollision.solve(selfCollisionThickness, selfCollisionFriction);
        }
        long tC = System.nanoTime();
        nanoConstraints += (tC - tB);

        substepResolveCollisions(dt, t0, t1);
        long tD = System.nanoTime();
        nanoCollisions += (tD - tC);

        substepUpdateVelocities(dt);
    }

    public void substepPredict(double dt) {
        int nVerts = mesh.vertexCount;
        double dampFactor = Math.exp(-damping * dt);
        simulationTime += dt;

        // 1. Aerodynamic Drag and Lift applied to velocities before position integration
        if ((drag > 0 || lift > 0) && mesh.faceCount > 0) {
            applyAerodynamics(dt);
        }

        // 2. External forces & Semi-implicit Euler
        for (int i = 0; i < nVerts; i++) {
            if (!mesh.vertexActive[i] || mesh.isPinned[i] || mesh.invMass[i] <= 0) continue;

            mesh.prevX[i] = mesh.posX[i];
            mesh.prevY[i] = mesh.posY[i];
            mesh.prevZ[i] = mesh.posZ[i];

            if (!forceFields.isEmpty()) {
                ForceFieldSampler.accelerationInto(forceFields, mesh.posX[i]-fieldOriginX, mesh.posY[i]-fieldOriginY, mesh.posZ[i]-fieldOriginZ,
                        simulationTime, fieldScratch, noiseScratch, false);
                mesh.velX[i] += fieldScratch[0] * dt;
                mesh.velY[i] += fieldScratch[1] * dt;
                mesh.velZ[i] += fieldScratch[2] * dt;
            }

            mesh.velX[i] = (mesh.velX[i] + gravX * dt) * dampFactor;
            mesh.velY[i] = (mesh.velY[i] + gravY * dt) * dampFactor;
            mesh.velZ[i] = (mesh.velZ[i] + gravZ * dt) * dampFactor;

            mesh.posX[i] += mesh.velX[i] * dt;
            mesh.posY[i] += mesh.velY[i] * dt;
            mesh.posZ[i] += mesh.velZ[i] * dt;
        }

        // Check dynamic strain rupture
        if (tearStrain > 0.0) {
            checkAndApplyRupture();
        }
        prepareContactState();
    }

    public void resetLambdas() {
        Arrays.fill(constraintLambda, 0, constraintCount, 0.0);
        Arrays.fill(hingeLambda, 0, hingeCount, 0.0);
    }

    public void solveConstraintsIteration(double stretchAlpha, double bendAlpha) {
        solveConstraintsIteration(stretchAlpha, stretchAlpha, bendAlpha);
    }

    /** Solves one Gauss-Seidel pass: structural edges use stretch stiffness, quad diagonals use shear stiffness. */
    public void solveConstraintsIteration(double stretchAlpha, double shearAlpha, double bendAlpha) {
        // Distance constraints
        for (int c = 0; c < constraintCount; c++) {
            int a = constraintEdgeA[c];
            int b = constraintEdgeB[c];
            double rest = constraintRestLength[c];

            double dX = mesh.posX[b] - mesh.posX[a];
            double dY = mesh.posY[b] - mesh.posY[a];
            double dZ = mesh.posZ[b] - mesh.posZ[a];
            double currentDist = Math.sqrt(dX * dX + dY * dY + dZ * dZ);

            if (currentDist < 1e-12) continue;

            double wA = mesh.invMass[a];
            double wB = mesh.invMass[b];
            double wSum = wA + wB;
            if (wSum <= 0) continue;

            double alpha = constraintIsShear[c] ? shearAlpha : stretchAlpha;
            double cVal = currentDist - rest;
            double denom = wSum + alpha;
            if (denom <= 1e-12) continue;
            double dLambda = (-cVal - alpha * constraintLambda[c]) / denom;
            if (!Double.isFinite(dLambda)) continue;
            constraintLambda[c] += dLambda;

            double scale = dLambda / currentDist;
            if (!Double.isFinite(scale)) continue;
            mesh.posX[a] -= wA * dX * scale;
            mesh.posY[a] -= wA * dY * scale;
            mesh.posZ[a] -= wA * dZ * scale;

            mesh.posX[b] += wB * dX * scale;
            mesh.posY[b] += wB * dY * scale;
            mesh.posZ[b] += wB * dZ * scale;
        }

        // Dihedral bending constraints
        if (bendCompliance < 1000.0 && hingeCount > 0) {
            for (int h = 0; h < hingeCount; h++) {
                solveHinge(h, bendAlpha);
            }
        }
    }

    public void substepResolveCollisions(double dt, double t0, double t1) {
        // Capacity and contact flags belong to the substep, even without colliders.
        resolveCollisions(dt, t0, t1);
    }

    public void substepUpdateVelocities(double dt) {
        double invDt = 1.0 / dt;
        int nVerts = mesh.vertexCount;
        for (int i = 0; i < nVerts; i++) {
            if (!mesh.vertexActive[i] || mesh.isPinned[i] || mesh.invMass[i] <= 0) continue;
            if (hasContactVel[i]) continue;

            mesh.velX[i] = (mesh.posX[i] - mesh.prevX[i]) * invDt;
            mesh.velY[i] = (mesh.posY[i] - mesh.prevY[i]) * invDt;
            mesh.velZ[i] = (mesh.posZ[i] - mesh.prevZ[i]) * invDt;
        }

        finishSubstep();
    }

    void finishSubstep() {
        if (tearStrain > 0.0) checkAndApplyRupture();
    }

    public void prepareContactState() {
        int capVerts = Math.max(mesh.vertexCount + 128, mesh.capacityVertices());
        int capFaces = Math.max(mesh.faceCount + 128, mesh.capacityFaces());
        int nVerts = mesh.vertexCount;
        int nFaces = mesh.faceCount;
        if (hasContactVel.length < capVerts) {
            int newCap = capVerts + 128;
            hasContactVel = new boolean[newCap];
            currX = new double[newCap];
            currY = new double[newCap];
            currZ = new double[newCap];
            targetX = new double[newCap];
            targetY = new double[newCap];
            targetZ = new double[newCap];
            vertBounceCount = new int[newCap];
            vertLastCol = new int[newCap];
        }
        if (faceBounceCount.length < capFaces) {
            int newCap = capFaces + 128;
            faceBounceCount = new int[newCap];
            faceLastCol = new int[newCap];
        }
        if (vertBouncedAtTau.length < capVerts) {
            vertBouncedAtTau = new boolean[capVerts + 128];
        }
        if (candidateVerts.length < capVerts) {
            candidateVerts = new int[capVerts + 128];
        }
        if (faceBouncedAtTau.length < capFaces) {
            faceBouncedAtTau = new boolean[capFaces + 128];
        }
        if (candidateFaces.length < capFaces) {
            candidateFaces = new int[capFaces + 128];
        }
        if (batchType.length < capFaces + 128) {
            int newCap = capFaces + 128;
            batchType = new int[newCap];
            batchIndex = new int[newCap];
            batchCol = new int[newCap];
            batchTStep = new double[newCap];
            batchResult = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult[newCap];
            for (int i = 0; i < newCap; i++) {
                batchResult[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
            }
        }
        if (vertUsedInBatch.length < capVerts + 128) {
            vertUsedInBatch = new boolean[capVerts + 128];
        }
        int numColliders = colliders.size();
        boolean colliderCountChanged = separationColliderCount != numColliders;
        separationColliderCount = numColliders;
        int vertexEntries = capVerts * numColliders, faceEntries = capFaces * numColliders;
        if (separatedVertices.length < vertexEntries) separatedVertices = new boolean[vertexEntries + 256];
        if (separatedFaces.length < faceEntries) separatedFaces = new boolean[faceEntries + 256];
        int oldVertexContactsLen = vertexContacts.length;
        if (vertexContacts.length < vertexEntries) {
            vertexContacts = Arrays.copyOf(vertexContacts, vertexEntries + 256);
            for (int i = oldVertexContactsLen; i < vertexContacts.length; i++) {
                vertexContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
            }
        }
        for (int i = 0; i < vertexContacts.length; i++) {
            if (vertexContacts[i] == null) vertexContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
        }
        int oldFaceContactsLen = faceContacts.length;
        if (faceContacts.length < faceEntries) {
            faceContacts = Arrays.copyOf(faceContacts, faceEntries + 256);
            for (int i = oldFaceContactsLen; i < faceContacts.length; i++) {
                faceContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
            }
        }
        for (int i = 0; i < faceContacts.length; i++) {
            if (faceContacts[i] == null) faceContacts[i] = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
        }
        if (vertexQueryTime.length < vertexEntries) vertexQueryTime = new double[vertexEntries + 256];
        if (faceQueryTime.length < faceEntries) faceQueryTime = new double[faceEntries + 256];
        if (faceHasHint.length < faceEntries) {
            int newCap = faceEntries + 256;
            faceHasHint = Arrays.copyOf(faceHasHint, newCap);
            faceHintNx = Arrays.copyOf(faceHintNx, newCap);
            faceHintNy = Arrays.copyOf(faceHintNy, newCap);
            faceHintNz = Arrays.copyOf(faceHintNz, newCap);
        }
        if (vertexHasHint.length < vertexEntries) {
            int newCap = vertexEntries + 256;
            vertexHasHint = Arrays.copyOf(vertexHasHint, newCap);
            vertexHintNx = Arrays.copyOf(vertexHintNx, newCap);
            vertexHintNy = Arrays.copyOf(vertexHintNy, newCap);
            vertexHintNz = Arrays.copyOf(vertexHintNz, newCap);
        }
        if (colliderCountChanged) {
            clearSeparationHints();
        }
        int activeVertexEntries = nVerts * numColliders;
        int activeFaceEntries = nFaces * numColliders;
        Arrays.fill(vertexQueryTime, 0, activeVertexEntries, Double.NaN);
        Arrays.fill(faceQueryTime, 0, activeFaceEntries, Double.NaN);
        for (int i = 0; i < activeVertexEntries; i++) {
            vertexContacts[i].reset();
        }
        for (int i = 0; i < activeFaceEntries; i++) {
            faceContacts[i].reset();
        }
        Arrays.fill(separatedVertices, 0, activeVertexEntries, false);
        Arrays.fill(separatedFaces, 0, activeFaceEntries, false);
        if (colliderMinX.length < numColliders) {
            int newCap = numColliders + 16;
            colliderMinX = new double[newCap];
            colliderMaxX = new double[newCap];
            colliderMinY = new double[newCap];
            colliderMaxY = new double[newCap];
            colliderMinZ = new double[newCap];
            colliderMaxZ = new double[newCap];
        }

        Arrays.fill(hasContactVel, 0, nVerts, false);
        Arrays.fill(vertBounceCount, 0, nVerts, 0);
        Arrays.fill(vertLastCol, 0, nVerts, -1);
        Arrays.fill(faceBounceCount, 0, nFaces, 0);
        Arrays.fill(faceLastCol, 0, nFaces, -1);
    }

    private void resolveUnresolvedBarriers(double colT0, double colT1, double remPhysDt,
                                           double allColMinX, double allColMaxX,
                                           double allColMinY, double allColMaxY,
                                           double allColMinZ, double allColMaxZ,
                                           int numColliders) {
        int nVerts = mesh.vertexCount;
        int nFaces = mesh.faceCount;

        for (int vi = 0; vi < candidateVertCount; vi++) {
            int v = candidateVerts[vi];
            if (!mesh.vertexActive[v] || mesh.isPinned[v] || mesh.invMass[v] <= 0) continue;
            double vx0 = currX[v], vx1 = targetX[v];
            double vMinX = (vx0 < vx1) ? vx0 : vx1;
            double vMaxX = (vx0 < vx1) ? vx1 : vx0;
            if (vMinX > allColMaxX || vMaxX < allColMinX) continue;

            double vy0 = currY[v], vy1 = targetY[v];
            double vMinY = (vy0 < vy1) ? vy0 : vy1;
            double vMaxY = (vy0 < vy1) ? vy1 : vy0;
            if (vMinY > allColMaxY || vMaxY < allColMinY) continue;

            double vz0 = currZ[v], vz1 = targetZ[v];
            double vMinZ = (vz0 < vz1) ? vz0 : vz1;
            double vMaxZ = (vz0 < vz1) ? vz1 : vz0;
            if (vMinZ > allColMaxZ || vMaxZ < allColMinZ) continue;

            for (int c = 0; c < numColliders; c++) {
                if (numColliders > 1) {
                    if (vMinX > colliderMaxX[c] || vMaxX < colliderMinX[c] ||
                        vMinY > colliderMaxY[c] || vMaxY < colliderMinY[c] ||
                        vMinZ > colliderMaxZ[c] || vMaxZ < colliderMinZ[c]) {
                        continue;
                    }
                }
                int entry = v * separationColliderCount + c;
                if (reuseCollisionQueries && separatedVertices[entry]) {
                    separationReuses++;
                    continue;
                }
                if (!acceptsCollider(v, c, false)) continue;
                V2ContinuousCollider collider = collisionCollider(c, v, false, colT0, colT1);
                if (!collider.fastVertexBroadphaseCheck(currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v], 0.0)) {
                    continue;
                }
                dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res = queryVertexCollision(v,c,collider,colT0,colT1);
                if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) {
                    if (collider.isContactApproaching(currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v], colT0, colT1, remPhysDt, res)) {
                        collider.computeVertexResponse(
                                currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v],
                                colT0, colT1, remPhysDt, res, vertexResponseScratch);
                        double contactX = vertexResponseScratch[0];
                        double contactY = vertexResponseScratch[1];
                        double contactZ = vertexResponseScratch[2];
                        double postVx = vertexResponseScratch[3];
                        double postVy = vertexResponseScratch[4];
                        double postVz = vertexResponseScratch[5];
                        notifyContact(v, c, -1, postVx, postVy, postVz, remPhysDt);
                        targetX[v] = contactX;
                        targetY[v] = contactY;
                        targetZ[v] = contactZ;
                        mesh.posX[v] = contactX;
                        mesh.posY[v] = contactY;
                        mesh.posZ[v] = contactZ;
                        mesh.velX[v] = postVx;
                        mesh.velY[v] = postVy;
                        mesh.velZ[v] = postVz;
                        hasContactVel[v] = true;
                    }
                } else if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.UNRESOLVED) {
                    collider.applyUnresolvedVertexBarrier(
                            mesh, v, currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v], colT0, colT1);
                    invalidateSeparation(v);
                    targetX[v] = mesh.posX[v];
                    targetY[v] = mesh.posY[v];
                    targetZ[v] = mesh.posZ[v];
                }
            }
        }

        for (int fi = 0; fi < candidateFaceCount; fi++) {
            int f = candidateFaces[fi];
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];
            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            double fMinX = currX[v0];
            double fMaxX = fMinX;
            if (currX[v1] < fMinX) fMinX = currX[v1]; else if (currX[v1] > fMaxX) fMaxX = currX[v1];
            if (currX[v2] < fMinX) fMinX = currX[v2]; else if (currX[v2] > fMaxX) fMaxX = currX[v2];
            if (targetX[v0] < fMinX) fMinX = targetX[v0]; else if (targetX[v0] > fMaxX) fMaxX = targetX[v0];
            if (targetX[v1] < fMinX) fMinX = targetX[v1]; else if (targetX[v1] > fMaxX) fMaxX = targetX[v1];
            if (targetX[v2] < fMinX) fMinX = targetX[v2]; else if (targetX[v2] > fMaxX) fMaxX = targetX[v2];
            if (fMinX > allColMaxX || fMaxX < allColMinX) continue;

            double fMinY = currY[v0];
            double fMaxY = fMinY;
            if (currY[v1] < fMinY) fMinY = currY[v1]; else if (currY[v1] > fMaxY) fMaxY = currY[v1];
            if (currY[v2] < fMinY) fMinY = currY[v2]; else if (currY[v2] > fMaxY) fMaxY = currY[v2];
            if (targetY[v0] < fMinY) fMinY = targetY[v0]; else if (targetY[v0] > fMaxY) fMaxY = targetY[v0];
            if (targetY[v1] < fMinY) fMinY = targetY[v1]; else if (targetY[v1] > fMaxY) fMaxY = targetY[v1];
            if (targetY[v2] < fMinY) fMinY = targetY[v2]; else if (targetY[v2] > fMaxY) fMaxY = targetY[v2];
            if (fMinY > allColMaxY || fMaxY < allColMinY) continue;

            double fMinZ = currZ[v0];
            double fMaxZ = fMinZ;
            if (currZ[v1] < fMinZ) fMinZ = currZ[v1]; else if (currZ[v1] > fMaxZ) fMaxZ = currZ[v1];
            if (currZ[v2] < fMinZ) fMinZ = currZ[v2]; else if (currZ[v2] > fMaxZ) fMaxZ = currZ[v2];
            if (targetZ[v0] < fMinZ) fMinZ = targetZ[v0]; else if (targetZ[v0] > fMaxZ) fMaxZ = targetZ[v0];
            if (targetZ[v1] < fMinZ) fMinZ = targetZ[v1]; else if (targetZ[v1] > fMaxZ) fMaxZ = targetZ[v1];
            if (targetZ[v2] < fMinZ) fMinZ = targetZ[v2]; else if (targetZ[v2] > fMaxZ) fMaxZ = targetZ[v2];
            if (fMinZ > allColMaxZ || fMaxZ < allColMinZ) continue;

            for (int c = 0; c < numColliders; c++) {
                if (numColliders > 1) {
                    if (fMinX > colliderMaxX[c] || fMaxX < colliderMinX[c] ||
                        fMinY > colliderMaxY[c] || fMaxY < colliderMinY[c] ||
                        fMinZ > colliderMaxZ[c] || fMaxZ < colliderMinZ[c]) {
                        continue;
                    }
                }
                int entry = f * separationColliderCount + c;
                if (reuseCollisionQueries && separatedFaces[entry]) {
                    separationReuses++;
                    continue;
                }
                if (!acceptsCollider(f, c, true)) continue;
                V2ContinuousCollider collider = collisionCollider(c, f, true, colT0, colT1);
                if (!collider.fastTriangleBroadphaseCheck(
                        currX[v0], currY[v0], currZ[v0],
                        currX[v1], currY[v1], currZ[v1],
                        currX[v2], currY[v2], currZ[v2],
                        targetX[v0], targetY[v0], targetZ[v0],
                        targetX[v1], targetY[v1], targetZ[v1],
                        targetX[v2], targetY[v2], targetZ[v2],
                        0.0)) {
                    continue;
                }
                dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res = queryFaceCollision(f,c,v0,v1,v2,collider,colT0,colT1);
                if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) {
                    if (collider.isTriangleContactApproaching(
                            currX[v0], currY[v0], currZ[v0],
                            currX[v1], currY[v1], currZ[v1],
                            currX[v2], currY[v2], currZ[v2],
                            targetX[v0], targetY[v0], targetZ[v0],
                            targetX[v1], targetY[v1], targetZ[v1],
                            targetX[v2], targetY[v2], targetZ[v2],
                            colT0, colT1, remPhysDt, res)) {
                        collider.computeTriangleResponse(
                                currX[v0], currY[v0], currZ[v0],
                                currX[v1], currY[v1], currZ[v1],
                                currX[v2], currY[v2], currZ[v2],
                                targetX[v0], targetY[v0], targetZ[v0],
                                targetX[v1], targetY[v1], targetZ[v1],
                                targetX[v2], targetY[v2], targetZ[v2],
                                colT0, colT1, remPhysDt, res,
                                mesh, v0, v1, v2, triangleResponseScratch);
                        if (!mesh.isPinned[v0] && mesh.invMass[v0] > 0) {
                            notifyContact(v0, c, f, triangleResponseScratch[3], triangleResponseScratch[4], triangleResponseScratch[5], remPhysDt);
                            targetX[v0] = triangleResponseScratch[0];
                            targetY[v0] = triangleResponseScratch[1];
                            targetZ[v0] = triangleResponseScratch[2];
                            mesh.posX[v0] = targetX[v0]; mesh.posY[v0] = targetY[v0]; mesh.posZ[v0] = targetZ[v0];
                            mesh.velX[v0] = triangleResponseScratch[3]; mesh.velY[v0] = triangleResponseScratch[4]; mesh.velZ[v0] = triangleResponseScratch[5];
                            hasContactVel[v0] = true;
                        }
                        if (v1 != v0 && !mesh.isPinned[v1] && mesh.invMass[v1] > 0) {
                            notifyContact(v1, c, f, triangleResponseScratch[12], triangleResponseScratch[13], triangleResponseScratch[14], remPhysDt);
                            targetX[v1] = triangleResponseScratch[9];
                            targetY[v1] = triangleResponseScratch[10];
                            targetZ[v1] = triangleResponseScratch[11];
                            mesh.posX[v1] = targetX[v1]; mesh.posY[v1] = targetY[v1]; mesh.posZ[v1] = targetZ[v1];
                            mesh.velX[v1] = triangleResponseScratch[12]; mesh.velY[v1] = triangleResponseScratch[13]; mesh.velZ[v1] = triangleResponseScratch[14];
                            hasContactVel[v1] = true;
                        }
                        if (v2 != v0 && v2 != v1 && !mesh.isPinned[v2] && mesh.invMass[v2] > 0) {
                            notifyContact(v2, c, f, triangleResponseScratch[21], triangleResponseScratch[22], triangleResponseScratch[23], remPhysDt);
                            targetX[v2] = triangleResponseScratch[18];
                            targetY[v2] = triangleResponseScratch[19];
                            targetZ[v2] = triangleResponseScratch[20];
                            mesh.posX[v2] = targetX[v2]; mesh.posY[v2] = targetY[v2]; mesh.posZ[v2] = targetZ[v2];
                            mesh.velX[v2] = triangleResponseScratch[21]; mesh.velY[v2] = triangleResponseScratch[22]; mesh.velZ[v2] = triangleResponseScratch[23];
                            hasContactVel[v2] = true;
                        }
                    }
                } else if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.UNRESOLVED) {
                    collider.applyUnresolvedTriangleBarrier(
                            mesh, v0, v1, v2,
                            currX[v0], currY[v0], currZ[v0],
                            currX[v1], currY[v1], currZ[v1],
                            currX[v2], currY[v2], currZ[v2],
                            targetX[v0], targetY[v0], targetZ[v0],
                            targetX[v1], targetY[v1], targetZ[v1],
                            targetX[v2], targetY[v2], targetZ[v2],
                            res);
                    invalidateSeparation(v0);
                    if (v1!=v0) invalidateSeparation(v1);
                    if (v2!=v0 && v2!=v1) invalidateSeparation(v2);
                    targetX[v0] = mesh.posX[v0]; targetY[v0] = mesh.posY[v0]; targetZ[v0] = mesh.posZ[v0];
                    targetX[v1] = mesh.posX[v1]; targetY[v1] = mesh.posY[v1]; targetZ[v1] = mesh.posZ[v1];
                    targetX[v2] = mesh.posX[v2]; targetY[v2] = mesh.posY[v2]; targetZ[v2] = mesh.posZ[v2];
                }
            }
        }
    }

    private void applyVertexResponse(int v, int bestCol, double colT0, double colT1, double remPhysDt,
                                      dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res) {
        vertLastCol[v] = bestCol;
        vertBounceCount[v]++;
        V2ContinuousCollider bestCollider = collisionCollider(bestCol, v, false, colT0, colT1);
        bestCollider.computeColliderEndpoints(colT0, colT1);
        bestCollider.computeVertexResponse(
                currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v],
                colT0, colT1, remPhysDt, res, vertexResponseScratch);

        double contactX = vertexResponseScratch[0];
        double contactY = vertexResponseScratch[1];
        double contactZ = vertexResponseScratch[2];

        double postVx = vertexResponseScratch[3];
        double postVy = vertexResponseScratch[4];
        double postVz = vertexResponseScratch[5];

        notifyContact(v, bestCol, -1, postVx, postVy, postVz, remPhysDt);

        hasContactVel[v] = true;
        mesh.velX[v] = postVx;
        mesh.velY[v] = postVy;
        mesh.velZ[v] = postVz;

        currX[v] = contactX;
        currY[v] = contactY;
        currZ[v] = contactZ;

        if (vertBounceCount[v] >= 16) {
            targetX[v] = contactX;
            targetY[v] = contactY;
            targetZ[v] = contactZ;
        } else {
            targetX[v] = vertexResponseScratch[6];
            targetY[v] = vertexResponseScratch[7];
            targetZ[v] = vertexResponseScratch[8];
        }
        mesh.posX[v] = targetX[v];
        mesh.posY[v] = targetY[v];
        mesh.posZ[v] = targetZ[v];
    }

    private void applyTriangleResponse(int f, int bestCol, double colT0, double colT1, double remPhysDt,
                                        dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res) {
        faceLastCol[f] = bestCol;
        faceBounceCount[f]++;
        boolean clampFace = (faceBounceCount[f] >= 16);

        int e0 = mesh.faceHalfEdge[f];
        int e1 = mesh.edgeNext[e0];
        int e2 = mesh.edgeNext[e1];

        int v0 = mesh.edgeOrigin[e0];
        int v1 = mesh.edgeOrigin[e1];
        int v2 = mesh.edgeOrigin[e2];

        V2ContinuousCollider bestCollider = collisionCollider(bestCol, f, true, colT0, colT1);
        bestCollider.computeColliderEndpoints(colT0, colT1);

        bestCollider.computeTriangleResponse(
                currX[v0], currY[v0], currZ[v0],
                currX[v1], currY[v1], currZ[v1],
                currX[v2], currY[v2], currZ[v2],
                targetX[v0], targetY[v0], targetZ[v0],
                targetX[v1], targetY[v1], targetZ[v1],
                targetX[v2], targetY[v2], targetZ[v2],
                colT0, colT1, remPhysDt, res,
                mesh, v0, v1, v2, triangleResponseScratch);

        if (!mesh.isPinned[v0] && mesh.invMass[v0] > 0) {
            notifyContact(v0, bestCol, f, triangleResponseScratch[3], triangleResponseScratch[4], triangleResponseScratch[5], remPhysDt);
            hasContactVel[v0] = true;
            mesh.velX[v0] = triangleResponseScratch[3];
            mesh.velY[v0] = triangleResponseScratch[4];
            mesh.velZ[v0] = triangleResponseScratch[5];
            currX[v0] = triangleResponseScratch[0];
            currY[v0] = triangleResponseScratch[1];
            currZ[v0] = triangleResponseScratch[2];
            if (clampFace) {
                targetX[v0] = currX[v0];
                targetY[v0] = currY[v0];
                targetZ[v0] = currZ[v0];
            } else {
                targetX[v0] = triangleResponseScratch[6];
                targetY[v0] = triangleResponseScratch[7];
                targetZ[v0] = triangleResponseScratch[8];
            }
            mesh.posX[v0] = targetX[v0];
            mesh.posY[v0] = targetY[v0];
            mesh.posZ[v0] = targetZ[v0];
        }
        if (v1 != v0 && !mesh.isPinned[v1] && mesh.invMass[v1] > 0) {
            notifyContact(v1, bestCol, f, triangleResponseScratch[12], triangleResponseScratch[13], triangleResponseScratch[14], remPhysDt);
            hasContactVel[v1] = true;
            mesh.velX[v1] = triangleResponseScratch[12];
            mesh.velY[v1] = triangleResponseScratch[13];
            mesh.velZ[v1] = triangleResponseScratch[14];
            currX[v1] = triangleResponseScratch[9];
            currY[v1] = triangleResponseScratch[10];
            currZ[v1] = triangleResponseScratch[11];
            if (clampFace) {
                targetX[v1] = currX[v1];
                targetY[v1] = currY[v1];
                targetZ[v1] = currZ[v1];
            } else {
                targetX[v1] = triangleResponseScratch[15];
                targetY[v1] = triangleResponseScratch[16];
                targetZ[v1] = triangleResponseScratch[17];
            }
            mesh.posX[v1] = targetX[v1];
            mesh.posY[v1] = targetY[v1];
            mesh.posZ[v1] = targetZ[v1];
        }
        if (v2 != v0 && v2 != v1 && !mesh.isPinned[v2] && mesh.invMass[v2] > 0) {
            notifyContact(v2, bestCol, f, triangleResponseScratch[21], triangleResponseScratch[22], triangleResponseScratch[23], remPhysDt);
            hasContactVel[v2] = true;
            mesh.velX[v2] = triangleResponseScratch[21];
            mesh.velY[v2] = triangleResponseScratch[22];
            mesh.velZ[v2] = triangleResponseScratch[23];
            currX[v2] = triangleResponseScratch[18];
            currY[v2] = triangleResponseScratch[19];
            currZ[v2] = triangleResponseScratch[20];
            if (clampFace) {
                targetX[v2] = currX[v2];
                targetY[v2] = currY[v2];
                targetZ[v2] = currZ[v2];
            } else {
                targetX[v2] = triangleResponseScratch[24];
                targetY[v2] = triangleResponseScratch[25];
                targetZ[v2] = triangleResponseScratch[26];
            }
            mesh.posX[v2] = targetX[v2];
            mesh.posY[v2] = targetY[v2];
            mesh.posZ[v2] = targetZ[v2];
        }
    }

    public long nanoVertScan, nanoFaceScan, nanoUnresolved;
    private void resolveCollisions(double dt, double t0, double t1) {
        prepareContactState();
        int nVerts = mesh.vertexCount;
        int nFaces = mesh.faceCount;

        int numColliders = colliders.size();
        if (numColliders == 0) return;

        // Initialize vertex linear trajectories on [0, 1]
        for (int v = 0; v < nVerts; v++) {
            if (mesh.vertexActive[v]) {
                currX[v] = mesh.prevX[v];
                currY[v] = mesh.prevY[v];
                currZ[v] = mesh.prevZ[v];
                targetX[v] = mesh.posX[v];
                targetY[v] = mesh.posY[v];
                targetZ[v] = mesh.posZ[v];
            }
        }

        // Substep broadphase candidate filtering against colliders on [t0, t1]
        for (int c = 0; c < numColliders; c++) {
            colliders.get(c).computeSweptAabb(t0, t1, maxExtraRadius + 0.05,
                    colliderMinX, colliderMaxX, colliderMinY, colliderMaxY, colliderMinZ, colliderMaxZ, c);
        }
        double subColMinX = colliderMinX[0], subColMaxX = colliderMaxX[0];
        double subColMinY = colliderMinY[0], subColMaxY = colliderMaxY[0];
        double subColMinZ = colliderMinZ[0], subColMaxZ = colliderMaxZ[0];
        for (int c = 1; c < numColliders; c++) {
            if (colliderMinX[c] < subColMinX) subColMinX = colliderMinX[c];
            if (colliderMaxX[c] > subColMaxX) subColMaxX = colliderMaxX[c];
            if (colliderMinY[c] < subColMinY) subColMinY = colliderMinY[c];
            if (colliderMaxY[c] > subColMaxY) subColMaxY = colliderMaxY[c];
            if (colliderMinZ[c] < subColMinZ) subColMinZ = colliderMinZ[c];
            if (colliderMaxZ[c] > subColMaxZ) subColMaxZ = colliderMaxZ[c];
        }

        candidateVertCount = 0;
        candidateFaceCount = 0;
        for (int v = 0; v < nVerts; v++) {
            if (!mesh.vertexActive[v] || mesh.isPinned[v] || mesh.invMass[v] <= 0) continue;
            double vx0 = currX[v], vx1 = targetX[v];
            double vMinX = (vx0 < vx1) ? vx0 : vx1;
            double vMaxX = (vx0 < vx1) ? vx1 : vx0;
            if (vMinX > subColMaxX || vMaxX < subColMinX) continue;
            double vy0 = currY[v], vy1 = targetY[v];
            double vMinY = (vy0 < vy1) ? vy0 : vy1;
            double vMaxY = (vy0 < vy1) ? vy1 : vy0;
            if (vMinY > subColMaxY || vMaxY < subColMinY) continue;
            double vz0 = currZ[v], vz1 = targetZ[v];
            double vMinZ = (vz0 < vz1) ? vz0 : vz1;
            double vMaxZ = (vz0 < vz1) ? vz1 : vz0;
            if (vMinZ > subColMaxZ || vMaxZ < subColMinZ) continue;
            candidateVerts[candidateVertCount++] = v;
        }

        for (int f = 0; f < nFaces; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];
            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            double fMinX = currX[v0];
            double fMaxX = fMinX;
            if (currX[v1] < fMinX) fMinX = currX[v1]; else if (currX[v1] > fMaxX) fMaxX = currX[v1];
            if (currX[v2] < fMinX) fMinX = currX[v2]; else if (currX[v2] > fMaxX) fMaxX = currX[v2];
            if (targetX[v0] < fMinX) fMinX = targetX[v0]; else if (targetX[v0] > fMaxX) fMaxX = targetX[v0];
            if (targetX[v1] < fMinX) fMinX = targetX[v1]; else if (targetX[v1] > fMaxX) fMaxX = targetX[v1];
            if (targetX[v2] < fMinX) fMinX = targetX[v2]; else if (targetX[v2] > fMaxX) fMaxX = targetX[v2];
            if (fMinX > subColMaxX || fMaxX < subColMinX) continue;

            double fMinY = currY[v0];
            double fMaxY = fMinY;
            if (currY[v1] < fMinY) fMinY = currY[v1]; else if (currY[v1] > fMaxY) fMaxY = currY[v1];
            if (currY[v2] < fMinY) fMinY = currY[v2]; else if (currY[v2] > fMaxY) fMaxY = currY[v2];
            if (targetY[v0] < fMinY) fMinY = targetY[v0]; else if (targetY[v0] > fMaxY) fMaxY = targetY[v0];
            if (targetY[v1] < fMinY) fMinY = targetY[v1]; else if (targetY[v1] > fMaxY) fMaxY = targetY[v1];
            if (targetY[v2] < fMinY) fMinY = targetY[v2]; else if (targetY[v2] > fMaxY) fMaxY = targetY[v2];
            if (fMinY > subColMaxY || fMaxY < subColMinY) continue;

            double fMinZ = currZ[v0];
            double fMaxZ = fMinZ;
            if (currZ[v1] < fMinZ) fMinZ = currZ[v1]; else if (currZ[v1] > fMaxZ) fMaxZ = currZ[v1];
            if (currZ[v2] < fMinZ) fMinZ = currZ[v2]; else if (currZ[v2] > fMaxZ) fMaxZ = currZ[v2];
            if (targetZ[v0] < fMinZ) fMinZ = targetZ[v0]; else if (targetZ[v0] > fMaxZ) fMaxZ = targetZ[v0];
            if (targetZ[v1] < fMinZ) fMinZ = targetZ[v1]; else if (targetZ[v1] > fMaxZ) fMaxZ = targetZ[v1];
            if (targetZ[v2] < fMinZ) fMinZ = targetZ[v2]; else if (targetZ[v2] > fMaxZ) fMaxZ = targetZ[v2];
            if (fMinZ > subColMaxZ || fMaxZ < subColMinZ) continue;

            candidateFaces[candidateFaceCount++] = f;
        }

        if (candidateVertCount == 0 && candidateFaceCount == 0) {
            return;
        }

        // Unified chronological event loop across all active vertices and faces
        double tau = 0.0;
        final int MAX_VERT_BOUNCES = 16;
        final int MAX_FACE_BOUNCES = 16;
        final int MAX_GLOBAL_EVENTS = Math.max(1,Math.min(64,collisionEventBudget));
        boolean resolvedAllBarriers = false;

        for (int event = 0; event < MAX_GLOBAL_EVENTS; event++) {
            if (tau >= 1.0 - 1e-9) {
                break;
            }

            double remPhysDt = (1.0 - tau) * dt;
            double colT0 = t0 + tau * (t1 - t0);
            double colT1 = t1;

            for (int c = 0; c < numColliders; c++) {
                colliders.get(c).computeSweptAabb(colT0, colT1, maxExtraRadius,
                        colliderMinX, colliderMaxX, colliderMinY, colliderMaxY, colliderMinZ, colliderMaxZ, c);
            }
            double allColMinX = colliderMinX[0], allColMaxX = colliderMaxX[0];
            double allColMinY = colliderMinY[0], allColMaxY = colliderMaxY[0];
            double allColMinZ = colliderMinZ[0], allColMaxZ = colliderMaxZ[0];
            for (int c = 1; c < numColliders; c++) {
                if (colliderMinX[c] < allColMinX) allColMinX = colliderMinX[c];
                if (colliderMaxX[c] > allColMaxX) allColMaxX = colliderMaxX[c];
                if (colliderMinY[c] < allColMinY) allColMinY = colliderMinY[c];
                if (colliderMaxY[c] > allColMaxY) allColMaxY = colliderMaxY[c];
                if (colliderMinZ[c] < allColMinZ) allColMinZ = colliderMinZ[c];
                if (colliderMaxZ[c] > allColMaxZ) allColMaxZ = colliderMaxZ[c];
            }

            int bestType = -1; // 0 for vertex, 1 for face
            int bestIndex = -1; // vertex index or face index
            int bestCol = -1; // collider index
            double bestTStep = 2.0;
            int immediateContactsResolved = 0;
            batchCandidateCount = 0;

            Arrays.fill(vertBouncedAtTau, 0, nVerts, false);
            Arrays.fill(faceBouncedAtTau, 0, nFaces, false);

            long tV0 = System.nanoTime();
            // 1. Scan active vertices against all colliders on [colT0, colT1]
            for (int vi = 0; vi < candidateVertCount; vi++) {
                int v = candidateVerts[vi];
                if (!mesh.vertexActive[v] || mesh.isPinned[v] || mesh.invMass[v] <= 0) continue;
                if (vertBounceCount[v] >= MAX_VERT_BOUNCES) continue;
                if (numColliders == 1 && reuseCollisionQueries && separatedVertices[v * separationColliderCount]) {
                    separationReuses++;
                    continue;
                }

                double vx0 = currX[v], vx1 = targetX[v];
                double vMinX = (vx0 < vx1) ? vx0 : vx1;
                double vMaxX = (vx0 < vx1) ? vx1 : vx0;
                if (vMinX > allColMaxX || vMaxX < allColMinX) continue;

                double vy0 = currY[v], vy1 = targetY[v];
                double vMinY = (vy0 < vy1) ? vy0 : vy1;
                double vMaxY = (vy0 < vy1) ? vy1 : vy0;
                if (vMinY > allColMaxY || vMaxY < allColMinY) continue;

                double vz0 = currZ[v], vz1 = targetZ[v];
                double vMinZ = (vz0 < vz1) ? vz0 : vz1;
                double vMaxZ = (vz0 < vz1) ? vz1 : vz0;
                if (vMinZ > allColMaxZ || vMaxZ < allColMinZ) continue;

                for (int c = 0; c < numColliders; c++) {
                    if (numColliders > 1) {
                        if (vMinX > colliderMaxX[c] || vMaxX < colliderMinX[c] ||
                            vMinY > colliderMaxY[c] || vMaxY < colliderMinY[c] ||
                            vMinZ > colliderMaxZ[c] || vMaxZ < colliderMinZ[c]) {
                            continue;
                        }
                    }
                    int entry = v * separationColliderCount + c;
                    if (reuseCollisionQueries && separatedVertices[entry]) {
                        separationReuses++;
                        continue;
                    }
                    if (!acceptsCollider(v, c, false)) continue;
                    V2ContinuousCollider collider = collisionCollider(c, v, false, colT0, colT1);
                    if (!collider.fastVertexBroadphaseCheck(currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v], 0.0)) {
                        continue;
                    }
                    dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res = queryVertexCollision(v,c,collider,colT0,colT1);

                    if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) {
                        if (!collider.isContactApproaching(
                                currX[v], currY[v], currZ[v], targetX[v], targetY[v], targetZ[v],
                                colT0, colT1, remPhysDt, res)) {
                            continue;
                        }
                        if (res.toi <= 1e-7) {
                            if (!vertBouncedAtTau[v]) {
                                vertBouncedAtTau[v] = true;
                                applyVertexResponse(v, c, colT0, colT1, remPhysDt, res);
                                immediateContactsResolved++;
                            }
                        } else {
                            double tStep = tau + res.toi * (1.0 - tau);
                            if (tStep < bestTStep) {
                                bestTStep = tStep;
                                bestType = 0;
                                bestIndex = v;
                                bestCol = c;
                                bestEventResult.copyFrom(res);
                            }
                            if (batchCandidateCount < batchType.length) {
                                batchType[batchCandidateCount] = 0;
                                batchIndex[batchCandidateCount] = v;
                                batchCol[batchCandidateCount] = c;
                                batchTStep[batchCandidateCount] = tStep;
                                batchResult[batchCandidateCount].copyFrom(res);
                                batchCandidateCount++;
                            }
                        }
                    }
                }
            }
            long tV1 = System.nanoTime();
            nanoVertScan += (tV1 - tV0);

            long tF0 = System.nanoTime();
            // 2. Scan active faces against all colliders on [colT0, colT1]
            for (int fi = 0; fi < candidateFaceCount; fi++) {
                int f = candidateFaces[fi];
                if (!mesh.faceActive[f]) continue;
                if (faceBounceCount[f] >= MAX_FACE_BOUNCES) continue;
                if (numColliders == 1 && reuseCollisionQueries && separatedFaces[f * separationColliderCount]) {
                    separationReuses++;
                    continue;
                }

                int e0 = mesh.faceHalfEdge[f];
                int e1 = mesh.edgeNext[e0];
                int e2 = mesh.edgeNext[e1];

                int v0 = mesh.edgeOrigin[e0];
                int v1 = mesh.edgeOrigin[e1];
                int v2 = mesh.edgeOrigin[e2];

                double fMinX = currX[v0];
                double fMaxX = fMinX;
                if (currX[v1] < fMinX) fMinX = currX[v1]; else if (currX[v1] > fMaxX) fMaxX = currX[v1];
                if (currX[v2] < fMinX) fMinX = currX[v2]; else if (currX[v2] > fMaxX) fMaxX = currX[v2];
                if (targetX[v0] < fMinX) fMinX = targetX[v0]; else if (targetX[v0] > fMaxX) fMaxX = targetX[v0];
                if (targetX[v1] < fMinX) fMinX = targetX[v1]; else if (targetX[v1] > fMaxX) fMaxX = targetX[v1];
                if (targetX[v2] < fMinX) fMinX = targetX[v2]; else if (targetX[v2] > fMaxX) fMaxX = targetX[v2];
                if (fMinX > allColMaxX || fMaxX < allColMinX) continue;

                double fMinY = currY[v0];
                double fMaxY = fMinY;
                if (currY[v1] < fMinY) fMinY = currY[v1]; else if (currY[v1] > fMaxY) fMaxY = currY[v1];
                if (currY[v2] < fMinY) fMinY = currY[v2]; else if (currY[v2] > fMaxY) fMaxY = currY[v2];
                if (targetY[v0] < fMinY) fMinY = targetY[v0]; else if (targetY[v0] > fMaxY) fMaxY = targetY[v0];
                if (targetY[v1] < fMinY) fMinY = targetY[v1]; else if (targetY[v1] > fMaxY) fMaxY = targetY[v1];
                if (targetY[v2] < fMinY) fMinY = targetY[v2]; else if (targetY[v2] > fMaxY) fMaxY = targetY[v2];
                if (fMinY > allColMaxY || fMaxY < allColMinY) continue;

                double fMinZ = currZ[v0];
                double fMaxZ = fMinZ;
                if (currZ[v1] < fMinZ) fMinZ = currZ[v1]; else if (currZ[v1] > fMaxZ) fMaxZ = currZ[v1];
                if (currZ[v2] < fMinZ) fMinZ = currZ[v2]; else if (currZ[v2] > fMaxZ) fMaxZ = currZ[v2];
                if (targetZ[v0] < fMinZ) fMinZ = targetZ[v0]; else if (targetZ[v0] > fMaxZ) fMaxZ = targetZ[v0];
                if (targetZ[v1] < fMinZ) fMinZ = targetZ[v1]; else if (targetZ[v1] > fMaxZ) fMaxZ = targetZ[v1];
                if (targetZ[v2] < fMinZ) fMinZ = targetZ[v2]; else if (targetZ[v2] > fMaxZ) fMaxZ = targetZ[v2];
                if (fMinZ > allColMaxZ || fMaxZ < allColMinZ) continue;

                for (int c = 0; c < numColliders; c++) {
                    if (numColliders > 1) {
                        if (fMinX > colliderMaxX[c] || fMaxX < colliderMinX[c] ||
                            fMinY > colliderMaxY[c] || fMaxY < colliderMinY[c] ||
                            fMinZ > colliderMaxZ[c] || fMaxZ < colliderMinZ[c]) {
                            continue;
                        }
                    }
                    int entry = f * separationColliderCount + c;
                    if (reuseCollisionQueries && separatedFaces[entry]) {
                        separationReuses++;
                        continue;
                    }
                    if (!acceptsCollider(f, c, true)) continue;
                    V2ContinuousCollider collider = collisionCollider(c, f, true, colT0, colT1);
                    if (!collider.fastTriangleBroadphaseCheck(
                            currX[v0], currY[v0], currZ[v0],
                            currX[v1], currY[v1], currZ[v1],
                            currX[v2], currY[v2], currZ[v2],
                            targetX[v0], targetY[v0], targetZ[v0],
                            targetX[v1], targetY[v1], targetZ[v1],
                            targetX[v2], targetY[v2], targetZ[v2],
                            0.0)) {
                        continue;
                    }
                    dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult res = queryFaceCollision(f,c,v0,v1,v2,collider,colT0,colT1);

                    if (res.status == dev.archetype.vfx.core.v2.collision.QueryStatus.CONTACT) {
                        if (!collider.isTriangleContactApproaching(
                                currX[v0], currY[v0], currZ[v0],
                                currX[v1], currY[v1], currZ[v1],
                                currX[v2], currY[v2], currZ[v2],
                                targetX[v0], targetY[v0], targetZ[v0],
                                targetX[v1], targetY[v1], targetZ[v1],
                                targetX[v2], targetY[v2], targetZ[v2],
                                colT0, colT1, remPhysDt, res)) {
                            continue;
                        }
                        if (res.toi <= 1e-7) {
                            if (!faceBouncedAtTau[f]) {
                                faceBouncedAtTau[f] = true;
                                applyTriangleResponse(f, c, colT0, colT1, remPhysDt, res);
                                immediateContactsResolved++;
                            }
                        } else {
                            double tStep = tau + res.toi * (1.0 - tau);
                            if (tStep < bestTStep) {
                                bestTStep = tStep;
                                bestType = 1;
                                bestIndex = f;
                                bestCol = c;
                                bestEventResult.copyFrom(res);
                            }
                            if (batchCandidateCount < batchType.length) {
                                batchType[batchCandidateCount] = 1;
                                batchIndex[batchCandidateCount] = f;
                                batchCol[batchCandidateCount] = c;
                                batchTStep[batchCandidateCount] = tStep;
                                batchResult[batchCandidateCount].copyFrom(res);
                                batchCandidateCount++;
                            }
                        }
                    }
                }
            }
            long tF1 = System.nanoTime();
            nanoFaceScan += (tF1 - tF0);

            if (immediateContactsResolved > 0) {
                continue;
            }

            // If no approaching contact was found, check UNRESOLVED barriers and finish
            if (bestType == -1) {
                resolveUnresolvedBarriers(colT0, colT1, remPhysDt,
                        allColMinX, allColMaxX, allColMinY, allColMaxY, allColMinZ, allColMaxZ, numColliders);
                resolvedAllBarriers = true;
                break;
            }

            // Earliest collision occurs at bestTStep
            double eventT = Math.max(tau, Math.min(1.0, bestTStep));
            double advanceFraction = (1.0 - tau > 1e-9) ? Math.max(0.0, Math.min(1.0, (eventT - tau) / (1.0 - tau))) : 0.0;

            Arrays.fill(vertUsedInBatch, 0, nVerts, false);

            if (bestType == 0) {
                vertUsedInBatch[bestIndex] = true;
                applyVertexResponse(bestIndex, bestCol, colT0, colT1, remPhysDt, bestEventResult);
            } else {
                int f = bestIndex;
                int e0 = mesh.faceHalfEdge[f];
                int e1 = mesh.edgeNext[e0];
                int e2 = mesh.edgeNext[e1];
                int v0 = mesh.edgeOrigin[e0];
                int v1 = mesh.edgeOrigin[e1];
                int v2 = mesh.edgeOrigin[e2];
                vertUsedInBatch[v0] = true;
                vertUsedInBatch[v1] = true;
                vertUsedInBatch[v2] = true;
                applyTriangleResponse(f, bestCol, colT0, colT1, remPhysDt, bestEventResult);
            }

            for (int b = 0; b < batchCandidateCount; b++) {
                // All current positions must share the same event clock. Applying a
                // later contact here changes its remaining physical time and energy.
                // Compare local TOI too: rounding can collapse distinct global times.
                if (batchTStep[b] != bestTStep || batchResult[b].toi != bestEventResult.toi) continue;
                int bType = batchType[b];
                int bIdx = batchIndex[b];
                int bCol = batchCol[b];

                if (bType == 0) {
                    if (bIdx == bestIndex && bestType == 0) continue;
                    if (vertUsedInBatch[bIdx]) continue;
                    if (vertBounceCount[bIdx] >= MAX_VERT_BOUNCES) continue;

                    vertUsedInBatch[bIdx] = true;
                    applyVertexResponse(bIdx, bCol, colT0, colT1, remPhysDt, batchResult[b]);
                } else {
                    if (bIdx == bestIndex && bestType == 1) continue;
                    if (faceBounceCount[bIdx] >= MAX_FACE_BOUNCES) continue;

                    int e0 = mesh.faceHalfEdge[bIdx];
                    int e1 = mesh.edgeNext[e0];
                    int e2 = mesh.edgeNext[e1];
                    int v0 = mesh.edgeOrigin[e0];
                    int v1 = mesh.edgeOrigin[e1];
                    int v2 = mesh.edgeOrigin[e2];

                    if (vertUsedInBatch[v0] || vertUsedInBatch[v1] || vertUsedInBatch[v2]) continue;

                    vertUsedInBatch[v0] = true;
                    vertUsedInBatch[v1] = true;
                    vertUsedInBatch[v2] = true;
                    applyTriangleResponse(bIdx, bCol, colT0, colT1, remPhysDt, batchResult[b]);
                }
            }

            if (advanceFraction > 0.0) {
                for (int i = 0; i < nVerts; i++) {
                    if (vertUsedInBatch[i] || !mesh.vertexActive[i]) continue;
                    currX[i] += advanceFraction * (targetX[i] - currX[i]);
                    currY[i] += advanceFraction * (targetY[i] - currY[i]);
                    currZ[i] += advanceFraction * (targetZ[i] - currZ[i]);
                }
            }

            tau = eventT;
        }

        if (!resolvedAllBarriers && tau < 1.0 - 1e-9) {
            double remPhysDt = (1.0 - tau) * dt;
            double colT0 = t0 + tau * (t1 - t0);
            double colT1 = t1;
            for (int c = 0; c < numColliders; c++) {
                colliders.get(c).computeSweptAabb(colT0, colT1, maxExtraRadius,
                        colliderMinX, colliderMaxX, colliderMinY, colliderMaxY, colliderMinZ, colliderMaxZ, c);
            }
            double allColMinX = colliderMinX[0], allColMaxX = colliderMaxX[0];
            double allColMinY = colliderMinY[0], allColMaxY = colliderMaxY[0];
            double allColMinZ = colliderMinZ[0], allColMaxZ = colliderMaxZ[0];
            for (int c = 1; c < numColliders; c++) {
                if (colliderMinX[c] < allColMinX) allColMinX = colliderMinX[c];
                if (colliderMaxX[c] > allColMaxX) allColMaxX = colliderMaxX[c];
                if (colliderMinY[c] < allColMinY) allColMinY = colliderMinY[c];
                if (colliderMaxY[c] > allColMaxY) allColMaxY = colliderMaxY[c];
                if (colliderMinZ[c] < allColMinZ) allColMinZ = colliderMinZ[c];
                if (colliderMaxZ[c] > allColMaxZ) allColMaxZ = colliderMaxZ[c];
            }
            resolveUnresolvedBarriers(colT0, colT1, remPhysDt,
                    allColMinX, allColMaxX, allColMinY, allColMaxY, allColMinZ, allColMaxZ, numColliders);
        }

        // Finalize mesh positions
        for (int v = 0; v < nVerts; v++) {
            if (mesh.vertexActive[v] && !mesh.isPinned[v] && mesh.invMass[v] > 0) {
                mesh.posX[v] = targetX[v];
                mesh.posY[v] = targetY[v];
                mesh.posZ[v] = targetZ[v];
            }
        }
    }

    private void solveHinge(int hIdx, double alpha) {
        int oppA = hingeOppositeA[hIdx];
        int oppB = hingeOppositeB[hIdx];
        int eA = hingeEdgeA[hIdx];
        int eB = hingeEdgeB[hIdx];

        // Shared edge vector
        double ex = mesh.posX[eB] - mesh.posX[eA];
        double ey = mesh.posY[eB] - mesh.posY[eA];
        double ez = mesh.posZ[eB] - mesh.posZ[eA];
        double eLen = Math.sqrt(ex * ex + ey * ey + ez * ez);
        if (eLen < 1e-12) return;

        // Face 1 normal
        double a1x = mesh.posX[eA] - mesh.posX[oppA], a1y = mesh.posY[eA] - mesh.posY[oppA], a1z = mesh.posZ[eA] - mesh.posZ[oppA];
        double b1x = mesh.posX[eB] - mesh.posX[oppA], b1y = mesh.posY[eB] - mesh.posY[oppA], b1z = mesh.posZ[eB] - mesh.posZ[oppA];
        double n1x = a1y * b1z - a1z * b1y, n1y = a1z * b1x - a1x * b1z, n1z = a1x * b1y - a1y * b1x;
        double area1 = n1x * n1x + n1y * n1y + n1z * n1z;

        // Face 2 normal
        double a2x = mesh.posX[eB] - mesh.posX[oppB], a2y = mesh.posY[eB] - mesh.posY[oppB], a2z = mesh.posZ[eB] - mesh.posZ[oppB];
        double b2x = mesh.posX[eA] - mesh.posX[oppB], b2y = mesh.posY[eA] - mesh.posY[oppB], b2z = mesh.posZ[eA] - mesh.posZ[oppB];
        double n2x = a2y * b2z - a2z * b2y, n2y = a2z * b2x - a2x * b2z, n2z = a2x * b2y - a2y * b2x;
        double area2 = n2x * n2x + n2y * n2y + n2z * n2z;

        if (area1 < 1e-12 || area2 < 1e-12) return;

        double sin = (ex * (n1y * n2z - n1z * n2y) + ey * (n1z * n2x - n1x * n2z) + ez * (n1x * n2y - n1y * n2x)) / eLen;
        double cos = n1x * n2x + n1y * n2y + n1z * n2z;
        double angle = Math.atan2(sin, cos);

        n1x /= area1; n1y /= area1; n1z /= area1;
        n2x /= area2; n2y /= area2; n2z /= area2;

        double s1 = ((mesh.posX[oppA] - mesh.posX[eB]) * ex + (mesh.posY[oppA] - mesh.posY[eB]) * ey + (mesh.posZ[oppA] - mesh.posZ[eB]) * ez) / eLen;
        double s2 = ((mesh.posX[oppB] - mesh.posX[eB]) * ex + (mesh.posY[oppB] - mesh.posY[eB]) * ey + (mesh.posZ[oppB] - mesh.posZ[eB]) * ez) / eLen;

        // Gradient of dihedral angle w.r.t the 4 vertices
        hingeGradient[0] = -eLen * n1x; hingeGradient[1] = -eLen * n1y; hingeGradient[2] = -eLen * n1z;
        hingeGradient[3] = -eLen * n2x; hingeGradient[4] = -eLen * n2y; hingeGradient[5] = -eLen * n2z;
        hingeGradient[6] = -s1 * n1x - s2 * n2x; hingeGradient[7] = -s1 * n1y - s2 * n2y; hingeGradient[8] = -s1 * n1z - s2 * n2z;
        hingeGradient[9] = -hingeGradient[0] - hingeGradient[3] - hingeGradient[6];
        hingeGradient[10] = -hingeGradient[1] - hingeGradient[4] - hingeGradient[7];
        hingeGradient[11] = -hingeGradient[2] - hingeGradient[5] - hingeGradient[8];

        double w0 = mesh.invMass[oppA];
        double w1 = mesh.invMass[oppB];
        double w2 = mesh.invMass[eA];
        double w3 = mesh.invMass[eB];

        double wSum = w0 * (hingeGradient[0] * hingeGradient[0] + hingeGradient[1] * hingeGradient[1] + hingeGradient[2] * hingeGradient[2])
                    + w1 * (hingeGradient[3] * hingeGradient[3] + hingeGradient[4] * hingeGradient[4] + hingeGradient[5] * hingeGradient[5])
                    + w2 * (hingeGradient[6] * hingeGradient[6] + hingeGradient[7] * hingeGradient[7] + hingeGradient[8] * hingeGradient[8])
                    + w3 * (hingeGradient[9] * hingeGradient[9] + hingeGradient[10] * hingeGradient[10] + hingeGradient[11] * hingeGradient[11]);

        if (wSum <= 1e-12 || !Double.isFinite(wSum)) return;

        double denom = wSum + alpha;
        if (denom <= 1e-12) return;
        double dLambda = (-angle - alpha * hingeLambda[hIdx]) / denom;
        if (!Double.isFinite(dLambda)) return;
        hingeLambda[hIdx] += dLambda;

        if (w0 > 0) {
            mesh.posX[oppA] += w0 * hingeGradient[0] * dLambda;
            mesh.posY[oppA] += w0 * hingeGradient[1] * dLambda;
            mesh.posZ[oppA] += w0 * hingeGradient[2] * dLambda;
        }
        if (w1 > 0) {
            mesh.posX[oppB] += w1 * hingeGradient[3] * dLambda;
            mesh.posY[oppB] += w1 * hingeGradient[4] * dLambda;
            mesh.posZ[oppB] += w1 * hingeGradient[5] * dLambda;
        }
        if (w2 > 0) {
            mesh.posX[eA] += w2 * hingeGradient[6] * dLambda;
            mesh.posY[eA] += w2 * hingeGradient[7] * dLambda;
            mesh.posZ[eA] += w2 * hingeGradient[8] * dLambda;
        }
        if (w3 > 0) {
            mesh.posX[eB] += w3 * hingeGradient[9] * dLambda;
            mesh.posY[eB] += w3 * hingeGradient[10] * dLambda;
            mesh.posZ[eB] += w3 * hingeGradient[11] * dLambda;
        }
    }

    private void applyAerodynamics(double dt) {
        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];

            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            double ax = mesh.posX[v1] - mesh.posX[v0], ay = mesh.posY[v1] - mesh.posY[v0], az = mesh.posZ[v1] - mesh.posZ[v0];
            double bx = mesh.posX[v2] - mesh.posX[v0], by = mesh.posY[v2] - mesh.posY[v0], bz = mesh.posZ[v2] - mesh.posZ[v0];
            double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
            double area2 = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (area2 < 1e-12) continue;

            double invArea2 = 1.0 / area2;
            nx *= invArea2; ny *= invArea2; nz *= invArea2;
            double area = area2 * 0.5;

            ForceFieldSampler.airVelocityInto(forceFields,
                    (mesh.posX[v0] + mesh.posX[v1] + mesh.posX[v2]) / 3.0-fieldOriginX,
                    (mesh.posY[v0] + mesh.posY[v1] + mesh.posY[v2]) / 3.0-fieldOriginY,
                    (mesh.posZ[v0] + mesh.posZ[v1] + mesh.posZ[v2]) / 3.0-fieldOriginZ,
                    simulationTime, fieldScratch, noiseScratch);
            double rate = area * dt / 6.0;
            applyNodeAerodynamics(v0, nx, ny, nz, rate);
            applyNodeAerodynamics(v1, nx, ny, nz, rate);
            applyNodeAerodynamics(v2, nx, ny, nz, rate);
        }
    }

    private void applyNodeAerodynamics(int v, double nx, double ny, double nz, double rate) {
        if (mesh.isPinned[v] || mesh.invMass[v] <= 0) return;
        double vx = mesh.velX[v] - fieldScratch[0];
        double vy = mesh.velY[v] - fieldScratch[1];
        double vz = mesh.velZ[v] - fieldScratch[2];
        double vn = vx * nx + vy * ny + vz * nz;
        double massRate = rate * mesh.invMass[v];
        // Exact quadratic normal-drag decay for this lumped face load. Unlike
        // explicit v^2 Euler, it cannot reverse flow or add energy at tiny masses.
        double normalChange = vn / (1.0 + drag * massRate * Math.abs(vn)) - vn;
        vx += nx * normalChange; vy += ny * normalChange; vz += nz * normalChange;

        // Lift rotates the relative velocity instead of adding an Euler impulse.
        // Rotation preserves speed; drag dissipates it, independently of dt/mass.
        double speed = vectorLength(vx, vy, vz);
        if (lift > 0 && speed > 0) {
            double ux = vx / speed, uy = vy / speed, uz = vz / speed;
            double normalCos = ux * nx + uy * ny + uz * nz;
            double lx = nx - normalCos * ux, ly = ny - normalCos * uy, lz = nz - normalCos * uz;
            double length = vectorLength(lx, ly, lz);
            if (length > 1e-12) {
                double angle = Math.atan(lift * massRate * speed);
                double cos = Math.cos(angle), sin = Math.sin(angle) / length;
                vx = speed * (ux * cos + lx * sin);
                vy = speed * (uy * cos + ly * sin);
                vz = speed * (uz * cos + lz * sin);
            }
        }
        mesh.velX[v] = fieldScratch[0] + vx;
        mesh.velY[v] = fieldScratch[1] + vy;
        mesh.velZ[v] = fieldScratch[2] + vz;
    }

    // Scaled norm avoids overflow without temporary objects.
    private static double vectorLength(double x,double y,double z) {
        double scale=Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
        if (scale==0) return 0;
        x/=scale;y/=scale;z/=scale;
        return scale*Math.sqrt(x*x+y*y+z*z);
    }

    private void checkAndApplyRupture() {
        boolean ruptured = false;
        for (int c = 0; c < constraintCount; c++) {
            int a = constraintEdgeA[c];
            int b = constraintEdgeB[c];
            double rest = constraintRestLength[c];
            double currentDist = mesh.distance(a, b);

            double strain = (currentDist - rest) / rest;
            if (strain > tearStrain) {
                // Find half-edge connecting a and b
                int targetEdge = findHalfEdge(a, b);
                if (targetEdge != HalfEdgeMesh.NULL_INDEX) {
                    mesh.tearEdge(targetEdge);
                    ruptured = true;
                }
            }
        }

        if (ruptured) {
            rebuildConstraints();
            prepareContactState();
        }
    }

    private int findHalfEdge(int vA, int vB) {
        int fallback = HalfEdgeMesh.NULL_INDEX;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int o = mesh.edgeOrigin[e];
            int d = mesh.edgeOrigin[mesh.edgeNext[e]];
            if ((o == vA && d == vB) || (o == vB && d == vA)) {
                if (mesh.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) {
                    return e;
                }
                fallback = e;
            }
        }
        return fallback;
    }
}
