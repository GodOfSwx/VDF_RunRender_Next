package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.ProjectileTuning;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verified numbers of the playable prototype: 24 blocks at 0.8 blocks/tick, a 40-tick independent
 * cooldown, 6 damage in a 3-block sphere, and a bounded per-server active set.
 */
class ProjectileTuningTest {
    @Test
    void prototypeNumbersMatchTheRequestedSkill() {
        ProjectileTuning tuning = ProjectileTuning.PROTOTYPE;
        assertEquals(24.0, tuning.flight().rangeBlocks(), 0.0);
        assertEquals(0.8, tuning.flight().speedBlocksPerTick(), 0.0);
        assertEquals(40, tuning.cooldownTicks());
        assertEquals(6.0, tuning.damage(), 0.0);
        assertEquals(3.0, tuning.radiusBlocks(), 0.0);
        assertEquals(32, tuning.maxActive());
        assertEquals(30, tuning.flight().rangeBlocks() / tuning.flight().speedBlocksPerTick(),
                "24 / 0.8 is exactly 30 advances, so the flight is tick-stable");
    }

    @Test
    void launchPoseIsTheServersEyePositionAndViewVector() {
        Vec3 eye = new Vec3(1.0, 65.62, -3.0);
        Vec3 view = new Vec3(0.0, 0.0, 1.0);
        Vec3 target = eye.add(view.scale(ProjectileTuning.PROTOTYPE.flight().rangeBlocks()));
        assertEquals(new Vec3(1.0, 65.62, 21.0), target);
    }
}
