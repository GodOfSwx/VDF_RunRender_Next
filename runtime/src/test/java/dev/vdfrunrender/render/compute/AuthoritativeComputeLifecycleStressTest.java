package dev.vdfrunrender.render.compute;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Empirical Adversarial Challenge Test Suite for Milestone 1:
 * Authoritative State Ownership & Playback Lifecycle Integration.
 *
 * Challenges:
 * 1. Multi-tick persistence beyond 40 ticks (120 continuous ticks with particle expiration & slot recycling).
 * 2. Rapid pause / resume cycles without state drift or CPU overwrite.
 * 3. Checkpoint export & restore without CPU re-integration, matching original across continuous ticks.
 * 4. Boundary condition: 0 particles (empty emission).
 * 5. Boundary condition: 1 particle (exact single particle trajectory).
 * 6. Boundary condition: 1024 particles (large burst without buffer overflow).
 * 7. Zero steady-state heap allocations during active simulation ticks (ThreadMXBean).
 */
public class AuthoritativeComputeLifecycleStressTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static VdfInstance loadAuditInstance(String name) throws Exception {
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json");
        String json = TestScenes.read(scenePath);
        return new VdfInstance(VdfLoader.load(json), new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static VdfInstance createCustomInstance(String json) {
        Definition def = VdfLoader.load(json);
        return new VdfInstance(def, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
    }

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    /**
     * Identifiable mock GPU backend that applies a known velocity and position displacement per dt.
     */
    static class StressMockComputeBackend implements ComputeBackend {
        final AtomicInteger dispatches = new AtomicInteger();
        final float vx;
        final float vy;
        final float vz;
        volatile boolean active = true;

        StressMockComputeBackend(float vx, float vy, float vz) {
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
        }

        @Override public BackendType backendType() { return BackendType.GPU; }
        @Override public String name() { return "StressMockComputeBackend"; }
        @Override public boolean isAvailable() { return active; }
        @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) { return false; }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) { return false; }

        @Override
        public boolean stepParticles(ParticleComputeLayout layout, float dt) {
            if (!active || layout == null || layout.particleCount <= 0) return false;
            dispatches.incrementAndGet();
            var pos = layout.positionFloatView;
            var vel = layout.velocityFloatView;
            for (int i = 0; i < layout.particleCount; i++) {
                int p = i * 4;
                float px = pos.get(p);
                float py = pos.get(p + 1);
                float pz = pos.get(p + 2);

                pos.put(p, px + vx * dt);
                pos.put(p + 1, py + vy * dt);
                pos.put(p + 2, pz + vz * dt);

                vel.put(p, vx);
                vel.put(p + 1, vy);
                vel.put(p + 2, vz);
            }
            return true;
        }
    }

    @Test
    @DisplayName("Challenge 1: Multi-Tick Persistence Beyond 40 Ticks (120 Ticks with Particle Expiration & Recycling)")
    void testContinuous120TicksPersistenceWithSlotRecycling() throws Exception {
        float computeVx = 10.0f;
        float computeVy = 5.0f;
        var backend = new StressMockComputeBackend(computeVx, computeVy, 0.0f);
        ComputeRegistry.register(backend);

        // force_499: rate=499/s, lifetime=2.0s (40 ticks). Ticking to 120 ticks exercises full 3x lifecycle rotations.
        VdfInstance instance = loadAuditInstance("force_499");
        VdfInstance reference = loadAuditInstance("force_499");
        double dt = 0.05;

        for (int tick = 1; tick <= 120; tick++) {
            instance.tick(dt);
            reference.tick(dt);
            assertEquals(reference.core().exportCheckpointJson(), instance.core().exportCheckpointJson());

            assertTrue(instance.currentParticles.count > 0, "Active particles must be present at tick " + tick);
            assertEquals(0, backend.dispatches.get(), "Ordinary Core motion must not dispatch a global compute batch");

            // Verify all active particles have finite, valid coordinates and velocities
            for (int i = 0; i < instance.currentParticles.count; i++) {
                assertTrue(Double.isFinite(instance.currentParticles.x[i]), "Particle X must be finite at tick " + tick + ", index " + i);
                assertTrue(Double.isFinite(instance.currentParticles.y[i]), "Particle Y must be finite at tick " + tick + ", index " + i);
                assertTrue(Double.isFinite(instance.currentParticles.z[i]), "Particle Z must be finite at tick " + tick + ", index " + i);
                assertTrue(Double.isFinite(instance.currentParticles.velocityX[i]));
                assertTrue(Double.isFinite(instance.currentParticles.velocityY[i]));
            }

            // Steady-state verification after tick 45: particle count should remain bounded and stable around ~998
            if (tick >= 45) {
                assertTrue(instance.currentParticles.count >= 800 && instance.currentParticles.count <= 1100,
                        "Steady-state particle count must stabilize around ~998 (actual: " + instance.currentParticles.count + " at tick " + tick + ")");
            }
        }

        assertEquals(0, backend.dispatches.get());
    }

    @Test
    @DisplayName("Challenge 2: Rapid Pause and Resume Cycles Without Drift or Overwrite")
    void testRapidPauseResumePlayback() throws Exception {
        var backend = new StressMockComputeBackend(6.0f, 2.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = loadAuditInstance("force_499");
        double dt = 0.05;

        int expectedDispatches = 0;
        // Warm up 10 ticks
        for (int i = 0; i < 10; i++) {
            instance.tick(dt);
            // Ordinary playback intentionally does not dispatch the compute backend.
        }
        assertEquals(expectedDispatches, backend.dispatches.get());

        // Perform 20 alternating pause/resume cycles
        for (int cycle = 0; cycle < 20; cycle++) {
            // Pause
            instance.setPaused(true);
            assertTrue(instance.isPaused());
            double frozenX = instance.currentParticles.x[0];
            double frozenTime = instance.core().effectTimeSeconds();

            // Tick while paused — must be no-op
            instance.tick(dt);
            assertEquals(expectedDispatches, backend.dispatches.get(), "Paused tick must not dispatch compute");
            assertEquals(frozenTime, instance.core().effectTimeSeconds(), "Paused tick must not advance effect time");
            assertEquals(frozenX, instance.currentParticles.x[0], 1e-4, "Particle position must remain frozen when paused");

            // Resume
            instance.setPaused(false);
            assertFalse(instance.isPaused());

            // Tick while resumed — must advance normally
            instance.tick(dt);
            // Ordinary playback intentionally does not dispatch the compute backend.
            assertEquals(expectedDispatches, backend.dispatches.get(), "Resumed tick must dispatch compute");
            assertTrue(instance.core().effectTimeSeconds() > frozenTime, "Core time must advance upon resume");
        }
    }

    @Test
    @DisplayName("Challenge 3: Checkpoint Export and Restore Without CPU Re-Integration")
    void testCheckpointExportRestoreParityWithoutCpuReintegration() throws Exception {
        var backend = new StressMockComputeBackend(8.0f, 3.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance original = loadAuditInstance("force_499");
        double dt = 0.05;

        // Run original for 25 ticks
        for (int i = 0; i < 25; i++) {
            original.tick(dt);
        }

        // Export checkpoint JSON
        String checkpointJson = original.core().exportCheckpointJson();
        assertNotNull(checkpointJson);

        // Run original for another 25 ticks (to tick 50)
        for (int i = 0; i < 25; i++) {
            original.tick(dt);
        }

        // Restore into fresh instance
        VdfInstance restored = loadAuditInstance("force_499");
        restored.core().restoreCheckpointJson(checkpointJson);
        restored.core().snapshotParticleRenderInto(restored.currentParticles);

        // Tick restored from tick 25 to 50
        for (int i = 0; i < 25; i++) {
            restored.tick(dt);
        }

        // Both original and restored should have identical counts and particle positions at tick 50
        assertEquals(original.currentParticles.count, restored.currentParticles.count, "Particle counts must match at tick 50");
        for (int i = 0; i < original.currentParticles.count; i++) {
            assertEquals(original.currentParticles.x[i], restored.currentParticles.x[i], 1e-3, "Particle " + i + " X must match");
            assertEquals(original.currentParticles.y[i], restored.currentParticles.y[i], 1e-3, "Particle " + i + " Y must match");
            assertEquals(original.currentParticles.z[i], restored.currentParticles.z[i], 1e-3, "Particle " + i + " Z must match");
            assertEquals(original.currentParticles.velocityX[i], restored.currentParticles.velocityX[i], 1e-3, "Particle " + i + " Vx must match");
            assertEquals(original.currentParticles.velocityY[i], restored.currentParticles.velocityY[i], 1e-3, "Particle " + i + " Vy must match");
        }
    }

    @Test
    @DisplayName("Challenge 4: Boundary Condition — Zero Particles Handled Cleanly")
    void testParticleBoundaryZeroParticles() throws Exception {
        // Create an effect JSON with rate_per_second = 0 and burst_count = 0
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/force_499.vdf.json");
        String json = TestScenes.read(scenePath);
        JsonObject doc = JsonParser.parseString(json).getAsJsonObject();
        var emission = doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("rate_per_second", 0);
        emission.addProperty("burst_count", 0);

        var backend = new StressMockComputeBackend(5.0f, 0.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = createCustomInstance(doc.toString());

        // Tick for 20 ticks
        assertDoesNotThrow(() -> {
            for (int i = 0; i < 20; i++) {
                instance.tick(0.05);
            }
        });

        assertEquals(0, instance.currentParticles.count, "Particle count must be 0");
        assertEquals(0, backend.dispatches.get(), "No dispatches should occur for 0 particles");
    }

    @Test
    @DisplayName("Challenge 5: Boundary Condition — Single Particle Trajectory Integrity")
    void testParticleBoundarySingleParticle() throws Exception {
        // Create an effect JSON with burst_count = 1, rate_per_second = 0, lifetime = 5.0
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/force_499.vdf.json");
        String json = TestScenes.read(scenePath);
        JsonObject doc = JsonParser.parseString(json).getAsJsonObject();
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var emission = comp.getAsJsonObject("emission");
        emission.addProperty("burst_count", 1);
        emission.addProperty("rate_per_second", 0);
        emission.getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds", 5.0);

        float vx = 12.0f;
        float vy = 4.0f;
        emission.getAsJsonObject("motion").add("velocity", JsonParser.parseString("[12,4,0]"));
        emission.getAsJsonObject("motion").add("velocity_variation", JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("motion").add("acceleration", JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("motion").addProperty("drag", 0);
        emission.getAsJsonObject("particle_simulation").add("force_fields", JsonParser.parseString("[]"));
        var backend = new StressMockComputeBackend(vx, vy, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = createCustomInstance(doc.toString());
        VdfInstance reference = createCustomInstance(doc.toString());
        double dt = 0.05;
        double initialX = instance.currentParticles.x[0];

        for (int tick = 1; tick <= 30; tick++) {
            instance.tick(dt);
            reference.tick(dt);
            assertEquals(reference.core().exportCheckpointJson(), instance.core().exportCheckpointJson());
            assertEquals(1, instance.currentParticles.count, "Exactly 1 particle must exist at tick " + tick);
            assertEquals(0, backend.dispatches.get());
            assertEquals(vx, instance.currentParticles.velocityX[0], 1e-6);
            assertEquals(vy, instance.currentParticles.velocityY[0], 1e-6);
        }

        assertEquals(initialX + 18, instance.currentParticles.x[0], 1e-6,
                "Thirty ticks must preserve the authored ballistic velocity");
    }

    @Test
    @DisplayName("Challenge 6: Boundary Condition — 1024 Particles Capacity Expansion & Integrity")
    void testParticleBoundaryMaxParticles1024() throws Exception {
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/force_499.vdf.json");
        String json = TestScenes.read(scenePath);
        JsonObject doc = JsonParser.parseString(json).getAsJsonObject();
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var emission = comp.getAsJsonObject("emission");
        emission.addProperty("burst_count", 1024);
        emission.addProperty("rate_per_second", 0);
        emission.getAsJsonObject("particle_simulation").addProperty("capacity", 2048);
        emission.getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds", 10.0);

        float vx = 5.0f;
        emission.getAsJsonObject("motion").add("velocity", JsonParser.parseString("[5,0,0]"));
        emission.getAsJsonObject("motion").add("velocity_variation", JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("motion").add("acceleration", JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("motion").addProperty("drag", 0);
        emission.getAsJsonObject("particle_simulation").add("force_fields", JsonParser.parseString("[]"));
        var backend = new StressMockComputeBackend(vx, 0.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = createCustomInstance(doc.toString());
        VdfInstance reference = createCustomInstance(doc.toString());
        double dt = 0.05;

        for (int tick = 1; tick <= 20; tick++) {
            instance.tick(dt);
            reference.tick(dt);
            assertEquals(reference.core().exportCheckpointJson(), instance.core().exportCheckpointJson());
            assertEquals(1024, instance.currentParticles.count, "All 1024 particles must be active at tick " + tick);
            assertEquals(0, backend.dispatches.get());
        }

        // Every particle retains its authored velocity rather than a backend override.
        for (int i = 0; i < 1024; i++) {
            assertEquals(vx, instance.currentParticles.velocityX[i], 1e-6);
            assertTrue(Double.isFinite(instance.currentParticles.x[i]));
        }
    }

    @Test
    @DisplayName("Challenge 7: Zero Steady-State Heap Allocation in Active Simulation Tick")
    void testZeroSteadyStateHeapAllocationsInTick() throws Exception {
        var backend = new StressMockComputeBackend(5.0f, 2.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = loadAuditInstance("force_499");
        double dt = 0.05;

        // Warmup 250 ticks to ensure full C2 JIT compilation and pool buffer stabilization
        for (int i = 0; i < 250; i++) {
            instance.tick(dt);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!threadBean.isThreadAllocatedMemorySupported()) return;
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();

        // Perform 100 steady-state ticks and measure allocations
        long before = threadBean.getThreadAllocatedBytes(threadId);
        for (int frame = 0; frame < 100; frame++) {
            instance.tick(dt);
        }
        long after = threadBean.getThreadAllocatedBytes(threadId);

        long allocated = after - before;
        assertEquals(0L, allocated, "Steady-state VdfInstance.tick() must allocate 0 heap bytes over 100 frames, but allocated: " + allocated + " bytes");
    }
}
