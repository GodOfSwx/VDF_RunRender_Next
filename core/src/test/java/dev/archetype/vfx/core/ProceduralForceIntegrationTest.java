package dev.archetype.vfx.core;

import dev.archetype.vfx.core.definition.ParticleGeometryParser;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.compute.*;
import org.junit.jupiter.api.Test;
import java.lang.management.ManagementFactory;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ProceduralForceIntegrationTest {
    private static final double[] IDENTITY={1,0,0,0,1,0,0,0,1};
    static Model.Definition definition(String geometry,String pathSpace,String orientation) {
        return VdfLoader.load("""
                {"vdf_version":1,"id":"test:physical","paths":[{"id":"p","kind":"LINEAR","space":"%s","start":[-2,0,0],"end":[2,0,0]}],
                "geometries":[%s],"materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p","orientation":"%s","activation_seconds":0,"drivers":[],
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1}}],
                "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(pathSpace,geometry,orientation));
    }
    static String riftGeometry(String path) {
        return """
                {"id":"g","kind":"DISTORTION_WAVE","period":1.2,"min_radius":0,"max_radius":6,"plane":"HORIZONTAL_GROUND","max_alpha":1,
                "solver":{"kind":"RIFT","path":"%s","blade_normal":[0,0,1]}}
                """.formatted(path);
    }
    @Test void loaderRejectsMissingOrWorldRiftPathsAndPreservesSolverInIr() {
        assertThrows(CoreException.class,()->definition(riftGeometry("absent"),"LOCAL","FIXED"));
        assertThrows(CoreException.class,()->definition(riftGeometry("p"),"WORLD","FIXED"));
        var d=definition(riftGeometry("p"),"LOCAL","FIXED");
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject();
        assertEquals(20,ir.get("irVersion").getAsInt());
        assertEquals("p",ir.getAsJsonObject("geometries").getAsJsonObject("g").getAsJsonObject("solver").get("path").getAsString());
    }
    @Test void riftMeshUsesAbsoluteTimeAndDoubleWorldCoordinates() {
        var d=definition(riftGeometry("p"),"LOCAL","FIXED");
        var spec=((Model.DistortionWaveGeometry)d.geometries().get("g").spec()).solver();
        var origin=new ProceduralDistortionMesh(spec);var shifted=new ProceduralDistortionMesh(spec);
        origin.update(d.paths().get("p"),.4,0,0,0,IDENTITY,0,0,0);
        shifted.update(d.paths().get("p"),.4,1e6,1e6,1e6,IDENTITY,0,0,0);
        assertTrue(origin.vertexCount()>0);
        for(int i=0;i<origin.vertexCount()*3;i++)assertEquals(origin.positions()[i],shifted.positions()[i]-1e6,2e-10);
        shifted.update(d.paths().get("p"),1.3,0,0,0,IDENTITY,0,0,0);assertEquals(0,shifted.indexCount());
        shifted.update(d.paths().get("p"),.4,0,0,0,IDENTITY,0,0,0);
        assertArrayEquals(origin.positions(),shifted.positions(),0,"Seek must rebuild from absolute time");
        // Explicit degenerate centerline fixture, independent of JSON formatting.
        var source=JsonParser.parseString(d.toVdfJson()).getAsJsonObject();
        var pathJson=source.getAsJsonArray("paths").get(0).getAsJsonObject();
        pathJson.add("end",pathJson.get("start").deepCopy());
        var stationary=VdfLoader.load(source.toString());
        shifted.update(stationary.paths().get("p"),.4,0,0,0,IDENTITY,0,0,0);assertEquals(0,shifted.indexCount());
    }
    @Test void machMeshHasTwoGradientSignsBehindActualVelocityAtAllAimAxes() {
        String geometry="""
                {"id":"g","kind":"DISTORTION_WAVE","period":1,"min_radius":0,"max_radius":6,"plane":"CAMERA_FACING","max_alpha":1,"solver":{"kind":"MACH"}}
                """;
        assertThrows(CoreException.class,()->definition(geometry,"LOCAL","FIXED"));
        assertNotNull(definition(geometry,"LOCAL","PATH_TANGENT"));
        var mesh=new ProceduralDistortionMesh(new DistortionSolverSpec.Mach(20,4,.2,32,12));
        mesh.setBoundingRadius(6);
        for(double[] velocity:new double[][]{{0,0,40},{40,0,0},{0,40,0},{20,20,30},{20,-20,30}}) {
            mesh.update(null,.5,1e6,1e6,1e6,IDENTITY,velocity[0],velocity[1],velocity[2]);
            double speed=Math.hypot(Math.hypot(velocity[0],velocity[1]),velocity[2]);
            boolean positive=false,negative=false;
            for(int i=0;i<mesh.vertexCount();i++) {
                int p=i*3;
                double x=mesh.positions()[p]-1e6,y=mesh.positions()[p+1]-1e6,z=mesh.positions()[p+2]-1e6;
                double q=-(x*velocity[0]+y*velocity[1]+z*velocity[2])/speed;
                assertTrue(q>0);assertTrue(Math.sqrt(x*x+y*y+z*z)<=6.000001);
                double dot=mesh.opticalVectors()[p]*mesh.normals()[p]+mesh.opticalVectors()[p+1]*mesh.normals()[p+1]+mesh.opticalVectors()[p+2]*mesh.normals()[p+2];
                positive|=dot>0;negative|=dot<0;
                assertTrue(Double.isFinite(dot));
            }
            assertTrue(positive&&negative,"Both sides of the compression shell must refract in opposite directions");
        }
        mesh.update(null,.5,0,0,0,IDENTITY,0,0,20);assertEquals(0,mesh.vertexCount());
        mesh.update(null,.5,0,0,0,IDENTITY,0,0,20.0000001);assertTrue(mesh.vertexCount()>0);
        for(int i=0;i<mesh.vertexCount()*3;i++)assertTrue(Double.isFinite(mesh.positions()[i]));
    }
    @Test void compactWakeIsSolenoidalAndHasNoAheadOrOutsideInfluence() {
        double[] out=new double[3],plus=new double[3],minus=new double[3];
        for(double[] p:new double[][]{{0,0,1},{0,0,-10},{3,0,-5},{0,0,0}}) {
            CompactWakeField.sample(p[0],p[1],p[2],.5,0,0,1,10,30,.5,1,42,out);
            assertArrayEquals(new double[3],out,0);
        }
        CompactWakeField.sample(0,0,-5,.5,0,0,1,10,30,.5,0,42,out);assertEquals(30,out[2],1e-12);
        for(int seed:new int[]{42,Integer.MIN_VALUE,Integer.MAX_VALUE})for(double[] p:new double[][]{{.2,.3,-2},{1,.5,-5},{2.4,0,-9},{0,0,-.01}}) {
            double divergence=0,h=1e-5;
            for(int axis=0;axis<3;axis++) {
                double[] a=p.clone(),b=p.clone();a[axis]+=h;b[axis]-=h;
                CompactWakeField.sample(a[0],a[1],a[2],.5,0,0,1,10,30,.5,1,seed,plus);
                CompactWakeField.sample(b[0],b[1],b[2],.5,0,0,1,10,30,.5,1,seed,minus);
                divergence+=(plus[axis]-minus[axis])/(2*h);
            }
            assertEquals(0,divergence,2e-6);
        }
        // Air and acceleration models must agree on the shape/amplitude of this authored field.
        var fields=List.of(new Model.ParticleForceField(Model.ParticleForceFieldType.SUPERSONIC_WAKE,Model.Vec3.ZERO,new Model.Vec3(0,0,1),10,30,.5,1,42));
        ForceFieldSampler.accelerationInto(fields,.2,.3,-2,.5,plus,out);
        ForceFieldSampler.airVelocityInto(fields,.2,.3,-2,.5,minus,out);
        assertArrayEquals(plus,minus,0);
        // Axis permutation and a large translated field retain the same axial jet.
        var rotated=List.of(new Model.ParticleForceField(Model.ParticleForceFieldType.SUPERSONIC_WAKE,
                new Model.Vec3(1e6,1e6,1e6),new Model.Vec3(1,0,0),10,30,.5,0,42));
        CompactWakeField.sample(.2,.3,-2,.5,0,0,1,10,30,.5,0,42,plus);
        ForceFieldSampler.accelerationInto(rotated,1e6-2,1e6+.2,1e6+.3,.5,minus,out);
        assertEquals(plus[2],minus[0],2e-9);assertEquals(plus[0],minus[1],2e-9);assertEquals(plus[1],minus[2],2e-9);
    }
    static Model.GpuParticleGeometry gpuSpec() {
        return ParticleGeometryParser.gpu(JsonParser.parseString("""
                {"id":"g","kind":"GPU_PARTICLE","capacity":16,"drag":0.5,"force_fields":[{"type":"WIND","axis":[0,0,1],"radius":10,"strength":20}]}
                """).getAsJsonObject());
    }
    @Test void gpuPresentationUsesEmitterFrameAndAdvancesAgeOnlyOnce() {
        var spec=gpuSpec();
        for(double[] b:new double[][]{IDENTITY,{0,0,-2,0,3,0,4,0,0},{2,0,0,0,0,-3,0,4,0}}) {
            var sim=new GpuParticleSimulator(spec);var pool=new GpuParticleBuffer(16);
            // b is column-major; emitter API takes row-major.
            sim.setEmitterTransform(10,20,30,b[0],b[3],b[6],b[1],b[4],b[7],b[2],b[5],b[8]);
            pool.spawn(10,20,30,0,0,0,10,1,1,1,1,1,1,1);
            sim.stepWithBackend(pool,.01f,.01f,null,CpuFallbackComputeBackend.INSTANCE);
            double dv=20*.01*Math.exp(-.5*.01);
            assertEquals(b[6]*dv,pool.velX[0],2e-6);assertEquals(b[7]*dv,pool.velY[0],2e-6);assertEquals(b[8]*dv,pool.velZ[0],2e-6);
            assertEquals(.01f,pool.age[0],0);
        }
    }
    @Test void liveForcePresentationAndMeshUpdatesAllocateZeroAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported());bean.setThreadAllocatedMemoryEnabled(true);
        var sim=new GpuParticleSimulator(gpuSpec());var pool=new GpuParticleBuffer(16);
        pool.spawn(0,0,0,0,0,0,100000,1,1,1,1,1,1,1);
        var mesh=new ProceduralDistortionMesh(new DistortionSolverSpec.Mach(20,4,.2,32,12));
        for(int i=0;i<20000;i++){pool.posX[0]=pool.posY[0]=pool.posZ[0]=0;sim.step(pool,.001f,.5f);mesh.update(null,.4,0,0,0,IDENTITY,0,0,40);}
        long id=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++){pool.posX[0]=pool.posY[0]=pool.posZ[0]=0;sim.step(pool,.001f,.5f);mesh.update(null,.4,0,0,0,IDENTITY,0,0,40);}
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
    }
}
