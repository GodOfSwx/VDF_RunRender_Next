package dev.vdfrunrender;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.render.BasicMeshes;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ScaleMotionTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static final List<String> SCENES=List.of("scale_sphere","scale_cube","scale_cylinder","scale_compare");
    private static VdfInstance instance(String name)throws Exception {
        var path=ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json");
        return new VdfInstance(VdfLoader.load(dev.vdfrunrender.TestScenes.read(path)),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
    }
    @Test void scenesGrowTogetherThenStretchEachLocalAxisWhileMoving()throws Exception {
        double[][] expected={{1,1,1},{2,2,2},{2,.4,.4},{.4,2,.4},{.4,.4,2}};
        double[][] motion={{0,0,0},{0,0,0},{.8,.6,1},{0,1.2,1.5},{-.8,.6,1}};
        for(String name:SCENES) {
            var effect=instance(name);int count=effect.current.count;
            assertEquals(name.equals("scale_compare")?3:1,count);
            double[] initialX=Arrays.copyOf(effect.current.x,count);
            for(int row=0;row<count;row++)assertEquals(.25,effect.current.scaleX[row],1e-12,name);
            for(int step=0;step<expected.length;step++) {
                effect.tick(2);
                for(int row=0;row<count;row++) {
                    assertArrayEquals(expected[step],new double[]{effect.current.scaleX[row],effect.current.scaleY[row],effect.current.scaleZ[row]},1e-10,name);
                    assertArrayEquals(motion[step],new double[]{effect.current.x[row]-initialX[row],effect.current.y[row],effect.current.z[row]},1e-10,name);
                }
            }
            effect.tick(2);assertTrue(effect.isFinished(),name);
        }
    }
    @Test void presentationKeepsScaleMotionAndRotationAtTheSameInterpolatedTime()throws Exception {
        for(String name:SCENES) {
            var effect=instance(name);int count=effect.current.count;double[] initialX=Arrays.copyOf(effect.current.x,count);
            effect.tick(5.95);effect.tick(.1);double clock=effect.core().effectTimeSeconds();
            for(int row=0;row<count;row++) {
                effect.interpolator.sampleInto(row,.5F,effect.sample);
                effect.core().refinePresentationControls(effect.previous,effect.current,row,effect.sample);
                effect.core().refinePresentationPath(effect.previous,effect.current,row,.5F,effect.sample);
                var sample=effect.sample;
                assertArrayEquals(new double[]{2,.4,.4},new double[]{sample.scaleX,sample.scaleY,sample.scaleZ},1e-9,name);
                assertArrayEquals(new double[]{.8,.6,1},new double[]{sample.x-initialX[row],sample.y,sample.z},1e-9,name);
                assertEquals(Math.PI/2,sample.rotationY,1e-9,name);
                double initialRotation=effect.current.ids[row].equals("cylinder")?-Math.PI/2:0;
                assertEquals(initialRotation+.15,sample.rotationX,1e-9,name);
            }
            assertEquals(clock,effect.core().effectTimeSeconds(),0);
        }
    }
    @Test void cylinderMeshHasClosedCapsCorrectDimensionsAndBothPivots() {
        int facets=24;var profile=List.of(new ScalarKey(0,1),new ScalarKey(1,1));
        for(var pivot:GeometryPivot.values()) {
            var geometry=new DirectionalHullGeometry(1,.5,facets,profile,pivot);
            float[] mesh=BasicMeshes.directionalHull(geometry);assertSame(mesh,BasicMeshes.directionalHull(geometry));
            assertEquals(3*facets*12,mesh.length);
            double[] min={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
            double[] max={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
            for(int i=0;i<mesh.length;i+=3)for(int axis=0;axis<3;axis++) {
                assertTrue(Float.isFinite(mesh[i+axis]));min[axis]=Math.min(min[axis],mesh[i+axis]);max[axis]=Math.max(max[axis],mesh[i+axis]);
            }
            double shift=pivot==GeometryPivot.CENTER?.5:0;
            assertArrayEquals(new double[]{-1,-1,-shift},min,1e-6);
            assertArrayEquals(new double[]{1,1,1-shift},max,1e-6);
            double volume=0;for(int quad=0;quad<mesh.length;quad+=12)volume+=tetrahedron(mesh,quad,quad+3,quad+6)+tetrahedron(mesh,quad,quad+6,quad+9);
            assertEquals(.5*facets*Math.sin(2*Math.PI/facets),volume,1e-6);
        }
    }
    @Test void profiledHullKeepsIntermediateRingsAndEndCaps() {
        var profile=List.of(new ScalarKey(0,1),new ScalarKey(.5,.25),new ScalarKey(1,.75));
        float[] mesh=BasicMeshes.directionalHull(new DirectionalHullGeometry(2,3,8,profile,GeometryPivot.CENTER));
        assertEquals(4*8*12,mesh.length);int middle=0;
        for(int i=0;i<mesh.length;i+=3)if(Math.abs(mesh[i+2])<1e-7) {
            assertEquals(.25,Math.hypot(mesh[i],mesh[i+1]),1e-6);middle++;
        }
        assertEquals(4*8,middle);
    }
    private static double tetrahedron(float[] v,int a,int b,int c) {
        return (v[a]*(v[b+1]*v[c+2]-v[b+2]*v[c+1])+v[a+1]*(v[b+2]*v[c]-v[b]*v[c+2])+v[a+2]*(v[b]*v[c+1]-v[b+1]*v[c]))/6d;
    }
}
