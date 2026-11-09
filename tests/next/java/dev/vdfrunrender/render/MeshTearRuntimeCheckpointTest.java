package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * K2 correctness (not performance): the authored `vdfrunrender:test/mesh_tear` cloth
 * must tear through real physics, and Runtime checkpoint restore must bring back the
 * actual published mesh state — not just Core state.
 *
 * <p>Oracles are independent of the object under test:
 * <ul>
 *   <li>Pre-tear restore is compared against immutable primitive data captured from
 *       the live instance <em>before</em> the tear; no mutable {@link MeshFrameBuffer.Entry}
 *       reference is retained across ticks.</li>
 *   <li>Post-tear continuation compares the <em>unrestored</em> continuous instance with a
 *       different instance restored from the in-memory checkpoint. Both the authoritative
 *       Core checkpoint JSON and the Runtime-published mesh floats/indices are compared.</li>
 * </ul>
 *
 * <p>Topology/pose revisions are local cache-invalidation counters, not serialized
 * continuation values, so they are only checked for local monotonicity and
 * previous/current compatibility — never for cross-instance equality.
 */
class MeshTearRuntimeCheckpointTest {

    private static final String ASSET = "/assets/vdfrunrender/vdf/test/mesh_tear.vdf.json";
    private static final String COMPONENT = "cloth_body";
    private static final double DT = 0.025;
    private static final long SEED = 777777L;
    private static final int PRE_VERTICES = 81;
    private static final int PRE_TRIANGLES = 128;
    private static final int MAX_TEAR_TICKS = 60;
    private static final int MAX_DRAIN_TICKS = 64;

    private VdfRuntimeManager manager;
    private VdfInstance cloth;
    private Model.Definition definition;
    private ComputeBackend previousBackend;

    @BeforeEach
    void setUp() throws Exception {
        previousBackend = ComputeRegistry.activeBackend();
        ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
        definition = loadDefinition();
        manager = new VdfRuntimeManager(8, 8192);
        cloth = play(manager);
    }

    @AfterEach
    void tearDown() {
        try {
            if (manager != null) manager.stopAll();
        } finally {
            ComputeRegistry.register(previousBackend);
        }
    }

    // ---------------------------------------------------------------- test 1

    @Test
    void preTearCheckpointRestoreRepublishesExactPreTearMeshInBothBuffers() {
        MeshBits pre = capture(cloth.currentMesh);
        assertEquals(PRE_VERTICES, pre.vertices, "authored fixture must start as a 9x9 cloth grid");
        assertEquals(PRE_TRIANGLES, pre.triangles, "authored fixture must start with 128 triangles");
        assertEquals(0.0, pre.effectTime, "pre-tear snapshot is the activation frame");
        assertMeshEquals(pre, capture(cloth.previousMesh), "constructor previous mesh");

        CoreEffectInstance.Checkpoint preCheckpoint = cloth.core().checkpoint();
        assertEquals(0.0, preCheckpoint.effectTimeSeconds(), "pre-tear checkpoint is taken before any tick");

        int tornTicks = tickUntilTorn();
        assertTrue(tornTicks >= 1 && tornTicks < MAX_TEAR_TICKS,
                "authored cloth must tear through physics within the bounded tick budget, took " + tornTicks);
        long tornRevision = cloth.currentMesh.entry(0).topologyRevision();
        int tornVertices = cloth.currentMesh.entry(0).activeVertexCount();
        assertTrue(tornVertices > PRE_VERTICES,
                "authored tear_strain 1.5 must sever topology through physics under the fixture force");
        assertTrue(cloth.currentMesh.entry(0).activeTriangleCount() > 0, "torn cloth must keep live triangles");
        assertTrue(tornRevision > pre.topologyRevision, "tear must advance the local topology revision");
        assertNotEquals(pre.vertices, tornVertices, "test precondition: the instance really tore before restore");

        // Fill the shared renderer's cache with the TORN state before restoring, then reuse
        // the SAME renderer after the restore. A cache keyed only on the local pose epoch
        // would keep serving the torn frame, so this exercises restore invalidation.
        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        RecordingConsumer tornFrame = new RecordingConsumer();
        renderer.renderComponent(tornFrame, cloth, 0, 0.5f, Vec3.ZERO, new Matrix4f().identity(), false);
        assertEquals(cloth.currentMesh.entry(0).activeTriangleCount() * 3, tornFrame.vertexCount(),
                "pre-restore render must submit the torn geometry into the renderer cache");
        assertArrayEquals(trianglesOf(capture(cloth.currentMesh)), tornFrame.positions(), 0f,
                "pre-restore render must use the torn mesh");

        cloth.restore(preCheckpoint);

        assertEquals(0.0, cloth.core().effectTimeSeconds(), "restore must bring back the checkpoint clock");
        MeshBits restoredCurrent = capture(cloth.currentMesh);
        MeshBits restoredPrevious = capture(cloth.previousMesh);
        assertMeshEquals(pre, restoredCurrent, "currentMesh after pre-tear restore");
        assertMeshEquals(pre, restoredPrevious, "previousMesh after pre-tear restore");
        assertEquals(PRE_VERTICES, restoredCurrent.vertices, "restore must drop the torn topology, not keep it");
        assertEquals(PRE_TRIANGLES, restoredCurrent.triangles, "restore must drop torn triangles, not keep them");
        assertNotEquals(tornVertices, restoredCurrent.vertices, "restored topology must not be the stale torn one");

        // Collapse contract: previous == current so interpolation has compatible topology.
        assertEquals(restoredCurrent.topologyRevision, restoredPrevious.topologyRevision,
                "collapse must publish compatible topology revisions for interpolation");
        assertEquals(restoredCurrent.vertices, restoredPrevious.vertices, "collapse must publish equal vertex counts");
        assertFalse(cloth.currentMesh.isEmpty(), "restored mesh frame must not be empty");

        float[] expectedSubmission = trianglesOf(pre);
        for (float fraction : new float[]{0f, 0.5f, 1f}) {
            RecordingConsumer consumer = new RecordingConsumer();
            renderer.renderComponent(consumer, cloth, 0, fraction, Vec3.ZERO, new Matrix4f().identity(), false);
            assertEquals(PRE_TRIANGLES * 3, consumer.vertexCount(),
                    "restored presentation must submit every triangle at fraction " + fraction);
            assertTrue(consumer.allFinite(), "restored presentation vertices must be finite at fraction " + fraction);
            assertArrayEquals(expectedSubmission, consumer.positions(), 0f,
                    "restored presentation must use the restored pre-tear geometry at fraction " + fraction);
        }
    }

    // ---------------------------------------------------------------- test 2

    @Test
    void postTearCheckpointContinuationMatchesUnrestoredRunAtOneFourAndTwelveTicks() {
        int tornTicks = tickUntilTorn();
        assertTrue(tornTicks >= 1 && tornTicks < MAX_TEAR_TICKS,
                "authored cloth must tear through physics within the bounded tick budget, took " + tornTicks);
        assertTrue(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES, "physics tear precondition");
        assertEquals(tornTicks * DT, cloth.core().effectTimeSeconds(), 1e-12,
                "checkpoint age must be the fixed-tick age at which physics tore");

        CoreEffectInstance.Checkpoint postCheckpoint = cloth.core().checkpoint();
        MeshBits atCheckpoint = capture(cloth.currentMesh);
        String checkpointJson = cloth.core().exportCheckpointJson();
        assertEquals(1, cloth.currentMesh.count(), "fixture publishes exactly one mesh component");

        VdfInstance restored = play(manager);
        assertNotSame(cloth, restored, "oracle and comparator must be distinct instances");
        restored.restore(postCheckpoint);
        assertNotSame(cloth.currentMesh, restored.currentMesh, "mesh buffers must not be shared");
        assertNotSame(cloth.currentMesh.entry(0), restored.currentMesh.entry(0), "mesh entries must not be shared");

        assertEquals(cloth.core().effectTimeSeconds(), restored.core().effectTimeSeconds(),
                "restore must reproduce the checkpoint clock");
        assertMeshEquals(atCheckpoint, capture(restored.currentMesh), "restored currentMesh at checkpoint time");
        assertMeshEquals(atCheckpoint, capture(restored.previousMesh), "restored previousMesh at checkpoint time");
        assertEquals(capture(restored.currentMesh).topologyRevision, capture(restored.previousMesh).topologyRevision,
                "restore must collapse previousMesh onto currentMesh with matching topology identity");
        assertEquals(checkpointJson, restored.core().exportCheckpointJson(),
                "restored authoritative Core state must equal the continuous instance at the same time");

        DynamicMeshRenderer continuousRenderer = new DynamicMeshRenderer();
        DynamicMeshRenderer restoredRenderer = new DynamicMeshRenderer();
        int elapsed = 0;
        for (int horizon : new int[]{1, 4, 12}) {
            while (elapsed < horizon) {
                cloth.tick(DT);
                restored.tick(DT);
                elapsed++;
            }
            String label = horizon + " tick(s) after the post-tear checkpoint";
            assertNotEquals(Model.EffectStatus.COMPLETED, cloth.core().status(),
                    "continuous oracle must still be running at " + label);
            assertTrue(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES,
                    "the torn cloth must stay torn while continuing at " + label);

            assertEquals(cloth.core().effectTimeSeconds(), restored.core().effectTimeSeconds(),
                    "clocks must agree at " + label);
            assertEquals(cloth.core().exportCheckpointJson(), restored.core().exportCheckpointJson(),
                    "authoritative Core continuation must match the unrestored run at " + label);

            MeshBits continuousCurrent = capture(cloth.currentMesh);
            MeshBits continuousPrevious = capture(cloth.previousMesh);
            MeshBits restoredCurrent = capture(restored.currentMesh);
            MeshBits restoredPrevious = capture(restored.previousMesh);
            assertMeshEquals(continuousCurrent, restoredCurrent, "currentMesh at " + label);
            assertMeshEquals(continuousPrevious, restoredPrevious, "previousMesh at " + label);
            // Revisions are local cache-invalidation counters (updateTopology/updatePose), not
            // serialized continuation values: only local monotonicity and intra-instance
            // interpolation compatibility are meaningful, never cross-instance equality.
            assertTrue(continuousCurrent.topologyRevision >= continuousPrevious.topologyRevision,
                    "continuous topology revision must not regress at " + label);
            assertTrue(restoredCurrent.topologyRevision >= restoredPrevious.topologyRevision,
                    "restored topology revision must not regress at " + label);
            assertTrue(restoredCurrent.poseRevision >= restoredPrevious.poseRevision,
                    "restored pose revision must not regress at " + label);

            RecordingConsumer continuousFrame = new RecordingConsumer();
            RecordingConsumer restoredFrame = new RecordingConsumer();
            continuousRenderer.renderComponent(continuousFrame, cloth, 0, 0.5f, Vec3.ZERO,
                    new Matrix4f().identity(), false);
            restoredRenderer.renderComponent(restoredFrame, restored, 0, 0.5f, Vec3.ZERO,
                    new Matrix4f().identity(), false);
            assertEquals(continuousFrame.vertexCount(), restoredFrame.vertexCount(),
                    "submitted vertex count must match at " + label);
            assertArrayEquals(continuousFrame.positions(), restoredFrame.positions(), 0f,
                    "submitted presentation positions must match at " + label);
        }
    }

    // ---------------------------------------------------------------- test 3

    @Test
    void pausedTicksHoldGeometryAndTimeAndResumeAdvancesExactlyOneTick() {
        int tornTicks = tickUntilTorn();
        assertTrue(tornTicks >= 1 && tornTicks < MAX_TEAR_TICKS,
                "authored cloth must tear through physics within the bounded tick budget, took " + tornTicks);
        assertTrue(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES, "physics tear precondition");

        long tickBeforePause = manager.tickCount();

        cloth.setPaused(true);
        assertTrue(cloth.isPaused(), "instance must report paused");
        // Expected paused state is captured AFTER the pause transition: setPaused republishes
        // the frame (it does not collapse mesh buffers), so the behavior under test is that
        // manager ticks freeze the post-pause frame, not the pre-pause one.
        MeshBits pausedMesh = capture(cloth.currentMesh);
        MeshBits pausedPrevious = capture(cloth.previousMesh);
        double pausedTime = cloth.core().effectTimeSeconds();

        manager.tick(DT);
        manager.tick(DT);
        assertEquals(pausedTime, cloth.core().effectTimeSeconds(),
                "paused manager ticks must not advance the effect clock");
        assertMeshEquals(pausedMesh, capture(cloth.currentMesh), "paused currentMesh");
        assertMeshEquals(pausedPrevious, capture(cloth.previousMesh), "paused previousMesh");
        assertEquals(tickBeforePause + 2, manager.tickCount(), "manager must still count host ticks while paused");

        cloth.setPaused(false);
        assertFalse(cloth.isPaused(), "instance must report resumed");

        manager.tick(DT);
        assertEquals(pausedTime + DT, cloth.core().effectTimeSeconds(), 1e-12,
                "one host tick after resume must advance the effect clock by exactly one fixed tick");
        assertTrue(cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES,
                "resumed torn cloth must keep its torn topology");

        cloth.stop();
        int drain = 0;
        while (manager.activeCount() > 0 && drain < MAX_DRAIN_TICKS) {
            manager.tick(DT);
            drain++;
        }
        assertTrue(drain < MAX_DRAIN_TICKS, "manager drain must finish within the bounded tick budget");
        assertEquals(0, manager.activeCount(), "manager must not retain a stopped instance");
        assertTrue(cloth.isFinished(), "stopped instance must report finished");
    }

    // ------------------------------------------------------------- helpers

    private static Model.Definition loadDefinition() throws Exception {
        try (InputStream in = MeshTearRuntimeCheckpointTest.class.getResourceAsStream(ASSET)) {
            assertNotNull(in, "missing authored fixture on the test classpath: " + ASSET);
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return VdfLoader.load(json);
        }
    }

    private VdfInstance play(VdfRuntimeManager owner) {
        return owner.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), SEED);
    }

    /** Advances real physics through the manager until the authored topology severs. */
    private int tickUntilTorn() {
        int ticks = 0;
        while (ticks < MAX_TEAR_TICKS) {
            manager.tick(DT);
            ticks++;
            if (cloth.currentMesh.entry(0).activeVertexCount() > PRE_VERTICES) {
                System.out.println("[MeshTearRuntimeCheckpointTest] authored tear observed at tick " + ticks
                        + " (t=" + (ticks * DT) + "s): vertices " + PRE_VERTICES + " -> "
                        + cloth.currentMesh.entry(0).activeVertexCount()
                        + ", triangles " + PRE_TRIANGLES + " -> "
                        + cloth.currentMesh.entry(0).activeTriangleCount()
                        + ", topologyRevision -> " + cloth.currentMesh.entry(0).topologyRevision());
                return ticks;
            }
        }
        return ticks;
    }

    /** Immutable copy of published primitives: nothing here aliases a live buffer. */
    private static final class MeshBits {
        final String componentId;
        final double effectTime, poseTime;
        final long phaseVisit, poseRevision, topologyRevision;
        final int vertices, triangles;
        final double minX, minY, minZ, maxX, maxY, maxZ;
        final boolean doubleSided, cull;
        final float[] positions;
        final int[] positionBits;
        final int[] indices;
        final float[] allVertexFloats;
        final int[] allVertexBits;

        MeshBits(MeshFrameBuffer buffer, MeshFrameBuffer.Entry entry) {
            componentId = entry.componentId();
            effectTime = buffer.effectTime;
            poseTime = entry.poseTime();
            phaseVisit = entry.phaseVisit();
            poseRevision = entry.poseRevision();
            topologyRevision = entry.topologyRevision();
            vertices = entry.activeVertexCount();
            triangles = entry.activeTriangleCount();
            minX = entry.minX(); minY = entry.minY(); minZ = entry.minZ();
            maxX = entry.maxX(); maxY = entry.maxY(); maxZ = entry.maxZ();
            doubleSided = entry.doubleSided();
            cull = entry.cull();
            positions = new float[vertices * 3];
            positionBits = new int[vertices * 3];
            allVertexFloats = new float[vertices * MeshFrameBuffer.FLOATS_PER_VERTEX];
            allVertexBits = new int[allVertexFloats.length];
            for (int v = 0; v < vertices; v++) {
                for (int c = 0; c < MeshFrameBuffer.FLOATS_PER_VERTEX; c++) {
                    float value = entry.getVertexFloat(v * MeshFrameBuffer.FLOATS_PER_VERTEX + c);
                    allVertexFloats[v * MeshFrameBuffer.FLOATS_PER_VERTEX + c] = value;
                    allVertexBits[v * MeshFrameBuffer.FLOATS_PER_VERTEX + c] = Float.floatToRawIntBits(value);
                    if (c < 3) {
                        positions[v * 3 + c] = value;
                        positionBits[v * 3 + c] = Float.floatToRawIntBits(value);
                    }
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

    /** Expands a captured mesh the way DynamicMeshRenderer submits it: 3 positions per triangle. */
    private static float[] trianglesOf(MeshBits mesh) {
        float[] out = new float[mesh.indices.length * 3];
        for (int i = 0; i < mesh.indices.length; i++) {
            System.arraycopy(mesh.positions, mesh.indices[i] * 3, out, i * 3, 3);
        }
        return out;
    }

    private static void assertMeshEquals(MeshBits expected, MeshBits actual, String label) {
        assertEquals(expected.componentId, actual.componentId, label + ": component id");
        assertEquals(expected.effectTime, actual.effectTime, label + ": published effect time");
        assertEquals(expected.poseTime, actual.poseTime, label + ": mesh pose time");
        assertEquals(expected.phaseVisit, actual.phaseVisit, label + ": phase visit");
        assertEquals(expected.vertices, actual.vertices, label + ": active vertex count");
        assertEquals(expected.triangles, actual.triangles, label + ": active triangle count");
        assertEquals(expected.minX, actual.minX, label + ": bounds minX");
        assertEquals(expected.minY, actual.minY, label + ": bounds minY");
        assertEquals(expected.minZ, actual.minZ, label + ": bounds minZ");
        assertEquals(expected.maxX, actual.maxX, label + ": bounds maxX");
        assertEquals(expected.maxY, actual.maxY, label + ": bounds maxY");
        assertEquals(expected.maxZ, actual.maxZ, label + ": bounds maxZ");
        assertEquals(expected.doubleSided, actual.doubleSided, label + ": double sided flag");
        assertEquals(expected.cull, actual.cull, label + ": cull flag");
        assertArrayEquals(expected.positions, actual.positions, 0f, label + ": vertex positions");
        assertArrayEquals(expected.positionBits, actual.positionBits, label + ": vertex position raw bits");
        assertArrayEquals(expected.indices, actual.indices, label + ": indices");
        assertArrayEquals(expected.allVertexFloats, actual.allVertexFloats, 0f, label + ": all vertex floats");
        assertArrayEquals(expected.allVertexBits, actual.allVertexBits, label + ": all vertex raw bits");

        for (int i = 0; i < actual.indices.length; i++) {
            int index = actual.indices[i];
            assertTrue(index >= 0 && index < actual.vertices,
                    label + ": index " + index + " at " + i + " outside [0," + actual.vertices + ")");
        }
        for (int v = 0; v < actual.vertices; v++) {
            assertTrue(Float.isFinite(actual.positions[v * 3])
                            && Float.isFinite(actual.positions[v * 3 + 1])
                            && Float.isFinite(actual.positions[v * 3 + 2]),
                    label + ": non-finite vertex at " + v);
        }
        assertTrue(Double.isFinite(actual.minX) && Double.isFinite(actual.maxX)
                        && Double.isFinite(actual.minY) && Double.isFinite(actual.maxY)
                        && Double.isFinite(actual.minZ) && Double.isFinite(actual.maxZ),
                label + ": non-finite bounds");
        // Bounds are computed in double precision from double mesh positions, while the
        // published vertex stream is the (float) cast of those doubles. Monotonic float
        // casting means containment holds exactly at the float cast of each bound, so
        // no ulp padding is asserted (see assertContained).
        for (int v = 0; v < actual.vertices; v++) {
            assertContained(actual.positions[v * 3], actual.minX, actual.maxX, label + ": vertex " + v + " x");
            assertContained(actual.positions[v * 3 + 1], actual.minY, actual.maxY, label + ": vertex " + v + " y");
            assertContained(actual.positions[v * 3 + 2], actual.minZ, actual.maxZ, label + ": vertex " + v + " z");
        }
    }

    private static void assertContained(float value, double min, double max, String label) {
        // The published vertex stream is the float cast of the same doubles the bounds
        // were computed from; float casting is monotonic, so (float)min <= v <= (float)max
        // holds exactly and no ulp padding is justified.
        float lower = (float) min;
        float upper = (float) max;
        assertTrue(value >= lower && value <= upper,
                label + " outside [" + lower + "," + upper + "]: " + value);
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
