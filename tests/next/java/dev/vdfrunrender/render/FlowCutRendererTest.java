package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FlowCutRendererTest {
    private static final int RINGS=8, SECTORS=32;
    private static final class Recorded implements VertexConsumer {
        final List<float[]> vertices=new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z){vertices.add(new float[]{x,y,z,0});return this;}
        @Override public VertexConsumer addVertex(Matrix4f m,float x,float y,float z){return addVertex(x,y,z);}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){vertices.getLast()[3]=a;return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return setColor(r/255f,g/255f,b/255f,a/255f);}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
    private static final class Counted implements VertexConsumer {
        long vertices;
        @Override public VertexConsumer addVertex(float x,float y,float z){vertices++;return this;}
        @Override public VertexConsumer addVertex(Matrix4f m,float x,float y,float z){vertices++;return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
    private static AerodynamicSnapshot pulse(){
        var s=new AerodynamicSnapshot();s.active=true;s.stylePresetOrdinal=4;s.baseRadius=1;
        s.activePulseCount=1;s.pulseDirZ[0]=1;s.pulseBaseRadius[0]=1;
        s.pulseAge[0]=.1f;s.pulseMaxLifetime[0]=.5f;s.pulseMach[0]=2;
        s.pulseShockRegime[0]=(byte)ShockRegime.DETACHED_BOW.ordinal();
        return s;
    }
    private static Recorded render(AerodynamicSnapshot s,boolean head,boolean sheath,boolean pulses,boolean mask,boolean wire){
        return render(s,head,sheath,pulses,mask,wire,RINGS);
    }
    private static Recorded render(AerodynamicSnapshot s,boolean head,boolean sheath,boolean pulses,boolean mask,boolean wire,int rings){
        var renderer=new AerodynamicVfxRenderer();renderer.setApplyAngularMasking(mask);
        var out=new Recorded();renderer.renderSnapshot(s,out,Vec3.ZERO,0,0,1,new Matrix4f(),1,wire,
                Double.NaN,Double.NaN,Double.NaN,head,sheath,pulses,SECTORS,rings,8,SECTORS,rings);
        return out;
    }
    private static double radial(Recorded r){return r.vertices.stream().mapToDouble(v->Math.hypot(v[0],v[1])).max().orElseThrow();}
    private static double depth(Recorded r){return -r.vertices.stream().mapToDouble(v->v[2]).min().orElseThrow();}

    @Test void flowCutNeverDrawsContinuousSheath(){
        var s=pulse();s.activePulseCount=0;
        s.sheathPolyline.addPoint(0,0,0,1,0,0,1,0);
        s.sheathPolyline.addPoint(0,0,-8,0,0,0,1,8);s.sheathPolyline.finalizePolyline();
        assertTrue(render(s,false,true,false,false,false).vertices.isEmpty(),"Opt-in flow cut has no tube, even when sheath is admitted");
        var bounds=new RenderBounds();bounds.accumulateAerodynamicSnapshot(s,1f);
        assertTrue(bounds.isEmpty(),"Invisible sheath must not inflate flow-cut bounds");
        s.stylePresetOrdinal=0;
        assertFalse(render(s,false,true,false,false,false).vertices.isEmpty(),"Legacy sheath remains available");
    }
    @Test void pulseHasShallowCapAndSoftAngularAlphaRatherThanMissingFaces(){
        var s=pulse();var plain=render(s,false,false,true,false,false);
        double expectedRadius=1.2+.85*(1-Math.exp(-1));
        assertEquals(expectedRadius,radial(plain),1e-5);
        assertEquals(.5665,depth(plain),1e-5);
        assertEquals(SECTORS*(1+2*(RINGS-1))*3,plain.vertices.size());
        var masked=render(s,false,false,true,true,false);
        assertEquals(plain.vertices.size(),masked.vertices.size(),"Soft gaps retain topology");
        boolean partial=false,zero=false;
        for(int i=0;i<plain.vertices.size();i++){
            float a=plain.vertices.get(i)[3],b=masked.vertices.get(i)[3];
            if(a>.001f&&b>0&&b<a*.99f)partial=true;
            if(a>.001f&&b==0)zero=true;
        }
        assertTrue(partial,"Gap edges have fractional alpha");assertTrue(zero,"Gaps still clear completely");
        assertEquals(plain.vertices.size()*2,render(s,false,false,true,false,true).vertices.size());
    }
    @Test void pulseUsesFrozenBirthSizeAndIndependentVisualAxes(){
        var s=pulse();var base=render(s,false,false,true,false,false);
        s.baseRadius=50;s.mach=8;
        var still=render(s,false,false,true,false,false);
        assertEquals(radial(base),radial(still),1e-6);assertEquals(depth(base),depth(still),1e-6);
        s.visualScaleRadius=3;
        var wide=render(s,false,false,true,false,false);
        assertEquals(radial(base)*3,radial(wide),1e-5);assertEquals(depth(base),depth(wide),1e-6);
        s.visualScaleLength=4;
        var longCap=render(s,false,false,true,false,false);
        assertEquals(radial(wide),radial(longCap),1e-6);assertEquals(depth(base)*4,depth(longCap),1e-5);
    }
    @Test void pulseCapKeepsItsBirthProfileWhenCurrentProjectileRegimeChanges(){
        var s=pulse();s.regime=ShockRegime.ATTACHED_CONICAL;
        var bow=render(s,false,false,true,false,false);
        double halfRadius=radial(bow)*.5;
        assertTrue(bow.vertices.stream().anyMatch(v->Math.abs(Math.hypot(v[0],v[1])-halfRadius)<1e-5
                &&Math.abs(v[2]+.5665*.25)<1e-5),"Birth bow keeps quadratic cap despite current cone regime");
        s.pulseShockRegime[0]=(byte)ShockRegime.ATTACHED_CONICAL.ordinal();
        var cone=render(s,false,false,true,false,false);
        assertTrue(cone.vertices.stream().anyMatch(v->Math.abs(Math.hypot(v[0],v[1])-halfRadius)<1e-5
                &&Math.abs(v[2]+.5665*.5)<1e-5),"Birth cone keeps a straight generatrix");
    }
    @Test void birthFadeAndExplicitZeroBrightnessAreHonored(){
        var s=pulse();s.pulseAge[0]=0;
        assertTrue(render(s,false,false,true,false,false).vertices.isEmpty(),"No opaque pop at birth");
        s.pulseAge[0]=.1f;s.visualRimBrightness=0;
        assertTrue(render(s,false,false,true,false,false).vertices.isEmpty(),"Authored zero remains zero");
    }
    @Test void lowestRingLodRetainsBrightRimWithinItsAdmittedVertexCount(){
        var s=pulse();
        var full=render(s,false,false,true,false,false,8);
        var low=render(s,false,false,true,false,false,2);
        double fullPeak=full.vertices.stream().mapToDouble(v->v[3]).max().orElseThrow();
        double lowPeak=low.vertices.stream().mapToDouble(v->v[3]).max().orElseThrow();
        assertTrue(fullPeak>.1,"Reference cap must have a visible rim");
        assertTrue(lowPeak>=fullPeak*.95,"LOD may reduce facets but must retain the bright rim instead of sampling only the membrane");
        assertEquals(SECTORS*3*3,low.vertices.size(),"Low LOD stays inside its two-ring reservation");
    }
    @Test void rotatedScaledHeadAndPulseVerticesFitProductionBounds(){
        var s=pulse();s.projectileAlive=true;s.regime=ShockRegime.DETACHED_BOW;
        s.mach=2;s.baseRadius=2;s.visualScaleRadius=3;s.visualScaleLength=4;
        s.shockApexX=10;s.shockApexY=20;s.shockApexZ=30;
        s.shockDirX=1;s.shockDirY=2;s.shockDirZ=3;
        s.pulsePosX[0]=-7;s.pulsePosY[0]=2;s.pulsePosZ[0]=9;
        s.pulseDirX[0]=2;s.pulseDirY[0]=-3;s.pulseDirZ[0]=1;
        var bounds=new RenderBounds();bounds.accumulateAerodynamicSnapshot(s,1f);
        var out=render(s,true,true,true,true,false);assertFalse(out.vertices.isEmpty());
        for(var v:out.vertices){
            assertTrue(v[0]>=bounds.minX()-1e-4&&v[0]<=bounds.maxX()+1e-4);
            assertTrue(v[1]>=bounds.minY()-1e-4&&v[1]<=bounds.maxY()+1e-4);
            assertTrue(v[2]>=bounds.minZ()-1e-4&&v[2]<=bounds.maxZ()+1e-4);
        }
        s.activePulseCount=0;s.shockDirX=0;s.shockDirY=0;s.shockDirZ=1;
        s.shockApexX=0;s.shockApexY=0;s.shockApexZ=0;
        var head=render(s,true,false,false,false,false);
        assertEquals(2,head.vertices.stream().mapToDouble(v->v[2]).max().orElseThrow(),1e-5,"Bow starts one physical body radius in front of sphere center");
        s.regime=ShockRegime.ATTACHED_CONICAL;
        assertEquals(0,render(s,true,false,false,false,false).vertices.stream().mapToDouble(v->v[2]).max().orElseThrow(),1e-5,"Cone starts at authored arrow tip");
    }
    @Test void activeSortedRenderAndBoundsAllocateNoHeapAfterWarmup(){
        var bean=java.lang.management.ManagementFactory.getThreadMXBean();
        // SKIPPED, not passed, when the JVM cannot report per-thread allocation. An instanceof
        // pattern binding cannot be used here: assumeTrue does not narrow the variable's scope for
        // the compiler, so the cast is explicit.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                bean instanceof com.sun.management.ThreadMXBean,
                "Thread allocation counters are unavailable on this JVM");
        var measured = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(measured.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if(!measured.isThreadAllocatedMemoryEnabled())measured.setThreadAllocatedMemoryEnabled(true);
        var s=pulse();s.projectileAlive=true;s.mach=2;s.regime=ShockRegime.DETACHED_BOW;
        s.activePulseCount=2;s.pulseDirZ[1]=1;s.pulseBaseRadius[1]=.6f;
        s.pulseAge[1]=.2f;s.pulseMaxLifetime[1]=.5f;s.pulsePosZ[1]=-4;
        s.pulseShockRegime[1]=(byte)ShockRegime.ATTACHED_CONICAL.ordinal();s.pulseBirthSequenceId[1]=7;
        var renderer=new AerodynamicVfxRenderer();var out=new Counted();var bounds=new RenderBounds();var view=new Matrix4f();
        for(int i=0;i<10_000;i++){
            renderer.renderSnapshot(s,out,Vec3.ZERO,view,1,(i&1)==0);
            bounds.reset();bounds.accumulateAerodynamicSnapshot(s,1f);
        }
        long vertexBefore=out.vertices,bytesBefore=measured.getCurrentThreadAllocatedBytes();
        for(int i=0;i<2_000;i++){
            renderer.renderSnapshot(s,out,Vec3.ZERO,view,1,(i&1)==0);
            bounds.reset();bounds.accumulateAerodynamicSnapshot(s,1f);
        }
        long bytes=measured.getCurrentThreadAllocatedBytes()-bytesBefore;
        assertTrue(out.vertices>vertexBefore,"Measured window must submit active head and pulse vertices");
        assertFalse(bounds.isEmpty());assertEquals(0L,bytes,"Active flow-cut render, sorting and bounds must allocate zero heap bytes");
    }
}
