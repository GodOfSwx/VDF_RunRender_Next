package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.EffectRequest;
import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.gameplay.GameplayEngine;
import dev.vdfrunrender.gameplay.StrikeOrdering;
import dev.vdfrunrender.gameplay.StrikeSpec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.projectile.ProjectileUtil;

import java.util.Map;

/**
 * Server-authoritative strike resolution and presentation. Damage and the effect origin come from
 * the server's own player ray query; the client never reports a hit.
 */
final class StrikeAdapter {
    private static final ResourceLocation EFFECT = ResourceLocation.parse("vdfrunrender:audit/explosion_burst");
    private static final int EFFECT_TICKS = 40;

    private record Resolution(ServerLevel level, StrikeOrdering.Hit hit, Vec3 position, Vec3 direction, LivingEntity target) {}

    private StrikeAdapter() {}

    static GameplayEngine.Outcome execute(ServerPlayer player, StrikeSpec spec) {
        Resolution resolution = resolve(player, spec);
        GameplayEngine.Outcome outcome = switch (resolution.hit()) {
            case NONE -> GameplayEngine.Outcome.MISS;
            case BLOCK -> GameplayEngine.Outcome.BLOCKED;
            case ENTITY -> damage(player, resolution.target(), spec.damage());
        };
        if (resolution.hit() != StrikeOrdering.Hit.NONE) playEffect(resolution);
        return outcome;
    }

    private static Resolution resolve(ServerPlayer player, StrikeSpec spec) {
        ServerLevel level = player.serverLevel();
        Vec3 eye = player.getEyePosition();
        Vec3 direction = player.getViewVector(1.0F);
        Vec3 reach = eye.add(direction.scale(spec.range()));

        BlockHitResult block = level.clip(new ClipContext(eye, reach, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double blockDistance = block.getType() == HitResult.Type.MISS ? StrikeOrdering.NO_HIT : eye.distanceTo(block.getLocation());
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(level, player, eye, reach,
                player.getBoundingBox().expandTowards(direction.scale(spec.range())).inflate(1.0),
                candidate -> canHit(player, candidate));
        double entityDistance = entity == null ? StrikeOrdering.NO_HIT : eye.distanceTo(entity.getLocation());

        return switch (StrikeOrdering.choose(spec.range(), blockDistance, entity != null, entityDistance)) {
            case ENTITY -> new Resolution(level, StrikeOrdering.Hit.ENTITY, entity.getLocation(), direction, (LivingEntity) entity.getEntity());
            case BLOCK -> new Resolution(level, StrikeOrdering.Hit.BLOCK, block.getLocation(), direction, null);
            case NONE -> new Resolution(level, StrikeOrdering.Hit.NONE, reach, direction, null);
        };
    }

    private static boolean canHit(ServerPlayer caster, Entity candidate) {
        return candidate != caster && candidate instanceof LivingEntity living
                && living.isAlive() && living.isPickable() && !living.isSpectator();
    }

    /** Vanilla {@code hurt}; the boolean is the applied result, not a claim about exact HP loss. */
    private static GameplayEngine.Outcome damage(ServerPlayer caster, LivingEntity target, double amount) {
        boolean applied = target.hurt(caster.damageSources().playerAttack(caster), (float) amount);
        return applied ? GameplayEngine.Outcome.DAMAGE_APPLIED : GameplayEngine.Outcome.DAMAGE_REJECTED;
    }

    private static void playEffect(Resolution resolution) {
        try {
            ServerVfxPlayback.play(resolution.level(), new EffectRequest(EFFECT, resolution.position(), resolution.direction(),
                    Map.of(), resolution.level().random.nextLong()), EFFECT_TICKS);
        } catch (RuntimeException failure) {
            VdfRunRenderMod.LOGGER.warn("VDF strike presentation failed at {}", resolution.position(), failure);
        }
    }
}
