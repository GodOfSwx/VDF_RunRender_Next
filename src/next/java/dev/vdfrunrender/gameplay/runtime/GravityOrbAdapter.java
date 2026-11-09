package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.GravityOrbPull;
import dev.vdfrunrender.gameplay.GravityOrbSpec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Server-world binding for the gravity orb's pull. Collision and entity answers come from the live
 * {@link ServerLevel} at the tick the pull is applied; the client contributes no target, position or
 * strength.
 *
 * <p>This class performs the velocity write, which the pure {@link GravityOrbPull} deliberately does
 * not: keeping the arithmetic platform-free is what lets it be tested without a world, and keeping
 * the write here is what lets the server be the only authority on entity motion.
 *
 * <p>Ordering is deliberate. Candidates are sorted by distance before the cap is applied, so the
 * nearest entities win: sorting after the cap would make the choice depend on world iteration order,
 * which is not stable across ticks or across server implementations.
 */
final class GravityOrbAdapter {
    /** Vanilla entity inflation for a soft attraction; a pull is not a collision. */
    private static final double INFLATION = 0.5;

    private final ServerLevel level;
    private final UUID owner;

    GravityOrbAdapter(ServerLevel level, UUID owner) {
        this.level = level;
        this.owner = owner;
    }

    /** Candidates within {@code radius} of the centre, nearest first, capped by the spec. */
    List<LivingEntity> candidates(Vec3 centre, double radius, GravityOrbSpec spec) {
        if (!(radius > 0.0)) return List.of();
        AABB box = new AABB(centre, centre).inflate(radius + INFLATION);
        List<LivingEntity> found = new ArrayList<>();

        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, box, this::pullable)) {
            double distance = Math.sqrt(entity.distanceToSqr(centre));
            if (!GravityOrbPull.eligible(radius, distance)) continue;
            found.add(entity);
        }

        found.sort(Comparator.comparingDouble((LivingEntity e) -> e.distanceToSqr(centre)));
        int limit = Math.min(spec.maxPulledPerTick(), found.size());
        return found.subList(0, limit);
    }

    /**
     * Applies one tick of pull to a single entity. Returns the strength that was applied, or zero
     * when the entity was skipped (dead zone, already removed, or the owner).
     *
     * <p>The velocity is <em>added</em> rather than set, so an entity that is walking or falling
     * keeps its own motion and the pull reads as a force instead of a teleport. A zero strength is
     * not written at all, which avoids stacking a zero vector every tick.
     */
    double applyPull(LivingEntity entity, Vec3 centre, double radius, double basePull, double[] scratch) {
        double dx = centre.x - entity.getX();
        double dy = centre.y - entity.getY();
        double dz = centre.z - entity.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

        double strength = GravityOrbPull.strength(basePull, radius, distance);
        if (strength <= 0.0) return 0.0;

        try {
            GravityOrbPull.directionInto(scratch,
                    centre.x, centre.y, centre.z,
                    entity.getX(), entity.getY(), entity.getZ());
        } catch (IllegalArgumentException tooClose) {
            // The dead zone already excludes this, but a moved entity between the two reads can
            // still produce a zero offset. Skipping is correct: there is no direction to pull along.
            return 0.0;
        }

        entity.setDeltaMovement(
                entity.getDeltaMovement().add(scratch[0] * strength, scratch[1] * strength, scratch[2] * strength));
        entity.hurtMarked = true; // tell the client the velocity changed, so it does not rubber-band
        return strength;
    }

    private boolean pullable(LivingEntity entity) {
        if (entity.isRemoved() || !entity.isAlive()) return false;
        if (entity.isSpectator()) return false;
        if (entity.getUUID().equals(owner)) return false; // the caster is not pulled into their own orb
        return entity.level() == level;
    }
}
