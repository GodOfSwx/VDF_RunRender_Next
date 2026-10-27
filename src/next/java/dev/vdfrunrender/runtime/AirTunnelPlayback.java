package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.AirTunnelSpec;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.*;
import dev.archetype.vfx.core.wake.AerodynamicStylePreset;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import net.minecraft.world.phys.Vec3;

/** Immutable world-space launch frame for the deterministic air-tunnel presentation. */
public final class AirTunnelPlayback {
    private final AirTunnelProfile profile;
    private final double originX, originY, originZ;
    private final double axisX, axisY, axisZ;
    private final double sideX, sideY, sideZ;
    private final double upX, upY, upZ;

    public AirTunnelPlayback(Definition definition, Vec3 origin, Vec3 direction, double radius, AirTunnelSpec spec) {
        this(origin.x, origin.y, origin.z, direction.x, direction.y, direction.z,
                parameter(definition, "range"), parameter(definition, "speed"), radius, spec);
        if (!ProjectileFlight.enabled(definition)) {
            throw new IllegalArgumentException("Air tunnel presentation requires the straight_projectile profile");
        }
        ProjectileFlight.validate(definition);
    }

    /** Scalar constructor keeps the pure presentation frame directly testable without a client. */
    public AirTunnelPlayback(double originX, double originY, double originZ,
                             double directionX, double directionY, double directionZ,
                             double range, double speed, double radius, AirTunnelSpec spec) {
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            throw new IllegalArgumentException("origin must be finite");
        }
        if (!Double.isFinite(directionX) || !Double.isFinite(directionY) || !Double.isFinite(directionZ)) {
            throw new IllegalArgumentException("direction must be finite");
        }
        double length = Math.hypot(Math.hypot(directionX, directionY), directionZ);
        if (!Double.isFinite(length) || length <= 1.0e-12) {
            throw new IllegalArgumentException("direction must be nonzero and finite");
        }
        profile = new AirTunnelProfile(range, speed, radius, spec != null ? spec : AirTunnelSpec.DEFAULT);
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        axisX = directionX / length;
        axisY = directionY / length;
        axisZ = directionZ / length;

        // Pick a stable reference that avoids a near-zero cross product for vertical paths.
        double refX = Math.abs(axisY) > 0.99 ? 1.0 : 0.0;
        double refY = Math.abs(axisY) > 0.99 ? 0.0 : 1.0;
        double refZ = 0.0;
        double sx = axisY * refZ - axisZ * refY;
        double sy = axisZ * refX - axisX * refZ;
        double sz = axisX * refY - axisY * refX;
        double sideLength = Math.hypot(Math.hypot(sx, sy), sz);
        sideX = sx / sideLength;
        sideY = sy / sideLength;
        sideZ = sz / sideLength;
        upX = sideY * axisZ - sideZ * axisY;
        upY = sideZ * axisX - sideX * axisZ;
        upZ = sideX * axisY - sideY * axisX;
    }

    public AirTunnelPlayback(double originX, double originY, double originZ,
                             double directionX, double directionY, double directionZ,
                             double range, double speed, double radius) {
        this(originX, originY, originZ, directionX, directionY, directionZ, range, speed, radius, AirTunnelSpec.DEFAULT);
    }

    private static double parameter(Definition definition, String key) {
        if (definition == null) throw new IllegalArgumentException("definition is required");
        Double value = definition.defaultParameters().get(key);
        if (value == null || !Double.isFinite(value) || ("range".equals(key) ? value < 0.0 : value <= 0.0)) {
            throw new IllegalArgumentException("Air tunnel requires a valid bound " + key + " parameter");
        }
        return value;
    }

    public AirTunnelProfile profile() { return profile; }
    public AirTunnelSpec spec() { return profile.spec(); }
    public double originX() { return originX; }
    public double originY() { return originY; }
    public double originZ() { return originZ; }
    public double axisX() { return axisX; }
    public double axisY() { return axisY; }
    public double axisZ() { return axisZ; }
    public double sideX() { return sideX; }
    public double sideY() { return sideY; }
    public double sideZ() { return sideZ; }
    public double upX() { return upX; }
    public double upY() { return upY; }
    public double upZ() { return upZ; }
    public double range() { return profile.range(); }
    public double speed() { return profile.speed(); }
    public double radius() { return profile.radius(); }
    public double launchTime() { return profile.launchTime(); }
    public double flightDuration() { return profile.flightDuration(); }
    public double flightEndTime() { return profile.flightEndTime(); }
    public double fadeStartTime() { return profile.fadeStartTime(); }
    public double wakeFadeEndTime() { return profile.wakeFadeEndTime(); }
    public double sheathEndTime() { return profile.sheathEndTime(); }
    public double endTime() { return profile.endTime(); }
    public boolean keepsAlive(double effectTime) { return range() > 0.0 && effectTime < endTime(); }
    public boolean activeAt(double effectTime) { return range() > 0.0 && effectTime >= launchTime() && effectTime <= endTime(); }
    public double distanceAtTime(double effectTime) { return Math.clamp((effectTime - launchTime()) * speed(), 0.0, range()); }

    /** Writes a point without allocating; side/up offsets are measured in world blocks. */
    public void pointAtDistance(double distance, double sideOffset, double upOffset, double[] out) {
        if (out == null || out.length < 3) throw new IllegalArgumentException("out must have length >= 3");
        double d = distance;
        out[0] = originX + axisX * d + sideX * sideOffset + upX * upOffset;
        out[1] = originY + axisY * d + sideY * sideOffset + upY * upOffset;
        out[2] = originZ + axisZ * d + sideZ * sideOffset + upZ * upOffset;
    }

    /** Samples the Core-aligned projectile center at a deterministic effect age. */
    public void nosePosition(double effectTime, double[] out) {
        pointAtDistance(distanceAtTime(effectTime), 0.0, 0.0, out);
    }

    public static boolean enabled(Definition definition) {
        if (definition == null) return false;
        for (Component component : definition.components().values()) {
            if (component.aerodynamics().enabled()
                    && AerodynamicStylePreset.get(component.aerodynamics().preset()) == AerodynamicStylePreset.AIR_TUNNEL) return true;
        }
        return false;
    }

    /** Validates the intentionally narrow shape of the analytic presentation adapter. */
    public static void validate(Definition definition) {
        if (definition == null || !enabled(definition)) {
            throw new IllegalArgumentException("Air tunnel requires an enabled air_tunnel aerodynamic preset");
        }
        ProjectileFlight.validate(definition);
        if (definition.components().size() != 1) {
            throw new IllegalArgumentException("Air tunnel requires exactly one projectile sphere component");
        }
        Component component = definition.components().values().iterator().next();
        if (!component.id().equalsIgnoreCase("head") && !"CORE".equalsIgnoreCase(component.role())
                && !"HEAD".equalsIgnoreCase(component.role())) {
            throw new IllegalArgumentException("Air tunnel sphere component must be the projectile head");
        }
        if (component.activationSeconds() != 0.0 || component.parentComponent() != null || !component.drivers().isEmpty()) {
            throw new IllegalArgumentException("Air tunnel head must start at time zero without a parent or drivers");
        }
        if (!zero(component.offsetProgram(), 0.0, 0.0, 0.0)
                || !zero(component.rotationProgram(), 0.0, 0.0, 0.0)
                || !unit(component.scaleProgram())) {
            throw new IllegalArgumentException("Air tunnel head must keep its authored local pose and unit scale");
        }
        Geometry geometry = definition.geometries().get(component.geometry());
        if (geometry == null || !(geometry.spec() instanceof SphereGeometry sphere) || !sphere.radiusProgram().isConstant()) {
            throw new IllegalArgumentException("Air tunnel requires one sphere with a fixed radius");
        }
        Path path = definition.paths().get(component.path());
        if (path == null || !"LINEAR".equals(path.kind()) || path.space() != Space.LOCAL
                || path.start() == null || path.end() == null) {
            throw new IllegalArgumentException("Air tunnel head requires a straight local LINEAR path");
        }
        double range = parameter(definition, "range");
        double speed = parameter(definition, "speed");
        Emission emission = component.emission();
        if (emission == null || emission.burstCount() != 1L
                || !close(emission.ratePerSecond(), 0.0)
                || emission.rateProgram() == null || !emission.rateProgram().isConstant()
                || !close(emission.rateProgram().constantValue(), 0.0)
                || emission.particleSimulation() != null
                || emission.lifetimeProgram() == null || emission.lifetimeProgram().hasTimeReference()
                || !close(emission.elementLifetimeSeconds(), range / speed)) {
            throw new IllegalArgumentException("Air tunnel head must be one non-simulated Core body with lifetime range/speed");
        }
        var parameterLayout = definition.parameterLayout();
        double[] parameterValues = parameterLayout.createValuesBuffer();
        for (var slot : parameterLayout.slots()) {
            Double boundValue = definition.defaultParameters().get(slot.name());
            if (boundValue != null) parameterValues[slot.index()] = boundValue;
        }
        double evaluatedLifetime = dev.archetype.vfx.core.ExpressionEvaluator.evaluate(
                emission.lifetimeProgram(), parameterValues, new double[Math.max(1, emission.lifetimeProgram().maxStack())]);
        if (!close(evaluatedLifetime, range / speed)) {
            throw new IllegalArgumentException("Air tunnel Core body lifetime must equal range/speed");
        }
        Model.Vec3 start = path.start(), end = path.end();
        if (!close(start.x(), 0.0) || !close(start.y(), 0.0) || !close(start.z(), 0.0)
                || !close(end.x(), 0.0) || !close(end.y(), 0.0) || !close(end.z(), range)) {
            throw new IllegalArgumentException("Air tunnel path must run from the local origin along local +Z by range");
        }
    }

    private static boolean zero(dev.archetype.vfx.core.VectorProgram program, double x, double y, double z) {
        return program.isConstant() && close(program.x().constantValue(), x)
                && close(program.y().constantValue(), y) && close(program.z().constantValue(), z);
    }

    private static boolean unit(dev.archetype.vfx.core.VectorProgram program) {
        return zero(program, 1.0, 1.0, 1.0);
    }

    private static boolean close(double a, double b) {
        return Double.isFinite(a) && Double.isFinite(b) && Math.abs(a - b) <= 1.0e-9;
    }
}
