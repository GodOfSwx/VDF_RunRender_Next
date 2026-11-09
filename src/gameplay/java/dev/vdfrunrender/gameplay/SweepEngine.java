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
 * Per-server sweep state machine: charge, one pending contact per player, and a per-player
 * cooldown committed at a valid release. Contacts are selected and removed at their due tick, so a
 * repeated tick, release or input can never resolve the same cast twice. No clock of its own.
 */
public final class SweepEngine {
    public enum Outcome { CHARGING, SCHEDULED, COOLDOWN, EARLY_TAP, DUPLICATE, NO_CHARGE, CANCELLED }

    public record Result(boolean accepted, Outcome outcome, long remainingTicks) {}

    private record Charge(long pressTick) {}

    private final SweepSpec spec;
    private final Map<UUID, Charge> charging = new HashMap<>();
    private final Map<UUID, SweepCast> pending = new HashMap<>();
    private final Map<UUID, Long> readyAtTick = new HashMap<>();

    public SweepEngine(SweepSpec spec) { this.spec = Objects.requireNonNull(spec, "spec"); }

    public SweepSpec spec() { return spec; }

    public Result press(UUID caster, long nowTick) {
        Objects.requireNonNull(caster, "caster");
        pruneCooldowns(nowTick);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) return new Result(false, Outcome.COOLDOWN, remaining);
        if (charging.containsKey(caster) || pending.containsKey(caster)) {
            return new Result(false, Outcome.DUPLICATE, 0L);
        }
        charging.put(caster, new Charge(nowTick));
        return new Result(true, Outcome.CHARGING, 0L);
    }

    public Result release(UUID caster, long nowTick, float yawDegrees) {
        Objects.requireNonNull(caster, "caster");
        if (pending.containsKey(caster)) return new Result(false, Outcome.DUPLICATE, 0L);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) {
            charging.remove(caster);
            return new Result(false, Outcome.COOLDOWN, remaining);
        }
        Charge charge = charging.remove(caster);
        if (charge == null) return new Result(false, Outcome.NO_CHARGE, 0L);
        long elapsed = nowTick - charge.pressTick();
        if (elapsed < spec.minChargeTicks()) {
            return new Result(false, Outcome.EARLY_TAP, 0L);
        }
        int heldTicks = SweepArc.heldTicks(spec, charge.pressTick(), nowTick);
        long contactTick = nowTick + spec.contactDelayTicks();
        pending.put(caster, new SweepCast(caster, nowTick, contactTick, heldTicks,
                SweepArc.damage(spec, heldTicks), yawDegrees));
        readyAtTick.put(caster, saturatingAdd(nowTick, spec.cooldownTicks()));
        return new Result(true, Outcome.SCHEDULED, 0L);
    }

    /** Clears a held charge or a scheduled contact; a release-committed cooldown is preserved. */
    public Result cancel(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge removedCharge = charging.remove(caster);
        SweepCast removedCast = pending.remove(caster);
        return removedCharge == null && removedCast == null
                ? new Result(false, Outcome.NO_CHARGE, 0L)
                : new Result(true, Outcome.CANCELLED, 0L);
    }

    /** Returns every cast whose contact tick is due, each exactly once, in deterministic order. */
    public List<SweepCast> tick(long nowTick) {
        if (pending.isEmpty()) return List.of();
        List<SweepCast> due = null;
        Iterator<Map.Entry<UUID, SweepCast>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            SweepCast cast = iterator.next().getValue();
            if (cast.contactTick() > nowTick) continue;
            if (due == null) due = new ArrayList<>(2);
            due.add(cast);
            iterator.remove();
        }
        if (due == null) return List.of();
        due.sort(Comparator.comparingLong(SweepCast::contactTick).thenComparing(SweepCast::caster));
        return List.copyOf(due);
    }

    /** World change, death, logout and stop: drops held/pending input without refunding cooldowns. */
    public void clearTransient() {
        charging.clear();
        pending.clear();
    }

    /** Drops only this actor's transient input; the cooldown remains committed. */
    public void clearTransient(UUID caster) {
        charging.remove(caster);
        pending.remove(caster);
    }

    public int pendingCount() { return pending.size(); }

    public int chargingCount() { return charging.size(); }

    public int trackedCooldowns() { return readyAtTick.size(); }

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
