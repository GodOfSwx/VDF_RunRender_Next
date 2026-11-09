package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.gameplay.SweepCast;
import dev.vdfrunrender.gameplay.SweepEngine;
import dev.vdfrunrender.network.SweepPayloads;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * Server-thread entry point for the sweep. The client only reports key transitions; the server
 * owns charging, the contact schedule, target selection and damage.
 */
public final class SweepRuntime {
    private static final Component EARLY_TAP = Component.translatable("skill.vdfrunrender.sweep.early_tap");
    private static final Component CANCELLED = Component.translatable("skill.vdfrunrender.sweep.cancelled");

    private SweepRuntime() {}

    /** Handles one client input transition for {@code player}; safe against repeated packets. */
    public static void input(ServerPlayer player, SweepPayloads.Action action) {
        SweepEngine engine = SweepSessions.engine(player.getServer());
        long now = GameplaySessions.now(player.getServer());
        switch (action) {
            case START -> {
                SweepEngine.Result result = engine.press(player.getUUID(), now);
                if (!result.accepted() && result.outcome() == SweepEngine.Outcome.COOLDOWN) {
                    player.displayClientMessage(Component.translatable("skill.vdfrunrender.sweep.cooldown",
                            result.remainingTicks()), true);
                }
            }
            case RELEASE -> {
                SweepEngine.Result result = engine.release(player.getUUID(), now, player.getYRot());
                if (result.accepted()) return;
                if (result.outcome() == SweepEngine.Outcome.COOLDOWN) {
                    player.displayClientMessage(Component.translatable("skill.vdfrunrender.sweep.cooldown",
                            result.remainingTicks()), true);
                } else if (result.outcome() == SweepEngine.Outcome.EARLY_TAP) {
                    player.displayClientMessage(EARLY_TAP, true);
                }
            }
            case CANCEL -> {
                engine.cancel(player.getUUID());
            }
        }
    }

    /** Resolves every contact that is due this tick; called from the existing server tick hook. */
    public static void tick(MinecraftServer server) {
        SweepEngine engine = SweepSessions.engine(server);
        List<SweepCast> due = engine.tick(GameplaySessions.now(server));
        if (due.isEmpty()) return;
        for (SweepCast cast : due) {
            ServerPlayer caster = server.getPlayerList().getPlayer(cast.caster());
            if (caster == null || caster.isRemoved() || !caster.isAlive() || caster.isSpectator()) continue;
            SweepAdapter.ContactResult result = SweepAdapter.resolve(caster, cast, engine.spec());
            VdfRunRenderMod.LOGGER.debug(
                    "Sweep contact caster={} tick={} held={} eligible={} damaged={} rejected={}",
                    cast.caster(), cast.contactTick(), cast.heldTicks(),
                    result.eligible(), result.damaged(), result.rejected());
        }
    }

    /** Logout, death, respawn and dimension change: drop this actor's charge and pending contact. */
    public static void clearTransient(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        SweepSessions.engine(player.getServer()).clearTransient(player.getUUID());
    }

    /** World change without a player event (level unloaded): every pending contact is stale. */
    public static void clearTransient(MinecraftServer server) {
        if (server == null) return;
        SweepSessions.engine(server).clearTransient();
    }

    public static void serverStopped(MinecraftServer server) {
        SweepSessions.serverStopped(server);
    }
}
