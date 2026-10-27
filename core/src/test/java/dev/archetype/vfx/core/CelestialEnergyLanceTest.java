package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end verification of the Celestial Energy Lance VFX:
 * Exercises Adaptive Twist Sampling (IR 35), Surface-Distance UV (IR 34),
 * Profile Key Preservation, Spline Orbit Particle Flow, and Torus Ring Shell.
 */
public class CelestialEnergyLanceTest {

    @Test
    public void testCelestialEnergyLanceVdf() throws Exception {
        Path path = Path.of("examples/celestial_energy_lance.vdf.json");
        assertTrue(Files.exists(path), "VDF example file must exist");

        String json = Files.readString(path);
        Model.Definition def = VdfLoader.load(json);

        assertNotNull(def, "VDF must load cleanly");
        assertEquals("archetype:celestial_energy_lance", def.id());

        // Verify Geometries
        var splineMesh = (Model.SplineMeshGeometry) def.geometries().get("spline_stream_geo").spec();
        assertNotNull(splineMesh);
        assertEquals(Model.SplineTextureDistance.SURFACE, splineMesh.textureDistance());
        assertEquals(0.75, splineMesh.textureRepeatLength(), 1e-6);
        assertNotNull(splineMesh.adaptiveSampling());
        assertEquals(30.0, splineMesh.adaptiveSampling().maxTwistStepDegrees(), 1e-6);
        assertNotNull(splineMesh.twistProgram());

        // Verify knots generation through adaptive sampling
        double[] knots = SplineSampling.parameters(splineMesh);
        assertTrue(knots.length >= 20, "Adaptive twist and curve must generate sufficient knots for 360-degree twist");
        assertEquals(0.0, knots[0], 1e-6);
        assertEquals(1.0, knots[knots.length - 1], 1e-6);

        // Verify profile keys preservation at 0.25, 0.5, 0.75
        boolean hasMidKey = false;
        for (double k : knots) {
            if (Math.abs(k - 0.5) < 1e-6) hasMidKey = true;
        }
        assertTrue(hasMidKey, "Profile key at 0.5 must be preserved in knots plan");

        // Verify Ring Shell Torus
        var ringShell = (Model.RingShellGeometry) def.geometries().get("focus_torus_geo").spec();
        assertNotNull(ringShell);
        assertEquals(Model.RingShellTopology.TORUS, ringShell.topology());
        assertEquals(4, ringShell.profileSegments());
        assertTrue(ringShell.width() < 2.0 * ringShell.centerlineRadius());

        // Verify Arc Blade
        var arcBlade = (Model.ArcBladeGeometry) def.geometries().get("arc_crest_geo").spec();
        assertNotNull(arcBlade);
        assertEquals(90.0, arcBlade.arcAngleDegrees(), 1e-6);

        // Verify CoreCompiler IR negotiation
        String irJson = CoreCompiler.toIrJson(def);
        int irVersion = JsonParser.parseString(irJson).getAsJsonObject().get("irVersion").getAsInt();
        assertEquals(35, irVersion, "Must negotiate IR 35 due to max_twist_step_degrees");

        // Verify Runtime Instance Simulation
        CoreEffectInstance instance = CoreEffectInstance.start(def);
        assertNotNull(instance);

        // Advance simulation by 0.5s
        instance.advance(0.5);

        // Verify Snapshot
        Model.Snapshot snapshot = instance.snapshot();
        assertEquals(0.5, snapshot.effectTimeSeconds(), 1e-6);
        assertEquals(4, snapshot.components().size());

        // Verify Particle Snapshot
        var pBuffer = instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(pBuffer);
        assertEquals(36, pBuffer.count, "All 36 spline follow particles must be alive");

        // Living particles must travel along the spline and have non-zero positions along Z
        boolean hasProgressedAlongZ = false;
        for (int i = 0; i < pBuffer.count; i++) {
            assertTrue(Double.isFinite(pBuffer.x[i]));
            assertTrue(Double.isFinite(pBuffer.y[i]));
            assertTrue(Double.isFinite(pBuffer.z[i]));
            if (pBuffer.z[i] > 1.0) hasProgressedAlongZ = true;
        }
        assertTrue(hasProgressedAlongZ, "Particles must follow spline centerline along Z");
    }
}
