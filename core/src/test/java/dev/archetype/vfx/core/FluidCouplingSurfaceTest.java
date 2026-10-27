package dev.archetype.vfx.core;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class FluidCouplingSurfaceTest {
    static SphFluidSpec fluid(){return new SphFluidSpec(.45,.1,2,0,0,.005,0,SphFluidSpec.Solver.PBF,2,1e-5,0,new FluidCouplingSpec("water",.05,3,0,2),new FluidSurfaceSpec(24,.15,16384));}
    @Test void contactTransfersEqualOppositeMomentumAndDisplacement() {
        var spec=new ClothSpec(3,3,2,2,1,8,0,0,0,0,0,0,ClothSpec.PinningMode.NONE,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of(),new SoftBodySpec(.02,false,0,false,false,0,0,0,"water"));
        var cloth=new XpbdClothSolver(spec);cloth.setAnchor(0,0,0);var pool=new GpuParticleBuffer(2);pool.spawn(.2f,-.7f,.03f,1,0,-2,2,1,1,1,1,1,1);
        double[] momentum={.1,0,-.2};new FluidSolidCoupler(cloth.triangleCount).cloth(pool,fluid(),cloth,0,0,0,.01);
        for(int axis=0;axis<3;axis++){double p=.1*(axis==0?pool.velX[0]:axis==1?pool.velY[0]:pool.velZ[0]);for(int node=0;node<cloth.nodeCount;node++)p+=cloth.velocities[node*3+axis]/cloth.inverseMass(node);assertEquals(momentum[axis],p,2e-8);}
        assertTrue(pool.velZ[0]>-2);assertTrue(java.util.Arrays.stream(cloth.velocities).anyMatch(x->x<-.001));assertTrue(pool.posZ[0]>.03);
    }
    @Test void reconstructsClosedOutwardSurfaceWithinBudget() {
        var pool=new GpuParticleBuffer(8);pool.spawn(3,4,5,0,0,0,2,1,1,1,1,1,1);var mesh=new FluidSurfaceMesh(8,fluid().surface());mesh.rebuild(pool,fluid());assertTrue(mesh.vertexCount>100);assertFalse(mesh.truncated);
        assertEquals(3,mesh.originX);assertEquals(4,mesh.originY);assertEquals(5,mesh.originZ);
        for(int i=0;i<mesh.vertexCount*8;i+=8){float[] v=mesh.vertices;assertTrue(v[i]*v[i+3]+v[i+1]*v[i+4]+v[i+2]*v[i+5]>0);assertEquals(1,Math.sqrt(v[i+3]*v[i+3]+v[i+4]*v[i+4]+v[i+5]*v[i+5]),1e-6);}
        var limited=new FluidSurfaceMesh(8,new FluidSurfaceSpec(32,.15,128));limited.rebuild(pool,fluid());assertTrue(limited.truncated);assertEquals(128*3,limited.vertexCount);
        pool.clear();mesh.rebuild(pool,fluid());assertEquals(0,mesh.vertexCount);
    }
    @Test void resolvesSurfaceThicknessAlongAnAxisIndependentOfParticleSpread() {
        double h=.2, mass=.01, restDensity=17.5, iso=.01;
        var surface=new FluidSurfaceSpec(25,iso,16384);
        var spec=new SphFluidSpec(h,mass,restDensity,4,.01,.005,.003,SphFluidSpec.Solver.PBF,4,1e-5,0,null,surface);
        double centerDensity=mass/restDensity*315/(64*Math.PI*h*h*h);
        double expectedRadius=h*Math.sqrt(1-Math.cbrt(iso/centerDensity));
        for(int longAxis=0;longAxis<3;longAxis++) {
            var pool=new GpuParticleBuffer(3);
            for(int particle=0;particle<3;particle++) {
                float along=particle-1;
                pool.spawn(longAxis==0?along:0,longAxis==1?along:0,longAxis==2?along:0,
                        0,0,0,2,1,1,1,1,1,particle+1);
            }
            var mesh=new FluidSurfaceMesh(3,surface);
            mesh.rebuild(pool,spec);
            int measuredAxis=(longAxis+1)%3;
            double actualThickness=switch(measuredAxis) {
                case 0 -> mesh.bounds.maxX-mesh.bounds.minX;
                case 1 -> mesh.bounds.maxY-mesh.bounds.minY;
                default -> mesh.bounds.maxZ-mesh.bounds.minZ;
            };
            assertFalse(mesh.truncated);
            assertTrue(mesh.vertexCount>0);
            assertEquals(2*expectedRadius,actualThickness,.015,
                    "Elongation along axis " + longAxis + " must retain fine surface resolution on thin axes");
        }
    }
    @Test void acceptsLowIsoBoundaryAndRejectsValuesBelowIt() {
        var parsed=FluidSurfaceSpec.parse(JsonParser.parseString("""
                {"resolution":25,"iso_level":0.001,"max_triangles":16384}
                """));
        assertEquals(.001,parsed.isoLevel());
        assertThrows(CoreException.class,()->new FluidSurfaceSpec(25,0,16384));
        assertThrows(CoreException.class,()->new FluidSurfaceSpec(25,.0009,16384));
        assertThrows(CoreException.class,()->new FluidSurfaceSpec(25,Double.NaN,16384));
        assertThrows(CoreException.class,()->new FluidSurfaceSpec(25,Double.POSITIVE_INFINITY,16384));
    }
    @Test void lowIsoReconstructsFiniteOutwardSphereAtAnalyticDiameter() {
        double h=.22,mass=.01,restDensity=17.5,iso=.001;
        var surface=new FluidSurfaceSpec(25,iso,16384);
        var fluid=new SphFluidSpec(h,mass,restDensity,4,.01,.005,.003,SphFluidSpec.Solver.PBF,4,1e-5,0,null,surface);
        var pool=new GpuParticleBuffer(1);
        pool.spawn(0,0,0,0,0,0,2,1,1,1,1,1,1);
        var mesh=new FluidSurfaceMesh(1,surface);
        mesh.rebuild(pool,fluid);

        double centerDensity=mass/restDensity*315/(64*Math.PI*h*h*h);
        double expectedDiameter=2*h*Math.sqrt(1-Math.cbrt(iso/centerDensity));
        assertFalse(mesh.truncated);
        assertTrue(mesh.vertexCount>0);
        assertEquals(expectedDiameter,mesh.bounds.maxY-mesh.bounds.minY,.02,
                "Low isolevel should approach the compact-support boundary at the expected resolution");
        for(int i=0;i<mesh.vertexCount*8;i+=8) {
            for(int component=0;component<8;component++)
                assertTrue(Float.isFinite(mesh.vertices[i+component]),"Mesh output must stay finite");
            float x=mesh.vertices[i],y=mesh.vertices[i+1],z=mesh.vertices[i+2];
            float nx=mesh.vertices[i+3],ny=mesh.vertices[i+4],nz=mesh.vertices[i+5];
            assertTrue(x*nx+y*ny+z*nz>0,"Surface normals must point outward");
        }
    }
    @Test void coarseGridLowIsoSurfaceTracksAnalyticPoly6Radius() {
        double h=.22,mass=.01,restDensity=17.5,iso=.001;
        int resolution=10;
        var surface=new FluidSurfaceSpec(resolution,iso,16384);
        var fluid=new SphFluidSpec(h,mass,restDensity,4,.01,.005,.003,SphFluidSpec.Solver.PBF,4,1e-5,0,null,surface);
        var pool=new GpuParticleBuffer(1);
        pool.spawn(0,0,0,0,0,0,2,1,1,1,1,1,1);
        var mesh=new FluidSurfaceMesh(1,surface);
        mesh.rebuild(pool,fluid);

        double centerDensity=mass/restDensity*315/(64*Math.PI*h*h*h);
        double expectedRadius=h*Math.sqrt(1-Math.cbrt(iso/centerDensity));
        double maximumRadialError=0;
        for(int i=0;i<mesh.vertexCount*8;i+=8) {
            double radius=Math.sqrt(mesh.vertices[i]*mesh.vertices[i]
                    +mesh.vertices[i+1]*mesh.vertices[i+1]+mesh.vertices[i+2]*mesh.vertices[i+2]);
            maximumRadialError=Math.max(maximumRadialError,Math.abs(radius-expectedRadius));
        }
        assertFalse(mesh.truncated);
        assertTrue(mesh.vertexCount>0);
        double cellWidth=2*h/(resolution-1);
        assertTrue(maximumRadialError<=cellWidth*.25,
                "Coarse-grid vertices should track the analytic Poly6 radius; expected="
                        +expectedRadius+", max error="+maximumRadialError+", quarter-cell tolerance="+cellWidth*.25);
    }
    @Test void rebuildRecomputesCachedEdgeRootsWhenFluidDensityChanges() {
        double h=.22,restDensity=17.5,iso=.001;
        var surface=new FluidSurfaceSpec(10,iso,16384);
        var lowMass=new SphFluidSpec(h,.01,restDensity,4,.01,.005,.003,SphFluidSpec.Solver.PBF,4,1e-5,0,null,surface);
        var highMass=new SphFluidSpec(h,.02,restDensity,4,.01,.005,.003,SphFluidSpec.Solver.PBF,4,1e-5,0,null,surface);
        var pool=new GpuParticleBuffer(1);
        pool.spawn(0,0,0,0,0,0,2,1,1,1,1,1,1);
        var reused=new FluidSurfaceMesh(1,surface);
        reused.rebuild(pool,lowMass);
        float[] lowMassVertices=java.util.Arrays.copyOf(reused.vertices,reused.vertexCount*8);

        reused.rebuild(pool,highMass);
        var fresh=new FluidSurfaceMesh(1,surface);
        fresh.rebuild(pool,highMass);
        assertEquals(fresh.vertexCount,reused.vertexCount);
        assertArrayEquals(java.util.Arrays.copyOf(fresh.vertices,fresh.vertexCount*8),
                java.util.Arrays.copyOf(reused.vertices,reused.vertexCount*8),0f,
                "A rebuild must not reuse edge roots from the previous density field");
        boolean changed=false;
        for(int i=0;i<lowMassVertices.length;i++)if(Math.abs(lowMassVertices[i]-reused.vertices[i])>1e-5f){changed=true;break;}
        assertTrue(changed,"Changing fluid mass should change the reconstructed isosurface");
    }
    @Test void microscopicCallerStepDoesNotTurnDensityCorrectionIntoExplosiveVelocity()throws Exception{
        var file=java.nio.file.Path.of("examples/advanced_soft.vdf.json");if(!java.nio.file.Files.exists(file))file=java.nio.file.Path.of("core/examples/advanced_soft.vdf.json");var d=VdfLoader.load(java.nio.file.Files.readString(file));var s=new GpuParticleSimulator((Model.GpuParticleGeometry)d.geometries().get("fluid").spec());var pool=new GpuParticleBuffer(128);for(int i=0;i<20;i++)pool.spawn(i*.001f,0,0,1,0,0,2,1,1,1,1,1,i);s.step(pool,1e-12f,0);for(int i=0;i<pool.aliveCount;i++)assertTrue(Math.abs(pool.velX[i])<100&&Float.isFinite(pool.velX[i]));
    }
    @Test void rodContactTransfersMomentumToBothFreeSegmentNodes(){
        var spec=new RodSpec(4,3,1,8,0,.001,.001,0,1,0,0,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of(),new SoftBodySpec(.02,false,0,false,false,0,0,0,"water"),null);
        var rod=new XpbdRodSolver(spec);rod.setAnchor(0,0,0);var pool=new GpuParticleBuffer(1);pool.spawn(.03f,0,1.5f,-2,0,0,2,1,1,1,1,1,1);new FluidSolidCoupler(1).rod(pool,fluid(),rod,.01);
        double momentum=.1*pool.velX[0];for(int n=1;n<4;n++)momentum+=rod.velocities[n*3]/rod.inverseMass(n);assertEquals(-.2,momentum,2e-8);assertTrue(rod.velocities[3]<0&&rod.velocities[6]<0);assertTrue(pool.posX[0]>.03);
    }
    @Test void fastFluidHitsTheFirstClothLayerAlongItsSweep(){
        var spec=new ClothSpec(2,2,2,2,1000,8,0,0,0,0,0,0,ClothSpec.PinningMode.NONE,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of(),new SoftBodySpec(.02,false,0,false,true,0,0,0,"water"));
        var cloth=new XpbdClothSolver(spec);cloth.setAnchor(0,0,0);for(int e=0;e<cloth.topology.edgeCount;e++)if(cloth.topology.faceB[e]>=0)cloth.cutEdge(e);
        for(int t=0;t<2;t++)for(int j=0;j<3;j++){int o=cloth.topology.indices[t*3+j]*3;cloth.positions[o]=j==1?1:0;cloth.positions[o+1]=j==2?1:0;cloth.positions[o+2]=t==0?.5:-.5;}
        var pool=new GpuParticleBuffer(1);pool.spawn(.2f,.2f,-1,0,0,-200,2,1,1,1,1,1,1);pool.previousPosZ[0]=1;new FluidSolidCoupler(2).cloth(pool,fluid(),cloth,0,0,0,.01);assertTrue(pool.posZ[0]>.4,"sweep must stop at the nearer front layer");
    }
}
