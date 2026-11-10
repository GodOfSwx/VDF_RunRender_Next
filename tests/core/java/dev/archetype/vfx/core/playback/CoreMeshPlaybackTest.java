package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class CoreMeshPlaybackTest {

    private static Model.Definition clothDefinition() {
        return VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:mesh_cloth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_cloth",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true,
                    "grid_width": 5,
                    "grid_height": 5,
                    "width": 1.0,
                    "height": 1.0,
                    "mass": 0.5,
                    "iterations": 8,
                    "pin": "TOP_EDGE",
                    "direction": [0, 0, 1],
                    "acceleration": [2.0, -9.81, 5.0],
                    "stretch_compliance": 0.0,
                    "bend_compliance": 0.02,
                    "damping": 0.2,
                    "drag": 0.5,
                    "lift": 0.2
                  }
                }
              ],
              "materials": [
                {
                  "id": "m_opaque",
                  "color": [1, 1, 1, 1],
                  "blend": "OPAQUE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "cloth_comp",
                  "role": "CORE",
                  "geometry": "g_cloth",
                  "material": "m_opaque",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 5.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["cloth_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """);
    }

    private static Model.Definition rodDefinition() {
        return VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:mesh_rod",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_rod",
                  "kind": "ROD",
                  "rod": {
                    "v2": true,
                    "nodes": 6,
                    "length": 2.0,
                    "radius": 0.05,
                    "radial_segments": 6,
                    "pin": true,
                    "direction": [0, -1, 0],
                    "acceleration": [5.0, -9.81, 3.0],
                    "stretch_compliance": 0.0,
                    "bend_compliance": 0.04,
                    "damping": 0.2,
                    "iterations": 8
                  }
                }
              ],
              "materials": [
                {
                  "id": "m_opaque",
                  "color": [0.8, 0.4, 0.1, 1],
                  "blend": "OPAQUE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "rod_comp",
                  "role": "CORE",
                  "geometry": "g_rod",
                  "material": "m_opaque",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 5.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["rod_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """);
    }

    @Test
    void clothCheckpointJsonRoundtripPreservesStatePrecisely() {
        var def = clothDefinition();
        var inst1 = CoreEffectInstance.start(def);

        // Advance several steps
        for (int i = 0; i < 20; i++) {
            inst1.advance(0.025);
        }

        MeshFrameBuffer buffer1 = new MeshFrameBuffer();
        inst1.snapshotMeshInto(buffer1);
        assertEquals(1, buffer1.count());
        MeshFrameBuffer.Entry entry1 = buffer1.entry(0);
        assertTrue(entry1.activeVertexCount() > 0);
        assertTrue(entry1.activeTriangleCount() > 0);

        // Export checkpoint JSON
        String checkpointJson = inst1.exportCheckpointJson();
        assertNotNull(checkpointJson);
        assertTrue(checkpointJson.contains("meshState"), "Checkpoint JSON must contain meshState");

        // Restore into a fresh instance
        var inst2 = CoreEffectInstance.start(def);
        inst2.restoreCheckpointJson(checkpointJson);

        // Re-export checkpoint JSON and assert equality
        String reexportedJson = inst2.exportCheckpointJson();
        assertEquals(checkpointJson, reexportedJson, "Checkpoint JSON must roundtrip identically");

        // Verify buffer vertices and indices are preserved exactly
        MeshFrameBuffer buffer2 = new MeshFrameBuffer();
        inst2.snapshotMeshInto(buffer2);
        assertEquals(1, buffer2.count());
        MeshFrameBuffer.Entry entry2 = buffer2.entry(0);

        assertEquals(entry1.activeVertexCount(), entry2.activeVertexCount());
        assertEquals(entry1.activeTriangleCount(), entry2.activeTriangleCount());
        assertEquals(entry1.cull(), entry2.cull());

        int totalFloats = entry1.activeVertexCount() * 8;
        for (int f = 0; f < totalFloats; f++) {
            assertEquals(entry1.getVertexFloat(f), entry2.getVertexFloat(f), 1e-9f,
                    "Vertex float mismatch at index " + f);
        }

        int totalIndices = entry1.activeTriangleCount() * 3;
        for (int idx = 0; idx < totalIndices; idx++) {
            assertEquals(entry1.getIndex(idx), entry2.getIndex(idx),
                    "Index mismatch at index " + idx);
        }
    }

    @Test
    void rodCheckpointJsonRoundtripPreservesStateAndSeedRight() {
        var def = rodDefinition();
        var inst1 = CoreEffectInstance.start(def);

        // Advance several steps so the rod curls and accumulates seedRight
        for (int i = 0; i < 25; i++) {
            inst1.advance(0.025);
        }

        MeshFrameBuffer buffer1 = new MeshFrameBuffer();
        inst1.snapshotMeshInto(buffer1);
        assertEquals(1, buffer1.count());
        MeshFrameBuffer.Entry entry1 = buffer1.entry(0);
        assertTrue(entry1.activeVertexCount() > 0);
        assertTrue(entry1.activeTriangleCount() > 0);
        assertTrue(entry1.cull(), "Rod must have backface culling enabled (cull=true)");

        // Export checkpoint JSON
        String checkpointJson = inst1.exportCheckpointJson();
        assertNotNull(checkpointJson);
        assertTrue(checkpointJson.contains("meshState"), "Checkpoint JSON must contain meshState");
        assertTrue(checkpointJson.contains("hasSeed"), "Checkpoint JSON must contain rod seed");

        // Restore into fresh instance
        var inst2 = CoreEffectInstance.start(def);
        inst2.restoreCheckpointJson(checkpointJson);

        // Checkpoint JSON identical
        String reexportedJson = inst2.exportCheckpointJson();
        assertEquals(checkpointJson, reexportedJson, "Rod checkpoint JSON must roundtrip identically");

        // Verify vertex and index buffers
        MeshFrameBuffer buffer2 = new MeshFrameBuffer();
        inst2.snapshotMeshInto(buffer2);
        MeshFrameBuffer.Entry entry2 = buffer2.entry(0);

        assertEquals(entry1.activeVertexCount(), entry2.activeVertexCount());
        assertEquals(entry1.activeTriangleCount(), entry2.activeTriangleCount());

        int totalFloats = entry1.activeVertexCount() * 8;
        for (int f = 0; f < totalFloats; f++) {
            assertEquals(entry1.getVertexFloat(f), entry2.getVertexFloat(f), 1e-9f,
                    "Rod vertex float mismatch at index " + f);
        }

        // Further advance both instances by 10 steps; they must produce identical checkpoints and meshes
        for (int i = 0; i < 10; i++) {
            inst1.advance(0.025);
            inst2.advance(0.025);
        }

        inst1.snapshotMeshInto(buffer1);
        inst2.snapshotMeshInto(buffer2);
        for (int f = 0; f < totalFloats; f++) {
            assertEquals(buffer1.entry(0).getVertexFloat(f), buffer2.entry(0).getVertexFloat(f), 1e-9f,
                    "Post-restore simulation drift at vertex float " + f);
        }
    }

    @Test
    void rejectsAlphaBlendOnDynamicMesh() {
        String alphaVdf = """
            {
              "vdf_version": 1,
              "id": "test:alpha_cloth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_cloth",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true,
                    "grid_width": 4,
                    "grid_height": 4
                  }
                }
              ],
              "materials": [
                {
                  "id": "m_alpha",
                  "color": [1, 1, 1, 0.5],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "cloth_comp",
                  "role": "CORE",
                  "geometry": "g_cloth",
                  "material": "m_alpha",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 5.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["cloth_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(alphaVdf);
        assertThrows(RuntimeException.class, () -> CoreEffectInstance.create(def),
                "CoreMeshPlayback must reject dynamic mesh components with ALPHA blend");
    }

    @Test
    void schedulerGridAlignmentWhenActivationMisaligned() {
        String misalignedVdf = """
            {
              "vdf_version": 1,
              "id": "test:misaligned_cloth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_cloth",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true,
                    "grid_width": 4,
                    "grid_height": 4,
                    "width": 1.0,
                    "height": 1.0,
                    "mass": 0.5,
                    "pin": "TOP_EDGE"
                  }
                }
              ],
              "materials": [
                {
                  "id": "m_opaque",
                  "color": [1, 1, 1, 1],
                  "blend": "OPAQUE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "cloth_comp",
                  "role": "CORE",
                  "geometry": "g_cloth",
                  "material": "m_opaque",
                  "activation_seconds": 0.012,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 5.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["cloth_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(misalignedVdf);
        var inst = CoreEffectInstance.start(def);

        // Before activation at 0.012s
        inst.advance(0.010);
        MeshFrameBuffer buffer = new MeshFrameBuffer();
        inst.snapshotMeshInto(buffer);
        assertEquals(0, buffer.count(), "Mesh must not be active before activation_seconds");

        // Step past activation
        inst.advance(0.020); // effectTime = 0.030
        inst.snapshotMeshInto(buffer);
        assertEquals(1, buffer.count(), "Mesh must be active after activation_seconds");
        assertTrue(buffer.entry(0).activeVertexCount() > 0);
        assertTrue(buffer.entry(0).activeVertexCount() > 0);
    }

    @Test
    void clothSimulationSteadyStateZeroAlloc() throws Exception {
        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean threadBean)
                || !threadBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        long threadId = Thread.currentThread().threadId();
        threadBean.setThreadAllocatedMemoryEnabled(true);

        String clothVdf = """
            {
              "vdf_version": 1,
              "id": "vdfrunrender:test/mesh_cloth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "cloth_geom",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true,
                    "grid_width": 17,
                    "grid_height": 17,
                    "width": 2.0,
                    "height": 2.0,
                    "mass": 1.0,
                    "iterations": 10,
                    "pin": "TOP_EDGE",
                    "direction": [0, 0, 1],
                    "acceleration": [3.0, -9.81, 10.0],
                    "stretch_compliance": 0.0,
                    "shear_compliance": 0.0,
                    "bend_compliance": 0.04,
                    "damping": 0.3,
                    "drag": 0.8,
                    "lift": 0.4
                  }
                }
              ],
              "materials": [
                {
                  "id": "cloth_mat",
                  "color": [0.3, 0.6, 1.0, 1.0],
                  "blend": "OPAQUE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "cloth_body",
                  "role": "CORE",
                  "geometry": "cloth_geom",
                  "material": "cloth_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 500.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["cloth_body"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(clothVdf);
        var inst = CoreEffectInstance.start(def);
        MeshFrameBuffer buffer = new MeshFrameBuffer();

        var field = CoreEffectInstance.class.getDeclaredField("engine");
        field.setAccessible(true);
        PlaybackEngine pe = (PlaybackEngine) field.get(inst);
        var meshField = PlaybackEngine.class.getDeclaredField("meshes");
        meshField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshField.get(pe);
        var clothInst = meshes.clothInstances[0];

        // Warmup: 10000 ticks (at least 300 ticks as required by Section 6.1)
        for (int i = 0; i < 10000; i++) {
            inst.advance(0.025);
            inst.snapshotMeshInto(buffer);
        }

        assertTrue(threadBean.getThreadAllocatedBytes(threadId) >= 0L, "Allocation counter returned no reading");
        long totalAlloc = 0;
        for (int i = 0; i < 500; i++) {
            long t0 = threadBean.getThreadAllocatedBytes(threadId);
            inst.advance(0.025);
            long t1 = threadBean.getThreadAllocatedBytes(threadId);
            inst.snapshotMeshInto(buffer);
            long t2 = threadBean.getThreadAllocatedBytes(threadId);
            long dAdv = t1 - t0;
            long dSnap = t2 - t1;
            if (dAdv > 0 || dSnap > 0) {
                System.out.printf("[TEST ALLOC DETAIL] tick=%d (totalTick=%d) adv=%d snap=%d%n", i, 10000 + i, dAdv, dSnap);
            }
            totalAlloc += (dAdv + dSnap);
        }
        assertEquals(0, totalAlloc, "Steady state cloth simulation after 10000 warmup must allocate 0 bytes, but allocated: " + totalAlloc);
    }
}
