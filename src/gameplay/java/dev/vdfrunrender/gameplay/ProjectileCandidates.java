package dev.vdfrunrender.gameplay;

/**
 * Scratch holder for one {@link ProjectileWorldQuery} answer. It is reused every tick: the engine
 * calls {@link #clear()} before each query and reads it immediately after, so a steady-state step
 * allocates nothing here.
 *
 * <p>Distances are measured from the queried segment start. Adapters may call the setters in any
 * order and any number of times; each setter keeps the nearest candidate. {@link #NO_HIT} means
 * "no such fact on this segment".
 */
public final class ProjectileCandidates {
    /** Sentinel for "no entity candidate"; never a valid entity id. */
    public static final int NO_ENTITY = -1;

    private double blockDistance = StrikeOrdering.NO_HIT;
    private double entityDistance = StrikeOrdering.NO_HIT;
    private int entityId = NO_ENTITY;
    private double unloadedDistance = StrikeOrdering.NO_HIT;

    public void clear() {
        blockDistance = StrikeOrdering.NO_HIT;
        entityDistance = StrikeOrdering.NO_HIT;
        entityId = NO_ENTITY;
        unloadedDistance = StrikeOrdering.NO_HIT;
    }

    /** Records a blocking contact at {@code distance} from the segment start. */
    public void block(double distance) {
        requireDistance(distance);
        if (distance < blockDistance) blockDistance = distance;
    }

    /** Records an entity contact at {@code distance}; a nearer entity replaces a farther one. */
    public void entity(int id, double distance) {
        if (id < 0) throw new IllegalArgumentException("entity id must be non-negative");
        requireDistance(distance);
        if (distance < entityDistance || (distance == entityDistance && id < entityId)) {
            entityDistance = distance;
            entityId = id;
        }
    }

    /**
     * Records the loaded/unloaded boundary at {@code distance} from the segment start. The flight
     * stops there without impact and without asking the adapter to load anything.
     */
    public void unloaded(double distance) {
        requireDistance(distance);
        if (distance < unloadedDistance) unloadedDistance = distance;
    }

    public double blockDistance() { return blockDistance; }

    public double entityDistance() { return entityDistance; }

    public int entityId() { return entityId; }

    public double unloadedDistance() { return unloadedDistance; }

    public boolean hasBlock() { return blockDistance != StrikeOrdering.NO_HIT; }

    public boolean hasEntity() { return entityId != NO_ENTITY; }

    public boolean hasUnloaded() { return unloadedDistance != StrikeOrdering.NO_HIT; }

    private static void requireDistance(double distance) {
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("candidate distance must be finite and non-negative");
        }
    }
}
