package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 4 Test Suite: AerodynamicSnapshot pre-allocated SOA state container.
 *
 * Verifies:
 * 1. Initial state defaults and clean resets.
 * 2. Complete deep copy fidelity across all scalar, shock, polyline, and pulse SOA fields.
 * 3. Direct capture from WakeSpawnCoordinator and TrajectoryHistory.
 * 4. Capacity saturation and safe truncation semantics.
 * 5. Zero heap allocation in steady-state hot paths (Iron Rule 3).
 */
public class AerodynamicSnapshotTest {

    @Nested
    @DisplayName("1. Initialization and Field Fidelity")
    class FieldFidelityTests {

        @Test
        @DisplayName("Initial state: clean defaults and zero active counts")
        void testInitialStateDefaults() {
            var snapshot = new AerodynamicSnapshot(16, 32);
            assertEquals(16, snapshot.getMaxPulses());
            assertEquals(32, snapshot.getPolylineCapacity());
            assertEquals(0, snapshot.activePulseCount);
            assertEquals(0, snapshot.sheathPolyline.getPointCount());
            assertFalse(snapshot.active);
            assertFalse(snapshot.projectileAlive);
            assertEquals(ShockRegime.SUBSONIC, snapshot.regime);
        }

        @Test
        @DisplayName("Deep copy: bitwise copies all fields without aliasing mutable buffers")
        void testDeepCopyFidelity() {
            var src = new AerodynamicSnapshot(8, 16);
            src.simulationTick = 42;
            src.simulationTime = 2.10;
            src.dt = 0.05;
            src.active = true;
            src.projectileAlive = true;

            src.regime = ShockRegime.ATTACHED_CONICAL;
            src.baseRadius = 0.25;
            src.mach = 2.4;
            src.speed = 823.2;
            src.noseBluntness = 0.05;
            src.coneHalfAngleRad = Math.toRadians(15);
            src.angleOfAttackRad = 0.02;

            src.shockApexX = 100.0;
            src.shockApexY = 64.0;
            src.shockApexZ = -50.0;
            src.shockDirX = 0.8f;
            src.shockDirY = 0.0f;
            src.shockDirZ = 0.6f;

            src.shockKappa = 12.5;
            src.shockEccentricity = 1.15;
            src.shockDetachmentDelta = 0.0;
            src.shockWaveAngleBeta = 0.45;

            // Add polyline points
            src.targetSheathLength = 10.0;
            src.sheathPolyline.addPoint(100.0, 64.0, -50.0, 2.10, 0.8f, 0.0f, 0.6f, 0.0);
            src.sheathPolyline.addPoint(92.0, 64.0, -56.0, 2.05, 0.8f, 0.0f, 0.6f, 10.0);
            src.sheathPolyline.finalizePolyline();

            // Add 2 active pulses
            src.activePulseCount = 2;
            for (int i = 0; i < 2; i++) {
                src.pulsePosX[i] = 10.0 * i;
                src.pulsePosY[i] = 64.0;
                src.pulsePosZ[i] = -20.0 * i;
                src.pulseDirX[i] = 1.0f;
                src.pulseAge[i] = 0.1f * i;
                src.pulseMaxLifetime[i] = 1.5f;
                src.pulseBirthTime[i] = 2.0 - i * 0.1;
                src.pulseBaseRadius[i] = 0.25f;
                src.pulseMach[i] = 2.4f;
                src.pulseShockRegime[i] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
                src.pulseCurvatureKappa[i] = 12.5f;
                src.pulseEccentricity[i] = 1.15f;
                src.pulseBirthSequenceId[i] = 100L + i;
                src.pulseIsDynamic[i] = true;
            }

            // Copy to dst
            var dst = new AerodynamicSnapshot(8, 16);
            dst.copyFrom(src);

            assertEquals(src.simulationTick, dst.simulationTick);
            assertEquals(src.simulationTime, dst.simulationTime, 1e-9);
            assertEquals(src.regime, dst.regime);
            assertEquals(src.mach, dst.mach, 1e-9);
            assertEquals(src.shockApexX, dst.shockApexX, 1e-9);
            assertEquals(src.targetSheathLength, dst.targetSheathLength, 1e-9);

            assertEquals(2, dst.sheathPolyline.getPointCount());
            assertEquals(100.0, dst.sheathPolyline.getPosX(0), 1e-6);
            assertEquals(92.0, dst.sheathPolyline.getPosX(1), 1e-6);

            assertEquals(2, dst.activePulseCount);
            assertEquals(10.0, dst.pulsePosX[1], 1e-6);
            assertEquals(101L, dst.pulseBirthSequenceId[1]);

            // Mutating source does not corrupt destination
            src.shockApexX = 999.0;
            src.pulsePosX[1] = 888.0;
            src.sheathPolyline.clear();

            assertEquals(100.0, dst.shockApexX, 1e-9);
            assertEquals(10.0, dst.pulsePosX[1], 1e-6);
            assertEquals(2, dst.sheathPolyline.getPointCount());
        }

        @Test
        @DisplayName("P0: Polyline copyFrom with capacity mismatch recomputes totalArcLength and re-normalizes U coordinates")
        void testPolylineCopyCapacityMismatchPreservesGeometryAndArcLength() {
            var src = new TrajectoryPolyline(8);
            src.addPoint(0, 0, 0, 0, 1, 0, 0, 0.0);
            src.addPoint(1, 0, 0, 1, 1, 0, 0, 1.0);
            src.addPoint(2, 0, 0, 2, 1, 0, 0, 2.0);
            src.addPoint(3, 0, 0, 3, 1, 0, 0, 3.0);
            src.finalizePolyline();

            assertEquals(4, src.getPointCount());
            assertEquals(3.0, src.getTotalArcLength(), 1e-6);
            assertEquals(1.0f, src.getNormalizedU(3), 1e-6f);

            var dst = new TrajectoryPolyline(2);
            dst.copyFrom(src);

            // Verified assertions according to reviewer contract
            assertEquals(2, dst.getPointCount(), "Destination must contain exactly 2 clamped vertices");
            assertTrue(dst.isTruncated(), "Destination must be flagged as truncated");
            assertEquals(1.0, dst.getTotalArcLength(), 1e-6, "Total arc length must reflect retained vertices: dist = 1.0m");
            assertEquals(0.0f, dst.getNormalizedU(0), 1e-6f, "Head normalized U must be 0.0");
            assertEquals(1.0f, dst.getNormalizedU(1), 1e-6f, "Clamped tail normalized U must be re-normalized to 1.0");

            // Verify source mutation isolation
            src.clear();
            assertEquals(2, dst.getPointCount());
            assertEquals(1.0, dst.getTotalArcLength(), 1e-6);
        }
    }

    @Nested
    @DisplayName("2. Capture from Simulation Components")
    class CaptureIntegrationTests {

        @Test
        @DisplayName("capturePulses extracts all active domes with frozen birth parameters from WakeSpawnCoordinator")
        void testCapturePulsesFromCoordinator() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
            coord.beginTick(0.1);
            coord.addSegmentWithDynamics(0, 0, 0, 10, 0, 0, 0.0, 0.1, 0.2f, 2.0f, 0.1f, 0.2f, 0.0f);
            coord.endTick();

            assertTrue(coord.getActiveDomeCount() > 0);

            var snapshot = new AerodynamicSnapshot(16, 32);
            snapshot.capturePulses(coord);

            assertEquals(coord.getActiveDomeCount(), snapshot.activePulseCount);
            for (int i = 0; i < snapshot.activePulseCount; i++) {
                assertEquals(coord.getDomePosX(i), snapshot.pulsePosX[i], 1e-6);
                assertEquals(coord.getDomeBaseRadius(i), snapshot.pulseBaseRadius[i], 1e-6f);
                assertEquals(coord.getDomeMach(i), snapshot.pulseMach[i], 1e-6f);
                assertEquals((byte) coord.getDomeShockRegime(i).ordinal(), snapshot.pulseShockRegime[i]);
                assertEquals(coord.getDomeBirthSequenceId(i), snapshot.pulseBirthSequenceId[i]);
            }
        }

        @Test
        @DisplayName("captureSheath extracts continuous sheath polyline from TrajectoryHistory")
        void testCaptureSheathFromTrajectoryHistory() {
            var history = new TrajectoryHistory(32, 50.0);
            history.recordSegment(0, 0, 0, 20, 0, 0, 0.0, 0.05);

            var snapshot = new AerodynamicSnapshot(16, 32);
            double baseRadius = 0.5;
            double mach = 2.0;

            snapshot.captureSheath(history, baseRadius, mach);

            double expectedLength = TrajectoryHistory.computeSheathLength(baseRadius, mach);
            assertEquals(expectedLength, snapshot.targetSheathLength, 1e-6);
            assertTrue(snapshot.sheathPolyline.getPointCount() >= 2);
            assertEquals(expectedLength, snapshot.sheathPolyline.getTotalArcLength(), 1e-6);
        }

        @Test
        @DisplayName("captureSheath with subsonic Mach (M <= 1.0) resets targetSheathLength to 0 and clears polyline")
        void testSubsonicClearsPolylineAndTargetLength() {
            var history = new TrajectoryHistory(32, 50.0);
            history.recordSegment(0, 0, 0, 20, 0, 0, 0.0, 0.05);

            var snapshot = new AerodynamicSnapshot(16, 32);
            // 1. Initial supersonic capture
            snapshot.captureSheath(history, 0.5, 2.5);
            assertTrue(snapshot.targetSheathLength > 0.0);
            assertTrue(snapshot.sheathPolyline.getPointCount() >= 2);

            // 2. Transition to subsonic (M = 0.8)
            snapshot.captureSheath(history, 0.5, 0.8);
            assertEquals(0.0, snapshot.targetSheathLength, 1e-9);
            assertEquals(0, snapshot.sheathPolyline.getPointCount(), "Polyline must be cleared when transitioning to subsonic");
            assertEquals(0.0, snapshot.sheathPolyline.getTotalArcLength(), 1e-9);
        }
    }

    @Nested
    @DisplayName("3. Zero Heap Allocation in Hot Path (Iron Rule 3)")
    class ZeroAllocationTests {

        @Test
        @DisplayName("copyFrom, capturePulses, and captureSheath allocate strictly 0 bytes in steady state")
        void testZeroAllocationHotPath() {
            var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
            coord.beginTick(0.1);
            coord.addSegmentWithDynamics(0, 0, 0, 10, 0, 0, 0.0, 0.1, 0.2f, 2.0f, 0.1f, 0.2f, 0.0f);
            coord.endTick();

            var history = new TrajectoryHistory(32, 50.0);
            history.recordSegment(0, 0, 0, 20, 0, 0, 0.0, 0.05);

            var snapshotA = new AerodynamicSnapshot(16, 32);
            var snapshotB = new AerodynamicSnapshot(16, 32);

            // JIT Warmup: 20,000 iterations
            for (int i = 0; i < 20_000; i++) {
                snapshotA.capturePulses(coord);
                snapshotA.captureSheath(history, 0.5, 2.0);
                snapshotB.copyFrom(snapshotA);
            }

            ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
            assertTrue(mxBean instanceof com.sun.management.ThreadMXBean);
            com.sun.management.ThreadMXBean sunBean = (com.sun.management.ThreadMXBean) mxBean;
            assertTrue(sunBean.isThreadAllocatedMemorySupported());
            sunBean.setThreadAllocatedMemoryEnabled(true);

            // Steady-state measurement: 1,000 iterations
            long before = sunBean.getCurrentThreadAllocatedBytes();
            for (int i = 20_000; i < 21_000; i++) {
                snapshotA.capturePulses(coord);
                snapshotA.captureSheath(history, 0.5, 2.0);
                snapshotB.copyFrom(snapshotA);
            }
            long after = sunBean.getCurrentThreadAllocatedBytes();
            long allocated = after - before;

            assertEquals(0L, allocated, "Snapshot capture and copy must allocate strictly 0 bytes on heap (Iron Rule 3)");
        }
    }
}
