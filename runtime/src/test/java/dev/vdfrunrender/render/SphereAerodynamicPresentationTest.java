package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.SphereGeometry;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import dev.archetype.vfx.core.wake.AerodynamicStylePreset;
import dev.archetype.vfx.core.wake.ShockRegime;
import dev.vdfrunrender.api.ProjectileRequest;
import dev.vdfrunrender.runtime.AirTunnelPlayback;
import dev.vdfrunrender.runtime.ProjectileFlight;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SphereAerodynamicPresentationTest {
    private static final String ASSET = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json";
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:audit/aero_sphere");

    private static final class Recorded implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            vertices.add(new float[]{x, y, z, 0, 0, 0, 0});
            return this;
        }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            return addVertex(x, y, z);
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) {
            var vertex = vertices.getLast();
            vertex[3] = r; vertex[4] = g; vertex[5] = b; vertex[6] = a;
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            return setColor(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
        }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void legacyFlowCutPresetStillRendersGoldDetachedMembranesWithoutContinuousSheath() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        // Keep the legacy renderer contract covered independently of the new asset's preset.
        var json = Files.readString(root.resolve(ASSET))
                .replace("\"preset\": \"air_tunnel\"", "\"preset\": \"flow_cut\"");
        var definition = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(definition);
        assertTrue(ProjectileFlight.enabled(definition));

        var head = definition.components().get("head");
        assertNotNull(head);
        assertInstanceOf(SphereGeometry.class, definition.geometries().get(head.geometry()).spec());
        assertEquals(AerodynamicStylePreset.FLOW_CUT,
                AerodynamicStylePreset.get(head.aerodynamics().preset()));
        var body = definition.materials().get(head.material()).spec();
        assertEquals(Model.Blend.OPAQUE, body.blend());
        assertEquals(Model.Lighting.FULLBRIGHT, body.lighting());
        assertEquals("vdfrunrender:textures/vfx/orb_surface.png", body.texture());
        assertEquals(0.32, body.color().red(), 1e-12);
        assertEquals(0.66, body.color().green(), 1e-12);
        assertEquals(1.0, body.color().blue(), 1e-12);
        assertEquals(1.0, body.color().alpha(), 1e-12);

        var source = new Vec3(4, 70, -12);
        var target = new Vec3(4, 70, 20);
        var manager = new VdfRuntimeManager(1, 64);
        var effect = manager.playProjectileDefinition(definition,
                new ProjectileRequest(ID, source, target, 18.0, 0x5A17L));
        for (int tick = 0; tick < 15; tick++) manager.tick(0.05);
        effect.aerodynamicMailbox.poll();
        var snapshot = effect.aerodynamicMailbox.getReaderBuffer();

        assertEquals(ShockRegime.DETACHED_BOW, snapshot.regime);
        assertTrue(snapshot.sheathPolyline.getPointCount() >= 2, "Simulation should produce a real path sheath for the cut style to suppress");
        assertTrue(snapshot.activePulseCount > 0);
        assertTrue(snapshot.activePulseCount <= 5, "Sparse interval/lifetime should retain about four wake membranes at 0.75s");

        var renderer = new AerodynamicVfxRenderer();
        var withSheathAdmission = new Recorded();
        var withoutSheathAdmission = new Recorded();
        var camera = new Vec3(4, 70, -24);
        var view = new Matrix4f();
        renderer.renderSnapshot(snapshot, withSheathAdmission, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, true, true);
        renderer.renderSnapshot(snapshot, withoutSheathAdmission, camera, 0, 0, 1, view, 1.0f, false,
                Double.NaN, Double.NaN, Double.NaN, true, false, true);

        assertFalse(withSheathAdmission.vertices.isEmpty(), "Detached shock and wake membranes must be rendered");
        assertEquals(withSheathAdmission.vertices.size(), withoutSheathAdmission.vertices.size(),
                "Flow-cut rendering must suppress the continuous sheath even when admitted");
        boolean visibleGoldVertex = false;
        for (int i = 0; i < withSheathAdmission.vertices.size(); i++) {
            var with = withSheathAdmission.vertices.get(i);
            var without = withoutSheathAdmission.vertices.get(i);
            assertArrayEquals(with, without, 0.0f, "Toggling sheath admission must not alter flow-cut vertices or colors");
            assertEquals(1.0f, with[3], 1e-6f);
            assertEquals(0.92f, with[4], 1e-6f);
            assertEquals(0.50f, with[5], 1e-6f);
            assertTrue(Float.isFinite(with[0]) && Float.isFinite(with[1]) && Float.isFinite(with[2]));
            visibleGoldVertex |= with[6] > 0.1f;
        }
        assertTrue(visibleGoldVertex, "Gold detached membranes need visible nonzero alpha");
    }

    @Test
    void airTunnelLayersStayInsideTheirBoundsAndUseTheFullExpandedWakeRadius() {
        var playback = new AirTunnelPlayback(4.0, 70.0, -12.0, 1.0, 2.0, 3.0, 12.0, 75.0, 0.42);
        var renderer = new AirTunnelRenderer();
        var camera = Vec3.ZERO;
        var view = new Matrix4f();

        var sheath = new Recorded();
        renderer.render(playback, 0.08, sheath, camera, view, true, false, 28);
        assertFalse(sheath.vertices.isEmpty(), "The short envelope should remain visible while it hugs the sphere nose");
        assertEquals(renderer.vertexCost(playback, 0.08, true, false, 28), sheath.vertices.size());
        assertVerticesInside(renderer, playback, 0.08, true, false, sheath);

        double wakeTime = playback.profile().fadeStartTime() + 0.23;
        var wakes = new Recorded();
        renderer.render(playback, wakeTime, wakes, camera, view, false, true, 28);
        assertFalse(wakes.vertices.isEmpty(), "All full-path caps should remain visible during the shared fade");
        assertEquals(renderer.vertexCost(playback, wakeTime, false, true, 28), wakes.vertices.size());
        assertEquals(28, AirTunnelRenderer.DEFAULT_WAKE_SECTORS, "The approved wake mesh uses 28 sectors");
        boolean translucentWhite = false;
        for (var vertex : wakes.vertices) {
            assertEquals(1.0f, vertex[3], 1e-6f);
            assertEquals(1.0f, vertex[4], 1e-6f);
            assertEquals(1.0f, vertex[5], 1e-6f);
            assertTrue(vertex[6] >= 0.0f && vertex[6] <= 0.24f);
            translucentWhite |= vertex[6] > 0.0f && vertex[6] < 0.24f;
        }
        assertTrue(translucentWhite, "Wake caps should read as faint white air rather than a bright colored shell");
        assertVerticesInside(renderer, playback, wakeTime, false, true, wakes);

        double lastAge = 0.42;
        double capRadius = playback.profile().wakeRadius(lastAge);
        double capDepth = playback.profile().wakeDepth(lastAge);
        var capCenter = new double[3];
        playback.pointAtDistance(playback.range() - capDepth * 0.5, 0.0, 0.0, capCenter);
        var bounds = new RenderBounds();
        renderer.accumulateBounds(bounds, playback, wakeTime, false, true);
        assertTrue(bounds.maxX() >= capCenter[0] + capRadius,
                "Bounds should include the far-end cap after it expands beyond twice the sphere radius");
        assertTrue(bounds.minX() <= capCenter[0] - capRadius);

        var afterFade = new Recorded();
        renderer.render(playback, playback.profile().endTime(), afterFade, camera, view, false, true, 28);
        assertTrue(afterFade.vertices.isEmpty(), "The shared wake cohort should disappear together at the end of its fade");
    }

    @Test
    void airTunnelGeometryIsDroppedWhenTheTransparentVertexBudgetCannotFitIt() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var definition = VdfLoader.load(Files.readString(root.resolve(ASSET)));
        var source = new Vec3(4, 70, -12);
        var target = new Vec3(4, 70, 0);
        var manager = new VdfRuntimeManager(1, 64);
        var effect = manager.playProjectileDefinition(definition,
                new ProjectileRequest(ID, source, target, 75.0, 0x5A17L));

        var quality = new RenderQuality();
        quality.budgets(4096, 4096);
        quality.prepare(List.of(effect), source, 1.0f, null, 0, 1.0f);

        assertFalse(quality.airTunnel(effect), "The envelope must be omitted when the remaining alpha budget is too small");
        assertTrue(quality.stats().reservedVertices() <= 4096);
        assertTrue(quality.stats().reservedTransparent() <= 4096);
        assertTrue(quality.stats().droppedCommands() > 0, "Quality stats should account for the omitted air-tunnel layer");
    }

    private static void assertVerticesInside(AirTunnelRenderer renderer, AirTunnelPlayback playback, double time,
                                             boolean sheathEnabled, boolean wakesEnabled, Recorded recorded) {
        var bounds = new RenderBounds();
        renderer.accumulateBounds(bounds, playback, time, sheathEnabled, wakesEnabled);
        assertFalse(bounds.isEmpty());
        for (var vertex : recorded.vertices) {
            assertTrue(vertex[0] >= bounds.minX() - 1e-4 && vertex[0] <= bounds.maxX() + 1e-4,
                    "Rendered X escaped culling bounds at " + vertex[0]);
            assertTrue(vertex[1] >= bounds.minY() - 1e-4 && vertex[1] <= bounds.maxY() + 1e-4,
                    "Rendered Y escaped culling bounds at " + vertex[1]);
            assertTrue(vertex[2] >= bounds.minZ() - 1e-4 && vertex[2] <= bounds.maxZ() + 1e-4,
                    "Rendered Z escaped culling bounds at " + vertex[2]);
        }
    }
}
