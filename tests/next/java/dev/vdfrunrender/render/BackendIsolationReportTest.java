package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the C2 isolation-report acceptance logic. The validator is shared by the real client mode
 * and these tests; it is a report/evidence checker only and proves nothing about GL or event
 * delivery by itself.
 *
 * <p>Render-phase and terminal acceptance are deliberately separate: a pre-shutdown report can
 * pass {@code validateRendering} while {@code validateTerminal} still rejects it for a missing
 * event, and a failed render can never be overwritten by a valid shutdown observation.</p>
 */
class BackendIsolationReportTest {
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    private static Map<String, Object> run(String id, int pixels, long vertices, String pngHash,
                                           double inputPx, long budget) {
        var map = new LinkedHashMap<String, Object>();
        map.put("id", id);
        map.put("visiblePixels", pixels);
        map.put("submittedVertices", vertices);
        map.put("profilerVertexCount", vertices);
        map.put("qualityReservedVertices", vertices);
        map.put("qualityMaxVertices", budget);
        map.put("qualityMaxTransparent", budget);
        map.put("qualityDroppedCommands", 0);
        map.put("qualityDroppedParticles", 0);
        map.put("visibilityDrawn", 1);
        map.put("visibilityTotal", 1);
        map.put("visibilityDistance", 0);
        map.put("visibilityEmpty", 0);
        map.put("visibilityFrustum", 0);
        map.put("visibilityPending", 0);
        map.put("activeVertices", 96);
        map.put("profilerEnabled", true);
        map.put("visibilityEnabled", true);
        map.put("qualityEnabled", true);
        map.put("inputPx", inputPx);
        map.put("pngSha256", pngHash);
        return map;
    }

    private static Map<String, Object> witness(long total, long reserved, long budget, long dropped) {
        var map = new LinkedHashMap<String, Object>();
        map.put("visibilityTotal", total);
        map.put("visibilityDrawn", 1);
        map.put("visibilityDistance", 0);
        map.put("visibilityFrustum", 0);
        map.put("visibilityEmpty", 0);
        map.put("visibilityPending", 0);
        map.put("qualityMaxVertices", budget);
        map.put("qualityReservedVertices", reserved);
        map.put("qualityDroppedCommands", dropped);
        return map;
    }

    private static Map<String, Object> evidence() {
        var map = new LinkedHashMap<String, Object>();
        map.put("runId", "isolation-test-run");
        map.put("a1", run("A1", 500, 1200, HASH_A, -0.75, 8192));
        var b1 = run("B1", 460, 1200, HASH_B, 0.75, 4096);
        b1.put("visibilityTotal", 2);
        b1.put("visibilityDistance", 1);
        map.put("b1", b1);
        map.put("a2", run("A2", 500, 1200, HASH_A, -0.75, 8192));
        map.put("a3", run("A3", 500, 1200, HASH_A, -0.75, 8192));
        map.put("expectedABudgetVertices", 8192L);
        map.put("expectedBBudgetVertices", 4096L);
        map.put("aAfterBWitness", witness(1, 1200, 8192, 0));
        map.put("globalCacheClosedBeforeStop", false);
        map.put("bClosedBeforeA3", true);
        map.put("aBackendStillUsableAfterBClose", true);
        map.put("glErrorAfterTeardown", 0);
        map.put("drawBindingRestored", true);
        map.put("readBindingRestored", true);
        map.put("viewportRestored", true);
        map.put("renderOraclePassed", true);
        return map;
    }

    private static Map<String, Object> fullyTerminal(Map<String, Object> map) {
        map.put("shutdownEventSeenCount", 1);
        map.put("globalCacheClosed", true);
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> capture(Map<String, Object> map, String key) {
        return (Map<String, Object>) map.get(key);
    }

    @Test void preShutdownReportCanPassRenderValidationButNotTerminal() {
        var map = evidence();
        var renderFailures = DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map);
        assertTrue(renderFailures.isEmpty(),
                "render-phase evidence alone must be acceptable before shutdown; got: " + renderFailures);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty(),
                "terminal validation must still reject a report with no observed shutdown event");
    }

    @Test void fullyPassingEvidenceIsAcceptedByBothValidators() {
        var map = fullyTerminal(evidence());
        assertTrue(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
        assertTrue(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty(),
                "expected terminal acceptance, got: "
                        + DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map));
    }

    @Test void failedRenderCannotBeOverwrittenByAValidShutdown() {
        var map = fullyTerminal(evidence());
        map.put("renderOraclePassed", false);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty(),
                "a real render failure must survive a good shutdown observation");
    }

    @Test void missingTerminalEventIsRejected() {
        var map = fullyTerminal(evidence());
        map.put("shutdownEventSeenCount", 0);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty());
    }

    @Test void globalCacheNotClosedIsRejected() {
        var map = fullyTerminal(evidence());
        map.put("globalCacheClosed", false);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty());
    }

    @Test void cacheClosedBeforeStopIsRejectedByRenderValidation() {
        var map = evidence();
        map.put("globalCacheClosedBeforeStop", true);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "the probe must observe the cache as open before requesting stop");
    }

    @Test void zeroPixelCaptureIsRejected() {
        var map = evidence();
        capture(map, "b1").put("visiblePixels", 0);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
    }

    @Test void zeroVertexCaptureIsRejected() {
        var map = evidence();
        capture(map, "a2").put("submittedVertices", 0L);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
    }

    @Test void reservedActualParityIsRequiredPerCapture() {
        var map = evidence();
        capture(map, "a2").put("qualityReservedVertices", 1024L);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "reserved vertices must equal the actually submitted vertices");
    }

    @Test void wrongPerCaptureBudgetIsRejected() {
        var map = evidence();
        capture(map, "b1").put("qualityMaxVertices", 8192L);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "B must report its own 4096 budget, not A's");
        var other = evidence();
        capture(other, "a3").put("qualityMaxVertices", 4096L);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(other).isEmpty(),
                "A must report 8192 on every capture");
    }

    @Test void expectedBudgetsMustBeTheExactConfiguredValues() {
        var wrongA = evidence();
        wrongA.put("expectedABudgetVertices", 16384L);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(wrongA).isEmpty(),
                "A's expected budget must be recorded as exactly 8192");
        var missingB = evidence();
        missingB.remove("expectedBBudgetVertices");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(missingB).isEmpty());
    }

    @Test void backendBContaminatingBackendAStateIsRejected() {
        var map = evidence();
        map.put("aAfterBWitness", witness(2, 1200, 8192, 0));
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "A's post-B witness showing 2 total rows means B wrote into A's counters");
        var budget = evidence();
        budget.put("aAfterBWitness", witness(1, 1200, 4096, 0));
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(budget).isEmpty(),
                "A's witness must keep A's own budget");
        var missing = evidence();
        missing.remove("aAfterBWitness");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(missing).isEmpty());
    }

    @Test void bMustObserveItsOwnExtraCulledEffect() {
        var map = evidence();
        capture(map, "b1").put("visibilityTotal", 1);
        capture(map, "b1").put("visibilityDistance", 0);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "B's 2-effect input list must show up as its own total=2/distance=1");
    }

    @Test void missingPreStopCacheFlagIsRejectedNotTreatedAsOpen() {
        var map = evidence();
        map.remove("globalCacheClosedBeforeStop");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "an unrecorded pre-stop cache state must fail, not default to open");
    }

    @Test void cleanupFailureIsRejectedAtTerminal() {
        var map = fullyTerminal(evidence());
        map.put("managerStopFailure", "boom");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateTerminal(map).isEmpty(),
                "a failed stopAll cleanup must not yield a terminal pass");
    }

    @Test void aHashDriftIsRejected() {
        var map = evidence();
        capture(map, "a2").put("pngSha256", "c".repeat(64));
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
    }

    @Test void identicalABImagesAreRejected() {
        var map = evidence();
        capture(map, "b1").put("pngSha256", HASH_A);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "A and B must render visibly different images or the isolation fixture is meaningless");
    }

    @Test void identicalDeclaredInputIsRejected() {
        var map = evidence();
        capture(map, "b1").put("inputPx", -0.75);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
    }

    @Test void sameVertexCountsWithDifferentImagesAndBudgetsAreAccepted() {
        var map = evidence();
        assertEquals(((Number) capture(map, "a1").get("submittedVertices")).longValue(),
                ((Number) capture(map, "b1").get("submittedVertices")).longValue(),
                "fixture precondition: px translation must not change topology");
        assertTrue(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "equal geometry counts are expected; only images/budgets/params prove isolation");
    }

    @Test void missingOrMalformedHashIsRejectedInsteadOfNullEqualsNull() {
        var map = evidence();
        capture(map, "a1").remove("pngSha256");
        capture(map, "a2").remove("pngSha256");
        capture(map, "a3").remove("pngSha256");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(),
                "three absent hashes must not compare equal and pass");
        var malformed = evidence();
        capture(malformed, "b1").put("pngSha256", "not-a-hash");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(malformed).isEmpty());
    }

    @Test void glRestoreFailureIsRejected() {
        for (String field : List.of("drawBindingRestored", "readBindingRestored", "viewportRestored")) {
            var map = evidence();
            map.put(field, false);
            assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty(), field);
        }
        var glError = evidence();
        glError.put("glErrorAfterTeardown", 1282);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(glError).isEmpty());
    }

    @Test void droppedCommandsOrDisabledSubsystemsAreRejected() {
        var map = evidence();
        capture(map, "a1").put("qualityDroppedCommands", 3);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
        var disabled = evidence();
        capture(disabled, "b1").put("visibilityEnabled", false);
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(disabled).isEmpty());
    }

    @Test void missingCaptureEvidenceIsRejected() {
        var map = evidence();
        map.remove("a3");
        assertFalse(DynamicMeshRenderProbe.BackendIsolationEvidence.validateRendering(map).isEmpty());
    }
}
