package dev.archetype.vfx.core.wake;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class LegacyAerodynamicsAdapterTest {

    @Test
    void testLegacyProfileSynthesizesLegacyAdaptivePreset() {
        String legacyJson = """
            {
              "vdf_version": 1,
              "id": "test:legacy_aero",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "parameters": { "aerodynamic_base_radius": 0.35, "sound_speed": 340.0 },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["head"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(legacyJson);
        var spec = LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertTrue(spec.enabled());
        assertEquals("legacy_adaptive", spec.preset());
        assertEquals(340.0, spec.soundSpeed(), 1e-6);
        assertEquals("head", LegacyAerodynamicsAdapter.resolveBoundComponentId(def));
    }

    @Test
    void testExplicitDisabledComponentNeverReactivatedByLegacy() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:explicit_disabled",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": false } }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["head"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var spec = LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertFalse(spec.enabled(), "Explicitly disabled component must not be reactivated by legacy profile");
        assertNull(LegacyAerodynamicsAdapter.resolveBoundComponentId(def));
    }

    @Test
    void testExplicitEnabledOverridesLegacyProfile() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:explicit_overrides_legacy",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "warhead", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": { "enabled": true, "preset": "anime_stylized" }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var spec = LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertTrue(spec.enabled());
        assertEquals("anime_stylized", spec.preset());
        assertEquals("warhead", LegacyAerodynamicsAdapter.resolveBoundComponentId(def));
    }

    @Test
    void testLegacyParametersDetectionWithoutProfile() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:legacy_params_only",
              "parameters": { "aerodynamic_base_radius": 0.5 },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "bullet", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var spec = LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertTrue(spec.enabled());
        assertEquals("legacy_adaptive", spec.preset());
        assertEquals("bullet", LegacyAerodynamicsAdapter.resolveBoundComponentId(def));
    }

    @Test
    void testNoLegacyMarkersReturnsDisabled() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:none",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "ambient", "role": "DECORATIVE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["ambient"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var spec = LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertFalse(spec.enabled());
        assertNull(LegacyAerodynamicsAdapter.resolveBoundComponentId(def));
    }
}
