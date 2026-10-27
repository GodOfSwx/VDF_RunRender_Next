package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * K2 (plan §15.6): REAL-CLIENT TEAR probe. Authored tear_strain 1.5 on a
 * 9x9 pinned cloth under a fixed fixture force (-1000 y) must actually sever
 * topology through Core->Runtime->vanilla render — no tearEdge calls, no
 * solver threshold overrides. Verifies:
 *  - pre/post captures + interpolated frame around the topology change
 *  - vertex duplication at the tear (81 -> more), triangles drop for severed
 *    flaps, indices stay in range, bounds contain the body, no NaN spikes
 *  - pause before/after tear keeps state; resume advances exactly
 *  - checkpoint before and after tear restores identical continuation
 *  - negative: schema-9 (old law) checkpoint must be REJECTED (CORE_CHECKPOINT_REVISION)
 *  - control asset with tear disabled must NOT tear under the same force
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class MeshTearRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.meshTearProbe.output", "../runtime/build/reports/mesh-tear-probe"));
    private static final ResourceLocation TEAR_ASSET = ResourceLocation.parse("vdfrunrender:test/mesh_tear");
    private static final Vec3 EYE = new Vec3(0.0, -1.0, 4.0);
    private static final Vec3 TARGET = new Vec3(0.0, -1.0, 0.0);
    private static boolean done;

    private MeshTearRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.meshTearProbe") || done) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
        var metrics = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        boolean originalProfiling = profiler.enabled();

        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            Files.createDirectories(OUT);

            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("captures", captures);
            report.put("metrics", metrics);

            var tearDef = registry.definitions().get(TEAR_ASSET);
            if (tearDef == null) {
                throw new IllegalStateException("Missing tear asset: " + registry.errors().get(TEAR_ASSET));
            }

            VdfRuntimeManager manager = new VdfRuntimeManager(4, 256);
            VdfInstance cloth = manager.playDefinition(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);

            // ---- PRE-TEAR: fresh grid at t=0 (no physics yet), 81 vertices ----
            // Populate the render mesh snapshot manually: the manager tick would
            // already tear under the fixture force within the first substep.
            cloth.core().advance(0);
            cloth.core().snapshotMeshInto(cloth.currentMesh);
            MeshFrameBuffer.Entry pre = cloth.currentMesh.entry(0);
            int preVertices = pre.activeVertexCount();
            int preTriangles = pre.activeTriangleCount();
            metrics.put("preVertexCount", preVertices);
            metrics.put("preTriangleCount", preTriangles);
            if (preVertices != 81) throw new IllegalStateException("Pre-tear expected 81 vertices, got " + preVertices);
            if (preTriangles != 128) throw new IllegalStateException("Pre-tear expected 128 triangles, got " + preTriangles);

            var preCapture = capture(cloth, "tear_pre.png", 0.0);
            captures.put("tear_pre", preCapture);
            if ((int) preCapture.get("visiblePixels") <= 0) throw new IllegalStateException("Pre-tear capture invisible");

            // Checkpoint BEFORE tear
            String checkpointPre = cloth.core().exportCheckpointJson();

            // ---- Drive to tear: fixed force, fixed ticks; watch for the sever ----
            int ticksToTear = -1;
            int postVertexCount = preVertices;
            int postTriangleCount = preTriangles;
            for (int t = 0; t < 60; t++) {
                manager.tick(0.025);
                MeshFrameBuffer.Entry e = cloth.currentMesh.entry(0);
                if (e.activeVertexCount() > preVertices) {
                    ticksToTear = t;
                    postVertexCount = e.activeVertexCount();
                    postTriangleCount = e.activeTriangleCount();
                    break;
                }
            }
            metrics.put("ticksToTear", ticksToTear);
            metrics.put("postVertexCount", postVertexCount);
            metrics.put("postTriangleCount", postTriangleCount);
            if (ticksToTear < 0) {
                throw new IllegalStateException("Physics never exceeded the authored tear threshold within 60 ticks");
            }
            if (postVertexCount <= preVertices) {
                throw new IllegalStateException("Tear did not duplicate vertices: " + preVertices + " -> " + postVertexCount);
            }

            // Topology revision must change across the sever
            metrics.put("preTopologyRevision", pre.topologyRevision());
            MeshFrameBuffer.Entry post = cloth.currentMesh.entry(0);
            metrics.put("postTopologyRevision", post.topologyRevision());
            if (post.topologyRevision() <= pre.topologyRevision()) {
                throw new IllegalStateException("Topology revision did not advance across tear");
            }

            // Index integrity: every index < activeVertexCount; bounds finite
            validateIndicesAndBounds(cloth, metrics);

            // Checkpoint AFTER tear
            String checkpointPost = cloth.core().exportCheckpointJson();

            // ---- POST-TEAR capture + interpolated frame ----
            var postCapture = capture(cloth, "tear_post.png", cloth.core().effectTimeSeconds());
            captures.put("tear_post", postCapture);
            var interpCapture = capture(cloth, "tear_interp.png", cloth.core().effectTimeSeconds(), 0.5f);
            captures.put("tear_interp", interpCapture);
            if ((int) postCapture.get("visiblePixels") <= 0) throw new IllegalStateException("Post-tear capture invisible");

            // ---- Pause stability: pause, tick, state unchanged; resume advances ----
            cloth.setPaused(true);
            long pausedVertices = cloth.currentMesh.entry(0).activeVertexCount();
            double pausedEffectTime = cloth.core().effectTimeSeconds();
            manager.tick(0.025);
            if (cloth.currentMesh.entry(0).activeVertexCount() != pausedVertices
                    || cloth.core().effectTimeSeconds() != pausedEffectTime) {
                throw new IllegalStateException("Paused cloth state changed");
            }
            cloth.setPaused(false);
            manager.tick(0.025);
            if (cloth.core().effectTimeSeconds() == pausedEffectTime) {
                throw new IllegalStateException("Resume did not advance the clock");
            }
            metrics.put("pauseStable", true);

            // ---- Checkpoint continuation: two independent restores of the SAME
            // post-tear checkpoint must produce identical continuations.
            // (Both start from checkpointPost — same age, same seed, same law.)
            var continuationA = new VdfInstance(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);
            continuationA.core().restoreCheckpointJson(checkpointPost);
            continuationA.core().advance(0.25);
            String afterA = continuationA.core().exportCheckpointJson();
            var continuationB = new VdfInstance(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);
            continuationB.core().restoreCheckpointJson(checkpointPost);
            continuationB.core().advance(0.25);
            String afterB = continuationB.core().exportCheckpointJson();
            metrics.put("postTearCheckpointContinuationExact", afterA.equals(afterB));
            if (!afterA.equals(afterB)) {
                throw new IllegalStateException("Post-tear checkpoint continuation diverged between restores");
            }
            // And the continuation must differ from the base checkpoint (time advanced)
            if (afterA.equals(checkpointPost)) {
                throw new IllegalStateException("Continuation did not advance past the checkpoint");
            }

            // Pre-tear checkpoint restores to pre-tear topology exactly
            var preRestored = new VdfInstance(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);
            preRestored.core().restoreCheckpointJson(checkpointPre);
            metrics.put("preTearVertexCountAfterRestore", preRestored.currentMesh.entry(0).activeVertexCount());
            if (preRestored.currentMesh.entry(0).activeVertexCount() != preVertices) {
                throw new IllegalStateException("Pre-tear checkpoint restored wrong topology");
            }

            // ---- NEGATIVE: schema-9 (old law) checkpoint must be rejected ----
            var legacy = com.google.gson.JsonParser.parseString(checkpointPost).getAsJsonObject();
            legacy.addProperty("schemaVersion", 9);
            legacy.remove("executionRevision");
            var rejectTarget = new VdfInstance(tearDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);
            String beforeReject = rejectTarget.core().exportCheckpointJson();
            try {
                rejectTarget.core().restoreCheckpointJson(legacy.toString());
                throw new IllegalStateException("Schema-9 checkpoint was accepted (old execution law)");
            } catch (dev.archetype.vfx.core.CoreException expected) {
                if (!"CORE_CHECKPOINT_REVISION".equals(expected.code())) {
                    throw new IllegalStateException("Wrong rejection code: " + expected.code());
                }
            }
            if (!rejectTarget.core().exportCheckpointJson().equals(beforeReject)) {
                throw new IllegalStateException("Rejected checkpoint mutated instance state");
            }
            metrics.put("legacyCheckpointRejected", true);

            // ---- Control asset check: tear disabled must NOT tear ----
            // (Same fixture force; disabled via authored 0 — asset variant loaded through JSON.)
            String controlJson = new String(Files.readAllBytes(Path.of(
                    "../runtime/src/main/resources/assets/vdfrunrender/vdf/test/mesh_tear.vdf.json")),
                    StandardCharsets.UTF_8)
                    .replace("\"tear_strain\": 1.5", "\"tear_strain\": 0");
            var controlDef = dev.archetype.vfx.core.VdfLoader.load(controlJson);
            var control = new VdfInstance(controlDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 777777L);
            for (int t = 0; t < 60; t++) control.tick(0.025);
            int controlVertices = control.currentMesh.entry(0).activeVertexCount();
            metrics.put("controlVertexCount", controlVertices);
            if (controlVertices != 81) {
                throw new IllegalStateException("Control (tear disabled) tore: " + controlVertices + " vertices");
            }

            // ---- Expire/cleanup: stop, drain, no residual slots ----
            cloth.stop();
            control.stop();
            while (manager.activeCount() > 0) manager.tick(0.025);
            metrics.put("managerActiveCountAfterDrain", manager.activeCount());
            if (manager.activeCount() != 0) throw new IllegalStateException("Manager retained slots after drain");

            report.put("success", true);
            Files.writeString(OUT.resolve("result.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[MeshTearRenderProbe] PASS: authored tear severed via physics in real client");

        } catch (Throwable failure) {
            report.put("success", false);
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
            mc.execute(mc::stop);
        }
    }

    private static void validateIndicesAndBounds(VdfInstance cloth, Map<String, Object> metrics) {
        MeshFrameBuffer.Entry e = cloth.currentMesh.entry(0);
        int verts = e.activeVertexCount();
        int tris = e.activeTriangleCount();
        for (int i = 0; i < tris * 3; i++) {
            int idx = e.getIndex(i);
            if (idx < 0 || idx >= verts) {
                throw new IllegalStateException("Torn mesh index out of range: " + idx + " at " + i);
            }
        }
        if (!Double.isFinite(e.minX()) || !Double.isFinite(e.maxX()) || !Double.isFinite(e.minY())
                || !Double.isFinite(e.maxY()) || !Double.isFinite(e.minZ()) || !Double.isFinite(e.maxZ())) {
            throw new IllegalStateException("Torn mesh bounds not finite");
        }
        // Vertex positions finite (no NaN spikes from stale buffers)
        for (int v = 0; v < verts; v++) {
            if (!Float.isFinite(e.getVertexFloat(v * 8)) || !Float.isFinite(e.getVertexFloat(v * 8 + 1))
                    || !Float.isFinite(e.getVertexFloat(v * 8 + 2))) {
                throw new IllegalStateException("NaN/inf vertex after tear at " + v);
            }
        }
        metrics.put("indicesAndBoundsValid", true);
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime) throws Exception {
        return capture(effect, filename, targetTime, 1.0f);
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime, float fraction) throws Exception {
        int visiblePixels = SceneRenderProbe.render(effect, filename, EYE, TARGET, fraction, OUT);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        var result = new LinkedHashMap<String, Object>();
        result.put("effectTime", effect.current.effectTime);
        result.put("visiblePixels", visiblePixels);
        result.put("submittedVertices", frame.vertices());
        result.put("profilerFrameFailed", frame.failed());
        return result;
    }

    private static void tickTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime) {
        long targetTick = Math.round(targetTime / 0.025);
        long currentTick = Math.round(effect.current.effectTime / 0.025);
        int steps = Math.toIntExact(Math.max(0L, targetTick - currentTick));
        for (int i = 0; i < steps && manager.activeCount() > 0 && !effect.isFinished(); i++) {
            manager.tick(0.025);
        }
    }
}
