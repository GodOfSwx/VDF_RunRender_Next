package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.gameplay.LaserCast;
import dev.vdfrunrender.gameplay.LaserEngine;
import dev.vdfrunrender.gameplay.LaserPulse;
import dev.vdfrunrender.gameplay.LaserSpec;
import dev.vdfrunrender.network.LaserPayloads;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.UUID;

/**
 * Server-thread entry point for the H sustained laser. The client only reports key transitions; the
 * server owns the charge clock, the release pose (origin, full view direction including pitch,
 * charge and damage), the pulse schedule, cutoff and damage.
 *
 * <p>One beam effect is started at release. Its {@code reach} parameter is updated for live cutoff
 * changes and it is stopped on cancellation; it is never replayed per damage pulse. Presentation
 * failures are contained and never skip damage.
 */
public final class LaserRuntime {
    private static final Component EARLY_TAP = Component.translatable("skill.vdfrunrender.laser.early_tap");
    private static final Component CANCELLED = Component.translatable("skill.vdfrunrender.laser.cancelled");

    private LaserRuntime() {}

    /** Handles one client input transition; safe against repeated, stale or spoofed packets. */
    public static void input(ServerPlayer player, LaserPayloads.Action action) {
        if (action == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        LaserSessions.Session session = LaserSessions.session(server);
        LaserEngine engine = session.engine();
        long now = GameplaySessions.now(server);
        switch (action) {
            case START -> {
                LaserEngine.Result result = engine.press(player.getUUID(), now);
                if (!result.accepted() && result.outcome() == LaserEngine.Outcome.COOLDOWN) {
                    player.displayClientMessage(Component.translatable("skill.vdfrunrender.laser.cooldown",
                            result.remainingTicks()), true);
                }
            }
            case RELEASE -> release(player, session, now);
            case CANCEL -> cancel(player, session, engine);
        }
    }

    private static void release(ServerPlayer player, LaserSessions.Session session, long now) {
        LaserEngine engine = session.engine();
        if (player.isRemoved() || !player.isAlive() || player.isSpectator()) {
            engine.clearTransient(player.getUUID());
            return;
        }
        var view = player.getViewVector(1.0F);
        var eye = player.getEyePosition();
        LaserEngine.Result result = engine.release(player.getUUID(), now,
                eye.x, eye.y, eye.z, view.x, view.y, view.z);
        if (!result.accepted()) {
            if (result.outcome() == LaserEngine.Outcome.COOLDOWN) {
                player.displayClientMessage(Component.translatable("skill.vdfrunrender.laser.cooldown",
                        result.remainingTicks()), true);
            } else if (result.outcome() == LaserEngine.Outcome.EARLY_TAP) {
                player.displayClientMessage(EARLY_TAP, true);
            }
            return;
        }
        LaserCast cast = result.cast();
        double initialReach = engine.spec().rangeBlocks();
        try {
            initialReach = LaserAdapter.measureReach(player.serverLevel(), player, cast, engine.spec());
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF laser cutoff probe failed for {}", cast.caster(), failure);
        }
        UUID beam = LaserAdapter.playBeam(player.serverLevel(), cast, initialReach);
        if (beam != null) session.beams().put(player.getUUID(), beam);
        VdfRunRenderMod.LOGGER.debug("Laser release caster={} tick={} held={} damage={}",
                cast.caster(), cast.releaseTick(), cast.heldTicks(), cast.damage());
    }

    private static void cancel(ServerPlayer player, LaserSessions.Session session, LaserEngine engine) {
        UUID caster = player.getUUID();
        if (engine.cancel(caster).accepted()) {
            stopBeam(player.serverLevel(), session, caster);
        } else {
            // A cancelled held charge has no beam, but a stale id must never outlive it.
            session.beams().remove(caster);
        }
    }

    /** Resolves every pulse due this tick; called from the existing server tick hook. */
    public static void tick(MinecraftServer server) {
        LaserSessions.Session session = LaserSessions.session(server);
        LaserEngine engine = session.engine();
        long now = GameplaySessions.now(server);
        List<LaserPulse> pulses = engine.tick(now);
        for (LaserPulse pulse : pulses) {
            LaserCast cast = pulse.cast();
            ServerPlayer caster = server.getPlayerList().getPlayer(cast.caster());
            if (caster == null || caster.isRemoved() || !caster.isAlive() || caster.isSpectator()) {
                drop(server, session, cast.caster());
                continue;
            }
            try {
                LaserAdapter.Shot shot = LaserAdapter.fire(caster.serverLevel(), caster, cast, engine.spec());
                LaserAdapter.updateBeamReach(caster.serverLevel(), session.beams().get(cast.caster()), shot.reach());
                VdfRunRenderMod.LOGGER.debug(
                        "Laser pulse caster={} tick={} reach={} eligible={} damaged={} rejected={}",
                        cast.caster(), pulse.pulseTick(), shot.reach(), shot.eligible(), shot.damaged(), shot.rejected());
            } catch (RuntimeException failure) {
                VdfRunRenderMod.LOGGER.warn("VDF laser pulse failed for {}", cast.caster(), failure);
            }
        }

        // Retire presentation bookkeeping for beams the engine expired this tick. The beam asset is
        // authored to the effect duration, so normal expiry needs no extra stop packet.
        if (!session.beams().isEmpty()) {
            session.beams().keySet().removeIf(caster -> engine.activeCast(caster) == null);
        }
    }

    private static void drop(MinecraftServer server, LaserSessions.Session session, UUID caster) {
        session.engine().clearTransient(caster);
        UUID beam = session.beams().remove(caster);
        ServerPlayer player = server.getPlayerList().getPlayer(caster);
        if (player != null) LaserAdapter.stopBeam(player.serverLevel(), beam);
    }

    private static void stopBeam(ServerLevel level, LaserSessions.Session session, UUID caster) {
        UUID beam = session.beams().remove(caster);
        LaserAdapter.stopBeam(level, beam);
    }

    /** Logout, death, respawn and dimension change: drop this actor's charge, beam and presentation. */
    public static void clearTransient(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        LaserSessions.Session session = LaserSessions.session(player.getServer());
        session.engine().clearTransient(player.getUUID());
        UUID beam = session.beams().remove(player.getUUID());
        LaserAdapter.stopBeam(player.serverLevel(), beam);
    }

    /** World change without a player event (level unloaded): every held charge and beam is stale. */
    public static void clearTransient(MinecraftServer server) {
        if (server == null) return;
        LaserSessions.Session session = LaserSessions.session(server);
        session.engine().clearTransient();
        for (UUID beam : session.beams().values()) {
            try {
                dev.vdfrunrender.api.ServerVfxPlayback.stop(server, beam);
            } catch (RuntimeException failure) {
                VdfRunRenderMod.LOGGER.warn("VDF laser stop failed for {}", beam, failure);
            }
        }
        session.beams().clear();
    }

    public static void serverStopped(MinecraftServer server) {
        if (server != null) LaserSessions.session(server).beams().clear();
        LaserSessions.serverStopped(server);
    }
}
