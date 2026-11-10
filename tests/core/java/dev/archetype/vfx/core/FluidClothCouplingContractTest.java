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
    @Test
    void playbackDoesNotConsumeTheAuthoredCoupling() {
        // Characterization of the gap: the coupling is decoded and then ignored, so a document that
        // authors a matching pair must simulate exactly like one that authors nothing. That is a
        // real, falsifiable claim - if somebody wires the coupler in, the two runs diverge and this
        // test fails, which is the signal to update it rather than a silent behaviour change.
        Model.Definition coupled = VdfLoader.load(COUPLED_DOCUMENT);
        Model.Definition plain = VdfLoader.load(UNCOUPLED_DOCUMENT);

        var coupledEngine = PlaybackEngine.start(coupled);
        var plainEngine = PlaybackEngine.start(plain);
        var coupledMesh = new MeshFrameBuffer();
        var plainMesh = new MeshFrameBuffer();
        var particles = coupledEngine.newParticleFrameBuffer();
        var cloth = ((Model.ClothGeometry) coupled.geometries().get("g_cloth").spec()).cloth();
        var fluid = coupled.components().get("fluid").emission().particleSimulation().fluid();
        double contactRadius = fluid.coupling().radius() + cloth.softBody().thickness();
        boolean sawLiveFluid = false;
        boolean sawContactOpportunity = false;
        for (int tick = 0; tick < 40; tick++) {
            coupledEngine.advance(0.05);
            plainEngine.advance(0.05);
            coupledEngine.snapshotMeshInto(coupledMesh);
            plainEngine.snapshotMeshInto(plainMesh);
            coupledEngine.snapshotParticlesInto(particles);

            var coupledCloth = coupledMesh.find("cloth");
            var plainCloth = plainMesh.find("cloth");
            double[] coupledPose = clothPose(coupledCloth);
            assertArrayEquals(clothPose(plainCloth), coupledPose, 0.0,
                    "authored coupling changed the cloth pose at tick " + (tick + 1));
            for (int row = 0; row < particles.count; row++) {
                if (!"fluid".equals(particles.componentIds[row])) continue;
                sawLiveFluid = true;
                sawContactOpportunity |= withinContactRadius(particles, row, coupledCloth, coupledPose, contactRadius);
            }
        }

        assertEquals(plainEngine.effectTimeSeconds(), coupledEngine.effectTimeSeconds(), 1e-12,
                "both documents must advance identically");
        assertTrue(sawLiveFluid, "the fixture must emit live fluid particles during the comparison");
        assertTrue(sawContactOpportunity, "live fluid must come within coupling range of the cloth");
    }

    private static double[] clothPose(MeshFrameBuffer.Entry cloth) {
        assertNotNull(cloth, "the fixture must publish its cloth component");
        assertEquals(16, cloth.activeVertexCount());
        assertTrue(cloth.activeTriangleCount() > 0);
        double[] pose = new double[cloth.activeVertexCount() * 3];
        for (int vertex = 0; vertex < cloth.activeVertexCount(); vertex++) {
            int base = vertex * MeshFrameBuffer.FLOATS_PER_VERTEX;
            for (int axis = 0; axis < 3; axis++) {
                pose[3 * vertex + axis] = cloth.getVertexFloat(base + axis);
            }
        }
        return pose;
    }

    private static boolean withinContactRadius(ParticleFrameData particles, int row,
            MeshFrameBuffer.Entry cloth, double[] pose, double radius) {
        double x = particles.x[row], y = particles.y[row], z = particles.z[row];
        double[] closest = new double[6];
        for (int triangle = 0; triangle < cloth.activeTriangleCount(); triangle++) {
            int index = 3 * triangle;
            ContactGeometry.triangle(x, y, z, pose, cloth.getIndex(index), cloth.getIndex(index + 1),
                    cloth.getIndex(index + 2), closest);
            double dx = x - closest[0], dy = y - closest[1], dz = z - closest[2];
            if (dx * dx + dy * dy + dz * dz < radius * radius) return true;
        }
        return false;
    }
}
