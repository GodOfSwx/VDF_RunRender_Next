package dev.vdfrunrender.render;

/**
 * The fixed per-frame cleanup sequence used by {@link BasicRenderBackend}. Extracted so the
 * orchestration can be exercised directly; the sequence itself, its order and the operations
 * behind it are unchanged production behavior.
 *
 * <p>Deliberately not a general lifecycle service: it knows only the fixed step count, calls the
 * owning backend's adapter, and optionally reports each completed step to a setup-time observer.
 * The step and observer are setup-time references and the per-frame values travel as primitive
 * arguments, so the sequence itself allocates nothing per frame. That is a property of the warmed
 * helper measured by its own test, not a whole-backend allocation claim.
 */
final class RenderCleanupRunner {
    /** One real cleanup action. Implemented by the backend; never replaced by a fake in production. */
    interface Step {
        void run(int index, long start, boolean renderFailed);
    }

    /**
     * Optional observation hook supplied at construction. Called AFTER the real action for that
     * index completed, so a throw from here is an injected fault at a real operation boundary.
     */
    interface Observer {
        void afterStep(int index);
    }

    /** Number of real cleanup actions, in their production order. */
    static final int STEP_COUNT = 11;

    /**
     * Runs the fixed sequence in order, attempting EVERY step even when one throws.
     *
     * <p>{@code original} is contractually {@code null} or the {@code RuntimeException}/{@code
     * Error} already in flight from the render pass; no arbitrary checked Throwable is supported.
     * If it is non-null it stays the primary exception and later distinct failures are attached as
     * suppressed in encounter order. With no original, the FIRST cleanup failure becomes primary
     * and later distinct failures are attached. Objects and types are never wrapped, and an
     * exception identical to the primary is never self-suppressed.
     */
    static void run(Step step, Observer observer, long start, boolean renderFailed, Throwable original) {
        Throwable primary = original;
        for (int i = 0; i < STEP_COUNT; i++) {
            try {
                step.run(i, start, renderFailed);
                if (observer != null) observer.afterStep(i);
            } catch (RuntimeException | Error failure) {
                if (primary == null) {
                    primary = failure;
                } else if (failure != primary) {
                    primary.addSuppressed(failure);
                }
            }
        }
        if (primary == null) return;
        // Rethrow the ORIGINAL object, never a wrapper, preserving its runtime type.
        if (primary instanceof RuntimeException runtime) throw runtime;
        throw (Error) primary;
    }

    static void run(Step step, Observer observer, long start, boolean renderFailed) {
        run(step, observer, start, renderFailed, null);
    }

    private RenderCleanupRunner() {}
}
