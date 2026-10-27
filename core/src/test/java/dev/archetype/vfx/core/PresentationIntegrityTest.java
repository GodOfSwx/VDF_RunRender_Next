package dev.archetype.vfx.core;

import java.lang.management.ManagementFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.archetype.vfx.core.Model.*;

class PresentationIntegrityTest {
    private static Definition definition(String property,String keys) {
        return VdfLoader.load("""
            {"vdf_version":1,"id":"presentation_integrity",
             "paths":[{"id":"p","kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]}],
             "geometries":[{"id":"g","kind":"SPHERE","radius":1,"facets":16}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p",
               "activation_seconds":0,"emission":{"burst_count":1,"element_lifetime_seconds":1},
               "drivers":[{"property":"%s","clock":"ELEMENT_AGE","interpolation":"LINEAR","keys":%s}]}],
             "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """.formatted(property,keys));
    }
    private static String scalarKeys() {return "[{\"time\":0,\"value\":0},{\"time\":0.025,\"value\":1},{\"time\":0.05,\"value\":0},{\"time\":1,\"value\":0}]";}
    private static String vectorKeys() {return "[{\"time\":0,\"value\":[0,0,0]},{\"time\":0.025,\"value\":[1,0.5,0.25]},{\"time\":0.05,\"value\":[0,0,0]},{\"time\":1,\"value\":[0,0,0]}]";}

    @Test void presentationPreservesScalarPeaksWithoutReplayingSimulation() {
        for(String property:List.of("material.opacity","material.dissolve","material.emission")) {
            var effect=CoreEffectInstance.start(definition(property,scalarKeys()));
            var before=effect.newFrameBuffer();var after=effect.newFrameBuffer();
            effect.snapshotInto(before);effect.advance(.05);effect.snapshotInto(after);
            var interpolation=new CoreFrameInterpolator(1);interpolation.prepare(before,after);
            var sample=new CoreFrameInterpolator.ComponentSample();interpolation.sampleInto(0,.5,sample);
            long emitted=after.emitted[0],transitions=after.transitionCount;
            assertTrue(effect.refinePresentationControls(before,after,0,sample));
            double peak=switch(property){case "material.opacity"->sample.opacity;case "material.dissolve"->sample.dissolve;default->sample.emission;};
            assertEquals(1,peak,1e-12,property);
            effect.snapshotInto(after);
            assertEquals(.05,after.effectTime,0);assertEquals(emitted,after.emitted[0]);assertEquals(transitions,after.transitionCount);
        }
    }
    @Test void presentationPreservesVectorAndTransformPeaks() {
        for(String property:List.of("material.color","transform.scale","transform.rotation","transform.position")) {
            var effect=CoreEffectInstance.start(definition(property,vectorKeys()));
            var before=effect.newFrameBuffer();var after=effect.newFrameBuffer();
            effect.snapshotInto(before);effect.advance(.05);effect.snapshotInto(after);
            var interpolation=new CoreFrameInterpolator(1);interpolation.prepare(before,after);
            var sample=new CoreFrameInterpolator.ComponentSample();interpolation.sampleInto(0,.5,sample);
            effect.refinePresentationControls(before,after,0,sample);
            double x=switch(property){case "material.color"->sample.colorR;case "transform.scale"->sample.scaleX;case "transform.rotation"->sample.rotationX;default->sample.x;};
            double y=switch(property){case "material.color"->sample.colorG;case "transform.scale"->sample.scaleY;case "transform.rotation"->sample.rotationY;default->sample.y;};
            assertEquals(1,x,1e-12,property);assertEquals(.5,y,1e-12,property);
        }
    }
    @Test void parameterAndPhaseBoundariesRetainSnapshotValues() {
        var effect=CoreEffectInstance.start(definition("material.opacity",scalarKeys()));
        var before=effect.newFrameBuffer();var after=effect.newFrameBuffer();
        effect.snapshotInto(before);effect.advance(.05);effect.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(1);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolation.sampleInto(0,.5,sample);
        before.parameterVersion--;
        assertFalse(effect.refinePresentationControls(before,after,0,sample));assertEquals(0,sample.opacity,0);
    }
    @Test void authoredOverLifePeaksAreNotLimitedByLutResolution() {
        var curve=new ScalarCurve(List.of(new ScalarKey(1,0),new ScalarKey(.01,0),new ScalarKey(0,0),new ScalarKey(.005,1)),Interpolation.LINEAR,null);
        assertEquals(1,curve.sample(.005f),1e-6);assertEquals(.5,curve.sample(.0025f),1e-6);
        assertEquals(0,curve.sample(.02f),0);assertEquals(0,curve.sample(-1),0);assertEquals(0,curve.sample(2),0);
        var gradient=new ColorGradient(List.of(new GradientKey(0,0,0,0,0),new GradientKey(.005,1,.5,.25,1),new GradientKey(.01,0,0,0,0),new GradientKey(1,0,0,0,0)),Interpolation.LINEAR,null);
        float[] color=new float[4];gradient.sample(.005f,color,0);
        assertArrayEquals(new float[]{1,.5f,.25f,1},color,1e-6f);
        var constant=new ScalarCurve(curve.keyframes(),Interpolation.CONSTANT,null);
        assertEquals(1,constant.sample(.007f),0);
    }
    private static CoreEffectInstance.FrameBuffer basis(double angle,boolean reflected) {
        var f=new CoreEffectInstance.FrameBuffer(1);f.count=1;f.ids[0]="c";f.states[0]=ComponentStatus.ACTIVE;
        double c=Math.cos(angle),s=Math.sin(angle);
        f.rightX[0]=c;f.rightZ[0]=-s;f.upY[0]=reflected?-1:1;f.forwardX[0]=s;f.forwardZ[0]=c;
        return f;
    }
    @Test void halfTurnsRemainContinuousAndReflectionParityIsPreserved() {
        for(boolean reflected:new boolean[]{false,true}) {
            var interpolation=new CoreFrameInterpolator(1);interpolation.prepare(basis(0,reflected),basis(Math.PI,reflected));
            var out=new CoreFrameInterpolator.ComponentSample();
            for(int i=0;i<=100;i++) {
                double t=i/100.;interpolation.sampleInto(0,t,out);
                assertEquals(Math.sin(Math.PI*t),out.forwardX,1e-12);
                assertEquals(Math.cos(Math.PI*t),out.forwardZ,1e-12);
                assertEquals(reflected?-1:1,out.upY,1e-12);
                assertEquals(0,out.forwardX*out.rightX+out.forwardZ*out.rightZ,1e-12);
            }
        }
    }
    @Test void warmedPresentationAndExactCurvesAllocateNoHeap() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported());bean.setThreadAllocatedMemoryEnabled(true);
        var effect=CoreEffectInstance.start(definition("material.opacity",scalarKeys()));
        var a=effect.newFrameBuffer();var b=effect.newFrameBuffer();effect.snapshotInto(a);effect.advance(.05);effect.snapshotInto(b);
        var interpolation=new CoreFrameInterpolator(1);interpolation.prepare(a,b);var out=new CoreFrameInterpolator.ComponentSample();
        var curve=new ScalarCurve(List.of(new ScalarKey(0,0),new ScalarKey(.005,1),new ScalarKey(.01,0),new ScalarKey(1,0)),Interpolation.LINEAR,null);
        for(int i=0;i<20000;i++){interpolation.sampleInto(0,.5,out);effect.refinePresentationControls(a,b,0,out);curve.sample(.005f);}
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<10000;i++){interpolation.sampleInto(0,.5,out);effect.refinePresentationControls(a,b,0,out);curve.sample(.005f);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);
    }
}
