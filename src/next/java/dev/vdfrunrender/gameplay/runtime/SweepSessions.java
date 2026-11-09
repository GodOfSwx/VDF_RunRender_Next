package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.SweepEngine;
import dev.vdfrunrender.gameplay.SweepSpec;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/** Per-server sweep state owner. Lives beside the strike cooldowns and is released on server stop. */
final class SweepSessions {
    private static final Map<MinecraftServer, SweepEngine> SWEEPS = new WeakHashMap<>();

    private SweepSessions() {}

    static SweepEngine engine(MinecraftServer server) {
        return SWEEPS.computeIfAbsent(server, ignored -> new SweepEngine(SweepSpec.PROTOTYPE));
    }

    static void serverStopped(MinecraftServer server) {
        SWEEPS.remove(server);
    }
}
