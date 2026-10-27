package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ParticleFieldAndPerspectiveTest {

    @Test
    public void testParticleFieldGeometryModel() {
        var tier1 = new Model.ParticleTier(0.25, 0.022, 0.007, 0.95, 6.0, 0.60, 0.92, 1.00);
        var tier2 = new Model.ParticleTier(0.75, 0.015, 0.005, 0.90, 7.5, 0.40, 0.92, 1.00);

        var geom = new Model.ParticleFieldGeometry(
                56, Model.ParticleShape.CYLINDER, 0.85, 1.25, 0.0, 3.0, 2.0, 2.6,
                Model.ParticleTrajectory.VERTICAL_SURGE, 8.0, 0.015, List.of(tier1, tier2)
        );

        assertEquals(56, geom.numParticles());
        assertEquals(Model.ParticleShape.CYLINDER, geom.shape());
        assertEquals(0.85, geom.minRadius());
        assertEquals(1.25, geom.maxRadius());
        assertEquals(Model.ParticleTrajectory.VERTICAL_SURGE, geom.trajectory());
        assertEquals(2, geom.tiers().size());
        assertEquals(0.25, geom.tiers().getFirst().ratio());

        // Public record no longer holds mutable cdf
    }

    @Test
    public void testDistortionWaveGeometryModel() {
        var wave = new Model.DistortionWaveGeometry(1.6, 0.40, 2.10, Model.DistortionPlane.HORIZONTAL_GROUND, 0.28);
        assertEquals(1.6, wave.period());
        assertEquals(0.40, wave.minRadius());
        assertEquals(2.10, wave.maxRadius());
        assertEquals(Model.DistortionPlane.HORIZONTAL_GROUND, wave.plane());
        assertEquals(0.28, wave.maxAlpha());
    }

    @Test
    public void testComponentPerspectivePolicy() {
        var comp = new Model.Component(
                "aura_particles", "CORE", "geom_field", "mat_sphere", null,
                0.0, new Model.Emission(0, 0, 10.0), List.of(), null,
                Model.OrientationMode.FIXED, Model.PerspectivePolicy.FPP_CONE_CULL, 0.40, 0.70
        );

        assertEquals(Model.PerspectivePolicy.FPP_CONE_CULL, comp.perspectivePolicy());
        assertEquals(0.40, comp.fppConeCosine());
        // fppConeAngle returns acos(0.40) in radians ~ 1.159 rad (~66.4 degrees)
        assertEquals(Math.acos(0.40), comp.fppConeAngle(), 0.0001);
        assertEquals(0.70, comp.fppNearClip());
    }

    @Test
    public void testModelConstructorValidationProtection() {
        assertThrows(CoreException.class, () ->
                new Model.ParticleTier(Double.NaN, 0.02, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () ->
                new Model.ParticleTier(0.5, -0.01, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () ->
                new Model.ParticleTier(1.5, 0.02, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0));

        var tier = new Model.ParticleTier(1.0, 0.02, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0);
        assertThrows(CoreException.class, () ->
                new Model.ParticleFieldGeometry(0, Model.ParticleShape.SPHERE, 1.0, 2.0, 0.0, 1.0, 1.0, 2.0,
                        Model.ParticleTrajectory.MEANDER, 1.0, 0.1, List.of(tier)));
        assertThrows(CoreException.class, () ->
                new Model.ParticleFieldGeometry(50, Model.ParticleShape.SPHERE, 2.0, 1.0, 0.0, 1.0, 1.0, 2.0,
                        Model.ParticleTrajectory.MEANDER, 1.0, 0.1, List.of(tier)));

        assertThrows(CoreException.class, () ->
                new Model.DistortionWaveGeometry(-1.0, 0.0, 1.0, Model.DistortionPlane.HORIZONTAL_GROUND, 0.5));
    }

    @Test
    public void testConflictBetweenCosineAndAngle() {
        String conflictJson = """
        {
          "vdf_version": 1,
          "id": "vdf_conflict",
          "paths": [],
          "materials": [],
          "geometries": [],
          "components": [
            {
              "id": "c_bad",
              "role": "CORE",
              "geometry": "geom_field",
              "material": "mat_sphere",
              "emission": { "burst_count": 0, "rate_per_second": 0, "element_lifetime_seconds": 1.0 },
              "perspective_policy": "FPP_CONE_CULL",
              "fpp_cone_cosine": 0.40,
              "fpp_cone_angle": 1.0,
              "drivers": []
            }
          ],
          "composition": { "initial_phase": "p", "phases": [{ "id": "p", "components": ["c_bad"], "completion": { "kind": "ALL_COMPONENTS" } }], "transitions": [] }
        }
        """;
        assertThrows(CoreException.class, () -> VdfLoader.load(conflictJson));
    }

    @Test
    public void testPerspectivePoliciesCapabilityAnalysis() throws Exception {
        String json = """
        {
          "vdf_version": 1,
          "id": "vdf_perspective_aura",
          "paths": [],
          "materials": [
            { "id": "mat_sphere", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "texture": "tex", "color": [1,1,1,1] }
          ],
          "geometries": [
            {
              "id": "geom_field",
              "kind": "PARTICLE_FIELD",
              "num_particles": 10,
              "shape": "CYLINDER",
              "min_radius": 1.0,
              "max_radius": 2.0,
              "min_height": 0.0,
              "max_height": 2.0,
              "speed_min": 1.0,
              "speed_max": 2.0,
              "trajectory": "VERTICAL_SURGE",
              "wobble_frequency": 0.0,
              "wobble_amplitude": 0.0,
              "tiers": [{ "ratio": 1.0, "base_size": 0.02, "size_variance": 0.0, "opacity": 1.0, "twinkle_speed": 0.0, "color_r": 1, "color_g": 1, "color_b": 1 }]
            }
          ],
          "components": [
            {
              "id": "c_particles",
              "role": "CORE",
              "geometry": "geom_field",
              "material": "mat_sphere",
              "emission": { "burst_count": 0, "rate_per_second": 0, "element_lifetime_seconds": 10.0 },
              "perspective_policy": "FPP_CONE_CULL",
              "fpp_cone_cosine": 0.40,
              "fpp_near_clip": 0.70,
              "drivers": []
            }
          ],
          "composition": {
            "initial_phase": "p_main",
            "phases": [{ "id": "p_main", "components": ["c_particles"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;
        Model.Definition def = VdfLoader.load(json);

        // Analyze against target 0.4 (which only supports ALL)
        var target04 = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.4.capabilities.json")));
        var entries04 = CoreCompiler.analyze(def, target04);
        assertTrue(entries04.stream().anyMatch(e -> e.feature().contains("perspective:c_particles:FPP_CONE_CULL") && e.status().equals("UNSUPPORTED")),
                "Target 0.4 should report UNSUPPORTED for FPP_CONE_CULL");

        // Analyze against target 0.5 (which supports ALL, FIRST_PERSON_ONLY, THIRD_PERSON_ONLY, FPP_CONE_CULL)
        var target05 = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        var entries05 = CoreCompiler.analyze(def, target05);
        assertFalse(entries05.stream().anyMatch(e -> e.feature().contains("perspective:")),
                "Target 0.5 should support FPP_CONE_CULL");
    }
}
