package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the K4 backend-allocation report contract. The helper is a static nested class of
 * {@link DynamicMeshRenderProbe} so this test loads without initializing the outer probe's
 * GL/client statics. Tests use short sample arrays; the real probe uses 1000-frame arrays.
 */
class BackendAllocationReportTest {
    private static final int FRAMES = 3;

    private static DynamicMeshRenderProbe.BackendAllocationReport measured(
            boolean nonEmpty, long submittedVertices, long[] samples) {
        return DynamicMeshRenderProbe.BackendAllocationReport.measured(
                "test/scene", nonEmpty, submittedVertices, samples, FRAMES, FRAMES, FRAMES);
    }

    @Test void exactZeroRequiresAnAvailableCounterAndAllSamples() {
        var report = measured(true, 1512L, new long[]{0L, 0L, 0L});
        assertEquals("ZERO", report.status());
        assertTrue(report.counterAvailable());
        assertTrue(report.k4Zero());
        assertEquals(0L, report.totalBytes());
        assertEquals(0.0, report.bytesPerCall(), 1e-9);
    }

    @Test void missingOrMismatchedSamplesAreRejected() {
        assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> DynamicMeshRenderProbe.BackendAllocationReport.measured(
                        "test/scene", true, 10L, null, FRAMES, 0, FRAMES),
                "null samples must not look like zero");
        assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> DynamicMeshRenderProbe.BackendAllocationReport.measured(
                        "test/scene", true, 10L, new long[0], FRAMES, 0, FRAMES),
                "empty samples must not look like zero");
        assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> DynamicMeshRenderProbe.BackendAllocationReport.measured(
                        "test/scene", true, 10L, new long[]{0L, 0L}, FRAMES, 0, FRAMES),
                "short sample window must be rejected");
    }

    @Test void negativeSamplesAreRejectedInsteadOfBeingClampedOrAveragedAway() {
        var invalid = assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> measured(true, 10L, new long[]{0L, -1L, 0L}));
        assertTrue(invalid.getMessage().toLowerCase().contains("negative"), invalid.getMessage());
    }

    @Test void unavailableCounterIsNotReportedAsMeasuredZero() {
        var report = DynamicMeshRenderProbe.BackendAllocationReport.unavailable(
                "aero", true, 0L, "definition not admitted");
        assertEquals("UNAVAILABLE", report.status());
        assertFalse(report.counterAvailable());
        assertFalse(report.k4Zero(), "unavailable must not close the exact-zero gate");
        var map = report.toMap(true);
        assertEquals("UNAVAILABLE", map.get("status"));
        assertFalse(map.containsKey("totalBytes"), "unavailable must not serialize a zero total");
        assertFalse(map.containsKey("bytesPerCall"));
        assertEquals("definition not admitted", map.get("reason"));
    }

    @Test void nonEmptySceneSubmittingNoVerticesIsRejected() {
        var invalid = assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> measured(true, 0L, new long[]{0L, 0L, 0L}));
        assertTrue(invalid.getMessage().contains("vertices"), invalid.getMessage());
        assertDoesNotThrow(() -> measured(false, 0L, new long[]{0L, 0L, 0L}),
                "the empty control legitimately submits nothing");
    }

    @Test void failedOrIncompleteFramesInvalidateTheRun() {
        assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> DynamicMeshRenderProbe.BackendAllocationReport.measured(
                        "test/scene", false, 10L, true, new long[]{0L, 0L, 0L}, FRAMES,
                        10L, 10L, FRAMES),
                "failed profiler frames invalidate a run");
        assertThrows(DynamicMeshRenderProbe.BackendAllocationReport.Invalid.class,
                () -> DynamicMeshRenderProbe.BackendAllocationReport.measured(
                        "test/scene", false, 10L, new long[]{0L, 0L, 0L}, FRAMES, 2, FRAMES),
                "missing frameSequence increments invalidate a run");
    }

    @Test void nonzeroIsClassifiedAndRawSamplesSurvive() {
        long[] samples = {10L, 20L, 30L};
        var report = measured(true, 1200L, samples);
        assertEquals("NONZERO", report.status());
        assertTrue(report.counterAvailable());
        assertFalse(report.k4Zero());
        assertEquals(60L, report.totalBytes());
        assertEquals(30L, report.maxBytes());
        assertEquals(10L, report.minBytes());
        assertEquals(20.0, report.bytesPerCall(), 1e-9);

        var map = report.toMap(true);
        assertEquals("NONZERO", map.get("status"));
        assertEquals(60L, ((Number) map.get("totalBytes")).longValue());
        assertEquals(20.0, ((Number) map.get("bytesPerCall")).doubleValue(), 1e-9);
        var retained = (long[]) map.get("samplesBytes");
        assertArrayEquals(samples, retained,
                "raw per-call deltas must not be discarded when the result is nonzero");
        assertNotSame(samples, retained,
                "the report must retain its own copy; callers reuse measurement arrays");
    }

    @Test void zeroReportSerializesCountsAndSamples() {
        var map = measured(true, 1200L, new long[]{0L, 0L, 0L}).toMap(true);
        assertEquals("ZERO", map.get("status"));
        assertEquals(1200L, map.get("submittedVertices"));
        assertEquals(3, map.get("sampleCount"));
        assertEquals(0L, map.get("totalBytes"));
        assertTrue(map.containsKey("samplesBytes"));
    }

    @Test void unavailableRawCounterPairIsNeverZero() {
        assertThrows(DynamicMeshRenderProbe.ThreadAllocationUnavailable.class,
                () -> DynamicMeshRenderProbe.checkedDelta(-1L, -1L),
                "-1 - -1 must not be accepted as a zero-byte measurement");
        assertThrows(DynamicMeshRenderProbe.ThreadAllocationUnavailable.class,
                () -> DynamicMeshRenderProbe.checkedDelta(-1L, 0L));
        assertThrows(DynamicMeshRenderProbe.ThreadAllocationUnavailable.class,
                () -> DynamicMeshRenderProbe.checkedDelta(0L, -1L));
    }

    @Test void decreasingRawCounterPairIsRejected() {
        assertThrows(DynamicMeshRenderProbe.ThreadAllocationUnavailable.class,
                () -> DynamicMeshRenderProbe.checkedDelta(4096L, 1024L),
                "a decreasing counter reading is unavailable, not negative allocation");
    }

    @Test void validRawCounterPairYieldsItsExactDelta() {
        assertEquals(0L, DynamicMeshRenderProbe.checkedDelta(100L, 100L));
        assertEquals(64L, DynamicMeshRenderProbe.checkedDelta(100L, 164L));
    }

    @Test void invalidRunKeepsItsNonzeroRawPrefixAndIsNeverZero() {
        long[] measured = {7L, 11L, 13L};
        var report = DynamicMeshRenderProbe.BackendAllocationReport.invalidRun(
                "test/scene", measured, 3, "Scene test/scene is non-empty but submitted 0 vertices");
        assertEquals("INVALID", report.status());
        assertFalse(report.k4Zero(), "an invalid health run must never be classified as zero allocation");
        assertEquals(31L, report.totalBytes());
        assertEquals(13L, report.maxBytes());
        assertEquals(7L, report.minBytes());

        var map = report.toMap(true);
        assertEquals("INVALID", map.get("status"));
        assertEquals(3, map.get("sampleCount"));
        assertEquals(31L, map.get("totalBytes"));
        assertTrue(((String) map.get("reason")).contains("vertices"));
        var retained = (long[]) map.get("samplesBytes");
        assertArrayEquals(measured, retained, "the recorded raw prefix must be preserved");
        assertNotSame(measured, retained, "invalid runs must not expose the live measurement array");
    }

    @Test void partialInvalidRunKeepsOnlyTheRecordedPrefix() {
        long[] buffer = {5L, 9L, 0L, 0L};
        var report = DynamicMeshRenderProbe.BackendAllocationReport.invalidRun(
                "test/scene", buffer, 2, "counter read failed mid-window");
        var map = report.toMap(true);
        assertEquals("INVALID", map.get("status"));
        assertEquals(2, map.get("sampleCount"));
        assertEquals(14L, map.get("totalBytes"));
        assertArrayEquals(new long[]{5L, 9L}, (long[]) map.get("samplesBytes"));
    }

    @Test void allFourZeroScenesCloseAsZero() {
        assertEquals("ZERO", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("ZERO", "ZERO", "ZERO", "ZERO"), true, 4));
    }

    @Test void measuredNonzeroScenesClassifyAsNonzeroButNotClosed() {
        assertEquals("NONZERO", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("NONZERO", "NONZERO", "NONZERO", "NONZERO"), true, 4));
        assertEquals("NONZERO", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("ZERO", "NONZERO", "ZERO", "ZERO"), true, 4));
    }

    @Test void invalidSceneMixedWithMeasuredNonzeroIsIncompleteNotNonzero() {
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("NONZERO", "INVALID", "NONZERO", "NONZERO"), true, 4));
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("NONZERO", "NONZERO", "NONZERO", "UNAVAILABLE"), true, 4));
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("NONZERO", "NONZERO", "NONZERO", "INCOMPLETE"), true, 4));
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.Arrays.asList("NONZERO", null, "NONZERO", "NONZERO"), true, 4));
    }

    @Test void missingOrEmptySceneListAndUnavailableCounterAreIncomplete() {
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(java.util.List.of(), true, 4));
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(null, true, 4));
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("ZERO", "ZERO", "ZERO"), true, 4), "missing required scene is not a pass");
        assertEquals("INCOMPLETE", DynamicMeshRenderProbe.aggregateStatus(
                java.util.List.of("ZERO", "ZERO", "ZERO", "ZERO"), false, 4),
                "unavailable counter keeps K4 incomplete even with zero-looking samples");
    }
}
