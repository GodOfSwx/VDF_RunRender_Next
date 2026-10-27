package dev.archetype.vfx.core.wake;

import dev.archetype.vfx.core.AirTunnelSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Air tunnel profile")
class AirTunnelProfileTest {
    private final AirTunnelProfile profile = new AirTunnelProfile(12.0, 75.0, 0.42);

    @Test
    @DisplayName("Eight caps span the full path and begin fading together after flight")
    void capsCoverThePathAndFadeAsACohort() {
        assertEquals(8, AirTunnelProfile.WAKE_COUNT);
        assertEquals(0.0, profile.launchTime(), 1e-12);
        assertEquals(0.16, profile.flightDuration(), 1e-12);
        assertEquals(0.0, profile.wakeBirthTime(0), 1e-12);
        assertEquals(0.16, profile.wakeBirthTime(7), 1e-12);
        assertEquals(0.0, profile.wakeDistance(0), 1e-12);
        assertEquals(12.0, profile.wakeDistance(7), 1e-12);

        double fadeStart = profile.flightEndTime() + 0.19;
        double fadeEnd = profile.flightEndTime() + 0.53;
        assertEquals(1.0, profile.wakeFade(fadeStart), 1e-12);
        assertEquals(0.0, profile.wakeFade(fadeEnd), 1e-12);
        assertEquals(profile.wakeOpacity(fadeStart - profile.wakeBirthTime(0), fadeStart),
                profile.wakeOpacity(fadeStart - profile.wakeBirthTime(7), fadeStart), 1e-12);
        assertEquals(fadeEnd, profile.endTime(), 1e-12);
    }

    @Test
    @DisplayName("Wake caps expand to at least twice the sphere radius")
    void capsExpandWithAge() {
        assertEquals(0.84, profile.wakeRadius(0), 1e-12);
        assertEquals(1.092, profile.wakeRadius(0.42), 1e-12);
        assertTrue(profile.wakeRadius(0.42) > 2.0 * profile.radius());
        assertTrue(profile.wakeDepth(0.42) > profile.wakeDepth(0.02));
    }

    @Test
    @DisplayName("Nose sheath is short, thin and anchored ahead of the sphere")
    void noseSheathProfile() {
        assertEquals(11, AirTunnelProfile.SHEATH_POINT_COUNT);
        assertEquals(0.49, profile.sheathOffset(0), 1e-12);
        assertEquals(0.0, profile.sheathRadius(0), 1e-12);
        assertEquals(-0.74, profile.sheathOffset(10), 1e-12);
        assertEquals(0.0, profile.sheathAlpha(10), 1e-12);
        assertTrue(profile.sheathAlpha(0) < 0.07);
    }

    @Test
    @DisplayName("Invalid paths, radii and profile indices are rejected")
    void rejectsInvalidInputs() {
        AirTunnelProfile zeroRange = new AirTunnelProfile(0, 75, 0.42);
        assertEquals(0.0, zeroRange.endTime(), 1e-12);
        assertEquals(0.0, zeroRange.flightDuration(), 1e-12);
        assertFalse(zeroRange.sheathActive(0.0));
        for (int i = 0; i < zeroRange.wakeCount(); i++) {
            assertEquals(0.0, zeroRange.wakeBirthTime(i), 1e-12);
            assertEquals(0.0, zeroRange.wakeDistance(i), 1e-12);
        }
        assertThrows(IllegalArgumentException.class, () -> new AirTunnelProfile(-1, 75, 0.42));
        assertThrows(IllegalArgumentException.class, () -> new AirTunnelProfile(12, Double.NaN, 0.42));
        assertThrows(IllegalArgumentException.class, () -> new AirTunnelProfile(12, 75, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> profile.wakeDistance(8));
        assertThrows(IndexOutOfBoundsException.class, () -> profile.sheathOffset(11));
    }

    @Test
    @DisplayName("Rejects unrepresentable duration and absolute fade intervals collapsed by double precision")
    void rejectsOverflowAndCollapsedDeadlines() {
        assertThrows(IllegalArgumentException.class,
                () -> new AirTunnelProfile(Double.MAX_VALUE, Double.MIN_VALUE, 0.42),
                "range / speed must remain finite");
        assertThrows(IllegalArgumentException.class,
                () -> new AirTunnelProfile(1.0e16, 1.0, 0.42),
                "distinct fade offsets must remain distinguishable when added to flight end");
    }

    @Test
    @DisplayName("Custom wake counts 2, 5, 8, 64 span path and allow full angular mask sampling")
    void customWakeCounts() {
        for (int count : new int[]{2, 5, 8, 64}) {
            dev.archetype.vfx.core.AirTunnelSpec spec = new dev.archetype.vfx.core.AirTunnelSpec(
                    count, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0);
            AirTunnelProfile p = new AirTunnelProfile(12.0, 75.0, 0.42, spec);
            assertEquals(count, p.wakeCount());
            assertEquals(0.0, p.wakeBirthTime(0), 1e-12);
            assertEquals(p.flightDuration(), p.wakeBirthTime(count - 1), 1e-12);
            assertEquals(0.0, p.wakeDistance(0), 1e-12);
            assertEquals(12.0, p.wakeDistance(count - 1), 1e-12);

            for (int i = 0; i < count; i++) {
                double mask = p.wakeAngularMask(0.5, i);
                assertTrue(Double.isFinite(mask) && mask > 0.0);
                if (i > 0) {
                    assertTrue(p.wakeBirthTime(i) > p.wakeBirthTime(i - 1));
                    assertTrue(p.wakeDistance(i) > p.wakeDistance(i - 1));
                }
            }
            assertThrows(IndexOutOfBoundsException.class, () -> p.wakeDistance(count));
            assertThrows(IndexOutOfBoundsException.class, () -> p.wakeBirthTime(count));
            assertThrows(IndexOutOfBoundsException.class, () -> p.wakeAngularMask(0.0, count));
        }
    }

    @Test
    @DisplayName("Sheath front and rear ratios scale only their respective sides without shifting center")
    void sheathRatiosIndependentScaling() {
        // Front ratio only:
        dev.archetype.vfx.core.AirTunnelSpec frontOnly = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 1.3, 0.74 / 0.42, 1.0, 1.0);
        AirTunnelProfile pFront = new AirTunnelProfile(12.0, 75.0, 0.42, frontOnly);
        // Point 0 (z = 0.49):
        assertEquals((0.42 * 0.49 / 0.42) * (1.3 / (0.49 / 0.42)), pFront.sheathOffset(0), 1e-12);
        // Point 5 (z = 0.0):
        assertEquals(0.0, pFront.sheathOffset(5), 1e-12);
        // Point 10 (z = -0.74) unchanged from default:
        assertEquals(-0.74, pFront.sheathOffset(10), 1e-12);

        // Rear ratio only:
        dev.archetype.vfx.core.AirTunnelSpec rearOnly = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 1.2, 1.0, 1.0);
        AirTunnelProfile pRear = new AirTunnelProfile(12.0, 75.0, 0.42, rearOnly);
        // Point 0 unchanged:
        assertEquals(0.49, pRear.sheathOffset(0), 1e-12);
        // Point 5 unchanged:
        assertEquals(0.0, pRear.sheathOffset(5), 1e-12);
        // Point 10 (z = -0.74):
        assertEquals((0.42 * -0.74 / 0.42) * (1.2 / (0.74 / 0.42)), pRear.sheathOffset(10), 1e-12);
    }

    @Test
    @DisplayName("Sheath radius scale, opacity scale and sphere radius scaling")
    void sheathRadiusAndOpacityScaling() {
        dev.archetype.vfx.core.AirTunnelSpec scaled = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.5, 0.5);
        AirTunnelProfile p = new AirTunnelProfile(12.0, 75.0, 0.42, scaled);

        for (int i = 0; i < AirTunnelProfile.SHEATH_POINT_COUNT; i++) {
            assertEquals(profile.sheathRadius(i) * 1.5, p.sheathRadius(i), 1e-12);
            assertEquals(profile.sheathAlpha(i) * 0.5, p.sheathAlpha(i), 1e-12);
        }

        // Opacity 0 shuts off all alpha:
        dev.archetype.vfx.core.AirTunnelSpec zeroOpacity = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 0.0);
        AirTunnelProfile pZero = new AirTunnelProfile(12.0, 75.0, 0.42, zeroOpacity);
        for (int i = 0; i < AirTunnelProfile.SHEATH_POINT_COUNT; i++) {
            assertEquals(0.0, pZero.sheathAlpha(i), 1e-12);
        }

        // Sphere radius scaling: r = 0.21 (0.5x) and r = 0.84 (2.0x)
        AirTunnelProfile pSmall = new AirTunnelProfile(12.0, 75.0, 0.21);
        AirTunnelProfile pLarge = new AirTunnelProfile(12.0, 75.0, 0.84);
        for (int i = 0; i < AirTunnelProfile.SHEATH_POINT_COUNT; i++) {
            assertEquals(profile.sheathOffset(i) * 0.5, pSmall.sheathOffset(i), 1e-12);
            assertEquals(profile.sheathRadius(i) * 0.5, pSmall.sheathRadius(i), 1e-12);
            assertEquals(profile.sheathAlpha(i), pSmall.sheathAlpha(i), 1e-12);

            assertEquals(profile.sheathOffset(i) * 2.0, pLarge.sheathOffset(i), 1e-12);
            assertEquals(profile.sheathRadius(i) * 2.0, pLarge.sheathRadius(i), 1e-12);
            assertEquals(profile.sheathAlpha(i), pLarge.sheathAlpha(i), 1e-12);
        }
    }

    @Test
    @DisplayName("Expansion curve and radius scaling follow authored ratio and timing parameters")
    void customExpansionAndRadiusFormulas() {
        // Default r=0.42:
        // E(0) = 0 -> R(0) = 0.42 * 2.0 = 0.84
        assertEquals(0.84, profile.wakeRadius(0.0), 1e-12);
        // E(0.22) = smooth(0.02, 0.42, 0.22) = 0.5 -> R(0.22) = 0.42 * (2.0 + 0.6 * 0.5) = 0.966
        assertEquals(0.966, profile.wakeRadius(0.22), 1e-12);
        // E(0.42) = 1.0 -> R(0.42) = 0.42 * 2.6 = 1.092
        assertEquals(1.092, profile.wakeRadius(0.42), 1e-12);
        // D(0.22) = 0.42 * (0.30 + 0.18 * 0.5) / 0.42 = 0.39
        assertEquals(0.39, profile.wakeDepth(0.22), 1e-12);

        // Custom ratio: start=1.0, end=3.0 (with default expansion timing 0.02..0.42)
        AirTunnelSpec ratioSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 1.0, 3.0, 0.02, 0.42, 0.19, 0.53);
        AirTunnelProfile pRatio = new AirTunnelProfile(12.0, 75.0, 0.42, ratioSpec);
        assertEquals(0.42 * 1.0, pRatio.wakeRadius(0.0), 1e-12);
        assertEquals(0.42 * 2.0, pRatio.wakeRadius(0.22), 1e-12); // 0.84
        assertEquals(0.42 * 3.0, pRatio.wakeRadius(0.42), 1e-12); // 1.26

        // Custom expansion timing: start=0.0, end=0.8
        AirTunnelSpec timeSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.0, 0.8, 0.19, 0.53);
        AirTunnelProfile pTime = new AirTunnelProfile(12.0, 75.0, 0.42, timeSpec);
        assertEquals(0.0, pTime.expansion(0.0), 1e-12);
        assertEquals(0.5, pTime.expansion(0.4), 1e-12);
        assertEquals(1.0, pTime.expansion(0.8), 1e-12);
        assertEquals(1.0, pTime.expansion(1.5), 1e-12); // clamped after end
        assertEquals(0.0, pTime.expansion(-0.1), 1e-12); // clamped before start
    }

    @Test
    @DisplayName("Three deadline cases: Default, Early Fade, and Lingering Wake")
    void threeDeadlineCases() {
        // Range 12, Speed 75 -> flightDuration = 0.16, flightEnd = 0.16, sheathEnd = 0.17
        double range = 12.0;
        double speed = 75.0;
        double radius = 0.42;

        // Case 1: Default (.19 / .53)
        AirTunnelProfile defP = new AirTunnelProfile(range, speed, radius, AirTunnelSpec.DEFAULT);
        assertEquals(0.16, defP.flightEndTime(), 1e-12);
        assertEquals(0.16 + 0.19, defP.fadeStartTime(), 1e-12); // 0.35
        assertEquals(0.16 + 0.53, defP.wakeFadeEndTime(), 1e-12); // 0.69
        assertEquals(0.16 + 0.01, defP.sheathEndTime(), 1e-12); // 0.17
        assertEquals(0.69, defP.endTime(), 1e-12); // max(0.69, 0.17) = 0.69

        // Case 2: Wake tan rat som (0 / .005)
        AirTunnelSpec earlySpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.0, 0.005);
        AirTunnelProfile earlyP = new AirTunnelProfile(range, speed, radius, earlySpec);
        assertEquals(0.16, earlyP.flightEndTime(), 1e-12);
        assertEquals(0.16, earlyP.fadeStartTime(), 1e-12); // 0.16
        assertEquals(0.165, earlyP.wakeFadeEndTime(), 1e-12); // 0.165
        assertEquals(0.17, earlyP.sheathEndTime(), 1e-12); // 0.17
        assertEquals(0.17, earlyP.endTime(), 1e-12); // max(0.165, 0.17) = 0.17

        // At t = 0.167:
        // wakeFade has finished (0.167 > 0.165):
        assertEquals(0.0, earlyP.wakeFade(0.167), 1e-12);
        assertEquals(0.0, earlyP.wakeOpacity(0.05, 0.167), 1e-12);
        // but sheath is still active (0.167 <= 0.170):
        assertTrue(earlyP.sheathActive(0.167));
        // At t = 0.170:
        assertTrue(earlyP.sheathActive(0.170));
        // At t = 0.171:
        assertFalse(earlyP.sheathActive(0.171));

        // Case 3: Wake luu lau (.40 / 4.0)
        AirTunnelSpec longSpec = new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.40, 4.0);
        AirTunnelProfile longP = new AirTunnelProfile(range, speed, radius, longSpec);
        assertEquals(0.16, longP.flightEndTime(), 1e-12);
        assertEquals(0.16 + 0.40, longP.fadeStartTime(), 1e-12); // 0.56
        assertEquals(0.16 + 4.0, longP.wakeFadeEndTime(), 1e-12); // 4.16
        assertEquals(0.17, longP.sheathEndTime(), 1e-12); // 0.17
        assertEquals(4.16, longP.endTime(), 1e-12); // max(4.16, 0.17) = 4.16

        // At t = 0.80: default has ended (0.80 > 0.69), but lingering wake is still alive!
        assertEquals(0.0, defP.wakeFade(0.80), 1e-12);
        assertTrue(longP.wakeFade(0.80) > 0.0);
        assertTrue(longP.wakeOpacity(0.42, 0.80) > 0.0);
        // Wake fade ends at 4.16:
        assertEquals(1.0, longP.wakeFade(0.56), 1e-12);
        assertEquals(0.0, longP.wakeFade(4.16), 1e-12);
    }
}
