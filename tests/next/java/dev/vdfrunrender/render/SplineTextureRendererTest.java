package dev.vdfrunrender.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.SplineFrameBuffer;
import dev.archetype.vfx.core.SplineMeshTemplate;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two control points, subdivisions 2, sides 4: 3 rings, 8 body quads and
 * 8 cap quads = 64 fill vertices / 128 wire vertices. The authored PNG
 * material routes the row through the prepared normalized-UV path; body V
 * comes from the actual prepared Core frames, cap UVs from the planar
 * half-UV normalized by endpoint section extents.
 */
class SplineTextureRendererTest {
    private static final int FILL = 64, WIRE = 128;

    @Test void fillAndWireMatchLiteralNormalizedUvsCountsAndCoreFrameGeometry() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            var effect = play(manager, splineDocument());
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);

            var fill = new Recorder();
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            renderer.submitTextured(fill, effect, 0, effect.sample, matrix, Vec3.ZERO,
                    new Matrix4f(), 8, 4, false);
            assertEquals(FILL, fill.vertices, "8 body + 8 cap quads at 4 vertices");
            assertEquals(FILL, fill.uvs, "fill emits one UV per vertex");
            assertEquals(FILL, fill.uv2, "fill emits one lightmap coordinate per vertex");
            assertEquals(FILL, fill.uv2Values.size(), "one lightmap coordinate per fill vertex");

            // Literal body q0 and q3 seam UVs for the 8x4 image (half-texel insets).
            assertQuad(fill, 0, .0625, .125, .28125, .125, .28125, .5, .0625, .5);
            assertQuad(fill, 12, .71875, .125, .9375, .125, .9375, .5, .71875, .5);
            // Same ring-0 side-0 node: coincident position, intentional seam U 0 vs 1.
            assertEquals(fill.positions.get(13)[0], fill.positions.get(0)[0], 0);
            assertEquals(fill.positions.get(13)[1], fill.positions.get(0)[1], 0);
            assertEquals(fill.positions.get(13)[2], fill.positions.get(0)[2], 0);
            assertEquals(.0625f, fill.uvValues.get(0)[0], 1e-6);
            assertEquals(.9375f, fill.uvValues.get(13)[0], 1e-6);
            // Start cap q8 then end cap q12 (reversed).
            assertQuad(fill, 32, .5, .5, .9375, .5, .5, .875, .5, .875);
            assertQuad(fill, 48, .5, .5, .5, .875, .9375, .5, .9375, .5);

            // Independent first-point oracle from the actual Core frame, literal
            // identity basis / scale / camera, never the renderer's UV math.
            var component = effect.definition().components().get(effect.current.ids[0]);
            var geometry = (Model.SplineMeshGeometry) effect.definition().geometries()
                    .get(component.geometry()).spec();
            var template = renderer.templateFor(geometry);
            var frames = template.createFrameBuffer();
            double[] points = new double[geometry.controlPoints().size() * 3];
            for (int i = 0; i < geometry.controlPoints().size(); i++) {
                var p = geometry.controlPoints().get(i);
                points[i * 3] = p.x();
                points[i * 3 + 1] = p.y();
                points[i * 3 + 2] = p.z();
            }
            frames.update(points, points.length / 3);
            double[] positions = new double[template.nodeCount() * 3];
            double[] normals = new double[positions.length];
            float[] raw = new float[template.vertexCount() * 8];
            template.deformInto(effect.sample.scaleX, effect.sample.scaleY, 0,
                    positions, normals, raw, frames);
            var first = fill.positions.get(0);
            assertEquals((float) (effect.sample.x + positions[0]), first[0], 1e-5);
            assertEquals((float) (effect.sample.y + positions[1]), first[1], 1e-5);
            assertEquals((float) (effect.sample.z + positions[2]), first[2], 1e-5);
            // Tint/opacity follow the real sample; no UV2 or UV on wire.
            assertEquals((float) effect.sample.colorR, fill.colors.get(0)[0], 1e-6);
            assertEquals((float) effect.sample.opacity, fill.colors.get(0)[3], 1e-6);

            var wire = new Recorder();
            renderer.submitTextured(wire, effect, 0, effect.sample, matrix, Vec3.ZERO,
                    new Matrix4f(), 8, 4, true);
            assertEquals(WIRE, wire.vertices, "wire keeps 8 vertices per quad");
            assertEquals(0, wire.uvs, "wire must not emit texture coordinates");
            assertEquals(0, wire.uv2, "wire must not emit lightmap coordinates");
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void preparedFramesDriveVAndUnchangedInputsKeepUvsWithoutExtraDeform() {
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, splineDocument());
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);
            var geometry = (Model.SplineMeshGeometry) effect.definition().geometries()
                    .get(effect.definition().components().get(effect.current.ids[0]).geometry()).spec();
            assertEquals(1, renderer.deformCount(effect, 0, geometry));
            var first = new Recorder();
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            renderer.submitTextured(first, effect, 0, effect.sample, matrix, Vec3.ZERO,
                    new Matrix4f(), 8, 4, false);
            // Body ring V follows prepared spacing: 0, .5, 1 before fill remap.
            assertEquals(.125f, first.uvValues.get(0)[1], 1e-6);
            assertEquals(.5f, first.uvValues.get(2)[1], 1e-6);

            renderer.prepare(effect, 0, effect.sample);
            renderer.prepare(effect, 0, effect.sample);
            assertEquals(1, renderer.deformCount(effect, 0, geometry),
                    "unchanged inputs must not deform again");
            var again = new Recorder();
            renderer.submitTextured(again, effect, 0, effect.sample, matrix, Vec3.ZERO,
                    new Matrix4f(), 8, 4, false);
            for (int v = 0; v < FILL; v++) {
                assertEquals(first.uvValues.get(v)[0], again.uvValues.get(v)[0], 0);
                assertEquals(first.uvValues.get(v)[1], again.uvValues.get(v)[1], 0);
            }

            for (int[] size : new int[][]{{8, 4}, {1, 1}, {16, 3}}) {
                var out = new Recorder();
                renderer.submitTextured(out, effect, 0, effect.sample, matrix, Vec3.ZERO,
                        new Matrix4f(), size[0], size[1], false);
                assertEquals(FILL, out.vertices);
                for (float[] uv : out.uvValues) {
                    assertTrue(Float.isFinite(uv[0]) && Float.isFinite(uv[1]));
                    assertTrue(uv[0] >= 0 && uv[0] <= 1 && uv[1] >= 0 && uv[1] <= 1,
                            "inset UV stays inside the image: " + uv[0] + "," + uv[1]);
                }
                for (float[] lm : out.uv2Values)
                    assertArrayEquals(new float[]{240, 240}, lm, 0);
            }
        } finally { manager.stopAll(); }
    }

    @Test void twoInstancesShareTheCachedTemplateButKeepIndependentOutputs() {
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var definition = VdfLoader.load(splineDocument().toString());
            var a = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
            var b = manager.playDefinition(definition, new Vec3(10, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
            for (int i = 0; i < 5; i++) manager.tick(.05);
            a.prepareRender(1); b.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            a.sampleComponent(0, 1); renderer.prepare(a, 0, a.sample);
            b.sampleComponent(0, 1); renderer.prepare(b, 0, b.sample);
            var ca = new Recorder(); var cb = new Recorder();
            renderer.submitTextured(ca, a, 0, a.sample, matrix, Vec3.ZERO, new Matrix4f(), 8, 4, false);
            renderer.submitTextured(cb, b, 0, b.sample, matrix, Vec3.ZERO, new Matrix4f(), 8, 4, false);
            assertEquals(FILL, ca.vertices); assertEquals(FILL, cb.vertices);
            assertEquals(10.0, cb.positions.get(0)[0] - ca.positions.get(0)[0], 1e-6,
                    "independent instance origins");
            assertEquals(1, renderer.templateBuilds(), "same immutable geometry pins one template");
            assertEquals(ca.uvValues.get(0)[0], cb.uvValues.get(0)[0], 0,
                    "UVs must not inherit the other instance's origin");
        } finally { manager.stopAll(); }
    }

    private static JsonObject splineDocument() {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"test:spline_texture_render","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH",
                   "control_points":[[0,0,0],[0,2,0]],"section":"CIRCLE","section_sides":4,
                   "width":1.0,"depth":1.0,"subdivisions":2,"capped":true}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"g","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document) {
        dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(document.toString()));
        return manager.playDefinition(VdfLoader.load(document.toString()), Vec3.ZERO,
                new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static void assertQuad(Recorder out, int first, double... uv) {
        for (int corner = 0; corner < 4; corner++) {
            assertEquals((float) uv[corner * 2], out.uvValues.get(first + corner)[0], 1e-6,
                    "U @" + (first + corner));
            assertEquals((float) uv[corner * 2 + 1], out.uvValues.get(first + corner)[1], 1e-6,
                    "V @" + (first + corner));
        }
    }

    /** Setup-only recorder: assertions happen outside submit loops. */
    private static final class Recorder implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>(), uvValues = new ArrayList<>(),
                uv2Values = new ArrayList<>(), colors = new ArrayList<>();
        int vertices, uvs, uv2;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            vertices++;
            positions.add(new float[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a}); return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) {
            uvs++; uvValues.add(new float[]{u, v}); return this;
        }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) {
            uv2++; uv2Values.add(new float[]{u, v}); return this;
        }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
