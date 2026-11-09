package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Admission contract for a plain PNG on an ordinary CUBE component.
 *
 * <p>Accepted: non-particle CUBE, top-level PNG, FULLBRIGHT, and one of
 * OPAQUE / ALPHA / ADDITIVE. Every face samples the whole image; that UV and
 * winding contract belongs to the renderer and is checked there.
 *
 * <p>Remaining limits stay enforced, each negative pinning its own admission
 * error rather than accepting any failure: other geometry kinds, CPU-particle
 * cubes, UV scroll, Material V4 surfaces and WORLD_LIT materials.
 */
class CubeTextureSupportTest {

    private static final String PNG = "vdfrunrender:textures/vfx/orb_surface.png";

    private static String document(String shape, String material, String layerExtras) {
        return """
                {"vdf_version":1,"id":"test:cube_texture","quick":{"layers":[{"id":"box","life":2,
                 "shape":%s,"material":%s%s}]}}
                """.formatted(shape, material, layerExtras);
    }

    private static String textured(String blend, String materialExtras) {
        return "{\"texture\":\"" + PNG + "\",\"color\":[1,1,1,1],\"blend\":\"" + blend
                + "\",\"lighting\":\"FULLBRIGHT\"" + materialExtras + "}";
    }

    private static String untextured(String blend) {
        return "{\"color\":[1,1,1,1],\"blend\":\"" + blend + "\",\"lighting\":\"FULLBRIGHT\"}";
    }

    private static String cube(String material) {
        return document("{\"kind\":\"CUBE\",\"size\":2}", material, "");
    }

    private static Model.Definition load(String json) {
        return VdfLoader.load(json);
    }

    /** Fixture must reach runtime admission with the intended material before a verdict is judged. */
    private static Model.Definition texturedCube(String blend) {
        var definition = load(cube(textured(blend, "")));
        var geometry = definition.geometries().values().iterator().next().spec();
        assertInstanceOf(Model.CubeGeometry.class, geometry, "fixture must decode to CUBE");
        var material = definition.materials().values().iterator().next().spec();
        assertEquals(PNG, material.texture(), "fixture must keep the plain PNG reference");
        assertEquals(Model.Blend.valueOf(blend), material.blend(), "fixture must keep the authored blend");
        assertEquals(Model.Lighting.FULLBRIGHT, material.lighting(), "fixture must keep FULLBRIGHT");
        return definition;
    }

    private static void assertAdmitted(Model.Definition definition) {
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                "plain PNG CUBE must be admitted for its authored blend");
    }

    private static IllegalArgumentException assertRejected(String json, String... reasonFragments) {
        var definition = load(json);
        var error = assertThrows(IllegalArgumentException.class,
                () -> VdfDefinitionRegistry.validate(definition),
                "fixture must be rejected by runtime admission");
        var message = String.valueOf(error.getMessage());
        for (var fragment : reasonFragments) if (message.contains(fragment)) return error;
        return fail("unexpected admission reason: " + message);
    }

    // ================= Accepted: plain PNG on an ordinary CUBE =================

    @Test
    void opaqueCubeWithPlainPngIsAdmitted() {
        assertAdmitted(texturedCube("OPAQUE"));
    }

    @Test
    void alphaCubeWithPlainPngIsAdmitted() {
        assertAdmitted(texturedCube("ALPHA"));
    }

    @Test
    void additiveCubeWithPlainPngIsAdmitted() {
        assertAdmitted(texturedCube("ADDITIVE"));
    }

    // ================= Preserve what already works =================

    @Test
    void untexturedCubeStaysAdmitted() {
        assertAdmitted(load(cube(untextured("ALPHA"))));
    }

    @Test
    void texturedBillboardStaysAdmitted() {
        var definition = load(document("{\"kind\":\"BILLBOARD\",\"width\":2,\"height\":2}",
                textured("ADDITIVE", ""), ""));
        assertAdmitted(definition);
    }

    // ================= Negatives: must keep failing for the intended reason =================

    @Test
    void plainPngOnPyramidIsAdmitted() {
        var json = document("{\"kind\":\"PYRAMID\",\"base_size\":0.8,\"height\":1.4}",
                textured("ALPHA", ""), "");
        assertInstanceOf(Model.PyramidGeometry.class,
                load(json).geometries().values().iterator().next().spec(), "fixture must decode to PYRAMID");
        assertAdmitted(load(json));
    }

    @Test
    void texturedParticleCubeStaysRejected() {
        var json = document("{\"kind\":\"CUBE\",\"size\":2}", textured("ALPHA", ""),
                ",\"emit\":{\"count\":4,\"rate\":0,\"life\":1,"
                        + "\"motion\":{\"spawn_shape\":\"SPHERE\",\"dimensions\":[0.1,0.1,0.1],"
                        + "\"velocity\":[0,0,0],\"velocity_variation\":[0,0,0],\"acceleration\":[0,0,0],\"drag\":0,\"seed\":499},"
                        + "\"particles\":{\"capacity\":16,\"particle_lifetime_seconds\":1}}");
        var definition = load(json);
        var component = definition.components().values().iterator().next();
        assertNotNull(component.emission().particleSimulation(), "fixture must carry CPU particles");
        // CPU particles still require a static billboard; CUBE admission does not widen that policy.
        assertRejected(json, "static billboard");
    }

    @Test
    void uvScrollOnTexturedCubeStaysUnsupported() {
        var json = cube(textured("ALPHA", ",\"uv_scroll\":[0.5,0]"));
        var material = load(json).materials().values().iterator().next().spec();
        assertNotEquals(Model.Vec3.ZERO, material.uvScroll(), "fixture must author UV scroll");
        assertRejected(json, "uv-scroll");
    }

    @Test
    void materialV4SurfaceOnTexturedCubeStaysUnsupported() {
        var json = cube(textured("ALPHA", ",\"surface\":{\"roughness\":0.5}"));
        assertNotNull(load(json).materials().values().iterator().next().spec().surface(),
                "fixture must carry a Material V4 surface block");
        assertRejected(json, "Only surface.flipbook");
    }

    @Test
    void worldLitTexturedCubeStaysRejected() {
        var json = cube("{\"texture\":\"" + PNG + "\",\"color\":[1,1,1,1],\"blend\":\"ALPHA\","
                + "\"lighting\":\"WORLD_LIT\"}");
        assertEquals(Model.Lighting.WORLD_LIT,
                load(json).materials().values().iterator().next().spec().lighting(),
                "fixture must author WORLD_LIT");
        assertRejected(json, "FULLBRIGHT");
    }
}
