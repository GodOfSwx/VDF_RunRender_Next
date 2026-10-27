package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Task 2: Core Wake Spacing Precedence Tests")
class WakeSpacingPrecedenceTest {

    @Test
    @DisplayName("Explicit absolute spacing takes highest priority in WakeSpawnCoordinator")
    void testExplicitAbsoluteSpacingTakesHighestPriority() {
        double baseRadius = 0.5; // 2 * Rb = 1.0
        double velocity = 50.0;
        // Body factor 4.0 would yield 4.0m, but explicit absolute spacing is 7.5m
        var coordinator = new WakeSpawnCoordinator(1.0, 16, 1.0, 8, 100.0, 4.0 * 2.0, 7.5);

        double spacing = coordinator.calculatePulseSpacing(baseRadius, velocity);
        assertEquals(7.5, spacing, 1e-9);
    }

    @Test
    @DisplayName("Configured body factor scales minimum geometric spacing by 2 * Rb")
    void testConfiguredBodyFactorScalesGeometricSpacing() {
        double baseRadius = 0.4; // 2 * Rb = 0.8
        double velocity = 10.0; // Low velocity so budget spacing does not dominate
        // Body factor 3.5 -> minGeometricSpacing = 3.5 * (2 * 0.4) = 2.8m
        var coordinator = new WakeSpawnCoordinator(1.0, 16, 1.0, 8, 100.0, 3.5 * 2.0, 0.0);

        double spacing = coordinator.calculatePulseSpacing(baseRadius, velocity);
        assertEquals(3.5 * 0.8, spacing, 1e-9);
    }

    @Test
    @DisplayName("Default constructor preserves historic 5.0 * Rb spacing")
    void testDefaultConstructorPreservesLegacySpacing() {
        double baseRadius = 0.25;
        double velocity = 10.0;
        var coordinator = new WakeSpawnCoordinator(1.0, 16, 1.0, 8, 100.0);

        double spacing = coordinator.calculatePulseSpacing(baseRadius, velocity);
        assertEquals(5.0 * baseRadius, spacing, 1e-9);
    }

    @Test
    @DisplayName("Velocity budget spacing still applies when speed is high enough")
    void testVelocityBudgetSpacingStillAppliesAtHighSpeed() {
        double baseRadius = 0.2;
        double velocity = 1000.0; // Budget: (1000 * 0.20) / 8 = 25.0m
        var coordinator = new WakeSpawnCoordinator(1.0, 16, 1.0, 8, 100.0, 2.5 * 2.0, 5.0);

        double spacing = coordinator.calculatePulseSpacing(baseRadius, velocity);
        // Explicit 5.0 is less than budget 25.0, so budget spacing 25.0 protects against SOA overflow
        assertEquals(25.0, spacing, 1e-9);
    }
}
