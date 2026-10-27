package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ElectricArcPipelineTest {
    private static String fixture(int arcs, int segments, String distribution, int fork, double jitter,
                                  boolean surface, boolean transformed) {
        String transform = transformed ? ",\"rotation\":[0,0.7853981633974483,0],\"scale\":[2,1,3]" : "";
        return """
                {"vdf_version":1,"id":"runrender:arc_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"ELECTRIC_ARC_FIELD","distribution":"%s",
                   "arc_count":%d,"segments":%d,"min_radius":0.5,"max_radius":1.5,"width":0.02,
                   "glow_width":2,"core_ratio":0.5,"jitter":%s,"fork_chance":%d,
                   "surface_follow":%s,"pulse_frequency":4,"seed":499}],
                 "materials":[{"id":"m","color":[0.8,0.9,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m"%s,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(distribution, arcs, segments, Double.toString(jitter), fork, surface, transform);
    }

    private static final class Recording implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<Float> alphas = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z}); return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { alphas.add(a); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { alphas.add(a / 255f); return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    /** No planning here: caller owns the single quality plan used for all submissions. */
    private static Recording submit(VdfInstance effect, RenderQuality quality) {
        effect.sampleComponent(0, 1);
        var sample = effect.sample;
        var component = effect.definition().components().get(effect.current.ids[0]);
        var spec = (Model.ElectricArcFieldGeometry) effect.definition().geometries().get(component.geometry()).spec();
        double[] matrix = new double[9];
        TransformAssembler.into(sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, 1);
        var out = new Recording();
        ElectricArcFieldRenderer.sampleAndSubmit(new ElectricArcFieldRenderer(), out, effect, 0, spec,
                sample, matrix, Vec3.ZERO, new Matrix4f(), quality,
                VdfMeshDebugOverlay.getGlobalMode() == VdfMeshDebugOverlay.WIREFRAME);
        return out;
    }

    @Test
    void qualitySelectedStridesReserveExactFillAndWireIncludingDarkPulseAndMissingFork() {
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        try {
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                for (int fork : new int[]{0, 1}) for (boolean dark : new boolean[]{false, true}) {
                    for (int tier = 0; tier < 3; tier++) {
                        var manager = new VdfRuntimeManager(2, 8192);
                        try {
                            var definition = VdfLoader.load(fixture(4, 8, "SPHERE", fork, 0.1, false, false));
                            var effect = manager.playDefinition(definition, new Vec3(0, 0, new int[]{8, 24, 48}[tier]),
                                    new Vec3(0, 0, 1), Map.of(), 47001L);
                            for (int tick = 0; tick < (dark ? 5 : 1); tick++) manager.tick(0.05);
                            var quality = new RenderQuality();
                            quality.prepare(List.of(effect), Vec3.ZERO, 1, null, 1080, 1);
                            assertTrue(quality.component(effect, 0));
                            assertEquals(new int[]{1, 2, 4}[tier], quality.facets(effect, 0, 1));
                            long reserved = quality.stats().reservedVertices();
                            var output = submit(effect, quality);
                            // Hand counts: 4 arcs x (12 / 7 / 4 slots) x 8 dual-pass vertices.
                            int expected = new int[]{384, 224, 128}[tier] * (wire ? 2 : 1);
                            assertEquals(expected, reserved);
                            assertEquals(expected, output.positions.size());
                            assertEquals(reserved, quality.stats().reservedVertices());
                            assertEquals(expected, output.alphas.size());
                            if (dark) for (float alpha : output.alphas) assertEquals(0f, alpha);
                            else assertTrue(output.alphas.stream().anyMatch(alpha -> alpha > 0));
                        } finally { manager.stopAll(); }
                    }
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(savedMode); }
    }

    @Test
    void budgetPlanIsPreservedAndRejectedComponentSubmitsNothing() {
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            var definition = VdfLoader.load(fixture(20, 64, "SPHERE", 1, 0.1, false, false));
            var a = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            var b = manager.playDefinition(definition, new Vec3(5, 0, 0), new Vec3(0, 0, 1), Map.of(), 500L);
            manager.tick(0.05);
            var quality = new RenderQuality();
            quality.budgets(4096, 4096);
            quality.prepare(List.of(a, b), Vec3.ZERO, 1, null, 1080, 1);
            assertTrue(quality.component(a, 0) ^ quality.component(b, 0));
            long reserved = quality.stats().reservedVertices();
            // stride 4: 20 arcs x (17 main slots + 8 fork slots) x 8 = 4000.
            assertEquals(4000, reserved);
            var admitted = quality.component(a, 0) ? a : b;
            var rejected = admitted == a ? b : a;
            assertEquals(4, quality.facets(admitted, 0, 1));
            assertEquals(4000, submit(admitted, quality).positions.size());
            assertEquals(0, submit(rejected, quality).positions.size());
            assertEquals(reserved, quality.stats().reservedVertices());
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(savedMode); }
    }

    @Test
    void generatedVerticesFitProductionBoundsForDistributionsAndSurfaceForks() {
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            for (String distribution : new String[]{"SPHERE", "CYLINDER", "CONE"}) {
                for (boolean surface : new boolean[]{false, true}) {
                    if (surface && !distribution.equals("SPHERE")) continue;
                    for (int fork : new int[]{0, 1}) {
                        var manager = new VdfRuntimeManager(2, 8192);
                        try {
                            var definition = VdfLoader.load(fixture(4, 8, distribution, fork, 4, surface, true));
                            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
                            manager.tick(0.05);
                            var quality = new RenderQuality();
                            quality.prepare(List.of(effect), Vec3.ZERO, 1, null, 1080, 1);
                            var bounds = new RenderBounds();
                            bounds.sample(effect, 1);
                            assertFalse(bounds.isUnknown());
                            assertFalse(bounds.isEmpty());
                            var output = submit(effect, quality);
                            assertEquals(2, effect.sample.scaleX, 1e-9);
                            assertEquals(1, effect.sample.scaleY, 1e-9);
                            assertEquals(3, effect.sample.scaleZ, 1e-9);
                            assertEquals(Math.PI / 4, effect.sample.rotationY, 1e-9);
                            assertEquals(quality.stats().reservedVertices(), output.positions.size());
                            for (float[] vertex : output.positions) {
                                assertTrue(vertex[0] >= bounds.minX() - 1e-4 && vertex[0] <= bounds.maxX() + 1e-4);
                                assertTrue(vertex[1] >= bounds.minY() - 1e-4 && vertex[1] <= bounds.maxY() + 1e-4);
                                assertTrue(vertex[2] >= bounds.minZ() - 1e-4 && vertex[2] <= bounds.maxZ() + 1e-4);
                            }
                        } finally { manager.stopAll(); }
                    }
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(savedMode); }
    }

    @Test
    void admissionAccepts65536VerticesAndRejectsTheNextSegmentCount() {
        // 128 arcs x (43 + floor(43/2)) x 8 = 65536; S=44 gives 67584.
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(VdfLoader.load(
                fixture(128, 43, "SPHERE", 1, 0.1, false, false))));
        var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(VdfLoader.load(
                fixture(128, 44, "SPHERE", 1, 0.1, false, false))));
        assertTrue(error.getMessage().contains("67584"), error.getMessage());
        assertTrue(error.getMessage().contains("65536"), error.getMessage());
    }

    @Test
    void restoreReplaysSampledGeometryFromTheInstance() {
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            var definition = VdfLoader.load(fixture(4, 8, "SPHERE", 1, 0.1, false, false));
            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
            manager.tick(0.125);
            var quality = new RenderQuality();
            quality.prepare(List.of(effect), Vec3.ZERO, 1, null, 1080, 1);
            var saved = submit(effect, quality);
            var checkpoint = effect.core().checkpoint();
            manager.tick(0.5);
            quality.prepare(List.of(effect), Vec3.ZERO, 1, null, 1080, 1);
            var changed = submit(effect, quality);
            boolean differs = false;
            for (int i = 0; i < saved.positions.size(); i++)
                if (!java.util.Arrays.equals(saved.positions.get(i), changed.positions.get(i))) differs = true;
            assertTrue(differs, "fixture must cross to another strike before restore");
            effect.restore(checkpoint);
            quality.prepare(List.of(effect), Vec3.ZERO, 1, null, 1080, 1);
            var restored = submit(effect, quality);
            assertEquals(saved.positions.size(), restored.positions.size());
            for (int i = 0; i < saved.positions.size(); i++) {
                assertArrayEquals(saved.positions.get(i), restored.positions.get(i), 0f);
                assertEquals(saved.alphas.get(i), restored.alphas.get(i));
            }
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(savedMode); }
    }
}
