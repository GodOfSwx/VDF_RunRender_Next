package dev.vdfrunrender.gameplay;

/**
 * Pure flight arithmetic for a straight travelling projectile. Minecraft-free: the caller supplies a
 * {@link ProjectileWorldQuery} and receives a terminal event, never a world write.
 *
 * <p>Two contact modes exist and they are deliberately different:
 *
 * <ul>
 *   <li><b>Stopping</b> — the first block or entity contact ends the flight. This is the default and
 *       what every non-piercing skill relies on.</li>
 *   <li><b>Piercing</b> — entity contacts are reported to the caller but do not end the flight; only a
 *       block, the unloaded boundary, or the range limit does. Blocks still stop a piercing
 *       projectile: passing through terrain would let a player damage targets in a sealed room.</li>
 * </ul>
 *
 * <p>A piercing flight reports each entity id at most once across the whole flight, not once per
 * tick. A single entity can be swept on two consecutive ticks when it straddles a tick boundary, and
 * the caller would otherwise apply damage twice for one pass.
 *
 * <p>Allocation: a non-piercing flight allocates nothing per step. A piercing flight copies its
 * newly-hit ids into a caller-supplied buffer, so it allocates nothing either; the caller decides
 * whether to build objects from them.
 */
public final class ProjectileFlight {
    /** Sentinel target id for a terminal event that has no entity target. */
    public static final int NO_TARGET = -1;

    /** Terminal kinds. {@code NONE} never appears in an event. */
    public enum Terminal { NONE, BLOCK, ENTITY, EXPIRED, UNLOADED }

    /**
     * The single terminal event of a flight. {@code step} is the 1-based advance count that produced
     * it; {@code x/y/z} is the position at which the flight stopped.
     */
    public record Event(Terminal kind, long step, double x, double y, double z, int targetId) {
        public Event {
            if (kind == null || kind == Terminal.NONE) {
                throw new IllegalArgumentException("a terminal event needs a terminal kind");
            }
            if (step < 1) throw new IllegalArgumentException("step must be positive");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("event position must be finite");
            }
        }
    }

    private final ProjectileSpec spec;
    private final double originX, originY, originZ;
    private final double directionX, directionY, directionZ;
    private final boolean pierce;

    /** Entity ids already reported by a piercing flight; fixed capacity, never grows. */
    private final int[] hitIds;
    private int hitCount;

    private double travelled;
    private long steps;
    private Event terminal;

    /** Ids first hit by the most recent step, written for the caller to consume immediately. */
    private final int[] newHits;
    private int newHitCount;

    /** Reused query holder; the query contract requires the caller to clear and read it immediately. */
    private final ProjectileCandidates candidates = new ProjectileCandidates();

    private ProjectileFlight(ProjectileSpec spec,
                             double originX, double originY, double originZ,
                             double directionX, double directionY, double directionZ,
                             boolean pierce) {
        this.spec = spec;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.directionX = directionX;
        this.directionY = directionY;
        this.directionZ = directionZ;
        this.pierce = pierce;
        // A piercing projectile can never report more distinct ids than this; a growable set would be
        // the only allocation inside the step loop for no benefit.
        this.hitIds = pierce ? new int[64] : new int[0];
        this.newHits = pierce ? new int[64] : new int[0];
    }

    /**
     * Starts a stopping flight. The direction is normalised once here: callers pass a look vector,
     * which is unit-length only for a level, cardinal aim, so normalising at launch is what keeps the
     * per-tick travel equal to the spec speed for every aim.
     */
    public static ProjectileFlight launch(double originX, double originY, double originZ,
                                          double directionX, double directionY, double directionZ,
                                          ProjectileSpec spec) {
        return launch(originX, originY, originZ, directionX, directionY, directionZ, spec, false);
    }

    /** Starts a flight that may pass through entity contacts. */
    public static ProjectileFlight launch(double originX, double originY, double originZ,
                                          double directionX, double directionY, double directionZ,
                                          ProjectileSpec spec, boolean pierce) {
        if (spec == null) throw new IllegalArgumentException("spec is required");
        requireFinite(originX, "originX");
        requireFinite(originY, "originY");
        requireFinite(originZ, "originZ");
        requireFinite(directionX, "directionX");
        requireFinite(directionY, "directionY");
        requireFinite(directionZ, "directionZ");
        double lengthSquared = directionX * directionX + directionY * directionY + directionZ * directionZ;
        if (!(lengthSquared > 1.0e-18)) {
            throw new IllegalArgumentException("direction must be non-zero");
        }
        double inverse = 1.0 / Math.sqrt(lengthSquared);
        return new ProjectileFlight(spec, originX, originY, originZ,
                directionX * inverse, directionY * inverse, directionZ * inverse, pierce);
    }

    public ProjectileSpec spec() { return spec; }

    public boolean piercing() { return pierce; }

    /** Total distance travelled so far; never exceeds the spec range. */
    public double travelled() { return travelled; }

    /** Number of advances performed, terminal one included. */
    public long steps() { return steps; }

    public double x() { return originX + directionX * travelled; }

    public double y() { return originY + directionY * travelled; }

    public double z() { return originZ + directionZ * travelled; }

    public double directionX() { return directionX; }

    public double directionY() { return directionY; }

    public double directionZ() { return directionZ; }

    /** The terminal event, or {@code null} while the projectile is still flying. */
    public Event terminalEvent() { return terminal; }

    /** True once this flight has produced its single terminal event. */
    public boolean isTerminal() { return terminal != null; }

    public Terminal terminal() { return terminal == null ? Terminal.NONE : terminal.kind(); }

    /**
     * Entity ids first hit by the most recent {@link #step}, in contact order. Always empty for a
     * stopping flight, which terminates on the entity instead of reporting it.
     *
     * <p>The returned array is owned by this flight and is overwritten by the next step: callers must
     * consume it before advancing again. That is the price of not allocating per contact.
     */
    public int[] newHits() { return newHits; }

    /** How many entries of {@link #newHits()} are valid; zero when nothing new was hit. */
    public int newHitCount() { return newHitCount; }

    /**
     * Advances one tick. The swept segment runs from the current position to
     * {@code min(travelled + speed, range)}. A block or the unloaded boundary terminates the flight;
     * an entity terminates it only when not piercing. Returns the terminal event the first time it
     * happens, then every later call returns {@code null} and changes nothing.
     */
    public Event step(ProjectileWorldQuery world) {
        if (world == null) throw new IllegalArgumentException("world is required");
        if (terminal != null) return null;
        steps++;
        newHitCount = 0;

        double remaining = spec.rangeBlocks() - travelled;
        double advance = Math.min(spec.speedBlocksPerTick(), remaining);
        double fromX = x(), fromY = y(), fromZ = z();
        travelled += advance;
        double toX = x(), toY = y(), toZ = z();

        ProjectileCandidates candidates = this.candidates;
        candidates.clear();
        world.query(fromX, fromY, fromZ, toX, toY, toZ, candidates);

        // The unloaded boundary is an exclusive limit: the first position that is not loaded. A
        // candidate sitting exactly on it is not observable, so the flight stops there instead of
        // reporting a contact that may be inside unloaded space.
        double unloaded = candidates.unloadedDistance();
        boolean bounded = unloaded <= advance;
        double limit = bounded ? unloaded : advance;
        double block = candidates.blockDistance();
        double entity = candidates.entityDistance();
        boolean hasEntity = candidates.hasEntity();
        if (bounded) {
            if (block >= limit) block = StrikeOrdering.NO_HIT;
            if (entity >= limit) {
                entity = StrikeOrdering.NO_HIT;
                hasEntity = false;
            }
        }

        int entityId = hasEntity ? candidates.entityId() : NO_TARGET;

        if (pierce && hasEntity && entityId >= 0 && !alreadyHit(entityId)) {
            // Record and keep travelling. The entity is reported now, at the contact distance, so the
            // caller applies damage at the right place rather than at the tick's end position.
            recordHit(entityId);
        }

        StrikeOrdering.Hit hit = StrikeOrdering.choose(limit, block,
                hasEntity && !pierce, entity);
        if (hit == StrikeOrdering.Hit.BLOCK) {
            travelled -= advance - block;
            terminal = new Event(Terminal.BLOCK, steps, x(), y(), z(), NO_TARGET);
            return terminal;
        }
        if (hit == StrikeOrdering.Hit.ENTITY) {
            travelled -= advance - entity;
            terminal = new Event(Terminal.ENTITY, steps, x(), y(), z(), entityId);
            return terminal;
        }
        if (bounded) {
            travelled -= advance - unloaded;
            terminal = new Event(Terminal.UNLOADED, steps, x(), y(), z(), NO_TARGET);
            return terminal;
        }
        if (travelled >= spec.rangeBlocks() - 1.0e-9) {
            terminal = new Event(Terminal.EXPIRED, steps, x(), y(), z(), NO_TARGET);
            return terminal;
        }
        return null;
    }

    private boolean alreadyHit(int id) {
        for (int i = 0; i < hitCount; i++) {
            if (hitIds[i] == id) return true;
        }
        return false;
    }

    private void recordHit(int id) {
        if (hitCount >= hitIds.length) return;
        hitIds[hitCount++] = id;
        if (newHitCount < newHits.length) newHits[newHitCount++] = id;
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name + " must be finite");
    }
}
