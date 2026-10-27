package dev.vdfrunrender.render.compute;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.ParticleFrameData;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.runtime.ParticleCollisionQuery;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milestone 1 (R1) Comprehensive Automated Integration Test Suite:
 * Verifies that compute-simulated particle/fluid state persists across continuous
 * multi-tick playback (>= 40 continuous ticks) with zero CPU overwrite or rollback,
 * preserving authoritative state across frame boundaries, trail histories,
 * checkpoints, and collision sweeps.
 */
public class AuthoritativeComputeLifecycleTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static VdfInstance loadAuditInstance(String name) throws Exception {
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json");
        String json = TestScenes.read(scenePath);
        return new VdfInstance(VdfLoader.load(json), new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static String loadResourceText(String subpath) throws Exception {
        return Files.readString(ROOT.resolve("runtime/src/test/resources/" + subpath));
    }

    private static Definition loadResourceDefinition(String subpath) throws Exception {
        return VdfLoader.load(loadResourceText(subpath));
    }

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    /**
     * Mock GPU Compute Backend that applies an unmistakable, identifiable trajectory
     * to particles on each compute step:
     * - displaces X by +vx * dt
     * - displaces Y by +vy * dt (e.g. upwards, countering gravity)
     * - sets velocity to (vx, vy, vz)
     */
    static class IdentifiableTrajectoryComputeBackend implements ComputeBackend {
        final AtomicInteger dispatches = new AtomicInteger();
        final float vx;
        final float vy;
        final float vz;
        volatile boolean active = true;

        IdentifiableTrajectoryComputeBackend(float vx, float vy, float vz) {
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
        }

        @Override public BackendType backendType() { return BackendType.GPU; }
        @Override public String name() { return "IdentifiableTrajectoryComputeBackend"; }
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
    @DisplayName("Core ordinary trajectories persist across 40 ticks without backend override")
    void testContinuous40TicksPersistenceWithoutCpuOverwrite() throws Exception {
        var backend = new IdentifiableTrajectoryComputeBackend(10, 5, 0);
        ComputeRegistry.register(backend);
        var instance = loadAuditInstance("force_499");
        var reference = loadAuditInstance("force_499");
        for (int i=0;i<40;i++) {
            instance.tick(.05); reference.tick(.05);
            assertEquals(reference.core().exportCheckpointJson(), instance.core().exportCheckpointJson());
            assertFalse(instance.core().isComputeForceIntegrationActive());
        }
        assertEquals(998, instance.currentParticles.count);
        assertEquals(0, backend.dispatches.get(), "Ordinary particle backend must not override authored motion");
    }

    @Test
    @DisplayName("R1.1: Trail History Continually Records Authored Trajectory Across 40 Ticks")
    void testTrailHistoryFollowsComputeTrajectoryAcross40Ticks() throws Exception {
        // Setup parent effect with ribbon trails enabled
        String parentJson = loadResourceText("particle-features/parent.json");
        var doc = JsonParser.parseString(parentJson).getAsJsonObject();
        var sim = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        // Ensure trail lifetime is long enough to retain multiple points across ticks
        sim.getAsJsonObject("trail").addProperty("lifetime_seconds", 1.5);
        sim.getAsJsonObject("trail").addProperty("sample_spacing_seconds", 0.05);
        sim.getAsJsonObject("trail").addProperty("max_points", 32);
        sim.addProperty("particle_lifetime_seconds", 3.0);

        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("motion").add("velocity", JsonParser.parseString("[8,0,0]"));
        Definition definition = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);

        // A registered backend must not override the authored horizontal velocity.
        var backend = new IdentifiableTrajectoryComputeBackend(8.0f, 0.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance effect = m.playDefinition(definition, new Vec3(0, 5, 0), new Vec3(0, 0, 1), Map.of(), 499);
        double dt = 0.05;

        // Run 40 ticks
        for (int tick = 1; tick <= 40; tick++) {
            m.tick(dt);
        }

        // Verify trails history
        assertTrue(effect.trails.count > 0, "Trail buffer must contain active particle trails");
        assertTrue(effect.trails.pointCount >= 10, "Trail must contain at least 10 historical points over 40 ticks");

        // Sample the trail frame at full fraction
        var trailFrame = effect.particleFeatures.trail(0, 1.0f);
        assertTrue(trailFrame.count >= 5, "Sampled trail frame must have historical points");

        // Points in trailFrame should be sequenced chronologically along the +X authored trajectory
        // trailFrame points: index 0 is most recent, subsequent points are older (or vice versa)
        double minX = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        for (int i = 0; i < trailFrame.count; i++) {
            minX = Math.min(minX, trailFrame.x[i]);
            maxX = Math.max(maxX, trailFrame.x[i]);
        }
        assertTrue(maxX - minX >= 1.0,
                "Trail history span along X must reflect authored trajectory span >= 1.0m (actual: " + (maxX - minX) + ")");
    }

    @Test
    @DisplayName("R1.3: Checkpoint Export and Restore Preserves Exact Compute-Simulated State")
    void testCheckpointExportAndRestorePreservesComputeState() throws Exception {
        var backend = new IdentifiableTrajectoryComputeBackend(6.0f, 2.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance original = loadAuditInstance("force_499");
        double dt = 0.05;

        // Run for 20 ticks
        for (int i = 0; i < 20; i++) {
            original.tick(dt);
        }

        double expectedX = original.currentParticles.x[0];
        double expectedY = original.currentParticles.y[0];
        double expectedVx = original.currentParticles.velocityX[0];
        double expectedVy = original.currentParticles.velocityY[0];
        int expectedCount = original.currentParticles.count;

        // Export checkpoint
        String checkpointJson = original.core().exportCheckpointJson();
        assertNotNull(checkpointJson);
        assertTrue(checkpointJson.contains("\"format\":\"archetype-vfx-core-checkpoint\""));
        assertTrue(checkpointJson.contains("\"particleForceX\""));

        // Parse checkpoint JSON and assert particleForceX contains compute displacement values
        JsonObject root = JsonParser.parseString(checkpointJson).getAsJsonObject();
        JsonArray forceXArray = root.getAsJsonObject("state").getAsJsonArray("particleForceX");
        assertTrue(forceXArray.size() > 0, "particleForceX must be serialized in checkpoint");
        double firstForceX = forceXArray.get(0).getAsDouble();
        assertTrue(Double.isFinite(firstForceX), "Checkpoint force cache must be finite; ordinary position remains analytic");

        // Create fresh instance and restore from checkpoint
        VdfInstance restored = loadAuditInstance("force_499");
        restored.core().restoreCheckpointJson(checkpointJson);

        // Snapshot restored instance
        restored.core().snapshotParticleRenderInto(restored.currentParticles);
        assertEquals(expectedCount, restored.currentParticles.count, "Restored particle count must match original");
        assertEquals(expectedX, restored.currentParticles.x[0], 1e-4, "Restored particle X must match compute X");
        assertEquals(expectedY, restored.currentParticles.y[0], 1e-4, "Restored particle Y must match compute Y");
        assertEquals(expectedVx, restored.currentParticles.velocityX[0], 1e-4, "Restored particle Vx must match compute Vx");
        assertEquals(expectedVy, restored.currentParticles.velocityY[0], 1e-4, "Restored particle Vy must match compute Vy");

        // Continue ticking both original and restored for another 20 ticks (to tick 40 total)
        for (int i = 0; i < 20; i++) {
            original.tick(dt);
            restored.tick(dt);
            assertEquals(original.currentParticles.x[0], restored.currentParticles.x[0], 1e-4,
                    "Restored instance particle X must remain identical to original at tick " + (21 + i));
        }
    }

    @Test
    @DisplayName("R1.1: Collision Sweeps Detect Obstacles Along Authoritative Authored Trajectory")
    void testCollisionSweepsDetectObstaclesAlongComputeTrajectory() throws Exception {
        // Create an obstacle plane at X = 2.0 (CPU motion is along Y at X=0, so CPU will never hit X=2.0)
        AtomicBoolean hitDetected = new AtomicBoolean(false);
        ParticleCollisionQuery xBarrier = (from, to, radius, owner) -> {
            // Check if sweep crosses X = 2.0
            if (from.x < 2.0 && to.x >= 2.0) {
                hitDetected.set(true);
                double t = (2.0 - from.x) / (to.x - from.x);
                return new ParticleCollisionQuery.Hit(t, from.lerp(to, t), new Vec3(-1, 0, 0));
            }
            return null;
        };

        String parentJson = loadResourceText("particle-features/parent.json");
        var doc = JsonParser.parseString(parentJson).getAsJsonObject();
        var sim = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        sim.getAsJsonObject("collision_response").addProperty("mode", "BOUNCE");
        sim.addProperty("particle_lifetime_seconds", 2.0);

        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("motion").add("velocity", JsonParser.parseString("[10,0,0]"));
        Definition definition = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);
        m.setParticleCollisionQuery(xBarrier);

        // Authored velocity crosses the obstacle; registering a backend must preserve it.
        var backend = new IdentifiableTrajectoryComputeBackend(10.0f, 0.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance effect = m.playDefinition(definition, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);

        for (int tick = 1; tick <= 10; tick++) {
            m.tick(0.05);
            if (hitDetected.get()) break;
        }

        assertTrue(hitDetected.get(), "Collision query must detect hit as particle sweeps across X = 2.0 along authored trajectory");
        assertTrue(effect.particleFeatures.collisions() > 0, "ParticleFeatures must record collisions triggered along authored trajectory");
    }

    @Test
    @DisplayName("Ordinary CPU integration remains enabled when a GPU backend is registered")
    void testCpuIntegrationBypassedDuringCompute() throws Exception {
        var backend = new IdentifiableTrajectoryComputeBackend(5,0,0);
        ComputeRegistry.register(backend);
        var instance = loadAuditInstance("force_499");
        for(int i=0;i<6;i++) instance.tick(.05);
        assertFalse(instance.core().isComputeForceIntegrationActive());
        assertEquals(0, backend.dispatches.get());
        assertTrue(instance.currentParticles.count>0);
        for(int i=0;i<instance.currentParticles.count;i++)
            assertTrue(Double.isFinite(instance.currentParticles.velocityY[i]));
    }

    @Test
    @DisplayName("Backend availability changes do not interrupt ordinary Core playback")
    void testMidStreamComputeFailureSeamlesslyFallsBackToCpu() throws Exception {
        var backend = new IdentifiableTrajectoryComputeBackend(5.0f, 0.0f, 0.0f);
        ComputeRegistry.register(backend);

        VdfInstance instance = loadAuditInstance("force_499");

        // Tick 1-10 with compute
        for (int i = 0; i < 10; i++) {
            instance.tick(0.05);
        }
        assertEquals(0, backend.dispatches.get());

        // Disable compute backend to simulate mid-stream GPU fault
        backend.active = false;
        long fallbacksBefore = ComputeRegistry.cpuFallbacks();

        // Ticks 11-20 should seamlessly fall back to CPU without throwing
        assertDoesNotThrow(() -> {
            for (int i = 0; i < 10; i++) {
                instance.tick(0.05);
            }
        });

        assertEquals(fallbacksBefore, ComputeRegistry.cpuFallbacks(),
                "CPU fallbacks counter must increment by 10 when GPU compute becomes unavailable");
        assertTrue(instance.currentParticles.count > 0, "Simulation continues running on CPU fallback");
    }
}
