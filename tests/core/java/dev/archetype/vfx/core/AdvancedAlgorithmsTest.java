package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdvancedAlgorithmsTest {
    static Model.Definition definition(String paths,String geometry) {
        return VdfLoader.load("""
            {"vdf_version":1,"id":"advanced","parameters":{"x":{"default":4,"min":-20,"max":20,"mutability":"RUNTIME"}},
             "paths":[%s],"geometries":[%s],"materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","drivers":[],
               "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
             "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """.formatted(paths,geometry));
    }
    static Model.GpuParticleGeometry particles(String fields) {
        return (Model.GpuParticleGeometry)definition("{\"id\":\"p\",\"kind\":\"LINEAR\",\"space\":\"LOCAL\",\"start\":[0,0,0],\"end\":[0,0,4]}",
                "{\"id\":\"g\",\"kind\":\"GPU_PARTICLE\",\"capacity\":64,\"lifetime_min\":10,\"lifetime_max\":10"+fields+"}").geometries().get("g").spec();
    }
    static GpuParticleBuffer pair(float distance) {
        var p=new GpuParticleBuffer(64);p.aliveCount=2;p.posX[0]=-distance/2;p.posX[1]=distance/2;
        p.lifetime[0]=p.lifetime[1]=10;return p;
    }
    private static Model.Path spline(String extra) {
        return definition("{\"id\":\"p\",\"kind\":\"CATMULL_ROM\",\"points\":[[0,0,0],[0.1,2,0],[4,2.1,1],[6,0,2]]"+extra+"}",
                "{\"id\":\"g\",\"kind\":\"SPHERE\",\"radius\":1}").paths().get("p");
    }
    @Test void centripetalMatchesIndependentBarryGoldmanEvaluation() {
        var path=spline(",\"alpha\":0.5");
        var p0=new Model.Vec3(0,0,0);var p1=new Model.Vec3(.1,2,0);var p2=new Model.Vec3(4,2.1,1);var p3=new Model.Vec3(6,0,2);
        double t0=0,t1=knot(p0,p1),t2=t1+knot(p1,p2),t3=t2+knot(p2,p3);
        for(double u:new double[]{.1,.3,.5,.7,.9}) {
            double t=t1+(t2-t1)*u;
            var a1=p0.mix(p1,(t-t0)/(t1-t0));var a2=p1.mix(p2,(t-t1)/(t2-t1));var a3=p2.mix(p3,(t-t2)/(t3-t2));
            var b1=a1.mix(a2,(t-t0)/(t2-t0));var b2=a2.mix(a3,(t-t1)/(t3-t1));
            var expected=b1.mix(b2,(t-t1)/(t2-t1));var actual=path.evaluate((1+u)/3);
            assertEquals(expected.x(),actual.x(),1e-9);assertEquals(expected.y(),actual.y(),1e-9);assertEquals(expected.z(),actual.z(),1e-9);
        }
        assertEquals(spline("").segments(),spline(",\"alpha\":0").segments());
        double[] left=new double[3],right=new double[3];
        path.tangentInto(1.0/3-1e-8,left);path.tangentInto(1.0/3+1e-8,right);assertArrayEquals(left,right,1e-5);
    }
    private static double knot(Model.Vec3 a,Model.Vec3 b){return Math.sqrt(Math.hypot(Math.hypot(a.x()-b.x(),a.y()-b.y()),a.z()-b.z()));}
    @Test void centripetalDuplicatePointsClosedSeamAndParameterRebindingRemainFinite() {
        var document=JsonParser.parseString(definition("", "{\"id\":\"g\",\"kind\":\"SPHERE\",\"radius\":1}").toVdfJson()).getAsJsonObject();
        document.getAsJsonArray("paths").add(JsonParser.parseString("""
                {"id":"p","kind":"CATMULL_ROM","space":"WORLD","alpha":0.5,"closed":true,
                 "points":[[0,0,0],[0,0,0],[{"parameter":"x"},1,0],[0,3,0]]}
                """));
        var definition=VdfLoader.load(document.toString());var path=definition.paths().get("p");
        for(int i=0;i<=200;i++)assertTrue(Double.isFinite(path.evaluate(i/200.0).x()));
        double[] a=new double[3],b=new double[3];path.tangentInto(0,a);path.tangentInto(1,b);
        // Repeated points are regularized; ordinary nondegenerate closed seams retain tangents.
        var closed=spline(",\"closed\":true,\"alpha\":0.5");closed.tangentInto(0,a);closed.tangentInto(1,b);assertArrayEquals(a,b,1e-9);
        var rebound=CoreEffectInstance.start(VdfLoader.bind(definition,Map.of("x",9.0)));
        assertEquals(9,rebound.resolvedPaths().get("p").evaluate(.5).x(),1e-9);
        for(String bad:List.of("-1","1.1","\".5\""))assertThrows(CoreException.class,()->spline(",\"alpha\":"+bad));
    }
    @Test void spatialHashFiltersCollisionsAndHandlesNegativeCells() {
        var p=pair(2);p.posX[0]=-1.01f;p.posX[1]=8.1f;
        var grid=new SpatialHashGrid(64);grid.rebuild(2,p.posX,p.posY,p.posZ,1);
        assertEquals(-2,grid.x(0));assertEquals(8,grid.x(1));
        for(int i=0;i<2;i++){boolean found=false;for(int j=grid.head(grid.x(i),0,0);j>=0;j=grid.next(j))if(grid.matches(j,grid.x(i),0,0))found|=j==i;assertTrue(found);}
        assertThrows(IllegalArgumentException.class,()->grid.rebuild(65,p.posX,p.posY,p.posZ,1));
        assertThrows(IllegalArgumentException.class,()->grid.rebuild(2,p.posX,p.posY,p.posZ,0));
    }
    @Test void boidsSeparateAlignCohereAndClampSteering() {
        var p=pair(.2f);var solver=new BoidsSolver(64,new BoidsSpec(2,1,1,0,0,3,2,64));solver.evaluate(p);
        assertEquals(-3,solver.accelerationX(0),1e-9);assertEquals(3,solver.accelerationX(1),1e-9);
        solver.reconfigure(new BoidsSpec(2,1,0,1,0,100,2,64));p.velY[1]=2;solver.evaluate(p);
        assertEquals(2,solver.accelerationY(0));assertEquals(-2,solver.accelerationY(1));
        solver.reconfigure(new BoidsSpec(2,1,0,0,1,100,2,64));solver.evaluate(p);
        assertEquals(.2,solver.accelerationX(0),1e-6);assertEquals(-.2,solver.accelerationX(1),1e-6);
        p.posX[1]=100;solver.evaluate(p);assertEquals(0,solver.accelerationX(0));
        p.posX[0]=p.posX[1]=0;solver.reconfigure(BoidsSpec.parse(JsonParser.parseString("{}")));solver.evaluate(p);
        assertTrue(solver.accelerationX(0)<0);assertTrue(solver.accelerationX(1)>0);
        assertTrue(Double.isFinite(solver.accelerationZ(0)));
    }
    @Test void boidsSpeedLimitAppliesBeforeDisplacementAndBackendCannotBypassForces() {
        var spec=particles(",\"boids\":{\"max_speed\":1}");var p=pair(0);p.aliveCount=1;p.velX[0]=100;
        var sim=new GpuParticleSimulator(spec);int[] calls={0};
        sim.stepWithBackend(p,.05f,.05f,(pool,dt,x,y,z,damping)->{calls[0]++;return true;});
        assertEquals(0,calls[0]);assertEquals(.05,p.posX[0],1e-6);assertEquals(1,p.velX[0],1e-6);
    }
    @Test void splineFieldAttractsAdvancesSwirlsAndRejectsOutsideOrDegenerateQueries() {
        var path=new Model.Path("p","LINEAR",Model.Space.LOCAL,Model.Vec3.ZERO,new Model.Vec3(0,0,4),List.of());
        var spec=new SplineFlowSpec("p",2,4,2,3,100,16);var field=new SplineTubeField(spec,path);double[] a=new double[3];
        field.accelerationInto(1,0,2,a);assertArrayEquals(new double[]{-2,.75,1},a,1e-9);
        field.accelerationInto(3,0,2,a);assertArrayEquals(new double[3],a);
        field.accelerationInto(0,0,2,a);assertEquals(2,a[2]);
        field.reconfigure(new SplineFlowSpec("p",2,400,200,300,1,16),path);field.accelerationInto(1,0,2,a);
        assertEquals(1,Math.sqrt(a[0]*a[0]+a[1]*a[1]+a[2]*a[2]),1e-9);
        field.reconfigure(spec,new Model.Path("p","LINEAR",Model.Space.LOCAL,Model.Vec3.ZERO,Model.Vec3.ZERO,List.of()));
        field.accelerationInto(0,0,0,a);assertArrayEquals(new double[3],a);
        assertThrows(CoreException.class,()->field.reconfigure(new SplineFlowSpec("p",2,4,2,3,100,32),path));
        assertThrows(CoreException.class,()->field.reconfigure(spec,null));
    }
    @Test void localSplineTubeFollowsAllSixAxesAndWorldTubeKeepsItsAxis() {
        var spec=new SplineFlowSpec("p",2,0,2,0,100,16);double[] a=new double[3];
        for(var direction:List.of(new Model.Vec3(1,0,0),new Model.Vec3(-1,0,0),new Model.Vec3(0,1,0),new Model.Vec3(0,-1,0),new Model.Vec3(0,0,1),new Model.Vec3(0,0,-1))) {
            var path=new Model.Path("p","LINEAR",Model.Space.LOCAL,Model.Vec3.ZERO,new Model.Vec3(0,0,4),List.of());
            var f=new SplineTubeField(spec,path);
            f.setTransform(10,20,30,1,0,direction.x(),0,1,direction.y(),0,0,direction.z());
            f.accelerationInto(10+direction.x()*2,20+direction.y()*2,30+direction.z()*2,a);
            assertArrayEquals(new double[]{direction.x()*2,direction.y()*2,direction.z()*2},a,1e-9);
        }
        var f=new SplineTubeField(spec,new Model.Path("p","LINEAR",Model.Space.WORLD,Model.Vec3.ZERO,new Model.Vec3(0,0,4),List.of()));
        f.setTransform(10,20,30,0,0,1,0,1,0,-1,0,0);f.accelerationInto(10,20,32,a);assertArrayEquals(new double[]{0,0,2},a,1e-9);
    }
    @Test void surfaceTensionIsSymmetricCohesiveAndImposesCapillaryStep() {
        var p=pair(.75f);var no=new SphFluidSpec(1,50,50,0,0,.01);
        var spec=new SphFluidSpec(1,50,50,0,0,.01,2,SphFluidSpec.Solver.WCSPH,4,1e-5,.001);
        var old=new SphFluidSolver(64,no);old.evaluate(p);assertEquals(0,old.accelerationX(0));
        var solver=new SphFluidSolver(64,spec);solver.evaluate(p);
        assertTrue(solver.accelerationX(0)>0);assertEquals(-solver.accelerationX(0),solver.accelerationX(1),1e-12);
        var dense=new SphFluidSpec(.05,.02,2,0,0,.01,100,SphFluidSpec.Solver.WCSPH,4,1e-5,.001);
        solver.reconfigure(dense);assertTrue(solver.stableStep(p)<.01);
        p.posX[0]=p.posX[1]=0;solver.evaluate(p);assertTrue(Double.isFinite(solver.accelerationX(0)));
    }
    @Test void pbfProjectionReducesCompressedDensityAndReconstructsVelocities() {
        var p=pair(.2f);var spec=new SphFluidSpec(1,.2,.45,0,0,1.0/60,0,SphFluidSpec.Solver.PBF,8,1e-5,.001);
        var density=new SphFluidSolver(64,spec);density.evaluate(p);double before=Math.abs(density.density(0)/spec.restDensity()-1);
        var projection=new PositionBasedFluidSolver(64,spec);projection.beginPrediction(p);projection.project(p,1.0/60);
        density.evaluate(p);double after=Math.abs(density.density(0)/spec.restDensity()-1);assertTrue(after<before,"Density error must improve: "+before+" -> "+after);
        assertEquals((p.posX[0]+.1)/(1.0/60),p.velX[0],1e-5);assertEquals(-p.velX[0],p.velX[1],1e-5);
        assertThrows(IllegalArgumentException.class,()->projection.project(p,0));
        projection.reconfigure(spec);p.posX[0]=p.posX[1]=0;projection.beginPrediction(p);projection.project(p,1.0/60);assertTrue(Float.isFinite(p.posX[0]));
    }
    @Test void combinedDynamicsRemainDeterministicOverLongUpdatesAndParameterChanges() {
        var spec=particles(",\"fluid\":{\"solver\":\"PBF\",\"surface_tension\":0.05},\"boids\":{},\"flow_field\":{\"path\":\"p\"}");
        var path=new Model.Path("p","LINEAR",Model.Space.LOCAL,Model.Vec3.ZERO,new Model.Vec3(0,0,4),List.of());
        var a=pair(.4f);var b=pair(.4f);var sa=new GpuParticleSimulator(spec,Map.of("p",path));var sb=new GpuParticleSimulator(spec,Map.of("p",path));
        for(int i=1;i<=120;i++){sa.step(a,1f/60,i/60f);sb.step(b,1f/60,i/60f);assertTrue(Float.isFinite(a.posX[0]));}
        assertArrayEquals(a.posX,b.posX);assertArrayEquals(a.posY,b.posY);assertArrayEquals(a.posZ,b.posZ);
        sa.reconfigure(spec,Map.of("p",path));assertEquals(2,a.aliveCount);
        assertThrows(CoreException.class,()->sa.reconfigure(particles("")));
    }
    @Test void authoredValidationAndCapabilityVersionsRejectUnsupportedFeatures() throws Exception {
        for(String bad:List.of(",\"boids\":{\"max_neighbors\":0}",",\"boids\":{\"wat\":1}",",\"flow_field\":{\"path\":\"missing\"}",
                ",\"flow_field\":{\"path\":\"p\",\"samples\":7}",",\"fluid\":{\"solver\":\"OTHER\"}",",\"fluid\":{\"iterations\":1.5}",
                ",\"fluid\":{\"surface_tension\":-1}",",\"fluid\":{\"solver\":0}",",\"fluid\":{\"relaxation\":0}"))
            assertThrows(CoreException.class,()->particles(bad),bad);
        String caps=Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        for(String extra:List.of(",\"boids\":{}",",\"flow_field\":{\"path\":\"p\"}",",\"fluid\":{\"solver\":\"PBF\"}",",\"fluid\":{\"surface_tension\":1}")) {
            var spec=particles(extra);var definition=definition("{\"id\":\"p\",\"kind\":\"LINEAR\",\"start\":[0,0,0],\"end\":[0,0,4]}",
                    "{\"id\":\"g\",\"kind\":\"GPU_PARTICLE\""+extra+"}");
            assertNotNull(spec);assertEquals(16,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
            assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(caps.replaceAll("\"irVersion\": \\d+","\"irVersion\": 15"))).stream().anyMatch(e->e.feature().equals("ir:v16")&&e.status().equals("UNSUPPORTED")));
            assertFalse(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(caps)).stream().anyMatch(e->e.status().equals("UNSUPPORTED")));
        }
    }
    @Test void cachedCubicBoundsContainDenseSamplesAndIncludeInteriorExtrema() {
        var p=new Model.Path("p","CUBIC_BEZIER",Model.Space.WORLD,null,null,List.of(new Model.Segment(Model.Vec3.ZERO,new Model.Vec3(0,4,0),new Model.Vec3(4,4,0),new Model.Vec3(4,0,0))));
        var bounds=new Bounds3();p.boundsInto(bounds);assertEquals(3,bounds.maxY,1e-12);assertEquals(0,bounds.minY);
        for(int i=0;i<=1000;i++){var q=p.evaluate(i/1000.0);assertTrue(bounds.contains(q.x(),q.y(),q.z()));}
        bounds.clear();p.boundsInto(bounds);assertEquals(3,bounds.maxY,1e-12);
        var linear=new Model.Path("p","LINEAR",Model.Space.LOCAL,new Model.Vec3(-1,2,3),new Model.Vec3(4,-5,6),List.of());linear.boundsInto(bounds);assertEquals(-5,bounds.minY);
    }
    @Test void aggregateBoundsIncludeDynamicGeometryParticlesTrailsAndFailOpenForUnknowns() {
        var d=definition("","{\"id\":\"g\",\"kind\":\"SPHERE\",\"radius\":2}");var instance=CoreEffectInstance.start(d);
        var frame=instance.newFrameBuffer();instance.snapshotInto(frame);frame.scaleX[0]=-3;
        var particles=new CoreEffectInstance.ParticleFrameBuffer(1);particles.count=1;particles.x[0]=20;particles.size[0]=2;
        var trails=new CoreEffectInstance.ParticleTrailBuffer(1,1);trails.pointCount=1;trails.z[0]=-10;trails.width[0]=1;
        var out=new Bounds3();DynamicBoundsEvaluator.evaluateInto(d,frame,particles,trails,out);
        assertTrue(out.isComplete());assertEquals(22,out.maxX);assertEquals(-11,out.minZ);assertTrue(out.contains(-6,0,0));
        out.include(Double.NaN,0,0);assertFalse(out.isComplete());var copy=new Bounds3();copy.set(out);assertFalse(copy.isComplete());
        d=definition("","{\"id\":\"g\",\"kind\":\"GPU_PARTICLE\"}");instance=CoreEffectInstance.start(d);frame=instance.newFrameBuffer();instance.snapshotInto(frame);
        DynamicBoundsEvaluator.evaluateInto(d,frame,null,null,out);assertFalse(out.isComplete());
        out.clear();assertTrue(out.isEmpty());assertTrue(out.isComplete());out.includeSphere(0,0,0,-1);assertFalse(out.isComplete());
    }

    @Test void newSolverQueriesAllocateNoHeapAfterWarmup() {
        var p=pair(.4f);var spec=new SphFluidSpec(1,.2,.45,0,0,1.0/60,.01,SphFluidSpec.Solver.PBF,2,1e-5,.001);
        var sph=new SphFluidSolver(64,spec);var pbf=new PositionBasedFluidSolver(64,spec);
        var boids=new BoidsSolver(64,BoidsSpec.parse(JsonParser.parseString("{}")));
        var flow=new SplineTubeField(new SplineFlowSpec("p",2,2,2,2,10,16),
                new Model.Path("p","LINEAR",Model.Space.LOCAL,Model.Vec3.ZERO,new Model.Vec3(0,0,4),List.of()));
        double[] force=new double[3];var bounds=new Bounds3();
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);long thread=Thread.currentThread().threadId();
        for(int i=0;i<10000;i++){boids.evaluate(p);sph.evaluate(p);pbf.beginPrediction(p);pbf.project(p,1.0/60);flow.accelerationInto(0,0,2,force);bounds.clear();bounds.includeSphere(p.posX[0],p.posY[0],p.posZ[0],1);}
        long before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<5000;i++){boids.evaluate(p);sph.evaluate(p);pbf.beginPrediction(p);pbf.project(p,1.0/60);flow.accelerationInto(0,0,2,force);bounds.clear();bounds.includeSphere(p.posX[0],p.posY[0],p.posZ[0],1);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before);
    }
    @Test void densePbfAtWorldCoordinatesDoesNotFeedProjectionVelocityBackIntoCfl() throws Exception {
        var definition=VdfLoader.load(Files.readString(Path.of("examples/advanced_dynamics.vdf.json")));
        var spec=(Model.GpuParticleGeometry)definition.geometries().get("fluid").spec();
        var sim=new GpuParticleSimulator(spec);var p=new GpuParticleBuffer(256);
        sim.spawn(p,256,7351,"pbf_droplet".hashCode(),6,210,11.5f,1,0,0,0,1,0,0,0,1,1);
        for(int tick=1;tick<=60;tick++) {
            sim.step(p,.05f,tick*.05f);
            for(int i=0;i<p.aliveCount;i++){assertTrue(Float.isFinite(p.posX[i]));assertTrue(Float.isFinite(p.velY[i]));}
        }
        double maximumRadius=0;
        for(int i=0;i<p.aliveCount;i++)maximumRadius=Math.max(maximumRadius,
                Math.hypot(Math.hypot(p.posX[i]-6,p.posY[i]-210),p.posZ[i]-11.5));
        System.out.println("PBF demo maximum radius at 3s: "+maximumRadius);
        assertTrue(maximumRadius<20,"Density projection must not create an explosive rounding-residual velocity: "+maximumRadius);
        assertEquals(256,p.aliveCount);
        var solver=new SphFluidSolver(256,spec.fluid());p.velX[0]=10000;
        assertEquals(spec.fluid().maxStepSeconds(),solver.stableStep(p),1e-12);
    }
    @Test void floatTickDoesNotAddANanosecondPbfProjectionAtTheEnd() {
        var spec=particles(",\"fluid\":{\"solver\":\"PBF\",\"smoothing_radius\":1,\"particle_mass\":0.2,\"rest_density\":0.45,\"viscosity\":0,\"iterations\":1}");
        var p=pair(.2f);new GpuParticleSimulator(spec).step(p,.05f,.05f);
        assertTrue(Math.abs(p.velX[0])<50,"Only three meaningful projection steps are allowed; a rounding residual is absorbed");
    }
}
