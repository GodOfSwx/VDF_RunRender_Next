package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ParameterMutability;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TrajectoryBendingAssetsTest {
    private static final String ASSET_ROOT = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/";
    private static final String[] ASSETS = {"trajectory_attract", "trajectory_repel", "trajectory_compare"};
    private static final double EMIT_SECONDS = 2.7;
    private static final double PARTICLE_SECONDS = 1.8;
    private static final double TRAIL_SECONDS = 0.55;
    private static final double RATE = 6.0;
    private static final double SPEED = 7.0;
    private static final double FIELD_RADIUS = 3.0;
    private static final double FIELD_STRENGTH = 20.0;
    private static final double DT = 0.05;

    @Test
    void authoredAssetsLoadValidateAndExposeTheForceFieldContract() throws Exception {
        var attract = load("trajectory_attract");
        var repel = load("trajectory_repel");
        var compare = load("trajectory_compare");

        assertEquals("vdfrunrender:audit/trajectory_attract", attract.id());
        assertEquals("vdfrunrender:audit/trajectory_repel", repel.id());
        assertEquals("vdfrunrender:audit/trajectory_compare", compare.id());
        VdfDefinitionRegistry.validate(attract);
        VdfDefinitionRegistry.validate(repel);
        VdfDefinitionRegistry.validate(compare);

        assertStream(attract, "trajectory_stream", Model.ParticleForceFieldType.ATTRACT,
                new Model.Vec3(0, 1.2, 0), 0);
        assertStream(repel, "trajectory_stream", Model.ParticleForceFieldType.REPEL,
                new Model.Vec3(0, 1.2, 0), 0);
        long streamCount = compare.components().values().stream()
                .filter(component -> component.emission() != null && component.emission().particleSimulation() != null)
                .count();
        assertEquals(3, streamCount, "The compare effect must use three independently simulated particle lanes");
        assertStream(compare, "attract_stream", Model.ParticleForceFieldType.ATTRACT,
                new Model.Vec3(0, 1.2, 0), 0);
        assertStream(compare, "repel_stream", Model.ParticleForceFieldType.REPEL,
                new Model.Vec3(0, -3.4, 0), -4.6);
        assertStream(compare, "reference_stream", null, null, 4.6);

        var attractStart = compare.paths().get(compare.components().get("attract_stream").path()).start();
        var repelStart = compare.paths().get(compare.components().get("repel_stream").path()).start();
        var referenceStart = compare.paths().get(compare.components().get("reference_stream").path()).start();
        assertEquals(-5.0, attractStart.x(), 1e-12);
        assertEquals(-5.0, repelStart.x(), 1e-12);
        assertEquals(-5.0, referenceStart.x(), 1e-12);
        assertEquals(0.0, attractStart.z(), 1e-12);
        assertEquals(0.0, repelStart.z(), 1e-12);
        assertEquals(0.0, referenceStart.z(), 1e-12);
        assertEquals(SPEED, compare.components().get("attract_stream").emission().motion().velocity().x(), 1e-12);
        assertEquals(SPEED, compare.components().get("repel_stream").emission().motion().velocity().x(), 1e-12);
        assertEquals(SPEED, compare.components().get("reference_stream").emission().motion().velocity().x(), 1e-12);
    }

    @Test
    void forceFieldParametersAreRuntimeControlsWithTheExistingDefaults() throws Exception {
        for (String asset : ASSETS) {
            var definition = load(asset);
            assertEquals(5, definition.parameterSpecs().size(), asset + " should expose only the reusable force-field controls");
            assertParameter(definition, "field_x", 0.0, -8.0, 8.0);
            assertParameter(definition, "field_y", 1.2, -4.0, 4.0);
            assertParameter(definition, "field_z", 0.0, -8.0, 8.0);
            assertParameter(definition, "field_radius", 3.0, 0.1, 8.0);
            assertParameter(definition, "field_strength", 20.0, 0.0, 64.0);
        }
    }

    @Test
    void runtimeBindingsMoveFieldsAndMarkersAndChangeTheActualTrajectories() throws Exception {
        var parameters = Map.of(
                "field_x", 1.0,
                "field_y", 2.0,
                "field_z", 1.0,
                "field_radius", 4.0,
                "field_strength", 28.0);
        var definition = load("trajectory_compare");
        VdfDefinitionRegistry.validate(definition);
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), parameters, 0x7A14L);

        var attractField = field(effect, Model.ParticleForceFieldType.ATTRACT);
        var repelField = field(effect, Model.ParticleForceFieldType.REPEL);
        assertVec3(attractField.position(), 1.0, 2.0, 1.0);
        assertVec3(repelField.position(), 1.0, -2.6, 1.0);
        assertEquals(4.0, attractField.radius(), 1e-12);
        assertEquals(4.0, repelField.radius(), 1e-12);
        assertEquals(28.0, attractField.strength(), 1e-12);
        assertEquals(28.0, repelField.strength(), 1e-12);

        effect.tick(DT);
        assertPosition(componentPosition(effect, "attract_field_center"), 1.0, 2.0, 1.0);
        assertPosition(componentPosition(effect, "repel_field_center"), 1.0, -2.6, 1.0);

        advanceTo(effect, 1.20);
        var reference = firstParticle(effect, "reference_stream");
        var attract = firstParticle(effect, "attract_stream");
        var repel = firstParticle(effect, "repel_stream");
        assertEquals(-5.0 + SPEED * reference.age, reference.position.x, 1e-5,
                "Changing force-field parameters must not alter the comparison reference lane");
        assertEquals(4.6, reference.position.y, 1e-5);
        assertEquals(0.0, reference.position.z, 1e-5);
        assertTrue(attract.position.y > 0.2 && attract.position.z > 0.05,
                "The bound ATTRACT center, radius and strength must bend the live trajectory toward the supplied center");
        assertTrue(repel.position.y < -4.8 && repel.position.z < -0.05,
                "The bound REPEL center, radius and strength must bend the live trajectory away from the supplied center");
    }

    @Test
    void partialBindingKeepsUnspecifiedForceFieldDefaults() throws Exception {
        var definition = load("trajectory_compare");
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("field_x", 2.5), 0x7A15L);

        var attractField = field(effect, Model.ParticleForceFieldType.ATTRACT);
        var repelField = field(effect, Model.ParticleForceFieldType.REPEL);
        assertVec3(attractField.position(), 2.5, 1.2, 0.0);
        assertVec3(repelField.position(), 2.5, -3.4, 0.0);
        assertEquals(FIELD_RADIUS, attractField.radius(), 1e-12);
        assertEquals(FIELD_RADIUS, repelField.radius(), 1e-12);
        assertEquals(FIELD_STRENGTH, attractField.strength(), 1e-12);
        assertEquals(FIELD_STRENGTH, repelField.strength(), 1e-12);
    }

    @Test
    void zeroStrengthBindingLeavesBothComparisonLanesOnTheirAnalyticPaths() throws Exception {
        var definition = load("trajectory_compare");
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("field_strength", 0.0), 0x7A16L);
        advanceTo(effect, 1.20);

        for (String componentId : new String[]{"attract_stream", "repel_stream"}) {
            var particle = firstParticle(effect, componentId);
            double expectedY = componentId.equals("attract_stream") ? 0.0 : -4.6;
            assertEquals(-5.0 + SPEED * particle.age, particle.position.x, 1e-5);
            assertEquals(expectedY, particle.position.y, 1e-5,
                    "A zero-strength field must not bend " + componentId);
            assertEquals(0.0, particle.position.z, 1e-5,
                    "A zero-strength field must not add out-of-plane motion to " + componentId);
        }
    }

    @Test
    void sameInitialStreamStaysStraightOutsideTheFieldThenBendsInOppositeDirections() throws Exception {
        var definition = load("trajectory_compare");
        VdfDefinitionRegistry.validate(definition);
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0x7A11L);

        advanceTo(effect, 0.30);
        var earlyReference = firstParticle(effect, "reference_stream");
        var earlyAttract = firstParticle(effect, "attract_stream");
        var earlyRepel = firstParticle(effect, "repel_stream");
        assertEquals(earlyReference.age, earlyAttract.age, 1e-12);
        assertEquals(earlyReference.age, earlyRepel.age, 1e-12);
        assertEquals(-5.0 + SPEED * earlyReference.age, earlyReference.position.x, 1e-6);
        assertEquals(-5.0 + SPEED * earlyAttract.age, earlyAttract.position.x, 1e-6);
        assertEquals(-5.0 + SPEED * earlyRepel.age, earlyRepel.position.x, 1e-6);
        assertEquals(4.6, earlyReference.position.y, 1e-6);
        assertEquals(0.0, earlyAttract.position.y, 1e-6);
        assertEquals(-4.6, earlyRepel.position.y, 1e-6);
        double initialFieldDistance = Math.hypot(-5.0 + SPEED * earlyAttract.age,
                1.2 - earlyAttract.position.y);
        assertTrue(initialFieldDistance > FIELD_RADIUS,
                "At the early sample the first particle must still be outside the field radius");

        advanceTo(effect, 1.20);
        var reference = firstParticle(effect, "reference_stream");
        var attract = firstParticle(effect, "attract_stream");
        var repel = firstParticle(effect, "repel_stream");
        assertEquals(earlyReference.age + 0.90, reference.age, 1e-8);
        assertEquals(-5.0 + SPEED * reference.age, reference.position.x, 1e-5,
                "The reference lane must remain the unforced analytic path");
        assertEquals(4.6, reference.position.y, 1e-5);
        assertTrue(attract.position.y > 0.20,
                "ATTRACT must bend the stream toward its center after the stream crosses the field");
        assertTrue(repel.position.y < -4.80,
                "REPEL must bend the same initial stream away from its center");
        assertTrue(attract.position.x > 1.0 && repel.position.x > 1.0,
                "The oldest stream must pass the field center before the signed bend is compared");
    }

    @Test
    void localTrajectoryAndFieldRotateWithTheEffectAnchor() throws Exception {
        var definition = load("trajectory_attract");
        VdfDefinitionRegistry.validate(definition);
        var forward = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0x7A12L);
        var turned = new VdfInstance(definition, Vec3.ZERO, new Vec3(1, 0, 0), Map.of(), 0x7A12L);
        advanceTo(forward, 1.20);
        advanceTo(turned, 1.20);

        var forwardParticle = firstParticle(forward, "trajectory_stream");
        var turnedParticle = firstParticle(turned, "trajectory_stream");
        assertTrue(forwardParticle.position.y > 0.20);
        assertEquals(forwardParticle.position.y, turnedParticle.position.y, 1e-5,
                "Rotating the LOCAL effect must preserve the same local force response");
        assertEquals(0.0, turnedParticle.position.x, 1e-5);
        assertTrue(turnedParticle.position.z < -1.0,
                "The local +X flight path must rotate into world -Z with a +X anchor direction");
    }

    @Test
    void allThreeEffectsFinishAfterTheirParticleAndTrailTailsExpire() throws Exception {
        for (String asset : ASSETS) {
            var definition = load(asset);
            VdfDefinitionRegistry.validate(definition);
            var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0x7A13L);
            advanceTo(effect, 5.30);
            assertTrue(effect.isFinished(), asset + " must finish naturally after emission, particles and trails expire");
            assertEquals(0, effect.currentParticles.count, asset + " must have no live particles at the end");
            assertEquals(0, effect.trails.pointCount, asset + " must have no retained trail points at the end");
        }
    }

    private static void assertStream(Model.Definition definition, String componentId,
                                     Model.ParticleForceFieldType expectedType,
                                     Model.Vec3 expectedFieldPosition, double expectedLaneY) {
        var component = definition.components().get(componentId);
        assertNotNull(component, "Missing stream component " + componentId);
        assertEquals("CORE", component.role());
        var geometry = definition.geometries().get(component.geometry());
        assertNotNull(geometry);
        assertEquals("BILLBOARD", geometry.kind());
        var material = definition.materials().get(component.material());
        assertNotNull(material);
        assertNotNull(material.spec());
        assertEquals("vdfrunrender:textures/vfx/spark_soft.png", material.spec().texture());
        var path = definition.paths().get(component.path());
        assertNotNull(path);
        assertEquals("LINEAR", path.kind());
        assertEquals(Model.Space.LOCAL, path.space());
        assertEquals(-5.0, path.start().x(), 1e-12);
        assertEquals(expectedLaneY, path.start().y(), 1e-12);
        assertEquals(path.start(), path.end(), "The particle stream must launch from a fixed local origin");

        var emission = component.emission();
        assertEquals(1, emission.burstCount(), "A burst particle makes probe sample ages directly comparable");
        assertEquals(RATE, emission.ratePerSecond(), 1e-12);
        assertEquals(EMIT_SECONDS, emission.elementLifetimeSeconds(), 1e-12);
        assertEquals(SPEED, emission.motion().velocity().x(), 1e-12);
        assertEquals(0.0, emission.motion().velocity().y(), 1e-12);
        assertEquals(0.0, emission.motion().velocity().z(), 1e-12);
        assertEquals(0.0, emission.motion().acceleration().x(), 1e-12);
        assertEquals(0.0, emission.motion().acceleration().y(), 1e-12);
        assertEquals(0.0, emission.motion().acceleration().z(), 1e-12);
        assertEquals(0.0, emission.motion().drag(), 1e-12);

        var simulation = emission.particleSimulation();
        assertNotNull(simulation);
        assertEquals(32, simulation.capacity());
        assertEquals(1.8, simulation.particleLifetimeSeconds(), 1e-12);
        assertEquals(Model.ParticleSimulationSpace.LOCAL, simulation.simulationSpace());
        assertTrue(simulation.trail() != null, "Each stream needs a sampled vanilla-renderable trail");
        assertEquals(TRAIL_SECONDS, simulation.trail().lifetimeSeconds(), 1e-12);
        assertEquals(0.025, simulation.trail().sampleSpacingSeconds(), 1e-12);
        assertTrue(simulation.trail().maxPoints() <= 32);
        if (expectedType == null) {
            assertTrue(simulation.forceFields().isEmpty(), "The reference lane must have no force field");
        } else {
            assertEquals(1, simulation.forceFields().size(), "Each bent lane owns exactly one field");
            var field = simulation.forceFields().get(0);
            assertEquals(expectedType, field.type());
            assertVec3(field.position(), expectedFieldPosition.x(), expectedFieldPosition.y(), expectedFieldPosition.z());
            assertEquals(FIELD_RADIUS, field.radius(), 1e-12);
            assertEquals(FIELD_STRENGTH, field.strength(), 1e-12);
        }
    }

    private static Model.Definition load(String name) throws IOException {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var json = Files.readString(root.resolve(ASSET_ROOT + name + ".vdf.json"));
        return VdfLoader.load(json);
    }

    private static void assertParameter(Model.Definition definition, String name,
                                        double defaultValue, double min, double max) {
        var spec = definition.parameterSpecs().get(name);
        assertNotNull(spec, "Missing parameter " + name + " in " + definition.id());
        assertEquals(defaultValue, spec.defaultValue(), 1e-12, name + " default");
        assertEquals(min, spec.min(), 1e-12, name + " minimum");
        assertEquals(max, spec.max(), 1e-12, name + " maximum");
        assertEquals(ParameterMutability.RUNTIME, spec.mutability(), name + " mutability");
        assertEquals(defaultValue, definition.defaultParameters().get(name), 1e-12, name + " resolved default");
    }

    private static Model.ParticleForceField field(VdfInstance effect, Model.ParticleForceFieldType type) {
        return effect.forceFields().stream().filter(candidate -> candidate.type() == type).findFirst()
                .orElseThrow(() -> new AssertionError("Missing bound force field " + type));
    }

    private static Position componentPosition(VdfInstance effect, String componentId) {
        for (int row = 0; row < effect.current.count; row++) {
            if (componentId.equals(effect.current.ids[row])) {
                effect.sampleComponent(row, 1.0f);
                return new Position(effect.sample.x, effect.sample.y, effect.sample.z);
            }
        }
        throw new AssertionError("No live component row found for " + componentId);
    }

    private static void assertPosition(Position actual, double x, double y, double z) {
        assertEquals(x, actual.x, 1e-5);
        assertEquals(y, actual.y, 1e-5);
        assertEquals(z, actual.z, 1e-5);
    }

    private static void assertVec3(Model.Vec3 actual, double x, double y, double z) {
        assertEquals(x, actual.x(), 1e-12);
        assertEquals(y, actual.y(), 1e-12);
        assertEquals(z, actual.z(), 1e-12);
    }

    private static void advanceTo(VdfInstance effect, double seconds) {
        double remaining = seconds - effect.current.effectTime;
        assertTrue(remaining >= -1e-9, "Cannot advance an effect backward in time");
        int ticks = (int) Math.round(Math.max(0.0, remaining) / DT);
        for (int i = 0; i < ticks; i++) effect.tick(DT);
    }

    private static ParticleSample firstParticle(VdfInstance effect, String componentId) {
        int selected = -1;
        long spawnIndex = Long.MAX_VALUE;
        for (int i = 0; i < effect.currentParticles.count; i++) {
            if (componentId.equals(effect.currentParticles.componentIds[i])
                    && effect.currentParticles.spawnIndices[i] < spawnIndex) {
                selected = i;
                spawnIndex = effect.currentParticles.spawnIndices[i];
            }
        }
        assertTrue(selected >= 0, "No live particle found for " + componentId);
        var position = new double[3];
        effect.sampleParticlePosition(selected, 1.0f, position);
        return new ParticleSample(effect.currentParticles.age[selected],
                new Position(position[0], position[1], position[2]));
    }

    private record Position(double x, double y, double z) { }
    private record ParticleSample(double age, Position position) { }
}
