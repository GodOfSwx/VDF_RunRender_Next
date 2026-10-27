package dev.vdfrunrender.runtime;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.render.ProceduralMeshRenderer;
import dev.vdfrunrender.render.RenderBounds;
import dev.vdfrunrender.render.RenderQuality;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-E/F Phase 3: Comprehensive Integration Test Suite.
 *
 * Verifies the 5 standardized integration test suites:
 * 1. Normal Loading, Multi-Pass Submission & Displaced Component Bounds (zero Vec3 alloc).
 * 2. Reload Success, Revision Invalidation & Epoch Allocation/Publication Race.
 * 3. Reload Failure & Mixed Atomic Coupling Fallback (Custom Mesh + Procedural Mesh).
 * 4. Unique Geometry Binding & Ref-Count Parity (Multi-Component & Multi-Definition Sharing).
 * 5. Reserved vs Submitted Parity & Budget Saturation (All-or-Nothing Rejection).
 */
public class ProceduralMeshIntegrationTest {

    private ProceduralMeshCache testCache;
    private VdfDefinitionRegistry.Snapshot originalSnapshot;

    @BeforeEach
    void setUp() {
        testCache = new ProceduralMeshCache(32L * 1024 * 1024, 64, 1L);
        originalSnapshot = VdfDefinitionRegistry.INSTANCE.snapshot();
    }

    @AfterEach
    void tearDown() {
        if (testCache != null) {
            testCache.close();
        }
        VdfDefinitionRegistry.applyForTest(originalSnapshot);
        VdfMeshDebugOverlay.setGlobalMode(0);
    }

    private static String metaballJson(String id, double x1, double x2, String blend, int resolution) {
        return """
                {
                  "vdf_version": 1,
                  "id": "%s",
                  "parameters": {},
                  "paths": [],
                  "geometries": [
                    {
                      "id": "g_meta",
                      "kind": "METABALL_MESH",
                      "balls": [
                        {"center": [%.2f, 0, 0], "radius": 1.0},
                        {"center": [%.2f, 0, 0], "radius": 1.0}
                      ],
                      "smoothness": 0.5,
                      "resolution": %d
                    }
                  ],
                  "materials": [
                    {
                      "id": "m_mat",
                      "color": [0.8, 0.4, 0.2, 1.0],
                      "blend": "%s",
                      "lighting": "FULLBRIGHT"
                    }
                  ],
                  "components": [
                    {
                      "id": "c_meta",
                      "role": "CORE",
                      "geometry": "g_meta",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {
                        "burst_count": 1,
                        "rate_per_second": 0,
                        "element_lifetime_seconds": 30
                      },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [
                      {"id": "p", "components": ["c_meta"], "completion": {"kind": "ALL_COMPONENTS"}}
                    ],
                    "transitions": []
                  }
                }
                """.formatted(id, x1, x2, resolution, blend);
    }

    private static String sdfJson(String id, double radius, String blend, int resolution) {
        return """
                {
                  "vdf_version": 1,
                  "id": "%s",
                  "parameters": {},
                  "paths": [],
                  "geometries": [
                    {
                      "id": "g_sdf",
                      "kind": "SDF_MESH",
                      "resolution": %d,
                      "normal_mode": "SMOOTH",
                      "primitives": [
                        {"shape": "SPHERE", "center": [0, 0, 0], "radius": %.2f}
                      ],
                      "operations": []
                    }
                  ],
                  "materials": [
                    {
                      "id": "m_mat",
                      "color": [0.2, 0.6, 1.0, 1.0],
                      "blend": "%s",
                      "lighting": "FULLBRIGHT"
                    }
                  ],
                  "components": [
                    {
                      "id": "c_sdf",
                      "role": "CORE",
                      "geometry": "g_sdf",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {
                        "burst_count": 1,
                        "rate_per_second": 0,
                        "element_lifetime_seconds": 30
                      },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [
                      {"id": "p", "components": ["c_sdf"], "completion": {"kind": "ALL_COMPONENTS"}}
                    ],
                    "transitions": []
                  }
                }
                """.formatted(id, resolution, radius, blend);
    }

    private static String multiComponentJson(String id) {
        return """
                {
                  "vdf_version": 1,
                  "id": "%s",
                  "parameters": {},
                  "paths": [],
                  "geometries": [
                    {
                      "id": "g_shared",
                      "kind": "METABALL_MESH",
                      "balls": [
                        {"center": [0, 0, 0], "radius": 1.0},
                        {"center": [2, 0, 0], "radius": 1.0}
                      ],
                      "smoothness": 0.3,
                      "resolution": 16
                    }
                  ],
                  "materials": [
                    {
                      "id": "m_mat",
                      "color": [1, 1, 1, 1],
                      "blend": "ALPHA",
                      "lighting": "FULLBRIGHT"
                    }
                  ],
                  "components": [
                    {
                      "id": "c1",
                      "role": "CORE",
                      "geometry": "g_shared",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    },
                    {
                      "id": "c2",
                      "role": "CORE",
                      "geometry": "g_shared",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [
                      {"id": "p", "components": ["c1", "c2"], "completion": {"kind": "ALL_COMPONENTS"}}
                    ],
                    "transitions": []
                  }
                }
                """.formatted(id);
    }

    private static String mixedCustomAndMetaballJson(String id, int metaballResolution) {
        return """
                {
                  "vdf_version": 1,
                  "id": "%s",
                  "parameters": {},
                  "paths": [],
                  "geometries": [
                    {
                      "id": "g_obj",
                      "kind": "CUSTOM_MESH",
                      "resource": "vdfrunrender:models/vdf/test_cube.obj"
                    },
                    {
                      "id": "g_meta",
                      "kind": "METABALL_MESH",
                      "balls": [
                        {"center": [0, 0, 0], "radius": 1.0},
                        {"center": [2, 0, 0], "radius": 1.0}
                      ],
                      "smoothness": 0.3,
                      "resolution": %d
                    }
                  ],
                  "materials": [
                    {
                      "id": "m_mat",
                      "color": [1, 1, 1, 1],
                      "blend": "ALPHA",
                      "lighting": "FULLBRIGHT"
                    }
                  ],
                  "components": [
                    {
                      "id": "c_obj",
                      "role": "CORE",
                      "geometry": "g_obj",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    },
                    {
                      "id": "c_meta",
                      "role": "CORE",
                      "geometry": "g_meta",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [
                      {"id": "p", "components": ["c_obj", "c_meta"], "completion": {"kind": "ALL_COMPONENTS"}}
                    ],
                    "transitions": []
                  }
                }
                """.formatted(id, metaballResolution);
    }

    private static String twoGeometryMetaballJson(String id, double r1, double r2, int resolution) {
        return String.format(java.util.Locale.ROOT, """
                {
                  "vdf_version": 1,
                  "id": "%s",
                  "parameters": {},
                  "paths": [],
                  "geometries": [
                    {
                      "id": "g_first",
                      "kind": "METABALL_MESH",
                      "balls": [
                        {"center": [0, 0, 0], "radius": %.2f},
                        {"center": [1, 0, 0], "radius": %.2f}
                      ],
                      "smoothness": 0.3,
                      "resolution": %d
                    },
                    {
                      "id": "g_second",
                      "kind": "METABALL_MESH",
                      "balls": [
                        {"center": [2, 0, 0], "radius": %.2f},
                        {"center": [3, 0, 0], "radius": %.2f}
                      ],
                      "smoothness": 0.3,
                      "resolution": %d
                    }
                  ],
                  "materials": [
                    {
                      "id": "m_mat",
                      "color": [1, 1, 1, 1],
                      "blend": "ALPHA",
                      "lighting": "FULLBRIGHT"
                    }
                  ],
                  "components": [
                    {
                      "id": "c1",
                      "role": "CORE",
                      "geometry": "g_first",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    },
                    {
                      "id": "c2",
                      "role": "CORE",
                      "geometry": "g_second",
                      "material": "m_mat",
                      "activation_seconds": 0,
                      "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10},
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [
                      {"id": "p", "components": ["c1", "c2"], "completion": {"kind": "ALL_COMPONENTS"}}
                    ],
                    "transitions": []
                  }
                }
                """, id, r1, r1, resolution, r2, r2, resolution);
    }

    private static final class TestPointsConsumer implements VertexConsumer {
        int vertexCount = 0;
        final List<double[]> vertices = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            vertexCount++;
            vertices.add(new double[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    // =========================================================================
    // Suite 1: Normal Loading, Multi-Pass Submission & Displaced Component Bounds
    // =========================================================================

    @Test
    @DisplayName("Suite 1: Normal loading, instance pinning, displaced component bounds and submission parity")
    void suite1_normalLoadingMultiPassAndDisplacedComponentBounds() {
        String jsonMeta = metaballJson("runrender:suite1_meta", 0.0, 2.0, "ALPHA", 16);
        String jsonSdf = sdfJson("runrender:suite1_sdf", 1.2, "ADDITIVE", 16);

        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(ResourceLocation.parse("runrender:suite1_meta"), VdfLoader.load(jsonMeta));
        defs.put(ResourceLocation.parse("runrender:suite1_sdf"), VdfLoader.load(jsonSdf));

        // Build procedural meshes
        var procSnapshot = VdfDefinitionRegistry.bindProceduralMeshesForTest(defs, Map.of(), 1L, 1L, testCache);
        assertTrue(procSnapshot.proceduralMeshErrors().isEmpty(), "No procedural errors expected: " + procSnapshot.proceduralMeshErrors());

        var published = VdfDefinitionRegistry.applyCustomMeshSnapshot(procSnapshot, procSnapshot, originalSnapshot);
        VdfDefinitionRegistry.applyForTest(published);

        assertEquals(2, published.definitions().size());
        assertNotNull(published.proceduralMesh("runrender:suite1_meta", "g_meta"));
        assertNotNull(published.proceduralMesh("runrender:suite1_sdf", "g_sdf"));

        // Create VdfInstance for metaballs with AttachmentTarget at (100, 200, 300)
        // Displacing component from placementOrigin (10, 20, 30)
        AttachmentTarget attachTarget = () -> new Vec3(100, 200, 300);
        var instanceMeta = new VdfInstance(
                published.definitions().get(ResourceLocation.parse("runrender:suite1_meta")),
                new Vec3(10, 20, 30), // placement origin
                new Vec3(0, 0, 1),
                Map.of(), 499L, attachTarget, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET,
                null, null, published, testCache
        );

        var pinnedMeta = instanceMeta.pinnedProceduralMesh("g_meta");
        assertNotNull(pinnedMeta, "Instance must pin g_meta");
        assertTrue(pinnedMeta.payload().triangleCount() > 0);

        // Test bounds with displaced component offset:
        // Position at tick fraction is displaced to (100, 200, 300) away from placement origin (10, 20, 30)
        instanceMeta.prepareRender(1.0f);

        RenderBounds bounds = new RenderBounds();
        bounds.sample(instanceMeta, 1.0f);

        assertFalse(bounds.isUnknown(), "Bounds must not be unknown");
        assertFalse(bounds.isEmpty(), "Bounds must not be empty");

        // World AABB must strictly enclose the displaced mesh at (100, 200, 300), NOT placementOrigin (10, 20, 30)
        assertTrue(bounds.minX() <= 100.0 + pinnedMeta.payload().minX() + 1e-3, "bounds.minX must enclose mesh minX");
        assertTrue(bounds.maxX() >= 100.0 + pinnedMeta.payload().maxX() - 1e-3, "bounds.maxX must enclose mesh maxX");
        assertTrue(bounds.minY() <= 200.0 + pinnedMeta.payload().minY() + 1e-3, "bounds.minY must enclose mesh minY");
        assertTrue(bounds.maxY() >= 200.0 + pinnedMeta.payload().maxY() - 1e-3, "bounds.maxY must enclose mesh maxY");
        assertTrue(bounds.minZ() <= 300.0 + pinnedMeta.payload().minZ() + 1e-3, "bounds.minZ must enclose mesh minZ");
        assertTrue(bounds.maxZ() >= 300.0 + pinnedMeta.payload().maxZ() - 1e-3, "bounds.maxZ must enclose mesh maxZ");

        // Bounds tightly fitted around the displaced mesh, not centered at origin (10, 20, 30)
        assertTrue(bounds.minX() >= 100.0 + pinnedMeta.payload().minX() - 1.0, "bounds.minX tightly fitted");
        assertTrue(bounds.maxX() <= 100.0 + pinnedMeta.payload().maxX() + 1.0, "bounds.maxX tightly fitted");
        assertTrue(bounds.minY() >= 200.0 + pinnedMeta.payload().minY() - 1.0, "bounds.minY tightly fitted");
        assertTrue(bounds.maxY() <= 200.0 + pinnedMeta.payload().maxY() + 1.0, "bounds.maxY tightly fitted");
        assertTrue(bounds.minZ() >= 300.0 + pinnedMeta.payload().minZ() - 1.0, "bounds.minZ tightly fitted");
        assertTrue(bounds.maxZ() <= 300.0 + pinnedMeta.payload().maxZ() + 1.0, "bounds.maxZ tightly fitted");

        // Verify quality accounting
        RenderQuality quality = new RenderQuality();
        quality.prepare(List.of(instanceMeta), new Vec3(100, 200, 350), 1.0f, new Matrix4f(), 1080, 1.0f);
        long expectedFillCost = pinnedMeta.payload().triangleCount() * 3L;
        assertEquals(expectedFillCost, quality.stats().reservedVertices(), "Fill mode demand must equal 3N");

        // Submission verification via backend-shared sampleAndSubmit
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        TestPointsConsumer consumerFill = new TestPointsConsumer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        instanceMeta.sampleComponent(0, 1.0f);
        var realSampleView = new ProceduralMeshRenderer.ComponentSampleView() {
            @Override public double x() { return instanceMeta.sample.x; }
            @Override public double y() { return instanceMeta.sample.y; }
            @Override public double z() { return instanceMeta.sample.z; }
            @Override public double scaleX() { return instanceMeta.sample.scaleX; }
            @Override public double scaleY() { return instanceMeta.sample.scaleY; }
            @Override public double scaleZ() { return instanceMeta.sample.scaleZ; }
            @Override public float colorR() { return (float) instanceMeta.sample.colorR; }
            @Override public float colorG() { return (float) instanceMeta.sample.colorG; }
            @Override public float colorB() { return (float) instanceMeta.sample.colorB; }
            @Override public double opacity() { return instanceMeta.sample.opacity; }
        };

        boolean fillSubmitted = ProceduralMeshRenderer.sampleAndSubmit(renderer, consumerFill, instanceMeta, 0,
                realSampleView, identity, Vec3.ZERO, new Matrix4f(), quality, false);
        assertTrue(fillSubmitted, "sampleAndSubmit must succeed for admitted procedural mesh");
        assertEquals(expectedFillCost, consumerFill.vertexCount, "FILL mode must submit 3 vertices per triangle");
        assertEquals(consumerFill.vertexCount, quality.stats().reservedVertices(), "Submitted vertices must equal reserved vertices");

        // Verify EVERY submitted vertex falls strictly within bounds
        for (double[] v : consumerFill.vertices) {
            assertTrue(v[0] >= bounds.minX() - 1e-4 && v[0] <= bounds.maxX() + 1e-4, "Vertex X inside bounds: " + v[0]);
            assertTrue(v[1] >= bounds.minY() - 1e-4 && v[1] <= bounds.maxY() + 1e-4, "Vertex Y inside bounds: " + v[1]);
            assertTrue(v[2] >= bounds.minZ() - 1e-4 && v[2] <= bounds.maxZ() + 1e-4, "Vertex Z inside bounds: " + v[2]);
        }

        // WIRE mode verification via backend-shared sampleAndSubmit
        VdfMeshDebugOverlay.setGlobalMode(1);
        try {
            RenderQuality wireQuality = new RenderQuality();
            wireQuality.prepare(List.of(instanceMeta), new Vec3(100, 200, 350), 1.0f, new Matrix4f(), 1080, 1.0f);
            long expectedWireCost = pinnedMeta.payload().triangleCount() * 6L;
            assertEquals(expectedWireCost, wireQuality.stats().reservedVertices(), "Wire mode demand must equal 6N");

            TestPointsConsumer consumerWire = new TestPointsConsumer();
            boolean wireSubmitted = ProceduralMeshRenderer.sampleAndSubmit(renderer, consumerWire, instanceMeta, 0,
                    realSampleView, identity, Vec3.ZERO, new Matrix4f(), wireQuality, true);
            assertTrue(wireSubmitted);
            assertEquals(expectedWireCost, consumerWire.vertexCount, "WIRE mode must submit 6 vertices per triangle (3 real edges)");
            assertEquals(consumerWire.vertexCount, wireQuality.stats().reservedVertices(), "Wire submitted must equal wire reserved");

            for (double[] v : consumerWire.vertices) {
                assertTrue(v[0] >= bounds.minX() - 1e-4 && v[0] <= bounds.maxX() + 1e-4, "Wire vertex X inside bounds: " + v[0]);
                assertTrue(v[1] >= bounds.minY() - 1e-4 && v[1] <= bounds.maxY() + 1e-4, "Wire vertex Y inside bounds: " + v[1]);
                assertTrue(v[2] >= bounds.minZ() - 1e-4 && v[2] <= bounds.maxZ() + 1e-4, "Wire vertex Z inside bounds: " + v[2]);
            }
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(0);
        }

        instanceMeta.stop();
    }

    // =========================================================================
    // Suite 2: Reload Success, Revision Invalidation & Epoch Allocation/Publication Race
    // =========================================================================

    @Test
    @DisplayName("Suite 2: Strict A/B epoch allocation and concurrent publication race through production apply()")
    void suite2_epochAllocationAndPublicationRace() throws Exception {
        String jsonA = metaballJson("runrender:race_test", 0.0, 1.5, "ALPHA", 16);
        String jsonB = metaballJson("runrender:race_test", 0.0, 3.0, "ALPHA", 16);

        var id = ResourceLocation.parse("runrender:race_test");
        var defsA = Map.of(id, VdfLoader.load(jsonA));
        var defsB = Map.of(id, VdfLoader.load(jsonB));

        CountDownLatch threadAStarted = new CountDownLatch(1);
        CountDownLatch threadBCommitted = new CountDownLatch(1);
        AtomicBoolean threadAAttemptedApply = new AtomicBoolean(false);

        long[] allocatedEpochs = new long[2]; // [0] = epochA, [1] = epochB

        // Thread A: allocates epoch A first via production allocateEpochAndInvalidateCache(),
        // builds candidate A, waits for B to commit, then calls production apply()
        CompletableFuture<Void> futureA = CompletableFuture.runAsync(() -> {
            long epochA = VdfDefinitionRegistry.prepareEpochForTest();
            allocatedEpochs[0] = epochA;
            assertEquals(epochA, VdfDefinitionRegistry.INSTANCE.proceduralMeshCache().currentRevision(),
                    "Cache revision must match epochA upon allocation");
            threadAStarted.countDown();

            var snapshotCandidateA = VdfDefinitionRegistry.bindProceduralMeshesForTest(
                    defsA, Map.of(), epochA, epochA, VdfDefinitionRegistry.INSTANCE.proceduralMeshCache());

            // Wait until Thread B has prepared and committed its epoch B
            try {
                assertTrue(threadBCommitted.await(5, TimeUnit.SECONDS), "Thread B must commit before Thread A attempts apply");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }

            // Thread A now attempts to commit via production apply().
            // Since epochA < currentReloadEpoch, the production guard inside apply() MUST reject it!
            threadAAttemptedApply.set(true);
            VdfDefinitionRegistry.applyCandidateForTest(snapshotCandidateA);
        });

        // Thread B: starts after Thread A has allocated epoch A, allocates epoch B via production allocateEpochAndInvalidateCache(),
        // builds candidate B, commits via production apply()
        CompletableFuture<Void> futureB = CompletableFuture.runAsync(() -> {
            try {
                assertTrue(threadAStarted.await(5, TimeUnit.SECONDS), "Thread A must start and allocate epoch A first");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }

            long epochB = VdfDefinitionRegistry.prepareEpochForTest();
            allocatedEpochs[1] = epochB;
            assertEquals(epochB, VdfDefinitionRegistry.INSTANCE.proceduralMeshCache().currentRevision(),
                    "Cache revision must match epochB upon allocation");
            assertEquals(allocatedEpochs[0] + 1, epochB,
                    "Epoch B (" + epochB + ") must be sequentially after Epoch A (" + allocatedEpochs[0] + ")");

            var snapshotCandidateB = VdfDefinitionRegistry.bindProceduralMeshesForTest(
                    defsB, Map.of(), epochB, epochB, VdfDefinitionRegistry.INSTANCE.proceduralMeshCache());

            // Thread B commits first via production apply()
            VdfDefinitionRegistry.applyCandidateForTest(snapshotCandidateB);

            // Verify Thread B's candidate was accepted and published
            assertEquals(epochB, VdfDefinitionRegistry.INSTANCE.snapshot().requestEpoch(), "State requestEpoch must equal Epoch B");
            assertEquals(defsB.get(id), VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(id), "Published definition must match Definition B");

            threadBCommitted.countDown();
        });

        // Wait for both futures to complete; any assertion failure or exception in worker threads
        // is propagated directly to the JUnit main thread via ExecutionException
        futureB.get(5, TimeUnit.SECONDS);
        futureA.get(5, TimeUnit.SECONDS);

        assertTrue(threadAAttemptedApply.get(), "Thread A must have executed its apply attempt");

        // Final assertion:
        // Even though Thread A called production apply() AFTER Thread B committed,
        // the production guard dropped Thread A's stale candidate.
        // If the production guard were removed, Thread A would have overwritten state and this assertion would be RED!
        long epochB = allocatedEpochs[1];
        assertEquals(epochB, VdfDefinitionRegistry.INSTANCE.snapshot().requestEpoch(),
                "State requestEpoch must remain at Epoch B (Thread A stale apply must be dropped)");
        assertEquals(defsB.get(id), VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(id),
                "Published definition must remain Definition B");
        assertNotEquals(defsA.get(id), VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(id),
                "Thread A stale definition must NOT overwrite published state");
    }

    // =========================================================================
    // Suite 3: Reload Failure & Mixed Atomic Coupling Fallback
    // =========================================================================

    @Test
    @DisplayName("Suite 3: Mixed definition (CUSTOM_MESH + METABALL_MESH) atomic coupling fallback")
    void suite3_mixedAtomicCouplingFallback() {
        String validJson = mixedCustomAndMetaballJson("runrender:mixed_atomic", 16);
        // Invalid resolution 32 (> 24) fails static admission in reload 2
        String invalidJson = mixedCustomAndMetaballJson("runrender:mixed_atomic", 32);

        var defs1 = Map.of(ResourceLocation.parse("runrender:mixed_atomic"), VdfLoader.load(validJson));
        var candidate1 = VdfDefinitionRegistry.bindProceduralMeshesForTest(defs1, Map.of(), 1L, 1L, testCache);
        var customBound1 = VdfDefinitionRegistry.bindCustomMeshesForTest(defs1, Map.of(), 1L,
                res -> dev.vdfrunrender.runtime.CustomMeshResources.fixtureMesh(4), originalSnapshot);

        var published1 = VdfDefinitionRegistry.applyCustomMeshSnapshot(candidate1, customBound1, originalSnapshot);
        VdfDefinitionRegistry.applyForTest(published1);

        assertNotNull(published1.customMesh(ResourceLocation.parse("runrender:mixed_atomic"), "g_obj"));
        assertNotNull(published1.proceduralMesh("runrender:mixed_atomic", "g_meta"));

        // Now attempt reload 2 with broken metaball resolution 32
        var defs2 = Map.of(ResourceLocation.parse("runrender:mixed_atomic"), VdfLoader.load(invalidJson));
        var candidate2 = VdfDefinitionRegistry.bindProceduralMeshesForTest(defs2, Map.of(), 2L, 2L, testCache);
        var customBound2 = VdfDefinitionRegistry.bindCustomMeshesForTest(defs2, Map.of(), 2L,
                res -> dev.vdfrunrender.runtime.CustomMeshResources.fixtureMesh(10), published1);

        var published2 = VdfDefinitionRegistry.applyCustomMeshSnapshot(candidate2, customBound2, published1);

        // Assert atomic fallback:
        // Definition is preserved from published1
        assertSame(published1.definitions().get(ResourceLocation.parse("runrender:mixed_atomic")),
                published2.definitions().get(ResourceLocation.parse("runrender:mixed_atomic")),
                "Must preserve exact old definition reference");

        // BOTH bindings must be preserved from published1
        assertSame(published1.customMesh(ResourceLocation.parse("runrender:mixed_atomic"), "g_obj"),
                published2.customMesh(ResourceLocation.parse("runrender:mixed_atomic"), "g_obj"),
                "CUSTOM_MESH binding must remain old binding (not updated to 10 quads)");

        assertSame(published1.proceduralMesh("runrender:mixed_atomic", "g_meta"),
                published2.proceduralMesh("runrender:mixed_atomic", "g_meta"),
                "METABALL_MESH binding must remain old binding");

        assertTrue(published2.errors().containsKey(ResourceLocation.parse("runrender:mixed_atomic")),
                "Error must be recorded for the failed reload");
    }

    // =========================================================================
    // Suite 4: Unique Geometry Binding & Ref-Count Parity
    // =========================================================================

    @Test
    @DisplayName("Suite 4: Unique geometry binding and idempotent unpinning for multi-component & multi-definition")
    void suite4_uniqueGeometryPinningAndSharing() {
        // Case 1: Two components in same definition sharing one geometry ID
        String jsonMultiComp = multiComponentJson("runrender:multi_comp");
        var defs1 = Map.of(ResourceLocation.parse("runrender:multi_comp"), VdfLoader.load(jsonMultiComp));
        var snap1 = VdfDefinitionRegistry.bindProceduralMeshesForTest(defs1, Map.of(), 1L, 1L, testCache);
        var pub1 = VdfDefinitionRegistry.applyCustomMeshSnapshot(snap1, snap1, originalSnapshot);

        var def1 = pub1.definitions().get(ResourceLocation.parse("runrender:multi_comp"));
        var binding1 = pub1.proceduralMesh("runrender:multi_comp", "g_shared");
        assertNotNull(binding1);

        assertEquals(0, testCache.pinCount(binding1.cacheKey()), "Initial pin count 0");

        var instance1 = new VdfInstance(def1, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 100L,
                null, null, null, null, pub1, testCache);

        // Pin count must be 1, NOT 2, even though 2 components reference it!
        assertEquals(1, testCache.pinCount(binding1.cacheKey()), "Must pin exactly ONCE per unique geometry in instance");

        instance1.stop();
        assertEquals(0, testCache.pinCount(binding1.cacheKey()), "Must transition to 0 pin count after stop");

        // Idempotent stop check
        instance1.stop();
        assertEquals(0, testCache.pinCount(binding1.cacheKey()), "Repeated stop must be strict no-op");

        // Case 2: Two different definitions sharing exact same geometry spec
        String defAJson = metaballJson("runrender:def_a", 0.0, 2.0, "ALPHA", 16);
        String defBJson = metaballJson("runrender:def_b", 0.0, 2.0, "ALPHA", 16); // identical geometry spec!

        var defsShared = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defsShared.put(ResourceLocation.parse("runrender:def_a"), VdfLoader.load(defAJson));
        defsShared.put(ResourceLocation.parse("runrender:def_b"), VdfLoader.load(defBJson));

        var snapShared = VdfDefinitionRegistry.bindProceduralMeshesForTest(defsShared, Map.of(), 1L, 1L, testCache);
        var pubShared = VdfDefinitionRegistry.applyCustomMeshSnapshot(snapShared, snapShared, originalSnapshot);

        var bindA = pubShared.proceduralMesh("runrender:def_a", "g_meta");
        var bindB = pubShared.proceduralMesh("runrender:def_b", "g_meta");
        assertEquals(bindA.cacheKey(), bindB.cacheKey(), "Must resolve to identical cache key");
        assertSame(bindA.payload(), bindB.payload(), "Must share identical mesh payload");

        var instA = new VdfInstance(pubShared.definitions().get(ResourceLocation.parse("runrender:def_a")),
                Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 201L, null, null, null, null, pubShared, testCache);
        assertEquals(1, testCache.pinCount(bindA.cacheKey()), "Pin count 1 after instA");

        var instB = new VdfInstance(pubShared.definitions().get(ResourceLocation.parse("runrender:def_b")),
                Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 202L, null, null, null, null, pubShared, testCache);
        assertEquals(2, testCache.pinCount(bindA.cacheKey()), "Pin count 2 after instB");

        instA.stop();
        assertEquals(1, testCache.pinCount(bindA.cacheKey()), "Pin count 1 after instA stop (instB keeps it alive)");

        instB.stop();
        assertEquals(0, testCache.pinCount(bindA.cacheKey()), "Pin count 0 after both stopped");
    }

    // =========================================================================
    // Suite 5: Reserved vs Submitted Parity & Budget Saturation
    // =========================================================================

    @Test
    @DisplayName("Suite 5: Reserved vs submitted parity and all-or-nothing budget saturation in single plan")
    void suite5_reservedVsSubmittedParityAndBudgetSaturation() {
        String jsonMeta1 = metaballJson("runrender:budget_admit", 0.0, 1.5, "ALPHA", 16);
        String jsonMeta2 = metaballJson("runrender:budget_reject", 0.0, 1.5, "ALPHA", 16);
        var id1 = ResourceLocation.parse("runrender:budget_admit");
        var id2 = ResourceLocation.parse("runrender:budget_reject");

        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id1, VdfLoader.load(jsonMeta1));
        defs.put(id2, VdfLoader.load(jsonMeta2));

        var snap = VdfDefinitionRegistry.bindProceduralMeshesForTest(defs, Map.of(), 1L, 1L, testCache);
        var pub = VdfDefinitionRegistry.applyCustomMeshSnapshot(snap, snap, originalSnapshot);

        // Instance A is near camera at (0, 0, 0) (distance to (0,0,5) is 5) -> sorted first
        var instanceA = new VdfInstance(pub.definitions().get(id1),
                new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 301L, null, null, null, null, pub, testCache);
        // Instance B is far from camera at (0, 0, 100) (distance to (0,0,5) is 95) -> sorted second
        var instanceB = new VdfInstance(pub.definitions().get(id2),
                new Vec3(0, 0, 100), new Vec3(0, 0, 1), Map.of(), 302L, null, null, null, null, pub, testCache);

        instanceA.prepareRender(1.0f);
        instanceB.prepareRender(1.0f);

        var pinnedA = instanceA.pinnedProceduralMesh("g_meta");
        var pinnedB = instanceB.pinnedProceduralMesh("g_meta");
        assertNotNull(pinnedA);
        assertNotNull(pinnedB);

        long costA = pinnedA.payload().triangleCount() * 3L;
        long costB = pinnedB.payload().triangleCount() * 3L;
        assertTrue(costA > 0 && costB > 0, "Both meshes must produce triangles");

        // Set budget so that Instance A fits, but Instance A + Instance B definitely exceeds!
        // RenderQuality requires budgets >= 4096.
        long maxBudget = Math.max(4096L, costA);
        RenderQuality quality = new RenderQuality();
        quality.budgets(maxBudget, maxBudget);

        // Prepare the single shared plan with BOTH instances:
        quality.prepare(List.of(instanceA, instanceB), new Vec3(0, 0, 5), 1.0f, new Matrix4f(), 1080, 1.0f);

        // Verification in the SAME plan:
        // Instance A is admitted:
        assertTrue(quality.component(instanceA, 0), "Instance A must be admitted within budget");
        assertEquals(costA, quality.stats().reservedVertices(), "Reserved vertices must match Instance A cost");

        // Instance B is rejected:
        assertFalse(quality.component(instanceB, 0), "Instance B must be rejected due to budget saturation");
        assertEquals(1, quality.stats().droppedCommands(), "droppedCommands must be 1 for rejected Instance B");

        // Now submit BOTH instances through backend-shared sampleAndSubmit:
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};

        instanceA.sampleComponent(0, 1.0f);
        var sampleViewA = new ProceduralMeshRenderer.ComponentSampleView() {
            @Override public double x() { return instanceA.sample.x; }
            @Override public double y() { return instanceA.sample.y; }
            @Override public double z() { return instanceA.sample.z; }
            @Override public double scaleX() { return instanceA.sample.scaleX; }
            @Override public double scaleY() { return instanceA.sample.scaleY; }
            @Override public double scaleZ() { return instanceA.sample.scaleZ; }
            @Override public float colorR() { return (float) instanceA.sample.colorR; }
            @Override public float colorG() { return (float) instanceA.sample.colorG; }
            @Override public float colorB() { return (float) instanceA.sample.colorB; }
            @Override public double opacity() { return instanceA.sample.opacity; }
        };

        instanceB.sampleComponent(0, 1.0f);
        var sampleViewB = new ProceduralMeshRenderer.ComponentSampleView() {
            @Override public double x() { return instanceB.sample.x; }
            @Override public double y() { return instanceB.sample.y; }
            @Override public double z() { return instanceB.sample.z; }
            @Override public double scaleX() { return instanceB.sample.scaleX; }
            @Override public double scaleY() { return instanceB.sample.scaleY; }
            @Override public double scaleZ() { return instanceB.sample.scaleZ; }
            @Override public float colorR() { return (float) instanceB.sample.colorR; }
            @Override public float colorG() { return (float) instanceB.sample.colorG; }
            @Override public float colorB() { return (float) instanceB.sample.colorB; }
            @Override public double opacity() { return instanceB.sample.opacity; }
        };

        // Admitted instance: submitted == reserved!
        TestPointsConsumer consumerA = new TestPointsConsumer();
        boolean submittedA = ProceduralMeshRenderer.sampleAndSubmit(renderer, consumerA, instanceA, 0,
                sampleViewA, identity, Vec3.ZERO, new Matrix4f(), quality, false);
        assertTrue(submittedA, "sampleAndSubmit must succeed for admitted Instance A");
        assertEquals(costA, consumerA.vertexCount, "Admitted instance must have submitted == reserved");
        assertEquals(consumerA.vertexCount, quality.stats().reservedVertices(), "Submitted must match reserved");

        // Verify every vertex of admitted instance is inside instanceA's bounds
        RenderBounds boundsA = new RenderBounds();
        boundsA.sample(instanceA, 1.0f);
        for (double[] v : consumerA.vertices) {
            assertTrue(v[0] >= boundsA.minX() - 1e-4 && v[0] <= boundsA.maxX() + 1e-4, "Vertex X inside bounds: " + v[0]);
            assertTrue(v[1] >= boundsA.minY() - 1e-4 && v[1] <= boundsA.maxY() + 1e-4, "Vertex Y inside bounds: " + v[1]);
            assertTrue(v[2] >= boundsA.minZ() - 1e-4 && v[2] <= boundsA.maxZ() + 1e-4, "Vertex Z inside bounds: " + v[2]);
        }

        // Rejected instance: sampleAndSubmit must return false and emit exactly 0 vertices!
        TestPointsConsumer consumerB = new TestPointsConsumer();
        boolean submittedB = ProceduralMeshRenderer.sampleAndSubmit(renderer, consumerB, instanceB, 0,
                sampleViewB, identity, Vec3.ZERO, new Matrix4f(), quality, false);
        assertFalse(submittedB, "sampleAndSubmit must return false for budget-rejected Instance B");
        assertEquals(0, consumerB.vertexCount, "Budget-rejected instance must emit exactly 0 vertices");

        instanceA.stop();
        instanceB.stop();
    }

    // =========================================================================
    // Suite 6: Geometry Spec Mismatch Rejection & Runtime Manager Integration
    // =========================================================================

    @Test
    @DisplayName("Suite 6: Geometry spec mismatch rejection and runtime manager integration")
    void suite6_geometrySpecMismatchRejectionAndManagerIntegration() {
        var cache = VdfDefinitionRegistry.INSTANCE.proceduralMeshCache();

        // Part A: Single geometry mismatch rejection
        String json1 = metaballJson("runrender:mismatch_test", 0.0, 1.0, "ALPHA", 16);
        var id = ResourceLocation.parse("runrender:mismatch_test");
        var def1 = VdfLoader.load(json1);

        long epoch1 = VdfDefinitionRegistry.prepareEpochForTest();
        var snap1 = VdfDefinitionRegistry.bindProceduralMeshesForTest(Map.of(id, def1), Map.of(), epoch1, epoch1, cache);
        var pub1 = VdfDefinitionRegistry.applyCustomMeshSnapshot(snap1, snap1, originalSnapshot);
        VdfDefinitionRegistry.applyForTest(pub1);

        // 1. Play valid definition via VdfRuntimeManager
        var inst1 = VdfRuntimeManager.INSTANCE.playDefinition(
                pub1.definitions().get(id), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 401L);
        assertNotNull(inst1, "Manager must successfully play valid definition");
        var binding1 = inst1.pinnedProceduralMesh("g_meta");
        assertNotNull(binding1);
        assertEquals(1, cache.pinCount(binding1.cacheKey()), "Mesh must be pinned once in registry cache");

        // 2. Create modified definition with same ID but different geometry spec (radius 5.0 instead of 1.0)
        String json2 = metaballJson("runrender:mismatch_test", 0.0, 5.0, "ALPHA", 16);
        var def2 = VdfLoader.load(json2);

        // 3. Manager.playDefinition must reject modified definition due to geometry mismatch
        var managerError = assertThrows(IllegalArgumentException.class, () -> {
            VdfRuntimeManager.INSTANCE.playDefinition(def2, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 402L);
        }, "Manager.playDefinition must reject mismatched geometry spec");
        assertTrue(managerError.getMessage().contains("mismatch"),
                "Diagnostic must report geometry mismatch: " + managerError.getMessage());

        // Verify old mesh pin count did NOT increase
        assertEquals(1, cache.pinCount(binding1.cacheKey()), "Old mesh must not be pinned by rejected play");

        // 4. Direct VdfInstance construction with mismatched spec must also throw IllegalStateException
        var instError = assertThrows(IllegalStateException.class, () -> {
            new VdfInstance(def2, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 403L,
                    null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET, null, null, pub1, cache);
        }, "Direct VdfInstance constructor must reject mismatched geometry spec");
        assertTrue(instError.getMessage().contains("mismatch"),
                "Instance diagnostic must report geometry mismatch: " + instError.getMessage());

        inst1.stop();
        assertEquals(0, cache.pinCount(binding1.cacheKey()), "Pin count must drop to 0 after stop");

        // Part B: Two-geometry definition failure atomicity & pin leak prevention
        // Verify that if geometry 2 mismatches, geometry 1 is never leaked in cache
        var idTwo = ResourceLocation.parse("runrender:two_geom_test");
        String jsonValidTwo = twoGeometryMetaballJson("runrender:two_geom_test", 1.0, 1.5, 16);
        var defValidTwo = VdfLoader.load(jsonValidTwo);

        long epochTwo = VdfDefinitionRegistry.prepareEpochForTest();
        var snapTwo = VdfDefinitionRegistry.bindProceduralMeshesForTest(Map.of(idTwo, defValidTwo), Map.of(), epochTwo, epochTwo, cache);
        var pubTwo = VdfDefinitionRegistry.applyCustomMeshSnapshot(snapTwo, snapTwo, originalSnapshot);
        VdfDefinitionRegistry.applyForTest(pubTwo);

        var bindingFirst = pubTwo.proceduralMesh(idTwo, "g_first");
        var bindingSecond = pubTwo.proceduralMesh(idTwo, "g_second");
        assertNotNull(bindingFirst, "g_first must be bound");
        assertNotNull(bindingSecond, "g_second must be bound");
        assertEquals(0, cache.pinCount(bindingFirst.cacheKey()), "Initial pin count for g_first must be 0");
        assertEquals(0, cache.pinCount(bindingSecond.cacheKey()), "Initial pin count for g_second must be 0");

        // Create definition where g_first matches (radius 1.0) but g_second mismatches (radius 5.0 instead of 1.5)
        String jsonMismatchSecond = twoGeometryMetaballJson("runrender:two_geom_test", 1.0, 5.0, 16);
        var defMismatchSecond = VdfLoader.load(jsonMismatchSecond);

        // B1. Direct constructor failure from 0 pins: g_first must NOT leak to pin=1!
        var directErrorFromZero = assertThrows(IllegalStateException.class, () -> {
            new VdfInstance(defMismatchSecond, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 404L,
                    null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET, null, null, pubTwo, cache);
        }, "Direct constructor must reject definition with mismatched second geometry");
        assertTrue(directErrorFromZero.getMessage().contains("mismatch"));
        assertEquals(0, cache.pinCount(bindingFirst.cacheKey()),
                "Pin count for g_first must remain 0 on constructor failure (no leak)");
        assertEquals(0, cache.pinCount(bindingSecond.cacheKey()),
                "Pin count for g_second must remain 0 on constructor failure");

        // B2. Play valid two-geometry definition via manager: pins increase to 1
        var instValidTwo = VdfRuntimeManager.INSTANCE.playDefinition(
                pubTwo.definitions().get(idTwo), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 405L);
        assertNotNull(instValidTwo);
        assertEquals(1, cache.pinCount(bindingFirst.cacheKey()), "Pin count for g_first must be 1 when active");
        assertEquals(1, cache.pinCount(bindingSecond.cacheKey()), "Pin count for g_second must be 1 when active");
        int managerActiveBefore = VdfRuntimeManager.INSTANCE.activeCount();

        // B3. Manager.playDefinition failure: pin count must NOT increase from 1 to 2!
        var managerTwoError = assertThrows(IllegalArgumentException.class, () -> {
            VdfRuntimeManager.INSTANCE.playDefinition(defMismatchSecond, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 406L);
        }, "Manager must reject definition with mismatched second geometry");
        assertTrue(managerTwoError.getMessage().contains("mismatch"));
        assertEquals(1, cache.pinCount(bindingFirst.cacheKey()),
                "Pin count for g_first must remain 1 on manager play failure (no leak from 1 to 2)");
        assertEquals(1, cache.pinCount(bindingSecond.cacheKey()),
                "Pin count for g_second must remain 1 on manager play failure");
        assertEquals(managerActiveBefore, VdfRuntimeManager.INSTANCE.activeCount(),
                "Active count in manager must remain unchanged");

        // B4. Direct constructor failure while an instance is active: pin count must remain 1 (not 2)
        var directErrorWhileActive = assertThrows(IllegalStateException.class, () -> {
            new VdfInstance(defMismatchSecond, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 407L,
                    null, dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET, null, null, pubTwo, cache);
        }, "Direct constructor must reject definition with mismatched second geometry while active");
        assertTrue(directErrorWhileActive.getMessage().contains("mismatch"));
        assertEquals(1, cache.pinCount(bindingFirst.cacheKey()),
                "Pin count for g_first must remain 1 on direct constructor failure while active");
        assertEquals(1, cache.pinCount(bindingSecond.cacheKey()),
                "Pin count for g_second must remain 1 on direct constructor failure while active");

        // B5. Stopping valid instance must drop pins cleanly to 0
        instValidTwo.stop();
        assertEquals(0, cache.pinCount(bindingFirst.cacheKey()), "Pin count for g_first must drop to 0 after stop");
        assertEquals(0, cache.pinCount(bindingSecond.cacheKey()), "Pin count for g_second must drop to 0 after stop");
    }
}
