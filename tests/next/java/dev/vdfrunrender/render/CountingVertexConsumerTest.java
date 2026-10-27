package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CountingVertexConsumerTest {
    private static class Recorded implements VertexConsumer {
        final List<String> calls=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){calls.add("p"+x+","+y+","+z);return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){calls.add("c"+r+","+g+","+b+","+a);return this;}
        public VertexConsumer setUv(float u,float v){calls.add("u"+u+","+v);return this;}
        public VertexConsumer setUv1(int u,int v){calls.add("o"+u+","+v);return this;}
        public VertexConsumer setUv2(int u,int v){calls.add("l"+u+","+v);return this;}
        public VertexConsumer setNormal(float x,float y,float z){calls.add("n"+x+","+y+","+z);return this;}
    }
    private static void attributes(VertexConsumer out){out.addVertex(new Matrix4f().rotationY(.6F),1,2,3).setColor(.2F,.4F,.8F,.5F).setUv(.1F,.2F).setUv1(12,34).setUv2(240,240).setNormal(0,1,0);}
    @Test void preservesEveryAttributeAndCountAcrossReusedBuffers(){
        var a=new Recorded();var b=new Recorded();var counted=new CountingVertexConsumer();attributes(a);attributes(counted.bind(b));assertEquals(a.calls,b.calls);assertEquals(1,counted.vertices());
        var c=new Recorded();attributes(counted.bind(c));assertEquals(2,counted.vertices());assertEquals(a.calls,c.calls);counted.reset();assertEquals(0,counted.vertices());
    }
    @Test void countsFullBulkVerticesOnceAndZeroAlphaSubmissionsNotAtAll(){
        var counted=new CountingVertexConsumer();counted.bind(new Recorded());counted.addVertex(1,2,3,0x88ffccaa,.2F,.8F,0,0,0,1,0);assertEquals(1,counted.vertices());
        double[] basis={1,0,0,0,1,0,0,0,1};
        BasicRenderBackend.submitTexturedBillboard(counted,basis,1,1,0,0,0,1,1,1,0,Vec3.ZERO,new Matrix4f());assertEquals(1,counted.vertices());
        BasicRenderBackend.submitTexturedBillboard(counted,basis,1,1,0,0,0,1,1,1,1,Vec3.ZERO,new Matrix4f());assertEquals(5,counted.vertices());
    }
    @Test void deformedFlameAndWireUseActualVerticesWithoutChangingGeometry(){
        var direct=new Recorded();var wrapped=new Recorded();var counter=new CountingVertexConsumer();double[] basis={1,0,0,0,1,0,0,0,1};
        for(boolean wire:new boolean[]{false,true}){
            direct.calls.clear();wrapped.calls.clear();counter.reset();counter.bind(wrapped);
            new FlameBillboard().submit(direct,basis,1,2,3,4,5,1,.3F,.1F,.8F,Vec3.ZERO,new Matrix4f(),1.25,.2,wire);
            new FlameBillboard().submit(counter,basis,1,2,3,4,5,1,.3F,.1F,.8F,Vec3.ZERO,new Matrix4f(),1.25,.2,wire);
            assertEquals(direct.calls,wrapped.calls);assertEquals(FlameBillboard.COLUMNS*FlameBillboard.ROWS*4*(wire?2:1),counter.vertices());
        }
    }
}
