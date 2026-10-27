package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-G Phase 1 (v6) Lifecycle Regressions:
 * 1. Delayed activation (activation_seconds > 0): verifies CREATED status with age=0.0 before
 *    threshold, and ACTIVE status with age > 0.0 after threshold.
 * 2. Phase re-entry: verifies component age resets from 0.0 when transitioning into a phase
 *    that includes the component, rather than leaking cumulative effect time (effectTime - delay).
 * 3. Save / restore timeline determinism: verifies checkpoint capture and restore yields
 *    identical component sample age, progress, and status across ticks.
 */
class DistortionLifecycleRegressionTest {

    @Test
    void testDelayedActivationLifecycle() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:delayed_activation",
              "parameters": {},
              "paths": [],
              "geometries": [{"id": "g_quad", "kind": "BILLBOARD"}],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "delayed_comp",
                  "role": "CORE",
                  "geometry": "g_quad",
                  "material": "m_mat",
                  "activation_seconds": 0.5,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active_phase",
                "phases": [
                  {"id": "active_phase", "components": ["delayed_comp"], "completion": {"kind": "ALL_COMPONENTS"}}
                ],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 1001L);

        // Before any ticks (t = 0.0s < 0.5s)
        instance.sampleComponent(0, 0.0f);
        assertEquals(Model.ComponentStatus.CREATED, instance.sample.status);
        assertEquals(0.0, instance.sample.age, 1e-6);
        assertEquals(0.0, instance.sample.progress, 1e-6);

        // Tick to t = 0.2s (< 0.5s activation threshold)
        instance.tick(0.2);
        instance.sampleComponent(0, 0.0f);
        assertEquals(Model.ComponentStatus.CREATED, instance.sample.status);
        assertEquals(0.0, instance.sample.age, 1e-6);
        instance.sampleComponent(0, 1.0f);
        assertEquals(Model.ComponentStatus.CREATED, instance.sample.status);
        assertEquals(0.0, instance.sample.age, 1e-6);

        // Tick by 0.4s (cumulative t = 0.6s > 0.5s activation threshold)
        instance.tick(0.4);
        instance.sampleComponent(0, 1.0f);
        assertEquals(Model.ComponentStatus.ACTIVE, instance.sample.status);
        assertTrue(instance.sample.age > 0.0, "Sample age must be > 0.0 after activation threshold");
        assertEquals(0.1, instance.sample.age, 1e-3, "Sample age must be t - activation = 0.6 - 0.5 = 0.1");
        assertEquals(0.1 / 2.0, instance.sample.progress, 1e-3, "Progress must match age / lifetime");
    }

    @Test
    void testPhaseReEntryLifecycleAgeReset() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:phase_reentry",
              "parameters": {},
              "paths": [],
              "geometries": [{"id": "g_quad", "kind": "BILLBOARD"}],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "wave_comp",
                  "role": "CORE",
                  "geometry": "g_quad",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "phase_1",
                "phases": [
                  {"id": "phase_1", "components": ["wave_comp"], "completion": {"kind": "ALL_COMPONENTS"}},
                  {"id": "phase_2", "components": ["wave_comp"], "completion": {"kind": "ALL_COMPONENTS"}}
                ],
                "transitions": [
                  {"id": "t1", "from": "phase_1", "to": "phase_2", "trigger": {"kind": "TIME_REACHED", "seconds": 0.4}}
                ]
              }
            }
            """;

        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 1002L);

        // Tick in phase 1 (t = 0.25s)
        instance.tick(0.25);
        instance.sampleComponent(0, 1.0f);
        assertEquals(Model.ComponentStatus.ACTIVE, instance.sample.status);
        assertEquals(0.25, instance.sample.age, 1e-3);
        double phase1Age = instance.sample.age;

        // Tick across transition (advance by 0.25s -> cumulative t = 0.50s, phase 2 entered at 0.40s)
        // Phase 2 phaseTime is 0.10s
        instance.tick(0.25);
        instance.sampleComponent(0, 1.0f);
        assertEquals(Model.ComponentStatus.ACTIVE, instance.sample.status);
        assertTrue(instance.sample.age < phase1Age,
                "Age must reset upon phase re-entry, NOT continue accumulating cumulative effect time");
        assertEquals(0.10, instance.sample.age, 1e-3,
                "Sample age must be relative to new phase entry time (0.50 - 0.40 = 0.10)");
    }

    @Test
    void testSaveRestoreTimelineDeterminism() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:save_restore_determinism",
              "parameters": {},
              "paths": [],
              "geometries": [{"id": "g_quad", "kind": "BILLBOARD"}],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "test_comp",
                  "role": "CORE",
                  "geometry": "g_quad",
                  "material": "m_mat",
                  "activation_seconds": 0.1,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 1.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "main_phase",
                "phases": [
                  {"id": "main_phase", "components": ["test_comp"], "completion": {"kind": "ALL_COMPONENTS"}}
                ],
                "transitions": []
              }
            }
            """;

        var def = VdfLoader.load(json);

        // 1. Run baseline instance A: tick to checkpoint at t = 0.30s
        var instA = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 1003L);
        instA.tick(0.15);
        instA.tick(0.15); // t = 0.30s
        var checkpoint = instA.core().checkpoint();

        // Baseline advances to t = 0.40s
        instA.tick(0.10);

        float[] fractions = {0.0f, 0.25f, 0.5f, 0.75f, 1.0f};
        var expectedStatus = new Model.ComponentStatus[fractions.length];
        var expectedAgeBits = new long[fractions.length];
        var expectedProgressBits = new long[fractions.length];

        for (int i = 0; i < fractions.length; i++) {
            instA.sampleComponent(0, fractions[i]);
            expectedStatus[i] = instA.sample.status;
            expectedAgeBits[i] = Double.doubleToRawLongBits(instA.sample.age);
            expectedProgressBits[i] = Double.doubleToRawLongBits(instA.sample.progress);
        }

        // 2. Run instance B: tick to 0.30s, then diverge further past lifetime to t = 1.50s
        var instB = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 1003L);
        instB.tick(0.15);
        instB.tick(0.15); // t = 0.30s
        instB.tick(0.40); // diverged to t = 0.70s
        instB.tick(0.80); // diverged past lifetime (0.1 + 1.0 = 1.1s) to t = 1.50s

        // Verify that B has truly diverged before restore
        instB.sampleComponent(0, 1.0f);
        assertNotEquals(expectedStatus[fractions.length - 1], instB.sample.status,
                "Instance B status must have diverged to COMPLETED prior to restore");
        assertNotEquals(expectedAgeBits[fractions.length - 1], Double.doubleToRawLongBits(instB.sample.age),
                "Instance B age must have diverged prior to restore");

        // 3. Restore instance B back to checkpoint at t = 0.30s
        instB.restore(checkpoint);

        // Advance instance B from checkpoint by the exact same delta (0.10s -> t = 0.40s)
        instB.tick(0.10);

        // Verify bit-identical alignment across all interpolation fractions
        for (int i = 0; i < fractions.length; i++) {
            instB.sampleComponent(0, fractions[i]);
            assertEquals(expectedStatus[i], instB.sample.status,
                    "Status at fraction " + fractions[i] + " must match baseline");
            assertEquals(expectedAgeBits[i], Double.doubleToRawLongBits(instB.sample.age),
                    "Age bit pattern at fraction " + fractions[i] + " must match bit-for-bit");
            assertEquals(expectedProgressBits[i], Double.doubleToRawLongBits(instB.sample.progress),
                    "Progress bit pattern at fraction " + fractions[i] + " must match bit-for-bit");
        }
    }
}
