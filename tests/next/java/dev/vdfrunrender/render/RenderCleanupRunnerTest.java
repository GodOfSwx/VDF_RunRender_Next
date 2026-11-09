package dev.vdfrunrender.render;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the SAME fixed cleanup orchestration {@link BasicRenderBackend} runs, through
 * {@link RenderCleanupRunner}. Expected order is written as an independent literal list and the
 * failure assertions use the real thrown objects.
 *
 * <p>Scope: this proves the runner's traversal and failure policy. It does NOT prove the contents
 * of the backend's adapter operations — that wiring is established by source review and by the
 * Native probe's after-real-operation observations. This is injected fault contract coverage, not
 * a natural driver/profiler failure, and it says nothing about fatal VM errors.
 */
class RenderCleanupRunnerTest {
    /** Non-fatal Error subclass: never OOM/ThreadDeath/LinkageError. */
    private static final class InjectedCleanupError extends Error {
        private static final long serialVersionUID = 1L;
        InjectedCleanupError(String message) { super(message); }
    }

    private static final class InjectedRenderFault extends RuntimeException {
        private static final long serialVersionUID = 1L;
        InjectedRenderFault(String message) { super(message); }
    }

    /** Independent literal expectation of the production order. */
    private static final List<String> EXPECTED_ORDER = List.of(
            "clearPassTypes",
            "activeBuffers=null",
            "frameVolumeVertices",
            "gpuTimer.endFrame",
            "profiler.finishFrame",
            "profiler.end",
            "countedVertices.release",
            "visibility.release",
            "quality.release",
            "volumePipeline.finishFrame",
            "profiling=false");

    /**
     * Records the index of each step the runner ENTERED — before any throw for that step, so a
     * throwing step still appears once. It records attempts, not completions.
     */
    private static final class Recorder implements RenderCleanupRunner.Step {
        final List<Integer> attempted = new ArrayList<>();

        @Override public void run(int index, long start, boolean renderFailed) {
            attempted.add(index);
        }
    }

    private static List<String> names(List<Integer> indexes) {
        var names = new ArrayList<String>(indexes.size());
        for (int index : indexes) names.add(EXPECTED_ORDER.get(index));
        return names;
    }

    @Test void successPathAttemptsEveryFixedStepInOrder() {
        var recorder = new Recorder();
        assertDoesNotThrow(() -> RenderCleanupRunner.run(recorder, null, 0L, false));
        assertEquals(EXPECTED_ORDER, names(recorder.attempted),
                "cleanup must attempt every step in production order");
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void originalRenderFailureSurvivesAndCleanupFailureIsSuppressed() {
        var original = new InjectedRenderFault("original render failure");
        var cleanup = new IllegalStateException("cleanup failed");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 3) throw cleanup;
            }
        };
        var thrown = assertThrows(RuntimeException.class,
                () -> RenderCleanupRunner.run(step, null, 0L, true, original));
        assertSame(original, thrown, "the original render failure must escape as the SAME object");
        assertArrayEquals(new Throwable[]{cleanup}, thrown.getSuppressed());
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size(),
                "every remaining step must still be attempted");
    }

    @Test void originalErrorSurvivesWithCleanupFailureSuppressed() {
        var original = new InjectedCleanupError("original render error");
        var cleanup = new IllegalStateException("cleanup failed");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 7) throw cleanup;
            }
        };
        var thrown = assertThrows(Error.class,
                () -> RenderCleanupRunner.run(step, null, 0L, true, original));
        assertSame(original, thrown, "a render Error must keep its identity and type");
        assertArrayEquals(new Throwable[]{cleanup}, thrown.getSuppressed());
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void cleanupOnlyRuntimeFailureSurfacesFirstAndLaterFailuresAreSuppressed() {
        var first = new IllegalStateException("first cleanup failure");
        var second = new InjectedCleanupError("second cleanup failure");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 2) throw first;
                if (index == 8) throw second;
            }
        };
        var thrown = assertThrows(Throwable.class,
                () -> RenderCleanupRunner.run(step, null, 0L, false));
        assertSame(first, thrown, "with no render failure the FIRST cleanup failure surfaces");
        assertArrayEquals(new Throwable[]{second}, thrown.getSuppressed());
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void cleanupOnlyErrorKeepsItsExactType() {
        var only = new InjectedCleanupError("cleanup-only error");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 5) throw only;
            }
        };
        var thrown = assertThrows(Error.class,
                () -> RenderCleanupRunner.run(step, null, 0L, false));
        assertSame(only, thrown, "a cleanup-only Error must escape as the same Error instance");
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void repeatedSameCleanupObjectIsNotDeduplicatedButNeverSelfSuppressed() {
        var original = new InjectedRenderFault("original");
        var same = new IllegalStateException("identical object thrown twice");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 1 || index == 6) throw same;   // same instance, twice
            }
        };
        var thrown = assertThrows(RuntimeException.class,
                () -> RenderCleanupRunner.run(step, null, 0L, true, original));
        assertSame(original, thrown);
        // Java suppression semantics are fine here: the same NON-primary object thrown twice is
        // attached twice rather than gratuitously deduplicated. What must never happen is the
        // primary suppressing ITSELF.
        assertArrayEquals(new Throwable[]{same, same}, thrown.getSuppressed(),
                "a repeated non-primary reference is attached per throw, never deduplicated away");
        assertNotSame(thrown, thrown.getSuppressed()[0],
                "the primary must never suppress itself");
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void throwingThePrimaryItselfIsNotSelfSuppressed() {
        var original = new InjectedRenderFault("original");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 2 || index == 7) throw original;   // the primary object itself
            }
        };
        var thrown = assertThrows(RuntimeException.class,
                () -> RenderCleanupRunner.run(step, null, 0L, true, original));
        assertSame(original, thrown);
        assertEquals(0, thrown.getSuppressed().length,
                "the primary object must never be added as its own suppressed exception");
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void firstAndLastStepFailuresStillAttemptTheWholeSequence() {
        var firstStep = new IllegalStateException("first step");
        var recorderA = new Recorder();
        var stepA = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorderA.run(index, start, renderFailed);
                if (index == 0) throw firstStep;
            }
        };
        assertSame(firstStep, assertThrows(IllegalStateException.class,
                () -> RenderCleanupRunner.run(stepA, null, 0L, false)));
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorderA.attempted.size(),
                "a first-step failure must not stop later steps");

        var lastStep = new InjectedCleanupError("last step");
        var recorderB = new Recorder();
        var stepB = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorderB.run(index, start, renderFailed);
                if (index == RenderCleanupRunner.STEP_COUNT - 1) throw lastStep;
            }
        };
        assertSame(lastStep, assertThrows(Error.class,
                () -> RenderCleanupRunner.run(stepB, null, 0L, false)));
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorderB.attempted.size());
    }

    @Test void originalWithNoCleanupFailureKeepsIdentityAndRunsEverything() {
        var original = new InjectedRenderFault("original only");
        var recorder = new Recorder();
        var thrown = assertThrows(RuntimeException.class,
                () -> RenderCleanupRunner.run(recorder, null, 0L, true, original));
        assertSame(original, thrown, "a clean cleanup must rethrow the original object");
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(EXPECTED_ORDER, names(recorder.attempted));
    }

    @Test void mixedTypesAppendInEncounterOrder() {
        var original = new InjectedRenderFault("original");
        var early = new IllegalStateException("early cleanup");
        var late = new InjectedCleanupError("late cleanup");
        var recorder = new Recorder();
        var step = new RenderCleanupRunner.Step() {
            @Override public void run(int index, long start, boolean renderFailed) {
                recorder.run(index, start, renderFailed);
                if (index == 1) throw original;   // same object as primary: not self-suppressed
                if (index == 4) throw early;
                if (index == 9) throw late;
            }
        };
        var thrown = assertThrows(RuntimeException.class,
                () -> RenderCleanupRunner.run(step, null, 0L, true, original));
        assertSame(original, thrown);
        assertArrayEquals(new Throwable[]{early, late}, thrown.getSuppressed(),
                "distinct failures append in encounter order; the primary is never self-suppressed");
        assertEquals(RenderCleanupRunner.STEP_COUNT, recorder.attempted.size());
    }

    @Test void observerRunsAfterEachCompletedRealAction() {
        var recorder = new Recorder();
        var observed = new ArrayList<Integer>();
        RenderCleanupRunner.Observer observer = index -> {
            assertTrue(recorder.attempted.contains(index),
                    "observer must run AFTER the real action at index " + index);
            observed.add(index);
        };
        assertDoesNotThrow(() -> RenderCleanupRunner.run(recorder, observer, 0L, false));
        assertEquals(RenderCleanupRunner.STEP_COUNT, observed.size());
        assertEquals(recorder.attempted, observed, "observation order must match execution order");
    }

    /**
     * Scalar Step for the measurement window: fixed setup-allocated counters only, no collection,
     * no boxing, no growing state. Its checksum makes the work observable after the window.
     */
    private static final class ScalarStep implements RenderCleanupRunner.Step {
        long invocations;
        long checksum;

        @Override public void run(int index, long start, boolean renderFailed) {
            invocations++;
            checksum += index * 31L + start;
        }
    }

    /**
     * Allocation check for THIS runner only, in the warm steady state, with a setup-reused
     * production-shaped Step and a null observer. The measured window touches only scalar fields,
     * so any allocation observed would come from the runner itself. It is not a whole-backend
     * allocation result and is not the K4 gate. Skipped honestly if the JVM does not expose
     * per-thread allocation counters.
     */
    @Test void warmRunnerSteadyStateAllocatesZero() {
        var bean = ManagementFactory.getThreadMXBean();
        if (!(bean instanceof ThreadMXBean threads) || !threads.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "per-thread allocation counters unavailable on this JVM");
            return;
        }
        if (!threads.isThreadAllocatedMemoryEnabled()) {
            threads.setThreadAllocatedMemoryEnabled(true);   // supported: enable in setup
        }
        var step = new ScalarStep();
        final int warmups = 20_000;
        final int iterations = 10_000;
        long tid = Thread.currentThread().threadId();
        for (int i = 0; i < warmups; i++) {
            RenderCleanupRunner.run(step, null, i, false);
        }
        long observedBefore = step.invocations;
        long checksumBefore = step.checksum;
        long allocatedBefore = threads.getThreadAllocatedBytes(tid);
        for (int i = 0; i < iterations; i++) {
            RenderCleanupRunner.run(step, null, i, false);
        }
        long allocated = threads.getThreadAllocatedBytes(tid) - allocatedBefore;
        // Observable work outside the window: every step of every run actually ran.
        assertEquals((long) RenderCleanupRunner.STEP_COUNT * iterations,
                step.invocations - observedBefore,
                "every step of every measured run must have executed");
        assertNotEquals(checksumBefore, step.checksum, "the scalar step must have done observable work");
        assertEquals(0L, allocated,
                "the warmed runner with a scalar step must not allocate (over " + iterations + " runs)");
    }
}
