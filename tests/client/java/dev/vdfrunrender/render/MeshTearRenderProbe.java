package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * K2 (plan §15.6): REAL-CLIENT TEAR probe. Authored tear_strain 1.5 on a
 * 9x9 pinned cloth under a fixed fixture force (-1000 y) must actually sever
 * topology through Core->Runtime->vanilla render — no tearEdge calls, no
 * solver threshold overrides. Verifies:
 *  - pre/post captures + interpolated frame around the topology change
 *  - vertex duplication at the tear (81 -> more), live triangles, in-range
 *    indices, finite actual float positions contained in the published bounds
 *  - triangle submission expands the published positions through indices
 *  - pre-tear checkpoint restore through VdfInstance.restore republishes both
 *    mesh buffers
 *  - post-tear continuation compares the UNRESTORED live instance against a
 *    different instance restored from the same checkpoint at matched fixed
 *    ticks (1/4/12): Core checkpoint JSON and both published mesh buffers
 *  - pause freezes the state captured after setPaused(true); exact resume
 *  - negative: schema-9 (old law) checkpoint is REJECTED by Core only
 *  - control asset with tearing disabled must NOT tear under the same force
 *  - wire (DEBUG_LINES) captures before/after the real tear through the same
 *    SceneRenderProbe vanilla backend, plus exact ordered-edge submission from
 *    an independent renderComponent call
 *  - the authored TOP_EDGE pinned identities stay bit-fixed across the tear
 *    while the non-pinned body moves and new crack-boundary edges appear
 *  - a self-loop phase re-entry (copy of the Runtime fixture) with equal counts
 *    and topology across DIFFERENT visits: the transition frames render the
 *    current visit bit-exactly at fractions 0/0.5/1 after the same renderer was
 *    primed with the old visit
 *
 * <p>Topology/pose revisions are local cache-invalidation epochs. They are
 * recorded for local monotonicity only and never compared across instances.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class MeshTearRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.meshTearProbe.output", "../runtime/build/reports/mesh-tear-probe"));
    private static final ResourceLocation TEAR_ASSET = ResourceLocation.parse("vdfrunrender:test/mesh_tear");
    private static final String ASSET_PATH = "/assets/vdfrunrender/vdf/test/mesh_tear.vdf.json";
    private static final Vec3 EYE = new Vec3(0.0, -1.0, 4.0);
    private static final Vec3 TARGET = new Vec3(0.0, -1.0, 0.0);
    private static final double DT = 0.025;
    private static final long SEED = 777777L;
    private static final int PRE_VERTICES = 81;
    private static final int PRE_TRIANGLES = 128;
    private static final int MAX_TEAR_TICKS = 60;
    private static final int MAX_DRAIN_TICKS = 64;
    private static final int[] CONTINUATION_HORIZONS = {1, 4, 12};
    /** Test-local copy of the Runtime self-loop fixture (MeshWirePhaseLifecycleTest). */
    private static final String SELF_LOOP_CLOTH = """
            {"vdf_version":1,"id":"test:self_loop_cloth_native","parameters":{},"paths":[],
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
    private static boolean done;

    private MeshTearRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.meshTearProbe") || done) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
        boolean previousPauseOnLostFocus = mc.options.pauseOnLostFocus;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
        var metrics = new LinkedHashMap<String, Object>();
        var submission = new ArrayList<Map<String, Object>>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        boolean originalProfiling = profiler.enabled();
        String stage = "setup";

        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            Files.createDirectories(OUT);

            report.put("evidenceSchema", "mesh-tear-probe/3");
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("captures", captures);
            report.put("metrics", metrics);
            metrics.put("fixedDtSeconds", DT);
            metrics.put("continuationHorizonsTicks", CONTINUATION_HORIZONS.clone());

            var tearDef = registry.definitions().get(TEAR_ASSET);
            if (tearDef == null) {
                throw new IllegalStateException("Missing tear asset: " + registry.errors().get(TEAR_ASSET));
            }

            // Test-only manager capacity: the cloth, one restored comparator and one
            // pre-tear restore comparator coexist; production budgets are untouched.
            VdfRuntimeManager manager = new VdfRuntimeManager(8, 256);
            VdfInstance cloth = manager.playDefinition(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);

            // ---- PRE-TEAR: immutable copy of published primitives BEFORE any tick ----
            stage = "pre";
            MeshFrameBuffer.Entry preEntry = cloth.currentMesh.entry(0);
            int preVertices = preEntry.activeVertexCount();
            int preTriangles = preEntry.activeTriangleCount();
            long preTopologyRevision = preEntry.topologyRevision();
            String preCurrentSignature = meshSignature(cloth.currentMesh);
            String prePreviousSignature = meshSignature(cloth.previousMesh);
            double preEffectTime = cloth.core().effectTimeSeconds();
            metrics.put("preVertexCount", preVertices);
            metrics.put("preTriangleCount", preTriangles);
            metrics.put("preTopologyRevision", preTopologyRevision);
            metrics.put("preEffectTime", preEffectTime);
            metrics.put("preMesh", meshEvidence(preEffectTime, preCurrentSignature, prePreviousSignature));
            if (preVertices != PRE_VERTICES) {
                throw new IllegalStateException("Pre-tear expected " + PRE_VERTICES + " vertices, got " + preVertices);
            }
            if (preTriangles != PRE_TRIANGLES) {
                throw new IllegalStateException("Pre-tear expected " + PRE_TRIANGLES + " triangles, got " + preTriangles);
            }
            metrics.put("preGeometryChecks", inspectGeometry(cloth.currentMesh, "pre"));

            // Immutable pre-tear copies used by the pin and crack-edge oracles.
            float[] prePositions = copyAllPositions(preEntry);
            int[] preIndices = copyIndices(preEntry);
            int preCrackEdges = singleUseEdgeCount(preIndices, preTriangles);
            metrics.put("preCrackEdges", preCrackEdges);

            captures.put("tear_pre", capture(cloth, "tear_pre.png", preEffectTime, 1f));
            submission.add(verifySubmission(cloth, "pre", 1f));

            // ---- TOP_EDGE pins: authored mapping resolved on the activation mesh ----
            stage = "pins";
            int[] pinnedIndices = resolveTopEdgePins(tearDef, cloth.currentMesh.entry(0));
            float[] pinnedStart = copyPositions(cloth.currentMesh.entry(0), pinnedIndices);
            metrics.put("topEdgePins", Map.of(
                    "pinCount", pinnedIndices.length,
                    "pinnedIndices", pinnedIndices.clone(),
                    "beforePinnedBitsSha256",
                    sha256(pinnedBits(cloth.currentMesh.entry(0), pinnedIndices)),
                    "beforePinnedPositions", positionsOf(cloth.currentMesh.entry(0), pinnedIndices),
                    "mapping", "authored TOP_EDGE grid row 0 identities; duplicates are not claimed"));

            // ---- WIRE before the tear: same vanilla backend, WIREFRAME global mode ----
            stage = "wirePre";
            int previousWireMode = VdfMeshDebugOverlay.getGlobalMode();
            Map<String, Object> wirePre;
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            try {
                wirePre = wireCapture(cloth, "tear_wire_pre.png", preEffectTime, 1f);
            } finally {
                VdfMeshDebugOverlay.setGlobalMode(previousWireMode);
            }
            captures.put("tear_wire_pre", wirePre);
            metrics.put("wireBeforeTear", exactWireSubmission(cloth, "pre", 1f));

            CoreEffectInstance.Checkpoint preCheckpoint = cloth.core().checkpoint();
            String preCheckpointJson = cloth.core().exportCheckpointJson();
            metrics.put("preCheckpointCoreSha256", sha256(preCheckpointJson));

            // ---- Drive to tear: real physics through the manager, fixed ticks ----
            stage = "tear";
            int ticksToTear = -1;
            for (int t = 1; t <= MAX_TEAR_TICKS; t++) {
                manager.tick(DT);
                if (cloth.currentMesh.entry(0).activeVertexCount() > preVertices) {
                    ticksToTear = t;
                    break;
                }
            }
            if (ticksToTear < 0) {
                throw new IllegalStateException("Physics never exceeded the authored tear threshold within "
                        + MAX_TEAR_TICKS + " ticks");
            }
            CoreEffectInstance.Checkpoint postCheckpoint = cloth.core().checkpoint();
            String postCheckpointJson = cloth.core().exportCheckpointJson();
            MeshFrameBuffer.Entry postEntry = cloth.currentMesh.entry(0);
            int postVertices = postEntry.activeVertexCount();
            int postTriangles = postEntry.activeTriangleCount();
            long postTopologyRevision = postEntry.topologyRevision();
            double postEffectTime = cloth.core().effectTimeSeconds();
            metrics.put("ticksToTear", ticksToTear);
            metrics.put("postVertexCount", postVertices);
            metrics.put("postTriangleCount", postTriangles);
            metrics.put("postTopologyRevision", postTopologyRevision);
            metrics.put("checkpointEffectTime", postEffectTime);
            metrics.put("postCheckpointCoreSha256", sha256(postCheckpointJson));
            if (postVertices <= preVertices) {
                throw new IllegalStateException("Tear did not duplicate vertices: " + preVertices + " -> " + postVertices);
            }
            if (postTriangles <= 0) {
                throw new IllegalStateException("Torn cloth has no live triangles");
            }
            if (postTopologyRevision <= preTopologyRevision) {
                throw new IllegalStateException("Topology revision did not advance across tear");
            }
            String postCurrentSignature = meshSignature(cloth.currentMesh);
            String postPreviousSignature = meshSignature(cloth.previousMesh);
            metrics.put("postMesh", meshEvidence(postEffectTime, postCurrentSignature, postPreviousSignature));
            metrics.put("postGeometryChecks", inspectGeometry(cloth.currentMesh, "post"));
            int tornCrackEdges = singleUseEdgeCount(copyIndices(postEntry), postTriangles);
            metrics.put("postCrackEdges", tornCrackEdges);

            // ---- POST-TEAR captures at the original checkpoint age ----
            stage = "captures";
            captures.put("tear_post", capture(cloth, "tear_post.png", postEffectTime, 1f));
            captures.put("tear_interp", capture(cloth, "tear_interp.png", postEffectTime, 0.5f));
            submission.add(verifySubmission(cloth, "post", 1f));
            submission.add(verifySubmission(cloth, "interp", 0.5f));
            metrics.put("submission", submission);

            // ---- WIRE at the actual torn frame: same backend, WIREFRAME mode ----
            stage = "wirePost";
            int previousWireModePost = VdfMeshDebugOverlay.getGlobalMode();
            Map<String, Object> wirePost;
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            try {
                wirePost = wireCapture(cloth, "tear_wire_post.png", postEffectTime, 1f);
            } finally {
                VdfMeshDebugOverlay.setGlobalMode(previousWireModePost);
            }
            captures.put("tear_wire_post", wirePost);
            metrics.put("wireAfterTear", exactWireSubmission(cloth, "post", 1f));

            // ---- Pin persistence across the real tear ----
            stage = "pinsAfterTear";
            MeshFrameBuffer.Entry tornEntry = cloth.currentMesh.entry(0);
            float[] pinnedTorn = copyPositions(tornEntry, pinnedIndices);
            boolean pinsFixed = true;
            for (int i = 0; i < pinnedStart.length; i++) {
                if (Float.floatToRawIntBits(pinnedStart[i]) != Float.floatToRawIntBits(pinnedTorn[i])) {
                    pinsFixed = false;
                    break;
                }
            }
            boolean[] isPinned = new boolean[preVertices];
            for (int index : pinnedIndices) isPinned[index] = true;
            double maxNonPinnedMove = 0.0;
            float[] tornPositions = new float[postVertices * 3];
            for (int v = 0; v < postVertices; v++) {
                for (int c = 0; c < 3; c++) {
                    tornPositions[v * 3 + c] = tornEntry.getVertexFloat(v * MeshFrameBuffer.FLOATS_PER_VERTEX + c);
                }
                if (v < preVertices && isPinned[v]) continue;
                if (v >= preVertices) continue;
                double dx = tornPositions[v * 3] - pinnedStartOf(prePositions, v, 0);
                double dy = tornPositions[v * 3 + 1] - pinnedStartOf(prePositions, v, 1);
                double dz = tornPositions[v * 3 + 2] - pinnedStartOf(prePositions, v, 2);
                maxNonPinnedMove = Math.max(maxNonPinnedMove, Math.hypot(Math.hypot(dx, dy), dz));
            }
            require(pinsFixed, "TOP_EDGE pinned identities moved across the real tear");
            require(maxNonPinnedMove > 1e-2,
                    "non-pinned body must move across the real tear, max move " + maxNonPinnedMove);
            require(tornCrackEdges > preCrackEdges,
                    "real tear must expose new crack-boundary edges: " + preCrackEdges + " -> " + tornCrackEdges);
            metrics.put("topEdgePinsAfterTear", Map.of(
                    "pinCount", pinnedIndices.length,
                    "pinnedBitsMatch", pinsFixed,
                    "afterPinnedBitsSha256", sha256(pinnedBits(tornEntry, pinnedIndices)),
                    "afterPinnedPositions", positionsOf(tornEntry, pinnedIndices),
                    "maxNonPinnedMove", maxNonPinnedMove,
                    "singleUseEdgesBefore", preCrackEdges,
                    "singleUseEdgesAfter", tornCrackEdges,
                    "bodyMovedAndTore", true));

            // ---- Continuation: UNRESTORED live cloth vs a fresh restored instance ----
            stage = "continuation";
            VdfInstance restored = manager.playDefinition(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            if (restored == cloth) {
                throw new IllegalStateException("Comparator must be a different instance");
            }
            restored.restore(postCheckpoint);
            if (!postCheckpointJson.equals(restored.core().exportCheckpointJson())) {
                throw new IllegalStateException("Runtime restore did not republish the checkpoint Core state");
            }
            if (!meshSignature(cloth.currentMesh).equals(meshSignature(restored.currentMesh))) {
                throw new IllegalStateException("Runtime restore did not republish the checkpoint current mesh");
            }
            // Restore collapses the restored instance's interpolation pair; the
            // continuous oracle legitimately keeps its real prior frame here, so the
            // previous buffers are compared only after matched ticks below.
            if (!meshSignature(restored.previousMesh).equals(meshSignature(restored.currentMesh))) {
                throw new IllegalStateException("Runtime restore did not collapse the restored mesh buffers");
            }
            metrics.put("restoreAtCheckpoint", Map.of(
                    "coreExportEqual", true,
                    "currentMeshEqual", true,
                    "restoredPreviousCollapsed", true,
                    "continuousInstanceRestored", false,
                    "comparatorInstanceRestored", true));
            metrics.put("oracle", Map.of(
                    "unrestoredContinuous", true,
                    "comparatorRestoredFromCheckpoint", true,
                    "distinctInstances", true));

            var continuation = new ArrayList<Map<String, Object>>();
            int elapsedTicks = 0;
            for (int horizon : CONTINUATION_HORIZONS) {
                while (elapsedTicks < horizon) {
                    cloth.tick(DT);
                    restored.tick(DT);
                    elapsedTicks++;
                }
                String label = horizon + " tick(s) after the post-tear checkpoint";
                double continuousTime = cloth.core().effectTimeSeconds();
                double restoredTime = restored.core().effectTimeSeconds();
                require(Math.abs(continuousTime - restoredTime) <= 1e-12,
                        "clocks diverge at " + label + ": " + continuousTime + " vs " + restoredTime);
                require(Math.abs(continuousTime - (postEffectTime + horizon * DT)) <= 1e-12,
                        "unexpected clock at " + label + ": " + continuousTime);
                String continuousCore = cloth.core().exportCheckpointJson();
                String restoredCore = restored.core().exportCheckpointJson();
                require(continuousCore.equals(restoredCore),
                        "authoritative Core continuation diverged at " + label);
                require(!continuousCore.equals(postCheckpointJson),
                        "continuation did not advance past the checkpoint at " + label);
                require(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES,
                        "the torn cloth must stay torn at " + label);

                String continuousCurrent = meshSignature(cloth.currentMesh);
                String continuousPrevious = meshSignature(cloth.previousMesh);
                String restoredCurrent = meshSignature(restored.currentMesh);
                String restoredPrevious = meshSignature(restored.previousMesh);
                require(continuousCurrent.equals(restoredCurrent),
                        "current mesh diverged at " + label);
                require(continuousPrevious.equals(restoredPrevious),
                        "previous mesh diverged at " + label);

                Map<String, Object> continuous = new LinkedHashMap<>();
                continuous.put("effectTime", continuousTime);
                continuous.put("coreExportSha256", sha256(continuousCore));
                continuous.put("currentMeshSha256", sha256(continuousCurrent));
                continuous.put("previousMeshSha256", sha256(continuousPrevious));
                continuous.put("currentVertexCount", cloth.currentMesh.entry(0).activeVertexCount());
                continuous.put("currentTriangleCount", cloth.currentMesh.entry(0).activeTriangleCount());
                continuous.put("currentTopologyRevision", cloth.currentMesh.entry(0).topologyRevision());

                Map<String, Object> restoredState = new LinkedHashMap<>();
                restoredState.put("effectTime", restoredTime);
                restoredState.put("coreExportSha256", sha256(restoredCore));
                restoredState.put("currentMeshSha256", sha256(restoredCurrent));
                restoredState.put("previousMeshSha256", sha256(restoredPrevious));
                restoredState.put("currentVertexCount", restored.currentMesh.entry(0).activeVertexCount());
                restoredState.put("currentTriangleCount", restored.currentMesh.entry(0).activeTriangleCount());
                restoredState.put("currentTopologyRevision", restored.currentMesh.entry(0).topologyRevision());

                var record = new LinkedHashMap<String, Object>();
                record.put("horizonTicks", horizon);
                record.put("elapsedTicks", elapsedTicks);
                record.put("continuous", continuous);
                record.put("restored", restoredState);
                record.put("coreExportEqual", true);
                record.put("currentMeshEqual", true);
                record.put("previousMeshEqual", true);
                record.put("geometryChecks", inspectGeometry(cloth.currentMesh, label));
                continuation.add(record);

                // Local epochs only: monotonic within each instance, never equal across instances.
                require(cloth.currentMesh.entry(0).topologyRevision()
                                >= cloth.previousMesh.entry(0).topologyRevision(),
                        "continuous topology revision regressed at " + label);
                require(restored.currentMesh.entry(0).topologyRevision()
                                >= restored.previousMesh.entry(0).topologyRevision(),
                        "restored topology revision regressed at " + label);
            }
            metrics.put("continuation", continuation);
            restored.stop();

            // ---- Pre-tear restore: both published buffers match the saved copy ----
            stage = "preRestore";
            VdfInstance preRestored = manager.playDefinition(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            preRestored.restore(preCheckpoint);
            double preRestoredTime = preRestored.core().effectTimeSeconds();
            String preRestoredCurrent = meshSignature(preRestored.currentMesh);
            String preRestoredPrevious = meshSignature(preRestored.previousMesh);
            require(Math.abs(preRestoredTime - preEffectTime) <= 1e-12,
                    "pre-tear restore clock mismatch: " + preRestoredTime + " vs " + preEffectTime);
            require(preRestoredCurrent.equals(preCurrentSignature),
                    "pre-tear restore currentMesh differs from the saved pre-tear copy");
            require(preRestoredPrevious.equals(prePreviousSignature),
                    "pre-tear restore previousMesh differs from the saved pre-tear copy");
            metrics.put("preTearRestore", Map.of(
                    "effectTime", preRestoredTime,
                    "vertexCount", preRestored.currentMesh.entry(0).activeVertexCount(),
                    "triangleCount", preRestored.currentMesh.entry(0).activeTriangleCount(),
                    "currentMeshMatches", true,
                    "previousMeshMatches", true,
                    "currentMeshSignatureSha256", sha256(preRestoredCurrent),
                    "previousMeshSignatureSha256", sha256(preRestoredPrevious)));
            preRestored.stop();

            // ---- Pause stability: freeze the state captured AFTER setPaused(true) ----
            stage = "pause";
            double timeBeforePause = cloth.core().effectTimeSeconds();
            long tickBeforePause = manager.tickCount();
            cloth.setPaused(true);
            require(cloth.isPaused(), "instance did not report paused");
            MeshFrameBuffer.Entry pausedEntry = cloth.currentMesh.entry(0);
            int pausedVertexCount = pausedEntry.activeVertexCount();
            int pausedTriangleCount = pausedEntry.activeTriangleCount();
            String pausedCurrent = meshSignature(cloth.currentMesh);
            String pausedPrevious = meshSignature(cloth.previousMesh);
            double pausedEffectTime = cloth.core().effectTimeSeconds();
            require(Math.abs(pausedEffectTime - timeBeforePause) <= 1e-12,
                    "setPaused advanced the effect clock");
            manager.tick(DT);
            manager.tick(DT);
            double pausedAfterTicks = cloth.core().effectTimeSeconds();
            require(Math.abs(pausedAfterTicks - pausedEffectTime) <= 1e-12,
                    "paused manager ticks advanced the effect clock");
            require(meshSignature(cloth.currentMesh).equals(pausedCurrent),
                    "paused manager ticks changed currentMesh");
            require(meshSignature(cloth.previousMesh).equals(pausedPrevious),
                    "paused manager ticks changed previousMesh");
            require(cloth.currentMesh.entry(0).activeVertexCount() == pausedVertexCount
                            && cloth.currentMesh.entry(0).activeTriangleCount() == pausedTriangleCount,
                    "paused manager ticks changed published counts");
            require(manager.tickCount() == tickBeforePause + 2, "manager did not count paused host ticks");

            cloth.setPaused(false);
            require(!cloth.isPaused(), "instance did not report resumed");
            manager.tick(DT);
            double resumedEffectTime = cloth.core().effectTimeSeconds();
            require(Math.abs(resumedEffectTime - (pausedEffectTime + DT)) <= 1e-12,
                    "one host tick after resume must advance exactly one fixed tick");
            require(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES,
                    "resumed torn cloth lost its torn topology");
            metrics.put("pause", Map.ofEntries(
                    Map.entry("timeBeforePause", timeBeforePause),
                    Map.entry("pausedEffectTime", pausedEffectTime),
                    Map.entry("afterPausedTicksEffectTime", pausedAfterTicks),
                    Map.entry("resumedEffectTime", resumedEffectTime),
                    Map.entry("pausedVertexCount", pausedVertexCount),
                    Map.entry("pausedTriangleCount", pausedTriangleCount),
                    Map.entry("pausedCurrentMeshSha256", sha256(pausedCurrent)),
                    Map.entry("pausedPreviousMeshSha256", sha256(pausedPrevious)),
                    Map.entry("pausedGeometryStable", true),
                    Map.entry("resumeAdvancedExactlyOneTick", true)));

            // ---- Restore the ORIGINAL continuous cloth AFTER all oracle comparisons ----
            // Exercises the real Runtime restore path on the instance whose render path
            // was continuously live, then renders the restored pre-tear state through the
            // same SceneRenderProbe backend/camera/FBO helper.
            stage = "restoreOriginal";
            double restoreTimeBefore = cloth.core().effectTimeSeconds();
            String tornBeforeRestore = meshSignature(cloth.currentMesh);
            cloth.restore(preCheckpoint);
            double restoredTime = cloth.core().effectTimeSeconds();
            String restoredCore = cloth.core().exportCheckpointJson();
            String restoredOriginalCurrent = meshSignature(cloth.currentMesh);
            String restoredOriginalPrevious = meshSignature(cloth.previousMesh);
            require(Math.abs(restoredTime - preEffectTime) <= 1e-12,
                    "original cloth restore clock mismatch: " + restoredTime + " vs " + preEffectTime);
            require(restoredCore.equals(preCheckpointJson),
                    "original cloth restore Core JSON differs from the saved pre-tear checkpoint");
            require(restoredOriginalCurrent.equals(preCurrentSignature),
                    "original cloth restore currentMesh differs from the saved pre-tear mesh");
            require(restoredOriginalPrevious.equals(prePreviousSignature),
                    "original cloth restore previousMesh differs from the saved pre-tear mesh");
            require(!restoredOriginalCurrent.equals(tornBeforeRestore),
                    "original cloth restore did not replace the torn mesh");
            metrics.put("restoreOriginal", Map.ofEntries(
                    Map.entry("timeBeforeRestore", restoreTimeBefore),
                    Map.entry("restoredEffectTime", restoredTime),
                    Map.entry("coreJsonMatchesCheckpoint", true),
                    Map.entry("currentMeshMatches", true),
                    Map.entry("previousMeshMatches", true),
                    Map.entry("tornMeshReplaced", true),
                    Map.entry("restoredCoreSha256", sha256(restoredCore)),
                    Map.entry("restoredCurrentMeshSha256", sha256(restoredOriginalCurrent)),
                    Map.entry("restoredPreviousMeshSha256", sha256(restoredOriginalPrevious)),
                    Map.entry("preCheckpointCoreSha256", sha256(preCheckpointJson))));
            captures.put("tear_restored_pre", capture(cloth, "tear_restored_pre.png", preEffectTime, 1f));

            // ---- Self-loop phase re-entry on the SAME renderer (same visit guard) ----
            stage = "phase";
            var phaseDefinition = dev.archetype.vfx.core.VdfLoader.load(SELF_LOOP_CLOTH);
            VdfRuntimeManager phaseManager = new VdfRuntimeManager(8, 256);
            VdfInstance cycled = phaseManager.playDefinition(phaseDefinition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            DynamicMeshRenderer phaseRenderer = new DynamicMeshRenderer();
            // Old visit: one 0.13s tick leaves a deformed published pose and one publish
            // revision; render it into the shared cache at fraction 1 first.
            cycled.tick(0.13);
            long oldVisit = cycled.core().phaseVisit();
            MeshFrameBuffer.Entry oldCurrentEntry = cycled.currentMesh.entry(0);
            float[] oldPositions = copyAllPositions(oldCurrentEntry);
            long oldTopologyRevision = oldCurrentEntry.topologyRevision();
            int oldVertices = oldCurrentEntry.activeVertexCount();
            int oldTriangles = oldCurrentEntry.activeTriangleCount();
            double oldTime = cycled.core().effectTimeSeconds();
            require(oldVisit == 0L, "self-loop old visit must be visit 0, got " + oldVisit);
            String phaseBeforeSignature = meshSignature(cycled.currentMesh);
            captures.put("phase_before", capture(cycled, "phase_before.png", oldTime, 1f));
            // Prime the SAME renderer with the old visit so its cache holds that pose.
            RecordingConsumer primed = new RecordingConsumer();
            phaseRenderer.renderComponent(primed, cycled, 0, 1f, Vec3.ZERO, new Matrix4f().identity(), false);
            require(primed.vertexCount() == oldTriangles * 3,
                    "primed old-visit frame must submit 3 vertices per live triangle");
            long primedPhaseVisit = oldCurrentEntry.phaseVisit();

            // 0.13 -> 0.22 crosses the authored self-transition at 0.2 and advances the
            // fresh body by one fixed mesh step inside the same Runtime tick.
            cycled.tick(0.09);
            long newVisit = cycled.core().phaseVisit();
            MeshFrameBuffer.Entry transitionPrevious = cycled.previousMesh.entry(0);
            MeshFrameBuffer.Entry transitionCurrent = cycled.currentMesh.entry(0);
            int transitionVertices = transitionCurrent.activeVertexCount();
            int transitionTriangles = transitionCurrent.activeTriangleCount();
            long transitionTopologyRevision = transitionCurrent.topologyRevision();
            require(newVisit == 1L, "self-transition on -> on must advance the visit, got " + newVisit);
            require(transitionCurrent.phaseVisit() == newVisit,
                    "published mesh must follow the new effect visit");
            require(transitionPrevious.phaseVisit() == oldVisit,
                    "previous frame must still belong to the old visit");
            require(transitionPrevious.activeVertexCount() == transitionVertices
                            && transitionPrevious.activeTriangleCount() == transitionTriangles,
                    "cross-visit precondition: repeated vertex/triangle counts");
            require(transitionPrevious.topologyRevision() == transitionTopologyRevision,
                    "cross-visit precondition: numerically repeated topology revision");
            double poseDelta = maxVertexDelta(copyAllPositions(transitionPrevious),
                    copyAllPositions(transitionCurrent), transitionVertices);
            require(poseDelta > 1e-3,
                    "cross-visit precondition: old and current poses must differ, max delta " + poseDelta);

            // Same renderer/camera/instance/time: fraction 0 and 1 at the transition.
            float[] currentTransitionPositions = copyAllPositions(transitionCurrent);
            int[] currentTransitionIndices = copyIndices(transitionCurrent);
            Map<String, Object> phaseFractions = new LinkedHashMap<>();
            for (float fraction : new float[]{0f, 0.5f, 1f}) {
                phaseFractions.put(Float.toString(fraction),
                        exactCurrentSubmission(phaseRenderer, cycled, fraction,
                                currentTransitionPositions, currentTransitionIndices,
                                transitionTriangles, "phase transition"));
            }
            double transitionTime = cycled.core().effectTimeSeconds();
            var transitionCaptures = new LinkedHashMap<String, Object>();
            transitionCaptures.put("phase_transition_0",
                    capture(cycled, "phase_transition_0.png", transitionTime, 0f));
            transitionCaptures.put("phase_transition_1",
                    capture(cycled, "phase_transition_1.png", transitionTime, 1f));
            transitionCaptures.forEach(captures::put);
            metrics.put("phaseVisit", Map.ofEntries(
                    Map.entry("oldVisit", oldVisit),
                    Map.entry("newVisit", newVisit),
                    Map.entry("primedVisit", primedPhaseVisit),
                    Map.entry("previousPublishedVisit", transitionPrevious.phaseVisit()),
                    Map.entry("currentPublishedVisit", transitionCurrent.phaseVisit()),
                    Map.entry("vertexCount", transitionVertices),
                    Map.entry("triangleCount", transitionTriangles),
                    Map.entry("previousTopologyRevision", transitionPrevious.topologyRevision()),
                    Map.entry("currentTopologyRevision", transitionTopologyRevision),
                    Map.entry("oldTime", oldTime),
                    Map.entry("transitionTime", transitionTime),
                    Map.entry("oldPoseSha256", sha256(floatsToBits(oldPositions))),
                    Map.entry("currentPoseSha256", sha256(floatsToBits(currentTransitionPositions))),
                    Map.entry("poseDelta", poseDelta),
                    Map.entry("poseDiffers", true),
                    Map.entry("phaseBeforeCurrentMeshSha256", sha256(phaseBeforeSignature)),
                    Map.entry("transitionCurrentMeshSha256", sha256(meshSignature(cycled.currentMesh))),
                    Map.entry("fractions", phaseFractions)));
            phaseManager.stopAll();
            cycled.stop();

            // ---- Control asset with tearing disabled, loaded from the classpath ----
            stage = "control";
            String controlJson;
            try (InputStream in = MeshTearRenderProbe.class.getResourceAsStream(ASSET_PATH)) {
                if (in == null) throw new IllegalStateException("Missing classpath fixture " + ASSET_PATH);
                controlJson = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!controlJson.contains("\"tear_strain\": 1.5")) {
                throw new IllegalStateException("Fixture no longer contains the expected authored tear strain");
            }
            controlJson = controlJson.replace("\"tear_strain\": 1.5", "\"tear_strain\": 0");
            var controlDef = dev.archetype.vfx.core.VdfLoader.load(controlJson);
            var control = new VdfInstance(controlDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            long controlRevisionBefore = control.currentMesh.entry(0).topologyRevision();
            for (int t = 0; t < MAX_TEAR_TICKS; t++) control.tick(DT);
            int controlVertices = control.currentMesh.entry(0).activeVertexCount();
            int controlTriangles = control.currentMesh.entry(0).activeTriangleCount();
            long controlRevisionAfter = control.currentMesh.entry(0).topologyRevision();
            require(controlVertices == PRE_VERTICES,
                    "Control (tear disabled) tore: " + controlVertices + " vertices");
            require(controlTriangles == PRE_TRIANGLES,
                    "Control (tear disabled) changed triangles: " + controlTriangles);
            require(controlRevisionAfter == controlRevisionBefore,
                    "Control (tear disabled) changed topology revision");
            metrics.put("control", Map.of(
                    "tearStrain", 0.0,
                    "vertexCount", controlVertices,
                    "triangleCount", controlTriangles,
                    "topologyRevisionBefore", controlRevisionBefore,
                    "topologyRevisionAfter", controlRevisionAfter,
                    "tearDisabled", true,
                    "geometryChecks", inspectGeometry(control.currentMesh, "control")));

            // ---- NEGATIVE: schema-9 (old law) checkpoint is rejected by Core only ----
            stage = "legacyRejection";
            var legacy = JsonParser.parseString(postCheckpointJson).getAsJsonObject();
            legacy.addProperty("schemaVersion", 9);
            legacy.remove("executionRevision");
            var rejectTarget = new VdfInstance(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
            String beforeReject = rejectTarget.core().exportCheckpointJson();
            String rejectionCode = null;
            try {
                rejectTarget.core().restoreCheckpointJson(legacy.toString());
                throw new IllegalStateException("Schema-9 checkpoint was accepted (old execution law)");
            } catch (CoreException expected) {
                rejectionCode = expected.code();
                if (!"CORE_CHECKPOINT_REVISION".equals(rejectionCode)) {
                    throw new IllegalStateException("Wrong rejection code: " + rejectionCode);
                }
            }
            String afterReject = rejectTarget.core().exportCheckpointJson();
            require(beforeReject.equals(afterReject), "Rejected checkpoint mutated instance state");
            metrics.put("legacyRejection", Map.of(
                    "rejected", true,
                    "code", rejectionCode,
                    "statePreserved", true,
                    "scope", "core-serialized-checkpoint-only"));

            // ---- Stop/drain: bounded, no residual slots or runtime failures ----
            stage = "stopDrain";
            cloth.stop();
            control.stop();
            int drainTicks = 0;
            while (manager.activeCount() > 0 && drainTicks < MAX_DRAIN_TICKS) {
                manager.tick(DT);
                drainTicks++;
            }
            require(drainTicks < MAX_DRAIN_TICKS, "manager drain exceeded the bounded tick budget");
            require(manager.activeCount() == 0, "Manager retained slots after drain");
            require(manager.failureCount() == 0, "Runtime reported playback failures: " + manager.lastFailure());
            require(cloth.isFinished(), "stopped instance must report finished");
            metrics.put("stopDrain", Map.of(
                    "drainTicks", drainTicks,
                    "managerActiveCountAfterDrain", manager.activeCount(),
                    "managerFailureCount", manager.failureCount(),
                    "clothFinished", cloth.isFinished()));

            report.put("success", true);
            Files.writeString(OUT.resolve("result.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[MeshTearRenderProbe] PASS: authored tear severed via physics; "
                    + "unrestored continuation, restore, pause and control evidence recorded");

        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failureStage", stage);
            report.put("failure", failure.toString());
            try {
                Files.createDirectories(OUT);
                Files.writeString(OUT.resolve("result.json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(report));
            } catch (Exception ignored) {}
            failure.printStackTrace();
        } finally {
            ComputeRegistry.register(originalBackend);
            profiler.setEnabled(originalProfiling);
            mc.options.pauseOnLostFocus = previousPauseOnLostFocus;
            mc.execute(mc::stop);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    /**
     * Immutable, unambiguous rendering of the published primitives: buffer time,
     * per-entry identity/time/counts/bounds/flags, all eight vertex floats as raw
     * bits, and every index. Local pose/topology epochs are deliberately excluded
     * so this string can be compared across two independent instances.
     */
    private static String meshSignature(MeshFrameBuffer buffer) {
        StringBuilder out = new StringBuilder(512);
        out.append("mesh{count=").append(buffer.count())
                .append(";effectTimeBits=").append(Long.toHexString(Double.doubleToRawLongBits(buffer.effectTime)));
        for (int c = 0; c < buffer.count(); c++) {
            MeshFrameBuffer.Entry entry = buffer.entry(c);
            String componentId = entry.componentId();
            int vertices = entry.activeVertexCount();
            int triangles = entry.activeTriangleCount();
            out.append(";entry{componentLen=").append(componentId.length())
                    .append(";component=").append(componentId)
                    .append(";phaseVisit=").append(entry.phaseVisit())
                    .append(";poseTimeBits=").append(Long.toHexString(Double.doubleToRawLongBits(entry.poseTime())))
                    .append(";vertices=").append(vertices)
                    .append(";triangles=").append(triangles)
                    .append(";boundsBits=")
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.minX()))).append(',')
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.minY()))).append(',')
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.minZ()))).append(',')
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.maxX()))).append(',')
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.maxY()))).append(',')
                    .append(Long.toHexString(Double.doubleToRawLongBits(entry.maxZ())))
                    .append(";doubleSided=").append(entry.doubleSided())
                    .append(";cull=").append(entry.cull())
                    .append(";floats=");
            for (int i = 0; i < vertices * MeshFrameBuffer.FLOATS_PER_VERTEX; i++) {
                out.append(Integer.toHexString(Float.floatToRawIntBits(entry.getVertexFloat(i)))).append(',');
            }
            out.append(";indices=");
            for (int i = 0; i < triangles * 3; i++) {
                out.append(entry.getIndex(i)).append(',');
            }
            out.append('}');
        }
        return out.append('}').toString();
    }

    private static Map<String, Object> meshEvidence(double effectTime, String current, String previous) {
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("effectTime", effectTime);
        evidence.put("currentMeshSha256", sha256(current));
        evidence.put("previousMeshSha256", sha256(previous));
        return evidence;
    }

    /**
     * Validates the actual published geometry: in-range indices, finite bounds,
     * finite float positions and per-axis containment in the float cast of the
     * same double bounds. The vertex stream is a cast of those same doubles, so
     * monotonic float casting makes the unpadded comparison exact.
     */
    private static Map<String, Object> inspectGeometry(MeshFrameBuffer buffer, String label) {
        MeshFrameBuffer.Entry entry = buffer.entry(0);
        int vertices = entry.activeVertexCount();
        int triangles = entry.activeTriangleCount();
        double minX = entry.minX(), minY = entry.minY(), minZ = entry.minZ();
        double maxX = entry.maxX(), maxY = entry.maxY(), maxZ = entry.maxZ();
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            throw new IllegalStateException(label + ": non-finite bounds");
        }
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalStateException(label + ": inverted bounds");
        }
        for (int i = 0; i < triangles * 3; i++) {
            int index = entry.getIndex(i);
            if (index < 0 || index >= vertices) {
                throw new IllegalStateException(label + ": index " + index + " at " + i
                        + " outside [0," + vertices + ")");
            }
        }
        float lowX = (float) minX, lowY = (float) minY, lowZ = (float) minZ;
        float highX = (float) maxX, highY = (float) maxY, highZ = (float) maxZ;
        for (int v = 0; v < vertices; v++) {
            int base = v * MeshFrameBuffer.FLOATS_PER_VERTEX;
            for (int c = 0; c < MeshFrameBuffer.FLOATS_PER_VERTEX; c++) {
                if (!Float.isFinite(entry.getVertexFloat(base + c))) {
                    throw new IllegalStateException(label + ": non-finite vertex float " + c + " at " + v);
                }
            }
            float x = entry.getVertexFloat(base);
            float y = entry.getVertexFloat(base + 1);
            float z = entry.getVertexFloat(base + 2);
            if (x < lowX || x > highX || y < lowY || y > highY || z < lowZ || z > highZ) {
                throw new IllegalStateException(label + ": vertex " + v + " outside float bounds: "
                        + x + "," + y + "," + z + " not in [" + lowX + "," + highX + "]x["
                        + lowY + "," + highY + "]x[" + lowZ + "," + highZ + "]");
            }
        }
        var checks = new LinkedHashMap<String, Object>();
        checks.put("vertices", vertices);
        checks.put("triangles", triangles);
        checks.put("triangleCountPositive", triangles > 0);
        checks.put("indicesValid", true);
        checks.put("boundsFinite", true);
        checks.put("allVertexFloatsFinite", true);
        checks.put("positionsContained", true);
        checks.put("minX", minX);
        checks.put("minY", minY);
        checks.put("minZ", minZ);
        checks.put("maxX", maxX);
        checks.put("maxY", maxY);
        checks.put("maxZ", maxZ);
        checks.put("floatMinX", lowX);
        checks.put("floatMinY", lowY);
        checks.put("floatMinZ", lowZ);
        checks.put("floatMaxX", highX);
        checks.put("floatMaxY", highY);
        checks.put("floatMaxZ", highZ);
        return checks;
    }

    /**
     * Oracle for actual triangle submission. It does not re-implement the renderer's
     * interpolation or world transform: for this fixture (placement at the origin)
     * the asserted conditions are that placement is ZERO and that either the
     * fraction is 1, or previous/current geometry is identical, or the topology
     * transition selects the current mesh. Under those conditions the expected
     * submission is exactly the CURRENT published positions expanded through the
     * CURRENT indices, compared bit-for-bit with the consumer's actual input.
     */
    private static Map<String, Object> verifySubmission(VdfInstance effect, String label, float fraction) {
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, effect, 0, fraction, Vec3.ZERO, new Matrix4f().identity(), false);
        MeshFrameBuffer.Entry current = effect.currentMesh.entry(0);
        MeshFrameBuffer.Entry previous = effect.previousMesh.find(current.componentId());

        Vec3 placement = effect.placementPosition(fraction);
        require(placement.x == 0.0 && placement.y == 0.0 && placement.z == 0.0,
                label + ": fixture placement must be ZERO, got " + placement);

        boolean sameGeometry = previous != null
                && previous.activeVertexCount() == current.activeVertexCount()
                && previous.topologyRevision() == current.topologyRevision();
        boolean topologySelectsCurrent = previous != null
                && previous.activeVertexCount() != current.activeVertexCount();
        require(fraction == 1.0f || sameGeometry || topologySelectsCurrent,
                label + ": interpolated submission needs identical geometry or a topology transition");

        int triangles = current.activeTriangleCount();
        float[] expected = new float[triangles * 3 * 3];
        int out = 0;
        for (int t = 0; t < triangles; t++) {
            for (int corner = 0; corner < 3; corner++) {
                int index = current.getIndex(t * 3 + corner);
                int base = index * MeshFrameBuffer.FLOATS_PER_VERTEX;
                expected[out++] = current.getVertexFloat(base);
                expected[out++] = current.getVertexFloat(base + 1);
                expected[out++] = current.getVertexFloat(base + 2);
            }
        }
        float[] actual = consumer.positions();
        int expectedVertices = triangles * 3;
        if (consumer.vertexCount() != expectedVertices) {
            throw new IllegalStateException(label + ": submitted " + consumer.vertexCount()
                    + " vertices, expected " + expectedVertices + " from indices");
        }
        require(actual.length == expected.length, label + ": submitted position stream length mismatch");
        for (int i = 0; i < expected.length; i++) {
            if (Float.floatToRawIntBits(actual[i]) != Float.floatToRawIntBits(expected[i])) {
                throw new IllegalStateException(label + ": submitted vertex float " + i
                        + " differs from index-expanded current geometry: " + actual[i] + " vs " + expected[i]);
            }
            if (!Float.isFinite(actual[i])) {
                throw new IllegalStateException(label + ": submitted non-finite vertex float at " + i);
            }
        }
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("label", label);
        evidence.put("fraction", fraction);
        evidence.put("placementZero", true);
        evidence.put("currentGeometrySelected", true);
        evidence.put("sameGeometryPair", sameGeometry);
        evidence.put("topologySelectsCurrent", topologySelectsCurrent);
        evidence.put("vertexCount", consumer.vertexCount());
        evidence.put("expectedVertices", expectedVertices);
        evidence.put("triangleIndexExpanded", true);
        evidence.put("rawBitsMatch", true);
        evidence.put("allFinite", true);
        evidence.put("submittedPositionsSha256", sha256(floatsToBits(actual)));
        return evidence;
    }

    private static String floatsToBits(float[] values) {
        StringBuilder out = new StringBuilder(values.length * 9);
        for (float value : values) out.append(Integer.toHexString(Float.floatToRawIntBits(value))).append(',');
        return out.toString();
    }

    // ------------------------------------------------------------ wire evidence

    /**
     * Wire capture through the SAME SceneRenderProbe vanilla backend used by the fill
     * captures. The WIREFRAME global mode is set by the caller and restored in its
     * finally block. The decoded image is evidence that the vanilla DEBUG_LINES path
     * rendered; it is not an oracle for which edges were submitted.
     */
    private static Map<String, Object> wireCapture(VdfInstance effect, String filename,
                                                   double expectedEffectTime, float fraction) throws Exception {
        int visiblePixels = SceneRenderProbe.render(effect, filename, EYE, TARGET, fraction, OUT);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        double effectTime = effect.core().effectTimeSeconds();
        require(Math.abs(effectTime - expectedEffectTime) <= 1e-12,
                filename + " rendered at unexpected effect time " + effectTime);
        require(visiblePixels > 0, filename + " captured no visible wire pixels");
        require(!frame.failed(), filename + " wire render frame failed");
        MeshFrameBuffer.Entry current = effect.currentMesh.entry(0);
        int triangles = current.activeTriangleCount();
        require(current.activeVertexCount() > 0 && triangles > 0, filename + ": no live mesh");
        return Map.of(
                "mode", "wireframe",
                "effectTime", effectTime,
                "fraction", fraction,
                "visiblePixels", visiblePixels,
                "liveTriangles", triangles,
                "expectedSubmittedVertices", triangles * 6,
                "submittedVertices", frame.vertices(),
                "profilerFrameFailed", frame.failed(),
                "pngSha256", fileSha256(OUT.resolve(filename)));
    }

    /**
     * Exact ordered wire oracle. It does not re-implement interpolation: for this
     * fixture (placement ZERO, camera ZERO, identity view, fraction 1) the expected
     * stream is each live triangle's three ordered edges (a,b),(b,c),(c,a) built from
     * immutable copies of the published vertices and indices.
     */
    private static Map<String, Object> exactWireSubmission(VdfInstance effect, String label, float fraction) {
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, effect, 0, fraction, Vec3.ZERO, new Matrix4f().identity(), true);
        MeshFrameBuffer.Entry current = effect.currentMesh.entry(0);
        int triangles = current.activeTriangleCount();
        int vertices = current.activeVertexCount();
        int[] indices = copyIndices(current);
        float[] positions = copyAllPositions(current);
        Vec3 placement = effect.placementPosition(fraction);
        require(placement.x == 0.0 && placement.y == 0.0 && placement.z == 0.0,
                label + ": fixture placement must be ZERO, got " + placement);
        require(consumer.vertexCount() == triangles * 6,
                label + ": wire submitted " + consumer.vertexCount() + " vertices, expected "
                        + triangles * 6 + " (6 per live triangle)");
        float[] actual = consumer.positions();
        float[] expected = new float[triangles * 6 * 3];
        int out = 0;
        for (int t = 0; t < triangles; t++) {
            int i0 = indices[t * 3], i1 = indices[t * 3 + 1], i2 = indices[t * 3 + 2];
            out = appendVertex(expected, out, positions, i0);
            out = appendVertex(expected, out, positions, i1);
            out = appendVertex(expected, out, positions, i1);
            out = appendVertex(expected, out, positions, i2);
            out = appendVertex(expected, out, positions, i2);
            out = appendVertex(expected, out, positions, i0);
        }
        require(out == expected.length, label + ": ordered wire oracle length mismatch");
        for (int i = 0; i < expected.length; i++) {
            if (Float.floatToRawIntBits(actual[i]) != Float.floatToRawIntBits(expected[i])) {
                throw new IllegalStateException(label + ": wire vertex float " + i
                        + " differs from ordered published edge endpoints: " + actual[i]
                        + " vs " + expected[i]);
            }
            require(Float.isFinite(actual[i]), label + ": non-finite wire vertex " + i);
        }
        return Map.ofEntries(
                Map.entry("label", label),
                Map.entry("fraction", fraction),
                Map.entry("placementZero", true),
                Map.entry("vertexCount", consumer.vertexCount()),
                Map.entry("expectedVertices", triangles * 6),
                Map.entry("liveTriangles", triangles),
                Map.entry("matchesPublishedEdges", true),
                Map.entry("allFinite", true),
                Map.entry("actualWirePositionsSha256", sha256(floatsToBits(actual))),
                Map.entry("expectedWirePositionsSha256", sha256(floatsToBits(expected))),
                Map.entry("publishedVertices", vertices));
    }

    private static int appendVertex(float[] out, int at, float[] positions, int index) {
        out[at] = positions[index * 3];
        out[at + 1] = positions[index * 3 + 1];
        out[at + 2] = positions[index * 3 + 2];
        return at + 3;
    }

    // ------------------------------------------------------------- pin / edges

    /**
     * Authored TOP_EDGE pins: the declared grid row y==0. The authored grid places row 0
     * at local y = 0 with x = -width/2 + i*(width/(w-1)); direction (0,0,1) keeps local
     * coordinates as published. Only the ORIGINAL activation identities are proven
     * fixed; tear-duplicated vertices are not claimed as pins.
     */
    private static int[] resolveTopEdgePins(dev.archetype.vfx.core.Model.Definition definition,
                                            MeshFrameBuffer.Entry activation) {
        var geometry = definition.geometries().get("cloth_geom");
        require(geometry != null, "authored tear fixture cloth geometry is missing");
        require(geometry.spec() instanceof dev.archetype.vfx.core.Model.ClothGeometry,
                "authored tear fixture must be a cloth");
        dev.archetype.vfx.core.ClothSpec spec =
                ((dev.archetype.vfx.core.Model.ClothGeometry) geometry.spec()).cloth();
        require(spec.pinning() == dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE,
                "authored pin declaration must be TOP_EDGE");
        int vertices = activation.activeVertexCount();
        int[] pinned = new int[spec.gridWidth()];
        boolean[] seen = new boolean[vertices];
        for (int x = 0; x < spec.gridWidth(); x++) {
            float px = (float) (-spec.width() * 0.5 + x * (spec.width() / (spec.gridWidth() - 1)));
            int match = -1;
            for (int v = 0; v < vertices; v++) {
                int base = v * MeshFrameBuffer.FLOATS_PER_VERTEX;
                if (Float.floatToRawIntBits(activation.getVertexFloat(base)) == Float.floatToRawIntBits(px)
                        && Float.floatToRawIntBits(activation.getVertexFloat(base + 1)) == Float.floatToRawIntBits(0.0f)
                        && Float.floatToRawIntBits(activation.getVertexFloat(base + 2)) == Float.floatToRawIntBits(0.0f)) {
                    require(match == -1, "authored TOP_EDGE declaration must map to exactly one identity");
                    match = v;
                }
            }
            require(match >= 0, "authored TOP_EDGE vertex " + x + " is missing from the activation mesh");
            require(!seen[match], "authored TOP_EDGE identities must be distinct");
            seen[match] = true;
            pinned[x] = match;
        }
        return pinned;
    }

    private static float[] copyAllPositions(MeshFrameBuffer.Entry entry) {
        int vertices = entry.activeVertexCount();
        float[] out = new float[vertices * 3];
        for (int v = 0; v < vertices; v++) {
            int base = v * MeshFrameBuffer.FLOATS_PER_VERTEX;
            out[v * 3] = entry.getVertexFloat(base);
            out[v * 3 + 1] = entry.getVertexFloat(base + 1);
            out[v * 3 + 2] = entry.getVertexFloat(base + 2);
        }
        return out;
    }

    private static int[] copyIndices(MeshFrameBuffer.Entry entry) {
        int[] out = new int[entry.activeTriangleCount() * 3];
        for (int i = 0; i < out.length; i++) out[i] = entry.getIndex(i);
        return out;
    }

    private static float[] copyPositions(MeshFrameBuffer.Entry entry, int[] indices) {
        float[] out = new float[indices.length * 3];
        for (int i = 0; i < indices.length; i++) {
            int base = indices[i] * MeshFrameBuffer.FLOATS_PER_VERTEX;
            out[i * 3] = entry.getVertexFloat(base);
            out[i * 3 + 1] = entry.getVertexFloat(base + 1);
            out[i * 3 + 2] = entry.getVertexFloat(base + 2);
        }
        return out;
    }

    private static float pinnedStartOf(float[] positions, int vertex, int axis) {
        return positions[vertex * 3 + axis];
    }

    private static String pinnedBits(MeshFrameBuffer.Entry entry, int[] indices) {
        return floatsToBits(copyPositions(entry, indices));
    }

    private static List<Float> positionsOf(MeshFrameBuffer.Entry entry, int[] indices) {
        float[] values = copyPositions(entry, indices);
        var out = new ArrayList<Float>(values.length);
        for (float value : values) out.add(value);
        return out;
    }

    private static int singleUseEdgeCount(int[] indices, int triangles) {
        Map<Long, Integer> counts = new LinkedHashMap<>();
        for (int t = 0; t < triangles; t++) {
            for (int e = 0; e < 3; e++) {
                int a = indices[t * 3 + e];
                int b = indices[t * 3 + (e + 1) % 3];
                long key = ((long) Math.min(a, b) << 32) | (Math.max(a, b) & 0xffffffffL);
                counts.merge(key, 1, Integer::sum);
            }
        }
        int single = 0;
        for (int count : counts.values()) if (count == 1) single++;
        return single;
    }

    private static double maxVertexDelta(float[] a, float[] b, int vertices) {
        require(a.length == b.length, "vertex-count precondition for pose delta");
        double max = 0.0;
        for (int v = 0; v < vertices; v++) {
            double dx = a[v * 3] - b[v * 3];
            double dy = a[v * 3 + 1] - b[v * 3 + 1];
            double dz = a[v * 3 + 2] - b[v * 3 + 2];
            max = Math.max(max, Math.hypot(Math.hypot(dx, dy), dz));
        }
        return max;
    }

    /**
     * Cross-visit oracle: after a phase re-entry the renderer must submit the CURRENT
     * visit's indexed corners bit-exactly at every fraction, never a blend with the
     * old visit it still has cached. Expected values come from immutable copies of the
     * published current vertices/indices; no interpolation algorithm is re-implemented.
     */
    private static Map<String, Object> exactCurrentSubmission(DynamicMeshRenderer renderer, VdfInstance effect,
                                                              float fraction, float[] currentPositions,
                                                              int[] currentIndices, int triangles,
                                                              String label) {
        RecordingConsumer consumer = new RecordingConsumer();
        renderer.renderComponent(consumer, effect, 0, fraction, Vec3.ZERO, new Matrix4f().identity(), false);
        float[] actual = consumer.positions();
        require(consumer.vertexCount() == triangles * 3,
                label + " fraction " + fraction + ": submitted " + consumer.vertexCount()
                        + " vertices, expected " + triangles * 3);
        float[] expected = new float[triangles * 3 * 3];
        int out = 0;
        for (int i = 0; i < triangles * 3; i++) {
            int index = currentIndices[i];
            expected[out++] = currentPositions[index * 3];
            expected[out++] = currentPositions[index * 3 + 1];
            expected[out++] = currentPositions[index * 3 + 2];
        }
        for (int i = 0; i < expected.length; i++) {
            if (Float.floatToRawIntBits(actual[i]) != Float.floatToRawIntBits(expected[i])) {
                throw new IllegalStateException(label + " fraction " + fraction + ": submitted vertex float "
                        + i + " differs from the current visit's indexed corner: " + actual[i]
                        + " vs " + expected[i]);
            }
            require(Float.isFinite(actual[i]), label + ": non-finite vertex at fraction " + fraction);
        }
        return Map.of(
                "fraction", fraction,
                "vertexCount", consumer.vertexCount(),
                "expectedVertices", triangles * 3,
                "matchesCurrentVisit", true,
                "allFinite", true,
                "actualPositionsSha256", sha256(floatsToBits(actual)),
                "expectedPositionsSha256", sha256(floatsToBits(expected)));
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename,
                                               double expectedEffectTime, float fraction) throws Exception {
        int visiblePixels = SceneRenderProbe.render(effect, filename, EYE, TARGET, fraction, OUT);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        double effectTime = effect.core().effectTimeSeconds();
        require(Math.abs(effectTime - expectedEffectTime) <= 1e-12,
                filename + " rendered at unexpected effect time " + effectTime
                        + " (expected " + expectedEffectTime + ")");
        require(visiblePixels > 0, filename + " captured no visible pixels");
        require(frame.vertices() > 0, filename + " submitted no vertices");
        require(!frame.failed(), filename + " render frame failed");
        var result = new LinkedHashMap<String, Object>();
        result.put("effectTime", effectTime);
        result.put("fraction", fraction);
        result.put("visiblePixels", visiblePixels);
        result.put("submittedVertices", frame.vertices());
        result.put("profilerFrameFailed", frame.failed());
        result.put("pngSha256", fileSha256(OUT.resolve(filename)));
        return result;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    private static String fileSha256(Path path) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
        } catch (Exception error) {
            throw new IllegalStateException("Cannot hash capture " + path, error);
        }
    }

    /** Records the submitted presentation positions; no GL context is used. */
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
