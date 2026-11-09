package dev.vdfrunrender.render;

import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TexturedPyramidPipelineTest {
    @Test void managerQualityAndFillWireSubmissionReserveTheSamePyramidTopology() {
        int saved=VdfMeshDebugOverlay.getGlobalMode(); var manager=new VdfRuntimeManager(4,8192);
        try {
            var json=document();
            var driver=JsonParser.parseString("""
                    [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR","keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]}]
                    """);
            json.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers",driver);
            var effect=manager.playDefinition(VdfLoader.load(json.toString()),new Vec3(0,0,-8),new Vec3(0,0,1),Map.of(),499); manager.tick(.05);
            var quality=new RenderQuality();
            for(boolean wire:new boolean[]{false,true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire?VdfMeshDebugOverlay.WIREFRAME:VdfMeshDebugOverlay.OFF);
                quality.prepare(manager.active(),Vec3.ZERO,1,null,0,1);
                effect.sampleComponent(0,1); var out=new Counter();
                TexturedPyramidMesh.submit(out,effect.sample,matrix(effect),Vec3.ZERO,new Matrix4f(),64,32,wire);
                assertEquals(wire?40:20,out.vertices);
                assertEquals(quality.stats().reservedVertices(),out.vertices);
                assertEquals(wire?0:20,out.uvs);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved);manager.stopAll(); }
    }

    @Test void budgetPressureAdmitsWholePyramidsAndMatchesQualityPlanForBothModes() {
        int saved=VdfMeshDebugOverlay.getGlobalMode(); var json=document();
        var template=json.getAsJsonArray("components").get(0).getAsJsonObject(); var components=new com.google.gson.JsonArray();var ids=new com.google.gson.JsonArray();
        for(int i=0;i<240;i++){var c=template.deepCopy();c.addProperty("id","pyramid_"+i);components.add(c);ids.add("pyramid_"+i);}
        json.add("components",components);json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",ids);
        var manager=new VdfRuntimeManager(4,8192);
        try {
            var effect=manager.playDefinition(VdfLoader.load(json.toString()),new Vec3(0,0,-8),new Vec3(0,0,1),Map.of(),499);manager.tick(.05);
            for(boolean wire:new boolean[]{false,true}){
                VdfMeshDebugOverlay.setGlobalMode(wire?VdfMeshDebugOverlay.WIREFRAME:VdfMeshDebugOverlay.OFF);
                var quality=new RenderQuality();quality.budgets(4096,4096);quality.prepare(manager.active(),Vec3.ZERO,1,null,0,1);
                long authoredCost=240L*(wire?40:20);
                assertTrue(authoredCost>4096,"fixture's authored topology must exceed the per-pass budget");
                assertTrue(quality.stats().droppedCommands()>0);var count=new Counter();
                for(int row=0;row<effect.current.count;row++)if(quality.component(effect,row)){effect.sampleComponent(row,1);TexturedPyramidMesh.submit(count,effect.sample,matrix(effect),Vec3.ZERO,new Matrix4f(),64,32,wire);}
                long costPerCommand=wire?40:20;
                long expectedCost=Math.min(240,4096/costPerCommand)*costPerCommand;
                assertTrue(count.vertices>0&&count.vertices<=4096);
                assertEquals(expectedCost,quality.stats().reservedVertices());
                assertEquals(quality.stats().reservedVertices(),count.vertices);
            }
        } finally {VdfMeshDebugOverlay.setGlobalMode(saved);manager.stopAll();}
    }

    @Test void runtimeBaseAndHeightParametersDriveSubmittedBounds() {
        var json=document();
        json.add("parameters",JsonParser.parseString("""
                {"base":{"default":0.5,"min":0,"max":4,"mutability":"RUNTIME"},
                 "height":{"default":2,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        var geometry=json.getAsJsonArray("geometries").get(0).getAsJsonObject();
        geometry.add("base_size",JsonParser.parseString("{\"parameter\":\"base\"}"));
        geometry.add("height",JsonParser.parseString("{\"parameter\":\"height\"}"));
        var manager=new VdfRuntimeManager(4,8192);
        try {
            var effect=manager.playDefinition(VdfLoader.load(json.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            manager.tick(.05);effect.updateParameters(Map.of("base",.75,"height",6d));effect.sampleComponent(0,1);
            var bounds=new RenderBounds();bounds.sample(effect,1);
            var positions=new Positions();
            TexturedPyramidMesh.submit(positions,effect.sample,matrix(effect),Vec3.ZERO,new Matrix4f(),64,32,false);
            assertEquals(.375,positions.maxX,1e-6);assertEquals(-.375,positions.minX,1e-6);
            assertEquals(3,positions.maxY,1e-6);assertEquals(-3,positions.minY,1e-6);
            assertEquals(.375,positions.maxZ,1e-6);assertEquals(-.375,positions.minZ,1e-6);
            assertFalse(bounds.isEmpty());assertFalse(bounds.isUnknown());
            for(float[] p:positions.points){assertTrue(p[0]>=bounds.minX()-1e-5&&p[0]<=bounds.maxX()+1e-5);assertTrue(p[1]>=bounds.minY()-1e-5&&p[1]<=bounds.maxY()+1e-5);assertTrue(p[2]>=bounds.minZ()-1e-5&&p[2]<=bounds.maxZ()+1e-5);}
        } finally {manager.stopAll();}
    }

    @Test void rotatedNonuniformPyramidAtLargeOriginMatchesCameraRelativeSubmissionToWorldBounds() {
        var json=document();
        json.add("parameters",JsonParser.parseString("""
                {"base":{"default":0.5,"min":0,"max":4,"mutability":"RUNTIME"},
                 "height":{"default":2,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        var geometry=json.getAsJsonArray("geometries").get(0).getAsJsonObject();
        geometry.add("base_size",JsonParser.parseString("{\"parameter\":\"base\"}"));
        geometry.add("height",JsonParser.parseString("{\"parameter\":\"height\"}"));
        var component=json.getAsJsonArray("components").get(0).getAsJsonObject();
        component.add("orientation_frame",JsonParser.parseString("{\"space\":\"LOCAL\"}"));
        component.add("drivers",JsonParser.parseString("""
                [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                  "keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]}]
                """));
        var origin=new Vec3(30_000_000.25,64,30_000_000.5);
        var camera=new Vec3(30_000_000,63,30_000_000);
        var manager=new VdfRuntimeManager(4,8192);
        try {
            var effect=manager.playDefinition(VdfLoader.load(json.toString()),origin,new Vec3(0,0,1),Map.of(),499);
            manager.tick(.05);
            effect.updateParameters(Map.of("base",.75,"height",6d));
            System.arraycopy(new double[]{0,0,1,0,1,0,-1,0,0},0,effect.pose.basis,0,9);
            effect.sampleComponent(0,1);

            var bounds=new RenderBounds();
            bounds.sample(effect,1);
            var positions=new Positions();
            TexturedPyramidMesh.submit(positions,effect.sample,matrix(effect),camera,new Matrix4f(),64,32,false);

            assertEquals(.25-.1875,positions.minX,1e-6);assertEquals(.25+.1875,positions.maxX,1e-6);
            assertEquals(1-9,positions.minY,1e-6);assertEquals(1+9,positions.maxY,1e-6);
            assertEquals(.5-.75,positions.minZ,1e-6);assertEquals(.5+.75,positions.maxZ,1e-6);
            assertFalse(bounds.isEmpty());assertFalse(bounds.isUnknown());
            for(float[] p:positions.points){
                double x=p[0]+camera.x,y=p[1]+camera.y,z=p[2]+camera.z;
                assertTrue(x>=bounds.minX()-1e-5&&x<=bounds.maxX()+1e-5);
                assertTrue(y>=bounds.minY()-1e-5&&y<=bounds.maxY()+1e-5);
                assertTrue(z>=bounds.minZ()-1e-5&&z<=bounds.maxZ()+1e-5);
            }
        } finally {manager.stopAll();}
    }

    private static JsonObject document(){return com.google.gson.JsonParser.parseString(FlightDocuments.bundled(ResourceLocation.parse("vdfrunrender:vdf/test/pyramid_texture.vdf.json"))).getAsJsonObject();}
    private static double[] matrix(VdfInstance effect){var c=effect.definition().components().get(effect.current.ids[0]);double[] m=new double[9];TransformAssembler.into(effect.sample,effect.pose.basis,effect.core().orientationSpace(c)!=Model.Space.WORLD,m);effect.transformAttachmentBasis(m,1);return m;}
    private static final class Counter implements VertexConsumer {long vertices;int uvs;@Override public VertexConsumer addVertex(float x,float y,float z){vertices++;return this;}@Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}@Override public VertexConsumer setUv(float u,float v){uvs++;return this;}@Override public VertexConsumer setUv1(int u,int v){return this;}@Override public VertexConsumer setUv2(int u,int v){return this;}@Override public VertexConsumer setNormal(float x,float y,float z){return this;}}
    private static final class Positions implements VertexConsumer {
        final ArrayList<float[]> points=new ArrayList<>();double minX=Double.POSITIVE_INFINITY,minY=minX,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxY=maxX,maxZ=maxX;
        @Override public VertexConsumer addVertex(float x,float y,float z){points.add(new float[]{x,y,z});minX=Math.min(minX,x);minY=Math.min(minY,y);minZ=Math.min(minZ,z);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);maxZ=Math.max(maxZ,z);return this;}
        @Override public VertexConsumer addVertex(Matrix4f matrix,float x,float y,float z){var p=matrix.transformPosition(x,y,z,new org.joml.Vector3f());return addVertex(p.x,p.y,p.z);}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
