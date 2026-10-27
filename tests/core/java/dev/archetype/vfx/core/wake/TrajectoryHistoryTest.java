package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3 Test Suite: TrajectoryHistory independent ring buffer for continuous sheath
 * based on true physical arc length.
 *
 * Enforces:
 * 1. Independent circular buffer decoupled from pulse slots.
 * 2. Continuous sheath extraction controlled strictly by physical arc length (L_sheath).
 * 3. Sub-tick segment interpolation and high Mach sub-segment resolution (L_sheath << v * dt).
 * 4. Discontinuity and teleport clipping preventing artificial stretching bridges.
 * 5. Deterministic checkpoint & rewind bitwise fidelity.
 * 6. Zero heap allocation in steady-state hot paths (Iron Rule 3).
 */
public class TrajectoryHistoryTest {

    @Nested
    @DisplayName("1. Ring Buffer Capacity & Topology")
    class RingBufferTopologyTests {

        @Test
        @DisplayName("Initial state: empty history has 0 samples and 0 arc length")
        void testInitialEmptyState() {
            var history = new TrajectoryHistory(32, 20.0);
            assertEquals(0, history.getSampleCount());
            assertEquals(0.0, history.getTotalAccumulatedArcLength(), 1e-9);
            assertEquals(32, history.getCapacity());
            assertEquals(20.0, history.getTeleportThreshold(), 1e-9);
        }

        @Test
        @DisplayName("Circular buffer rollover: records beyond capacity wrap cleanly without corrupting state")
        void testCircularBufferRollover() {
            int capacity = 8;
            var history = new TrajectoryHistory(capacity, 50.0);

            // Record 20 consecutive samples along X axis
            for (int i = 0; i < 20; i++) {
                history.recordSample(i * 0.05, i * 2.0, 0.0, 0.0);
            }

            assertEquals(capacity, history.getSampleCount(), "Active sample count must saturate at capacity");
            assertEquals(38.0, history.getTotalAccumulatedArcLength(), 1e-6, "Total accumulated arc length is 19 segments * 2.0m = 38.0m");

            // Head must be at the newest recorded sample (i=19: x=38.0, t=0.95s)
            assertEquals(38.0, history.getHeadPosX(), 1e-6);
            assertEquals(0.95, history.getHeadTime(), 1e-6);
        }

        @Test
        @DisplayName("recordSegment appends start and end points accurately with motion direction")
        void testRecordSegment() {
            var history = new TrajectoryHistory(16, 50.0);
            history.recordSegment(0.0, 0.0, 0.0, 10.0, 0.0, 0.0, 0.0, 0.05);

            assertEquals(2, history.getSampleCount());
            assertEquals(10.0, history.getTotalAccumulatedArcLength(), 1e-6);
            assertEquals(1.0f, history.getHeadDirX(), 1e-6f);
            assertEquals(0.0f, history.getHeadDirY(), 1e-6f);
            assertEquals(0.0f, history.getHeadDirZ(), 1e-6f);
        }

        @Test
        @DisplayName("Parameter validation: rejects non-positive capacity, negative time, non-finite coords")
        void testParameterValidation() {
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory(1, 10.0));
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory(16, -1.0));

            var history = new TrajectoryHistory(16, 10.0);
            assertThrows(IllegalArgumentException.class, () -> history.recordSample(-0.1, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> history.recordSample(0.1, Double.NaN, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> history.recordSample(0.1, 0, Double.POSITIVE_INFINITY, 0));
        }

        @Test
        @DisplayName("P1: recordSample and recordSegment reject decreasing timestamps")
        void testRecordSampleRejectsDecreasingTimestamp() {
            var history = new TrajectoryHistory(16, 50.0);
            history.recordSample(1.0, 10.0, 0.0, 0.0);

            // Same timestamp is permitted (e.g. instant teleport point)
            assertDoesNotThrow(() -> history.recordSample(1.0, 12.0, 0.0, 0.0));

            // Decreasing timestamp must throw IllegalArgumentException
            assertThrows(IllegalArgumentException.class, () -> history.recordSample(0.5, 20.0, 0.0, 0.0));

            // recordSegment with tEnd < tStart
            assertThrows(IllegalArgumentException.class, () ->
                    history.recordSegment(20.0, 0, 0, 30.0, 0, 0, 2.0, 1.5));

            // recordSegment with tStart < previous head time
            assertThrows(IllegalArgumentException.class, () ->
                    history.recordSegment(20.0, 0, 0, 30.0, 0, 0, 0.8, 2.0));
        }
    }

    @Nested
    @DisplayName("2. Arc Length Sheath Extraction (Reviewer Condition 3)")
    class ArcLengthSheathExtractionTests {

        @Test
        @DisplayName("Exact arc-length extraction: polyline length matches L_sheath with sub-segment tail interpolation")
        void testSheathExtractionExactArcLength() {
            var history = new TrajectoryHistory(32, 100.0);
            // Record 5 segments of 4.0m each -> total distance 20.0m from x=0 to x=20.0m
            for (int i = 0; i < 5; i++) {
                double t0 = i * 0.05;
                double t1 = (i + 1) * 0.05;
                history.recordSegment(i * 4.0, 0, 0, (i + 1) * 4.0, 0, 0, t0, t1);
            }

            var polyline = new TrajectoryPolyline(32);

            // Request continuous sheath of L = 7.0m
            // Projectile is at x = 20.0m. Trailing sheath of 7.0m must reach exactly x = 20.0 - 7.0 = 13.0m.
            // Vertex 0 (head): x = 20.0m, dist = 0.0m
            // Vertex 1: x = 16.0m, dist = 4.0m
            // Vertex 2 (interpolated tail inside [12, 16]): x = 13.0m, dist = 7.0m
            int points = history.extractSheathPolyline(7.0, polyline);

            assertEquals(3, points);
            assertEquals(7.0, polyline.getTotalArcLength(), 1e-6, "Extracted polyline arc length must be exactly 7.0m");

            // Verify vertex positions
            assertEquals(20.0, polyline.getPosX(0), 1e-6, "Head vertex must be at x = 20.0m");
            assertEquals(0.0, polyline.getDistanceAlongSheath(0), 1e-6);
            assertEquals(0.0f, polyline.getNormalizedU(0), 1e-6f);

            assertEquals(16.0, polyline.getPosX(1), 1e-6, "Mid vertex must be at x = 16.0m");
            assertEquals(4.0, polyline.getDistanceAlongSheath(1), 1e-6);

            assertEquals(13.0, polyline.getPosX(2), 1e-6, "Tail vertex must be interpolated at x = 13.0m");
            assertEquals(7.0, polyline.getDistanceAlongSheath(2), 1e-6);
            assertEquals(1.0f, polyline.getNormalizedU(2), 1e-6f);

            // Verify interpolated timestamp: x=13 is 1/4 of way from 12 to 16 -> t = 0.15 + (1/4)*0.05 = 0.1625s
            assertEquals(0.1625, polyline.getTime(2), 1e-6, "Interpolated tail timestamp must match proportional position");
        }

        @Test
        @DisplayName("Sub-tick high Mach flight: extracts exact short sheath (L_sheath << v * dt) from a single tick")
        void testSheathExtractionSubTickHighSpeed() {
            var history = new TrajectoryHistory(32, 200.0);
            // Mach 2 projectile moves 34.3m in a single 0.05s tick from x=0 to x=34.3m
            history.recordSegment(0.0, 0, 0, 34.3, 0, 0, 0.0, 0.05);

            var polyline = new TrajectoryPolyline(16);
            // Sheath length for small projectile is only 1.5m
            int points = history.extractSheathPolyline(1.5, polyline);

            assertEquals(2, points, "Must extract 2 vertices: head and interpolated tail");
            assertEquals(1.5, polyline.getTotalArcLength(), 1e-6, "Total polyline length must be exactly 1.5m");

            // Head at x = 34.3m, tail at x = 34.3 - 1.5 = 32.8m
            assertEquals(34.3, polyline.getPosX(0), 1e-6);
            assertEquals(0.0, polyline.getDistanceAlongSheath(0), 1e-6);

            assertEquals(32.8, polyline.getPosX(1), 1e-6);
            assertEquals(1.5, polyline.getDistanceAlongSheath(1), 1e-6);

            // Timestamp interpolated: t_tail = 0.05 - (1.5 / 34.3) * 0.05
            double expectedTime = 0.05 - (1.5 / 34.3) * 0.05;
            assertEquals(expectedTime, polyline.getTime(1), 1e-6);
        }

        @Test
        @DisplayName("Clamping when trajectory is shorter than requested sheath length")
        void testSheathExtractionClampingWhenShorter() {
            var history = new TrajectoryHistory(32, 100.0);
            // Projectile has only moved 2.5m total
            history.recordSegment(0.0, 0, 0, 2.5, 0, 0, 0.0, 0.05);

            var polyline = new TrajectoryPolyline(16);
            // Request 10.0m sheath
            int points = history.extractSheathPolyline(10.0, polyline);

            assertEquals(2, points);
            assertEquals(2.5, polyline.getTotalArcLength(), 1e-6, "Must safely clamp to available length 2.5m");
            assertEquals(2.5, polyline.getPosX(0), 1e-6);
            assertEquals(0.0, polyline.getPosX(1), 1e-6);
        }

        @Test
        @DisplayName("Stationary projectile (v=0): extracts single point with zero arc length without NaN")
        void testStationaryProjectileZeroLengthSheath() {
            var history = new TrajectoryHistory(32, 100.0);
            history.recordSample(0.00, 10.0, 5.0, 2.0);
            history.recordSample(0.05, 10.0, 5.0, 2.0);
            history.recordSample(0.10, 10.0, 5.0, 2.0);

            var polyline = new TrajectoryPolyline(16);
            int points = history.extractSheathPolyline(5.0, polyline);

            assertTrue(points >= 1);
            assertEquals(0.0, polyline.getTotalArcLength(), 1e-6);
            assertFalse(Double.isNaN(polyline.getPosX(0)));
            assertFalse(Float.isNaN(polyline.getDirX(0)));
        }

        @Test
        @DisplayName("Partial-tick interpolation: sheath head tracks projectile render position at subticks 0.25, 0.5, 0.75")
        void testPartialTickHeadInterpolation() {
            var history = new TrajectoryHistory(32, 100.0);
            // Sample 0: t = 0.00s at (0, 0, 0)
            // Sample 1: t = 0.05s at (20.0, 0, 0) (speed = 400 m/s)
            history.recordSegment(0, 0, 0, 20.0, 0, 0, 0.00, 0.05);

            var polyline = new TrajectoryPolyline(16);
            double targetLength = 3.0; // 3.0m sheath

            // 1. partialTick = 0.25 -> t = 0.0125s, x = 5.0m
            int p25 = history.extractSheathPolylineWithHead(targetLength, 5.0, 0, 0, 0.0125, polyline);
            assertEquals(2, p25);
            assertEquals(5.0, polyline.getPosX(0), 1e-6, "Head must match subtick position 5.0m");
            assertEquals(0.0125, polyline.getTime(0), 1e-6);
            assertEquals(0.0, polyline.getDistanceAlongSheath(0), 1e-6);
            assertEquals(2.0, polyline.getPosX(1), 1e-6, "Tail must be at 5.0 - 3.0 = 2.0m");
            assertEquals(0.005, polyline.getTime(1), 1e-6);
            assertEquals(3.0, polyline.getTotalArcLength(), 1e-6);

            // 2. partialTick = 0.50 -> t = 0.025s, x = 10.0m
            int p50 = history.extractSheathPolylineWithHead(targetLength, 10.0, 0, 0, 0.025, polyline);
            assertEquals(2, p50);
            assertEquals(10.0, polyline.getPosX(0), 1e-6, "Head must match subtick position 10.0m");
            assertEquals(0.025, polyline.getTime(0), 1e-6);
            assertEquals(7.0, polyline.getPosX(1), 1e-6, "Tail must be at 10.0 - 3.0 = 7.0m");
            assertEquals(0.0175, polyline.getTime(1), 1e-6);
            assertEquals(3.0, polyline.getTotalArcLength(), 1e-6);

            // 3. partialTick = 0.75 -> t = 0.0375s, x = 15.0m
            int p75 = history.extractSheathPolylineWithHead(targetLength, 15.0, 0, 0, 0.0375, polyline);
            assertEquals(2, p75);
            assertEquals(15.0, polyline.getPosX(0), 1e-6, "Head must match subtick position 15.0m");
            assertEquals(0.0375, polyline.getTime(0), 1e-6);
            assertEquals(12.0, polyline.getPosX(1), 1e-6, "Tail must be at 15.0 - 3.0 = 12.0m");
            assertEquals(0.030, polyline.getTime(1), 1e-6);
            assertEquals(3.0, polyline.getTotalArcLength(), 1e-6);

            // 4. Multi-segment partial-tick traversal across previous ticks:
            // Prepend earlier history: from x = -20m to x = 0m at t in [-0.05, 0.00]
            var multiHistory = new TrajectoryHistory(32, 100.0);
            multiHistory.recordSegment(-20.0, 0, 0, 0.0, 0, 0, 0.00, 0.05);
            multiHistory.recordSegment(0.0, 0, 0, 20.0, 0, 0, 0.05, 0.10);

            // At partialTick = 0.25 of second tick (t = 0.0625, x = 5.0m), request sheath of 8.0m (> 5.0m to segment start)
            int pCross = multiHistory.extractSheathPolylineWithHead(8.0, 5.0, 0, 0, 0.0625, polyline);
            assertEquals(3, pCross);
            assertEquals(5.0, polyline.getPosX(0), 1e-6, "Head at 5.0m");
            assertEquals(0.0, polyline.getPosX(1), 1e-6, "Traversed through x=0.0m boundary vertex");
            assertEquals(5.0, polyline.getDistanceAlongSheath(1), 1e-6);
            assertEquals(-3.0, polyline.getPosX(2), 1e-6, "Tail interpolated at x = -3.0m in earlier segment");
            assertEquals(8.0, polyline.getDistanceAlongSheath(2), 1e-6);
            assertEquals(8.0, polyline.getTotalArcLength(), 1e-6);
        }

        @Test
        @DisplayName("P0.1 Counter-Example 1: partial-tick extraction does not wrap around to future samples")
        void testPartialTickExtractionNoFutureWrapAroundCounterExample1() {
            var history = new TrajectoryHistory(3, 1000.0);
            history.recordSample(0.0, 0.0, 0.0, 0.0);
            history.recordSample(1.0, 10.0, 0.0, 0.0);
            history.recordSample(2.0, 20.0, 0.0, 0.0);

            var out = new TrajectoryPolyline(16);
            // Render head at x = 15.0, t = 1.5 with large target length 1000.0
            int count = history.extractSheathPolylineWithHead(1000.0, 15.0, 0.0, 0.0, 1.5, out);

            // Path must trace backwards: 15.0 (t=1.5) -> 10.0 (t=1.0) -> 0.0 (t=0.0)
            // It must NOT wrap around to 20.0 (t=2.0)!
            assertEquals(3, count, "Must contain exactly 3 vertices (head, sample 1, sample 0)");
            assertEquals(15.0, out.getPosX(0), 1e-6);
            assertEquals(1.5, out.getTime(0), 1e-6);
            assertEquals(0.0, out.getDistanceAlongSheath(0), 1e-6);

            assertEquals(10.0, out.getPosX(1), 1e-6);
            assertEquals(1.0, out.getTime(1), 1e-6);
            assertEquals(5.0, out.getDistanceAlongSheath(1), 1e-6);

            assertEquals(0.0, out.getPosX(2), 1e-6);
            assertEquals(0.0, out.getTime(2), 1e-6);
            assertEquals(15.0, out.getDistanceAlongSheath(2), 1e-6);

            // Verify timestamps are strictly monotonically decreasing
            for (int i = 0; i < count - 1; i++) {
                assertTrue(out.getTime(i) > out.getTime(i + 1),
                        "Timestamps must strictly decrease along backwards sheath trace");
            }
            assertEquals(15.0, out.getTotalArcLength(), 1e-6);
        }

        @Test
        @DisplayName("P0.2 Counter-Example 2: partial-tick head on older subsegment finds correct segment and does not jump forward")
        void testPartialTickHeadOnOlderSubsegmentCounterExample2() {
            var history = new TrajectoryHistory(16, 1000.0);
            // Record samples at x = 0, 5, 10, 15, 20, 25 with dt = 0.01s
            for (int i = 0; i <= 5; i++) {
                history.recordSample(i * 0.01, i * 5.0, 0.0, 0.0);
            }

            var out = new TrajectoryPolyline(16);
            // Render head at x = 12.5, t = 0.025 with targetArcLength = 8.0m
            // 12.5 is on the segment between x=10 (t=0.02) and x=15 (t=0.03)
            // Tracing backwards 8.0m should go:
            // 12.5 (dist 0.0) -> 10.0 (dist 2.5) -> 5.0 (dist 7.5) -> tail at 4.5 (dist 8.0)
            int count = history.extractSheathPolylineWithHead(8.0, 12.5, 0.0, 0.0, 0.025, out);

            assertEquals(4, count, "Must contain exactly 4 vertices");
            assertEquals(12.5, out.getPosX(0), 1e-6);
            assertEquals(0.025, out.getTime(0), 1e-6);
            assertEquals(0.0, out.getDistanceAlongSheath(0), 1e-6);

            assertEquals(10.0, out.getPosX(1), 1e-6);
            assertEquals(0.020, out.getTime(1), 1e-6);
            assertEquals(2.5, out.getDistanceAlongSheath(1), 1e-6);

            assertEquals(5.0, out.getPosX(2), 1e-6);
            assertEquals(0.010, out.getTime(2), 1e-6);
            assertEquals(7.5, out.getDistanceAlongSheath(2), 1e-6);

            assertEquals(4.5, out.getPosX(3), 1e-6);
            assertEquals(0.009, out.getTime(3), 1e-6);
            assertEquals(8.0, out.getDistanceAlongSheath(3), 1e-6);

            // Verify monotonicity
            for (int i = 0; i < count - 1; i++) {
                assertTrue(out.getTime(i) > out.getTime(i + 1),
                        "Timestamps must strictly decrease along backwards sheath trace");
                assertTrue(out.getPosX(i) > out.getPosX(i + 1),
                        "Positions must strictly decrease along backward path");
            }
            assertEquals(8.0, out.getTotalArcLength(), 1e-6);
        }

        @Test
        @DisplayName("Sheath length formula: L_sheath = 15 * 2 * Rb * ln(1 + M), 0.0 for subsonic M <= 1.0")
        void testSheathLengthFormula() {
            double rb = 0.5; // 2 * Rb = 1.0m

            // Subsonic: Mach 0.8 -> 0.0
            assertEquals(0.0, TrajectoryHistory.computeSheathLength(rb, 0.8), 1e-9);
            // Sonic threshold: Mach 1.0 -> 0.0
            assertEquals(0.0, TrajectoryHistory.computeSheathLength(rb, 1.0), 1e-9);

            // Supersonic: Mach 2.0 -> 15 * 1.0 * ln(1 + 2) = 15 * ln(3) ~ 16.47918m
            double expectedM2 = 15.0 * 1.0 * Math.log(3.0);
            assertEquals(expectedM2, TrajectoryHistory.computeSheathLength(rb, 2.0), 1e-6);

            // Hypersonic: Mach 5.0 -> 15 * 1.0 * ln(6) ~ 26.87639m
            double expectedM5 = 15.0 * 1.0 * Math.log(6.0);
            assertEquals(expectedM5, TrajectoryHistory.computeSheathLength(rb, 5.0), 1e-6);

            // Invalid inputs
            assertEquals(0.0, TrajectoryHistory.computeSheathLength(-0.5, 2.0), 1e-9);
            assertEquals(0.0, TrajectoryHistory.computeSheathLength(0.0, 2.0), 1e-9);
            assertEquals(0.0, TrajectoryHistory.computeSheathLength(0.5, Double.NaN), 1e-9);
        }
    }

    @Nested
    @DisplayName("3. Curved Trajectory Arc Length Fidelity")
    class CurvedTrajectoryTests {

        @Test
        @DisplayName("Circular trajectory: polyline faithfully tracks curved path with high arc length accuracy")
        void testCircularTrajectoryTracking() {
            var history = new TrajectoryHistory(64, 100.0);
            double radius = 10.0;
            int segmentCount = 20;
            double totalAngle = Math.PI / 2.0; // Quarter circle: arc length = R * (pi / 2) ~ 15.70796m

            double prevX = radius;
            double prevY = 0.0;
            double prevT = 0.0;

            for (int i = 1; i <= segmentCount; i++) {
                double theta = (double) i / segmentCount * totalAngle;
                double currX = radius * Math.cos(theta);
                double currY = radius * Math.sin(theta);
                double currT = i * 0.01;
                history.recordSegment(prevX, prevY, 0, currX, currY, 0, prevT, currT);
                prevX = currX;
                prevY = currY;
                prevT = currT;
            }

            double recordedLength = history.getTotalAccumulatedArcLength();
            // Discretized chord polygon is slightly less than circular arc, within 0.1% for 20 chords
            double analyticArc = radius * totalAngle;
            assertTrue(Math.abs(recordedLength - analyticArc) / analyticArc < 0.002, "Chord length must be within 0.2% of circular arc");

            var polyline = new TrajectoryPolyline(64);
            // Request sheath length L = 5.0m along the curve
            int points = history.extractSheathPolyline(5.0, polyline);

            assertTrue(points > 2, "Curved sheath must contain multiple segment vertices to preserve curvature");
            assertEquals(5.0, polyline.getTotalArcLength(), 1e-5, "Extracted curved polyline must match exact requested arc length 5.0m");

            // Verify each vertex lies on or near the circle (radius ~ 10.0m)
            for (int i = 0; i < points; i++) {
                double r = Math.hypot(polyline.getPosX(i), polyline.getPosY(i));
                assertEquals(radius, r, 0.05, "Vertex " + i + " must follow circular arc geometry");
            }
        }
    }

    @Nested
    @DisplayName("4. Discontinuity & Teleportation Handling")
    class DiscontinuityTeleportTests {

        @Test
        @DisplayName("Teleport jump exceeds threshold: sets discontinuity and terminates sheath extraction at gap")
        void testTeleportationClip() {
            double teleportThreshold = 15.0;
            var history = new TrajectoryHistory(32, teleportThreshold);

            // Phase 1: flight from x=0 to x=6.0m (3 segments of 2m)
            history.recordSegment(0, 0, 0, 2, 0, 0, 0.00, 0.05);
            history.recordSegment(2, 0, 0, 4, 0, 0, 0.05, 0.10);
            history.recordSegment(4, 0, 0, 6, 0, 0, 0.10, 0.15);

            // Teleport jump: from x=6 to x=100m (jump = 94m > 15m)
            history.recordSegment(6, 0, 0, 100, 0, 0, 0.15, 0.16);

            // Phase 2: flight from x=100 to x=104m (2 segments of 2m)
            history.recordSegment(100, 0, 0, 102, 0, 0, 0.16, 0.20);
            history.recordSegment(102, 0, 0, 104, 0, 0, 0.20, 0.25);

            var polyline = new TrajectoryPolyline(32);
            // Request 20m sheath from current position (x = 104m)
            // Available continuous path post-teleport is only 4.0m (from 100 to 104)
            // Extraction MUST stop at x=100m and not bridge across to x=6m!
            int points = history.extractSheathPolyline(20.0, polyline);

            assertEquals(4.0, polyline.getTotalArcLength(), 1e-6, "Sheath must terminate at teleport boundary (4.0m)");
            for (int i = 0; i < points; i++) {
                assertTrue(polyline.getPosX(i) >= 100.0, "No vertex may cross before teleport boundary x=100m");
            }
        }

        @Test
        @DisplayName("Combined ring rollover and teleportation: multiple buffer wrappings with teleports only extract newest continuous chain")
        void testRingRolloverCombinedWithTeleportation() {
            int capacity = 4; // Very small capacity to force frequent rollovers
            double teleportThreshold = 10.0;
            var history = new TrajectoryHistory(capacity, teleportThreshold);

            // Record 20 samples (> 5 full buffer rollovers)
            double t = 0.0;
            double x = 0.0;
            history.recordSample(t, x, 0, 0);

            for (int i = 1; i <= 3; i++) {
                t += 0.05; x += 2.0;
                history.recordSample(t, x, 0, 0);
            }

            // Jump 1
            t += 0.05; x = 100.0;
            history.recordSample(t, x, 0, 0);

            for (int i = 1; i <= 4; i++) {
                t += 0.05; x += 2.0;
                history.recordSample(t, x, 0, 0);
            }

            // Jump 2
            t += 0.05; x = 500.0;
            history.recordSample(t, x, 0, 0);

            for (int i = 1; i <= 6; i++) {
                t += 0.05; x += 2.0;
                history.recordSample(t, x, 0, 0);
            }

            // Jump 3
            t += 0.05; x = 1000.0;
            history.recordSample(t, x, 0, 0);

            for (int i = 1; i <= 3; i++) {
                t += 0.05; x += 2.0;
                history.recordSample(t, x, 0, 0);
            }

            var polyline = new TrajectoryPolyline(16);
            int points = history.extractSheathPolyline(50.0, polyline);

            // Continuous path length post-teleport is 6.0m (from 1000 to 1006)
            assertEquals(6.0, polyline.getTotalArcLength(), 1e-6, "Sheath must not exceed continuous path post-teleport");
            for (int i = 0; i < points; i++) {
                assertTrue(polyline.getPosX(i) >= 1000.0, "Every extracted point must be >= 1000m (never cross teleport gap)");
            }

            // Verify no adjacent segment in extracted polyline exceeds teleportThreshold
            for (int i = 0; i < points - 1; i++) {
                double segDist = Math.hypot(polyline.getPosX(i) - polyline.getPosX(i + 1),
                        polyline.getPosY(i) - polyline.getPosY(i + 1));
                assertTrue(segDist <= teleportThreshold, "Extracted segment distance (" + segDist + ") must not exceed teleport threshold");
            }
        }
    }

    @Nested
    @DisplayName("5. Polyline Capacity Overflow & Truncation Contract")
    class PolylineCapacityContractTests {

        @Test
        @DisplayName("Polyline capacity overflow: safely clamps without out-of-bounds, sets isTruncated flag, preserves zero-allocation")
        void testPolylineCapacityOverflowContract() {
            var history = new TrajectoryHistory(32, 100.0);
            // Record 10 segments of 1.0m each (x from 0 to 10.0m)
            for (int i = 0; i < 10; i++) {
                history.recordSegment(i, 0, 0, i + 1, 0, 0, i * 0.05, (i + 1) * 0.05);
            }

            // Output buffer with small capacity = 3 (can only hold 3 vertices)
            var smallPolyline = new TrajectoryPolyline(3);
            assertFalse(smallPolyline.isTruncated());

            // Request 6.0m sheath (would normally take 7 vertices: head, 5 intermediate, 1 tail)
            int points = history.extractSheathPolyline(6.0, smallPolyline);

            assertEquals(3, points, "Extracted points must be bounded strictly by polyline capacity");
            assertEquals(3, smallPolyline.getPointCount());
            assertTrue(smallPolyline.isTruncated(), "Buffer overflow must set isTruncated = true");

            // Head vertex preserved
            assertEquals(10.0, smallPolyline.getPosX(0), 1e-6);
            assertEquals(9.0, smallPolyline.getPosX(1), 1e-6);
            assertEquals(8.0, smallPolyline.getPosX(2), 1e-6);

            // Total arc length reflects valid extracted points
            assertEquals(2.0, smallPolyline.getTotalArcLength(), 1e-6);
            assertEquals(1.0f, smallPolyline.getNormalizedU(2), 1e-6f);

            // Clean reset resets truncation flag
            smallPolyline.clear();
            assertFalse(smallPolyline.isTruncated());
            assertEquals(0, smallPolyline.getPointCount());
        }
    }

    @Nested
    @DisplayName("6. Deterministic Checkpoint & Replay Fidelity")
    class CheckpointRewindTests {

        @Test
        @DisplayName("Checkpoint rewind: restoring snapshot produces bitwise identical state and extraction replay")
        void testCheckpointRewindFidelity() {
            var history = new TrajectoryHistory(32, 50.0);

            // Record 3 segments
            history.recordSegment(0, 0, 0, 10, 0, 0, 0.0, 0.05);
            history.recordSegment(10, 0, 0, 20, 0, 0, 0.05, 0.10);

            var cp = history.createCheckpoint();
            int samplesAtCp = history.getSampleCount();
            double arcAtCp = history.getTotalAccumulatedArcLength();

            // Branch A: advance 2 more segments
            history.recordSegment(20, 0, 0, 30, 0, 0, 0.10, 0.15);
            history.recordSegment(30, 0, 0, 40, 0, 0, 0.15, 0.20);
            var cpA = history.createCheckpoint();

            // Rewind to cp
            history.restoreCheckpoint(cp);
            assertEquals(samplesAtCp, history.getSampleCount());
            assertEquals(arcAtCp, history.getTotalAccumulatedArcLength(), 1e-9);

            // Branch B: re-advance exact same 2 segments
            history.recordSegment(20, 0, 0, 30, 0, 0, 0.10, 0.15);
            history.recordSegment(30, 0, 0, 40, 0, 0, 0.15, 0.20);
            var cpB = history.createCheckpoint();

            // Bitwise match across all scalar and SOA array fields
            assertEquals(cpA.capacity(), cpB.capacity());
            assertEquals(Double.doubleToRawLongBits(cpA.teleportThreshold()), Double.doubleToRawLongBits(cpB.teleportThreshold()));
            assertEquals(cpA.sampleCount(), cpB.sampleCount());
            assertEquals(cpA.headIndex(), cpB.headIndex());
            assertEquals(Double.doubleToRawLongBits(cpA.totalAccumulatedArcLength()), Double.doubleToRawLongBits(cpB.totalAccumulatedArcLength()));

            assertArrayEquals(cpA.posX(), cpB.posX(), "posX array bitwise match");
            assertArrayEquals(cpA.posY(), cpB.posY(), "posY array bitwise match");
            assertArrayEquals(cpA.posZ(), cpB.posZ(), "posZ array bitwise match");
            assertArrayEquals(cpA.time(), cpB.time(), "time array bitwise match");
            assertArrayEquals(cpA.dirX(), cpB.dirX(), "dirX array bitwise match");
            assertArrayEquals(cpA.dirY(), cpB.dirY(), "dirY array bitwise match");
            assertArrayEquals(cpA.dirZ(), cpB.dirZ(), "dirZ array bitwise match");
            assertArrayEquals(cpA.speed(), cpB.speed(), "speed array bitwise match");
            assertArrayEquals(cpA.cumulativeArcLength(), cpB.cumulativeArcLength(), "cumulativeArcLength array bitwise match");
            assertArrayEquals(cpA.isDiscontinuity(), cpB.isDiscontinuity(), "isDiscontinuity array bitwise match");
        }

        @Test
        @DisplayName("Batch C: Stationary pause gap preserves true velocity and timestamp")
        void testStationaryPauseGapPreservesVelocityAndTimestamp() {
            var history = new TrajectoryHistory(16, 50.0);

            // Flight 1: 0 to 10m in [0.00, 0.05] -> speed = 200 m/s
            history.recordSegment(0.0, 0, 0, 10.0, 0, 0, 0.00, 0.05);
            assertEquals(200.0, history.getHeadSpeed(), 1e-4);
            assertEquals(0.05, history.getHeadTime(), 1e-6);

            // Stationary pause: projectile remains at 10m from 0.05 to 1.00s
            // Flight 2 begins at 1.00s and travels 10 to 20m in [1.00, 1.05] -> speed must be 200 m/s
            history.recordSegment(10.0, 0, 0, 20.0, 0, 0, 1.00, 1.05);

            // Head must reflect flight 2: speed = 200 m/s, NOT 10 m/s from (20 - 10) / (1.05 - 0.05)
            assertEquals(20.0, history.getHeadPosX(), 1e-6);
            assertEquals(1.05, history.getHeadTime(), 1e-6);
            assertEquals(200.0, history.getHeadSpeed(), 1e-4, "Speed of segment after stationary gap must be 200 m/s, not diluted by pause duration");

            // Extract continuous sheath of 5m: must only traverse the active segment in [1.00, 1.05]
            var polyline = new TrajectoryPolyline(8);
            int count = history.extractSheathPolyline(5.0, polyline);
            assertTrue(count >= 2);
            assertEquals(20.0, polyline.getPosX(0), 1e-6);
            assertEquals(15.0, polyline.getPosX(count - 1), 1e-4);
            assertTrue(polyline.getTime(count - 1) >= 1.00, "Sheath time must remain within post-pause timeline [1.00, 1.05]");
        }

        @Test
        @DisplayName("Batch C: Checkpoint restore enforces strict validation of counts, indices, and dimensions")
        void testCheckpointValidationRejectsCorruptedData() {
            var history = new TrajectoryHistory(8, 50.0);
            history.recordSegment(0, 0, 0, 5, 0, 0, 0.0, 0.05);
            var validCp = history.createCheckpoint();

            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(null));

            // Wrong capacity
            var wrongCap = new TrajectoryHistory.Checkpoint(16, 50.0, 2, 1, 5.0,
                    new double[16], new double[16], new double[16], new double[16],
                    new float[16], new float[16], new float[16], new double[16], new double[16], new boolean[16]);
            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(wrongCap));

            // Negative sampleCount
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, -1, 1, 5.0,
                    validCp.posX(), validCp.posY(), validCp.posZ(), validCp.time(),
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity()));

            // Out-of-bounds headIndex
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, 2, 10, 5.0,
                    validCp.posX(), validCp.posY(), validCp.posZ(), validCp.time(),
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity()));

            // Wrong array dimensions
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, 2, 1, 5.0,
                    new double[4], validCp.posY(), validCp.posZ(), validCp.time(),
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity()));

            // Non-finite position
            double[] nanPos = validCp.posX().clone();
            nanPos[1] = Double.NaN;
            var nanPosCp = new TrajectoryHistory.Checkpoint(8, 50.0, 2, 1, 5.0,
                    nanPos, validCp.posY(), validCp.posZ(), validCp.time(),
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity());
            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(nanPosCp));

            // Negative speed
            double[] negSpeed = validCp.speed().clone();
            negSpeed[1] = -10.0;
            var negSpeedCp = new TrajectoryHistory.Checkpoint(8, 50.0, 2, 1, 5.0,
                    validCp.posX(), validCp.posY(), validCp.posZ(), validCp.time(),
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), negSpeed, validCp.cumulativeArcLength(), validCp.isDiscontinuity());
            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(negSpeedCp));

            // Non-monotonic time in logical ring order
            double[] badTime = validCp.time().clone();
            badTime[1] = -5.0;
            var badTimeCp = new TrajectoryHistory.Checkpoint(8, 50.0, 2, 1, 5.0,
                    validCp.posX(), validCp.posY(), validCp.posZ(), badTime,
                    validCp.dirX(), validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity());
            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(badTimeCp));

            // NaN / Non-finite direction component
            float[] nanDir = validCp.dirX().clone();
            nanDir[1] = Float.NaN;
            var nanDirCp = new TrajectoryHistory.Checkpoint(8, 50.0, 2, 1, 5.0,
                    validCp.posX(), validCp.posY(), validCp.posZ(), validCp.time(),
                    nanDir, validCp.dirY(), validCp.dirZ(), validCp.speed(), validCp.cumulativeArcLength(), validCp.isDiscontinuity());
            assertThrows(IllegalArgumentException.class, () -> history.restoreCheckpoint(nanDirCp));
        }

        @Test
        @DisplayName("Batch D: Empty history, post-clear, and rollover checkpoint round-trip fidelity")
        void testEmptyHistoryAndClearCheckpointRoundTrip() {
            var history = new TrajectoryHistory(8, 50.0);

            // 1. Newly created history (empty: sampleCount = 0, headIndex = -1)
            assertEquals(0, history.getSampleCount());
            assertEquals(-1, history.getHeadIndex());
            var emptyCp = history.createCheckpoint();
            assertEquals(0, emptyCp.sampleCount());
            assertEquals(-1, emptyCp.headIndex());

            // Mutate history with a segment
            history.recordSegment(0, 0, 0, 10, 0, 0, 0.0, 0.1);
            assertEquals(2, history.getSampleCount());
            assertEquals(1, history.getHeadIndex());

            // Restore empty checkpoint
            history.restoreCheckpoint(emptyCp);
            assertEquals(0, history.getSampleCount());
            assertEquals(-1, history.getHeadIndex());
            assertEquals(0.0, history.getTotalAccumulatedArcLength(), 1e-6);

            // 2. Checkpoint after clear()
            history.recordSegment(0, 0, 0, 10, 0, 0, 0.0, 0.1);
            history.clear();
            assertEquals(0, history.getSampleCount());
            assertEquals(-1, history.getHeadIndex());
            var postClearCp = history.createCheckpoint();
            assertEquals(0, postClearCp.sampleCount());
            assertEquals(-1, postClearCp.headIndex());

            history.recordSegment(5, 5, 5, 15, 5, 5, 1.0, 1.1);
            history.restoreCheckpoint(postClearCp);
            assertEquals(0, history.getSampleCount());
            assertEquals(-1, history.getHeadIndex());

            // 3. Checkpoint after ring buffer rollover (overflowing capacity 8)
            for (int i = 0; i < 20; i++) {
                history.recordSegment(i * 10, 0, 0, (i + 1) * 10, 0, 0, i * 0.1, (i + 1) * 0.1);
            }
            assertEquals(8, history.getSampleCount());
            var rolloverCp = history.createCheckpoint();

            var history2 = new TrajectoryHistory(8, 50.0);
            history2.restoreCheckpoint(rolloverCp);
            assertEquals(history.getSampleCount(), history2.getSampleCount());
            assertEquals(history.getHeadIndex(), history2.getHeadIndex());
            assertEquals(history.getHeadPosX(), history2.getHeadPosX(), 1e-6);
            assertEquals(history.getHeadTime(), history2.getHeadTime(), 1e-6);
            assertEquals(history.getTotalAccumulatedArcLength(), history2.getTotalAccumulatedArcLength(), 1e-6);

            // 4. Invalid index validation for empty vs non-empty states
            // Empty history (sampleCount == 0) requires headIndex == -1
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, 0, 0, 0.0,
                    emptyCp.posX(), emptyCp.posY(), emptyCp.posZ(), emptyCp.time(),
                    emptyCp.dirX(), emptyCp.dirY(), emptyCp.dirZ(), emptyCp.speed(), emptyCp.cumulativeArcLength(), emptyCp.isDiscontinuity()));

            // Non-empty history (sampleCount > 0) requires 0 <= headIndex < capacity
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, 1, -1, 5.0,
                    emptyCp.posX(), emptyCp.posY(), emptyCp.posZ(), emptyCp.time(),
                    emptyCp.dirX(), emptyCp.dirY(), emptyCp.dirZ(), emptyCp.speed(), emptyCp.cumulativeArcLength(), emptyCp.isDiscontinuity()));
            assertThrows(IllegalArgumentException.class, () -> new TrajectoryHistory.Checkpoint(8, 50.0, 1, 8, 5.0,
                    emptyCp.posX(), emptyCp.posY(), emptyCp.posZ(), emptyCp.time(),
                    emptyCp.dirX(), emptyCp.dirY(), emptyCp.dirZ(), emptyCp.speed(), emptyCp.cumulativeArcLength(), emptyCp.isDiscontinuity()));
        }
    }

    @Nested
    @DisplayName("7. Zero Heap Allocation in Hot Path (Iron Rule 3)")
    class ZeroAllocationTests {

        @Test
        @DisplayName("recordSegment and extractSheathPolyline allocate strictly 0 bytes in steady state")
        void testZeroAllocationInHotPath() {
            var history = new TrajectoryHistory(64, 50.0);
            var polyline = new TrajectoryPolyline(64);

            // Warmup JIT
            double x = 0.0;
            double t = 0.0;
            for (int i = 0; i < 20_000; i++) {
                history.recordSegment(x, 0, 0, x + 2.0, 0, 0, t, t + 0.05);
                history.extractSheathPolyline(5.0, polyline);
                x += 2.0;
                t += 0.05;
            }

            ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
            assertTrue(mxBean instanceof com.sun.management.ThreadMXBean, "ThreadMXBean must be Sun/Oracle JVM implementation");
            com.sun.management.ThreadMXBean sunBean = (com.sun.management.ThreadMXBean) mxBean;
            assertTrue(sunBean.isThreadAllocatedMemorySupported(), "Thread allocated memory measurement must be supported");
            sunBean.setThreadAllocatedMemoryEnabled(true);

            // Steady state audit: measure 1,000 consecutive active recording and extraction iterations
            long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();
            for (int i = 20_000; i < 21_000; i++) {
                history.recordSegment(x, 0, 0, x + 2.0, 0, 0, t, t + 0.05);
                history.extractSheathPolyline(5.0, polyline);
                x += 2.0;
                t += 0.05;
            }
            long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
            long allocated = afterBytes - beforeBytes;

            assertTrue(polyline.getPointCount() > 0, "Polyline must have points extracted");
            assertEquals(0L, allocated, "Hot simulation path must allocate strictly 0 bytes on heap (Iron Rule 3)");
        }
    }
}
