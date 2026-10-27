package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance.ParticleFrameBuffer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Contracts for authored numeric parameters that configure particle force fields. */
class ForceFieldParameterBindingTest {
    private static final double EPSILON = 1e-10;

    private static String document(String forceType, boolean includeForce) {
        String fields = includeForce ? """
                [{"type":"%s","position":[{"parameter":"field_center_x"},{"parameter":"field_center_y"},0],
                  "axis":[0,1,0],"radius":{"parameter":"field_radius"},
                  "strength":{"parameter":"field_strength"}}]
                """.formatted(forceType) : "[]";
        return """
                {
                  "vdf_version": 1,
                  "id": "test:force_field_parameters",
                  "parameters": {
                    "field_center_x": {"default": 0.0, "min": -16.0, "max": 16.0, "mutability": "RUNTIME"},
                    "field_center_y": {"default": 1.2, "min": -16.0, "max": 16.0, "mutability": "RUNTIME"},
                    "field_radius": {"default": 3.0, "min": 0.1, "max": 32.0, "mutability": "RUNTIME"},
                    "field_strength": {"default": 20.0, "min": 0.0, "max": 64.0, "mutability": "RUNTIME"}
                  },
                  "paths": [],
                  "geometries": [{"id":"point","kind":"BILLBOARD","width":0.1,"height":0.1}],
                  "materials": [{"id":"plain","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                  "components": [{
                    "id":"stream","role":"CORE","geometry":"point","material":"plain","drivers":[],
                    "emission": {
                      "burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2.0,
                      "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[1,0,0],
                        "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":311},
                      "particle_simulation":{"capacity":8,"particle_lifetime_seconds":1.5,
                        "simulation_space":"WORLD","force_fields":%s}
                    }
                  }],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["stream"],
                    "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """.formatted(fields);
    }

    private static Model.Definition definition() {
        return VdfLoader.load(document("ATTRACT", true));
    }

    private static Model.Definition localRotatedDefinition() {
        var doc = JsonParser.parseString(document("ATTRACT", true)).getAsJsonObject();
        doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation")
                .addProperty("simulation_space", "LOCAL");
        var composition = doc.getAsJsonObject("composition");
        composition.addProperty("initial_phase", "setup");
        composition.add("phases", JsonParser.parseString("""
                [{"id":"setup","components":[],"completion":{"kind":"ALL_COMPONENTS"}},
                 {"id":"main","components":["stream"],"completion":{"kind":"ALL_COMPONENTS"}}]
                """).getAsJsonArray());
        composition.add("transitions", JsonParser.parseString("""
                [{"id":"begin","from":"setup","to":"main","trigger":{"kind":"SIGNAL","signal":"begin"}}]
                """).getAsJsonArray());
        return VdfLoader.load(doc.toString());
    }

    private static Model.ParticleForceField field(Model.Definition definition) {
        return definition.components().get("stream").emission().particleSimulation().forceFields().getFirst();
    }

    private static double[] acceleration(Model.ParticleForceField field, double x, double y, double z) {
        double[] result = new double[3];
        ForceFieldSampler.accelerationInto(List.of(field), x, y, z, 0.0, result, new double[3]);
        return result;
    }

    private static ParticleFrameBuffer particles(CoreEffectInstance effect) {
        var frame = effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(frame);
        return frame;
    }

    private static void assertSameParticleState(ParticleFrameBuffer expected, ParticleFrameBuffer actual) {
        assertSameParticleState(expected, actual, 0.0);
    }

    private static void assertSameParticleState(ParticleFrameBuffer expected, ParticleFrameBuffer actual, double tolerance) {
        assertEquals(expected.count, actual.count);
        assertEquals(expected.effectTime, actual.effectTime, 0.0);
        for (int i = 0; i < expected.count; i++) {
            assertEquals(expected.componentIds[i], actual.componentIds[i]);
            assertEquals(expected.spawnIndices[i], actual.spawnIndices[i]);
            assertEquals(expected.phaseVisits[i], actual.phaseVisits[i]);
            assertEquals(expected.age[i], actual.age[i], 0.0);
            assertEquals(expected.x[i], actual.x[i], tolerance);
            assertEquals(expected.y[i], actual.y[i], tolerance);
            assertEquals(expected.z[i], actual.z[i], tolerance);
            assertEquals(expected.velocityX[i], actual.velocityX[i], tolerance);
            assertEquals(expected.velocityY[i], actual.velocityY[i], tolerance);
            assertEquals(expected.velocityZ[i], actual.velocityZ[i], tolerance);
        }
    }

    @Test
    void defaultsResolveToTheAuthoredForceFieldAndExposeRuntimeParameters() {
        var definition = definition();
        var field = field(definition);

        assertEquals(Model.ParticleForceFieldType.ATTRACT, field.type());
        assertEquals(new Model.Vec3(0.0, 1.2, 0.0), field.position());
        assertEquals(3.0, field.radius(), EPSILON);
        assertEquals(20.0, field.strength(), EPSILON);
        assertEquals(ParameterMutability.RUNTIME, definition.parameterSpecs().get("field_center_x").mutability());
        assertEquals(0.0, definition.defaultParameters().get("field_center_x"), EPSILON);
        assertEquals(1.2, definition.defaultParameters().get("field_center_y"), EPSILON);
        assertEquals(3.0, definition.defaultParameters().get("field_radius"), EPSILON);
        assertEquals(20.0, definition.defaultParameters().get("field_strength"), EPSILON);
    }

    @Test
    void parameterizedRadiusHasAClosedOuterBoundaryAndBoundedInsideFalloff() {
        var definition = VdfLoader.bind(definition(), Map.of("field_center_y", 0.0, "field_radius", 2.5));
        var field = field(definition);

        assertArrayEquals(new double[3], acceleration(field, 2.5, 0.0, 0.0), 0.0,
                "The exact radius is outside the force field");
        assertArrayEquals(new double[3], acceleration(field, 2.5 + 1e-6, 0.0, 0.0), 0.0);
        var inside = acceleration(field, 1.25, 0.0, 0.0);
        assertEquals(-10.0, inside[0], EPSILON,
                "At half radius, attraction magnitude is half the configured strength toward the center");
        assertEquals(0.0, inside[1], EPSILON);
        assertEquals(0.0, inside[2], EPSILON);
    }

    @Test
    void centerCanCrossTheStreamAndZeroStrengthMatchesUnforcedMotion() {
        var source = definition();
        var above = VdfLoader.bind(source, Map.of("field_center_y", 2.0));
        var below = VdfLoader.bind(source, Map.of("field_center_y", -2.0));
        assertTrue(acceleration(field(above), 0.0, 0.0, 0.0)[1] > 0.0);
        assertTrue(acceleration(field(below), 0.0, 0.0, 0.0)[1] < 0.0);

        var zeroStrength = CoreEffectInstance.start(source, Map.of("field_strength", 0.0));
        var noField = CoreEffectInstance.start(VdfLoader.load(document("ATTRACT", false)));
        zeroStrength.advance(0.2);
        noField.advance(0.2);
        var straight = particles(noField);
        var inert = particles(zeroStrength);
        assertEquals(straight.count, inert.count);
        assertEquals(1, inert.count);
        assertEquals(straight.x[0], inert.x[0], EPSILON);
        assertEquals(0.0, inert.y[0], EPSILON);
        assertEquals(0.0, inert.z[0], EPSILON);
        assertEquals(0.0, inert.velocityY[0], EPSILON);
        assertEquals(0.0, inert.velocityZ[0], EPSILON);
    }

    @Test
    void liveRuntimeUpdatesPreserveCurrentStateAndPartialValuesAffectFutureAcceleration() {
        var definition = definition();
        var edited = CoreEffectInstance.start(definition);
        var unchanged = CoreEffectInstance.start(definition);
        var radiusControl = CoreEffectInstance.start(definition);
        edited.advance(0.1);
        unchanged.advance(0.1);
        radiusControl.advance(0.1);
        var beforeEdit = particles(edited);
        assertSameParticleState(particles(unchanged), beforeEdit);

        edited.updateParameters(Map.of("field_center_y", -1.0));
        radiusControl.updateParameters(Map.of("field_center_y", -1.0));
        assertEquals(beforeEdit.effectTime, edited.effectTimeSeconds(), 0.0);
        assertSameParticleState(beforeEdit, particles(edited));
        assertEquals(-1.0, edited.activeParameters().get("field_center_y"), EPSILON);
        assertEquals(3.0, edited.activeParameters().get("field_radius"), EPSILON,
                "A partial update must retain the previous radius");
        assertEquals(20.0, edited.activeParameters().get("field_strength"), EPSILON,
                "A partial update must retain the previous strength");

        edited.advance(0.1);
        unchanged.advance(0.1);
        radiusControl.advance(0.1);
        var bentDown = particles(edited);
        var bentUp = particles(unchanged);
        assertTrue(bentDown.velocityY[0] < bentUp.velocityY[0],
                "Moving the attractor below the stream must reduce upward velocity");
        assertTrue(bentDown.y[0] < bentUp.y[0],
                "The moved attractor must displace the particle downward relative to the unchanged field");
        assertTrue(bentUp.y[0] > 0.0, "The unchanged attractor must continue bending upward");

        edited.updateParameters(Map.of("field_radius", 4.0));
        assertEquals(-1.0, edited.activeParameters().get("field_center_y"), EPSILON,
                "A later partial update must retain the moved center");
        assertEquals(20.0, edited.activeParameters().get("field_strength"), EPSILON);
        assertSameParticleState(bentDown, particles(edited));
        edited.advance(0.1);
        radiusControl.advance(0.1);
        var broader = particles(edited);
        var originalRadius = particles(radiusControl);
        assertTrue(broader.velocityY[0] < originalRadius.velocityY[0],
                "Increasing field radius must strengthen the downward response at this in-field sample");
        assertTrue(broader.y[0] < originalRadius.y[0]);
    }

    @Test
    void switchingStrengthOffAtAPartialForceStepPreservesStateAndContinuesBallistically() {
        var effect = CoreEffectInstance.start(definition());
        effect.advance(0.105);
        var atSwitch = particles(effect);
        assertEquals(0.105, atSwitch.effectTime, EPSILON);

        effect.updateParameters(Map.of("field_strength", 0.0));
        assertEquals(0.105, effect.effectTimeSeconds(), EPSILON);
        var immediatelyAfterSwitch = particles(effect);
        assertSameParticleState(atSwitch, immediatelyAfterSwitch);

        double delta = 0.025;
        effect.advance(delta);
        var afterBallisticStep = particles(effect);
        assertEquals(atSwitch.x[0] + atSwitch.velocityX[0] * delta, afterBallisticStep.x[0], 1e-8);
        assertEquals(atSwitch.y[0] + atSwitch.velocityY[0] * delta, afterBallisticStep.y[0], 1e-8);
        assertEquals(atSwitch.z[0] + atSwitch.velocityZ[0] * delta, afterBallisticStep.z[0], 1e-8);
        assertEquals(atSwitch.velocityX[0], afterBallisticStep.velocityX[0], 1e-8);
        assertEquals(atSwitch.velocityY[0], afterBallisticStep.velocityY[0], 1e-8);
        assertEquals(atSwitch.velocityZ[0], afterBallisticStep.velocityZ[0], 1e-8);
    }

    @Test
    void localForceRebindingPreservesWorldStateWithTranslatedAndRotatedAnchor() {
        var effect = CoreEffectInstance.start(localRotatedDefinition(), new Model.Vec3(7.0, -4.0, 2.0));
        effect.signal("begin", new CoreEffectInstance.SignalPayload(
                new Model.Vec3(11.0, 7.0, -3.0), null, new Model.Vec3(1.0, 0.0, 0.0), Map.of()));
        effect.advance(0.105);
        var atSwitch = particles(effect);
        assertEquals(1, atSwitch.count);

        effect.updateParameters(Map.of("field_strength", 0.0));
        assertSameParticleState(atSwitch, particles(effect), EPSILON);
        effect.advance(0.025);

        var afterBallisticStep = particles(effect);
        assertEquals(atSwitch.x[0] + atSwitch.velocityX[0] * 0.025, afterBallisticStep.x[0], 1e-8);
        assertEquals(atSwitch.y[0] + atSwitch.velocityY[0] * 0.025, afterBallisticStep.y[0], 1e-8);
        assertEquals(atSwitch.z[0] + atSwitch.velocityZ[0] * 0.025, afterBallisticStep.z[0], 1e-8);
        assertEquals(atSwitch.velocityX[0], afterBallisticStep.velocityX[0], 1e-8);
        assertEquals(atSwitch.velocityY[0], afterBallisticStep.velocityY[0], 1e-8);
        assertEquals(atSwitch.velocityZ[0], afterBallisticStep.velocityZ[0], 1e-8);
    }

    @Test
    void invalidPresentationParameterUpdateDoesNotPartiallyRebindForceMotion() {
        String source = document("ATTRACT", true)
                .replace("\"field_strength\": {\"default\": 20.0, \"min\": 0.0, \"max\": 64.0, \"mutability\": \"RUNTIME\"}",
                        "\"field_strength\": {\"default\": 20.0, \"min\": 0.0, \"max\": 64.0, \"mutability\": \"RUNTIME\"},\n" +
                                "                  \"test_width\": {\"default\": 0.1, \"min\": -1.0, \"max\": 1.0, \"mutability\": \"RUNTIME\"}")
                .replace("\"width\":0.1", "\"width\":{\"parameter\":\"test_width\"}");
        var effect = CoreEffectInstance.start(VdfLoader.load(source));
        effect.advance(0.105);
        var before = particles(effect);
        long version = effect.parameterVersion();

        assertThrows(CoreException.class,
                () -> effect.updateParameters(Map.of("field_strength", 0.0, "test_width", -1.0)));

        assertEquals(version, effect.parameterVersion());
        assertEquals(20.0, effect.activeParameters().get("field_strength"), EPSILON);
        assertEquals(0.1, effect.activeParameters().get("test_width"), EPSILON);
        assertSameParticleState(before, particles(effect));
    }

    @Test
    void checkpointRestoreReplaysParameterizedForceMotionAtTheSameAge() {
        var definition = definition();
        var effect = CoreEffectInstance.start(definition);
        effect.advance(0.1);
        effect.updateParameters(Map.of("field_center_y", -1.0, "field_radius", 4.0, "field_strength", 17.0));
        effect.advance(0.15);
        String checkpoint = effect.exportCheckpointJson();
        double checkpointTime = effect.effectTimeSeconds();

        effect.advance(0.2);
        var expected = particles(effect);
        effect.restoreCheckpointJson(checkpoint);
        assertEquals(checkpointTime, effect.effectTimeSeconds(), 0.0);
        effect.advance(0.2);

        assertSameParticleState(expected, particles(effect));
    }
}
