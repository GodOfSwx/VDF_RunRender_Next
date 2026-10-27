package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification of the streamlined Laser Beam Showcase VFX:
 * Focuses purely on the clean, sustained beam firing presentation:
 * 1. Instantaneous fire: all beam components activate at t=0.0 without pre-charge delay or mini orbs.
 * 2. Visual layout matching in-game capture:
 *    - Bright white emitter core orb & cyan plasma shell.
 *    - Three concentric accelerator torus rings (purple base at z=0, cyan mid at z=0.75, purple front at z=1.65).
 *    - Intense straight white laser core (STAR 8, 28m reach, high-speed texture scroll).
 *    - Helical outer plasma sheath (STAR 6, 720° twist).
 * 3. Pure straight trajectory: zero droop / sag / downward rotation throughout firing duration.
 */
public class SpatialSingularityLaserTest {

    @Test
    public void testSpatialSingularityLaserVdf() throws Exception {
        Path path = Path.of("examples/spatial_singularity_laser.vdf.json");
        assertTrue(Files.exists(path), "VDF example file must exist");

        String json = Files.readString(path);
        Model.Definition def = VdfLoader.load(json);

        assertNotNull(def, "VDF must load cleanly");
        assertEquals("vdfrunrender:spatial_singularity_laser", def.id());
        assertEquals(Model.EffectKind.BEAM, def.metadata().effectKind());

        // 1. Verify instant activation of core beam components at t=0.0
        var coreComp = def.components().get("energy_core_orb");
        assertNotNull(coreComp);
        assertEquals(0.0, coreComp.activationSeconds(), 1e-6, "Core orb must activate immediately at t=0.0");
        assertEquals(3.0, coreComp.emission().elementLifetimeSeconds(), 1e-6);

        var laserComp = def.components().get("laser_beam_core");
        assertNotNull(laserComp);
        assertEquals(0.0, laserComp.activationSeconds(), 1e-6, "Laser beam must fire immediately at t=0.0");
        assertEquals(3.0, laserComp.emission().elementLifetimeSeconds(), 1e-6);

        var sheathComp = def.components().get("laser_plasma_sheath");
        assertNotNull(sheathComp);
        assertEquals(0.0, sheathComp.activationSeconds(), 1e-6, "Plasma sheath must fire immediately at t=0.0");

        // 2. Verify 3 Concentric Accelerator Rings matching screenshot layout
        var ringBase = def.components().get("muzzle_ring_base");
        assertNotNull(ringBase, "Base ring (purple) must exist at z=0.0");
        assertEquals(0.0, ringBase.staticOffset().z(), 1e-6);
        assertEquals("plasma_violet_mat", ringBase.material());

        var ringMid = def.components().get("muzzle_ring_mid");
        assertNotNull(ringMid, "Mid ring (cyan) must exist");
        var midPath = def.paths().get(ringMid.path());
        assertNotNull(midPath, "Mid ring must have a path");
        assertEquals(0.75, midPath.start().z(), 1e-6, "Mid ring path must start at z=0.75 along camera forward");
        assertEquals("plasma_cyan_mat", ringMid.material());

        var ringFront = def.components().get("muzzle_ring_front");
        assertNotNull(ringFront, "Front ring (purple) must exist");
        var frontPath = def.paths().get(ringFront.path());
        assertNotNull(frontPath, "Front ring must have a path");
        assertEquals(1.65, frontPath.start().z(), 1e-6, "Front ring path must start at z=1.65 along camera forward");
        assertEquals("plasma_violet_mat", ringFront.material());

        // 3. Verify Laser Core Beam Spline Geometry (28m reach, straight STAR section)
        var laserGeo = (Model.SplineMeshGeometry) def.geometries().get("laser_core_beam_geo").spec();
        assertNotNull(laserGeo);
        assertEquals(Model.SplineSection.STAR, laserGeo.section());
        assertEquals(8, laserGeo.sectionSides());
        assertEquals(28.0, laserGeo.controlPoints().get(3).z(), 1e-6);
        assertEquals(6.0, laserGeo.textureScrollSpeed(), 1e-6);

        // 4. Verify Helical Outer Plasma Sheath (STAR 6, 720° twist)
        var sheathGeo = (Model.SplineMeshGeometry) def.geometries().get("laser_plasma_sheath_geo").spec();
        assertNotNull(sheathGeo);
        assertEquals(Model.SplineSection.STAR, sheathGeo.section());
        assertEquals(6, sheathGeo.sectionSides());
        assertEquals(720.0, sheathGeo.twistDegrees(), 1e-6);
        assertTrue(sheathGeo.width() > laserGeo.width());

        // 5. Verify no droop/sag drivers: beam remains clean, straight, and sustained
        boolean hasPitchDrop = laserComp.drivers().stream()
                .anyMatch(d -> d.property().equals("transform.rotation"));
        assertFalse(hasPitchDrop, "Laser beam must stay straight without drooping or sagging");

        boolean hasYPositionDrop = laserComp.drivers().stream()
                .anyMatch(d -> d.property().equals("transform.position"));
        assertFalse(hasYPositionDrop, "Laser beam must maintain constant Y height without dropping");

        // 6. Verify Phase Composition
        var phase = def.phases().get("main");
        assertNotNull(phase);
        assertEquals(8, phase.components().size(), "Phase must contain exactly the 8 streamlined beam components");
        assertTrue(phase.components().contains("energy_core_orb"));
        assertTrue(phase.components().contains("energy_plasma_shell"));
        assertTrue(phase.components().contains("muzzle_ring_base"));
        assertTrue(phase.components().contains("muzzle_ring_mid"));
        assertTrue(phase.components().contains("muzzle_ring_front"));
        assertTrue(phase.components().contains("laser_beam_core"));
        assertTrue(phase.components().contains("laser_plasma_sheath"));
        assertTrue(phase.components().contains("muzzle_flash"));
    }
}
