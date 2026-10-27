package dev.archetype.vfx.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class LifecycleAndContractTest {

    @Test
    void testFrameBufferContract() throws Exception {
        String json = Files.readString(Path.of("examples/golden_dome.vdf.json"));
        Model.Definition def = VdfLoader.load(json);
        CoreEffectInstance inst = CoreEffectInstance.start(def, new Model.Vec3(10, 0, 20));

        CoreEffectInstance.FrameBuffer fb = inst.newFrameBuffer();
        inst.snapshotInto(fb);

        assertEquals(def.metadata(), fb.metadata);
        assertNotNull(fb.metadata);
        assertEquals(Model.EffectKind.GENERIC, fb.metadata.effectKind());
        assertFalse(fb.isPaused);
        assertEquals(Model.EffectStatus.RUNNING, fb.status);
        assertTrue(fb.count > 0);

        for (int i = 0; i < fb.count; i++) {
            Model.Component comp = def.components().get(fb.ids[i]);
            assertNotNull(comp);
            assertEquals(comp.presentationRole(), fb.presentationRoles[i]);
            assertEquals(comp.geometry(), fb.geometries[i]);
            assertEquals(comp.material(), fb.materials[i]);
        }
    }

    @Test
    void testLifecycleStateMachine() throws Exception {
        String json = Files.readString(Path.of("examples/golden_dome.vdf.json"));
        Model.Definition def = VdfLoader.load(json);

        // 1. Create -> CREATED
        CoreEffectInstance inst = CoreEffectInstance.create(def, new Model.Vec3(10, 0, 20));
        assertEquals(Model.EffectStatus.CREATED, inst.status());
        assertFalse(inst.status().isTerminal());

        // advance while CREATED does not advance clocks
        inst.advance(0.5);
        assertEquals(0.0, inst.snapshot().effectTimeSeconds(), 1e-9);
        assertEquals(Model.EffectStatus.CREATED, inst.status());

        // 2. Start -> RUNNING
        inst.start();
        assertEquals(Model.EffectStatus.RUNNING, inst.status());
        assertTrue(inst.status().isActive());
        assertFalse(inst.status().isTerminal());

        // advance runs clocks
        inst.advance(0.5);
        assertEquals(0.5, inst.snapshot().effectTimeSeconds(), 1e-9);

        // 3. Pause -> PAUSED
        inst.pause();
        assertEquals(Model.EffectStatus.PAUSED, inst.status());
        assertTrue(inst.status().isActive());
        assertFalse(inst.status().isTerminal());

        CoreEffectInstance.FrameBuffer fb = inst.newFrameBuffer();
        inst.snapshotInto(fb);
        assertTrue(fb.isPaused);
        assertEquals(Model.EffectStatus.PAUSED, fb.status);

        // advance while PAUSED freezes clock
        inst.advance(0.5);
        assertEquals(0.5, inst.snapshot().effectTimeSeconds(), 1e-9);

        // 4. Resume -> RUNNING
        inst.resume();
        assertEquals(Model.EffectStatus.RUNNING, inst.status());
        inst.advance(0.5);
        assertEquals(1.0, inst.snapshot().effectTimeSeconds(), 1e-9);

        // 5. Stop -> STOPPED
        inst.stop();
        assertEquals(Model.EffectStatus.STOPPED, inst.status());
        assertTrue(inst.status().isTerminal());
        assertFalse(inst.status().isActive());

        // Stop on terminal is idempotent
        inst.stop();
        assertEquals(Model.EffectStatus.STOPPED, inst.status());

        // Advance on terminal throws CORE_TERMINAL
        CoreException ex = assertThrows(CoreException.class, () -> inst.advance(0.1));
        assertEquals("CORE_TERMINAL", ex.code());
    }

    @Test
    void testCancelLifecycle() throws Exception {
        String json = Files.readString(Path.of("examples/golden_dome.vdf.json"));
        Model.Definition def = VdfLoader.load(json);

        CoreEffectInstance inst = CoreEffectInstance.start(def);
        assertEquals(Model.EffectStatus.RUNNING, inst.status());

        inst.cancel();
        assertEquals(Model.EffectStatus.CANCELLED, inst.status());
        assertTrue(inst.status().isTerminal());
        assertFalse(inst.status().isActive());

        // Cancel is idempotent
        inst.cancel();
        assertEquals(Model.EffectStatus.CANCELLED, inst.status());

        // Signal on cancelled effect does not crash and returns CANCELLED snapshot
        Model.Snapshot snap = inst.signal("hit");
        assertEquals(Model.EffectStatus.CANCELLED, snap.status());
    }

    @Test
    void testSafeTerminalSignals() throws Exception {
        String json = Files.readString(Path.of("examples/golden_dome.vdf.json"));
        Model.Definition def = VdfLoader.load(json);

        CoreEffectInstance inst = CoreEffectInstance.start(def);
        // Advance to full completion (duration is 3.6s)
        inst.update(5.0);
        assertEquals(Model.EffectStatus.COMPLETED, inst.status());
        assertTrue(inst.status().isTerminal());

        // Receiving signals on completed effect does NOT crash
        assertDoesNotThrow(() -> {
            Model.Snapshot snap1 = inst.signal("hit");
            assertEquals(Model.EffectStatus.COMPLETED, snap1.status());

            Model.Snapshot snap2 = inst.signal("hit", new Model.Vec3(1, 2, 3));
            assertEquals(Model.EffectStatus.COMPLETED, snap2.status());

            Model.Snapshot snap3 = inst.signal("hit", CoreEffectInstance.SignalPayload.at(new Model.Vec3(4, 5, 6)));
            assertEquals(Model.EffectStatus.COMPLETED, snap3.status());
        });
    }

    @Test
    void testEmptyPhaseTransition() {
        // VDF with empty initial phase that transitions to a main phase immediately via PHASE_COMPLETE
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:empty_phase_test",
          "composition": {
            "initial_phase": "pre",
            "phases": [
              {
                "id": "pre",
                "components": [],
                "completion": { "kind": "ALL_COMPONENTS" }
              },
              {
                "id": "main",
                "components": ["cube"],
                "completion": { "kind": "ALL_COMPONENTS" }
              }
            ],
            "transitions": [
              {
                "id": "pre_to_main",
                "from": "pre",
                "to": "main",
                "trigger": { "kind": "PHASE_COMPLETE" }
              }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "cube",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1 },
              "drivers": []
            }
          ],
          "geometries": [
            { "id": "geom", "kind": "SPHERE", "radius": 1 }
          ],
          "materials": [
            { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" }
          ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);

        // Update 0 evaluates immediate transitions from the empty phase to main
        Model.Snapshot snap = inst.update(0.1);
        assertEquals("main", snap.phaseId());
        assertEquals(Model.EffectStatus.RUNNING, snap.status());
    }

    @Test
    void testTransitionLoopProtection() {
        // Infinite cycle with zero duration TIME_REACHED transitions between two empty phases
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:loop_test",
          "composition": {
            "initial_phase": "p1",
            "phases": [
              { "id": "p1", "components": [], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "p2", "components": [], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "t1", "from": "p1", "to": "p2", "trigger": { "kind": "TIME_REACHED", "seconds": 0 } },
              { "id": "t2", "from": "p2", "to": "p1", "trigger": { "kind": "TIME_REACHED", "seconds": 0 } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "dummy",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);

        CoreException ex = assertThrows(CoreException.class, () -> inst.update(0.1));
        assertEquals("CORE_TRANSITION_LOOP", ex.code());
        assertEquals(Model.EffectStatus.FAILED, inst.status());
        assertTrue(inst.status().isTerminal());
    }

    @Test
    void testPausedSignalQueueAndResume() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:paused_signal_test",
          "composition": {
            "initial_phase": "charging",
            "phases": [
              { "id": "charging", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "released", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "charge_to_release", "from": "charging", "to": "released", "trigger": { "kind": "SIGNAL", "signal": "release" } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "core",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        assertEquals("charging", inst.snapshot().phaseId());
        assertEquals(Model.EffectStatus.RUNNING, inst.status());

        // 1. Pause the effect
        inst.pause();
        assertEquals(Model.EffectStatus.PAUSED, inst.status());

        // 2. Send signal while paused: must be enqueued, NOT executed immediately
        Model.Snapshot snap = inst.signal("release");
        assertEquals(Model.EffectStatus.PAUSED, snap.status());
        assertEquals("charging", snap.phaseId(), "Phase must not change while paused");
        assertEquals(1, inst.pendingSignalCount());

        // 3. Advance while paused: clock stays frozen, phase remains unchanged
        inst.advance(0.5);
        assertEquals(0.0, inst.snapshot().effectTimeSeconds(), 1e-9);
        assertEquals("charging", inst.snapshot().phaseId());
        assertEquals(1, inst.pendingSignalCount());

        // 4. Resume: triggers automatic draining of pending signals in FIFO order
        inst.resume();
        assertEquals(Model.EffectStatus.RUNNING, inst.status());
        assertEquals("released", inst.snapshot().phaseId(), "Enqueued signal must be processed upon resume");
        assertEquals(0, inst.pendingSignalCount(), "Pending queue must be empty after resume");
    }

    @Test
    void testCancelClearsSignalQueue() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:cancel_queue_test",
          "composition": {
            "initial_phase": "p1",
            "phases": [
              { "id": "p1", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "p2", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "t1", "from": "p1", "to": "p2", "trigger": { "kind": "SIGNAL", "signal": "next" } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "core",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        inst.pause();
        inst.signal("next");
        assertEquals(1, inst.pendingSignalCount());

        inst.cancel();
        assertEquals(Model.EffectStatus.CANCELLED, inst.status());
        assertEquals(0, inst.pendingSignalCount(), "Cancel must clear pending signal queue");
    }

    @Test
    void testSignalQueueOverflowThrows() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:overflow_test",
          "composition": {
            "initial_phase": "p1",
            "phases": [
              { "id": "p1", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          },
          "paths": [],
          "components": [
            {
              "id": "core",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        inst.pause();

        for (int i = 0; i < 16; i++) {
            inst.signal("sig_" + i);
        }
        assertEquals(16, inst.pendingSignalCount());

        // 17th signal must throw CORE_SIGNAL_QUEUE_FULL instead of dropping older signals silently
        CoreException ex = assertThrows(CoreException.class, () -> inst.signal("overflow"));
        assertEquals("CORE_SIGNAL_QUEUE_FULL", ex.code());
        assertEquals(16, inst.pendingSignalCount());
    }

    @Test
    void testSignalIntoZeroAllocation() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:signal_into_test",
          "composition": {
            "initial_phase": "p1",
            "phases": [
              { "id": "p1", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "p2", "components": ["core"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "t1", "from": "p1", "to": "p2", "trigger": { "kind": "SIGNAL", "signal": "go" } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "core",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        CoreEffectInstance.FrameBuffer fb = inst.newFrameBuffer();

        inst.signalInto("go", fb);
        assertEquals("p2", fb.phaseId);
        assertEquals(Model.EffectStatus.RUNNING, fb.status);
    }

    @Test
    void testResumeToTerminalClearsQueue() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:resume_terminal_test",
          "composition": {
            "initial_phase": "start_phase",
            "phases": [
              { "id": "start_phase", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "terminal_phase", "components": [], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "to_term", "from": "start_phase", "to": "terminal_phase", "trigger": { "kind": "SIGNAL", "signal": "kill" } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "c1",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        inst.pause();

        // Enqueue 3 signals: first one triggers terminal transition, remaining 2 are queued
        inst.signal("kill");
        inst.signal("extra1");
        inst.signal("extra2");
        assertEquals(3, inst.pendingSignalCount());

        inst.resume();
        // Since terminal_phase has no components and no outgoing transitions, advance(0) completes it
        assertTrue(inst.status().isTerminal());
        assertEquals(0, inst.pendingSignalCount(), "Queue must be completely cleared when resume leads to terminal");
    }

    @Test
    void testLifecycleIntoZeroAlloc() {
        String vdf = """
        {
          "vdf_version": 1,
          "id": "vdfrunrender:lifecycle_into_test",
          "composition": {
            "initial_phase": "idle",
            "phases": [
              { "id": "idle", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" } },
              { "id": "active", "components": ["c1"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": [
              { "id": "to_active", "from": "idle", "to": "active", "trigger": { "kind": "SIGNAL", "signal": "activate" } }
            ]
          },
          "paths": [],
          "components": [
            {
              "id": "c1",
              "role": "CORE",
              "geometry": "geom",
              "material": "mat",
              "activation_seconds": 0,
              "emission": { "burst_count": 1, "element_lifetime_seconds": 10 },
              "drivers": []
            }
          ],
          "geometries": [ { "id": "geom", "kind": "SPHERE", "radius": 1 } ],
          "materials": [ { "id": "mat", "color": [1, 1, 1, 1], "blend": "ADDITIVE", "lighting": "FULLBRIGHT" } ]
        }
        """;

        Model.Definition def = VdfLoader.load(vdf);
        CoreEffectInstance inst = CoreEffectInstance.create(def);
        CoreEffectInstance.FrameBuffer fb = inst.newFrameBuffer();

        assertEquals(Model.EffectStatus.CREATED, inst.status());
        inst.startInto(fb);
        assertEquals(Model.EffectStatus.RUNNING, fb.status);

        inst.pauseInto(fb);
        assertEquals(Model.EffectStatus.PAUSED, fb.status);
        assertTrue(fb.isPaused);

        // Queue signal while paused
        inst.signalInto("activate", fb);
        assertEquals(1, inst.pendingSignalCount());
        assertEquals("idle", fb.phaseId);

        // Resume into frame buffer
        inst.resumeInto(fb);
        assertEquals(Model.EffectStatus.RUNNING, fb.status);
        assertFalse(fb.isPaused);
        assertEquals("active", fb.phaseId);
        assertEquals(0, inst.pendingSignalCount());

        // Stop into frame buffer
        inst.stopInto(fb);
        assertEquals(Model.EffectStatus.STOPPED, fb.status);
        assertTrue(inst.status().isTerminal());
    }
}
