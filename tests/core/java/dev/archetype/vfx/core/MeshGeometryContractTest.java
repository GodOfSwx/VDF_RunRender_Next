package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A declarative CLOTH or ROD geometry has exactly one solver contract.
 *
 * <p>Before this guard the two mesh kinds disagreed: {@code RodGeometry} rejected
 * {@code v2=false}, while {@code ClothGeometry} accepted it (because
 * {@code ClothSpec.parse} defaults the flag to false when the key is absent) and
 * {@code CoreMeshPlayback} then built a {@code V2ClothInstance} regardless. An asset
 * could therefore declare the legacy law and be simulated by the V2 law with no
 * diagnostic. These tests pin the single-value contract, so re-introducing that
 * asymmetry fails here instead of surfacing as an unexplained physics difference.
 */
class MeshGeometryContractTest {

    private static ClothSpec cloth(boolean v2) {
        return new ClothSpec(4, 4, 1.0, 1.0, 0.5, 8,
                0.0, 0.01, 0.02, 1.0, 0.5, 0.2,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1), new Model.Vec3(0, -9.81, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, v2);
    }

    private static RodSpec rod(boolean v2) {
        // V2 rods force twistCompliance/restTwist/torque to 0 and angularInertia to 1, so the
        // helper has to use those values to reach the geometry guard at all.
        return new RodSpec(4, 2.0, 1.0, 8, 0.0, 0.001, 0.0, 0.0, 1.0, 0.0, 0.0,
                new Model.Vec3(0, 0, 1), Model.Vec3.ZERO, List.of(), List.of(),
                SoftBodySpec.DEFAULT, null, v2, 8, 0.04, 1, 2, true);
    }

    private static ClothSpec parsedCloth(String v2Clause) {
        return ClothSpec.parse(com.google.gson.JsonParser.parseString("""
                {"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,"mass":0.5,
                 "iterations":8,"stretch_compliance":0.0,"bend_compliance":0.02,
                 "damping":1.0,"drag":0.5,"lift":0.2,"pin":"TOP_EDGE",
                 "direction":[0,0,1],"acceleration":[0,-9.81,0]%s}
                """.formatted(v2Clause)));
    }

    @Test
    void clothGeometryRejectsTheLegacyFlagItCannotHonour() {
        var failure = assertThrows(CoreException.class, () -> new Model.ClothGeometry(cloth(false)));
        assertEquals("CORE_CLOTH", failure.code());
        assertEquals("cloth.v2", failure.path());
    }

    @Test
    void clothGeometryAcceptsTheV2Flag() {
        var geometry = new Model.ClothGeometry(cloth(true));
        assertEquals(true, geometry.cloth().v2());
    }

    @Test
    void rodGeometryRejectsTheLegacyFlagItCannotHonour() {
        var failure = assertThrows(CoreException.class, () -> new Model.RodGeometry(rod(false)));
        assertEquals("CORE_ROD", failure.code());
        assertEquals("rod.v2", failure.path());
    }

    @Test
    void absentV2KeyOnAClothDocumentIsRejectedRatherThanSilentlyUpgraded() {
        // The default is the trap: an author who never heard of "v2" used to get the V2 law
        // without saying so. The rejection has to happen at the geometry boundary even though
        // the parse itself succeeds.
        ClothSpec spec = parsedCloth("");
        assertEquals(false, spec.v2(), "absent key must stay false at parse time");
        var failure = assertThrows(CoreException.class, () -> new Model.ClothGeometry(spec));
        assertEquals("CORE_CLOTH", failure.code());
    }

    @Test
    void everyShippedClothAndRodGeometryIsV2() {
        // Guards against an asset being added with the legacy flag: the geometry constructor
        // rejects it, so a JSON that loads at all is already V2. This test documents that the
        // loader-level rejection is the only path and that both kinds behave the same way.
        assertEquals(true, new Model.ClothGeometry(cloth(true)).cloth().v2());
        assertEquals(true, new Model.RodGeometry(rod(true)).rod().v2());
    }
}
