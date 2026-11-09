package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.ClothSpec;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * K2 correctness (not performance): dynamic-mesh WIRE submission and phase-visit
 * lifecycle through Runtime -> {@link DynamicMeshRenderer}.
 *
 * <p>Oracles are derived independently from immutable copies of the published
 * {@link MeshFrameBuffer} primitives (vertices/indices read through the public
 * absolute accessors). The renderer's interpolation, transform and cache are never
 * copied into the expectations: camera and origin are zero and the view is the
 * identity matrix, so a correctly submitted coordinate is the published float bit
 * for bit.
 *
 * <p>Phase fixtures are small test-local VDFs adapted from the existing Core
 * regression fixtures (on->off->on and on->on with a deformed prior visit).
 * They are loaded through the same loader as authored assets and run through
 * {@link VdfInstance} (Runtime tick/snapshot), not Core-only playback.
 */
class MeshWirePhaseLifecycleTest {

    private static final String TEAR_ASSET = "/assets/vdfrunrender/vdf/test/mesh_tear.vdf.json";
    private static final String TEAR_COMPONENT = "cloth_body";
    private static final double TEAR_DT = 0.025;
    private static final int TEAR_PRE_VERTICES = 81;
    private static final int TEAR_PRE_TRIANGLES = 128;
    private static final int MAX_TEAR_TICKS = 60;
    private static final long SEED = 777777L;
    private static final Matrix4f IDENTITY = new Matrix4f().identity();

    private static final String GAP_ON_OFF_ON = """
            {"vdf_version":1,"id":"test:gap_cloth_runtime","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-40,0],"damping":0.0}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[
                  {"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}},
                  {"id":"off","components":[],"completion":{"kind":"ALL_COMPONENTS"}}
                ],
                "transitions":[
                  {"id":"t1","from":"on","to":"off","trigger":{"kind":"TIME_REACHED","seconds":0.3}},
                  {"id":"t2","from":"off","to":"on","trigger":{"kind":"TIME_REACHED","seconds":0.2}}
                ]}}
            """;

    private static final String SELF_LOOP_CLOTH = """
            {"vdf_version":1,"id":"test:self_loop_cloth_runtime","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-9.81,0]}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[{"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}}],
                "transitions":[{"id":"loop","from":"on","to":"on","trigger":{"kind":"TIME_REACHED","seconds":0.2}}]}}
            """;

    /** Same component id/phases as the other fixtures, different authored force. */
    private static final String CACHE_OWNER_LOW_FORCE = """
            {"vdf_version":1,"id":"test:cache_owner_low_force","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-40,0],"damping":0.0}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[{"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}}],
                "transitions":[]}}
            """;

    private static final String CACHE_OWNER_HIGH_FORCE = """
            {"vdf_version":1,"id":"test:cache_owner_high_force","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-90,0],"damping":0.0}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[{"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}}],
                "transitions":[]}}
            """;

    private ComputeBackend previousBackend;
    private final List<VdfInstance> instances = new ArrayList<>();
    private final List<VdfRuntimeManager> managers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        previousBackend = ComputeRegistry.activeBackend();
        ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
    }

    @AfterEach
    void tearDown() {
        try {
            for (VdfInstance instance : instances) instance.stop();
            instances.clear();
            for (VdfRuntimeManager manager : managers) manager.stopAll();
            managers.clear();
        } finally {
            ComputeRegistry.register(previousBackend);
        }
    }

    // ------------------------------------------------------------------ A

    /**
     * Wire before a real physics tear, wire after it, then wire after a wrapper
     * checkpoint restore. Every one of the six wire vertices per current live
     * triangle is compared against the ordered edge endpoints read from the
     * immutable published mesh copy; counts alone are not the oracle.
     */
    @Test
    void wireBeforeAndAfterRealTearAndAfterWrapperRestoreMatchesPublishedEdges() throws Exception {
        Model.Definition definition = loadAuthoredTear();
        VdfRuntimeManager manager = newManager();
        VdfInstance cloth = play(manager, definition);

        MeshBits pre = capture(cloth.currentMesh);
        assertEquals(TEAR_COMPONENT, pre.componentId, "authored tear fixture component id");
        assertEquals(TEAR_PRE_VERTICES, pre.vertices, "authored fixture must start as a 9x9 cloth grid");
        assertEquals(TEAR_PRE_TRIANGLES, pre.triangles, "authored fixture must start with 128 triangles");
        assertEquals(0, pre.phaseVisit, "pre-tear frame is the first phase visit");
        assertValidIndices(pre, "pre-tear published mesh");

        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        assertWireExact(renderer, cloth, pre, 1f, "wire before tear");
        assertFillExact(renderer, cloth, pre, 1f, "fill before tear");

        CoreEffectInstance.Checkpoint preCheckpoint = cloth.core().checkpoint();
        int tornTicks = tickUntilTorn(manager, cloth);
        assertTrue(tornTicks >= 1 && tornTicks < MAX_TEAR_TICKS,
                "authored cloth must tear through physics within the bounded tick budget, took " + tornTicks);

        MeshBits torn = capture(cloth.currentMesh);
        assertTrue(torn.vertices > pre.vertices,
                "tear precondition: physics must duplicate vertices (got " + torn.vertices + ")");
        assertTrue(torn.topologyRevision > pre.topologyRevision,
                "tear precondition: the published topology revision must advance");
        assertValidIndices(torn, "torn published mesh");
        int preCrackEdges = singleUseEdgeCount(pre);
        int tornCrackEdges = singleUseEdgeCount(torn);
        assertTrue(tornCrackEdges > preCrackEdges,
                "tear precondition: a real tear must expose new crack-boundary edges, not just vertex growth ("
                        + preCrackEdges + " -> " + tornCrackEdges + ")");
        System.out.println("[MeshWirePhaseLifecycleTest] real tear at tick " + tornTicks
                + ": vertices " + pre.vertices + " -> " + torn.vertices
                + ", triangles " + pre.triangles + " -> " + torn.triangles
                + ", single-use edges " + preCrackEdges + " -> " + tornCrackEdges
                + ", topologyRevision " + pre.topologyRevision + " -> " + torn.topologyRevision);

        // Same renderer instance that cached the pre-tear frame and then the torn frame.
        assertWireExact(renderer, cloth, torn, 1f, "wire after real tear");
        assertFillExact(renderer, cloth, torn, 1f, "fill after real tear");

        cloth.restore(preCheckpoint);
        MeshBits restored = capture(cloth.currentMesh);
        assertEquals(pre.componentId, restored.componentId, "restore: component id");
        assertEquals(pre.phaseVisit, restored.phaseVisit, "restore: phase visit");
        assertEquals(pre.vertices, restored.vertices, "restore: vertex count");
        assertEquals(pre.triangles, restored.triangles, "restore: triangle count");
        assertArrayEquals(pre.allVertexBits, restored.allVertexBits,
                "restore: published vertex floats must match the immutable pre-tear capture");
        assertArrayEquals(pre.indices, restored.indices, "restore: published indices");

        assertWireExact(renderer, cloth, pre, 1f, "wire after wrapper restore");
        assertFillExact(renderer, cloth, pre, 1f, "fill after wrapper restore");
    }

    /** Advances real physics through the Runtime manager until the authored topology severs. */
    private static int tickUntilTorn(VdfRuntimeManager manager, VdfInstance cloth) {
        int ticks = 0;
        while (ticks < MAX_TEAR_TICKS) {
            manager.tick(TEAR_DT);
            ticks++;
            if (cloth.currentMesh.entry(0).activeVertexCount() > TEAR_PRE_VERTICES) return ticks;
        }
        return ticks;
    }

    // ------------------------------------------------------------------ B

    /**
     * The authored TOP_EDGE pins are derived from the grid declaration and matched
     * to published identities before any tick. Only those original pinned
     * identities are proven fixed; duplicated tear vertices are not claimed.
     */
    @Test
    void topEdgePinnedAuthoredVerticesStayFixedWhileBodyMovesAndTears() throws Exception {
        Model.Definition definition = loadAuthoredTear();
        var geometry = definition.geometries().get("cloth_geom");
        assertNotNull(geometry, "authored tear fixture cloth geometry");
        assertInstanceOf(Model.ClothGeometry.class, geometry.spec(), "authored tear fixture must be a cloth");
        ClothSpec spec = ((Model.ClothGeometry) geometry.spec()).cloth();
        assertEquals(ClothSpec.PinningMode.TOP_EDGE, spec.pinning(), "authored pin declaration");
        assertEquals(9, spec.gridWidth(), "authored grid width");
        assertEquals(9, spec.gridHeight(), "authored grid height");
        assertEquals(2.0, spec.width(), 0.0, "authored cloth width");
        assertEquals(2.0, spec.height(), 0.0, "authored cloth height");

        VdfRuntimeManager manager = newManager();
        VdfInstance cloth = play(manager, definition);
        MeshBits pre = capture(cloth.currentMesh);
        assertEquals(TEAR_PRE_VERTICES, pre.vertices, "authored fixture activation vertices");

        // Authored TOP_EDGE is grid row y==0. The declared grid places row 0 at
        // local y = 0 and x = -width/2 + x*(width/(w-1)); the authored direction
        // (0,0,1) maps local +Z to forward, so those authored coordinates are the
        // expected published activation coordinates.
        int[] pinned = new int[spec.gridWidth()];
        boolean[] seen = new boolean[pre.vertices];
        for (int x = 0; x < spec.gridWidth(); x++) {
            float px = (float) (-spec.width() * 0.5 + x * (spec.width() / (spec.gridWidth() - 1)));
            float py = 0.0f;
            float pz = 0.0f;
            int match = -1;
            for (int v = 0; v < pre.vertices; v++) {
                if (Float.floatToRawIntBits(pre.positions[v * 3]) == Float.floatToRawIntBits(px)
                        && Float.floatToRawIntBits(pre.positions[v * 3 + 1]) == Float.floatToRawIntBits(py)
                        && Float.floatToRawIntBits(pre.positions[v * 3 + 2]) == Float.floatToRawIntBits(pz)) {
                    assertEquals(-1, match, "authored TOP_EDGE declaration must map to exactly one published identity");
                    match = v;
                }
            }
            assertTrue(match >= 0, "authored TOP_EDGE vertex " + x + " must exist in the published activation mesh");
            assertFalse(seen[match], "authored TOP_EDGE identities must be distinct");
            seen[match] = true;
            pinned[x] = match;
        }
        float maxY = Float.NEGATIVE_INFINITY;
        for (int v = 0; v < pre.vertices; v++) maxY = Math.max(maxY, pre.positions[v * 3 + 1]);
        for (int index : pinned) {
            assertEquals(Float.floatToRawIntBits(maxY),
                    Float.floatToRawIntBits(pre.positions[index * 3 + 1]),
                    "TOP_EDGE pinned identity " + index + " must be on the top published row");
        }

        // Immutable deep copy of the pinned activation coordinates (MeshBits already owns them).
        float[] pinnedStart = new float[pinned.length * 3];
        for (int i = 0; i < pinned.length; i++) {
            System.arraycopy(pre.positions, pinned[i] * 3, pinnedStart, i * 3, 3);
        }

        int tornTicks = tickUntilTorn(manager, cloth);
        assertTrue(tornTicks >= 1 && tornTicks < MAX_TEAR_TICKS,
                "authored cloth must tear within the bounded tick budget, took " + tornTicks);
        MeshBits torn = capture(cloth.currentMesh);
        assertTrue(torn.vertices > pre.vertices, "physics tear precondition: vertices must grow");
        assertTrue(singleUseEdgeCount(torn) > singleUseEdgeCount(pre),
                "physics tear precondition: crack-boundary edges must appear");

        boolean[] isPinned = new boolean[pre.vertices];
        for (int index : pinned) isPinned[index] = true;
        double maxNonPinnedMove = 0.0;
        for (int v = 0; v < pre.vertices; v++) {
            if (isPinned[v]) continue;
            double dx = torn.positions[v * 3] - pre.positions[v * 3];
            double dy = torn.positions[v * 3 + 1] - pre.positions[v * 3 + 1];
            double dz = torn.positions[v * 3 + 2] - pre.positions[v * 3 + 2];
            maxNonPinnedMove = Math.max(maxNonPinnedMove, Math.hypot(Math.hypot(dx, dy), dz));
        }
        assertTrue(maxNonPinnedMove > 1e-2,
                "nonpinned body must visibly move before the pin oracle is meaningful (max move "
                        + maxNonPinnedMove + ")");

        for (int i = 0; i < pinned.length; i++) {
            int index = pinned[i];
            for (int c = 0; c < 3; c++) {
                assertEquals(Float.floatToRawIntBits(pinnedStart[i * 3 + c]),
                        Float.floatToRawIntBits(torn.positions[index * 3 + c]),
                        "original TOP_EDGE pinned identity " + index + " component " + c
                                + " must stay at its activation coordinate after " + tornTicks + " ticks");
            }
        }

        // Published mesh and the emitted fill corner of a triangle using a pinned identity.
        RecordingConsumer consumer = new RecordingConsumer();
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        renderer.renderComponent(consumer, cloth, 0, 1f, Vec3.ZERO, IDENTITY, false);
        assertEquals(torn.triangles * 3, consumer.vertexCount(),
                "fill after tear must submit 3 vertices per live triangle");
        assertTrue(consumer.allFinite(), "fill after tear must emit finite coordinates");
        float[] emitted = consumer.positions();
        int corner = -1;
        for (int c = 0; c < torn.indices.length; c++) {
            if (torn.indices[c] == pinned[0]) {
                corner = c;
                break;
            }
        }
        assertTrue(corner >= 0, "a live torn triangle must still reference the original pinned identity "
                + pinned[0]);
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(Float.floatToRawIntBits(pinnedStart[axis]),
                    Float.floatToRawIntBits(emitted[corner * 3 + axis]),
                    "emitted fill corner " + corner + " axis " + axis
                            + " must carry the fixed TOP_EDGE pinned position");
        }
    }

    // ------------------------------------------------------------------ C1

    /**
     * Runtime gap re-entry: on -> off -> on. The gap frame must emit nothing, the
     * published mesh visit must follow the effect visit, and the re-entered body
     * must match a fresh independent instance at the same local visit age.
     * One renderer is reused across the old visit, the gap and the new visit.
     */
    @Test
    void runtimeGapReentryEmitsNothingDuringGapAndPublishesFreshVisitGeometry() {
        Model.Definition definition = VdfLoader.load(GAP_ON_OFF_ON);
        VdfInstance cycled = newInstance(definition);

        // Old visit, age 0.1s: fill the shared renderer cache with old-visit output.
        for (int i = 0; i < 2; i++) cycled.tick(0.05);
        MeshBits oldVisit = capture(cycled.currentMesh);
        MeshBits oldVisitPrevious = capture(cycled.previousMesh);
        assertEquals(0, cycled.core().phaseVisit(), "old visit effect phase visit");
        assertEquals(oldVisit.phaseVisit, cycled.core().phaseVisit(),
                "old visit published mesh phase visit must match the effect visit");
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        assertSameVisitFill(renderer, cycled, oldVisitPrevious, oldVisit, 0.5f, "gap fixture old visit");

        // Enter the gap: the component leaves the phase, so nothing may render.
        for (int i = 0; i < 4; i++) cycled.tick(0.05);
        assertEquals(1, cycled.core().phaseVisit(), "on -> off must advance the effect phase visit");
        assertTrue(cycled.currentMesh.isEmpty(), "gap frame must publish no mesh component");
        assertEquals(0, renderedVertexCount(renderer, cycled, 0.5f, false),
                "gap: filled render must emit zero vertices");
        assertEquals(0, renderedVertexCount(renderer, cycled, 0.5f, true),
                "gap: wire render must emit zero vertices");

        for (int i = 0; i < 3; i++) cycled.tick(0.05);
        assertEquals(1, cycled.core().phaseVisit(), "still inside the off gap");
        assertTrue(cycled.currentMesh.isEmpty(), "mid-gap frame must publish no mesh component");
        assertEquals(0, renderedVertexCount(renderer, cycled, 0.5f, false),
                "mid-gap: filled render must emit zero vertices");
        assertEquals(0, renderedVertexCount(renderer, cycled, 0.5f, true),
                "mid-gap: wire render must emit zero vertices");

        // Re-enter the on phase as a new visit with a fresh body.
        cycled.tick(0.05);
        assertEquals(2, cycled.core().phaseVisit(), "off -> on must advance the effect phase visit");
        assertEquals(1, cycled.currentMesh.count(), "re-entered frame must publish the mesh component");
        MeshFrameBuffer.Entry reentryEntry = cycled.currentMesh.entry(0);
        assertEquals(cycled.core().phaseVisit(), reentryEntry.phaseVisit(),
                "re-entered published mesh phase visit must match the effect visit");
        assertTrue(cycled.previousMesh.isEmpty(),
                "gap cross-visit precondition: the previous mesh frame is the empty gap frame, "
                        + "so no previous-visit interpolation is possible");

        MeshBits reentry = capture(cycled.currentMesh);
        assertEquals(2, reentry.phaseVisit, "re-entered frame carries the new visit");
        // current/previous belong to different visits here; the current pose is the oracle.
        assertFillExact(renderer, cycled, reentry, 0f, "gap re-entry cross-visit fraction 0");
        assertFillExact(renderer, cycled, reentry, 0.5f, "gap re-entry cross-visit fraction 0.5");
        assertFillExact(renderer, cycled, reentry, 1f, "gap re-entry cross-visit fraction 1");
        assertWireExact(renderer, cycled, reentry, 1f, "gap re-entry wire");

        // Same local visit age (0.1s) as the fresh comparator below.
        for (int i = 0; i < 2; i++) cycled.tick(0.05);
        MeshBits cycledAged = capture(cycled.currentMesh);
        MeshBits cycledPrev = capture(cycled.previousMesh);
        assertEquals(2, cycledAged.phaseVisit, "aged re-entered frame keeps the new visit");
        assertEquals(2, cycledPrev.phaseVisit, "previous frame belongs to the same new visit");
        assertEquals(cycledAged.vertices, cycledPrev.vertices, "same-visit frames have equal vertex counts");
        assertEquals(cycledAged.topologyRevision, cycledPrev.topologyRevision,
                "same-visit frames have equal topology revisions");
        assertTrue(maxVertexDelta(cycledPrev, cycledAged) > 1e-4,
                "same-visit frames must actually differ before midpoint interpolation is meaningful");

        VdfInstance fresh = newInstance(definition);
        for (int i = 0; i < 2; i++) fresh.tick(0.05);
        MeshBits freshAged = capture(fresh.currentMesh);
        assertEquals(0, fresh.core().phaseVisit(), "fresh comparator is still in its first visit");
        assertEquals(cycledAged.vertices, freshAged.vertices,
                "re-entered visit and fresh visit must have the same vertex count at the matched age");
        assertEquals(cycledAged.triangles, freshAged.triangles,
                "re-entered visit and fresh visit must have the same triangle count at the matched age");
        double ageDelta = maxVertexDelta(freshAged, cycledAged);
        assertTrue(ageDelta < 1e-4,
                "re-entered visit at local age 0.1s must match a fresh visit at 0.1s (max delta "
                        + ageDelta + ")");

        // Reused renderer: old-visit cache must not leak into the new visit's own geometry.
        assertSameVisitFill(renderer, cycled, cycledPrev, cycledAged, 0f, "after gap, fraction 0");
        assertSameVisitFill(renderer, cycled, cycledPrev, cycledAged, 0.5f, "after gap, fraction 0.5");
        assertSameVisitWire(renderer, cycled, cycledPrev, cycledAged, 0.5f, "after gap, wire 0.5");
        assertSameVisitFill(renderer, cycled, cycledPrev, cycledAged, 1f, "after gap, fraction 1");
    }

    // ------------------------------------------------------------------ C2

    /**
     * Runtime continuous self-loop (on -> on): both published frames keep equal
     * vertex counts and topology revision numbers, yet they belong to different
     * visits. At the transition the renderer must use the current visit only, for
     * fraction 0, 0.5 and 1, even though the same renderer cached the old visit.
     */
    @Test
    void runtimeSelfLoopTransitionDoesNotBlendPreviousVisitIntoNewVisit() {
        Model.Definition definition = VdfLoader.load(SELF_LOOP_CLOTH);
        VdfInstance cycled = newInstance(definition);

        // Old visit: one 0.13s tick leaves a deformed published pose and one publish
        // revision; render it into the shared cache at fraction 0.5.
        cycled.tick(0.13);
        MeshBits oldVisit = capture(cycled.currentMesh);
        assertEquals(0, cycled.core().phaseVisit(), "self-loop old visit effect phase visit");
        assertEquals(oldVisit.phaseVisit, cycled.core().phaseVisit(),
                "self-loop old visit published mesh phase visit must match the effect visit");
        assertTrue(maxVertexDelta(capture(cycled.previousMesh), oldVisit) > 1e-3,
                "old self-loop visit must already be visibly deformed");
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        MeshBits oldVisitPrevious = capture(cycled.previousMesh);
        assertSameVisitFill(renderer, cycled, oldVisitPrevious, oldVisit, 0f, "self-loop old visit fraction 0");
        assertSameVisitFill(renderer, cycled, oldVisitPrevious, oldVisit, 0.5f, "self-loop old visit fraction 0.5");

        // 0.13 -> 0.22 crosses the authored self-transition at phase time 0.2 and then
        // advances the fresh body by one fixed mesh step inside the same Runtime tick.
        cycled.tick(0.09);
        assertEquals(1, cycled.core().phaseVisit(), "self-transition on -> on must advance the effect visit");
        MeshFrameBuffer.Entry previousEntry = cycled.previousMesh.entry(0);
        MeshFrameBuffer.Entry currentEntry = cycled.currentMesh.entry(0);
        assertEquals(1, currentEntry.phaseVisit(), "published mesh must follow the new effect visit");
        assertEquals(cycled.core().phaseVisit(), currentEntry.phaseVisit(),
                "transition published mesh phase visit must match the effect visit");
        assertEquals(0, previousEntry.phaseVisit(), "previous frame still belongs to the old visit");
        // Initial compatibility preconditions: the renderer sees identical counts and
        // numerically repeated topology revisions, but different visits and geometry.
        assertEquals(previousEntry.activeVertexCount(), currentEntry.activeVertexCount(),
                "cross-visit precondition: repeated vertex count");
        assertEquals(previousEntry.topologyRevision(), currentEntry.topologyRevision(),
                "cross-visit precondition: numerically repeated topology revision");
        assertEquals(previousEntry.activeTriangleCount(), currentEntry.activeTriangleCount(),
                "cross-visit precondition: repeated triangle count");
        assertNotEquals(previousEntry.phaseVisit(), currentEntry.phaseVisit(),
                "cross-visit precondition: different phase visits");
        assertTrue(maxVertexDelta(capture(cycled.previousMesh), capture(cycled.currentMesh)) > 1e-3,
                "cross-visit precondition: the previous visit pose visibly differs from the fresh visit pose");

        MeshBits transition = capture(cycled.currentMesh);
        // Every fraction must render the new visit's published pose, never a blend
        // with the old visit that the reused renderer still has cached.
        assertFillExact(renderer, cycled, transition, 0f, "self-loop transition fraction 0");
        assertFillExact(renderer, cycled, transition, 0.5f, "self-loop transition fraction 0.5");
        assertFillExact(renderer, cycled, transition, 1f, "self-loop transition fraction 1");
        assertWireExact(renderer, cycled, transition, 1f, "self-loop transition wire");

        // Match the fresh visit at the same local visit age using the same tick chunking.
        cycled.tick(0.05);
        cycled.tick(0.05);
        MeshBits cycledAged = capture(cycled.currentMesh);
        assertEquals(1, cycledAged.phaseVisit, "aged self-loop frame keeps the new visit");

        VdfInstance fresh = newInstance(definition);
        fresh.tick(0.02);
        fresh.tick(0.05);
        fresh.tick(0.05);
        MeshBits freshAged = capture(fresh.currentMesh);
        assertEquals(0, fresh.core().phaseVisit(), "self-loop fresh comparator is still in its first visit");
        assertEquals(cycledAged.vertices, freshAged.vertices,
                "self-loop re-entry and fresh visit vertex counts at the matched local age");
        assertEquals(cycledAged.triangles, freshAged.triangles,
                "self-loop re-entry and fresh visit triangle counts at the matched local age");
        double ageDelta = maxVertexDelta(freshAged, cycledAged);
        assertTrue(ageDelta < 1e-4,
                "self-loop re-entered visit must match a fresh visit at the same local age (max delta "
                        + ageDelta + ")");
    }

    // ------------------------------------------------------------------ C2-owner

    /**
     * Two independent Runtime instances (different authored fixtures, so genuinely
     * different published positions) can agree on every cache-key field the renderer
     * uses today: component id, phase visit, pose revision, fraction, camera and
     * placement origin. They are nevertheless different effects and must never share
     * cached presentation geometry. A->B->A is submitted through the production
     * renderer path and each submission is compared against that instance's own
     * immutable published mesh.
     */
    @Test
    void distinctInstancesWithSameSlotKeyPreconditionsDoNotShareCachedGeometry() {
        Model.Definition low = VdfLoader.load(CACHE_OWNER_LOW_FORCE);
        Model.Definition high = VdfLoader.load(CACHE_OWNER_HIGH_FORCE);
        VdfInstance a = newInstance(low);
        VdfInstance b = newInstance(high);

        // Same tick schedule, same origin/direction/seed: only the authored force differs.
        a.tick(0.05);
        b.tick(0.05);
        a.tick(0.05);
        b.tick(0.05);

        MeshBits meshA = capture(a.currentMesh);
        MeshBits meshB = capture(b.currentMesh);

        // Cache-key collision preconditions, asserted explicitly.
        assertEquals(meshA.componentId, meshB.componentId, "collision precondition: component id");
        assertEquals(meshA.phaseVisit, meshB.phaseVisit, "collision precondition: phase visit");
        assertEquals(0, meshA.phaseVisit, "collision precondition: both are first-visit frames");
        assertEquals(meshA.poseRevision, meshB.poseRevision, "collision precondition: pose revision");
        assertEquals(meshA.vertices, meshB.vertices, "collision precondition: vertex count");
        assertEquals(meshA.triangles, meshB.triangles, "collision precondition: triangle count");
        assertEquals(a.placementPosition(1f), b.placementPosition(1f),
                "collision precondition: placement origin");
        assertEquals(Vec3.ZERO, a.placementPosition(1f), "collision precondition: origin is the camera origin");
        assertTrue(maxVertexDelta(meshA, meshB) > 1e-3,
                "collision precondition: the two published poses must genuinely differ (max delta "
                        + maxVertexDelta(meshA, meshB) + ")");

        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        assertFillExact(renderer, a, meshA, 1f, "instance A before B");
        assertFillExact(renderer, b, meshB, 1f, "instance B after A");
        assertFillExact(renderer, a, meshA, 1f, "instance A after B");
    }

    // ------------------------------------------------------------------ D

    /**
     * Same-visit interpolation must keep working: adjacent published frames of one
     * visit interpolate to the independent midpoint of their immutable rows.
     */
    @Test
    void sameVisitInterpolationUsesIndependentPublishedMidpoint() {
        Model.Definition definition = VdfLoader.load(GAP_ON_OFF_ON);
        VdfInstance instance = newInstance(definition);
        instance.tick(0.05);
        instance.tick(0.05);

        MeshBits previous = capture(instance.previousMesh);
        MeshBits current = capture(instance.currentMesh);
        assertEquals(0, current.phaseVisit, "same-visit current frame phase visit");
        assertEquals(current.phaseVisit, previous.phaseVisit,
                "same-visit interpolation precondition: both frames belong to one visit");
        assertEquals(current.vertices, previous.vertices, "same-visit vertex counts");
        assertEquals(current.topologyRevision, previous.topologyRevision, "same-visit topology revisions");
        assertTrue(maxVertexDelta(previous, current) > 1e-4,
                "same-visit frames must differ for the midpoint oracle to be meaningful");

        float[] midpoint = new float[current.positions.length];
        for (int i = 0; i < midpoint.length; i++) {
            midpoint[i] = (float) (0.5 * (double) previous.positions[i] + 0.5 * (double) current.positions[i]);
        }

        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        assertFillPositions(renderer, instance, current, previous.positions, 0f, "same visit fraction 0");
        assertFillPositions(renderer, instance, current, midpoint, 0.5f, "same visit fraction 0.5");
        assertFillPositions(renderer, instance, current, current.positions, 1f, "same visit fraction 1");
    }

    // ------------------------------------------------------------- helpers

    private VdfRuntimeManager newManager() {
        VdfRuntimeManager manager = new VdfRuntimeManager(8, 8192);
        managers.add(manager);
        return manager;
    }

    private VdfInstance play(VdfRuntimeManager manager, Model.Definition definition) {
        VdfInstance instance = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
        instances.add(instance);
        return instance;
    }

    private VdfInstance newInstance(Model.Definition definition) {
        VdfInstance instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
        instances.add(instance);
        return instance;
    }

    private static Model.Definition loadAuthoredTear() throws Exception {
        try (InputStream in = MeshWirePhaseLifecycleTest.class.getResourceAsStream(TEAR_ASSET)) {
            assertNotNull(in, "missing authored fixture on the test classpath: " + TEAR_ASSET);
            return VdfLoader.load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** Immutable copy of the published primitives; no live buffer is retained. */
    private static final class MeshBits {
        final String componentId;
        final double effectTime;
        final long phaseVisit, poseRevision, topologyRevision;
        final int vertices, triangles;
        final float[] positions;
        final int[] allVertexBits;
        final int[] indices;

        MeshBits(MeshFrameBuffer buffer, MeshFrameBuffer.Entry entry) {
            componentId = entry.componentId();
            effectTime = buffer.effectTime;
            phaseVisit = entry.phaseVisit();
            poseRevision = entry.poseRevision();
            topologyRevision = entry.topologyRevision();
            vertices = entry.activeVertexCount();
            triangles = entry.activeTriangleCount();
            positions = new float[vertices * 3];
            allVertexBits = new int[vertices * MeshFrameBuffer.FLOATS_PER_VERTEX];
            for (int v = 0; v < vertices; v++) {
                for (int c = 0; c < MeshFrameBuffer.FLOATS_PER_VERTEX; c++) {
                    float value = entry.getVertexFloat(v * MeshFrameBuffer.FLOATS_PER_VERTEX + c);
                    allVertexBits[v * MeshFrameBuffer.FLOATS_PER_VERTEX + c] = Float.floatToRawIntBits(value);
                    if (c < 3) positions[v * 3 + c] = value;
                }
            }
            indices = new int[triangles * 3];
            for (int i = 0; i < indices.length; i++) indices[i] = entry.getIndex(i);
        }
    }

    private static MeshBits capture(MeshFrameBuffer buffer) {
        assertNotNull(buffer, "mesh frame buffer must exist");
        assertEquals(1, buffer.count(), "fixture must publish exactly one mesh component");
        return new MeshBits(buffer, buffer.entry(0));
    }

    private static void assertValidIndices(MeshBits mesh, String label) {
        for (int i = 0; i < mesh.indices.length; i++) {
            int index = mesh.indices[i];
            assertTrue(index >= 0 && index < mesh.vertices,
                    label + ": index " + index + " at " + i + " outside [0," + mesh.vertices + ")");
        }
        for (int v = 0; v < mesh.vertices; v++) {
            assertTrue(Float.isFinite(mesh.positions[v * 3])
                            && Float.isFinite(mesh.positions[v * 3 + 1])
                            && Float.isFinite(mesh.positions[v * 3 + 2]),
                    label + ": non-finite published vertex " + v);
        }
    }

    private static int singleUseEdgeCount(MeshBits mesh) {
        HashMap<Long, Integer> counts = new HashMap<>();
        for (int t = 0; t < mesh.triangles; t++) {
            for (int e = 0; e < 3; e++) {
                int a = mesh.indices[t * 3 + e];
                int b = mesh.indices[t * 3 + (e + 1) % 3];
                long key = ((long) Math.min(a, b) << 32) | (Math.max(a, b) & 0xffffffffL);
                counts.merge(key, 1, Integer::sum);
            }
        }
        int single = 0;
        for (int count : counts.values()) if (count == 1) single++;
        return single;
    }

    private static double maxVertexDelta(MeshBits a, MeshBits b) {
        assertEquals(a.vertices, b.vertices, "vertex-count precondition for delta");
        double max = 0.0;
        for (int v = 0; v < a.vertices; v++) {
            double dx = a.positions[v * 3] - b.positions[v * 3];
            double dy = a.positions[v * 3 + 1] - b.positions[v * 3 + 1];
            double dz = a.positions[v * 3 + 2] - b.positions[v * 3 + 2];
            max = Math.max(max, Math.hypot(Math.hypot(dx, dy), dz));
        }
        return max;
    }

    /** Compares a filled submission against published per-vertex positions for the current topology. */
    private static void assertFillExact(DynamicMeshRenderer renderer, VdfInstance instance,
                                        MeshBits mesh, float fraction, String label) {
        assertFillPositions(renderer, instance, mesh, mesh.positions, fraction, label);
    }

    private static void assertFillPositions(DynamicMeshRenderer renderer, VdfInstance instance,
                                            MeshBits topology, float[] vertexPositions,
                                            float fraction, String label) {
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, instance, 0, fraction, Vec3.ZERO, IDENTITY, false);
        assertEquals(topology.triangles * 3, consumer.vertexCount(),
                label + ": filled mode must submit 3 vertices per live triangle at fraction " + fraction);
        assertTrue(consumer.allFinite(), label + ": emitted coordinates must be finite at fraction " + fraction);
        float[] actual = consumer.positions();
        int out = 0;
        for (int t = 0; t < topology.triangles; t++) {
            for (int corner = 0; corner < 3; corner++) {
                int index = topology.indices[t * 3 + corner];
                out = assertVertex(actual, out, vertexPositions, index,
                        label + ": triangle " + t + " corner " + corner + " at fraction " + fraction);
            }
        }
        assertEquals(actual.length, out, label + ": every live triangle corner must be compared");
    }

    private static void assertWireExact(DynamicMeshRenderer renderer, VdfInstance instance,
                                        MeshBits mesh, float fraction, String label) {
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, instance, 0, fraction, Vec3.ZERO, IDENTITY, true);
        assertEquals(mesh.triangles * 6, consumer.vertexCount(),
                label + ": wire mode must submit 6 vertices per live triangle at fraction " + fraction);
        assertTrue(consumer.allFinite(), label + ": wire coordinates must be finite at fraction " + fraction);
        float[] actual = consumer.positions();
        int out = 0;
        for (int t = 0; t < mesh.triangles; t++) {
            int i0 = mesh.indices[t * 3];
            int i1 = mesh.indices[t * 3 + 1];
            int i2 = mesh.indices[t * 3 + 2];
            out = assertEdge(actual, out, mesh.positions, i0, i1,
                    label + ": triangle " + t + " wire edge i0->i1 at fraction " + fraction);
            out = assertEdge(actual, out, mesh.positions, i1, i2,
                    label + ": triangle " + t + " wire edge i1->i2 at fraction " + fraction);
            out = assertEdge(actual, out, mesh.positions, i2, i0,
                    label + ": triangle " + t + " wire edge i2->i0 at fraction " + fraction);
        }
        assertEquals(actual.length, out, label + ": every ordered wire edge must be compared");
    }

    private static int assertEdge(float[] actual, int out, float[] positions, int from, int to, String label) {
        out = assertVertex(actual, out, positions, from, label + " start");
        return assertVertex(actual, out, positions, to, label + " end");
    }

    private static int assertVertex(float[] actual, int out, float[] positions, int index, String label) {
        for (int axis = 0; axis < 3; axis++) {
            float expected = positions[index * 3 + axis];
            float observed = actual[out];
            assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(observed),
                    label + " published vertex " + index + " axis " + axis
                            + ": expected " + expected + " actual " + observed);
            out++;
        }
        return out;
    }

    private static void assertSameVisitFill(DynamicMeshRenderer renderer, VdfInstance instance,
                                            MeshBits previous, MeshBits current,
                                            float fraction, String label) {
        float[] expected = new float[current.positions.length];
        double f = fraction;
        double oneMinusF = 1.0 - f;
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (float) (oneMinusF * (double) previous.positions[i] + f * (double) current.positions[i]);
        }
        assertFillPositions(renderer, instance, current, expected, fraction, label);
    }

    private static void assertSameVisitWire(DynamicMeshRenderer renderer, VdfInstance instance,
                                            MeshBits previous, MeshBits current,
                                            float fraction, String label) {
        float[] interpolated = new float[current.positions.length];
        double f = fraction;
        double oneMinusF = 1.0 - f;
        for (int i = 0; i < interpolated.length; i++) {
            interpolated[i] = (float) (oneMinusF * (double) previous.positions[i] + f * (double) current.positions[i]);
        }
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, instance, 0, fraction, Vec3.ZERO, IDENTITY, true);
        assertEquals(current.triangles * 6, consumer.vertexCount(), label + ": 6 wire vertices per triangle");
        assertTrue(consumer.allFinite(), label + ": wire coordinates must be finite");
        float[] actual = consumer.positions();
        int out = 0;
        for (int t = 0; t < current.triangles; t++) {
            int i0 = current.indices[t * 3];
            int i1 = current.indices[t * 3 + 1];
            int i2 = current.indices[t * 3 + 2];
            out = assertEdge(actual, out, interpolated, i0, i1, label + ": triangle " + t + " i0->i1");
            out = assertEdge(actual, out, interpolated, i1, i2, label + ": triangle " + t + " i1->i2");
            out = assertEdge(actual, out, interpolated, i2, i0, label + ": triangle " + t + " i2->i0");
        }
        assertEquals(actual.length, out, label + ": every interpolated wire edge must be compared");
    }

    private static int renderedVertexCount(DynamicMeshRenderer renderer, VdfInstance instance,                                           float fraction, boolean wire) {
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, instance, 0, fraction, Vec3.ZERO, IDENTITY, wire);
        return consumer.vertexCount();
    }

    /** Records submitted presentation positions directly; no GL context is involved. */
    private static final class RecordingConsumer implements VertexConsumer {
        private final List<float[]> submitted = new ArrayList<>();

        int vertexCount() { return submitted.size(); }

        float[] positions() {
            float[] out = new float[submitted.size() * 3];
            for (int i = 0; i < submitted.size(); i++) {
                System.arraycopy(submitted.get(i), 0, out, i * 3, 3);
            }
            return out;
        }

        boolean allFinite() {
            for (float[] vertex : submitted) {
                if (!Float.isFinite(vertex[0]) || !Float.isFinite(vertex[1]) || !Float.isFinite(vertex[2])) {
                    return false;
                }
            }
            return true;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            submitted.add(new float[]{x, y, z});
            return this;
        }

        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            submitted.add(new float[]{x, y, z});
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
