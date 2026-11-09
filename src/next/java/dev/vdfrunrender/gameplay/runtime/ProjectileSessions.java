package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.ProjectileTuning;
import dev.vdfrunrender.gameplay.ProjectileVolley;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.WeakHashMap;

/** Per-server projectile state: active flights and the separate launch cooldown. */
final class ProjectileSessions {
    private static final Map<MinecraftServer, ProjectileVolley<ProjectileRuntime.Attachment>> VOLLEYS =
            new WeakHashMap<>();

    private ProjectileSessions() {}

    static ProjectileVolley<ProjectileRuntime.Attachment> volley(MinecraftServer server) {
        return VOLLEYS.computeIfAbsent(server, ignored -> new ProjectileVolley<>(
                ProjectileTuning.PROTOTYPE.cooldownTicks(), ProjectileTuning.PROTOTYPE.maxActive()));
    }

    static void serverStopped(MinecraftServer server) {
        VOLLEYS.remove(server);
    }
}
