package dev.vdfrunrender.gameplay;

/**
 * Call-driven periodic damage clock for one sustained effect. The caller owns the authoritative
 * game tick and supplies it on every query; this class has no clock, scheduler, thread or skill
 * values of its own.
 *
 * <p>Contract:
 *
 * <ul>
 *   <li>{@code intervalTicks} is positive. {@code firstPulseTick} is inclusive: no pulse can be
 *       emitted before it. {@code endTickExclusive} is exclusive: the effect's last legal pulse
 *       tick is {@code endTickExclusive - 1}.
 *   <li>At most one pulse is emitted per call. A call emits when its tick is at least the next due
 *       tick and strictly before the exclusive end. Calls below the next due tick, repeated calls
 *       at an already-emitted tick, calls at or after the end and calls after cancellation return
 *       {@code false} and emit nothing.
 *   <li>The first emission is at the caller's first call at or after {@code firstPulseTick}; a
 *       later first pulse is caller-owned latency, not an automatic pulse at the scheduled tick.
 *   <li>The next due tick is the actual emission tick plus {@code intervalTicks}. If the consumer
 *       skips ticks, the missed pulses are not queued and not paid back: one call emits at most
 *       one pulse and the following pulse still waits a full interval from the actual emission.
 *       (The first pulse may therefore be late without shifting every following pulse onto the old
 *       schedule.)
 *   <li>{@code endTickExclusive <= firstPulseTick} is an empty window: the gate starts
 *       {@link State#EXPIRED} and never emits.
 *   <li>After an emission whose next due tick reaches the exclusive end, the gate becomes
 *       {@link State#EXPIRED} immediately, so a trailing partial interval never emits.
 *   <li>{@link State#EXPIRED} and {@link State#CANCELLED} are terminal. {@link #cancel()} is
 *       idempotent and returns {@code true} only when it changes an {@link State#ACTIVE} gate.
 *   <li>Tick arithmetic saturates at {@link Long#MAX_VALUE} instead of wrapping, so a huge first
 *       tick or interval cannot produce a negative due tick and a spurious pulse.
 * </ul>
 *
 * <p>The state is deliberately call-driven: a gate can report {@link State#ACTIVE} with no future
 * pulse possible only if the caller stops calling before the end. There is no wall-clock expiry.
 */
public final class PulseGate {
    public enum State { ACTIVE, EXPIRED, CANCELLED }

    private final int intervalTicks;
    private final long firstPulseTick;
    private final long endTickExclusive;

    private State state;
    private long nextDueTick;

    public PulseGate(int intervalTicks, long firstPulseTick, long endTickExclusive) {
        if (intervalTicks < 1) throw new IllegalArgumentException("intervalTicks must be positive");
        this.intervalTicks = intervalTicks;
        this.firstPulseTick = firstPulseTick;
        this.endTickExclusive = endTickExclusive;
        this.state = endTickExclusive <= firstPulseTick ? State.EXPIRED : State.ACTIVE;
        this.nextDueTick = firstPulseTick;
    }

    /** Returns true when this call owns exactly one pulse; every other call returns false. */
    public boolean tryPulse(long tick) {
        if (state != State.ACTIVE) return false;
        if (tick < firstPulseTick || tick < nextDueTick) return false;
        if (tick >= endTickExclusive) {
            state = State.EXPIRED;
            return false;
        }
        nextDueTick = saturatingAdd(tick, intervalTicks);
        if (nextDueTick >= endTickExclusive) state = State.EXPIRED;
        return true;
    }

    /** Terminal and idempotent. Returns true only for the first cancellation of an active gate. */
    public boolean cancel() {
        if (state != State.ACTIVE) return false;
        state = State.CANCELLED;
        return true;
    }

    public State state() {
        return state;
    }

    private static long saturatingAdd(long tick, int intervalTicks) {
        long next = tick + intervalTicks;
        return next < tick ? Long.MAX_VALUE : next;
    }
}
