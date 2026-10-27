package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 2 Test Suite: Dynamic Phase Accumulator, Frozen Birth State,
 * Hard Pulse Budget, and Checkpoint Migration in WakeSpawnCoordinator.
 *
 * Enforces:
 * 1. Spacing formula: S_pulse = max(2.5 * 2 * Rb, (v * tau_min) / N_budget) with tau_min=0.20s, N_budget=8.
 * 2. Dynamic phase accumulation: dPhi = ds / S(v), residual phase carry-over in [0, 1).
 * 3. Frozen birth state: domeBaseRadius, domeMach, domeShockRegime, domeCurvatureKappa, domeEccentricity.
 * 4. Hard pulse budget: active dome count <= maxSlots under extreme speeds.
 * 5. Checkpoint migration: backward compatibility with legacy schema (residualDistance) and full rewind fidelity.
 * 6. Zero heap allocations in steady-state hot paths.
 */
public class WakeSpawnCoordinatorPhaseTest {

    @Nested
    @DisplayName("1. Spacing Formula: Geometric Minimum vs Pulse Budget")
    class SpacingFormulaTests {

        @Test
        @DisplayName("Low velocity: spacing is clamped to minimum geometric distance (5.0 * Rb)")
        void testMinimumSpacingBranchAtLowVelocity() {
            double rb = 0.5; // Base radius 0.5m -> 2.5 * 2 * Rb = 2.5m
            double v = 10.0; // 10 m/s
            // Budget spacing: (10.0 * 0.20) / 8 = 2.0 / 8 = 0.25m < 2.5m
            double spacing = WakeSpawnCoordinator.computePulseSpacing(rb, v);
            assertEquals(2.5, spacing, 1e-9, "Spacing must be clamped to 2.5 * 2 * Rb = 2.5m");
        }

        @Test
        @DisplayName("High velocity: spacing expands dynamically according to pulse budget (v * 0.20 / 8)")
        void testPulseBudgetBranchAtHighVelocity() {
            double rb = 0.5;
            double v = 686.0; // Mach 2 in air
            // Budget spacing: (686.0 * 0.20) / 8 = 137.2 / 8 = 17.15m > 2.5m
            double spacing = WakeSpawnCoordinator.computePulseSpacing(rb, v);
            assertEquals(17.15, spacing, 1e-9, "Spacing must match pulse budget 17.15m");
        }

        @Test
        @DisplayName("Crossover velocity: at v = 200 * Rb, both geometric and budget branches produce identical spacing")
        void testCrossoverPoint() {
            double rb = 0.5;
            double vCrossover = (5.0 * rb * 8.0) / 0.20; // 100.0 m/s
            double spacing = WakeSpawnCoordinator.computePulseSpacing(rb, vCrossover);
            assertEquals(2.5, spacing, 1e-9, "At crossover speed, spacing is exactly 2.5m");
        }

        @Test
        @DisplayName("Parameter validation: rejects non-positive radius, negative velocity, non-finite inputs")
        void testParameterValidation() {
            assertThrows(IllegalArgumentException.class, () -> WakeSpawnCoordinator.computePulseSpacing(0.0, 100.0));
            assertThrows(IllegalArgumentException.class, () -> WakeSpawnCoordinator.computePulseSpacing(-0.5, 100.0));
            assertThrows(IllegalArgumentException.class, () -> WakeSpawnCoordinator.computePulseSpacing(Double.NaN, 100.0));
            assertThrows(IllegalArgumentException.class, () -> WakeSpawnCoordinator.computePulseSpacing(0.5, -10.0));
            assertThrows(IllegalArgumentException.class, () -> WakeSpawnCoordinator.computePulseSpacing(0.5, Double.POSITIVE_INFINITY));
        }
    }

    @Nested
    @DisplayName("2. Dynamic Phase Accumulator & Variable Speed Cadence")
    class DynamicPhaseAccumulatorTests {

        @Test
        @DisplayName("Constant speed dynamic phase matches analytic pulse emission count")
        void testConstantSpeedPhaseEmission() {
            // maxSlots=16, maxLifetime=1.0s, maxSpawnsPerTick=10, teleport=100.0
            var coord = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 100.0);

            // Move 34.3m at v=686m/s over dt=0.05s with Rb=0.5m (S=17.15m)
            // 34.3 / 17.15 = 2.0 pulses exactly
            coord.beginTick(0.05);
            coord.addSegmentWithDynamics(
                    0, 0, 0,
                    34.3, 0, 0,
                    0.0, 0.05,
                    0.5, 343.0, 0.5, Math.toRadians(45), 0.0
            );
            coord.endTick();

            assertEquals(2, coord.getActiveDomeCount());
            assertEquals(0.0, coord.getResidualPhase(), 1e-6);

            // Domes at x = 17.15 and x = 34.30
            assertEquals(17.15, coord.getDomePosX(0), 1e-4);
            assertEquals(34.30, coord.getDomePosX(1), 1e-4);
        }

        @Test
        @DisplayName("Variable speed: accelerating across ticks preserves residual phase in [0, 1) smoothly")
        void testVariableSpeedPhaseCadence() {
            var coord = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 100.0);

            // Tick 1: v=50m/s (low speed -> S=2.5m). Move 1.5m in dt=0.03s
            // Phase = 1.5 / 2.5 = 0.6 -> 0 domes, residualPhase = 0.6
            coord.beginTick(0.03);
            coord.addSegmentWithDynamics(
                    0, 0, 0,
                    1.5, 0, 0,
                    0.0, 0.03,
                    0.5, 343.0, 0.5, Math.toRadians(45), 0.0
            );
            coord.endTick();

            assertEquals(0, coord.getActiveDomeCount());
            assertEquals(0.6, coord.getResidualPhase(), 1e-6);

            // Tick 2: v=200m/s (crossover speed -> S=5.0m). Move 3.0m in dt=0.015s
            // Added phase = 3.0 / 5.0 = 0.6. Total phase = 0.6 + 0.6 = 1.2
            // Spawns 1 dome, residualPhase = 0.2
            coord.beginTick(0.03, 0.015);
            coord.addSegmentWithDynamics(
                    1.5, 0, 0,
                    4.5, 0, 0,
                    0.03, 0.045,
                    0.5, 343.0, 0.5, Math.toRadians(45), 0.0
            );
            coord.endTick();

            assertEquals(1, coord.getActiveDomeCount());
            assertEquals(0.2, coord.getResidualPhase(), 1e-6);
        }

        @Test
        @DisplayName("Medium transition air -> water: Mach transitions below 1.0 and shock regime becomes SUBSONIC")
        void testMediumTransitionAirToWater() {
            var coord = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 100.0);
            double v = 686.0; // 686 m/s
            double rb = 0.5;

            // Tick 1 in Air: c = 343 m/s -> Mach = 2.0 -> ATTACHED_CONICAL (slender nose 0.05, 10 deg)
            coord.beginTick(0.05);
            coord.addSegmentWithDynamics(
                    0, 0, 0,
                    34.3, 0, 0,
                    0.0, 0.05,
                    rb, 343.0, 0.05, Math.toRadians(10), 0.0
            );
            coord.endTick();

            assertEquals(2, coord.getActiveDomeCount());
            assertEquals(ShockRegime.ATTACHED_CONICAL, coord.getDomeShockRegime(0));
            assertEquals(2.0f, coord.getDomeMach(0), 1e-4f);

            // Tick 2 enters Water: c = 1480 m/s -> Mach = 686 / 1480 ~ 0.4635 < 1.0 -> SUBSONIC
            coord.beginTick(0.05, 0.05);
            coord.addSegmentWithDynamics(
                    34.3, 0, 0,
                    68.6, 0, 0,
                    0.05, 0.10,
                    rb, 1480.0, 0.05, Math.toRadians(10), 0.0
            );
            coord.endTick();

            assertEquals(4, coord.getActiveDomeCount());
            // Domes 2 & 3 born in water must have SUBSONIC regime
            assertEquals(ShockRegime.SUBSONIC, coord.getDomeShockRegime(2));
            assertEquals(ShockRegime.SUBSONIC, coord.getDomeShockRegime(3));
            assertTrue(coord.getDomeMach(2) < 1.0f);
        }

        @Test
        @DisplayName("Piecewise-constant sub-tick model: exact linear interpolation for segmented accelerating trajectory")
        void testPiecewiseConstantAcceleratingTrajectoryExactInterpolation() {
            // Coordinator with maxSlots=16, maxLifetime=2.0s, maxSpawnsPerTick=10, teleport=500.0
            var coord = new WakeSpawnCoordinator(2.0, 16, 2.0, 10, 500.0);
            double rb = 0.5; // Crossover velocity = (5.0 * 0.5 * 8) / 0.20 = 100.0 m/s

            // Piecewise linear motion model: constant average velocity across each discrete 0.05s tick
            // Tick 1: t in [0.00, 0.05], x from 0 to 1.0m, v_bar = 20 m/s <= 100 m/s (S = 2.5m)
            // dPhi = 1.0 / 2.5 = 0.4. Count = 0, residualPhase = 0.4
            coord.beginTick(0.00, 0.05);
            coord.addSegmentWithDynamics(0.0, 0, 0, 1.0, 0, 0, 0.00, 0.05, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            assertEquals(0, coord.getActiveDomeCount());
            assertEquals(0.4, coord.getResidualPhase(), 1e-6);

            // Tick 2: t in [0.05, 0.10], x from 1.0 to 4.0m, v_bar = 60 m/s <= 100 m/s (S = 2.5m)
            // dPhi = 3.0 / 2.5 = 1.2. Total phase = 0.4 + 1.2 = 1.6. Count = 1, residualPhase = 0.6
            // Crosses phase 1.0: distance from segment start = (1.0 - 0.4) * 2.5 = 1.5m -> dome at x = 1.0 + 1.5 = 2.5m
            // birthTime = 0.05 + (1.5 / 3.0) * 0.05 = 0.075s
            coord.beginTick(0.05, 0.05);
            coord.addSegmentWithDynamics(1.0, 0, 0, 4.0, 0, 0, 0.05, 0.10, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            assertEquals(1, coord.getActiveDomeCount());
            assertEquals(0.6, coord.getResidualPhase(), 1e-6);
            assertEquals(2.5, coord.getDomePosX(0), 1e-5, "Pulse 1 must spawn at x = 2.5m");
            assertEquals(0.075, coord.getDomeBirthTime(0), 1e-5, "Pulse 1 birth timestamp must be 0.075s");

            // Tick 3: t in [0.10, 0.15], x from 4.0 to 9.0m, v_bar = 100 m/s (Exact crossover velocity!)
            // At crossover: S = 2.5m. dPhi = 5.0 / 2.5 = 2.0. Total phase = 0.6 + 2.0 = 2.6. Count = 2, residualPhase = 0.6
            // Pulse 2: crosses phase 2.0 -> distance from segment start = (1.0 - 0.6) * 2.5 = 1.0m -> x = 4.0 + 1.0 = 5.0m
            // birthTime = 0.10 + (1.0 / 5.0) * 0.05 = 0.110s
            // Pulse 3: crosses phase 3.0 -> distance = 1.0 + 2.5 = 3.5m -> x = 4.0 + 3.5 = 7.5m
            // birthTime = 0.10 + (3.5 / 5.0) * 0.05 = 0.135s
            coord.beginTick(0.10, 0.05);
            coord.addSegmentWithDynamics(4.0, 0, 0, 9.0, 0, 0, 0.10, 0.15, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            assertEquals(3, coord.getActiveDomeCount());
            assertEquals(0.6, coord.getResidualPhase(), 1e-6);
            assertEquals(5.0, coord.getDomePosX(1), 1e-5, "Pulse 2 must spawn at x = 5.0m");
            assertEquals(0.110, coord.getDomeBirthTime(1), 1e-5, "Pulse 2 birth timestamp must be 0.110s");
            assertEquals(7.5, coord.getDomePosX(2), 1e-5, "Pulse 3 must spawn at x = 7.5m");
            assertEquals(0.135, coord.getDomeBirthTime(2), 1e-5, "Pulse 3 birth timestamp must be 0.135s");

            // Tick 4: t in [0.15, 0.20], x from 9.0 to 16.0m, v_bar = 140 m/s > 100 m/s (Budget Branch: S = 140 * 0.20 / 8 = 3.5m)
            // dPhi = 7.0 / 3.5 = 2.0. Total phase = 0.6 + 2.0 = 2.6. Count = 2, residualPhase = 0.6
            // Pulse 4: crosses phase 4.0 -> distance from start = (1.0 - 0.6) * 3.5 = 1.4m -> x = 9.0 + 1.4 = 10.4m
            // birthTime = 0.15 + (1.4 / 7.0) * 0.05 = 0.160s
            // Pulse 5: crosses phase 5.0 -> distance = 1.4 + 3.5 = 4.9m -> x = 9.0 + 4.9 = 13.9m
            // birthTime = 0.15 + (4.9 / 7.0) * 0.05 = 0.185s
            coord.beginTick(0.15, 0.05);
            coord.addSegmentWithDynamics(9.0, 0, 0, 16.0, 0, 0, 0.15, 0.20, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            assertEquals(5, coord.getActiveDomeCount());
            assertEquals(0.6, coord.getResidualPhase(), 1e-6);
            assertEquals(10.4, coord.getDomePosX(3), 1e-5, "Pulse 4 must spawn at x = 10.4m");
            assertEquals(0.160, coord.getDomeBirthTime(3), 1e-5, "Pulse 4 birth timestamp must be 0.160s");
            assertEquals(13.9, coord.getDomePosX(4), 1e-5, "Pulse 5 must spawn at x = 13.9m");
            assertEquals(0.185, coord.getDomeBirthTime(4), 1e-5, "Pulse 5 birth timestamp must be 0.185s");

            // Tick 5: t in [0.20, 0.25], x from 16.0 to 25.0m, v_bar = 180 m/s (Budget Branch: S = 180 * 0.20 / 8 = 4.5m)
            // dPhi = 9.0 / 4.5 = 2.0. Total phase = 0.6 + 2.0 = 2.6. Count = 2, residualPhase = 0.6
            // Pulse 6: crosses phase 6.0 -> distance = (1.0 - 0.6) * 4.5 = 1.8m -> x = 16.0 + 1.8 = 17.8m
            // birthTime = 0.20 + (1.8 / 9.0) * 0.05 = 0.210s
            // Pulse 7: crosses phase 7.0 -> distance = 1.8 + 4.5 = 6.3m -> x = 16.0 + 6.3 = 22.3m
            // birthTime = 0.20 + (6.3 / 9.0) * 0.05 = 0.235s
            coord.beginTick(0.20, 0.05);
            coord.addSegmentWithDynamics(16.0, 0, 0, 25.0, 0, 0, 0.20, 0.25, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            assertEquals(7, coord.getActiveDomeCount());
            assertEquals(0.6, coord.getResidualPhase(), 1e-6);
            assertEquals(17.8, coord.getDomePosX(5), 1e-5, "Pulse 6 must spawn at x = 17.8m");
            assertEquals(0.210, coord.getDomeBirthTime(5), 1e-5, "Pulse 6 birth timestamp must be 0.210s");
            assertEquals(22.3, coord.getDomePosX(6), 1e-5, "Pulse 7 must spawn at x = 22.3m");
            assertEquals(0.235, coord.getDomeBirthTime(6), 1e-5, "Pulse 7 birth timestamp must be 0.235s");
        }

        @Test
        @DisplayName("Continuous acceleration: subsegment refinement converges toward analytical kinematic reference")
        void testContinuousAccelerationConvergenceUnderSubsegmentRefinement() {
            // Continuous motion: a = 800 m/s^2, x(t) = 400 * t^2 from t = 0 to 0.10s.
            // Rb = 0.5m. Spacing at low speeds is S = 2.5m.
            // Target pulse 1 position: x_target = 2.5m.
            // Exact continuous physics time: t_phys = sqrt(2.5 / 400) = sqrt(0.00625) = 0.07905694s.
            double tPhys = Math.sqrt(2.5 / 400.0);
            double rb = 0.5;

            // Resolution 1: Coarse (1 segment per 0.05s tick)
            var coordCoarse = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 500.0);
            coordCoarse.beginTick(0.00, 0.05);
            coordCoarse.addSegmentWithDynamics(0.0, 0, 0, 1.0, 0, 0, 0.00, 0.05, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coordCoarse.endTick();
            coordCoarse.beginTick(0.05, 0.05);
            coordCoarse.addSegmentWithDynamics(1.0, 0, 0, 4.0, 0, 0, 0.05, 0.10, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coordCoarse.endTick();

            double tCoarse = coordCoarse.getDomeBirthTime(0);
            double errCoarse = Math.abs(tCoarse - tPhys);
            assertEquals(0.075, tCoarse, 1e-5); // Linear interpolation across [0.05, 0.10]

            // Resolution 2: Refined (N = 5 subsegments per tick, dt = 0.01s)
            var coordRefined = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 500.0);
            double tPrev = 0.0;
            double xPrev = 0.0;
            for (int tick = 0; tick < 2; tick++) {
                double tickStart = tick * 0.05;
                coordRefined.beginTick(tickStart, 0.05);
                for (int sub = 1; sub <= 5; sub++) {
                    double tCurr = tickStart + sub * 0.01;
                    double xCurr = 400.0 * tCurr * tCurr;
                    coordRefined.addSegmentWithDynamics(xPrev, 0, 0, xCurr, 0, 0, tPrev, tCurr, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
                    tPrev = tCurr;
                    xPrev = xCurr;
                }
                coordRefined.endTick();
            }

            double tRefined = coordRefined.getDomeBirthTime(0);
            double errRefined = Math.abs(tRefined - tPhys);

            // Resolution 3: High resolution (N = 50 subsegments per tick, dt = 0.001s)
            var coordFine = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 500.0);
            tPrev = 0.0;
            xPrev = 0.0;
            for (int tick = 0; tick < 2; tick++) {
                double tickStart = tick * 0.05;
                coordFine.beginTick(tickStart, 0.05);
                for (int sub = 1; sub <= 50; sub++) {
                    double tCurr = tickStart + sub * 0.001;
                    double xCurr = 400.0 * tCurr * tCurr;
                    coordFine.addSegmentWithDynamics(xPrev, 0, 0, xCurr, 0, 0, tPrev, tCurr, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
                    tPrev = tCurr;
                    xPrev = xCurr;
                }
                coordFine.endTick();
            }

            double tFine = coordFine.getDomeBirthTime(0);
            double errFine = Math.abs(tFine - tPhys);

            // Rigorous numerical convergence assertions:
            // 1. Error monotonically strictly decreases with subsegment refinement
            assertTrue(errRefined < errCoarse, "Refined error (" + errRefined + ") must be smaller than coarse error (" + errCoarse + ")");
            assertTrue(errFine < errRefined, "Fine error (" + errFine + ") must be smaller than refined error (" + errRefined + ")");
            // 2. High-resolution error converges to within 0.1ms of physical continuous reference
            assertTrue(errFine < 1.0e-4, "High-resolution error must be < 0.1ms, got: " + errFine);
            assertEquals(tPhys, tFine, 1.0e-4, "Fine birth time must match continuous kinematic reference");
        }

        @Test
        @DisplayName("Subsegment invariance: dividing a physical segment into multiple subsegments yields identical pulse positions")
        void testSubsegmentInvariance() {
            double rb = 0.5;
            // Case A: Single segment of 35.0m at v = 700 m/s (S = 700 * 0.20 / 8 = 17.5m)
            // 35.0 / 17.5 = 2.0 pulses -> pulses at x = 17.5m and x = 35.0m
            var coordA = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 100.0);
            coordA.beginTick(0.05);
            coordA.addSegmentWithDynamics(0, 0, 0, 35.0, 0, 0, 0.0, 0.05, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            coordA.endTick();

            // Case B: Same trajectory divided into 5 subsegments of 7.0m each (dt = 0.01s)
            // Each subsegment has v = 7.0 / 0.01 = 700 m/s (identical speed and spacing S = 17.5m)
            var coordB = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 100.0);
            coordB.beginTick(0.05);
            for (int i = 0; i < 5; i++) {
                double xStart = i * 7.0;
                double xEnd = (i + 1) * 7.0;
                double tStart = i * 0.01;
                double tEnd = (i + 1) * 0.01;
                coordB.addSegmentWithDynamics(xStart, 0, 0, xEnd, 0, 0, tStart, tEnd, rb, 343.0, 0.1, Math.toRadians(15), 0.0);
            }
            coordB.endTick();

            assertEquals(coordA.getActiveDomeCount(), coordB.getActiveDomeCount(), "Both must produce identical pulse count");
            assertEquals(2, coordA.getActiveDomeCount());
            assertEquals(coordA.getResidualPhase(), coordB.getResidualPhase(), 1e-6, "Residual phase must match");

            for (int i = 0; i < coordA.getActiveDomeCount(); i++) {
                assertEquals(coordA.getDomePosX(i), coordB.getDomePosX(i), 1e-5, "Pulse " + i + " posX must match identically");
                assertEquals(coordA.getDomeBirthTime(i), coordB.getDomeBirthTime(i), 1e-5, "Pulse " + i + " birthTime must match identically");
            }
        }
    }

    @Nested
    @DisplayName("3. Frozen Birth State Immutability")
    class FrozenBirthStateTests {

        @Test
        @DisplayName("Dome birth properties (radius, Mach, regime, curvature) remain immutable across ticks")
        void testFrozenBirthStateImmutability() {
            var coord = new WakeSpawnCoordinator(2.0, 16, 2.0, 10, 500.0);

            // Tick 1: Spawn dome at Mach 2.5, Rb=0.2m, sharp nose (ATTACHED_CONICAL)
            coord.beginTick(0.05);
            coord.addSegmentWithDynamics(
                    0, 0, 0,
                    30.0, 0, 0,
                    0.0, 0.05,
                    0.2, 343.0, 0.05, Math.toRadians(10), 0.0
            );
            coord.endTick();

            assertTrue(coord.getActiveDomeCount() > 0);
            float birthRb0 = coord.getDomeBaseRadius(0);
            float birthMach0 = coord.getDomeMach(0);
            ShockRegime birthRegime0 = coord.getDomeShockRegime(0);
            float birthKappa0 = coord.getDomeCurvatureKappa(0);
            float birthEcc0 = coord.getDomeEccentricity(0);

            assertEquals(0.2f, birthRb0, 1e-5f);
            assertTrue(birthMach0 > 1.5f);
            assertEquals(ShockRegime.ATTACHED_CONICAL, birthRegime0);

            // Tick 2: Projectile transforms to Mach 5.0, Rb=1.0m, blunt nose (DETACHED_BOW)
            coord.beginTick(0.05, 0.05);
            coord.addSegmentWithDynamics(
                    30.0, 0, 0,
                    150.0, 0, 0,
                    0.05, 0.10,
                    1.0, 343.0, 0.80, Math.toRadians(45), 0.0
            );
            coord.endTick();

            // Verify slot 0 STILL has exact original birth properties!
            assertEquals(birthRb0, coord.getDomeBaseRadius(0), 1e-5f, "Base radius of dome 0 must remain frozen");
            assertEquals(birthMach0, coord.getDomeMach(0), 1e-5f, "Mach of dome 0 must remain frozen");
            assertEquals(birthRegime0, coord.getDomeShockRegime(0), "Regime of dome 0 must remain frozen");
            assertEquals(birthKappa0, coord.getDomeCurvatureKappa(0), 1e-5f, "Kappa of dome 0 must remain frozen");
            assertEquals(birthEcc0, coord.getDomeEccentricity(0), 1e-5f, "Eccentricity of dome 0 must remain frozen");

            // Newer dome in a later slot has the new properties
            int newestSlot = coord.getActiveDomeCount() - 1;
            assertEquals(1.0f, coord.getDomeBaseRadius(newestSlot), 1e-5f);
            assertEquals(ShockRegime.DETACHED_BOW, coord.getDomeShockRegime(newestSlot));
        }

        @Test
        @DisplayName("Zero nose bluntness (sharp apex): does not throw IllegalArgumentException, curvature is 0.0, eccentricity is exact")
        void testZeroNoseBluntnessSharpApexSubsonicAndSupersonic() {
            var coord = new WakeSpawnCoordinator(2.0, 16, 2.0, 10, 500.0);

            // Case 1: Subsonic with noseBluntness = 0.0
            coord.beginTick(0.00, 0.05);
            assertDoesNotThrow(() -> {
                coord.addSegmentWithDynamics(
                        0, 0, 0,
                        10.0, 0, 0,
                        0.0, 0.05,
                        0.5, 343.0, 0.0, Math.toRadians(15), 0.0
                );
            });
            coord.endTick();

            assertTrue(coord.getActiveDomeCount() > 0);
            assertEquals(ShockRegime.SUBSONIC, coord.getDomeShockRegime(0));
            assertEquals(0.0f, coord.getDomeCurvatureKappa(0), 1e-6f);
            assertEquals(1.0f, coord.getDomeEccentricity(0), 1e-6f);

            coord.clear();

            // Case 2: Supersonic (Mach 2.0) with noseBluntness = 0.0 and slender half angle -> ATTACHED_CONICAL
            coord.beginTick(0.00, 0.05);
            assertDoesNotThrow(() -> {
                coord.addSegmentWithDynamics(
                        0, 0, 0,
                        34.3, 0, 0, // v = 686 m/s -> Mach 2.0
                        0.0, 0.05,
                        0.5, 343.0, 0.0, Math.toRadians(15), 0.0
                );
            });
            coord.endTick();

            assertTrue(coord.getActiveDomeCount() > 0);
            assertEquals(ShockRegime.ATTACHED_CONICAL, coord.getDomeShockRegime(0));
            assertEquals(0.0f, coord.getDomeCurvatureKappa(0), 1e-6f, "Apex of sharp cone must have zero curvature (straight generatrix)");
            float expectedEcc = (float) QuadricProfileMath.hyperbolicEccentricity(2.0);
            assertEquals(expectedEcc, coord.getDomeEccentricity(0), 1e-5f);

            coord.clear();

            // Case 3: Supersonic (Mach 2.0) with noseBluntness = 0.0 but blunt angle -> DETACHED_BOW (regime detached, but rn=0)
            coord.beginTick(0.00, 0.05);
            assertDoesNotThrow(() -> {
                coord.addSegmentWithDynamics(
                        0, 0, 0,
                        34.3, 0, 0, // v = 686 m/s -> Mach 2.0
                        0.0, 0.05,
                        0.5, 343.0, 0.0, Math.toRadians(85), 0.0 // wide angle forces detached bow
                );
            });
            coord.endTick();

            assertTrue(coord.getActiveDomeCount() > 0);
            assertEquals(ShockRegime.DETACHED_BOW, coord.getDomeShockRegime(0));
            assertEquals(0.0f, coord.getDomeCurvatureKappa(0), 1e-6f, "rn = 0 must safely produce zero curvature without throwing");
            assertEquals(expectedEcc, coord.getDomeEccentricity(0), 1e-5f);
        }
    }

    @Nested
    @DisplayName("4. Hard Pulse Budget & FIFO Slot Management")
    class HardPulseBudgetTests {

        @Test
        @DisplayName("Hard pulse budget: under high speed, active domes never exceed maxSlots")
        void testHardPulseBudgetMaintained() {
            int maxSlots = 8;
            double tau = 0.20; // 0.20s lifetime
            var coord = new WakeSpawnCoordinator(2.0, maxSlots, tau, 10, 500.0);

            // Run at extreme speed v = 1000 m/s for 20 ticks (dt=0.05s)
            double x = 0.0;
            double t = 0.0;
            for (int tick = 0; tick < 20; tick++) {
                coord.beginTick(t, 0.05);
                coord.addSegmentWithDynamics(
                        x, 0, 0,
                        x + 50.0, 0, 0,
                        t, t + 0.05,
                        0.5, 343.0, 0.5, Math.toRadians(45), 0.0
                );
                coord.endTick();
                x += 50.0;
                t += 0.05;

                // Active dome count must strictly respect maxSlots budget
                assertTrue(coord.getActiveDomeCount() <= maxSlots,
                        "Active dome count must never exceed maxSlots=" + maxSlots + ", got: " + coord.getActiveDomeCount());
            }
        }

        @Test
        @DisplayName("Hard pulse budget N_budget=8 strictly enforced even when maxSlots=16 or 32 with large lifetime")
        void testHardPulseBudgetStrictlyEnforcedWithCapacity16And32() {
            // Coordinator configured with maxSlots=32 and maxLifetime=2.0s (10x tauMin)
            int maxSlots = 32;
            var coord = new WakeSpawnCoordinator(2.0, maxSlots, 2.0, 10, 500.0);

            // Run at extreme speed v = 1000 m/s for 50 ticks (dt=0.05s)
            // Each tick moves 50m. S = (1000 * 0.20) / 8 = 25.0m -> exactly 2 dynamic pulses per tick
            double x = 0.0;
            double t = 0.0;
            for (int tick = 0; tick < 50; tick++) {
                coord.beginTick(t, 0.05);
                coord.addSegmentWithDynamics(
                        x, 0, 0,
                        x + 50.0, 0, 0,
                        t, t + 0.05,
                        0.5, 343.0, 0.5, Math.toRadians(45), 0.0
                );
                coord.endTick();
                x += 50.0;
                t += 0.05;

                // At every single tick, active dynamic pulses must NEVER exceed DEFAULT_PULSE_BUDGET (8)
                assertTrue(coord.getActiveDomeCount() <= WakeSpawnCoordinator.DEFAULT_PULSE_BUDGET,
                        "Active dome count (" + coord.getActiveDomeCount() + ") must never exceed DEFAULT_PULSE_BUDGET=8 even when maxSlots=" + maxSlots);
                assertEquals(coord.getActiveDomeCount(), coord.getActiveDynamicDomeCount());

                // After 4 ticks (8 pulses born), active count must plateau at exactly 8
                if (tick >= 4) {
                    assertEquals(WakeSpawnCoordinator.DEFAULT_PULSE_BUDGET, coord.getActiveDomeCount(),
                            "Active dynamic count must remain at hard budget 8 in steady state");
                }
            }

            // Slots 8 to 31 must remain completely untouched (birthSequenceId == 0L, active == false)
            for (int slot = 8; slot < maxSlots; slot++) {
                assertEquals(0L, coord.getDomeBirthSequenceId(slot), "Slots beyond pulse budget 8 must never be allocated");
                assertFalse(coord.isDomeActive(slot), "Slots beyond pulse budget 8 must remain inactive");
            }
        }

        @Test
        @DisplayName("Legacy addSegment is uncapped by dynamic pulse budget: can utilize full maxSlots=16 capacity")
        void testLegacyAddSegmentUncappedByDynamicBudget() {
            // Coordinator with maxSlots=16
            var coord = new WakeSpawnCoordinator(2.0, 16, 1.0, 20, 100.0);

            // Move 32m with fixed spacing 2.0m in a single tick -> generates exactly 16 domes
            coord.beginTick(0.1);
            coord.addSegment(0, 0, 0, 32.0, 0, 0, 0.0, 0.1);
            coord.endTick();

            // Legacy addSegment uses full capacity of 16 slots without being capped to 8
            assertEquals(16, coord.getActiveDomeCount(), "Legacy addSegment must utilize full maxSlots capacity");
            assertEquals(0, coord.getActiveDynamicDomeCount(), "Legacy domes must not be marked dynamic");
        }
    }

    @Nested
    @DisplayName("5. Checkpoint Migration & Bitwise Rewind Verification")
    class CheckpointMigrationTests {

        @Test
        @DisplayName("Legacy checkpoint with residualDistance restores cleanly into dynamic phase coordinator")
        void testLegacyCheckpointMigration() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

            // Legacy checkpoint created from baseline schema (spacing=2.0, residualDistance=1.2)
            WakeSpawnCoordinator.Checkpoint legacyCp = new WakeSpawnCoordinator.Checkpoint(
                    2.0, 8, 1.0, 10, 25.0,
                    0.05, 1.2, 0L,
                    new double[8], new double[8], new double[8],
                    new float[8], new float[8], new float[8],
                    new float[8], new float[8], new long[8], new boolean[8]
            );

            coord.restoreCheckpoint(legacyCp);

            // Verified migration: residualPhase = 1.2 / 2.0 = 0.6
            assertEquals(0.6, coord.getResidualPhase(), 1e-9);
            assertEquals(1.2, coord.getResidualDistance(), 1e-9);
        }

        @Test
        @DisplayName("Legacy checkpoint restoration preserves exact physical continuation and next pulse timing")
        void testLegacyCheckpointRestoresPhysicalContinuation() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

            // Legacy checkpoint with spacing=2.0m, residualDistance=1.2m at timelineTime=0.05s
            WakeSpawnCoordinator.Checkpoint legacyCp = new WakeSpawnCoordinator.Checkpoint(
                    2.0, 8, 1.0, 10, 25.0,
                    0.05, 1.2, 0L,
                    new double[8], new double[8], new double[8],
                    new float[8], new float[8], new float[8],
                    new float[8], new float[8], new long[8], new boolean[8]
            );

            coord.restoreCheckpoint(legacyCp);

            // Next tick: projectile advances 1.0m from (0,0,0) to (1.0,0,0) over dt=0.05s [0.05, 0.10]
            // Total distance = 1.2 + 1.0 = 2.2m >= 2.0m -> exactly 1 dome must spawn!
            // Distance from segment start to dome: 2.0 - 1.2 = 0.8m -> dome at x = 0.8m
            // Sub-tick birth time: 0.05 + (0.8 / 1.0) * 0.05 = 0.090s
            // Residual distance after tick: 2.2 - 2.0 = 0.2m
            // Residual phase after tick: 0.2 / 2.0 = 0.10
            coord.beginTick(0.05, 0.05);
            coord.addSegment(0, 0, 0, 1.0, 0, 0, 0.05, 0.10);
            coord.endTick();

            assertEquals(1, coord.getActiveDomeCount());
            assertEquals(0.8, coord.getDomePosX(0), 1e-5, "Next dome must spawn at exact expected position x=0.8m");
            assertEquals(0.090, coord.getDomeBirthTime(0), 1e-5, "Next dome must have exact expected birth timestamp 0.090s");
            assertEquals(0.2, coord.getResidualDistance(), 1e-5, "Residual distance must be exactly 0.2m");
            assertEquals(0.10, coord.getResidualPhase(), 1e-5, "Residual phase must be exactly 0.10");
        }

        @Test
        @DisplayName("Legacy checkpoint populates safe default values for Frozen Birth State arrays")
        void testLegacyCheckpointDefaultFrozenBirthStates() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

            double[] posX = new double[8];
            posX[0] = 5.0;
            boolean[] active = new boolean[8];
            active[0] = true;
            long[] seq = new long[8];
            seq[0] = 1L;

            WakeSpawnCoordinator.Checkpoint legacyCp = new WakeSpawnCoordinator.Checkpoint(
                    2.0, 8, 1.0, 10, 25.0,
                    0.05, 0.0, 1L,
                    posX, new double[8], new double[8],
                    new float[8], new float[8], new float[8],
                    new float[8], new float[8], seq, active
            );

            coord.restoreCheckpoint(legacyCp);

            assertTrue(coord.isDomeActive(0));
            // Default base radius: spacing / MIN_SPACING_RADIUS_FACTOR = 2.0 / 5.0 = 0.4f
            assertEquals(0.4f, coord.getDomeBaseRadius(0), 1e-5f);
            assertEquals(0.0f, coord.getDomeMach(0), 1e-5f);
            assertEquals(ShockRegime.SUBSONIC, coord.getDomeShockRegime(0));
            assertEquals(0.0f, coord.getDomeCurvatureKappa(0), 1e-5f);
            assertEquals(1.0f, coord.getDomeEccentricity(0), 1e-5f);
            assertFalse(coord.isDomeDynamic(0));
        }

        @Test
        @DisplayName("Full checkpoint rewind: restoring snapshot produces bitwise identical simulation replay")
        void testDynamicCheckpointRewindFidelity() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 100.0);

            // Advance 2 ticks
            coord.beginTick(0.05);
            coord.addSegmentWithDynamics(0, 0, 0, 20.0, 0, 0, 0.0, 0.05, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            coord.beginTick(0.05, 0.05);
            coord.addSegmentWithDynamics(20.0, 0, 0, 40.0, 0, 0, 0.05, 0.10, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            WakeSpawnCoordinator.Checkpoint cp = coord.createCheckpoint();
            int activeAtCp = coord.getActiveDomeCount();
            double phaseAtCp = coord.getResidualPhase();

            // Branch A: advance 2 more ticks
            coord.beginTick(0.10, 0.05);
            coord.addSegmentWithDynamics(40.0, 0, 0, 60.0, 0, 0, 0.10, 0.15, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            coord.beginTick(0.15, 0.05);
            coord.addSegmentWithDynamics(60.0, 0, 0, 80.0, 0, 0, 0.15, 0.20, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            WakeSpawnCoordinator.Checkpoint cpA = coord.createCheckpoint();

            // Rewind to checkpoint
            coord.restoreCheckpoint(cp);
            assertEquals(activeAtCp, coord.getActiveDomeCount(), "Active count must match checkpoint");
            assertEquals(phaseAtCp, coord.getResidualPhase(), 1e-9, "Phase must match checkpoint");

            // Branch B: re-advance exact same 2 ticks
            coord.beginTick(0.10, 0.05);
            coord.addSegmentWithDynamics(40.0, 0, 0, 60.0, 0, 0, 0.10, 0.15, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            coord.beginTick(0.15, 0.05);
            coord.addSegmentWithDynamics(60.0, 0, 0, 80.0, 0, 0, 0.15, 0.20, 0.5, 343.0, 0.1, Math.toRadians(15), 0.0);
            coord.endTick();

            WakeSpawnCoordinator.Checkpoint cpB = coord.createCheckpoint();

            // Bitwise scalar equality across replay branches
            assertEquals(Double.doubleToRawLongBits(cpA.spacing()), Double.doubleToRawLongBits(cpB.spacing()), "spacing bitwise match");
            assertEquals(cpA.maxSlots(), cpB.maxSlots());
            assertEquals(Double.doubleToRawLongBits(cpA.maxLifetime()), Double.doubleToRawLongBits(cpB.maxLifetime()));
            assertEquals(cpA.maxSpawnsPerTick(), cpB.maxSpawnsPerTick());
            assertEquals(Double.doubleToRawLongBits(cpA.teleportThreshold()), Double.doubleToRawLongBits(cpB.teleportThreshold()));
            assertEquals(Double.doubleToRawLongBits(cpA.timelineTime()), Double.doubleToRawLongBits(cpB.timelineTime()));
            assertEquals(Double.doubleToRawLongBits(cpA.residualDistance()), Double.doubleToRawLongBits(cpB.residualDistance()));
            assertEquals(Double.doubleToRawLongBits(cpA.residualPhase()), Double.doubleToRawLongBits(cpB.residualPhase()));
            assertEquals(cpA.globalSequenceCounter(), cpB.globalSequenceCounter());

            // Bitwise array equality across all 17 SOA state arrays
            assertArrayEquals(cpA.domePosX(), cpB.domePosX(), "domePosX array bitwise match");
            assertArrayEquals(cpA.domePosY(), cpB.domePosY(), "domePosY array bitwise match");
            assertArrayEquals(cpA.domePosZ(), cpB.domePosZ(), "domePosZ array bitwise match");
            assertArrayEquals(cpA.domeDirX(), cpB.domeDirX(), "domeDirX array bitwise match");
            assertArrayEquals(cpA.domeDirY(), cpB.domeDirY(), "domeDirY array bitwise match");
            assertArrayEquals(cpA.domeDirZ(), cpB.domeDirZ(), "domeDirZ array bitwise match");
            assertArrayEquals(cpA.domeAge(), cpB.domeAge(), "domeAge array bitwise match");
            assertArrayEquals(cpA.domeMaxLifetime(), cpB.domeMaxLifetime(), "domeMaxLifetime array bitwise match");
            assertArrayEquals(cpA.domeBirthSequenceId(), cpB.domeBirthSequenceId(), "domeBirthSequenceId array bitwise match");
            assertArrayEquals(cpA.domeActive(), cpB.domeActive(), "domeActive array bitwise match");
            assertArrayEquals(cpA.domeBirthTime(), cpB.domeBirthTime(), "domeBirthTime array bitwise match");
            assertArrayEquals(cpA.domeBaseRadius(), cpB.domeBaseRadius(), "domeBaseRadius array bitwise match");
            assertArrayEquals(cpA.domeMach(), cpB.domeMach(), "domeMach array bitwise match");
            assertArrayEquals(cpA.domeShockRegime(), cpB.domeShockRegime(), "domeShockRegime array bitwise match");
            assertArrayEquals(cpA.domeCurvatureKappa(), cpB.domeCurvatureKappa(), "domeCurvatureKappa array bitwise match");
            assertArrayEquals(cpA.domeEccentricity(), cpB.domeEccentricity(), "domeEccentricity array bitwise match");
            assertArrayEquals(cpA.domeIsDynamic(), cpB.domeIsDynamic(), "domeIsDynamic array bitwise match");
        }
    }

    @Nested
    @DisplayName("6. Zero Heap Allocation in Hot Path (Iron Rule 3)")
    class ZeroAllocationTests {

        @Test
        @DisplayName("addSegmentWithDynamics and endTick allocate strictly 0 bytes in steady state with AerodynamicSpawnListener")
        void testZeroAllocationInHotPath() {
            var coord = new WakeSpawnCoordinator(2.0, 16, 0.5, 10, 200.0);

            // Register AerodynamicSpawnListener to audit listener callback overhead
            long[] spawnCounter = new long[1];
            coord.setAerodynamicSpawnListener((slot, birthSeq, birthTime, x, y, z, dx, dy, dz, maxLife, rb, mach, regime, kappa, ecc) -> {
                spawnCounter[0]++;
            });

            // Warmup JIT
            double x = 0.0;
            double t = 0.0;
            for (int i = 0; i < 20_000; i++) {
                coord.beginTick(t, 0.05);
                coord.addSegmentWithDynamics(x, 0, 0, x + 10.0, 0, 0, t, t + 0.05, 0.3, 343.0, 0.2, Math.toRadians(30), 0.0);
                coord.endTick();
                x += 10.0;
                t += 0.05;
            }

            ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
            assertTrue(mxBean instanceof com.sun.management.ThreadMXBean, "ThreadMXBean must be Sun/Oracle JVM implementation");
            com.sun.management.ThreadMXBean sunBean = (com.sun.management.ThreadMXBean) mxBean;
            assertTrue(sunBean.isThreadAllocatedMemorySupported(), "Thread allocated memory measurement must be supported");
            sunBean.setThreadAllocatedMemoryEnabled(true);

            long spawnsBefore = spawnCounter[0];

            // Steady state audit: measure 1,000 consecutive active simulation ticks
            long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();
            for (int i = 20_000; i < 21_000; i++) {
                coord.beginTick(t, 0.05);
                coord.addSegmentWithDynamics(x, 0, 0, x + 10.0, 0, 0, t, t + 0.05, 0.3, 343.0, 0.2, Math.toRadians(30), 0.0);
                coord.endTick();
                x += 10.0;
                t += 0.05;
            }
            long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
            long allocated = afterBytes - beforeBytes;

            // Verify that spawns and listener callbacks actively occurred during the audit window
            assertTrue(spawnCounter[0] > spawnsBefore, "Listener must have been actively invoked during the 1,000 ticks");
            assertEquals(0L, allocated, "Hot simulation path must allocate strictly 0 bytes on heap (Iron Rule 3)");
        }
    }
}
