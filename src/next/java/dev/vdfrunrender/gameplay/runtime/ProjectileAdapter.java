package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.LoadedBoundary;
import dev.vdfrunrender.gameplay.ProjectileBlast;
import dev.vdfrunrender.gameplay.ProjectileCandidates;
import dev.vdfrunrender.gameplay.ProjectileTuning;
import dev.vdfrunrender.gameplay.ProjectileWorldQuery;
import dev.vdfrunrender.gameplay.SegmentBoxContact;
import dev.vdfrunrender.gameplay.StrikeOrdering;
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
import java.util.UUID;

/**
 * Server-world binding for the explosive projectile. Collision answers come from the live
 * {@link ServerLevel} at the tick the flight is advanced; the client contributes no target,
 * position, tick or damage.
 *
 * <p>Ordering is deliberate: the loaded-chunk limit is resolved first, the segment is clipped to it,
 * and only then are {@code level.clip} and the entity query called. A segment that reaches an
 * unloaded chunk therefore never samples that chunk and can never force it to load. The unloaded
 * limit also wins over a block or entity sitting exactly on the boundary.
 */
final class ProjectileAdapter implements ProjectileWorldQuery {
    private static final double EXPOSED_OFFSET = 0.05;
    /** Vanilla projectile entity inflation; a hitbox contact this close counts as swept. */
    private static final double ENTITY_INFLATION = 0.3;
    /** Pull the sweep just short of the boundary so the endpoint block is never sampled. */
    private static final double BOUNDARY_EPSILON = 1.0e-6;

    private final ServerLevel level;
    private final UUID owner;

    ProjectileAdapter(ServerLevel level, UUID owner) {
        this.level = level;
        this.owner = owner;
    }

    @Override
    public void query(double fromX, double fromY, double fromZ,
                      double toX, double toY, double toZ, ProjectileCandidates out) {
        Vec3 from = new Vec3(fromX, fromY, fromZ);
        Vec3 to = new Vec3(toX, toY, toZ);
        double length = from.distanceTo(to);
        if (!(length > 0.0)) return;

        double boundary = LoadedBoundary.limit(fromX, fromY, fromZ, toX, toY, toZ,
                (chunkX, chunkZ) -> level.getChunkSource().hasChunk(chunkX, chunkZ));
        boolean bounded = reachesBoundary(length, boundary);
        double swept = sweptLength(length, boundary);
        Vec3 end = from.add(to.subtract(from).scale(swept / length));
        if (bounded) out.unloaded(boundary);
        if (!(swept > 0.0)) return;

        BlockHitResult block = level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (block.getType() != HitResult.Type.MISS) {
            out.block(from.distanceTo(block.getLocation()));
        }

        sweepNearestEntity(from, end, out);
    }

    /** True when the loaded limit falls inside the requested segment and must be reported. */
    static boolean reachesBoundary(double segmentLength, double boundary) {
        return Double.isFinite(boundary) && boundary <= segmentLength;
    }

    /**
     * Length the world may actually be asked about: the whole segment when no boundary applies,
     * otherwise strictly less than the boundary. Blocks and entities at or past the limit are never
     * queried, so {@code level.clip} cannot resolve a block in an unloaded chunk.
     */
    static double sweptLength(double segmentLength, double boundary) {
        if (!reachesBoundary(segmentLength, boundary)) return segmentLength;
        double swept = boundary - BOUNDARY_EPSILON;
        return swept > 0.0 ? swept : 0.0;
    }

    /** Nearest living, hittable entity swept by the already loaded-clipped segment. */
    private void sweepNearestEntity(Vec3 from, Vec3 to, ProjectileCandidates out) {
        AABB sweep = new AABB(from, to).inflate(1.0);
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, sweep, this::hittable);
        double segmentLength = from.distanceTo(to);
        LivingEntity nearest = null;
        double nearestDistance = StrikeOrdering.NO_HIT;
        if (!(segmentLength > 0.0)) return;
        for (LivingEntity candidate : candidates) {
            double distance = sweptHitDistance(candidate, from, to, segmentLength);
            if (distance < 0.0) continue;
            // A hit at the segment endpoint is a contact at max range and counts. Equal distances
            // break on the lower entity id so the answer is stable for repeated equal queries.
            boolean nearer = nearest == null || distance < nearestDistance
                    || (distance == nearestDistance && candidate.getId() < nearest.getId());
            if (nearer) {
                nearestDistance = distance;
                nearest = candidate;
            }
        }
        if (nearest != null) out.entity(nearest.getId(), nearestDistance);
    }

    /**
     * Distance from {@code from} to the first contact of the inflated hitbox with the inclusive
     * segment {@code [from, to]}, or a negative value when there is no contact.
     *
     * <p>Vanilla's {@link AABB#clip} uses a strict exit-parameter bound, so it reports nothing for a
     * segment that ends exactly on the box, and it also treats a start inside the box as "no hit".
     * Both are contacts at zero remaining distance for a swept projectile. Because the caller's
     * segment is already clipped strictly before an unloaded boundary, this can never create an
     * entity contact in a chunk that is not loaded.
     */
    static double sweptHitDistance(LivingEntity candidate, Vec3 from, Vec3 to, double segmentLength) {
        if (!(segmentLength > 0.0)) return SegmentBoxContact.NO_CONTACT;
        AABB box = candidate.getBoundingBox().inflate(ENTITY_INFLATION);
        return sweptDistance(box, from, to, segmentLength);
    }

    /** Pure inclusive-segment distance against an already inflated hitbox; testable without a world. */
    static double sweptDistance(AABB box, Vec3 from, Vec3 to, double segmentLength) {
        if (!(segmentLength > 0.0)) return SegmentBoxContact.NO_CONTACT;
        double dirX = (to.x - from.x) / segmentLength;
        double dirY = (to.y - from.y) / segmentLength;
        double dirZ = (to.z - from.z) / segmentLength;
        return SegmentBoxContact.distance(from.x, from.y, from.z, dirX, dirY, dirZ, segmentLength,
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    private boolean hittable(LivingEntity candidate) {
        return candidate.isAlive() && !candidate.isRemoved() && candidate.isPickable()
                && !candidate.isSpectator() && !owner.equals(candidate.getUUID());
    }

    /**
     * One explosion at a verified contact. The caster is excluded, only alive and hittable targets
     * take part, each target is hit at most once, and line of sight starts just behind the contact
     * on the projectile's own approach side so a wall contact does not occlude itself. No block
     * damage is performed and the swept entity receives no extra direct hit.
     */
    static ProjectileBlast.Result explode(ServerLevel level, UUID owner, Vec3 contact, Vec3 direction,
                                          ProjectileTuning tuning) {
        double radius = tuning.radiusBlocks();
        AABB area = AABB.ofSize(contact, radius * 2.0, radius * 2.0, radius * 2.0);
        List<LivingEntity> nearby = level.getEntitiesOfClass(LivingEntity.class, area,
                candidate -> candidate.isAlive() && !candidate.isRemoved() && candidate.isPickable()
                        && !candidate.isSpectator() && !owner.equals(candidate.getUUID()));

        List<LivingEntity> entities = new ArrayList<>(nearby.size());
        ProjectileBlast.Target[] targets = new ProjectileBlast.Target[nearby.size()];
        for (int index = 0; index < nearby.size(); index++) {
            LivingEntity living = nearby.get(index);
            Vec3 center = living.getBoundingBox().getCenter();
            entities.add(living);
            targets[index] = new ProjectileBlast.Target(living.getId(), center.x, center.y, center.z,
                    living.isAlive());
        }

        Vec3 exposed = contact.add(direction.scale(-EXPOSED_OFFSET));
        int[] ids = new int[targets.length];
        ServerPlayer caster = level.getServer().getPlayerList().getPlayer(owner);
        int excludedId = caster != null && caster.level() == level ? caster.getId() : -1;
        return ProjectileBlast.apply(contact.x, contact.y, contact.z, radius, excludedId, targets,
                (id, x, y, z) -> lineOfSightClear(level, exposed, new Vec3(x, y, z)),
                id -> hurt(level, owner, entities, id, tuning.damage()),
                ids);
    }

    /**
     * Blast line of sight with the same loaded-chunk rule as the flight: the ray is bounded before
     * {@code level.clip}, so an impact near a loaded boundary can never force the clip to sample an
     * unloaded chunk. A target whose ray leaves loaded space is not visible.
     */
    static boolean lineOfSightClear(ServerLevel level, Vec3 from, Vec3 to) {
        double boundary = LoadedBoundary.limit(from.x, from.y, from.z, to.x, to.y, to.z,
                (chunkX, chunkZ) -> level.getChunkSource().hasChunk(chunkX, chunkZ));
        if (!lineOfSightAllowed(boundary)) return false;
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    /** A finite loaded limit means the ray leaves loaded space before the target. */
    static boolean lineOfSightAllowed(double loadedBoundary) {
        return !Double.isFinite(loadedBoundary);
    }

    private static boolean hurt(ServerLevel level, UUID owner, List<LivingEntity> entities, int id,
                                double damage) {
        LivingEntity target = null;
        for (LivingEntity candidate : entities) if (candidate.getId() == id) { target = candidate; break; }
        // Recheck validity and current state at the exact moment of application.
        if (target == null || target.isRemoved() || !target.isAlive() || target.level() != level
                || target.isSpectator() || owner.equals(target.getUUID())) {
            return false;
        }
        ServerPlayer caster = level.getServer().getPlayerList().getPlayer(owner);
        // A fired projectile keeps its stable owner identity even when the caster left; the damage
        // source then has no causing entity instead of borrowing an unrelated one.
        var source = level.damageSources().explosion(caster != null && caster.level() == level ? caster : null, null);
        return target.hurt(source, (float) damage);
    }
}
