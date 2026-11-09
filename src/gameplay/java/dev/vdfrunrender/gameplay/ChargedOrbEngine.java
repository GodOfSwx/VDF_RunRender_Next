package dev.vdfrunrender.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-server K-key charged-orb state: one held charge per player, a per-player cooldown that is
 * committed only by an admitted launch, and explicit interruption of a <em>held</em> charge.
 *
 * <p>The caller owns the authoritative server tick. {@link #release} validates the minimum hold and
 * consumes the charge, but it does not start a flight and does not commit the cooldown: the runtime
 * performs admission through {@link ProjectileVolley} first and calls {@link #commitLaunch} only when
 * that launch was accepted. A rejected admission therefore leaves no cooldown behind.
 *
 * <p>{@link #interrupt} only ever removes a held charge. A projectile that was already launched is
 * owned by the volley and is never recalled here, so damage or knockback cannot cancel a shot that
 * was admitted earlier in the same tick.
 *
 * <p>A release or cancel carrying the correlation id of an older press is a no-op, so a delayed
 * client transition cannot consume a newer charge.
 */
public final class ChargedOrbEngine {
    public enum Outcome {
        CHARGING, READY, COOLDOWN, EARLY_TAP, DUPLICATE, NO_CHARGE, CANCELLED, INTERRUPTED
    }

    /** {@code heldTicks} is meaningful only for {@link Outcome#READY}. */
    public record Result(boolean accepted, Outcome outcome, long remainingTicks, int heldTicks,
                         int correlationId) {}

    private record Charge(long pressTick, int correlationId) {}

    private final ChargedOrbSpec spec;
    private final Map<UUID, Charge> charging = new HashMap<>();
    private final Map<UUID, Long> readyAtTick = new HashMap<>();

    public ChargedOrbEngine(ChargedOrbSpec spec) {
        this.spec = Objects.requireNonNull(spec, "spec");
    }

    public ChargedOrbSpec spec() { return spec; }

    /** Admits a held charge unless the player is cooling down or already charging. */
    public Result press(UUID caster, long nowTick, int correlationId) {
        Objects.requireNonNull(caster, "caster");
        pruneCooldowns(nowTick);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) return new Result(false, Outcome.COOLDOWN, remaining, 0, correlationId);
        if (charging.containsKey(caster)) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, correlationId);
        }
        charging.put(caster, new Charge(nowTick, correlationId));
        return new Result(true, Outcome.CHARGING, 0L, 0, correlationId);
    }

    /**
     * Validates and consumes the held charge at its correlation id. The returned {@link Outcome#READY}
     * carries the server-counted held ticks; the runtime must launch and then call
     * {@link #commitLaunch}. An early tap commits nothing. A repeated release finds no charge.
     */
    public Result release(UUID caster, long nowTick, int correlationId) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.get(caster);
        if (charge == null) {
            long remaining = cooldownRemaining(caster, nowTick);
            return remaining > 0
                    ? new Result(false, Outcome.COOLDOWN, remaining, 0, correlationId)
                    : new Result(false, Outcome.NO_CHARGE, 0L, 0, correlationId);
        }
        if (charge.correlationId() != correlationId) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, charge.correlationId());
        }
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) {
            charging.remove(caster);
            return new Result(false, Outcome.COOLDOWN, remaining, 0, charge.correlationId());
        }
        charging.remove(caster);
        long elapsed = nowTick - charge.pressTick();
        if (elapsed < spec.minChargeTicks()) {
            return new Result(false, Outcome.EARLY_TAP, 0L, 0, charge.correlationId());
        }
        int heldTicks = ChargedOrbCharge.heldTicks(spec, charge.pressTick(), nowTick);
        return new Result(true, Outcome.READY, 0L, heldTicks, charge.correlationId());
    }

    /** Commits the independent K cooldown. Only an admitted launch may call this. */
    public void commitLaunch(UUID caster, long nowTick) {
        Objects.requireNonNull(caster, "caster");
        readyAtTick.put(caster, saturatingAdd(nowTick, spec.cooldownTicks()));
    }

    /**
     * Interrupts a held charge. An already launched orb is not recallable and is unaffected.
     * Returns an accepted {@link Outcome#INTERRUPTED} only when a charge existed, so repeated
     * damage or knockback callbacks cannot send duplicate HUD cancellations.
     */
    public Result interrupt(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.remove(caster);
        return charge == null
                ? new Result(false, Outcome.NO_CHARGE, 0L, 0, 0)
                : new Result(true, Outcome.INTERRUPTED, 0L, 0, charge.correlationId());
    }

    /** Clears a held charge when the matching press asks for it; never touches a launched orb. */
    public Result cancel(UUID caster, int correlationId) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.get(caster);
        if (charge == null) return new Result(false, Outcome.NO_CHARGE, 0L, 0, correlationId);
        if (charge.correlationId() != correlationId) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, correlationId);
        }
        charging.remove(caster);
        return new Result(true, Outcome.CANCELLED, 0L, 0, correlationId);
    }

    /** Drops expired cooldowns so the per-server map stays bounded; call once per server tick. */
    public void tick(long nowTick) {
        pruneCooldowns(nowTick);
    }

    /** Death, logout, respawn or dimension change: drops the held charge without refunding a cooldown. */
    public Result clearTransient(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.remove(caster);
        return charge == null
                ? new Result(false, Outcome.NO_CHARGE, 0L, 0, 0)
                : new Result(true, Outcome.CANCELLED, 0L, 0, charge.correlationId());
    }

    /** World loss with no player event: every held charge is stale. Cooldowns are preserved. */
    public void clearTransient() {
        charging.clear();
    }

    public boolean isCharging(UUID caster) { return charging.containsKey(caster); }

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
