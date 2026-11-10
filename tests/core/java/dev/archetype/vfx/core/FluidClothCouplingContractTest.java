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
 * If fluid–cloth coupling is connected to playback,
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
                 "path": "p", "drivers": [], "activation_seconds": 0.0,
                 "emission": {"burst_count": 1, "rate_per_second": 0,
                              "element_lifetime_seconds": 5.0}},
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

    /**
     * The same document with both sides of the coupling removed.
     *
     * <p>Derived from the coupled text rather than duplicated: two hand-maintained copies drift, and
     * a drift here would silently weaken the comparison into "two different documents behave
     * differently", which is not the claim being tested.
     */
    private static final String UNCOUPLED_DOCUMENT = COUPLED_DOCUMENT
            .replace("\"soft_body\": {\"coupling_group\": \"water\"}", "\"soft_body\": {}")
            // The trailing comma goes with the block: removing the coupling alone would leave
            // `"iterations": 2,` dangling before the closing brace and the document would not parse.
            .replace("""
                       "iterations": 2,
                       "coupling": {"group": "water", "radius": 0.2, "drag": 0.5,
                                    "restitution": 0.0, "iterations": 2}
            """, """
                       "iterations": 2
            """);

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

    /**
     * Guards the control document itself.
     *
     * <p>The behavioural test compares a coupled document against an uncoupled one, so the
     * comparison is meaningless if the "uncoupled" text still contains the coupling. A string
     * replace that silently stops matching would turn that test into "two identical documents
     * behave identically", which always passes. This test makes that failure mode loud.
     */
    @Test
    void theUncoupledControlDocumentReallyHasNoCoupling() {
        Model.Definition plain = VdfLoader.load(UNCOUPLED_DOCUMENT);
        Model.Definition coupled = VdfLoader.load(COUPLED_DOCUMENT);
        var plainCloth = ((Model.ClothGeometry) plain.geometries().get("g_cloth").spec()).cloth();
        var coupledCloth = ((Model.ClothGeometry) coupled.geometries().get("g_cloth").spec()).cloth();
        assertEquals("", plainCloth.softBody().couplingGroup());
        assertEquals("water", coupledCloth.softBody().couplingGroup());
        var plainFluid = plain.components().get("fluid").emission().particleSimulation().fluid();
        var coupledFluid = coupled.components().get("fluid").emission().particleSimulation().fluid();
        assertNull(plainFluid.coupling());
        assertNotNull(coupledFluid.coupling());
    }
    /**
     * The playback engine refuses authored coupling instead of quietly ignoring it.
     *
     * <p>No playback path applies {@code fluid.coupling} / {@code soft_body.coupling_group}, so a
     * definition that authors them used to simulate the two bodies independently with no
     * diagnostic. It now fails at construction, and the message names the fluid component, the
     * solid component and the shared group so the author can act on it.
     *
     * <p>A document with no coupling must still play, which the sibling test covers - rejecting
     * everything would be a worse bug than the silence this replaces.
     */
    @Test
    void authoredCouplingIsRefusedByPlaybackWithANamedDiagnostic() {
        Model.Definition coupled = VdfLoader.load(COUPLED_DOCUMENT);
        var failure = assertThrows(CoreException.class, () -> PlaybackEngine.start(coupled));
        assertEquals("CORE_VALIDATION", failure.code());
        assertEquals("fluid", failure.path(), "the diagnostic must name the fluid component");
        String message = failure.getMessage();
        assertTrue(message.contains("fluid.coupling.group"),
                "the diagnostic must name the fluid field: " + message);
        assertTrue(message.contains("cloth") && message.contains("soft_body.coupling_group"),
                "the diagnostic must name the solid component and its field: " + message);
        assertTrue(message.contains("water"),
                "the diagnostic must quote the shared group so the pair is identifiable: " + message);
    }

    @Test
    void anUncoupledDocumentStillPlays() {
        Model.Definition plain = VdfLoader.load(UNCOUPLED_DOCUMENT);
        var engine = PlaybackEngine.start(plain);
        var mesh = new MeshFrameBuffer();
        for (int tick = 0; tick < 20; tick++) {
            engine.advance(0.05);
        }
        engine.snapshotMeshInto(mesh);
        assertEquals(20 * 0.05, engine.effectTimeSeconds(), 1e-12);
        var cloth = mesh.find("cloth");
        assertNotNull(cloth, "the uncoupled fixture must still publish its cloth");
        assertEquals(16, cloth.activeVertexCount());
    }
}