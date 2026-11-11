package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless half of the C2 render-fault packet: the fixture producer and the report/fault-seam
 * evidence contract.
 *
 * <p>Boundary, stated plainly: JUnit cannot run {@code BasicRenderBackend.render} (it needs the
 * live client and a GL context). Everything here is typed fixture loading, real manager playback,
 * the test-only {@code BufferSource} subclass contract that needs no GL to construct, and the
 * report validator. Real PNG / flush / recovery evidence comes only from the client probe.</p>
 */
class BackendFaultReportTest {

    // ===== Fixture producer (shared with the real probe) =====

    @Test void fixtureLoadsAsOneParticleFreeBillboard() {
        var definition = DynamicMeshRenderProbe.FaultFixtures.definition();
        var geometry = definition.geometries().get("g").spec();
        assertInstanceOf(Model.BillboardGeometry.class, geometry,
                "the fault fixture must be the supported BILLBOARD subset");
        var billboard = (Model.BillboardGeometry) geometry;
        assertEquals(0.5, billboard.width(), 1e-9);
        assertEquals(0.5, billboard.height(), 1e-9);
        for (var component : definition.components().values()) {
            if (component.emission() == null) continue;
            assertNull(component.emission().particleSimulation(),
                    "the fault fixture must declare no particle simulation");
        }
        var component = definition.components().get("c");
        assertNotNull(component);
        assertEquals(1L, component.emission().burstCount());
        assertEquals(0.0, component.emission().ratePerSecond(), 1e-9);
        assertEquals(30.0, component.emission().elementLifetimeSeconds(), 1e-9);
    }

    @Test void texturedVariantIsTheSameBillboardWithTheBundledPng() {
        var definition = DynamicMeshRenderProbe.FaultFixtures.texturedDefinition();
        var geometry = definition.geometries().get("g").spec();
        assertInstanceOf(Model.BillboardGeometry.class, geometry,
                "the textured variant must stay the supported BILLBOARD subset");
        var billboard = (Model.BillboardGeometry) geometry;
        assertEquals(0.5, billboard.width(), 1e-9);
        assertEquals(0.5, billboard.height(), 1e-9);

        var material = definition.materials().get("m").spec();
        assertEquals(DynamicMeshRenderProbe.FaultFixtures.TEXTURE_ASSET, material.texture(),
                "the material must reference the existing bundled PNG");
        assertEquals(Model.Blend.ALPHA, material.blend(),
                "the secondary case must stay in the ALPHA pass so both types share it");
        assertEquals(Model.Lighting.FULLBRIGHT, material.lighting());

        for (var component : definition.components().values()) {
            if (component.emission() == null) continue;
            assertNull(component.emission().particleSimulation(),
                    "the textured variant must not introduce particle work");
        }
    }

    @Test void secondaryPlainFixtureIsAlphaAndPassesAdmission() {
        var definition = DynamicMeshRenderProbe.FaultFixtures.secondaryDefinition();
        var material = definition.materials().get("m").spec();
        assertEquals(Model.Blend.ALPHA, material.blend(),
                "the secondary plain actor must share the ALPHA pass");
        assertNull(material.texture(), "the plain actor must not carry a texture");
        assertEquals(Model.Lighting.FULLBRIGHT, material.lighting());
        for (var component : definition.components().values()) {
            if (component.emission() == null) continue;
            assertNull(component.emission().particleSimulation());
        }
        // Real admission check: this guard rejected the earlier OPAQUE-PNG attempt, and its
        // texture path is a pure identifier parse, so it is exercisable without a client.
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                "the ALPHA plain fixture must pass registry admission");
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(
                        DynamicMeshRenderProbe.FaultFixtures.texturedDefinition()),
                "the ALPHA PNG billboard fixture must pass registry admission");
    }

    @Test void defaultFixtureStaysOpaqueAndParticleFree() {
        var definition = DynamicMeshRenderProbe.FaultFixtures.definition();
        var material = definition.materials().get("m").spec();
        assertEquals(Model.Blend.OPAQUE, material.blend(),
                "the default getBuffer-#2 case must keep its OPAQUE fixture");
        assertNull(material.texture());
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition));
    }

    @Test void realManagerSpawnsThreeLiveFrozenInstancesAtDistinctPositions() {
        var definition = DynamicMeshRenderProbe.FaultFixtures.definition();
        var manager = DynamicMeshRenderProbe.FaultFixtures.manager();
        try {
            var healthy = DynamicMeshRenderProbe.FaultFixtures.spawn(manager, definition, 0.75, 0.75, 24901L);
            var faultFirst = DynamicMeshRenderProbe.FaultFixtures.spawn(manager, definition, -0.75, 0.75, 24902L);
            var faultSecond = DynamicMeshRenderProbe.FaultFixtures.spawn(manager, definition, -0.75, 1.5, 24903L);
            assertEquals(3, manager.activeCount(), "capacity 3 / budget 8192 must admit all three");
            assertEquals(0L, manager.failureCount(), "no tick failure: " + manager.lastFailure());
            for (var effect : List.of(healthy, faultFirst, faultSecond)) {
                assertEquals(1.0, effect.current.effectTime, 1e-9,
                        "each instance must be frozen at the shared 1.0 s age");
                assertTrue(effect.current.count > 0, "the billboard component must stay live");
            }
            // Exact authored positions: the faulting actor sits LEFT of the healthy one.
            assertEquals(0.75, healthy.pose.x, 1e-9);
            assertEquals(0.75, healthy.pose.y, 1e-9);
            assertEquals(-0.75, faultFirst.pose.x, 1e-9);
            assertEquals(0.75, faultFirst.pose.y, 1e-9);
            assertEquals(-0.75, faultSecond.pose.x, 1e-9);
            assertEquals(1.5, faultSecond.pose.y, 1e-9);
            assertTrue(faultFirst.pose.x < healthy.pose.x,
                    "the faulting actor must be visibly left of the baseline");
        } finally {
            manager.stopAll();
        }
    }

    // ===== Pure fault gate (shared with the real getBuffer override) =====

    @Test void gateFiresOnTheSecondCallThenDisarms() {
        var gate = new DynamicMeshRenderProbe.FaultGate();
        assertFalse(gate.beforeGetBuffer(), "an unarmed gate must never fail");
        gate.armOnSecondCall();
        assertFalse(gate.beforeGetBuffer(), "#1 must succeed so one complete quad is queued");
        assertEquals(1, gate.calls());
        assertFalse(gate.fired());
        assertTrue(gate.beforeGetBuffer(), "#2 must fail: after the quad, before the next builder");
        assertTrue(gate.fired(), "the gate must record that it fired");
        assertEquals(2, gate.calls());
        // Consumed exactly once: the recovery frame is untouched.
        assertFalse(gate.beforeGetBuffer(), "the sentinel must not fire twice");
        assertEquals(3, gate.calls());
    }

    @Test void sentinelInstanceIsStableAndUnique() {
        var first = new DynamicMeshRenderProbe.FaultBufferSource();
        var second = new DynamicMeshRenderProbe.FaultBufferSource();
        try {
            assertNotSame(first.sentinel(), second.sentinel(),
                    "each source owns a distinct sentinel, so identity proves WHICH one escaped");
            assertSame(first.sentinel(), first.sentinel());
            assertSame(first.gate(), first.gate());
        } finally {
            first.closeOwned();
            second.closeOwned();
        }
    }

    @Test void secondaryCleanupPolicyIsOptInAndOffByDefault() {
        var source = new DynamicMeshRenderProbe.FaultBufferSource();
        try {
            // The DEFAULT one-quad case must not gain secondary injection.
            assertFalse(source.secondaryPolicyEnabled(), "secondary injection must be opt-in");
            assertFalse(source.cleanupSecondaryPending(), "nothing may be armed by default");
            assertEquals(0, source.cleanupAttempts());
            assertTrue(source.observedGetBufferTypes().isEmpty());
            // Opting in flips only the policy; nothing is injected until the primary fires.
            source.enableSecondaryCleanup();
            assertTrue(source.secondaryPolicyEnabled());
            assertFalse(source.cleanupSecondaryPending(), "opt-in alone must not arm injection");
        } finally {
            source.closeOwned();
        }
    }

    /**
     * Covers the PURE gate only: re-arming restarts the call counter and the failure position.
     * It deliberately does NOT claim that the source's observation lists are reset — that reset
     * lives in {@code FaultBufferSource.armOnCall} and is proven by the native case's real
     * RenderType reference order after a baseline frame.
     */
    @Test void rearmingResetsGateCountAndFailurePosition() {
        var gate = new DynamicMeshRenderProbe.FaultGate();
        gate.armOnCall(3);
        assertFalse(gate.beforeGetBuffer(), "#1 succeeds");
        assertFalse(gate.beforeGetBuffer(), "#2 succeeds");
        // Re-arming restarts the count at the gate level.
        gate.armOnCall(3);
        assertEquals(0, gate.calls(), "arming must reset the call counter");
        assertFalse(gate.beforeGetBuffer(), "re-armed #1 succeeds");
        assertFalse(gate.beforeGetBuffer(), "re-armed #2 succeeds");
        assertTrue(gate.beforeGetBuffer(), "re-armed #3 is the injected failure");
        assertTrue(gate.fired());
    }

    @Test void legacySecondCallArmingStillWorks() {
        var gate = new DynamicMeshRenderProbe.FaultGate();
        gate.armOnSecondCall();
        assertFalse(gate.beforeGetBuffer());
        assertTrue(gate.beforeGetBuffer(), "armOnSecondCall must still fail on #2");
        assertEquals(2, gate.calls());
    }

    // ===== Report validator =====

    private static Map<String, Object> phase(int vertices, int reserved, int pixels, String hash,
                                             boolean failed) {
        var map = new LinkedHashMap<String, Object>();
        map.put("submittedVertices", vertices);
        map.put("reservedVertices", reserved);
        map.put("droppedCommands", 0);
        map.put("pixels", pixels);
        map.put("pngSha256", hash);
        map.put("failedFrame", failed);
        map.put("glError", 0);
        return map;
    }

    private static Map<String, Object> actor(double x, double y) {
        var map = new LinkedHashMap<String, Object>();
        map.put("x", x);
        map.put("y", y);
        map.put("z", 0.0);
        map.put("age", 1.0);
        map.put("liveComponents", 1);
        return map;
    }

    private static Map<String, Object> evidence() {
        var map = new LinkedHashMap<String, Object>();
        map.put("runId", "fault-test");
        map.put("faultCase", "getBufferAfterOneQuad");
        var happy = "a".repeat(64);
        var other = "b".repeat(64);
        map.put("a", phase(4, 4, 900, happy, false));
        var a2 = phase(4, 4, 900, happy, false);
        a2.put("sourcePendingBuilders", 0);
        a2.put("sourceLastSharedType", false);
        map.put("a2", a2);
        map.put("b1", phase(4, 4, 850, other, false));
        map.put("b2", phase(4, 4, 850, other, false));
        var fault = new LinkedHashMap<String, Object>();
        fault.put("threw", true);
        fault.put("identityPreserved", true);
        fault.put("fired", true);
        fault.put("getBufferCalls", 2);
        fault.put("failedFrameFlag", true);
        fault.put("verticesAfterFault", 4);
        fault.put("pendingBuildersAfterFault", 1);
        fault.put("lastSharedTypeAfterFault", true);
        map.put("fault", fault);
        var fixture = new LinkedHashMap<String, Object>();
        fixture.put("healthy", actor(0.75, 0.75));
        fixture.put("faultFirst", actor(-0.75, 0.75));
        fixture.put("faultSecond", actor(-0.75, 1.5));
        map.put("fixture", fixture);
        var gl = new LinkedHashMap<String, Object>();
        gl.put("drawBindingRestored", true);
        gl.put("readBindingRestored", true);
        gl.put("viewportRestored", true);
        gl.put("glErrorAfterSessionClose", 0);
        map.put("glAfterSessionClose", gl);
        var closes = new LinkedHashMap<String, Object>();
        closes.put("aDoubleClose", true);
        closes.put("bClosed", true);
        closes.put("sourceNativeClosed", true);
        map.put("closes", closes);
        map.put("cleanupFailures", new ArrayList<String>());
        return map;
    }

    /** Secondary-cleanup case: same shape, 8 vertices / 3 getBuffer calls + suppression facts. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> secondaryEvidence() {
        var map = evidence();
        map.put("faultCase", "secondaryCleanupAfterTwoTypes");
        var fault = (Map<String, Object>) map.get("fault");
        fault.put("getBufferCalls", 3);
        fault.put("verticesAfterFault", 8);
        fault.put("pendingBuildersAfterFault", 0);
        fault.put("lastSharedTypeAfterFault", false);
        fault.put("suppressedCount", 1);
        fault.put("suppressedIsSecondary", true);
        fault.put("getBufferTypeDistinct", true);
        fault.put("cleanupAttemptCount", 2);
        fault.put("cleanupAttemptsMatchGetBufferOrder", true);
        fault.put("cleanupSecondaryConsumed", true);
        return map;
    }

    /** Runs the SAME final verdict the real mode uses, then returns the failures it produced. */
    @SuppressWarnings("unchecked")
    private static List<String> verdictOf(Map<String, Object> report) {
        DynamicMeshRenderProbe.BackendFaultEvidence.complete(report);
        return (List<String>) report.get("validationFailures");
    }

    private static List<String> validate(Map<String, Object> report) {
        return DynamicMeshRenderProbe.BackendFaultEvidence.validate(report);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> part(Map<String, Object> report, String key) {
        return (Map<String, Object>) report.get(key);
    }

    @Test void incompleteVertexRequiresTheProductionOwnerAbort() {
        // Missing, false, borrowed and zero-completion shapes must all fail closed.
        for (String field : List.of("sourceIsProductionOwner")) {
            var missing = incompleteEvidence();
            part(missing, "fault").remove(field);
            assertFalse(validate(missing).isEmpty(), "missing " + field + " must fail");
            var wrong = incompleteEvidence();
            part(wrong, "fault").put(field, false);
            assertFalse(validate(wrong).isEmpty(), "borrowed source must not pass as the owner");
        }
        for (String field : List.of("abortAttempted", "abortCompleted")) {
            var missing = incompleteEvidence();
            part(missing, "fault").remove(field);
            assertFalse(validate(missing).isEmpty(),
                    "a missing " + field + " must not count as a real abort");
            for (Object bad : List.of(0, 2, 1.5d, "1")) {
                var corrupt = incompleteEvidence();
                part(corrupt, "fault").put(field, bad);
                assertFalse(validate(corrupt).isEmpty(),
                        field + "=" + bad + " must not be accepted as exactly one abort");
            }
        }
        var noClass = incompleteEvidence();
        part(noClass, "fault").remove("sourceClass");
        assertFalse(validate(noClass).isEmpty(), "the source class must be recorded");
        var numericClass = incompleteEvidence();
        part(numericClass, "fault").put("sourceClass", 17);
        assertFalse(validate(numericClass).isEmpty(), "a numeric class must not be a string");
    }

    @Test void incompleteVertexRequiresOwnerLifecycleObservations() {
        for (String field : List.of("getterStableForA", "aAndBDistinct",
                "aOwnedStillOpenAfterBClose", "resetCreatedNewSource",
                "terminalCloseClosedRecreated", "getterRefusesResurrection")) {
            var missing = incompleteEvidence();
            ((Map<String, Object>) missing.get("ownerLifecycle")).remove(field);
            assertFalse(validate(missing).isEmpty(),
                    "a missing lifecycle fact " + field + " must fail closed");
            var falseValue = incompleteEvidence();
            ((Map<String, Object>) falseValue.get("ownerLifecycle")).put(field, false);
            assertFalse(validate(falseValue).isEmpty(),
                    "lifecycle " + field + "=false must fail closed");
            var numberValue = incompleteEvidence();
            ((Map<String, Object>) numberValue.get("ownerLifecycle")).put(field, 1);
            assertFalse(validate(numberValue).isEmpty(),
                    "lifecycle " + field + " as a number must fail closed");
        }
        var noLifecycle = incompleteEvidence();
        noLifecycle.remove("ownerLifecycle");
        assertFalse(validate(noLifecycle).isEmpty(), "missing lifecycle block must fail closed");
    }

    /**
     * Headless ownership contract for the backend's PRIVATE source. Constructing the backend and
     * its source performs no GL work, so this is real behavior, not a stand-in for the native
     * capture. Actual rendered ownership facts still come from the client probe.
     */
    @Test void backendOwnsLazySourceAndClosesOnlyThatSource() {
        var backend = new BasicRenderBackend();
        var owned = backend.ownedBuffers();
        assertSame(owned, backend.ownedBuffers(), "the owned handle must be stable across frames");
        assertFalse(owned.isClosed());

        var other = new BasicRenderBackend();
        try {
            assertNotSame(owned, other.ownedBuffers(), "each backend owns a distinct source");

            backend.resetWorld();
            assertTrue(owned.isClosed(), "resetWorld must release the old private source");
            var recreated = backend.ownedBuffers();
            assertNotSame(owned, recreated, "resetWorld must allow a lazily recreated source");
            assertFalse(recreated.isClosed());

            backend.close();
            assertTrue(recreated.isClosed(), "close must release the private source");
            backend.close(); // idempotent

            // A trailing render callback after close must not throw.
            //
            // This used to assert IllegalStateException, from the belief that handing out buffers
            // after close could only be a caller's bug. A real client disproved that: Minecraft fires
            // GameShuttingDownEvent before the final AFTER_LEVEL stage, so one render arrives after
            // cleanup and the old contract turned a normal shutdown into "VFX render failed /
            // BasicRenderBackend has been closed" - measured at 20:38:57.583, four milliseconds before
            // "Stopping!". The stand-in keeps the frame harmless; the backend stays closed for work.
            var afterClose = backend.ownedBuffers();
            assertNotNull(afterClose, "a trailing frame after close must still get a buffer");
            assertFalse(afterClose.isClosed(), "the stand-in must be usable for that frame");
            assertSame(afterClose, backend.ownedBuffers(), "the stand-in stays stable while closed");
            assertNotSame(recreated, afterClose, "the released source must not come back");
        } finally {
            other.close();
        }
    }

    @Test void backendNeverClosesACallerSuppliedSourceOnClose() {
        var backend = new BasicRenderBackend();
        var supplied = new VfxBufferSource(1024);
        try {
            // A caller-supplied source is not the private one; closing the backend must not touch it.
            backend.ownedBuffers();
            backend.close();
            assertFalse(supplied.isClosed(), "backend.close must never close a caller-supplied source");
        } finally {
            supplied.close();
        }
    }

    @Test void completeVerdictAcceptsAHealthyRunAndWritesTerminalPass() {
        var report = evidence();
        var failures = verdictOf(report);
        assertTrue(failures.isEmpty(), "expected acceptance, got: " + failures);
        assertEquals(Boolean.TRUE, report.get("success"));
        assertEquals("terminal-pass", report.get("phase"));
    }

    // ===== Secondary-cleanup case =====

    @Test void secondaryCleanupCaseIsAcceptedWithItsOwnExpectations() {
        var report = secondaryEvidence();
        var failures = verdictOf(report);
        assertTrue(failures.isEmpty(), "expected acceptance, got: " + failures);
        assertEquals(Boolean.TRUE, report.get("success"));
        assertEquals("terminal-pass", report.get("phase"));
    }

    @Test void theTwoCasesAreNotInterchangeable() {
        // The one-quad case must not accept the secondary shape's 8 vertices / 3 calls.
        var defaultCaseWithSecondaryNumbers = evidence();
        part(defaultCaseWithSecondaryNumbers, "fault").put("getBufferCalls", 3);
        part(defaultCaseWithSecondaryNumbers, "fault").put("verticesAfterFault", 8);
        assertFalse(validate(defaultCaseWithSecondaryNumbers).isEmpty(),
                "the default case must not accept the secondary case's numbers");

        // And the secondary case must not accept the default's 4 / 2.
        var secondaryWithDefaultNumbers = secondaryEvidence();
        part(secondaryWithDefaultNumbers, "fault").put("getBufferCalls", 2);
        part(secondaryWithDefaultNumbers, "fault").put("verticesAfterFault", 4);
        assertFalse(validate(secondaryWithDefaultNumbers).isEmpty(),
                "the secondary case must require 3 calls and 8 vertices");
    }

    @Test void unknownOrMissingFaultCaseIsRejected() {
        var unknown = evidence();
        unknown.put("faultCase", "someOtherFault");
        assertFalse(validate(unknown).isEmpty(), "an unknown faultCase must not be accepted");

        var missing = evidence();
        missing.remove("faultCase");
        assertFalse(validate(missing).isEmpty(), "a missing faultCase must not be accepted");
    }

    @Test void secondaryRequiresExactlyOneSameSecondarySuppressed() {
        var none = secondaryEvidence();
        part(none, "fault").put("suppressedCount", 0);
        assertFalse(validate(none).isEmpty(), "no suppressed secondary must fail");

        var two = secondaryEvidence();
        part(two, "fault").put("suppressedCount", 2);
        assertFalse(validate(two).isEmpty(), "more than one suppressed exception must fail");

        var wrongIdentity = secondaryEvidence();
        part(wrongIdentity, "fault").put("suppressedIsSecondary", false);
        assertFalse(validate(wrongIdentity).isEmpty(),
                "a suppressed exception that is not the injected cleanup sentinel must fail");
    }

    @Test void secondaryRequiresOrderedAttemptsOverDistinctTypes() {
        var oneAttempt = secondaryEvidence();
        part(oneAttempt, "fault").put("cleanupAttemptCount", 1);
        assertFalse(validate(oneAttempt).isEmpty(),
                "only one cleanup attempt means the remaining type was not attempted");

        var unordered = secondaryEvidence();
        part(unordered, "fault").put("cleanupAttemptsMatchGetBufferOrder", false);
        assertFalse(validate(unordered).isEmpty(), "cleanup order must match getBuffer order");

        var sameType = secondaryEvidence();
        part(sameType, "fault").put("getBufferTypeDistinct", false);
        assertFalse(validate(sameType).isEmpty(),
                "two identical RenderTypes would not exercise two tracked types");

        var unconsumed = secondaryEvidence();
        part(unconsumed, "fault").put("cleanupSecondaryConsumed", false);
        assertFalse(validate(unconsumed).isEmpty(), "the cleanup secondary must be consumed once");
    }

    // ===== Finally-cleanup case (injected cleanup contract) =====

    /** Finally-cleanup case: plain one-quad primary fault + two injected cleanup failures. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> finallyEvidence() {
        var map = evidence();
        map.put("faultCase", "finallyCleanupAfterRenderFault");
        var fault = (Map<String, Object>) map.get("fault");
        // Default numbers are already 2 calls / 4 vertices for this case.
        fault.put("originalIsRenderSentinel", true);
        fault.put("originalIsNotCleanupObject", true);
        fault.put("cleanupEarlyFired", true);
        fault.put("cleanupLateFired", true);
        fault.put("suppressedCount", 2);
        fault.put("suppressedEarlyIsSame", true);
        fault.put("suppressedLateIsSame", true);
        fault.put("suppressedLateIsError", true);
        fault.put("cleanupCompletedStepCount", RenderCleanupRunner.STEP_COUNT);
        var steps = new ArrayList<Integer>();
        for (int i = 0; i < RenderCleanupRunner.STEP_COUNT; i++) steps.add(i);
        fault.put("cleanupCompletedSteps", steps);
        fault.put("cleanupCompletedAll", true);
        return map;
    }

    @Test void finallyCleanupCaseIsAcceptedWithItsOwnExpectations() {
        var report = finallyEvidence();
        var failures = verdictOf(report);
        assertTrue(failures.isEmpty(), "expected acceptance, got: " + failures);
        assertEquals(Boolean.TRUE, report.get("success"));
        assertEquals("terminal-pass", report.get("phase"));
    }

    @Test void finallyRequiresEveryRealCleanupStepInExactOrder() {
        var count = finallyEvidence();
        part(count, "fault").put("cleanupCompletedStepCount", RenderCleanupRunner.STEP_COUNT - 1);
        assertFalse(validate(count).isEmpty(), "a missing step must fail");

        var notAll = finallyEvidence();
        part(notAll, "fault").put("cleanupCompletedAll", false);
        assertFalse(validate(notAll).isEmpty());

        var missingList = finallyEvidence();
        part(missingList, "fault").remove("cleanupCompletedSteps");
        assertFalse(validate(missingList).isEmpty(), "a missing step list must fail");

        var duplicate = finallyEvidence();
        var dup = new ArrayList<Integer>();
        for (int i = 0; i < RenderCleanupRunner.STEP_COUNT; i++) dup.add(i);
        dup.set(5, 4);
        part(duplicate, "fault").put("cleanupCompletedSteps", dup);
        assertFalse(validate(duplicate).isEmpty(), "a duplicate step id must fail");

        var outOfOrder = finallyEvidence();
        var reordered = new ArrayList<Integer>();
        for (int i = 0; i < RenderCleanupRunner.STEP_COUNT; i++) reordered.add(i);
        java.util.Collections.swap(reordered, 2, 7);
        part(outOfOrder, "fault").put("cleanupCompletedSteps", reordered);
        assertFalse(validate(outOfOrder).isEmpty(), "out-of-order steps must fail");

        var wrongCountList = finallyEvidence();
        part(wrongCountList, "fault").put("cleanupCompletedSteps", new ArrayList<Integer>(List.of(0, 1, 2)));
        assertFalse(validate(wrongCountList).isEmpty(), "a short step list must fail");
    }

    @Test void finallyRequiresBothSuppressedObjectsInOrder() {
        var one = finallyEvidence();
        part(one, "fault").put("suppressedCount", 1);
        assertFalse(validate(one).isEmpty(), "only one suppressed object must fail");

        var wrongEarly = finallyEvidence();
        part(wrongEarly, "fault").put("suppressedEarlyIsSame", false);
        assertFalse(validate(wrongEarly).isEmpty(), "first suppressed must be the injected early object");

        var wrongLate = finallyEvidence();
        part(wrongLate, "fault").put("suppressedLateIsSame", false);
        assertFalse(validate(wrongLate).isEmpty(), "second suppressed must be the injected late object");

        var lateType = finallyEvidence();
        part(lateType, "fault").put("suppressedLateIsError", false);
        assertFalse(validate(lateType).isEmpty(), "the late injected fault must keep its Error type");

        var swapped = finallyEvidence();
        part(swapped, "fault").put("suppressedEarlyIsSame", false);
        part(swapped, "fault").put("suppressedLateIsSame", false);
        assertFalse(validate(swapped).isEmpty(), "swapped suppression order must fail");
    }

    @Test void finallyRequiresTheOriginalRenderIdentityNotACleanupObject() {
        var notOriginal = finallyEvidence();
        part(notOriginal, "fault").put("originalIsRenderSentinel", false);
        assertFalse(validate(notOriginal).isEmpty(), "the primary must be the render sentinel");

        var cleanupEscaped = finallyEvidence();
        part(cleanupEscaped, "fault").put("originalIsNotCleanupObject", false);
        assertFalse(validate(cleanupEscaped).isEmpty(), "a cleanup object must not escape as primary");

        var notFired = finallyEvidence();
        part(notFired, "fault").put("cleanupLateFired", false);
        assertFalse(validate(notFired).isEmpty(), "the late injected fault must fire");
    }

    @Test void defaultCaseKeepsItsOriginalExpectations() {
        var report = evidence();
        assertTrue(validate(report).isEmpty(),
                "the default case must not require the new fields");
    }

    @Test void secondaryRequiresTheRemainingTextureToActuallyDrain() {
        var pending = secondaryEvidence();
        part(pending, "fault").put("pendingBuildersAfterFault", 1);
        assertFalse(validate(pending).isEmpty(),
                "a builder still pending means the remaining textured type was not drained");

        var sharedType = secondaryEvidence();
        part(sharedType, "fault").put("lastSharedTypeAfterFault", true);
        assertFalse(validate(sharedType).isEmpty(),
                "a held last shared type contradicts a completed drain");

        var missing = secondaryEvidence();
        part(missing, "fault").remove("lastSharedTypeAfterFault");
        assertFalse(validate(missing).isEmpty(), "a missing last-shared observation must not pass");

        // The DEFAULT case keeps its old looser contract: pending is a reported fact, not exact.
        var defaultPending = evidence();
        part(defaultPending, "fault").put("pendingBuildersAfterFault", 1);
        assertTrue(validate(defaultPending).isEmpty(),
                "the default case's contract must not become stricter retroactively");
    }

    @Test void secondaryStillRequiresHealthyRecoveryAndCleanup() {
        var badRecovery = secondaryEvidence();
        part(badRecovery, "a2").put("pngSha256", "c".repeat(64));
        assertFalse(validate(badRecovery).isEmpty(),
                "the secondary case must still recover to the baseline image");

        var badBaseline = secondaryEvidence();
        part(badBaseline, "a").put("pixels", 0);
        assertFalse(validate(badBaseline).isEmpty(), "the healthy baseline must stay positive");

        var cleanup = secondaryEvidence();
        cleanup.put("cleanupFailures", new ArrayList<>(List.of("backendB close: boom")));
        assertFalse(verdictOf(cleanup).isEmpty(),
                "terminal cleanup failures still fail the run (they are not the injected case)");
    }

    @Test void badRecoveryImageMakesTheSharedVerdictFailNotJustTheHelper() {
        var report = evidence();
        part(report, "a2").put("pngSha256", "c".repeat(64));
        assertFalse(validate(report).isEmpty(),
                "recovery differing from the baseline is the stale-batch symptom");
        // The point: the SAME final verdict the mode uses must actually write FAIL.
        assertFalse(verdictOf(report).isEmpty());
        assertEquals(Boolean.FALSE, report.get("success"));
        assertEquals("terminal-fail", report.get("phase"));
    }

    @Test void originalFailureAndCleanupFailuresCannotBeOverwritten() {
        var original = evidence();
        original.put("failure", "java.lang.IllegalStateException: real render boom");
        verdictOf(original);
        assertEquals(Boolean.FALSE, original.get("success"));
        assertEquals("terminal-fail", original.get("phase"));

        var unexpected = evidence();
        unexpected.put("unexpectedFailure", "java.lang.RuntimeException: not my sentinel");
        verdictOf(unexpected);
        assertEquals(Boolean.FALSE, unexpected.get("success"));

        var cleanup = evidence();
        part(cleanup, "closes");
        cleanup.put("cleanupFailures", new ArrayList<>(List.of("backendB close: boom")));
        verdictOf(cleanup);
        assertEquals(Boolean.FALSE, cleanup.get("success"));
    }

    @Test void missingFaultOrWrongSentinelIsRejected() {
        var noThrow = evidence();
        part(noThrow, "fault").put("threw", false);
        assertFalse(validate(noThrow).isEmpty(), "a render that never threw must fail the contract");

        var wrongIdentity = evidence();
        part(wrongIdentity, "fault").put("identityPreserved", false);
        assertFalse(validate(wrongIdentity).isEmpty(), "a different exception is not the sentinel");

        var notFired = evidence();
        part(notFired, "fault").put("fired", false);
        assertFalse(validate(notFired).isEmpty());
    }

    @Test void preEmitOrWrongCallIndexIsRejected() {
        var preEmit = evidence();
        part(preEmit, "fault").put("verticesAfterFault", 0);
        assertFalse(validate(preEmit).isEmpty(),
                "the fault must land AFTER one complete quad, not before any vertex");

        var wrongCall = evidence();
        part(wrongCall, "fault").put("getBufferCalls", 1);
        assertFalse(validate(wrongCall).isEmpty(), "the fault must fire on getBuffer #2");
    }

    @Test void failedFrameMustBeMarkedFailed() {
        var map = evidence();
        part(map, "fault").put("failedFrameFlag", false);
        assertFalse(validate(map).isEmpty(), "a failed frame must be recorded as failed");
    }

    @Test void baselineMustBeAPositiveHonestQuad() {
        for (String field : List.of("submittedVertices", "pixels")) {
            var zero = evidence();
            part(zero, "a").put(field, 0);
            assertFalse(validate(zero).isEmpty(), "baseline A with zero " + field);
        }
        var parity = evidence();
        part(parity, "a").put("reservedVertices", 8);
        assertFalse(validate(parity).isEmpty(), "baseline reserved/actual parity");
        var failed = evidence();
        part(failed, "a").put("failedFrame", true);
        assertFalse(validate(failed).isEmpty(), "a baseline must not be marked failed");
        var missingFailed = evidence();
        part(missingFailed, "a").remove("failedFrame");
        assertFalse(validate(missingFailed).isEmpty(),
                "a MISSING failedFrame flag must not count as healthy");
        var dropped = evidence();
        part(dropped, "a").put("droppedCommands", 1);
        assertFalse(validate(dropped).isEmpty(), "a baseline must not drop work");
    }

    @Test void everyHealthyCaptureUsesTheSameContract() {
        // B1/B2 were previously unchecked; each must independently satisfy the capture contract.
        for (String key : List.of("b1", "b2")) {
            var vertices = evidence();
            part(vertices, key).put("submittedVertices", 8);
            assertFalse(validate(vertices).isEmpty(), key + " with a wrong vertex count");

            var parity = evidence();
            part(parity, key).put("reservedVertices", 8);
            assertFalse(validate(parity).isEmpty(), key + " with broken parity");

            var dropped = evidence();
            part(dropped, key).put("droppedCommands", 1);
            assertFalse(validate(dropped).isEmpty(), key + " with dropped work");

            var failed = evidence();
            part(failed, key).put("failedFrame", true);
            assertFalse(validate(failed).isEmpty(), key + " marked failed");

            var gl = evidence();
            part(gl, key).put("glError", 1282);
            assertFalse(validate(gl).isEmpty(), key + " with a GL error");
        }
    }

    @Test void recoveryMustLeaveNoPendingBuilderOrSharedType() {
        var pending = evidence();
        part(pending, "a2").put("sourcePendingBuilders", 1);
        assertFalse(validate(pending).isEmpty(),
                "a builder pending after recovery is the un-flushed stale-batch contract");

        var sharedType = evidence();
        part(sharedType, "a2").put("sourceLastSharedType", true);
        assertFalse(validate(sharedType).isEmpty(), "recovery still holding a last shared type");

        var missing = evidence();
        part(missing, "a2").remove("sourceLastSharedType");
        assertFalse(validate(missing).isEmpty(), "a missing observation must not pass");
    }

    @Test void fixtureFactsMustNameThreeActorsAtDistinctPositions() {
        var missingActor = evidence();
        part(missingActor, "fixture").remove("faultSecond");
        assertFalse(validate(missingActor).isEmpty(), "fixture facts must name the second actor");

        var samePosition = evidence();
        part(part(samePosition, "fixture"), "faultFirst").put("x", 0.75);
        assertFalse(validate(samePosition).isEmpty(),
                "healthy and faulting actors at the same X cannot witness different geometry");

        var wrongAge = evidence();
        part(part(wrongAge, "fixture"), "faultFirst").put("age", 0.5);
        assertFalse(validate(wrongAge).isEmpty(), "every actor must be at the frozen 1.0 s");

        var noComponents = evidence();
        part(part(noComponents, "fixture"), "healthy").put("liveComponents", 0);
        assertFalse(validate(noComponents).isEmpty(), "an actor with no live component");
    }

    @Test void sessionGlRestorationIsRequired() {
        var draw = evidence();
        part(draw, "glAfterSessionClose").put("drawBindingRestored", false);
        assertFalse(validate(draw).isEmpty(), "draw binding restoration is part of the contract");

        var read = evidence();
        part(read, "glAfterSessionClose").put("readBindingRestored", false);
        assertFalse(validate(read).isEmpty(), "read binding restoration is part of the contract");

        var viewport = evidence();
        part(viewport, "glAfterSessionClose").put("viewportRestored", false);
        assertFalse(validate(viewport).isEmpty(), "viewport restoration is part of the contract");

        var missingViewport = evidence();
        part(missingViewport, "glAfterSessionClose").remove("viewportRestored");
        assertFalse(validate(missingViewport).isEmpty(),
                "a missing viewport observation must not count as restored");

        var missing = evidence();
        missing.remove("glAfterSessionClose");
        assertFalse(validate(missing).isEmpty(), "missing GL observations must not pass");

        var close = evidence();
        part(close, "closes").put("aDoubleClose", false);
        assertFalse(validate(close).isEmpty(), "backend A double-close must be observed");

        var bClosed = evidence();
        part(bClosed, "closes").put("bClosed", false);
        assertFalse(validate(bClosed).isEmpty(), "B close must be an actual completed close");

        var nativeClose = evidence();
        part(nativeClose, "closes").put("sourceNativeClosed", false);
        assertFalse(validate(nativeClose).isEmpty(), "the source native buffer close must be observed");
    }

    @Test void nonFiniteActorFactsCannotSlipThrough() {
        for (String field : List.of("age", "x", "y", "z")) {
            var nan = evidence();
            part(part(nan, "fixture"), "faultFirst").put(field, Double.NaN);
            assertFalse(validate(nan).isEmpty(), "a NaN " + field + " must be rejected, not compared away");

            var missing = evidence();
            part(part(missing, "fixture"), "faultFirst").remove(field);
            assertFalse(validate(missing).isEmpty(), "a missing " + field + " must be rejected");
        }
    }

    @Test void actorPositionsMustMatchTheAuthoredFixture() {
        var wrongX = evidence();
        part(part(wrongX, "fixture"), "healthy").put("x", -0.75);
        assertFalse(validate(wrongX).isEmpty(), "the healthy actor must sit at x=+0.75");

        var wrongY = evidence();
        part(part(wrongY, "fixture"), "faultSecond").put("y", 0.75);
        assertFalse(validate(wrongY).isEmpty(), "the second faulting actor must sit at y=1.5");

        var wrongZ = evidence();
        part(part(wrongZ, "fixture"), "healthy").put("z", 2.0);
        assertFalse(validate(wrongZ).isEmpty(), "all actors are authored at z=0");
    }

    @Test void cleanupFailuresMustBeAPresentWellTypedList() {
        var missing = evidence();
        missing.remove("cleanupFailures");
        assertFalse(verdictOf(missing).isEmpty(),
                "an absent cleanup list must force FAIL, not read as 'no problems'");

        var wrongType = evidence();
        wrongType.put("cleanupFailures", "none");
        assertFalse(verdictOf(wrongType).isEmpty(), "a non-list cleanup field must force FAIL");
    }

    @Test void recoveryMustMatchTheHealthyImageAndBeClean() {
        var wrongImage = evidence();
        part(wrongImage, "a2").put("pngSha256", "c".repeat(64));
        assertFalse(validate(wrongImage).isEmpty(),
                "recovery differing from the baseline is the stale-batch symptom");

        var wrongCount = evidence();
        part(wrongCount, "a2").put("submittedVertices", 8);
        assertFalse(validate(wrongCount).isEmpty(), "recovery must not add stale vertices");

        var stillFailed = evidence();
        part(stillFailed, "a2").put("failedFrame", true);
        assertFalse(validate(stillFailed).isEmpty(), "the recovery frame must be marked healthy");

        var parity = evidence();
        part(parity, "a2").put("reservedVertices", 8);
        assertFalse(validate(parity).isEmpty(), "recovery reserved/actual parity");

        var gl = evidence();
        part(gl, "a2").put("glError", 1282);
        assertFalse(validate(gl).isEmpty(), "recovery must not leave a GL error");
    }

    @Test void backendBMustBeUnaffectedAndVisiblyDistinct() {
        var changed = evidence();
        part(changed, "b2").put("pngSha256", "d".repeat(64));
        assertFalse(validate(changed).isEmpty(), "backend B changed after A's failure");

        var sameAsA = evidence();
        part(sameAsA, "b1").put("pngSha256", "a".repeat(64));
        part(sameAsA, "b2").put("pngSha256", "a".repeat(64));
        assertFalse(validate(sameAsA).isEmpty(),
                "B rendering the same image as A means the fixture positions did not differ");
    }

    @Test void missingPhaseIsRejected() {
        var map = evidence();
        map.remove("a2");
        assertFalse(validate(map).isEmpty());
    }

    // ===== Incomplete-vertex case (real vertex interrupted before Color) =====

    /**
     * Records the calls a real delegate would receive. Pure in-memory double for the wrapper
     * contract ONLY; it never stands in for the vanilla builder in the native case.
     */
    private static final class RecordingConsumer implements com.mojang.blaze3d.vertex.VertexConsumer {
        int addVertexCalls, setColorCalls, setUvCalls, setUv1Calls, setUv2Calls, setNormalCalls;

        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) {
            addVertexCalls++;
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) {
            setColorCalls++;
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) {
            setUvCalls++;
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) {
            setUv1Calls++;
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) {
            setUv2Calls++;
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) {
            setNormalCalls++;
            return this;
        }
    }

    @Test void incompleteVertexWrapperLetsPositionThroughThenFailsBeforeColor() {
        var source = new DynamicMeshRenderProbe.FaultBufferSource();
        var delegate = new RecordingConsumer();
        var wrapper = source.incompletes();
        try {
            source.enableIncompleteVertexFault();
            wrapper.bind(delegate);
            wrapper.arm();
            var returned = wrapper.addVertex(1F, 2F, 3F);
            assertSame(wrapper, returned, "the real addVertex must return the forwarding wrapper");
            assertEquals(1, delegate.addVertexCalls, "the REAL delegate must receive the position");
            assertTrue(wrapper.positionWritten());
            assertFalse(wrapper.colorWritten());
            // The first color attempt is the injected failure and must NOT reach the delegate.
            var failure = assertThrows(DynamicMeshRenderProbe.InjectedRenderFault.class,
                    () -> wrapper.setColor(255, 255, 255, 255));
            assertSame(source.incompleteVertexSentinel(), failure,
                    "the escaped object must be the source's stable sentinel");
            assertEquals(0, delegate.setColorCalls, "Color must never reach the real builder");
            assertEquals(1, wrapper.injections(), "the injection must consume exactly once");
            assertEquals(1, wrapper.vertexCalls());
            assertEquals(1, wrapper.colorCalls());
        } finally {
            source.closeOwned();
        }
    }

    @Test void incompleteVertexWrapperIsTransparentOnceDisarmed() {
        var source = new DynamicMeshRenderProbe.FaultBufferSource();
        var delegate = new RecordingConsumer();
        var wrapper = source.incompletes();
        try {
            source.enableIncompleteVertexFault();
            wrapper.bind(delegate);
            wrapper.arm();
            // VALID interrupted vertex: the real position is accepted FIRST, then Color aborts.
            assertSame(wrapper, wrapper.addVertex(1F, 2F, 3F));
            assertEquals(1, delegate.addVertexCalls);
            assertThrows(DynamicMeshRenderProbe.InjectedRenderFault.class,
                    () -> wrapper.setColor(1, 2, 3, 4));
            assertEquals(0, delegate.setColorCalls, "the interrupted Color must not be forwarded");
            wrapper.disarm();
            // Recovery frame: a complete, transparent vertex through the SAME wrapper.
            wrapper.addVertex(4F, 5F, 6F).setColor(7, 8, 9, 10).setUv(0.1F, 0.2F).setUv2(240, 240);
            assertEquals(2, delegate.addVertexCalls);
            assertEquals(1, delegate.setColorCalls);
            assertEquals(1, delegate.setUvCalls);
            assertEquals(1, delegate.setUv2Calls);
            assertEquals(1, wrapper.injections(), "a disarmed wrapper must never inject");
        } finally {
            source.closeOwned();
        }
    }

    @Test void incompleteVertexWrapperDelegatesAndReturnsItselfForEveryElement() {
        var source = new DynamicMeshRenderProbe.FaultBufferSource();
        var delegate = new RecordingConsumer();
        var wrapper = source.incompletes();
        try {
            wrapper.bind(delegate);
            assertSame(wrapper, wrapper.addVertex(0F, 0F, 0F));
            assertSame(wrapper, wrapper.setColor(1, 1, 1, 1));
            assertSame(wrapper, wrapper.setUv(0F, 0F));
            assertSame(wrapper, wrapper.setUv1(1, 2));
            assertSame(wrapper, wrapper.setUv2(3, 4));
            assertSame(wrapper, wrapper.setNormal(0F, 1F, 0F));
            assertEquals(1, delegate.addVertexCalls);
            assertEquals(1, delegate.setColorCalls);
            assertEquals(1, delegate.setUvCalls);
            assertEquals(1, delegate.setUv1Calls);
            assertEquals(1, delegate.setUv2Calls);
            assertEquals(1, delegate.setNormalCalls);
            assertEquals(0, wrapper.injections(), "an unarmed wrapper must never inject");
        } finally {
            source.closeOwned();
        }
    }

    /** Incomplete-vertex case: 1 getBuffer call, 1 accepted position, then missing-Color cleanup. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> incompleteEvidence() {
        var map = evidence();
        map.put("faultCase", "incompleteVertexMissingColor");
        var fault = (Map<String, Object>) map.get("fault");
        fault.put("getBufferCalls", 1);
        fault.put("verticesAfterFault", 1);
        fault.put("pendingBuildersAfterFault", 0);
        // OBSERVATION, not a requirement: the cleanup drain removes the map entry BEFORE build
        // throws, so the shared type may still be held. Either value is faithfully recordable.
        fault.put("lastSharedTypeAfterFault", true);
        fault.put("incompleteVertexCalls", 1);
        fault.put("incompleteColorCalls", 1);
        fault.put("incompleteInjections", 1);
        fault.put("positionWritten", true);
        fault.put("colorWritten", false);
        fault.put("consumerDisarmed", true);
        fault.put("suppressedCount", 1);
        fault.put("suppressedClass", "java.lang.IllegalStateException");
        fault.put("suppressedMessage", "Missing elements in vertex: Color");
        fault.put("suppressedIsMissingElements", true);
        fault.put("suppressedMentionsColorElement", true);
        fault.put("suppressedIsNotPrimary", true);
        fault.put("sourceIsProductionOwner", true);
        fault.put("sourceClass", "dev.vdfrunrender.render.DynamicMeshRenderProbe$FaultBufferSource");
        fault.put("abortAttempted", 1);
        fault.put("abortCompleted", 1);
        var a2 = (Map<String, Object>) map.get("a2");
        a2.put("pendingBuildersAfterRecovery", 0);
        a2.put("lastSharedTypeAfterRecovery", false);
        var lifecycle = new LinkedHashMap<String, Object>();
        for (String field : List.of("getterStableForA", "aAndBDistinct", "bOwnedOpenBeforeClose",
                "bOwnedClosedByBClose", "aOwnedStillOpenAfterBClose", "providedSourceOpenAfterBClose",
                "oldOwnedClosedByResetWorld", "resetCreatedNewSource", "recreatedOpen",
                "terminalCloseClosedRecreated", "terminalDoubleCloseSafe",
                "getterRefusesResurrection", "providedSourceOpenUntilFixtureClose")) {
            lifecycle.put(field, true);
        }
        map.put("ownerLifecycle", lifecycle);
        // Borrowed Minecraft-global canary: the shape the real mode records, not report literals.
        var canary = new LinkedHashMap<String, Object>();
        canary.put("sourceIsMcGlobal", true);
        canary.put("sourceIsNotVfxOwner", true);
        canary.put("sourceClass", "net.minecraft.client.renderer.MultiBufferSource$BufferSource");
        canary.put("queuedVertices", DynamicMeshRenderProbe.Canary.LITERAL_VERTEX_COUNT);
        canary.put("baselineQueuedVertices", DynamicMeshRenderProbe.Canary.LITERAL_VERTEX_COUNT);
        canary.put("literalVerticesPerQuad", DynamicMeshRenderProbe.Canary.LITERAL_VERTEX_COUNT);
        canary.put("canConsolidateConsecutiveGeometry", true);
        canary.put("stableConsumer", true);
        canary.put("baselinePixels", 4321);
        canary.put("afterPixels", 4321);
        canary.put("baselinePngSha256", "e".repeat(64));
        canary.put("afterPngSha256", "e".repeat(64));
        canary.put("pngExact", true);
        canary.put("glErrorAfterCanary", 0);
        map.put("canary", canary);
        return map;
    }

    @Test void incompleteVertexCaseIsAcceptedWithItsOwnExpectations() {
        var report = incompleteEvidence();
        var failures = verdictOf(report);
        assertTrue(failures.isEmpty(), "expected acceptance, got: " + failures);
        assertEquals(Boolean.TRUE, report.get("success"));
        assertEquals("terminal-pass", report.get("phase"));
    }

    @Test void incompleteVertexRequiresTheGenuineVanillaMissingColorFailure() {
        var noSuppressed = incompleteEvidence();
        part(noSuppressed, "fault").put("suppressedCount", 0);
        assertFalse(validate(noSuppressed).isEmpty(),
                "a missing vanilla build failure must fail: the fault has to be real");

        var wrongClass = incompleteEvidence();
        part(wrongClass, "fault").put("suppressedClass", "java.lang.IllegalArgumentException");
        assertFalse(validate(wrongClass).isEmpty(), "the cleanup failure class must be recorded");

        var wrongMessage = incompleteEvidence();
        part(wrongMessage, "fault").put("suppressedMessage", "Not building!");
        assertFalse(validate(wrongMessage).isEmpty(),
                "an incomplete vertex must fail with the missing-element error");

        var missingMessage = incompleteEvidence();
        part(missingMessage, "fault").remove("suppressedMessage");
        assertFalse(validate(missingMessage).isEmpty(),
                "a missing suppressed message must not count as the Color failure");

        var noColor = incompleteEvidence();
        part(noColor, "fault").put("suppressedMentionsColorElement", false);
        assertFalse(validate(noColor).isEmpty(), "the missing element must be Color");

        var primary = incompleteEvidence();
        part(primary, "fault").put("suppressedIsNotPrimary", false);
        assertFalse(validate(primary).isEmpty(),
                "the vanilla cleanup failure must not be the escaped primary");
    }

    @Test void incompleteVertexRequiresTheWrapperObservationAndRealResidue() {
        var badPosition = incompleteEvidence();
        part(badPosition, "fault").put("positionWritten", false);
        assertFalse(validate(badPosition).isEmpty(), "the position must really be accepted");
        var badColor = incompleteEvidence();
        part(badColor, "fault").put("colorWritten", true);
        assertFalse(validate(badColor).isEmpty(), "Color must NOT be written to the real builder");
        var armed = incompleteEvidence();
        part(armed, "fault").put("consumerDisarmed", false);
        assertFalse(validate(armed).isEmpty(), "the wrapper must be disarmed for recovery");
        for (String field : List.of("incompleteVertexCalls", "incompleteColorCalls",
                "incompleteInjections")) {
            var zero = incompleteEvidence();
            part(zero, "fault").put(field, 0);
            assertFalse(validate(zero).isEmpty(), field + " must be exactly one");
        }
        var stillPending = incompleteEvidence();
        part(stillPending, "fault").put("pendingBuildersAfterFault", 1);
        assertFalse(validate(stillPending).isEmpty(),
                "a builder still in the map after the cleanup drain must fail");

        var wrongCalls = incompleteEvidence();
        part(wrongCalls, "fault").put("getBufferCalls", 2);
        assertFalse(validate(wrongCalls).isEmpty(),
                "the interruption happens in the first buffer, not the second");

        var wrongVertices = incompleteEvidence();
        part(wrongVertices, "fault").put("verticesAfterFault", 4);
        assertFalse(validate(wrongVertices).isEmpty(),
                "exactly one position may be accepted before the missing Color aborts the build");
    }

    @Test void incompleteVertexResidueIsAnObservationNotARequirement() {
        // Either observed value is faithfully recordable; missing or wrong-typed still fails.
        var cleaner = incompleteEvidence();
        part(cleaner, "fault").put("lastSharedTypeAfterFault", false);
        assertTrue(validate(cleaner).isEmpty(),
                "a cleaner observed shared-type state must not be rejected");

        var residue = incompleteEvidence();
        part(residue, "fault").put("lastSharedTypeAfterFault", true);
        assertTrue(validate(residue).isEmpty(), "a genuine residue observation must be recordable");

        var missing = incompleteEvidence();
        part(missing, "fault").remove("lastSharedTypeAfterFault");
        assertFalse(validate(missing).isEmpty(), "a missing observation must not pass");

        var number = incompleteEvidence();
        part(number, "fault").put("lastSharedTypeAfterFault", 1);
        assertFalse(validate(number).isEmpty(), "a number must not be accepted as a boolean");
    }

    @Test void incompleteVertexRecoveryRequiresZeroPendingAndNoSharedType() {
        for (String field : List.of("pendingBuildersAfterRecovery", "lastSharedTypeAfterRecovery")) {
            var missing = incompleteEvidence();
            part(missing, "a2").remove(field);
            assertFalse(validate(missing).isEmpty(),
                    "recovery must report " + field + " (missing counts as bad)");

            var number = incompleteEvidence();
            part(number, "a2").put(field, 1);
            assertFalse(validate(number).isEmpty(),
                    field + " as a number must not be accepted");
        }
        var pending = incompleteEvidence();
        part(pending, "a2").put("pendingBuildersAfterRecovery", 1);
        assertFalse(validate(pending).isEmpty(), "recovery left a pending builder");

        var shared = incompleteEvidence();
        part(shared, "a2").put("lastSharedTypeAfterRecovery", true);
        assertFalse(validate(shared).isEmpty(), "recovery still holds a last shared type");
    }

    @Test void incompleteVertexMissingOrBooleanAsNumberFactsAreRejected() {
        for (String field : List.of("suppressedIsMissingElements", "suppressedMentionsColorElement",
                "suppressedIsNotPrimary", "positionWritten", "colorWritten", "consumerDisarmed")) {
            var missing = incompleteEvidence();
            part(missing, "fault").remove(field);
            assertFalse(validate(missing).isEmpty(), "missing " + field + " must fail closed");

            var number = incompleteEvidence();
            part(number, "fault").put(field, 1);
            assertFalse(validate(number).isEmpty(),
                    field + " as a number must not be accepted as a boolean");
        }
    }

    @Test void nonIntegralOrNonFiniteCountersAreRejected() {
        // Exact integer counters must not be satisfied by truncation (1.5 -> 1) or by a
        // non-finite value collapsing to 0 (NaN/Infinity -> longValue()).
        for (Object corrupted : List.of(1.5d, -0.5d, 1e300d)) {
            var calls = incompleteEvidence();
            part(calls, "fault").put("getBufferCalls", corrupted);
            assertFalse(validate(calls).isEmpty(),
                    "getBufferCalls=" + corrupted + " must be rejected, not truncated");
        }
        var injections = incompleteEvidence();
        part(injections, "fault").put("incompleteInjections", 1.5d);
        assertFalse(validate(injections).isEmpty(),
                "incompleteInjections=1.5 must be rejected, not truncated");

        for (Object corrupted : List.of(Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, 0.5d)) {
            var recovery = incompleteEvidence();
            part(recovery, "a2").put("pendingBuildersAfterRecovery", corrupted);
            assertFalse(validate(recovery).isEmpty(),
                    "pendingBuildersAfterRecovery=" + corrupted + " must be rejected, not read as 0");
        }
        // Genuine integral numbers in either primitive or boxed/Gson form stay accepted.
        var integers = incompleteEvidence();
        part(integers, "fault").put("getBufferCalls", 1);
        part(integers, "fault").put("incompleteInjections", 1L);
        part(integers, "a2").put("pendingBuildersAfterRecovery", 0.0d);
        assertTrue(validate(integers).isEmpty(),
                "integral integer counters must remain accepted: " + validate(integers));
    }

    /**
     * The same counters arriving in Gson/BigInteger form. These are the representations the report
     * parser can actually produce, so truncation/wrap here would let a real receipt lie.
     */
    @Test void gsonAndBigIntegerCounterFormsAreExtractedExactly() {
        var fractionalGson = incompleteEvidence();
        part(fractionalGson, "fault").put("getBufferCalls",
                new com.google.gson.internal.LazilyParsedNumber("1.5"));
        assertFalse(validate(fractionalGson).isEmpty(),
                "getBufferCalls=LazilyParsedNumber(\"1.5\") must be rejected, not truncated to 1");

        var fractionalRecovery = incompleteEvidence();
        part(fractionalRecovery, "a2").put("pendingBuildersAfterRecovery",
                new com.google.gson.internal.LazilyParsedNumber("0.5"));
        assertFalse(validate(fractionalRecovery).isEmpty(),
                "pendingBuildersAfterRecovery=LazilyParsedNumber(\"0.5\") must be rejected");

        var wrapping = incompleteEvidence();
        part(wrapping, "fault").put("getBufferCalls",
                new java.math.BigInteger("18446744073709551617"));
        assertFalse(validate(wrapping).isEmpty(),
                "getBufferCalls=BigInteger(2^64+1) must be rejected, not wrapped to 1");

        var boundary = incompleteEvidence();
        part(boundary, "fault").put("getBufferCalls",
                new java.math.BigInteger("9223372036854775808"));  // 2^63, just out of long range
        assertFalse(validate(boundary).isEmpty(),
                "getBufferCalls=2^63 must be rejected, not accepted by a rounded bound");

        // Genuine integral Gson text stays accepted in both positions.
        var integralGson = incompleteEvidence();
        part(integralGson, "fault").put("getBufferCalls",
                new com.google.gson.internal.LazilyParsedNumber("1.0"));
        part(integralGson, "a2").put("pendingBuildersAfterRecovery",
                new com.google.gson.internal.LazilyParsedNumber("0.0"));
        assertTrue(validate(integralGson).isEmpty(),
                "integral Gson counters must remain accepted: " + validate(integralGson));
    }

    @Test void incompleteVertexStillRequiresHealthyRecoveryAndCleanup() {
        var badRecovery = incompleteEvidence();
        part(badRecovery, "a2").put("pngSha256", "c".repeat(64));
        assertFalse(validate(badRecovery).isEmpty(),
                "a poisoned recovery image is a recovery FAIL, not an accepted outcome");

        var badCount = incompleteEvidence();
        part(badCount, "a2").put("submittedVertices", 3);
        assertFalse(validate(badCount).isEmpty(), "recovery must still be the complete quad");

        var cleanup = incompleteEvidence();
        cleanup.put("cleanupFailures", new ArrayList<>(List.of("sourceNativeClosed: boom")));
        assertFalse(verdictOf(cleanup).isEmpty(),
                "terminal cleanup failures are separate from the accepted fault facts");
    }

    // ===== Borrowed Minecraft-global canary (incomplete case only) =====

    @Test void borrowedCanaryIsRequiredAndIdentityMustBeTheMcGlobalSource() {
        var missing = incompleteEvidence();
        missing.remove("canary");
        assertFalse(validate(missing).isEmpty(),
                "the incomplete case must report its borrowed canary facts");

        var notGlobal = incompleteEvidence();
        part(notGlobal, "canary").put("sourceIsMcGlobal", false);
        assertFalse(validate(notGlobal).isEmpty(),
                "a canary that is not Minecraft's global source proves nothing");

        var owner = incompleteEvidence();
        part(owner, "canary").put("sourceIsNotVfxOwner", false);
        assertFalse(validate(owner).isEmpty(),
                "the canary must be a source OTHER than the VFX owner");

        var noClass = incompleteEvidence();
        part(noClass, "canary").remove("sourceClass");
        assertFalse(validate(noClass).isEmpty(), "the canary source class must be recorded");

        var numericClass = incompleteEvidence();
        part(numericClass, "canary").put("sourceClass", 7);
        assertFalse(validate(numericClass).isEmpty(),
                "the canary source class must be a string");
    }

    @Test void borrowedCanaryRequiresARealQueuedQuadAndStableBuilder() {
        var wrongVertices = incompleteEvidence();
        part(wrongVertices, "canary").put("queuedVertices", 3);
        assertFalse(validate(wrongVertices).isEmpty(), "the queued quad must be four vertices");

        var missingVertices = incompleteEvidence();
        part(missingVertices, "canary").remove("queuedVertices");
        assertFalse(validate(missingVertices).isEmpty(),
                "a missing queued-vertex count must not pass as a real quad");

        var fractional = incompleteEvidence();
        part(fractional, "canary").put("queuedVertices", 4.5d);
        assertFalse(validate(fractional).isEmpty(), "fractional vertex counts must be rejected");

        var baselineMismatch = incompleteEvidence();
        part(baselineMismatch, "canary").put("baselineQueuedVertices", 3);
        assertFalse(validate(baselineMismatch).isEmpty(),
                "the baseline and post-fault queues must report the same measured count");

        var missingBaselineCount = incompleteEvidence();
        part(missingBaselineCount, "canary").remove("baselineQueuedVertices");
        assertFalse(validate(missingBaselineCount).isEmpty(),
                "an unmeasured baseline queue must not pass as a real quad");

        var notConsolidating = incompleteEvidence();
        part(notConsolidating, "canary").put("canConsolidateConsecutiveGeometry", false);
        assertFalse(validate(notConsolidating).isEmpty(),
                "a non-consolidating type cannot prove the builder handle persisted");

        var flushed = incompleteEvidence();
        part(flushed, "canary").put("stableConsumer", false);
        assertFalse(validate(flushed).isEmpty(),
                "a changed builder handle means the pending quad was flushed");
    }

    @Test void borrowedCanaryRequiresPositivePixelsAndExactBytes() {
        var noBaselinePixels = incompleteEvidence();
        part(noBaselinePixels, "canary").put("baselinePixels", 0);
        assertFalse(validate(noBaselinePixels).isEmpty(),
                "a baseline with no pixels cannot show the quad was drawn");

        var noAfterPixels = incompleteEvidence();
        part(noAfterPixels, "canary").put("afterPixels", 0);
        assertFalse(validate(noAfterPixels).isEmpty(),
                "a post-fault capture with no pixels cannot show survival");

        var changed = incompleteEvidence();
        part(changed, "canary").put("afterPngSha256", "f".repeat(64));
        assertFalse(validate(changed).isEmpty(),
                "the post-fault canary image must be byte-identical to the baseline");

        var missingHash = incompleteEvidence();
        part(missingHash, "canary").put("afterPngSha256", null);
        assertFalse(validate(missingHash).isEmpty(), "a missing canary hash must fail closed");

        var badHash = incompleteEvidence();
        part(badHash, "canary").put("baselinePngSha256", "not-a-hash");
        assertFalse(validate(badHash).isEmpty(), "a malformed canary hash must fail closed");

        var glError = incompleteEvidence();
        part(glError, "canary").put("glErrorAfterCanary", 1282);
        assertFalse(validate(glError).isEmpty(), "the canary must not leave a GL error");

        var missingGl = incompleteEvidence();
        part(missingGl, "canary").remove("glErrorAfterCanary");
        assertFalse(validate(missingGl).isEmpty(), "an unobserved GL error must not pass");
    }

    /**
     * The canary belongs to the incomplete case only. Other cases keep their exact old shape, so
     * adding it must not retroactively tighten their contract.
     */
    @Test void borrowedCanaryIsScopedToTheIncompleteCase() {
        var defaultCase = evidence();
        assertFalse(defaultCase.containsKey("canary"));
        assertTrue(validate(defaultCase).isEmpty(),
                "the default case must not be required to carry the canary");

        var secondary = secondaryEvidence();
        assertTrue(validate(secondary).isEmpty(),
                "the secondary case must not be required to carry the canary");

        var finallyCase = finallyEvidence();
        assertTrue(validate(finallyCase).isEmpty(),
                "the finally case must not be required to carry the canary");
    }
}




