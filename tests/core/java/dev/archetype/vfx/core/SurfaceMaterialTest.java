package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import dev.archetype.vfx.core.Model.*;

final class SurfaceMaterialTest {

    @Test
    void testVec2Operations() {
        Vec2 v1 = new Vec2(2.0, 3.0);
        Vec2 v2 = new Vec2(1.0, 0.5);
        assertEquals(new Vec2(3.0, 3.5), v1.add(v2));
        assertEquals(new Vec2(1.0, 2.5), v1.subtract(v2));
        assertEquals(new Vec2(4.0, 6.0), v1.scale(2.0));
        assertThrows(CoreException.class, () -> new Vec2(Double.NaN, 0));
        assertThrows(CoreException.class, () -> new Vec2(0, Double.POSITIVE_INFINITY));
    }

    @Test
    void testTextureSetAndChannelMask() {
        TextureSet set = new TextureSet("test:textures/color.png", "test:textures/normal.png", null, null, null);
        assertEquals(1 | 2, set.channelMask());
        assertNotNull(set.color());
        assertNotNull(set.normal());
        assertNull(set.mask());
        assertNull(set.flow());
        assertNull(set.distortion());

        TextureSet full = new TextureSet(
            "test:textures/color.png",
            "test:textures/normal.png",
            "test:textures/mask.png",
            "test:textures/flow.png",
            "test:textures/dist.png"
        );
        assertEquals(1 | 2 | 4 | 8 | 16, full.channelMask());

        // Invalid resource location syntax
        assertThrows(CoreException.class, () -> new TextureSet("invalid color", null, null, null, null));
    }

    @Test
    void testFlipbookSpec() {
        FlipbookSpec fb = new FlipbookSpec(4, 4, 16.0, true);
        assertEquals(16, fb.frameCount());
        assertEquals(0.25, fb.invColumns(), 1e-6);
        assertEquals(0.25, fb.invRows(), 1e-6);
        assertTrue(fb.interpolateFrames());

        assertThrows(CoreException.class, () -> new FlipbookSpec(0, 4, 16.0, true));
        assertThrows(CoreException.class, () -> new FlipbookSpec(4, 0, 16.0, true));
        assertThrows(CoreException.class, () -> new FlipbookSpec(4, 4, -1.0, true));
    }

    @Test
    void testSurfaceMaterialValidation() {
        TextureSet tex = new TextureSet("test:textures/color.png", null, null, null, null);
        UvTransform uv = UvTransform.IDENTITY;
        DepthFadeSpec depthFade = new DepthFadeSpec(true, 0.5);

        SurfaceMaterial mat = new SurfaceMaterial(
            tex, uv, null, null,
            0.5, 1.0, 0.0, 0.1, depthFade,
            null, null, null
        );
        assertEquals(0.5, mat.roughness());
        assertEquals(1.0, mat.normalStrength());
        assertEquals(0.1, mat.alphaCutoff());
        assertEquals(CullMode.NONE, mat.cullMode());
        assertTrue(mat.depthFade().enabled());
        assertEquals(0.5, mat.depthFade().distance());
        assertEquals(1, mat.textureChannelMask());

        // Invalid roughness
        assertThrows(CoreException.class, () -> new SurfaceMaterial(
            tex, uv, null, null, -0.1, 1.0, 0.0, 0.0, DepthFadeSpec.DISABLED, null, null, null
        ));
        assertThrows(CoreException.class, () -> new SurfaceMaterial(
            tex, uv, null, null, 1.5, 1.0, 0.0, 0.0, DepthFadeSpec.DISABLED, null, null, null
        ));
        // Invalid normalStrength
        assertThrows(CoreException.class, () -> new SurfaceMaterial(
            tex, uv, null, null, 0.5, -0.1, 0.0, 0.0, DepthFadeSpec.DISABLED, null, null, null
        ));
        // Invalid alphaCutoff
        assertThrows(CoreException.class, () -> new SurfaceMaterial(
            tex, uv, null, null, 0.5, 1.0, 0.0, -0.1, DepthFadeSpec.DISABLED, null, null, null
        ));
    }

    @Test
    void testVdfLoaderSurfaceParsing() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:surface_effect",
          "materials": [
            {
              "id": "mat_surface",
              "color": [1, 1, 1, 1],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT",
              "surface": {
                "textures": {
                  "color": "test:textures/albedo.png",
                  "normal": "test:textures/normal.png",
                  "mask": "test:textures/mask.png",
                  "flow": "test:textures/flow.png",
                  "distortion": "test:textures/dist.png"
                },
                "uv": {
                  "scale": [2.0, 2.0],
                  "offset": [0.1, 0.2],
                  "rotation": 45.0,
                  "velocity": [0.5, 0.0]
                },
                "flow": {
                  "strength": 0.2,
                  "direction": [1.0, 0.0],
                  "speed": 1.5
                },
                "flipbook": {
                  "columns": 4,
                  "rows": 4,
                  "fps": 24.0,
                  "interpolate_frames": true
                },
                "roughness": 0.3,
                "normal_strength": 1.2,
                "emission": 2.5,
                "alpha_cutoff": 0.05,
                "fresnel": { "enabled": true, "power": 2.5, "intensity": 0.6, "opacity_mask": true },
                "depth_fade": {
                  "enabled": true,
                  "distance": 0.75
                }
              }
            }
          ],
          "paths": [
            { "id": "p0", "kind": "LINEAR", "space": "WORLD", "start": [0,0,0], "end": [0,1,0] }
          ],
          "geometries": [
            { "id": "g0", "kind": "ANNULUS", "inner_radius": 0.5, "outer_radius": 1.0, "plane": "XZ" }
          ],
          "components": [
            { "id": "c0", "role": "CORE", "path": "p0", "geometry": "g0", "material": "mat_surface", "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0 }, "drivers": [] }
          ],
          "composition": {
            "initial_phase": "start",
            "phases": [
              { "id": "start", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;

        Definition def = VdfLoader.load(json);
        Material mat = def.materials().get("mat_surface");
        assertNotNull(mat);
        assertTrue(mat.materialV4());
        assertNotNull(mat.spec().surface());
        assertEquals(2.5, ExpressionEvaluator.evaluate(mat.emissionProgram(), new double[0], new double[64]));

        SurfaceMaterial surf = mat.spec().surface();
        assertTrue(surf.fresnel().opacityMask());
        assertEquals(2.5, surf.fresnel().power());
        String legacyFresnel = json.replace(", \"opacity_mask\": true", "");
        assertFalse(VdfLoader.load(legacyFresnel).materials().get("mat_surface").spec().surface().fresnel().opacityMask());
        assertFalse(new MaterialFresnel(true, 2.5, 0.6).opacityMask());
        assertThrows(CoreException.class, () -> VdfLoader.load(json.replace("\"opacity_mask\": true", "\"opacity_mask\": 1")));
        assertEquals(31, surf.textureChannelMask()); // 1 | 2 | 4 | 8 | 16
        assertEquals("test:textures/albedo.png", surf.textures().color());
        assertEquals("test:textures/normal.png", surf.textures().normal());
        assertEquals(new Vec2(2.0, 2.0), surf.uv().scale());
        assertEquals(new Vec2(0.1, 0.2), surf.uv().offset());
        assertEquals(45.0, surf.uv().rotation());
        assertEquals(new Vec2(0.5, 0.0), surf.uv().velocity());
        assertEquals(UvProjection.UV, surf.uv().projection());

        assertNotNull(surf.flow());
        assertEquals(0.2, surf.flow().strength());
        assertEquals(new Vec2(1.0, 0.0), surf.flow().direction());
        assertEquals(1.5, surf.flow().speed());

        assertNotNull(surf.flipbook());
        assertEquals(16, surf.flipbookFrameCount());
        assertEquals(0.25, surf.flipbookInvCol(), 1e-6);
        assertEquals(0.25, surf.flipbookInvRow(), 1e-6);

        assertEquals(0.3, surf.roughness());
        assertEquals(1.2, surf.normalStrength());
        assertEquals(0.05, surf.alphaCutoff());
        assertTrue(surf.depthFade().enabled());
        assertEquals(0.75, surf.depthFade().distance());
    }

    @Test
    void testTriplanarUvProjectionParsingAndChannelContract() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:triplanar_surface",
          "materials": [{
            "id": "mat",
            "color": [1, 1, 1, 1],
            "blend": "OPAQUE",
            "lighting": "FULLBRIGHT",
            "surface": {
              "textures": { "color": "test:textures/crystal.png" },
              "uv": { "projection": "TRIPLANAR", "scale": [2, 2] },
              "flipbook": {
                "columns": 4,
                "rows": 4,
                "fps": 18,
                "interpolate_frames": true
              },
              "cull_mode": "BACK"
            }
          }],
          "paths": [{ "id": "p", "kind": "LINEAR", "space": "WORLD", "start": [0,0,0], "end": [0,1,0] }],
          "geometries": [{ "id": "g", "kind": "CUBE", "size": 1.0 }],
          "components": [{ "id": "c", "role": "CORE", "path": "p", "geometry": "g", "material": "mat",
            "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0 }, "drivers": [] }],
          "composition": { "initial_phase": "start", "phases": [{ "id": "start", "components": ["c"],
            "completion": { "kind": "ALL_COMPONENTS" } }], "transitions": [] }
        }
        """;

        SurfaceMaterial surface = VdfLoader.load(json).materials().get("mat").spec().surface();
        assertEquals(UvProjection.TRIPLANAR, surface.uv().projection());
        assertEquals(new Vec2(2, 2), surface.uv().scale());
        assertNotNull(surface.flipbook());
        assertEquals(16, surface.flipbookFrameCount());
        assertTrue(surface.flipbook().interpolateFrames());
        assertEquals(CullMode.BACK, surface.cullMode());

        TextureSet withMask = new TextureSet("test:textures/color.png", null, "test:textures/mask.png", null, null);
        assertDoesNotThrow(() -> new SurfaceMaterial(
                withMask, new UvTransform(Vec2.ONE, Vec2.ZERO, 0.0, Vec2.ZERO, UvProjection.TRIPLANAR),
                null, null, 0.5, 1.0, 0.0, 0.0, DepthFadeSpec.DISABLED, null, null, null));

        TextureSet withNormal = new TextureSet("test:textures/color.png", "test:textures/normal.png", null, null, null);
        assertThrows(CoreException.class, () -> new SurfaceMaterial(
                withNormal, new UvTransform(Vec2.ONE, Vec2.ZERO, 0.0, Vec2.ZERO, UvProjection.TRIPLANAR),
                null, null, 0.5, 1.0, 0.0, 0.0, DepthFadeSpec.DISABLED, null, null, null));
    }

    @Test
    void testLegacyV2Rejected() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_v2_rejected",
          "materials": [
            {
              "id": "mat_v2",
              "color": [1, 1, 1, 1],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT",
              "texture": "test:textures/core.png",
              "v2": {
                "emission": { "intensity": 3.0 }
              }
            }
          ],
          "paths": [
            { "id": "p0", "kind": "LINEAR", "space": "WORLD", "start": [0,0,0], "end": [0,1,0] }
          ],
          "geometries": [
            { "id": "g0", "kind": "ANNULUS", "inner_radius": 0.5, "outer_radius": 1.0, "plane": "XZ" }
          ],
          "components": [
            { "id": "c0", "role": "CORE", "path": "p0", "geometry": "g0", "material": "mat_v2", "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0 }, "drivers": [] }
          ],
          "composition": {
            "initial_phase": "start",
            "phases": [
              { "id": "start", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;

        CoreException ex = assertThrows(CoreException.class, () -> VdfLoader.load(json));
        assertEquals("CORE_UNKNOWN_FIELD", ex.code());
    }

    @Test
    void testDefaultEmissionWithoutSurfaceOrEmissionProperty() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:default_emission",
          "materials": [
            {
              "id": "mat_no_emission",
              "color": [1, 1, 1, 1],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT"
            },
            {
              "id": "mat_surface_no_emission",
              "color": [1, 1, 1, 1],
              "blend": "ALPHA",
              "lighting": "FULLBRIGHT",
              "surface": {
                "roughness": 0.5
              }
            }
          ],
          "paths": [
            { "id": "p0", "kind": "LINEAR", "space": "WORLD", "start": [0,0,0], "end": [0,1,0] }
          ],
          "geometries": [
            { "id": "g0", "kind": "ANNULUS", "inner_radius": 0.5, "outer_radius": 1.0, "plane": "XZ" }
          ],
          "components": [
            { "id": "c0", "role": "CORE", "path": "p0", "geometry": "g0", "material": "mat_no_emission", "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 1.0 }, "drivers": [] }
          ],
          "composition": {
            "initial_phase": "start",
            "phases": [
              { "id": "start", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
            ],
            "transitions": []
          }
        }
        """;

        Definition def = VdfLoader.load(json);
        Material mat1 = def.materials().get("mat_no_emission");
        assertFalse(mat1.materialV4());
        assertEquals(0.0, ExpressionEvaluator.evaluate(mat1.emissionProgram(), new double[0], new double[64]));

        Material mat2 = def.materials().get("mat_surface_no_emission");
        assertTrue(mat2.materialV4());
        assertEquals(0.0, ExpressionEvaluator.evaluate(mat2.emissionProgram(), new double[0], new double[64]));
    }
}
