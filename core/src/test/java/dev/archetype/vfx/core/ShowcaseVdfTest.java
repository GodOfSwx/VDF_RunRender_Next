package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Validates the combined Milestone 1 (Temporal math, sin/cos oscillation, modulo looping)
 * and Milestone 2 (Dynamic geometry scaling, surface roughness/normal/cutoff, particle dimensions & drag)
 * features using the unified showcase VDF.
 */
public class ShowcaseVdfTest {

    @Test
    public void testM1AndM2ShowcaseVdf() throws Exception {
        Path vdfPath = Path.of("examples/m1_m2_showcase.vdf.json");
        String json = Files.readString(vdfPath);
        Model.Definition def = VdfLoader.load(json);

        assertNotNull(def, "Showcase VDF must load cleanly");
        assertEquals("archetypevfx:m1_m2_showcase", def.id());

        // Instantiate
        CoreEffectInstance inst = CoreEffectInstance.start(def);
        assertSame(def, inst.definition());

        // Initial snapshot at t = 0.0
        Model.Snapshot s0 = inst.snapshot();
        assertEquals(0.0, s0.effectTimeSeconds(), 1e-6);

        // --- 1. Milestone 1 Initial Assertions (t = 0.0) ---
        // Sphere scale at t=0: 1.0 + 0.15 * sin(0) = 1.0
        Model.ComponentSnapshot sphere0 = s0.components().stream().filter(c -> c.id().equals("comp_core_sphere")).findFirst().orElseThrow();
        assertEquals(1.0, sphere0.properties().scale().x(), 1e-4);
        assertEquals(1.0, sphere0.properties().scale().y(), 1e-4);
        assertEquals(1.0, sphere0.properties().scale().z(), 1e-4);

        // Core color at t=0: G = 0.5 + 0.4 * cos(0) = 0.9
        assertEquals(1.0, sphere0.properties().color().x(), 1e-4);
        assertEquals(0.9, sphere0.properties().color().y(), 1e-4);
        assertEquals(0.2, sphere0.properties().color().z(), 1e-4);

        // Core emission at t=0: 1.0 + 0.8 * sin(0) = 1.0
        assertEquals(1.0, sphere0.properties().emission(), 1e-4);

        // Annulus dissolve at t=0: (0.0 * 0.5) % 1.0 = 0.0
        Model.ComponentSnapshot ring0 = s0.components().stream().filter(c -> c.id().equals("comp_orbit_ring")).findFirst().orElseThrow();
        assertEquals(0.0, ring0.properties().dissolve(), 1e-4);

        // Spire opacity at t=0: 0.6 + 0.3 * sin(0) = 0.6
        Model.ComponentSnapshot spire0 = s0.components().stream().filter(c -> c.id().equals("comp_cone_spire")).findFirst().orElseThrow();
        assertEquals(0.6, spire0.properties().opacity(), 1e-4);

        // --- 2. Milestone 2 Initial Assertions (Default parameters) ---
        // Sphere radius: 1.2
        assertEquals(1.2, sphere0.properties().geomParam0(), 1e-4);
        // Core surface material: roughness = 0.35, normal = 1.5, cutoff = 0.1
        assertEquals(0.35, sphere0.properties().roughness(), 1e-4);
        assertEquals(1.5, sphere0.properties().normalStrength(), 1e-4);
        assertEquals(0.1, sphere0.properties().alphaCutoff(), 1e-4);
        // Motion dimensions: [1.5, 0.5, 1.5], drag = 0.2
        assertEquals(1.5, sphere0.properties().motionDimensions().x(), 1e-4);
        assertEquals(0.5, sphere0.properties().motionDimensions().y(), 1e-4);
        assertEquals(1.5, sphere0.properties().motionDimensions().z(), 1e-4);
        assertEquals(0.2, sphere0.properties().motionDrag(), 1e-4);

        // Ring inner=1.8, outer=2.8
        assertEquals(1.8, ring0.properties().geomParam0(), 1e-4);
        assertEquals(2.8, ring0.properties().geomParam1(), 1e-4);

        // Cone radius=0.9, height=3.0
        assertEquals(0.9, spire0.properties().geomParam0(), 1e-4);
        assertEquals(3.0, spire0.properties().geomParam1(), 1e-4);

        // Billboard width=1.6, height=1.6
        Model.ComponentSnapshot bb0 = s0.components().stream().filter(c -> c.id().equals("comp_billboard_aura")).findFirst().orElseThrow();
        assertEquals(1.6, bb0.properties().geomParam0(), 1e-4);
        assertEquals(1.6, bb0.properties().geomParam1(), 1e-4);

        // --- 3. Step forward in time (t = 0.5s) to verify Milestone 1 Temporal Math ---
        inst.advance(0.5);
        Model.Snapshot s1 = inst.snapshot();
        assertEquals(0.5, s1.effectTimeSeconds(), 1e-6);

        Model.ComponentSnapshot sphere1 = s1.components().stream().filter(c -> c.id().equals("comp_core_sphere")).findFirst().orElseThrow();
        Model.ComponentSnapshot ring1 = s1.components().stream().filter(c -> c.id().equals("comp_orbit_ring")).findFirst().orElseThrow();
        Model.ComponentSnapshot spire1 = s1.components().stream().filter(c -> c.id().equals("comp_cone_spire")).findFirst().orElseThrow();

        // Sphere scale at t=0.5: 1.0 + 0.15 * sin(5.0 * 0.5) = 1.0 + 0.15 * sin(2.5) ≈ 1.089766
        double expectedScale = 1.0 + 0.15 * Math.sin(2.5);
        assertEquals(expectedScale, sphere1.properties().scale().x(), 1e-4);

        // Core color G at t=0.5: 0.5 + 0.4 * cos(3.0 * 0.5) = 0.5 + 0.4 * cos(1.5) ≈ 0.52829
        double expectedColorG = 0.5 + 0.4 * Math.cos(1.5);
        assertEquals(expectedColorG, sphere1.properties().color().y(), 1e-4);

        // Core emission at t=0.5: 1.0 + 0.8 * sin(4.0 * 0.5) = 1.0 + 0.8 * sin(2.0) ≈ 1.7274
        double expectedEmission = 1.0 + 0.8 * Math.sin(2.0);
        assertEquals(expectedEmission, sphere1.properties().emission(), 1e-4);

        // Ring dissolve at t=0.5: (0.5 * 0.5) % 1.0 = 0.25
        assertEquals(0.25, ring1.properties().dissolve(), 1e-4);

        // Ring rotation Y at t=0.5: 45.0 * 0.5 = 22.5 degrees
        assertEquals(22.5, ring1.properties().rotation().y(), 1e-4);

        // Spire opacity at t=0.5: 0.6 + 0.3 * sin(2.0 * 0.5) = 0.6 + 0.3 * sin(1.0) ≈ 0.8524
        double expectedOpacity = 0.6 + 0.3 * Math.sin(1.0);
        assertEquals(expectedOpacity, spire1.properties().opacity(), 1e-4);

        // --- 4. Milestone 2 Runtime Parameter Updates ---
        inst.updateParameters(Map.ofEntries(
            Map.entry("core_radius", 2.5),
            Map.entry("core_roughness", 0.75),
            Map.entry("core_normal", 2.8),
            Map.entry("core_cutoff", 0.4),
            Map.entry("ring_inner_r", 3.0),
            Map.entry("ring_outer_r", 6.5),
            Map.entry("cone_radius", 1.8),
            Map.entry("cone_height", 5.5),
            Map.entry("billboard_width", 3.2),
            Map.entry("billboard_height", 4.0),
            Map.entry("spark_dim_x", 3.0),
            Map.entry("spark_dim_y", 1.2),
            Map.entry("spark_dim_z", 3.0),
            Map.entry("spark_drag", 0.6)
        ));

        // Instance definition identity must be strictly preserved
        assertSame(def, inst.definition(), "Instance definition identity must be preserved across runtime parameter updates");

        // Snapshot immediately reflects updated runtime parameters
        Model.Snapshot s2 = inst.snapshot();
        Model.ComponentSnapshot sphere2 = s2.components().stream().filter(c -> c.id().equals("comp_core_sphere")).findFirst().orElseThrow();
        Model.ComponentSnapshot ring2 = s2.components().stream().filter(c -> c.id().equals("comp_orbit_ring")).findFirst().orElseThrow();
        Model.ComponentSnapshot spire2 = s2.components().stream().filter(c -> c.id().equals("comp_cone_spire")).findFirst().orElseThrow();
        Model.ComponentSnapshot bb2 = s2.components().stream().filter(c -> c.id().equals("comp_billboard_aura")).findFirst().orElseThrow();

        // Geometry dimensions dynamically updated
        assertEquals(2.5, sphere2.properties().geomParam0(), 1e-4);
        assertEquals(3.0, ring2.properties().geomParam0(), 1e-4);
        assertEquals(6.5, ring2.properties().geomParam1(), 1e-4);
        assertEquals(1.8, spire2.properties().geomParam0(), 1e-4);
        assertEquals(5.5, spire2.properties().geomParam1(), 1e-4);
        assertEquals(3.2, bb2.properties().geomParam0(), 1e-4);
        assertEquals(4.0, bb2.properties().geomParam1(), 1e-4);

        // Surface material properties dynamically updated
        assertEquals(0.75, sphere2.properties().roughness(), 1e-4);
        assertEquals(2.8, sphere2.properties().normalStrength(), 1e-4);
        assertEquals(0.4, sphere2.properties().alphaCutoff(), 1e-4);

        // Motion dimensions and drag dynamically updated
        assertEquals(3.0, sphere2.properties().motionDimensions().x(), 1e-4);
        assertEquals(1.2, sphere2.properties().motionDimensions().y(), 1e-4);
        assertEquals(3.0, sphere2.properties().motionDimensions().z(), 1e-4);
        assertEquals(0.6, sphere2.properties().motionDrag(), 1e-4);

        // Temporal math still applies seamlessly on top of updated parameters
        assertEquals(expectedScale, sphere2.properties().scale().x(), 1e-4);
        assertEquals(expectedColorG, sphere2.properties().color().y(), 1e-4);

        // --- 5. Atomic Rollback Validation ---
        assertThrows(CoreException.class, () -> inst.updateParameters(Map.of("ring_inner_r", 10.0, "ring_outer_r", 2.0)));
        // Confirm parameters were NOT corrupted by the failed update
        assertEquals(3.0, inst.parameter("ring_inner_r", 0.0), 1e-4);
        assertEquals(6.5, inst.parameter("ring_outer_r", 0.0), 1e-4);
    }
}
