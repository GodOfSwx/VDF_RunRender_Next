package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.PointBeam;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PointBeamGeometryTest {
    @Test void bothQuadEndCentersStayOnTheWorldEndpointsFromEveryCamera() {
        var a=new Vec3(1e9,80,-1e9);
        for(var delta:List.of(new Vec3(4,.8,2),new Vec3(0,4,0),new Vec3(-4,0,0),new Vec3(0,-3,0))) {
            var b=a.add(delta);var f=frame(a,b);
            for(var eye:List.of(a.add(0,1,4),a.add(5,1,-2),a.subtract(delta.scale(2)))) {
                double[] basis=new double[9];assertTrue(BeamBillboard.pointBasis(f,eye.x,eye.y,eye.z,basis));
                for(int axis=0;axis<3;axis++)assertEquals(delta.get(axis==0?net.minecraft.core.Direction.Axis.X:axis==1?net.minecraft.core.Direction.Axis.Y:net.minecraft.core.Direction.Axis.Z)/delta.length(),basis[3+axis],1e-7);
                var out=new Recorded();BasicRenderBackend.submitTexturedBillboard(out,basis,.46,f.length,f.cx,f.cy,f.cz,1,1,1,1,eye,new Matrix4f());
                assertEquals(4,out.points.size());
                for(int axis=0;axis<3;axis++) {
                    double camera=axis==0?eye.x:axis==1?eye.y:eye.z,source=axis==0?a.x:axis==1?a.y:a.z,target=axis==0?b.x:axis==1?b.y:b.z;
                    assertEquals(source-camera,(out.points.get(0)[axis]+out.points.get(1)[axis])*.5,5e-7);
                    assertEquals(target-camera,(out.points.get(2)[axis]+out.points.get(3)[axis])*.5,5e-7);
                }
                double dot=basis[0]*basis[3]+basis[1]*basis[4]+basis[2]*basis[5];assertEquals(0,dot,1e-10);
            }
        }
    }
    @Test void collapsedEndpointFrameCannotLeaveNaNsOrOldGeometryBasis() {
        var f=frame(Vec3.ZERO,Vec3.ZERO);f.visible=false;double[] basis={1,2,3,4,5,6,7,8,9};
        assertFalse(BeamBillboard.pointBasis(f,0,0,0,basis));assertArrayEquals(new double[9],basis,0);
    }
    private static PointBeam.Frame frame(Vec3 a,Vec3 b){var f=new PointBeam.Frame();f.sx=a.x;f.sy=a.y;f.sz=a.z;f.tx=b.x;f.ty=b.y;f.tz=b.z;f.cx=a.x+(b.x-a.x)*.5;f.cy=a.y+(b.y-a.y)*.5;f.cz=a.z+(b.z-a.z)*.5;f.length=b.distanceTo(a);f.visible=f.length>1e-7;return f;}
    private static final class Recorded implements VertexConsumer {
        final List<float[]> points=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){points.add(new float[]{x,y,z});return this;}public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return this;}public VertexConsumer setUv(float u,float v){return this;}
        public VertexConsumer setUv1(int u,int v){return this;}public VertexConsumer setUv2(int u,int v){return this;}public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
