package dev.archetype.vfx.core;

import java.util.Objects;

/**
 * An immutable slot specification for a compiled parameter.
 */
public record ParameterSlot(
    String name,
    int index,
    double defaultValue,
    double min,
    double max,
    ParameterMutability mutability
) {
    public ParameterSlot {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(mutability, "mutability");
        if (name.isBlank()) {
            throw new CoreException("CORE_PARAM_SPEC", "name", "Parameter name cannot be blank");
        }
        if (index < 0) {
            throw new CoreException("CORE_PARAM_SPEC", name, "Parameter slot index must be non-negative");
        }
        if (!Double.isFinite(defaultValue) || !Double.isFinite(min) || !Double.isFinite(max)) {
            throw new CoreException("CORE_PARAM_SPEC", name, "Parameter slot values must be finite");
        }
        if (min > max) {
            throw new CoreException("CORE_PARAM_SPEC", name, "min cannot be greater than max");
        }
        defaultValue = Math.clamp(defaultValue, min, max);
    }

    public double clamp(double value) {
        if (Double.isNaN(value)) return defaultValue;
        return Math.clamp(value, min, max);
    }
}
