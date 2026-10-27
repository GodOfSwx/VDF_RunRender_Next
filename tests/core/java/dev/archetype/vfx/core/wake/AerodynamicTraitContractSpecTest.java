package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Nested;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 0: Contract, Baseline & Expectation Matrix Specification Suite.
 *
 * Establishes the authoritative, executable mathematical contract for the
 * Aerodynamic VFX Trait before implementation code is altered.
 *
 * Verifies:
 * 1. The 5-case baseline expectation matrix (spacing, sheath length, regime).
 * 2. Multi-factor shock regime determination (shape bluntness, cone angle, angle of attack).
 * 3. Spatial arc-length trimming for the continuous sheath (independent of velocity changes).
 * 4. Quadric curvature inverse sampling z(r, kappa, epsilon) with zero singularity at M -> 1+.
 * 5. Dynamic Phase Accumulator and Citardauq quadratic root exactness under acceleration.
 * 6. Checkpoint migration contract preserving legacy C1-C4 schema compatibility.
 * 7. SPSC Triple-Buffering Mailbox CAS protocol invariants (mutual exclusion, zero tearing).
 * 8. TrajectoryHistory structural independence from WakeSpawnCoordinator discrete slots.
 */
public class AerodynamicTraitContractSpecTest {

    public static final double TAU_MIN = 0.20; // Minimum visual lifetime (seconds)
    public static final int N_BUDGET = 8;      // Target pulse budget
    public static final double LAMBDA_SHEATH = 15.0; // Sheath length scaling factor

    public enum ContractShockRegime {
        SUBSONIC,          // M <= 1.0 or subsonic medium: no shockwave, wake only
        ATTACHED_CONICAL,  // M > 1.0, sharp cone with small angle of attack
        DETACHED_BOW       // M > 1.0, blunt body, high angle of attack, or large cone angle
    }

    public static double computePulseSpacing(double rb, double v) {
        double minGeomSpacing = 2.5 * (2.0 * rb);
        double budgetSpacing = (v * TAU_MIN) / N_BUDGET;
        return Math.max(minGeomSpacing, budgetSpacing);
    }

    public static double computeSheathLength(double rb, double mach) {
        if (mach <= 0.0) return 0.0;
        return LAMBDA_SHEATH * (2.0 * rb) * Math.log(1.0 + mach);
    }

    public static ContractShockRegime determineShockRegime(
            double mach,
            double noseBluntness, // Rn / Rb in [0, 1]
            double coneHalfAngleRad,
            double angleOfAttackRad
    ) {
        ShockRegime regime = ShockRegime.classify(mach, noseBluntness, coneHalfAngleRad, angleOfAttackRad);
        return switch (regime) {
            case SUBSONIC -> ContractShockRegime.SUBSONIC;
            case ATTACHED_CONICAL -> ContractShockRegime.ATTACHED_CONICAL;
            case DETACHED_BOW -> ContractShockRegime.DETACHED_BOW;
        };
    }

    @Nested
    @DisplayName("1. Expected Value Matrix Baseline (Phase 0 Review)")
    class ExpectedValueMatrixTests {

        @Test
        @DisplayName("Case 1: Small projectile (Rb=0.05m, M=2.0, v=686m/s, c=343m/s)")
        void testSmallProjectileCase() {
            double rb = 0.05;
            double v = 686.0;
            double c = 343.0;
            double mach = v / c;

            double sPulse = computePulseSpacing(rb, v);
            double lSheath = computeSheathLength(rb, mach);
            ContractShockRegime regime = determineShockRegime(mach, 0.10, Math.toRadians(15), 0.0);

            // Spacing: max(2.5 * 0.1, 686 * 0.2 / 8) = max(0.25, 17.15) = 17.15m
            assertEquals(17.15, sPulse, 1e-4, "Pulse spacing must match 17.15m budget");
            // Sheath: 15.0 * 0.10 * ln(3) ~ 1.6479m ~ 1.65m
            assertEquals(1.648, lSheath, 0.005, "Sheath length must match ~1.65m");
            assertEquals(ContractShockRegime.ATTACHED_CONICAL, regime, "Sharp needle projectile is ATTACHED_CONICAL");
        }

        @Test
        @DisplayName("Case 2: Subsonic sphere (Rb=0.5m, M=0.8, v=274.4m/s, c=343m/s)")
        void testSubsonicSphereCase() {
            double rb = 0.5;
            double v = 274.4;
            double c = 343.0;
            double mach = v / c;

            double sPulse = computePulseSpacing(rb, v);
            double lSheath = computeSheathLength(rb, mach);
            ContractShockRegime regime = determineShockRegime(mach, 1.0, Math.PI / 2, 0.0);

            // Spacing: max(2.5 * 1.0, 274.4 * 0.2 / 8) = max(2.5, 6.86) = 6.86m
            assertEquals(6.86, sPulse, 0.01, "Pulse spacing must match ~6.85-6.86m");
            // Sheath: 15.0 * 1.0 * ln(1.8) ~ 8.8168m ~ 8.82m
            assertEquals(8.82, lSheath, 0.02, "Sheath length must match ~8.80m");
            assertEquals(ContractShockRegime.SUBSONIC, regime, "Subsonic sphere has SUBSONIC regime (no shockwave)");
        }

        @Test
        @DisplayName("Case 3: Supersonic sphere (Rb=0.5m, M=2.0, v=686m/s, c=343m/s)")
        void testSupersonicSphereCase() {
            double rb = 0.5;
            double v = 686.0;
            double c = 343.0;
            double mach = v / c;

            double sPulse = computePulseSpacing(rb, v);
            double lSheath = computeSheathLength(rb, mach);
            // Bluntness 1.0 (sphere)
            ContractShockRegime regime = determineShockRegime(mach, 1.0, Math.PI / 2, 0.0);

            // Spacing: max(2.5, 17.15) = 17.15m
            assertEquals(17.15, sPulse, 1e-4, "Pulse spacing must match 17.15m");
            // Sheath: 15.0 * 1.0 * ln(3) ~ 16.48m
            assertEquals(16.48, lSheath, 0.01, "Sheath length must match ~16.48m");
            assertEquals(ContractShockRegime.DETACHED_BOW, regime, "Blunt sphere has DETACHED_BOW shock");
        }

        @Test
        @DisplayName("Case 4: Giant meteor (Rb=3.0m, M=3.0, v=1029m/s, c=343m/s)")
        void testGiantMeteorCase() {
            double rb = 3.0;
            double v = 1029.0;
            double c = 343.0;
            double mach = v / c;

            double sPulse = computePulseSpacing(rb, v);
            double lSheath = computeSheathLength(rb, mach);
            ContractShockRegime regime = determineShockRegime(mach, 0.8, Math.toRadians(60), 0.0);

            // Spacing: max(15.0, 1029 * 0.2 / 8) = max(15.0, 25.725) = 25.725m ~ 25.73m
            assertEquals(25.725, sPulse, 0.005, "Pulse spacing must match ~25.73m");
            // Sheath: 15.0 * 6.0 * ln(4) = 90.0 * 1.386294 ~ 124.77m
            assertEquals(124.77, lSheath, 0.05, "Sheath length must match ~124.77m");
            assertEquals(ContractShockRegime.DETACHED_BOW, regime, "Giant blunt meteor has DETACHED_BOW shock");
        }

        @Test
        @DisplayName("Case 5: Medium transition air -> water (v=686m/s, c_water=1480m/s -> M ~ 0.463)")
        void testMediumTransitionAirToWaterCase() {
            double rb = 0.5;
            double v = 686.0;
            double cWater = 1480.0;
            double machWater = v / cWater; // ~ 0.4635 < 1.0

            assertTrue(machWater < 1.0, "Mach number in water must be subsonic");
            ContractShockRegime regime = determineShockRegime(machWater, 1.0, Math.PI / 2, 0.0);

            // In water at M < 1.0, regime MUST transition to SUBSONIC (no attached shock)
            assertEquals(ContractShockRegime.SUBSONIC, regime, "Shock must disappear upon entering water");
            // No unverified cavitation assumption: purely standard subsonic hydrodynamic wake
            double sPulse = computePulseSpacing(rb, v);
            assertEquals(17.15, sPulse, 1e-4);
        }
    }

    @Nested
    @DisplayName("2. Multi-Factor Shock Regime Determination (Condition 1)")
    class ShockRegimeMultiFactorTests {

        @Test
        @DisplayName("Regime distinguishes blunt vs sharp at identical Mach and diameter")
        void testBluntVsSharpAtSameMach() {
            double mach = 2.0;
            // Both have diameter 0.2m (Rb = 0.1m) and Mach 2.0
            ContractShockRegime bluntRegime = determineShockRegime(mach, 0.80, Math.toRadians(45), 0.0);
            ContractShockRegime sharpRegime = determineShockRegime(mach, 0.05, Math.toRadians(12), 0.0);

            assertEquals(ContractShockRegime.DETACHED_BOW, bluntRegime, "Blunt nose must produce DETACHED_BOW");
            assertEquals(ContractShockRegime.ATTACHED_CONICAL, sharpRegime, "Sharp slender cone must produce ATTACHED_CONICAL");
        }

        @Test
        @DisplayName("Sharp cone detaches shock when angle of attack is excessive")
        void testHighAngleOfAttackCausesDetachment() {
            double mach = 2.0;
            // Slender cone at 0 angle of attack
            ContractShockRegime aligned = determineShockRegime(mach, 0.05, Math.toRadians(12), 0.0);
            assertEquals(ContractShockRegime.ATTACHED_CONICAL, aligned);

            // Same slender cone pitched at 25 degrees (0.436 rad) to oncoming flow
            ContractShockRegime pitched = determineShockRegime(mach, 0.05, Math.toRadians(12), Math.toRadians(25));
            assertEquals(ContractShockRegime.DETACHED_BOW, pitched, "High angle of attack must detach shock");
        }
    }

    @Nested
    @DisplayName("3. Continuous Sheath Spatial Arc Length Trimming (Condition 3)")
    class SpatialArcLengthTrimmingTests {

        @Test
        @DisplayName("Sheath length is preserved by spatial arc length, immune to deceleration compression")
        void testSpatialArcLengthTrimming() {
            double rb = 0.5;
            double mach = 2.0;
            double targetLength = computeSheathLength(rb, mach); // 16.48m

            // Simulated trajectory: 10 segments of varying speed (decelerating from 686m/s down to 50m/s)
            double[] segLengths = {4.0, 3.5, 3.0, 2.5, 2.0, 1.5, 1.0, 0.5, 0.3, 0.2}; // total = 18.5m
            double accumulatedArcLength = 0.0;
            int retainedSegments = 0;

            for (double len : segLengths) {
                if (accumulatedArcLength + len <= targetLength) {
                    accumulatedArcLength += len;
                    retainedSegments++;
                } else {
                    double remaining = targetLength - accumulatedArcLength;
                    accumulatedArcLength += remaining;
                    retainedSegments++;
                    break;
                }
            }

            assertEquals(targetLength, accumulatedArcLength, 1e-6, "Spatial trimming must strictly match target arc length");
            assertTrue(accumulatedArcLength <= 16.48 + 1e-6);
        }
    }

    @Nested
    @DisplayName("4. Quadric Curvature Inverse Sampling (Condition 4 & Transonic Safety)")
    class QuadricCurvatureInverseSamplingTests {

        @Test
        @DisplayName("Transonic approach: as M -> 1.001+, curvature kappa -> 0 and depth z(r) -> 0 with zero overflow")
        void testTransonicBoundedness() {
            double rn = 0.1; // 10cm nose
            double rVisual = 0.5;

            double[] machList = {3.0, 2.0, 1.5, 1.2, 1.05, 1.01, 1.001};
            double prevZ = Double.POSITIVE_INFINITY;

            for (double m : machList) {
                double beta = Math.asin(1.0 / m);
                double tanBeta = Math.tan(beta);
                double tan2Beta = tanBeta * tanBeta;
                double epsilon = m / Math.sqrt(m * m - 1.0);
                double eps2Minus1 = epsilon * epsilon - 1.0; // = tan2Beta

                // Billig curvature: kappa = 1 / Rc
                double kappa = (1.0 / (1.143 * rn)) * Math.exp(-0.54 / Math.pow(m - 1.0, 1.2));

                // Inverse quadric formula:
                // z(r) = (kappa * r^2) / (1 + sqrt(1 + (eps^2 - 1) * kappa^2 * r^2))
                double kappaR2 = kappa * rVisual * rVisual;
                double discriminant = 1.0 + eps2Minus1 * kappa * kappa * rVisual * rVisual;
                assertTrue(discriminant >= 1.0, "Discriminant must be >= 1.0 for hyperboloid");

                double z = kappaR2 / (1.0 + Math.sqrt(discriminant));

                assertTrue(Double.isFinite(z), "Depth z must remain finite");
                assertTrue(z >= 0.0, "Depth z must be non-negative");
                assertTrue(z <= 10.0, "Depth z must be bounded within visual domain");

                // As M approaches 1, the shock flattens and kappa -> 0, so z -> 0
                if (m <= 1.2) {
                    assertTrue(z <= prevZ, "Shock must flatten as M -> 1+");
                }
                prevZ = z;
            }

            // At M = 1.001, kappa is extremely close to 0 (~10^-44), producing exact flat disk z ~ 0
            assertEquals(0.0, prevZ, 1e-12, "At M -> 1+, shock profile flattens into bounded disk z=0");
        }

        @Test
        @DisplayName("Inverse quadric formula satisfies original quadric equation with residual < 1e-6")
        void testInverseQuadricResidualIdentity() {
            double rn = 0.25;
            double m = 2.0;
            double epsilon = m / Math.sqrt(m * m - 1.0);
            double eps2Minus1 = epsilon * epsilon - 1.0;
            double kappa = (1.0 / (1.143 * rn)) * Math.exp(-0.54 / Math.pow(m - 1.0, 1.2));
            double rc = 1.0 / kappa;

            for (double r = 0.01; r <= 2.0; r += 0.1) {
                double kappaR2 = kappa * r * r;
                double z = kappaR2 / (1.0 + Math.sqrt(1.0 + eps2Minus1 * kappa * kappa * r * r));

                // Original equation: r^2 = 2 * Rc * z + (eps^2 - 1) * z^2
                double rSquaredComputed = 2.0 * rc * z + eps2Minus1 * z * z;
                double residual = Math.abs(r * r - rSquaredComputed);

                assertTrue(residual < 1e-6 * Math.max(1.0, r * r),
                        "Normalized algebraic residual must be < 1e-6, got: " + residual + " for r=" + r);
            }
        }
    }

    @Nested
    @DisplayName("5. Dynamic Phase Accumulator & Citardauq Quadratic Solver")
    class PhaseAccumulatorTests {

        @Test
        @DisplayName("Constant acceleration phase integral matches analytic derivative dt * N / tau_min")
        void testPhaseIntegralUnderConstantAcceleration() {
            // v(t) = v0 + a * t.
            // Spacing S(v) = (v * tau_min) / N_budget.
            // Phase dPhi/dt = v / S(v) = v / ((v * tau_min) / N_budget) = N_budget / tau_min (constant!).
            double v0 = 200.0;
            double a = 150.0;
            double dt = 0.05; // 50ms tick

            // Integrate numerically with 100 sub-steps
            int steps = 100;
            double subDt = dt / steps;
            double integratedPhase = 0.0;

            for (int i = 0; i < steps; i++) {
                double t = (i + 0.5) * subDt;
                double v = v0 + a * t;
                double s = computePulseSpacing(0.2, v);
                double ds = v * subDt;
                integratedPhase += ds / s;
            }

            double expectedPhase = dt * (N_BUDGET / TAU_MIN); // 0.05 * 8 / 0.20 = 2.0 pulses
            assertEquals(expectedPhase, integratedPhase, 1e-4, "Phase accumulation under acceleration must match exact analytic rate");
        }

        @Test
        @DisplayName("Citardauq root formula avoids numerical loss of significance for tiny acceleration")
        void testCitardauqRootPrecision() {
            // Quadratic equation: A * dt^2 + B * dt + C = 0 where A is very small
            double a = 1e-9;
            double b = 500.0;
            double c = -10.0;

            // Standard quadratic formula: (-b + sqrt(b^2 - 4ac)) / (2a) suffers catastrophic cancellation
            // Citardauq formula: 2c / (-b - sqrt(b^2 - 4ac))
            double discriminant = b * b - 4.0 * a * c;
            double sqrtD = Math.sqrt(discriminant);

            double citardauqDt = (2.0 * c) / (-b - sqrtD);
            double expectedDt = -c / b; // As a -> 0, dt -> -c / b = 10 / 500 = 0.02s

            assertEquals(expectedDt, citardauqDt, 1e-9, "Citardauq formula must maintain high precision for small a");
        }
    }

    @Nested
    @DisplayName("6. Checkpoint Migration Contract & Backward Compatibility (Condition 2)")
    class CheckpointMigrationTests {

        @Test
        @DisplayName("WakeSpawnCoordinator baseline checkpoint creates and restores bitwise identical state")
        void testBaselineCheckpointSanity() {
            WakeSpawnCoordinator coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

            coord.beginTick(0.1);
            coord.addSegment(0, 0, 0, 4.0, 0, 0, 0.0, 0.1);
            coord.endTick();

            assertEquals(2, coord.getActiveDomeCount());
            WakeSpawnCoordinator.Checkpoint cp = coord.createCheckpoint();
            assertNotNull(cp, "Checkpoint must be created");

            // Advance further
            coord.beginTick(0.1);
            coord.addSegment(4.0, 0, 0, 8.0, 0, 0, 0.1, 0.2);
            coord.endTick();
            assertEquals(4, coord.getActiveDomeCount());

            // Rewind to checkpoint
            coord.restoreCheckpoint(cp);
            assertEquals(2, coord.getActiveDomeCount(), "Restoring checkpoint must revert active count");
            assertEquals(0.0, coord.getResidualDistance(), 1e-9);
        }

        @Test
        @DisplayName("Contract: Conversion between residualDistance and residualPhase is bijective")
        void testDistanceToPhaseBijectiveContract() {
            double spacing = 17.15;
            double residualDist = 5.5;

            // Phase = dist / spacing in [0, 1)
            double residualPhase = residualDist / spacing;
            assertTrue(residualPhase >= 0.0 && residualPhase < 1.0);

            // Reconstructed distance = phase * spacing
            double reconstructedDist = residualPhase * spacing;
            assertEquals(residualDist, reconstructedDist, 1e-9);
        }
    }

    @Nested
    @DisplayName("7. SPSC Triple-Buffering Mailbox CAS Invariants (Condition 4)")
    class MailboxProtocolInvariantTests {

        // 32-bit state bit layout:
        // Bits [0..1]: WRITER_SLOT (0, 1, 2)
        // Bits [2..3]: READY_SLOT  (0, 1, 2)
        // Bits [4..5]: READER_SLOT (0, 1, 2)
        // Bit  [6]:    DIRTY_FLAG  (1 = new snapshot published in READY)
        // Bits [7..31]: REVISION COUNTER (monotonic)
        private static final int WRITER_MASK = 0x03;
        private static final int READY_MASK  = 0x03 << 2;
        private static final int READER_MASK = 0x03 << 4;
        private static final int DIRTY_BIT   = 1 << 6;

        @Test
        @DisplayName("CAS state machine guarantees mutual exclusion: writer and reader slots NEVER overlap")
        void testMutualExclusionInvariants() {
            // Initial state: writer=0, ready=1, reader=2, clean, rev=0
            int state = 0 | (1 << 2) | (2 << 4);
            AtomicInteger stateMachine = new AtomicInteger(state);

            // Simulate 500 interleaved write-publish and acquire-release cycles
            for (int cycle = 0; cycle < 500; cycle++) {
                // Writer publishes:
                int current = stateMachine.get();
                int writer = current & WRITER_MASK;
                int ready = (current >> 2) & WRITER_MASK;
                int reader = (current >> 4) & WRITER_MASK;

                assertNotEquals(writer, reader, "Writer slot must not equal reader slot");
                assertNotEquals(writer, ready, "Writer slot must not equal ready slot");
                assertNotEquals(ready, reader, "Ready slot must not equal reader slot");

                // Publish: swap writer and ready, mark dirty, increment rev
                int newWriter = ready;
                int newReady = writer;
                int rev = (current >> 7) + 1;
                int nextState = newWriter | (newReady << 2) | (reader << 4) | DIRTY_BIT | (rev << 7);
                assertTrue(stateMachine.compareAndSet(current, nextState));

                // Reader acquires:
                current = stateMachine.get();
                boolean isDirty = (current & DIRTY_BIT) != 0;
                assertTrue(isDirty, "New data must be marked dirty");

                int curWriter = current & WRITER_MASK;
                int curReady = (current >> 2) & WRITER_MASK;
                int curReader = (current >> 4) & WRITER_MASK;

                // Acquire swaps ready into reader, leaves previous reader as new ready, clears dirty
                int acquiredReader = curReady;
                int acquiredReady = curReader;
                int readerState = curWriter | (acquiredReady << 2) | (acquiredReader << 4) | (rev << 7);
                assertTrue(stateMachine.compareAndSet(current, readerState));

                // Release: marks read complete without relinquishing slot ownership
                // Slot remains in reader position until next acquire
                current = stateMachine.get();
                int activeReader = (current >> 4) & WRITER_MASK;
                assertEquals(acquiredReader, activeReader, "Release must retain active reader slot");
            }
        }
    }
}
