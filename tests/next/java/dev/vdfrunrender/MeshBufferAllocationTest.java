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
    void theTwoPathsAreDistinguishableByTheDefinitionAlone() throws Exception {
        // hasMeshes() answers from the definition, so it is stable before any tick and does not
        // depend on which phase is active. That is what makes it safe to branch on at construction.
        assertFalse(instance("gameplay/sweep_arc.vdf.json").core().hasMeshes());
        assertTrue(instance("test/mesh_cloth.vdf.json").core().hasMeshes());
        assertTrue(instance("test/mesh_whip.vdf.json").core().hasMeshes(),
                "a ROD effect must report mesh components too");
    }
}
