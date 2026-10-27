package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ComponentAerodynamicsBindingTest {

    @Test
    void testComponentLevelAerodynamicsBinding() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:binding",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "decor", "role": "DECORATIVE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": { "enabled": false }
                },
                {
                  "id": "warhead", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": { "enabled": true, "preset": "anime_stylized", "sound_speed": 340.0 }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["decor", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var warhead = def.components().get("warhead");
        assertNotNull(warhead.aerodynamics());
        assertTrue(warhead.aerodynamics().enabled());
        assertEquals("anime_stylized", warhead.aerodynamics().preset());
        assertEquals(340.0, warhead.aerodynamics().soundSpeed(), 1e-6);

        var decor = def.components().get("decor");
        assertNotNull(decor.aerodynamics());
        assertFalse(decor.aerodynamics().enabled());
    }

    @Test
    void testMultiComponentEnabledRejection() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:multi_error",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "c1", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": true } },
                { "id": "c2", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": true } }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["c1", "c2"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        assertThrows(CoreException.class, () -> VdfLoader.load(json));
    }

    @Test
    void testDefaultAerodynamicsWhenOmitted() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:omitted",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "c1", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var c1 = def.components().get("c1");
        assertNotNull(c1.aerodynamics());
        assertFalse(c1.aerodynamics().enabled());
        assertEquals("none", c1.aerodynamics().preset());
    }

    @Test
    void testSingleComponentEnabledWithOtherOmitted() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:single_with_omitted",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "decor", "role": "DECORATIVE", "geometry": "g", "material": "m", "drivers": [], "emission": {} },
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": true } }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["decor", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var warhead = def.components().get("warhead");
        assertTrue(warhead.aerodynamics().enabled());
        var decor = def.components().get("decor");
        assertFalse(decor.aerodynamics().enabled());
    }

    @Test
    void testAerodynamicsSpecOverridesParsing() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:overrides",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "projectile", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "heavy_kinetic",
                    "sound_speed": 330.0,
                    "bluntness": 0.25,
                    "cone_half_angle_deg": 22.5,
                    "scale_radius": 1.5,
                    "scale_length": 2.0,
                    "pulse_interval_distance": 3.5,
                    "pulse_spacing_body_factor": 4.0,
                    "rim_brightness": 1.4,
                    "edge_sharpness": 0.95
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["projectile"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var aero = def.components().get("projectile").aerodynamics();
        assertTrue(aero.enabled());
        assertEquals("heavy_kinetic", aero.preset());
        assertEquals(330.0, aero.soundSpeed(), 1e-6);
        assertEquals(0.25, aero.bluntness(), 1e-6);
        assertEquals(22.5, aero.coneHalfAngleDeg(), 1e-6);
        assertEquals(1.5, aero.scaleRadius(), 1e-6);
        assertEquals(2.0, aero.scaleLength(), 1e-6);
        assertEquals(3.5, aero.pulseIntervalDistance(), 1e-6);
        assertEquals(4.0, aero.pulseSpacingBodyFactor(), 1e-6);
        assertEquals(1.4, aero.rimBrightness(), 1e-6);
        assertEquals(0.95, aero.edgeSharpness(), 1e-6);
    }

    @Test
    void testSpecificationJsonWithNestedOverridesLoadsThroughProductionPipeline() {
        String json = """
            {
              "vdf_version": 1,
              "id": "spec:nested_overrides",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "decor", "role": "DECORATIVE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": { "enabled": false }
                },
                {
                  "id": "warhead", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "high_altitude_hypersonic",
                    "overrides": {
                      "sound_speed": 310.0,
                      "bluntness": 0.05,
                      "cone_half_angle_deg": 12.0,
                      "scale_radius": 1.2,
                      "scale_length": 2.5,
                      "pulse_interval_distance": 2.0,
                      "pulse_spacing_body_factor": 3.0,
                      "rim_brightness": 1.6,
                      "edge_sharpness": 0.85
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["decor", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var warhead = def.components().get("warhead");
        assertNotNull(warhead.aerodynamics());
        assertTrue(warhead.aerodynamics().enabled());
        assertEquals("high_altitude_hypersonic", warhead.aerodynamics().preset());
        assertTrue(warhead.aerodynamics().hasSoundSpeedOverride());
        assertEquals(310.0, warhead.aerodynamics().soundSpeed(), 1e-6);
        assertTrue(warhead.aerodynamics().hasBluntnessOverride());
        assertEquals(0.05, warhead.aerodynamics().bluntness(), 1e-6);
        assertTrue(warhead.aerodynamics().hasConeHalfAngleOverride());
        assertEquals(12.0, warhead.aerodynamics().coneHalfAngleDeg(), 1e-6);
        assertTrue(warhead.aerodynamics().hasScaleRadiusOverride());
        assertEquals(1.2, warhead.aerodynamics().scaleRadius(), 1e-6);
        assertTrue(warhead.aerodynamics().hasScaleLengthOverride());
        assertEquals(2.5, warhead.aerodynamics().scaleLength(), 1e-6);
        assertTrue(warhead.aerodynamics().hasPulseIntervalDistanceOverride());
        assertEquals(2.0, warhead.aerodynamics().pulseIntervalDistance(), 1e-6);
        assertTrue(warhead.aerodynamics().hasPulseSpacingBodyFactorOverride());
        assertEquals(3.0, warhead.aerodynamics().pulseSpacingBodyFactor(), 1e-6);
        assertTrue(warhead.aerodynamics().hasRimBrightnessOverride());
        assertEquals(1.6, warhead.aerodynamics().rimBrightness(), 1e-6);
        assertTrue(warhead.aerodynamics().hasEdgeSharpnessOverride());
        assertEquals(0.85, warhead.aerodynamics().edgeSharpness(), 1e-6);

        var decor = def.components().get("decor");
        assertNotNull(decor.aerodynamics());
        assertFalse(decor.aerodynamics().enabled());
    }

    @Test
    void testNestedOverridesTakePrecedenceOverFlatKeys() {
        String json = """
            {
              "vdf_version": 1,
              "id": "spec:precedence",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c1", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "heavy_kinetic",
                    "sound_speed": 300.0,
                    "overrides": {
                      "sound_speed": 400.0
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var aero = def.components().get("c1").aerodynamics();
        assertEquals(400.0, aero.soundSpeed(), 1e-6);
    }

    @Test
    void testOmittedOverridesPreserveAutoInferenceSentinels() {
        String json = """
            {
              "vdf_version": 1,
              "id": "spec:omitted_sentinels",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "c1", "role": "CORE", "geometry": "g", "material": "m",
                  "drivers": [], "emission": {},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "high_altitude_hypersonic"
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var aero = def.components().get("c1").aerodynamics();
        assertFalse(aero.hasSoundSpeedOverride());
        assertFalse(aero.hasBluntnessOverride());
        assertFalse(aero.hasConeHalfAngleOverride());
        assertFalse(aero.hasScaleRadiusOverride());
        assertTrue(Double.isNaN(aero.soundSpeed()));
        assertTrue(Double.isNaN(aero.bluntness()));
        assertTrue(Double.isNaN(aero.coneHalfAngleDeg()));
        assertEquals(343.0, aero.soundSpeedOr(343.0), 1e-6);
    }

    @Test
    void testLegacySynthesizedSpecPreservesAutoInferenceSentinels() {
        String json = """
            {
              "vdf_version": 1,
              "id": "legacy:sphere_no_overrides",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "paths": [],
              "geometries": [{"id": "g_sphere", "kind": "SPHERE", "radius": 0.5}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "sphere_core", "role": "CORE", "geometry": "g_sphere", "material": "m",
                  "drivers": [], "emission": {}
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["sphere_core"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var aero = dev.archetype.vfx.core.wake.LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertNotNull(aero);
        assertTrue(aero.enabled());
        assertFalse(aero.explicit());
        // Unauthored fields must remain absent (NaN), not populated with synthetic defaults
        assertFalse(aero.hasSoundSpeedOverride(), "sound_speed must be absent when omitted in legacy");
        assertFalse(aero.hasBluntnessOverride(), "bluntness must be absent when omitted in legacy to allow auto-inference");
        assertFalse(aero.hasConeHalfAngleOverride(), "cone_half_angle must be absent when omitted in legacy to allow auto-inference");
        assertTrue(Double.isNaN(aero.soundSpeed()));
        assertTrue(Double.isNaN(aero.bluntness()));
        assertTrue(Double.isNaN(aero.coneHalfAngleDeg()));
    }

    @Test
    void testLegacySynthesizedSpecPreservesExplicitAuthoredParameters() {
        String json = """
            {
              "vdf_version": 1,
              "id": "legacy:explicit_authored",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "parameters": {
                "sound_speed": {"default": 350.0, "min": 1.0, "max": 1000.0, "mutability": "RUNTIME"},
                "wake_epsilon": {"default": 0.35, "min": 0.0, "max": 1.0, "mutability": "RUNTIME"},
                "cone_half_angle": {"default": 25.0, "min": 1.0, "max": 90.0, "mutability": "RUNTIME"}
              },
              "paths": [],
              "geometries": [{"id": "g", "kind": "BILLBOARD"}],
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
        var aero = dev.archetype.vfx.core.wake.LegacyAerodynamicsAdapter.resolveAerodynamics(def);
        assertNotNull(aero);
        assertTrue(aero.hasSoundSpeedOverride());
        assertEquals(350.0, aero.soundSpeed(), 1e-6);
        assertTrue(aero.hasBluntnessOverride());
        assertEquals(0.35, aero.bluntness(), 1e-6);
        assertTrue(aero.hasConeHalfAngleOverride());
        assertEquals(25.0, aero.coneHalfAngleDeg(), 1e-6);
    }

    @Test
    void testDefaultPresetForSphereProjectileRequiresSupportedFlight() {
        String eligible = """
            {
              "vdf_version": 1,
              "id": "test:default_sphere_aero",
              "metadata": {
                "effect_kind": "PROJECTILE",
                "procedural_profile": "runrender:straight_projectile"
              },
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.5}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {"enabled": true}
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        java.util.function.Function<String, String> preset = source ->
                VdfLoader.load(source).components().get("head").aerodynamics().preset();

        assertEquals("air_tunnel", preset.apply(eligible),
                "A fixed one-shot sphere with structural range/speed and both projectile declarations is supported");

        com.google.gson.JsonObject withoutKind = com.google.gson.JsonParser.parseString(eligible).getAsJsonObject();
        withoutKind.getAsJsonObject("metadata").remove("effect_kind");
        String profileWithoutKind = withoutKind.toString();
        com.google.gson.JsonObject withoutProfile = com.google.gson.JsonParser.parseString(eligible).getAsJsonObject();
        withoutProfile.getAsJsonObject("metadata").remove("procedural_profile");
        String kindWithoutProfile = withoutProfile.toString();
        String runtimeRange = eligible.replace("\"mutability\": \"STRUCTURAL\"", "\"mutability\": \"RUNTIME\"");
        String scaled = eligible.replace("\"scale\": [1, 1, 1]", "\"scale\": [2, 1, 1]");
        String wrongLifetime = eligible.replace(
                "\"element_lifetime_seconds\": {\"parameter\": \"range\", \"divisor\": \"speed\"}",
                "\"element_lifetime_seconds\": 1.0");
        String repeated = eligible.replace("\"path\": \"flight\",",
                "\"path\": \"flight\", \"repeat_along_path\": {\"interval_distance\": 2.0, \"speed\": 1.0, \"start_distance\": 0.0, \"count\": 2},");
        String animated = eligible.replace("\"scale\": [1, 1, 1], \"drivers\": [],", "\"scale\": [1, 1, 1], \"drivers\": [{\"property\": \"transform.scale\", \"vec3_keys\": [{\"time\": 0, \"value\": [1,1,1]}, {\"time\": 1, \"value\": [2,2,2]}]}],");
        String particles = eligible.replace(
                "\"element_lifetime_seconds\": {\"parameter\": \"range\", \"divisor\": \"speed\"}",
                "\"element_lifetime_seconds\": {\"parameter\": \"range\", \"divisor\": \"speed\"}, \"motion\": {\"spawn_shape\": \"POINT\", \"dimensions\": [0,0,0], \"velocity\": [0,0,0], \"velocity_variation\": [0,0,0], \"acceleration\": [0,0,0]}, \"particle_simulation\": {\"capacity\": 8}");
        String nonSimpleCompletion = eligible.replace("\"completion\": {\"kind\": \"ALL_COMPONENTS\"}",
                "\"completion\": {\"kind\": \"COMPONENT\", \"component\": \"head\"}");
        String withTransition = eligible.replace("\"transitions\": []",
                "\"transitions\": [{\"id\": \"loop\", \"from\": \"flight\", \"to\": \"flight\", \"trigger\": {\"kind\": \"TIME_REACHED\", \"seconds\": 0.5}}]");
        var sideMotion = com.google.gson.JsonParser.parseString(eligible).getAsJsonObject();
        sideMotion.getAsJsonObject("parameters").add("side", com.google.gson.JsonParser.parseString(
                "{\"default\":0,\"min\":-4,\"max\":4,\"mutability\":\"RUNTIME\"}"));
        sideMotion.getAsJsonArray("paths").get(0).getAsJsonObject().getAsJsonArray("end")
                .set(0, com.google.gson.JsonParser.parseString("{\"parameter\":\"side\"}"));
        var shiftedStart = sideMotion.deepCopy();
        shiftedStart.getAsJsonArray("paths").get(0).getAsJsonObject().getAsJsonArray("end").set(0,new com.google.gson.JsonPrimitive(0));
        shiftedStart.getAsJsonArray("paths").get(0).getAsJsonObject().getAsJsonArray("start")
                .set(0,com.google.gson.JsonParser.parseString("{\"parameter\":\"side\"}"));
        String fixedDefaultLifetime = eligible.replace(
                "\"element_lifetime_seconds\": {\"parameter\": \"range\", \"divisor\": \"speed\"}",
                "\"element_lifetime_seconds\": 2.0");

        assertAll("Only the fixed, straight, one-shot projectile may infer air_tunnel",
                () -> assertEquals("subtle_realistic", preset.apply(profileWithoutKind)),
                () -> assertEquals("subtle_realistic", preset.apply(kindWithoutProfile)),
                () -> assertEquals("subtle_realistic", preset.apply(runtimeRange)),
                () -> assertEquals("subtle_realistic", preset.apply(scaled)),
                () -> assertEquals("subtle_realistic", preset.apply(wrongLifetime)),
                () -> assertEquals("subtle_realistic", preset.apply(repeated)),
                () -> assertEquals("subtle_realistic", preset.apply(animated)),
                () -> assertEquals("subtle_realistic", preset.apply(particles)),
                () -> assertEquals("subtle_realistic", preset.apply(nonSimpleCompletion)),
                () -> assertEquals("subtle_realistic", preset.apply(withTransition)),
                () -> assertEquals("subtle_realistic", preset.apply(sideMotion.toString())),
                () -> assertEquals("subtle_realistic", preset.apply(shiftedStart.toString())),
                () -> assertEquals("subtle_realistic", preset.apply(fixedDefaultLifetime)));

        var malformedComposition = com.google.gson.JsonParser.parseString(eligible).getAsJsonObject();
        malformedComposition.getAsJsonObject("composition").remove("phases");
        assertThrows(CoreException.class, () -> VdfLoader.load(malformedComposition.toString()));

        String explicitScaled = scaled.replace("\"enabled\": true", "\"enabled\": true, \"preset\": \"air_tunnel\"");
        assertEquals("air_tunnel", preset.apply(explicitScaled),
                "Authored presets remain explicit; runtime validation decides whether this shape can play");

        String jsonBillboardProjectile = eligible
                .replace("\"kind\": \"SPHERE\", \"radius\": 0.5", "\"kind\": \"BILLBOARD\"");
        assertEquals("subtle_realistic", preset.apply(jsonBillboardProjectile));
    }

    @Test
    void testAirTunnelOverridesParsingAndDefaultEquivalence() {
        String base = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_overrides",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel"
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        // 1. Without overrides.air_tunnel -> null
        Model.Definition defWithout = VdfLoader.load(base);
        assertNull(defWithout.components().get("head").aerodynamics().airTunnel());

        // 2. Empty object {} -> equals AirTunnelSpec.DEFAULT
        String withEmpty = base.replace("\"preset\": \"air_tunnel\"", "\"preset\": \"air_tunnel\", \"overrides\": {\"air_tunnel\": {}}");
        Model.Definition defEmpty = VdfLoader.load(withEmpty);
        AirTunnelSpec specEmpty = defEmpty.components().get("head").aerodynamics().airTunnel();
        assertNotNull(specEmpty);
        assertEquals(AirTunnelSpec.DEFAULT, specEmpty);

        // 3. Explicit defaults -> equals AirTunnelSpec.DEFAULT
        String withExplicitDefaults = base.replace("\"preset\": \"air_tunnel\"", """
                "preset": "air_tunnel",
                "overrides": {
                  "air_tunnel": {
                    "wake_count": 8,
                    "sheath_front_ratio": 1.1666666666666667,
                    "sheath_rear_ratio": 1.7619047619047619,
                    "sheath_radius_scale": 1.0,
                    "sheath_opacity_scale": 1.0
                  }
                }""");
        Model.Definition defExplicit = VdfLoader.load(withExplicitDefaults);
        AirTunnelSpec specExplicit = defExplicit.components().get("head").aerodynamics().airTunnel();
        assertNotNull(specExplicit);
        assertEquals(8, specExplicit.wakeCount());
        assertEquals(1.0, specExplicit.sheathRadiusScale(), 1e-12);
        assertEquals(1.0, specExplicit.sheathOpacityScale(), 1e-12);

        // 4. Partial override: only wake_count
        String withWakeCount = base.replace("\"preset\": \"air_tunnel\"", """
                "preset": "air_tunnel",
                "overrides": {
                  "air_tunnel": {
                    "wake_count": 5
                  }
                }""");
        Model.Definition defPartial = VdfLoader.load(withWakeCount);
        AirTunnelSpec specPartial = defPartial.components().get("head").aerodynamics().airTunnel();
        assertNotNull(specPartial);
        assertEquals(5, specPartial.wakeCount());
        assertEquals(AirTunnelSpec.DEFAULT.sheathFrontRatio(), specPartial.sheathFrontRatio(), 1e-12);
        assertEquals(AirTunnelSpec.DEFAULT.sheathRearRatio(), specPartial.sheathRearRatio(), 1e-12);
        assertEquals(AirTunnelSpec.DEFAULT.sheathRadiusScale(), specPartial.sheathRadiusScale(), 1e-12);
        assertEquals(AirTunnelSpec.DEFAULT.sheathOpacityScale(), specPartial.sheathOpacityScale(), 1e-12);

        // 5. Preserved across parameter binding / rebuild
        Model.Definition bound = VdfLoader.bind(defPartial, java.util.Map.of("range", 20.0, "speed", 10.0));
        AirTunnelSpec boundSpec = bound.components().get("head").aerodynamics().airTunnel();
        assertNotNull(boundSpec);
        assertEquals(5, boundSpec.wakeCount());
    }

    @Test
    void testAirTunnelOverridesValidationAndRejections() {
        String base = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_rejections",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "wake_count": 5
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        // Preset mismatch: preset is subtle_realistic but overrides.air_tunnel is declared
        String presetMismatch = base.replace("\"preset\": \"air_tunnel\"", "\"preset\": \"subtle_realistic\"");
        assertThrows(CoreException.class, () -> VdfLoader.load(presetMismatch));

        // Unknown preset + overrides.air_tunnel
        String unknownPreset = base.replace("\"preset\": \"air_tunnel\"", "\"preset\": \"unknown_preset\"");
        assertThrows(CoreException.class, () -> VdfLoader.load(unknownPreset));

        // Inferred air_tunnel preset without explicit preset keyword
        String inferredWithOverride = base.replace("\"preset\": \"air_tunnel\",", "");
        Model.Definition defInferred = VdfLoader.load(inferredWithOverride);
        assertEquals("air_tunnel", defInferred.components().get("head").aerodynamics().preset());
        assertEquals(5, defInferred.components().get("head").aerodynamics().airTunnel().wakeCount());

        // Invalid key in air_tunnel
        String unknownKey = base.replace("\"wake_count\": 5", "\"wake_count\": 5, \"unknown_key\": 1");
        assertThrows(CoreException.class, () -> VdfLoader.load(unknownKey));

        // Fractional wake_count
        String fractionalCount = base.replace("\"wake_count\": 5", "\"wake_count\": 2.5");
        assertThrows(CoreException.class, () -> VdfLoader.load(fractionalCount));
        String fractionalCountMicro = base.replace("\"wake_count\": 5", "\"wake_count\": 2.0000000000000000001");
        var exMicro = assertThrows(CoreException.class, () -> VdfLoader.load(fractionalCountMicro));
        assertEquals("CORE_INTEGER", exMicro.code());

        // Direct model instantiation rejects preset mismatch
        var exModel = assertThrows(CoreException.class, () -> new Model.AerodynamicsSpec(
                true, "subtle_realistic", Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, AirTunnelSpec.DEFAULT));
        assertEquals("CORE_AERODYNAMICS_VALIDATION", exModel.code());

        // Out of range wake_count (< 2 or > 64)
        String countTooLow = base.replace("\"wake_count\": 5", "\"wake_count\": 1");
        assertThrows(CoreException.class, () -> VdfLoader.load(countTooLow));
        String countTooHigh = base.replace("\"wake_count\": 5", "\"wake_count\": 65");
        assertThrows(CoreException.class, () -> VdfLoader.load(countTooHigh));

        // Out of range ratios and scales
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_front_ratio\": 0.0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_front_ratio\": 16.1")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_rear_ratio\": 0.0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_rear_ratio\": 16.1")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_radius_scale\": 0.0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_radius_scale\": 8.1")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_opacity_scale\": -0.1")));
        assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_count\": 5", "\"sheath_opacity_scale\": 8.1")));

        // enabled: false + preset air_tunnel retains valid spec without enabling aero
        String disabledWithSpec = base.replace("\"enabled\": true", "\"enabled\": false");
        Model.Definition defDisabled = VdfLoader.load(disabledWithSpec);
        assertFalse(defDisabled.components().get("head").aerodynamics().enabled());
        assertEquals("air_tunnel", defDisabled.components().get("head").aerodynamics().preset());
        assertNotNull(defDisabled.components().get("head").aerodynamics().airTunnel());
        assertEquals(5, defDisabled.components().get("head").aerodynamics().airTunnel().wakeCount());
    }

    @Test
    void testPhase2SixNewKeysSupported() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_phase2",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "wake_count": 5,
                        "sheath_front_ratio": 1.3,
                        "sheath_rear_ratio": 1.2,
                        "sheath_radius_scale": 1.1,
                        "sheath_opacity_scale": 0.7,
                        "wake_radius_start_ratio": 1.6,
                        "wake_radius_end_ratio": 3.2,
                        "wake_expansion_start_seconds": 0.0,
                        "wake_expansion_end_seconds": 0.8,
                        "wake_fade_start_after_flight_seconds": 0.1,
                        "wake_fade_end_after_flight_seconds": 1.1
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var spec = def.components().get("head").aerodynamics().airTunnel();
        assertNotNull(spec);
        assertEquals(5, spec.wakeCount());
        assertEquals(1.3, spec.sheathFrontRatio(), 1e-12);
        assertEquals(1.2, spec.sheathRearRatio(), 1e-12);
        assertEquals(1.1, spec.sheathRadiusScale(), 1e-12);
        assertEquals(0.7, spec.sheathOpacityScale(), 1e-12);
        assertEquals(1.6, spec.wakeRadiusStartRatio(), 1e-12);
        assertEquals(3.2, spec.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.0, spec.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.8, spec.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.1, spec.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(1.1, spec.wakeFadeEndAfterFlightSeconds(), 1e-12);

        var bound = VdfLoader.bind(def, java.util.Map.of("range", 20.0, "speed", 10.0));
        assertEquals(spec, bound.components().get("head").aerodynamics().airTunnel(),
                "Structural parameter rebinding must preserve all eleven resolved air-tunnel fields");

        // Partial override: only 6 new fields specified
        String partialJson = json
                .replace("\"wake_count\": 5,\n", "")
                .replace("\"sheath_front_ratio\": 1.3,\n", "")
                .replace("\"sheath_rear_ratio\": 1.2,\n", "")
                .replace("\"sheath_radius_scale\": 1.1,\n", "")
                .replace("\"sheath_opacity_scale\": 0.7,\n", "");
        var defPartial = VdfLoader.load(partialJson);
        var specPartial = defPartial.components().get("head").aerodynamics().airTunnel();
        assertNotNull(specPartial);
        assertEquals(8, specPartial.wakeCount());
        assertEquals(0.49 / 0.42, specPartial.sheathFrontRatio(), 1e-12);
        assertEquals(0.74 / 0.42, specPartial.sheathRearRatio(), 1e-12);
        assertEquals(1.0, specPartial.sheathRadiusScale(), 1e-12);
        assertEquals(1.0, specPartial.sheathOpacityScale(), 1e-12);
        assertEquals(1.6, specPartial.wakeRadiusStartRatio(), 1e-12);
        assertEquals(3.2, specPartial.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.0, specPartial.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.8, specPartial.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.1, specPartial.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(1.1, specPartial.wakeFadeEndAfterFlightSeconds(), 1e-12);

        var boundPartial = VdfLoader.bind(defPartial, java.util.Map.of("range", 20.0, "speed", 10.0));
        assertEquals(specPartial, boundPartial.components().get("head").aerodynamics().airTunnel(),
                "Rebinding a partial override must preserve defaults and all authored Phase 2 values");
    }

    @Test
    void testPhase2ValidationRejectsInvalidValues() {
        String base = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_val",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "wake_radius_start_ratio": 2.0,
                        "wake_radius_end_ratio": 2.6,
                        "wake_expansion_start_seconds": 0.02,
                        "wake_expansion_end_seconds": 0.42,
                        "wake_fade_start_after_flight_seconds": 0.19,
                        "wake_fade_end_after_flight_seconds": 0.53
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        // wake_radius_start_ratio bounds (0 < x <= 8)
        var ex0 = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_radius_start_ratio\": 2.0", "\"wake_radius_start_ratio\": 0.0")));
        assertEquals("CORE_RANGE", ex0.code());
        assertEquals("components.head.aerodynamics.overrides.air_tunnel.wake_radius_start_ratio", ex0.path());

        var exMax = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_radius_start_ratio\": 2.0", "\"wake_radius_start_ratio\": 8.001")));
        assertEquals("CORE_RANGE", exMax.code());

        // wake_radius_end_ratio must be >= wake_radius_start_ratio and <= 8.0
        var exEndLess = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_radius_end_ratio\": 2.6", "\"wake_radius_end_ratio\": 1.9")));
        assertEquals("CORE_RANGE", exEndLess.code());
        assertEquals("components.head.aerodynamics.overrides.air_tunnel.wake_radius_end_ratio", exEndLess.path());

        // wake_radius_end_ratio == wake_radius_start_ratio is valid
        var defEqualRadius = VdfLoader.load(base.replace("\"wake_radius_end_ratio\": 2.6", "\"wake_radius_end_ratio\": 2.0"));
        assertEquals(2.0, defEqualRadius.components().get("head").aerodynamics().airTunnel().wakeRadiusEndRatio(), 1e-12);

        // wake_expansion_start_seconds: [0, end)
        var exExpNeg = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_expansion_start_seconds\": 0.02", "\"wake_expansion_start_seconds\": -0.01")));
        assertEquals("CORE_RANGE", exExpNeg.code());
        var exExpOrder = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_expansion_start_seconds\": 0.02", "\"wake_expansion_start_seconds\": 0.42")));
        assertEquals("CORE_RANGE", exExpOrder.code());

        // wake_expansion_end_seconds: (start, 10]
        var exExpEndMax = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_expansion_end_seconds\": 0.42", "\"wake_expansion_end_seconds\": 10.001")));
        assertEquals("CORE_RANGE", exExpEndMax.code());

        // wake_fade_start_after_flight_seconds: [0, end)
        var exFadeNeg = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_fade_start_after_flight_seconds\": 0.19", "\"wake_fade_start_after_flight_seconds\": -0.01")));
        assertEquals("CORE_RANGE", exFadeNeg.code());
        var exFadeOrder = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_fade_start_after_flight_seconds\": 0.19", "\"wake_fade_start_after_flight_seconds\": 0.53")));
        assertEquals("CORE_RANGE", exFadeOrder.code());

        // wake_fade_end_after_flight_seconds: (start, 10]
        var exFadeEndMax = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"wake_fade_end_after_flight_seconds\": 0.53", "\"wake_fade_end_after_flight_seconds\": 10.001")));
        assertEquals("CORE_RANGE", exFadeEndMax.code());

        String[] phaseTwoKeys = {
                "wake_radius_start_ratio", "wake_radius_end_ratio",
                "wake_expansion_start_seconds", "wake_expansion_end_seconds",
                "wake_fade_start_after_flight_seconds", "wake_fade_end_after_flight_seconds"
        };
        String[] defaultLiterals = {"2.0", "2.6", "0.02", "0.42", "0.19", "0.53"};
        for (int i = 0; i < phaseTwoKeys.length; i++) {
            String key = phaseTwoKeys[i];
            String authoredValue = defaultLiterals[i];
            String field = "\"" + key + "\": " + authoredValue;
            String path = "components.head.aerodynamics.overrides.air_tunnel." + key;
            for (String invalidJsonValue : new String[]{"null", "\"1.0\"", "true"}) {
                String malformed = base.replace(field, "\"" + key + "\": " + invalidJsonValue);
                var ex = assertThrows(CoreException.class, () -> VdfLoader.load(malformed),
                        key + " must reject " + invalidJsonValue);
                assertEquals("CORE_NUMBER", ex.code(), key + " / " + invalidJsonValue);
                assertEquals(path, ex.path(), key + " / " + invalidJsonValue);
            }

            // A valid JSON numeric token can still overflow when represented as a double.
            String nonFiniteNumber = base.replace(field, "\"" + key + "\": 1e309");
            var exNonFinite = assertThrows(CoreException.class, () -> VdfLoader.load(nonFiniteNumber),
                    key + " must reject a numeric token that overflows to infinity");
            assertEquals("CORE_NUMBER", exNonFinite.code(), key + " / 1e309");
            assertEquals("$.components[0].aerodynamics.overrides.air_tunnel." + key,
                    exNonFinite.path(), key + " / 1e309");
        }
    }

    @Test
    void testPhase3GroundCompressionKeysSupported() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_ground_phase3",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "ground": {
                          "enabled": true,
                          "width_scale": 1.4,
                          "surface_relief_scale": 1.5,
                          "opacity_scale": 0.8,
                          "recovery_seconds": 4.0
                        }
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        assertNotNull(def);
        var head = def.components().get("head");
        assertNotNull(head);
        var aero = head.aerodynamics();
        assertTrue(aero.enabled());
        assertEquals("air_tunnel", aero.preset());
        var airTunnel = aero.airTunnel();
        assertNotNull(airTunnel);
        var ground = airTunnel.ground();
        assertNotNull(ground);
        assertTrue(ground.enabled());
        assertEquals(1.4, ground.widthScale(), 1e-12);
        assertEquals(1.5, ground.surfaceReliefScale(), 1e-12);
        assertEquals(0.8, ground.opacityScale(), 1e-12);
        assertEquals(4.0, ground.recoverySeconds(), 1e-12);
    }

    @Test
    void testGroundCompressionDefaultsAndPartialOverrides() {
        String base = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_ground_defaults",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "ground": {}
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;
        var defEmpty = VdfLoader.load(base);
        assertEquals(GroundCompressionSpec.DEFAULT,
                defEmpty.components().get("head").aerodynamics().airTunnel().ground());

        // Partial override
        String partial = base.replace("\"ground\": {}", "\"ground\": { \"enabled\": false, \"width_scale\": 1.8 }");
        var defPartial = VdfLoader.load(partial);
        var partialGround = defPartial.components().get("head").aerodynamics().airTunnel().ground();
        assertFalse(partialGround.enabled());
        assertEquals(1.8, partialGround.widthScale(), 1e-12);
        assertEquals(GroundCompressionSpec.DEFAULT.surfaceReliefScale(), partialGround.surfaceReliefScale(), 1e-12);
        assertEquals(GroundCompressionSpec.DEFAULT.opacityScale(), partialGround.opacityScale(), 1e-12);
        assertEquals(GroundCompressionSpec.DEFAULT.recoverySeconds(), partialGround.recoverySeconds(), 1e-12);
    }

    @Test
    void testGroundCompressionValidationAndRejections() {
        String base = """
            {
              "vdf_version": 1,
              "id": "test:air_tunnel_ground_rejections",
              "metadata": {"effect_kind": "PROJECTILE", "procedural_profile": "runrender:straight_projectile"},
              "parameters": {
                "range": {"default": 12.0, "min": 0.0, "max": 128.0, "mutability": "STRUCTURAL"},
                "speed": {"default": 6.0, "min": 0.1, "max": 128.0, "mutability": "STRUCTURAL"}
              },
              "paths": [{"id": "flight", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, {"parameter": "range"}]}],
              "geometries": [{"id": "s", "kind": "SPHERE", "radius": 0.42}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "head", "role": "CORE", "geometry": "s", "material": "m", "path": "flight",
                  "scale": [1, 1, 1], "drivers": [],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}},
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "air_tunnel",
                    "overrides": {
                      "air_tunnel": {
                        "ground": {
                          "width_scale": 1.0,
                          "surface_relief_scale": 1.0,
                          "opacity_scale": 1.0,
                          "recovery_seconds": 2.5
                        }
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

        // Unknown key in ground
        var exUnknown = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"recovery_seconds\": 2.5", "\"recovery_seconds\": 2.5, \"extra\": 1")));
        assertEquals("CORE_UNKNOWN_FIELD", exUnknown.code());
        assertEquals("components.head.aerodynamics.overrides.air_tunnel.ground.extra", exUnknown.path());

        // enabled non-boolean
        var exBool = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"width_scale\": 1.0", "\"enabled\": \"true\", \"width_scale\": 1.0")));
        assertEquals("CORE_TYPE", exBool.code());
        assertEquals("components.head.aerodynamics.overrides.air_tunnel.ground.enabled", exBool.path());

        // width_scale bounds: [0.5, 2.0]
        var exWidthLow = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"width_scale\": 1.0", "\"width_scale\": 0.49")));
        assertEquals("CORE_RANGE", exWidthLow.code());
        var exWidthHigh = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"width_scale\": 1.0", "\"width_scale\": 2.01")));
        assertEquals("CORE_RANGE", exWidthHigh.code());

        // surface_relief_scale bounds: [0, 2.0]
        var exReliefNeg = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"surface_relief_scale\": 1.0", "\"surface_relief_scale\": -0.01")));
        assertEquals("CORE_RANGE", exReliefNeg.code());
        var exReliefHigh = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"surface_relief_scale\": 1.0", "\"surface_relief_scale\": 2.01")));
        assertEquals("CORE_RANGE", exReliefHigh.code());

        // opacity_scale bounds: [0, 2.0]
        var exOpacityNeg = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"opacity_scale\": 1.0", "\"opacity_scale\": -0.01")));
        assertEquals("CORE_RANGE", exOpacityNeg.code());
        var exOpacityHigh = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"opacity_scale\": 1.0", "\"opacity_scale\": 2.01")));
        assertEquals("CORE_RANGE", exOpacityHigh.code());

        // recovery_seconds bounds: [0.10, 10.0]
        var exRecovLow = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"recovery_seconds\": 2.5", "\"recovery_seconds\": 0.09")));
        assertEquals("CORE_RANGE", exRecovLow.code());
        var exRecovHigh = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"recovery_seconds\": 2.5", "\"recovery_seconds\": 10.01")));
        assertEquals("CORE_RANGE", exRecovHigh.code());

        // Overflow / non-finite
        var exOverflow = assertThrows(CoreException.class, () -> VdfLoader.load(base.replace("\"recovery_seconds\": 2.5", "\"recovery_seconds\": 1e309")));
        assertEquals("CORE_NUMBER", exOverflow.code());
    }
}
