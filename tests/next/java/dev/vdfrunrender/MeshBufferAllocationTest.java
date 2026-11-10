package dev.vdfrunrender;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The mesh buffer pair is allocated per definition, not per instance.
 *
 * <p>Every {@link VdfInstance} used to allocate two {@code MeshFrameBuffer} objects unconditionally.
 * Each is 32 entries of 16.384 bytes — 512 KiB — so the pair is 1 MiB of direct memory, and only a
 * few of the shipped assets carry {@code CLOTH} or {@code ROD} geometry. The allocation is now gated
 * on {@code hasMeshes()}, which means the fields are legitimately null for most effects.
 *
 * <p>This test pins both halves of that decision, because either one alone would be misleading:
 * a non-mesh effect must run with null fields (or the lazy allocation is untested), and a mesh
 * effect must still receive its pair (or the gate is too aggressive and silently drops cloth).
 */
class MeshBufferAllocationTest {

    private static final Path ROOT = Path.of(System.getProperty("runrender.next.project"));

    private static VdfInstance instance(String relativeAsset) throws Exception {
        String json = Files.readString(ROOT.resolve(
                "src/next/resources/assets/vdfrunrender/vdf/" + relativeAsset));
        return new VdfInstance(VdfLoader.load(json), new Vec3(0, 80, 0), new Vec3(0, 0, 1),
                Map.of(), 499);
    }

    @Test
    void aNonMeshEffectRunsWithoutMeshBuffers() throws Exception {
        // sweep_arc is an ARC_BLADE: no cloth, no rod, so nothing can ever publish into a mesh frame.
        var effect = instance("gameplay/sweep_arc.vdf.json");
        assertFalse(effect.core().hasMeshes(),
                "an ARC_BLADE effect must not report mesh components");
        assertNull(effect.previousMesh, "no mesh buffer may be allocated for a non-mesh effect");
        assertNull(effect.currentMesh, "no mesh buffer may be allocated for a non-mesh effect");

        // Advance and drive the parameter/restore paths while the effect is still live: those are
        // the code paths that used to dereference previousMesh and would throw if a guard regressed.
        // stop() and collapseInterpolation() both reject a terminal instance, so the loop is short.
        for (int tick = 0; tick < 4; tick++) {
            effect.tick(0.05);
        }
        assertFalse(effect.isFinished(), "the effect must still be live for this part of the test");
        effect.updateParameters(Map.of());
        effect.collapseInterpolation();
        assertNull(effect.currentMesh, "the buffers must stay unallocated while the effect runs");
        assertNull(effect.previousMesh, "the buffers must stay unallocated while the effect runs");
    }

    @Test
    void aMeshEffectStillReceivesItsBufferPair() throws Exception {
        var effect = instance("test/mesh_cloth.vdf.json");
        assertTrue(effect.core().hasMeshes(), "a CLOTH effect must report mesh components");
        assertNotNull(effect.previousMesh, "a mesh effect must receive its previous buffer");
        assertNotNull(effect.currentMesh, "a mesh effect must receive its current buffer");

        // The buffer is sized to the mesh component count, not the 32-entry maximum. mesh_cloth has
        // one cloth component, so a buffer of 32 entries would reserve 31 entries nobody can use -
        // 31 * 16 KiB = 496 KiB wasted per buffer, 992 KiB for the pair.
        assertEquals(1, effect.currentMesh.capacity(),
                "a one-cloth effect must reserve one entry, not the 32-entry maximum");
        assertEquals(1, effect.previousMesh.capacity(),
                "both halves of the interpolating pair must be sized the same way");

        for (int tick = 0; tick < 20; tick++) {
            effect.tick(0.05);
        }
        assertTrue(effect.currentMesh.count() > 0,
                "the cloth must publish at least one mesh component into the buffer");
        assertTrue(effect.currentMesh.entry(0).activeVertexCount() > 0,
                "the published mesh must carry live vertices");
        effect.stop();
    }

    @Test
    void theBufferCapacityTracksTheDeclaredMeshCount() throws Exception {
        // mesh_whip is a ROD effect: one component, so the same one-entry expectation holds and the
        // sizing is not a special case of cloth.
        var whip = instance("test/mesh_whip.vdf.json");
        assertEquals(1, whip.currentMesh.capacity(),
                "a one-rod effect must also reserve a single entry");
    }

    /**
     * A definition with two mesh components must reserve two entries, not one and not 32.
     *
     * <p>This is the case that makes the sizing safe rather than merely smaller: {@code getOrCreate}
     * throws {@code CORE_MESH_FRAME} when a component arrives with no free entry, so an under-sized
     * buffer would become a runtime failure on a multi-cloth asset. The predicate in
     * {@code MeshFrameBuffer(Definition)} must stay identical to the one {@code CoreMeshPlayback}
     * uses to select its components.
     *
     * <p>Built from a document rather than a shipped fixture: the only multi-mesh fixture,
     * {@code advanced_soft.vdf.json}, blends CLOTH with ALPHA, which mesh components reject at
     * admission ("Dynamic mesh components do not support ALPHA blending"). Using it here would test
     * the admission rule instead of the buffer sizing.
     */
    @Test
    void aTwoMeshEffectReservesTwoEntries() throws Exception {
        String json = """
                {
                  "vdf_version": 1, "id": "test:two_cloth", "parameters": {},
                  "paths": [{"id": "p", "kind": "LINEAR", "space": "WORLD",
                             "start": [0,0,0], "end": [0,0,1]}],
                  "geometries": [
                    {"id": "a", "kind": "CLOTH", "cloth": {
                      "v2": true, "grid_width": 4, "grid_height": 4, "width": 1.0, "height": 1.0,
                      "mass": 0.4, "iterations": 4, "stretch_compliance": 0.0,
                      "bend_compliance": 0.02, "damping": 1.0, "drag": 0.2, "lift": 0.0,
                      "pin": "TOP_EDGE", "direction": [0,0,1], "acceleration": [0,-9.81,0]}},
                    {"id": "b", "kind": "ROD", "rod": {
                      "v2": true, "nodes": 4, "length": 1.0, "mass": 0.3, "iterations": 4,
                      "stretch_compliance": 0.0, "bend_compliance": 0.0,
                      "direction": [0,-1,0], "acceleration": [0,-9.81,0]}}
                  ],
                  "materials": [{"id": "m", "color": [1,1,1,1], "blend": "OPAQUE",
                                 "lighting": "FULLBRIGHT"}],
                  "components": [
                    {"id": "c_cloth", "role": "CORE", "geometry": "a", "material": "m",
                     "path": "p", "drivers": [], "activation_seconds": 0.0,
                     "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 4.0}},
                    {"id": "c_rod", "role": "CORE", "geometry": "b", "material": "m",
                     "path": "p", "drivers": [], "activation_seconds": 0.0,
                     "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 4.0}}
                  ],
                  "composition": {"initial_phase": "active",
                    "phases": [{"id": "active", "components": ["c_cloth", "c_rod"],
                                "completion": {"kind": "ALL_COMPONENTS"}}], "transitions": []}
                }
                """;
        var effect = new VdfInstance(VdfLoader.load(json), new Vec3(0, 80, 0), new Vec3(0, 0, 1),
                Map.of(), 499);

        assertTrue(effect.core().hasMeshes(), "the document must report mesh components");
        assertEquals(2, effect.currentMesh.capacity(),
                "a two-mesh document must reserve exactly two entries");
        assertEquals(2, effect.previousMesh.capacity(),
                "both halves of the pair must be sized the same way");

        for (int tick = 0; tick < 10; tick++) {
            effect.tick(0.05);
        }
        assertEquals(2, effect.currentMesh.count(),
                "both mesh components must publish, which would throw if the buffer were under-sized");
    }

    @Test
    void theTwoPathsAreDistinguishableByTheDefinitionAlone() throws Exception {
        // hasMeshes() answers from the definition, so it is stable before any tick and does not
        // depend on which phase is active. That is what makes it safe to branch on at construction.
        assertFalse(instance("gameplay/sweep_arc.vdf.json").core().hasMeshes());
        assertTrue(instance("test/mesh_cloth.vdf.json").core().hasMeshes());
        assertTrue(instance("test/mesh_whip.vdf.json").core().hasMeshes(),
                "a ROD effect must report mesh components too");
    }
}
