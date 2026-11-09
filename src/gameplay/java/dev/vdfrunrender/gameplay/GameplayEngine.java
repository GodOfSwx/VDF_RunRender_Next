package dev.vdfrunrender.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Single-skill cooldown gate. The cooldown is committed before the action runs, so a nested or
 * repeated cast in the same tick cannot invoke the action twice. Game time is supplied by the
 * caller; this class has no clock of its own.
 */
public final class GameplayEngine {
    @FunctionalInterface
    public interface Action { Outcome apply(); }

    public enum Outcome { COOLDOWN, MISS, BLOCKED, DAMAGE_REJECTED, DAMAGE_APPLIED }

    public record Result(boolean accepted, Outcome outcome, long remainingCooldownTicks) {}

    private final StrikeSpec spec;
    private final Map<UUID, Long> readyAtTick = new HashMap<>();

    public GameplayEngine(StrikeSpec spec) { this.spec = Objects.requireNonNull(spec, "spec"); }

    public StrikeSpec spec() { return spec; }

    public Result cast(UUID caster, long nowTick, Action action) {
        Objects.requireNonNull(caster, "caster");
        Objects.requireNonNull(action, "action");
        prune(nowTick);
        Long readyAt = readyAtTick.get(caster);
        if (readyAt != null && readyAt > nowTick) {
            return new Result(false, Outcome.COOLDOWN, readyAt - nowTick);
        }
        readyAtTick.put(caster, saturatingAdd(nowTick, spec.cooldownTicks()));
        Outcome outcome = action.apply();
        if (outcome == null || outcome == Outcome.COOLDOWN) {
            throw new IllegalStateException("Strike action must return a cast outcome");
        }
        return new Result(true, outcome, 0L);
    }

    int trackedCooldowns() { return readyAtTick.size(); }

    private void prune(long nowTick) { readyAtTick.values().removeIf(readyAt -> readyAt <= nowTick); }

    private static long saturatingAdd(long nowTick, int ticks) {
        long readyAt = nowTick + ticks;
        return readyAt < nowTick ? Long.MAX_VALUE : readyAt;
    }
}
