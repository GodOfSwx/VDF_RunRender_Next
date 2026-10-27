package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.*;
import dev.archetype.vfx.core.ClothSpec;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClothCollisionCacheTest {
    @Test void separationCacheRequiresCertificateAcrossTimeButNotAtIdenticalTime() throws Exception {
        var solver = new dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth(
                new dev.archetype.vfx.core.v2.topology.HalfEdgeMesh(8, 8));
        var method = solver.getClass().getDeclaredMethod("reuseContact", ContinuousCapsuleResult.class,
                double.class, double.class, double.class);
        method.setAccessible(true);
        var separated = new ContinuousCapsuleResult();
        assertEquals(true, method.invoke(solver, separated, 0, 0, 1));
        assertEquals(false, method.invoke(solver, separated, 0, .5, 1));
        separated.reusableSeparation = true;
        assertEquals(true, method.invoke(solver, separated, 0, .5, 1));
        separated.status = QueryStatus.UNRESOLVED;
        assertEquals(false, method.invoke(solver, separated, 0, .5, 1));
    }

    private static V2ClothInstance bouncingPoints(boolean cache, int budget, double... positions) {
        var c = new V2ClothInstance(256, 128);
        c.solver.gravY = 0; c.solver.drag = 0; c.solver.lift = 0; c.solver.damping = 0;
        c.solver.tearStrain = 0; c.solver.collisionEventBudget = budget;
        c.solver.reuseCollisionQueries = cache;
        for (double z : positions) {
            int v = c.mesh.addVertex(0, 0, z, 0, 0, 1, false);
            c.mesh.velZ[v] = -1000;
        }
        c.initCustomMesh();
        c.addCollider(V2ContinuousCollider.plane(0, 0, 0, 0, 0, 1, 0, 1));
        c.addCollider(V2ContinuousCollider.plane(0, 0, 1, 0, 0, -1, 0, 1));
        return c;
    }

    @Test void nearbyIndependentContactsMatchIsolatedMotionAndEnergy() {
        for (boolean cache : new boolean[]{false, true}) {
            for (double[] positions : new double[][]{{.1, .1005}, {.1005, .1}}) {
                var combined = bouncingPoints(cache, 64, positions);
                var first = bouncingPoints(cache, 64, positions[0]);
                var second = bouncingPoints(cache, 64, positions[1]);
                // Avoid ending exactly on a plane: the final velocity sign then
                // depends on endpoint rounding, independently of batching.
                for (double dt : new double[]{.01, .00007, .00007}) {
                    combined.step(dt); first.step(dt); second.step(dt);
                    for (int v = 0; v < 2; v++) {
                        var isolated = v == 0 ? first : second;
                        assertEquals(isolated.mesh.posZ[0], combined.mesh.posZ[v], 1e-10);
                        assertEquals(isolated.mesh.velZ[0], combined.mesh.velZ[v], 1e-7);
                        assertEquals(1000, Math.abs(combined.mesh.velZ[v]), 1e-7);
                    }
                }
            }
        }
    }

    @Test void simultaneousIndependentContactsRetainReboundWithOneEventBudget() {
        double[] positions = new double[80]; java.util.Arrays.fill(positions, .1);
        var c = bouncingPoints(true, 1, positions);
        // One bounce in this step. Fallback stops remaining contacts, so full rebound
        // at every node requires processing the simultaneous contacts in one batch.
        c.step(.0002);
        for (int v = 0; v < positions.length; v++) {
            assertEquals(.1, c.mesh.posZ[v], 1e-10);
            assertEquals(1000, c.mesh.velZ[v], 1e-7);
        }
    }

    @Test void eventBudgetDefaultsAndBoundsAreExplicit() {
        assertEquals(64,ClothSpec.parse(JsonParser.parseString("{}" )).collisionEventBudget());
        assertEquals(8,ClothSpec.parse(JsonParser.parseString("{\"v2\":true,\"collision_event_budget\":8}")).collisionEventBudget());
        for(int budget:new int[]{0,65})assertThrows(RuntimeException.class,()->ClothSpec.parse(JsonParser.parseString("{\"collision_event_budget\":"+budget+"}")));
    }

    @Test void smallEventBudgetStillStopsEveryVertexAndTriangleThroughFallback() {
        for(boolean triangles:new boolean[]{false,true}) {
            var c=new V2ClothInstance(256,128);c.solver.collisionEventBudget=1;
            c.solver.tearStrain=0;c.solver.gravY=0;c.solver.drag=0;c.solver.lift=0;c.solver.damping=0;
            c.solver.stretchCompliance=1e30;c.solver.bendCompliance=1000;
            for(int i=0;i<80;i++) {
                double z=1+.01*i;
                int a=c.mesh.addVertex(triangles?-1:0,triangles?-1:0,z,0,0,1,false);c.mesh.velZ[a]=-300;
                if(triangles) {
                    int b=c.mesh.addVertex(1,-1,z,0,0,1,false),d=c.mesh.addVertex(0,1,z,0,0,1,false);
                    c.mesh.velZ[b]=c.mesh.velZ[d]=-300;c.mesh.addTriangle(a,b,d);
                }
            }
            c.initCustomMesh();c.addCollider(V2ContinuousCollider.plane(0,0,0,0,0,1,0,0));c.step(.01);
            for(int v=0;v<c.mesh.vertexCount;v++)assertTrue(c.mesh.posZ[v]>=-1e-8,"Overflow must not tunnel");
        }
    }
    private static V2ClothInstance fixture(boolean cache) {
        var c=new V2ClothInstance(256,256);c.initGrid(8,8,2,2,1,true);
        c.solver.reuseCollisionQueries=cache;c.solver.tearStrain=0;
        c.solver.drag=0;c.solver.lift=0;c.solver.bendCompliance=1000;c.solver.stretchCompliance=.001;
        c.solver.shearCompliance=.001; // diagonals keep pre-G3c stiffness semantics
        c.addCollider(V2ContinuousCollider.sphere(0,-1,.2,.5,.3,.2));
        c.addCollider(V2ContinuousCollider.movingSphere(.4,-1.4,-.2,.4,-1.4,.2,.3,.2,.2));
        return c;
    }

    @Test void cachedCollisionResponsesMatchUncachedThroughCutAndMovingCollider() {
        var cached=fixture(true);var uncached=fixture(false);long queries=0,baseline=0,reuses=0;
        for(int frame=0;frame<20;frame++) {
            if(frame==4) {
                assertEquals(uncached.slicePlane(0,-1.2,0,0,1,0),cached.slicePlane(0,-1.2,0,0,1,0));
            }
            for(var c:new V2ClothInstance[]{cached,uncached})
                c.solver.colliders.get(1).updatePosition(.4+frame*.002,-1.4,-.2,.4+frame*.002,-1.4,-.2);
            cached.step(.02);uncached.step(.02);
            queries+=cached.solver.collisionQueryCount();baseline+=uncached.solver.collisionQueryCount();reuses+=cached.solver.collisionCacheReuseCount();
            assertEquals(uncached.mesh.vertexCount,cached.mesh.vertexCount);
            for(int v=0;v<cached.mesh.vertexCount;v++) {
                assertEquals(uncached.mesh.posX[v],cached.mesh.posX[v],1e-5);
                assertEquals(uncached.mesh.posY[v],cached.mesh.posY[v],1e-5);
                assertEquals(uncached.mesh.posZ[v],cached.mesh.posZ[v],1e-5);
            }
        }
        assertTrue(reuses>0,"Fixture must exercise the cache");
        assertTrue(queries<baseline,"Caching must reduce actual CCD calls");
    }

    @Test void collisionCacheIsEphemeralAcrossSnapshotRestore() {
        var c=fixture(true);c.step(.02);var checkpoint=c.saveSnapshot();c.step(.02);
        double[] x=c.mesh.posX.clone(),y=c.mesh.posY.clone(),z=c.mesh.posZ.clone();
        c.restoreSnapshot(checkpoint);c.step(.02);
        for(int v=0;v<c.mesh.vertexCount;v++) {
            assertEquals(x[v],c.mesh.posX[v],0);assertEquals(y[v],c.mesh.posY[v],0);assertEquals(z[v],c.mesh.posZ[v],0);
        }
    }
}
