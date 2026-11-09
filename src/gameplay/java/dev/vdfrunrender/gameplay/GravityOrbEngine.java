package dev.vdfrunrender.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-server gravity-orb state: one held charge per player, a cooldown committed only by an admitted
 * launch, and a <em>live</em> aim direction.
 *
 * <p>This is the deliberate difference from {@link ChargedOrbEngine}: the charged orb freezes the
 * look vector at press time, which is correct for a throw that cannot be steered. The gravity orb
 * is a sustained channel that a player aims while holding, so {@link #updateAim} replaces the
 * direction every tick. The server remains authoritative: {@link #release} returns whatever aim the
 * server last accepted, never a value the client supplies together with the release packet.
 *
 * <p>The aim update is rate-limited to at most once per tick. Without that, a client could send
 * many aim packets in one tick and the last one would win arbitrarily, which makes the launch
 * direction non-deterministic for the same input.
 *
 * <p>A rejected aim update (zero length, non-finite, or no live charge) keeps the previous valid
 * direction rather than clearing it: a single bad interpolation frame must not make the launch
 * direction undefined.
 */
public final class GravityOrbEngine {
    public enum Outcome {
        CHARGING, READY, COOLDOWN, EARLY_TAP, DUPLICATE, NO_CHARGE, CANCELLED, INTERRUPTED
    }

    /** A normalised-or-normalisable look direction. Immutable so a caller cannot mutate a stored aim. */
    public record Aim(double x, double y, double z) {
        public Aim {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("aim must be finite");
            if (!(x * x + y * y + z * z > 1.0e-18))
                throw new IllegalArgumentException("aim must be non-zero");
        }

        /** Unit-length copy. {@link #Aim} itself stores the raw vector so callers are not surprised. */
        public Aim normalised() {
            double inverse = 1.0 / Math.sqrt(x * x + y * y + z * z);
            return new Aim(x * inverse, y * inverse, z * inverse);
        }
    }

    /** {@code heldTicks} is meaningful only for {@link Outcome#READY}. */
    public record Result(boolean accepted, Outcome outcome, long remainingTicks, int heldTicks,
                         int correlationId) {}

    private static final class Charge {
        final long pressTick;
        final int correlationId;
        Aim aim;
        long lastAimTick = Long.MIN_VALUE;
        int aimUpdates;

        Charge(long pressTick, int correlationId, Aim aim) {
            this.pressTick = pressTick;
            this.correlationId = correlationId;
            this.aim = aim.normalised();
        }
    }

    private final GravityOrbSpec spec;
    private final Map<UUID, Charge> charging = new HashMap<>();
    private final Map<UUID, Long> readyAtTick = new HashMap<>();
    private final Map<UUID, Aim> released = new HashMap<>();

    public GravityOrbEngine(GravityOrbSpec spec) {
        this.spec = Objects.requireNonNull(spec, "spec");
    }

    public GravityOrbSpec spec() { return spec; }

    /** Admits a held charge unless the player is cooling down or already charging. */
    public Result press(UUID caster, long nowTick, int correlationId, Aim aim) {
        Objects.requireNonNull(caster, "caster");
        Objects.requireNonNull(aim, "aim");
        pruneCooldowns(nowTick);
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) return new Result(false, Outcome.COOLDOWN, remaining, 0, correlationId);
        if (charging.containsKey(caster)) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, correlationId);
        }
        charging.put(caster, new Charge(nowTick, correlationId, aim));
        return new Result(true, Outcome.CHARGING, 0L, 0, correlationId);
    }

    /**
     * Replaces the aim of a live charge. Returns {@code true} when the new direction was accepted.
     *
     * <p>At most one update is accepted per server tick; a second update in the same tick is
     * rejected so the stored aim does not depend on packet arrival order within a tick.
     */
    public boolean updateAim(UUID caster, long nowTick, Aim aim, long aimTick) {
        Objects.requireNonNull(caster, "caster");
        if (aim == null) return false;
        Charge charge = charging.get(caster);
        if (charge == null) return false;
        if (aimTick < charge.pressTick) return false;
        if (charge.lastAimTick != Long.MIN_VALUE && aimTick <= charge.lastAimTick) {
            return false;
        }
        charge.aim = aim.normalised();
        charge.lastAimTick = aimTick;
        charge.aimUpdates++;
        return true;
    }

    /** The aim that a release would currently use; the press-time aim if never updated. */
    public Aim releasedAim(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.get(caster);
        if (charge != null) return charge.aim;
        Aim last = released.get(caster);
        return last == null ? null : last;
    }

    /** How many aim updates were accepted for the current charge; diagnostics only. */
    public int aimUpdateCount(UUID caster) {
        Charge charge = charging.get(caster);
        return charge == null ? 0 : charge.aimUpdates;
    }

    /**
     * Held ticks for a live charge, clamped to the spec window. Returns zero when there is no
     * charge. The runtime needs this every tick to size the pull radius, and the press tick is
     * private, so exposing the clamped count is what keeps the two in sync without duplicating the
     * clamp rule at the call site.
     */
    public int heldTicks(UUID caster, long nowTick) {
        Charge charge = charging.get(caster);
        if (charge == null) return 0;
        long elapsed = nowTick - charge.pressTick;
        return (int) Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), elapsed));
    }

    /**
     * Validates and consumes the held charge at its correlation id. The returned
     * {@link Outcome#READY} carries the server-counted held ticks and the final aim is retained for
     * {@link #releasedAim}. An early tap commits nothing.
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
        if (charge.correlationId != correlationId) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, charge.correlationId);
        }
        long remaining = cooldownRemaining(caster, nowTick);
        if (remaining > 0) {
            charging.remove(caster);
            return new Result(false, Outcome.COOLDOWN, remaining, 0, charge.correlationId);
        }
        charging.remove(caster);
        long elapsed = nowTick - charge.pressTick;
        if (elapsed < spec.minChargeTicks()) {
            return new Result(false, Outcome.EARLY_TAP, 0L, 0, charge.correlationId);
        }
        int heldTicks = (int) Math.max(spec.minChargeTicks(),
                Math.min(spec.maxChargeTicks(), elapsed));
        released.put(caster, charge.aim);
        return new Result(true, Outcome.READY, 0L, heldTicks, charge.correlationId);
    }

    /** Commits the independent cooldown. Only an admitted launch may call this. */
    public void commitLaunch(UUID caster, long nowTick) {
        Objects.requireNonNull(caster, "caster");
        readyAtTick.put(caster, saturatingAdd(nowTick, spec.cooldownTicks()));
        released.remove(caster);
    }

    /** Interrupts a held charge. An already launched orb is not recallable. */
    public Result interrupt(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.remove(caster);
        released.remove(caster);
        return charge == null
                ? new Result(false, Outcome.NO_CHARGE, 0L, 0, 0)
                : new Result(true, Outcome.INTERRUPTED, 0L, 0, charge.correlationId);
    }

    /** Clears a held charge when the matching press asks for it. */
    public Result cancel(UUID caster, int correlationId) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.get(caster);
        if (charge == null) return new Result(false, Outcome.NO_CHARGE, 0L, 0, correlationId);
        if (charge.correlationId != correlationId) {
            return new Result(false, Outcome.DUPLICATE, 0L, 0, correlationId);
        }
        charging.remove(caster);
        released.remove(caster);
        return new Result(true, Outcome.CANCELLED, 0L, 0, correlationId);
    }

    /** Drops expired cooldowns so the per-server map stays bounded; call once per server tick. */
    public void tick(long nowTick) {
        pruneCooldowns(nowTick);
    }

    /** Death, logout, respawn or dimension change: drops the held charge without refunding. */
    public Result clearTransient(UUID caster) {
        Objects.requireNonNull(caster, "caster");
        Charge charge = charging.remove(caster);
        released.remove(caster);
        return charge == null
                ? new Result(false, Outcome.NO_CHARGE, 0L, 0, 0)
                : new Result(true, Outcome.CANCELLED, 0L, 0, charge.correlationId);
    }

    /** World loss with no player event: every held charge is stale. Cooldowns are preserved. */
    public void clearTransient() {
        charging.clear();
        released.clear();
    }

    public boolean isCharging(UUID caster) { return charging.containsKey(caster); }

    public int chargingCount() { return charging.size(); }

    private long cooldownRemaining(UUID caster, long nowTick) {
        Long readyAt = readyAtTick.get(caster);
        return readyAt == null || readyAt <= nowTick ? 0L : readyAt - nowTick;
    }

    private void pruneCooldowns(long nowTick) {
        readyAtTick.values().removeIf(readyAt -> readyAt <= nowTick);
    }

    private static long saturatingAdd(long nowTick, int ticks) {
        long readyAt = nowTick + ticks;
        return readyAt < nowTick ? Long.MAX_VALUE : readyAt;
    }
}
