package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.LaserSpec;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runtime presentation path: the shipped laser asset can be instantiated at the release pose,
 * exposes its live length through the existing RUNTIME parameter update, and starts at the authored
 * duration without an impact phase.
 */
class LaserBeamRuntimeTest {
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:gameplay/laser_beam");

    @Test
    void theBeamStartsAtTheReleasePoseWithTheReleaseLength() {
        var definition = VdfLoader.load(asset());
        VdfDefinitionRegistry.validate(definition);
        Vec3 origin = new Vec3(1.5, 65.2, -3.5);
        Vec3 direction = new Vec3(0.0, 0.0, 1.0);
        VdfInstance instance = new VdfInstance(definition, origin, direction,
                Map.of(LaserAdapter.REACH_PARAMETER, 12.0), 77L);

        assertNotNull(instance);
        assertEquals(origin, instance.placementOrigin());
        assertEquals(0.0, instance.pose.basis[6], 1e-12);
        assertEquals(0.0, instance.pose.basis[7], 1e-12);
        assertEquals(1.0, instance.pose.basis[8], 1e-12, "local +Z follows the release direction");

        instance.tick(.05);
        instance.sampleComponent(0, 0.0f);
        var sample = instance.sample;
        assertTrue(sample.geomParam0 > 0.0, "the glow hull has a visible length");
        assertEquals(12.0, sample.geomParam0, 1e-6, "the parametrized hull length is the runtime reach");
    }

    @Test
    void aLiveReachUpdateChangesTheHullLengthWithoutReplayingTheBeam() {
        var definition = VdfLoader.load(asset());
        VdfInstance instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1),
                Map.of(LaserAdapter.REACH_PARAMETER, LaserSpec.PROTOTYPE.rangeBlocks()), 5L);
        instance.tick(.05);
        instance.sampleComponent(0, 0.0f);
        assertEquals(16.0, instance.sample.geomParam0, 1e-6);

        instance.updateParameters(Map.of(LaserAdapter.REACH_PARAMETER, 4.5));
        instance.tick(.05);
        instance.sampleComponent(0, 0.0f);
        assertEquals(4.5, instance.sample.geomParam0, 1e-6,
                "the RUNTIME parameter is the documented live cutoff path");
    }

    private static String asset() {
        try (var stream = LaserBeamRuntimeTest.class.getClassLoader().getResourceAsStream(
                "assets/vdfrunrender/vdf/gameplay/laser_beam.vdf.json")) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException error) {
            throw new AssertionError(error);
        }
    }
}
