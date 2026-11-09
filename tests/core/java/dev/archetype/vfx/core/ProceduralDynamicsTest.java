package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ProceduralDynamicsTest {
    @Test void shippedDemoLoads() throws Exception {assertEquals(4,VdfLoader.load(java.nio.file.Files.readString(java.nio.file.Path.of("examples/soft_dynamics.vdf.json"))).components().size());}
    static final String SPHERE="{\"shape\":\"SPHERE\",\"center\":[0,0,0],\"radius\":2}";
    static Model.Definition fixture(String geometry,String paths) {
        return VdfLoader.load("""
          {"vdf_version":1,"id":"test:new_dynamics","paths":%s,"geometries":%s,
          "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
          "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","emission":{"burst_count":1,"element_lifetime_seconds":2},"drivers":[]}],
          "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
          """.formatted(paths,geometry));
    }
    static SdfSampler sdf(String expression) {
        var d=fixture("[{\"id\":\"g\",\"kind\":\"SDF_MESH\",\"resolution\":12,\"expression\":"+expression+"}]","[]");
        return new SdfSampler(((Model.SdfMeshGeometry)d.geometries().get("g").spec()).expressionTree());
    }
    private static double evaluate(String json,double time) {
        var p=ExpressionCompiler.compileScalar(JsonParser.parseString(json),ParameterLayout.of(Map.of(),null,Map.of()));
        return ExpressionEvaluator.evaluate(p,new double[0],new double[]{time,time,time},new double[Math.max(1,p.maxStack())]);
    }
    @Test void wavesFoldAndHandleNegativeTimes() {
        assertEquals(.5,evaluate("{\"triangle\":[0.25,1]}",0),1e-12);
        assertEquals(.75,evaluate("{\"sawtooth\":[-0.25,1]}",0),1e-12);
        assertEquals(1,evaluate("{\"square\":[{\"time\":\"EFFECT_TIME\"},1,0.25]}",.1));
        assertEquals(0,evaluate("{\"square\":[{\"time\":\"EFFECT_TIME\"},1,0.25]}",.25));
        assertEquals(Math.exp(-.25),evaluate("{\"damped_bounce\":[0.25,1,1]}",0),1e-12);
        assertThrows(CoreException.class,()->evaluate("{\"triangle\":[1,0]}",0));
        assertThrows(CoreException.class,()->evaluate("{\"square\":[1,1,2]}",0));
        assertThrows(CoreException.class,()->evaluate("{\"noise1d\":[1,0.5]}",0));
    }
    @Test void noiseIsCoherentBoundedAndSeeded() {
        assertNotEquals(ProceduralMath.noise2d(.23,.45,1),ProceduralMath.noise2d(.23,.45,2));
        for(int i=-100;i<=100;i++) {
            double t=i*.137;
            assertTrue(Math.abs(ProceduralMath.noise1d(t,21))<=1.000001);
            assertTrue(Math.abs(ProceduralMath.noise2d(t,t*.7,21))<=1.000001);
        }
        assertEquals(ProceduralMath.noise1d(3-1e-6,2),ProceduralMath.noise1d(3+1e-6,2),1e-5);
        assertEquals(ProceduralMath.noise2d(.37,.61,42),evaluate("{\"noise2d\":[0.37,0.61,42]}",0),0);
        assertThrows(CoreException.class,()->ProceduralMath.noise1d(Double.NaN,0));
    }
    @Test void closedRmfFramesJoinAndRemainOrthonormal() {
        int n=257;double[] p=new double[n*3],t=new double[n*3],r=new double[n*3],u=new double[n*3];r[1]=1;
        for(int i=0;i<n;i++){double a=2*Math.PI*i/(n-1),q=2+.4*Math.cos(3*a),dq=-1.2*Math.sin(3*a),x=dq*Math.cos(2*a)-2*q*Math.sin(2*a),y=1.2*Math.cos(3*a),z=dq*Math.sin(2*a)+2*q*Math.cos(2*a),length=Math.sqrt(x*x+y*y+z*z);int o=i*3;p[o]=q*Math.cos(2*a);p[o+1]=.4*Math.sin(3*a);p[o+2]=q*Math.sin(2*a);t[o]=x/length;t[o+1]=y/length;t[o+2]=z/length;}
        RotationMinimizingFrames.build(p,t,r,u,n,true);
        for(int i=0;i<n;i++){int o=i*3;assertEquals(1,r[o]*r[o]+r[o+1]*r[o+1]+r[o+2]*r[o+2],1e-10);assertEquals(0,r[o]*t[o]+r[o+1]*t[o+1]+r[o+2]*t[o+2],1e-10);}
        for(int a=0;a<3;a++)assertEquals(r[a],r[(n-1)*3+a],1e-10);
        assertThrows(CoreException.class,()->RotationMinimizingFrames.build(new double[]{0,0,0,0,0,1},new double[]{0,0,1,0,0,1},new double[]{1,0,0,0,0,0},new double[6],2,true));
    }
    @Test void waypointRmfMetadataSurvivesLowering() {
        var d=fixture("[{\"id\":\"g\",\"kind\":\"SPHERE\",\"radius\":1}]","[{\"id\":\"loop\",\"kind\":\"CATMULL_ROM\",\"space\":\"WORLD\",\"closed\":true,\"alpha\":0.5,\"frame_mode\":\"RMF\",\"points\":[[1,0,0],[0,0,1],[-1,0,0],[0,0,-1]]}]");
        var p=d.paths().get("loop");assertTrue(p.closed());assertTrue(p.rotationMinimizingFrames());
        double[] a=new double[9],b=new double[9];p.frameInto(0,a,0,a,3,a,6);p.frameInto(1,b,0,b,3,b,6);assertArrayEquals(a,b,1e-9);
        assertEquals(17,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
    }
    static RodSpec rod(double stretch,double bend,double twist) {
        return new RodSpec(12,3,1,32,stretch,bend,twist,.1,1,1,2,new Model.Vec3(1,0,0),new Model.Vec3(0,-9.81,0),java.util.List.of(new Model.ParticleForceField(Model.ParticleForceFieldType.WIND,Model.Vec3.ZERO,new Model.Vec3(0,0,1),64,2)));
    }
    @Test void rodPinsAnchorLimitsStretchAndCarriesMaterialTwist() {
        var s=new XpbdRodSolver(rod(0,.001,.01));s.setAnchor(0,0,0);
        for(int i=0;i<300;i++)s.step(1.0/60);
        assertEquals(0,s.positions[0],0);assertEquals(0,s.positions[1],0);assertEquals(0,s.positions[2],0);
        assertTrue(s.positions[10]<-.1);assertTrue(s.positions[11]>.01);assertTrue(s.twist[5]>.1);
        for(int i=0;i<11;i++){int a=i*3,b=a+3;double x=s.positions[b]-s.positions[a],y=s.positions[b+1]-s.positions[a+1],z=s.positions[b+2]-s.positions[a+2];assertEquals(3.0/11,Math.sqrt(x*x+y*y+z*z),.015);}
        s.setAnchor(100,200,300);s.step(1.0/60);assertEquals(100,s.positions[0]);assertTrue(Double.isFinite(s.positions[35]));
    }
    @Test void rodReplayAndPhysicalRibbonLifecycle() {
        var a=new XpbdRodSolver(rod(0,.001,.01));a.setAnchor(1,2,3);a.step(.2);double[] state=new double[a.stateSize()];a.saveState(state);
        var b=new XpbdRodSolver(rod(0,.001,.01));b.restoreState(state);a.step(.1);b.step(.1);assertArrayEquals(a.positions,b.positions,0);assertArrayEquals(a.twist,b.twist,0);
        var buffer=new RibbonPointBuffer(new Model.RibbonGeometry(32,.1,.5,Model.RibbonFacing.SURFACE_NORMAL,null,null,false,rod(0,.001,.01)));
        buffer.appendPoint(0,0,0);assertEquals(12,buffer.pointCount);buffer.step(.1f);assertTrue(buffer.pointCount>0);buffer.step(.5f);assertEquals(0,buffer.pointCount);
    }
    @Test void surfaceProjectionHandlesNonUniformDistanceBounds() {
        var sampler=sdf("{\"op\":\"SCALE\",\"scale\":[2,0.5,1],\"child\":"+SPHERE+"}");
        var f=new SdfSurfaceFlow(new SurfaceFlowSpec("g",Model.Space.WORLD,16,1e-5,2,1e-4,0),sampler);
        double[] state={5,.7,.3,1,2,3};assertTrue(f.project(state));assertEquals(0,sampler.distance(state[0],state[1],state[2]),1e-5);
        double[] normal=new double[3];sampler.gradientInto(state[0],state[1],state[2],1e-4,normal);assertEquals(0,state[3]*normal[0]+state[4]*normal[1]+state[5]*normal[2],1e-9);
        double[] singular={0,0,0,0,0,0};assertFalse(new SdfSurfaceFlow(new SurfaceFlowSpec("g",Model.Space.WORLD,6,1e-5,1,1e-4,0),sdf(SPHERE)).project(singular));assertArrayEquals(new double[6],singular);
    }
    @Test void fieldsRespectRotatedNonuniformEmitterBasis() {
        var f=new SdfSurfaceFlow(new SurfaceFlowSpec("g",Model.Space.LOCAL,16,1e-5,2,1e-4,0),sdf(SPHERE));
        f.setTransform(10,20,30,0,0,2,0,.5,0,-3,0,0);double[] state={10.6,20.2,22.5,1,2,3};assertTrue(f.project(state));
        double x=state[0]-10,y=state[1]-20,z=state[2]-30;assertEquals(1,x*x/16+y*y+z*z/36,1e-5);assertEquals(0,state[3]*x/16+state[4]*y+state[5]*z/36,1e-6);
        f.setTransform(0,0,0,0,0,0,0,0,0,0,0,0);assertFalse(f.project(state));
        var vortex=new ToroidalVortexField(new ToroidalVortexSpec(Model.Vec3.ZERO,new Model.Vec3(0,1,0),Model.Space.LOCAL,2,1,4,0,0,.2,100));
        vortex.setTransform(10,20,30,1,0,0,0,0,-1,0,1,0);double[] out=new double[3];vortex.accelerationInto(12.5,20,30,0,0,0,0,out);assertTrue(out[2]>0);assertEquals(0,out[1],1e-12);
    }
    @Test void toroidalCirculationIsFiniteBoundedAndDistinctFromAxialSwirl() {
        var s=new ToroidalVortexSpec(Model.Vec3.ZERO,new Model.Vec3(0,1,0),Model.Space.WORLD,2,1,4,0,0,.2,100);
        var f=new ToroidalVortexField(s);double[] out=new double[3];f.accelerationInto(2,.5,0,0,0,0,0,out);assertTrue(out[0]<0);assertEquals(0,out[2]);
        f.accelerationInto(2.5,0,0,0,0,0,0,out);assertTrue(out[1]>0);
        f.accelerationInto(0,0,0,0,0,0,0,out);assertArrayEquals(new double[3],out);
        f.accelerationInto(200,0,0,0,0,0,0,out);assertArrayEquals(new double[3],out);
    }
    @Test void batchMatchesScalarAtOffsetsTailsAndLazyBranches() {
        var layout=ParameterLayout.of(Map.of(),null,Map.of());
        for(String json:new String[]{"{\"add\":[{\"mul\":[{\"time\":\"ELEMENT_AGE\"},2]},3]}","{\"select\":{\"condition\":0,\"true\":{\"sqrt\":-1},\"false\":{\"noise1d\":[{\"time\":\"ELEMENT_AGE\"},4]}}}"}) {
            var p=ExpressionCompiler.compileScalar(JsonParser.parseString(json),layout);double[][] clocks=new double[3][133];double[] out=new double[133],stack=new double[Math.max(1,p.maxStack())],time=new double[3];
            for(int i=0;i<133;i++)clocks[2][i]=i*.031;
            ExpressionEvaluator.evaluateBatch(p,new double[0],clocks,out,3,129,new BatchExpressionEvaluator.Workspace(Math.max(1,p.maxStack())));
            for(int i=3;i<132;i++){time[2]=clocks[2][i];assertEquals(ExpressionEvaluator.evaluate(p,new double[0],time,stack),out[i],0);}
            assertEquals(0,out[0]);assertEquals(0,out[132]);
        }
    }
    @Test void newHotQueriesAllocateNoHeapAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);long thread=Thread.currentThread().threadId();
        var rod=new XpbdRodSolver(rod(0,.001,.01));rod.setAnchor(0,0,0);
        var surface=new SdfSurfaceFlow(new SurfaceFlowSpec("g",Model.Space.WORLD,6,1e-5,1,1e-4,0),sdf(SPHERE));
        var vortex=new ToroidalVortexField(ToroidalVortexSpec.parse(JsonParser.parseString("{}")));double[] state={2,0,0,0,0,1},force=new double[3];
        for(int i=0;i<10000;i++){rod.step(1.0/60);state[0]=2;state[1]=state[2]=0;surface.project(state);vortex.accelerationInto(2,.2,0,0,0,0,i*.01,force);}
        long before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<5000;i++){rod.step(1.0/60);state[0]=2;state[1]=state[2]=0;surface.project(state);vortex.accelerationInto(2,.2,0,0,0,0,i*.01,force);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before);
    }
}
