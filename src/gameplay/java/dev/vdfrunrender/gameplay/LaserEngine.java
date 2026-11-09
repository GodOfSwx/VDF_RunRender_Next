package dev.vdfrunrender.gameplay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-server H-laser state machine: a held charge, at most one active beam per caster, and a
 * per-caster cooldown committed only by a valid release.
 *
 * <p>The caller owns the authoritative server tick. {@link #release} creates the beam with a
 * {@link PulseGate} whose first due tick is the release tick and whose exclusive end is
 * {@code releaseTick + durationTicks}; {@link #tick} emits at most one pulse per active beam per
 * call, so a repeated, stale or skipped tick can never double-pulse or catch up. The active beam is
 * retained until its exclusive end even after its last damage pulse, so presentation can keep the
 * beam alive for the full duration and cancellation still applies.
 */
public final class LaserEngine {
    public enum Outcome { CHARGING, FIRED, COOLDOWN, EARLY_TAP, DUPLICATE, NO_CHARGE, CANCELLED }

    public record Result(boolean accepted, Outcome outcome, long remainingTicks, LaserCast cast) {
        static Result of(Outcome outcome, long remainingTicks, LaserCast cast) {
            boolean accepted = outcome == Outcome.CHARGING || outcome == Outcome.FIRED
                    || outcome == Outcome.CANCELLED;
            return new Result(accepted, outcome, remainingTicks, cast);
        }
    }

    private record Charge(long pressTick) {}

    private static final class Active {
        private final LaserCast cast;
        private final PulseGate gate;

        private Active(LaserCast cast, PulseGate gate) {
            this.cast = cast;
            this.gate = gate;
        }
    }

    private final LaserSpec spec;
    private final Map<UUID, Charge> charging = new HashMap<>();
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<UUID, Long> readyAtTick = new HashMap<>();

    public LaserEngine(LaserSpec spec) { this.spec = Objects.requireNonNull(spec, "spec"); }

    public LaserSpec spec() { return spec; }

    public Result press(UUID caster, long nowTick) {
        Objects.requireNonNull(caster, "caster");
        pruneCooldowns(nowTick);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) return Result.of(Outcome.COOLDOWN, remaining, null);
        if (charging.containsKey(caster) || active.containsKey(caster)) {
            return Result.of(Outcome.DUPLICATE, 0L, null);
        }
        charging.put(caster, new Charge(nowTick));
        return Result.of(Outcome.CHARGING, 0L, null);
    }

    /**
     * Fires the held charge at {@code nowTick} using the supplied server release pose. A repeated
     * release, an early tap, a missing charge and a cooldown release all fire nothing.
     */
    public Result release(UUID caster, long nowTick,
                          double originX, double originY, double originZ,
                          double directionX, double directionY, double directionZ) {
        Objects.requireNonNull(caster, "caster");
        if (active.containsKey(caster)) return Result.of(Outcome.DUPLICATE, 0L, null);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) {
            charging.remove(caster);
            return Result.of(Outcome.COOLDOWN, remaining, null);
        }
        Charge charge = charging.remove(caster);
        if (charge == null) return Result.of(Outcome.NO_CHARGE, 0L, null);
        long elapsed = nowTick - charge.pressTick();
        if (elapsed < spec.minChargeTicks()) return Result.of(Outcome.EARLY_TAP, 0L, null);

        double length = Math.sqrt(directionX * directionX + directionY * directionY + directionZ * directionZ);
        if (!(length > 0.0) || !Double.isFinite(length)) {
            return Result.of(Outcome.EARLY_TAP, 0L, null);
        }
        int heldTicks = LaserBeam.heldTicks(spec, charge.pressTick(), nowTick);
        long endTick = spec.endTickExclusive(nowTick);
        LaserCast cast = new LaserCast(caster, nowTick, endTick, heldTicks,
                LaserBeam.damage(spec, heldTicks),
                originX, originY, originZ,
                directionX / length, directionY / length, directionZ / length);
        active.put(caster, new Active(cast,
                new PulseGate(spec.pulseIntervalTicks(), nowTick, endTick)));
        readyAtTick.put(caster, saturatingAdd(nowTick, spec.cooldownTicks()));
        return Result.of(Outcome.FIRED, 0L, cast);
    }

    /**
     * Returns every pulse due this tick, at most one per active beam, in deterministic
     * (release tick, caster) order. A beam whose exclusive end has been reached is retired without a
     * pulse even if the caller skipped ticks.
     */
    public List<LaserPulse> tick(long nowTick) {
        if (active.isEmpty()) return List.of();
        List<LaserPulse> pulses = null;
        Iterator<Map.Entry<UUID, Active>> iterator = active.entrySet().iterator();
        while (iterator.hasNext()) {
            Active beam = iterator.next().getValue();
            if (beam.cast.endTickExclusive() <= nowTick) {
                iterator.remove();
                continue;
            }
            if (beam.gate.tryPulse(nowTick)) {
                if (pulses == null) pulses = new ArrayList<>(2);
                pulses.add(new LaserPulse(beam.cast, nowTick));
            }
        }
        if (pulses == null) return List.of();
        pulses.sort(Comparator.comparingLong((LaserPulse pulse) -> pulse.cast().releaseTick())
                .thenComparing(pulse -> pulse.cast().caster()));
        return List.copyOf(pulses);
    }

    /** Clears a held charge or an active beam; a release-committed cooldown is preserved. */
    public Result cancel(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        boolean removed = charging.remove(caster) != null;
        if (active.remove(caster) != null) removed = true;
        return removed ? Result.of(Outcome.CANCELLED, 0L, null) : Result.of(Outcome.NO_CHARGE, 0L, null);
    }

    /** World change, death, logout and stop: drops held and active beams without refunding cooldowns. */
    public void clearTransient() {
        charging.clear();
        active.clear();
    }

    /** Drops only this actor's transient state; the cooldown remains committed. */
    public void clearTransient(UUID caster) {
        charging.remove(caster);
        active.remove(caster);
    }

    public int activeCount() { return active.size(); }

    public int chargingCount() { return charging.size(); }

    public int trackedCooldowns() { return readyAtTick.size(); }

    /** The live beam for a caster, or {@code null}. Diagnostics and tests only. */
    public LaserCast activeCast(UUID caster) {
        Active beam = active.get(caster);
        return beam == null ? null : beam.cast;
    }

    /** Snapshot of every live beam, ordered by (release tick, caster) for stable per-tick work. */
    public List<LaserCast> activeCasts() {
        if (active.isEmpty()) return List.of();
        List<LaserCast> casts = new ArrayList<>(active.size());
        for (Active beam : active.values()) casts.add(beam.cast);
        casts.sort(Comparator.comparingLong(LaserCast::releaseTick).thenComparing(LaserCast::caster));
        return List.copyOf(casts);
    }

    private long cooldownRemaining(UUID caster, long nowTick) {
        Long readyAt = readyAtTick.get(caster);
        if (readyAt == null) return 0L;
        if (readyAt <= nowTick) {
            readyAtTick.remove(caster);
            return 0L;
        }
        return readyAt - nowTick;
    }

    private void pruneCooldowns(long nowTick) {
        readyAtTick.values().removeIf(readyAt -> readyAt <= nowTick);
    }

    private static long saturatingAdd(long nowTick, int ticks) {
        long readyAt = nowTick + ticks;
        return readyAt < nowTick ? Long.MAX_VALUE : readyAt;
    }
}
