package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Task 2: Runtime Production Spacing Tests")
class WakeProductionSpacingTest {

    @Test
    @DisplayName("Explicit pulse_interval_distance override takes highest priority in production path")
    void testProductionExplicitAbsoluteDistanceOverride() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:spacing_abs",
          "default_parameters": { "sound_speed": 343.0 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "subtle_realistic",
                "overrides": {
                  "pulse_interval_distance": 6.0,
                  "pulse_spacing_body_factor": 2.0
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertNotNull(instance.wakePlayback);
        assertEquals(6.0, instance.wakePlayback.coordinator().spacing(), 1e-6);
        assertEquals(6.0, instance.wakePlayback.coordinator().calculatePulseSpacing(0.5, 10.0), 1e-6);
    }

    @Test
    @DisplayName("Body factor override scales physical diameter 2 * Rb in production path")
    void testProductionBodyFactorOverride() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:spacing_body",
          "default_parameters": { "sound_speed": 343.0 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "subtle_realistic",
                "overrides": {
                  "pulse_spacing_body_factor": 3.0
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertNotNull(instance.wakePlayback);
        // Base radius is 0.5 -> diameter = 1.0 -> factor 3.0 = 3.0m
        assertEquals(3.0, instance.wakePlayback.coordinator().spacing(), 1e-6);
        assertEquals(3.0, instance.wakePlayback.coordinator().calculatePulseSpacing(0.5, 10.0), 1e-6);
    }

    @Test
    @DisplayName("Visual scale_radius and scale_length do NOT alter physical pulse spacing")
    void testVisualScalesDoNotAlterPhysicalSpacing() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:spacing_invariance",
          "default_parameters": { "sound_speed": 343.0 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "subtle_realistic",
                "overrides": {
                  "scale_radius": 4.0,
                  "scale_length": 5.0
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertNotNull(instance.wakePlayback);
        // Physical radius is 0.5 (diameter 1.0). Subtle preset factor is 3.5 -> 3.5m.
        // Even though visual scale_radius is 4.0, physical spacing remains 3.5m!
        assertEquals(3.5, instance.wakePlayback.coordinator().spacing(), 1e-6);
        assertEquals(3.5, instance.wakePlayback.coordinator().calculatePulseSpacing(0.5, 10.0), 1e-6);
    }

    @Test
    @DisplayName("P1-02: Legacy adaptive spacing preserves max(5.0 * Rb, v * tauMin / budget) across velocities")
    void testLegacyAdaptiveSpacingAtMultipleVelocities() {
        // Base radius 1.0, sound speed 343.0, wake_spacing 1.0 (legacy parameter)
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_adaptive_speed",
          "metadata": { "procedural_profile": "runrender:aerodynamics" },
          "default_parameters": { "sound_speed": 343.0, "wake_spacing": 1.0 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,100] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 102L);

        assertNotNull(instance.wakePlayback);
        var coord = instance.wakePlayback.coordinator();

        // Must NOT have explicit absolute spacing override (was 1.0 block in P1-02 bug)
        assertEquals(0.0, coord.explicitAbsoluteSpacing(), 1e-6, "Legacy wake_spacing must NOT become explicit absolute spacing override");

        // Velocity = 10 m/s: budgetSpacing = (10 * 0.20) / 8 = 0.25m < minGeometricSpacing (5.0 * 1.0 = 5.0m)
        // Expected spacing: 5.0 blocks (Codex confirmed counterexample)
        double spacingLowSpeed = coord.calculatePulseSpacing(1.0, 10.0);
        assertEquals(5.0, spacingLowSpeed, 1e-6, "Low velocity (10 m/s) with Rb=1.0 must produce 5.0m spacing");

        // Velocity = 300 m/s: budgetSpacing = (300 * 0.20) / 8 = 7.5m > minGeometricSpacing (5.0m)
        // Expected spacing: 7.5 blocks (governed by velocity budget)
        double spacingHighSpeed = coord.calculatePulseSpacing(1.0, 300.0);
        assertEquals(7.5, spacingHighSpeed, 1e-6, "High velocity (300 m/s) with Rb=1.0 must produce 7.5m adaptive budget spacing");
    }

    @Test
    @DisplayName("P1-02: Authored legacy wake_spacing != 1.0 does NOT override aerodynamic adaptive spacing")
    void testLegacyAuthoredWakeSpacingDoesNotBecomeV1AbsoluteOverride() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_authored_spacing",
          "metadata": { "procedural_profile": "runrender:aerodynamics" },
          "default_parameters": { "sound_speed": 100.0, "wake_spacing": 2.0 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,100] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 103L);

        assertNotNull(instance.wakePlayback);
        var coord = instance.wakePlayback.coordinator();

        // Even with authored wake_spacing: 2.0, explicitAbsoluteSpacing must remain 0.0
        assertEquals(0.0, coord.explicitAbsoluteSpacing(), 1e-6);
        assertEquals(5.0, coord.calculatePulseSpacing(1.0, 10.0), 1e-6);
    }

    @Test
    @DisplayName("Legacy non-aerodynamic wake honors authored wake_spacing for distance spawning")
    void testLegacyNonAerodynamicWakeHonorsAuthoredSpacing() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_non_aero_spacing",
          "default_parameters": { "wake_spacing": 2.5 },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "quad", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "quad",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 104L);

        assertNotNull(instance.wakePlayback);
        assertEquals(2.5, instance.wakePlayback.coordinator().spacing(), 1e-6, "Non-aerodynamic wake must preserve authored wake_spacing = 2.5m");
    }
}
