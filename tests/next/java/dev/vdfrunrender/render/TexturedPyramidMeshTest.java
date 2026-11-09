package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TexturedPyramidMeshTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};

    @Test void mapsAllFiveFacesToOneContinuousPlanarProjectionWithHalfTexelInset() {
        var out = render(sample(2, 3), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        assertEquals(20, out.positions.size());
        for (int vertex = 0; vertex < out.positions.size(); vertex++) {
            float[] p = out.positions.get(vertex), uv = out.uvs.get(vertex);
            assertEquals(.0625f + (.5f + p[0] / 2) * .875f, uv[0], 1e-6f);
            assertEquals(.125f + (.5f - p[2] / 2) * .75f, uv[1], 1e-6f);
        }
        assertUv(out, 0, .0625f, .875f); // base (-.5,-.5)
        assertUv(out, 4, .0625f, .125f); // shared side/base corner
        assertUv(out, 6, .5f, .5f);
        assertUv(out, 7, .5f, .5f); // repeated apex
        for (int[] light : out.lights) assertArrayEquals(new int[]{240,240}, light);
    }

    @Test void dimensionsAndReflectedWindingFollowSignedScaleAndBasis() {
        var sample = sample(2, 3);
        sample.scaleX = -2; sample.scaleY = 3; sample.scaleZ = 4;
        var out = render(sample, IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        assertPosition(out, 0, 2, -4.5f, -4);
        assertPosition(out, 1, 2, -4.5f, 4);
        assertBaseWinding(out);
        var mirrored = render(sample(2, 3), new double[]{1,0,0,0,1,0,0,0,-1}, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        assertBaseWinding(mirrored);
    }

    @Test void cameraRelativeDoubleCoordinatesUseBasisThenViewExactlyOnce() {
        var sample = sample(2, 1);
        sample.x = 30_000_004; sample.y = 70; sample.z = -30_000_006;
        double[] rotatedY = {0,0,1, 0,1,0, -1,0,0};
        var out = render(sample, rotatedY, new Vec3(30_000_000,64,-30_000_000), new Matrix4f().translation(3,4,5), 8,4,false);
        // Base corner (-1,-.5,-1) rotates to (1,-.5,-1); relative origin + view => (8,9.5,-2).
        assertPosition(out, 0, 8, 9.5f, -2);
    }

    @Test void topologyAndWireKeepFiveQuadsAndRepeatedApexEdges() {
        var fill = render(sample(1,1), IDENTITY, Vec3.ZERO, new Matrix4f(), 8,4,false);
        var wire = render(sample(1,1), IDENTITY, Vec3.ZERO, new Matrix4f(), 8,4,true);
        assertEquals(20, fill.positions.size());
        assertEquals(40, wire.positions.size());
        assertEquals(0, wire.uvCalls); assertEquals(0, wire.uv2Calls);
        for (int quad=0; quad<5; quad++) for (int edge=0; edge<4; edge++) {
            assertArrayEquals(fill.positions.get(quad*4+edge), wire.positions.get(quad*8+edge*2), 0);
            assertArrayEquals(fill.positions.get(quad*4+(edge+1)%4), wire.positions.get(quad*8+edge*2+1), 0);
        }
        assertArrayEquals(wire.positions.get(12), wire.positions.get(13), 0,
                "apex edge repetition preserves wire planner count");
    }

    @Test void opacityAndZeroScaleCullExactlyLikeOtherTexturedSolids() {
        var invisible=sample(1,1);invisible.opacity=0;
        assertTrue(render(invisible,IDENTITY,Vec3.ZERO,new Matrix4f(),8,4,false).positions.isEmpty());
        var collapsed=sample(1,1);collapsed.scaleY=0;
        assertTrue(render(collapsed,IDENTITY,Vec3.ZERO,new Matrix4f(),8,4,true).positions.isEmpty());
    }

    @Test void warmedSubmissionDoesNotAllocateInTheHelperOrItsConsumer() {
        var bean=ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory=(com.sun.management.ThreadMXBean)bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if(!memory.isThreadAllocatedMemoryEnabled())memory.setThreadAllocatedMemoryEnabled(true);
        var sample=sample(.5,2);double[] matrix=IDENTITY;var counter=new Counter();var view=new Matrix4f();long thread=Thread.currentThread().threadId();
        for(boolean wire:new boolean[]{false,true}){
            for(int i=0;i<20_000;i++)TexturedPyramidMesh.submit(counter,sample,matrix,Vec3.ZERO,view,64,32,wire);
            long beforeVertices=counter.vertices,before=memory.getThreadAllocatedBytes(thread);
            for(int i=0;i<1_000;i++)TexturedPyramidMesh.submit(counter,sample,matrix,Vec3.ZERO,view,64,32,wire);
            assertEquals(1_000L*(wire?40:20),counter.vertices-beforeVertices);
            assertEquals(0,memory.getThreadAllocatedBytes(thread)-before);
        }
    }

    private static Recorded render(CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view, int width, int height, boolean wire) {
        var out = new Recorded(); TexturedPyramidMesh.submit(out, sample, matrix, camera, view, width, height, wire); return out;
    }
    private static CoreFrameInterpolator.ComponentSample sample(double base, double height) {
        var s = new CoreFrameInterpolator.ComponentSample(); s.geomParam0=base; s.geomParam1=height;
        s.scaleX=s.scaleY=s.scaleZ=s.opacity=1; s.colorR=s.colorG=s.colorB=1; return s;
    }
    private static void assertPosition(Recorded out,int i,float x,float y,float z){assertArrayEquals(new float[]{x,y,z},out.positions.get(i),1e-5f);}
    private static void assertUv(Recorded out,int i,float u,float v){assertArrayEquals(new float[]{u,v},out.uvs.get(i),1e-6f);}
    private static void assertBaseWinding(Recorded out) {
        float[] a=out.positions.get(0),b=out.positions.get(1),c=out.positions.get(2);
        float ny=(b[2]-a[2])*(c[0]-a[0])-(b[0]-a[0])*(c[2]-a[2]);
        assertTrue(ny < 0, "base winding remains outward (-Y) after submitted signed transform");
    }
    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions=new ArrayList<>(),uvs=new ArrayList<>(); final List<int[]> lights=new ArrayList<>(); int uvCalls,uv2Calls;
        @Override public VertexConsumer addVertex(float x,float y,float z){positions.add(new float[]{x,y,z});return this;}
        @Override public VertexConsumer addVertex(Matrix4f m,float x,float y,float z){var v=m.transformPosition(x,y,z,new org.joml.Vector3f());return addVertex(v.x,v.y,v.z);}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){uvCalls++;uvs.add(new float[]{u,v});return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){uv2Calls++;lights.add(new int[]{u,v});return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
    private static final class Counter implements VertexConsumer {
        long vertices;
        @Override public VertexConsumer addVertex(float x,float y,float z){vertices++;return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
