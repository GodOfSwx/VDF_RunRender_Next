package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end verification of the Astral Vortex Nexus VFX:
 * Exercises Multi-Spline GPU Instancing preconditions (8 identical ribbon instances),
 * Profile Extrema Preservation (subdivisions at 0.25, 0.5, 0.75), Surface-Distance UV,
 * Torus Ring Shell with Dual-Phase Flow Material, Electric Arc Field, and Toroidal Vortex GPU particles.
 */
public class AstralVortexNexusTest {

    @Test
    public void testAstralVortexNexusVdf() throws Exception {
        Path path = Path.of("examples/astral_vortex_nexus.vdf.json");
        assertTrue(Files.exists(path), "VDF example file must exist");

        String json = Files.readString(path);
        Model.Definition def = VdfLoader.load(json);

        assertNotNull(def, "VDF must load cleanly");
        assertEquals("vdfrunrender:astral_vortex_nexus", def.id());

        // 1. Verify Multi-Spline Instancing preconditions
        assertEquals(8, def.components().values().stream()
                .filter(c -> c.geometry().equals("vortex_ribbon_spline")).count(),
                "Must have exactly 8 tendril components referencing vortex_ribbon_spline");

        String tendrilMat = def.components().get("tendril_0").material();
        for (int i = 0; i < 8; i++) {
            var comp = def.components().get("tendril_" + i);
            assertNotNull(comp, "Component tendril_" + i + " must exist");
            assertEquals("vortex_ribbon_spline", comp.geometry());
            assertEquals(tendrilMat, comp.material(), "All 8 tendril components must share the exact same material for instancing");
        }

        // 2. Verify SplineMeshGeometry & Profile Extrema preservation
        var splineMesh = (Model.SplineMeshGeometry) def.geometries().get("vortex_ribbon_spline").spec();
        assertNotNull(splineMesh);
        assertEquals(Model.SplineTextureDistance.SURFACE, splineMesh.textureDistance());
        assertEquals(0.6, splineMesh.textureRepeatLength(), 1e-6);
        assertNotNull(splineMesh.adaptiveSampling());
        assertEquals(20.0, splineMesh.adaptiveSampling().maxTwistStepDegrees(), 1e-6);

        double[] knots = SplineSampling.parameters(splineMesh);
        assertTrue(knots.length >= 20, "Adaptive sampling must generate sufficient knots for curve and twist");
        assertEquals(0.0, knots[0], 1e-6);
        assertEquals(1.0, knots[knots.length - 1], 1e-6);

        // Verify profile extrema keys at 0.25, 0.5, 0.75 are preserved in knots plan
        boolean hasKey25 = false, hasKey50 = false, hasKey75 = false;
        for (double k : knots) {
            if (Math.abs(k - 0.25) < 1e-4) hasKey25 = true;
            if (Math.abs(k - 0.50) < 1e-4) hasKey50 = true;
            if (Math.abs(k - 0.75) < 1e-4) hasKey75 = true;
        }
        assertTrue(hasKey25, "Profile extrema at t=0.25 (bulb 1) must be preserved in knots plan");
        assertTrue(hasKey50, "Profile extrema at t=0.50 (pinch) must be preserved in knots plan");
        assertTrue(hasKey75, "Profile extrema at t=0.75 (bulb 2) must be preserved in knots plan");

        // 3. Verify Ring Shell Torus with Flow Surface
        var torus = (Model.RingShellGeometry) def.geometries().get("accretion_torus_geo").spec();
        assertNotNull(torus);
        assertEquals(Model.RingShellTopology.TORUS, torus.topology());
        assertEquals(16, torus.profileSegments());
        assertEquals(48, torus.ringSegments());

        var flowMat = def.materials().get("nexus_flow_mat");
        assertNotNull(flowMat);
        assertNotNull(flowMat.spec().surface());
        assertNotNull(flowMat.spec().surface().flow());
        assertEquals(1.2, flowMat.spec().surface().flow().speed(), 1e-6);
        assertEquals(0.4, flowMat.spec().surface().flow().strength(), 1e-6);
        assertEquals("vdfrunrender:textures/vdf/material_v4_flow.png", flowMat.spec().surface().textures().flow());

        // 4. Verify Electric Arc Field
        var arcField = (Model.ElectricArcFieldGeometry) def.geometries().get("nexus_arc_field").spec();
        assertNotNull(arcField);
        assertEquals(Model.ElectricArcDistribution.SPHERE, arcField.distribution());
        assertEquals(8, arcField.arcCount());
        assertEquals(32, arcField.segments());

        // 5. Verify GPU Particle Toroidal Vortex Swarm
        var gpuParticles = (Model.GpuParticleGeometry) def.geometries().get("vortex_particle_swarm").spec();
        assertNotNull(gpuParticles);
        assertEquals(512, gpuParticles.capacity());
        assertEquals(Model.ParticleSpawnShape.RING, gpuParticles.spawnShape());
        assertNotNull(gpuParticles.toroidalVortex());
        assertEquals(1.6, gpuParticles.toroidalVortex().radius(), 1e-6);
        assertEquals(4.5, gpuParticles.toroidalVortex().circulation(), 1e-6);

        // 6. Verify Distortion Wave
        var distortion = (Model.DistortionWaveGeometry) def.geometries().get("singularity_distortion").spec();
        assertNotNull(distortion);
        assertEquals(2.0, distortion.period(), 1e-6);
        assertEquals(3.8, distortion.maxRadius(), 1e-6);

        // 7. Verify CoreCompiler capability compatibility
        var caps = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        List<CoreCompiler.CapabilityEntry> entries = CoreCompiler.analyze(def, caps);
        assertTrue(entries.stream().noneMatch(e -> "UNSUPPORTED".equals(e.status())),
                "Astral Vortex Nexus must have zero UNSUPPORTED entries in vdf-runrender-0.5 capabilities: " + entries);

        // 8. Verify IR version negotiation
        String irJson = CoreCompiler.toIrJson(def);
        int irVersion = JsonParser.parseString(irJson).getAsJsonObject().get("irVersion").getAsInt();
        assertEquals(35, irVersion, "Must negotiate IR 35 due to adaptive twist step");

        // 9. Verify Runtime Simulation Instance: pure Core playback strictly enforces
        // Subset 1 admission (design v7 §6.1) and rejects advanced physics (toroidal vortex).
        var ex = assertThrows(CoreException.class, () -> CoreEffectInstance.start(def));
        assertEquals("CORE_VALIDATION", ex.code());
        assertTrue(ex.getMessage().contains("toroidal vortex"));
    }
}
