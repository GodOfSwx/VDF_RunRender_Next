package dev.vdfrunrender.runtime;

import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundCompressionPlaybackTest {
    @Test
    void samplesAHeightmapThatIsAvailableOnClients() {
        assertSame(Heightmap.Types.MOTION_BLOCKING, GroundCompressionPlayback.terrainHeightmapType());
        assertTrue(GroundCompressionPlayback.terrainHeightmapType().sendToClient());
    }

    @Test
    void cachesBoundedTerrainTilesAndKeepsTheLateGroundTailAlive() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42);
        int[] samples = {0};
        var playback = new GroundCompressionPlayback(air, 91L, (x, z, out) -> {
            samples[0]++;
            out[0] = 64.0;
            out[1] = 0.42;
            out[2] = 0.36;
            out[3] = 0.25;
            return true;
        });

        assertTrue(playback.enabled());
        assertEquals(49, playback.stationCount());
        assertEquals(48, playback.validSegments());
        assertEquals(49 * 5, samples[0], "all bounded tile samples should be captured once at construction");
        assertEquals(samples[0], playback.samplerCallCount(), "the playback counter must report actual setup sampler calls");
        assertEquals(air.flightEndTime() + 2.50, playback.endTime(), 1e-12);
        assertTrue(playback.keepsAlive(2.0));
        assertFalse(playback.keepsAlive(playback.endTime()));
        assertEquals(-0.924, playback.sampleX(0, 2) - playback.sampleX(0, 0), 1e-9);
        assertEquals(64.0, playback.sampleY(20, 2));
        assertEquals(samples[0], playback.samplerCallCount(), "queries after setup must not sample terrain again");
    }

    @Test
    void suppressesTheEffectWhenTheFlightPathMissesNearbyTerrain() {
        var air = new AirTunnelPlayback(0.0, 69.0, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42);
        var playback = new GroundCompressionPlayback(air, 12L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertFalse(playback.enabled(), "a path more than four blocks above terrain must not leave floating debris");
        assertEquals(air.flightEndTime(), playback.endTime(), 1e-12);
        assertFalse(playback.keepsAlive(0.5));
    }

    @Test
    void rejectsAnUnsupportedSurfaceSampleInsteadOfInventingGround() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 2.0, 20.0, 0.42);
        var playback = new GroundCompressionPlayback(air, 42L, (x, z, out) -> false);
        assertFalse(playback.enabled());
        assertEquals(0, playback.validSegments());
    }

    @Test
    void acceptsTheMaximumSupportedSphereRadius() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 4.0, 20.0, 2.0);
        var playback = new GroundCompressionPlayback(air, 42L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertTrue(playback.enabled());
        assertEquals(2.0, playback.radius(), 0.0);
    }

    @Test
    void breaksTheGroundStripAtAOneBlockCliffAndCapsLongTerrainSampling() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 4.0, 10.0, 0.42);
        var cliff = new GroundCompressionPlayback(air, 42L, (x, z, out) -> {
            out[0] = z < 2.0 ? 64.0 : 63.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertTrue(cliff.enabled());
        assertTrue(cliff.validSegments() < cliff.stationCount() - 1,
                "the mesh must leave a break at an abrupt voxel-height change");

        int[] samples = {0};
        var longPath = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 4096.0, 75.0, 0.42);
        var bounded = new GroundCompressionPlayback(longPath, 42L, (x, z, out) -> {
            samples[0]++;
            return true;
        });
        assertFalse(bounded.enabled());
        assertEquals(0, samples[0], "unsupported long paths must not cause terrain scans or stretched ground panels");

        var browserPath = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 36.0, 75.0, 0.42);
        var browserGround = new GroundCompressionPlayback(browserPath, 42L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertTrue(browserGround.enabled(), "the browser's 36-block flyby should keep terrain compression enabled");
        assertEquals(GroundCompressionPlayback.MAX_STATIONS, browserGround.stationCount());
    }

    @Test
    void scalesGroundClearanceWidthAndTerrainStepWithRadius() {
        // Needle/Arrow (small radius 0.05)
        assertEquals(1.0, GroundCompressionPlayback.maxGroundClearance(0.05), 1e-9);
        assertEquals(0.75, GroundCompressionPlayback.maxTerrainStep(0.05), 1e-9);

        // Standard Sphere (radius 0.42)
        assertEquals(3.36, GroundCompressionPlayback.maxGroundClearance(0.42), 1e-9);
        assertEquals(0.75, GroundCompressionPlayback.maxTerrainStep(0.42), 1e-9);

        // Large Meteor / Heavy Kinetic Orb (radius 2.0)
        assertEquals(16.0, GroundCompressionPlayback.maxGroundClearance(2.0), 1e-9);
        assertEquals(3.0, GroundCompressionPlayback.maxTerrainStep(2.0), 1e-9);

        // Clamped Bounds (radius 4.0)
        assertEquals(16.0, GroundCompressionPlayback.maxGroundClearance(4.0), 1e-9);
        assertEquals(3.0, GroundCompressionPlayback.maxTerrainStep(4.0), 1e-9);

        // High-altitude flight: 8 blocks above ground
        // Radius 0.42 must suppress (8m > 3.36m clearance limit)
        var highStandard = new AirTunnelPlayback(0.0, 72.0, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42);
        var suppressed = new GroundCompressionPlayback(highStandard, 12L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertFalse(suppressed.enabled(), "standard sphere 8m above ground should not compress terrain");

        // Radius 2.0 must trigger (8m <= 16.0m clearance limit) and have wider trench
        var highMeteor = new AirTunnelPlayback(0.0, 72.0, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 2.0);
        var meteorGround = new GroundCompressionPlayback(highMeteor, 12L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertTrue(meteorGround.enabled(), "massive sphere 8m above ground should compress terrain");
        assertEquals(4.4, meteorGround.width(), 1e-9);
    }

    @Test
    void independentLifecyclesWhenAirEndsBeforeGroundAndWhenAirEndsAfterGround() {
        // Range 12, Speed 75 -> flightEnd = 0.16, groundEnd = 0.16 + 2.50 = 2.66s
        GroundCompressionPlayback.SurfaceSampler sampler = (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.42;
            out[2] = 0.36;
            out[3] = 0.25;
            return true;
        };

        // Case A: Air default (airEnd = 0.69 < groundEnd = 2.66)
        var airDefault = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42,
                dev.archetype.vfx.core.AirTunnelSpec.DEFAULT);
        var groundDefault = new GroundCompressionPlayback(airDefault, 42L, sampler);
        assertTrue(groundDefault.enabled());
        assertEquals(0.69, airDefault.endTime(), 1e-12);
        assertEquals(2.66, groundDefault.endTime(), 1e-12);

        // At t = 1.0s: air expired, ground still keeps alive:
        assertFalse(airDefault.keepsAlive(1.0));
        assertTrue(groundDefault.keepsAlive(1.0));

        // At t = 2.70s: both expired:
        assertFalse(airDefault.keepsAlive(2.70));
        assertFalse(groundDefault.keepsAlive(2.70));

        // Case B: Air lingering (airEnd = 4.16 > groundEnd = 2.66)
        var lingeringSpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.40, 4.0
        );
        var airLingering = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, lingeringSpec);
        var groundLingering = new GroundCompressionPlayback(airLingering, 42L, sampler);
        assertTrue(groundLingering.enabled());
        assertEquals(4.16, airLingering.endTime(), 1e-12);
        assertEquals(2.66, groundLingering.endTime(), 1e-12);

        // At t = 3.0s: ground expired, but lingering air wake still keeps alive:
        assertFalse(groundLingering.keepsAlive(3.0));
        assertTrue(airLingering.keepsAlive(3.0));

        // At t = 4.20s: both expired:
        assertFalse(groundLingering.keepsAlive(4.20));
        assertFalse(airLingering.keepsAlive(4.20));
    }

    @Test
    void testGroundSpecOverridesWidthAndRecovery() {
        var groundSpec = new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.5, 1.2, 0.8, 4.0);
        var airSpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53, groundSpec
        );
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, airSpec);
        var playback = new GroundCompressionPlayback(air, 42L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });

        assertTrue(playback.enabled());
        assertEquals(groundSpec, playback.spec());
        assertEquals(2.50 / 4.0, playback.timeScale(), 1e-12);
        double baseWidth = Math.clamp(0.42 * 2.2, 0.25, 8.8);
        assertEquals(baseWidth * 1.5, playback.width(), 1e-12);
        assertEquals(air.flightEndTime() + 4.0, playback.endTime(), 1e-12);

        // At age 2.0s with T=4.0s, normalizedAge should be 1.25s:
        double stationBirth = playback.stationBirthTime(0);
        assertEquals(1.25, playback.normalizedAge(stationBirth + 2.0, 0), 1e-12);
    }

    @Test
    void testDisabledAndZeroOpacitySkipTerrainSampling() {
        int[] sampleCount = {0};
        GroundCompressionPlayback.SurfaceSampler countingSampler = (x, z, out) -> {
            sampleCount[0]++;
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        };

        // 1. disabled = false
        var disabledSpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(false, 1.0, 1.0, 1.0, 2.50)
        );
        var airDisabled = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, disabledSpec);
        var playbackDisabled = new GroundCompressionPlayback(airDisabled, 42L, countingSampler);
        assertFalse(playbackDisabled.enabled());
        assertEquals(0, playbackDisabled.validSegments());
        assertEquals(0, sampleCount[0], "disabled ground must never call the sampler");
        assertEquals(0, playbackDisabled.samplerCallCount());
        assertFalse(playbackDisabled.keepsAlive(0.1));

        // 2. opacityScale = 0.0
        var zeroOpacitySpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, 0.0, 2.50)
        );
        var airZeroOpacity = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, zeroOpacitySpec);
        var playbackZeroOpacity = new GroundCompressionPlayback(airZeroOpacity, 42L, countingSampler);
        assertFalse(playbackZeroOpacity.enabled());
        assertEquals(0, playbackZeroOpacity.validSegments());
        assertEquals(0, sampleCount[0], "zero opacity ground must never call the sampler");
        assertEquals(0, playbackZeroOpacity.samplerCallCount());
        assertFalse(playbackZeroOpacity.keepsAlive(0.1));
    }

    @Test
    void testAllFourPlanDeadlineCombinations() {
        // Flat terrain, range=12, speed=75, launch=0 -> flight duration = 0.16s
        GroundCompressionPlayback.SurfaceSampler sampler = (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.42;
            out[2] = 0.36;
            out[3] = 0.25;
            return true;
        };

        // 1. Ground 0.10 -> end 0.26, air default 0.69
        var spec1 = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, 1.0, 0.10)
        );
        var air1 = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, spec1);
        var ground1 = new GroundCompressionPlayback(air1, 1L, sampler);
        assertEquals(0.26, ground1.endTime(), 1e-12);
        assertEquals(0.69, air1.endTime(), 1e-12);
        assertTrue(air1.keepsAlive(0.50));
        assertFalse(ground1.keepsAlive(0.50));

        // 2. Ground 2.50 -> end 2.66, air default 0.69
        var spec2 = dev.archetype.vfx.core.AirTunnelSpec.DEFAULT;
        var air2 = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, spec2);
        var ground2 = new GroundCompressionPlayback(air2, 2L, sampler);
        assertEquals(2.66, ground2.endTime(), 1e-12);
        assertEquals(0.69, air2.endTime(), 1e-12);
        assertFalse(air2.keepsAlive(1.50));
        assertTrue(ground2.keepsAlive(1.50));

        // 3. Ground 2.50 -> end 2.66, air long 4.16
        var spec3 = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.40, 4.0,
                dev.archetype.vfx.core.GroundCompressionSpec.DEFAULT
        );
        var air3 = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, spec3);
        var ground3 = new GroundCompressionPlayback(air3, 3L, sampler);
        assertEquals(2.66, ground3.endTime(), 1e-12);
        assertEquals(4.16, air3.endTime(), 1e-12);
        assertFalse(ground3.keepsAlive(3.50));
        assertTrue(air3.keepsAlive(3.50));

        // 4. Ground 8.00 -> end 8.16, air long 4.16
        var spec4 = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.40, 4.0,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, 1.0, 8.00)
        );
        var air4 = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, spec4);
        var ground4 = new GroundCompressionPlayback(air4, 4L, sampler);
        assertEquals(8.16, ground4.endTime(), 1e-12);
        assertEquals(4.16, air4.endTime(), 1e-12);
        assertFalse(air4.keepsAlive(6.00));
        assertTrue(ground4.keepsAlive(6.00));
    }
}
