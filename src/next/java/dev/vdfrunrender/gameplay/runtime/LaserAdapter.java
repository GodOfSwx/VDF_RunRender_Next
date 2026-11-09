package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.EffectRequest;
import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.gameplay.LaserBeam;
import dev.vdfrunrender.gameplay.LaserCandidate;
import dev.vdfrunrender.gameplay.LaserCast;
import dev.vdfrunrender.gameplay.LaserDamage;
import dev.vdfrunrender.gameplay.LaserSpec;
import dev.vdfrunrender.gameplay.LoadedBoundary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-world binding for the H laser: one narrow capsule from the release-locked eye position and
 * view direction (pitch included) out to the nearest wall, unloaded chunk face or the authored
 * range. Every pulse re-reads live world state; the client supplies no position, target or damage.
 *
 * <p>The loaded-chunk limit is resolved first and {@code level.clip} is only asked about loaded
 * space, so a beam that reaches an unloaded boundary can never force a chunk load. The beam is
 * purely visual and is played once per cast; damage pulses never spawn another effect.
 */
final class LaserAdapter {
    static final ResourceLocation EFFECT = ResourceLocation.parse("vdfrunrender:gameplay/laser_beam");
    static final String REACH_PARAMETER = "reach";
    private static final double BOUNDARY_EPSILON = 1.0e-6;
    private static final double ENTITY_INFLATION = 1.0;
    /** Existing ServerVfxPlayback scheduling latency (level game time + 2). */
    private static final int PRESENTATION_DELAY_TICKS = 2;

    record Shot(double reach, double wallDistance, double loadedDistance, int eligible, int damaged, int rejected) {}

    private LaserAdapter() {}

    /** Resolves the visible cutoff for one beam without touching any entity. */
    static double measureReach(ServerLevel level, ServerPlayer caster, LaserCast cast, LaserSpec spec) {
        Vec3 eye = new Vec3(cast.originX(), cast.originY(), cast.originZ());
        Vec3 direction = new Vec3(cast.directionX(), cast.directionY(), cast.directionZ());
        return cutoff(level, caster, eye, direction, spec).reach();
    }

    /** Applies one damage pulse and returns the measured visual reach for that tick. */
    static Shot fire(ServerLevel level, ServerPlayer caster, LaserCast cast, LaserSpec spec) {
        Vec3 eye = new Vec3(cast.originX(), cast.originY(), cast.originZ());
        Vec3 direction = new Vec3(cast.directionX(), cast.directionY(), cast.directionZ());
        Cutoff cutoff = cutoff(level, caster, eye, direction, spec);
        if (!(cutoff.reach() > 0.0)) return new Shot(0.0, cutoff.wall(), cutoff.loaded(), 0, 0, 0);

        Vec3 end = eye.add(direction.scale(cutoff.reach()));
        AABB area = new AABB(eye, end).inflate(spec.beamRadiusBlocks() + ENTITY_INFLATION + 1.0);
        List<LivingEntity> nearby = level.getEntitiesOfClass(LivingEntity.class, area,
                living -> living != caster && living.isAlive() && !living.isRemoved()
                        && living.isPickable() && !living.isSpectator());
        LaserCandidate[] candidates = new LaserCandidate[nearby.size()];
        for (int index = 0; index < nearby.size(); index++) {
            AABB box = nearby.get(index).getBoundingBox();
            candidates[index] = new LaserCandidate(nearby.get(index).getId(),
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        }

        int[] ids = new int[candidates.length];
        // A selected target must also be visible from the release eye to its box center. This is the
        // same loaded-safe ray query the projectile blast uses, so a thin or off-axis block between
        // the beam and an off-axis hitbox rejects the hit instead of only shortening the cutoff.
        LaserDamage.Result result = LaserDamage.apply(spec, eye.x, eye.y, eye.z,
                direction.x, direction.y, direction.z, cutoff.reach(), caster.getId(), candidates,
                (id, x, y, z) -> ProjectileAdapter.lineOfSightClear(level, eye, new Vec3(x, y, z)),
                id -> hurt(level, caster, nearby, id, cast.damage()), ids);
        return new Shot(cutoff.reach(), cutoff.wall(), cutoff.loaded(),
                result.selected(), result.damaged(), result.rejected());
    }

    private static boolean hurt(ServerLevel level, ServerPlayer caster, List<LivingEntity> nearby,
                                int id, double damage) {
        LivingEntity target = find(nearby, id);
        // Recheck validity and current state at the exact moment of application.
        if (target == null || target.isRemoved() || !target.isAlive() || target.level() != level
                || target.isSpectator() || target == caster) {
            return false;
        }
        return target.hurt(caster.damageSources().playerAttack(caster), (float) damage);
    }

    private record Cutoff(double reach, double wall, double loaded) {}

    private static Cutoff cutoff(ServerLevel level, ServerPlayer caster, Vec3 eye, Vec3 direction, LaserSpec spec) {
        double range = spec.rangeBlocks();
        double loaded = LoadedBoundary.limit(eye.x, eye.y, eye.z,
                eye.x + direction.x * range, eye.y + direction.y * range, eye.z + direction.z * range,
                (chunkX, chunkZ) -> level.getChunkSource().hasChunk(chunkX, chunkZ));
        double clipped = range;
        if (Double.isFinite(loaded)) clipped = Math.min(clipped, Math.max(0.0, loaded - BOUNDARY_EPSILON));
        double wall = Double.NaN;
        if (clipped > 0.0) {
            Vec3 end = eye.add(direction.scale(clipped));
            BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (hit.getType() != HitResult.Type.MISS) wall = eye.distanceTo(hit.getLocation());
        }
        return new Cutoff(LaserBeam.reach(spec, wall, clipped), wall, loaded);
    }

    private static LivingEntity find(List<LivingEntity> entities, int id) {
        for (LivingEntity entity : entities) if (entity.getId() == id) return entity;
        return null;
    }

    /**
     * Presentation only. One straight beam is started at the release pose with the release-locked
     * length; the caller later updates {@code reach} for live cutoff changes and stops it early on
     * cancellation. A failure here never blocks damage.
     */
    static UUID playBeam(ServerLevel level, LaserCast cast, double initialReach) {
        try {
            Vec3 origin = new Vec3(cast.originX(), cast.originY(), cast.originZ());
            Vec3 direction = new Vec3(cast.directionX(), cast.directionY(), cast.directionZ());
            // ServerVfxPlayback starts two ticks after submission; shorten the lifetime by that
            // scheduling delay so the visual finishes on the cast's exclusive end tick rather than
            // outliving the gameplay beam.
            int lifetime = Math.max(1, (int) (cast.endTickExclusive() - cast.releaseTick()) - PRESENTATION_DELAY_TICKS);
            return ServerVfxPlayback.play(level,
                    new EffectRequest(EFFECT, origin, direction,
                            Map.of(REACH_PARAMETER, Math.max(0.05, initialReach)), effectSeed(cast)),
                    lifetime);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF laser presentation failed for {}", cast.caster(), failure);
            return null;
        }
    }

    static void updateBeamReach(ServerLevel level, UUID beamId, double reach) {
        if (beamId == null) return;
        try {
            ServerVfxPlayback.updateParameters(level.getServer(), beamId,
                    Map.of(REACH_PARAMETER, Math.max(0.05, reach)));
        } catch (RuntimeException failure) {
            // A finished or invalid beam is not a gameplay failure; stop trying for this cast.
            VdfRunRenderMod.LOGGER.debug("VDF laser reach update skipped for {}: {}",
                    beamId, failure.getMessage());
        }
    }

    static void stopBeam(ServerLevel level, UUID beamId) {
        if (beamId == null) return;
        try {
            ServerVfxPlayback.stop(level.getServer(), beamId);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF laser stop failed for {}", beamId, failure);
        }
    }

    /** Deterministic, allocation-free seed: release tick XOR caster UUID; never touches level.random. */
    private static long effectSeed(LaserCast cast) {
        UUID caster = cast.caster();
        return cast.releaseTick() ^ caster.getMostSignificantBits() ^ caster.getLeastSignificantBits();
    }
}
