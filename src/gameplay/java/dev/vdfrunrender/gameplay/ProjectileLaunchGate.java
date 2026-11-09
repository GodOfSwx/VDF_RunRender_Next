package dev.vdfrunrender.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-server launch admission for the explosive projectile: a cooldown that is independent from
 * strike/sweep cooldowns, and a hard cap on simultaneously active flights. The caller owns game
 * time and must call {@link #finish()} exactly once per admitted flight that retires.
 *
 * <p>A repeated input inside the cooldown is rejected without changing state. The cooldown is
 * committed before the caller starts the flight, so two packets in the same tick cannot launch
 * twice. {@link #trackedCooldowns()} is bounded by the number of players that have launched and is
 * pruned on later admissions; server stop discards the whole gate.
 */
public final class ProjectileLaunchGate {
    private final int cooldownTicks;
    private final int maxActive;
    private final Map<UUID, Long> readyAtTick = new HashMap<>();
    private int active;

    public ProjectileLaunchGate(int cooldownTicks, int maxActive) {
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (maxActive < 1) throw new IllegalArgumentException("maxActive must be positive");
        this.cooldownTicks = cooldownTicks;
        this.maxActive = maxActive;
    }

    /**
     * Admits at most one launch per owner per cooldown window and never more than the active cap.
     * Returns false without side effects when the owner is cooling down or the cap is reached.
     */
    public boolean begin(UUID owner, long nowTick) {
        Objects.requireNonNull(owner, "owner");
        prune(nowTick);
        Long readyAt = readyAtTick.get(owner);
        if (readyAt != null && readyAt > nowTick) return false;
        if (active >= maxActive) return false;
        readyAtTick.put(owner, saturatingAdd(nowTick, cooldownTicks));
        active++;
        return true;
    }

    /** Releases one active slot. Idempotent-safe for an already empty gate (never goes negative). */
    public void finish() {
        if (active > 0) active--;
    }

    public int active() { return active; }

    public int trackedCooldowns() { return readyAtTick.size(); }

    /** Drops every expired cooldown; called by the volley each server tick so map size stays bounded. */
    public void pruneExpired(long nowTick) {
        prune(nowTick);
    }

    private void prune(long nowTick) {
        readyAtTick.values().removeIf(readyAt -> readyAt <= nowTick);
    }

    private static long saturatingAdd(long nowTick, int ticks) {
        long readyAt = nowTick + ticks;
        return readyAt < nowTick ? Long.MAX_VALUE : readyAt;
    }
}
