package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeUpgradeTest {
    private static Model.GpuParticleGeometry spec(int capacity, double acceleration, double curl, SphFluidSpec fluid) {
        return new Model.GpuParticleGeometry(capacity, Model.ParticleSpawnShape.POINT, Model.ParticleFacing.CAMERA,
                10,10,new Model.Vec3(0,0,0),new Model.Vec3(0,0,0),new Model.Vec3(acceleration,0,0),
                .2,1,curl,1,Model.ScalarCurve.constant(1),Model.ScalarCurve.constant(1),
                Model.ColorGradient.constant(1,1,1,1),17,Model.ParticleSilhouette.SOFT,fluid);
    }
    private static void particle(GpuParticleBuffer p,float x,float y,float z,float vx) {
        p.spawn(x,y,z,vx,0,0,10,1,1,1,1,1,1,17);
    }
    static String document(String geometry) {
        return """
                {"vdf_version":1,"id":"runtime_upgrade","paths":[],
                 "parameters":{"a":{"default":1,"min":0.1,"max":10,"mutability":"RUNTIME"}},
                 "geometries":[%s],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometry);
    }
    @Test void liveParticleEditKeepsStateAndSequence() {
        var p=new GpuParticleBuffer(8); var sim=new GpuParticleSimulator(spec(8,1,0,null));
        sim.spawn(p,2,1,1,0,0,0,1,0,0,0,1,0,0,0,1,1);
        sim.step(p,.02f,.02f); long seed=p.seed[0], sequence=sim.spawnSequence(); float x=p.posX[0];
        sim.reconfigure(spec(8,4,0,null));
        assertEquals(2,p.aliveCount); assertEquals(seed,p.seed[0]); assertEquals(sequence,sim.spawnSequence());
        assertEquals(x,p.posX[0]); sim.step(p,.02f,.04f); assertTrue(p.velX[0]>.09);
        var before=sim.spec(); assertThrows(CoreException.class,()->sim.reconfigure(spec(16,1,0,null))); assertSame(before,sim.spec());
        assertThrows(CoreException.class,()->sim.reconfigure(spec(8,1,0,SphFluidSpec.parse(JsonParser.parseString("{}")))));
    }
    @Test void particleGeometryParametersRebindAtomically() {
        var core=CoreEffectInstance.start(VdfLoader.load(document("""
                {"id":"g","kind":"GPU_PARTICLE","capacity":8,"drag":{"parameter":"a"}}
                """)));
        core.advance(.01); core.updateParameters(Map.of("a",2.0));
        assertEquals(2,((Model.GpuParticleGeometry)core.definition().geometries().get("g").spec()).drag());
    }
    @Test void capacityParameterStillRejectsWithoutChangingDefinition() {
        var core=CoreEffectInstance.start(VdfLoader.load(document("""
                {"id":"g","kind":"GPU_PARTICLE","capacity":{"parameter":"a"}}
                """)));
        core.advance(.01); var before=core.definition();
        assertThrows(CoreException.class,()->core.updateParameters(Map.of("a",2.0))); assertSame(before,core.definition());
    }
    @Test void ribbonEditKeepsHistoryAndResetsSpacingRemainder() {
        var first=new Model.RibbonGeometry(16,1,5,Model.RibbonFacing.CAMERA,Model.ScalarCurve.constant(1),null,false);
        var ribbon=new RibbonPointBuffer(first); ribbon.appendPoint(0,0,0); ribbon.appendPoint(.75f,0,0);
        ribbon.reconfigure(new Model.RibbonGeometry(16,.5,5,Model.RibbonFacing.CAMERA,Model.ScalarCurve.constant(2),null,false));
        assertEquals(1,ribbon.pointCount); ribbon.appendPoint(1,0,0); assertEquals(1,ribbon.pointCount);
        ribbon.appendPoint(1.25f,0,0); assertEquals(2,ribbon.pointCount);
        assertEquals(1.25,ribbon.px[ribbon.headIndex()],1e-6);
        assertThrows(CoreException.class,()->ribbon.reconfigure(new Model.RibbonGeometry(32,.5,5,Model.RibbonFacing.CAMERA,null,null,false)));
        assertThrows(CoreException.class,()->ribbon.reconfigure(new Model.RibbonGeometry(16,.5,5,Model.RibbonFacing.CAMERA,null,null,true)));
    }
    @Test void ribbonGeometryParametersRebind() {
        var core=CoreEffectInstance.start(VdfLoader.load(document("""
                {"id":"g","kind":"RIBBON","max_points":16,"point_spacing":{"parameter":"a"}}
                """)));
        core.advance(.01); core.updateParameters(Map.of("a",.5));
        assertEquals(.5,((Model.RibbonGeometry)core.definition().geometries().get("g").spec()).pointSpacing());
    }
    @Test void boundedCurlHasZeroDivergenceIncludingEnvelope() {
        Random random=new Random(17); double e=1e-5; double[] a=new double[3],b=new double[3];
        for(int i=0;i<160;i++) {
            double[] p={random.nextDouble(-3.5,3.5),random.nextDouble(-3.5,3.5),random.nextDouble(-3.5,3.5)};
            double divergence=0;
            for(int axis=0;axis<3;axis++) {
                p[axis]+=e; DivergenceFreeTurbulence.sample(p[0],p[1],p[2],.8,.45,.8,17,4,a);
                p[axis]-=2*e; DivergenceFreeTurbulence.sample(p[0],p[1],p[2],.8,.45,.8,17,4,b);
                p[axis]+=e; divergence+=(a[axis]-b[axis])/(2*e);
            }
            assertEquals(0,divergence,1e-7);
        }
    }
    @Test void boundedCurlIsSmoothAtBoundaryAndDeterministic() {
        double[] a=new double[3],b=new double[3];
        DivergenceFreeTurbulence.sample(4,0,0,.8,.45,.8,17,4,a); assertArrayEquals(new double[3],a);
        DivergenceFreeTurbulence.sample(4-1e-7,0,0,.8,.45,.8,17,4,a);
        for(double v:a) assertTrue(Math.abs(v)<1e-6);
        DivergenceFreeTurbulence.sample(.3,.4,.5,.8,.45,.8,17,4,a);
        DivergenceFreeTurbulence.sample(.3,.4,.5,.8,.45,.8,17,4,b); assertArrayEquals(a,b);
    }
    @Test void backendReceivesOnlyLiveParticlesAndCpuFallbackMatches() {
        var p=new GpuParticleBuffer(8); particle(p,0,0,0,1); particle(p,1,0,0,2); p.lifetime[0]=.005f;
        var sim=new GpuParticleSimulator(spec(8,1,0,null)); int[] called={0};
        sim.stepWithBackend(p,.01f,.01f,(buffer,dt,ax,ay,az,damping)->{
            called[0]++; assertEquals(1,buffer.aliveCount); return false;
        });
        assertEquals(1,called[0]); assertEquals((2+.01)*Math.exp(-.002),p.velX[0],1e-6);
        assertEquals(1,p.previousPosX[0]);
    }
    @Test void successfulBackendDoesNotIntegrateTwice() {
        var p=new GpuParticleBuffer(8); particle(p,0,0,0,0);
        new GpuParticleSimulator(spec(8,1,0,null)).stepWithBackend(p,.02f,.02f,(buffer,dt,ax,ay,az,d)->{
            buffer.posX[0]=7; buffer.velX[0]=3; return true;
        });
        assertEquals(7,p.posX[0]); assertEquals(3,p.velX[0]); assertEquals(.02,p.age[0],1e-6);
    }
    @Test void curlAndFluidDoNotDispatchUnsupportedBackend() {
        var p=new GpuParticleBuffer(8); particle(p,0,0,0,0);
        ParticleKinematicsBackend bad=(pool,dt,ax,ay,az,d)->{fail("Unsupported compute dispatch");return true;};
        new GpuParticleSimulator(spec(8,0,1,null)).stepWithBackend(p,.01f,.01f,bad);
        new GpuParticleSimulator(spec(8,0,0,SphFluidSpec.parse(JsonParser.parseString("{}")))).stepWithBackend(p,.01f,.02f,bad);
    }
    @Test void sphDensityMatchesBruteForceAcrossHashCollisionsAndNegativeCells() {
        var settings=new SphFluidSpec(.45,.02,2,4,.1,.005); var p=new GpuParticleBuffer(128);
        Random random=new Random(47);
        for(int i=0;i<128;i++) particle(p,random.nextFloat(-2,2),random.nextFloat(-2,2),random.nextFloat(-2,2),0);
        var solver=new SphFluidSolver(128,settings); solver.evaluate(p);
        for(int i=0;i<128;i++) {
            double expected=0,h2=.45*.45;
            for(int j=0;j<128;j++) {
                double x=(double)p.posX[i]-p.posX[j],y=(double)p.posY[i]-p.posY[j],z=(double)p.posZ[i]-p.posZ[j];
                double q=h2-x*x-y*y-z*z;
                if(q>0) expected+=.02*315/(64*Math.PI*Math.pow(.45,9))*q*q*q;
            }
            assertEquals(expected,solver.density(i),1e-9);
        }
    }
    @Test void sphPressureRepelsAndConservesPairMomentum() {
        var p=new GpuParticleBuffer(8); particle(p,-.1f,0,0,0); particle(p,.1f,0,0,0);
        var solver=new SphFluidSolver(8,new SphFluidSpec(.45,.02,.01,4,0,.005)); solver.evaluate(p);
        assertTrue(solver.accelerationX(0)<0); assertEquals(-solver.accelerationX(0),solver.accelerationX(1),1e-10);
    }
    @Test void viscosityDampsRelativeVelocityWithoutChangingMomentum() {
        var p=new GpuParticleBuffer(8); particle(p,-.1f,0,0,1); particle(p,.1f,0,0,-1);
        var solver=new SphFluidSolver(8,new SphFluidSpec(.45,.02,100,0,.1,.005)); solver.evaluate(p);
        assertTrue(solver.accelerationX(0)<0); assertEquals(-solver.accelerationX(0),solver.accelerationX(1));
    }
    @Test void fluidSubstepsRemainFiniteAndNumericEditsPreserveParticles() {
        var settings=SphFluidSpec.parse(JsonParser.parseString("{}")); var p=new GpuParticleBuffer(64);
        for(int i=0;i<64;i++) particle(p,(i%4)*.15f,(i/4%4)*.15f,(i/16)*.15f,0);
        var sim=new GpuParticleSimulator(spec(64,0,0,settings));
        for(int i=0;i<100;i++) sim.step(p,.01f,i*.01f+.01f);
        assertEquals(64,p.aliveCount);
        for(int i=0;i<64;i++) assertTrue(Float.isFinite(p.posX[i]) && Float.isFinite(p.velY[i]));
        sim.reconfigure(spec(64,0,0,new SphFluidSpec(.5,.02,2,3,.2,.004))); assertEquals(64,p.aliveCount);
        assertThrows(IllegalArgumentException.class,()->sim.step(p,Float.NaN,1));
    }
    @Test void fluidSchemaAndCapacityAreStrict() {
        for(String invalid:new String[]{"null","[]","{\"viscosity\":-1}","{\"typo\":1}","{\"stiffness\":\"4\"}","{\"max_step_seconds\":0}"})
            assertThrows(CoreException.class,()->SphFluidSpec.parse(JsonParser.parseString(invalid)));
        assertThrows(CoreException.class,()->spec(4097,0,0,SphFluidSpec.parse(JsonParser.parseString("{}"))));
    }
    @Test void fluidRequiresIr14AndRejectsDoubleSimulation() throws Exception {
        String json=document("{\"id\":\"g\",\"kind\":\"GPU_PARTICLE\",\"capacity\":8,\"fluid\":{}}");
        var definition=VdfLoader.load(json);
        assertEquals(14,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var target=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();
        target.addProperty("irVersion",13);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(target.toString())).stream().anyMatch(e->e.status().equals("UNSUPPORTED")));
        var doc=JsonParser.parseString(json).getAsJsonObject();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .add("particle_simulation",JsonParser.parseString("{\"capacity\":8}"));
        assertThrows(CoreException.class,()->VdfLoader.load(doc.toString()));
    }
    @Test void shippedFluidExampleValidatesAndCompiles() throws Exception {
        var definition=VdfLoader.load(Files.readString(Path.of("examples/fluid_droplet.vdf.json")));
        assertEquals(14,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
    }
}
