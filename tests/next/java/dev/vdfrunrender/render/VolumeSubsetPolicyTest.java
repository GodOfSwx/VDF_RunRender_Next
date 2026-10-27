package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolumeSubsetPolicyTest {
    private static final String DEFAULT_MATERIAL = "\"color\":[1,1,1,1],\"blend\":\"ALPHA\",\"lighting\":\"FULLBRIGHT\"";

    @Test
    void acceptsS1DefaultDefinitionAndOmittedWarpCurlSentinels() {
        var definition = load(definition("", DEFAULT_MATERIAL, "\"role\":\"CORE\""));

        assertDoesNotThrow(() -> VolumeSubsetPolicy.validate(definition));
        var volume = (Model.VolumeFieldGeometry) definition.geometries().get("g").spec();
        assertEquals(Model.VolumeFieldGeometry.WARP_UNSET, volume.warp());
        assertEquals(Model.VolumeFieldGeometry.CURL_UNSET, volume.curl());
    }

    @Test
    void acceptsS1ShapeAndScalarBoundaryValues() {
        assertDoesNotThrow(() -> VolumeSubsetPolicy.validateGeometry(geometry(
                Model.VolumeFieldShape.CYLINDER, 1.0e-6, 1.0e-6, 1.0e-6,
                0.0, 0.0, 0.0, 0.0, 0.25, 0.15, 0.15, 0.0,
                0.0, 8.0, 0.95, 8, 64)));
        assertDoesNotThrow(() -> VolumeSubsetPolicy.validateGeometry(geometry(
                Model.VolumeFieldShape.SPHERE, 100.0, 200.0, 16.0,
                0.0, 0.0, Model.VolumeFieldGeometry.WARP_UNSET, Model.VolumeFieldGeometry.CURL_UNSET,
                0.25, 0.15, 0.15, 0.0, 12.0, 0.0, 0.0, 64, 8)));
    }

    @Test
    void rejectsRadiusOutsideRuntimeSubsetBounds() {
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 0.999e-6, 1.0, 2.0, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "radius");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 100.0001, 1.0, 2.0, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "radius");
    }

    @Test
    void rejectsHeightOutsideRuntimeSubsetBounds() {
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1.0, 0.999e-6, 2.0, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "height");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1.0, 200.0001, 2.0, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "height");
    }

    @Test
    void rejectsUnsupportedShapeAndNoiseScale() {
        assertFieldRejected(geometry(Model.VolumeFieldShape.CAPSULE, 1, 2, 2, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "shape");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 0.999e-6, 0, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "noise_scale");
    }

    @Test
    void rejectsNonzeroScatteringAndAnisotropy() {
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0.01, 0, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "scattering");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0.01, 0, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "anisotropy");
    }

    @Test
    void allowsUnsetWarpAndCurlButRejectsExplicitNonzeroValues() {
        assertDoesNotThrow(() -> VolumeSubsetPolicy.validateGeometry(geometry(Model.VolumeFieldShape.SPHERE,
                1, 2, 2, 0, 0, Model.VolumeFieldGeometry.WARP_UNSET,
                Model.VolumeFieldGeometry.CURL_UNSET, .25, .15, .15, 0, 2.2, .35, 0, 24, 32)));
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0.01, 0, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "warp");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0, 0.01, .25, .15, .15, 0, 2.2, .35, 0, 24, 32), "curl");
    }

    @Test
    void rejectsShellFalloffAndEnvelopeV2Settings() {
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0, 0, .3, .15, .15, 0, 2.2, .35, 0, 24, 32), "shell_thickness");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0, 0, .25, .2, .15, 0, 2.2, .35, 0, 24, 32), "base_falloff");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0, 0, .25, .15, .2, 0, 2.2, .35, 0, 24, 32), "top_falloff");
        assertFieldRejected(geometry(Model.VolumeFieldShape.SPHERE, 1, 2, 2, 0, 0, 0, 0, .25, .15, .15, .01, 2.2, .35, 0, 24, 32), "envelope_warp");
    }

    @Test
    void acceptsAbsorptionEmissionAndHollowAcrossCoreDomain() {
        assertDoesNotThrow(() -> VolumeSubsetPolicy.validateGeometry(geometry(Model.VolumeFieldShape.SPHERE,
                1, 2, 2, 0, 0, 0, 0, .25, .15, .15, 0, 0, 8, .95, 24, 32)));
    }

    @Test
    void rejectsNonCoreRoleAndParticleSimulationForVolumeComponent() {
        var role = assertThrows(IllegalArgumentException.class,
                () -> VolumeSubsetPolicy.validate(load(definition("", DEFAULT_MATERIAL, "\"role\":\"SECONDARY\""))));
        assertDiagnostic(role, "role");

        var particleSimulation = assertThrows(IllegalArgumentException.class,
                () -> VolumeSubsetPolicy.validate(load(definition("", DEFAULT_MATERIAL,
                        "\"role\":\"CORE\"",
                        "\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":10,"
                                + "\"particle_simulation\":{\"capacity\":8}"))));
        assertDiagnostic(particleSimulation, "particle_simulation");
    }

    @Test
    void rejectsUnsupportedMaterialBlendLightingTextureSmokeAndDissolve() {
        assertDefinitionRejected(material("ALPHA", "WORLD_LIT", "", "", ""), "lighting");
        assertDefinitionRejected(material("OPAQUE", "FULLBRIGHT", "", "", ""), "blend");
        assertDefinitionRejected(material("ADDITIVE", "FULLBRIGHT", "", "", ""), "blend");
        assertDefinitionRejected(material("ALPHA", "FULLBRIGHT", ",\"texture\":\"textures/test.png\"", "", ""), "texture");
        assertDefinitionRejected(material("ALPHA", "FULLBRIGHT", "", "",
                ",\"surface\":{\"textures\":{\"color\":\"textures/test.png\"}}"), "texture");
        assertDefinitionRejected(material("ALPHA", "FULLBRIGHT", "", ",\"smoke\":{\"mapping\":\"UV\",\"scale\":1.0,\"density\":1.0,\"threshold\":0.5,\"softness\":0.2,\"warp\":0.0,\"evolution\":0.0,\"swirl\":0.0,\"octaves\":1,\"seed\":0,\"edge_fade\":0.0}", ""), "smoke");
        assertDefinitionRejected(material("ALPHA", "FULLBRIGHT", "", "",
                ",\"surface\":{\"dissolve\":{\"amount\":0.25,\"softness\":0.2,\"edge_width\":0.1,\"edge_intensity\":0.0}}"), "dissolve");
    }

    private static void assertDefinitionRejected(String materialJson, String field) {
        var error = assertThrows(IllegalArgumentException.class,
                () -> VolumeSubsetPolicy.validate(load(definition("", materialJson, "\"role\":\"CORE\""))));
        assertDiagnostic(error, field);
    }

    private static void assertFieldRejected(Model.VolumeFieldGeometry geometry, String field) {
        var error = assertThrows(IllegalArgumentException.class,
                () -> VolumeSubsetPolicy.validateGeometry(geometry));
        assertDiagnostic(error, field);
    }

    private static void assertDiagnostic(IllegalArgumentException error, String field) {
        assertTrue(error.getMessage().contains(field), "diagnostic must identify field '" + field + "': " + error.getMessage());
    }

    private static Model.VolumeFieldGeometry geometry(Model.VolumeFieldShape shape, double radius, double height,
            double noiseScale, double scattering, double anisotropy, double warp, double curl,
            double shellThickness, double baseFalloff, double topFalloff, double envelopeWarp,
            double absorption, double emission, double hollow, int facets, int steps) {
        return new Model.VolumeFieldGeometry(shape, radius, height, facets, steps, noiseScale,
                absorption, emission, hollow, scattering, anisotropy, warp, curl,
                shellThickness, baseFalloff, topFalloff, envelopeWarp);
    }

    private static String material(String blend, String lighting, String texture, String smoke, String surface) {
        return "\"color\":[1,1,1,1],\"blend\":\"" + blend + "\",\"lighting\":\"" + lighting + "\""
                + texture + smoke + surface;
    }

    private static String definition(String geometryFields, String materialFields, String componentFields) {
        return definition(geometryFields, materialFields, componentFields,
                "\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":10");
    }

    private static String definition(String geometryFields, String materialFields, String componentFields,
            String emissionFields) {
        if (geometryFields.isBlank()) geometryFields = "\"shape\":\"SPHERE\",\"radius\":1.0";
        return """
                {"vdf_version":1,"id":"test:volume_policy","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"VOLUME_FIELD",%s}],
                 "materials":[{"id":"m",%s}],
                 "components":[{"id":"c",%s,"geometry":"g","material":"m","activation_seconds":0,
                   "emission":{%s},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometryFields, materialFields, componentFields, emissionFields);
    }

    private static Model.Definition load(String json) {
        return VdfLoader.load(json);
    }
}
