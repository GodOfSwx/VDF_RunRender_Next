package dev.archetype.vfx.core.wake;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Aerodynamic Style Presets & Spacing Precedence Tests")
class AerodynamicStylePresetTest {

    @Test
    @DisplayName("Opt-in flow_cut resolves its own identity and preview defaults")
    void testFlowCutPresetResolutionAndDefaults() {
        var preset = AerodynamicStylePreset.get("flow_cut");
        assertEquals("flow_cut", preset.id());
        assertEquals(4, preset.ordinal());
        assertSame(preset, AerodynamicStylePreset.fromOrdinal(4));
        assertEquals(1.4, preset.scaleRadius(), 1e-9);
        assertEquals(1.3, preset.scaleLength(), 1e-9);
        assertEquals(1.3f, preset.rimBrightness(), 1e-6f);
        assertEquals(1.0f, preset.edgeSharpness(), 1e-6f);
        assertEquals(1.6f, preset.decayPower(), 1e-6f);
        // A physical radius of 0.5 gives diameter 1; factor 2 yields 2m spacing.
        assertEquals(2.0, AerodynamicStylePreset.resolveSpacing(0.0, 0.0, 0.5, "flow_cut"), 1e-9);
    }

    @Test
    @DisplayName("Production loader preserves opt-in flow_cut for preset resolution")
    void testProductionLoaderAcceptsFlowCut() {
        var definition = VdfLoader.load("""
                {
                  "vdf_version": 1,
                  "id": "test:flow_cut_preset",
                  "paths": [],
                  "geometries": [{"id": "g", "kind": "SPHERE", "radius": 0.5}],
                  "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
                  "components": [{
                    "id": "warhead", "role": "CORE", "geometry": "g", "material": "m",
                    "drivers": [], "emission": {},
                    "aerodynamics": {"enabled": true, "preset": "flow_cut"}
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{"id": "p", "components": ["warhead"], "completion": {"kind": "ALL_COMPONENTS"}}],
                    "transitions": []
                  }
                }
                """);
        var spec = definition.components().get("warhead").aerodynamics();
        assertTrue(spec.enabled());
        assertEquals("flow_cut", spec.preset());
        assertEquals(4, AerodynamicStylePreset.get(spec.preset()).ordinal());
    }

    @Test
    @DisplayName("Absolute pulse_interval_distance must override body factor")
    void testSpacingPrecedenceAbsoluteOverridesBodyFactor() {
        double physicalRb = 0.5;
        double spacing = AerodynamicStylePreset.resolveSpacing(4.0, 2.0, physicalRb, "anime_stylized");
        assertEquals(4.0, spacing, 1e-9, "Absolute pulse_interval_distance must override body factor");
    }

    @Test
    @DisplayName("Body factor must multiply physical diameter (2 * Rb) when no absolute distance given")
    void testSpacingPrecedenceBodyFactorWhenNoAbsolute() {
        double physicalRb = 0.5;
        double spacing = AerodynamicStylePreset.resolveSpacing(0.0, 3.0, physicalRb, "anime_stylized");
        assertEquals(3.0 * (2.0 * physicalRb), spacing, 1e-9, "Body factor must multiply physical diameter (2 * Rb)");
    }

    @Test
    @DisplayName("Default preset body factor used when both distance and factor are 0/unspecified")
    void testSpacingPrecedencePresetDefaultFallback() {
        double physicalRb = 0.4;
        var preset = AerodynamicStylePreset.get("heavy_kinetic");
        double spacing = AerodynamicStylePreset.resolveSpacing(0.0, 0.0, physicalRb, "heavy_kinetic");
        assertEquals(preset.pulseSpacingBodyFactor() * (2.0 * physicalRb), spacing, 1e-9);
    }

    @Test
    @DisplayName("Legacy adaptive preset bitwise preserves historical defaults")
    void testLegacyAdaptivePresetBitwisePreservesDefaults() {
        var preset = AerodynamicStylePreset.get("legacy_adaptive");
        assertEquals(1.0, preset.scaleRadius(), 1e-9);
        assertEquals(1.0, preset.scaleLength(), 1e-9);
        assertEquals(1.0f, preset.rimBrightness(), 1e-6f);
        assertEquals(1.0f, preset.edgeSharpness(), 1e-6f);
        assertEquals(2.5, preset.pulseSpacingBodyFactor(), 1e-9);
        assertEquals(1.0f, preset.decayPower(), 1e-6f);
    }

    @Test
    @DisplayName("Unknown or null preset names fall back to legacy_adaptive")
    void testPresetFallback() {
        assertSame(AerodynamicStylePreset.LEGACY_ADAPTIVE, AerodynamicStylePreset.get(null));
        assertSame(AerodynamicStylePreset.LEGACY_ADAPTIVE, AerodynamicStylePreset.get(""));
        assertSame(AerodynamicStylePreset.LEGACY_ADAPTIVE, AerodynamicStylePreset.get("unknown_preset"));
    }

    @Test
    @DisplayName("Subtle realistic preset defaults match specification")
    void testSubtleRealisticPresetDefaults() {
        var preset = AerodynamicStylePreset.get("subtle_realistic");
        assertEquals("subtle_realistic", preset.id());
        assertEquals(1, preset.ordinal());
        assertEquals(0.8, preset.scaleRadius(), 1e-9);
        assertEquals(0.8, preset.scaleLength(), 1e-9);
        assertEquals(0.7f, preset.rimBrightness(), 1e-6f);
        assertEquals(0.6f, preset.edgeSharpness(), 1e-6f);
        assertEquals(3.5, preset.pulseSpacingBodyFactor(), 1e-9);
        assertEquals(2.0f, preset.decayPower(), 1e-6f);
    }

    @Test
    @DisplayName("Heavy kinetic preset defaults match specification")
    void testHeavyKineticPresetDefaults() {
        var preset = AerodynamicStylePreset.get("heavy_kinetic");
        assertEquals("heavy_kinetic", preset.id());
        assertEquals(2, preset.ordinal());
        assertEquals(1.4, preset.scaleRadius(), 1e-9);
        assertEquals(1.3, preset.scaleLength(), 1e-9);
        assertEquals(1.3f, preset.rimBrightness(), 1e-6f);
        assertEquals(1.0f, preset.edgeSharpness(), 1e-6f);
        assertEquals(2.0, preset.pulseSpacingBodyFactor(), 1e-9);
        assertEquals(1.0f, preset.decayPower(), 1e-6f);
    }

    @Test
    @DisplayName("Anime stylized preset defaults match specification")
    void testAnimeStylizedPresetDefaults() {
        var preset = AerodynamicStylePreset.get("anime_stylized");
        assertEquals("anime_stylized", preset.id());
        assertEquals(3, preset.ordinal());
        assertEquals(1.2, preset.scaleRadius(), 1e-9);
        assertEquals(1.5, preset.scaleLength(), 1e-9);
        assertEquals(1.5f, preset.rimBrightness(), 1e-6f);
        assertEquals(1.8f, preset.edgeSharpness(), 1e-6f);
        assertEquals(2.5, preset.pulseSpacingBodyFactor(), 1e-9);
        assertEquals(0.5f, preset.decayPower(), 1e-6f);
    }

    @Test
    @DisplayName("Preset resolution by ordinal")
    void testFromOrdinal() {
        assertSame(AerodynamicStylePreset.LEGACY_ADAPTIVE, AerodynamicStylePreset.fromOrdinal(0));
        assertSame(AerodynamicStylePreset.SUBTLE_REALISTIC, AerodynamicStylePreset.fromOrdinal(1));
        assertSame(AerodynamicStylePreset.HEAVY_KINETIC, AerodynamicStylePreset.fromOrdinal(2));
        assertSame(AerodynamicStylePreset.ANIME_STYLIZED, AerodynamicStylePreset.fromOrdinal(3));
        assertSame(AerodynamicStylePreset.FLOW_CUT, AerodynamicStylePreset.fromOrdinal(4));
        assertSame(AerodynamicStylePreset.AIR_TUNNEL, AerodynamicStylePreset.fromOrdinal(5));
        assertSame(AerodynamicStylePreset.LEGACY_ADAPTIVE, AerodynamicStylePreset.fromOrdinal(99));
    }

    @Test
    @DisplayName("Air tunnel preset is additive and keeps ordinal history stable")
    void testAirTunnelPreset() {
        assertEquals("air_tunnel", AerodynamicStylePreset.get("air_tunnel").id());
        assertEquals(5, AerodynamicStylePreset.get("air_tunnel").ordinal());
        assertSame(AerodynamicStylePreset.AIR_TUNNEL, AerodynamicStylePreset.fromOrdinal(5));
        assertEquals(0, AerodynamicStylePreset.LEGACY_ADAPTIVE.ordinal());
        assertEquals(1, AerodynamicStylePreset.SUBTLE_REALISTIC.ordinal());
        assertEquals(2, AerodynamicStylePreset.HEAVY_KINETIC.ordinal());
        assertEquals(3, AerodynamicStylePreset.ANIME_STYLIZED.ordinal());
        assertEquals(4, AerodynamicStylePreset.FLOW_CUT.ordinal());
    }

    @Test
    @DisplayName("All 4 standard presets can be retrieved and have valid values")
    void testAllPresetsValid() {
        for (String id : new String[]{"legacy_adaptive", "subtle_realistic", "heavy_kinetic", "anime_stylized"}) {
            var p = AerodynamicStylePreset.get(id);
            assertNotNull(p);
            assertTrue(p.scaleRadius() > 0.0);
            assertTrue(p.scaleLength() > 0.0);
            assertTrue(p.rimBrightness() > 0.0f);
            assertTrue(p.pulseSpacingBodyFactor() > 0.0);
        }
    }
}
