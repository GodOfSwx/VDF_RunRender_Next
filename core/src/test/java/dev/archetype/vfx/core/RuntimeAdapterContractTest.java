package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeAdapterContractTest {
    private FrameBuffer frame(String... ids) {
        var frame = new FrameBuffer(ids.length);
        frame.count = ids.length;
        frame.phaseVisit = 3;
        for (int i = 0; i < ids.length; i++) {
            frame.ids[i] = ids[i]; frame.states[i] = ComponentStatus.ACTIVE;
            frame.forwardZ[i] = 1; frame.rightX[i] = 1;
        }
        return frame;
    }

    @Test void componentIdentitySurvivesReorderingAndHashCollisions() {
        var previous = frame("Aa", "BB"); // Equal Java string hashes.
        var current = frame("BB", "Aa");
        previous.x[0] = 10; previous.x[1] = 100;
        current.x[0] = 120; current.x[1] = 20;
        var interpolator = new CoreFrameInterpolator(2);
        var sample = new CoreFrameInterpolator.ComponentSample();
        interpolator.prepare(previous, current);
        interpolator.sampleInto(0, .25, sample);
        assertEquals("BB", sample.id); assertEquals(105, sample.x);
        interpolator.sampleInto(1, .25, sample);
        assertEquals("Aa", sample.id); assertEquals(12.5, sample.x);
    }

    @Test void interpolationPreservesPoseAppearanceAndTimeUnits() {
        var previous = frame("c"); var current = frame("c");
        previous.effectTime = 2; current.effectTime = 4;
        previous.phaseTime = 1; current.phaseTime = 3;
        previous.age[0] = .5; current.age[0] = 1.5;
        previous.progress[0] = .2; current.progress[0] = .6;
        previous.scaleX[0] = 1; current.scaleX[0] = 3;
        previous.rotationY[0] = .4; current.rotationY[0] = 1.2;
        previous.opacity[0] = 1; current.opacity[0] = 0;
        previous.colorR[0] = .2; current.colorR[0] = .6;
        previous.roughness[0] = .2; current.roughness[0] = .8;
        previous.geomParam0[0] = 2; current.geomParam0[0] = 6;
        previous.motionDrag[0] = .1; current.motionDrag[0] = .3;
        current.forwardX[0] = 1; current.forwardZ[0] = 0;
        var interpolator = new CoreFrameInterpolator(1);
        var sample = new CoreFrameInterpolator.ComponentSample();
        interpolator.prepare(previous, current); interpolator.sampleInto(0, .5, sample);
        assertEquals(3, sample.effectTime); assertEquals(2, sample.phaseTime);
        assertEquals(1, sample.age); assertEquals(.4, sample.progress, 1e-12);
        assertEquals(2, sample.scaleX); assertEquals(.8, sample.rotationY, 1e-12);
        assertEquals(.5, sample.opacity); assertEquals(.4, sample.colorR, 1e-12);
        assertEquals(.5, sample.roughness); assertEquals(4, sample.geomParam0);
        assertEquals(.2, sample.motionDrag, 1e-12);
        assertEquals(Math.sqrt(.5), sample.forwardX, 1e-12);
        assertEquals(Math.sqrt(.5), sample.forwardZ, 1e-12);
    }

    @Test void newPhaseVisitAndNewlyActiveComponentsDoNotBlendOldPoses() {
        var previous = frame("c"); var current = frame("c");
        previous.x[0] = 1; current.x[0] = 99;
        var interpolator = new CoreFrameInterpolator(1);
        var sample = new CoreFrameInterpolator.ComponentSample();
        current.phaseVisit++;
        interpolator.prepare(previous, current); interpolator.sampleInto(0, 0, sample);
        assertEquals(99, sample.x);
        current.phaseVisit = previous.phaseVisit;
        previous.states[0] = ComponentStatus.CREATED;
        interpolator.prepare(previous, current); interpolator.sampleInto(0, 0, sample);
        assertEquals(99, sample.x);
        previous.states[0] = ComponentStatus.ACTIVE; previous.ids[0] = "other";
        interpolator.prepare(previous, current); interpolator.sampleInto(0, 0, sample);
        assertEquals(99, sample.x);
        interpolator.prepare(null, current); interpolator.sampleInto(0, 0, sample);
        assertEquals(99, sample.x);
    }

    @Test void componentFractionsClampAndOppositeAxesRotateContinuously() {
        var previous = frame("c"); var current = frame("c");
        previous.x[0] = 1; current.x[0] = 2;
        current.forwardZ[0] = -1; current.rightX[0] = -1;
        previous.upY[0] = 1; current.upY[0] = 1;
        var interpolator = new CoreFrameInterpolator(1);
        var sample = new CoreFrameInterpolator.ComponentSample();
        interpolator.prepare(previous, current);
        interpolator.sampleInto(0, -1, sample); assertEquals(1, sample.x);
        assertEquals(1, sample.forwardZ, 1e-12); assertEquals(1, sample.rightX, 1e-12);
        interpolator.sampleInto(0, 2, sample); assertEquals(2, sample.x);
        assertEquals(-1, sample.forwardZ, 1e-12); assertEquals(-1, sample.rightX, 1e-12);
        interpolator.sampleInto(0, .5, sample);
        // Opposite endpoint axes describe a half turn, with a valid quarter-turn midpoint.
        assertEquals(1, sample.forwardX, 1e-12); assertEquals(0, sample.forwardZ, 1e-12);
        assertEquals(0, sample.rightX, 1e-12); assertEquals(-1, sample.rightZ, 1e-12);
        assertEquals(1, sample.upY, 1e-12);
        assertThrows(CoreException.class, () -> interpolator.sampleInto(0, Double.NaN, sample));
        assertThrows(CoreException.class, () -> interpolator.sampleInto(1, 0, sample));
        assertThrows(CoreException.class, () -> new CoreFrameInterpolator(0));
        assertThrows(CoreException.class, () -> interpolator.prepare(frame("a", "b"), current));
    }

    @Test void degenerateAndParallelAxesUseOrthonormalFallbacks() {
        var current = frame("c");
        current.forwardZ[0] = 0; current.rightX[0] = 0;
        var interpolator = new CoreFrameInterpolator(1);
        var sample = new CoreFrameInterpolator.ComponentSample();
        interpolator.prepare(null, current);
        interpolator.sampleInto(0, .5, sample);
        assertEquals(0, sample.forwardX, 1e-12); assertEquals(0, sample.forwardY, 1e-12);
        assertEquals(1, sample.forwardZ, 1e-12);
        assertEquals(1, sample.rightX, 1e-12); assertEquals(0, sample.rightY, 1e-12);
        assertEquals(0, sample.rightZ, 1e-12);
        assertEquals(0, sample.upX, 1e-12); assertEquals(1, sample.upY, 1e-12);
        assertEquals(0, sample.upZ, 1e-12);

        // A right axis parallel to a vertical forward axis must be rebuilt safely.
        current.forwardY[0] = 1; current.rightY[0] = 1;
        interpolator.prepare(null, current);
        interpolator.sampleInto(0, .5, sample);
        assertEquals(0, sample.forwardX, 1e-12); assertEquals(1, sample.forwardY, 1e-12);
        assertEquals(0, sample.forwardZ, 1e-12);
        assertEquals(0, sample.rightX, 1e-12); assertEquals(0, sample.rightY, 1e-12);
        assertEquals(1, sample.rightZ, 1e-12);
        assertEquals(1, sample.upX, 1e-12); assertEquals(0, sample.upY, 1e-12);
        assertEquals(0, sample.upZ, 1e-12);
    }

    @Test void particleIndexUsesAllIdentityFieldsAndClearsStaleEntries() {
        var particles = new ParticleFrameBuffer(4); particles.count = 4;
        particles.componentIds[0] = "Aa"; particles.componentIds[1] = "BB";
        particles.componentIds[2] = "Aa"; particles.componentIds[3] = "Aa";
        particles.spawnIndices[0] = 7; particles.spawnIndices[1] = 7;
        particles.spawnIndices[2] = 7; particles.spawnIndices[3] = 8;
        particles.phaseVisits[0] = 1; particles.phaseVisits[1] = 1;
        particles.phaseVisits[2] = 2; particles.phaseVisits[3] = 1;
        var index = new ParticleFrameIndex(4); index.rebuild(particles);
        assertEquals(0, index.find("Aa", 7, 1)); assertEquals(1, index.find("BB", 7, 1));
        assertEquals(2, index.find("Aa", 7, 2)); assertEquals(3, index.find("Aa", 8, 1));
        assertEquals(-1, index.find(null, 7, 1)); assertEquals(-1, index.find("Aa", 99, 1));
        particles.componentIds[0] = "BB"; particles.count = 1; index.rebuild(particles);
        assertEquals(0, index.find("BB", 7, 1)); assertEquals(-1, index.find("Aa", 7, 1));
        index.rebuild(null); assertEquals(-1, index.find("BB", 7, 1));
        assertThrows(CoreException.class, () -> new ParticleFrameIndex(0));
        assertThrows(CoreException.class, () -> new ParticleFrameIndex(1).rebuild(newParticles(2)));
    }

    private ParticleFrameBuffer newParticles(int count) {
        var result = new ParticleFrameBuffer(count); result.count = count;
        for (int i = 0; i < count; i++) result.componentIds[i] = "c";
        return result;
    }

    @Test void particleInterpolationHandlesReorderedRowsAndNewBirths() {
        var previous = newParticles(2); var current = newParticles(2);
        previous.spawnIndices[0] = 10; previous.spawnIndices[1] = 20;
        current.spawnIndices[0] = 20; current.spawnIndices[1] = 30;
        previous.x[1] = 2; current.x[0] = 6; current.x[1] = 99;
        var index = new ParticleFrameIndex(2); index.rebuild(previous);
        float[] out = new float[3];
        CoreFrameInterpolator.particlePositionInto(previous, index.find("c", 20, 0), current, 0, .25, out);
        assertEquals(3, out[0]);
        CoreFrameInterpolator.particlePositionInto(previous, index.find("c", 30, 0), current, 1, 0, out);
        assertEquals(99, out[0]);
        CoreFrameInterpolator.particlePositionInto(null, -1, current, 0, 0, out);
        assertEquals(6, out[0]);
        CoreFrameInterpolator.particlePositionInto(previous, 1, current, 0, 3, out);
        assertEquals(6, out[0]);
        assertThrows(CoreException.class, () -> CoreFrameInterpolator.particlePositionInto(previous, 1, current, 0, Double.POSITIVE_INFINITY, out));
        assertThrows(CoreException.class, () -> CoreFrameInterpolator.particlePositionInto(previous, 1, current, 2, .5, out));
        assertThrows(CoreException.class, () -> CoreFrameInterpolator.particlePositionInto(previous, 2, current, 0, .5, out));
        assertThrows(CoreException.class, () -> CoreFrameInterpolator.particlePositionInto(previous, 1, current, 0, .5, new float[2]));
    }

    private Definition definition(String parameters) {
        return VdfLoader.load("""
                {"vdf_version":1,"id":"contract","parameters":%s,
                 "paths":[],"geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5},"drivers":[]}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(parameters));
    }

    @Test void childInheritanceUsesLiveParentValuesAndChildLimits() {
        var parent = CoreEffectInstance.start(definition("{\"energy\":1}"));
        parent.updateParameters(Map.of("energy", 4.0));
        var child = definition("""
                {"energy":{"default":0,"min":0,"max":3},"event_speed":0,
                 "event_velocity_forward":0,"event_normal_up":0,"event_time":0,
                 "event_age":0,"event_lifetime":0,"child_only":7,"adapter_value":0}
                """);
        var values = SubEmitterParameters.resolve(parent, child, Map.of("energy", .5, "adapter_value", 2.0),
                new Vec3(3, 4, 0), Vec3.UP, .75, .15, 2, new Vec3(.6, .8, 0), Vec3.FORWARD);
        assertEquals(3, values.get("energy")); assertEquals(2, values.get("adapter_value"));
        assertEquals(5, values.get("event_speed")); assertEquals(5, values.get("event_velocity_forward"), 1e-12);
        assertEquals(.6, values.get("event_normal_up"), 1e-12);
        assertEquals(.75, values.get("event_time")); assertEquals(.15, values.get("event_age"));
        assertEquals(2, values.get("event_lifetime")); assertFalse(values.containsKey("child_only"));
        assertThrows(UnsupportedOperationException.class, () -> values.put("energy", 9.0));
    }

    @Test void childEventsHandleVerticalDirectionsDefaultsAndUndeclaredFields() {
        var parent = CoreEffectInstance.start(definition("{}"));
        var child = definition("""
                {"event_velocity_right":0,"event_velocity_up":0,"event_velocity_forward":0,
                 "event_speed":0,"event_time":{"default":0,"min":0,"max":2}}
                """);
        var vertical = SubEmitterParameters.resolve(parent, child, null, Vec3.UP, null,
                8, 0, 0, Vec3.UP, null);
        assertEquals(1, vertical.get("event_velocity_forward"));
        assertEquals(0, vertical.get("event_velocity_right")); assertEquals(0, vertical.get("event_velocity_up"));
        assertEquals(2, vertical.get("event_time")); assertFalse(vertical.containsKey("event_age"));
        var fallback = SubEmitterParameters.resolve(parent, child, null, Vec3.FORWARD, null,
                Double.NaN, 0, 0, Vec3.ZERO, null);
        assertEquals(1, fallback.get("event_velocity_forward")); assertFalse(fallback.containsKey("event_time"));
        var zero = SubEmitterParameters.resolve(parent, child, null, null, null, 0, 0, 0, null, Vec3.ZERO);
        assertEquals(0, zero.get("event_speed"));
        assertTrue(SubEmitterParameters.resolve(parent, null, null, null, null, 0, 0, 0, null, null).isEmpty());
        assertTrue(SubEmitterParameters.resolve(parent, parent.definition(), null, null, null, 0, 0, 0, null, null).isEmpty());
    }
}
