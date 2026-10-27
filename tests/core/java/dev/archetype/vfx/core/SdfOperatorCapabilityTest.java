package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SdfOperatorCapabilityTest {
    static List<String> samplerExpressions(){return OPERATORS.stream().map(OperatorCase::expression).toList();}
    private record OperatorCase(String name, String expression, int version) {
        private OperatorCase(String name, String expression) { this(name, expression, 1); }
    }

    private static final String SPHERE = "{\"shape\":\"SPHERE\",\"center\":[0,0,0],\"radius\":0.5}";
    private static final List<OperatorCase> OPERATORS = List.of(
            new OperatorCase("SDF_CSG", "{\"op\":\"SMOOTH_UNION\",\"smoothness\":0.25,\"left\":" + SPHERE + ",\"right\":" + SPHERE + "}"),
            new OperatorCase("SDF_CSG", "{\"op\":\"SMOOTH_UNION\",\"smoothness\":{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0.05},{\"time\":0.5,\"value\":0.8},{\"time\":1,\"value\":0.05}]},\"left\":" + SPHERE + ",\"right\":" + SPHERE + "}", 2),
            new OperatorCase("SHELL", "{\"op\":\"SHELL\",\"thickness\":0.1,\"child\":" + SPHERE + "}"),
            new OperatorCase("OFFSET", "{\"op\":\"OFFSET\",\"offset\":0.2,\"child\":" + SPHERE + "}"),
            new OperatorCase("OFFSET", "{\"op\":\"OFFSET\",\"offset\":{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":0.8},{\"time\":1,\"value\":-0.1}]},\"child\":" + SPHERE + "}"),
            new OperatorCase("RADIAL_REPEAT_Y", "{\"op\":\"RADIAL_REPEAT_Y\",\"count\":5,\"child\":" + SPHERE + "}"),
            new OperatorCase("RADIAL_REPEAT", "{\"op\":\"RADIAL_REPEAT\",\"count\":7,\"axis\":[1,1,0],\"pivot\":[0.2,-0.1,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("MIRROR", "{\"op\":\"MIRROR\",\"axes\":[\"X\"],\"child\":" + SPHERE + "}"),
            new OperatorCase("PLANE_MIRROR", "{\"op\":\"PLANE_MIRROR\",\"normal\":[1,1,0],\"offset\":0.2,\"child\":" + SPHERE + "}"),
            new OperatorCase("PLANE_CUT", "{\"op\":\"PLANE_CUT\",\"normal\":[0,1,0],\"offset\":0,\"child\":" + SPHERE + "}"),
            new OperatorCase("TRANSLATE", "{\"op\":\"TRANSLATE\",\"translation\":[0.1,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("ROTATE", "{\"op\":\"ROTATE\",\"rotation_degrees\":[0,0,90],\"pivot\":[0.2,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("ROTATE", "{\"op\":\"ROTATE\",\"rotation_degrees\":{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":[0,0,0]},{\"time\":1,\"value\":[0,0,90]}]},\"pivot\":[0.2,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("SHEAR", "{\"op\":\"SHEAR\",\"shear\":[0.6,0.1,-0.1,0,0,-0.3],\"pivot\":[0.1,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("SHEAR", "{\"op\":\"SHEAR\",\"shear\":{\"interpolation\":\"SMOOTH_STEP\",\"keys\":[{\"time\":0,\"value\":[0,0,0,0,0,0]},{\"time\":1,\"value\":[0.6,0.1,-0.1,0,0,-0.3]}]},\"child\":" + SPHERE + "}"),
            new OperatorCase("SCALE", "{\"op\":\"SCALE\",\"scale\":[2,0.5,1],\"pivot\":[0.2,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("SCALE", "{\"op\":\"SCALE\",\"scale\":{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":[1,1,1]},{\"time\":1,\"value\":[2,0.5,1.5]}]},\"pivot\":[0.2,0,0],\"child\":" + SPHERE + "}"),
            new OperatorCase("TWIST", "{\"op\":\"TWIST\",\"axis\":[1,1,0],\"pivot\":[0.2,0,0],\"strength\":0.5,\"child\":" + SPHERE + "}"),
            new OperatorCase("TWIST", "{\"op\":\"TWIST\",\"axis\":[1,1,0],\"pivot\":[0.2,0,0],\"strength\":{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0},{\"time\":1,\"value\":5}]},\"child\":" + SPHERE + "}"),
            new OperatorCase("TWIST", "{\"op\":\"TWIST\",\"axis\":{\"interpolation\":\"SMOOTH_STEP\",\"keys\":[{\"time\":0,\"value\":[1,0,0]},{\"time\":1,\"value\":[0,1,0]}]},\"pivot\":[0.2,0,0],\"strength\":0.5,\"child\":" + SPHERE + "}", 2),
            new OperatorCase("TWIST_Y", "{\"op\":\"TWIST_Y\",\"strength\":0.5,\"child\":" + SPHERE + "}"),
            new OperatorCase("TAPER_Y", "{\"op\":\"TAPER_Y\",\"strength\":0.1,\"child\":" + SPHERE + "}"),
            new OperatorCase("BEND_Y", "{\"op\":\"BEND_Y\",\"strength\":0.1,\"child\":" + SPHERE + "}"),
            new OperatorCase("BEND", "{\"op\":\"BEND\",\"axis\":[1,1,0],\"direction\":[1,-1,0],\"strength\":0.1,\"child\":" + SPHERE + "}"),
            new OperatorCase("SPLINE_BEND", "{\"op\":\"SPLINE_BEND\",\"axis\":[0,1,0],\"control_points\":[[0,-1,0],[0.1,-0.3,0],[0.6,0.3,0.2],[0.7,1,0.3]],\"segments\":8,\"child\":" + SPHERE + "}"),
            new OperatorCase("SPLINE_REPEAT", "{\"op\":\"SPLINE_REPEAT\",\"axis\":[0,3,0],\"control_points\":[[-1,-1,0],[-1,0,0],[1,0,0],[1,1,0]],\"count\":7,\"segments\":16,\"child\":" + SPHERE + "}"),
            new OperatorCase("NOISE_DISPLACE", "{\"op\":\"NOISE_DISPLACE\",\"amplitude\":0.1,\"frequency\":2,\"seed\":7,\"child\":" + SPHERE + "}"),
            new OperatorCase("GYROID_CUT", "{\"op\":\"GYROID_CUT\",\"frequency\":3.2,\"thickness\":0.12,\"child\":" + SPHERE + "}"),
            new OperatorCase("VORONOI_CUT", "{\"op\":\"VORONOI_CUT\",\"frequency\":1.4,\"thickness\":0.08,\"jitter\":0.7,\"seed\":7351,\"child\":" + SPHERE + "}"),
            new OperatorCase("OCTAHEDRON", "{\"shape\":\"OCTAHEDRON\",\"center\":[0,0,0],\"radius\":0.8}"),
            new OperatorCase("STAR_PRISM", "{\"shape\":\"STAR_PRISM\",\"center\":[0,0,0],\"points\":5,\"outer_radius\":0.8,\"inner_radius\":0.32,\"half_height\":0.2}"),
            new OperatorCase("BEZIER_TUBE", "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],\"control_points\":[[-0.6,-0.6,0],[0.8,-0.4,0.3],[0.8,0.4,-0.3],[-0.6,0.6,0]],\"radius\":0.1,\"segments\":12}"),
            new OperatorCase("FIELD_MORPH", "{\"op\":\"FIELD_MORPH\",\"amount\":0.5,\"from\":" + SPHERE + ",\"to\":" + SPHERE + "}")
    );

    private static String vdf(String expression) {
        return vdf(expression, 12);
    }

    private static String vdf(String expression, int resolution) {
        return """
                {
                  "vdf_version": 1,
                  "id": "test:sdf_operator_contract",
                  "paths": [],
                  "geometries": [{"id":"shape","kind":"SDF_MESH","resolution":%d,"expression":%s}],
                  "materials": [{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                  "components": [{
                    "id":"c","role":"CORE","geometry":"shape","material":"m",
                    "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1},"drivers":[]
                  }],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """.formatted(resolution, expression);
    }

    private static CoreCompiler.Capabilities target(int irVersion, String sdfOperators) {
        return CoreCompiler.loadCapabilities("""
                {
                  "target":"test",
                  "nativePathKinds":[],"spaces":[],"geometryKinds":["SDF_MESH"],"propertyDrivers":[],
                  "phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":%d,
                  "sdfOperatorVersions":%s
                }
                """.formatted(irVersion, sdfOperators));
    }

    @Test void sdfExpressionOperatorsCarryFeatureVersionsAndRejectLegacyTargets() {
        for (OperatorCase operator : OPERATORS) {
            var definition = VdfLoader.load(vdf(operator.expression()));
            var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
            assertEquals(12, ir.get("irVersion").getAsInt(), operator.name());
            assertEquals(operator.version(), ir.getAsJsonObject("featureVersions")
                    .getAsJsonObject("sdfOperators").get(operator.name()).getAsInt(), operator.name());
            var supported = CoreCompiler.analyze(definition, target(12,
                    "{\"" + operator.name() + "\":" + operator.version() + "}"));
            assertTrue(supported.stream().noneMatch(entry -> entry.feature().contains(":sdf-operator:")), operator.name());
            assertTrue(supported.stream().noneMatch(entry -> entry.feature().equals("ir:v12")), operator.name());

            var legacy = CoreCompiler.analyze(definition, target(11, "{}"));
            assertTrue(legacy.stream().anyMatch(entry -> entry.feature().equals("ir:v12")
                    && entry.status().equals("UNSUPPORTED")), operator.name());
            assertTrue(legacy.stream().anyMatch(entry -> entry.feature().equals(
                    "geometry:shape:sdf-operator:" + operator.name()) && entry.status().equals("UNSUPPORTED")), operator.name());
        }
    }

    @Test void primitiveOnlySdfKeepsItsExistingIrContract() {
        var definition = VdfLoader.load(vdf(SPHERE));
        var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();

        assertEquals(2, ir.get("irVersion").getAsInt());
        assertFalse(ir.has("featureVersions"));
        assertTrue(CoreCompiler.analyze(definition, target(11, "{}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:") || entry.feature().equals("ir:v12")));
    }

    @Test void sdfScaleDefaultsPivotAndRejectsDegenerateAxes() {
        var defaultPivot = VdfLoader.load(vdf("{\"op\":\"SCALE\",\"scale\":[1,1,1],\"child\":" + SPHERE + "}"));
        var geometry = (Model.SdfMeshGeometry) defaultPivot.geometries().get("shape").spec();
        assertEquals(Model.Vec3.ZERO, ((Model.SdfScaleNode) geometry.expressionTree()).pivot());

        var invalid = assertThrows(CoreException.class,
                () -> VdfLoader.load(vdf("{\"op\":\"SCALE\",\"scale\":[0,1,1],\"child\":" + SPHERE + "}")));
        assertEquals("expression.scale", invalid.path());
    }

    @Test void sdfPlaneMirrorNormalizesItsArbitraryPlaneAndRejectsDegenerateNormals() {
        var definition = VdfLoader.load(vdf(
                "{\"op\":\"PLANE_MIRROR\",\"normal\":[3,4,0],\"offset\":0.25,\"child\":" + SPHERE + "}"));
        var mirror = (Model.SdfPlaneMirrorNode) ((Model.SdfMeshGeometry)
                definition.geometries().get("shape").spec()).expressionTree();
        assertEquals(new Model.Vec3(0.6, 0.8, 0.0), mirror.normal());
        assertEquals(0.25, mirror.offset(), 1.0e-12);
        var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(1, ir.getAsJsonObject("featureVersions").getAsJsonObject("sdfOperators")
                .get("PLANE_MIRROR").getAsInt());

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"PLANE_MIRROR\",\"normal\":[0,0,0],\"child\":" + SPHERE + "}")));
        assertEquals("expression.normal", invalid.path());
    }

    @Test void sdfSmoothCsgSamplesAnimatedSmoothnessAndRequiresVersionTwo() {
        String expression = "{\"op\":\"SMOOTH_UNION\",\"smoothness\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":0.05},{\"time\":0.5,\"value\":0.8},{\"time\":1,\"value\":0.05}]},"
                + "\"left\":" + SPHERE + ",\"right\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var csg = (Model.SdfCsgNode) geometry.expressionTree();

        assertTrue(csg.operation().animated());
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(0.05, csg.operation().smoothnessAt(0.0), 1e-12);
        assertEquals(0.8, csg.operation().smoothnessAt(0.5), 1e-12);
        assertEquals(0.05, csg.operation().smoothnessAt(1.0), 1e-12);
        assertEquals(0.8, csg.operation().maximumSmoothness(), 1e-12);
        var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(2, ir.getAsJsonObject("featureVersions").getAsJsonObject("sdfOperators")
                .get("SDF_CSG").getAsInt());
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"SDF_CSG\":1}"))
                .stream().anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:SDF_CSG")
                        && entry.status().equals("UNSUPPORTED")));

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"UNION\",\"smoothness\":{\"interpolation\":\"LINEAR\",\"keys\":["
                        + "{\"time\":0,\"value\":0},{\"time\":1,\"value\":0}]},\"left\":"
                        + SPHERE + ",\"right\":" + SPHERE + "}")));
        assertEquals("expression.smoothness", invalid.path());
    }

    @Test void sdfOffsetSamplesLifetimeCurveAndRejectsOutOfRangeValues() {
        String expression = "{\"op\":\"OFFSET\",\"offset\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":-0.2},{\"time\":0.5,\"value\":0.9},{\"time\":1,\"value\":0.1}]},"
                + "\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var offset = (Model.SdfOffsetNode) geometry.expressionTree();

        assertTrue(offset.animated());
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(-0.2, offset.offsetAt(0.0), 1e-12);
        assertEquals(0.35, offset.offsetAt(0.25), 1e-12);
        assertEquals(0.9, offset.offsetAt(0.5), 1e-12);
        assertEquals(0.1, offset.offsetAt(1.0), 1e-12);
        assertEquals(0.9, offset.maximumOffset(), 1e-12);
        var ir = JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(1, ir.getAsJsonObject("featureVersions").getAsJsonObject("sdfOperators")
                .get("OFFSET").getAsInt());

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"OFFSET\",\"offset\":4.01,\"child\":" + SPHERE + "}")));
        assertEquals("expression.offset", invalid.path());
    }

    @Test void sdfTwistNormalizesAxisAndSamplesAnimatedStrength() {
        String expression = "{\"op\":\"TWIST\",\"axis\":[0,4,4],\"pivot\":[0.2,-0.1,0.3],"
                + "\"strength\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":6},{\"time\":1,\"value\":0}]},"
                + "\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var twist = (Model.SdfTwistNode) geometry.expressionTree();

        assertEquals(1.0 / Math.sqrt(2), twist.axis().y(), 1e-12);
        assertEquals(twist.axis().y(), twist.axis().z(), 1e-12);
        assertEquals(new Model.Vec3(0.2, -0.1, 0.3), twist.pivot());
        assertTrue(twist.animated());
        assertTrue(geometry.hasAnimatedTwist());
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(3.0, twist.strengthAt(0.25), 1e-12);
        assertEquals(6.0, twist.strengthAt(0.5), 1e-12);
    }

    @Test void sdfTwistAxisCurveUsesTheSharedVectorCurveContractAndRequiresVersionTwo() {
        String expression = "{\"op\":\"TWIST\",\"axis\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":[0,1,0]},{\"time\":0.5,\"value\":[1,1,0]},"
                + "{\"time\":1,\"value\":[1,0,0]}]},\"strength\":3,\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var twist = (Model.SdfTwistNode) geometry.expressionTree();

        assertTrue(twist.axisAnimated());
        assertEquals(2, twist.requiredOperatorVersion());
        assertEquals(Model.Vec3.UP, twist.axisAt(0.0));
        assertEquals(1.0 / Math.sqrt(2), twist.axisAt(0.5).x(), 1e-12);
        assertEquals(1.0 / Math.sqrt(2), twist.axisAt(0.5).y(), 1e-12);
        assertEquals(0.0, twist.axisAt(0.5).z(), 1e-12);
        assertEquals(new Model.Vec3(1.0, 0.0, 0.0), twist.axisAt(1.0));
        assertTrue(geometry.hasAnimatedTwist());

        var oldTarget = CoreCompiler.analyze(definition, target(12, "{\"TWIST\":1}"));
        assertTrue(oldTarget.stream().anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:TWIST")
                && entry.status().equals("UNSUPPORTED")));
        var currentTarget = CoreCompiler.analyze(definition, target(12, "{\"TWIST\":2}"));
        assertTrue(currentTarget.stream().noneMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:TWIST")));
    }

    @Test void sdfScalarModifierCurvesShareNormalizedContractAndKeepLegacyKeyframes() {
        String sphere = SPHERE;
        var morphDefinition = VdfLoader.load(vdf("{\"op\":\"FIELD_MORPH\",\"amount\":"
                + "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0.2},"
                + "{\"time\":1,\"value\":0.8}]},\"from\":" + sphere + ",\"to\":" + sphere + "}"));
        var morph = (Model.SdfFieldMorphNode) ((Model.SdfMeshGeometry)
                morphDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(0.35, morph.amountAt(0.25), 1.0e-12);

        // Old keyframes aliases and [time, value] pairs remain accepted during schema migration.
        var shellDefinition = VdfLoader.load(vdf("{\"op\":\"SHELL\",\"thickness\":"
                + "{\"interpolation\":\"LINEAR\",\"keyframes\":[[0,0.1],[1,0.3]]},\"child\":" + sphere + "}"));
        var shell = (Model.SdfShellNode) ((Model.SdfMeshGeometry)
                shellDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(0.15, shell.thicknessAt(0.25), 1.0e-12);

        var cutDefinition = VdfLoader.load(vdf("{\"op\":\"PLANE_CUT\",\"normal\":[0,1,0],\"offset\":"
                + "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":-1},"
                + "{\"time\":1,\"value\":1}]},\"child\":" + sphere + "}"));
        var cut = (Model.SdfPlaneCutNode) ((Model.SdfMeshGeometry)
                cutDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(-0.5, cut.offsetAt(0.25), 1.0e-12);

        var noiseDefinition = VdfLoader.load(vdf("{\"op\":\"NOISE_DISPLACE\",\"amplitude\":"
                + "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0.1},"
                + "{\"time\":1,\"value\":0.5}]},\"frequency\":1,\"child\":" + sphere + "}"));
        var noise = (Model.SdfNoiseDisplaceNode) ((Model.SdfMeshGeometry)
                noiseDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(0.3, noise.amplitudeAt(0.5), 1.0e-12);

        String strength = "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":-2},"
                + "{\"time\":1,\"value\":2}]}";
        var twistDefinition = VdfLoader.load(vdf("{\"op\":\"TWIST\",\"axis\":[0,1,0],\"strength\":"
                + strength + ",\"child\":" + sphere + "}"));
        var twist = (Model.SdfTwistNode) ((Model.SdfMeshGeometry)
                twistDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(-1.0, twist.strengthAt(0.25), 1.0e-12);

        var twistYDefinition = VdfLoader.load(vdf("{\"op\":\"TWIST_Y\",\"strength\":"
                + "{\"keyframes\":[{\"time\":0,\"value\":0},{\"time\":1,\"value\":4}]},"
                + "\"child\":" + sphere + "}"));
        var twistY = (Model.SdfTwistYNode) ((Model.SdfMeshGeometry)
                twistYDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(2.0, twistY.strengthAt(0.5), 1.0e-12);

        var taperDefinition = VdfLoader.load(vdf("{\"op\":\"TAPER_Y\",\"strength\":"
                + "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":-1},"
                + "{\"time\":1,\"value\":1}]},\"child\":" + sphere + "}"));
        var taper = (Model.SdfTaperYNode) ((Model.SdfMeshGeometry)
                taperDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(0.5, taper.strengthAt(0.75), 1.0e-12);

        var bendDefinition = VdfLoader.load(vdf("{\"op\":\"BEND_Y\",\"strength\":"
                + "{\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0,\"value\":0},"
                + "{\"time\":1,\"value\":1}]},\"child\":" + sphere + "}"));
        var bend = (Model.SdfBendYNode) ((Model.SdfMeshGeometry)
                bendDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(0.4, bend.strengthAt(0.4), 1.0e-12);

        var missingEndpoint = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"NOISE_DISPLACE\",\"amplitude\":{\"keys\":["
                        + "{\"time\":0.1,\"value\":0.1},{\"time\":1,\"value\":0.2}]},"
                        + "\"frequency\":1,\"child\":" + sphere + "}")));
        assertEquals("expression.amplitude", missingEndpoint.path());

        var outOfRange = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"TAPER_Y\",\"strength\":{\"keys\":["
                        + "{\"time\":0,\"value\":0},{\"time\":1,\"value\":2.1}]},"
                        + "\"child\":" + sphere + "}")));
        assertEquals("expression.strength.keys[1].value", outOfRange.path());
    }

    @Test void sdfTwistRejectsZeroAxisAndOutOfRangeStrength() {
        var zeroAxis = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"TWIST\",\"axis\":[0,0,0],\"strength\":1,\"child\":" + SPHERE + "}")));
        assertEquals("expression.axis", zeroAxis.path());

        var invalidStrength = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"TWIST\",\"axis\":[0,1,0],\"strength\":25,\"child\":" + SPHERE + "}")));
        assertEquals("expression.strength", invalidStrength.path());

        var oppositeAxes = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"TWIST\",\"axis\":{\"keys\":["
                        + "{\"time\":0,\"value\":[1,0,0]},{\"time\":1,\"value\":[-1,0,0]}]},"
                        + "\"strength\":1,\"child\":" + SPHERE + "}")));
        assertEquals("expression.axis", oppositeAxes.path());
    }

    @Test void sdfBendUsesNormalizedLocalFramePivotAndAnimatedStrength() {
        String expression = "{\"op\":\"BEND\",\"axis\":[1,1,0],\"direction\":[2,0,0],"
                + "\"pivot\":[0.2,-0.1,0],\"strength\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":0.8},{\"time\":1,\"value\":-0.2}]},"
                + "\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var bend = (Model.SdfBendNode) geometry.expressionTree();

        assertEquals(1.0, bend.axis().length(), 1e-12);
        assertEquals(1.0, bend.direction().length(), 1e-12);
        assertEquals(0.0, bend.axis().dot(bend.direction()), 1e-12);
        assertEquals(new Model.Vec3(0.2, -0.1, 0), bend.pivot());
        assertEquals(0.8, bend.strengthAt(0.5), 1e-12);
        assertEquals(0.3, bend.strengthAt(0.75), 1e-12);
        assertTrue(bend.animated());
        assertTrue(geometry.hasAnimatedDeformation());

        var parallelDirection = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"BEND\",\"axis\":[1,1,0],\"direction\":[2,2,0],"
                        + "\"strength\":0.5,\"child\":" + SPHERE + "}")));
        assertEquals("expression.direction", parallelDirection.path());
        var unsupported = CoreCompiler.analyze(definition, target(12, "{}"));
        assertTrue(unsupported.stream().anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEND")
                && entry.status().equals("UNSUPPORTED")));
    }

    @Test void sdfRadialRepeatNormalizesArbitraryAxisAndValidatesItsPivot() {
        String expression = "{\"op\":\"RADIAL_REPEAT\",\"count\":7,\"axis\":[0,4,4],"
                + "\"pivot\":[0.2,-0.1,0.3],\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var repeat = (Model.SdfRadialRepeatNode) geometry.expressionTree();

        assertEquals(7, repeat.count());
        assertEquals(1.0, repeat.axis().length(), 1e-12);
        assertEquals(1.0 / Math.sqrt(2), repeat.axis().y(), 1e-12);
        assertEquals(repeat.axis().y(), repeat.axis().z(), 1e-12);
        assertEquals(new Model.Vec3(0.2, -0.1, 0.3), repeat.pivot());
        assertFalse(geometry.hasAnimatedDeformation());
        assertEquals(6L * 12 * 12 * 12, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:RADIAL_REPEAT")
                        && entry.status().equals("UNSUPPORTED")));

        var zeroAxis = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"RADIAL_REPEAT\",\"count\":7,\"axis\":[0,0,0],\"child\":" + SPHERE + "}")));
        assertEquals("expression.axis", zeroAxis.path());
        var invalidCount = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"RADIAL_REPEAT\",\"count\":2,\"axis\":[0,1,0],\"child\":" + SPHERE + "}")));
        assertEquals("count", invalidCount.path());
        var invalidPivot = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"RADIAL_REPEAT\",\"count\":7,\"axis\":[0,1,0],\"pivot\":[65,0,0],\"child\":" + SPHERE + "}")));
        assertEquals("expression.pivot", invalidPivot.path());
    }

    @Test void sdfSplineBendNormalizesAxisAndChargesCurveSamplingCost() {
        String expression = "{\"op\":\"SPLINE_BEND\",\"axis\":[0,3,0],\"pivot\":[0.1,-0.2,0],"
                + "\"control_points\":[[0,-1,0],[0.1,-0.3,0],[0.6,0.3,0.2],[0.7,1,0.3]],"
                + "\"segments\":8,\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var bend = (Model.SdfSplineBendNode) geometry.expressionTree();

        assertEquals(Model.Vec3.UP, bend.axis());
        assertEquals(new Model.Vec3(0.1, -0.2, 0), bend.pivot());
        assertEquals(4, bend.controlPoints().size());
        assertEquals(8, bend.segments());
        assertFalse(geometry.hasAnimatedDeformation());
        assertEquals(9L * 6 * 12 * 12 * 12, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:SPLINE_BEND")
                        && entry.status().equals("UNSUPPORTED")));

        var degenerate = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"SPLINE_BEND\",\"axis\":[0,1,0],\"control_points\":[[0,0,0],[0,0,0],[0,0,0],[0,0,0]],"
                        + "\"segments\":8,\"child\":" + SPHERE + "}")));
        assertEquals("expression.control_points", degenerate.path());
    }

    @Test void sdfSplineRepeatNormalizesAxisChargesCopiesAndRejectsInvalidCounts() {
        String expression = "{\"op\":\"SPLINE_REPEAT\",\"axis\":[0,4,0],\"pivot\":[0.1,-0.2,0],"
                + "\"control_points\":[[-1,-1,0],[-1,0,0],[1,0,0],[1,1,0]],"
                + "\"count\":5,\"segments\":12,\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var repeat = (Model.SdfSplineRepeatNode) geometry.expressionTree();

        assertEquals(Model.Vec3.UP, repeat.axis());
        assertEquals(new Model.Vec3(0.1, -0.2, 0), repeat.pivot());
        assertEquals(4, repeat.controlPoints().size());
        assertEquals(5, repeat.count());
        assertEquals(12, repeat.segments());
        assertFalse(geometry.hasAnimatedDeformation());
        assertEquals(5L * 6 * 12 * 12 * 12, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:SPLINE_REPEAT")
                        && entry.status().equals("UNSUPPORTED")));

        var invalidCount = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"SPLINE_REPEAT\",\"axis\":[0,1,0],\"control_points\":[[-1,-1,0],[-1,0,0],[1,0,0],[1,1,0]],"
                        + "\"count\":1,\"segments\":8,\"child\":" + SPHERE + "}")));
        assertEquals("expression.count", invalidCount.path());

        String nested = SPHERE;
        for (int i = 0; i < 15; i++) nested = "{\"op\":\"SPLINE_REPEAT\",\"axis\":[0,1,0],"
                + "\"control_points\":[[-1,-1,0],[-1,0,0],[1,0,0],[1,1,0]],\"count\":32,\"segments\":4,\"child\":"
                + nested + "}";
        var nestedGeometry = (Model.SdfMeshGeometry) VdfLoader.load(vdf(nested)).geometries().get("shape").spec();
        assertEquals(Long.MAX_VALUE, CoreCompiler.estimateSdfMorphWorkUnits(nestedGeometry));
    }

    @Test void sdfScaleSharesNormalizedVectorCurveContractWithTranslation() {
        String expression = "{\"op\":\"SCALE\",\"scale\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":[1,1,1]},{\"time\":1,\"value\":[2,0.5,1.5]}]},"
                + "\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var scale = (Model.SdfScaleNode) geometry.expressionTree();

        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(new Model.Vec3(1.5, 0.75, 1.25), scale.scaleAt(0.5));
        assertEquals(new Model.Vec3(1.0, 0.5, 1.0), scale.minimumScale());
        assertEquals(new Model.Vec3(2.0, 1.0, 1.5), scale.maximumScale());
    }

    @Test void sdfRotateSharesNormalizedVectorCurveContractWithTranslationAndScale() {
        String expression = "{\"op\":\"ROTATE\",\"rotation_degrees\":{\"interpolation\":\"LINEAR\",\"keys\":["
                + "{\"time\":0,\"value\":[0,0,0]},{\"time\":1,\"value\":[0,0,90]}]},"
                + "\"pivot\":[0.2,0,0],\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var rotate = (Model.SdfRotateNode) geometry.expressionTree();

        assertTrue(rotate.animated());
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(new Model.Vec3(0, 0, 0), rotate.rotationAt(0.0));
        assertEquals(new Model.Vec3(0, 0, 45), rotate.rotationAt(0.5));
        assertEquals(new Model.Vec3(0, 0, 90), rotate.rotationAt(1.0));
    }

    @Test void sdfShearUsesSixBoundedCoefficientsAndOptionalPivot() {
        var definition = VdfLoader.load(vdf("{\"op\":\"SHEAR\",\"shear\":[0.6,0.1,-0.1,0,0,-0.3],\"child\":" + SPHERE + "}"));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var shear = (Model.SdfShearNode) geometry.expressionTree();
        assertEquals(0.6, shear.xFromY());
        assertEquals(-0.3, shear.zFromY());
        assertEquals(Model.Vec3.ZERO, shear.pivot());

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"SHEAR\",\"shear\":[0.6,0.4,0,0,0,0],\"child\":" + SPHERE + "}")));
        assertEquals("expression.shear", invalid.path());
    }

    @Test void sdfShearSharesNormalizedSixValueCurveContract() {
        String expression = "{\"op\":\"SHEAR\",\"shear\":{\"interpolation\":\"SMOOTH_STEP\",\"keys\":"
                + "[{\"time\":0,\"value\":[0,0,0,0,0,0]},"
                + "{\"time\":0.5,\"value\":[0.6,0.1,-0.1,0,0,-0.3]},"
                + "{\"time\":1,\"value\":[0.2,0.05,0,0,0,-0.1]}]},\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(expression));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var shear = (Model.SdfShearNode) geometry.expressionTree();

        assertTrue(shear.animated());
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(0.0, shear.shearAt(0.0).xFromY());
        assertEquals(0.6, shear.shearAt(0.5).xFromY());
        assertEquals(0.2, shear.shearAt(1.0).xFromY());
        assertEquals(-0.15, shear.shearAt(0.25).zFromY(), 1e-9);

        var invalidKey = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"SHEAR\",\"shear\":{\"keys\":["
                        + "{\"time\":0,\"value\":[0,0,0,0,0,0]},"
                        + "{\"time\":1,\"value\":[0.6,0.4,0,0,0,0]}]},\"child\":" + SPHERE + "}")));
        assertEquals("expression.shear", invalidKey.path());
    }

    @Test void sdfMorphCostUsesGraphComplexityAndWarnsAboveTargetBudget() {
        var primitive = VdfLoader.load(vdf(SPHERE, 40));
        var primitiveGeometry = (Model.SdfMeshGeometry) primitive.geometries().get("shape").spec();
        assertEquals(384_000L, CoreCompiler.estimateSdfMorphWorkUnits(primitiveGeometry));
        assertEquals(CoreCompiler.DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS,
                target(12, "{\"SDF_PRIMITIVES\":1}").sdfMorphWorkBudgetUnits());

        String nestedNoise = SPHERE;
        for (int i = 0; i < 8; i++) {
            nestedNoise = "{\"op\":\"NOISE_DISPLACE\",\"amplitude\":{\"keys\":[{\"time\":0,\"value\":0},{\"time\":1,\"value\":0.1}]},"
                    + "\"frequency\":1,\"seed\":" + i + ",\"child\":" + nestedNoise + "}";
        }
        var animated = VdfLoader.load(vdf(nestedNoise, 40));
        var geometry = (Model.SdfMeshGeometry) animated.geometries().get("shape").spec();
        long estimated = CoreCompiler.estimateSdfMorphWorkUnits(geometry);
        assertTrue(estimated > CoreCompiler.DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS);

        var diagnostics = CoreCompiler.analyze(animated,
                target(12, "{\"SDF_PRIMITIVES\":1,\"NOISE_DISPLACE\":1}"));
        assertTrue(diagnostics.stream().anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-work-budget")
                && entry.status().equals("APPROXIMATION_REQUIRED")
                && entry.reason().contains(Long.toString(estimated))));
    }

    @Test void sdfStarPrismIsVersionedBoundedAndPricedByItsEdgeCount() {
        String star = "{\"shape\":\"STAR_PRISM\",\"center\":[0,0,0],\"points\":5,"
                + "\"outer_radius\":0.8,\"inner_radius\":0.32,\"half_height\":0.2}";
        var definition = VdfLoader.load(vdf(star, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var primitive = (Model.SdfStarPrism) geometry.expressionTree();
        assertEquals(5, primitive.points());
        assertEquals(0.8, primitive.outerRadius());
        assertEquals(0.32, primitive.innerRadius());
        assertEquals(103_680L, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"STAR_PRISM\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:STAR_PRISM")
                        && entry.status().equals("UNSUPPORTED")));

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"STAR_PRISM\",\"center\":[0,0,0],\"points\":5,"
                        + "\"outer_radius\":0.8,\"inner_radius\":0.8,\"half_height\":0.2}")));
        assertEquals("primitives.inner_radius", invalid.path());
    }

    @Test void sdfOctahedronIsVersionedAndValidatesItsRadius() {
        String octahedron = "{\"shape\":\"OCTAHEDRON\",\"center\":[0.1,-0.2,0.3],\"radius\":0.8,\"rotation_degrees\":[0,0,30]}";
        var definition = VdfLoader.load(vdf(octahedron, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var primitive = (Model.SdfOctahedron) geometry.expressionTree();
        assertEquals(0.8, primitive.radius());
        assertEquals(30.0, primitive.rotationDegrees().z());
        assertEquals(10_368L, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"OCTAHEDRON\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:OCTAHEDRON")
                        && entry.status().equals("UNSUPPORTED")));

        var invalid = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"OCTAHEDRON\",\"center\":[0,0,0],\"radius\":0}")));
        assertEquals("radius", invalid.path());
    }

    @Test void sdfFlatNormalsAreOptInAndFeatureGated() {
        var definition = VdfLoader.load(vdf(SPHERE).replace(
                "\"resolution\":12,", "\"resolution\":12,\"normal_mode\":\"FLAT\","));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        assertEquals(Model.SdfNormalMode.FLAT, geometry.normalMode());
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"SDF_NORMALS\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:SDF_NORMALS")
                        && entry.status().equals("UNSUPPORTED")));

        var legacy = VdfLoader.load(vdf(SPHERE));
        var legacyGeometry = (Model.SdfMeshGeometry) legacy.geometries().get("shape").spec();
        assertEquals(Model.SdfNormalMode.SMOOTH, legacyGeometry.normalMode());
        assertTrue(CoreCompiler.analyze(legacy, target(12, "{}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
    }

    @Test void sdfBezierTubeIsVersionedAndPricedByItsSamplingSegments() {
        String tube = "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                + "\"control_points\":[[-0.6,-0.6,0],[0.8,-0.4,0.3],[0.8,0.4,-0.3],[-0.6,0.6,0]],"
                + "\"radius\":0.1,\"segments\":12}";
        var definition = VdfLoader.load(vdf(tube, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var primitive = (Model.SdfBezierTube) geometry.expressionTree();
        assertEquals(4, primitive.controlPoints().size());
        assertEquals(List.of(0.1, 0.1, 0.1, 0.1), primitive.radiusControlPoints());
        assertEquals(1.0, primitive.crossSectionRatio());
        assertTrue(primitive.twistProfileDegrees().isEmpty());
        assertTrue(primitive.crossSectionProfile().isEmpty());
        assertTrue(primitive.crossSectionExponentProfile().isEmpty());
        assertEquals(2.0, primitive.crossSectionExponentAt(0.5));
        assertEquals(1, primitive.requiredOperatorVersion());
        assertEquals(12, primitive.segments());
        assertEquals(124_416L, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"BEZIER_TUBE\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));

        var invalidPoints = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],\"control_points\":[[0,0,0],[1,0,0]],"
                        + "\"radius\":0.1,\"segments\":12}")));
        assertEquals("primitives.control_points", invalidPoints.path());

        String tapered = "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                + "\"control_points\":[[-0.6,-0.6,0],[0.8,-0.4,0.3],[0.8,0.4,-0.3],[-0.6,0.6,0]],"
                + "\"radius_profile\":[0.2,0.16,0.07,0],\"cross_section_ratio\":0.22,\"segments\":12}";
        var taperedDefinition = VdfLoader.load(vdf(tapered, 12));
        var taperedGeometry = (Model.SdfMeshGeometry) taperedDefinition.geometries().get("shape").spec();
        var taperedTube = (Model.SdfBezierTube) taperedGeometry.expressionTree();
        assertEquals(List.of(0.2, 0.16, 0.07, 0.0), taperedTube.radiusControlPoints());
        assertEquals(0.2, taperedTube.maximumRadius());
        assertEquals(0.22, taperedTube.crossSectionRatio());
        assertEquals(2, taperedTube.requiredOperatorVersion());
        assertTrue(CoreCompiler.analyze(taperedDefinition, target(12, "{\"BEZIER_TUBE\":1}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));
        assertTrue(CoreCompiler.analyze(taperedDefinition, target(12, "{\"BEZIER_TUBE\":2}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertEquals(124_416L, CoreCompiler.estimateSdfMorphWorkUnits(taperedGeometry));

        String animatedRatio = "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                + "\"control_points\":[[-0.6,-0.6,0],[0.8,-0.4,0.3],[0.8,0.4,-0.3],[-0.6,0.6,0]],"
                + "\"radius\":0.1,\"cross_section_ratio\":{\"interpolation\":\"LINEAR\","
                + "\"keyframes\":[{\"time\":0,\"value\":0.2},{\"time\":1,\"value\":0.8}]},\"segments\":12}";
        var animatedDefinition = VdfLoader.load(vdf(animatedRatio, 12));
        var animatedGeometry = (Model.SdfMeshGeometry) animatedDefinition.geometries().get("shape").spec();
        var animatedTube = (Model.SdfBezierTube) animatedGeometry.expressionTree();
        assertTrue(animatedTube.animatedCrossSectionRatio());
        assertEquals(2, animatedTube.requiredOperatorVersion());
        assertEquals(0.2, animatedTube.crossSectionRatioAt(0.0));
        assertEquals(0.5, animatedTube.crossSectionRatioAt(0.5));
        assertEquals(0.8, animatedTube.crossSectionRatioAt(1.0));
        assertEquals(124_416L, CoreCompiler.estimateSdfMorphWorkUnits(animatedGeometry));

        String explicitCircle = tube.replace("\"radius\":0.1", "\"radius\":0.1,\"cross_section_ratio\":1.0");
        var explicitCircleDefinition = VdfLoader.load(vdf(explicitCircle, 12));
        var explicitCircleGeometry = (Model.SdfMeshGeometry) explicitCircleDefinition.geometries()
                .get("shape").spec();
        assertEquals(2, ((Model.SdfBezierTube) explicitCircleGeometry.expressionTree()).requiredOperatorVersion());

        String twisted = tube.replace("\"radius\":0.1",
                "\"radius\":0.1,\"twist_profile_degrees\":[0.0,0.0,30.0,75.0]");
        var twistedDefinition = VdfLoader.load(vdf(twisted, 12));
        var twistedGeometry = (Model.SdfMeshGeometry) twistedDefinition.geometries().get("shape").spec();
        var twistedTube = (Model.SdfBezierTube) twistedGeometry.expressionTree();
        assertEquals(List.of(0.0, 0.0, 30.0, 75.0), twistedTube.twistProfileDegrees());
        assertEquals(3, twistedTube.requiredOperatorVersion());
        assertTrue(CoreCompiler.analyze(twistedDefinition, target(12, "{\"BEZIER_TUBE\":2}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));
        assertTrue(CoreCompiler.analyze(twistedDefinition, target(12, "{\"BEZIER_TUBE\":3}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));

        String profiled = twisted.replace("\"segments\":12",
                "\"cross_section_profile\":[0.9,0.72,0.45,0.25],\"segments\":12");
        var profiledDefinition = VdfLoader.load(vdf(profiled, 12));
        var profiledGeometry = (Model.SdfMeshGeometry) profiledDefinition.geometries().get("shape").spec();
        var profiledTube = (Model.SdfBezierTube) profiledGeometry.expressionTree();
        assertEquals(List.of(0.9, 0.72, 0.45, 0.25), profiledTube.crossSectionProfile());
        assertEquals(0.9, profiledTube.crossSectionProfileAt(0.0), 1.0e-12);
        assertEquals(0.5825, profiledTube.crossSectionProfileAt(0.5), 1.0e-12);
        assertEquals(0.25, profiledTube.crossSectionProfileAt(1.0), 1.0e-12);
        assertEquals(4, profiledTube.requiredOperatorVersion());
        assertTrue(CoreCompiler.analyze(profiledDefinition, target(12, "{\"BEZIER_TUBE\":3}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));
        assertTrue(CoreCompiler.analyze(profiledDefinition, target(12, "{\"BEZIER_TUBE\":4}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));

        var invalidSpatialProfileLength = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                profiled.replace("[0.9,0.72,0.45,0.25]", "[0.9,0.45,0.25]"), 12)));
        assertEquals("primitives.cross_section_profile", invalidSpatialProfileLength.path());
        var invalidSpatialProfileRange = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                profiled.replace("0.25]", "1.1]"), 12)));
        assertEquals("primitives.cross_section_profile[3]", invalidSpatialProfileRange.path());
        var invalidCombinedRatio = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                tapered.replace("\"segments\":12", "\"cross_section_profile\":[0.2,0.2,0.2,0.2],\"segments\":12"),
                12)));
        assertEquals("primitives.cross_section_profile", invalidCombinedRatio.path());

        String superelliptic = profiled.replace("\"segments\":12",
                "\"cross_section_exponent_profile\":[1.0,2.0,4.0,8.0],\"segments\":12");
        var superellipticDefinition = VdfLoader.load(vdf(superelliptic, 12));
        var superellipticGeometry = (Model.SdfMeshGeometry) superellipticDefinition.geometries().get("shape").spec();
        var superellipticTube = (Model.SdfBezierTube) superellipticGeometry.expressionTree();
        assertEquals(List.of(1.0, 2.0, 4.0, 8.0), superellipticTube.crossSectionExponentProfile());
        assertEquals(1.0, superellipticTube.crossSectionExponentAt(0.0), 1.0e-12);
        assertEquals(3.375, superellipticTube.crossSectionExponentAt(0.5), 1.0e-12);
        assertEquals(8.0, superellipticTube.crossSectionExponentAt(1.0), 1.0e-12);
        assertEquals(5, superellipticTube.requiredOperatorVersion());
        assertEquals(0.1 * Math.sqrt(2.0) * Math.pow(2.0, -1.0 / 8.0),
                superellipticTube.maximumBoundsRadius(), 1.0e-12);
        assertTrue(CoreCompiler.analyze(superellipticDefinition, target(12, "{\"BEZIER_TUBE\":4}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));
        assertTrue(CoreCompiler.analyze(superellipticDefinition, target(12, "{\"BEZIER_TUBE\":5}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        String lobed = superelliptic.replace("\"segments\":12",
                "\"cross_section_lobe_count\":7,\"cross_section_lobe_profile\":[0.08,0.32,0.32,0.08],\"segments\":12");
        var lobedDefinition = VdfLoader.load(vdf(lobed, 12));
        var lobedTube = (Model.SdfBezierTube) ((Model.SdfMeshGeometry)
                lobedDefinition.geometries().get("shape").spec()).expressionTree();
        assertEquals(7, lobedTube.crossSectionLobeCount());
        assertEquals(List.of(0.08, 0.32, 0.32, 0.08), lobedTube.crossSectionLobeProfile());
        assertEquals(0.26, lobedTube.crossSectionLobeAmplitudeAt(0.5), 1.0e-12);
        assertEquals(6, lobedTube.requiredOperatorVersion());
        assertEquals(superellipticTube.maximumBoundsRadius() * 1.32,
                lobedTube.maximumBoundsRadius(), 1.0e-12);
        assertTrue(CoreCompiler.analyze(lobedDefinition, target(12, "{\"BEZIER_TUBE\":5}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:BEZIER_TUBE")
                        && entry.status().equals("UNSUPPORTED")));
        assertTrue(CoreCompiler.analyze(lobedDefinition, target(12, "{\"BEZIER_TUBE\":6}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertEquals("cross_section_lobe_count", assertThrows(CoreException.class, () ->
                VdfLoader.load(vdf(lobed.replace("\"cross_section_lobe_count\":7", "\"cross_section_lobe_count\":17"), 12)))
                .path());
        assertEquals("primitives.cross_section_lobe_profile[2]", assertThrows(CoreException.class, () ->
                VdfLoader.load(vdf(lobed.replace("0.32,0.32", "0.32,0.5"), 12))).path());
        assertEquals("primitives.cross_section_lobe_profile", assertThrows(CoreException.class, () ->
                VdfLoader.load(vdf(lobed.replace(",\"cross_section_lobe_profile\":[0.08,0.32,0.32,0.08]", ""), 12)))
                .path());
        var invalidExponentProfileLength = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                superelliptic.replace("[1.0,2.0,4.0,8.0]", "[1.0,4.0,8.0]"), 12)));
        assertEquals("primitives.cross_section_exponent_profile", invalidExponentProfileLength.path());
        var invalidExponentProfileRange = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                superelliptic.replace("8.0]", "8.1]"), 12)));
        assertEquals("primitives.cross_section_exponent_profile[3]", invalidExponentProfileRange.path());

        var invalidTwistLength = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                twisted.replace("[0.0,0.0,30.0,75.0]", "[0.0,30.0,75.0]"), 12)));
        assertEquals("primitives.twist_profile_degrees", invalidTwistLength.path());
        var invalidTwistRange = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                twisted.replace("75.0]", "721.0]"), 12)));
        assertEquals("primitives.twist_profile_degrees[3]", invalidTwistRange.path());

        var invalidProfile = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                        + "\"control_points\":[[0,0,0],[1,0,0],[1,1,0],[0,1,0]],"
                        + "\"radius_profile\":[0.2,0.1],\"segments\":12}")));
        assertEquals("primitives.radius_profile", invalidProfile.path());

        var invalidCrossSection = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                        + "\"control_points\":[[0,0,0],[1,0,0],[1,1,0],[0,1,0]],"
                        + "\"radius\":0.1,\"cross_section_ratio\":1.1,\"segments\":12}")));
        assertEquals("primitives.cross_section_ratio", invalidCrossSection.path());

        var invalidAnimatedRatio = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],"
                        + "\"control_points\":[[0,0,0],[1,0,0],[1,1,0],[0,1,0]],\"radius\":0.1,"
                        + "\"cross_section_ratio\":{\"keys\":[{\"time\":0.1,\"value\":0.2},"
                        + "{\"time\":1,\"value\":0.8}]},\"segments\":12}")));
        assertEquals("primitives.cross_section_ratio", invalidAnimatedRatio.path());
    }

    @Test void sdfFieldMorphBlendsAnimatedBranchesAndChargesBothFields() {
        String morph = "{\"op\":\"FIELD_MORPH\","
                + "\"amount\":{\"interpolation\":\"SMOOTH_STEP\",\"keys\":["
                + "{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":1},{\"time\":1,\"value\":0}]},"
                + "\"from\":{" + SPHERE.substring(1) + ","
                + "\"to\":{\"shape\":\"TORUS\",\"center\":[0,0,0],\"major_radius\":0.6,\"minor_radius\":0.2}}";
        var definition = VdfLoader.load(vdf(morph, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var node = (Model.SdfFieldMorphNode) geometry.expressionTree();
        assertTrue(node.animated());
        assertEquals(0.0, node.amountAt(0.0));
        assertEquals(1.0, node.amountAt(0.5));
        assertEquals(0.0, node.amountAt(1.0));
        assertTrue(geometry.hasAnimatedDeformation());
        assertEquals(20_736L, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"FIELD_MORPH\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:FIELD_MORPH")
                        && entry.status().equals("UNSUPPORTED")));

        var invalidAmount = assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                "{\"op\":\"FIELD_MORPH\",\"amount\":1.2,\"from\":" + SPHERE + ",\"to\":" + SPHERE + "}")));
        assertEquals("expression.amount", invalidAmount.path());
    }

    @Test void sdfGyroidCutIsVersionedBoundedAndPricedForItsFieldEvaluation() {
        String gyroid = "{\"op\":\"GYROID_CUT\",\"frequency\":3.2,\"thickness\":0.12,\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(gyroid, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var node = (Model.SdfGyroidCutNode) geometry.expressionTree();
        assertEquals(3.2, node.frequency());
        assertEquals(0.12, node.thickness());
        assertEquals(72_576L, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"GYROID_CUT\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:GYROID_CUT")
                        && entry.status().equals("UNSUPPORTED")));

        assertEquals("expression.frequency", assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                gyroid.replace("3.2", "8.1"), 12))).path());
        assertEquals("expression.thickness", assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                gyroid.replace("0.12", "0.005"), 12))).path());
    }

    @Test void sdfVoronoiCutIsSeededVersionedBoundedAndChargedForItsCellSearch() {
        String voronoi = "{\"op\":\"VORONOI_CUT\",\"frequency\":1.4,\"thickness\":0.08,\"jitter\":0.7,\"seed\":7351,\"child\":" + SPHERE + "}";
        var definition = VdfLoader.load(vdf(voronoi, 12));
        var geometry = (Model.SdfMeshGeometry) definition.geometries().get("shape").spec();
        var node = (Model.SdfVoronoiCutNode) geometry.expressionTree();
        assertEquals(1.4, node.frequency());
        assertEquals(0.08, node.thickness());
        assertEquals(0.7, node.jitter());
        assertEquals(7351L, node.seed());
        assertEquals(6L * 12 * 12 * 12 * 33, CoreCompiler.estimateSdfMorphWorkUnits(geometry));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{\"VORONOI_CUT\":1}")).stream()
                .noneMatch(entry -> entry.feature().contains(":sdf-operator:")));
        assertTrue(CoreCompiler.analyze(definition, target(12, "{}")).stream()
                .anyMatch(entry -> entry.feature().equals("geometry:shape:sdf-operator:VORONOI_CUT")
                        && entry.status().equals("UNSUPPORTED")));

        assertEquals("expression.frequency", assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                voronoi.replace("1.4", "8.1"), 12))).path());
        assertEquals("expression.thickness", assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                voronoi.replace("0.08", "0.001"), 12))).path());
        assertEquals("expression.jitter", assertThrows(CoreException.class, () -> VdfLoader.load(vdf(
                voronoi.replace("0.7", "1.1"), 12))).path());
        assertEquals("$.sdfOperatorVersions.VORONOI_CUT", assertThrows(CoreException.class,
                () -> target(12, "{\"VORONOI_CUT\":1.5}")).path());
    }

    @Test void capabilityParserRejectsUnknownOperatorAndFractionalVersion() {
        var unknown = assertThrows(CoreException.class, () -> target(12, "{\"WOBBLE\":1}"));
        assertEquals("$.sdfOperatorVersions.WOBBLE", unknown.path());

        var fractional = assertThrows(CoreException.class, () -> target(12, "{\"SHELL\":1.5}"));
        assertEquals("$.sdfOperatorVersions.SHELL", fractional.path());

        var invalidBudget = assertThrows(CoreException.class, () -> CoreCompiler.loadCapabilities("""
                {"target":"test","nativePathKinds":[],"spaces":[],"geometryKinds":["SDF_MESH"],"propertyDrivers":[],
                 "phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":12,"sdfMorphWorkBudgetUnits":0}
                """));
        assertEquals("sdfMorphWorkBudgetUnits", invalidBudget.path());
    }
}
