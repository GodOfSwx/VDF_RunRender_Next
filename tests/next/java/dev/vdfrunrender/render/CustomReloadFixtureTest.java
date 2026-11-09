package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proves the custom-reload FIXTURES themselves through the real producers, using the same
 * {@link TextureRenderProbe.Fixtures} text the client mode writes. The evidence validator only
 * checks report booleans; this test shows the authored OBJ/VDF really have the claimed shape.
 *
 * <p>Headless: uses the public preflight and Core's loader only — no GL, no client.</p>
 */
class CustomReloadFixtureTest {

    private static dev.vdfrunrender.runtime.CustomMeshResources.Preflight preflight(String obj) {
        return dev.vdfrunrender.runtime.CustomMeshResources.preflight(
                new ByteArrayInputStream(obj.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void validPhaseObjectsPreflightWithTheClaimedFaceCounts() {
        var two = preflight(TextureRenderProbe.Fixtures.buildObj(2));
        assertTrue(two.problem().isEmpty(), "phase A/B OBJ must preflight clean: "
                + two.problem().orElse(""));
        assertEquals(2, two.faceCount(), "phase A/B fixture must have exactly 2 faces");

        var three = preflight(TextureRenderProbe.Fixtures.buildObj(3));
        assertTrue(three.problem().isEmpty(), "phase C OBJ must preflight clean: "
                + three.problem().orElse(""));
        assertEquals(3, three.faceCount(), "phase C fixture must have exactly 3 faces");
    }

    @Test void badPhaseKeepsTheObjectValidAndOnlyTheMaterialIsCorrupt() {
        // The B delta must be MTL-only: the OBJ still preflights clean at the same face count.
        // (That the SERVED A and B OBJ bytes are identical is proven by the real client report,
        // which hashes what the live ResourceManager returns; this test does not fake that.)
        var badObjPreflight = preflight(TextureRenderProbe.Fixtures.buildObj(2));
        assertTrue(badObjPreflight.problem().isEmpty(),
                "the corrupt-MTL phase must still preflight its OBJ clean");
        assertEquals(2, badObjPreflight.faceCount(), "the B OBJ must keep the phase-A face count");

        var badMtl = TextureRenderProbe.Fixtures.badMtl();
        assertTrue(badMtl.contains(TextureRenderProbe.Fixtures.MALFORMED_KD),
                "the corrupt MTL must carry the unique malformed Kd token");
        assertTrue(TextureRenderProbe.Fixtures.malformedKdLine().startsWith("Kd "),
                "the recorded line must be the Kd declaration the parser reads");
        // And the good material must NOT carry the sentinel, so C is a real repair.
        assertFalse(TextureRenderProbe.Fixtures.validMtl().contains(TextureRenderProbe.Fixtures.MALFORMED_KD));
        assertFalse(TextureRenderProbe.Fixtures.goodMtl().contains(TextureRenderProbe.Fixtures.MALFORMED_KD));
    }

    @Test void authoredVdfLoadsAsACustomMeshWithoutParticleSimulation() {
        var definition = VdfLoader.load(TextureRenderProbe.Fixtures.buildVdf(30, "[0.30,0.60,1.0,1.0]"));
        assertInstanceOf(Model.CustomMeshGeometry.class,
                definition.geometries().get("g").spec(),
                "the fixture geometry must be a real CUSTOM_MESH");
        assertEquals(TextureRenderProbe.Fixtures.OBJ_ID,
                ((Model.CustomMeshGeometry) definition.geometries().get("g").spec()).resource(),
                "the geometry must reference the fixture OBJ resource");
        for (var component : definition.components().values()) {
            if (component.emission() == null) continue;
            assertNull(component.emission().particleSimulation(),
                    "the fixture must declare no ordinary particle simulation");
        }
        var component = definition.components().get("c");
        assertNotNull(component, "the fixture component must exist");
        assertEquals(1L, component.emission().burstCount());
        assertEquals(0.0, component.emission().ratePerSecond(), 1e-9);
    }

    /** All three phase lifetimes must load as the same static particle-free custom mesh. */
    @Test void everyPhaseVariantLoadsWithItsOwnLifetimeMarker() {
        record Variant(int lifetime, String color) { }
        var variants = java.util.List.of(
                new Variant(30, "[0.30,0.60,1.0,1.0]"),
                new Variant(31, "[0.30,0.60,1.0,1.0]"),
                new Variant(32, "[1.0,0.35,0.15,1.0]"));
        for (var variant : variants) {
            var definition = VdfLoader.load(
                    TextureRenderProbe.Fixtures.buildVdf(variant.lifetime(), variant.color()));
            assertInstanceOf(Model.CustomMeshGeometry.class,
                    definition.geometries().get("g").spec(),
                    "lifetime " + variant.lifetime() + " must stay a CUSTOM_MESH");
            var component = definition.components().get("c");
            assertEquals(variant.lifetime(), component.emission().elementLifetimeSeconds(),
                    "the authored lifetime marker must survive loading");
            assertNull(component.emission().particleSimulation(),
                    "lifetime " + variant.lifetime() + " must not gain a particle simulation");
        }
    }

    @Test void fixtureResourceIdsStayInsideTheProbeNamespace() {
        assertEquals("vdfrunrender:c2/custom_reload",
                ResourceLocation.parse(TextureRenderProbe.Fixtures.DEF_ID).toString());
        assertEquals("vdfrunrender:models/c2_reload.obj",
                ResourceLocation.parse(TextureRenderProbe.Fixtures.OBJ_ID).toString());
    }

    @Test void distinctFixtureInputsHashDifferently() {
        // The validator compares SERVED bytes against these digests, so distinct inputs must not
        // collide (and each digest must be a well-formed lowercase SHA-256).
        assertNotEquals(TextureRenderProbe.Fixtures.sha256(TextureRenderProbe.Fixtures.buildObj(2)),
                TextureRenderProbe.Fixtures.sha256(TextureRenderProbe.Fixtures.buildObj(3)),
                "the 2-quad and 3-quad OBJ must not collide");
        assertNotEquals(TextureRenderProbe.Fixtures.sha256(TextureRenderProbe.Fixtures.validMtl()),
                TextureRenderProbe.Fixtures.sha256(TextureRenderProbe.Fixtures.badMtl()),
                "the valid and corrupt MTL must not collide");
        assertTrue(TextureRenderProbe.Fixtures.sha256(TextureRenderProbe.Fixtures.badMtl())
                .matches("[0-9a-f]{64}"), "the corrupt MTL digest must be well-formed");
    }
}
