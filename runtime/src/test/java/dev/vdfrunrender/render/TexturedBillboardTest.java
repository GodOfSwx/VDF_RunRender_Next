package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.google.gson.*;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model.Blend;
import dev.vdfrunrender.runtime.VdfInstance;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TexturedBillboardTest {
    @Test void uvCornersStayUprightWhileTintRotationAndLargeCoordinatesReachVertices() {
        var vertices=new Recorded();double[] basis=new double[9];
        BasicRenderBackend.billboardBasis(new double[]{1,0,0,0,1,0,0,0,1},Math.PI/2,basis);
        var camera=new Vec3(1e9,80,-1e9);
        BasicRenderBackend.submitTexturedBillboard(vertices,basis,2,4,1e9+3,82,-1e9+1,.2F,.6F,1,.25F,camera,new Matrix4f());
        assertEquals(4,vertices.positions.size());
        float[][] expectedPositions={{5,1,1},{5,3,1},{1,3,1},{1,1,1}};
        float[][] expectedUvs={{0,1},{1,1},{1,0},{0,0}};
        for(int i=0;i<4;i++) {
            assertArrayEquals(expectedPositions[i],vertices.positions.get(i),1e-5F);
            assertArrayEquals(expectedUvs[i],vertices.uvs.get(i),0);
            assertArrayEquals(new float[]{.2F,.6F,1,.25F},vertices.colors.get(i),1e-6F);
        }
    }
    @Test void invisibleOrZeroSizedSpritesSubmitNoVertices() {
        var vertices=new Recorded();double[] basis={1,0,0,0,1,0,0,0,1};
        BasicRenderBackend.submitTexturedBillboard(vertices,basis,2,2,0,0,0,1,1,1,0,Vec3.ZERO,new Matrix4f());
        BasicRenderBackend.submitTexturedBillboard(vertices,basis,0,2,0,0,0,1,1,1,1,Vec3.ZERO,new Matrix4f());
        assertTrue(vertices.positions.isEmpty());
    }
    @Test void spriteSpinPreservesTheCameraFacingNormal() {
        double[] camera={0,0,-1,0,1,0,1,0,0},result=new double[9];
        BasicRenderBackend.billboardBasis(camera,Math.PI/2,result);
        assertArrayEquals(new double[]{0,1,0,0,0,1,1,0,0},result,1e-10);
        BasicRenderBackend.billboardBasis(camera,0,result);assertArrayEquals(camera,result,0);
    }
    @Test void particleAppearanceMultipliesMaterialTintAndAlphaExactlyOnce()throws Exception {
        var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/texture_sparks.vdf.json");
        var doc=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        doc.getAsJsonArray("materials").get(0).getAsJsonObject().add("color",JsonParser.parseString("[0.2,0.5,0.8,0.4]"));
        var sim=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        sim.add("color_over_life",JsonParser.parseString("[0.5,0.7,0.9,0.8]"));
        var effect=new VdfInstance(VdfLoader.load(doc.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);effect.tick(.5);
        var frame=new ParticleMaterialFrames(effect);frame.sample(effect,1,Blend.ADDITIVE.ordinal());
        assertArrayEquals(new float[]{.2F,.5F,.8F,.4F},frame.tint("sprite_emitter"),1e-6F);
        assertEquals(.5F,effect.currentParticles.colorR[0],1e-6F);assertEquals(.8F,effect.currentParticles.colorA[0],1e-6F);
    }
    @Test void particleTintUsesTheCoreColorAndOpacityDrivers()throws Exception {
        var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/texture_sparks.vdf.json");
        var doc=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var drivers=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("drivers");
        drivers.add(JsonParser.parseString("""
            {"property":"material.color","keys":[{"time":0,"value":[0.25,0.75,0.5]}]}
            """));
        drivers.add(JsonParser.parseString("""
            {"property":"material.opacity","keys":[{"time":0,"value":0.6}]}
            """));
        var effect=new VdfInstance(VdfLoader.load(doc.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);effect.tick(.05);
        var frame=new ParticleMaterialFrames(effect);frame.sample(effect,1,Blend.ADDITIVE.ordinal());
        assertArrayEquals(new float[]{.25F,.75F,.5F,.6F},frame.tint("sprite_emitter"),1e-6F);
    }
    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions=new ArrayList<>(),colors=new ArrayList<>(),uvs=new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z){positions.add(new float[]{x,y,z});return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){colors.add(new float[]{r,g,b,a});return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return setColor(r/255F,g/255F,b/255F,a/255F);}
        @Override public VertexConsumer setUv(float u,float v){uvs.add(new float[]{u,v});return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
