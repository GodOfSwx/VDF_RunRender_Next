package dev.vdfrunrender.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.AirTunnelSpec;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import dev.vdfrunrender.runtime.AirTunnelPlayback;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Air tunnel rendering")
class AirTunnelRendererTest {
    private static final class RecordingConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            colors.add(new float[]{0, 0, 0, 0});
            return this;
        }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            colors.add(new float[]{0, 0, 0, 0});
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.set(colors.size() - 1, new float[]{r, g, b, a});
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Eight translucent white wake caps span the flight and grow beyond twice the sphere radius")
    void wakeCapsAreWhiteLargeAndFinite() {
        var playback = new AirTunnelPlayback(-6, 1.05, 0, 1, 0, 0, 12, 75, 0.42);
        var renderer = new AirTunnelRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, 0.30, out, Vec3.ZERO, new Matrix4f(), false, true, 12);

        int expectedVertices = AirTunnelProfile.WAKE_COUNT * 11 * 12 * 3;
        assertEquals(expectedVertices, out.vertices.size());
        assertEquals(expectedVertices, renderer.vertexCost(playback, 0.30, false, true, 12));
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < out.vertices.size(); i++) {
            float[] vertex = out.vertices.get(i), color = out.colors.get(i);
            assertTrue(Float.isFinite(vertex[0]) && Float.isFinite(vertex[1]) && Float.isFinite(vertex[2]));
            assertEquals(1.0f, color[0]);
            assertEquals(1.0f, color[1]);
            assertEquals(1.0f, color[2]);
            assertTrue(Float.isFinite(color[3]) && color[3] >= 0.0f && color[3] <= 1.0f);
            minX = Math.min(minX, vertex[0]); maxX = Math.max(maxX, vertex[0]);
            minY = Math.min(minY, vertex[1]); maxY = Math.max(maxY, vertex[1]);
        }
        assertTrue(minX < -6.0f, "the first cap should extend behind the launch point");
        assertEquals(6.0f, maxX, 1e-5f, "the last cap should reach the end of the projectile path");
        assertTrue(maxY - minY > 4.0f * playback.radius(), "the expanded cap should exceed twice the ball radius on both sides");
    }

    @Test
    @DisplayName("Short sheath begins ahead of the nose and ends less than one radius behind")
    void sheathWrapsNoseAndShortRear() {
        var playback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42);
        var renderer = new AirTunnelRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, 0.08, out, Vec3.ZERO, new Matrix4f(), true, false, 28);

        assertEquals(10 * AirTunnelRenderer.SHEATH_SECTORS * 2 * 3, out.vertices.size());
        assertEquals(out.vertices.size(), renderer.vertexCost(playback, 0.08, true, false, 28));
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < out.vertices.size(); i++) {
            float[] vertex = out.vertices.get(i), color = out.colors.get(i);
            minX = Math.min(minX, vertex[0]); maxX = Math.max(maxX, vertex[0]);
            assertTrue(Float.isFinite(vertex[0]) && Float.isFinite(vertex[1]) && Float.isFinite(vertex[2]));
            assertTrue(color[3] >= 0.0f && color[3] <= 0.065f);
        }
        assertEquals(5.26, minX, 1e-5);
        assertEquals(6.49, maxX, 1e-5);
    }

    @Test
    @DisplayName("Air tunnel accepts only the fixed local straight sphere projectile")
    void validatesDefinitionShape() throws Exception {
        String json;
        try (InputStream input = getClass().getResourceAsStream("/assets/vdfrunrender/vdf/audit/aero_sphere_meteor.vdf.json")) {
            assertNotNull(input);
            json = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("heavy_kinetic", "air_tunnel");
        }
        var definition = VdfLoader.load(json);
        assertDoesNotThrow(() -> AirTunnelPlayback.validate(definition));
        var bound = VdfLoader.bind(definition, Map.of("range", 12.0, "speed", 75.0));
        var playback = new AirTunnelPlayback(bound, Vec3.ZERO, new Vec3(1, 0, 0), 0.6, AirTunnelSpec.DEFAULT);
        assertEquals(12.0, playback.range());
        assertEquals(75.0, playback.speed());
        assertEquals(0.16, playback.flightDuration(), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> AirTunnelPlayback.validate(VdfLoader.load(json.replace("air_tunnel", "heavy_kinetic"))));
        String mismatchedLifetime = json.replace("heavy_kinetic", "air_tunnel")
                .replace("{\"parameter\": \"range\", \"divisor\": \"speed\"}", "0.25");
        assertThrows(IllegalArgumentException.class, () -> AirTunnelPlayback.validate(VdfLoader.load(mismatchedLifetime)));
    }

    @Test
    @DisplayName("Culling and quality costs stop at the shared fade deadline")
    void countsAndBoundsFollowFadeWindow() {
        var playback = new AirTunnelPlayback(0, 0, 0, 0, 0, 1, 12, 75, 0.42);
        var renderer = new AirTunnelRenderer();
        var bounds = new RenderBounds();
        renderer.accumulateBounds(bounds, playback, 0.30, false, true);
        assertFalse(bounds.isEmpty());
        assertEquals(0, renderer.vertexCost(playback, playback.endTime(), true, true, 28));
        assertTrue(renderer.primitiveCost(playback, 0.30, false, true, 6) > 0);
    }

    @Test
    @DisplayName("Arbitrary wake count scaling directly drives geometry, primitiveCost, and bounds")
    void wakeCountScaling() {
        int[] counts = {2, 5, 8, 64};
        for (int count : counts) {
            var spec = new AirTunnelSpec(count, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0);
            var playback = new AirTunnelPlayback(-6, 1.05, 0, 1, 0, 0, 12, 75, 0.42, spec);
            var renderer = new AirTunnelRenderer();
            var out = new RecordingConsumer();
            renderer.render(playback, 0.30, out, Vec3.ZERO, new Matrix4f(), false, true, 12);

            int expectedTriangles = count * 11 * 12;
            int expectedVertices = expectedTriangles * 3;
            assertEquals(expectedVertices, out.vertices.size(), "Rendered vertices mismatch for count " + count);
            assertEquals(expectedTriangles, renderer.primitiveCost(playback, 0.30, false, true, 12));
            assertEquals(expectedVertices, renderer.vertexCost(playback, 0.30, false, true, 12));

            var bounds = new RenderBounds();
            renderer.accumulateBounds(bounds, playback, 0.30, false, true);
            assertFalse(bounds.isEmpty());
            for (float[] vertex : out.vertices) {
                assertTrue(vertex[0] >= bounds.minX() - 1e-4 && vertex[0] <= bounds.maxX() + 1e-4);
                assertTrue(vertex[1] >= bounds.minY() - 1e-4 && vertex[1] <= bounds.maxY() + 1e-4);
                assertTrue(vertex[2] >= bounds.minZ() - 1e-4 && vertex[2] <= bounds.maxZ() + 1e-4);
            }
        }
    }

    @Test
    @DisplayName("Sheath opacity scale 0 emits no vertices, zero cost, and empty bounds")
    void sheathOpacityZeroEmitsNothing() {
        var spec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 0.0);
        var playback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, spec);
        var renderer = new AirTunnelRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, 0.08, out, Vec3.ZERO, new Matrix4f(), true, false, 28);
        assertEquals(0, out.vertices.size());
        assertEquals(0, renderer.primitiveCost(playback, 0.08, true, false, 28));
        assertEquals(0, renderer.vertexCost(playback, 0.08, true, false, 28));

        var bounds = new RenderBounds();
        renderer.accumulateBounds(bounds, playback, 0.08, true, false);
        assertTrue(bounds.isEmpty());
    }

    @Test
    @DisplayName("Sheath geometric modifications scale coordinates and alpha accurately")
    void sheathModificationsTransformGeometry() {
        var basePlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, AirTunnelSpec.DEFAULT);
        var frontPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42,
                new AirTunnelSpec(8, 2.0, 0.74 / 0.42, 1.0, 1.0));
        var rearPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42,
                new AirTunnelSpec(8, 0.49 / 0.42, 2.0, 1.0, 1.0));
        var widthPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42,
                new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.5, 1.0));
        var opacityPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42,
                new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 0.5));

        var renderer = new AirTunnelRenderer();
        var baseOut = new RecordingConsumer();
        var frontOut = new RecordingConsumer();
        var rearOut = new RecordingConsumer();
        var widthOut = new RecordingConsumer();
        var opacityOut = new RecordingConsumer();

        renderer.render(basePlayback, 0.08, baseOut, Vec3.ZERO, new Matrix4f(), true, false, 28);
        renderer.render(frontPlayback, 0.08, frontOut, Vec3.ZERO, new Matrix4f(), true, false, 28);
        renderer.render(rearPlayback, 0.08, rearOut, Vec3.ZERO, new Matrix4f(), true, false, 28);
        renderer.render(widthPlayback, 0.08, widthOut, Vec3.ZERO, new Matrix4f(), true, false, 28);
        renderer.render(opacityPlayback, 0.08, opacityOut, Vec3.ZERO, new Matrix4f(), true, false, 28);

        float maxBaseX = Float.NEGATIVE_INFINITY, maxFrontX = Float.NEGATIVE_INFINITY;
        float minBaseX = Float.POSITIVE_INFINITY, minFrontX = Float.POSITIVE_INFINITY;
        for (float[] v : baseOut.vertices) {
            maxBaseX = Math.max(maxBaseX, v[0]);
            minBaseX = Math.min(minBaseX, v[0]);
        }
        for (float[] v : frontOut.vertices) {
            maxFrontX = Math.max(maxFrontX, v[0]);
            minFrontX = Math.min(minFrontX, v[0]);
        }
        assertTrue(maxFrontX > maxBaseX, "Front ratio 2.0 should extend nose forward");
        assertEquals(minBaseX, minFrontX, 1e-4, "Rear extent should be unchanged by front ratio change");

        float minRearX = Float.POSITIVE_INFINITY, maxRearX = Float.NEGATIVE_INFINITY;
        for (float[] v : rearOut.vertices) {
            minRearX = Math.min(minRearX, v[0]);
            maxRearX = Math.max(maxRearX, v[0]);
        }
        assertTrue(minRearX < minBaseX, "Rear ratio 2.0 should extend rear backward");
        assertEquals(maxBaseX, maxRearX, 1e-4, "Front extent should be unchanged by rear ratio change");

        float maxBaseRadius = 0, maxWidthRadius = 0;
        for (float[] v : baseOut.vertices) maxBaseRadius = Math.max(maxBaseRadius, (float) Math.hypot(v[1], v[2]));
        for (float[] v : widthOut.vertices) maxWidthRadius = Math.max(maxWidthRadius, (float) Math.hypot(v[1], v[2]));
        assertEquals(maxBaseRadius * 1.5f, maxWidthRadius, 1e-4);

        for (int i = 0; i < baseOut.vertices.size(); i++) {
            assertArrayEquals(baseOut.vertices.get(i), opacityOut.vertices.get(i), 1e-5f);
            assertEquals(baseOut.colors.get(i)[3] * 0.5f, opacityOut.colors.get(i)[3], 1e-5f);
        }
    }

    @Test
    @DisplayName("Paired JSON single-field overrides verify decode through render pipeline")
    void pairedJsonSingleFieldOverrides() throws Exception {
        String baseJson;
        try (InputStream input = getClass().getResourceAsStream("/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json")) {
            assertNotNull(input);
            baseJson = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        var docFront = JsonParser.parseString(baseJson).getAsJsonObject();
        var aero = docFront.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics");
        var overrides = new JsonObject();
        var tunnel = new JsonObject();
        tunnel.addProperty("sheath_front_ratio", 2.5);
        overrides.add("air_tunnel", tunnel);
        aero.add("overrides", overrides);

        var defBase = FlightDocuments.load(baseJson);
        var defFront = FlightDocuments.load(docFront.toString());

        var instBase = new VdfInstance(defBase, Vec3.ZERO, new Vec3(1, 0, 0), Map.of(), 101);
        var instFront = new VdfInstance(defFront, Vec3.ZERO, new Vec3(1, 0, 0), Map.of(), 101);

        var renderer = new AirTunnelRenderer();
        var outBase = new RecordingConsumer();
        var outFront = new RecordingConsumer();

        renderer.render(instBase.airTunnelPlayback, 0.08, outBase, Vec3.ZERO, new Matrix4f(), true, false, 28);
        renderer.render(instFront.airTunnelPlayback, 0.08, outFront, Vec3.ZERO, new Matrix4f(), true, false, 28);

        float maxBaseX = Float.NEGATIVE_INFINITY, maxFrontX = Float.NEGATIVE_INFINITY;
        for (float[] v : outBase.vertices) maxBaseX = Math.max(maxBaseX, v[0]);
        for (float[] v : outFront.vertices) maxFrontX = Math.max(maxFrontX, v[0]);
        assertTrue(maxFrontX > maxBaseX);
    }

    @Test
    @DisplayName("Bounds contain vertices under vertical flight and extreme coordinates")
    void boundsContainVerticesUnderExtremeCoordinates() {
        var spec64 = new AirTunnelSpec(64, 2.0, 2.0, 2.0, 1.0);
        var verticalPlayback = new AirTunnelPlayback(1e6, 200.0, -1e6, 0.0, 1.0, 0.0, 50.0, 100.0, 0.42, spec64);
        var renderer = new AirTunnelRenderer();

        var outSheath = new RecordingConsumer();
        renderer.render(verticalPlayback, 0.08, outSheath, Vec3.ZERO, new Matrix4f(), true, false, 28);
        var sheathBounds = new RenderBounds();
        renderer.accumulateBounds(sheathBounds, verticalPlayback, 0.08, true, false);
        assertFalse(sheathBounds.isEmpty());
        double tol = 0.1;
        for (float[] v : outSheath.vertices) {
            assertTrue(v[0] >= sheathBounds.minX() - tol && v[0] <= sheathBounds.maxX() + tol);
            assertTrue(v[1] >= sheathBounds.minY() - tol && v[1] <= sheathBounds.maxY() + tol);
            assertTrue(v[2] >= sheathBounds.minZ() - tol && v[2] <= sheathBounds.maxZ() + tol);
        }

        var outWake = new RecordingConsumer();
        renderer.render(verticalPlayback, 0.30, outWake, Vec3.ZERO, new Matrix4f(), false, true, 12);
        var wakeBounds = new RenderBounds();
        renderer.accumulateBounds(wakeBounds, verticalPlayback, 0.30, false, true);
        assertFalse(wakeBounds.isEmpty());
        for (float[] v : outWake.vertices) {
            assertTrue(v[0] >= wakeBounds.minX() - tol && v[0] <= wakeBounds.maxX() + tol);
            assertTrue(v[1] >= wakeBounds.minY() - tol && v[1] <= wakeBounds.maxY() + tol);
            assertTrue(v[2] >= wakeBounds.minZ() - tol && v[2] <= wakeBounds.maxZ() + tol);
        }
    }

    @Test
    @DisplayName("Phase 2 wake overrides transform radius, expansion, and fade geometry")
    void pairedPhase2WakeOverridesTransformGeometry() {
        // Base playback: range 12, speed 75, r=0.42, default spec
        var basePlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, AirTunnelSpec.DEFAULT);

        // 1. wake_radius_start_ratio: compare base (2.0) vs modified (3.0) at very early cap age (t = 0.02)
        var startRadiusSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 3.0, 3.0, 0.02, 0.42, 0.19, 0.53);
        var startRadiusPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, startRadiusSpec);

        var renderer = new AirTunnelRenderer();
        var baseEarly = new RecordingConsumer();
        var startEarly = new RecordingConsumer();
        renderer.render(basePlayback, 0.02, baseEarly, Vec3.ZERO, new Matrix4f(), false, true, 28);
        renderer.render(startRadiusPlayback, 0.02, startEarly, Vec3.ZERO, new Matrix4f(), false, true, 28);

        float maxBaseEarlyR = 0, maxStartEarlyR = 0;
        for (float[] v : baseEarly.vertices) maxBaseEarlyR = Math.max(maxBaseEarlyR, (float) Math.hypot(v[1], v[2]));
        for (float[] v : startEarly.vertices) maxStartEarlyR = Math.max(maxStartEarlyR, (float) Math.hypot(v[1], v[2]));
        assertTrue(maxStartEarlyR > maxBaseEarlyR, "start ratio 3.0 should make early wake radius larger than 2.0");

        // 2. wake_radius_end_ratio: compare base (2.6) vs modified (4.0) at mature age (t = 0.50)
        var endRadiusSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 4.0, 0.02, 0.42, 0.19, 0.53);
        var endRadiusPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, endRadiusSpec);

        var baseMature = new RecordingConsumer();
        var endMature = new RecordingConsumer();
        renderer.render(basePlayback, 0.50, baseMature, Vec3.ZERO, new Matrix4f(), false, true, 28);
        renderer.render(endRadiusPlayback, 0.50, endMature, Vec3.ZERO, new Matrix4f(), false, true, 28);

        float maxBaseMatureR = 0, maxEndMatureR = 0;
        for (float[] v : baseMature.vertices) maxBaseMatureR = Math.max(maxBaseMatureR, (float) Math.hypot(v[1], v[2]));
        for (float[] v : endMature.vertices) maxEndMatureR = Math.max(maxEndMatureR, (float) Math.hypot(v[1], v[2]));
        assertTrue(maxEndMatureR > maxBaseMatureR, "end ratio 4.0 should make mature wake radius larger than 2.6");

        // 3. Fade offsets: at t = 0.80, default (fadeEnd = 0.69) has 0 vertices / 0 cost, lingering (fadeEnd = 1.40) has active geometry
        var lingeringSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.40, 1.40);
        var lingeringPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, lingeringSpec);

        var basePostDeadline = new RecordingConsumer();
        var lingeringActive = new RecordingConsumer();
        renderer.render(basePlayback, 0.80, basePostDeadline, Vec3.ZERO, new Matrix4f(), false, true, 28);
        renderer.render(lingeringPlayback, 0.80, lingeringActive, Vec3.ZERO, new Matrix4f(), false, true, 28);

        assertEquals(0, basePostDeadline.vertices.size());
        assertEquals(0, renderer.primitiveCost(basePlayback, 0.80, false, true, 28));
        assertTrue(lingeringActive.vertices.size() > 0);
        assertTrue(renderer.primitiveCost(lingeringPlayback, 0.80, false, true, 28) > 0);
    }

    @Test
    @DisplayName("Each Phase 2 JSON field independently changes wake geometry or opacity")
    void phaseTwoSingleFieldJsonOverridesChangeRenderedOutputAndKeepCostBoundsConsistent() throws Exception {
        String baseJson;
        try (InputStream input = getClass().getResourceAsStream("/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json")) {
            assertNotNull(input);
            baseJson = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        var baseInstance = new VdfInstance(FlightDocuments.load(baseJson), Vec3.ZERO, new Vec3(1, 0, 0), Map.of(), 499);
        var renderer = new AirTunnelRenderer();
        String[] keys = {
                "wake_radius_start_ratio", "wake_radius_end_ratio",
                "wake_expansion_start_seconds", "wake_expansion_end_seconds",
                "wake_fade_start_after_flight_seconds", "wake_fade_end_after_flight_seconds"
        };
        double[] values = {1.0, 3.8, 0.0, 0.8, 0.40, 1.10};
        double[] sampleTimes = {0.22, 0.50, 0.22, 0.22, 0.46, 0.46};

        for (int index = 0; index < keys.length; index++) {
            String key = keys[index];
            double time = sampleTimes[index];
            var doc = JsonParser.parseString(baseJson).getAsJsonObject();
            var aero = doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics");
            JsonObject overrides = aero.has("overrides") ? aero.getAsJsonObject("overrides") : new JsonObject();
            JsonObject tunnel = overrides.has("air_tunnel") ? overrides.getAsJsonObject("air_tunnel") : new JsonObject();
            tunnel.addProperty(key, values[index]);
            overrides.add("air_tunnel", tunnel);
            aero.add("overrides", overrides);

            var variantInstance = new VdfInstance(FlightDocuments.load(doc.toString()),
                    Vec3.ZERO, new Vec3(1, 0, 0), Map.of(), 499);
            var baseOut = new RecordingConsumer();
            var variantOut = new RecordingConsumer();
            renderer.render(baseInstance.airTunnelPlayback, time, baseOut, Vec3.ZERO, new Matrix4f(), false, true, 12);
            renderer.render(variantInstance.airTunnelPlayback, time, variantOut, Vec3.ZERO, new Matrix4f(), false, true, 12);

            assertFalse(baseOut.vertices.isEmpty(), key + " baseline should render wake geometry");
            assertFalse(variantOut.vertices.isEmpty(), key + " single-field variant should render wake geometry");
            assertEquals(baseOut.vertices.size(), renderer.vertexCost(baseInstance.airTunnelPlayback, time, false, true, 12), key + " baseline vertex cost");
            assertEquals(variantOut.vertices.size(), renderer.vertexCost(variantInstance.airTunnelPlayback, time, false, true, 12), key + " variant vertex cost");
            assertTrue(renderer.primitiveCost(baseInstance.airTunnelPlayback, time, false, true, 12) > 0, key + " baseline primitive cost");
            assertTrue(renderer.primitiveCost(variantInstance.airTunnelPlayback, time, false, true, 12) > 0, key + " variant primitive cost");

            var baseBounds = new RenderBounds();
            var variantBounds = new RenderBounds();
            renderer.accumulateBounds(baseBounds, baseInstance.airTunnelPlayback, time, false, true);
            renderer.accumulateBounds(variantBounds, variantInstance.airTunnelPlayback, time, false, true);
            assertFalse(baseBounds.isEmpty(), key + " baseline bounds");
            assertFalse(variantBounds.isEmpty(), key + " variant bounds");
            assertVerticesWithinBounds(baseOut, baseBounds, key + " baseline");
            assertVerticesWithinBounds(variantOut, variantBounds, key + " variant");

            if (index < 4) {
                assertNotEquals(maxRadialExtent(baseOut), maxRadialExtent(variantOut), 1e-4,
                        key + " must alter vertex positions through the configured radius/expansion curve");
                assertEquals(maxWakeAlpha(baseOut), maxWakeAlpha(variantOut), 1e-5,
                        key + " changes geometry but not the shared fade envelope");
            } else {
                assertEquals(baseOut.vertices.size(), variantOut.vertices.size(), key + " must not alter topology");
                for (int vertex = 0; vertex < baseOut.vertices.size(); vertex++) {
                    assertArrayEquals(baseOut.vertices.get(vertex), variantOut.vertices.get(vertex), 1e-6f,
                            key + " changes opacity timing but not vertex positions");
                }
                assertNotEquals(maxWakeAlpha(baseOut), maxWakeAlpha(variantOut), 1e-4,
                        key + " must change the rendered alpha at its selected sample age");
            }
        }
    }

    private static double maxRadialExtent(RecordingConsumer out) {
        double max = 0.0;
        for (float[] vertex : out.vertices) max = Math.max(max, Math.hypot(vertex[1], vertex[2]));
        return max;
    }

    private static float maxWakeAlpha(RecordingConsumer out) {
        float max = 0.0f;
        for (float[] color : out.colors) max = Math.max(max, color[3]);
        return max;
    }

    private static void assertVerticesWithinBounds(RecordingConsumer out, RenderBounds bounds, String message) {
        for (float[] vertex : out.vertices) {
            assertTrue(vertex[0] >= bounds.minX() - 0.01 && vertex[0] <= bounds.maxX() + 0.01, message + " x");
            assertTrue(vertex[1] >= bounds.minY() - 0.01 && vertex[1] <= bounds.maxY() + 0.01, message + " y");
            assertTrue(vertex[2] >= bounds.minZ() - 0.01 && vertex[2] <= bounds.maxZ() + 0.01, message + " z");
        }
    }

    @Test
    @DisplayName("Three deadline cases verify render, cost, and bounds gating")
    void threeDeadlinesRenderBoundsAndCost() {
        // Case 1: Default (airEnd = 0.69, sheathEnd = 0.17)
        var defPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, AirTunnelSpec.DEFAULT);
        var renderer = new AirTunnelRenderer();
        assertEquals(0.69, defPlayback.endTime(), 1e-12);

        // At t = 0.69 (endTime):
        assertEquals(0, renderer.primitiveCost(defPlayback, 0.69, true, true, 28));
        var defBounds = new RenderBounds();
        renderer.accumulateBounds(defBounds, defPlayback, 0.69, true, true);
        assertTrue(defBounds.isEmpty());
        var defOut = new RecordingConsumer();
        renderer.render(defPlayback, 0.69, defOut, Vec3.ZERO, new Matrix4f(), true, true, 28);
        assertEquals(0, defOut.vertices.size());

        // Case 2: Early fade (fade 0 / .005 -> wakeFadeEnd = 0.165, sheathEnd = 0.17, airEnd = 0.17)
        var earlySpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.0, 0.005);
        var earlyPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, earlySpec);
        assertEquals(0.17, earlyPlayback.endTime(), 1e-12);

        // At t = 0.167 (wakes faded, but sheath still active):
        assertEquals(0, renderer.primitiveCost(earlyPlayback, 0.167, false, true, 28), "wake cost must be 0");
        assertTrue(renderer.primitiveCost(earlyPlayback, 0.167, true, false, 28) > 0, "sheath cost must be > 0");
        var earlySheathOnly = new RecordingConsumer();
        renderer.render(earlyPlayback, 0.167, earlySheathOnly, Vec3.ZERO, new Matrix4f(), true, false, 28);
        assertTrue(earlySheathOnly.vertices.size() > 0);

        // At t = 0.170 (airEnd):
        assertEquals(0, renderer.primitiveCost(earlyPlayback, 0.170, true, true, 28));
        var earlyBounds = new RenderBounds();
        renderer.accumulateBounds(earlyBounds, earlyPlayback, 0.170, true, true);
        assertTrue(earlyBounds.isEmpty());

        // Case 3: Lingering (.40 / 4.0 -> airEnd = 4.16)
        var longSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.40, 4.0);
        var longPlayback = new AirTunnelPlayback(0, 0, 0, 1, 0, 0, 12, 75, 0.42, longSpec);
        assertEquals(4.16, longPlayback.endTime(), 1e-12);

        // At t = 0.80 (past default 0.69):
        assertTrue(renderer.primitiveCost(longPlayback, 0.80, true, true, 28) > 0);
        var longBounds = new RenderBounds();
        renderer.accumulateBounds(longBounds, longPlayback, 0.80, true, true);
        assertFalse(longBounds.isEmpty());

        // At t = 4.16 (airEnd):
        assertEquals(0, renderer.primitiveCost(longPlayback, 4.16, true, true, 28));
        var endBounds = new RenderBounds();
        renderer.accumulateBounds(endBounds, longPlayback, 4.16, true, true);
        assertTrue(endBounds.isEmpty());
    }
}
