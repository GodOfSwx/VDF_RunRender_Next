package dev.vdfrunrender.gameplay.runtime;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The server's release yaw is converted with Minecraft's yaw convention, not an invented one. */
class SweepAdapterDirectionTest {
    @Test
    void yawZeroLooksTowardPositiveZ() {
        Vec3 forward = SweepAdapter.horizontalForward(0.0f);
        assertEquals(0.0, forward.x, 1e-9);
        assertEquals(0.0, forward.y, 1e-9, "pitch is intentionally ignored");
        assertEquals(1.0, forward.z, 1e-9);
    }

    @Test
    void yawNinetyLooksTowardNegativeX() {
        Vec3 forward = SweepAdapter.horizontalForward(90.0f);
        assertEquals(-1.0, forward.x, 1e-9);
        assertEquals(0.0, forward.z, 1e-9);
    }

    @Test
    void yawMinusNinetyLooksTowardPositiveXAndAlwaysHasUnitHorizontalLength() {
        Vec3 forward = SweepAdapter.horizontalForward(-90.0f);
        assertEquals(1.0, forward.x, 1e-9);
        assertEquals(0.0, forward.z, 1e-9);
        for (float yaw : new float[]{-720.0f, -179.5f, 0.0f, 44.0f, 181.0f, 720.0f}) {
            Vec3 unit = SweepAdapter.horizontalForward(yaw);
            assertEquals(1.0, Math.hypot(unit.x, unit.z), 1e-9);
        }
    }
}
