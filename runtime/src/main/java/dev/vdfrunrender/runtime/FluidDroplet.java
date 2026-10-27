package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;

/** Predicate and authoring validation for bounded 3D sphere fluid droplets. */
public final class FluidDroplet {
    public static final double MIN_RADIUS = 0.005;
    public static final double MAX_RADIUS = 2.0;
    public static final double MAX_EFFECTIVE_RADIUS = 8.0;
    public static final int MAX_FACETS = 8;
    public static final int MIN_FACETS = 3;
    public static final int MAX_CAPACITY = 128;
    public static final int MAX_SURFACE_RESOLUTION = 32;
    public static final int MAX_SURFACE_TRIANGLES = 16_384;

    private FluidDroplet() {}

    public static boolean isSphereFluid(Definition d, Component c) {
        if (c == null) return false;
        var sim = c.emission().particleSimulation();
        if (sim == null || sim.fluid() == null) return false;
        var geom = d.geometries().get(c.geometry());
        return geom != null && geom.spec() instanceof SphereGeometry;
    }

    public static void validate(Definition d, Component c) {
        if (!isSphereFluid(d, c)) return;
        var sim = c.emission().particleSimulation();
        var fluid = sim.fluid();
        var geom = d.geometries().get(c.geometry());
        var sphere = (SphereGeometry) geom.spec();

        if (sphere.facets() > MAX_FACETS || sphere.facets() < MIN_FACETS) {
            throw new IllegalArgumentException("Sphere fluid requires facets between " + MIN_FACETS + " and " + MAX_FACETS + ": " + c.id());
        }
        if (!sphere.radiusProgram().isConstant()) {
            throw new IllegalArgumentException("Sphere fluid requires a fixed constant radius: " + c.id());
        }
        double radius = sphere.radiusProgram().constantValue();
        if (!Double.isFinite(radius) || radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("Sphere fluid radius must be within [" + MIN_RADIUS + ", " + MAX_RADIUS + "]: " + c.id());
        }
        double maxSize = 1.0;
        var sizeKeys = sim.sizeOverLife().keyframes();
        if (!sizeKeys.isEmpty()) {
            maxSize = 0.0;
            for (var key : sizeKeys) {
                maxSize = Math.max(maxSize, key.value());
            }
        }
        double maxEffectiveRadius = radius * maxSize;
        if (!Double.isFinite(maxEffectiveRadius) || maxEffectiveRadius > MAX_EFFECTIVE_RADIUS) {
            throw new IllegalArgumentException("Sphere fluid effective radius must not exceed " + MAX_EFFECTIVE_RADIUS + ": " + c.id());
        }
        if (sim.capacity() > MAX_CAPACITY) {
            throw new IllegalArgumentException("Sphere fluid capacity exceeds limit of " + MAX_CAPACITY + ": " + c.id());
        }
        var unitScale = new Vec3(1, 1, 1);
        if (!c.scaleProgram().isConstant() || !c.scaleProgram().constantValue().equals(unitScale)
                || !c.staticScale().equals(unitScale)) {
            throw new IllegalArgumentException("Sphere fluid component requires unit scale: " + c.id());
        }
        if (c.parentComponent() != null) {
            throw new IllegalArgumentException("Sphere fluid component does not support parent component: " + c.id());
        }
        if (!c.drivers().isEmpty()) {
            throw new IllegalArgumentException("Sphere fluid component does not support drivers: " + c.id());
        }
        var mat = d.materials().get(c.material()).spec();
        if (mat.texture() != null) {
            throw new IllegalArgumentException("Sphere fluid does not support textures: " + c.id());
        }
        if (mat.surface() != null && mat.surface().flipbook() != null) {
            throw new IllegalArgumentException("Sphere fluid does not support flipbooks: " + c.id());
        }
        if (mat.blend() != Blend.ALPHA && mat.blend() != Blend.OPAQUE) {
            throw new IllegalArgumentException("Sphere fluid requires ALPHA or OPAQUE blending: " + c.id());
        }
        if (sim.trail() != null) {
            throw new IllegalArgumentException("Sphere fluid does not support particle trails: " + c.id());
        }
        if (sim.subEmitters().enabled()) {
            throw new IllegalArgumentException("Sphere fluid does not support sub-emitters: " + c.id());
        }
        if (fluid.surface() != null) {
            if (fluid.surface().resolution() > MAX_SURFACE_RESOLUTION) {
                throw new IllegalArgumentException("Sphere fluid surface resolution exceeds " + MAX_SURFACE_RESOLUTION + ": " + c.id());
            }
            if (fluid.surface().maxTriangles() > MAX_SURFACE_TRIANGLES) {
                throw new IllegalArgumentException("Sphere fluid surface triangle budget exceeds " + MAX_SURFACE_TRIANGLES + ": " + c.id());
            }
            double minimumSize = 1.0;
            if (!sizeKeys.isEmpty()) {
                minimumSize = Double.POSITIVE_INFINITY;
                for (var key : sizeKeys) minimumSize = Math.min(minimumSize, key.value());
            }
            if (radius * minimumSize < fluid.smoothingRadius()) {
                throw new IllegalArgumentException("Sphere fluid surface support radius must cover smoothing_radius across size_over_life: " + c.id());
            }
        }
        if (fluid.coupling() != null) {
            throw new IllegalArgumentException("Sphere fluid does not support fluid.coupling: " + c.id());
        }
    }
}
