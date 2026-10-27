package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.wake.QuadricProfileMath;

/**
 * Procedural profile, parameter validation, and budget calculations for Quadric Shockwave Domes.
 */
public final class ShockwaveDome {
    public static final String PROFILE = "runrender:shockwave_dome";
    public static final int MAX_SUPPORTED_RINGS = 16;
    public static final int MAX_SUPPORTED_SECTORS = 32;
    public static final double MAX_SUPPORTED_GEOMETRY_DIMENSION = 10_000.0;

    private ShockwaveDome() {}

    /**
     * Checks if the definition opts into the procedural quadric shockwave dome presentation.
     */
    public static boolean enabled(Definition definition) {
        return definition != null && PROFILE.equals(definition.metadata().proceduralProfile());
    }

    /**
     * Validates parameters and structure for quadric shockwave dome definitions at load time.
     * Enforces fixed backend capacities, float range safety, and Core flaring bounds.
     */
    public static void validate(Definition definition) {
        if (!enabled(definition)) {
            return;
        }

        double rc = definition.defaultParameters().getOrDefault("rc", 1.2);
        double eps = definition.defaultParameters().getOrDefault("epsilon", 1.0);
        double len = definition.defaultParameters().getOrDefault("length", 2.0);
        double rimW = definition.defaultParameters().getOrDefault("rim_width", 0.4);
        double ringsVal = definition.defaultParameters().getOrDefault("rings", 8.0);
        double sectorsVal = definition.defaultParameters().getOrDefault("sectors", 16.0);

        // 1. Nose radius validation
        if (!Double.isFinite(rc) || rc <= 0.0 || rc > MAX_SUPPORTED_GEOMETRY_DIMENSION || !Float.isFinite((float) rc)) {
            throw new IllegalArgumentException("Shockwave dome requires rc > 0 and <= " + MAX_SUPPORTED_GEOMETRY_DIMENSION + ", got: " + rc);
        }

        // 2. Eccentricity validation
        if (!Double.isFinite(eps) || eps < 0.0 || !Float.isFinite((float) eps)) {
            throw new IllegalArgumentException("Shockwave dome requires epsilon >= 0 and finite, got: " + eps);
        }

        // 3. Length validation
        if (!Double.isFinite(len) || len <= 0.0 || len > MAX_SUPPORTED_GEOMETRY_DIMENSION || !Float.isFinite((float) len)) {
            throw new IllegalArgumentException("Shockwave dome requires length > 0 and <= " + MAX_SUPPORTED_GEOMETRY_DIMENSION + ", got: " + len);
        }

        // 4. Rim width validation
        if (!Double.isFinite(rimW) || rimW < 0.0 || rimW > len) {
            throw new IllegalArgumentException("Shockwave dome requires 0 <= rim_width <= length, got: " + rimW);
        }

        // 5. Rings validation (backend capacity bound [2, 16])
        if (!Double.isFinite(ringsVal) || ringsVal != Math.floor(ringsVal)) {
            throw new IllegalArgumentException("Shockwave dome requires integer rings, got: " + ringsVal);
        }
        int rings = (int) ringsVal;
        if (rings < 2 || rings > MAX_SUPPORTED_RINGS) {
            throw new IllegalArgumentException("Shockwave dome rings must be in [2, " + MAX_SUPPORTED_RINGS + "], got: " + rings);
        }

        // 6. Sectors validation (backend capacity bound [3, 32])
        if (!Double.isFinite(sectorsVal) || sectorsVal != Math.floor(sectorsVal)) {
            throw new IllegalArgumentException("Shockwave dome requires integer sectors, got: " + sectorsVal);
        }
        int sectors = (int) sectorsVal;
        if (sectors < 3 || sectors > MAX_SUPPORTED_SECTORS) {
            throw new IllegalArgumentException("Shockwave dome sectors must be in [3, " + MAX_SUPPORTED_SECTORS + "], got: " + sectors);
        }

        // 7. Ellipsoid flaring limit
        if (eps < 1.0) {
            double maxL = rc / (1.0 - eps * eps);
            if (len > maxL + 1e-9) {
                throw new IllegalArgumentException("length " + len + " exceeds max flaring length " + maxL);
            }
        }

        // 8. Maximum derived float radius representability
        double maxRadius = QuadricProfileMath.radiusAt(len, rc, eps);
        if (!Double.isFinite(maxRadius) || !Float.isFinite((float) maxRadius) || maxRadius > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("Maximum derived radius exceeds supported float range: " + maxRadius);
        }

        // 9. Color / alpha validation
        float bodyA = (float) (double) definition.defaultParameters().getOrDefault("body_alpha", 0.12);
        float rimA = (float) (double) definition.defaultParameters().getOrDefault("rim_alpha", 0.95);
        if (!Float.isFinite(bodyA) || !Float.isFinite(rimA)) {
            throw new IllegalArgumentException("Shockwave dome alpha parameters must be finite");
        }
    }

    /**
     * Calculates the exact vertex count for a quadric dome under normal or wireframe mode.
     */
    public static long domeVertices(int rings, int sectors, boolean wire) {
        long triangles = (long) sectors + (long) (rings - 1) * (long) sectors * 2L;
        return triangles * (wire ? 6L : 3L);
    }
}
