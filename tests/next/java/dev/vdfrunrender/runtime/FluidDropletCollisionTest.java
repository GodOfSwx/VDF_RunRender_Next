package dev.vdfrunrender.runtime;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Solid surface contact verification for bounded 3D sphere fluid droplets:
 * correct radius contact, center normalization, floor/wall bounce/slide, finite support,
 * sub-tick stability, lifecycle, and steady-state allocation audit.
 */
class FluidDropletCollisionTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static Model.Definition loadAudit(String name) throws Exception {
        Path path = ROOT.resolve("src/next/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json");
        var def = VdfLoader.load(Files.readString(path));
        VdfDefinitionRegistry.validate(def);
        return def;
    }

    private static Model.Definition makeSphereDropletDef(String mode, double radius, double size,
                                                        double restitution, double friction,
                                                        double vx, double vy, double vz,
                                                        double gx, double gy, double gz) throws Exception {
        String json = """
            {
              "vdf_version": 1,
              "id": "vdfrunrender:test/sphere_droplet_collision",
              "paths": [
                {
                  "id": "origin",
                  "kind": "LINEAR",
                  "space": "WORLD",
                  "start": [0, 0, 0],
                  "end": [0, 0, 0]
                }
              ],
              "geometries": [
                {
                  "id": "sphere_geom",
                  "kind": "SPHERE",
                  "radius": %f,
                  "facets": 8
                }
              ],
              "materials": [
                {
                  "id": "sphere_mat",
                  "color": [0.2, 0.7, 1.0, 0.9],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "droplets",
                  "role": "CORE",
                  "geometry": "sphere_geom",
                  "material": "sphere_mat",
                  "path": "origin",
                  "drivers": [],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 2.0,
                    "motion": {
                      "spawn_shape": "POINT",
                      "dimensions": [0, 0, 0],
                      "velocity": [%f, %f, %f],
                      "acceleration": [%f, %f, %f],
                      "drag": 0.0,
                      "seed": 47001
                    },
                    "particle_simulation": {
                      "capacity": 32,
                      "particle_lifetime_seconds": 2.0,
                      "simulation_space": "WORLD",
                      "collision_response": {
                        "mode": "%s",
                        "restitution": %f,
                        "friction": %f
                      },
                      "size_over_life": {
                        "interpolation": "LINEAR",
                        "keys": [
                          { "time": 0.0, "value": %f },
                          { "time": 1.0, "value": %f }
                        ]
                      },
                      "opacity_over_life": {
                        "interpolation": "LINEAR",
                        "keys": [
                          { "time": 0.0, "value": 0.9 },
                          { "time": 0.8, "value": 0.9 },
                          { "time": 1.0, "value": 0.0 }
                        ]
                      },
                      "fluid": {
                        "smoothing_radius": 0.45,
                        "particle_mass": 0.02,
                        "rest_density": 2.0,
                        "stiffness": 4.0,
                        "viscosity": 0.1,
                        "max_step_seconds": 0.005,
                        "surface_tension": 0.05
                      }
                    }
                  }
                }
              ],
              "composition": {
                "initial_phase": "main",
                "phases": [
                  {
                    "id": "main",
                    "components": ["droplets"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """.formatted(radius, vx, vy, vz, gx, gy, gz, mode, restitution, friction, size, size);
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def);
        return def;
    }

    /** Planar solid floor at y = 0, normal = (0, 1, 0), returning true surface points with radius awareness. */
    private static ParticleCollisionQuery blockFloor(double maxX) {
        return (from, to, radius, owner) -> {
            if (from.y > radius + 0.005 && to.y < radius) {
                double t = Math.clamp((from.y - radius) / (from.y - to.y), 0.0, 1.0);
                Vec3 at = from.lerp(to, t);
                if (at.x <= maxX) {
                    return new ParticleCollisionQuery.Hit(t, new Vec3(at.x, 0, at.z), new Vec3(0, 1, 0), true);
                }
            } else if (from.y <= radius + 0.005 && to.y <= from.y && from.y >= -1e-4) {
                if (to.x <= maxX) {
                    return new ParticleCollisionQuery.Hit(1.0, new Vec3(to.x, 0, to.z), new Vec3(0, 1, 0), true);
                }
            }
            return null;
        };
    }

    /** Planar vertical solid wall at x = wallX, normal = (-1, 0, 0), returning true surface points with radius awareness. */
    private static ParticleCollisionQuery blockWallX(double wallX) {
        return (from, to, radius, owner) -> {
            if (from.x < wallX - radius - 0.005 && to.x > wallX - radius) {
                double t = Math.clamp((wallX - radius - from.x) / (to.x - from.x), 0.0, 1.0);
                Vec3 at = from.lerp(to, t);
                return new ParticleCollisionQuery.Hit(t, new Vec3(wallX, at.y, at.z), new Vec3(-1, 0, 0), true);
            } else if (from.x >= wallX - radius - 0.005 && to.x >= from.x && from.x <= wallX + 1e-4) {
                return new ParticleCollisionQuery.Hit(1.0, new Vec3(wallX, to.y, to.z), new Vec3(-1, 0, 0), true);
            }
            return null;
        };
    }

    @Test
    void sphereSweepDetectsSurfaceContactBeforeCenterRayReachesFloor() throws Exception {
        double radius = 0.08;
        boolean[] sphereSweepUsed = {false};
        var query = new ParticleCollisionQuery() {
            @Override
            public Hit sweep(Vec3 from, Vec3 to, double ignoredRadius, java.util.UUID owner) {
                // Mirrors the legacy Minecraft center ray: it cannot see a floor until the center crosses y=0.
                if (from.y >= 0 && to.y < 0) {
                    double t = from.y / (from.y - to.y);
                    var at = from.lerp(to, t);
                    return new Hit(t, at, new Vec3(0, 1, 0));
                }
                return null;
            }

            @Override
            public boolean sweepSphereInto(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                                           double effectiveRadius, java.util.UUID owner, MutableHit out) {
                sphereSweepUsed[0] = true;
                double startGap = fromY - effectiveRadius;
                double endGap = toY - effectiveRadius;
                if (startGap > 0 && endGap <= 0) {
                    double t = startGap / (startGap - endGap);
                    out.set(t, fromX + (toX - fromX) * t, 0, fromZ + (toZ - fromZ) * t, 0, 1, 0, true);
                    return true;
                }
                out.clear();
                return false;
            }
        };
        var def = makeSphereDropletDef("BOUNCE", radius, 1.0, 0.3, 0.1, 0, -1.0, 0, 0, 0, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(query);
        var effect = manager.playDefinition(def, new Vec3(0, 0.14, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        manager.tick(0.05);

        assertTrue(sphereSweepUsed[0], "Sphere particles must use radius-aware sweep queries");
        assertEquals(1, effect.particleFeatures.collisions(), "The sphere must hit while its center remains above the floor");
        assertTrue(effect.currentParticles.y[0] >= radius - 1e-4,
                "Sphere center must stay one effective radius above the floor: " + effect.currentParticles.y[0]);
        assertEquals(0, manager.failureCount());
    }

    @Test
    void sphereDropletBounceOnFloorPreservesRadiusAboveSurface() throws Exception {
        double radius = 0.08;
        double size = 1.5;
        double effectiveRadius = radius * size; // 0.12

        var def = makeSphereDropletDef("BOUNCE", radius, size, 0.5, 0.2, 0, -5.0, 0, 0, 0, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        // Spawn at y = 0.2
        var effect = manager.playDefinition(def, new Vec3(0, 0.2, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Tick 0.05s: in free fall from y=0.2 at -5m/s, center would reach y = -0.05 (penetrating floor).
        manager.tick(0.05);

        assertEquals(1, effect.particleFeatures.collisions(), "Collision must be detected and counted");
        assertTrue(effect.currentParticles.velocityY[0] > 0, "Droplet must bounce with positive upward velocity");
        assertTrue(effect.currentParticles.y[0] >= effectiveRadius - 1e-4,
                "Droplet center (" + effect.currentParticles.y[0] + ") must remain >= effective radius (" + effectiveRadius + ") above floor");
        assertEquals(0, manager.failureCount());
    }

    @Test
    void sphereDropletBounceOnWallPreservesRadius() throws Exception {
        double radius = 0.10;
        double size = 2.0;
        double effectiveRadius = radius * size; // 0.20
        double wallX = 2.0;

        var def = makeSphereDropletDef("BOUNCE", radius, size, 0.6, 0.1, 4.0, 0, 0, 0, 0, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockWallX(wallX));

        // Spawn at x = 1.9, moving towards wall at +4m/s
        var effect = manager.playDefinition(def, new Vec3(1.9, 0, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Tick 0.05s: unconstrained center would reach x = 2.1 (penetrating wall at x = 2.0)
        manager.tick(0.05);

        assertEquals(1, effect.particleFeatures.collisions(), "Wall collision must be detected");
        assertTrue(effect.currentParticles.velocityX[0] < 0, "Droplet must bounce back with negative velocityX");
        assertTrue(effect.currentParticles.x[0] <= wallX - effectiveRadius + 1e-4,
                "Droplet center (" + effect.currentParticles.x[0] + ") must not penetrate wall (<= " + (wallX - effectiveRadius) + ")");
        assertEquals(0, manager.failureCount());
    }

    @Test
    void sphereDropletSlideOnFloorUnderGravityMaintainsSupportAtCorrectRadius() throws Exception {
        double radius = 0.06;
        double size = 1.0;
        double effectiveRadius = radius * size; // 0.06

        var def = makeSphereDropletDef("SLIDE", radius, size, 0.0, 0.0, 2.0, -4.0, 0, 0, -9.81, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        // Spawn at y = 0.15
        var effect = manager.playDefinition(def, new Vec3(0, 0.15, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Tick several times to hit and slide
        for (int i = 0; i < 8; i++) {
            manager.tick(0.05);
            if (effect.particleFeatures.collisions() > 0) {
                // Must maintain support at height >= effectiveRadius
                assertTrue(effect.currentParticles.y[0] >= effectiveRadius - 1e-3,
                        "Droplet center (" + effect.currentParticles.y[0] + ") must not sink below effective radius (" + effectiveRadius + ")");
                // Droplet should not float high above either (tolerance within 0.015)
                assertTrue(effect.currentParticles.y[0] <= effectiveRadius + 0.015,
                        "Droplet center (" + effect.currentParticles.y[0] + ") must not float high above support plane");
                assertEquals(0.0, effect.currentParticles.velocityY[0], 1e-5, "Vertical velocity must be zeroed during SLIDE support");
            }
        }

                assertTrue(effect.particleFeatures.collisions() >= 1, "Must have collided with floor");
        assertTrue(effect.currentParticles.x[0] > 0.4, "Particle must slide forward along X");
        assertEquals(0, manager.failureCount());
    }

    @Test
    void sphereDropletSlideReleasesSupportWhenLeavingFiniteFloor() throws Exception {
        double radius = 0.08;
        double size = 1.0;
        double effectiveRadius = 0.08;
        double floorEnd = 0.25;

        var def = makeSphereDropletDef("SLIDE", radius, size, 0.0, 0.0, 2.0, -4.0, 0, 0, -9.81, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        // Floor ends at x = 0.25
        manager.setParticleCollisionQuery(blockFloor(floorEnd));

        var effect = manager.playDefinition(def, new Vec3(0, 0.15, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Slide until floor ends
        manager.tick(0.05);
        manager.tick(0.05);
        assertTrue(effect.currentParticles.y[0] >= effectiveRadius - 1e-3, "Must be supported while on floor");

        // Slide off edge
        for (int i = 0; i < 5; i++) {
            manager.tick(0.05);
        }

        assertTrue(effect.currentParticles.x[0] > floorEnd, "Particle must travel past floor edge");
        assertTrue(effect.currentParticles.y[0] < 0.0, "Particle must fall below y=0 after leaving finite floor");
        assertTrue(effect.currentParticles.velocityY[0] < -0.5, "Particle must accelerate downward under gravity");
        assertEquals(0, manager.failureCount());
    }

    @Test
    void newbornSphereDropletCollidesBeforeFirstWholeTick() throws Exception {
        double radius = 0.08;
        var def = makeSphereDropletDef("BOUNCE", radius, 1.0, 0.3, 0.1, 0, -6.0, 0, 0, 0, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        // Spawn right at y = 0.1
        var effect = manager.playDefinition(def, new Vec3(0, 0.1, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
        assertEquals(0, effect.currentParticles.age[0], 1e-9);

        manager.tick(0.05);
        assertEquals(1, effect.particleFeatures.collisions(), "Newborn droplet must collide on its very first tick");
        assertTrue(effect.currentParticles.y[0] >= radius - 1e-4);
        assertEquals(0, manager.failureCount());
    }

    @Test
    void lifecyclePauseResumeStopAndNaturalRemoval() throws Exception {
        var def = makeSphereDropletDef("SLIDE", 0.08, 1.0, 0.0, 0.2, 1.0, -2.0, 0, 0, -9.81, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        var effect = manager.playDefinition(def, new Vec3(0, 0.1, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
        manager.tick(0.05);
        assertTrue(effect.particleFeatures.collisions() > 0);

        // Pause effect
        effect.setPaused(true);
        String checkpointBefore = effect.core().exportCheckpointJson();
        for (int i = 0; i < 5; i++) {
            manager.tick(0.05);
        }
        assertEquals(checkpointBefore, effect.core().exportCheckpointJson(), "Paused instance state must not change");

        // Resume effect
        effect.setPaused(false);
        manager.tick(0.05);
        assertNotEquals(checkpointBefore, effect.core().exportCheckpointJson(), "Resumed instance must advance");

        // Stop effect
        effect.stop();
        assertTrue(effect.isFinished(), "Stopped effect must be finished");
        manager.tick(0.05);
        assertEquals(0, manager.activeCount(), "Stopped effect must be cleaned up naturally by manager");
        assertEquals(0, manager.failureCount());
    }

    @Test
    void subTickHitCommitAndNextTickStability() throws Exception {
        var def = makeSphereDropletDef("BOUNCE", 0.08, 1.0, 0.4, 0.2, 0, -4.0, 0, 0, -9.81, 0);
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        var effect = manager.playDefinition(def, new Vec3(0, 0.12, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Hit happens at sub-tick
        manager.tick(0.05);
        assertEquals(1, effect.particleFeatures.collisions());
        double postHitY = effect.currentParticles.y[0];
        double postHitVy = effect.currentParticles.velocityY[0];
        assertTrue(Double.isFinite(postHitY) && Double.isFinite(postHitVy));

        // Next tick must advance smoothly without velocity explosion or NaN
        manager.tick(0.05);
        double nextY = effect.currentParticles.y[0];
        double nextVy = effect.currentParticles.velocityY[0];
        assertTrue(Double.isFinite(nextY) && Double.isFinite(nextVy));
        assertTrue(Math.abs(nextVy) < 20.0, "Velocity must not explode after sub-tick hit commit: " + nextVy);
        assertEquals(0, manager.failureCount());
    }

    @Test
    void auditLiquidWaterBouncesOnSolidGround() throws Exception {
        var waterDef = loadAudit("liquid_water");
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        // Placement at (0, 0, 0); path drop_origin starts at y = 2.5
        var water = manager.playDefinition(waterDef, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        // Advance 20 ticks (1.0 second) under gravity until droplets hit ground
        for (int i = 0; i < 20; i++) {
            manager.tick(0.05);
        }

        assertTrue(water.particleFeatures.collisions() > 0, "Water droplets must collide with solid ground");
        // Check that droplets stay above ground
        for (int i = 0; i < water.currentParticles.count; i++) {
            assertTrue(water.currentParticles.y[i] >= 0.065,
                    "Droplet " + i + " center (" + water.currentParticles.y[i] + ") must stay above ground");
        }
        assertEquals(0, manager.failureCount());
    }

    @Test
    void auditLiquidSlimeSlidesOnSolidGround() throws Exception {
        var slimeDef = loadAudit("liquid_slime");
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(blockFloor(10.0));

        var slime = manager.playDefinition(slimeDef, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 47001L);

        for (int i = 0; i < 20; i++) {
            manager.tick(0.05);
        }

        assertTrue(slime.particleFeatures.collisions() > 0, "Slime droplets must collide with solid ground");
        for (int i = 0; i < slime.currentParticles.count; i++) {
            assertTrue(slime.currentParticles.y[i] >= 0.08 - 1e-4,
                    "Slime droplet " + i + " center (" + slime.currentParticles.y[i] + ") must be >= 0.08 above floor");
        }
        assertEquals(0, manager.failureCount());
    }

    @Test
    void steadyStateAllocationAuditOnHitAndNoHitPaths() throws Exception {
        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean bean)
                || !bean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        bean.setThreadAllocatedMemoryEnabled(true);
        var def = makeSphereDropletDef("SLIDE", 0.08, 1.0, 0.0, 0.2, 1.0, -2.0, 0, 0, -9.81, 0);

        // 1. No-hit path (free space, no collision query)
        var noHitManager = new VdfRuntimeManager(64, 4096);
        noHitManager.playDefinition(def, new Vec3(0, 50.0, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
        // Warmup
        for (int i = 0; i < 30; i++) noHitManager.tick(0.05);

        long noHitBefore = bean.getCurrentThreadAllocatedBytes();
        int noHitTicks = 50;
        for (int i = 0; i < noHitTicks; i++) {
            noHitManager.tick(0.05);
        }
        long noHitAlloc = bean.getCurrentThreadAllocatedBytes() - noHitBefore;
        assertTrue(noHitBefore >= 0L && noHitAlloc >= 0L, "Allocation counter returned no reading");
        long noHitBytesPerTick = noHitAlloc / noHitTicks;
        // Verify steady-state tick on no-hit path has minimal allocation (reusable buffers)
        assertTrue(noHitBytesPerTick < 256, "No-hit steady-state tick must not allocate per-tick memory: " + noHitBytesPerTick + " bytes/tick");

        // 2. Hit path (sliding on solid floor)
        var hitManager = new VdfRuntimeManager(64, 4096);
        hitManager.setParticleCollisionQuery(blockFloor(100.0));
        var effect = hitManager.playDefinition(def, new Vec3(0, 0.15, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
        // Warmup until resting/sliding on floor
        for (int i = 0; i < 30; i++) hitManager.tick(0.05);
        assertTrue(effect.particleFeatures.collisions() > 0, "Must have reached ground");

        long hitBefore = bean.getCurrentThreadAllocatedBytes();
        int hitTicks = 50;
        for (int i = 0; i < hitTicks; i++) {
            hitManager.tick(0.05);
        }
        long hitAlloc = bean.getCurrentThreadAllocatedBytes() - hitBefore;
        assertTrue(hitBefore >= 0L && hitAlloc >= 0L, "Allocation counter returned no reading");
        long hitBytesPerTick = hitAlloc / hitTicks;
        // Verify steady-state hit/slide path has bounded allocation
        assertTrue(hitBytesPerTick < 512, "Hit steady-state tick must have bounded allocation: " + hitBytesPerTick + " bytes/tick");
    }
}
