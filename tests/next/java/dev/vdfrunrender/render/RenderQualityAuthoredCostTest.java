package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.vdfrunrender.runtime.CustomMeshResources;
import dev.vdfrunrender.runtime.ShockwaveDome;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reservation-versus-submission regressions for the two authored-cost branches of
 * {@link RenderQuality#prepare}: quadric shockwave domes and pinned custom meshes.
 *
 * <p>The planner reserves vertices and the renderer later submits them. These tests drive the
 * real production renderers with a counting consumer and require the submitted count to equal the
 * reservation taken by the same plan, so a change to either side that breaks the pair fails here.
 * Dome oracles use hand-computed triangle counts ({@link #DOME_4x8_TRIANGLES}) rather than
 * re-calling the planner's own helpers.
 *
 * <p>Scope: one effect per case, sized against a prepared instance. This is not a claim that a
 * dome always fits any budget — the planner shares one budget across every admitted effect, so
 * other content in the same scene can still force a reduction or a drop.
 */
class RenderQualityAuthoredCostTest {

    private static final Path SCENES = Path.of(System.getProperty("runrender.next.project"))
            .resolve("src/next/resources/assets/vdfrunrender/vdf/audit");

    /**
     * Hand-computed triangle count for a 4-ring by 8-sector quadric dome, from the mesh topology:
     * one apex fan of 8 triangles plus 3 rings of 8 quads split into 2 triangles each,
     * 8 + 3 * 8 * 2 = 56. Fill submits 3 vertices per triangle; wire submits 6 (three real edges).
     */
    private static final int DOME_4x8_TRIANGLES = 8 + 3 * 8 * 2;
    private static final int DOME_4x8_FILL_VERTICES = DOME_4x8_TRIANGLES * 3;
    private static final int DOME_4x8_WIRE_VERTICES = DOME_4x8_TRIANGLES * 6;

    /** Counts submitted vertices; every renderer path used here emits through addVertex. */
    private static final class CountingConsumer implements VertexConsumer {
        int vertices;
        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    /** Adapter matching the backend's own ComponentSampleView implementation. */
    private record Sample(double x, double y, double z, double scaleX, double scaleY, double scaleZ,
                          float colorR, float colorG, float colorB, double opacity)
            implements CustomMeshRenderer.ComponentSampleView {}

    /** The audit dome with rings/sectors overridden away from the 8/16 defaults. */
    private static Model.Definition dome(int rings, int sectors) throws Exception {
        var definition = VdfLoader.load(Files.readString(SCENES.resolve("shockwave_dome.vdf.json")),
                Map.of("rings", (double) rings, "sectors", (double) sectors));
        assertTrue(ShockwaveDome.enabled(definition), "Fixture must carry the shockwave dome profile");
        return definition;
    }

    private static VdfInstance domeInstance(int rings, int sectors) throws Exception {
        var instance = new VdfInstance(dome(rings, sectors), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        warm(instance);
        return instance;
    }

    /**
     * Submits the dome as BasicRenderBackend does: same cache, same renderer, and the detail read
     * back from the live plan through {@code quality.facets(...)} exactly like backend line 274.
     * The plan is never re-prepared, so the reservation being compared belongs to this submission.
     */
    private static int submitDome(RenderQuality quality, VdfInstance instance, boolean wire) {
        var definition = instance.definition();
        int authoredRings = (int) Math.round(definition.defaultParameters().getOrDefault("rings", 8.0));
        int authoredSectors = (int) Math.round(definition.defaultParameters().getOrDefault("sectors", 16.0));
        // Same call the backend makes. If the planner fails to store its planned detail, this
        // returns 0 and the mesh builder rejects it, which is the defect under test.
        int sectors = quality.facets(instance, 0, authoredSectors);
        int rings = Math.max(2, (int) Math.round(authoredRings * ((double) sectors / authoredSectors)));

        var cache = new DomeMeshCache(16, 32);
        cache.generateIfChanged(
                definition.defaultParameters().getOrDefault("rc", 1.2),
                definition.defaultParameters().getOrDefault("epsilon", 1.0),
                definition.defaultParameters().getOrDefault("length", 2.0),
                definition.defaultParameters().getOrDefault("rim_width", 0.4),
                rings, sectors, 0.65f, 0.85f, 1.0f, 0.12f, 0.95f);
        QuadricDomeMeshBuffer mesh = cache.buffer();
        assertTrue(mesh.getTriangleCount() > 0, "Dome mesh must generate triangles");

        var consumer = new CountingConsumer();
        new QuadricDomeRenderer().renderDome(consumer, mesh,
                0, 0, 0, 0, 0, 1, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, wire);
        return consumer.vertices;
    }

    private static final String CUSTOM_MESH = """
            {"vdf_version":1,"id":"runrender:quality_custom","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/quality_custom.obj"}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** A custom mesh instance whose pinned payload has exactly {@code quads} quads. */
    private static VdfInstance customMesh(int quads) {
        var definition = VdfLoader.load(CUSTOM_MESH);
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(ResourceLocation.parse("runrender:quality_custom"), definition);
        var snapshot = VdfDefinitionRegistry.bindCustomMeshesForTest(defs, Map.of(), 1L,
                resource -> CustomMeshResources.fixtureMesh(quads),
                new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
        var instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L,
                null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET, null, null, snapshot);
        assertNotNull(instance.pinnedCustomMesh("g"), "Custom mesh instance must pin a payload");
        warm(instance);
        return instance;
    }

    /** Submits the pinned mesh exactly as BasicRenderBackend does. */
    private static int submitCustomMesh(VdfInstance instance, boolean wire) {
        var mesh = instance.pinnedCustomMesh("g");
        assertNotNull(mesh);
        var consumer = new CountingConsumer();
        new CustomMeshRenderer().submit(consumer, mesh,
                new Sample(0, 0, 0, 1, 1, 1, 1, 1, 1, 1),
                new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new Matrix4f(), wire);
        return consumer.vertices;
    }

    /** Ticks until the instance has live presentation rows, without changing its definition. */
    private static void warm(VdfInstance instance) {
        for (int i = 0; i < 4; i++) instance.tick(0.05);
        assertTrue(instance.current.count > 0, "Fixture must expose live components before planning");
    }

    // ===== Dome: reservation equals submission =====

    @Test
    void domeFillReservationEqualsSubmittedVerticesAtHandComputedTriangleCount() throws Exception {
        var instance = domeInstance(4, 8);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);
            assertTrue(quality.component(instance, 0), "A 4x8 dome must be admitted under the default budget");
            assertEquals(0, quality.tier(instance), "Fixture must stay at full detail for the hand count to hold");

            int submitted = submitDome(quality, instance, false);
            assertEquals(DOME_4x8_FILL_VERTICES, submitted,
                    "Renderer must submit 3 vertices for each of the " + DOME_4x8_TRIANGLES
                            + " hand-counted triangles");
            assertEquals(submitted, quality.stats().reservedVertices(),
                    "Reservation must equal what the renderer actually submits");
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }

    @Test
    void domeWireReservationEqualsSubmittedVerticesAtHandComputedTriangleCount() throws Exception {
        var instance = domeInstance(4, 8);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);
            assertTrue(quality.component(instance, 0), "A 4x8 wire dome must be admitted");

            int submitted = submitDome(quality, instance, true);
            assertEquals(DOME_4x8_WIRE_VERTICES, submitted,
                    "Wire submits 6 vertices per triangle: three real edges, each with two ends");
            assertEquals(DOME_4x8_FILL_VERTICES * 2, submitted, "Wire is twice the fill count");
            assertEquals(submitted, quality.stats().reservedVertices(),
                    "Wire reservation must equal the submitted wire vertices");
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }

    @Test
    void reducedDomeReservationStillEqualsSubmittedVertices() throws Exception {
        var instance = domeInstance(16, 32);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            // Wire at the minimum budget forces the planar reduction: authored 16x32 wire is 5952.
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            quality.budgets(4096, 4096);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);
            assertTrue(quality.component(instance, 0), "The reduced dome stays admitted");

            long reserved = quality.stats().reservedVertices();
            assertTrue(reserved > 0, "The reduced dome must still reserve vertices");
            assertTrue(reserved < 4096, "Reduction must bring the authored wire cost inside the budget");
            assertEquals(0, quality.stats().droppedCommands(), "Reduction is not a drop");

            // Read the reduced detail from the live plan, then submit with exactly that detail.
            int submitted = submitDome(quality, instance, true);
            assertEquals(submitted, reserved,
                    "After reduction the rendered vertices must still match the reservation");
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }

    // ===== Custom mesh: reservation equals submission =====

    @Test
    void customMeshFillReservationEqualsSubmittedVertices() {
        var instance = customMesh(6);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);
            assertTrue(quality.component(instance, 0), "A fitting custom mesh must be admitted");

            int submitted = submitCustomMesh(instance, false);
            assertEquals(6 * 4, submitted, "Fill submits four vertices per quad");
            assertEquals(submitted, quality.stats().reservedVertices(),
                    "Reservation must equal the submitted fill vertices");
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }

    @Test
    void customMeshWireReservationEqualsSubmittedVertices() {
        var instance = customMesh(6);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);
            assertTrue(quality.component(instance, 0), "A fitting wire custom mesh must be admitted");

            int submitted = submitCustomMesh(instance, true);
            assertEquals(6 * 8, submitted, "Wire submits four edges of two vertices per quad");
            assertEquals(submitted, quality.stats().reservedVertices(),
                    "Reservation must equal the submitted wire vertices");
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }

    @Test
    void customMeshWithoutEnoughBudgetIsDroppedRatherThanAdmitted() {
        var instance = customMesh(2_000);
        var quality = new RenderQuality();
        quality.budgets(4096, 4096);
        quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);

        assertTrue(2_000 * 4L > 4096, "Oracle: the pinned payload must exceed the budget");
        assertEquals(0, quality.stats().reservedVertices(),
                "A custom mesh larger than the whole budget must reserve nothing");
        assertFalse(quality.component(instance, 0), "The oversized custom mesh must not be admitted");
        assertEquals(1, quality.stats().droppedCommands(), "It must be counted exactly once as dropped");
    }

    // ===== Planned detail must be readable by the backend =====

    /**
     * The backend renders the dome with the detail it reads back from the plan
     * ({@code BasicRenderBackend} line 274 calls {@code quality.facets(...)}), so the planner must
     * store the detail it reserved against. A 4x8 dome at tier 0 keeps its authored 8 sectors.
     */
    @Test
    void fullDetailDomeStoresItsPlannedSectorsInThePlan() throws Exception {
        var instance = domeInstance(4, 8);
        var quality = new RenderQuality();
        quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);

        int authoredSectors = (int) Math.round(
                instance.definition().defaultParameters().getOrDefault("sectors", 16.0));
        assertEquals(8, authoredSectors, "Fixture must author 8 sectors");
        assertTrue(quality.component(instance, 0), "The dome is admitted");
        assertEquals(0, quality.tier(instance), "Tier 0 keeps the authored detail");

        assertEquals(authoredSectors, quality.facets(instance, 0, authoredSectors),
                "A full-detail dome must store its authored sector count in the plan, because the "
                        + "backend renders from this value");
    }

    /**
     * When the budget forces a reduction the plan must expose the reduced sector count, not the
     * authored one and not zero: the backend renders exactly what the plan reports.
     */
    @Test
    void reducedDomeStoresItsReducedSectorsInThePlan() throws Exception {
        var instance = domeInstance(16, 32);
        var quality = new RenderQuality();
        int original = VdfMeshDebugOverlay.getGlobalMode();
        try {
            // Authored 16x32 wire is 5952 vertices, which cannot fit the minimum legal budget.
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            quality.budgets(4096, 4096);
            quality.prepare(List.of(instance), Vec3.ZERO, 1.0f, null, 0, 1.0f);

            int authoredSectors = (int) Math.round(
                    instance.definition().defaultParameters().getOrDefault("sectors", 16.0));
            assertEquals(32, authoredSectors, "Fixture must author 32 sectors");
            assertTrue(quality.component(instance, 0), "The reduced dome is still admitted");

            int planned = quality.facets(instance, 0, authoredSectors);
            assertTrue(planned >= 6, "The plan must expose a usable sector count, got " + planned);
            assertTrue(planned < authoredSectors,
                    "A budget-forced reduction must store fewer sectors than authored, got " + planned);

            // The stored detail must be the one that fits: re-deriving the cost from it stays inside
            // the budget, which is what makes the reservation and the submission agree.
            int plannedRings = Math.max(2, (int) Math.round(16 * ((double) planned / authoredSectors)));
            long plannedCost = ShockwaveDome.domeVertices(plannedRings, planned, true);
            assertTrue(plannedCost <= 4096,
                    "The stored detail must describe a mesh that fits the budget, got " + plannedCost);
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(original);
        }
    }
}
