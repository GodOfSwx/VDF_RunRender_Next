package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class AerodynamicFrozenBirthTest {

    private static final String JSON_FROZEN_BIRTH = """
        {
          "vdf_version": 1,
          "id": "test:frozen_birth_verify",
          "default_parameters": {
            "sound_speed": 100.0,
            "wake_spacing": 2.0,
            "wake_max_lifetime": 0.5,
            "wake_max_slots": 16,
            "wake_max_spawns_per_tick": 8,
            "wake_teleport_threshold": 500.0
          },
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
          ],
          "paths": [
            {
              "id": "flight_path",
              "kind": "LINEAR",
              "start": [0, 0, 0],
              "end": [0, 0, 1000]
            }
          ],
          "components": [
            {
              "id": "projectile_core",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "flight_path",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "heavy_kinetic"
              }
            }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [
              {
                "id": "p",
                "components": ["projectile_core"],
                "completion": { "kind": "ALL_COMPONENTS" }
              }
            ],
            "transitions": []
          }
        }
        """;

    @Test
    void testPulseRetainsBirthStateAcrossDecelerationAndDynamicChanges() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:frozen_birth_authoritative",
              "default_parameters": {
                "sound_speed": 100.0,
                "wake_spacing": 2.0,
                "wake_max_lifetime": 0.5,
                "wake_max_slots": 16,
                "wake_max_spawns_per_tick": 8,
                "wake_teleport_threshold": 500.0
              },
              "materials": [
                { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
              ],
              "geometries": [
                { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
              ],
              "paths": [
                {
                  "id": "flight_path",
                  "kind": "LINEAR",
                  "start": [0, 0, 0],
                  "end": [0, 0, 1000]
                }
              ],
              "components": [
                {
                  "id": "projectile_core",
                  "role": "CORE",
                  "geometry": "sphere",
                  "material": "m",
                  "path": "flight_path",
                  "drivers": [
                    {
                      "property": "transform.scale",
                      "clock": "PHASE_TIME",
                      "vec3_keys": [
                        { "time": 0.0, "value": [1.0, 1.0, 1.0] },
                        { "time": 0.1, "value": [3.0, 3.0, 3.0] }
                      ]
                    }
                  ],
                  "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "heavy_kinetic"
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  {
                    "id": "p",
                    "components": ["projectile_core"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 201L);

        // Tick 1 (t: 0.0 -> 0.05):
        // Scale at t=0.05 is 1.0 + 2.0 * 0.5 = 2.0. Base radius = 1.0 * 2.0 = 2.0
        instance.tick(0.05);

        var coord = instance.wakePlayback.coordinator();
        assertNotNull(coord);
        assertTrue(coord.getActiveDomeCount() > 0, "Should have spawned active domes during Tick 1");

        int domeTick1 = -1;
        for (int i = 0; i < coord.getMaxSlots(); i++) {
            if (coord.isDomeActive(i)) {
                domeTick1 = i;
                break;
            }
        }
        assertTrue(domeTick1 >= 0);

        float birthMach1 = coord.getDomeMach(domeTick1);
        float birthRadius1 = coord.getDomeBaseRadius(domeTick1);
        ShockRegime birthRegime1 = coord.getDomeShockRegime(domeTick1);
        float birthDirZ1 = coord.getDomeDirZ(domeTick1);

        assertEquals(2.0f, birthRadius1, 1e-3f, "Tick 1 dome base radius must match scale at t=0.05 (2.0)");
        assertEquals(ShockRegime.DETACHED_BOW, birthRegime1);
        assertEquals(1.0f, birthDirZ1, 1e-4f);

        // Tick 2 (t: 0.05 -> 0.10):
        // Scale at t=0.10 is 3.0. Base radius = 1.0 * 3.0 = 3.0
        instance.tick(0.05);

        // Find the newly spawned dome in Tick 2 (highest sequence ID)
        int domeTick2 = -1;
        long maxSeq = -1;
        for (int i = 0; i < coord.getMaxSlots(); i++) {
            if (coord.isDomeActive(i) && coord.getDomeBirthSequenceId(i) > maxSeq) {
                maxSeq = coord.getDomeBirthSequenceId(i);
                domeTick2 = i;
            }
        }
        assertTrue(domeTick2 >= 0, "Tick 2 must spawn another active dome");
        assertTrue(coord.getDomeBirthSequenceId(domeTick2) > coord.getDomeBirthSequenceId(domeTick1),
                "Tick 2 dome must have higher sequence ID than Tick 1 dome");

        float birthRadius2 = coord.getDomeBaseRadius(domeTick2);
        assertEquals(3.0f, birthRadius2, 1e-3f, "Tick 2 dome base radius must match scale at t=0.10 (3.0)");

        // INVARIANT VERIFICATION:
        // Tick 1 dome in slot domeTick1 must have maintained its EXACT birth properties!
        assertTrue(coord.isDomeActive(domeTick1), "Tick 1 dome must still be active");
        assertEquals(birthMach1, coord.getDomeMach(domeTick1), 1e-6f,
                "Tick 1 dome frozen birth Mach must NOT be altered by subsequent ticks");
        assertEquals(birthRadius1, coord.getDomeBaseRadius(domeTick1), 1e-6f,
                "Tick 1 dome frozen birth radius must remain 2.0 despite scale expanding to 3.0 in Tick 2");
        assertEquals(birthRegime1, coord.getDomeShockRegime(domeTick1),
                "Tick 1 dome frozen shock regime must not be altered");
        assertEquals(birthDirZ1, coord.getDomeDirZ(domeTick1), 1e-6f,
                "Tick 1 dome frozen direction must not be altered");
    }

    @Test
    void testNaturalExpirationLingeringTail() {
        // Component lifetime is 0.05s. It naturally expires after Tick 1.
        String json = """
            {
              "vdf_version": 1,
              "id": "test:natural_expiration_tail",
              "default_parameters": {
                "sound_speed": 100.0,
                "wake_spacing": 2.0,
                "wake_max_lifetime": 0.15,
                "wake_max_slots": 16,
                "wake_max_spawns_per_tick": 8,
                "wake_teleport_threshold": 500.0
              },
              "materials": [
                { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
              ],
              "geometries": [
                { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
              ],
              "paths": [
                { "id": "flight_path", "kind": "LINEAR", "start": [0, 0, 0], "end": [0, 0, 20] }
              ],
              "components": [
                {
                  "id": "projectile_core",
                  "role": "CORE",
                  "geometry": "sphere",
                  "material": "m",
                  "path": "flight_path",
                  "drivers": [],
                  "emission": { "burst_count": 1, "element_lifetime_seconds": 0.05 },
                  "aerodynamics": { "enabled": true, "preset": "heavy_kinetic" }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  { "id": "p", "components": ["projectile_core"], "completion": { "kind": "ALL_COMPONENTS" } }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 202L);

        // Tick 1: Component is active and spawns wake
        instance.tick(0.05);
        var coord = instance.wakePlayback.coordinator();
        assertTrue(coord.getActiveDomeCount() > 0, "Domes must be active after Tick 1");

        // Component has reached element_lifetime_seconds = 0.05 and naturally expires
        assertFalse(instance.isBoundComponentAlive(instance.current), "Bound component should be expired");

        // Tick 2: Component is dead, NO forced stop() called. Lingering tail must continue living!
        instance.tick(0.05);
        assertTrue(instance.wakePlayback.hasActiveTail(), "Lingering tail must be active during natural decay");
        assertTrue(coord.getActiveDomeCount() > 0, "Domes must remain active and decaying within max_lifetime");

        // Tick 3: Advance to t=0.20 where coordinator active domes reach max_lifetime
        instance.tick(0.10);
        assertEquals(0, coord.getActiveDomeCount(), "Coordinator active domes expired at max_lifetime");

        // Tick 4: Advance past presentation history eviction window to t=0.30
        instance.tick(0.10);
        assertFalse(instance.wakePlayback.hasActiveTail(), "Lingering tail finishes after all history evicts");
        assertTrue(instance.isFinished(), "Instance finishes naturally once lingering tail expires");
    }

    @Test
    void testForcedStopCleansPresentationHistory() {
        var def = VdfLoader.load(JSON_FROZEN_BIRTH);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 203L);

        // Tick to spawn wake
        instance.tick(0.05);
        var coord = instance.wakePlayback.coordinator();
        assertTrue(coord.getActiveDomeCount() > 0, "Domes must be active");

        // Forced stop (e.g. effect canceled or unloaded)
        instance.stop();

        // Contract: forced stop cleans up presentation history immediately
        assertEquals(0, coord.getActiveDomeCount(), "Force stop cleans up presentation history");
        assertFalse(instance.wakePlayback.hasActiveTail(), "Tail should be stopped on force stop");
    }
}
