package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SdfPrimitiveAnimationTest {
    private static String vdf(String expression) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:animated_primitive",
                  "paths": [],
                  "geometries": [{"id":"shape","kind":"SDF_MESH","resolution":12,"expression":%s}],
                  "materials": [{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                  "components": [{"id":"c","role":"CORE","geometry":"shape","material":"m",
                    "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1},"drivers":[]}],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """.formatted(expression);
    }

    @Test void samplesPrimitiveDimensionsAndLocalTransformOverLifetime() {
        var definition = VdfLoader.load(vdf("""
                {"shape":"SPHERE","center":[0,0,0],"radius":0.4,
                 "animation":{
                   "center":{"interpolation":"LINEAR","keys":[
                     {"time":0,"value":[0,0,0]},{"time":1,"value":[2,0,0]}]},
                   "radius":{"interpolation":"EASE_IN_OUT","keys":[
                     {"time":0,"value":0.4},{"time":1,"value":1.4}]}
                 }}
                """));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var animation = (Model.SdfPrimitiveAnimationNode) geometry.expressionTree();
        var halfway = (Model.SdfSphere) animation.primitiveAt(0.5);

        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(1.0, halfway.center().x(), 1e-12);
        assertEquals(0.9, halfway.radius(), 1e-12);
        assertEquals(0.4, ((Model.SdfSphere) animation.primitiveAt(0.0)).radius(), 1e-12);
        assertEquals(1.4, ((Model.SdfSphere) animation.primitiveAt(1.0)).radius(), 1e-12);

        var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(1, ir.getAsJsonObject("featureVersions").getAsJsonObject("sdfOperators")
                .get("SDF_PRIMITIVE_ANIMATION").getAsInt());
    }

    @Test void validatesTargetSupportAndRejectsInvalidPrimitiveAnimation() {
        var definition = VdfLoader.load(vdf("""
                {"shape":"TORUS","center":[0,0,0],"major_radius":0.6,"minor_radius":0.16,
                 "animation":{"minor_radius":{"interpolation":"SMOOTH_STEP","keys":[
                   {"time":0,"value":0.08},{"time":1,"value":0.3}]}}}
                """));
        var target = CoreCompiler.loadCapabilities("""
                {"target":"test","nativePathKinds":[],"spaces":[],"geometryKinds":["SDF_MESH"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":12,
                 "sdfOperatorVersions":{"SDF_PRIMITIVE_ANIMATION":1}}
                """);
        assertTrue(CoreCompiler.analyze(definition, target).stream()
                .noneMatch(entry -> entry.feature().contains("sdf-operator") || entry.feature().equals("ir:v12")));

        var unsupportedTarget = CoreCompiler.loadCapabilities("""
                {"target":"legacy","nativePathKinds":[],"spaces":[],"geometryKinds":["SDF_MESH"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":12,
                 "sdfOperatorVersions":{}}
                """);
        assertTrue(CoreCompiler.analyze(definition, unsupportedTarget).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:SDF_PRIMITIVE_ANIMATION")
                        && entry.status().equals("UNSUPPORTED")));

        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"shape":"SPHERE","center":[0,0,0],"radius":0.4,
                 "animation":{"radius":{"keys":[{"time":0,"value":0.2},{"time":1,"value":33}]}}}
                """)));
    }
}
