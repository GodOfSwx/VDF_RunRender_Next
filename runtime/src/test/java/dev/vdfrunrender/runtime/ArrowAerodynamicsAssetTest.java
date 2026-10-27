package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.AerodynamicStylePreset;
import dev.vdfrunrender.api.ProjectileRequest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ArrowAerodynamicsAssetTest {
    private static final String ASSET = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/aero_arrow.vdf.json";
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:audit/aero_arrow");

    private static Model.Definition load() throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        return VdfLoader.load(Files.readString(root.resolve(ASSET)));
    }

    @Test
    void assetBindsFlowCutSlenderArrowAerodynamics() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        assertEquals(Model.EffectKind.PROJECTILE, definition.metadata().effectKind());
        assertTrue(ProjectileFlight.enabled(definition));

        var head = definition.components().get("arrow_head");
        assertNotNull(head);
        assertTrue(head.aerodynamics().enabled());
        assertEquals(AerodynamicStylePreset.FLOW_CUT,
                AerodynamicStylePreset.get(head.aerodynamics().preset()));
        assertTrue(head.aerodynamics().hasBluntnessOverride());
        assertEquals(0.05, head.aerodynamics().bluntness(), 1e-12);
        assertTrue(head.aerodynamics().hasConeHalfAngleOverride());
        assertEquals(12.0, head.aerodynamics().coneHalfAngleDeg(), 1e-12);

        var source = new Vec3(0, 65, 0);
        var target = new Vec3(0, 65, 48);
        var request = new ProjectileRequest(ID, source, target, 90.0, 0x1234L);
        var manager = new VdfRuntimeManager(2, 64);
        var instance = manager.playProjectileDefinition(definition, request);

        // Arrow uses the dynamic aerodynamic wake system (flow_cut preset) rather than the fixed sphere air_tunnel
        assertNull(instance.airTunnelPlayback, "Arrow with flow_cut preset does not use the blunt sphere air-tunnel");
        assertNotNull(instance.aerodynamicMailbox, "Arrow creates aerodynamic mailbox for attached shock rendering");
        assertNotNull(instance.wakePlayback, "Arrow creates dynamic wake playback for crescent shock pulses");
        assertNotNull(instance.aerodynamicGeometry, "Extracted aerodynamic geometry must be non-null");

        // Verify slender aerodynamic characteristics
        assertTrue(instance.aerodynamicGeometry.baseRadius <= 0.10, "Arrow base radius should be slender (<= 0.10m)");
        assertEquals(0.05, instance.boundGeometry.getNoseBluntness(), 1e-6, "Bound geometry receives bluntness override (0.05)");
        assertTrue(instance.aerodynamicGeometry.bluntness <= 0.10, "Extracted arrow mesh bluntness should be sharp (<= 0.10)");
        assertEquals(Math.toRadians(12.0), instance.boundGeometry.getConeHalfAngleRad(), 1e-6);

        // Simulate flight
        for (int tick = 0; tick < 5; tick++) {
            manager.tick(0.04);
        }

        int headRow = instance.findBoundOrHeadRow(instance.current);
        assertTrue(headRow >= 0);
        instance.sampleComponent(headRow, 1.0f);
        assertTrue(instance.sample.z > 15.0, "Arrow should progress along flight path: " + instance.sample.z);
        assertFalse(instance.isFinished());
    }
}
