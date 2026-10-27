package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FluidTraitsComparisonTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static Model.Definition loadAsset(String name) throws Exception {
        Path path = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json");
        assertTrue(Files.exists(path), "Asset must exist at " + path);
        var def = VdfLoader.load(Files.readString(path));
        VdfDefinitionRegistry.validate(def);
        return def;
    }

    @Test
    void allThreeLiquidAssetsLoadAndValidate() throws Exception {
        var water = loadAsset("liquid_water");
        var oil = loadAsset("liquid_oil");
        var slime = loadAsset("liquid_slime");

        assertEquals("vdfrunrender:audit/liquid_water", water.id());
        assertEquals("vdfrunrender:audit/liquid_oil", oil.id());
        assertEquals("vdfrunrender:audit/liquid_slime", slime.id());

        for (var def : List.of(water, oil, slime)) {
            var comp = def.components().values().iterator().next();
            var geom = (Model.SphereGeometry) def.geometries().get(comp.geometry()).spec();
            assertEquals(0.08, geom.radius(), 1e-12);
            assertEquals(8, geom.facets());

            var sim = comp.emission().particleSimulation();
            assertNotNull(sim.fluid());
            assertEquals(128, sim.capacity());
            assertEquals(64, comp.emission().burstCount());
            assertEquals(47001, comp.emission().motion().seed());
            assertEquals(0.45, sim.fluid().smoothingRadius(), 1e-12);
            assertEquals(0.02, sim.fluid().particleMass(), 1e-12);
            assertEquals(2.0, sim.fluid().restDensity(), 1e-12);
            assertEquals(4.0, sim.fluid().stiffness(), 1e-12);
            assertEquals(0.005, sim.fluid().maxStepSeconds(), 1e-12);
        }
    }

    private record FluidStats(double centroidX, double centroidY, double centroidZ,
                              double dispersion, double velocityVariance) {}

    private static FluidStats computeStats(VdfInstance instance) {
        var p = instance.currentParticles;
        int n = p.count;
        assertTrue(n > 0, "Instance must have active particles");

        double sumX = 0, sumY = 0, sumZ = 0;
        double sumVx = 0, sumVy = 0, sumVz = 0;
        for (int i = 0; i < n; i++) {
            sumX += p.x[i]; sumY += p.y[i]; sumZ += p.z[i];
            sumVx += p.velocityX[i]; sumVy += p.velocityY[i]; sumVz += p.velocityZ[i];
        }
        double cx = sumX / n, cy = sumY / n, cz = sumZ / n;
        double avgVx = sumVx / n, avgVy = sumVy / n, avgVz = sumVz / n;

        double totalDist = 0;
        double totalVelVar = 0;
        for (int i = 0; i < n; i++) {
            double dx = p.x[i] - cx, dy = p.y[i] - cy, dz = p.z[i] - cz;
            totalDist += Math.sqrt(dx * dx + dy * dy + dz * dz);

            double dvx = p.velocityX[i] - avgVx, dvy = p.velocityY[i] - avgVy, dvz = p.velocityZ[i] - avgVz;
            totalVelVar += (dvx * dvx + dvy * dvy + dvz * dvz);
        }

        return new FluidStats(cx, cy, cz, totalDist / n, totalVelVar / n);
    }

    @Test
    void simulationDemonstratesPhysicalDivergenceBetweenWaterOilAndSlime() throws Exception {
        var waterDef = loadAsset("liquid_water");
        var oilDef = loadAsset("liquid_oil");
        var slimeDef = loadAsset("liquid_slime");

        var water = new VdfInstance(waterDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        var oil = new VdfInstance(oilDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        var slime = new VdfInstance(slimeDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);

        // Advance 20 ticks (1.0 second) under gravity and SPH simulation
        for (int step = 0; step < 20; step++) {
            water.tick(0.05);
            oil.tick(0.05);
            slime.tick(0.05);
        }

        var statsWater = computeStats(water);
        var statsOil = computeStats(oil);
        var statsSlime = computeStats(slime);

        // 1. Water disperses more widely than Slime due to lower surface tension and lower viscosity:
        assertTrue(statsWater.dispersion > statsSlime.dispersion,
                "Water dispersion (" + statsWater.dispersion + ") must exceed Slime dispersion (" + statsSlime.dispersion + ")");

        // 2. High viscosity and surface tension in Slime dampens turbulent relative velocities between droplets:
        assertTrue(statsWater.velocityVariance > statsSlime.velocityVariance,
                "Water velocity variance (" + statsWater.velocityVariance + ") must exceed Slime velocity variance (" + statsSlime.velocityVariance + ")");

        // 3. Oil sits between Water and Slime in dispersion:
        assertTrue(statsWater.dispersion >= statsOil.dispersion,
                "Water dispersion (" + statsWater.dispersion + ") should be >= Oil dispersion (" + statsOil.dispersion + ")");

        // 4. Checkpoints are non-identical (proving actual state divergence):
        assertNotEquals(water.core().exportCheckpointJson(), oil.core().exportCheckpointJson(),
                "Water and Oil must diverge in simulation checkpoint");
        assertNotEquals(oil.core().exportCheckpointJson(), slime.core().exportCheckpointJson(),
                "Oil and Slime must diverge in simulation checkpoint");
        assertNotEquals(water.core().exportCheckpointJson(), slime.core().exportCheckpointJson(),
                "Water and Slime must diverge in simulation checkpoint");
    }

    @Test
    void sameColorComparisonProvesPhysicsDivergenceIndependentOfColorTint() throws Exception {
        // Strip colors to identical tint [1, 1, 1, 1]
        String waterJson = Files.readString(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_water.vdf.json"))
                .replace("[0.25, 0.75, 1.0, 0.85]", "[1.0, 1.0, 1.0, 1.0]");
        String slimeJson = Files.readString(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_slime.vdf.json"))
                .replace("[0.25, 0.90, 0.25, 0.90]", "[1.0, 1.0, 1.0, 1.0]");

        var water = new VdfInstance(VdfLoader.load(waterJson), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        var slime = new VdfInstance(VdfLoader.load(slimeJson), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);

        for (int step = 0; step < 20; step++) {
            water.tick(0.05);
            slime.tick(0.05);
        }

        var statsWater = computeStats(water);
        var statsSlime = computeStats(slime);

        assertTrue(statsWater.dispersion > statsSlime.dispersion,
                "Even with identical color, Water dispersion must exceed Slime dispersion");
        assertNotEquals(water.core().exportCheckpointJson(), slime.core().exportCheckpointJson());
    }
}
