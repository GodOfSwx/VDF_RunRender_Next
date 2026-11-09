package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.EffectRequest;
import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.gameplay.SweepCandidate;
import dev.vdfrunrender.gameplay.SweepCast;
import dev.vdfrunrender.gameplay.SweepSpec;
import dev.vdfrunrender.gameplay.SweepTargets;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative contact resolution for the sweep. Every spatial value comes from the live
 * server world at the contact tick; the client contributes no target, position or damage. Targets
 * are resolved once per contact, in stable entity-id order, at most once each, and vanilla
 * {@code hurt} decides the actual damage result (armor and i-frames untouched).
 */
final class SweepAdapter {
    private static final ResourceLocation EFFECT = ResourceLocation.parse("vdfrunrender:gameplay/sweep_arc");
    private static final int EFFECT_TICKS = 7;

    record ContactResult(int eligible, int damaged, int rejected) {}

    private SweepAdapter() {}

    static ContactResult resolve(ServerPlayer caster, SweepCast cast, SweepSpec spec) {
        ServerLevel level = caster.serverLevel();
        Vec3 eye = caster.getEyePosition();
        Vec3 forward = horizontalForward(cast.yawDegrees());
        Vec3 casterCenter = caster.getBoundingBox().getCenter();

        List<LivingEntity> nearby = level.getEntitiesOfClass(LivingEntity.class,
                AABB.ofSize(casterCenter, spec.rangeBlocks() * 2.0, spec.verticalRangeBlocks() * 2.0, spec.rangeBlocks() * 2.0),
                living -> living != caster && living.isAlive() && !living.isRemoved()
                        && living.isPickable() && !living.isSpectator());

        List<LivingEntity> entities = new ArrayList<>(nearby.size());
        SweepCandidate[] candidates = new SweepCandidate[nearby.size()];
        for (int index = 0; index < nearby.size(); index++) {
            LivingEntity living = nearby.get(index);
            Vec3 center = living.getBoundingBox().getCenter();
            entities.add(living);
            candidates[index] = new SweepCandidate(living.getId(), center.x, center.y, center.z,
                    wallBlocked(level, caster, eye, center));
        }

        int[] ids = new int[candidates.length];
        int count = SweepTargets.selectInto(spec, casterCenter.y, casterCenter.x, casterCenter.z,
                cast.yawDegrees(), candidates, ids);

        playEffect(level, casterCenter, forward, effectSeed(cast));

        int damaged = 0;
        int rejected = 0;
        for (int index = 0; index < count; index++) {
            LivingEntity target = find(entities, ids[index]);
            // Recheck validity and current defense state at the exact moment of application.
            if (target == null || target.isRemoved() || !target.isAlive() || target.level() != level
                    || target.isSpectator()) {
                rejected++;
                continue;
            }
            if (target.hurt(caster.damageSources().playerAttack(caster), (float) cast.damage())) damaged++;
            else rejected++;
        }
        return new ContactResult(count, damaged, rejected);
    }

    /** Minecraft yaw 0 looks toward +Z and +90 toward -X; pitch is intentionally ignored. */
    static Vec3 horizontalForward(float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
    }

    private static boolean wallBlocked(ServerLevel level, ServerPlayer caster, Vec3 eye, Vec3 center) {
        return level.clip(new ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster))
                .getType() != HitResult.Type.MISS;
    }

    private static LivingEntity find(List<LivingEntity> entities, int id) {
        for (LivingEntity entity : entities) if (entity.getId() == id) return entity;
        return null;
    }

    private static void playEffect(ServerLevel level, Vec3 origin, Vec3 direction, long seed) {
        try {
            // Presentation only. The existing server playback bridge schedules this at level time + 2.
            ServerVfxPlayback.play(level, new EffectRequest(EFFECT, origin, direction, Map.of(), seed),
                    EFFECT_TICKS);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF sweep presentation failed at {}", origin, failure);
        }
    }

    /** Deterministic, allocation-free seed: release tick XOR caster UUID; never touches level.random. */
    private static long effectSeed(SweepCast cast) {
        UUID caster = cast.caster();
        return cast.releaseTick() ^ caster.getMostSignificantBits() ^ caster.getLeastSignificantBits();
    }
}
