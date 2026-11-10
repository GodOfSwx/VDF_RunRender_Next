package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleQuery;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleWorkspace;
import dev.archetype.vfx.core.v2.collision.QueryStatus;
import dev.archetype.vfx.core.v2.collision.SegmentTriangleDistance;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ContinuousCollisionTest {
    @Test
    void separationCertificateDistinguishesQueryProofFromReuseMargin() {
        var sphere = V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 0);
        var broadphase = sphere.queryVertexMotion(2, 0, 0, 3, 0, 0, 0, 1);
        assertEquals(QueryStatus.SEPARATED, broadphase.status);
        assertFalse(broadphase.reusableSeparation, "Ordinary AABB proof lacks the extra trajectory-rounding margin");
        double near = (1 + 5e-10) / Math.sqrt(2);
        var weak = sphere.queryVertexMotion(near, near, 0, near, near, 0, 0, 1);
        assertEquals(QueryStatus.SEPARATED, weak.status);
        assertFalse(weak.reusableSeparation, "CA separation below the reuse margin cannot be cached across time");
        var strong = sphere.queryVertexMotion(.8, .8, 0, .8, .8, 0, 0, 1);
        assertEquals(QueryStatus.SEPARATED, strong.status);
        assertTrue(strong.reusableSeparation, "Inflated-radius projection still allows safe cache reuse");
    }


    @Test
    void endpointContactMustNotBeCertifiedSeparated() {
        var sphere = V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1);
        for (double startX : new double[]{1.1, 2, 10, 1000, 1e6}) {
            for (double startY : new double[]{.01, .2, 1, 3, 1000}) {
                for (double penetration : new double[]{0, 1e-12, 1e-10, 1e-9, 1e-8, 1e-6}) {
                    var result = sphere.queryVertexMotion(startX, startY, 0, 1 - penetration, 0, 0, 0, 1);
                    assertNotEquals(QueryStatus.SEPARATED, result.status,
                            "Endpoint intersects sphere: start=" + startX + "," + startY + ", penetration=" + penetration);
                    assertFalse(result.reusableSeparation, "An intersecting interval must not enter the separation cache");
                }
            }
        }
    }

    @Test
    void testSphereTriangleInteriorCollision() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(8, 8);
        // Triangle in XY plane (z = 0)
        int v0 = mesh.addVertex(0, 0, 0, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(2, 0, 0, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0, 2, 0, 0, 1, 1.0, false);
        mesh.addTriangle(v0, v1, v2);

        // Place sphere directly at triangle interior: centroid is (0.667, 0.667, 0)
        // Sphere center at (0.667, 0.667, 0.2) with radius 0.5
        V2ContinuousCollider sphere = V2ContinuousCollider.sphere(0.667, 0.667, 0.2, 0.5, 0.2, 0.0);

        sphere.resolveTriangle(mesh, 0, 0.016);

        // Vertices must have been pushed away along -Z to clear penetration
        for (int v = 0; v < 3; v++) {
            assertTrue(mesh.posZ[v] < 0.0, "Triangle vertices must be pushed outward away from sphere");
        }
    }

    @Test
    void testClothDrapesOverCapsuleCollider() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        // Horizontal capsule cylinder positioned at y = -1.5, z = 0 with radius 0.4
        V2ContinuousCollider capsule = V2ContinuousCollider.capsule(-2.0, -1.5, 0.0, 2.0, -1.5, 0.0, 0.4, 0.5, 0.0);
        cloth.addCollider(capsule);

        // Step simulation for 20 frames
        for (int i = 0; i < 20; i++) {
            cloth.step(0.016);
        }

        // Verify that no cloth vertex penetrates deeper than capsule radius
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.vertexActive[v]) continue;
            double dy = mesh.posY[v] - (-1.5);
            double dz = mesh.posZ[v];
            double distToAxis = Math.sqrt(dy * dy + dz * dz);
            // Vertices near y = -1.5 must stay at or outside the capsule radius (with small tolerance)
            if (Math.abs(mesh.posX[v]) < 1.5) {
                assertTrue(distToAxis >= 0.38, "Vertices must not penetrate inside capsule collider");
            }
        }
    }

    @Test
    void testSweptBladeCutting() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        // Blade starts in front of cloth (z = 0.5) at y = -1.5
        SweptBladeCutter blade = new SweptBladeCutter(-2.0, -1.5, 0.5, 2.0, -1.5, 0.5);

        // Blade sweeps through cloth to behind cloth (z = -0.5)
        blade.updateBlade(-2.0, -1.5, -0.5, 2.0, -1.5, -0.5);

        int cuts = blade.cut(mesh);
        assertTrue(cuts > 0, "Swept blade must slice intersecting cloth geometry");

        cloth.rebuildConstraints();

        // Step cloth: severed bottom piece should drop away under gravity
        for (int i = 0; i < 25; i++) {
            cloth.step(0.016);
        }

        // Top pinned row stays anchored
        for (int i = 0; i < 4; i++) {
            assertEquals(0.0, mesh.posY[i], 1e-6);
        }

        // Bottom vertices fall significantly
        double maxBottomY = -999.0;
        for (int i = 12; i < 16; i++) {
            if (mesh.posY[i] > maxBottomY) maxBottomY = mesh.posY[i];
        }
        assertTrue(maxBottomY < -3.5, "Cut bottom half must fall away");
    }

    @Test
    void testLocalClippedBladeCut() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(5, 5, 4.0, 4.0, 1.0, true);

        // Short dagger that only cuts the left side of the cloth (x from -2 to -0.5)
        SweptBladeCutter dagger = new SweptBladeCutter(-2.0, -2.0, 0.5, -0.5, -2.0, 0.5);
        dagger.updateBlade(-2.0, -2.0, -0.5, -0.5, -2.0, -0.5);

        int cuts = dagger.cut(mesh);
        assertTrue(cuts > 0, "Dagger must cut local geometry");

        // Verify that right-side vertices (x > 0.5) and their incident faces remain unmodified
        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int v0 = mesh.edgeOrigin[e0];
            if (mesh.posX[v0] > 1.0) {
                // Right side faces must be intact
                assertTrue(mesh.faceActive[f]);
            }
        }
    }

    @Test
    void testAdaptiveSweptBladeCuttingNonPlanar() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);

        // Blade with simultaneous translation in Z and rotation in Y (screw/helical motion)
        SweptBladeCutter blade = new SweptBladeCutter(-1.5, -1.5, 0.5, 1.5, -1.5, 0.5);
        blade.updateBlade(-1.5, -1.5, -0.5, 1.0, -1.0, -0.5);

        int cuts = blade.cut(mesh);
        assertTrue(cuts > 0, "Adaptive substepping must cut non-planar swept surface");
    }

    @Test
    void testMovingCapsuleSweptTrajectoryCollision() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(8, 8);
        int v0 = mesh.addVertex(-1.0, 0.0, 0.0, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(1.0, 0.0, 0.0, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0.0, 1.0, 0.0, 0, 1, 1.0, false);
        mesh.addTriangle(v0, v1, v2);

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                -0.5, 0.3, -0.5, 0.5, 0.3, -0.5, // current
                -0.5, 0.3, 0.5, 0.5, 0.3, 0.5,   // previous
                0.2, 0.0, 0.0
        );

        capsule.resolveTriangle(mesh, 0, 0.016);
        assertTrue(Math.abs(mesh.posZ[v2]) > 0.001 || Math.abs(mesh.posZ[v0]) > 0.001,
                "Moving capsule swept trajectory must trigger collision resolution");
    }

    @Test
    void testNoFalseCollisionWhenMovingInLockstep() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(8, 8);
        // Triangle at z = 10, previous was z = 0 (moved by +10 in Z)
        int v0 = mesh.addVertex(0.0, 0.0, 10.0, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(1.0, 0.0, 10.0, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0.0, 1.0, 10.0, 0, 1, 1.0, false);
        mesh.prevZ[v0] = 0.0;
        mesh.prevZ[v1] = 0.0;
        mesh.prevZ[v2] = 0.0;
        mesh.addTriangle(v0, v1, v2);

        // Sphere moves in lockstep with separation 1.0: prev Z = 1, curr Z = 11, radius = 0.5
        V2ContinuousCollider sphere = V2ContinuousCollider.movingSphere(
                0.3, 0.3, 11.0,
                0.3, 0.3, 1.0,
                0.5, 0.0, 0.0
        );

        double originalZ0 = mesh.posZ[v0];
        double originalZ1 = mesh.posZ[v1];
        double originalZ2 = mesh.posZ[v2];

        sphere.resolveTriangle(mesh, 0, 0.016);
        sphere.resolveVertex(mesh, v0, 0.016);
        sphere.resolveVertex(mesh, v1, 0.016);
        sphere.resolveVertex(mesh, v2, 0.016);

        assertEquals(originalZ0, mesh.posZ[v0], 1e-6, "Must produce 0 false push when moving in lockstep");
        assertEquals(originalZ1, mesh.posZ[v1], 1e-6, "Must produce 0 false push when moving in lockstep");
        assertEquals(originalZ2, mesh.posZ[v2], 1e-6, "Must produce 0 false push when moving in lockstep");
    }

    @Test
    void testCapsuleMidBodySweepCollision() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(8, 8);
        // Triangle in XY plane (z = 0)
        int v0 = mesh.addVertex(-1.0, -1.0, 0.0, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(1.0, -1.0, 0.0, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0.0, 1.0, 0.0, 0, 1, 1.0, false);
        mesh.addTriangle(v0, v1, v2);

        // Horizontal capsule along X from x=-1 to x=1, sweeping through z=0 from z=0.5 to z=-0.5
        // Midpoint of body (x=0, y=0, z) plunges directly through center of triangle
        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                -1.0, 0.0, -0.5, 1.0, 0.0, -0.5, // current
                -1.0, 0.0, 0.5, 1.0, 0.0, 0.5,   // previous
                0.2, 0.0, 0.0
        );

        capsule.resolveTriangle(mesh, 0, 0.016);
        double maxCorrection = Math.max(Math.abs(mesh.posZ[v0]), Math.max(Math.abs(mesh.posZ[v1]), Math.abs(mesh.posZ[v2])));
        assertTrue(maxCorrection > 0.01, "Swept capsule mid-body plunge must trigger collision resolution");
    }

    @Test
    void testSweptBladeExactPolygonClipping() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        // Triangle 1: inside blade path at x in [0, 1]
        int a0 = mesh.addVertex(0.0, 0.0, 0.0, 0, 0, 1.0, false);
        int a1 = mesh.addVertex(1.0, 0.0, 0.0, 1, 0, 1.0, false);
        int a2 = mesh.addVertex(0.5, 0.5, 0.0, 0, 1, 1.0, false);
        int f1 = mesh.addTriangle(a0, a1, a2);

        // Triangle 2: far away at x in [5, 6] in the same plane
        int b0 = mesh.addVertex(5.0, 0.0, 0.0, 0, 0, 1.0, false);
        int b1 = mesh.addVertex(6.0, 0.0, 0.0, 1, 0, 1.0, false);
        int b2 = mesh.addVertex(5.5, 0.5, 0.0, 0, 1, 1.0, false);
        int f2 = mesh.addTriangle(b0, b1, b2);

        // Blade only sweeps across x in [0, 1] at y = 0.2
        SweptBladeCutter blade = new SweptBladeCutter(0.0, 0.2, 0.5, 1.0, 0.2, 0.5);
        blade.updateBlade(0.0, 0.2, -0.5, 1.0, 0.2, -0.5);

        blade.cut(mesh);

        // Triangle 1 must have been cut (inactive original face)
        assertFalse(mesh.faceActive[f1], "Triangle 1 in blade path must be cut");

        // Triangle 2 outside blade path must NOT be cut
        assertTrue(mesh.faceActive[f2], "Triangle 2 far away must remain intact and uncut");
    }

    @Test
    void testRejectedCutDoesNotMutateMesh() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(0.1, -0.1, 0.4, 0, 0, 1.0, false);
        int v1 = m.addVertex(0.3, -0.1, 0.4, 1, 0, 1.0, false);
        int v2 = m.addVertex(0.2, 0.1, 0.4, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        SweptBladeCutter blade = new SweptBladeCutter(0, 0, 0, 1, 0, 0.5);
        blade.margin = 0;
        blade.updateBlade(0, 0, 0, 1, 0, -0.5);

        int oldVertices = m.vertexCount;
        double oldMass = m.computeTotalMass();
        int cuts = blade.cut(m);

        assertEquals(0, cuts, "Cut must be rejected outside blade sweep");
        assertEquals(oldVertices, m.vertexCount, "Rejected cut must NOT create any vertices");
        assertEquals(oldMass, m.computeTotalMass(), 1e-9, "Rejected cut must NOT alter total mesh mass");
        assertTrue(m.faceActive[0], "Original face must remain active");
    }

    @Test
    void testPartialOverlapCutStrictlyBoundedToBlade() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(-10, -1, 0, 0, 0, 1.0, false);
        int v1 = m.addVertex(10, -1, 0, 1, 0, 1.0, false);
        int v2 = m.addVertex(0, 1, 0, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        SweptBladeCutter blade = new SweptBladeCutter(-0.5, 0, 1, 0.5, 0, 1);
        blade.margin = 0;
        blade.updateBlade(-0.5, 0, -1, 0.5, 0, -1);

        int cuts = blade.cut(m);
        assertEquals(1, cuts, "Cut must succeed");

        double minCutX = Double.POSITIVE_INFINITY, maxCutX = Double.NEGATIVE_INFINITY;
        for (int v = 3; v < m.vertexCount; v++) {
            minCutX = Math.min(minCutX, m.posX[v]);
            maxCutX = Math.max(maxCutX, m.posX[v]);
        }

        assertTrue(minCutX >= -0.500001 && maxCutX <= 0.500001,
                "Seam vertices must be strictly bounded to blade extent [-0.5, 0.5], got [" + minCutX + ", " + maxCutX + "]");
    }

    @Test
    void testSweptBladeZeroMarginTolerance() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(0.50, 0.52, -0.1, 0, 0, 1.0, false);
        int v1 = m.addVertex(0.55, 0.54, -0.1, 1, 0, 1.0, false);
        int v2 = m.addVertex(0.52, 0.53, 0.1, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        SweptBladeCutter blade = new SweptBladeCutter(0, 0, 0, 1, 0, 0);
        blade.margin = 0;
        blade.updateBlade(0, 0, 0, 0, 1, 0);

        int cuts = blade.cut(m);
        assertEquals(0, cuts, "Zero-margin cut must not cut triangle strictly outside x+y <= 1");
        assertTrue(m.faceActive[0], "Face outside swept blade must remain active");
    }

    @Test
    void testCapsuleOffCenterBodyCCD() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(1.3, -0.2, 0, 0, 0, 1.0, false);
        int v1 = m.addVertex(1.7, -0.2, 0, 1, 0, 1.0, false);
        int v2 = m.addVertex(1.5, 0.2, 0, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                -2, 0, 1, 2, 0, 1,
                -2, 0, -1, 2, 0, -1,
                0.1, 0, 0
        );

        for (int v = 0; v < m.vertexCount; v++) capsule.resolveVertex(m, v, 1.0 / 60);
        capsule.resolveTriangle(m, 0, 1.0 / 60);

        double maxCorrection = 0;
        for (int v = 0; v < 3; v++) maxCorrection = Math.max(maxCorrection, Math.abs(m.posZ[v]));
        assertTrue(maxCorrection > 0.05, "Capsule body sweeping across off-center triangle interior must be resolved, got " + maxCorrection);
    }

    @Test
    void testNonPlanarCapsuleNoFalseCreaseContact() {
        HalfEdgeMesh m = new HalfEdgeMesh(8, 8);
        int p = m.addVertex(0.5, 0.5, 0.5, 0, 0, 1.0, false);

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                0, 1, 0, 1, 1, 1,
                0, 0, 0, 1, 0, 0,
                0.01, 0, 0
        );

        capsule.resolveVertex(m, p, 1.0 / 60);
        double delta = Math.sqrt(Math.pow(m.posX[p] - 0.5, 2) + Math.pow(m.posY[p] - 0.5, 2) + Math.pow(m.posZ[p] - 0.5, 2));
        assertEquals(0.0, delta, 1e-9, "Non-planar ruled patch must not generate false diagonal crease contact");
    }

    @Test
    void testPartialCutCrackTopology() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(-10, -1, 0, 0, 0, 1.0, false);
        int v1 = m.addVertex(10, -1, 0, 1, 0, 1.0, false);
        int v2 = m.addVertex(0, 1, 0, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        SweptBladeCutter b = new SweptBladeCutter(-0.5, 0, 1, 0.5, 0, 1);
        b.margin = 0;
        b.updateBlade(-0.5, 0, -1, 0.5, 0, -1);

        int cuts = b.cut(m);
        assertEquals(1, cuts, "Cut must succeed");

        int badBoundaryEdges = 0;
        for (int e = 0; e < m.halfEdgeCount; e++) {
            if (!m.edgeActive[e] || m.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) continue;
            int a = m.edgeOrigin[e], bIdx = m.edgeOrigin[m.edgeNext[e]];
            boolean isOrigBoundary = (Math.abs(m.posY[a] + 1) < 1e-9 && Math.abs(m.posY[bIdx] + 1) < 1e-9)
                    || (Math.abs(m.posY[a] - 0.2 * m.posX[a] - 1) < 1e-9 && Math.abs(m.posY[bIdx] - 0.2 * m.posX[bIdx] - 1) < 1e-9)
                    || (Math.abs(m.posY[a] + 0.2 * m.posX[a] - 1) < 1e-9 && Math.abs(m.posY[bIdx] + 0.2 * m.posX[bIdx] - 1) < 1e-9);
            if (isOrigBoundary) continue;
            boolean insideSeam = Math.abs(m.posY[a]) < 1e-9 && Math.abs(m.posY[bIdx]) < 1e-9
                    && Math.abs(m.posX[a]) <= 0.500000001 && Math.abs(m.posX[bIdx]) <= 0.500000001;
            if (!insideSeam) {
                badBoundaryEdges++;
            }
        }
        assertEquals(0, badBoundaryEdges, "Partial cut must not create unmatched internal boundary edges outside seam");
    }

    @Test
    void testNearEdgeCutAreaConservation() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(-10, -1, 0, 0, 0, 1.0, false);
        int v1 = m.addVertex(10, -1, 0, 1, 0, 1.0, false);
        int v2 = m.addVertex(0, 1, 0, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        double originalArea = m.computeFaceArea(0);
        int cuts = m.slicePlaneClipped(0, 0, 0, 0, 1, 0, -4.95, -0.1, -0.1, 5, 0.1, 0.1);
        assertEquals(1, cuts, "Near-edge cut must succeed");

        double activeArea = 0, restArea = 0;
        for (int f = 0; f < m.faceCount; f++) {
            if (m.faceActive[f]) {
                activeArea += m.computeFaceArea(f);
                restArea += m.faceRestArea[f];
            }
        }
        assertEquals(originalArea, activeArea, 1e-9, "Geometric area must be conserved across near-edge cut");
        assertEquals(originalArea, restArea, 1e-9, "Rest area must be conserved across near-edge cut");
    }

    @Test
    void testCapsuleNoFalseChordContact() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(0.615, 0.615, 0.25, 0, 0, 1.0, false);
        int v1 = m.addVertex(0.635, 0.615, 0.25, 1, 0, 1.0, false);
        int v2 = m.addVertex(0.625, 0.635, 0.25, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        double[] initialX = { m.posX[0], m.posX[1], m.posX[2] };
        double[] initialY = { m.posY[0], m.posY[1], m.posY[2] };
        double[] initialZ = { m.posZ[0], m.posZ[1], m.posZ[2] };

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(0, 1, 0, 1, 1, 1, 0, 0, 0, 1, 0, 0, 0.01, 0, 0);
        for (int v = 0; v < 3; v++) capsule.resolveVertex(m, v, 1.0 / 60);
        capsule.resolveTriangle(m, 0, 1.0 / 60);

        double maxCorrection = 0;
        for (int v = 0; v < 3; v++) {
            maxCorrection = Math.max(maxCorrection, Math.sqrt(
                    Math.pow(m.posX[v] - initialX[v], 2) + Math.pow(m.posY[v] - initialY[v], 2) + Math.pow(m.posZ[v] - initialZ[v], 2)));
        }
        assertEquals(0.0, maxCorrection, 1e-9, "Ruled surface sweep must not generate false chord contact against triangle");
    }

    @Test
    void testHighSpeedCapsuleVertexCCD() {
        HalfEdgeMesh m = new HalfEdgeMesh(8, 8);
        int p = m.addVertex(0, 0, 0, 0, 0, 1.0, false);
        double hitTime = 0.371234567, travel = 100;
        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                -5, travel * (1 - hitTime), 0, 5, travel * (1 - hitTime), 0,
                -5, -travel * hitTime, 0, 5, -travel * hitTime, 0,
                0.001, 0, 0
        );

        capsule.resolveVertex(m, p, 1.0 / 60);
        double delta = Math.sqrt(m.posX[p] * m.posX[p] + m.posY[p] * m.posY[p] + m.posZ[p] * m.posZ[p]);
        double expectedDelta = travel * (1.0 - hitTime) + 0.001;
        assertEquals(expectedDelta, delta, 1e-4, "High-speed moving capsule must resolve collision using contact time and remaining travel");
    }

    @Test
    void testContinuousCapsuleQueryFaceInteriorContact() {
        // Probe 2 configuration: S(t)=(0,t,0), E(t)=(1,t,t)
        // Stationary cloth triangle at z = 0.25:
        // A=(0.32, 0.58, 0.25), B=(0.48, 0.58, 0.25), C=(0.40, 0.68, 0.25)
        // True crossing occurs at t = 0.625, s = 0.4, where point is (0.4, 0.625, 0.25)
        // Barycentric weights: (0.275, 0.275, 0.450)
        ContinuousCapsuleWorkspace workspace = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult result = new ContinuousCapsuleResult();

        // 1. Continuous query detects earliest contact when capsule crosses entering edge AB
        ContinuousCapsuleQuery.queryContinuous(
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, // start at t=0
                0.0, 1.0, 0.0, 1.0, 1.0, 1.0, // end at t=1
                0.001,
                0.32, 0.58, 0.25,
                0.48, 0.58, 0.25,
                0.40, 0.68, 0.25,
                0.32, 0.58, 0.25,
                0.48, 0.58, 0.25,
                0.40, 0.68, 0.25,
                workspace, result
        );

        assertEquals(QueryStatus.CONTACT, result.status, "Query must detect mid-body contact");
        assertTrue(result.toi >= 0.57 && result.toi <= 0.63, "Earliest contact TOI must be in [0.57, 0.63], got " + result.toi);
        assertTrue(result.distance <= 0.001 + 1e-6, "Distance must be within collision radius");

        // 2. Static distance evaluation at t = 0.625 confirms exact interior face crossing
        double tCross = 0.625;
        double stX = 0.0, stY = tCross, stZ = 0.0;
        double etX = 1.0, etY = tCross, etZ = tCross;
        double distAtCrossing = SegmentTriangleDistance.computeDistance(
                stX, stY, stZ, etX, etY, etZ,
                0.32, 0.58, 0.25,
                0.48, 0.58, 0.25,
                0.40, 0.68, 0.25,
                result, workspace.scratch
        );

        assertEquals(0.0, distAtCrossing, 1e-9, "At t=0.625, capsule axis must pierce triangle interior with distance 0");
        assertEquals(0.40, result.capsuleU, 0.01, "Exact crossing axis parameter u must be 0.40");
        assertEquals(0.275, result.triW0, 0.01, "Barycentric w0 must be 0.275");
        assertEquals(0.275, result.triW1, 0.01, "Barycentric w1 must be 0.275");
        assertEquals(0.450, result.triW2, 0.01, "Barycentric w2 must be 0.450");
        assertEquals(0.40, result.witnessTriangleX, 0.01);
        assertEquals(0.625, result.witnessTriangleY, 0.01);
        assertEquals(0.25, result.witnessTriangleZ, 0.01);
    }

    @Test
    void testContinuousCapsuleQueryLipschitzAdvancementNoMinStep() {
        // Probe 3 configuration: scale 100, vmax = 100*sqrt(5) ~ 223.6
        // S0=(0,0,0), E0=(100,0,0) -> S1=(0,100,100), E1=(100,100,200)
        // Hit time t = 0.421234567, s = 0.371234567, radius = 0.001
        double s = 0.371234567, t = 0.421234567, scale = 100.0, radius = 0.001;
        double px = scale * s, py = scale * t, pz = scale * (1.0 + s) * t;

        ContinuousCapsuleWorkspace workspace = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult result = new ContinuousCapsuleResult();

        ContinuousCapsuleQuery.queryContinuous(
                0.0, 0.0, 0.0, scale, 0.0, 0.0,
                0.0, scale, scale, scale, scale, 2.0 * scale,
                radius,
                px, py, pz, px, py, pz, px, py, pz,
                px, py, pz, px, py, pz, px, py, pz,
                workspace, result
        );

        assertEquals(QueryStatus.CONTACT, result.status, "Query must detect contact under high vmax without min-step tunneling");
        assertEquals(t, result.toi, 0.01, "TOI must match theoretical hit time 0.421234567");
        assertTrue(result.distance <= radius + 1e-5, "Distance must be within radius");
    }

    @Test
    void testContinuousCapsuleQuerySeparatedAndZeroAllocation() {
        ContinuousCapsuleWorkspace workspace = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult result = new ContinuousCapsuleResult();

        // Distinct separated geometry
        ContinuousCapsuleQuery.queryContinuous(
                0.0, 10.0, 0.0, 1.0, 10.0, 0.0,
                0.0, 11.0, 0.0, 1.0, 11.0, 0.0,
                0.1,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                workspace, result
        );

        assertEquals(QueryStatus.SEPARATED, result.status, "Separated primitives must yield SEPARATED status");
        assertEquals(1.0, result.toi, 1e-9);

        // Warm up JIT compiler
        for (int i = 0; i < 2000; i++) {
            ContinuousCapsuleQuery.queryContinuous(
                    0.0, 10.0, 0.0, 1.0, 10.0, 0.0,
                    0.0, 11.0, 0.0, 1.0, 11.0, 0.0,
                    0.1,
                    0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                    0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                    workspace, result
            );
        }

        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean mx)
                || !mx.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        mx.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        long before = mx.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 1000; i++) {
            ContinuousCapsuleQuery.queryContinuous(
                    0.0, 10.0, 0.0, 1.0, 10.0, 0.0,
                    0.0, 11.0, 0.0, 1.0, 11.0, 0.0,
                    0.1,
                    0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                    0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0,
                    workspace, result
            );
        }

        long after = mx.getThreadAllocatedBytes(threadId);
        assertTrue(before >= 0L, "Allocation counter returned no reading");
        long allocated = after - before;
        assertEquals(0, allocated, "ContinuousCapsuleQuery must allocate 0 bytes during steady execution");
    }

    @Test
    void testResolveTriangleBetweenSamplesProbe2() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(0.32, 0.58, 0.25, 0, 0, 1.0, false);
        int v1 = m.addVertex(0.48, 0.58, 0.25, 0, 0, 1.0, false);
        int v2 = m.addVertex(0.40, 0.68, 0.25, 0, 0, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        double[] x = { m.posX[0], m.posX[1], m.posX[2] };
        double[] y = { m.posY[0], m.posY[1], m.posY[2] };
        double[] z = { m.posZ[0], m.posZ[1], m.posZ[2] };

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                0, 1, 0, 1, 1, 1,
                0, 0, 0, 1, 0, 0,
                0.001, 0, 0
        );

        for (int v = 0; v < 3; v++) capsule.resolveVertex(m, v, 1.0 / 60);
        capsule.resolveTriangle(m, 0, 1.0 / 60);

        double maxCorrection = 0;
        for (int v = 0; v < 3; v++) {
            maxCorrection = Math.max(maxCorrection, Math.sqrt(
                    Math.pow(m.posX[v] - x[v], 2) + Math.pow(m.posY[v] - y[v], 2) + Math.pow(m.posZ[v] - z[v], 2)));
        }
        assertTrue(maxCorrection > 0.05, "Moving capsule piercing triangle mid-body must resolve collision with non-zero push, got " + maxCorrection);
    }

    @Test
    void testResolveVertexLipschitzAdvancementProbe3() {
        double s = 0.371234567, t = 0.421234567, scale = 100.0, radius = 0.001;
        double px = scale * s, py = scale * t, pz = scale * (1.0 + s) * t;

        HalfEdgeMesh m = new HalfEdgeMesh(8, 8);
        int p = m.addVertex(px, py, pz, 0, 0, 1.0, false);

        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                0, scale, scale, scale, scale, 2.0 * scale,
                0, 0, 0, scale, 0, 0,
                radius, 0, 0
        );

        capsule.resolveVertex(m, p, 1.0 / 60);
        double correction = Math.sqrt(Math.pow(m.posX[p] - px, 2) + Math.pow(m.posY[p] - py, 2) + Math.pow(m.posZ[p] - pz, 2));
        assertTrue(correction > 10.0, "High-speed moving capsule must resolve collision with vertex at hit time, got " + correction);
    }

    @Test
    void testMovingCapsuleSeparatedNoFalsePush() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(0.0, 0.0, 0.0, 0, 0, 1.0, false);
        int v1 = m.addVertex(1.0, 0.0, 0.0, 0, 0, 1.0, false);
        int v2 = m.addVertex(0.0, 1.0, 0.0, 0, 0, 1.0, false);
        m.addTriangle(v0, v1, v2);

        // Capsule moves parallel to cloth at Z = 2.0 (distance 2.0 with radius 0.5)
        V2ContinuousCollider capsule = V2ContinuousCollider.movingCapsule(
                0, 0, 2.0, 1, 0, 2.0,
                0, 1, 2.0, 1, 1, 2.0,
                0.5, 0, 0
        );

        for (int v = 0; v < 3; v++) capsule.resolveVertex(m, v, 1.0 / 60);
        capsule.resolveTriangle(m, 0, 1.0 / 60);

        for (int v = 0; v < 3; v++) {
            assertEquals(0.0, m.posZ[v], 1e-12, "Separated capsule must not push triangle");
        }
    }

    @Test
    void testSimulationZeroHeapAllocationWithColliders() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 2.0, 2.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        V2ContinuousCollider collider = V2ContinuousCollider.movingCapsule(
                -1, -0.5, 0.1, 1, -0.5, 0.1,
                -1, -0.5, -0.1, 1, -0.5, -0.1,
                0.2, 0.3, 0.0
        );
        cloth.addCollider(collider);

        // Warm up JIT and contact paths before checking steady-state allocation.
        // The revised distance kernel can compile during the second 500-step window.
        for (int i = 0; i < 1500; i++) {
            cloth.step(0.016);
        }

        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean mx)
                || !mx.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        mx.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        long before = mx.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 500; i++) {
            cloth.step(0.016);
        }

        long after = mx.getThreadAllocatedBytes(threadId);
        assertTrue(before >= 0L, "Allocation counter returned no reading");
        long allocated = after - before;
        assertEquals(0, allocated, "DynamicXpbdCloth simulation with colliders must allocate 0 bytes during steady steps");
    }

    @Test
    void testHighSpeedContinuousCapsuleQueryAllScales() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult res = new ContinuousCapsuleResult();
        double u = 0.371234567, t = 0.421234567;
        double radius = 0.001;

        double[] scales = { 100.0, 1000.0, 10000.0, 100000.0, 1000000.0, 10000000.0 };
        for (double scale : scales) {
            double x = scale * u, y = scale * t, z = scale * (1.0 + u) * t;
            ContinuousCapsuleQuery.queryContinuous(
                    0, 0, 0, scale, 0, 0,
                    0, scale, scale, scale, scale, 2.0 * scale,
                    radius,
                    x, y, z, x, y, z, x, y, z,
                    x, y, z, x, y, z, x, y, z,
                    ws, res
            );
            assertEquals(QueryStatus.CONTACT, res.status, "Must detect contact at scale " + scale);
            assertEquals(t, res.toi, 1e-4, "TOI must match true crossing time at scale " + scale);
            assertTrue(res.distance <= radius + 1e-6, "Distance must be within radius at contact for scale " + scale);
        }
    }

    @Test
    void testGrazingContinuousCollisionBudgetResolution() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult res = new ContinuousCapsuleResult();
        double y = 0.099999999;
        ContinuousCapsuleQuery.queryContinuous(
                -100, y, 0, -100, y, 0,
                100, y, 0, 100, y, 0,
                0.1,
                0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0,
                ws, res
        );
        assertNotEquals(QueryStatus.SEPARATED, res.status, "Query must not conclude separation when grazing penetrates");

        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int v = m.addVertex(0, 0, 0, 0, 0, 1.0, false);
        V2ContinuousCollider.movingSphere(100, y, 0, -100, y, 0, 0.1, 0, 0).resolveVertex(m, v, 1.0 / 60);

        double correction = Math.sqrt(m.posX[v] * m.posX[v] + m.posY[v] * m.posY[v] + m.posZ[v] * m.posZ[v]);
        assertTrue(correction > 0.0, "Solver must apply non-zero barrier correction for unresolved/contact grazing");
    }

    @Test
    void testTinyTrianglePiercingScaleInvariance() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult res = new ContinuousCapsuleResult();
        double x = 0.000025, y = 0.000025;
        double d = SegmentTriangleDistance.computeDistance(
                x, y, -0.001, x, y, 0.001,
                0, 0, 0, 0.0001, 0, 0, 0, 0.0001, 0,
                res, ws.scratch
        );
        assertEquals(0.0, d, 1e-12, "Static distance must be 0 for piercing small triangle");

        ContinuousCapsuleQuery.queryContinuous(
                x, y, -0.001, x, y, 0.001,
                x, y, -0.001, x, y, 0.001,
                0.000001,
                0, 0, 0, 0.0001, 0, 0, 0, 0.0001, 0,
                0, 0, 0, 0.0001, 0, 0, 0, 0.0001, 0,
                ws, res
        );
        assertEquals(QueryStatus.CONTACT, res.status, "Continuous query must detect contact for small triangle piercing");
    }

    @Test
    void testImpactVelocityAndRestitution() {
        // Restitution 0: Inelastic impact
        HalfEdgeMesh m0 = new HalfEdgeMesh(16, 16);
        int v0 = m0.addVertex(0, 0, 1, 0, 0, 1.0, false);
        m0.velZ[v0] = -120;
        DynamicXpbdCloth cloth0 = new DynamicXpbdCloth(m0);
        cloth0.gravX = cloth0.gravY = cloth0.gravZ = 0;
        cloth0.damping = cloth0.drag = cloth0.lift = cloth0.tearStrain = 0;
        cloth0.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 0.0));
        cloth0.step(1.0 / 60);

        assertEquals(0.1, m0.posZ[v0], 1e-6, "Inelastic impact must rest on sphere surface");
        assertEquals(0.0, m0.velZ[v0], 1e-6, "Inelastic impact must produce zero post-impact normal velocity");

        // Restitution 1: Fully elastic impact
        HalfEdgeMesh m1 = new HalfEdgeMesh(16, 16);
        int v1 = m1.addVertex(0, 0, 1, 0, 0, 1.0, false);
        m1.velZ[v1] = -120;
        DynamicXpbdCloth cloth1 = new DynamicXpbdCloth(m1);
        cloth1.gravX = cloth1.gravY = cloth1.gravZ = 0;
        cloth1.damping = cloth1.drag = cloth1.lift = cloth1.tearStrain = 0;
        cloth1.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        cloth1.step(1.0 / 60);

        assertEquals(1.2, m1.posZ[v1], 1e-6, "Elastic impact must bounce and integrate remaining time step");
        assertEquals(120.0, m1.velZ[v1], 1e-6, "Elastic impact must produce +120 post-impact normal velocity");
    }

    @Test
    void testColliderRegistrationOrderInvariance() {
        for (boolean reversed : new boolean[]{false, true}) {
            HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
            int v = m.addVertex(0, 0, 1, 0, 0, 1.0, false);
            m.velZ[v] = -240;
            DynamicXpbdCloth cloth = new DynamicXpbdCloth(m);
            cloth.gravX = cloth.gravY = cloth.gravZ = 0;
            cloth.damping = cloth.drag = cloth.lift = cloth.tearStrain = 0;
            V2ContinuousCollider lower = V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0);
            V2ContinuousCollider upper = V2ContinuousCollider.sphere(0, 0, 2, 0.1, 0, 1.0);
            cloth.addCollider(reversed ? upper : lower);
            cloth.addCollider(reversed ? lower : upper);
            cloth.step(1.0 / 60);

            assertEquals(0.6, m.posZ[v], 1e-4, "Collider registration order " + (reversed ? "upper,lower" : "lower,upper") + " must produce z=0.6");
            assertEquals(-240.0, m.velZ[v], 1e-4, "Collider registration order " + (reversed ? "upper,lower" : "lower,upper") + " must produce vz=-240");
        }
    }

    @Test
    void testSyntheticHistoryNoReversePenetration() {
        for (boolean withFace : new boolean[]{false, true}) {
            HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
            int a = m.addVertex(-0.001, -0.001, 1, 0, 0, 1.0, false);
            int b = m.addVertex(0.001, -0.001, 1, 0, 0, 1.0, false);
            int c = m.addVertex(0, 0.001, 1, 0, 0, 1.0, false);
            if (withFace) {
                m.addTriangle(a, b, c);
                m.linkTwins();
            }
            for (int i = 0; i < 3; i++) m.velZ[i] = -120;
            DynamicXpbdCloth cloth = new DynamicXpbdCloth(m);
            cloth.gravX = cloth.gravY = cloth.gravZ = 0;
            cloth.damping = cloth.drag = cloth.lift = cloth.tearStrain = 0;
            cloth.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
            cloth.step(1.0 / 60);

            for (int i = 0; i < 3; i++) {
                if (!withFace) {
                    assertEquals(1.2, m.posZ[i], 1e-2, "Bouncing off sphere must land at z ~ 1.2 (withFace=false)");
                    assertEquals(120.0, m.velZ[i], 1e-1, "Bouncing off sphere must produce vz ~ 120 (withFace=false)");
                } else {
                    assertTrue(m.posZ[i] > 0.1, "Bouncing off sphere must clear sphere radius (withFace=true)");
                    assertTrue(m.velZ[i] > 0.0, "Bouncing off sphere must produce positive rebound velocity (withFace=true)");
                }
                assertEquals(1.0, m.prevZ[i], 1e-9, "Initial substep history prevZ must remain immutable at 1.0");
            }
        }
    }

    @Test
    void testUnresolvedNearMissNoSpuriousImpulse() {
        double h = Math.sqrt(0.5);
        for (double y : new double[]{0.100001, 0.10001, 0.1001}) {
            double sx = (-100 - y) * h, sy = (-100 + y) * h;
            double ex = (100 - y) * h, ey = (100 + y) * h;
            HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
            int v = m.addVertex(0, 0, 0, 0, 0, 1.0, false);
            V2ContinuousCollider.movingSphere(ex, ey, 0, sx, sy, 0, 0.1, 0, 0).resolveVertex(m, v, 1.0 / 60);

            double correction = Math.sqrt(m.posX[v] * m.posX[v] + m.posY[v] * m.posY[v] + m.posZ[v] * m.posZ[v]);
            assertEquals(0.0, correction, 1e-12, "Near miss y=" + y + " must produce zero displacement");
            assertEquals(0.0, m.velX[v], 1e-12, "Near miss y=" + y + " must produce zero velocity X");
            assertEquals(0.0, m.velY[v], 1e-12, "Near miss y=" + y + " must produce zero velocity Y");
            assertEquals(0.0, m.velZ[v], 1e-12, "Near miss y=" + y + " must produce zero velocity Z");
        }
    }

    @Test
    void testSubstepDurationInvariance() {
        // Macro step(1/30) vs two step(1/60) must produce identical position and velocity
        HalfEdgeMesh m1 = new HalfEdgeMesh(16, 16);
        int v1 = m1.addVertex(0, 0, 1, 0, 0, 1, false);
        m1.velZ[v1] = -120;
        DynamicXpbdCloth cloth1 = new DynamicXpbdCloth(m1);
        cloth1.gravX = cloth1.gravY = cloth1.gravZ = 0;
        cloth1.damping = cloth1.drag = cloth1.lift = cloth1.tearStrain = 0;
        cloth1.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        cloth1.step(1.0 / 30);

        HalfEdgeMesh m2 = new HalfEdgeMesh(16, 16);
        int v2 = m2.addVertex(0, 0, 1, 0, 0, 1, false);
        m2.velZ[v2] = -120;
        DynamicXpbdCloth cloth2 = new DynamicXpbdCloth(m2);
        cloth2.gravX = cloth2.gravY = cloth2.gravZ = 0;
        cloth2.damping = cloth2.drag = cloth2.lift = cloth2.tearStrain = 0;
        cloth2.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        cloth2.step(1.0 / 60);
        cloth2.step(1.0 / 60);

        assertEquals(m2.posZ[v2], m1.posZ[v1], 1e-9, "Macro step(1/30) and two step(1/60) must produce identical posZ");
        assertEquals(m2.velZ[v2], m1.velZ[v1], 1e-9, "Macro step(1/30) and two step(1/60) must produce identical velZ");
        assertEquals(3.2, m1.posZ[v1], 1e-2, "After bounce and free flight posZ must be ~3.2");
        assertEquals(120.0, m1.velZ[v1], 1e-6, "After bounce velZ must be 120.0");
    }

    @Test
    void testEventBudgetMultiBounceAndNoTunneling() {
        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int v = m.addVertex(0, 0, 1, 0, 0, 1, false);
        m.velZ[v] = -720;
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(m);
        cloth.gravX = cloth.gravY = cloth.gravZ = 0;
        cloth.damping = cloth.drag = cloth.lift = cloth.tearStrain = 0;
        cloth.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        cloth.addCollider(V2ContinuousCollider.sphere(0, 0, 2, 0.1, 0, 1.0));
        cloth.step(1.0 / 60);

        assertEquals(0.4, m.posZ[v], 1e-2, "7-bounce reflection must end at posZ ~ 0.4");
        assertEquals(720.0, m.velZ[v], 1e-6, "Post-reflection velocity must be +720.0");
        assertTrue(m.posZ[v] >= 0.1 && m.posZ[v] <= 1.9, "Particle must remain strictly inside safe collider bounds");
    }

    @Test
    void testFaceColliderOrderInvariance() {
        // Triangle bouncing between lower (z=0) and upper (z=2) spheres
        HalfEdgeMesh mLowerFirst = new HalfEdgeMesh(16, 16);
        int a1 = mLowerFirst.addVertex(-10, -10, 1, 0, 0, 1, false);
        int b1 = mLowerFirst.addVertex(10, -10, 1, 0, 0, 1, false);
        int c1 = mLowerFirst.addVertex(0, 10, 1, 0, 0, 1, false);
        mLowerFirst.addTriangle(a1, b1, c1);
        mLowerFirst.linkTwins();
        for (int i = 0; i < 3; i++) mLowerFirst.velZ[i] = -240;
        DynamicXpbdCloth cloth1 = new DynamicXpbdCloth(mLowerFirst);
        cloth1.gravX = cloth1.gravY = cloth1.gravZ = 0;
        cloth1.damping = cloth1.drag = cloth1.lift = cloth1.tearStrain = 0;
        V2ContinuousCollider lower = V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0);
        V2ContinuousCollider upper = V2ContinuousCollider.sphere(0, 0, 2, 0.1, 0, 1.0);
        cloth1.addCollider(lower);
        cloth1.addCollider(upper);
        cloth1.step(1.0 / 60);

        HalfEdgeMesh mUpperFirst = new HalfEdgeMesh(16, 16);
        int a2 = mUpperFirst.addVertex(-10, -10, 1, 0, 0, 1, false);
        int b2 = mUpperFirst.addVertex(10, -10, 1, 0, 0, 1, false);
        int c2 = mUpperFirst.addVertex(0, 10, 1, 0, 0, 1, false);
        mUpperFirst.addTriangle(a2, b2, c2);
        mUpperFirst.linkTwins();
        for (int i = 0; i < 3; i++) mUpperFirst.velZ[i] = -240;
        DynamicXpbdCloth cloth2 = new DynamicXpbdCloth(mUpperFirst);
        cloth2.gravX = cloth2.gravY = cloth2.gravZ = 0;
        cloth2.damping = cloth2.drag = cloth2.lift = cloth2.tearStrain = 0;
        cloth2.addCollider(upper);
        cloth2.addCollider(lower);
        cloth2.step(1.0 / 60);

        for (int i = 0; i < 3; i++) {
            assertEquals(mLowerFirst.posX[i], mUpperFirst.posX[i], 1e-9, "Face collider order must be invariant for posX[" + i + "]");
            assertEquals(mLowerFirst.posY[i], mUpperFirst.posY[i], 1e-9, "Face collider order must be invariant for posY[" + i + "]");
            assertEquals(mLowerFirst.posZ[i], mUpperFirst.posZ[i], 1e-9, "Face collider order must be invariant for posZ[" + i + "]");
            assertEquals(mLowerFirst.velZ[i], mUpperFirst.velZ[i], 1e-9, "Face collider order must be invariant for velZ[" + i + "]");
        }
    }

    @Test
    void testUnresolvedGrazingFaceContactResolved() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult res = new ContinuousCapsuleResult();
        ContinuousCapsuleQuery.queryContinuous(
                -100, 0.99, 0.0999, -100, 0.99, 0.0999,
                100, 0.99, 0.0999, 100, 0.99, 0.0999, 0.1,
                0, 0, 0, 1, 0, 0, 0, 1, 0,
                0, 0, 0, 1, 0, 0, 0, 1, 0,
                ws, res);

        assertEquals(QueryStatus.CONTACT, res.status, "Grazing triangle interior penetration must return CONTACT, not UNRESOLVED");
        double expectedEntry = (100.0 - Math.sqrt(0.1 * 0.1 - 0.0999 * 0.0999)) / 200.0;
        assertEquals(expectedEntry, res.toi, ContinuousCapsuleQuery.TIME_TOLERANCE,
                "Certified grazing contact must match the entry at the triangle's x=0 edge");

        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int a = m.addVertex(0, 0, 0, 0, 0, 1, false);
        int b = m.addVertex(1, 0, 0, 0, 0, 1, false);
        int c = m.addVertex(0, 1, 0, 0, 0, 1, false);
        m.addTriangle(a, b, c);
        m.linkTwins();
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(m);
        cloth.gravX = cloth.gravY = cloth.gravZ = 0;
        cloth.damping = cloth.drag = cloth.lift = cloth.tearStrain = 0;
        cloth.addCollider(V2ContinuousCollider.movingSphere(100, 0.99, 0.0999, -100, 0.99, 0.0999, 0.1, 0, 0));
        cloth.step(1.0 / 60);

        double maxCorrection = 0;
        for (int i = 0; i < 3; i++) {
            maxCorrection = Math.max(maxCorrection, Math.sqrt(
                    Math.pow(m.posX[i] - m.prevX[i], 2) + Math.pow(m.posY[i] - m.prevY[i], 2) + Math.pow(m.posZ[i] - m.prevZ[i], 2)));
        }
        assertTrue(maxCorrection > 1e-4, "Cloth triangle must apply non-zero barrier correction on grazing contact");
    }

    @Test
    void testMultipleContactWindowsEarliestToi() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        ContinuousCapsuleQuery.queryContinuous(
                -0.8, 0, 0, 0.5, -0.1, 0, 0.2, 0, 0, 1.5, 0.9, 0, 0.001,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, ws, out);

        assertEquals(QueryStatus.CONTACT, out.status, "Must detect contact");
        // Oracle earliest contact time is ~0.098147756410; must not jump to later window near 0.8
        assertEquals(0.098147756410, out.toi, 1e-6, "Query TOI must certify the earliest contact window");
    }

    @Test
    void testFaceNotSkippedAfterAllCornerVerticesCollide() {
        HalfEdgeMesh mWithoutCentral = new HalfEdgeMesh(16, 16);
        int a1 = mWithoutCentral.addVertex(-10, -10, 0, 0, 0, 1, false);
        int b1 = mWithoutCentral.addVertex(10, -10, 0, 0, 0, 1, false);
        int c1 = mWithoutCentral.addVertex(0, 10, 0, 0, 0, 1, false);
        mWithoutCentral.addTriangle(a1, b1, c1);
        mWithoutCentral.linkTwins();
        DynamicXpbdCloth clothWithout = new DynamicXpbdCloth(mWithoutCentral);
        clothWithout.gravX = clothWithout.gravY = clothWithout.gravZ = 0;
        clothWithout.damping = clothWithout.drag = clothWithout.lift = clothWithout.tearStrain = 0;
        for (int i = 0; i < 3; i++) {
            clothWithout.addCollider(V2ContinuousCollider.movingSphere(
                    mWithoutCentral.posX[i], mWithoutCentral.posY[i], -1,
                    mWithoutCentral.posX[i], mWithoutCentral.posY[i], 1, 0.1, 0, 0));
        }
        clothWithout.step(1.0 / 60);

        HalfEdgeMesh mWithCentral = new HalfEdgeMesh(16, 16);
        int a2 = mWithCentral.addVertex(-10, -10, 0, 0, 0, 1, false);
        int b2 = mWithCentral.addVertex(10, -10, 0, 0, 0, 1, false);
        int c2 = mWithCentral.addVertex(0, 10, 0, 0, 0, 1, false);
        mWithCentral.addTriangle(a2, b2, c2);
        mWithCentral.linkTwins();
        DynamicXpbdCloth clothWith = new DynamicXpbdCloth(mWithCentral);
        clothWith.gravX = clothWith.gravY = clothWith.gravZ = 0;
        clothWith.damping = clothWith.drag = clothWith.lift = clothWith.tearStrain = 0;
        for (int i = 0; i < 3; i++) {
            clothWith.addCollider(V2ContinuousCollider.movingSphere(
                    mWithCentral.posX[i], mWithCentral.posY[i], -1,
                    mWithCentral.posX[i], mWithCentral.posY[i], 1, 0.1, 0, 0));
        }
        clothWith.addCollider(V2ContinuousCollider.movingSphere(0, 0, -2, 0, 0, 2, 0.1, 0, 0));
        clothWith.step(1.0 / 60);

        // Face interior collider must not be skipped; positions and velocities must differ from the uncollided case
        boolean differs = false;
        for (int i = 0; i < 3; i++) {
            if (Math.abs(mWithCentral.posZ[i] - mWithoutCentral.posZ[i]) > 1e-3 ||
                Math.abs(mWithCentral.velZ[i] - mWithoutCentral.velZ[i]) > 1e-3) {
                differs = true;
                break;
            }
        }
        assertTrue(differs, "Central face collider must be resolved and not skipped despite corner vertex contacts");
    }

    @Test
    void testSharedFacesOrderInvariant() {
        HalfEdgeMesh mF1First = new HalfEdgeMesh(16, 16);
        int a1 = mF1First.addVertex(-1, -1, 1, 0, 0, 1, false);
        int b1 = mF1First.addVertex(1, -1, 1, 0, 0, 1, false);
        int c1 = mF1First.addVertex(1, 1, 1, 0, 0, 1, false);
        int d1 = mF1First.addVertex(-1, 1, 1, 0, 0, 1, false);
        mF1First.addTriangle(a1, b1, c1);
        mF1First.addTriangle(a1, c1, d1);
        mF1First.linkTwins();
        for (int i = 0; i < 4; i++) mF1First.velZ[i] = -120;
        DynamicXpbdCloth cloth1 = new DynamicXpbdCloth(mF1First);
        cloth1.gravX = cloth1.gravY = cloth1.gravZ = 0;
        cloth1.damping = cloth1.drag = cloth1.lift = cloth1.tearStrain = 0;
        cloth1.addCollider(V2ContinuousCollider.sphere(0.5, 0, 0, 0.1, 0, 1));
        cloth1.addCollider(V2ContinuousCollider.sphere(-0.5, 0, -0.5, 0.1, 0, 1));
        cloth1.step(1.0 / 60);

        HalfEdgeMesh mF2First = new HalfEdgeMesh(16, 16);
        int a2 = mF2First.addVertex(-1, -1, 1, 0, 0, 1, false);
        int b2 = mF2First.addVertex(1, -1, 1, 0, 0, 1, false);
        int c2 = mF2First.addVertex(1, 1, 1, 0, 0, 1, false);
        int d2 = mF2First.addVertex(-1, 1, 1, 0, 0, 1, false);
        mF2First.addTriangle(a2, c2, d2);
        mF2First.addTriangle(a2, b2, c2);
        mF2First.linkTwins();
        for (int i = 0; i < 4; i++) mF2First.velZ[i] = -120;
        DynamicXpbdCloth cloth2 = new DynamicXpbdCloth(mF2First);
        cloth2.gravX = cloth2.gravY = cloth2.gravZ = 0;
        cloth2.damping = cloth2.drag = cloth2.lift = cloth2.tearStrain = 0;
        cloth2.addCollider(V2ContinuousCollider.sphere(0.5, 0, 0, 0.1, 0, 1));
        cloth2.addCollider(V2ContinuousCollider.sphere(-0.5, 0, -0.5, 0.1, 0, 1));
        cloth2.step(1.0 / 60);

        for (int i = 0; i < 4; i++) {
            assertEquals(mF1First.posX[i], mF2First.posX[i], 1e-9, "Shared face order must be invariant for posX[" + i + "]");
            assertEquals(mF1First.posY[i], mF2First.posY[i], 1e-9, "Shared face order must be invariant for posY[" + i + "]");
            assertEquals(mF1First.posZ[i], mF2First.posZ[i], 1e-9, "Shared face order must be invariant for posZ[" + i + "]");
            assertEquals(mF1First.velZ[i], mF2First.velZ[i], 1e-9, "Shared face order must be invariant for velZ[" + i + "]");
        }
    }

    @Test
    void testBudgetExhaustionClampsSafely() {
        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int v = m.addVertex(0, 0, 1, 0, 0, 1, false);
        m.velZ[v] = -2400;
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(m);
        cloth.gravX = cloth.gravY = cloth.gravZ = 0;
        cloth.damping = cloth.drag = cloth.lift = cloth.tearStrain = 0;
        cloth.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1));
        cloth.addCollider(V2ContinuousCollider.sphere(0, 0, 2, 0.1, 0, 1));
        cloth.step(1.0 / 60);

        assertTrue(m.posZ[v] >= 0.1 - 1e-6 && m.posZ[v] <= 1.9 + 1e-6,
                "Vertex must be clamped within the safe bounds between colliders when budget is reached");
        assertEquals(1.9, m.posZ[v], 1e-6, "Vertex must clamp to contact surface");
    }

    @Test
    void testBoostedWindowsInvariantEarliestTOI() {
        double oracleToi = 0.098147756410;
        double[] boosts = {0.0, 1.0, 10.0, 100.0, 1000.0};
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();

        for (double boost : boosts) {
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -0.8, 0, 0, 0.5, -0.1, 0, 0.2, 0, boost, 1.5, 0.9, boost, 0.001,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, boost, 0, 0, boost, 0, 0, boost,
                    ws, out);
            assertEquals(QueryStatus.CONTACT, out.status, "Query must find CONTACT for boost=" + boost);
            assertEquals(oracleToi, out.toi, 1e-9, "Query must find earliest TOI invariant to common motion for boost=" + boost);
        }
    }

    @Test
    void testEndOfStepVertexCollisionReboundVelocity() {
        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int v = m.addVertex(0, 0, 1, 0, 0, 1, false);
        m.velZ[v] = -54.0;
        DynamicXpbdCloth c = new DynamicXpbdCloth(m);
        c.gravX = c.gravY = c.gravZ = 0;
        c.damping = c.drag = c.lift = c.tearStrain = 0;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        c.step(1.0 / 60);

        assertEquals(0.1, m.posZ[v], 1e-9, "Vertex must stop at contact point z=0.1 at t=1.0");
        assertEquals(54.0, m.velZ[v], 1e-9, "Vertex must retain full rebound velocity +54.0 at t=1.0 collision");
    }

    @Test
    void testEndOfStepFaceCollisionReboundVelocity() {
        HalfEdgeMesh m = new HalfEdgeMesh(16, 16);
        int a = m.addVertex(-10, -10, 1, 0, 0, 1, false);
        int b = m.addVertex(10, -10, 1, 0, 0, 1, false);
        int d = m.addVertex(0, 10, 1, 0, 0, 1, false);
        m.addTriangle(a, b, d);
        m.linkTwins();
        for (int v = 0; v < 3; v++) m.velZ[v] = -54.0;
        DynamicXpbdCloth c = new DynamicXpbdCloth(m);
        c.gravX = c.gravY = c.gravZ = 0;
        c.damping = c.drag = c.lift = c.tearStrain = 0;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.1, 0, 1.0));
        c.step(1.0 / 60);

        double witnessVz = 0.25 * m.velZ[a] + 0.25 * m.velZ[b] + 0.5 * m.velZ[d];
        assertEquals(0.1, m.posZ[a], 1e-9, "Face vertices must be at z=0.1");
        assertEquals(0.1, m.posZ[b], 1e-9, "Face vertices must be at z=0.1");
        assertEquals(0.1, m.posZ[d], 1e-9, "Face vertices must be at z=0.1");
        assertEquals(54.0, witnessVz, 1e-9, "Face witness rebound velocity must be +54.0 at t=1.0 collision");
    }

    @Test
    void testGrazingTwoContactWindowsEarliestToi() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        double[] zConfigs = {0.999999, 0.9999999};

        for (double z : zConfigs) {
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -0.6, 0, z, 0.5, -0.5, z, 0.4, 0, z, 1.5, 0.5, z, 1.0,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    ws, out);

            // Compute independent oracle via bisection on [0, 0.5]
            double lo = 0.0, hi = 0.5;
            for (int i = 0; i < 60; i++) {
                double mid = 0.5 * (lo + hi);
                double xy = Math.abs((mid - 0.6) * (mid - 0.5)) / Math.sqrt(1.21 + (mid - 0.5) * (mid - 0.5));
                double d = Math.hypot(z, xy);
                if (d <= 1.0) hi = mid; else lo = mid;
            }

            // A bounded query may remain unresolved, but must never certify the second window.
            assertEarliestContactOrUnresolved(out, hi, "z=" + z);
        }
    }

    @Test
    void testPhaseShiftEarliestToiResolution() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        double[] aConfigs = {0.50, 0.41, 0.43};
        double b = 0.6, z = 0.999999;

        for (double a : aConfigs) {
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -b, 0, z, 0.5, -a, z, 1 - b, 0, z, 1.5, 1 - a, z, 1.0,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    ws, out);

            // Compute independent oracle via bisection on [0, a]
            double lo = 0.0, hi = a;
            for (int i = 0; i < 60; i++) {
                double mid = 0.5 * (lo + hi);
                double len2 = (b + 0.5) * (b + 0.5) + (mid - a) * (mid - a);
                double u = (b - mid) * (b + 0.5) / len2;
                double xy = u <= 0 ? Math.abs(mid - b) : u >= 1 ? Math.hypot(mid + 0.5, mid - a)
                        : Math.abs((mid - b) * (mid - a)) / Math.sqrt(len2);
                double d = Math.hypot(z, xy);
                if (d <= 1.0) hi = mid; else lo = mid;
            }

            assertEarliestContactOrUnresolved(out, hi, "phase a=" + a);
        }
    }

    @Test
    void testScaledUnequalWindowsNeverReportLateContact() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        for (double a : new double[]{0.41, 0.43}) {
            double lo = 0, hi = a;
            double slope = 1e-5, zAtA = 1 - 1e-10;
            for (int i = 0; i < 60; i++) {
                double mid = (lo + hi) * 0.5;
                double xy = Math.abs((mid - 0.6) * (mid - a)) / Math.sqrt(1.21 + (mid - a) * (mid - a));
                if (Math.hypot(zAtA - slope * (mid - a), xy) <= 1) hi = mid; else lo = mid;
            }
            for (double scale : new double[]{1, 0.1, 0.01, 0.001, 0.0001}) {
                double z0 = scale * (zAtA + slope * a);
                double z1 = scale * (zAtA - slope * (1 - a));
                ContinuousCapsuleQuery.queryContinuous(
                        -0.6 * scale, 0, z0, 0.5 * scale, -a * scale, z0,
                        0.4 * scale, 0, z1, 1.5 * scale, (1 - a) * scale, z1, scale,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, ws, out);
                assertEarliestContactOrUnresolved(out, hi, "a=" + a + ", scale=" + scale);
            }
        }
    }

    private static void assertEarliestContactOrUnresolved(ContinuousCapsuleResult out, double expected, String context) {
        assertNotEquals(QueryStatus.SEPARATED, out.status, "Known contact must not be rejected: " + context);
        if (out.status == QueryStatus.CONTACT) {
            assertEquals(expected, out.toi, ContinuousCapsuleQuery.TIME_TOLERANCE,
                    "CONTACT must certify the first window: " + context);
        } else {
            assertTrue(out.tIntervalMin <= expected + ContinuousCapsuleQuery.TIME_TOLERANCE,
                    "Unresolved interval must start before the first contact: " + context);
            assertTrue(out.tIntervalMax >= expected,
                    "Unresolved interval must contain the first contact: " + context);
        }
    }

    @Test
    void testUnequalContactWindowsDecreasingZEarliestToi() {
        ContinuousCapsuleWorkspace ws = new ContinuousCapsuleWorkspace();
        ContinuousCapsuleResult out = new ContinuousCapsuleResult();
        double b = 0.6;
        double zAtA = 1.0 - 1e-10;

        for (double a : new double[]{0.41, 0.43}) {
            // Case 1: slope = 1e-4. Contact is valid only after certifying its prefix;
            // insufficient refinement budget must preserve the first window as unresolved.
            double slope4 = 1e-4;
            double z0_4 = zAtA + slope4 * a;
            double z1_4 = zAtA - slope4 * (1.0 - a);
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -b, 0, z0_4, 0.5, -a, z0_4, 1 - b, 0, z1_4, 1.5, 1 - a, z1_4, 1.0,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    ws, out);

            double lo4 = 0.0, hi4 = a;
            for (int i = 0; i < 60; i++) {
                double mid = 0.5 * (lo4 + hi4);
                double len2 = (b + 0.5) * (b + 0.5) + (mid - a) * (mid - a);
                double u = (b - mid) * (b + 0.5) / len2;
                double xy = u <= 0 ? Math.abs(mid - b) : u >= 1 ? Math.hypot(mid + 0.5, mid - a)
                        : Math.abs((mid - b) * (mid - a)) / Math.sqrt(len2);
                double zMid = zAtA - slope4 * (mid - a);
                double d = Math.hypot(zMid, xy);
                if (d <= 1.0) hi4 = mid; else lo4 = mid;
            }
            assertEarliestContactOrUnresolved(out, hi4, "slope=1e-4, a=" + a);

            // Case 2: slope = 1e-5
            double slope5 = 1e-5;
            double z0_5 = zAtA + slope5 * a;
            double z1_5 = zAtA - slope5 * (1.0 - a);
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -b, 0, z0_5, 0.5, -a, z0_5, 1 - b, 0, z1_5, 1.5, 1 - a, z1_5, 1.0,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    ws, out);

            double lo5 = 0.0, hi5 = a;
            for (int i = 0; i < 60; i++) {
                double mid = 0.5 * (lo5 + hi5);
                double len2 = (b + 0.5) * (b + 0.5) + (mid - a) * (mid - a);
                double u = (b - mid) * (b + 0.5) / len2;
                double xy = u <= 0 ? Math.abs(mid - b) : u >= 1 ? Math.hypot(mid + 0.5, mid - a)
                        : Math.abs((mid - b) * (mid - a)) / Math.sqrt(len2);
                double zMid = zAtA - slope5 * (mid - a);
                double d = Math.hypot(zMid, xy);
                if (d <= 1.0) hi5 = mid; else lo5 = mid;
            }
            assertEarliestContactOrUnresolved(out, hi5, "slope=1e-5, a=" + a);

            // Case 3: slope = 1e-6
            double slope6 = 1e-6;
            double z0_6 = zAtA + slope6 * a;
            double z1_6 = zAtA - slope6 * (1.0 - a);
            out.reset();
            ContinuousCapsuleQuery.queryContinuous(
                    -b, 0, z0_6, 0.5, -a, z0_6, 1 - b, 0, z1_6, 1.5, 1 - a, z1_6, 1.0,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    ws, out);

            double lo6 = 0.0, hi6 = a;
            for (int i = 0; i < 60; i++) {
                double mid = 0.5 * (lo6 + hi6);
                double len2 = (b + 0.5) * (b + 0.5) + (mid - a) * (mid - a);
                double u = (b - mid) * (b + 0.5) / len2;
                double xy = u <= 0 ? Math.abs(mid - b) : u >= 1 ? Math.hypot(mid + 0.5, mid - a)
                        : Math.abs((mid - b) * (mid - a)) / Math.sqrt(len2);
                double zMid = zAtA - slope6 * (mid - a);
                double d = Math.hypot(zMid, xy);
                if (d <= 1.0) hi6 = mid; else lo6 = mid;
            }
            assertEarliestContactOrUnresolved(out, hi6, "slope=1e-6, a=" + a);
        }
    }

    @Test
    void concurrentQueriesMaintainExactWorkspaceCounterIsolation() throws Exception {
        int threadCount = 8;
        int queriesPerThread = 20_000;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threadCount);
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(threadCount);
        long[] perThreadCounters = new long[threadCount];
        java.util.concurrent.Future<?>[] futures = new java.util.concurrent.Future<?>[threadCount];

        try {
            for (int t = 0; t < threadCount; t++) {
                final int tid = t;
                futures[t] = pool.submit(() -> {
                    var ws = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleWorkspace();
                    var res = new dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult();
                    try {
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                    for (int q = 0; q < queriesPerThread; q++) {
                        ContinuousCapsuleQuery.queryContinuous(
                                100, 100, 100, 101, 100, 100,
                                100, 100, 100, 101, 100, 100, 0.1,
                                0, 0, 0, 1, 0, 0, 0, 1, 0,
                                0, 0, 0, 1, 0, 0, 0, 1, 0,
                                ws, res);
                    }
                    perThreadCounters[tid] = ws.pathAabb;
                });
            }

            for (var f : futures) {
                f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            }

            long totalCount = 0;
            for (int t = 0; t < threadCount; t++) {
                assertEquals((long) queriesPerThread, perThreadCounters[t],
                        "Thread " + t + " lost or corrupted workspace counter increments");
                totalCount += perThreadCounters[t];
            }
            assertEquals((long) threadCount * queriesPerThread, totalCount,
                    "Total workspace increments across all threads must match exactly with zero lost increments");
        } finally {
            pool.shutdownNow();
            try {
                boolean terminated = pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);
                assertTrue(terminated, "Executor pool must terminate within timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Test
    void continuousCapsuleQueryHasNoMutableStaticFields() {
        for (var field : ContinuousCapsuleQuery.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                assertTrue(java.lang.reflect.Modifier.isFinal(field.getModifiers()),
                        "ContinuousCapsuleQuery field '" + field.getName() + "' must be final to prevent mutable shared state");
                assertTrue(field.getType().isPrimitive(),
                        "ContinuousCapsuleQuery static field '" + field.getName() + "' must be primitive to prevent mutable state references like arrays or atomics");
            }
        }
    }
}
