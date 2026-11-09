package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.gameplay.GravityOrbEngine;
import dev.vdfrunrender.gameplay.GravityOrbPull;
import dev.vdfrunrender.gameplay.GravityOrbSpec;
import dev.vdfrunrender.gameplay.ProjectileTuning;
import dev.vdfrunrender.network.GravityOrbPayloads;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Server entry point for the gravity orb: charge lifecycle, per-tick pull, and the released blast.
 *
 * <p>The orb reuses the shared flight, retirement and blast code through
 * {@link ProjectileRuntime}, with its own effect id so the visible sphere is the gravity orb's
 * rather than the plain projectile's. It gets its own volley so its admission cap is independent of
 * the other skills'.
 *
 * <p>The pull runs on the server tick, not on a client animation: the entity motion that results is
 * the motion every client is told about. A client that lags sees late motion; it never sees
 * different motion.
 *
 * <p>Ordering per tick is fixed. The engine refreshes aim from the live server view vector first,
 * then the pull uses the radius for the resulting held-tick count. Reversing the two would pull with
 * a radius one tick stale, which is invisible at 20 Hz but makes the first tick of a charge pull
 * with the previous charge's radius.
 */
public final class GravityOrbRuntime {
    /** The gravity orb's own sphere and wake, distinct from the plain projectile's. */
    private static final ResourceLocation EFFECT = ResourceLocation.parse("vdfrunrender:gameplay/gravity_orb");

    private GravityOrbRuntime() {}

    /** Press, release and cancel, all keyed by the client's correlation id. */
    public static void input(ServerPlayer player, GravityOrbPayloads.Action action, int correlationId) {
        if (player == null || action == null) return;
        if (action != GravityOrbPayloads.Action.CANCEL
                && !GravityOrbPayloads.validInputCorrelationId(correlationId)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        GravityOrbSessions.Session session = GravityOrbSessions.session(server);
        long now = GameplaySessions.now(server);
        switch (action) {
            case START -> press(player, session, now, correlationId);
            case RELEASE -> release(player, session, now, correlationId);
            case CANCEL -> session.engine().cancel(player.getUUID(), correlationId);
        }
    }

    /** Called from the server tick hook once per tick. */
    public static void tick(MinecraftServer server) {
        if (server == null) return;
        long now = GameplaySessions.now(server);
        GravityOrbSessions.Session session = GravityOrbSessions.session(server);
        session.engine().tick(now);
        GravityOrbPullTicker.tick(server, now);
        ProjectileRuntime.tickVolley(server, session.volley());
    }

    public static void interrupt(ServerPlayer player) {
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        GravityOrbSessions.session(server).engine().interrupt(player.getUUID());
    }

    public static void clearTransient(ServerPlayer player) {
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        GravityOrbSessions.session(server).engine().clearTransient(player.getUUID());
    }

    public static void serverStopped(MinecraftServer server) {
        if (server == null) return;
        GravityOrbSessions.serverStopped(server);
    }

    private static void press(ServerPlayer player, GravityOrbSessions.Session session,
                              long now, int correlationId) {
        Vec3 view = player.getViewVector(1.0F);
        GravityOrbEngine.Aim aim;
        try {
            aim = new GravityOrbEngine.Aim(view.x, view.y, view.z);
        } catch (IllegalArgumentException degenerateView) {
            // A zero-length view vector cannot be aimed. Refusing the press is better than admitting
            // a charge whose launch direction would be undefined.
            return;
        }
        session.engine().press(player.getUUID(), now, correlationId, aim);
    }

    private static void release(ServerPlayer player, GravityOrbSessions.Session session,
                                long now, int correlationId) {
        UUID owner = player.getUUID();
        GravityOrbEngine engine = session.engine();
        GravityOrbEngine.Result result = engine.release(owner, now, correlationId);
        if (!result.accepted()) return;

        GravityOrbSpec spec = engine.spec();
        double damage = GravityOrbPull.damage(spec, result.heldTicks());
        double radius = GravityOrbPull.radius(spec, result.heldTicks());

        // The final aim is the one the server last refreshed from the player's view vector during
        // the hold, not anything the client supplies with the release packet.
        GravityOrbEngine.Aim aim = engine.releasedAim(owner);
        if (aim == null) return;

        ServerLevel level = player.serverLevel();
        Vec3 origin = player.getEyePosition().add(aim.x() * 1.2, aim.y() * 1.2, aim.z() * 1.2);
        Vec3 direction = new Vec3(aim.x(), aim.y(), aim.z());

        ProjectileTuning tuning = new ProjectileTuning(
                spec.flight(), 0, damage, radius, spec.maxActive(), true);

        ProjectileRuntime.Launch launch;
        try {
            launch = ProjectileRuntime.launchCustom(session.volley(), player.getServer(), level, owner,
                    origin, direction, tuning, EFFECT);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF gravity orb launch failed for {}", owner, failure);
            return;
        }
        if (!launch.admitted()) return;

        // Only an admitted launch commits the cooldown: admission, not release, is what makes the
        // skill cost the player anything.
        engine.commitLaunch(owner, now);
    }
}
