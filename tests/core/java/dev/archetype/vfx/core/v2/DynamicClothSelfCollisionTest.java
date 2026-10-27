package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.physics.DynamicClothSelfCollision;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DynamicClothSelfCollisionTest {
    private static int vertex(HalfEdgeMesh m, double x, double y, double z, boolean pinned) {
        return m.addVertex(x, y, z, 0, 0, 1, pinned);
    }

    @Test void parallelSheetsSlidingWithoutContactReceiveNoCorrection() {
        for (int permutation = 0; permutation < 3; permutation++) {
            var m = new HalfEdgeMesh(32, 32);
            m.addTriangle(vertex(m,-.1,-2,-2,true), vertex(m,.1,-2,-2,true), vertex(m,0,2,2,true));
            m.addTriangle(vertex(m,-2,-.01,.99,false), vertex(m,-2,.01,1.01,false), vertex(m,-1.98,0,1,false));
            m.linkTwins();
            for (int v = 3; v < 6; v++) m.posX[v] += 4;
            // Coordinate permutations and a translated world must preserve the
            // gap 1/sqrt(2) between planes z-y=0 and z-y=1 throughout the sweep.
            for (int v = 0; v < 6; v++) {
                for (int rotate = 0; rotate < permutation; rotate++) {
                    double x = m.posX[v]; m.posX[v] = m.posY[v]; m.posY[v] = m.posZ[v]; m.posZ[v] = x;
                    x = m.prevX[v]; m.prevX[v] = m.prevY[v]; m.prevY[v] = m.prevZ[v]; m.prevZ[v] = x;
                }
                m.posX[v] += 1e6; m.prevX[v] += 1e6;
            }
            double[] x = m.posX.clone(), y = m.posY.clone(), z = m.posZ.clone();
            new DynamicClothSelfCollision(m).solve(.04, .7);
            for (int v = 0; v < 6; v++) {
                assertEquals(x[v], m.posX[v], 0);
                assertEquals(y[v], m.posY[v], 0);
                assertEquals(z[v], m.posZ[v], 0);
            }
        }
    }

    @Test void fastEdgeInteriorCrossingIsBlockedWithoutVertexFaceContact() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-2,0,0,true), vertex(m,2,0,0,true), vertex(m,-2,-.01,0,true));
        m.addTriangle(vertex(m,0,-2,1,false), vertex(m,0,2,1,false), vertex(m,.01,-2,1,false));
        m.linkTwins();
        for (int v = 3; v < 6; v++) m.posZ[v] = -1;
        new DynamicClothSelfCollision(m).solve(.04, 0);
        assertTrue((m.posZ[3] + m.posZ[4]) / 2 >= .079999,
                "Interior edge contact must stop crossing even though all vertices miss the other face");
        for (int v = 0; v < 3; v++) assertEquals(0, m.posZ[v], 0, "Pinned sheet must stay fixed");
    }

    @Test void fastVertexTriangleCrossingPreservesContactSide() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-2,-2,0,true), vertex(m,2,-2,0,true), vertex(m,0,2,0,true));
        m.addTriangle(vertex(m,-.1,0,1,false), vertex(m,.1,0,1,false), vertex(m,0,.1,1,false));
        m.linkTwins();
        for (int v = 3; v < 6; v++) m.posZ[v] = -1;
        new DynamicClothSelfCollision(m).solve(.04, 0);
        for (int v = 3; v < 6; v++) assertTrue(m.posZ[v] >= .079999, "Swept contact cannot tunnel");
    }

    @Test void twoMovingSheetsExchangeBalancedCorrections() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-.5,.5,1,false), vertex(m,.5,.5,1,false), vertex(m,0,-.5,1,false));
        m.addTriangle(vertex(m,-.5,.5,-1,false), vertex(m,.5,.5,-1,false), vertex(m,0,-.5,-1,false));
        m.linkTwins();
        for (int v = 0; v < 6; v++) m.posZ[v] = v < 3 ? -1 : 1;
        new DynamicClothSelfCollision(m).solve(.04, 0);
        double center = 0;
        for (int v = 0; v < 6; v++) { assertTrue(Double.isFinite(m.posZ[v])); center += m.posZ[v]; }
        assertEquals(0, center, 1e-9, "Equal masses conserve the sum of position corrections");
        assertTrue((m.posZ[0]+m.posZ[1]+m.posZ[2]) > (m.posZ[3]+m.posZ[4]+m.posZ[5]));
    }

    @Test void initialPenetrationIsResolvedWithoutNonfiniteCoordinates() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-2,-2,0,true), vertex(m,2,-2,0,true), vertex(m,0,2,0,true));
        m.addTriangle(vertex(m,-.1,0,.01,false), vertex(m,.1,0,.01,false), vertex(m,0,.1,.01,false));
        m.linkTwins();
        new DynamicClothSelfCollision(m).solve(.04, 0);
        for (int v = 3; v < 6; v++) assertTrue(m.posZ[v] >= .079999);
    }

    @Test void movingFaceCannotCrossPinnedVerticesInItsInterior() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-.1,0,0,true), vertex(m,.1,0,0,true), vertex(m,0,.1,0,true));
        m.addTriangle(vertex(m,-2,-2,1,false), vertex(m,2,-2,1,false), vertex(m,0,2,1,false));
        m.linkTwins();
        for (int v = 3; v < 6; v++) m.posZ[v] = -1;
        new DynamicClothSelfCollision(m).solve(.04, 0);
        assertTrue((m.posZ[3] + m.posZ[4] + 2*m.posZ[5])/4 >= .079999,
                "A free face must respond even when the other sheet's vertices are pinned");
        for (int v = 0; v < 3; v++) assertEquals(0, m.posZ[v], 0);
    }

    @Test void boundaryFanNeighborsDoNotRepelTheirOwnFaces() {
        var m = new HalfEdgeMesh(32, 32);
        int anchor = vertex(m,-2,-2,0,false);
        m.addTriangle(anchor, vertex(m,2,-2,0,false), vertex(m,0,2,0,false));
        // The two boundary fans share an anchor; each vertex is in the
        // anchor's one-ring even without a twin connecting the fans.
        m.addTriangle(anchor, vertex(m,-.1,0,.01,false), vertex(m,.1,0,.01,false));
        m.linkTwins();
        double[] x = m.posX.clone(), y = m.posY.clone(), z = m.posZ.clone();
        new DynamicClothSelfCollision(m).solve(.04, .7);
        for (int v = 0; v < m.vertexCount; v++) {
            assertEquals(x[v], m.posX[v], 0); assertEquals(y[v], m.posY[v], 0);
            assertEquals(z[v], m.posZ[v], 0);
        }
    }

    @Test void initialOverlapNearPinnedEdgeCannotLaunchOppositeVertex() {
        var m = new HalfEdgeMesh(32, 32);
        m.addTriangle(vertex(m,-2,0,0,true), vertex(m,2,0,0,true), vertex(m,0,1,0,false));
        m.addTriangle(vertex(m,-.001,.0001,.01,true), vertex(m,.001,.0001,.01,true),
                vertex(m,0,.0002,.01,true));
        m.linkTwins();
        new DynamicClothSelfCollision(m).solve(.04, .7);
        double displacement = Math.hypot(Math.hypot(m.posX[2], m.posY[2]-1), m.posZ[2]);
        assertTrue(Double.isFinite(displacement) && displacement <= .08 * 1.7 + 1e-12,
                "Infeasible initial pinned overlap must depenetrate gradually, not launch a node hundreds of metres");
        for (int v : new int[]{0,1,3,4,5}) assertEquals(.01*(v>=3?1:0), m.posZ[v], 0);
    }

    @Test void broadphaseIncludesGeometryMovingIntoTheQueryRegion() {
        var m=new HalfEdgeMesh(32,32);
        m.addTriangle(vertex(m,-2,-2,0,true),vertex(m,2,-2,0,true),vertex(m,0,2,0,true));
        m.addTriangle(vertex(m,-.1,0,2,false),vertex(m,.1,0,2,false),vertex(m,0,.1,2,false));
        m.linkTwins();var self=new DynamicClothSelfCollision(m);
        self.solve(.04,0);
        for(int v=3;v<6;v++){m.prevZ[v]=1;m.posZ[v]=-1;}
        self.solve(.04,0);
        for(int v=3;v<6;v++)assertTrue(m.posZ[v]>=.079999,"Bounds must include the entire new sweep");
    }

    @Test void equalActiveCountsDoNotHideReplacedFaces() {
        var m=new HalfEdgeMesh(32,32);
        m.addTriangle(vertex(m,98,-2,0,true),vertex(m,102,-2,0,true),vertex(m,100,2,0,true));
        m.addTriangle(vertex(m,-.1,0,1,false),vertex(m,.1,0,1,false),vertex(m,0,.1,1,false));
        m.linkTwins();var self=new DynamicClothSelfCollision(m);self.solve(.04,0);
        m.faceActive[0]=false;for(int e=0;e<3;e++)m.edgeActive[e]=false;
        m.addTriangle(vertex(m,-2,-2,0,true),vertex(m,2,-2,0,true),vertex(m,0,2,0,true));
        m.linkTwins();for(int v=3;v<6;v++)m.posZ[v]=-1;
        self.solve(.04,0);
        for(int v=3;v<6;v++)assertTrue(m.posZ[v]>=.079999,"A replacement face needs a new hierarchy mapping");
    }

    @Test void cachedDirectionsAreRecertifiedForNewCrossingsAndRewind() {
        var m=new HalfEdgeMesh(32,32);
        m.addTriangle(vertex(m,-2,-2,-2,true),vertex(m,2,-2,-2,true),vertex(m,0,2,2,true));
        m.addTriangle(vertex(m,-.1,0,.3,false),vertex(m,.1,0,.3,false),vertex(m,0,.1,.4,false));
        m.linkTwins();var self=new DynamicClothSelfCollision(m);
        double[] x=m.posX.clone(),y=m.posY.clone(),z=m.posZ.clone();
        self.solve(.04,0);self.solve(.04,0);
        assertTrue(self.normalHintHitCount()>0,"Fixture must actually exercise cached directions");
        for(int v=0;v<6;v++){assertEquals(x[v],m.posX[v],0);assertEquals(y[v],m.posY[v],0);assertEquals(z[v],m.posZ[v],0);}
        for(int v=3;v<6;v++)m.posZ[v]-=1;
        self.solve(.04,0);
        for(int v=3;v<6;v++)assertTrue((m.posZ[v]-m.posY[v])/Math.sqrt(2)>=.079999,"Old separation must not hide a new swept crossing");
        for(int v=0;v<6;v++){m.posX[v]=m.prevX[v]=x[v];m.posY[v]=m.prevY[v]=y[v];m.posZ[v]=m.prevZ[v]=z[v];}
        self.solve(.04,0);
        for(int v=0;v<6;v++){assertEquals(x[v],m.posX[v],0);assertEquals(y[v],m.posY[v],0);assertEquals(z[v],m.posZ[v],0);}
    }

    @Test void sparseNeighborsKeepTheSameOneRingFilterAboveTheBitTableLimit() {
        var m=new HalfEdgeMesh(2200,32);
        for(int v=0;v<2050;v++){int id=vertex(m,100,100,100,false);m.vertexActive[id]=false;}
        int anchor=vertex(m,-2,-2,0,false);
        m.addTriangle(anchor,vertex(m,2,-2,0,false),vertex(m,0,2,0,false));
        m.addTriangle(anchor,vertex(m,-.1,0,.01,false),vertex(m,.1,0,.01,false));
        m.linkTwins();double[] x=m.posX.clone(),y=m.posY.clone(),z=m.posZ.clone();
        new DynamicClothSelfCollision(m).solve(.04,.7);
        for(int v=2050;v<m.vertexCount;v++){assertEquals(x[v],m.posX[v],0);assertEquals(y[v],m.posY[v],0);assertEquals(z[v],m.posZ[v],0);}
    }

    @Test void steadyStateSelfCollisionAllocatesZeroBytes() {
        var m = new HalfEdgeMesh(64, 64);
        m.addTriangle(vertex(m,-1,-1,0,true), vertex(m,1,-1,0,true), vertex(m,0,1,0,true));
        m.addTriangle(vertex(m,-.5,-.5,1,false), vertex(m,.5,-.5,1,false), vertex(m,0,.5,1,false));
        m.linkTwins();
        var self = new DynamicClothSelfCollision(m);

        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported(), "ThreadAllocatedMemory must be supported");
        if (!bean.isThreadAllocatedMemoryEnabled()) {
            bean.setThreadAllocatedMemoryEnabled(true);
        }
        long threadId = Thread.currentThread().threadId();
        assertTrue(bean.getThreadAllocatedBytes(threadId) != -1, "ThreadAllocatedBytes must not return -1");

        // Warmup step to populate internal buffers and ensure steady state
        for (int i = 0; i < 5; i++) {
            for (int v = 3; v < 6; v++) {m.prevZ[v]=.5;m.posZ[v]=-.5;}
            self.solve(0.04, 0.7);
        }
        self.resetProfiling();self.profilingEnabled=true;

        // Steady-state measurement
        for (int step = 0; step < 10; step++) {
            for (int v = 3; v < 6; v++) {
                m.prevZ[v] = .5;
                m.posZ[v] = -.5;
            }
            long before = bean.getThreadAllocatedBytes(threadId);
            self.solve(0.04, 0.7);
            long after = bean.getThreadAllocatedBytes(threadId);
            assertEquals(0, after - before, "Steady-state self-collision solve must allocate exactly 0 bytes");
        }
        assertTrue(self.fullCcdCalls>0,"Allocation fixture must run full CCD");
        assertTrue(self.correctedContacts>0,"Allocation fixture must resolve contacts");
        assertTrue(self.nanoFiltering>0);
        assertTrue(self.nanoTraversal+self.nanoFiltering+self.nanoCcdExecution+self.nanoContactCorrection<=self.nanoTotalSolve,
                "Nested CCD/correction time must not be double-counted in filtering");
    }

    @Test void broadphaseContainsEveryBruteForceIntersectingFace() throws Exception {
        var m = new HalfEdgeMesh(128, 128);
        var rand = new java.util.Random(42);
        // Create 20 triangles distributed in space
        for (int i = 0; i < 20; i++) {
            double cx = rand.nextDouble() * 10 - 5;
            double cy = rand.nextDouble() * 10 - 5;
            double cz = rand.nextDouble() * 10 - 5;
            int v0 = vertex(m, cx - 0.5, cy - 0.5, cz, true);
            int v1 = vertex(m, cx + 0.5, cy - 0.5, cz, true);
            int v2 = vertex(m, cx, cy + 0.5, cz, true);
            m.addTriangle(v0, v1, v2);
        }
        m.linkTwins();
        var self = new DynamicClothSelfCollision(m);
        double[] originalX=m.posX.clone(),originalY=m.posY.clone(),originalZ=m.posZ.clone();
        var bvhField=DynamicClothSelfCollision.class.getDeclaredField("bvh");
        var mapField=DynamicClothSelfCollision.class.getDeclaredField("activeFaceIndices");
        bvhField.setAccessible(true);mapField.setAccessible(true);

        // Brute-force oracle verification: for various swept queries, BVH recall must be 100%
        int[] candLeaf = new int[4];
        for(int step=0;step<21;step++) {
            // Pinned faces preserve the input bounds for the independent oracle.
            for(int v=0;v<m.vertexCount;v++) {
                m.prevX[v]=m.posX[v];m.prevY[v]=m.posY[v];m.prevZ[v]=m.posZ[v];
                if(step>0){m.posX[v]+=Math.sin(step+v/3)*3;m.posZ[v]-=Math.sin(step+v/3)*3;}
                if(step==7){m.posX[v]+=1e6;m.posY[v]+=1e6;m.posZ[v]+=1e6;}
                if(step==12){double x=m.posX[v];m.posX[v]=m.posY[v];m.posY[v]=m.posZ[v];m.posZ[v]=x;}
                if(step==17 && v<60){m.posX[v]=originalX[v];m.posY[v]=originalY[v];m.posZ[v]=originalZ[v];}
            }
            if(step==3) {
                m.faceActive[0]=false;
                m.addTriangle(vertex(m,-1,-1,0,true),vertex(m,1,-1,0,true),vertex(m,0,1,0,true));m.linkTwins();
            } else if(step==4) {m.faceActive[20]=false;m.faceActive[0]=true;}
            self.solve(.04,0);
            var bvh=(dev.archetype.vfx.core.TriangleBvh)bvhField.get(self);
            int[] mapping=(int[])mapField.get(self);
            for (int q = 0; q < 50; q++) {
                int target=m.edgeOrigin[m.faceHalfEdge[q%20]];
                double qx=(m.prevX[target]+m.posX[target])*.5;
                double qy=(m.prevY[target]+m.posY[target])*.5;
                double qz=(m.prevZ[target]+m.posZ[target])*.5;
                double qMinX = qx - 1.0, qMaxX = qx + 1.0;
                double qMinY = qy - 1.0, qMaxY = qy + 1.0;
                double qMinZ = qz - 1.0, qMaxZ = qz + 1.0;

                // Brute force ground truth
                var bruteForceFaces = new java.util.HashSet<Integer>();
                for (int f = 0; f < m.faceCount; f++) {
                    if (!m.faceActive[f]) continue;
                    int e0 = m.faceHalfEdge[f], e1 = m.edgeNext[e0], e2 = m.edgePrev[e0];
                    int v0 = m.edgeOrigin[e0], v1 = m.edgeOrigin[e1], v2 = m.edgeOrigin[e2];
                    double r = 0.08;
                    double fMinX = Math.min(Math.min(m.prevX[v0], m.posX[v0]), Math.min(Math.min(m.prevX[v1], m.posX[v1]), Math.min(m.prevX[v2], m.posX[v2]))) - r;
                    double fMaxX = Math.max(Math.max(m.prevX[v0], m.posX[v0]), Math.max(Math.max(m.prevX[v1], m.posX[v1]), Math.max(m.prevX[v2], m.posX[v2]))) + r;
                    double fMinY = Math.min(Math.min(m.prevY[v0], m.posY[v0]), Math.min(Math.min(m.prevY[v1], m.posY[v1]), Math.min(m.prevY[v2], m.posY[v2]))) - r;
                    double fMaxY = Math.max(Math.max(m.prevY[v0], m.posY[v0]), Math.max(Math.max(m.prevY[v1], m.posY[v1]), Math.max(m.prevY[v2], m.posY[v2]))) + r;
                    double fMinZ = Math.min(Math.min(m.prevZ[v0], m.posZ[v0]), Math.min(Math.min(m.prevZ[v1], m.posZ[v1]), Math.min(m.prevZ[v2], m.posZ[v2]))) - r;
                    double fMaxZ = Math.max(Math.max(m.prevZ[v0], m.posZ[v0]), Math.max(Math.max(m.prevZ[v1], m.posZ[v1]), Math.max(m.prevZ[v2], m.posZ[v2]))) + r;

                    if (fMinX <= qMaxX && fMaxX >= qMinX && fMinY <= qMaxY && fMaxY >= qMinY && fMinZ <= qMaxZ && fMaxZ >= qMinZ) {
                        bruteForceFaces.add(f);
                    }
                }

                bvh.query(qMinX,qMinY,qMinZ,qMaxX,qMaxY,qMaxZ);
                var actual=new java.util.HashSet<Integer>();int n;
                while((n=bvh.nextLeaf(candLeaf))>0)
                    for(int k=0;k<n;k++)actual.add(mapping[candLeaf[k]]);
                assertTrue(actual.containsAll(bruteForceFaces),"BVH missed brute-force candidates at step "+step);
                if(q==1)assertFalse(bruteForceFaces.isEmpty(),"Oracle must exercise nonempty overlap queries");
            }
        }
        assertTrue(self.bvhRefitCount>0);assertTrue(self.bvhRebuildCount>1);
        self.resetProfiling();assertEquals(0,self.bvhRefitCount);assertEquals(0,self.bvhRebuildCount);assertEquals(0,self.nanoFiltering);
    }
}
