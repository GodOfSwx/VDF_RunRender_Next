package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

public class ClothDynamicsTest {

    @Test
    void pinningModesAndGravitySimulation() {
        int w = 5;
        int h = 5;
        var gravity = new Model.Vec3(0, -9.81, 0);

        // 1. TOP_EDGE pinning: top row remains fixed, bottom row drops under gravity
        var topEdgeSpec = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                0.0, 0.0,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );
        var solverTopEdge = new XpbdClothSolver(topEdgeSpec);
        solverTopEdge.setAnchor(0, 5.0, 0);

        for (int i = 0; i < 60; i++) {
            solverTopEdge.step(1.0 / 60.0);
        }

        // Row 0 nodes should stay at y = 5.0
        for (int x = 0; x < w; x++) {
            int idx = x;
            assertEquals(5.0, solverTopEdge.positions[idx * 3 + 1], 1e-4, "Top row y should remain fixed at anchor");
        }
        // Bottom row nodes should have fallen (y < 5.0)
        for (int x = 0; x < w; x++) {
            int idx = (h - 1) * w + x;
            assertTrue(solverTopEdge.positions[idx * 3 + 1] < 4.5, "Bottom row y should have fallen");
        }

        // 2. TOP_CORNERS pinning: corners stay fixed at anchor, middle nodes sag
        var topCornersSpec = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                0.0, 0.0,
                ClothSpec.PinningMode.TOP_CORNERS,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );
        var solverTopCorners = new XpbdClothSolver(topCornersSpec);
        solverTopCorners.setAnchor(0, 5.0, 0);

        for (int i = 0; i < 60; i++) {
            solverTopCorners.step(1.0 / 60.0);
        }

        // Top-left (0,0) and Top-right (w-1,0) remain at 5.0
        assertEquals(5.0, solverTopCorners.positions[0 * 3 + 1], 1e-4, "Top-left corner fixed");
        assertEquals(5.0, solverTopCorners.positions[(w - 1) * 3 + 1], 1e-4, "Top-right corner fixed");
        // Center node of top row (x = 2, y = 0) sags slightly
        int topMidIdx = w / 2;
        assertTrue(solverTopCorners.positions[topMidIdx * 3 + 1] < 5.0, "Top middle node sags under gravity");

        // 3. NONE pinning: entire cloth falls together
        var noneSpec = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                0.0, 0.0,
                ClothSpec.PinningMode.NONE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );
        var solverNone = new XpbdClothSolver(noneSpec);
        solverNone.setAnchor(0, 5.0, 0);

        for (int i = 0; i < 60; i++) {
            solverNone.step(1.0 / 60.0);
        }

        for (int n = 0; n < w * h; n++) {
            assertTrue(solverNone.positions[n * 3 + 1] < 4.5, "Unpinned nodes must all fall");
        }
    }

    @Test
    void meshBufferTopologyAndZeroAllocUpdates() {
        int w = 4;
        int h = 3;
        var buffer = new ClothMeshBuffer(w, h);

        assertEquals(12, buffer.vertexCount);
        assertEquals(2 * (w - 1) * (h - 1), buffer.triangleCount); // 2 * 3 * 2 = 12 triangles
        assertEquals(12 * 3, buffer.indices.length); // 36 indices

        // UV checks: (0,0) -> (0,0), (w-1, h-1) -> (1,1)
        assertEquals(0.0f, buffer.uvs[0], 1e-6f);
        assertEquals(0.0f, buffer.uvs[1], 1e-6f);
        assertEquals(1.0f, buffer.uvs[(12 - 1) * 2], 1e-6f);
        assertEquals(1.0f, buffer.uvs[(12 - 1) * 2 + 1], 1e-6f);

        // Update positions & normals
        double[] pos = new double[12 * 3];
        double[] norm = new double[12 * 3];
        for (int i = 0; i < 12; i++) {
            pos[i * 3] = i;
            pos[i * 3 + 1] = i * 2;
            pos[i * 3 + 2] = i * 3;
            norm[i * 3 + 1] = 1.0;
        }

        buffer.update(pos, norm);

        assertEquals(5.0f, buffer.positions[5 * 3], 1e-5f);
        assertEquals(10.0f, buffer.positions[5 * 3 + 1], 1e-5f);
        assertEquals(15.0f, buffer.positions[5 * 3 + 2], 1e-5f);
        assertEquals(1.0f, buffer.normals[5 * 3 + 1], 1e-5f);
    }

    @Test
    void aerodynamicWindAndLiftDeflection() {
        int w = 6;
        int h = 6;
        var gravity = new Model.Vec3(0, -9.81, 0);

        var windField = new ParticleForceField(
                ParticleForceFieldType.WIND,
                Vec3.ZERO,
                new Vec3(0, 0, 1),
                50.0, 15.0
        );

        var specCalm = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                1.0, 0.5,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );

        var specWind = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                1.0, 0.5,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(windField), List.of()
        );

        var solverCalm = new XpbdClothSolver(specCalm);
        var solverWind = new XpbdClothSolver(specWind);
        solverCalm.setAnchor(0, 5, 0);
        solverWind.setAnchor(0, 5, 0);

        for (int i = 0; i < 90; i++) {
            solverCalm.step(1.0 / 60.0);
            solverWind.step(1.0 / 60.0);
        }

        int bottomCenterIdx = (h - 1) * w + (w / 2);
        double calmZ = solverCalm.positions[bottomCenterIdx * 3 + 2];
        double windZ = solverWind.positions[bottomCenterIdx * 3 + 2];

        // Cloth with +Z wind must be blown forward (+Z direction)
        assertTrue(windZ > 0.3, "Wind in +Z should deflect cloth forward: actual Z = " + windZ);
        assertTrue(windZ > calmZ + 0.2, "Wind cloth Z (" + windZ + ") should significantly exceed calm cloth Z (" + calmZ + ")");
    }

    @Test
    void stretchShearBendingPreservesSurfaceIntegrity() {
        int w = 5;
        int h = 5;
        var gravity = new Model.Vec3(0, -9.81, 0);

        var specStiff = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 24,
                0.0, 0.0, 0.001, 1.0,
                0.0, 0.0,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );

        var solverStiff = new XpbdClothSolver(specStiff);
        solverStiff.setAnchor(0, 5, 0);

        for (int i = 0; i < 60; i++) {
            solverStiff.step(1.0 / 60.0);
        }

        // Check horizontal edge distances along row 0 and row 1
        double restDx = 2.0 / (w - 1);
        for (int x = 0; x < w - 1; x++) {
            int n0 = 1 * w + x;
            int n1 = 1 * w + x + 1;
            double dx = solverStiff.positions[n1 * 3] - solverStiff.positions[n0 * 3];
            double dy = solverStiff.positions[n1 * 3 + 1] - solverStiff.positions[n0 * 3 + 1];
            double dz = solverStiff.positions[n1 * 3 + 2] - solverStiff.positions[n0 * 3 + 2];
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            assertEquals(restDx, dist, 0.05, "Horizontal edge distance should stay close to rest length under stiff constraint");
        }
    }

    @Test
    void analyticalCollidersPreventClothClipping() {
        int w = 7;
        int h = 7;
        var gravity = new Model.Vec3(0, -9.81, 0);

        // Sphere obstacle placed right under the center of the falling cloth
        var sphereCollider = AnalyticalCollider.sphere(new Model.Vec3(0, 3.5, 0), 0.7, 0.3, 0.0);
        // Floor plane collider at y = 2.5
        var planeCollider = AnalyticalCollider.plane(new Model.Vec3(0, 2.5, 0), new Model.Vec3(0, 1, 0), 0.4, 0.0);

        var specWithColliders = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 20,
                0.0, 0.005, 0.02, 1.0,
                0.0, 0.0,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(),
                List.of(sphereCollider, planeCollider)
        );

        var solver = new XpbdClothSolver(specWithColliders);
        solver.setAnchor(0, 5.0, 0);

        for (int i = 0; i < 90; i++) {
            solver.step(1.0 / 60.0);
        }

        // Verify no vertex penetrates inside the sphere
        for (int n = 0; n < w * h; n++) {
            double px = solver.positions[n * 3];
            double py = solver.positions[n * 3 + 1];
            double pz = solver.positions[n * 3 + 2];

            double distToSphere = Math.sqrt(px * px + (py - 3.5) * (py - 3.5) + pz * pz);
            assertTrue(distToSphere >= 0.7 - 1e-4,
                    "Vertex " + n + " penetrated sphere collider: dist=" + distToSphere + " < radius=" + 0.7);

            // Verify no vertex penetrates below floor plane
            assertTrue(py >= 2.5 - 1e-4,
                    "Vertex " + n + " penetrated floor plane collider: py=" + py + " < plane_y=" + 2.5);
        }
    }

    @Test
    void saveAndRestoreStateDeterminism() {
        int w = 5;
        int h = 5;
        var gravity = new Model.Vec3(0, -9.81, 0);
        var spec = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                0.5, 0.2,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                gravity,
                List.of(), List.of()
        );

        var solver = new XpbdClothSolver(spec);
        solver.setAnchor(0.5, 4.0, -0.2);

        // Step 30 frames
        for (int i = 0; i < 30; i++) {
            solver.step(1.0 / 60.0);
        }

        // Save state checkpoint
        var checkpoint = solver.saveState();

        // Step 30 more frames -> trajectory A
        for (int i = 0; i < 30; i++) {
            solver.step(1.0 / 60.0);
        }
        double[] posA = solver.positions.clone();
        double[] velA = solver.velocities.clone();

        // Restore checkpoint
        solver.restoreState(checkpoint);

        // Step 30 frames again -> trajectory B
        for (int i = 0; i < 30; i++) {
            solver.step(1.0 / 60.0);
        }
        double[] posB = solver.positions;
        double[] velB = solver.velocities;

        assertArrayEquals(posA, posB, 1e-12, "Cloth positions after restore must be bit-identical");
        assertArrayEquals(velA, velB, 1e-12, "Cloth velocities after restore must be bit-identical");
    }

    @Test
    void zeroHeapAllocationDuringClothSimulation() {
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation tracking is unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();

        int w = 6;
        int h = 6;
        var wind = new ParticleForceField(
                ParticleForceFieldType.WIND,
                Vec3.ZERO,
                new Vec3(1, 0, 0),
                50.0, 5.0
        );
        var sphere = AnalyticalCollider.sphere(new Model.Vec3(0, 3, 0), 0.5, 0.2, 0.0);
        var spec = new ClothSpec(
                w, h, 2.0, 2.0, 1.0, 16,
                0.0, 0.01, 0.05, 0.5,
                0.8, 0.3,
                ClothSpec.PinningMode.TOP_EDGE,
                new Model.Vec3(0, 0, 1),
                new Model.Vec3(0, -9.81, 0),
                List.of(wind),
                List.of(sphere)
        );

        var solver = new XpbdClothSolver(spec);
        solver.setAnchor(0, 4.0, 0);
        var meshBuffer = new ClothMeshBuffer(w, h);

        // JIT Warmup
        for (int i = 0; i < 10000; i++) {
            solver.step(1.0 / 60.0);
            meshBuffer.update(solver.positions, solver.normals);
        }

        // Measure allocated bytes
        long before = bean.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 5000; i++) {
            solver.step(1.0 / 60.0);
            meshBuffer.update(solver.positions, solver.normals);
        }
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        assertEquals(0, allocated, "XPBD cloth solver and mesh buffer update must not allocate on heap during simulation ticks");
    }

    @Test
    void clothSpecParsingAndValidation() {
        var jsonValid = JsonParser.parseString("""
                {
                    "grid_width": 8,
                    "grid_height": 8,
                    "width": 1.5,
                    "height": 2.0,
                    "mass": 0.8,
                    "iterations": 12,
                    "stretch_compliance": 0.001,
                    "shear_compliance": 0.002,
                    "bend_compliance": 0.01,
                    "damping": 0.5,
                    "drag": 0.4,
                    "lift": 0.1,
                    "pinning": "TOP_CORNERS",
                    "direction": [0, 0, 1],
                    "acceleration": [0, -9.81, 0]
                }
                """).getAsJsonObject();

        var spec = ClothSpec.parse(jsonValid);
        assertEquals(8, spec.gridWidth());
        assertEquals(8, spec.gridHeight());
        assertEquals(1.5, spec.width(), 1e-6);
        assertEquals(2.0, spec.height(), 1e-6);
        assertEquals(0.8, spec.mass(), 1e-6);
        assertEquals(12, spec.iterations());
        assertEquals(ClothSpec.PinningMode.TOP_CORNERS, spec.pinning());

        // Validation failures
        assertThrows(CoreException.class, () -> ClothSpec.parse(
                JsonParser.parseString("{\"grid_width\": 1, \"grid_height\": 4, \"width\": 1, \"height\": 1}").getAsJsonObject()));
        assertThrows(CoreException.class, () -> ClothSpec.parse(
                JsonParser.parseString("{\"grid_width\": 70, \"grid_height\": 4, \"width\": 1, \"height\": 1}").getAsJsonObject()));
        assertThrows(CoreException.class, () -> ClothSpec.parse(
                JsonParser.parseString("{\"grid_width\": 4, \"grid_height\": 4, \"width\": -1, \"height\": 1}").getAsJsonObject()));
        assertThrows(CoreException.class, () -> ClothSpec.parse(
                JsonParser.parseString("{\"grid_width\": 4, \"grid_height\": 4, \"width\": 1, \"height\": 1, \"mass\": 0}").getAsJsonObject()));
        assertThrows(CoreException.class, () -> ClothSpec.parse(
                JsonParser.parseString("{\"grid_width\": 4, \"grid_height\": 4, \"width\": 1, \"height\": 1, \"pinning\": \"UNKNOWN\"}").getAsJsonObject()));
    }

    @Test
    void shippedDemoLoadsAndRequiresIrV19() throws Exception {
        var vdf = VdfLoader.load(Files.readString(Path.of("examples/cloth_dynamics.vdf.json")));
        assertEquals(1, vdf.components().size());

        // 1. toIrJson must export irVersion 19
        var irJson = CoreCompiler.toIrJson(vdf);
        var parsedIr = JsonParser.parseString(irJson).getAsJsonObject();
        assertEquals(19, parsedIr.get("irVersion").getAsInt(), "Cloth definition must require Core IR v19");

        // 2. analyze against target with irVersion < 19 (e.g. 18) must report ir:v19 UNSUPPORTED
        String caps = Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        var capV18 = CoreCompiler.loadCapabilities(caps.replaceAll("\"irVersion\": \\d+", "\"irVersion\": 18"));
        var entriesV18 = CoreCompiler.analyze(vdf, capV18);
        assertTrue(entriesV18.stream().anyMatch(e -> "ir:v19".equals(e.feature()) && "UNSUPPORTED".equals(e.status())),
                "Target with irVersion 18 must report ir:v19 UNSUPPORTED");

        // 3. analyze against target declaring irVersion 19 must succeed
        var capV19 = CoreCompiler.loadCapabilities(caps);
        var entriesV19 = CoreCompiler.analyze(vdf, capV19);
        assertFalse(entriesV19.stream().anyMatch(e -> "ir:v19".equals(e.feature())),
                "Target declaring irVersion 19 must support cloth IR");
        assertFalse(entriesV19.stream().anyMatch(e -> "UNSUPPORTED".equals(e.status())),
                "All capabilities for cloth demo should be supported");
    }
}
