package dev.vdfrunrender.gameplay;

import java.util.Objects;

/**
 * One closed-sphere explosive impact. Selection itself is {@link AreaTargets}; this class only adds
 * the projectile's binding rules: the caster is never a target, only alive and exposed candidates
 * take part, and every selected target is damaged at most once, in ascending id order.
 *
 * <p>Exposure is the binding's line-of-sight rule (called only for candidates already inside the
 * radius). Damage is re-checked against the target's current alive flag immediately before the
 * callback, so a target that died during selection is counted as rejected rather than damaged.
 */
public final class ProjectileBlast {
    public record Target(int id, double centerX, double centerY, double centerZ, boolean alive) {
        public Target {
            if (id < 0) throw new IllegalArgumentException("id must be non-negative");
            if (!Double.isFinite(centerX) || !Double.isFinite(centerY) || !Double.isFinite(centerZ)) {
                throw new IllegalArgumentException("candidate center must be finite");
            }
        }
    }

    @FunctionalInterface
    public interface Exposure {
        boolean exposed(int id, double centerX, double centerY, double centerZ);
    }

    @FunctionalInterface
    public interface Damage {
        /** Applies the hit; the boolean is the damage result, not a claim about exact HP loss. */
        boolean damage(int id);
    }

    public record Result(int selected, int damaged, int rejected) {}

    private ProjectileBlast() {}

    /**
     * Selects and damages. {@code out} must hold every target; only its returned prefix is written.
     * {@code excludedId} is the caster's current entity id, or a negative value when the caster is
     * gone (owner identity is already enforced by the caller's candidate filter).
     */
    public static Result apply(double centerX, double centerY, double centerZ, double radius,
                               int excludedId, Target[] targets, Exposure exposure, Damage damage, int[] out) {
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(exposure, "exposure");
        Objects.requireNonNull(damage, "damage");
        AreaCandidate[] candidates = new AreaCandidate[targets.length];
        for (int index = 0; index < targets.length; index++) {
            Target target = Objects.requireNonNull(targets[index], "target");
            candidates[index] = new AreaCandidate(target.id(), target.centerX(), target.centerY(), target.centerZ());
        }

        int count = AreaTargets.selectInto(centerX, centerY, centerZ, radius, candidates,
                (id, x, y, z) -> {
                    Target target = find(targets, id);
                    return id != excludedId && target != null && target.alive() && exposure.exposed(id, x, y, z);
                }, out);

        int damaged = 0;
        int rejected = 0;
        for (int index = 0; index < count; index++) {
            Target target = find(targets, out[index]);
            if (target == null || !target.alive()) {
                rejected++;
                continue;
            }
            if (damage.damage(target.id())) damaged++;
            else rejected++;
        }
        return new Result(count, damaged, rejected);
    }

    private static Target find(Target[] targets, int id) {
        for (Target target : targets) if (target.id() == id) return target;
        return null;
    }
}
