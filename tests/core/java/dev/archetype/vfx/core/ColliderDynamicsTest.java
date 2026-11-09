package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ColliderDynamicsTest {

    private static RodSpec rodWithColliders(double friction, List<AnalyticalCollider> colliders) {
        return new RodSpec(
                16, 4.0, 1.0, 24,
                0.0, 0.001, 0.001, 0.0,
                1.0, 0.0, 1.0,
                new Model.Vec3(0, -1, 0),
                new Model.Vec3(0, -9.81, 0),
                List.of(),
                colliders
        );
    }

    @Test
    void planeCollisionClampsRodNodesAboveFloor() {
        var plane = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.5, 0.0);
        // Anchor at (0, 1, 0), direction (1, 0, 0) horizontal, length 2.0.
        // As gravity pulls it down, it swings down and drapes on the plane at y=0.
        var spec = new RodSpec(
                12, 2.0, 1.0, 24,
                0.0, 0.01, 0.001, 0.0,
                1.0, 0.0, 2.0,
                new Model.Vec3(1, 0, 0),
                new Model.Vec3(0, -9.81, 0),
                List.of(),
                List.of(plane)
        );
        var solver = new XpbdRodSolver(spec);
        solver.setAnchor(0, 1, 0);

        for (int step = 0; step < 180; step++) {
            solver.step(1.0 / 60.0);
        }

        for (int i = 0; i < spec.nodes(); i++) {
            double y = solver.positions[i * 3 + 1];
            assertTrue(y >= -1e-5, "Node " + i + " penetrated floor: y = " + y);
        }

        // Rod tip rests directly on the ground plane (y approx 0)
        double tipY = solver.positions[(spec.nodes() - 1) * 3 + 1];
        assertEquals(0.0, tipY, 0.05, "Rod tip should rest on the ground");
    }

    @Test
    void coulombFrictionStickAndSlipOnRodNodes() {
        var planeHighFriction = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.8, 0.0);
        var planeFrictionless = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.0, 0.0);

        // Direct test of Coulomb static stick vs slip
        double[] posStatic = new double[]{0.02, -0.05, 0.0};
        double[] prevStatic = new double[]{0.0, 0.0, 0.0};
        // Penetration depth = 0.05. maxFriction = 0.8 * 0.05 = 0.04. Lateral displacement = 0.02 <= 0.04 -> static friction holds!
        planeHighFriction.resolveXpbd(posStatic, prevStatic, 0);
        assertEquals(0.0, posStatic[1], 1e-9, "Plane collision corrects y to 0");
        assertEquals(0.0, posStatic[0], 1e-9, "Static friction clamps lateral motion to previous X");

        // Dynamic slip: lateral displacement = 0.10 > maxFriction (0.04) -> slips with damping
        double[] posSlip = new double[]{0.10, -0.05, 0.0};
        double[] prevSlip = new double[]{0.0, 0.0, 0.0};
        planeHighFriction.resolveXpbd(posSlip, prevSlip, 0);
        assertEquals(0.0, posSlip[1], 1e-9);
        assertEquals(0.06, posSlip[0], 1e-6, "Dynamic friction reduces slip by maxFriction (0.10 - 0.04 = 0.06)");

        // Frictionless: lateral displacement unchanged
        double[] posNoFriction = new double[]{0.10, -0.05, 0.0};
        double[] prevNoFriction = new double[]{0.0, 0.0, 0.0};
        planeFrictionless.resolveXpbd(posNoFriction, prevNoFriction, 0);
        assertEquals(0.0, posNoFriction[1], 1e-9);
        assertEquals(0.10, posNoFriction[0], 1e-9, "Frictionless plane preserves lateral slip");
    }

    @Test
    void rodFrictionReducesLateralSlidingInSimulation() {
        var frictionlessPlane = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.0, 0.0);
        var highFrictionPlane = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.9, 0.0);

        // Wind pushing laterally in +Z direction
        var lateralWind = List.of(new Model.ParticleForceField(
                Model.ParticleForceFieldType.WIND,
                Model.Vec3.ZERO,
                new Model.Vec3(0, 0, 1),
                64,
                2.0
        ));

        var specNoFriction = new RodSpec(
                10, 2.0, 1.0, 20,
                0.0, 0.01, 0.001, 0.0,
                1.0, 0.0, 2.0,
                new Model.Vec3(1, 0, 0),
                new Model.Vec3(0, -9.81, 0),
                lateralWind,
                List.of(frictionlessPlane)
        );

        var specFriction = new RodSpec(
                10, 2.0, 1.0, 20,
                0.0, 0.01, 0.001, 0.0,
                1.0, 0.0, 2.0,
                new Model.Vec3(1, 0, 0),
                new Model.Vec3(0, -9.81, 0),
                lateralWind,
                List.of(highFrictionPlane)
        );

        var solverNoFriction = new XpbdRodSolver(specNoFriction);
        var solverFriction = new XpbdRodSolver(specFriction);
        solverNoFriction.setAnchor(0, 0.5, 0);
        solverFriction.setAnchor(0, 0.5, 0);

        for (int i = 0; i < 90; i++) {
            solverNoFriction.step(1.0 / 60.0);
            solverFriction.step(1.0 / 60.0);
        }

        double tipZNoFriction = solverNoFriction.positions[(specNoFriction.nodes() - 1) * 3 + 2];
        double tipZFriction = solverFriction.positions[(specFriction.nodes() - 1) * 3 + 2];

        assertTrue(tipZFriction < tipZNoFriction,
                "Friction should impede lateral sliding: friction tipZ=" + tipZFriction + ", no-friction tipZ=" + tipZNoFriction);
    }

    @Test
    void sphereDeflectsRodNodes() {
        double sphereRadius = 1.2;
        var sphereCenter = new Model.Vec3(0, 1.5, 0);
        var sphere = AnalyticalCollider.sphere(sphereCenter, sphereRadius, 0.2, 0.0);

        var spec = rodWithColliders(0.2, List.of(sphere));
        var solver = new XpbdRodSolver(spec);
        solver.setAnchor(0, 3.5, 0); // Anchor directly above sphere

        for (int step = 0; step < 120; step++) {
            solver.step(1.0 / 60.0);
        }

        for (int i = 0; i < spec.nodes(); i++) {
            double px = solver.positions[i * 3];
            double py = solver.positions[i * 3 + 1];
            double pz = solver.positions[i * 3 + 2];
            double dist = Math.hypot(Math.hypot(px - sphereCenter.x(), py - sphereCenter.y()), pz - sphereCenter.z());
            assertTrue(dist >= sphereRadius - 0.05,
                    "Node " + i + " penetrated sphere: dist = " + dist + ", radius = " + sphereRadius);
        }
    }

    @Test
    void capsuleDeflectsRodNodes() {
        double capRadius = 0.8;
        var capStart = new Model.Vec3(-2, 1.5, 0);
        var capEnd = new Model.Vec3(2, 1.5, 0);
        var capsule = AnalyticalCollider.capsule(capStart, capEnd, capRadius, 0.2, 0.0);

        var spec = rodWithColliders(0.2, List.of(capsule));
        var solver = new XpbdRodSolver(spec);
        solver.setAnchor(0, 3.0, 0);

        for (int step = 0; step < 120; step++) {
            solver.step(1.0 / 60.0);
        }

        for (int i = 0; i < spec.nodes(); i++) {
            double px = solver.positions[i * 3];
            double py = solver.positions[i * 3 + 1];
            double pz = solver.positions[i * 3 + 2];
            // Distance to segment
            double vx = capEnd.x() - capStart.x(), vy = capEnd.y() - capStart.y(), vz = capEnd.z() - capStart.z();
            double vLenSq = vx * vx + vy * vy + vz * vz;
            double t = Math.clamp(((px - capStart.x()) * vx + (py - capStart.y()) * vy + (pz - capStart.z()) * vz) / vLenSq, 0.0, 1.0);
            double cx = capStart.x() + t * vx, cy = capStart.y() + t * vy, cz = capStart.z() + t * vz;
            double dist = Math.hypot(Math.hypot(px - cx, py - cy), pz - cz);
            assertTrue(dist >= capRadius - 0.05,
                    "Node " + i + " penetrated capsule: dist = " + dist + ", radius = " + capRadius);
        }
    }

    @Test
    void gpuParticlePlaneBounceAndRestitution() {
        var planeBouncy = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.2, 0.8);
        var pool = new GpuParticleBuffer(16);
        pool.aliveCount = 1;
        // Particle slightly above ground moving fast downwards
        pool.posX[0] = 0; pool.posY[0] = 0.2f; pool.posZ[0] = 0;
        pool.velX[0] = 2.0f; pool.velY[0] = -10.0f; pool.velZ[0] = 0;
        pool.age[0] = 0; pool.lifetime[0] = 5.0f;
        pool.baseAlpha[0] = 1.0f; pool.baseSize[0] = 0.2f;

        var geom = new Model.GpuParticleGeometry(
                16, Model.ParticleSpawnShape.POINT, Model.ParticleFacing.CAMERA,
                1.0, 2.0, Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO,
                0.0, 0.0, 0.0, 0.0,
                null, null, null, 0L, Model.ParticleSilhouette.TEXTURE,
                null, null, null, null, null,
                List.of(planeBouncy)
        );

        var sim = new GpuParticleSimulator(geom);
        // Step dt = 0.05s. Free motion would put pos y at 0.2 - 0.5 = -0.3.
        sim.step(pool, 0.05f, 0.05f);

        assertTrue(pool.posY[0] >= 0, "Particle position must be clamped above ground: " + pool.posY[0]);
        // Restitution 0.8 should reflect normal velocity: velY should be positive ~ +8.0
        assertTrue(pool.velY[0] > 0, "Particle velY should be reflected positive, was " + pool.velY[0]);
        assertEquals(8.0f, pool.velY[0], 0.5f, "Particle velY restitution bounce");
        // Tangential velocity velX should be damped by friction
        assertTrue(pool.velX[0] < 2.0f, "Particle tangential speed should be damped by friction: " + pool.velX[0]);
    }

    @Test
    void gpuParticleSphereDeflection() {
        var sphere = AnalyticalCollider.sphere(new Model.Vec3(0, 0, 5), 2.0, 0.1, 0.5);
        var pool = new GpuParticleBuffer(16);
        pool.aliveCount = 1;
        pool.posX[0] = 0; pool.posY[0] = 0; pool.posZ[0] = 4.0f; // Inside sphere if radius=2 at (0,0,5)
        pool.velX[0] = 0; pool.velY[0] = 0; pool.velZ[0] = 5.0f;
        pool.age[0] = 0; pool.lifetime[0] = 5.0f;
        pool.baseAlpha[0] = 1.0f; pool.baseSize[0] = 0.2f;

        var geom = new Model.GpuParticleGeometry(
                16, Model.ParticleSpawnShape.POINT, Model.ParticleFacing.CAMERA,
                1.0, 2.0, Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO,
                0.0, 0.0, 0.0, 0.0,
                null, null, null, 0L, Model.ParticleSilhouette.TEXTURE,
                null, null, null, null, null,
                List.of(sphere)
        );

        var sim = new GpuParticleSimulator(geom);
        sim.step(pool, 0.02f, 0.02f);

        double dist = Math.hypot(Math.hypot(pool.posX[0], pool.posY[0]), pool.posZ[0] - 5.0);
        assertTrue(dist >= 2.0 - 1e-4, "Particle should be pushed outside sphere surface: dist = " + dist);
    }

    @Test
    void compilerRequiresV18ForColliders() throws Exception {
        var planeJson = "{\"type\":\"PLANE\",\"point\":[0,0,0],\"normal\":[0,1,0],\"friction\":0.5,\"restitution\":0.1}";
        String vdfWithRodColliders = """
          {"vdf_version":1,"id":"test:v18_rod","paths":[],
          "geometries":[{"id":"ribbon","kind":"RIBBON","rod":{"nodes":12,"length":3,"colliders":[%s]}}],
          "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
          "components":[{"id":"c","role":"CORE","geometry":"ribbon","material":"m","emission":{"burst_count":1,"element_lifetime_seconds":2},"drivers":[]}],
          "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
          """.formatted(planeJson);

        var def = VdfLoader.load(vdfWithRodColliders);
        String irJson = CoreCompiler.toIrJson(def);
        int irVersion = JsonParser.parseString(irJson).getAsJsonObject().get("irVersion").getAsInt();
        assertEquals(18, irVersion, "Definition with colliders must require Core IR v18");

        String caps = Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));

        // Target declaring IR v17 must fail analyze with ir:v18 UNSUPPORTED
        var capV17 = CoreCompiler.loadCapabilities(caps.replaceAll("\"irVersion\": \\d+", "\"irVersion\": 17"));
        var entriesV17 = CoreCompiler.analyze(def, capV17);
        assertTrue(entriesV17.stream().anyMatch(e -> "ir:v18".equals(e.feature()) && "UNSUPPORTED".equals(e.status())));

        // Target declaring IR v18 must succeed
        var capV18 = CoreCompiler.loadCapabilities(caps);
        var entriesV18 = CoreCompiler.analyze(def, capV18);
        assertFalse(entriesV18.stream().anyMatch(e -> "ir:v18".equals(e.feature())));
    }

    @Test
    void zeroHeapAllocationDuringColliderSim() {
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();

        var plane = AnalyticalCollider.plane(new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 0.3, 0.2);
        var sphere = AnalyticalCollider.sphere(new Model.Vec3(0, 1, 0), 1.0, 0.2, 0.0);
        var capsule = AnalyticalCollider.capsule(new Model.Vec3(-1, 0, 0), new Model.Vec3(1, 0, 0), 0.5, 0.2, 0.1);
        var colliders = List.of(plane, sphere, capsule);

        var spec = rodWithColliders(0.3, colliders);
        var solver = new XpbdRodSolver(spec);
        solver.setAnchor(0, 2, 0);

        var pool = new GpuParticleBuffer(16);
        pool.aliveCount = 4;
        for (int i = 0; i < 4; i++) {
            pool.posX[i] = i * 0.2f; pool.posY[i] = 0.5f; pool.posZ[i] = 0;
            pool.velX[i] = 1.0f; pool.velY[i] = -2.0f; pool.velZ[i] = 0;
            pool.lifetime[i] = 10.0f;
        }

        int colCount = colliders.size();

        // Warmup JIT
        for (int i = 0; i < 10000; i++) {
            solver.step(1.0 / 60.0);
            for (int c = 0; c < colCount; c++) {
                AnalyticalCollider col = colliders.get(c);
                for (int p = 0; p < pool.aliveCount; p++) {
                    col.resolveParticle(pool, p, 1.0f / 60.0f);
                }
            }
        }

        // Measure allocated memory
        long before = bean.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 5000; i++) {
            solver.step(1.0 / 60.0);
            for (int c = 0; c < colCount; c++) {
                AnalyticalCollider col = colliders.get(c);
                for (int p = 0; p < pool.aliveCount; p++) {
                    col.resolveParticle(pool, p, 1.0f / 60.0f);
                }
            }
        }
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        assertEquals(0, allocated, "Collider hot path must not allocate on heap during simulation ticks");
    }

    @Test
    void parserAndValidation() {
        var planeJson = JsonParser.parseString("{\"type\":\"PLANE\",\"point\":[0,1,0],\"normal\":[0,1,0],\"friction\":0.3,\"restitution\":0.4}").getAsJsonObject();
        var p = AnalyticalCollider.parse(planeJson, "test");
        assertEquals(AnalyticalCollider.Type.PLANE, p.type());
        assertEquals(0.3, p.friction(), 1e-6);
        assertEquals(0.4, p.restitution(), 1e-6);

        var sphereJson = JsonParser.parseString("{\"type\":\"SPHERE\",\"center\":[1,2,3],\"radius\":2.5}").getAsJsonObject();
        var s = AnalyticalCollider.parse(sphereJson, "test");
        assertEquals(AnalyticalCollider.Type.SPHERE, s.type());
        assertEquals(2.5, s.radius(), 1e-6);

        var capJson = JsonParser.parseString("{\"type\":\"CAPSULE\",\"start\":[0,0,0],\"end\":[0,2,0],\"radius\":0.5}").getAsJsonObject();
        var c = AnalyticalCollider.parse(capJson, "test");
        assertEquals(AnalyticalCollider.Type.CAPSULE, c.type());

        // Invalid: missing type
        assertThrows(CoreException.class, () -> AnalyticalCollider.parse(JsonParser.parseString("{\"point\":[0,0,0]}").getAsJsonObject(), "test"));
        // Invalid: negative radius
        assertThrows(CoreException.class, () -> AnalyticalCollider.parse(JsonParser.parseString("{\"type\":\"SPHERE\",\"radius\":-1}").getAsJsonObject(), "test"));
        // Invalid: zero normal for plane
        assertThrows(CoreException.class, () -> AnalyticalCollider.parse(JsonParser.parseString("{\"type\":\"PLANE\",\"normal\":[0,0,0]}").getAsJsonObject(), "test"));
    }

    @Test
    void shippedDemoLoads() throws Exception {
        var vdf = VdfLoader.load(Files.readString(Path.of("examples/colliders_dynamics.vdf.json")));
        assertEquals(2, vdf.components().size());
        assertEquals(18, JsonParser.parseString(CoreCompiler.toIrJson(vdf)).getAsJsonObject().get("irVersion").getAsInt());
    }
}
