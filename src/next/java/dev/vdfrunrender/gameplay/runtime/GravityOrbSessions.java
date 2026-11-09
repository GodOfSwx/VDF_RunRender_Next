package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.GravityOrbEngine;
import dev.vdfrunrender.gameplay.GravityOrbSpec;
import dev.vdfrunrender.gameplay.ProjectileVolley;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Per-server gravity-orb state: the pure charge engine plus the scratch buffer the pull loop reuses.
 *
 * <p>The scratch array lives on the session, not on the adapter, because the adapter is created per
 * player per tick. Allocating it once here is what keeps the pull loop allocation-free.
 *
 * <p>The orb floats this far in front of the caster's eyes. It is a presentation constant as much as
 * a gameplay one: the pull centre must match where the player sees the sphere, otherwise entities
 * are dragged toward empty air.
 */
final class GravityOrbSessions {
    /** Blocks in front of the eyes where the orb is held. */
    static final double ORB_OFFSET = 1.6;

    static final class Session {
        private final GravityOrbEngine engine;
        private final ProjectileVolley<ProjectileRuntime.Attachment> volley;
        private final double[] scratch = new double[3];

        Session(GravityOrbSpec spec) {
            this.engine = new GravityOrbEngine(spec);
            // Admission cap only: the engine is the single cooldown authority for this skill, so a
            // second cooldown in the volley would be duplicated state that could desync.
            this.volley = new ProjectileVolley<>(0, spec.maxActive());
        }

        GravityOrbEngine engine() { return engine; }

        ProjectileVolley<ProjectileRuntime.Attachment> volley() { return volley; }

        double[] scratch() { return scratch; }

        double orbOffset() { return ORB_OFFSET; }

        int heldTicks(java.util.UUID caster, long now) {
            return engine.heldTicks(caster, now);
        }
    }

    private static final Map<MinecraftServer, Session> SESSIONS = new WeakHashMap<>();

    private GravityOrbSessions() {}

    static Session session(MinecraftServer server) {
        return SESSIONS.computeIfAbsent(server, ignored -> new Session(GravityOrbSpec.PROTOTYPE));
    }

    static void serverStopped(MinecraftServer server) {
        SESSIONS.remove(server);
    }
}
