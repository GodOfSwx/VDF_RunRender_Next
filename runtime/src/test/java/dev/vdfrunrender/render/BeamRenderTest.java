package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.*;

import dev.vdfrunrender.runtime.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BeamRenderTest {
    private static String text(String name)throws Exception {
        return Files.readString(Path.of(System.getProperty("runrender.next.project"))
            .resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
    }
    @Test void twoViewersGetDifferentPlanesButIdenticalWorldEndpoints() {
        double[] orientation={1,0,0,0,1,0,0,0,1};var planes=new ArrayList<double[]>();
        for(var eye:List.of(new Vec3(5,2,3),new Vec3(-3,5,6))) {
            double[] frame=orientation.clone();var start=new Vec3(1e9,80,-1e9);var camera=start.add(eye);
            double[] center={start.x,start.y,start.z};BeamBillboard.place(frame,camera.x,camera.y,camera.z,8,center);planes.add(frame);
            assertOrthonormal(frame);assertArrayEquals(new double[]{0,0,1},Arrays.copyOfRange(frame,3,6),1e-12);
            // Strip starts at Z=0 and ends at Z=8, regardless of the viewer, including large world coordinates.
            var vertices=new Recorded();
            BasicRenderBackend.submitTexturedBillboard(vertices,frame,.46,8,center[0],center[1],center[2],1,1,1,1,camera,new Matrix4f());
            assertEquals(4,vertices.points.size());
            for(int end=0;end<2;end++) {
                var a=vertices.points.get(end==0?0:2);var b=vertices.points.get(end==0?1:3);
                assertEquals(-eye.x,(a[0]+b[0])*.5,1e-6);
                assertEquals(-eye.y,(a[1]+b[1])*.5,1e-6);
                assertEquals(end*8-eye.z,(a[2]+b[2])*.5,1e-6);
            }
        }
        assertFalse(Arrays.equals(planes.get(0),planes.get(1)));
    }
    @Test void verticalObliqueAndEndOnAxesStayFiniteAndKeepTheirDirection() {
        for(var direction:List.of(new Vec3(0,1,0),new Vec3(1,2,3),new Vec3(0,0,1))) {
            var pose=new EffectPose(Vec3.ZERO,direction);var axis=direction.normalize();
            for(var eye:List.of(axis.scale(10),axis.scale(-10),axis.scale(1e6).add(1e-6,0,0),Vec3.ZERO,new Vec3(4,3,-2))) {
                double[] frame=pose.basis.clone();BeamBillboard.basis(frame,eye.x,eye.y,eye.z,frame);
                assertOrthonormal(frame);assertArrayEquals(new double[]{axis.x,axis.y,axis.z},Arrays.copyOfRange(frame,3,6),1e-12);
            }
        }
    }
    @Test void samplesShareStartDirectionLengthAndLifetimeThroughRotationAndPlacement()throws Exception {
        for(var direction:List.of(new Vec3(0,0,1),new Vec3(1,0,0),new Vec3(1,2,3))) {
            var a=new VdfInstance(VdfLoader.load(text("beam_billboard")),new Vec3(1e9,80,-1e9),direction,Map.of(),499);
            var b=new VdfInstance(VdfLoader.load(text("beam_3d")),new Vec3(1e9,80,-1e9),direction,Map.of(),499);
            assertTrue(BeamBillboard.enabled(a.definition()));assertFalse(BeamBillboard.enabled(b.definition()));
            for(int step=0;step<24;step++) {
                a.tick(.5);b.tick(.5);assertEquals(a.current.count,b.current.count);
                if(step==23)break;
                for(int row=0;row<a.current.count;row++) {
                    a.interpolator.sampleInto(row,1,a.sample);b.interpolator.sampleInto(row,1,b.sample);
                    double[] x=new double[9],y=new double[9];TransformAssembler.into(a.sample,a.pose.basis,true,x);TransformAssembler.into(b.sample,b.pose.basis,true,y);
                    assertArrayEquals(x,y,1e-12);assertEquals(a.sample.x,b.sample.x,0);assertEquals(a.sample.y,b.sample.y,0);assertEquals(a.sample.z,b.sample.z,0);
                    assertEquals(a.sample.geomParam1*a.sample.scaleZ,b.sample.geomParam0*b.sample.scaleZ,1e-12);
                    assertEquals(a.sample.geomParam0*a.sample.scaleX,2*b.sample.geomParam1*b.sample.scaleX,1e-12);
                    assertEquals(a.sample.opacity,b.sample.opacity,0);
                }
            }
            assertTrue(a.isFinished());assertTrue(b.isFinished());
        }
    }
    @Test void axialPresetRejectsNonBeamMetadataAndParticleEmitters()throws Exception {
        var doc=JsonParser.parseString(text("beam_billboard")).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("effect_kind","GENERIC");
        var id=ResourceLocation.parse(doc.get("id").getAsString());
        assertTrue(VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors().get(id).contains("effect_kind"));
        doc=JsonParser.parseString(text("texture_sparks")).getAsJsonObject();
        var metadata=new JsonObject();metadata.addProperty("effect_kind","BEAM");metadata.addProperty("procedural_profile",BeamBillboard.PROFILE);
        doc.add("metadata",metadata);
        id=ResourceLocation.parse(doc.get("id").getAsString());
        assertTrue(VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors().get(id).contains("particle emitters"));
    }
    private static void assertOrthonormal(double[] frame) {
        for(double value:frame)assertTrue(Double.isFinite(value));
        for(int a=0;a<3;a++)for(int b=a;b<3;b++) {
            double dot=0;for(int axis=0;axis<3;axis++)dot+=frame[a*3+axis]*frame[b*3+axis];
            assertEquals(a==b?1:0,dot,1e-10);
        }
    }
    private static final class Recorded implements VertexConsumer {
        final List<float[]> points=new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z){points.add(new float[]{x,y,z});return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
