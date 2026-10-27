package dev.archetype.vfx.core.playback;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.compute.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Step 1A Regression Suite: Fluid Semantics, Solver Consistency, Physical Invariants,
 * and Timestep Bounds.
 */
class FluidConsistencyRegressionTest {

    @BeforeEach
    @AfterEach
    void resetBackend() {
        ComputeRegistry.resetToCpu();
    }

    private static JsonObject baseFluidVdf(String solver, double stiffness, double surfaceTension,
                                          int iterations, double relaxation, double artificialPressure,
                                          double maxStepSeconds) {
        return JsonParser.parseString(String.format(java.util.Locale.ROOT, """
                {"vdf_version":1,"id":"fluid_invariant_test","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"fluid","role":"CORE","geometry":"g","material":"m","drivers":[],
                   "emission":{"burst_count":2,"rate_per_second":0,"element_lifetime_seconds":20,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":16,"particle_lifetime_seconds":20,
                       "fluid":{"smoothing_radius":0.5,"particle_mass":0.02,"rest_density":1.0,
                         "stiffness":%f,"viscosity":0.0,"max_step_seconds":%f,
                         "surface_tension":%f,"solver":"%s","iterations":%d,
                         "relaxation":%e,"artificial_pressure":%f}}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["fluid"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, stiffness, maxStepSeconds, surfaceTension, solver, iterations, relaxation, artificialPressure)).getAsJsonObject();
    }

    @Test
    void testStiffnessScaleAndZeroStiffnessInvariance() {
        // Direct test on CPU fallback compute backend
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        // Place two particles at x = -0.1 and x = +0.1 (distance = 0.2 < h=0.5)
        // Zero gravity, zero initial velocity
        layout.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);

        layout.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        // 1. With stiffness = 0, pressure force must be identically zero
        var specZero = new SphFluidSpec(0.5, 0.02, 0.2, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, specZero);

        float vx0 = layout.velocityFloatView.get(0);
        float vx1 = layout.velocityFloatView.get(4);
        assertEquals(0.0f, vx0, 1e-6f, "Zero stiffness must generate zero horizontal pressure acceleration");
        assertEquals(0.0f, vx1, 1e-6f, "Zero stiffness must generate zero horizontal pressure acceleration");

        // 2. With stiffness = 4 vs stiffness = 20: repulsion must scale with stiffness
        layout.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var specLow = new SphFluidSpec(0.5, 0.02, 0.2, 4.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, specLow);
        float vxLow0 = layout.velocityFloatView.get(0);
        float vxLow1 = layout.velocityFloatView.get(4);
        assertTrue(vxLow0 < 0.0f, "Particle 0 must be pushed left (-X)");
        assertTrue(vxLow1 > 0.0f, "Particle 1 must be pushed right (+X)");

        layout.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var specHigh = new SphFluidSpec(0.5, 0.02, 0.2, 20.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, specHigh);
        float vxHigh0 = layout.velocityFloatView.get(0);
        float vxHigh1 = layout.velocityFloatView.get(4);
        assertTrue(Math.abs(vxHigh0) > Math.abs(vxLow0), "Higher stiffness must produce stronger repulsive force");
        assertTrue(Math.abs(vxHigh1) > Math.abs(vxLow1), "Higher stiffness must produce stronger repulsive force");
    }

    @Test
    void testSolverRoutingWcsphVsPbf() {
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        layout.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        // PBF route
        var pbfSpec = new SphFluidSpec(0.5, 0.02, 1.0, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.001);
        boolean pbfSuccess = CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, pbfSpec);
        assertTrue(pbfSuccess);

        // PBF updates positions to resolve compression
        float pbfX0 = layout.positionFloatView.get(0);
        float pbfX1 = layout.positionFloatView.get(4);
        assertTrue(pbfX0 < -0.1f, "PBF must project particle 0 outwards to resolve density constraint");
        assertTrue(pbfX1 > 0.1f, "PBF must project particle 1 outwards to resolve density constraint");
    }

    @Test
    void testSurfaceTensionCohesionEffect() {
        // Place two particles separated by 0.35 with h = 0.5 (within kernel, beyond half-kernel)
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        layout.positionFloatView.put(0, -0.175f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.175f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var noTension = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, noTension);
        float vxNoTension = layout.velocityFloatView.get(4);

        // With surface tension > 0, cohesion must pull particles toward each other (negative velocity on particle 1)
        layout.positionFloatView.put(0, -0.175f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.175f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var withTension = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 10.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, withTension);
        float vxWithTension = layout.velocityFloatView.get(4);
        assertTrue(vxWithTension < vxNoTension, "Surface tension must introduce cohesive attraction pulling particle 1 toward particle 0");
    }

    @Test
    void testTimestepBudgetBounds() {
        var doc = baseFluidVdf("WCSPH", 4.0, 0.0, 1, 1e-5, 0.0, 0.005);
        var def = VdfLoader.load(doc.toString());
        var effect = PlaybackEngine.start(def);

        // Normal step within budget (0.01s / 0.005s = 2 substeps)
        assertDoesNotThrow(() -> effect.advance(0.01));

        // Attempting a step that would exceed 8192 substeps
        // If max_step_seconds = 0.001 and duration is 10.0 seconds => 10000 substeps > 8192
        var docHuge = baseFluidVdf("WCSPH", 4.0, 0.0, 1, 1e-5, 0.0, 0.001);
        var defHuge = VdfLoader.load(docHuge.toString());
        var effectHuge = PlaybackEngine.start(defHuge);
        var ex = assertThrows(CoreException.class, () -> effectHuge.advance(10.0));
        assertEquals("CORE_FLUID_STEP", ex.code());
    }

    @Test
    void testCheckpointRestoreFluidDeterminism() {
        var doc = baseFluidVdf("WCSPH", 5.0, 1.0, 1, 1e-5, 0.0, 0.005);
        var def = VdfLoader.load(doc.toString());
        var original = PlaybackEngine.start(def);
        original.advance(0.05);

        var restored = PlaybackEngine.create(def);
        restored.restoreCheckpointJson(original.exportCheckpointJson());

        var f1 = original.newParticleFrameBuffer();
        var f2 = restored.newParticleFrameBuffer();
        original.snapshotParticlesInto(f1);
        restored.snapshotParticlesInto(f2);

        assertEquals(f1.count, f2.count);
        for (int i = 0; i < f1.count; i++) {
            assertEquals(f1.x[i], f2.x[i], 1e-9);
            assertEquals(f1.y[i], f2.y[i], 1e-9);
            assertEquals(f1.z[i], f2.z[i], 1e-9);
            assertEquals(f1.velocityX[i], f2.velocityX[i], 1e-9);
            assertEquals(f1.velocityY[i], f2.velocityY[i], 1e-9);
            assertEquals(f1.velocityZ[i], f2.velocityZ[i], 1e-9);
        }

        // Advance both for multiple ticks, verifying exact lockstep
        for (int t = 0; t < 5; t++) {
            original.advance(0.01);
            restored.advance(0.01);
            original.snapshotParticlesInto(f1);
            restored.snapshotParticlesInto(f2);
            for (int i = 0; i < f1.count; i++) {
                assertEquals(f1.x[i], f2.x[i], 1e-9);
                assertEquals(f1.y[i], f2.y[i], 1e-9);
                assertEquals(f1.velocityX[i], f2.velocityX[i], 1e-9);
                assertEquals(f1.velocityY[i], f2.velocityY[i], 1e-9);
            }
        }
    }

    @Test
    void testSurfaceTension3DRotationInvariance() {
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        var spec = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 10.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);

        // 1. Pair along X axis
        layout.positionFloatView.put(0, -0.175f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.175f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);
        float dvX = layout.velocityFloatView.get(4); // velocity of particle 1 along X

        // 2. Pair along Y axis (rotated 90 deg)
        layout.positionFloatView.put(0, 0.0f).put(1, -0.175f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.0f).put(5, 0.175f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);
        // Note: gravity Y = -9.81 * 0.005 = -0.04905f is added to both, so relative delta is (vy1 - vy0)/2 or subtract gravity
        float dvY0 = layout.velocityFloatView.get(1);
        float dvY1 = layout.velocityFloatView.get(5);
        float dvY = (dvY1 - dvY0) * 0.5f;

        // 3. Pair along Z axis
        layout.positionFloatView.put(0, 0.0f).put(1, 0.0f).put(2, -0.175f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.175f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);
        float dvZ = layout.velocityFloatView.get(6); // velocity of particle 1 along Z

        assertEquals(dvX, dvY, 1e-6f, "Surface tension must be rotationally invariant between X and Y axes");
        assertEquals(dvX, dvZ, 1e-6f, "Surface tension must be rotationally invariant between X and Z axes");
    }

    @Test
    void testComputeBackendBridgeHonestyWithArbitraryStiffness() {
        // Backend that does not override stepFluid(layout, dt, substeps, spec)
        var legacyBackend = new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "LegacyBackend"; }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) {
                return true; // Legacy 7-param returns true
            }
        };

        var specZeroStiffness = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;

        // Default bridge MUST NOT silently accept SphFluidSpec and call legacy method with fixed pressure!
        assertFalse(legacyBackend.stepFluid(layout, 0.005f, 1, specZeroStiffness),
                "Backend that lacks SphFluidSpec support must return false to trigger clean CPU fallback");
        var defaultSpec = new SphFluidSpec(0.5, 0.02, 10.0, 4.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        assertFalse(legacyBackend.stepFluid(layout, 0.005f, 1, defaultSpec),
                "Backend that lacks SphFluidSpec support must return false even with default stiffness");
    }

    @Test
    void testPbfViscosityAndSurfaceTensionSensitivity() {
        var layout1 = new FluidComputeLayout(2);
        layout1.particleCount = 2;
        layout1.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout1.velocityFloatView.put(0, 0.0f).put(1, 1.0f).put(2, 0.0f).put(3, 0.0f);
        layout1.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout1.velocityFloatView.put(4, 0.0f).put(5, -1.0f).put(6, 0.0f).put(7, 0.0f);

        // 1. PBF with viscosity = 0
        var pbfNoVisc = new SphFluidSpec(0.5, 0.02, 1.0, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.001);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout1, 0.005f, 1, pbfNoVisc);
        float relVelNoVisc = layout1.velocityFloatView.get(1) - layout1.velocityFloatView.get(5);

        // 2. PBF with viscosity = 100
        var layout2 = new FluidComputeLayout(2);
        layout2.particleCount = 2;
        layout2.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout2.velocityFloatView.put(0, 0.0f).put(1, 1.0f).put(2, 0.0f).put(3, 0.0f);
        layout2.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout2.velocityFloatView.put(4, 0.0f).put(5, -1.0f).put(6, 0.0f).put(7, 0.0f);

        var pbfWithVisc = new SphFluidSpec(0.5, 0.02, 1.0, 0.0, 100.0, 0.005, 0.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.001);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout2, 0.005f, 1, pbfWithVisc);
        float relVelWithVisc = layout2.velocityFloatView.get(1) - layout2.velocityFloatView.get(5);

        assertNotEquals(relVelNoVisc, relVelWithVisc, 1e-4f,
                "PBF must apply viscosity: relative velocity with viscosity=100 must differ from viscosity=0");
        assertTrue(relVelWithVisc >= 0.0f,
                "PBF viscosity must not invert sign of relative velocity into negative overshoot");
        assertTrue(Math.abs(relVelWithVisc) <= Math.abs(relVelNoVisc),
                "PBF viscosity must damp opposing relative velocities without magnification");

        // 3. PBF with surface tension > 0
        var layout3 = new FluidComputeLayout(2);
        layout3.particleCount = 2;
        layout3.positionFloatView.put(0, -0.175f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout3.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout3.positionFloatView.put(4, 0.175f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout3.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var pbfWithTension = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 10.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.001);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout3, 0.005f, 1, pbfWithTension);

        var layout4 = new FluidComputeLayout(2);
        layout4.particleCount = 2;
        layout4.positionFloatView.put(0, -0.175f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout4.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout4.positionFloatView.put(4, 0.175f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout4.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        var pbfNoTension = new SphFluidSpec(0.5, 0.02, 10.0, 0.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.001);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout4, 0.005f, 1, pbfNoTension);

        assertNotEquals(layout3.velocityFloatView.get(4), layout4.velocityFloatView.get(4), 1e-4f,
                "PBF must apply surface tension: velocities must differ when surface tension is active");
    }

    @Test
    void testWcsphFormulaParityBetweenCpuFallbackAndSphFluidSolver() {
        var spec = new SphFluidSpec(0.5, 0.02, 0.05, 20.0, 0.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);

        // Run SphFluidSolver
        var pool = new GpuParticleBuffer(2);
        pool.aliveCount = 2;
        pool.posX[0] = -0.1f; pool.posY[0] = 0.0f; pool.posZ[0] = 0.0f;
        pool.velX[0] = 0.0f; pool.velY[0] = 0.0f; pool.velZ[0] = 0.0f;
        pool.posX[1] = 0.1f; pool.posY[1] = 0.0f; pool.posZ[1] = 0.0f;
        pool.velX[1] = 0.0f; pool.velY[1] = 0.0f; pool.velZ[1] = 0.0f;

        var solver = new SphFluidSolver(2, spec);
        solver.evaluate(pool);
        double solverAccelX = solver.accelerationX(1);

        // Run CpuFallbackComputeBackend
        var layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        layout.positionFloatView.put(0, -0.1f).put(1, 0.0f).put(2, 0.0f).put(3, 1.0f);
        layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, 0.1f).put(5, 0.0f).put(6, 0.0f).put(7, 1.0f);
        layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

        float dt = 0.005f;
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, dt, 1, spec);
        float backendAccelX = layout.velocityFloatView.get(4) / dt;

        assertEquals(solverAccelX, backendAccelX, Math.abs(solverAccelX) * 0.05f,
                "CpuFallbackComputeBackend and SphFluidSolver must use unified WCSPH pressure formula (P = stiffness * (rho - rho0))");
    }

    @Test
    void testMultiParticleViscosityKineticEnergyDissipation() {
        for (SphFluidSpec.Solver solver : new SphFluidSpec.Solver[]{SphFluidSpec.Solver.WCSPH, SphFluidSpec.Solver.PBF}) {
            int count = 8;
            var layout = new FluidComputeLayout(count);
            layout.particleCount = count;

            // Arrange 8 particles in a compact cluster within smoothing radius h = 0.45
            for (int i = 0; i < count; i++) {
                float angle = (float) (i * 2.0 * Math.PI / count);
                float px = (float) Math.cos(angle) * 0.05f;
                float py = (float) Math.sin(angle) * 0.05f;
                float pz = 0.0f;
                layout.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1000.0f);
                // Particle 0 moves along Z at 1.0, others are at rest
                layout.velocityFloatView.put(i * 4, 0.0f).put(i * 4 + 1, 0.0f).put(i * 4 + 2, i == 0 ? 1.0f : 0.0f).put(i * 4 + 3, 0.0f);
            }

            float initialKineticEnergyZ = 0.5f * 1.0f * 1.0f; // 0.5 * m * vz^2

            // Zero stiffness, zero surface tension, high viscosity (100.0)
            var spec = new SphFluidSpec(0.45, 0.02, 1000.0, 0.0, 100.0, 0.005, 0.0, solver, 4, 1e-5, 0.0);
            CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);

            float finalKineticEnergyZ = 0.0f;
            float totalPz = 0.0f;
            for (int i = 0; i < count; i++) {
                float vz = layout.velocityFloatView.get(i * 4 + 2);
                finalKineticEnergyZ += 0.5f * vz * vz;
                totalPz += vz;
            }

            // 1. Kinetic energy must dissipate and NOT increase (prevent 9x kinetic explosion)
            assertTrue(finalKineticEnergyZ <= initialKineticEnergyZ,
                    solver + ": Viscosity with 8 particles must dissipate kinetic energy, was " + finalKineticEnergyZ + " > " + initialKineticEnergyZ);

            // 2. Particle 0 must not invert into negative overshoot
            float v0z = layout.velocityFloatView.get(2);
            assertTrue(v0z >= 0.0f,
                    solver + ": Viscosity must not invert sign of particle 0 velocity, was " + v0z);

            // 3. Momentum along Z must be conserved
            assertEquals(1.0f, totalPz, 1e-3f,
                    solver + ": Viscosity interaction must conserve total momentum along Z");
        }
    }

    @Test
    void testWcsphUnitRestDensityViscosityStability() {
        int count = 8;
        var layout = new FluidComputeLayout(count);
        layout.particleCount = count;

        // Arrange 8 particles in a compact cluster within smoothing radius h = 0.45
        for (int i = 0; i < count; i++) {
            float angle = (float) (i * 2.0 * Math.PI / count);
            float px = (float) Math.cos(angle) * 0.05f;
            float py = (float) Math.sin(angle) * 0.05f;
            float pz = 0.0f;
            layout.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1.0f);
            // Particle 0 moves along Z at 1.0, others are at rest
            layout.velocityFloatView.put(i * 4, 0.0f).put(i * 4 + 1, 0.0f).put(i * 4 + 2, i == 0 ? 1.0f : 0.0f).put(i * 4 + 3, 0.0f);
        }

        float initialKineticEnergyZ = 0.5f * 1.0f * 1.0f; // 0.5 * m * vz^2

        // restDensity = 1.0 (unit density), high viscosity (100.0), dt = 0.005, WCSPH
        // This heavily activates the multi-neighbor viscosity limiter (sw > 0.5) under unit density
        var spec = new SphFluidSpec(0.45, 0.02, 1.0, 0.0, 100.0, 0.005, 0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);

        float finalKineticEnergyZ = 0.0f;
        float totalPz = 0.0f;
        for (int i = 0; i < count; i++) {
            float vz = layout.velocityFloatView.get(i * 4 + 2);
            finalKineticEnergyZ += 0.5f * vz * vz;
            totalPz += vz;
        }

        // 1. Kinetic energy must dissipate and NOT blow up
        assertTrue(finalKineticEnergyZ <= initialKineticEnergyZ,
                "WCSPH with restDensity=1.0 and high viscosity must dissipate kinetic energy, was " + finalKineticEnergyZ + " > " + initialKineticEnergyZ);

        // 2. Particle 0 must not invert into negative overshoot
        float v0z = layout.velocityFloatView.get(2);
        assertTrue(v0z >= 0.0f,
                "WCSPH with restDensity=1.0 must not invert sign of particle 0 velocity, was " + v0z);

        // 3. Momentum along Z must be conserved
        assertEquals(1.0f, totalPz, 1e-3f,
                "WCSPH with restDensity=1.0 must conserve total momentum along Z");
    }

    @Test
    void testAsymmetricThreeParticleViscosityMomentumConservation() {
        for (SphFluidSpec.Solver solver : new SphFluidSpec.Solver[]{SphFluidSpec.Solver.WCSPH, SphFluidSpec.Solver.PBF}) {
            int count = 3;
            var layout = new FluidComputeLayout(count);
            layout.particleCount = count;

            layout.positionFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 1000.0f);
            layout.velocityFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 1.0f).put(3, 0.0f);

            layout.positionFloatView.put(4, 0.05f).put(5, 0.02f).put(6, 0.0f).put(7, 1000.0f);
            layout.velocityFloatView.put(4, 0.0f).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);

            layout.positionFloatView.put(8, -0.03f).put(9, 0.08f).put(10, 0.0f).put(11, 1000.0f);
            layout.velocityFloatView.put(8, 0.0f).put(9, 0.0f).put(10, 0.0f).put(11, 0.0f);

            var spec = new SphFluidSpec(0.45, 0.02, 1000.0, 0.0, 50.0, 0.005, 0.0, solver, 4, 1e-5, 0.0);
            CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, 0.005f, 1, spec);

            float totalPz = layout.velocityFloatView.get(2) + layout.velocityFloatView.get(6) + layout.velocityFloatView.get(10);
            assertEquals(1.0f, totalPz, 1e-5f, solver + ": Total Z-momentum across 3 asymmetric particles must remain exactly 1.000000");
        }
    }
}
