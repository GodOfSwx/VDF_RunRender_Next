package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.GravityOrbEngine;
import dev.vdfrunrender.gameplay.GravityOrbPull;
import dev.vdfrunrender.gameplay.GravityOrbSpec;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * Server tick for the gravity orb. Two responsibilities per tick, in this order:
 *
 * <ol>
 *   <li>refresh the aim of every held charge from the live look vector, so the player can track a
 *       moving target while charging;</li>
 *   <li>apply one pull step to nearby living entities while the charge is held.</li>
 * </ol>
 *
 * <p>The aim refresh uses the <em>server</em> player's view vector, not a client-supplied value.
 * That is what makes "aim updates continuously" a server-authoritative behaviour rather than an
 * honour-system one: a client that lies about where it is looking changes nothing.
 *
 * <p>The pull is skipped on the first tick of a charge so a press that is immediately cancelled
 * cannot nudge bystanders.
 */
final class GravityOrbPullTicker {
    private GravityOrbPullTicker() {}

    /**
     * Refreshes aim and applies pull for one server tick. Returns the number of entities pulled,
     * for diagnostics only.
     */
    static int tick(MinecraftServer server, long now) {
        GravityOrbSessions.Session session = GravityOrbSessions.session(server);
        GravityOrbEngine engine = session.engine();
        GravityOrbSpec spec = engine.spec();

        int pulled = 0;
        // Iterating the online player list rather than the engine's map keeps this allocation-free
        // in the common case where nobody is charging.
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            if (!engine.isCharging(id)) continue;

            Vec3 view = player.getViewVector(1.0F);
            try {
                engine.updateAim(id, now,
                        new GravityOrbEngine.Aim(view.x, view.y, view.z), now);
            } catch (IllegalArgumentException zeroLength) {
                // A degenerate look vector cannot be turned into a direction. The previously accepted
                // aim stays, which is better than cancelling the charge for one bad frame.
            }

            pulled += applyPull(player, session, spec);
        }
        return pulled;
    }

    private static int applyPull(ServerPlayer player, GravityOrbSessions.Session session,
                                 GravityOrbSpec spec) {
        GravityOrbEngine engine = session.engine();
        GravityOrbEngine.Aim aim = engine.releasedAim(player.getUUID());
        if (aim == null) return 0;

        int heldTicks = session.heldTicks(player.getUUID(), GameplaySessions.now(player.getServer()));
        double radius = GravityOrbPull.radius(spec, heldTicks);
        double basePull = GravityOrbPull.pull(spec, heldTicks);

        ServerLevel level = player.serverLevel();
        // The orb sits in front of the caster, so the pull acts around the visible sphere rather
        // than around the player's feet.
        Vec3 centre = player.getEyePosition()
                .add(aim.x() * session.orbOffset(), aim.y() * session.orbOffset(), aim.z() * session.orbOffset());

        GravityOrbAdapter adapter = new GravityOrbAdapter(level, player.getUUID());
        List<LivingEntity> candidates = adapter.candidates(centre, radius, spec);

        int applied = 0;
        for (LivingEntity entity : candidates) {
            if (adapter.applyPull(entity, centre, radius, basePull, session.scratch()) > 0.0) applied++;
        }
        return applied;
    }
}
