package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.ChargedOrbEngine;
import dev.vdfrunrender.gameplay.ChargedOrbSpec;
import dev.vdfrunrender.gameplay.ProjectileVolley;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Per-server K charged-orb state: the pure charge engine and a volley dedicated to the orb. The
 * dedicated volley is what makes the K cooldown independent from J's: both share the flight,
 * retirement and blast code but never each other's admission gate.
 */
final class ChargedOrbSessions {
    record Session(ChargedOrbEngine engine, ProjectileVolley<ProjectileRuntime.Attachment> volley) {}

    private static final Map<MinecraftServer, Session> SESSIONS = new WeakHashMap<>();

    private ChargedOrbSessions() {}

    static Session session(MinecraftServer server) {
        return SESSIONS.computeIfAbsent(server, ignored -> {
            ChargedOrbSpec spec = ChargedOrbSpec.PROTOTYPE;
            // The engine is the single K cooldown authority, so this volley only enforces the active
            // cap. Two authorities on the same 40 ticks would be duplicated state that could desync.
            return new Session(new ChargedOrbEngine(spec),
                    new ProjectileVolley<>(0, spec.maxActive()));
        });
    }

    static void serverStopped(MinecraftServer server) {
        SESSIONS.remove(server);
    }
}
