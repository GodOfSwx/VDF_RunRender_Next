package dev.vdfrunrender.client;

import dev.vdfrunrender.network.ChargedOrbPayloads;

/**
 * Owner-only client mirror of the server-accepted K charge. It holds no authoritative charge: the
 * server sends STARTED with the accepted correlation id and the charge window, and this class only
 * remembers when that status arrived so the HUD can animate locally.
 *
 * <p>Staleness rules are explicit. A STARTED is accepted only when it matches the live pending press
 * declared by {@link #expectStart(int)} in the current client session, so a delayed STARTED from an
 * older press, a retired press or a previous world is rejected outright. A duplicate STARTED for the
 * already-visible charge is ignored so it cannot restart local progress. A STOPPED retires the pending
 * or active id, so a STARTED that arrives after it cannot restore the bar; a STOPPED for an unrelated
 * older id leaves the current bar alone. {@link #resetWorld()} drops everything.
 */
public final class ChargedOrbHudState {
    private static int correlationId = ChargedOrbPayloads.Status.CLEAR_ALL;
    private static int expectedStartId = ChargedOrbPayloads.Status.CLEAR_ALL;
    private static int minChargeTicks;
    private static int maxChargeTicks;
    private static long startedAtMillis;
    private static boolean visible;

    private ChargedOrbHudState() {}

    /**
     * Declares the correlation id of the START this client just sent. Only a server STARTED for that
     * exact press may show the bar, so a delayed STARTED from an older press or a previous world is
     * rejected outright even after the local state was reset. Non-positive ids are never valid input
     * ids (the negative sentinel belongs to server status only) and are ignored.
     */
    public static void expectStart(int correlationId) {
        if (correlationId <= 0) return;
        expectedStartId = correlationId;
    }

    /** Applies one owner-only status. Returns true when the visible bar changed. */
    public static boolean apply(ChargedOrbPayloads.Status status) {
        if (status == null) return false;
        if (status.action() == ChargedOrbPayloads.StatusAction.STARTED) {
            int id = status.correlationId();
            if (id <= 0 || id != expectedStartId) return false;
            if (status.maxChargeTicks() <= 0 || status.minChargeTicks() < 0
                    || status.minChargeTicks() > status.maxChargeTicks()) return false;
            if (visible && id == correlationId) return false; // duplicate: never restart progress
            correlationId = id;
            minChargeTicks = status.minChargeTicks();
            maxChargeTicks = status.maxChargeTicks();
            startedAtMillis = System.currentTimeMillis();
            visible = true;
            return true;
        }
        int id = status.correlationId();
        if (id == ChargedOrbPayloads.Status.CLEAR_ALL) {
            boolean changed = visible;
            resetWorld();
            return changed;
        }
        if (id == correlationId) {
            boolean changed = visible;
            clear();
            correlationId = ChargedOrbPayloads.Status.CLEAR_ALL;
            expectedStartId = ChargedOrbPayloads.Status.CLEAR_ALL;
            return changed;
        }
        if (id == expectedStartId) {
            // The pending press was rejected or consumed before it was accepted; retire it so a
            // STARTED still in flight cannot show the bar afterwards.
            expectedStartId = ChargedOrbPayloads.Status.CLEAR_ALL;
        }
        return false;
    }

    /**
     * Menu, focus loss, death, release or world change: the local bar must never linger, and a STARTED
     * still in flight for the abandoned press must not be able to show it afterwards.
     */
    public static void hide() {
        clear();
        correlationId = ChargedOrbPayloads.Status.CLEAR_ALL;
        expectedStartId = ChargedOrbPayloads.Status.CLEAR_ALL;
    }

    /** Drops the bar and both ids so an old world's status cannot match a new press. */
    public static void resetWorld() {
        hide();
    }

    public static boolean visible() { return visible; }

    public static int correlationId() { return correlationId; }

    public static int minChargeTicks() { return minChargeTicks; }

    public static int maxChargeTicks() { return maxChargeTicks; }

    public static long startedAtMillis() { return startedAtMillis; }

    /** Display-only progress in {@code [0, 1]}; never used as gameplay input. */
    public static float progress(long nowMillis) {
        if (!visible || maxChargeTicks <= 0) return 0.0F;
        long elapsedTicks = (nowMillis - startedAtMillis) / 50L;
        if (elapsedTicks <= 0) return 0.0F;
        if (elapsedTicks >= maxChargeTicks) return 1.0F;
        return elapsedTicks / (float) maxChargeTicks;
    }

    public static boolean ready(long nowMillis) {
        if (!visible) return false;
        long elapsedTicks = (nowMillis - startedAtMillis) / 50L;
        return elapsedTicks >= minChargeTicks;
    }

    private static void clear() {
        visible = false;
        minChargeTicks = 0;
        maxChargeTicks = 0;
        startedAtMillis = 0L;
    }
}
