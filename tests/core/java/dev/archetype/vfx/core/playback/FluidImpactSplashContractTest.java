package dev.archetype.vfx.core.playback;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class FluidImpactSplashContractTest {
    private record Contact(PlaybackEngine effect, long spawn, long visit, double[] incoming, double[] normal) {}

    private static JsonObject document() {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"fluid_impact_splash_contract","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"fluid","role":"CORE","geometry":"g","material":"m","drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,-0.5,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":4,"particle_lifetime_seconds":1,
                       "collision_response":{"mode":"BOUNCE","restitution":0.5,"friction":0},
                       "fluid":{"smoothing_radius":0.35,"particle_mass":0.02,"rest_density":1000,
                         "max_step_seconds":0.005,"iterations":2}}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["fluid"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }

    private static JsonObject fluid(JsonObject document) {
        return document.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid");
    }

    private static Contact contact(String space, String impactSplash, long seed) throws Exception {
        var doc = document();
        var simulation = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.addProperty("simulation_space", space);
        if (impactSplash != null) fluid(doc).add("impact_splash", JsonParser.parseString(impactSplash));
        var effect = PlaybackEngine.start(VdfLoader.load(doc.toString()));
        if (space.equals("LOCAL")) effect.state.phaseState.anchorDirection = new Model.Vec3(.2, .9, .4);
        effect.setParticleRandomSeed(seed);
        effect.advance(.02);
        var identity = effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(identity);
        double[] incoming = fluidState(effect, .02);
        assertTrue(-incoming[4] > 0.1, "Fixture must reach the floor above its configured minimum approach speed");
        return new Contact(effect, identity.spawnIndices[0], identity.phaseVisits[0], incoming, new double[]{0, 1, 0});
    }

    private static PlaybackEngine collide(Contact contact) {
        return collide(contact, contact.normal());
    }

    private static PlaybackEngine collide(Contact contact, double[] normal) {
        contact.effect().reportParticleCollisionAt("fluid", contact.spawn(), contact.visit(), .02,
                contact.incoming()[0], contact.incoming()[1], contact.incoming()[2], normal[0], normal[1], normal[2]);
        return contact.effect();
    }

    private static PlaybackEngine collided(String space, String impactSplash, long seed) throws Exception {
        return collide(contact(space, impactSplash, seed));
    }

    private static double[] fluidState(PlaybackEngine effect, double time) {
        double[] position = new double[3], velocity = new double[3];
        var simulation = effect.definition().components().get("fluid").emission().particleSimulation();
        effect.particles.motion.evaluateParticleStateAt(0, time, simulation, position, velocity);
        return new double[]{position[0], position[1], position[2], velocity[0], velocity[1], velocity[2]};
    }

    private static double[] velocity(PlaybackEngine effect) {
        var frame = effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(frame);
        return new double[]{frame.velocityX[0], frame.velocityY[0], frame.velocityZ[0]};
    }

    @Test void impactSplashIsOptionalAndValidDefinitionLoads() {
        assertDoesNotThrow(() -> SphFluidSpec.parse(JsonParser.parseString("{}")));
        assertNull(SphFluidSpec.parse(JsonParser.parseString("{}" )).impactSplash());
        var doc = document();
        fluid(doc).add("impact_splash", JsonParser.parseString("{\"strength\":0.75}"));
        assertDoesNotThrow(() -> VdfLoader.load(doc.toString()),
                "The optional fluid impact_splash object should be accepted by the Core definition loader");
    }

    @Test void enabledImpactSplashRequiresAComponentCollisionResponse() {
        var doc = document();
        var simulation = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.remove("collision_response");
        fluid(doc).add("impact_splash", JsonParser.parseString("{\"strength\":0.5}"));
        var error = assertThrows(CoreException.class, () -> VdfLoader.load(doc.toString()));
        assertEquals("CORE_FLUID_IMPACT_SPLASH", error.code());
        assertEquals("components.fluid.emission.particle_simulation.collision_response", error.path());
    }

    @Test void zeroStrengthSplashDoesNotRequireCollisionResponse() {
        var doc = document();
        var simulation = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.remove("collision_response");
        fluid(doc).add("impact_splash", JsonParser.parseString("{\"strength\":0}"));
        assertDoesNotThrow(() -> VdfLoader.load(doc.toString()));
    }

    @Test void geometryOwnedFluidSplashCannotBeSilentlyIgnoredWithoutComponentCollisionResponse() {
        var doc = document();
        doc.getAsJsonArray("geometries").set(0, JsonParser.parseString("""
                {"id":"g","kind":"GPU_PARTICLE","capacity":4,
                 "fluid":{"smoothing_radius":0.35,"particle_mass":0.02,"rest_density":1000,
                   "max_step_seconds":0.005,"iterations":2,"impact_splash":{"strength":0.5}}}
                """));
        doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").remove("particle_simulation");
        var error = assertThrows(CoreException.class, () -> VdfLoader.load(doc.toString()));
        assertEquals("CORE_FLUID_IMPACT_SPLASH", error.code());
        assertEquals("components.fluid.emission.particle_simulation.collision_response", error.path());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"strength\":-0.01}", "{\"strength\":1.01}"})
    void impactStrengthRejectsValuesOutsideUnitInterval(String impactSplash) {
        var doc = document();
        fluid(doc).add("impact_splash", JsonParser.parseString(impactSplash));
        var error = assertThrows(CoreException.class, () -> VdfLoader.load(doc.toString()));
        assertEquals("CORE_RANGE", error.code());
        assertEquals("geometries.fluid.impact_splash.strength", error.path());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"strength\":0.5,\"min_speed\":0.099}",
            "{\"strength\":0.5,\"min_speed\":0}"})
    void impactMinimumSpeedHasFinitePositiveLowerBound(String impactSplash) {
        var doc = document();
        fluid(doc).add("impact_splash", JsonParser.parseString(impactSplash));
        var error = assertThrows(CoreException.class, () -> VdfLoader.load(doc.toString()));
        assertEquals("CORE_RANGE", error.code());
        assertEquals("geometries.fluid.impact_splash.min_speed", error.path());
    }

    @Test void oldThirteenArgumentFluidConstructorRemainsSourceCompatible() {
        var spec = new SphFluidSpec(.35, .02, 1000, 4, .1, .005, 0,
                SphFluidSpec.Solver.WCSPH, 2, 1e-5, .001, null, null);
        assertNull(spec.coupling());
        assertNull(spec.surface());
    }

    @ParameterizedTest
    @ValueSource(strings = {"WORLD", "LOCAL"})
    void splashRedirectsLostBounceEnergyWithoutChangingNormalAndReplays(String space) throws Exception {
        var incoming = contact(space, null, 44117).incoming();
        var ordinary = velocity(collided(space, null, 44117));
        var first = collided(space, "{\"strength\":1,\"min_speed\":0.1}", 44117);
        var firstVelocity = velocity(first);
        var repeatedVelocity = velocity(collided(space, "{\"strength\":1,\"min_speed\":0.1}", 44117));

        var normal = contact(space, null, 44117).normal();
        assertEquals(ordinary[1], firstVelocity[1], 1e-9,
                "Splash energy must not alter the base collision response along the contact normal");
        assertTrue(tangentMagnitude(firstVelocity, normal) > 0.05,
                "A falling fluid particle with no incoming tangent needs a deterministic lateral spray direction");
        double incomingSpeedSquared = incoming[3] * incoming[3] + incoming[4] * incoming[4]
                + incoming[5] * incoming[5];
        assertTrue(dot(firstVelocity, firstVelocity) <= incomingSpeedSquared + 1e-9,
                "Redirected tangential energy must not exceed the incoming kinetic energy");
        assertArrayEquals(firstVelocity, repeatedVelocity, 0.0,
                "The same seed and particle identity must replay the same impact direction");

        var checkpoint = first.exportCheckpointJson();
        var replay = PlaybackEngine.create(first.definition());
        replay.restoreCheckpointJson(checkpoint);
        first.advance(.025);
        replay.advance(.025);
        assertParticleFramesEqual(first, replay);
    }

    @Test void impactDirectionChangesWithInstanceSeedAndDefaultThresholdKeepsWeakContactsUnchanged() throws Exception {
        var lowThreshold = velocity(collided("WORLD", "{\"strength\":1,\"min_speed\":0.1}", 11));
        var otherSeed = velocity(collided("WORLD", "{\"strength\":1,\"min_speed\":0.1}", 12));
        assertTrue(Math.sqrt((lowThreshold[0] - otherSeed[0]) * (lowThreshold[0] - otherSeed[0])
                        + (lowThreshold[2] - otherSeed[2]) * (lowThreshold[2] - otherSeed[2])) > 1e-5,
                "Distinct instance seeds should decorrelate degenerate normal impacts");

        var disabled = velocity(collided("WORLD", null, 11));
        var defaultThreshold = velocity(collided("WORLD", "{\"strength\":1}", 11));
        assertArrayEquals(disabled, defaultThreshold, 0.0,
                "The default minimum speed should suppress gravity-only micro-impacts");
    }

    @Test void impactOnlyActivatesAboveMinimumApproachSpeed() throws Exception {
        var reference = contact("WORLD", null, 101);
        double[] incoming = reference.incoming();
        double closingSpeed = -incoming[4];
        String belowThreshold = "{\"strength\":1,\"min_speed\":" + Double.toString(closingSpeed - 1e-8) + "}";
        String exactThreshold = "{\"strength\":1,\"min_speed\":" + Double.toString(closingSpeed) + "}";
        String aboveThreshold = "{\"strength\":1,\"min_speed\":" + Double.toString(closingSpeed + 1e-8) + "}";

        var baseline = velocity(collide(contact("WORLD", null, 101)));
        var below = velocity(collide(contact("WORLD", belowThreshold, 101)));
        var exact = velocity(collide(contact("WORLD", exactThreshold, 101)));
        var above = velocity(collide(contact("WORLD", aboveThreshold, 101)));
        assertTrue(tangentMagnitude(below, reference.normal()) > 0.05,
                "An approach faster than min_speed should receive a tangential splash impulse");
        assertArrayEquals(baseline, exact, 1e-12,
                "The configured threshold is strict: a contact exactly at min_speed does not splash");
        assertArrayEquals(baseline, above, 1e-12,
                "An approach slower than min_speed must retain the base response");
    }

    @Test void noContactAndZeroStrengthKeepTheLegacyFluidResponse() throws Exception {
        var withoutContact = velocity(contact("WORLD", "{\"strength\":1,\"min_speed\":0.1}", 700).effect());
        var outgoingNormal = velocity(collide(contact("WORLD", "{\"strength\":1,\"min_speed\":0.1}", 700),
                new double[]{0, -1, 0}));
        assertArrayEquals(withoutContact, outgoingNormal, 1e-12,
                "A separating/outgoing collision must not create a splash or alter the trajectory");

        var disabled = velocity(collided("WORLD", null, 700));
        var zeroStrength = velocity(collided("WORLD", "{\"strength\":0,\"min_speed\":0.1}", 700));
        assertArrayEquals(disabled, zeroStrength, 0.0,
                "An authored zero strength must preserve the exact legacy collision response");
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double tangentMagnitude(double[] velocity, double[] normal) {
        double normalSpeed = dot(velocity, normal);
        double x = velocity[0] - normalSpeed * normal[0];
        double y = velocity[1] - normalSpeed * normal[1];
        double z = velocity[2] - normalSpeed * normal[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static void assertParticleFramesEqual(PlaybackEngine a, PlaybackEngine b) {
        var x = a.newParticleFrameBuffer();
        var y = b.newParticleFrameBuffer();
        a.snapshotParticlesInto(x);
        b.snapshotParticlesInto(y);
        assertEquals(x.count, y.count);
        for (int i = 0; i < x.count; i++) {
            assertEquals(x.spawnIndices[i], y.spawnIndices[i]);
            assertEquals(x.phaseVisits[i], y.phaseVisits[i]);
            assertEquals(x.x[i], y.x[i], 1e-9);
            assertEquals(x.y[i], y.y[i], 1e-9);
            assertEquals(x.z[i], y.z[i], 1e-9);
            assertEquals(x.velocityX[i], y.velocityX[i], 1e-9);
            assertEquals(x.velocityY[i], y.velocityY[i], 1e-9);
            assertEquals(x.velocityZ[i], y.velocityZ[i], 1e-9);
        }
    }
}
