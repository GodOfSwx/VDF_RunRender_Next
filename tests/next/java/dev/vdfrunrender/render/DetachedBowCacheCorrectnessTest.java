package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 4 Test Suite: Detached Bow Geometry/Appearance Decoupling & Cache Correctness.
 * Enforces:
 * 1. Preset color differentiation (vapor white, fiery orange, electric cyan).
 * 2. Complete appearance isolation between effects sharing the same renderer.
 * 3. Geometry mesh cache reuse without thrashing when appearance/preset differs.
 * 4. Dynamic rim brightness and edge sharpness modulation at submission time.
 */
class DetachedBowCacheCorrectnessTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            colors.clear();
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static AerodynamicSnapshot createDetachedBowSnapshot(int presetOrdinal, float rimMul, float sharpMul) {
        var s = new AerodynamicSnapshot();
        s.active = true;
        s.projectileAlive = true;
        s.mach = 2.5;
        s.regime = ShockRegime.DETACHED_BOW;
        s.shockDetachmentDelta = 0.5;
        s.shockKappa = 1.0 / 1.2;
        s.shockEccentricity = 1.1;
        s.baseRadius = 1.0;
        s.shockDirX = 0; s.shockDirY = 0; s.shockDirZ = 1;
        s.stylePresetOrdinal = presetOrdinal;
        s.visualRimBrightness = rimMul;
        s.visualEdgeSharpness = sharpMul;
        s.visualScaleRadius = 1.0;
        s.visualScaleLength = 1.0;
        return s;
    }

    @Test
    @DisplayName("Preset color differentiation: subtle/legacy (vapor white), heavy (orange), anime (cyan)")
    void testPresetColorDifferentiation() {
        var renderer = new AttachedShockRenderer(8, 4);
        var consumer = new RecordedVertexConsumer();

        // 0: Subtle realistic -> vapor white (0.90, 0.95, 1.0)
        var subtle = createDetachedBowSnapshot(0, 1.0f, 1.0f);
        renderer.renderShock(consumer, subtle, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertFalse(consumer.colors.isEmpty());
        for (float[] c : consumer.colors) {
            assertEquals(0.90f, c[0], 0.05f);
            assertEquals(0.95f, c[1], 0.05f);
            assertEquals(1.00f, c[2], 0.05f);
        }

        // 2: Heavy kinetic -> fiery orange (1.0, 0.50, 0.12)
        consumer.clear();
        var heavy = createDetachedBowSnapshot(2, 1.0f, 1.0f);
        renderer.renderShock(consumer, heavy, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertFalse(consumer.colors.isEmpty());
        for (float[] c : consumer.colors) {
            assertEquals(1.00f, c[0], 0.05f);
            assertEquals(0.50f, c[1], 0.05f);
            assertEquals(0.12f, c[2], 0.05f);
        }

        // 3: Anime stylized -> electric cyan (0.08, 0.85, 1.0)
        consumer.clear();
        var anime = createDetachedBowSnapshot(3, 1.0f, 1.0f);
        renderer.renderShock(consumer, anime, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertFalse(consumer.colors.isEmpty());
        for (float[] c : consumer.colors) {
            assertEquals(0.08f, c[0], 0.05f);
            assertEquals(0.85f, c[1], 0.05f);
            assertEquals(1.00f, c[2], 0.05f);
        }
    }

    @Test
    @DisplayName("Appearance isolation between effects sharing the same renderer instance")
    void testAppearanceIsolationBetweenEffects() {
        var renderer = new AttachedShockRenderer(8, 4);
        var consumerHeavy = new RecordedVertexConsumer();
        var consumerAnime = new RecordedVertexConsumer();

        var heavy = createDetachedBowSnapshot(2, 1.0f, 1.0f);
        var anime = createDetachedBowSnapshot(3, 1.0f, 1.0f);

        // Render sequentially in the same frame
        renderer.renderShock(consumerHeavy, heavy, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        renderer.renderShock(consumerAnime, anime, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        // Verify Heavy has orange vertices
        assertFalse(consumerHeavy.colors.isEmpty());
        for (float[] c : consumerHeavy.colors) {
            assertEquals(1.00f, c[0], 0.05f);
            assertEquals(0.50f, c[1], 0.05f);
            assertEquals(0.12f, c[2], 0.05f);
        }

        // Verify Anime has cyan vertices without any orange contamination
        assertFalse(consumerAnime.colors.isEmpty());
        for (float[] c : consumerAnime.colors) {
            assertEquals(0.08f, c[0], 0.05f);
            assertEquals(0.85f, c[1], 0.05f);
            assertEquals(1.00f, c[2], 0.05f);
        }
    }

    @Test
    @DisplayName("Zero cache thrashing: shared geometry is generated once across multiple presets")
    void testNoCacheThrashingForSharedGeometry() {
        var renderer = new AttachedShockRenderer(8, 4);
        var consumer = new RecordedVertexConsumer();

        var heavy = createDetachedBowSnapshot(2, 1.0f, 1.0f);
        var anime = createDetachedBowSnapshot(3, 1.0f, 1.0f);

        // Alternate renders 10 times
        for (int i = 0; i < 5; i++) {
            consumer.clear();
            renderer.renderShock(consumer, heavy, Vec3.ZERO, new Matrix4f(), 1.0f, false);
            consumer.clear();
            renderer.renderShock(consumer, anime, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        }

        // Geometry is identical: mesh must be generated exactly ONCE, not 10 times!
        assertEquals(1, renderer.getBowMeshGenerationCount(),
                "Mesh buffer should not be regenerated when only appearance/preset differs");
    }

    @Test
    @DisplayName("Rim brightness and sharpness modulation applies dynamically without mesh regeneration")
    void testRimBrightnessAndSharpnessOverrideRespected() {
        var renderer = new AttachedShockRenderer(8, 4);
        var consumer1 = new RecordedVertexConsumer();
        var consumer2 = new RecordedVertexConsumer();

        var snap1 = createDetachedBowSnapshot(0, 1.0f, 1.0f);
        renderer.renderShock(consumer1, snap1, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        int genCount1 = renderer.getBowMeshGenerationCount();
        assertEquals(1, genCount1);

        // Now render with boosted rim brightness (2.0f) and sharpness (2.0f)
        var snap2 = createDetachedBowSnapshot(0, 2.0f, 2.0f);
        renderer.renderShock(consumer2, snap2, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        int genCount2 = renderer.getBowMeshGenerationCount();

        // Must NOT regenerate mesh
        assertEquals(1, genCount2, "Changing rim brightness/sharpness must not trigger mesh regeneration");

        // Alphas in consumer2 must be higher than consumer1
        assertFalse(consumer1.colors.isEmpty());
        assertFalse(consumer2.colors.isEmpty());
        // Check peak alpha (rim) in both
        float maxAlpha1 = 0.0f;
        for (float[] c : consumer1.colors) maxAlpha1 = Math.max(maxAlpha1, c[3]);
        float maxAlpha2 = 0.0f;
        for (float[] c : consumer2.colors) maxAlpha2 = Math.max(maxAlpha2, c[3]);

        assertTrue(maxAlpha2 > maxAlpha1, "Boosted rim brightness/sharpness must produce higher alpha");
    }

    @Test
    @DisplayName("P2-01: Explicit rim_brightness: 0 and edge_sharpness: 0 are honored (not replaced with 1.0)")
    void testExplicitZeroBrightnessAndSharpnessHonored() {
        var renderer = new AttachedShockRenderer();
        var consumerZero = new RecordedVertexConsumer();
        var consumerDefault = new RecordedVertexConsumer();

        var snapZero = createDetachedBowSnapshot(0, 0.0f, 0.0f);
        renderer.renderShock(consumerZero, snapZero, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        var snapDefault = createDetachedBowSnapshot(0, 1.0f, 1.0f);
        renderer.renderShock(consumerDefault, snapDefault, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumerZero.colors.isEmpty());
        assertFalse(consumerDefault.colors.isEmpty());

        float maxAlphaZero = 0.0f;
        for (float[] c : consumerZero.colors) maxAlphaZero = Math.max(maxAlphaZero, c[3]);
        float maxAlphaDefault = 0.0f;
        for (float[] c : consumerDefault.colors) maxAlphaDefault = Math.max(maxAlphaDefault, c[3]);

        // When rim_brightness is 0, alpha is Math.clamp((0.15f * 0 + u * (0.95 * 0 - ...)), 0, 1) = 0.0f
        assertEquals(0.0f, maxAlphaZero, 1e-6f, "Explicit rim_brightness=0 must produce 0 alpha, not fall back to 1.0");
        assertTrue(maxAlphaDefault > 0.5f, "Default rim_brightness=1 produces positive alpha");
    }

    @Test
    @DisplayName("P2 Regression: Production path preserves authored legacy appearance aliases (wake_rim_brightness=0, wake_edge_sharpness=1.8)")
    void testLegacyAppearanceAuthoredZeroRimBrightnessAndSharpness() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_zero_appearance",
          "default_parameters": {
            "aerodynamic_enabled": 1.0,
            "aerodynamic_base_radius": 0.5,
            "wake_rim_brightness": 0.0,
            "wake_edge_sharpness": 1.8
          },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        // Verify VdfInstance visual fields
        assertEquals(0.0f, instance.visualRimBrightness, 1e-6f, "Instance must preserve authored wake_rim_brightness=0.0");
        assertEquals(1.8f, instance.visualEdgeSharpness, 1e-6f, "Instance must preserve authored wake_edge_sharpness=1.8");

        // Tick instance and verify mailbox published snapshot
        instance.tick(0.05);
        instance.prepareRender(0.0f);
        assertNotNull(instance.aerodynamicMailbox, "Aerodynamic mailbox must be initialized");
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(0.0f, snapshot.visualRimBrightness, 1e-6f, "Snapshot must inherit visualRimBrightness=0.0");
        assertEquals(1.8f, snapshot.visualEdgeSharpness, 1e-6f, "Snapshot must inherit visualEdgeSharpness=1.8");

        // Render through AttachedShockRenderer and verify rim vertex alpha is 0.0f
        var renderer = new AttachedShockRenderer();
        var consumer = new RecordedVertexConsumer();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.colors.isEmpty(), "Renderer must emit vertices");
        float maxAlpha = 0.0f;
        for (float[] c : consumer.colors) maxAlpha = Math.max(maxAlpha, c[3]);
        assertEquals(0.0f, maxAlpha, 1e-6f, "Rim alpha component must be 0.0f when wake_rim_brightness=0");
    }

    @Test
    @DisplayName("P2 Regression: Production path falls back to legacy preset defaults when appearance aliases are omitted")
    void testLegacyAppearanceOmittedAliasesUsePresetDefaults() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:legacy_omitted_appearance",
          "default_parameters": {
            "aerodynamic_enabled": 1.0,
            "aerodynamic_base_radius": 0.5
          },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        // Verify default preset values (1.0f for legacy_adaptive)
        assertEquals(1.0f, instance.visualRimBrightness, 1e-6f, "Omitted rim brightness must default to preset default 1.0");
        assertEquals(1.0f, instance.visualEdgeSharpness, 1e-6f, "Omitted edge sharpness must default to preset default 1.0");

        // Tick instance and verify snapshot
        instance.tick(0.05);
        instance.prepareRender(0.0f);
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(1.0f, snapshot.visualRimBrightness, 1e-6f);
        assertEquals(1.0f, snapshot.visualEdgeSharpness, 1e-6f);

        // Render and verify rim produces visible alpha
        var renderer = new AttachedShockRenderer();
        var consumer = new RecordedVertexConsumer();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.colors.isEmpty());
        float maxAlpha = 0.0f;
        for (float[] c : consumer.colors) maxAlpha = Math.max(maxAlpha, c[3]);
        assertTrue(maxAlpha > 0.5f, "Default appearance must produce visible rim alpha");
    }

    @Test
    @DisplayName("P2 Regression: Explicit V1 schema does NOT inherit legacy wake aliases from default_parameters")
    void testExplicitV1SchemaDoesNotInheritLegacyWakeAliases() {
        String json = """
        {
          "vdf_version": 1,
          "id": "test:explicit_v1_isolation",
          "default_parameters": {
            "wake_rim_brightness": 0.0,
            "wake_edge_sharpness": 0.2
          },
          "materials": [ { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" } ],
          "geometries": [ { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 } ],
          "paths": [ { "id": "p_lin", "kind": "LINEAR", "start": [0,0,0], "end": [0,0,50] } ],
          "components": [
            {
              "id": "bullet",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "p_lin",
              "drivers": [],
              "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
              "aerodynamics": {
                "enabled": true,
                "preset": "heavy_kinetic"
              }
            }
          ],
          "composition": {
            "initial_phase": "f",
            "phases": [ { "id": "f", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" } } ],
            "transitions": []
          }
        }
        """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        // Heavy kinetic preset defaults: rimBrightness = 1.3f, edgeSharpness = 1.0f
        // Legacy wake_rim_brightness = 0.0 in default_parameters must NOT override explicit V1!
        assertEquals(1.3f, instance.visualRimBrightness, 1e-6f, "Explicit V1 must use preset default (1.3), not legacy alias (0.0)");
        assertEquals(1.0f, instance.visualEdgeSharpness, 1e-6f, "Explicit V1 must use preset default (1.0), not legacy alias (0.2)");
    }
}
