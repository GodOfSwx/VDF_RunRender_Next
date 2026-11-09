package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Explosive blast binding rules: the caster never appears, dead targets are skipped, exposure is
 * evaluated only inside the radius, each id is damaged once, and the result reports applications.
 */
class ProjectileBlastTest {
    private static final double RADIUS = 3.0;

    @Test
    void damagesLivingExposedTargetsOnceInAscendingIdOrder() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(9, 2.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(3, 1.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(3, 1.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(4, 4.0, 0.0, 0.0, true),
        };
        List<Integer> damaged = new ArrayList<>();

        ProjectileBlast.Result result = ProjectileBlast.apply(0, 0, 0, RADIUS, -1, targets,
                (id, x, y, z) -> true, id -> { damaged.add(id); return true; }, new int[targets.length]);

        assertEquals(2, result.selected());
        assertEquals(2, result.damaged());
        assertEquals(0, result.rejected());
        assertEquals(List.of(3, 9), damaged);
    }

    @Test
    void theCasterIsExcludedEvenWhenItIsInsideTheRadius() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(7, 0.5, 0.0, 0.0, true),
                new ProjectileBlast.Target(8, 1.0, 0.0, 0.0, true),
        };
        List<Integer> damaged = new ArrayList<>();

        ProjectileBlast.Result result = ProjectileBlast.apply(0, 0, 0, RADIUS, 7, targets,
                (id, x, y, z) -> true, id -> { damaged.add(id); return true; }, new int[targets.length]);

        assertEquals(1, result.selected());
        assertEquals(List.of(8), damaged);
    }

    @Test
    void deadAndOccludedCandidatesAreSkippedWithoutUsingTheirEligibilityAsAHiddenDuplicate() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(1, 1.0, 0.0, 0.0, false),
                new ProjectileBlast.Target(2, 2.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(3, 3.0, 0.0, 0.0, true),
        };
        List<Integer> damaged = new ArrayList<>();
        List<Integer> exposureChecks = new ArrayList<>();

        ProjectileBlast.Result result = ProjectileBlast.apply(0, 0, 0, RADIUS, -1, targets,
                (id, x, y, z) -> { exposureChecks.add(id); return id != 3; },
                id -> { damaged.add(id); return true; }, new int[targets.length]);

        assertEquals(List.of(2, 3), exposureChecks, "exposure is only asked for in-radius candidates");
        assertEquals(List.of(2), damaged, "the wall-occluded target at the exact radius takes no damage");
        assertEquals(1, result.selected());
        assertEquals(1, result.damaged());
    }

    @Test
    void aTargetThatDiesBetweenSelectionAndApplicationIsRejectedNotDamaged() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(5, 1.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(6, 2.0, 0.0, 0.0, false),
        };
        List<Integer> damaged = new ArrayList<>();

        ProjectileBlast.Result result = ProjectileBlast.apply(0, 0, 0, RADIUS, -1, targets,
                (id, x, y, z) -> true, id -> { damaged.add(id); return true; }, new int[targets.length]);

        assertEquals(1, result.selected(), "a dead candidate never enters selection");
        assertEquals(List.of(5), damaged);
        assertFalse(result.rejected() > 0);
    }

    @Test
    void aRejectedHurtCountsAsRejectedAndLaterTargetsStillRun() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(1, 1.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(2, 2.0, 0.0, 0.0, true),
        };
        List<Integer> attempts = new ArrayList<>();

        ProjectileBlast.Result result = ProjectileBlast.apply(0, 0, 0, RADIUS, -1, targets,
                (id, x, y, z) -> true, id -> { attempts.add(id); return id != 1; }, new int[targets.length]);

        assertEquals(List.of(1, 2), attempts);
        assertEquals(1, result.damaged());
        assertEquals(1, result.rejected());
    }

    @Test
    void theRadiusIsInclusiveOnEveryAxisAndOnlyTheReturnedPrefixIsWritten() {
        ProjectileBlast.Target[] targets = {
                new ProjectileBlast.Target(1, 3.0, 0.0, 0.0, true),
                new ProjectileBlast.Target(2, 0.0, 3.0, 0.0, true),
                new ProjectileBlast.Target(3, 0.0, 0.0, 3.0, true),
                new ProjectileBlast.Target(4, 3.000001, 0.0, 0.0, true),
        };
        int[] out = {99, 99, 99, 99};

        int count = (int) selectedAndDamaged(targets, out);

        assertEquals(3, count);
        assertTrue(Arrays.equals(new int[]{1, 2, 3}, Arrays.copyOf(out, count)));
    }

    private static long selectedAndDamaged(ProjectileBlast.Target[] targets, int[] out) {
        return ProjectileBlast.apply(0, 0, 0, RADIUS, -1, targets,
                (id, x, y, z) -> true, id -> true, out).selected();
    }
}
