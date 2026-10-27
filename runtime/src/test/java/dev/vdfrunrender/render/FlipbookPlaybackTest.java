package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FlipbookPlaybackTest {
    private static JsonObject document()throws Exception {
        return JsonParser.parseString(dev.vdfrunrender.TestScenes.read(Path.of(System.getProperty("runrender.next.project"))
            .resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/flipbook_loop.vdf.json"))).getAsJsonObject();
    }
    private static JsonObject simulation(JsonObject doc){return doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");}
    private static JsonObject atlas(JsonObject doc){return doc.getAsJsonArray("materials").get(0).getAsJsonObject().getAsJsonObject("surface").getAsJsonObject("flipbook");}
    private static VdfInstance effect(JsonObject doc,long seed){return new VdfInstance(VdfLoader.load(doc.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),seed);}
    private static FlipbookFrames.Frame sample(VdfInstance e,int row,double time) {
        var c=e.currentParticles;var component=e.definition().components().get(c.componentIds[row]);var out=new FlipbookFrames.Frame();
        FlipbookFrames.sample(e.definition().materials().get(component.material()).spec().surface().flipbook(),component.emission().particleSimulation().flipbook(),
            Math.max(0,c.age[row]+time-c.effectTime),component.emission().motion().seed(),e.core().particleRandomSeed(),c.spawnIndices[row],out);
        return out;
    }
    @Test void seededClockAgreesWithCoreIncludingHoldSaturationAndHighFpsNewborns()throws Exception {
        for(String mode:List.of("LOOP","HOLD_LAST"))for(boolean interpolate:List.of(false,true))for(boolean random:List.of(false,true))for(long seed:new long[]{0,499,-12345}) {
            var doc=document();simulation(doc).getAsJsonObject("flipbook").addProperty("mode",mode);
            simulation(doc).getAsJsonObject("flipbook").addProperty("random_start",random);
            atlas(doc).addProperty("fps",120);atlas(doc).addProperty("interpolate_frames",interpolate);
            var e=effect(doc,seed);
            for(double delta:new double[]{0,.013,.037,.111,.389,.45,.9}) {
                if(delta>0)e.tick(delta);var c=e.currentParticles;assertEquals(6,c.count);
                for(int row=0;row<c.count;row++) {
                    var result=sample(e,row,c.effectTime);
                    assertEquals(c.flipbookFrame[row],result.current,mode+" seed="+seed);
                    assertEquals(c.flipbookNextFrame[row],result.next);
                    assertEquals(c.flipbookBlend[row],result.blend,2e-6);
                }
            }
        }
    }
    @Test void renderSubticksMatchIndependentCoreSnapshotsAndDoNotMutateSimulation()throws Exception {
        var doc=document();atlas(doc).addProperty("fps",120);
        var e=effect(doc,499);e.tick(.1);e.tick(.05);String checkpoint=e.core().exportCheckpointJson();
        for(double fraction:new double[]{0,.125,.3333,.5,.875,1}) {
            double clock=e.previousParticles.effectTime+(e.currentParticles.effectTime-e.previousParticles.effectTime)*fraction;
            var exact=effect(doc,499);exact.tick(clock);
            for(int row=0;row<6;row++) {
                var sampled=sample(e,row,clock);assertEquals(exact.currentParticles.flipbookFrame[row],sampled.current);
                assertEquals(exact.currentParticles.flipbookBlend[row],sampled.blend,2e-6);
            }
        }
        assertEquals(checkpoint,e.core().exportCheckpointJson());
    }
    @Test void loopWrapsLastToFirstAndHoldDoesNotBlendBackToIgnition() {
        var atlas=new FlipbookSpec(4,4,8,true);var frame=new FlipbookFrames.Frame();
        FlipbookFrames.sample(atlas,new ParticleFlipbookSpec(ParticleFlipbookMode.LOOP,false),15.5/8,0,0,0,frame);
        assertEquals(15,frame.current);assertEquals(0,frame.next);assertEquals(.5F,frame.blend);
        FlipbookFrames.sample(atlas,new ParticleFlipbookSpec(ParticleFlipbookMode.HOLD_LAST,false),15.5/8,0,0,0,frame);
        assertEquals(15,frame.current);assertEquals(15,frame.next);assertEquals(0,frame.blend);
    }
    @Test void uvRectanglesRespectPngRowsAndKeepFilteringInsideEveryCell() {
        var atlas=new FlipbookFrames(new FlipbookSpec(4,4,12,true),1254,1254);
        for(int frame=0;frame<16;frame++) {
            assertEquals((frame%4)/4F+.5F/1254,atlas.u0(frame),1e-7);
            assertEquals((frame/4)/4F+.5F/1254,atlas.v0(frame),1e-7);
            assertTrue(atlas.u1(frame)<(frame%4+1)/4F);assertTrue(atlas.v1(frame)<(frame/4+1)/4F);
        }
        assertThrows(IllegalArgumentException.class,()->new FlipbookFrames(new FlipbookSpec(4,4,12,true),4,4));
    }
    @Test void twoFrameSubmissionKeepsCentersTintAndWeightedOpacityWithoutASeparateShader() {
        var atlas=new FlipbookFrames(new FlipbookSpec(4,4,12,true),1254,1254);var frame=new FlipbookFrames.Frame();
        frame.current=3;frame.next=4;frame.blend=.25F;var vertices=new Recorded();var camera=new Vec3(1e9,80,-1e9);
        BasicRenderBackend.submitFlipbookBillboard(vertices,new double[]{1,0,0,0,1,0,0,0,1},2,2,
            1e9+3,82,-1e9+1,.2F,.6F,1,.8F,camera,new Matrix4f(),atlas,frame);
        assertEquals(8,vertices.positions.size());
        for(int i=0;i<4;i++) {
            assertArrayEquals(vertices.positions.get(i),vertices.positions.get(i+4),0);
            assertArrayEquals(new float[]{.2F,.6F,1,.6F},vertices.colors.get(i),1e-6F);
            assertArrayEquals(new float[]{.2F,.6F,1,.2F},vertices.colors.get(i+4),1e-6F);
        }
        assertArrayEquals(new float[]{atlas.u0(3),atlas.v1(3)},vertices.uvs.get(0),0);
        assertArrayEquals(new float[]{atlas.u0(4),atlas.v1(4)},vertices.uvs.get(4),0);
        frame.blend=0;vertices=new Recorded();
        BasicRenderBackend.submitFlipbookBillboard(vertices,new double[]{1,0,0,0,1,0,0,0,1},1,1,0,0,0,1,1,1,1,Vec3.ZERO,new Matrix4f(),atlas,frame);
        assertEquals(4,vertices.positions.size());
    }
    @Test void materialV4ExceptionDoesNotEnableUnimplementedSurfaceFeatures()throws Exception {
        assertFalse(VdfDefinitionRegistry.capabilities().materialV4());
        var doc=document();var id=ResourceLocation.parse(doc.get("id").getAsString());
        assertTrue(VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors().isEmpty());
        doc.getAsJsonArray("materials").get(0).getAsJsonObject().getAsJsonObject("surface").addProperty("alpha_cutoff",.1);
        var errors=VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors();assertEquals(1,errors.size());
        assertTrue(errors.get(id).contains("Only surface.flipbook"));
    }
    @Test void missingParticlePlaybackAndStaticAtlasAreRejected()throws Exception {
        var doc=document();var id=ResourceLocation.parse(doc.get("id").getAsString());simulation(doc).remove("flipbook");
        assertFalse(VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors().isEmpty());
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").remove("particle_simulation");
        assertFalse(VdfDefinitionRegistry.parse(Map.of(id,doc.toString()),1).errors().isEmpty());
    }
    @Test void pauseAndParticleTailPreserveTheSameAnimationClock()throws Exception {
        var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/explosion_small.vdf.json");
        var e=effect(JsonParser.parseString(dev.vdfrunrender.TestScenes.read(path)).getAsJsonObject(),499);e.tick(.3);
        assertEquals("explosion",e.currentParticles.componentIds[0]);assertEquals(EffectStatus.COMPLETED,e.core().status());assertFalse(e.isFinished());
        var a=sample(e,0,e.currentParticles.effectTime);e.setPaused(true);e.tick(.5);
        var b=sample(e,0,e.currentParticles.effectTime);assertEquals(a.current,b.current);assertEquals(a.blend,b.blend);
        e.setPaused(false);e.tick(.3);var c=sample(e,0,e.currentParticles.effectTime);assertNotEquals(a.current,c.current);
        e.tick(5);assertTrue(e.isFinished());
    }
    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions=new ArrayList<>(),colors=new ArrayList<>(),uvs=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){positions.add(new float[]{x,y,z});return this;}
        public VertexConsumer setColor(float r,float g,float b,float a){colors.add(new float[]{r,g,b,a});return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return setColor(r/255F,g/255F,b/255F,a/255F);}
        public VertexConsumer setUv(float u,float v){uvs.add(new float[]{u,v});return this;}
        public VertexConsumer setUv1(int u,int v){return this;}public VertexConsumer setUv2(int u,int v){return this;}
        public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
