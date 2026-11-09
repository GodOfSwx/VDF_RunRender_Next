package dev.vdfrunrender.gameplay;

import java.util.Objects;

/**
 * Terminal dispatch rule for one projectile, split from the world binding so the gameplay contract
 * is testable without Minecraft: the flight presentation is always stopped, and only a verified
 * block or entity contact detonates. Expiry and an unloaded-chunk stop merely disappear.
 *
 * <p>Ordering is part of the contract. Stopping the flight first means the moving visual cannot keep
 * flying through the contact while the blast is applied; the runtime has already removed the flight
 * from its active set before this method runs, so a second terminal event is impossible.
 *
 * <p>Failure isolation is also part of the contract: a presentation failure in {@code stop} is
 * remembered but never skips the blast, and a blast failure never hides the stop failure. The first
 * failure is rethrown after both paths ran, with later failures attached as suppressed.
 */
public final class ProjectileRetirement {
    @FunctionalInterface
    public interface Stop {
        void stopFlight();
    }

    @FunctionalInterface
    public interface Detonate {
        void detonate();
    }

    private ProjectileRetirement() {}

    public static void retire(ProjectileFlight.Event event, Stop stopFlight, Detonate detonate) {
        retire(event, stopFlight, detonate, false);
    }

    /**
     * Retires one flight. When {@code burstsAtRange} is true an {@code EXPIRED} terminal also
     * detonates; that is the piercing shot's contract and nothing else's.
     */
    public static void retire(ProjectileFlight.Event event, Stop stopFlight, Detonate detonate,
                              boolean burstsAtRange) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(stopFlight, "stopFlight");
        Objects.requireNonNull(detonate, "detonate");
        RuntimeException failure = run(stopFlight::stopFlight, null);
        boolean explodes = detonates(event.kind())
                || (burstsAtRange && event.kind() == ProjectileFlight.Terminal.EXPIRED);
        if (explodes) failure = run(detonate::detonate, failure);
        if (failure != null) throw failure;
    }

    /**
     * True only for the terminal kinds that are a verified contact and therefore explode.
     *
     * <p>{@code EXPIRED} is excluded for an ordinary projectile: reaching maximum range is not a hit,
     * and a silent dud is the correct outcome. A piercing shot is the documented exception — it is
     * designed to burst at the end of its travel — and the caller decides that, not this method,
     * because the distinction is a property of the shot rather than of the terminal kind.
     */
    public static boolean detonates(ProjectileFlight.Terminal kind) {
        return kind == ProjectileFlight.Terminal.BLOCK || kind == ProjectileFlight.Terminal.ENTITY;
    }

    private static RuntimeException run(Runnable action, RuntimeException previous) {
        try {
            action.run();
            return previous;
        } catch (RuntimeException failure) {
            if (previous == null) return failure;
            previous.addSuppressed(failure);
            return previous;
        }
    }
}
