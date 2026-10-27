package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class GeometrySurfaceFrameSamplerTest {
    private static volatile double sink;
    @Test void normalTangentFramesAreOrthonormalAcrossPrimitivesAndPlanes() {
        GeometrySpec[] shapes={new SphereGeometry(2,16),new CubeGeometry(2),new PyramidGeometry(2,3),new ConeGeometry(2,3,16),
                new AnnulusGeometry(1,2,GeometryPlane.XZ),
                new ArcBladeGeometry(2,.4,-40,130,32,4,.2,.2,.06,GeometryPlane.YZ),
                new RingShellGeometry(2,.5,.8,RingShellTopology.TORUS,false,32,8,GeometryPlane.XY)};
        double[] out=new double[11];
        for(GeometrySpec shape:shapes)for(int i=0;i<2000;i++){
            double first=shape instanceof RingShellGeometry||shape instanceof ArcBladeGeometry||shape instanceof SphereGeometry?2:
                    shape instanceof AnnulusGeometry?1:2;
            double second=shape instanceof RingShellGeometry?.5:shape instanceof ArcBladeGeometry?.4:
                    shape instanceof AnnulusGeometry?2:3;
            GeometrySurfaceFrameSampler.sampleInto(shape,first,second,GeometrySurfaceRegion.SURFACE,61,i,out);
            assertEquals(1,length(out,3),1e-12);assertEquals(1,length(out,6),1e-12);
            assertEquals(0,out[3]*out[6]+out[4]*out[7]+out[5]*out[8],1e-12);
            for(double value:out)assertTrue(Double.isFinite(value));
        }
    }
    @Test void edgeRegionsAndNonuniformScaledNormalsAreCorrect() {
        var ring=new AnnulusGeometry(1,2,GeometryPlane.XZ);
        double[] out=new double[11];
        for(int i=0;i<2000;i++){
            GeometrySurfaceFrameSampler.sampleScaledInto(ring,1,2,GeometrySurfaceRegion.OUTER_EDGE,3,2,.5,83,i,out);
            assertEquals(4,Math.pow(out[0]/3,2)+Math.pow(out[2]/.5,2),1e-10);
            double gx=out[0]/9,gz=out[2]/.25,l=Math.hypot(gx,gz);
            assertEquals(gx/l,out[3],1e-12);assertEquals(gz/l,out[5],1e-12);
            assertEquals(0,out[3]*out[6]+out[5]*out[8],1e-12);
        }
        assertThrows(CoreException.class,()->GeometrySurfaceFrameSampler.sampleScaledInto(ring,1,2,GeometrySurfaceRegion.SURFACE,0,1,1,1,1,out));
        assertFalse(GeometrySurfaceFrameSampler.supportsRegion(new SphereGeometry(1,16),GeometrySurfaceRegion.INNER_EDGE));
    }
    @Test void orientedBirthVelocityScalesPositionsAndReplaysWithoutNewState() {
        String source="""
            {"vdf_version":1,"id":"test:surface_frame","quick":{"path":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]},"layers":[
              {"id":"ring","shape":{"kind":"ANNULUS","plane":"XZ","inner_radius":1,"outer_radius":2},
               "scale":[2,3,0.5],"life":1,"emit":{"count":32,
                 "motion":{"spawn_shape":"GEOMETRY_SURFACE","surface":{"region":"OUTER_EDGE","normal_speed":2,"tangent_speed":1}},
                 "particles":{"capacity":64,"particle_lifetime_seconds":1,"simulation_space":"WORLD"}}}]}}
            """;
        var definition=VdfLoader.load(source);
        var instance=CoreEffectInstance.start(definition);
        var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);
        assertEquals(32,frame.count);
        for(int i=0;i<frame.count;i++){
            assertEquals(4,Math.pow(frame.x[i]/2,2)+Math.pow(frame.z[i]/.5,2),1e-10);
            assertEquals(Math.sqrt(5),Math.hypot(Math.hypot(frame.velocityX[i],frame.velocityY[i]),frame.velocityZ[i]),1e-10);
        }
        assertTrue(CoreCompiler.toIrJson(definition).contains("\"irVersion\": 45"));
        var checkpoint=instance.checkpoint();instance.advance(.1);instance.restore(checkpoint);
        var restored=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(restored);
        for(int i=0;i<frame.count;i++){assertEquals(frame.x[i],restored.x[i]);assertEquals(frame.velocityX[i],restored.velocityX[i]);}
    }
    @Test void meshDensityIsSampledExactlyAndSnapshotOwnsItsData() {
        float[] vertices={0,0,0,0,0,1,0,0, 1,0,0,0,0,1,1,0, 0,1,0,0,0,1,0,1};
        var sampler=new TriangleSurfaceSampler(vertices,new int[]{0,1,2},null,0,new double[]{0,1,0},2,3,1);
        vertices[8]=100;
        double[] out=new double[11];double mean=0;
        for(int i=0;i<30_000;i++){
            sampler.sampleInto(987,i,out);mean+=out[0]/2;
            assertTrue(out[0]>=0&&out[1]>=0&&out[0]/2+out[1]/3<=1+1e-12);
            assertEquals(1,out[5],0);
        }
        assertEquals(.5,mean/30_000,.006,"Linear vertex density biases the selected barycentric coordinate to Dirichlet(2,1,1)");
        assertEquals(1,sampler.weightedArea(),1e-12);
        assertThrows(IllegalArgumentException.class,()->new TriangleSurfaceSampler(vertices,new int[]{0,1,2},new int[]{1},2,null,1,1,1));
    }
    @Test void steadyStateFramesAndMeshSamplesAllocateZeroBytes() {
        var ring=new RingShellGeometry(2,.5,.8,RingShellTopology.TORUS,false,32,8,GeometryPlane.XZ);
        var mesh=new TriangleSurfaceSampler(new float[]{0,0,0,0,0,1,0,0,1,0,0,0,0,1,1,0,0,1,0,0,0,1,0,1},new int[]{0,1,2},null,0,null,1,1,1);
        double[] out=new double[11];
        for(int i=0;i<20_000;i++){GeometrySurfaceFrameSampler.sampleScaledInto(ring,2,.5,GeometrySurfaceRegion.SURFACE,2,1,.5,31,i,out);mesh.sampleInto(31,i,out);sink+=out[0];}
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<10_000;i++){GeometrySurfaceFrameSampler.sampleScaledInto(ring,2,.5,GeometrySurfaceRegion.SURFACE,2,1,.5,31,i,out);mesh.sampleInto(31,i,out);sink+=out[0];}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before);
    }
    private static double length(double[] values,int at){return Math.hypot(Math.hypot(values[at],values[at+1]),values[at+2]);}
    @Test void immutableMeshProviderIsBoundBeforeBirthAndRetainedByObjectCheckpoints(){
        String source="""
          {"vdf_version":1,"id":"test:mesh_sparks","quick":{"geometries":{
            "surface":{"kind":"CUSTOM_MESH","resource":"test:surface.obj"}},
            "path":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]},
            "layers":[{"id":"sparks","shape":{"kind":"BILLBOARD","width":0.05,"height":0.05},"life":1,"scale":[2,3,1],
              "emit":{"count":8,"motion":{"spawn_shape":"GEOMETRY_SURFACE","surface":{"geometry":"surface","normal_speed":2}},
              "particles":{"capacity":32,"simulation_space":"WORLD","particle_lifetime_seconds":1}}}]}}
          """;
        var definition=VdfLoader.load(source);
        var instance=CoreEffectInstance.start(definition);
        var sampler=new TriangleSurfaceSampler(new float[]{0,0,0,0,0,1,0,0,1,0,0,0,0,1,1,0,0,1,0,0,0,1,0,1},new int[]{0,1,2},null,0,null,2,3,1);
        assertThrows(CoreException.class,()->instance.bindSurfaceProvider("missing",sampler));
        instance.bindSurfaceProvider("sparks",sampler);
        var checkpoint=instance.checkpoint();
        var particles=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(particles);
        assertEquals(8,particles.count);
        for(int i=0;i<8;i++){assertEquals(2,particles.velocityZ[i]);assertTrue(particles.x[i]/2+particles.y[i]/3<=1);}
        assertThrows(CoreException.class,()->instance.bindSurfaceProvider("sparks",sampler));
        assertThrows(CoreException.class,instance::exportCheckpointJson);
        var restored=CoreEffectInstance.start(definition);restored.restore(checkpoint);
        var result=restored.newParticleFrameBuffer();restored.snapshotParticlesInto(result);
        for(int i=0;i<8;i++){assertEquals(particles.x[i],result.x[i]);assertEquals(particles.y[i],result.y[i]);}
        var unsupported=source.replace("\"scale\":[2,3,1]","\"scale\":{\"multiply\":[[2,3,1],{\"time\":\"EFFECT_TIME\"}]}");
        assertThrows(CoreException.class,()->VdfLoader.load(unsupported));
        var missing=com.google.gson.JsonParser.parseString(source).getAsJsonObject();
        var layer=missing.getAsJsonObject("quick").getAsJsonArray("layers").get(0).getAsJsonObject();
        layer.add("shape",missing.getAsJsonObject("quick").getAsJsonObject("geometries").get("surface"));
        layer.getAsJsonObject("emit").getAsJsonObject("motion").remove("surface");
        assertTrue(assertThrows(CoreException.class,()->VdfLoader.load(missing.toString())).getMessage().contains("explicit surface controls"));
    }
    @Test void selectedCapsSidesAndDensityMatchTheirMeasures() {
        double[] out=new double[11];
        var cone=new ConeGeometry(2,3,16);
        for(int i=0;i<1000;i++) {
            GeometrySurfaceFrameSampler.sampleInto(cone,2,3,GeometrySurfaceRegion.CAP_START,72,i,out);
            assertEquals(-1.5,out[1]);assertEquals(-1,out[4]);assertTrue(Math.hypot(out[0],out[2])<=2);
            GeometrySurfaceFrameSampler.sampleInto(cone,2,3,GeometrySurfaceRegion.SIDE,72,i,out);
            assertTrue(out[1]>-1.5);assertEquals(.5547001962252291,out[4],1e-12);
        }
        var ring=new AnnulusGeometry(1,2,GeometryPlane.XZ);
        var density=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.SURFACE,0,0,null,0,1);
        double mean=0;
        for(int i=0;i<30000;i++) {
            GeometrySurfaceFrameSampler.sampleScaledInto(ring,1,2,density,1,1,1,892,i,out);
            mean+=out[10];
        }
        // Annular area proposal has marginal proportional to radius 1+v;
        // weighting by v gives E[v]=(1/3+1/4)/(1/2+1/3)=0.7.
        assertEquals(.7,mean/30000,.006);
        assertFalse(GeometrySurfaceFrameSampler.supportsRegion(cone,GeometrySurfaceRegion.CAP_END));
        assertFalse(GeometrySurfaceFrameSampler.supportsRegion(ring,GeometrySurfaceRegion.SIDE));
    }
    @Test void billboardMayEmitFromASeparateSurfaceGeometry() {
        String source="""
            {"vdf_version":1,"id":"test:sparks","quick":{"geometries":{
              "ring":{"kind":"ANNULUS","inner_radius":1,"outer_radius":2,"plane":"XZ"}},
              "path":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]},
              "layers":[{"id":"sparks","shape":{"kind":"BILLBOARD","width":0.05,"height":0.05},"life":1,
                "emit":{"count":16,"motion":{"spawn_shape":"GEOMETRY_SURFACE",
                  "surface":{"geometry":"ring","region":"OUTER_EDGE","normal_speed":2}},
                  "particles":{"capacity":32,"simulation_space":"WORLD","particle_lifetime_seconds":1}}}]}}
            """;
        var instance=CoreEffectInstance.start(VdfLoader.load(source));
        var particles=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(particles);
        assertEquals(16,particles.count);
        for(int i=0;i<16;i++){
            assertEquals(2,Math.hypot(particles.x[i],particles.z[i]),1e-12);
            assertEquals(particles.x[i],particles.velocityX[i],1e-12);
            assertEquals(particles.z[i],particles.velocityZ[i],1e-12);
        }
        assertThrows(CoreException.class,()->VdfLoader.load(source.replace("\"geometry\":\"ring\"","\"geometry\":\"missing\"")));
    }
}
