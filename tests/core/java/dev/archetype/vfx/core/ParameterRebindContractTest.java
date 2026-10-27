package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Public binding, runtime parameter state and durable checkpoint contracts. */
class ParameterRebindContractTest {
    private static final String DOCUMENT = """
            {"vdf_version":1,"id":"test:rebind_contract",
             "parameters":{
               "gain":{"default":0.25,"min":0,"max":1,"mutability":"RUNTIME"},
               "radius":{"default":1,"min":0.1,"max":10,"mutability":"RUNTIME"},
               "bursts":{"default":1,"min":1,"max":128,"mutability":"RUNTIME"},
               "locked":{"default":2,"min":1,"max":10,"mutability":"STRUCTURAL"}},
             "paths":[],
             "geometries":[{"id":"g","kind":"SPHERE","facets":12,
               "radius":{"add":[{"parameter":"radius"},{"mul":[0.1,{"time":"EFFECT_TIME"}]}]}}],
             "materials":[{"id":"m","color":[1,1,1,
               {"mul":[{"parameter":"gain"},{"add":[0.5,{"mul":[0.25,{"time":"EFFECT_TIME"}]}]}]}],
               "blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","drivers":[],
               "emission":{"burst_count":{"parameter":"bursts"},"rate_per_second":0,"element_lifetime_seconds":10}}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    @Test
    void nestedGeometryProgramsReadCurrentSlotsWithoutRebinding() {
        String[][] cases = {
                {"SPHERE", "radius"}, {"CUBE", "size"},
                {"PYRAMID", "base_size"}, {"PYRAMID", "height"},
                {"CONE", "radius"}, {"CONE", "height"},
                {"BILLBOARD", "width"}, {"BILLBOARD", "height"},
                {"ANNULUS", "inner_radius"}, {"ANNULUS", "outer_radius"},
                {"ARC_BLADE", "centerline_radius"}, {"ARC_BLADE", "width"},
                {"RING_SHELL", "centerline_radius"}, {"RING_SHELL", "width"},
                {"DIRECTIONAL_HULL", "length"}, {"DIRECTIONAL_HULL", "radial_scale"},
                {"SPLINE_MESH", "width"}, {"SPLINE_MESH", "depth"}, {"SPLINE_MESH", "twist_degrees"},
                {"SPLINE_MESH", "wave_amplitude"}, {"SPLINE_MESH", "wave_frequency"}, {"SPLINE_MESH", "wave_phase"}
        };
        for (String[] entry : cases) {
            String kind = entry[0], field = entry[1], label = kind + "." + field;
            var document = JsonParser.parseString(DOCUMENT).getAsJsonObject();
            var geometry = JsonParser.parseString("{\"id\":\"g\",\"kind\":\"" + kind + "\"}").getAsJsonObject();
            if (kind.equals("ANNULUS")) geometry.addProperty("outer_radius", 4);
            if (kind.equals("DIRECTIONAL_HULL")) {
                geometry.addProperty("facets", 12);
                geometry.add("profile", JsonParser.parseString("[{\"time\":0,\"value\":1},{\"time\":1,\"value\":1}]"));
            }
            if (kind.equals("SPLINE_MESH")) geometry.add("control_points", JsonParser.parseString("[[0,0,0],[0,1,0]]"));
            if (kind.equals("ARC_BLADE") || kind.equals("RING_SHELL")) {
                geometry.addProperty("centerline_radius", 3);
                geometry.addProperty("width", 0.5);
            }
            geometry.add(field, JsonParser.parseString("""
                    {"add":[{"parameter":"radius"},{"mul":[0.1,{"time":"EFFECT_TIME"}]}]}
                    """));
            if (field.equals("wave_amplitude")) {
                var expression = geometry.get(field);
                var scaled = new com.google.gson.JsonArray();
                scaled.add(0.1); scaled.add(expression);
                var wrapper = new com.google.gson.JsonObject(); wrapper.add("mul", scaled);
                geometry.add(field, wrapper);
            }
            document.getAsJsonArray("geometries").set(0, geometry);
            var definition = VdfLoader.load(document.toString());
            var spec = definition.geometries().get("g").spec();
            ScalarProgram program = switch (spec) {
                case Model.SphereGeometry g -> g.radiusProgram();
                case Model.CubeGeometry g -> g.sizeProgram();
                case Model.PyramidGeometry g -> field.equals("height") ? g.heightProgram() : g.baseSizeProgram();
                case Model.ConeGeometry g -> field.equals("height") ? g.heightProgram() : g.radiusProgram();
                case Model.BillboardGeometry g -> field.equals("height") ? g.heightProgram() : g.widthProgram();
                case Model.AnnulusGeometry g -> field.equals("inner_radius") ? g.innerRadiusProgram() : g.outerRadiusProgram();
                case Model.ArcBladeGeometry g -> field.equals("width") ? g.widthProgram() : g.centerlineRadiusProgram();
                case Model.RingShellGeometry g -> field.equals("width") ? g.widthProgram() : g.centerlineRadiusProgram();
                case Model.DirectionalHullGeometry g -> field.equals("length") ? g.lengthProgram() : g.radialScaleProgram();
                case Model.SplineMeshGeometry g -> switch (field) {
                    case "width" -> g.widthProgram();
                    case "depth" -> g.depthProgram();
                    case "twist_degrees" -> g.twistProgram();
                    case "wave_amplitude" -> g.waveAmplitudeProgram();
                    case "wave_frequency" -> g.waveFrequencyProgram();
                    case "wave_phase" -> g.wavePhaseProgram();
                    default -> throw new AssertionError(label);
                };
                default -> throw new AssertionError(label);
            };
            double[] values = definition.parameterLayout().defaultValues();
            values[definition.parameterLayout().indexOf("radius")] = 2;
            assertEquals(field.equals("wave_amplitude") ? 0.205 : 2.05, ExpressionEvaluator.evaluate(program, values, new double[]{0.5, 0, 0},
                    new double[program.maxStack()]), 1e-12, label + " must read the supplied slot");
            assertFalse(definition.dynamicParameters().contains("radius"), label);
            var instance = CoreEffectInstance.start(definition);
            instance.updateParameters(Map.of("radius", 2.0));
            assertSame(definition, instance.definition(), label);
        }
    }

    @Test
    void nestedSplineControlPointProgramsRetainRuntimeSlots() {
        var document = JsonParser.parseString(DOCUMENT).getAsJsonObject();
        document.getAsJsonArray("geometries").set(0, JsonParser.parseString("""
                {"id":"g","kind":"SPLINE_MESH","control_points":[[0,0,0],
                  [{"add":[{"parameter":"radius"},{"time":"EFFECT_TIME"}]},1,0]]}
                """));
        var definition = VdfLoader.load(document.toString());
        var spline = (Model.SplineMeshGeometry) definition.geometries().get("g").spec();
        double[] values = definition.parameterLayout().defaultValues();
        values[definition.parameterLayout().indexOf("radius")] = 2;
        double[] result = new double[3];
        ExpressionEvaluator.evaluateVector(spline.controlPointPrograms().get(1), values,
                new double[]{0.5, 0, 0}, new double[64], result);
        assertArrayEquals(new double[]{2.5, 1, 0}, result, 0);
        assertFalse(definition.dynamicParameters().contains("radius"));
        var effect = CoreEffectInstance.start(definition);
        effect.updateParameters(Map.of("radius", 2.0));
        assertSame(definition, effect.definition());
    }

    @Test
    void cubeAndPyramidRuntimeDimensionsEnforceDecoderRangeBeforeCommit() {
        for (String[] entry : new String[][]{{"CUBE", "size"}, {"PYRAMID", "base_size"}, {"PYRAMID", "height"}}) {
            String label = entry[0] + "." + entry[1];
            var document = JsonParser.parseString(DOCUMENT).getAsJsonObject();
            var parameter = document.getAsJsonObject("parameters").getAsJsonObject("radius");
            parameter.addProperty("min", -1000); parameter.addProperty("max", 1000);
            var geometry = JsonParser.parseString("{\"id\":\"g\",\"kind\":\"" + entry[0] + "\"}").getAsJsonObject();
            geometry.add(entry[1], JsonParser.parseString("{\"mul\":[1,{\"parameter\":\"radius\"}]}"));
            document.getAsJsonArray("geometries").set(0, geometry);
            var definition = VdfLoader.load(document.toString());
            var effect = CoreEffectInstance.start(definition);
            String before = effect.exportCheckpointJson();
            for (double invalid : new double[]{-1, 0, 0.0000001, 101}) {
                var error = assertThrows(CoreException.class, () -> effect.updateParameters(Map.of("radius", invalid)), label);
                assertEquals("CORE_RANGE", error.code(), label);
                assertEquals(before, effect.exportCheckpointJson(), label + " rollback");
                assertSame(definition, effect.definition(), label);
            }
            for (double valid : new double[]{0.000001, 100}) {
                effect.updateParameters(Map.of("radius", valid));
                assertSame(definition, effect.definition(), label);
                var frame = effect.newFrameBuffer(); effect.snapshotInto(frame);
                assertEquals(valid, entry[1].equals("height") ? frame.geomParam1[0] : frame.geomParam0[0], 0, label);
            }
        }
    }

    @Test
    void numericGeometryFieldsRemainLoadBoundAndStructuralSpecsStillRejectLiveChanges() {
        var document = JsonParser.parseString(DOCUMENT).getAsJsonObject();
        document.getAsJsonArray("geometries").set(0, JsonParser.parseString("""
                {"id":"g","kind":"RING_SHELL","height":{"parameter":"radius"}}
                """));
        var definition = VdfLoader.load(document.toString());
        assertTrue(definition.dynamicParameters().contains("radius"), "ring height is numeric, not a scalar program");
        var bound = VdfLoader.bind(definition, Map.of("radius", 2.0));
        assertEquals(2, ((Model.RingShellGeometry) bound.geometries().get("g").spec()).height(), 0);

        // These nested fields share names with runtime dimensions, but their decoders read raw numbers.
        document.getAsJsonArray("geometries").set(0, JsonParser.parseString("""
                {"id":"g","kind":"PARTICLE_FIELD","num_particles":1,"min_radius":0,"max_radius":1,
                 "min_height":0,"max_height":1,"speed_min":0,"speed_max":1,
                 "tiers":[{"ratio":1,"base_size":{"parameter":"radius"},"size_variance":0,
                 "opacity":1,"twinkle_speed":0,"color_r":1,"color_g":1,"color_b":1}]}
                """));
        var particles = VdfLoader.load(document.toString());
        assertTrue(particles.dynamicParameters().contains("radius"));
        var reboundParticles = VdfLoader.bind(particles, Map.of("radius", 2.0));
        assertEquals(2, ((Model.ParticleFieldGeometry) reboundParticles.geometries().get("g").spec()).tiers().getFirst().baseSize(), 0);

        document.getAsJsonArray("geometries").set(0, JsonParser.parseString("""
                {"id":"g","kind":"SDF_MESH","resolution":12,
                 "expression":{"shape":"SPHERE","radius":{"parameter":"radius"},"center":[0,0,0]}}
                """));
        var sdf = VdfLoader.load(document.toString());
        assertTrue(sdf.dynamicParameters().contains("radius"));
        var reboundSdf = VdfLoader.bind(sdf, Map.of("radius", 2.0));
        var sdfGeometry = (Model.SdfMeshGeometry) reboundSdf.geometries().get("g").spec();
        assertEquals(2, ((Model.SdfSphere) sdfGeometry.expressionTree()).radius(), 0);

        var structural = CoreEffectInstance.start(VdfLoader.load(DOCUMENT.replace("\"parameter\":\"radius\"", "\"parameter\":\"locked\"")));
        String before = structural.exportCheckpointJson();
        var error = assertThrows(CoreException.class, () -> structural.updateParameters(Map.of("locked", 3.0)));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", error.code());
        assertEquals(before, structural.exportCheckpointJson());
    }

    @Test
    void immutableValueThenFieldRebindCarriesAllEffectiveValuesAndTemporalPrograms() {
        var original = VdfLoader.load(DOCUMENT);
        String source = original.toVdfJson(), executable = original.executableJson();
        assertTrue(original.dynamicParameters().contains("bursts"), "raw integer field needs rebinding");
        assertFalse(original.dynamicParameters().contains("gain"), "compiled runtime program reads a value slot");
        var valueOnly = VdfLoader.bind(original, Map.of("gain", 0.75, "radius", 2.0));
        var fieldBound = VdfLoader.bind(valueOnly, Map.of("bursts", 3.0));
        var nextValue = VdfLoader.bind(fieldBound, Map.of("gain", 0.5));
        var finalBound = VdfLoader.bind(nextValue, Map.of("bursts", 4.0));
        assertDefinition(finalBound, 0.5, 2, 4);
        assertDefinition(fieldBound, 0.75, 2, 3);
        assertDefinition(valueOnly, 0.75, 2, 1);
        assertDefinition(original, 0.25, 1, 1);
        assertEquals(source, original.toVdfJson());
        assertEquals(executable, original.executableJson());
        assertEquals(original.parameterLayout().structuralFingerprint(), finalBound.parameterLayout().structuralFingerprint());

        // Authored JSON and effective runtime defaults are separate views: pass both on reloading.
        var reloaded = VdfLoader.load(finalBound.toVdfJson(), finalBound.defaultParameters());
        assertDefinition(reloaded, 0.5, 2, 4);
        var effect = CoreEffectInstance.start(reloaded);
        effect.advance(0.4);
        assertPresentation(effect, 0.5, 2);
    }

    @Test
    void equivalentPatchOrderReusesVariantsAndCallerMutationCannotChangeBoundState() {
        var original = VdfLoader.load(DOCUMENT);
        var patch = new LinkedHashMap<String, Double>();
        patch.put("gain", 0.6); patch.put("bursts", 3.0); patch.put("radius", 2.0);
        var bound = VdfLoader.bind(original, patch);
        var reversed = new LinkedHashMap<String, Double>();
        reversed.put("radius", 2.0); reversed.put("bursts", 3.0); reversed.put("gain", 0.6);
        assertSame(bound, VdfLoader.bind(original, reversed));
        patch.put("gain", 0.1);
        assertDefinition(bound, 0.6, 2, 3);
        assertSame(original, VdfLoader.bind(original, Map.of()));
        assertSame(original, VdfLoader.bind(original, null));
        assertSame(original, VdfLoader.bind(original, Map.of("gain", 0.25)));
        assertSame(original, VdfLoader.bind(original, Map.of("bursts", 1.0)), "unchanged load-bound value must not recompile");
        var valueWithUnchangedField = VdfLoader.bind(original, Map.of("gain", 0.6, "bursts", 1.0));
        assertEquals(original.toVdfJson(), valueWithUnchangedField.toVdfJson(), "runtime values do not rewrite authored identity");
        assertEquals(original.executableJson(), valueWithUnchangedField.executableJson());
        assertEquals(1, VdfLoader.bind(original, Map.of("gain", 99.0)).defaultParameters().get("gain"), 0);
    }

    @Test
    void boundVariantCacheEvictsLeastRecentlyUsedAfterSixtyFourDistinctValues() {
        var original = VdfLoader.load(DOCUMENT);
        var retained = VdfLoader.bind(original, Map.of("bursts", 2.0));
        var evicted = VdfLoader.bind(original, Map.of("bursts", 3.0));
        for (int value = 4; value <= 65; value++) VdfLoader.bind(original, Map.of("bursts", (double) value));
        assertSame(retained, VdfLoader.bind(original, Map.of("bursts", 2.0)), "touch keeps this entry most recently used");
        VdfLoader.bind(original, Map.of("bursts", 66.0));
        assertSame(retained, VdfLoader.bind(original, Map.of("bursts", 2.0)));
        var rebuilt = VdfLoader.bind(original, Map.of("bursts", 3.0));
        assertNotSame(evicted, rebuilt, "cache bound evicts an old variant even while the caller retains it");
        assertDefinition(rebuilt, 0.25, 1, 3);
        assertDefinition(original, 0.25, 1, 1);
    }

    @Test
    void livePartialUpdatesKeepSlotsAndCheckpointStateAcrossFieldRebinding() {
        var original = VdfLoader.load(DOCUMENT);
        var effect = CoreEffectInstance.start(original);
        effect.advance(0.1);
        effect.updateParameters(Map.of("gain", 0.75, "radius", 2.0));
        assertSame(original, effect.definition(), "runtime-only updates preserve immutable definition identity");
        assertLiveValues(effect, 0.75, 2, 1);
        effect.updateParameters(Map.of("bursts", 3.0));
        assertEquals(3, effect.definition().components().get("c").emission().burstCount());
        assertLiveValues(effect, 0.75, 2, 3);
        effect.updateParameters(Map.of("gain", 0.5));
        assertLiveValues(effect, 0.5, 2, 3);
        effect.advance(0.2);
        String checkpoint = effect.exportCheckpointJson();
        var state = JsonParser.parseString(checkpoint).getAsJsonObject().getAsJsonObject("state");
        assertEquals(0.5, state.getAsJsonObject("activeParameters").get("gain").getAsDouble(), 0);
        assertEquals(2, state.getAsJsonObject("activeParameters").get("radius").getAsDouble(), 0);
        assertEquals(3, state.getAsJsonObject("activeParameters").get("bursts").getAsDouble(), 0);

        var restored = CoreEffectInstance.start(effect.definition());
        restored.restoreCheckpointJson(checkpoint);
        assertLiveValues(restored, 0.5, 2, 3);
        effect.advance(0.2); restored.advance(0.2);
        assertPresentation(effect, 0.5, 2);
        assertPresentation(restored, 0.5, 2);
        assertEquals(effect.snapshot(), restored.snapshot());
        assertArrayEquals(effect.parameterValues(), restored.parameterValues(), 0);

        // Structural-field rebinding changes authored defaults/fingerprint; the original source is not that identity.
        var otherIdentity = CoreEffectInstance.start(original);
        String before = otherIdentity.exportCheckpointJson();
        var error = assertThrows(CoreException.class, () -> otherIdentity.restoreCheckpointJson(checkpoint));
        assertEquals("CORE_CHECKPOINT_DEFINITION", error.code());
        assertEquals(before, otherIdentity.exportCheckpointJson(), "failed restore must leave its target unchanged");
    }

    @Test
    void noOpAndInvalidUpdatesPreserveParameterVersionAndCheckpointAtomically() {
        var effect = CoreEffectInstance.start(VdfLoader.load(DOCUMENT));
        effect.advance(0.1);
        effect.updateParameters(Map.of("gain", 0.6, "bursts", 2.0));
        long version = effect.parameterVersion();
        String checkpoint = effect.exportCheckpointJson();
        var definition = effect.definition();
        effect.updateParameters(Map.of());
        effect.updateParameters(Map.of("gain", 0.6, "bursts", 2.0));
        assertEquals(version, effect.parameterVersion());
        assertSame(definition, effect.definition());
        assertEquals(checkpoint, effect.exportCheckpointJson());

        var invalidStructural = new LinkedHashMap<String, Double>();
        invalidStructural.put("gain", 0.8); invalidStructural.put("locked", 3.0);
        var structuralError = assertThrows(CoreException.class, () -> effect.updateParameters(invalidStructural));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", structuralError.code());
        assertEquals(checkpoint, effect.exportCheckpointJson());
        assertEquals(version, effect.parameterVersion());
        assertSame(definition, effect.definition());

        var invalidInteger = new LinkedHashMap<String, Double>();
        invalidInteger.put("gain", 0.9); invalidInteger.put("bursts", 3.5);
        assertThrows(CoreException.class, () -> effect.updateParameters(invalidInteger));
        assertEquals(checkpoint, effect.exportCheckpointJson(), "fallible field rebind precedes all commits");
        assertEquals(version, effect.parameterVersion());
        assertLiveValues(effect, 0.6, 1, 2);
    }

    private static void assertDefinition(Model.Definition definition, double gain, double radius, long bursts) {
        assertEquals(gain, definition.defaultParameters().get("gain"), 0);
        assertEquals(radius, definition.defaultParameters().get("radius"), 0);
        assertEquals(bursts, definition.defaultParameters().get("bursts"), 0);
        assertEquals(bursts, definition.components().get("c").emission().burstCount());
        double[] defaults = definition.parameterLayout().defaultValues();
        assertEquals(gain, defaults[definition.parameterLayout().indexOf("gain")], 0);
        assertEquals(radius, defaults[definition.parameterLayout().indexOf("radius")], 0);
        var effect = CoreEffectInstance.start(definition);
        effect.advance(0.2);
        assertPresentation(effect, gain, radius);
    }

    private static void assertLiveValues(CoreEffectInstance effect, double gain, double radius, long bursts) {
        assertEquals(gain, effect.parameter("gain", -1), 0);
        assertEquals(radius, effect.parameter("radius", -1), 0);
        assertEquals(bursts, effect.parameter("bursts", -1), 0);
        assertEquals(bursts, effect.definition().components().get("c").emission().burstCount());
        double[] values = effect.parameterValues();
        assertEquals(gain, values[effect.definition().parameterLayout().indexOf("gain")], 0);
        assertEquals(radius, values[effect.definition().parameterLayout().indexOf("radius")], 0);
        assertPresentation(effect, gain, radius);
    }

    private static void assertPresentation(CoreEffectInstance effect, double gain, double radius) {
        var frame = effect.newFrameBuffer();
        effect.snapshotInto(frame);
        assertEquals(1, frame.count);
        assertEquals(radius + 0.1 * frame.effectTime, frame.geomParam0[0], 1e-12);
        assertEquals(gain * (0.5 + 0.25 * frame.effectTime), frame.opacity[0], 1e-12);
    }
}
