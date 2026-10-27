package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.render.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PhaseTransparencyTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static String text(String name)throws Exception {
        return dev.vdfrunrender.TestScenes.read(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
    }
    private static VdfInstance instance(String name)throws Exception{return from(text(name));}
    private static VdfInstance from(String json){return new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);}
    private static int row(VdfInstance e,String id) {
        for(int i=0;i<e.current.count;i++)if(e.current.ids[i].equals(id))return i;
        throw new AssertionError("Missing active component: "+id);
    }
    private static Set<String> visible(VdfInstance e,float fraction) {
        var ids=new HashSet<String>();for(var c:e.interpolatedComponents(fraction))if(c.opacity()>0)ids.add(c.id());return ids;
    }
    @Test void phaseShapesSwitchAtTheBoundaryWithoutBlendingOldGeometry()throws Exception {
        var e=instance("phase_shapes");e.tick(1.975);
        assertEquals("sphere",e.current.phaseId);assertEquals(Set.of("sphere"),visible(e,.5F));
        e.tick(.05);assertEquals("cube",e.current.phaseId);assertEquals(.025,e.current.phaseTime,1e-10);
        assertNotEquals(e.previous.phaseVisit,e.current.phaseVisit);
        assertInstanceOf(CubeGeometry.class,e.definition().geometries().get("cube").spec());
        for(float alpha:new float[]{0,.5F,1}) {
            assertEquals(Set.of("cube"),visible(e,alpha));int r=row(e,"cube");
            e.interpolator.sampleInto(r,alpha,e.sample);assertEquals(-1,e.sample.previousRow);assertEquals(1,e.sample.opacity,1e-12);
        }
        e.tick(1.975);assertEquals("cylinder",e.current.phaseId);assertEquals(2,e.current.transitionCount);
        assertEquals(Set.of("cylinder"),visible(e,.5F));e.tick(2);assertTrue(e.isFinished());
    }
    @Test void movingPhasesCarryTerminalPositionAndUseTheRemainingTickTime()throws Exception {
        var e=instance("phase_handoff");e.tick(1.95);e.tick(.1);
        assertEquals("cube",e.current.phaseId);assertEquals(.05,e.current.phaseTime,1e-10);
        assertArrayEquals(new double[]{2,1,0},new double[]{e.current.anchorX,e.current.anchorY,e.current.anchorZ},1e-10);
        int r=row(e,"cube");assertArrayEquals(new double[]{1.95,1,.05},new double[]{e.current.x[r],e.current.y[r],e.current.z[r]},1e-9);
        e.tick(1.95);assertEquals("cylinder",e.current.phaseId);
        assertArrayEquals(new double[]{0,1,2},new double[]{e.current.anchorX,e.current.anchorY,e.current.anchorZ},1e-9);
        assertEquals(Vec3.ZERO,e.placementOrigin());e.tick(2);assertTrue(e.isFinished());
    }
    @Test void phaseHandoffRespectsPlacementRotationAndLargeWorldCoordinates()throws Exception {
        var origin=new Vec3(1e9,80,-1e9);
        for(var direction:List.of(new Vec3(0,0,1),new Vec3(1,0,0))) {
            var e=new VdfInstance(VdfLoader.load(text("phase_handoff")),origin,direction,Map.of(),499);
            e.tick(2);int r=row(e,"cube");
            double dx=direction.z==1?2:0,dz=direction.z==1?0:-2;
            assertArrayEquals(new double[]{origin.x+dx,81,origin.z+dz},new double[]{e.current.x[r],e.current.y[r],e.current.z[r]},1e-6);
            e.tick(2);r=row(e,"cylinder");dx=direction.z==1?0:2;dz=direction.z==1?2:0;
            assertArrayEquals(new double[]{origin.x+dx,81,origin.z+dz},new double[]{e.current.x[r],e.current.y[r],e.current.z[r]},1e-6);
            assertEquals(origin,e.placementOrigin());
        }
    }
    @Test void timedPhasesInterruptLongComponentsAndSnapScaleAndPosition()throws Exception {
        var e=instance("phase_timer_snap");e.tick(.725);assertEquals("sphere",e.current.phaseId);e.tick(.05);
        assertEquals("cube",e.current.phaseId);assertEquals(.025,e.current.phaseTime,1e-10);
        for(float alpha:new float[]{0,.25F,.75F,1}) {
            assertEquals(Set.of("cube"),visible(e,alpha));int r=row(e,"cube");e.interpolator.sampleInto(r,alpha,e.sample);
            assertArrayEquals(new double[]{1.7,.3,.7},new double[]{e.sample.scaleX,e.sample.scaleY,e.sample.scaleZ},1e-10);
            assertEquals(1.5,e.sample.x,1e-10);assertEquals(1,e.sample.opacity,1e-12);
        }
        e.tick(.725);assertEquals("cylinder",e.current.phaseId);e.tick(2);assertTrue(e.isFinished());
    }
    @Test void opaqueObjectsStayInsideTheTranslucentShellThroughoutTheMotion()throws Exception {
        var e=instance("sphere_translucent");
        for(int step=0;step<24;step++) {
            int shell=row(e,"shell");assertEquals(.25,e.current.opacity[shell],1e-12);
            assertEquals(Blend.ALPHA,e.definition().materials().get("shell").spec().blend());
            for(String id:List.of("cube","sphere")) {
                int r=row(e,id);double bound=id.equals("cube")?Math.sqrt(3)*.175:.18;
                double distance=Math.sqrt(e.current.x[r]*e.current.x[r]+e.current.y[r]*e.current.y[r]+e.current.z[r]*e.current.z[r]);
                assertTrue(distance+bound<e.current.geomParam0[shell]);
                assertEquals(Blend.OPAQUE,e.definition().materials().get(id).spec().blend());assertEquals(1,e.current.opacity[r],1e-12);
            }
            e.tick(.5);
        }
        assertTrue(e.isFinished());
    }
    @Test void changingTheInnerShapeKeepsTheTranslucentShellPresent()throws Exception {
        var e=instance("phase_shell_swap");
        for(String shape:List.of("sphere","cube","cylinder")) {
            assertEquals(shape,e.current.phaseId);
            assertEquals(Set.of("shell",shape),visible(e,.5F));assertEquals(.25,e.current.opacity[row(e,"shell")],1e-12);
            e.tick(2);
        }
        assertTrue(e.isFinished());
    }
    @Test void geometryVertexSubmissionUsesMaterialOpacityExactlyOnce()throws Exception {
        var e=instance("sphere_translucent");var alphas=renderShell(e);
        assertFalse(alphas.isEmpty());for(float alpha:alphas)assertEquals(.25F,alpha,1e-6);
    }
    @Test void rendererHonorsOpacityDriverOverrideWithoutMultiplyingTheBaseAlpha()throws Exception {
        var doc=JsonParser.parseString(text("sphere_translucent")).getAsJsonObject();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("drivers").add(JsonParser.parseString("""
            {"property":"material.opacity","clock":"ELEMENT_AGE","keys":[{"time":0,"value":0.6},{"time":12,"value":0.6}]}
            """));
        var e=from(doc.toString());e.tick(.05);var alphas=renderShell(e);
        assertFalse(alphas.isEmpty());for(float alpha:alphas)assertEquals(.6F,alpha,1e-6);
    }
    /** Exercise the same Core -> geometry vertex submission used by the live renderer, without GL. */
    private static List<Float> renderShell(VdfInstance effect) {
        int r=row(effect,"shell");effect.interpolator.sampleInto(r,.5F,effect.sample);
        effect.core().refinePresentationControls(effect.previous,effect.current,r,effect.sample);
        effect.core().refinePresentationPath(effect.previous,effect.current,r,.5F,effect.sample);
        var geometry=(SphereGeometry)effect.definition().geometries().get("shell").spec();
        var sample=effect.sample;double[] matrix=new double[9];TransformAssembler.into(sample,effect.pose.basis,true,matrix);
        var alphas=new ArrayList<Float>();
        BasicRenderBackend.submitGeometry(new RecordingVertices(alphas),BasicMeshes.sphere(geometry.facets()),matrix,
            sample.scaleX*sample.geomParam0,sample.scaleY*sample.geomParam0,sample.scaleZ*sample.geomParam0,sample,Vec3.ZERO,new Matrix4f(),false);
        return alphas;
    }
    private static final class RecordingVertices implements VertexConsumer {
        final List<Float> alphas;RecordingVertices(List<Float> alphas){this.alphas=alphas;}
        @Override public VertexConsumer addVertex(float x,float y,float z){assertTrue(Float.isFinite(x)&&Float.isFinite(y)&&Float.isFinite(z));return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){alphas.add(a);return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){alphas.add(a/255F);return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
