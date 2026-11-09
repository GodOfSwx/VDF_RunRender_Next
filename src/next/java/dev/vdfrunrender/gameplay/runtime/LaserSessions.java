package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.LaserEngine;
import dev.vdfrunrender.gameplay.LaserSpec;
import net.minecraft.server.MinecraftServer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Per-server H-laser state: the engine plus the presentation beam id for each live cast. */
final class LaserSessions {
    record Session(LaserEngine engine, Map<UUID, UUID> beams) {}

    private static final Map<MinecraftServer, Session> SESSIONS = new WeakHashMap<>();

    private LaserSessions() {}

    static Session session(MinecraftServer server) {
        return SESSIONS.computeIfAbsent(server,
                ignored -> new Session(new LaserEngine(LaserSpec.PROTOTYPE), new HashMap<>()));
    }

    static LaserEngine engine(MinecraftServer server) {
        return session(server).engine();
    }

    static void serverStopped(MinecraftServer server) {
        SESSIONS.remove(server);
    }
}
