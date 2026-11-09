package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the measurement-reproducibility metadata helpers used by the K4 allocation probe: the
 * fixture digest path (a missing required fixture is a setup bug, not "unavailable"), and the
 * half-fraction render time used for the aero vertex-cost metadata.
 */
class AllocationFixtureMetadataTest {
    private static final List<ResourceLocation> REQUIRED = List.of(
            ResourceLocation.parse("vdfrunrender:audit/texture_sparks"),
            ResourceLocation.parse("vdfrunrender:audit/texture_halo"),
            ResourceLocation.parse("vdfrunrender:test/mesh_whip"),
            ResourceLocation.parse("vdfrunrender:test/mesh_cloth"),
            ResourceLocation.parse("vdfrunrender:audit/aero_sphere"));

    @Test void everyRequiredFixtureResolvesToAValidDistinctSha256() {
        var digests = new java.util.LinkedHashMap<String, String>();
        for (var id : REQUIRED) {
            String digest = DynamicMeshRenderProbe.assetSha256(id);
            assertNotNull(digest, id + " must hash");
            assertTrue(digest.matches("[0-9a-f]{64}"),
                    id + " digest must be 64 lowercase hex chars, got: " + digest);
            digests.put(id.toString(), digest);
        }
        assertEquals(REQUIRED.size(), digests.size());
        assertEquals(REQUIRED.size(), new java.util.HashSet<>(digests.values()).size(),
                "different fixtures must have different digests");
    }

    @Test void unknownFixtureFailsExplicitlyInsteadOfBecomingUnavailable() {
        var unknown = ResourceLocation.parse("vdfrunrender:test/definitely_missing_fixture");
        var failure = assertThrows(DynamicMeshRenderProbe.MissingFixtureAsset.class,
                () -> DynamicMeshRenderProbe.assetSha256(unknown));
        assertTrue(failure.getMessage().contains(unknown.toString()), failure.getMessage());
        assertTrue(failure.getMessage().contains(".vdf.json"), failure.getMessage());
    }

    @Test void aeroHalfFractionMetadataUsesThePresentedRenderTime() throws Exception {
        var definition = load("/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json");
        VdfInstance instance = null;
        try {
            instance = DynamicMeshRenderProbe.setupFrozenInstance(definition, 90410L, 4);
            var metadata = DynamicMeshRenderProbe.FrozenSetup.describe(
                    instance, "vdfrunrender:audit/aero_sphere", 90410L, 4);
            // Independent oracle: the literal backend formula at fraction 0.5, read straight from
            // the captured frames. Deliberately NOT via renderEffectTime, so a helper that
            // incorrectly returned current.effectTime would fail this assertion.
            double previousTime = instance.previous.effectTime;
            double currentTime = instance.current.effectTime;
            assertTrue(currentTime > previousTime,
                    "fixture frame pair must be non-degenerate: prev=" + previousTime + ", cur=" + currentTime);
            double expected = previousTime + (currentTime - previousTime) * 0.5;
            assertTrue(expected > previousTime && expected < currentTime,
                    "independent half-fraction age must sit strictly inside the frame pair");
            assertEquals(expected, DynamicMeshRenderProbe.renderEffectTime(instance, 0.5F), 1e-12,
                    "renderEffectTime must match the literal previous/current half-fraction formula");
            assertEquals(expected, ((Number) metadata.get("renderEffectTimeSeconds")).doubleValue(), 1e-12,
                    "metadata must report the render-fraction effect time, not current.effectTime");
            long expectedCost = new AirTunnelRenderer().vertexCost(instance.airTunnelPlayback,
                    expected, true, true, AirTunnelRenderer.DEFAULT_WAKE_SECTORS);
            assertEquals(expectedCost, ((Number) metadata.get("airTunnelVertexCostAtHalf")).longValue(),
                    "reported half-fraction vertex cost must match the rendered state");
            assertTrue(expectedCost > 0L);
        } finally {
            if (instance != null) instance.stop();
        }
    }

    private static dev.archetype.vfx.core.Model.Definition load(String resource) throws Exception {
        try (InputStream in = AllocationFixtureMetadataTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "Fixture must exist: " + resource);
            return VdfLoader.load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
