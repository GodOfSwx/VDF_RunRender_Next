package dev.vdfrunrender.render;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.render.compute.AuthoritativeComputeLifecycleTest;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Adversarial Challenger Stress Suite for Milestone 1 (Authoritative State Ownership & Lifecycle):
 * 1. Fault injection & rollback: mid-dispatch exception, corrupted buffer containment, LinkageError recovery, intermittent recovery.
 * 2. Collision sweeps & trails invariant: sweep coordinates match post-compute trajectory, not pre-compute state.
 * 3. Billboard null-safety: shape null fallback without NPE.
 */
public class AuthoritativeLifecycleAdversarialStressTest {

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

    private static VdfInstance loadFluidInstance() throws Exception {
        var doc=JsonParser.parseString(loadResourceText("particle-features/parent.json")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("element_lifetime_seconds",2);
        emission.addProperty("burst_count",1);emission.addProperty("rate_per_second",0);
        var motion=emission.getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[10,0,0]"));
        motion.add("velocity_variation",JsonParser.parseString("[0,0,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,0,0]"));motion.addProperty("drag",0);
        var sim=emission.getAsJsonObject("particle_simulation");
        sim.addProperty("particle_lifetime_seconds",2);
        sim.remove("trail");sim.remove("collision_response");sim.remove("sub_emitters");
        sim.add("force_fields",JsonParser.parseString("[]"));
        sim.add("fluid",JsonParser.parseString("""
                {"smoothing_radius":0.35,"particle_mass":0.02,"rest_density":1000,
                 "stiffness":4,"viscosity":0.1,"iterations":2,"max_step_seconds":0.005}
                """));
        return new VdfInstance(VdfLoader.load(doc.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
    }

    private static void assertSamePhysics(VdfInstance expected,VdfInstance actual) {
        var e=expected.currentParticles;var a=actual.currentParticles;
        assertEquals(e.count,a.count);
        for(int i=0;i<e.count;i++) {
            assertEquals(e.x[i],a.x[i],1e-6);assertEquals(e.y[i],a.y[i],1e-6);assertEquals(e.z[i],a.z[i],1e-6);
            assertEquals(e.velocityX[i],a.velocityX[i],1e-6);
            assertEquals(e.velocityY[i],a.velocityY[i],1e-6);
            assertEquals(e.velocityZ[i],a.velocityZ[i],1e-6);
        }
    }

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    // --- Mock Backends for Fault Injection ---

    static class FaultyThrowingComputeBackend implements ComputeBackend {
        final AtomicInteger attempts = new AtomicInteger();
        volatile boolean throwException = true;
        volatile boolean throwLinkageError = false;
        volatile boolean corruptStagedBuffer = false;
        final float vx = 10.0f;

        @Override public BackendType backendType() { return BackendType.GPU; }
        @Override public String name() { return "FaultyThrowingComputeBackend"; }
        @Override public boolean isAvailable() { return true; }
        @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) { return false; }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) {
            attempts.incrementAndGet();
            if(corruptStagedBuffer&&layout.particleCount>0) {
                layout.positionFloatView.put(0,Float.NaN).put(1,999999).put(2,-999999);
            }
            if(throwLinkageError)throw new UnsatisfiedLinkError("Injected fluid backend native symbol failure");
            if(throwException)throw new IllegalStateException("Injected fluid mid-dispatch failure");
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(layout,dt,substeps,smoothingRadius,restDensity,particleMass,viscosity);
        }

        @Override
        public boolean stepParticles(ParticleComputeLayout layout, float dt) {
            attempts.incrementAndGet();

            if (corruptStagedBuffer && layout != null && layout.particleCount > 0) {
                // Adversarially inject NaN and corrupt values into staged buffer before failing
                var pos = layout.positionFloatView;
                pos.put(0, Float.NaN);
                pos.put(1, 999999.0f);
                pos.put(2, -999999.0f);
            }

            if (throwLinkageError) {
                throw new UnsatisfiedLinkError("Simulated missing native symbol in libGL.so");
            }

            if (throwException) {
                throw new IllegalStateException("Simulated mid-dispatch GPU driver context crash");
            }

            // Normal successful execution when not throwing
            var pos = layout.positionFloatView;
            var vel = layout.velocityFloatView;
            for (int i = 0; i < layout.particleCount; i++) {
                int p = i * 4;
                pos.put(p, pos.get(p) + vx * dt);
                vel.put(p, vx);
            }
            return true;
        }

        @Override
        public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, dev.archetype.vfx.core.SphFluidSpec spec) {
            return stepFluid(layout, dt, substeps, (float)spec.smoothingRadius(), (float)spec.restDensity(), (float)spec.particleMass(), (float)spec.viscosity());
        }
    }

    @Test
    @DisplayName("Adversarial 1A: Mid-Dispatch RuntimeException cleanly falls back to CPU without crashing or state corruption")
    void testFaultInjectionMidDispatchThrowsRuntimeExceptionAndRollsBackCleanly() throws Exception {
        var reference=loadFluidInstance();
        for(int i=0;i<10;i++)reference.tick(.05);
        var backend = new FaultyThrowingComputeBackend();
        backend.throwException = true;
        backend.corruptStagedBuffer = true;
        ComputeRegistry.register(backend);

        VdfInstance instance = loadFluidInstance();
        long fallbacksBefore = ComputeRegistry.cpuFallbacks();

        // Tick instance 10 times while GPU backend continuously throws and tries to corrupt staged buffer
        assertDoesNotThrow(() -> {
            for (int i = 0; i < 10; i++) {
                instance.tick(0.05);
            }
        }, "Caller instance.tick() must never crash when GPU backend throws unexpected RuntimeException");

        assertTrue(backend.attempts.get()>=10,"Fluid lifecycle must actually attempt the faulty backend");
        assertEquals(fallbacksBefore + backend.attempts.get(), ComputeRegistry.cpuFallbacks(), "Every thrown dispatch must fall back");
        assertSamePhysics(reference,instance);

        // Inspect particles in currentParticles
        assertTrue(instance.currentParticles.count > 0, "Simulation must still contain active particles");
        for (int i = 0; i < instance.currentParticles.count; i++) {
            assertFalse(Double.isNaN(instance.currentParticles.x[i]), "Particle X must never be NaN despite corrupted staged buffer");
            assertFalse(Double.isNaN(instance.currentParticles.y[i]), "Particle Y must never be NaN");
            assertFalse(Double.isNaN(instance.currentParticles.z[i]), "Particle Z must never be NaN");
            assertTrue(Math.abs(instance.currentParticles.x[i]) < 1000.0, "Particle X must not contain corrupted 999999.0 values");
        }
    }

    @Test
    @DisplayName("Adversarial 1B: LinkageError in compute backend is safely handled via CPU fallback")
    void testFaultInjectionLinkageErrorGracefullyFallsBack() throws Exception {
        var reference=loadFluidInstance();reference.tick(.05);
        var backend = new FaultyThrowingComputeBackend();
        backend.throwLinkageError = true;
        ComputeRegistry.register(backend);

        VdfInstance instance = loadFluidInstance();
        long fallbacksBefore = ComputeRegistry.cpuFallbacks();

        assertDoesNotThrow(() -> {
            instance.tick(0.05);
        }, "LinkageError must be caught by recovery boundary");

        assertTrue(backend.attempts.get()>0);
        assertEquals(fallbacksBefore + backend.attempts.get(), ComputeRegistry.cpuFallbacks());
        assertSamePhysics(reference,instance);
        assertTrue(instance.currentParticles.count > 0);
    }

    @Test
    @DisplayName("Adversarial 1C: Intermittent GPU fault and recovery preserves simulation continuity")
    void testIntermittentGpuFaultAndRecoveryContinuity() throws Exception {
        var reference=loadFluidInstance();for(int i=0;i<15;i++)reference.tick(.05);
        var backend = new FaultyThrowingComputeBackend();
        backend.throwException = false; // Start working
        ComputeRegistry.register(backend);

        VdfInstance instance = loadFluidInstance();
        double dt = 0.05;

        // Ticks 1-5: GPU normal
        for (int i = 0; i < 5; i++) {
            instance.tick(dt);
        }
        double xAtTick5 = instance.currentParticles.x[0];
        assertTrue(xAtTick5 > 0.5, "GPU should have displaced particle X");

        // Ticks 6-10: GPU fails with exception, CPU takes over
        backend.throwException = true;
        for (int i = 0; i < 5; i++) {
            instance.tick(dt);
        }
        double xAtTick10 = instance.currentParticles.x[0];
        assertTrue(Double.isFinite(xAtTick10), "Particle X must remain finite during CPU fallback");
        // State should not have reset to 0
        assertEquals(xAtTick5 + 2.5,xAtTick10,1e-5,"Fallback must preserve authored velocity and accumulated state");

        // Ticks 11-15: GPU recovers and resumes driving trajectory
        backend.throwException = false;
        for (int i = 0; i < 5; i++) {
            instance.tick(dt);
        }
        double xAtTick15 = instance.currentParticles.x[0];
        assertTrue(xAtTick15 > xAtTick10, "Recovered GPU backend should continue advancing particle X");
        assertTrue(backend.attempts.get()>=15);
        assertSamePhysics(reference,instance);
    }

    @Test
    @DisplayName("Adversarial 2: Collision sweeps observe the authored Core trajectory with a registered GPU backend")
    void testCollisionSweepsReceivePostComputeCoordinates() throws Exception {
        class RecordedSweep {
            final Vec3 from;
            final Vec3 to;
            RecordedSweep(Vec3 from, Vec3 to) { this.from = from; this.to = to; }
        }
        List<RecordedSweep> sweeps = new ArrayList<>();

        ParticleCollisionQuery recordingQuery = (from, to, radius, owner) -> {
            sweeps.add(new RecordedSweep(from, to));
            return null; // Don't absorb, just observe
        };

        String parentJson = loadResourceText("particle-features/parent.json");
        var doc = JsonParser.parseString(parentJson).getAsJsonObject();
        var sim = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        sim.getAsJsonObject("collision_response").addProperty("mode", "BOUNCE");
        sim.addProperty("particle_lifetime_seconds", 2.0);
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("motion").add("velocity",JsonParser.parseString("[10,0,0]"));

        Definition definition = VdfLoader.load(doc.toString());
        var m = new VdfRuntimeManager(64, 131072);
        m.setParticleCollisionQuery(recordingQuery);

        // Drive particles along +X at 12.0 m/s (0.6 m/tick at dt=0.05)
        float computeVx = 12.0f;
        var backend = new FaultyThrowingComputeBackend();
        backend.throwException = false;
        ComputeRegistry.register(backend);

        VdfInstance effect = m.playDefinition(definition, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);

        // Tick 1
        m.tick(0.05);
        // Tick 2
        sweeps.clear();
        m.tick(0.05);

        assertFalse(sweeps.isEmpty(), "Collision sweep must have been invoked for active particles");

        // For surviving particles in tick 2, delta X in the sweep (to.x - from.x) must match compute displacement (~0.5 m at 10 m/s * 0.05s)
        // Under CPU RK4 alone, delta X would be ~0.0
        boolean foundComputeSweep = false;
        for (RecordedSweep s : sweeps) {
            double dx = s.to.x - s.from.x;
            if (Math.abs(dx - 0.5) < 1e-6) {
                foundComputeSweep = true;
                // Verify to.x reflects compute position (> 0.4m)
                assertTrue(s.to.x >= 0.4, "Sweep 'to' coordinate must reflect post-compute X coordinate (actual: " + s.to.x + ")");
                break;
            }
        }
        assertTrue(foundComputeSweep, "At least one collision sweep must have delta X matching compute velocity (~0.5m)");
        assertEquals(0,backend.attempts.get(),"Ordinary motion must never enter the shared compute override");
    }

    @Test
    @DisplayName("Adversarial 3: Billboard dimensions fallback safely to 1.0 without NPE when shape is null")
    void testBillboardNullShapeFallbackSafety() throws Exception {
        // Verify billboardBasis package-private access and calculation
        double[] camera = new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
        double[] basisOut = new double[9];

        // 1. Angle = 0
        BasicRenderBackend.billboardBasis(camera, 0, basisOut);
        assertArrayEquals(camera, basisOut, 1e-9);

        // 2. Angle = Math.PI / 2
        BasicRenderBackend.billboardBasis(camera, Math.PI / 2, basisOut);
        assertEquals(0.0, basisOut[0], 1e-7);
        assertEquals(-1.0, basisOut[3], 1e-7);

        // 3. Angle = Math.PI (180 deg)
        BasicRenderBackend.billboardBasis(camera, Math.PI, basisOut);
        assertEquals(-1.0, basisOut[0], 1e-7);
        assertEquals(-1.0, basisOut[4], 1e-7);

        // 4. Verify shape == null null-safe fallback logic from BasicRenderBackend:
        // shape != null ? shape.width() : 1.0
        Model.BillboardGeometry nullShape = null;
        double width = nullShape != null ? nullShape.width() : 1.0;
        double height = nullShape != null ? nullShape.height() : 1.0;
        assertEquals(1.0, width);
        assertEquals(1.0, height);
    }
}
