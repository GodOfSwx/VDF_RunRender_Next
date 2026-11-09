package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.EffectRequest;
import dev.vdfrunrender.api.FlightMotion;
import dev.vdfrunrender.api.MovingEffectRequest;
import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.gameplay.ProjectileBlast;
import dev.vdfrunrender.gameplay.ProjectileFlight;
import dev.vdfrunrender.gameplay.ProjectileRetirement;
import dev.vdfrunrender.gameplay.ProjectileTuning;
import dev.vdfrunrender.gameplay.ProjectileVolley;
import dev.vdfrunrender.network.ProjectilePayloads;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;

/**
 * Server-thread entry point for the J-key explosive projectile. The client sends only a FIRE
 * transition; the launch level, eye position, view direction, flight, contact and damage all come
 * from the server.
 *
 * <p>One {@link ProjectileFlight#step} runs per active projectile per server tick. The flight is
 * removed from the active set before its retirement callback, so a contact produces exactly one
 * explosion, one damage pass and no second terminal event. Expiry and an unloaded boundary only stop
 * the flight visual. Presentation failures never skip damage, and damage failures never skip the
 * flight cleanup.
 *
 * <p>An already fired projectile keeps the launch {@link ServerLevel} and its owner UUID even if the
 * caster logs out, dies, respawns or changes dimension.
 */
public final class ProjectileRuntime {
    private static final ResourceLocation FLIGHT_EFFECT = ResourceLocation.parse("vdfrunrender:gameplay/projectile_flight");
    private static final ResourceLocation IMPACT_EFFECT = ResourceLocation.parse("vdfrunrender:audit/explosion_burst");
    private static final int IMPACT_TICKS = 40;

    /**
     * Concussive burst for a piercing shot. A dome of expanding rings reads as the same event as the
     * sphere that caused it; the smoke burst reads as a different one.
     */
    private static final ResourceLocation SHOCKWAVE_EFFECT =
            ResourceLocation.parse("vdfrunrender:audit/shockwave_dome");
    private static final int SHOCKWAVE_TICKS = 30;

    /**
     * Per-flight binding stored on the projectile attachment. {@code tuning} is the J prototype for
     * the plain projectile and the charged K ramp for the orb, so both share one flight, retirement
     * and blast path without a second runtime.
     */
    record Attachment(ServerLevel level, UUID owner, Vec3 direction, UUID flightId,
                      ProjectileTuning tuning) {}

    private ProjectileRuntime() {}

    /** Handles one client FIRE. Repeated or out-of-cooldown packets launch nothing. */
    public static void input(ServerPlayer player, ProjectilePayloads.Action action) {
        if (action != ProjectilePayloads.Action.FIRE) return;
        if (player.isRemoved() || !player.isAlive() || player.isSpectator()) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        ProjectileTuning tuning = ProjectileTuning.PROTOTYPE;
        ServerLevel level = player.serverLevel();
        Vec3 origin = player.getEyePosition();
        Vec3 direction = player.getViewVector(1.0F);
        UUID owner = player.getUUID();
        Launch launch = launch(ProjectileSessions.volley(server), server, level, owner, origin,
                direction, tuning);
        if (!launch.admitted()) return;
        VdfRunRenderMod.LOGGER.debug("Projectile launch owner={} origin={} direction={}",
                owner, origin, direction);
    }

    /** Admission result of the shared launch seam: whether it was admitted, and its presentation id. */
    record Launch(boolean admitted, UUID flightId) {
        static final Launch REJECTED = new Launch(false, null);
    }

    /**
     * Shared launch seam for the plain projectile and the charged orb. Admit through the caller's
     * per-server volley, then start the frozen flight presentation and build the attachment carrying
     * this flight's own tuning. The caller supplies the volley so J and K keep independent admission
     * and cooldown state; this method has no input or cooldown policy of its own.
     */
    static Launch launch(ProjectileVolley<Attachment> volley, MinecraftServer server, ServerLevel level,
                         UUID owner, Vec3 origin, Vec3 direction, ProjectileTuning tuning) {
        return launchCustom(volley, server, level, owner, origin, direction, tuning, FLIGHT_EFFECT);
    }

    /**
     * The same admission and attachment path with an explicit flight effect. Kept private to the
     * package: only a skill that shares the projectile flight but wants its own visible sphere needs
     * it, so the public seam stays the one-argument-id version.
     */
    static Launch launchCustom(ProjectileVolley<Attachment> volley, MinecraftServer server, ServerLevel level,
                               UUID owner, Vec3 origin, Vec3 direction, ProjectileTuning tuning,
                               ResourceLocation effect) {
        if (volley == null || server == null || level == null || owner == null || origin == null
                || direction == null || tuning == null || effect == null) return Launch.REJECTED;
        ProjectileFlight flight = ProjectileFlight.launch(origin.x, origin.y, origin.z,
                direction.x, direction.y, direction.z, tuning.flight(), tuning.pierceEntities());
        UUID[] flightId = new UUID[1];
        boolean admitted = volley.launch(owner, GameplaySessions.now(server), flight,
                new ProjectileAdapter(level, owner),
                () -> {
                    flightId[0] = playFlight(level, origin, direction, tuning, effect);
                    return new Attachment(level, owner, direction, flightId[0], tuning);
                });
        return admitted ? new Launch(true, flightId[0]) : Launch.REJECTED;
    }

    /** Advances every active projectile exactly once; called from the existing server tick hook. */
    public static void tick(MinecraftServer server) {
        // Always tick, even with no active flight: this prunes expired launch cooldowns so the
        // per-server map stays bounded after players leave.
        tickVolley(server, ProjectileSessions.volley(server));
    }

    /**
     * Advances one per-server volley with the shared retirement path. The charged orb has its own
     * volley so J and K keep independent admission and cooldown state while reusing the same flight,
     * retirement and blast code.
     */
    static void tickVolley(MinecraftServer server, ProjectileVolley<Attachment> volley) {
        long now = GameplaySessions.now(server);
        volley.tick(ProjectileRuntime::retireSafely, ProjectileRuntime::piercedSafely);
    }

    /**
     * Applies damage to one entity a piercing flight passed through.
     *
     * <p>Contained like the retirement callback: one target's damage failure must not abort the other
     * contacts in the same tick, and must not prevent the flight from being retired by the volley.
     *
     * <p>The damage uses a zero radius, not the tuning's blast radius. A blast radius here would deal
     * splash damage at every entity the shot passes on every tick, so a single fly-through would
     * damage the same bystanders several times and out-damage the burst the shot ends with. The
     * contact is a direct hit on one entity; anything wider belongs to the terminal burst.
     */
    private static void piercedSafely(ProjectileFlight flight, Attachment attachment, int entityId) {
        try {
            ProjectileTuning direct = new ProjectileTuning(
                    attachment.tuning().flight(), 0, attachment.tuning().damage(), 0.0,
                    attachment.tuning().maxActive(), false);
            ProjectileAdapter.explode(attachment.level(), attachment.owner(),
                    new Vec3(flight.x(), flight.y(), flight.z()),
                    attachment.direction(), direct);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF piercing contact damage failed for entity {}", entityId, failure);
        }
    }
    /**
     * One projectile's failure must not stop the other active projectiles in the same tick, so the
     * retirement callback is contained here. {@link ProjectileRetirement} already ran both the
     * presentation stop and the gameplay detonation before rethrowing.
     */
    private static void retireSafely(ProjectileFlight.Event event, Attachment attachment) {
        try {
            retire(event, attachment);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF projectile retirement failed for owner {}",
                    attachment.owner(), failure);
        }
    }

    public static void serverStopped(MinecraftServer server) {
        ProjectileSessions.serverStopped(server);
    }

    private static void retire(ProjectileFlight.Event event, Attachment attachment) {
        ProjectileRetirement.retire(event,
                () -> stopFlight(attachment),
                () -> impact(attachment, event),
                // A piercing shot bursts at the end of its travel; an ordinary one only on contact.
                attachment.tuning().pierceEntities());
    }

    /**
     * Applies the terminal effect.
     *
     * <p>A piercing projectile bursts at maximum range as well as on contact: its whole design is
     * "fly through everything, then burst at the end", so an EXPIRED terminal — which
     * {@link ProjectileRetirement#detonates} deliberately excludes for an ordinary projectile —
     * must still explode for this kind of shot. Every other skill keeps the original behaviour,
     * where expiry is a silent dud and only a verified contact explodes.
     *
     * <p>The impact visual is chosen per shot: a shockwave for a piercing burst, the existing burst
     * effect otherwise. Passing the id down rather than branching inside {@code playImpact} keeps the
     * presentation choice next to the gameplay choice that implies it.
     */
    private static void impact(Attachment attachment, ProjectileFlight.Event event) {
        Vec3 contact = new Vec3(event.x(), event.y(), event.z());
        boolean pierce = attachment.tuning().pierceEntities();
        playImpact(attachment.level(), contact, attachment.direction(),
                pierce ? SHOCKWAVE_EFFECT : IMPACT_EFFECT, pierce ? SHOCKWAVE_TICKS : IMPACT_TICKS);
        try {
            ProjectileBlast.Result result = ProjectileAdapter.explode(attachment.level(),
                    attachment.owner(), contact, attachment.direction(), attachment.tuning());
            VdfRunRenderMod.LOGGER.debug(
                    "Projectile impact owner={} kind={} selected={} damaged={} rejected={}",
                    attachment.owner(), event.kind(), result.selected(), result.damaged(), result.rejected());
        } catch (RuntimeException failure) {
            // Damage and presentation are independent: the blast visual already played.
            VdfRunRenderMod.LOGGER.warn("VDF projectile damage failed at {}", contact, failure);
        }
    }

    private static void stopFlight(Attachment attachment) {
        if (attachment.flightId() == null) return;
        try {
            ServerVfxPlayback.stop(attachment.level().getServer(), attachment.flightId());
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF projectile flight stop failed for {}", attachment.flightId(), failure);
        }
    }

    private static UUID playFlight(ServerLevel level, Vec3 origin, Vec3 direction, ProjectileTuning tuning) {
        return playFlight(level, origin, direction, tuning, FLIGHT_EFFECT);
    }

    /**
     * Flight presentation with an explicit effect id. The gravity orb needs its own sphere rather
     * than the plain projectile's, and adding the parameter here is cheaper than a second copy of
     * this method: the flight timing, lifetime and seed derivation must stay identical or two skills
     * that travel at the same speed would desync visually.
     */
    static UUID playFlight(ServerLevel level, Vec3 origin, Vec3 direction, ProjectileTuning tuning,
                           ResourceLocation effect) {
        try {
            double range = tuning.flight().rangeBlocks();
            Vec3 target = origin.add(direction.scale(range));
            double speedPerSecond = tuning.flight().speedBlocksPerTick() * 20.0;
            int lifetime = (int) Math.ceil(range / tuning.flight().speedBlocksPerTick()) + 20;
            return ServerVfxPlayback.playMoving(level,
                    new MovingEffectRequest(effect, origin, target, speedPerSecond,
                            FlightMotion.straight(), flightSeed(origin)), lifetime);
        } catch (RuntimeException failure) {
            // Presentation only: the gameplay flight still runs and can still detonate.
            VdfRunRenderMod.LOGGER.warn("VDF projectile flight presentation failed at {}", origin, failure);
            return null;
        }
    }

    private static void playImpact(ServerLevel level, Vec3 contact, Vec3 direction) {
        playImpact(level, contact, direction, IMPACT_EFFECT, IMPACT_TICKS);
    }

    /**
     * Impact presentation with an explicit effect and duration. A piercing burst uses a shockwave
     * rather than the smoke-and-fire burst: the shot is a concussive sphere, so a dome of rings
     * reads as the same event, while an explosion sprite reads as a different one.
     */
    private static void playImpact(ServerLevel level, Vec3 contact, Vec3 direction,
                                   ResourceLocation effect, int ticks) {
        try {
            ServerVfxPlayback.play(level,
                    new EffectRequest(effect, contact, direction, Map.of(), level.random.nextLong()),
                    ticks);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF projectile impact presentation failed at {}", contact, failure);
        }
    }

    private static long flightSeed(Vec3 origin) {
        return Double.doubleToLongBits(origin.x) ^ Double.doubleToLongBits(origin.y)
                ^ Double.doubleToLongBits(origin.z);
    }
}
