package dev.vdfrunrender.gameplay;

/**
 * Applies one damage pulse to the selected targets: ascending-id order, at most one call per
 * target, and the caster never among them. The caller's callback re-checks live entity validity
 * and performs the vanilla hurt, so this class owns only the ordering and exactly-once rule.
 */
public final class LaserDamage {
    @FunctionalInterface
    public interface Damage {
        /** Applies the hit; the boolean is the damage result, not a claim about exact HP loss. */
        boolean damage(int id);
    }

    public record Result(int selected, int damaged, int rejected) {}

    private LaserDamage() {}

    /** Selects into {@code out} and damages each selected id exactly once. */
    public static Result apply(LaserSpec spec, double originX, double originY, double originZ,
                               double directionX, double directionY, double directionZ,
                               double reach, int excludedId, LaserCandidate[] candidates,
                               Damage damage, int[] out) {
        return apply(spec, originX, originY, originZ, directionX, directionY, directionZ,
                reach, excludedId, candidates, (id, x, y, z) -> true, damage, out);
    }

    /** As above, but a candidate whose box center fails {@code lineOfSight} is never damaged. */
    public static Result apply(LaserSpec spec, double originX, double originY, double originZ,
                               double directionX, double directionY, double directionZ,
                               double reach, int excludedId, LaserCandidate[] candidates,
                               LaserTargets.LineOfSight lineOfSight, Damage damage, int[] out) {
        int count = LaserTargets.selectInto(spec, originX, originY, originZ,
                directionX, directionY, directionZ, reach, excludedId, candidates,
                lineOfSight, out);
        int damaged = 0;
        int rejected = 0;
        for (int index = 0; index < count; index++) {
            if (damage.damage(out[index])) damaged++;
            else rejected++;
        }
        return new Result(count, damaged, rejected);
    }
}
