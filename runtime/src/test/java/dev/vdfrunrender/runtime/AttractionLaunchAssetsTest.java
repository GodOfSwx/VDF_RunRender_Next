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

class AttractionLaunchAssetsTest {
    private static final String ASSET_PATH = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/attraction_launch.vdf.json";
    private static final double DT = 0.05;
    private static final int GATHER_PARTICLE_COUNT = 32;
    private static final double FIELD_RADIUS = 4.0;
    private static final double FIELD_STRENGTH = 12.0;
    private static final double LAUNCH_DISTANCE = 14.0;
    private static final double LAUNCH_SPEED = 28.0;
    private static final double CHARGE_SECONDS = 1.05;
    private static final double CORE_RADIUS = 0.6;

    @Test
    void assetDeclaresTheAttractionGatherChargeAndDirectionalLaunchContract() throws Exception {
        var definition = load();
        assertEquals("vdfrunrender:audit/attraction_launch", definition.id());
        VdfDefinitionRegistry.validate(definition);

        assertParameter(definition, "field_radius", FIELD_RADIUS, 0.1, 8.0, ParameterMutability.RUNTIME);
        assertParameter(definition, "field_strength", FIELD_STRENGTH, 0.0, 64.0, ParameterMutability.RUNTIME);
        assertParameter(definition, "launch_distance", LAUNCH_DISTANCE, 1.0, 32.0, ParameterMutability.STRUCTURAL);
        assertParameter(definition, "launch_speed", LAUNCH_SPEED, 1.0, 64.0, ParameterMutability.STRUCTURAL);
        assertParameter(definition, "charge_seconds", CHARGE_SECONDS, 0.6, 2.5, ParameterMutability.STRUCTURAL);
        assertParameter(definition, "core_radius", CORE_RADIUS, 0.2, 1.2, ParameterMutability.STRUCTURAL);

        var gather = definition.components().get("gather_stream");
        assertNotNull(gather);
        assertEquals("CORE", gather.role());
        assertEquals(32, gather.emission().burstCount());
        assertEquals(0.0, gather.emission().ratePerSecond(), 1e-12,
                "The gather cohort must be a fixed burst rather than continuously replenished particles");
        assertEquals(Model.SpawnShape.SPHERE, gather.emission().motion().spawnShape());
        assertVec3(gather.emission().motion().dimensions(), 5.2, 5.2, 5.2);
        assertVec3(gather.emission().motion().velocity(), 0.0, 0.0, 0.0);
        assertEquals(CHARGE_SECONDS, gather.emission().particleSimulation().particleLifetimeSeconds(), 1e-12);
        assertEquals(Model.ParticleSimulationSpace.LOCAL, gather.emission().particleSimulation().simulationSpace());
        assertEquals(1, gather.emission().particleSimulation().forceFields().size());
        var field = gather.emission().particleSimulation().forceFields().getFirst();
        assertEquals(Model.ParticleForceFieldType.ATTRACT, field.type());
        assertVec3(field.position(), 0.0, 0.0, 0.0);
        assertEquals(FIELD_RADIUS, field.radius(), 1e-12);
        assertEquals(FIELD_STRENGTH, field.strength(), 1e-12);
        assertNotNull(gather.emission().particleSimulation().trail(),
                "Gather particles should draw a vanilla-renderable Core trail while moving inward");

        var charge = definition.components().get("charge_orb");
        assertNotNull(charge);
        assertEquals("SPHERE", definition.geometries().get(charge.geometry()).kind());
        assertEquals(CORE_RADIUS, ((Model.SphereGeometry) definition.geometries().get(charge.geometry()).spec()).radius(), 1e-12);
        assertEquals(CHARGE_SECONDS, charge.emission().elementLifetimeSeconds(), 1e-12);
        assertTrue(charge.drivers().stream().anyMatch(driver -> "transform.scale".equals(driver.property())),
                "The charge orb must visibly grow during gather");

        var head = definition.components().get("launch_head");
        var wake = definition.components().get("launch_wake");
        assertNotNull(head);
        assertNotNull(wake);
        assertEquals("SPHERE", definition.geometries().get(head.geometry()).kind());
        assertEquals(CORE_RADIUS, ((Model.SphereGeometry) definition.geometries().get(head.geometry()).spec()).radius(), 1e-12);
        assertEquals("BILLBOARD", definition.geometries().get(wake.geometry()).kind());
        assertEquals(0.5, head.emission().elementLifetimeSeconds(), 1e-12);
        assertTrue(wake.emission().particleSimulation().trail().maxPoints() > 1);

        assertEquals("gather", definition.initialPhase());
        assertEquals(2, definition.phases().size());
        assertTrue(definition.phases().get("gather").components().containsAll(java.util.List.of("gather_stream", "charge_orb")));
        assertTrue(definition.phases().get("launch").components().containsAll(java.util.List.of("launch_head", "launch_wake")));
        assertEquals("launch", definition.transitions().getFirst().to());
        assertEquals("TIME_REACHED", definition.transitions().getFirst().trigger());
        assertEquals(CHARGE_SECONDS, definition.transitions().getFirst().seconds(), 1e-12);
        assertEquals("charge_orb", definition.transitions().getFirst().anchorComponent());
        assertEquals("CURRENT", definition.transitions().getFirst().anchorPose());
    }

    @Test
    void gatherContractionIsDrivenByAttractForceFieldComparedToZeroStrength() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        long seed = 0xA771L;
        var forced = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), seed);
        var unforced = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("field_strength", 0.0), seed);

        advanceTo(forced, 0.10);
        advanceTo(unforced, 0.10);
        assertEquals(GATHER_PARTICLE_COUNT, countParticles(forced, "gather_stream"));
        assertEquals(GATHER_PARTICLE_COUNT, countParticles(unforced, "gather_stream"));
        double forcedR0 = meanRadius(forced, "gather_stream");
        double unforcedR0 = meanRadius(unforced, "gather_stream");
        assertTrue(forcedR0 <= unforcedR0 + 1e-4, "Forced cohort starts contracting inward immediately: forced="
                + forcedR0 + ", unforced=" + unforcedR0);

        advanceTo(forced, 0.75);
        advanceTo(unforced, 0.75);
        double forcedR1 = meanRadius(forced, "gather_stream");
        double unforcedR1 = meanRadius(unforced, "gather_stream");
        assertTrue(forcedR1 < forcedR0 - 0.5, "Forced cohort must contract significantly toward center: " + forcedR1);
        assertTrue(forcedR1 < unforcedR1 - 0.5, "Contraction must be driven by ATTRACT force, not unforced particle motion: forced="
                + forcedR1 + ", unforced=" + unforcedR1);
    }

    @Test
    void coreGrowsThenCompressesBeforeSeamlessHandoffToLaunchHead() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0xA772L);

        advanceTo(effect, 0.10);
        double scale0 = componentScale(effect, "charge_orb");

        advanceTo(effect, 0.819); // 78% of 1.05s = ~0.819s (peak growth)
        double peakScale = componentScale(effect, "charge_orb");
        assertTrue(peakScale > scale0 + 0.5, "Orb must visibly grow to peak during charge: " + peakScale);

        // Near release: compression pulse
        advanceTo(effect, 1.04); // release - epsilon (epsilon = 0.01)
        assertTrue(hasComponent(effect, "charge_orb"), "Charge orb must be active right before release");
        assertFalse(hasComponent(effect, "launch_head"), "Launch head must not appear before release");
        double prelaunchScale = componentScale(effect, "charge_orb");
        assertTrue(prelaunchScale < peakScale - 0.04, "Orb must contract in compression pulse before release: peak="
                + peakScale + ", prelaunch=" + prelaunchScale);
        var orbPos = componentPosition(effect, "charge_orb");

        // Step across the release boundary
        advanceTo(effect, 1.051); // release + epsilon
        assertFalse(hasComponent(effect, "charge_orb"), "Charge orb must retire exactly at release boundary");
        assertTrue(hasComponent(effect, "launch_head"), "Launch head must appear at release boundary");
        assertFalse(hasComponent(effect, "charge_halo"), "Gather halo must not persist into launch");

        var headPos = componentPosition(effect, "launch_head");
        assertEquals(orbPos.x, headPos.x, 1e-4, "Handoff X must coincide with orb center");
        assertEquals(orbPos.y, headPos.y, 1e-4, "Handoff Y must coincide with orb center");
        assertEquals(orbPos.z, headPos.z, 0.15, "Handoff Z must start from orb center along launch path");

        double headScale = componentScale(effect, "launch_head");
        assertEquals(0.82, headScale, 0.05, "Launch head scale must seamlessly match orb's terminal compression scale");

        // Gather cohort must be expired after release
        assertEquals(0, countParticles(effect, "gather_stream"), "Gather particles must not live past charge_seconds release");
    }

    @Test
    void rotatedDirectionAndNonZeroOriginDirectsLaunchAlongGlobalAxis() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        Vec3 origin = new Vec3(10.0, 20.0, 30.0);
        Vec3 direction = new Vec3(1.0, 0.0, 0.0); // +X direction
        var turned = new VdfInstance(definition, origin, direction, Map.of(), 0xA774L);

        advanceTo(turned, 1.30);
        assertTrue(hasComponent(turned, "launch_head"));
        var pos = componentPosition(turned, "launch_head");
        assertTrue(pos.x > origin.x + 5.0, "Launch head must travel along global +X with direction; pos=" + pos);
        assertEquals(origin.y, pos.y, 1e-4);
        assertEquals(origin.z, pos.z, 1e-4);
    }

    @Test
    void customStructuralParametersGovernCoreRadiusChargeTimeAndFlightDuration() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        Map<String, Double> params = Map.of(
                "charge_seconds", 1.5,
                "core_radius", 0.9,
                "launch_speed", 14.0
        );
        var bound = VdfLoader.bind(definition, params);
        VdfDefinitionRegistry.validate(bound);
        assertEquals(0.9, ((Model.SphereGeometry) bound.geometries().get("charge_sphere").spec()).radius(), 1e-12);
        assertEquals(0.9, ((Model.SphereGeometry) bound.geometries().get("launch_sphere").spec()).radius(), 1e-12);

        var effect = new VdfInstance(bound, Vec3.ZERO, new Vec3(0, 0, 1), params, 0xA776L);

        // At 1.2s, default would have launched, but with charge_seconds=1.5 it is still gathering!
        advanceTo(effect, 1.20);
        assertTrue(hasComponent(effect, "charge_orb"), "With charge_seconds=1.5, orb must remain active at 1.2s");
        assertEquals(GATHER_PARTICLE_COUNT, countParticles(effect, "gather_stream"), "Gather particles must stay alive at 1.2s");
        assertFalse(hasComponent(effect, "launch_head"), "Launch head must not appear before 1.5s charge transition");

        // At 1.6s, launch has begun
        advanceTo(effect, 1.60);
        assertTrue(hasComponent(effect, "launch_head"));
        assertEquals(0, countParticles(effect, "gather_stream"), "Gather particles must expire after 1.5s release");

        // Slower launch (launch_speed=14, distance=14 -> 1.0s flight).
        // At 75% of flight time (1.5 + 0.75 = 2.25s), launch head must remain visible and active:
        advanceTo(effect, 2.25);
        assertTrue(hasComponent(effect, "launch_head"), "Launch head must remain active at 75% of longer flight duration");
        assertTrue(componentScale(effect, "launch_head") > 0.5);

        advanceTo(effect, 3.50);
        assertTrue(effect.isFinished(), "Custom parameter instance must naturally expire");
    }

    @Test
    void launchWakeTrailsBehindHeadAlongFlightAxis() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0xA777L);

        advanceTo(effect, 1.30);
        assertTrue(hasComponent(effect, "launch_head"));
        var headPos = componentPosition(effect, "launch_head");

        int wakePoints = 0;
        for (int i = 0; i < effect.trails.count; i++) {
            if ("launch_wake".equals(effect.trails.componentIds[i])) {
                int count = effect.trails.trailPointCounts[i];
                int first = effect.trails.firstPoint[i];
                wakePoints += count;
                for (int p = 0; p < count; p++) {
                    double pz = effect.trails.z[first + p];
                    assertTrue(pz <= headPos.z + 0.25,
                            "Wake trail points must trail behind the head: trailZ=" + pz + ", headZ=" + headPos.z);
                }
            }
        }
        assertTrue(wakePoints > 0, "Launch wake must submit trail points");
    }

    @Test
    void lowLaunchSpeedWakeDoesNotOvertakeHeadAtAnyTime() throws Exception {
        var definition = load();
        Map<String, Double> params = Map.of("launch_speed", 1.0);
        var bound = VdfLoader.bind(definition, params);
        VdfDefinitionRegistry.validate(bound);
        var effect = new VdfInstance(bound, Vec3.ZERO, new Vec3(0, 0, 1), params, 0xA779L);

        // Advance to 1.30s (0.25s of flight at 1.0 m/s -> head should be at Z=0.25)
        advanceTo(effect, 1.30);
        assertTrue(hasComponent(effect, "launch_head"));
        var headPos = componentPosition(effect, "launch_head");
        assertEquals(0.25, headPos.z, 0.01, "Head must be at Z=0.25 at 1.30s with launch_speed=1.0");

        // Check all wake particles stay behind head
        int wakeParticleCount = 0;
        for (int i = 0; i < effect.currentParticles.count; i++) {
            if ("launch_wake".equals(effect.currentParticles.componentIds[i])) {
                wakeParticleCount++;
                double pz = effect.currentParticles.z[i];
                assertTrue(pz <= headPos.z + 1e-4,
                        "Wake particle Z must not exceed head Z at low speed: wakeZ=" + pz + ", headZ=" + headPos.z);
            }
        }
        assertTrue(wakeParticleCount > 0, "Low speed launch must emit wake particles");

        // Check all wake trail points stay behind head
        for (int i = 0; i < effect.trails.count; i++) {
            if ("launch_wake".equals(effect.trails.componentIds[i])) {
                int count = effect.trails.trailPointCounts[i];
                int first = effect.trails.firstPoint[i];
                for (int p = 0; p < count; p++) {
                    double tz = effect.trails.z[first + p];
                    assertTrue(tz <= headPos.z + 1e-4,
                            "Wake trail point Z must not exceed head Z at low speed: trailZ=" + tz + ", headZ=" + headPos.z);
                }
            }
        }
    }

    @Test
    void attractionLaunchEffectNaturallyExpiresAfterGatherAndWakeTails() throws Exception {
        var definition = load();
        VdfDefinitionRegistry.validate(definition);
        var effect = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 0xA773L);

        advanceTo(effect, 2.80);
        assertTrue(effect.isFinished(), "The gather particles, projectile and wake trails must all expire naturally");
        assertEquals(0, effect.currentParticles.count);
        assertEquals(0, effect.trails.pointCount);
    }

    private static Model.Definition load() throws IOException {
        var root = Path.of(System.getProperty("runrender.next.project"));
        return VdfLoader.load(Files.readString(root.resolve(ASSET_PATH)));
    }

    private static void assertParameter(Model.Definition definition, String name, double defaultValue,
                                        double min, double max, ParameterMutability mutability) {
        var spec = definition.parameterSpecs().get(name);
        assertNotNull(spec, "Missing parameter " + name);
        assertEquals(defaultValue, spec.defaultValue(), 1e-12);
        assertEquals(min, spec.min(), 1e-12);
        assertEquals(max, spec.max(), 1e-12);
        assertEquals(mutability, spec.mutability());
        assertEquals(defaultValue, definition.defaultParameters().get(name), 1e-12);
    }

    private static void advanceTo(VdfInstance effect, double targetTime) {
        double remaining = targetTime - effect.current.effectTime;
        assertTrue(remaining >= -1e-9, "Cannot advance an effect backward in time");
        while (remaining > 1e-9) {
            double step = Math.min(DT, remaining);
            effect.tick(step);
            remaining = targetTime - effect.current.effectTime;
        }
    }

    private static int countParticles(VdfInstance effect, String componentId) {
        int count = 0;
        for (int i = 0; i < effect.currentParticles.count; i++) {
            if (componentId.equals(effect.currentParticles.componentIds[i])) count++;
        }
        return count;
    }

    private static double meanRadius(VdfInstance effect, String componentId) {
        double sum = 0.0;
        int count = 0;
        var position = new double[3];
        for (int i = 0; i < effect.currentParticles.count; i++) {
            if (!componentId.equals(effect.currentParticles.componentIds[i])) continue;
            effect.sampleParticlePosition(i, 1.0f, position);
            sum += Math.sqrt(position[0] * position[0] + position[1] * position[1] + position[2] * position[2]);
            count++;
        }
        assertEquals(GATHER_PARTICLE_COUNT, count, "Expected a matched, fully alive gather cohort");
        return sum / count;
    }

    private static double componentScale(VdfInstance effect, String componentId) {
        for (int row = 0; row < effect.current.count; row++) {
            if (!componentId.equals(effect.current.ids[row])) continue;
            effect.sampleComponent(row, 1.0f);
            return effect.sample.scaleX;
        }
        throw new AssertionError("Missing active component " + componentId);
    }

    private static boolean hasComponent(VdfInstance effect, String componentId) {
        for (int row = 0; row < effect.current.count; row++) {
            if (componentId.equals(effect.current.ids[row])) return true;
        }
        return false;
    }

    private static Position componentPosition(VdfInstance effect, String componentId) {
        for (int row = 0; row < effect.current.count; row++) {
            if (!componentId.equals(effect.current.ids[row])) continue;
            effect.sampleComponent(row, 1.0f);
            return new Position(effect.sample.x, effect.sample.y, effect.sample.z);
        }
        throw new AssertionError("Missing active component " + componentId);
    }

    private static void assertVec3(Model.Vec3 actual, double x, double y, double z) {
        assertEquals(x, actual.x(), 1e-12);
        assertEquals(y, actual.y(), 1e-12);
        assertEquals(z, actual.z(), 1e-12);
    }

    private record Position(double x, double y, double z) { }
}
