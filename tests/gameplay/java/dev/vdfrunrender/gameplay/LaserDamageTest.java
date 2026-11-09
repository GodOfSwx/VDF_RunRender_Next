package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** One damage call per selected target, ascending id, caster excluded, no duplicates. */
class LaserDamageTest {
    private static final LaserSpec SPEC = new LaserSpec(4, 20, 36, 12, 40, 16.0, 0.35, 3.0, 5.0);

    @Test
    void eachTargetIsHitExactlyOnceInAscendingIdOrder() {
        LaserCandidate[] candidates = {
                box(9, 11), box(3, 9), box(7, 10), box(9, 11)
        };
        int[] out = new int[candidates.length];
        List<Integer> hits = new ArrayList<>();

        LaserDamage.Result result = LaserDamage.apply(SPEC, 0, 64, 8, 0, 0, 1, 16.0, -1,
                candidates, id -> { hits.add(id); return true; }, out);

        assertEquals(List.of(3, 7, 9), hits);
        assertEquals(3, result.selected());
        assertEquals(3, result.damaged());
        assertEquals(0, result.rejected());
    }

    @Test
    void theCasterAndRejectedHitsAreNotDamaged() {
        LaserCandidate caster = box(2, 9);
        LaserCandidate target = box(4, 10);
        int[] out = new int[2];
        List<Integer> hits = new ArrayList<>();

        LaserDamage.Result result = LaserDamage.apply(SPEC, 0, 64, 8, 0, 0, 1, 16.0, 2,
                new LaserCandidate[]{caster, target}, id -> { hits.add(id); return false; }, out);

        assertEquals(List.of(4), hits);
        assertEquals(1, result.selected());
        assertEquals(0, result.damaged());
        assertEquals(1, result.rejected());
    }

    @Test
    void anInvisibleSelectedTargetIsRejectedBeforeDamage() {
        LaserCandidate hidden = box(4, 10);
        LaserCandidate visible = box(5, 11);
        int[] out = new int[2];
        List<Integer> hits = new ArrayList<>();

        LaserDamage.Result result = LaserDamage.apply(SPEC, 0, 64, 8, 0, 0, 1, 16.0, -1,
                new LaserCandidate[]{hidden, visible},
                (id, x, y, z) -> id != 4, id -> { hits.add(id); return true; }, out);

        assertEquals(List.of(5), hits, "a target hidden by a thin block is never damaged");
        assertEquals(1, result.selected());
        assertEquals(1, result.damaged());
    }

    private static LaserCandidate box(int id, double z) {
        return new LaserCandidate(id, -0.45, 63.55, z - 0.45, 0.45, 64.45, z + 0.45);
    }
}
