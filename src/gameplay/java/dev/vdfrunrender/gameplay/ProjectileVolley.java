package dev.vdfrunrender.gameplay;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-server flight state: at most {@code maxActive} non-terminal flights, one advance per flight
 * per {@link #tick}, and a retirement callback that runs only after the flight has been removed from
 * the active set. That ordering is the gameplay contract: a listener may safely start the impact
 * effect or damage without risking a second terminal event for the same projectile.
 *
 * <p>The owner and its per-owner cooldown live in {@link ProjectileLaunchGate}; the attachment is
 * opaque to this class (the runtime binding stores its launch level and VFX handle there). The
 * iteration order is the launch order, so equal inputs retire deterministically. No clock of its
 * own: the caller supplies game time on launch and drives {@link #tick}.
 */
public final class ProjectileVolley<A> {
    @FunctionalInterface
    public interface Retire<A> {
        /** Called exactly once for a terminal flight, after it left the active set. */
        void retire(ProjectileFlight.Event event, A attachment);
    }

    @FunctionalInterface
    public interface AttachmentFactory<A> {
        A create();
    }

    private record Active<A>(UUID owner, ProjectileFlight flight, ProjectileWorldQuery query, A attachment) {}

    private final ProjectileLaunchGate gate;
    private final List<Active<A>> active = new ArrayList<>();

    public ProjectileVolley(int cooldownTicks, int maxActive) {
        this.gate = new ProjectileLaunchGate(cooldownTicks, maxActive);
    }

    /**
     * Admits and stores one flight. Returns false without any side effect when the owner is cooling
     * down or the active cap is reached; the attachment factory then never runs. If the factory
     * throws, the reserved slot is released before the failure propagates.
     */
    public boolean launch(UUID owner, long nowTick, ProjectileFlight flight,
                          ProjectileWorldQuery query, AttachmentFactory<A> attachmentFactory) {
        Objects.requireNonNull(flight, "flight");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(attachmentFactory, "attachmentFactory");
        if (!gate.begin(owner, nowTick)) return false;
        A attachment;
        try {
            attachment = attachmentFactory.create();
        } catch (RuntimeException failure) {
            gate.finish();
            throw failure;
        }
        active.add(new Active<>(owner, flight, query, attachment));
        return true;
    }

    /**
     * Advances every active flight exactly once and prunes expired cooldowns, so the per-server
     * cooldown map cannot grow with players that have left. A flight that reports its terminal
     * event is removed before its retirement callback runs; a flight that is still flying is never
     * queried twice in one call. Returns the number of flights retired by this tick.
     */
    public int tick(long nowTick, Retire<A> retire) {
        gate.pruneExpired(nowTick);
        return tick(retire);
    }

    /**
     * Component notified for each entity a piercing flight passes through, before the flight either
     * continues or terminates. Separate from {@link Retire} because it fires many times per flight
     * rather than once, and a skill that does not pierce never sees it.
     */
    @FunctionalInterface
    public interface Pierce<A> {
        /**
         * @param flight the flight that passed through the entity, still positioned at the tick's end
         * @param attachment the launch attachment for this flight
         * @param entityId the entity that was passed through, reported once per flight
         */
        void pierced(ProjectileFlight flight, A attachment, int entityId);
    }

    /** Advances every active flight once, reporting piercing contacts to {@code pierce}. */
    public int tick(Retire<A> retire, Pierce<A> pierce) {
        Objects.requireNonNull(retire, "retire");
        Objects.requireNonNull(pierce, "pierce");
        int retired = 0;
        for (int index = 0; index < active.size(); ) {
            Active<A> current = active.get(index);
            ProjectileFlight.Event event = current.flight().step(current.query());

            // Reported for the tick that produced them and before any terminal handling: a piercing
            // flight can both pass through an entity and expire on the same step, and the entity it
            // passed through must still be damaged.
            ProjectileFlight flight = current.flight();
            for (int hit = 0; hit < flight.newHitCount(); hit++) {
                pierce.pierced(flight, current.attachment(), flight.newHits()[hit]);
            }

            if (event == null) {
                index++;
                continue;
            }
            active.remove(index);
            gate.finish();
            retired++;
            retire.retire(event, current.attachment());
        }
        return retired;
    }

    public int tick(Retire<A> retire) {
        return tick(retire, (flight, attachment, entityId) -> { });
    }

    public int activeCount() { return active.size(); }

    public int trackedCooldowns() { return gate.trackedCooldowns(); }
}
