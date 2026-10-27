package dev.archetype.vfx.core.playback;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.FluidImpactSplashSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FluidImpactSplashTest {
    @Test void specDefaultsMinimumSpeedAndRejectsInvalidBounds() {
        var defaults = FluidImpactSplashSpec.parse(JsonParser.parseString("{\"strength\":0.7}"));
        assertEquals(0.7, defaults.strength());
        assertEquals(1.2, defaults.minSpeed());
        assertEquals(0.1, FluidImpactSplashSpec.parse(JsonParser.parseString(
                "{\"strength\":0,\"min_speed\":0.1}")).minSpeed());
        assertEquals(1.0, FluidImpactSplashSpec.parse(JsonParser.parseString(
                "{\"strength\":1,\"min_speed\":1e100}")).strength());

        assertSplashRangeError("{\"strength\":-0.01}", "geometries.fluid.impact_splash.strength");
        assertSplashRangeError("{\"strength\":1.01}", "geometries.fluid.impact_splash.strength");
        assertSplashRangeError("{\"strength\":0.5,\"min_speed\":0.099}", "geometries.fluid.impact_splash.min_speed");
        assertSplashRangeError("{\"strength\":0.5,\"min_speed\":0}", "geometries.fluid.impact_splash.min_speed");
        assertThrows(CoreException.class, () -> FluidImpactSplashSpec.parse(JsonParser.parseString("{\"min_speed\":1}")));
        var nonNumber = assertThrows(CoreException.class, () -> FluidImpactSplashSpec.parse(
                JsonParser.parseString("{\"strength\":0.5,\"min_speed\":\"NaN\"}")));
        assertEquals("CORE_NUMBER", nonNumber.code());
        assertEquals("geometries.fluid.impact_splash.min_speed", nonNumber.path());
        assertConstructorRangeError(Double.NaN, 1.2, "geometries.fluid.impact_splash.strength");
        assertConstructorRangeError(Double.POSITIVE_INFINITY, 1.2, "geometries.fluid.impact_splash.strength");
        assertConstructorRangeError(.5, Double.NaN, "geometries.fluid.impact_splash.min_speed");
        assertConstructorRangeError(.5, Double.POSITIVE_INFINITY, "geometries.fluid.impact_splash.min_speed");
    }

    @Test void redirectedImpactAddsOnlyTheAuthoredFractionOfLostNormalEnergy() {
        double[] incoming = {1.0, -2.0, 0.0};
        double[] base = {.8, 1.0, 0.0};
        double[] normal = {0.0, 1.0, 0.0};
        double[] actual = new double[3];
        var spec = new FluidImpactSplashSpec(.8, .1);

        assertTrue(FluidImpactSplash.apply(incoming[0], incoming[1], incoming[2],
                base[0], base[1], base[2], normal[0], normal[1], normal[2], spec,
                91L, 4L, 2L, actual));
        assertEquals(dot(base, normal), dot(actual, normal), 1e-12);
        assertTrue(tangentMagnitude(actual, normal) > tangentMagnitude(base, normal));
        double lostNormalEnergy = dot(incoming, normal) * dot(incoming, normal)
                - dot(base, normal) * dot(base, normal);
        double expectedEnergyGain = spec.strength() * spec.strength() * lostNormalEnergy;
        assertEquals(expectedEnergyGain, dot(actual, actual) - dot(base, base), 1e-12,
                "The helper must add exactly strength squared times the lost normal energy");
        assertTrue(dot(actual, actual) <= dot(incoming, incoming) + 1e-12,
                "The base response plus splash energy must stay under the incoming kinetic-energy budget");
    }

    @Test void tiltedNormalKeepsItsResponseComponentAndAddsOnlyTangentVelocity() {
        double inverseRootTwo = 1.0 / Math.sqrt(2.0);
        double[] normal = {0.0, inverseRootTwo, inverseRootTwo};
        double[] incoming = {1.0, -2.0, -2.0};
        double incomingNormal = dot(incoming, normal);
        double scale = 1.0 - .2;
        double normalResponse = -.35 * incomingNormal;
        double[] base = {
                (incoming[0] - incomingNormal * normal[0]) * scale + normalResponse * normal[0],
                (incoming[1] - incomingNormal * normal[1]) * scale + normalResponse * normal[1],
                (incoming[2] - incomingNormal * normal[2]) * scale + normalResponse * normal[2]
        };
        double[] actual = new double[3];

        assertTrue(FluidImpactSplash.apply(incoming[0], incoming[1], incoming[2],
                base[0], base[1], base[2], normal[0], normal[1], normal[2],
                new FluidImpactSplashSpec(.65, .1), 5L, 12L, 3L, actual));
        assertEquals(dot(base, normal), dot(actual, normal), 1e-12);
        assertTrue(tangentMagnitude(actual, normal) > tangentMagnitude(base, normal));
        assertTrue(dot(actual, actual) <= dot(incoming, incoming) + 1e-12);
    }

    @Test void directionIsAFunctionOfSeedSpawnAndPhaseOnly() {
        double[] sameA = redirect(881, 15, 2);
        double[] sameB = redirect(881, 15, 2);
        double[] differentSeed = redirect(882, 15, 2);
        double[] differentSpawn = redirect(881, 16, 2);
        double[] differentPhase = redirect(881, 15, 3);
        assertArrayEquals(sameA, sameB, 0.0);
        assertNotEquals(sameA[0], differentSeed[0], 1e-9);
        assertNotEquals(sameA[0], differentSpawn[0], 1e-9);
        assertNotEquals(sameA[0], differentPhase[0], 1e-9);
    }

    @Test void nonClosingWeakAndZeroLossContactsPreserveBaseResponse() {
        var spec = new FluidImpactSplashSpec(1.0, .5);
        double[] out = new double[3];
        double[] base = {.25, .5, -.75};

        assertFalse(FluidImpactSplash.apply(2, -.49, 0, base[0], base[1], base[2], 0, 1, 0,
                spec, 4, 8, 1, out), "Approach below min_speed should not splash");
        assertArrayEquals(base, out, 0.0);
        assertFalse(FluidImpactSplash.apply(0, 1, 0, base[0], base[1], base[2], 0, 1, 0,
                spec, 4, 8, 1, out), "Outgoing contacts must not splash");
        assertArrayEquals(base, out, 0.0);
        assertFalse(FluidImpactSplash.apply(0, -1, 0, 0, 1, 0, 0, 1, 0,
                spec, 4, 8, 1, out), "A fully elastic normal response has no lost normal energy to redirect");
        assertArrayEquals(new double[]{0, 1, 0}, out, 0.0);
        assertFalse(FluidImpactSplash.apply(0, -2, 0, 0, 0, 0, 0, 1, 0,
                new FluidImpactSplashSpec(0, .1), 4, 8, 1, out), "Zero strength preserves legacy collision output");
        assertArrayEquals(new double[]{0, 0, 0}, out, 0.0);
    }

    private static double[] redirect(long seed, long spawn, long phase) {
        double[] out = new double[3];
        FluidImpactSplash.apply(0, -1, 0, 0, 0, 0, 0, 1, 0,
                new FluidImpactSplashSpec(1, .1), seed, spawn, phase, out);
        return out;
    }

    private static void assertSplashRangeError(String json, String expectedPath) {
        var error = assertThrows(CoreException.class,
                () -> FluidImpactSplashSpec.parse(JsonParser.parseString(json)));
        assertEquals("CORE_RANGE", error.code());
        assertEquals(expectedPath, error.path());
    }

    private static void assertConstructorRangeError(double strength, double minSpeed, String expectedPath) {
        var error = assertThrows(CoreException.class, () -> new FluidImpactSplashSpec(strength, minSpeed));
        assertEquals("CORE_RANGE", error.code());
        assertEquals(expectedPath, error.path());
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
}
