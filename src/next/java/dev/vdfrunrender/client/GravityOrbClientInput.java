package dev.vdfrunrender.client;

import dev.vdfrunrender.network.GravityOrbPayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client physical-key boundary for the gravity orb.
 *
 * <p>Structurally this mirrors {@code ChargedOrbClientInput}, with one deliberate difference: it
 * sends no aim. The press carries an action and a correlation id, the release carries the same id,
 * and nothing else. The server derives the direction from the player's live view vector every tick,
 * so the client cannot aim this skill by lying in a packet.
 *
 * <p>Each fresh press gets a new correlation id. A delayed release for an older press therefore
 * cannot consume a newer charge — the id will not match and the server reports a duplicate.
 *
 * <p>Local cancellation (screen, focus loss, world change) hides the local state immediately rather
 * than waiting for the server. The charge is server-authoritative, so a packet in flight is
 * irrelevant to whether the player is still charging.
 */
public final class GravityOrbClientInput {
    /**
     * Charge window mirrored from {@code GravityOrbSpec.PROTOTYPE}. Duplicated deliberately: the
     * gameplay module has no client access, and the HUD needs the numbers before any server status
     * arrives. A mismatch would only make the bar's pacing slightly off — never the real damage,
     * which the server computes from its own count.
     */
    private static final int MIN_CHARGE_TICKS = 8;
    private static final int MAX_CHARGE_TICKS = 40;
    private static final double MILLIS_PER_TICK = 50.0;

    private static Object world;
    private static boolean held;
    private static boolean latched;
    private static int nextCorrelationId = 1;
    private static int activeCorrelationId;
    private static long pressedAtMillis;

    private GravityOrbClientInput() {}

    /**
     * Called once per client tick by {@code VdfRunRenderClient}. Kept public because the activation
     * key dispatcher lives in the same package but needs to drive this from the hub as well as from
     * the dedicated binding.
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level != world) {
            world = minecraft.level;
            if (held) send(minecraft, GravityOrbPayloads.Action.CANCEL, activeCorrelationId);
            held = false;
            latched = false;
            activeCorrelationId = 0;
            return;
        }

        boolean physical = SkillActivationInput.isDownFor("gravity_orb", null);
        boolean eligible = minecraft.level != null
                && minecraft.player != null
                && minecraft.screen == null
                && minecraft.isWindowActive();

        if (!eligible) {
            if (held) send(minecraft, GravityOrbPayloads.Action.CANCEL, activeCorrelationId);
            held = false;
            latched = true;
            return;
        }

        if (!physical) {
            latched = false;
            if (held) {
                send(minecraft, GravityOrbPayloads.Action.RELEASE, activeCorrelationId);
            }
            held = false;
            return;
        }

        if (!held && !latched) {
            int correlationId = nextCorrelationId();
            held = send(minecraft, GravityOrbPayloads.Action.START, correlationId);
            pressedAtMillis = held ? System.currentTimeMillis() : 0L;
            activeCorrelationId = held ? correlationId : 0;
        }
    }

    /** True while this skill holds a server-acknowledged charge; read by the HUD. */
    static boolean isCharging() {
        return held;
    }

    /**
     * Local charge fraction in {@code [0, 1]}, measured from the frame the press was sent.
     *
     * <p>This is a display value only. The server counts held ticks from the press it accepted, so a
     * lagging client can be off by the round-trip time. The launched damage and radius always come
     * from the server's count, never from this.
     */
    static float chargeProgress() {
        if (!held || pressedAtMillis == 0L) return 0.0F;
        long elapsed = System.currentTimeMillis() - pressedAtMillis;
        float fraction = elapsed / (float) (MAX_CHARGE_TICKS * MILLIS_PER_TICK);
        return fraction < 0.0F ? 0.0F : Math.min(1.0F, fraction);
    }

    /** True once a release would be admitted rather than rejected as an early tap. */
    static boolean ready() {
        if (!held || pressedAtMillis == 0L) return false;
        return System.currentTimeMillis() - pressedAtMillis >= MIN_CHARGE_TICKS * MILLIS_PER_TICK;
    }

    /** Where the minimum-hold marker sits along the bar, in {@code [0, 1]}. */
    static float minimumProgress() {
        return MIN_CHARGE_TICKS / (float) MAX_CHARGE_TICKS;
    }

    /** The correlation id of the live charge, or zero. */
    static int activeCorrelationId() {
        return activeCorrelationId;
    }

    /** Death or world unload: never leave stale local state. */
    public static void clearLocal() {
        held = false;
        activeCorrelationId = 0;
    }

    private static int nextCorrelationId() {
        int id = nextCorrelationId++;
        if (nextCorrelationId <= 0) nextCorrelationId = 1;
        return id <= 0 ? 1 : id;
    }

    private static boolean send(Minecraft minecraft, GravityOrbPayloads.Action action, int correlationId) {
        if (correlationId <= 0 && action != GravityOrbPayloads.Action.CANCEL) return false;
        if (minecraft.getConnection() == null) return false;
        if (!minecraft.getConnection().hasChannel(GravityOrbPayloads.Input.TYPE)) return false;
        PacketDistributor.sendToServer(new GravityOrbPayloads.Input(action, correlationId));
        return true;
    }
}
