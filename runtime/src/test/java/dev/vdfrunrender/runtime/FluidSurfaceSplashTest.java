package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.render.FluidSurfaceProbeGeometry;
import dev.vdfrunrender.render.FluidSurfacePresentation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the actual authored asset: coherent fall, detached airborne spray, fade, natural retirement. */
class FluidSurfaceSplashTest {
    private static final double DT = .025;
    private record Sample(int particles, long collisions, int vertices, int islands, double largestShare,
                          double width, int airborne, int upward, float alpha) {}

    @Test void waterBodyBreaksIntoAirborneDropletsAndFadesNaturally() throws Exception {
        var previousBackend = ComputeRegistry.activeBackend();
        ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
        try {
            Path root = System.getProperty("runrender.next.project") != null
                    ? Path.of(System.getProperty("runrender.next.project")) : Path.of("").toAbsolutePath();
            var definition = VdfLoader.load(Files.readString(root.resolve(
                    "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_surface_mesh_water.vdf.json")));
            VdfDefinitionRegistry.validate(definition);
            var component = definition.components().values().iterator().next();
            var simulation = component.emission().particleSimulation();
            var fluid = simulation.fluid();
            var manager = new VdfRuntimeManager(4, 512);
            manager.setParticleCollisionQuery(flatFloor());
            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 831742L);
            var presentation = new FluidSurfacePresentation(simulation.capacity(), fluid.surface());
            Sample[] samples = new Sample[4];
            for (int step = 1; step <= 104; step++) {
                manager.tick(DT);
                presentation.prepare(effect, component.id(), fluid, 1.0f);
                assertFalse(presentation.mesh().truncated, "Mesh budget exceeded at step " + step);
                if (presentation.mesh().vertexCount > 0) {
                    assertTrue(presentation.worldBounds().minY >= -1e-4,
                            "Surface crossed the floor at step " + step + ": " + presentation.worldBounds().minY);
                }
                int index = switch (step) { case 20 -> 0; case 36 -> 1; case 52 -> 2; case 80 -> 3; default -> -1; };
                if (index >= 0) samples[index] = sample(effect, presentation);
            }
            var fall = samples[0];
            var splash = samples[1];
            var droplets = samples[2];
            var fade = samples[3];
            assertEquals(0, fall.collisions(), "Fall checkpoint must precede contact");
            assertTrue(fall.width() <= 1.3 && fall.largestShare() >= .90,
                    "Water must fall as a coherent compact body: " + fall);
            assertTrue(splash.collisions() > 0 && splash.airborne() > 8 && splash.upward() > 8,
                    "Impact must produce airborne rising droplets: " + splash);
            assertTrue((splash.islands() >= 3 && splash.largestShare() <= .85)
                            || (droplets.islands() >= 3 && droplets.largestShare() <= .85),
                    "Mesh must visibly separate, rather than bounce as one jelly body: " + splash + "; " + droplets);
            assertTrue(droplets.islands() >= 3, "Separated droplets must remain visible: " + droplets);
            for (var checkpoint : samples) assertTrue(checkpoint.vertices() > 0,
                    "Live water disappeared below the mesh density threshold: " + checkpoint);
            assertTrue(fade.alpha() > 0 && fade.alpha() < fall.alpha() * .7,
                    "Droplets must fade before particle expiry: " + fade);
            assertEquals(0, effect.currentParticles.count, "Particles must expire without stop()");
            assertTrue(effect.isFinished(), "Core must finish naturally");
            assertEquals(0, manager.activeCount(), "Manager must retire the effect naturally");
            assertEquals(0, manager.failureCount(), manager.lastFailure());
        } finally {
            ComputeRegistry.register(previousBackend);
        }
    }

    private static Sample sample(VdfInstance effect, FluidSurfacePresentation presentation) {
        var mesh = presentation.mesh();
        var connectivity = FluidSurfaceProbeGeometry.connectivity(mesh.vertices, mesh.vertexCount);
        var bounds = presentation.worldBounds();
        double width = bounds.isEmpty() ? 0 : Math.max(bounds.maxX - bounds.minX, bounds.maxZ - bounds.minZ);
        var particles = effect.currentParticles;
        int airborne = 0, upward = 0;
        for (int i = 0; i < particles.count; i++) if (particles.y[i] > .32) {
            airborne++;
            if (particles.velocityY[i] > .1) upward++;
        }
        return new Sample(particles.count, effect.particleFeatures == null ? 0 : effect.particleFeatures.collisions(),
                mesh.vertexCount, connectivity.components(), connectivity.largestShare(), width,
                airborne, upward, presentation.alpha());
    }

    private static ParticleCollisionQuery flatFloor() {
        return (from, to, radius, owner) -> {
            if (to.y >= from.y) return null;
            double fromGap = from.y - radius, toGap = to.y - radius, fraction;
            if (fromGap > 0) {
                if (toGap > 0) return null;
                fraction = fromGap / (from.y - to.y);
            } else {
                if (from.y < -1e-4) return null;
                fraction = 0;
            }
            double x = from.x + (to.x - from.x) * fraction;
            double z = from.z + (to.z - from.z) * fraction;
            return new ParticleCollisionQuery.Hit(fraction, new Vec3(x, 0, z), new Vec3(0, 1, 0), true);
        };
    }
}
