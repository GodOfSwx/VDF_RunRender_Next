package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Task 1: Aerodynamic Snapshot Transportation Tests")
class AerodynamicSnapshotTransportationTest {

    @Test
    @DisplayName("Subtle realistic preset defaults propagate cleanly to AerodynamicSnapshot")
    void testPresetDefaultsPropagateToSnapshot() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:subtle_preset",
          "default_parameters": {
            "sound_speed": 343.0
          },
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
          ],
          "paths": [
            { "id": "p_lin", "kind": "LINEAR", "start": [0, 0, 0], "end": [0, 0, 50] }
          ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "scale": [1.0, 1.0, 1.0],
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "subtle_realistic"
              }
            }
          ],
          "composition": {
            "initial_phase": "flight",
            "phases": [
              { "id": "flight", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertEquals(0.8, instance.visualScaleRadius, 1e-6);
        assertEquals(0.8, instance.visualScaleLength, 1e-6);
        assertEquals(0.7f, instance.visualRimBrightness, 1e-6f);
        assertEquals(0.6f, instance.visualEdgeSharpness, 1e-6f);
        assertEquals(2.0f, instance.visualDecayPower, 1e-6f);
        assertEquals(1, instance.stylePresetOrdinal);

        instance.tick(0.05);
        instance.prepareRender(1.0f);

        assertNotNull(instance.aerodynamicMailbox);
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(0.8, snapshot.visualScaleRadius, 1e-6);
        assertEquals(0.8, snapshot.visualScaleLength, 1e-6);
        assertEquals(0.7f, snapshot.visualRimBrightness, 1e-6f);
        assertEquals(0.6f, snapshot.visualEdgeSharpness, 1e-6f);
        assertEquals(2.0f, snapshot.visualDecayPower, 1e-6f);
        assertEquals(1, snapshot.stylePresetOrdinal);
    }

    @Test
    @DisplayName("Authored overrides take precedence over preset defaults in snapshot")
    void testAuthoredOverridesTakePrecedenceOverPreset() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:kinetic_overrides",
          "default_parameters": {
            "sound_speed": 343.0
          },
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
          ],
          "paths": [
            { "id": "p_lin", "kind": "LINEAR", "start": [0, 0, 0], "end": [0, 0, 50] }
          ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "scale": [1.0, 1.0, 1.0],
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "heavy_kinetic",
                "overrides": {
                  "scale_radius": 1.8,
                  "scale_length": 2.2,
                  "rim_brightness": 2.5,
                  "edge_sharpness": 0.5
                }
              }
            }
          ],
          "composition": {
            "initial_phase": "flight",
            "phases": [
              { "id": "flight", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertEquals(1.8, instance.visualScaleRadius, 1e-6);
        assertEquals(2.2, instance.visualScaleLength, 1e-6);
        assertEquals(2.5f, instance.visualRimBrightness, 1e-6f);
        assertEquals(0.5f, instance.visualEdgeSharpness, 1e-6f);
        assertEquals(1.0f, instance.visualDecayPower, 1e-6f); // Heavy kinetic default decayPower
        assertEquals(2, instance.stylePresetOrdinal);

        instance.tick(0.05);
        instance.prepareRender(1.0f);

        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(1.8, snapshot.visualScaleRadius, 1e-6);
        assertEquals(2.2, snapshot.visualScaleLength, 1e-6);
        assertEquals(2.5f, snapshot.visualRimBrightness, 1e-6f);
        assertEquals(0.5f, snapshot.visualEdgeSharpness, 1e-6f);
        assertEquals(1.0f, snapshot.visualDecayPower, 1e-6f);
        assertEquals(2, snapshot.stylePresetOrdinal);
    }

    @Test
    @DisplayName("Legacy adaptive preset bitwise preserves historical values")
    void testLegacyAdaptivePreservesHistoricalSnapshotValues() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_adaptive",
          "default_parameters": {
            "sound_speed": 343.0,
            "aerodynamic_enabled": 1.0
          },
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
          ],
          "paths": [
            { "id": "p_lin", "kind": "LINEAR", "start": [0, 0, 0], "end": [0, 0, 50] }
          ],
          "components": [
            {
              "id": "head",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "scale": [1.0, 1.0, 1.0],
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "flight",
            "phases": [
              { "id": "flight", "components": ["head"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertEquals(1.0, instance.visualScaleRadius, 1e-6);
        assertEquals(1.0, instance.visualScaleLength, 1e-6);
        assertEquals(1.0f, instance.visualRimBrightness, 1e-6f);
        assertEquals(1.0f, instance.visualEdgeSharpness, 1e-6f);
        assertEquals(1.0f, instance.visualDecayPower, 1e-6f);
        assertEquals(0, instance.stylePresetOrdinal);

        instance.tick(0.05);
        instance.prepareRender(1.0f);

        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(1.0, snapshot.visualScaleRadius, 1e-6);
        assertEquals(1.0, snapshot.visualScaleLength, 1e-6);
        assertEquals(1.0f, snapshot.visualRimBrightness, 1e-6f);
        assertEquals(1.0f, snapshot.visualEdgeSharpness, 1e-6f);
        assertEquals(1.0f, snapshot.visualDecayPower, 1e-6f);
        assertEquals(0, snapshot.stylePresetOrdinal);
    }
}
