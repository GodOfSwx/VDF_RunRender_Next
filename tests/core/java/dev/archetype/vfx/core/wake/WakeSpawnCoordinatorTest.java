package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Gate A Test Suite: WakeSpawnCoordinator & Quadric Math Verification.
 * Enforces:
 * 1. Exact distance sub-stepping and residual carry-over across ticks.
 * 2. Multi-segment sub-tick birth timing preserving physical velocity and timestamps within an explicit tick window.
 * 3. Recent-Priority budgeting with bounded O(K) complexity and overflow-immune backwards candidate iteration.
 * 4. Capacity vs Lifetime FIFO early eviction.
 * 5. Deterministic checkpoint & rewind bitwise restoration and replaying branch equality.
 * 6. Partial tick end-of-tick age calculation, delayed first segment after quiet interval, zero-dt emission suppression, repeated commit idempotence.
 * 7. Non-finite parameter rejections, out-of-tick-window rejections, and strict checkpoint configuration boundary validation.
 * 8. Quadric implicit normal, radius profile, and flaring domain boundaries.
 * 9. Zero heap allocations in steady-state hot paths.
 */
public class WakeSpawnCoordinatorTest {

    @Test
    @DisplayName("Single segment: 10m movement with 2m spacing spawns exactly 5 domes at exact coordinates")
    void testDistanceSpacingAndResidual() {
        var coord = new WakeSpawnCoordinator(2.0, 16, 1.0, 10, 25.0);

        // Single segment from (0,0,0) to (10,0,0) over dt=0.1s
        coord.beginTick(0.1);
        coord.addSegment(0, 0, 0, 10, 0, 0, 0.0, 0.1);
        coord.endTick();

        assertEquals(5, coord.getActiveDomeCount());
        assertEquals(0.0, coord.getResidualDistance(), 1e-9);

        // Verify coordinates: x = 2.0, 4.0, 6.0, 8.0, 10.0
        double[] expectedX = {2.0, 4.0, 6.0, 8.0, 10.0};
        for (int i = 0; i < 5; i++) {
            assertEquals(expectedX[i], coord.getDomePosX(i), 1e-6);
            assertEquals(0.0, coord.getDomePosY(i), 1e-6);
            assertEquals(0.0, coord.getDomePosZ(i), 1e-6);
            assertEquals(1.0f, coord.getDomeDirX(i), 1e-6f);
        }
    }

    @Test
    @DisplayName("Residual carry-over across ticks: 1.2m then 1.1m with spacing 2.0m spawns 1 dome with 0.3m residual")
    void testResidualCarryOverAcrossTicks() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

        // Tick 1: move 1.2m -> 0 domes, residual = 1.2m
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 1.2, 0, 0, 0.0, 0.05);
        coord.endTick();

        assertEquals(0, coord.getActiveDomeCount());
        assertEquals(1.2, coord.getResidualDistance(), 1e-9);

        // Tick 2: move 1.1m (total 2.3m) -> 1 dome at x=2.0, residual = 0.3m
        coord.beginTick(0.05);
        coord.addSegment(1.2, 0, 0, 2.3, 0, 0, 0.05, 0.10);
        coord.endTick();

        assertEquals(1, coord.getActiveDomeCount());
        assertEquals(0.3, coord.getResidualDistance(), 1e-9);
        assertEquals(2.0, coord.getDomePosX(0), 1e-6);
    }

    @Test
    @DisplayName("Zero velocity / stationary: projectile does not move (L=0), no domes spawn, existing domes age")
    void testZeroVelocityStationary() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 0.5, 10, 25.0);

        // Spawn 1 dome first
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 2.0, 0, 0, 0.0, 0.05);
        coord.endTick();

        assertEquals(1, coord.getActiveDomeCount());
        float initialAge = coord.getDomeAge(0);

        // Stationary tick (dt=0.05s)
        coord.beginTick(0.05);
        coord.addSegment(2.0, 0, 0, 2.0, 0, 0, 0.05, 0.10);
        coord.endTick();

        // No new domes, existing dome aged by dt
        assertEquals(1, coord.getActiveDomeCount());
        assertEquals(initialAge + 0.05f, coord.getDomeAge(0), 1e-5f);
    }

    @Test
    @DisplayName("Multi-segment tick with distinct speeds: birth timestamps and end-of-tick ages reflect physical segment time")
    void testMultiSegmentWithDistinctTimeAndSpeeds() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 25.0);

        // Tick from t=0.0 to t=0.05s with 2 segments:
        // Segment 1: (0,0,0) to (2,0,0) in [0.0, 0.02s] -> dome at x=2.0 born at t=0.02s
        // Segment 2: (2,0,0) to (5,0,0) in [0.02, 0.05s] -> dome at x=4.0 born at t=0.04s
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.02);
        coord.addSegment(2, 0, 0, 5, 0, 0, 0.02, 0.05);
        coord.endTick();

        assertEquals(2, coord.getActiveDomeCount());

        // Dome 1 (x=2.0): born at t=0.02s. At tick end (t=0.05s), age = 0.05 - 0.02 = 0.03s
        // Dome 2 (x=4.0): born at t=0.04s. At tick end (t=0.05s), age = 0.05 - 0.04 = 0.01s
        assertEquals(2.0, coord.getDomePosX(0), 1e-6);
        assertEquals(0.03f, coord.getDomeAge(0), 1e-5f);

        assertEquals(4.0, coord.getDomePosX(1), 1e-6);
        assertEquals(0.01f, coord.getDomeAge(1), 1e-5f);
    }

    @Test
    @DisplayName("Partial tick motion: movement finishes before tick dt ends, dome age correctly accounts for remaining dt")
    void testPartialTickMotionCalculatesCorrectAge() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 8, 50.0);
        coord.beginTick(0.05);
        // Motion ends at t=0.02s while tick ends at t=0.05s
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.02);
        coord.endTick();

        assertEquals(1, coord.getActiveDomeCount());
        // Expected age at tick end = 0.05 - 0.02 = 0.03s
        assertEquals(0.03f, coord.getDomeAge(0), 1e-5f);
    }

    @Test
    @DisplayName("Delayed motion after quiet interval: tick [0, 0.05], movement [0.02, 0.04], birth at 0.04 has age 0.01s")
    void testDelayedFirstSegmentAfterQuietInterval() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 3, 50.0);
        coord.beginTick(0.05);
        // Projectile quiet for first 0.02s, then moves 2m in [0.02, 0.04]
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.02, 0.04);
        coord.endTick();

        assertEquals(1, coord.getActiveDomeCount());
        // Born at 0.04s, tick ends at 0.05s -> age must be exactly 0.01s
        assertEquals(0.01f, coord.getDomeAge(0), 1e-5f);
    }

    @Test
    @DisplayName("Motion segment outside tick boundary is strictly rejected")
    void testSegmentExceedingTickWindowRejected() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 3, 50.0);
        coord.beginTick(0.05);
        // Segment end 0.20 exceeds tick end 0.05 -> must reject!
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.20));
        // Segment start before tick start -> must reject!
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, 2, 0, 0, -0.01, 0.04));
    }

    @Test
    @DisplayName("dt=0 suppresses dome emission and distance accumulation")
    void testZeroDtSuppressesEmission() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 8, 50.0);
        coord.beginTick(0.0);
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.0);
        coord.endTick();

        assertEquals(0, coord.getActiveDomeCount());
        assertEquals(0.0, coord.getResidualDistance(), 1e-9);
    }

    @Test
    @DisplayName("Repeated endTick call is idempotent and does not duplicate staged batch")
    void testRepeatedEndTickIsIdempotent() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 8, 50.0);
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.05);
        coord.endTick();
        coord.endTick(); // Repeated commit call

        assertEquals(1, coord.getActiveDomeCount());
    }

    @Test
    @DisplayName("Recent Priority across multi-segments: tick spawns exceeding budget retain only latest K domes globally")
    void testRecentPriorityAcrossMultiSegmentsInTick() {
        // Budget = 3 domes max per tick, spacing = 1.0m
        var coord = new WakeSpawnCoordinator(1.0, 16, 1.0, 3, 50.0);

        // 2 segments in 1 tick:
        // Seg 1: 0 to 3m (3 domes: x=1, 2, 3)
        // Seg 2: 3 to 6m (3 domes: x=4, 5, 6)
        // Total theoretical domes = 6. With budget=3, Recent Priority must retain x=4, 5, 6!
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 3, 0, 0, 0.0, 0.025);
        coord.addSegment(3, 0, 0, 6, 0, 0, 0.025, 0.05);
        coord.endTick();

        assertEquals(3, coord.getActiveDomeCount());
        // Verify retained domes are the latest 3
        assertEquals(4.0, coord.getDomePosX(0), 1e-6);
        assertEquals(5.0, coord.getDomePosX(1), 1e-6);
        assertEquals(6.0, coord.getDomePosX(2), 1e-6);

        // Residual distance must still be 0.0m (full distance 6.0m accounted for)
        assertEquals(0.0, coord.getResidualDistance(), 1e-9);
    }

    @Test
    @DisplayName("Bounded compute complexity: extreme density (spacing 1e-6, 100m travel) executes in O(K) without loop explosion")
    void testBoundedComputeComplexityUnderExtremeDensity() {
        // spacing = 1e-6 (1 micron), distance = 100m -> 100,000,000 theoretical candidates!
        // Budget = 3 domes max.
        var coord = new WakeSpawnCoordinator(1e-6, 8, 1.0, 3, 500.0);

        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 100, 0, 0, 0.0, 0.05);
        coord.endTick();

        assertEquals(3, coord.getActiveDomeCount());

        // Verify the 3 retained domes are the very latest near 100.0m
        for (int i = 0; i < 3; i++) {
            assertTrue(coord.getDomePosX(i) > 99.999);
        }
    }

    @Test
    @DisplayName("Subatomic extreme spacing (1e-20): evaluates bounded K candidates without numeric overflow or negative index exception")
    void testSubatomicExtremeSpacingNoOverflow() {
        var coord = new WakeSpawnCoordinator(1e-20, 8, 1.0, 3, 50.0);
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 1.0, 0, 0, 0.0, 0.05);
        coord.endTick();

        assertEquals(3, coord.getActiveDomeCount());
    }

    @Test
    @DisplayName("Capacity vs Lifetime: high speed saturates ring buffer, causing early FIFO eviction before maxLifetime")
    void testCapacitySaturationAndEarlyEvictionVsMaxLifetime() {
        // 4 slots only, maxLifetime = 2.0s, spacing = 2.0m, budget = 10
        var coord = new WakeSpawnCoordinator(2.0, 4, 2.0, 10, 50.0);

        // Spawn 6 domes across 6 ticks (each moving 2m in dt=0.05s)
        for (int tick = 0; tick < 6; tick++) {
            double startX = tick * 2.0;
            double endX = startX + 2.0;
            coord.beginTick(0.05);
            coord.addSegment(startX, 0, 0, endX, 0, 0, tick * 0.05, (tick + 1) * 0.05);
            coord.endTick();
        }

        // Active count must be clamped at capacity = 4
        assertEquals(4, coord.getActiveDomeCount());

        // First 2 domes (x=2.0, 4.0) were evicted early despite age < 2.0s
        // Active slots must hold x = 6.0, 8.0, 10.0, 12.0 in the surviving set
        double[] actualX = new double[4];
        for (int i = 0; i < 4; i++) {
            actualX[i] = coord.getDomePosX(i);
        }
        java.util.Arrays.sort(actualX);
        double[] expectedX = {6.0, 8.0, 10.0, 12.0};
        for (int i = 0; i < 4; i++) {
            assertEquals(expectedX[i], actualX[i], 1e-6);
        }
        // Verify physical ring-buffer slots: slot 0 was reused at tick 4 (x=10.0), slot 1 at tick 5 (x=12.0)
        assertEquals(10.0, coord.getDomePosX(0), 1e-6);
        assertEquals(12.0, coord.getDomePosX(1), 1e-6);
        assertEquals(6.0, coord.getDomePosX(2), 1e-6);
        assertEquals(8.0, coord.getDomePosX(3), 1e-6);
    }

    @Test
    @DisplayName("FIFO active-slot eviction: reuses inactive/expired slots first; evicts strictly oldest active slot when full")
    void testFIFOActiveSlotEvictionWithTieBreaking() {
        // 2 slots, maxLifetime = 0.1s, spacing = 2.0m
        var coord = new WakeSpawnCoordinator(2.0, 2, 0.1, 10, 50.0);

        // Tick 1 (t=0..0.05): spawn dome 1 at x=2.0
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, 0.05);
        coord.endTick();
        assertEquals(1, coord.getActiveDomeCount());
        assertEquals(2.0, coord.getDomePosX(0), 1e-6);

        // Tick 2 (t=0.05..0.10): spawn dome 2 at x=4.0
        coord.beginTick(0.05);
        coord.addSegment(2, 0, 0, 4, 0, 0, 0.05, 0.10);
        coord.endTick();
        assertEquals(2, coord.getActiveDomeCount());

        // Tick 3 (t=0.10..0.15): dome 1 age reaches 0.10s (expired!). Dome 3 at x=6.0 should take slot 0
        coord.beginTick(0.05);
        coord.addSegment(4, 0, 0, 6, 0, 0, 0.10, 0.15);
        coord.endTick();
        assertEquals(2, coord.getActiveDomeCount());
        // Verify slot 0 was reused for x=6.0 while slot 1 still holds x=4.0
        assertEquals(6.0, coord.getDomePosX(0), 1e-6);
        assertEquals(4.0, coord.getDomePosX(1), 1e-6);
    }

    @Test
    @DisplayName("Teleportation threshold: sudden distance jump resets accumulator and avoids connecting ghost trail")
    void testTeleportThresholdResetsResidual() {
        // Teleport threshold = 20.0m, spacing = 2.0m
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 20.0);

        // Tick 1: move 1.5m -> residual = 1.5m
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 1.5, 0, 0, 0.0, 0.05);
        coord.endTick();
        assertEquals(1.5, coord.getResidualDistance(), 1e-9);

        // Tick 2: Teleport jump of 100m!
        coord.beginTick(0.05);
        coord.addSegment(1.5, 0, 0, 101.5, 0, 0, 0.05, 0.10);
        coord.endTick();

        // Must NOT spawn 50 domes across the gap; residual must reset to 0
        assertEquals(0, coord.getActiveDomeCount());
        assertEquals(0.0, coord.getResidualDistance(), 1e-9);
    }

    @Test
    @DisplayName("Deterministic Checkpoint & Rewind: bitwise-exact state restoration and future replay branch equality")
    void testDeterministicCheckpointAndRewindBitwiseWithReplay() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);

        // Run simulation to t = 0.1s (2 ticks)
        coord.beginTick(0.05);
        coord.addSegment(0, 0, 0, 2.5, 0, 0, 0.0, 0.05);
        coord.endTick();

        coord.beginTick(0.05);
        coord.addSegment(2.5, 0, 0, 5.0, 0, 0, 0.05, 0.10);
        coord.endTick();

        // Capture Checkpoint at t = 0.1s
        var checkpoint = coord.createCheckpoint();

        // Advance further to t = 0.2s (2 more ticks)
        coord.beginTick(0.05);
        coord.addSegment(5.0, 0, 0, 7.5, 0, 0, 0.10, 0.15);
        coord.endTick();

        coord.beginTick(0.05);
        coord.addSegment(7.5, 0, 0, 10.0, 0, 0, 0.15, 0.20);
        coord.endTick();

        // Rewind by restoring checkpoint at t = 0.1s
        coord.restoreCheckpoint(checkpoint);

        // Create independent coordinator run directly to t = 0.1s
        var direct = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
        direct.beginTick(0.05);
        direct.addSegment(0, 0, 0, 2.5, 0, 0, 0.0, 0.05);
        direct.endTick();
        direct.beginTick(0.05);
        direct.addSegment(2.5, 0, 0, 5.0, 0, 0, 0.05, 0.10);
        direct.endTick();

        // 1. Verify exact bitwise match of ALL slots and scalars immediately after rewind
        assertBitwiseStateEquals(direct, coord);

        // 2. Advance BOTH forward by 2 ticks (replay branch) and verify bitwise parity continues across all fields
        for (int t = 0; t < 2; t++) {
            double xA = 5.0 + t * 2.0;
            double xB = xA + 2.0;
            double tA = 0.10 + t * 0.05;
            double tB = tA + 0.05;

            direct.beginTick(0.05);
            direct.addSegment(xA, 0, 0, xB, 0, 0, tA, tB);
            direct.endTick();

            coord.beginTick(0.05);
            coord.addSegment(xA, 0, 0, xB, 0, 0, tA, tB);
            coord.endTick();
        }

        assertBitwiseStateEquals(direct, coord);
    }

    private void assertBitwiseStateEquals(WakeSpawnCoordinator expected, WakeSpawnCoordinator actual) {
        assertEquals(expected.getActiveDomeCount(), actual.getActiveDomeCount());
        assertEquals(Double.doubleToRawLongBits(expected.getResidualDistance()), Double.doubleToRawLongBits(actual.getResidualDistance()));
        assertEquals(expected.getGlobalSequenceCounter(), actual.getGlobalSequenceCounter());
        assertEquals(Double.doubleToRawLongBits(expected.getTimelineTime()), Double.doubleToRawLongBits(actual.getTimelineTime()));

        for (int i = 0; i < expected.getMaxSlots(); i++) {
            assertEquals(expected.isDomeActive(i), actual.isDomeActive(i));
            assertEquals(Double.doubleToRawLongBits(expected.getDomePosX(i)), Double.doubleToRawLongBits(actual.getDomePosX(i)));
            assertEquals(Double.doubleToRawLongBits(expected.getDomePosY(i)), Double.doubleToRawLongBits(actual.getDomePosY(i)));
            assertEquals(Double.doubleToRawLongBits(expected.getDomePosZ(i)), Double.doubleToRawLongBits(actual.getDomePosZ(i)));
            assertEquals(Float.floatToRawIntBits(expected.getDomeDirX(i)), Float.floatToRawIntBits(actual.getDomeDirX(i)));
            assertEquals(Float.floatToRawIntBits(expected.getDomeDirY(i)), Float.floatToRawIntBits(actual.getDomeDirY(i)));
            assertEquals(Float.floatToRawIntBits(expected.getDomeDirZ(i)), Float.floatToRawIntBits(actual.getDomeDirZ(i)));
            assertEquals(Float.floatToRawIntBits(expected.getDomeAge(i)), Float.floatToRawIntBits(actual.getDomeAge(i)));
            assertEquals(Float.floatToRawIntBits(expected.getDomeMaxLifetime(i)), Float.floatToRawIntBits(actual.getDomeMaxLifetime(i)));
            assertEquals(expected.getDomeBirthSequenceId(i), actual.getDomeBirthSequenceId(i));
        }
    }

    @Test
    @DisplayName("Incompatible checkpoint rejection: throws on configuration or boundary mismatch")
    void testIncompatibleCheckpointRejection() {
        var c1 = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
        c1.beginTick(0.05);
        c1.addSegment(0, 0, 0, 1.5, 0, 0, 0.0, 0.05);
        c1.endTick();
        var cp = c1.createCheckpoint();

        // Mismatched spacing
        var c2 = new WakeSpawnCoordinator(1.0, 8, 1.0, 10, 50.0);
        assertThrows(IllegalArgumentException.class, () -> c2.restoreCheckpoint(cp));

        // Mismatched maxSlots
        var c3 = new WakeSpawnCoordinator(2.0, 4, 1.0, 10, 50.0);
        assertThrows(IllegalArgumentException.class, () -> c3.restoreCheckpoint(cp));

        // Mismatched maxLifetime
        var c4 = new WakeSpawnCoordinator(2.0, 8, 2.0, 10, 50.0);
        assertThrows(IllegalArgumentException.class, () -> c4.restoreCheckpoint(cp));

        // Null checkpoint
        assertThrows(IllegalArgumentException.class, () -> c1.restoreCheckpoint(null));

        // Unsupported checkpoint version
        var invalidVersionCp = new WakeSpawnCoordinator.Checkpoint(
                999, cp.spacing(), cp.maxSlots(), cp.maxLifetime(), cp.maxSpawnsPerTick(), cp.teleportThreshold(),
                cp.timelineTime(), cp.residualDistance(), cp.residualPhase(), cp.globalSequenceCounter(),
                cp.domePosX(), cp.domePosY(), cp.domePosZ(), cp.domeDirX(), cp.domeDirY(), cp.domeDirZ(),
                cp.domeAge(), cp.domeMaxLifetime(), cp.domeBirthSequenceId(), cp.domeActive(),
                cp.domeBirthTime(), cp.domeBaseRadius(), cp.domeMach(), cp.domeShockRegime(),
                cp.domeCurvatureKappa(), cp.domeEccentricity(), cp.domeIsDynamic()
        );
        assertThrows(IllegalArgumentException.class, () -> c1.restoreCheckpoint(invalidVersionCp));
    }

    @Test
    @DisplayName("Regression P0: Legacy checkpoint validation strictly enforces residualDistance < spacing")
    void testLegacyCheckpointValidationEnforcesSpacingLimit() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
        double[] posX = new double[8];
        boolean[] active = new boolean[8];
        long[] seq = new long[8];

        // Valid legacy checkpoint (residualDistance = 1.5 < 2.0)
        var validLegacy = new WakeSpawnCoordinator.Checkpoint(
                2.0, 8, 1.0, 10, 50.0,
                0.05, 1.5, 1L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active
        );
        assertEquals(WakeSpawnCoordinator.VERSION_LEGACY, validLegacy.version());
        coord.restoreCheckpoint(validLegacy);
        assertEquals(1.5, coord.getResidualDistance(), 1e-6);
        assertEquals(1.5 / 2.0, coord.getResidualPhase(), 1e-6);

        // Invalid legacy checkpoint (residualDistance = 2.5 >= 2.0) -> MUST throw
        var invalidLegacy = new WakeSpawnCoordinator.Checkpoint(
                2.0, 8, 1.0, 10, 50.0,
                0.05, 2.5, 1L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(invalidLegacy));
    }

    @Test
    @DisplayName("Regression P0: Dynamic checkpoint allows residualDistance > baseSpacing when residualPhase in [0, 1)")
    void testDynamicCheckpointAllowsResidualDistanceExceedingBaseSpacing() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
        double[] posX = new double[8];
        boolean[] active = new boolean[8];
        long[] seq = new long[8];

        // Dynamic checkpoint with adaptive spacing: residualPhase = 0.4, residualDistance = 4.0 > baseSpacing (2.0)
        var dynamicCp = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 4.0, 0.4, 5L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active,
                new double[8], new float[8], new float[8], new byte[8], new float[8], new float[8],
                new boolean[8]
        );
        assertEquals(WakeSpawnCoordinator.VERSION_DYNAMIC, dynamicCp.version());

        // Must restore cleanly without throwing
        coord.restoreCheckpoint(dynamicCp);
        assertEquals(4.0, coord.getResidualDistance(), 1e-6);
        assertEquals(0.4, coord.getResidualPhase(), 1e-6);
    }

    @Test
    @DisplayName("Regression P0: Dynamic checkpoint rejects invalid phase (NaN, negative, >= 1.0)")
    void testDynamicCheckpointRejectsInvalidPhase() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 10, 50.0);
        double[] posX = new double[8];
        boolean[] active = new boolean[8];
        long[] seq = new long[8];

        // Phase >= 1.0
        var cpOverOne = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 4.0, 1.0, 5L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active,
                new double[8], new float[8], new float[8], new byte[8], new float[8], new float[8],
                new boolean[8]
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(cpOverOne));

        // Phase NaN
        var cpNaN = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 4.0, Double.NaN, 5L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active,
                new double[8], new float[8], new float[8], new byte[8], new float[8], new float[8],
                new boolean[8]
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(cpNaN));

        // Negative residual distance
        var cpNegDist = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, -0.5, 0.4, 5L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, active,
                new double[8], new float[8], new float[8], new byte[8], new float[8], new float[8],
                new boolean[8]
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(cpNegDist));

        // Active slot with NaN curvatureKappa
        boolean[] activeSlot0 = new boolean[8];
        activeSlot0[0] = true;
        float[] kappaNaN = new float[8];
        kappaNaN[0] = Float.NaN;
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 0.0, 0.0, 1L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, activeSlot0,
                new double[8], new float[8], new float[8], new byte[8], kappaNaN, new float[8],
                new boolean[8]
        ));

        // Active slot with negative eccentricity
        float[] eccNeg = new float[8];
        eccNeg[0] = -1.5f;
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 0.0, 0.0, 1L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, activeSlot0,
                new double[8], new float[8], new float[8], new byte[8], new float[8], eccNeg,
                new boolean[8]
        ));

        // Active slot with invalid shockRegime ordinal
        byte[] regimeBad = new byte[8];
        regimeBad[0] = 99;
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 0.0, 0.0, 1L,
                posX, new double[8], new double[8],
                new float[8], new float[8], new float[8],
                new float[8], new float[8], seq, activeSlot0,
                new double[8], new float[8], new float[8], regimeBad, new float[8], new float[8],
                new boolean[8]
        ));

        // Active slot with NaN direction
        float[] dirXNaN = new float[8];
        dirXNaN[0] = Float.NaN;
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC,
                2.0, 8, 1.0, 10, 50.0,
                0.10, 0.0, 0.0, 1L,
                posX, new double[8], new double[8],
                dirXNaN, new float[8], new float[8],
                new float[8], new float[8], seq, activeSlot0,
                new double[8], new float[8], new float[8], new byte[8], new float[8], new float[8],
                new boolean[8]
        ));
    }

    @Test
    @DisplayName("Regression P0: Dynamic checkpoint restore preserves bit-level replay branch determinism")
    void testDynamicCheckpointBranchReplayDeterminism() {
        // Branch A: continuous simulation for 10 ticks with dynamic segments
        var coordA = new WakeSpawnCoordinator(2.0, 16, 2.0, 10, 100.0);
        double t = 0.0;
        double dt = 0.05;
        double x = 0.0;

        for (int tick = 0; tick < 5; tick++) {
            coordA.beginTick(dt);
            coordA.addSegmentWithDynamics(x, 0, 0, x + 25.0, 0, 0, t, t + dt,
                    0.25, 343.0, 0.1, Math.toRadians(15.0), 0.0);
            coordA.endTick();
            x += 25.0;
            t += dt;
        }

        // Capture checkpoint at tick 5 (t = 0.25s)
        var checkpoint = coordA.createCheckpoint();
        assertEquals(WakeSpawnCoordinator.VERSION_DYNAMIC, checkpoint.version());

        // Continue Branch A to tick 10 (t = 0.50s)
        for (int tick = 5; tick < 10; tick++) {
            coordA.beginTick(dt);
            coordA.addSegmentWithDynamics(x, 0, 0, x + 25.0, 0, 0, t, t + dt,
                    0.25, 343.0, 0.1, Math.toRadians(15.0), 0.0);
            coordA.endTick();
            x += 25.0;
            t += dt;
        }

        // Branch B: fresh coordinator restored from checkpoint at t = 0.25s
        var coordB = new WakeSpawnCoordinator(2.0, 16, 2.0, 10, 100.0);
        coordB.restoreCheckpoint(checkpoint);

        // Run Branch B from t = 0.25s to t = 0.50s
        double tB = 0.25;
        double xB = 125.0; // 5 * 25m
        for (int tick = 5; tick < 10; tick++) {
            coordB.beginTick(dt);
            coordB.addSegmentWithDynamics(xB, 0, 0, xB + 25.0, 0, 0, tB, tB + dt,
                    0.25, 343.0, 0.1, Math.toRadians(15.0), 0.0);
            coordB.endTick();
            xB += 25.0;
            tB += dt;
        }

        // Verify 100% bit-level equality of active domes, positions, and phase state
        assertEquals(Double.doubleToRawLongBits(coordA.getResidualDistance()),
                Double.doubleToRawLongBits(coordB.getResidualDistance()), "Residual distance must match bitwise");
        assertEquals(Double.doubleToRawLongBits(coordA.getResidualPhase()),
                Double.doubleToRawLongBits(coordB.getResidualPhase()), "Residual phase must match bitwise");

        for (int slot = 0; slot < 16; slot++) {
            assertEquals(coordA.isDomeActive(slot), coordB.isDomeActive(slot), "Active state must match for slot " + slot);
            if (coordA.isDomeActive(slot)) {
                assertEquals(Double.doubleToRawLongBits(coordA.getDomePosX(slot)),
                        Double.doubleToRawLongBits(coordB.getDomePosX(slot)), "Dome X must match bitwise for slot " + slot);
                assertEquals(Float.floatToRawIntBits(coordA.getDomeMach(slot)),
                        Float.floatToRawIntBits(coordB.getDomeMach(slot)), "Dome Mach must match bitwise for slot " + slot);
                assertEquals(coordA.getDomeShockRegime(slot), coordB.getDomeShockRegime(slot), "Regime must match for slot " + slot);
            }
        }
    }

    @Test
    @DisplayName("Dynamic checkpoint validation strictly rejects missing arrays and corrupted elements")
    void testDynamicCheckpointDeepValidation() {
        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 5, 25.0);
        coord.beginTick(0.05);
        coord.addSegmentWithDynamics(0, 0, 0, 10.0, 0, 0, 0.0, 0.05, 0.25, 343.0, 0.1, Math.toRadians(15.0), 0.0);
        coord.endTick();

        var validCp = coord.createCheckpoint();

        // 1. Checkpoint constructor rejects null aerodynamic arrays in v2
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC, 2.0, 8, 1.0, 5, 25.0,
                0.05, 0.0, 0.0, 1L,
                validCp.domePosX(), validCp.domePosY(), validCp.domePosZ(),
                validCp.domeDirX(), validCp.domeDirY(), validCp.domeDirZ(),
                validCp.domeAge(), validCp.domeMaxLifetime(), validCp.domeBirthSequenceId(), validCp.domeActive(),
                null, validCp.domeBaseRadius(), validCp.domeMach(), validCp.domeShockRegime(),
                validCp.domeCurvatureKappa(), validCp.domeEccentricity(), validCp.domeIsDynamic()
        ));

        // 2. Checkpoint constructor rejects mismatched array lengths in v2
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC, 2.0, 8, 1.0, 5, 25.0,
                0.05, 0.0, 0.0, 1L,
                validCp.domePosX(), validCp.domePosY(), validCp.domePosZ(),
                validCp.domeDirX(), validCp.domeDirY(), validCp.domeDirZ(),
                validCp.domeAge(), validCp.domeMaxLifetime(), validCp.domeBirthSequenceId(), validCp.domeActive(),
                new double[4], validCp.domeBaseRadius(), validCp.domeMach(), validCp.domeShockRegime(),
                validCp.domeCurvatureKappa(), validCp.domeEccentricity(), validCp.domeIsDynamic()
        ));

        // 3. restoreCheckpoint rejects NaN coordinates in active slot
        double[] badPosX = validCp.domePosX().clone();
        for (int i = 0; i < 8; i++) {
            if (validCp.domeActive()[i]) { badPosX[i] = Double.NaN; break; }
        }
        var nanPosCp = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC, 2.0, 8, 1.0, 5, 25.0,
                0.05, 0.0, 0.0, 1L,
                badPosX, validCp.domePosY(), validCp.domePosZ(),
                validCp.domeDirX(), validCp.domeDirY(), validCp.domeDirZ(),
                validCp.domeAge(), validCp.domeMaxLifetime(), validCp.domeBirthSequenceId(), validCp.domeActive(),
                validCp.domeBirthTime(), validCp.domeBaseRadius(), validCp.domeMach(), validCp.domeShockRegime(),
                validCp.domeCurvatureKappa(), validCp.domeEccentricity(), validCp.domeIsDynamic()
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(nanPosCp));

        // 4. restoreCheckpoint rejects non-unit direction exceeding tolerance
        float[] badDirX = validCp.domeDirX().clone();
        for (int i = 0; i < 8; i++) {
            if (validCp.domeActive()[i]) { badDirX[i] = 5.0f; break; }
        }
        var badDirCp = new WakeSpawnCoordinator.Checkpoint(
                WakeSpawnCoordinator.VERSION_DYNAMIC, 2.0, 8, 1.0, 5, 25.0,
                0.05, 0.0, 0.0, 1L,
                validCp.domePosX(), validCp.domePosY(), validCp.domePosZ(),
                badDirX, validCp.domeDirY(), validCp.domeDirZ(),
                validCp.domeAge(), validCp.domeMaxLifetime(), validCp.domeBirthSequenceId(), validCp.domeActive(),
                validCp.domeBirthTime(), validCp.domeBaseRadius(), validCp.domeMach(), validCp.domeShockRegime(),
                validCp.domeCurvatureKappa(), validCp.domeEccentricity(), validCp.domeIsDynamic()
        );
        assertThrows(IllegalArgumentException.class, () -> coord.restoreCheckpoint(badDirCp));
    }

    @Test
    @DisplayName("Invalid configuration and non-finite input rejections")
    void testInvalidConfigurationEdgeCases() {
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(0.0, 8, 1.0, 5, 25.0));
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(-2.0, 8, 1.0, 5, 25.0));
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(2.0, 0, 1.0, 5, 25.0));
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(2.0, 8, -1.0, 5, 25.0));
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(2.0, 8, 1.0, 0, 25.0));
        assertThrows(IllegalArgumentException.class, () -> new WakeSpawnCoordinator(Double.POSITIVE_INFINITY, 8, 1.0, 5, 25.0));

        var coord = new WakeSpawnCoordinator(2.0, 8, 1.0, 5, 25.0);
        coord.beginTick(0.05);
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(Double.NaN, 0, 0, 2, 0, 0, 0.0, 0.05));
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, Double.POSITIVE_INFINITY, 0, 0, 0.0, 0.05));
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, 2, 0, 0, 0.0, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, 2, 0, 0, Double.NEGATIVE_INFINITY, 0.05));
        assertThrows(IllegalArgumentException.class, () -> coord.addSegment(0, 0, 0, 2, 0, 0, 0.05, 0.02)); // Inverted time
    }

    @Test
    @DisplayName("Quadric normal math, radius calculation, and flaring length domain boundary")
    void testQuadricNormalMath() {
        double Rc = 1.5;
        double epsilon = 0.5; // Ellipsoid: flaring bound L_max = Rc / (1 - eps^2) = 1.5 / 0.75 = 2.0
        double maxL = QuadricProfileMath.maxFlaringLength(Rc, epsilon);
        assertEquals(2.0, maxL, 1e-9);

        // Flaring length for paraboloid (eps=1) and hyperboloid (eps>1)
        assertEquals(Double.POSITIVE_INFINITY, QuadricProfileMath.maxFlaringLength(Rc, 1.0));
        assertEquals(Double.POSITIVE_INFINITY, QuadricProfileMath.maxFlaringLength(Rc, 1.5));

        // Radius at apex must be 0.0
        assertEquals(0.0, QuadricProfileMath.radiusAt(0.0, Rc, epsilon), 1e-9);
        assertEquals(0.0, QuadricProfileMath.radiusAt(-1.0, Rc, epsilon), 1e-9);

        // Radius at z=1.0: r^2 = 2 * 1.5 * 1.0 - (1 - 0.25) * 1.0^2 = 3.0 - 0.75 = 2.25 -> r = 1.5
        assertEquals(1.5, QuadricProfileMath.radiusAt(1.0, Rc, epsilon), 1e-9);

        // Apex normal test: x=0, y=0, z=0 -> strictly (0, 0, -1) with zero singularity
        double[] normal = new double[3];
        QuadricProfileMath.calculateNormal(0, 0, 0, Rc, epsilon, normal);
        assertEquals(0.0, normal[0], 1e-12);
        assertEquals(0.0, normal[1], 1e-12);
        assertEquals(-1.0, normal[2], 1e-12);

        // Test normal at z = 1.0, x = r, y = 0
        double r = QuadricProfileMath.radiusAt(1.0, Rc, epsilon);
        QuadricProfileMath.calculateNormal(r, 0, 1.0, Rc, epsilon, normal);

        // Normal must have positive x (pointing radially outwards)
        assertTrue(normal[0] > 0.0);
        assertEquals(0.0, normal[1], 1e-12);
        // Unit length check
        double len = Math.sqrt(normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]);
        assertEquals(1.0, len, 1e-6);
    }

    @Test
    @DisplayName("Zero-allocation in hot path: steady-state execution allocates zero heap memory")
    void testZeroAllocationInHotPath() {
        var coord = new WakeSpawnCoordinator(1.8, 16, 0.5, 4, 50.0);

        // Warm up coordinator buffers and JIT in steady state
        for (int i = 0; i < 20_000; i++) {
            double startX = i * 2.0;
            double endX = startX + 2.0;
            coord.beginTick(0.05);
            coord.addSegment(startX, 0, 0, endX, 0, 0, i * 0.05, (i + 1) * 0.05);
            coord.endTick();
        }

        ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        if (!(mxBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();

        // Run 1,000 active ticks
        for (int i = 20_000; i < 21_000; i++) {
            double startX = i * 2.0;
            double endX = startX + 2.0;
            coord.beginTick(0.05);
            coord.addSegment(startX, 0, 0, endX, 0, 0, i * 0.05, (i + 1) * 0.05);
            coord.endTick();
        }

        long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(beforeBytes >= 0L, "Allocation counter returned no reading");
        long allocated = afterBytes - beforeBytes;

        // In steady state, hot loop must execute with zero heap allocations
        assertEquals(0L, allocated, "Hot path tick/segment execution must allocate 0 bytes, but allocated: " + allocated);
    }
}
