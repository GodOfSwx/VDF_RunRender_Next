package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.gameplay.ChargedOrbEngine;
import dev.vdfrunrender.gameplay.ChargedOrbSpec;
import dev.vdfrunrender.gameplay.ProjectileTuning;
import dev.vdfrunrender.network.ChargedOrbPayloads;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.UUID;

/**
 * Server-thread entry point for the K-key charged explosive orb. The client sends only START,
 * RELEASE and CANCEL transitions plus the correlation id of the press it belongs to; the server owns
 * the charge clock, the release pose (eye position and full view direction including pitch), the
 * flight, the charged tuning and the blast.
 *
 * <p>The K cooldown is committed only after {@link ProjectileRuntime#launch} admits the orb, so a
 * rejected launch (active cap) never locks the key and an early release or an interrupted charge
 * never costs a cooldown. An orb that was already launched is owned by the K volley and is never
 * recalled by later damage, knockback, logout or movement.
 */
public final class ChargedOrbRuntime {
    /** A single damage event at or above this actual health loss interrupts a held charge. */
    public static final double INTERRUPT_DAMAGE_THRESHOLD = 4.0;

    private static final Component EARLY_TAP = Component.translatable("skill.vdfrunrender.orb.early_tap");

    private ChargedOrbRuntime() {}

    /** Handles one client K transition for {@code player}; safe against repeated or stale packets. */
    public static void input(ServerPlayer player, ChargedOrbPayloads.Action action, int correlationId) {
        if (action == null || player == null) return;
        if (!ChargedOrbPayloads.validInputCorrelationId(correlationId)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        ChargedOrbSessions.Session session = ChargedOrbSessions.session(server);
        long now = GameplaySessions.now(server);
        switch (action) {
            case START -> start(player, session, now, correlationId);
            case RELEASE -> release(player, session, now, correlationId);
            case CANCEL -> cancel(player, session, correlationId);
        }
    }

    private static void start(ServerPlayer player, ChargedOrbSessions.Session session, long now,
                              int correlationId) {
        if (!alive(player)) return;
        ChargedOrbEngine.Result result = session.engine().press(player.getUUID(), now, correlationId);
        if (result.accepted()) {
            status(player, ChargedOrbPayloads.Status.started(correlationId,
                    session.engine().spec().minChargeTicks(), session.engine().spec().maxChargeTicks()));
        } else if (result.outcome() == ChargedOrbEngine.Outcome.COOLDOWN) {
            // An explicit rejection is also the prompt that no bar should remain; a rejected packet
            // never starts a new charge, so this cannot spam an active bar.
            status(player, ChargedOrbPayloads.Status.stopped(correlationId));
            player.displayClientMessage(Component.translatable("skill.vdfrunrender.orb.cooldown",
                    result.remainingTicks()), true);
        } else {
            status(player, ChargedOrbPayloads.Status.stopped(correlationId));
        }
    }

    private static void release(ServerPlayer player, ChargedOrbSessions.Session session, long now,
                                int correlationId) {
        UUID owner = player.getUUID();
        if (!alive(player)) {
            drop(player, session, owner);
            return;
        }
        ChargedOrbEngine engine = session.engine();
        ChargedOrbEngine.Result result = engine.release(owner, now, correlationId);
        if (!result.accepted()) {
            // Release, reject and cooldown all hide the bar for this correlation id.
            status(player, ChargedOrbPayloads.Status.stopped(correlationId));
            if (result.outcome() == ChargedOrbEngine.Outcome.EARLY_TAP) {
                player.displayClientMessage(EARLY_TAP, true);
            } else if (result.outcome() == ChargedOrbEngine.Outcome.COOLDOWN) {
                player.displayClientMessage(Component.translatable(
                        "skill.vdfrunrender.orb.cooldown", result.remainingTicks()), true);
            }
            return;
        }

        ChargedOrbSpec spec = engine.spec();
        ServerLevel level = player.serverLevel();
        Vec3 origin = player.getEyePosition();
        Vec3 direction = player.getViewVector(1.0F);
        ProjectileTuning tuning = spec.tuningFor(result.heldTicks());
        ProjectileRuntime.Launch launch;
        try {
            launch = ProjectileRuntime.launch(session.volley(), player.getServer(), level, owner,
                    origin, direction, tuning);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF charged orb launch failed for {}", owner, failure);
            status(player, ChargedOrbPayloads.Status.stopped(correlationId));
            return;
        }
        if (!launch.admitted()) {
            // No cooldown: admission, not release, commits it.
            status(player, ChargedOrbPayloads.Status.stopped(correlationId));
            player.displayClientMessage(Component.translatable("skill.vdfrunrender.orb.rejected"), true);
            return;
        }
        engine.commitLaunch(owner, now);
        status(player, ChargedOrbPayloads.Status.stopped(correlationId));
        VdfRunRenderMod.LOGGER.debug("Charged orb launch owner={} held={} damage={} radius={}",
                owner, result.heldTicks(), tuning.damage(), tuning.radiusBlocks());
    }

    private static void cancel(ServerPlayer player, ChargedOrbSessions.Session session,
                               int correlationId) {
        ChargedOrbEngine.Result result = session.engine().cancel(player.getUUID(), correlationId);
        if (result.accepted()) status(player, ChargedOrbPayloads.Status.stopped(correlationId));
    }

    /** Interrupts a held charge after a qualifying damage event. Never recalls a launched orb. */
    public static void interrupt(ServerPlayer player) {
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        ChargedOrbSessions.Session session = ChargedOrbSessions.session(server);
        ChargedOrbEngine.Result result = session.engine().interrupt(player.getUUID());
        // Accepted only for an existing charge, so repeat callbacks cannot duplicate the cancel.
        if (result.accepted()) status(player, ChargedOrbPayloads.Status.stopped(result.correlationId()));
    }

    /** Advances the orb volley once per server tick and prunes the K cooldown map. */
    public static void tick(MinecraftServer server) {
        ChargedOrbSessions.Session session = ChargedOrbSessions.session(server);
        session.engine().tick(GameplaySessions.now(server));
        ProjectileRuntime.tickVolley(server, session.volley());
    }

    /** Death, logout, respawn and dimension change: drop the held charge and its HUD bar. */
    public static void clearTransient(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        drop(player, ChargedOrbSessions.session(player.getServer()), player.getUUID());
    }

    /** World change without a player event: every held charge and bar is stale. */
    public static void clearTransient(MinecraftServer server) {
        if (server == null) return;
        ChargedOrbSessions.Session session = ChargedOrbSessions.session(server);
        session.engine().clearTransient();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            status(player, ChargedOrbPayloads.Status.clearAll());
        }
    }

    public static void serverStopped(MinecraftServer server) {
        ChargedOrbSessions.serverStopped(server);
    }

    private static void drop(ServerPlayer player, ChargedOrbSessions.Session session, UUID owner) {
        ChargedOrbEngine.Result result = session.engine().clearTransient(owner);
        if (result.accepted()) status(player, ChargedOrbPayloads.Status.stopped(result.correlationId()));
    }

    private static boolean alive(ServerPlayer player) {
        return !player.isRemoved() && player.isAlive() && !player.isSpectator();
    }

    private static void status(ServerPlayer player, ChargedOrbPayloads.Status status) {
        try {
            if (player.connection.hasChannel(ChargedOrbPayloads.Status.TYPE)) {
                PacketDistributor.sendToPlayer(player, status);
            }
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF charged orb status delivery failed for {}",
                    player.getUUID(), failure);
        }
    }
}
