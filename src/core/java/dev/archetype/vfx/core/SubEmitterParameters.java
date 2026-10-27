package dev.archetype.vfx.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static dev.archetype.vfx.core.Model.*;

/** Parameter inheritance and event projections for an adapter-created child effect. */
public final class SubEmitterParameters {
    private SubEmitterParameters() {}

    public static Map<String, Double> resolve(CoreEffectInstance parent, Definition child,
                                              Map<String, Double> suppliedParentParameters,
                                              Vec3 eventVelocity, Vec3 eventNormal,
                                              double eventTime, double eventAge, double eventLifetime,
                                              Vec3 childForward, Vec3 fallbackForward) {
        if (child == null || child.parameterSpecs().isEmpty()) return Map.of();
        Objects.requireNonNull(parent, "parent");
        var specs = child.parameterSpecs();
        var result = new LinkedHashMap<String, Double>();
        for (var entry : specs.entrySet()) {
            String name = entry.getKey();
            ParameterSpec parentSpec = parent.definition().parameterSpecs().get(name);
            if (parentSpec != null) {
                result.put(name, entry.getValue().clamp(parent.parameter(name, parentSpec.defaultValue())));
            } else if (suppliedParentParameters != null) {
                Double value = suppliedParentParameters.get(name);
                if (value != null && Double.isFinite(value)) result.put(name, entry.getValue().clamp(value));
            }
        }
        Vec3 velocity = eventVelocity == null ? Vec3.ZERO : eventVelocity;
        Vec3 normal = eventNormal == null ? Vec3.ZERO : eventNormal;
        Vec3 forward = childForward != null && childForward.dot(childForward) > 1e-12
                ? normalize(childForward) : fallbackForward;
        if (forward == null || forward.dot(forward) <= 1e-12) forward = Vec3.FORWARD;
        Vec3 upReference = Math.abs(forward.y()) > 0.95 ? Vec3.FORWARD : Vec3.UP;
        Vec3 right = normalize(cross(upReference, forward));
        Vec3 up = normalize(cross(forward, right));
        put(result, specs, "event_velocity_right", velocity.dot(right));
        put(result, specs, "event_velocity_up", velocity.dot(up));
        put(result, specs, "event_velocity_forward", velocity.dot(forward));
        put(result, specs, "event_speed", Math.sqrt(velocity.dot(velocity)));
        put(result, specs, "event_normal_right", normal.dot(right));
        put(result, specs, "event_normal_up", normal.dot(up));
        put(result, specs, "event_normal_forward", normal.dot(forward));
        put(result, specs, "event_time", eventTime);
        put(result, specs, "event_age", eventAge);
        put(result, specs, "event_lifetime", eventLifetime);
        return Map.copyOf(result);
    }

    private static Vec3 cross(Vec3 a, Vec3 b) {
        return new Vec3(a.y() * b.z() - a.z() * b.y(), a.z() * b.x() - a.x() * b.z(), a.x() * b.y() - a.y() * b.x());
    }

    private static Vec3 normalize(Vec3 value) {
        double length = Math.sqrt(value.dot(value));
        return length < 1e-4 ? Vec3.ZERO : value.scale(1.0 / length);
    }

    private static void put(Map<String, Double> values, Map<String, ParameterSpec> specs, String name, double value) {
        ParameterSpec spec = specs.get(name);
        if (spec != null && Double.isFinite(value)) values.put(name, spec.clamp(value));
    }
}
