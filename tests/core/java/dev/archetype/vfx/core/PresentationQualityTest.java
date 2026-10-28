package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.List;
import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class PresentationQualityTest {
    private static Path curve() {
        return new Path("curve","CUBIC_BEZIER",Space.WORLD,null,null,List.of(
                new Segment(new Vec3(0,0,0),new Vec3(0,4,0),new Vec3(4,4,0),new Vec3(4,0,0))));
    }
    @Test void spatialFramesAdaptToCurvatureAndHaveABoundedCost() {
        var line=new Path("line","LINEAR",Space.WORLD,Vec3.ZERO,new Vec3(100,0,0),List.of());
        assertEquals(2,line.orientationSampleCount());
        var curved=curve();
        assertTrue(curved.orientationSampleCount()>=65);
        var helix=new Path("h","HELIX",Space.WORLD,null,null,List.of(),Vec3.ZERO,1,1,100,1,0,"Y",false);
        assertEquals(513,helix.orientationSampleCount());
        double[] r=new double[3],u=new double[3],f=new double[3],expected=new double[3];
        for(int i=0;i<=1000;i++) {
            double t=i/1000.;curved.frameInto(t,r,u,f);curved.tangentInto(t,expected);
            assertEquals(0,r[0]*f[0]+r[1]*f[1]+r[2]*f[2],1e-12);
            assertTrue(f[0]*expected[0]+f[1]*expected[1]+f[2]*expected[2]>.9999);
        }
    }
    private static Model.Definition definition() {
        return VdfLoader.load("""
            {"vdf_version":1,"id":"quality","paths":[{"id":"p","kind":"CUBIC_BEZIER","space":"WORLD",
             "segments":[{"p0":[0,0,0],"p1":[0,4,0],"p2":[4,4,0],"p3":[4,0,0]}]}],
             "geometries":[{"id":"g","kind":"SPHERE","radius":0.1,"facets":8}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p",
             "orientation":"PATH_FRAME","drivers":[],"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1}}],
             "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
             "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """);
    }
    @Test void presentationUsesCurveAtFractionalTimeWithoutAdvancingSimulation() {
        var instance=CoreEffectInstance.start(definition());
        var previous=new CoreEffectInstance.FrameBuffer(1);var current=new CoreEffectInstance.FrameBuffer(1);
        instance.advance(.1);instance.snapshotInto(previous);instance.advance(.05);instance.snapshotInto(current);
        var interp=new CoreFrameInterpolator(1);var sample=new CoreFrameInterpolator.ComponentSample();
        interp.prepare(previous,current);interp.sampleInto(0,.5,sample);
        double chordY=sample.y;
        assertTrue(instance.refinePresentationPath(previous,current,0,.5,sample));
        double[] exact=new double[3];definition().paths().get("p").evaluateInto(.125,exact);
        assertEquals(exact[0],sample.x,1e-12);assertEquals(exact[1],sample.y,1e-12);
        assertNotEquals(chordY,sample.y);
        var after=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(after);
        assertEquals(current.effectTime,after.effectTime);assertEquals(current.transitionCount,after.transitionCount);
        assertArrayEquals(current.emitted,after.emitted);assertArrayEquals(current.x,after.x);
        current.x[0]+=1;
        interp.prepare(previous,current);interp.sampleInto(0,.5,sample);double fallback=sample.x;
        assertFalse(instance.refinePresentationPath(previous,current,0,.5,sample));
        assertEquals(fallback,sample.x);
    }
    @Test void renderPathSamplingAllocatesNothingInSteadyState() {
        var instance=CoreEffectInstance.start(definition());
        var p=new CoreEffectInstance.FrameBuffer(1);var c=new CoreEffectInstance.FrameBuffer(1);
        instance.advance(.1);instance.snapshotInto(p);instance.advance(.05);instance.snapshotInto(c);
        var interp=new CoreFrameInterpolator(1);var sample=new CoreFrameInterpolator.ComponentSample();interp.prepare(p,c);
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<20000;i++){interp.sampleInto(0,.5,sample);instance.refinePresentationPath(p,c,0,.5,sample);}
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<10000;i++){interp.sampleInto(0,.5,sample);instance.refinePresentationPath(p,c,0,.5,sample);}
        long bytes=bean.getThreadAllocatedBytes(thread)-before;
        assertEquals(0,bytes,"Render sampling must not allocate or replay simulation");
    }
    /**
     * Measures CoreFrameInterpolator.prepare() only.
     * Excludes the Runtime wrapper's particle-index rebuilds and revision update.
     * Reuses an existing frame pair after warmup.
     */
    @Test void framePairPreparationAllocatesNothingInSteadyState() {
        var instance=CoreEffectInstance.start(definition());
        var p=new CoreEffectInstance.FrameBuffer(1);var c=new CoreEffectInstance.FrameBuffer(1);
        instance.advance(.1);instance.snapshotInto(p);instance.advance(.05);instance.snapshotInto(c);
        var interp=new CoreFrameInterpolator(1);
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<20000;i++) interp.prepare(p,c);
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<10000;i++) interp.prepare(p,c);
        long bytes=bean.getThreadAllocatedBytes(thread)-before;
        assertEquals(0,bytes,"Re-preparing the same frame pair must reuse its row index instead of allocating");
    }
    @Test void interpolatedBasisStaysOrthonormalWhenAxesTurn() {
        var p=new CoreEffectInstance.FrameBuffer(1);var c=new CoreEffectInstance.FrameBuffer(1);
        p.count=c.count=1;p.ids[0]=c.ids[0]="c";p.states[0]=c.states[0]=ComponentStatus.ACTIVE;
        p.rightX[0]=1;p.forwardZ[0]=1;c.rightX[0]=1;c.forwardX[0]=.6;c.forwardZ[0]=.8;
        var i=new CoreFrameInterpolator(1);var s=new CoreFrameInterpolator.ComponentSample();i.prepare(p,c);
        for(double t:new double[]{0,.25,.5,.75,1}) {
            i.sampleInto(0,t,s);
            assertEquals(0,s.rightX*s.forwardX+s.rightY*s.forwardY+s.rightZ*s.forwardZ,1e-12);
            assertEquals(1,s.upX*s.upX+s.upY*s.upY+s.upZ*s.upZ,1e-12);
        }
    }
}
