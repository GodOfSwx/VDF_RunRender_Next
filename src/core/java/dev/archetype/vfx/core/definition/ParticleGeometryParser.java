package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonObject;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfCurveDecoder.*;

/** Geometry-specific validation separated from the document/composition loader. */
public final class ParticleGeometryParser {
    private ParticleGeometryParser() { }
    public static Model.GpuParticleGeometry gpu(JsonObject g) {
        exact(g, "geometries", "id", "kind", "capacity", "spawn_shape", "facing", "lifetime_min", "lifetime_max",
                "initial_velocity", "velocity_variance", "acceleration", "drag", "curl_scale", "curl_strength", "curl_speed",
                "size_over_life", "opacity_over_life", "color_over_life", "seed", "particle_shape", "fluid","flow_field","boids","toroidal_vortex","surface_flow","colliders","force_fields");
        int capacity = g.has("capacity") ? (int) integer(g, "capacity", 1, 65536) : 1024;
        var spawnShape = g.has("spawn_shape")
                ? Model.ParticleSpawnShape.valueOf(token(g, "spawn_shape", "POINT", "SPHERE", "BOX", "RING", "CYLINDER", "CONE", "DISC"))
                : Model.ParticleSpawnShape.POINT;
        var facing = g.has("facing")
                ? Model.ParticleFacing.valueOf(token(g, "facing", "CAMERA", "VELOCITY", "WORLD_ALIGNED"))
                : Model.ParticleFacing.CAMERA;
        double lifetimeMin = g.has("lifetime_min") ? number(g, "lifetime_min", 0.001, 100.0) : 1.0;
        double lifetimeMax = g.has("lifetime_max") ? number(g, "lifetime_max", lifetimeMin, 100.0) : Math.max(lifetimeMin, 1.0);
        Model.Vec3 initialVelocity = g.has("initial_velocity") ? vec(g.get("initial_velocity")) : new Model.Vec3(0, 0, 0);
        Model.Vec3 velocityVariance = g.has("velocity_variance") ? vec(g.get("velocity_variance")) : new Model.Vec3(0, 0, 0);
        Model.Vec3 acceleration = g.has("acceleration") ? vec(g.get("acceleration")) : new Model.Vec3(0, 0, 0);
        double drag = g.has("drag") ? nonnegative(g, "drag") : 0.0;
        double curlScale = g.has("curl_scale") ? nonnegative(g, "curl_scale") : 1.0;
        double curlStrength = g.has("curl_strength") ? nonnegative(g, "curl_strength") : 0.0;
        double curlSpeed = g.has("curl_speed") ? nonnegative(g, "curl_speed") : 1.0;
        Model.ScalarCurve sizeOverLife = g.has("size_over_life") ? parseScalarCurve(g.get("size_over_life"), "geometries.size_over_life") : Model.ScalarCurve.constant(0.2);
        Model.ScalarCurve opacityOverLife = g.has("opacity_over_life") ? parseScalarCurve(g.get("opacity_over_life"), "geometries.opacity_over_life") : Model.ScalarCurve.constant(1.0);
        Model.ColorGradient colorOverLife = g.has("color_over_life") ? parseColorGradient(g.get("color_over_life"), "geometries.color_over_life") : Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0);
        long seed = g.has("seed") ? integer(g, "seed", 0L, 0xFFFFFFFFL) : 0L;
        Model.ParticleSilhouette particleShape = g.has("particle_shape")
                ? Model.ParticleSilhouette.valueOf(token(g, "particle_shape", "TEXTURE", "SOFT", "SMOKE", "FLAME"))
                : Model.ParticleSilhouette.TEXTURE;
        var colliders = new java.util.ArrayList<AnalyticalCollider>();
        if (g.has("colliders")) for (var entry : array(g, "colliders")) {
            colliders.add(AnalyticalCollider.parse(obj(entry), "geometries.colliders"));
        }
        return new Model.GpuParticleGeometry(capacity, spawnShape, facing, lifetimeMin, lifetimeMax,
                initialVelocity, velocityVariance, acceleration, drag, curlScale, curlStrength, curlSpeed,
                sizeOverLife, opacityOverLife, colorOverLife, seed, particleShape,
                g.has("fluid") ? SphFluidSpec.parse(g.get("fluid")) : null,
                g.has("flow_field")?SplineFlowSpec.parse(g.get("flow_field")):null,
                g.has("boids")?BoidsSpec.parse(g.get("boids")):null,
                g.has("toroidal_vortex")?ToroidalVortexSpec.parse(g.get("toroidal_vortex")):null,
                g.has("surface_flow")?SurfaceFlowSpec.parse(g.get("surface_flow")):null,
                colliders, ForceFieldDecoder.parse(g, "geometries.force_fields", ForceFieldDecoder.Policy.PARTICLE));
    }
    public static Model.RibbonGeometry ribbon(JsonObject g) {
        exact(g, "geometries", "id", "kind", "max_points", "point_spacing", "lifetime", "facing",
                "width_over_life", "color_over_life", "smooth","rod");
        int maxPoints = g.has("max_points") ? (int) integer(g, "max_points", 2, 8192) : 64;
        double pointSpacing = g.has("point_spacing") ? number(g, "point_spacing", 0.001, 100.0) : 0.1;
        double lifetime = g.has("lifetime") ? number(g, "lifetime", 0.001, 100.0) : 1.0;
        var facing = g.has("facing")
                ? Model.RibbonFacing.valueOf(token(g, "facing", "CAMERA", "SURFACE_NORMAL", "FIXED_AXIS"))
                : g.has("rod")?Model.RibbonFacing.SURFACE_NORMAL:Model.RibbonFacing.CAMERA;
        Model.ScalarCurve widthOverLife = g.has("width_over_life") ? parseScalarCurve(g.get("width_over_life"), "geometries.width_over_life") : Model.ScalarCurve.constant(0.3);
        Model.ColorGradient colorOverLife = g.has("color_over_life") ? parseColorGradient(g.get("color_over_life"), "geometries.color_over_life") : Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0);
        boolean smooth = g.has("smooth") && g.get("smooth").getAsBoolean();
        return new Model.RibbonGeometry(maxPoints, pointSpacing, lifetime, facing, widthOverLife, colorOverLife, smooth,g.has("rod")?RodSpec.parse(g.get("rod")):null);
    }
    public static Model.ClothGeometry cloth(JsonObject g) {
        exact(g, "geometries", "id", "kind", "cloth");
        require(g.has("cloth"), "CORE_CLOTH", "cloth", "Cloth specification required");
        return new Model.ClothGeometry(ClothSpec.parse(g.get("cloth")));
    }
    public static Model.RodGeometry rod(JsonObject g) {
        exact(g, "geometries", "id", "kind", "rod");
        require(g.has("rod"), "CORE_ROD", "rod", "Rod specification required");
        return new Model.RodGeometry(RodSpec.parse(g.get("rod")));
    }
}
