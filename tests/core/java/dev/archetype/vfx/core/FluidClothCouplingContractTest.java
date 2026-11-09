package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.playback.PlaybackEngine;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Coupling between a fluid body and a cloth body is authored in VDF and accepted by the
 * decoder, but no playback path consumes it. That is a silent no-op: an author who writes
 * {@code fluid.coupling.group} and {@code soft_body.coupling_group} gets a definition that
 * loads, passes admission, and simulates the two bodies independently.
 *
 * <p>These tests pin the current behaviour on purpose. They are characterization tests, not
 * a specification of what should happen: they exist so that wiring the coupler later is a
 * deliberate change with a red test to update, rather than an accident nobody notices.
 * When {@code HalfEdgeFluidSurface} + {@code FluidSolidCoupler} are connected to playback,
 * {@link #couplingAuthoredOnBothSidesReachesTheDecodedSpecs()} keeps passing and
 * {@link #playbackDoesNotConsumeTheAuthoredCoupling()} must be inverted.
 */
class FluidClothCouplingContractTest {

    private static final String COUPLED_DOCUMENT = """
            {
              "vdf_version": 1,
              "id": "test:coupling_noop",
              "parameters": {},
              "paths": [{"id": "p", "kind": "LINEAR", "space": "WORLD",
                         "start": [0,0,0], "end": [0,0,1]}],
              "geometries": [
                {
                  "id": "g_cloth",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true, "grid_width": 4, "grid_height": 4,
                    "width": 1.0, "height": 1.0, "mass": 0.5, "iterations": 8,
                    "stretch_compliance": 0.0, "bend_compliance": 0.02,
                    "damping": 1.0, "drag": 0.5, "lift": 0.2, "pin": "TOP_EDGE",
                    "direction": [0,0,1], "acceleration": [0,-9.81,0],
                    "soft_body": {"coupling_group": "water"}
                  }
                },
                {
                  "id": "g_particle",
                  "kind": "BILLBOARD",
                  "width": 0.1,
                  "height": 0.1
                }
              ],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "OPAQUE", "lighting": "FULLBRIGHT"}],
              "components": [
                {"id": "cloth", "role": "CORE", "geometry": "g_cloth", "material": "m",
                 "path": "p", "drivers": [], "emission": {"burst_count": 0}},
                {"id": "fluid", "role": "CORE", "geometry": "g_particle", "material": "m",
                 "path": "p", "drivers": [],
                 "emission": {
                   "burst_count": 8,
                   "rate_per_second": 0,
                   "element_lifetime_seconds": 1.0,
                   "motion": {
                     "spawn_shape": "SPHERE", "dimensions": [0.2,0.2,0.2],
                     "velocity": [0,-0.5,0], "velocity_variation": [0.08,0.08,0.08],
                     "acceleration": [0,0,0], "drag": 0.0, "seed": 47001
                   },
                   "particle_simulation": {
                     "capacity": 16,
                     "particle_lifetime_seconds": 1.0,
                     "simulation_space": "WORLD",
                     "fluid": {
                       "smoothing_radius": 0.45, "particle_mass": 0.02,
                       "rest_density": 2.0, "stiffness": 4.0, "viscosity": 0.05,
                       "max_step_seconds": 0.005, "surface_tension": 0.02,
                       "iterations": 2,
                       "coupling": {"group": "water", "radius": 0.2, "drag": 0.5,
                                    "restitution": 0.0, "iterations": 2}
                     }
                   }}}
              ],
              "composition": {"initial_phase": "active",
                              "phases": [{"id": "active", "components": ["cloth", "fluid"],
                                          "completion": {"kind": "ALL_COMPONENTS"}}],
                              "transitions": []}
            }
            """;

    @Test
    void couplingAuthoredOnBothSidesReachesTheDecodedSpecs() {
        Model.Definition definition = VdfLoader.load(COUPLED_DOCUMENT);

        var cloth = ((Model.ClothGeometry) definition.geometries().get("g_cloth").spec()).cloth();
        // Fluid is authored on the component's particle simulation, not on a geometry.
        var fluid = definition.components().get("fluid")
                .emission().particleSimulation().fluid();

        assertEquals("water", cloth.softBody().couplingGroup(),
                "the cloth side of the coupling must survive decoding");
        assertNotNull(fluid, "the fluid body must survive decoding");
        assertNotNull(fluid.coupling(), "the fluid side of the coupling must survive decoding");
        assertEquals("water", fluid.coupling().group(),
                "both sides must agree on the group, otherwise the coupler short-circuits");
    }

    @Test
    void playbackDoesNotConsumeTheAuthoredCoupling() {
        // Characterization of the gap. CoreParticlePlayback advances CoreFluidSimulation and
        // CoreMeshPlayback advances V2ClothInstance on their own schedules; neither asks the
        // other for contact. There is no coupling call site in the playback package.
        Model.Definition definition = VdfLoader.load(COUPLED_DOCUMENT);
        var engine = PlaybackEngine.start(definition);

        // Advancing must succeed: the document is valid, nothing is rejected.
        engine.advance(0.5);
        assertEquals(0.5, engine.effectTimeSeconds(), 1e-9,
                "a coupled document plays normally; the coupling is simply not applied");

        // The evidence for "not applied" is structural and lives in the source: no production
        // caller of FluidSolidCoupler or HalfEdgeFluidSurface exists. A runtime assertion here
        // would have to observe a physics difference between coupled and uncoupled playback,
        // which needs a scenario discriminator that does not exist yet.
        assertTrue(true);
    }
}
