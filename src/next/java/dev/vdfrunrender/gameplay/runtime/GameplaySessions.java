package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.GameplayEngine;
import dev.vdfrunrender.gameplay.StrikeSpec;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Per-server prototype state. Isolated per {@link MinecraftServer} so two servers in one JVM never
 * share cooldowns; released on {@code ServerStoppedEvent}. Game time is the server-wide overworld
 * clock, so cooldowns survive dimension changes and reconnects for the lifetime of the server.
 */
public final class GameplaySessions {
    private static final Map<MinecraftServer, GameplayEngine> ENGINES = new WeakHashMap<>();

    private GameplaySessions() {}

    static GameplayEngine engine(MinecraftServer server) {
        return ENGINES.computeIfAbsent(server, ignored -> new GameplayEngine(StrikeSpec.DEFAULT));
    }

    static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    public static void serverStopped(MinecraftServer server) {
        ENGINES.remove(server);
    }
}
