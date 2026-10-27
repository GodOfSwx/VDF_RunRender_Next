package dev.archetype.vfx.core;

import java.util.Objects;

/**
 * Bytecode program container for evaluating 3D vector parameter expressions.
 */
public record VectorProgram(
        ScalarProgram x,
        ScalarProgram y,
        ScalarProgram z,
        boolean normalize
) {
    public VectorProgram {
        Objects.requireNonNull(x, "x");
        Objects.requireNonNull(y, "y");
        Objects.requireNonNull(z, "z");
    }

    public static VectorProgram constant(Model.Vec3 vec) {
        return new VectorProgram(
                ScalarProgram.constant(vec.x()),
                ScalarProgram.constant(vec.y()),
                ScalarProgram.constant(vec.z()),
                false
        );
    }

    public static VectorProgram of(ScalarProgram x, ScalarProgram y, ScalarProgram z) {
        return new VectorProgram(x, y, z, false);
    }

    public boolean isConstant() {
        return x.isConstant() && y.isConstant() && z.isConstant();
    }

    public Model.Vec3 constantValue() {
        if (!isConstant()) {
            throw new IllegalStateException("VectorProgram is not constant");
        }
        Model.Vec3 v = new Model.Vec3(x.constantValue(), y.constantValue(), z.constantValue());
        return normalize ? v.normalize() : v;
    }

    public int maxStack() {
        return Math.max(x.maxStack(), Math.max(y.maxStack(), z.maxStack()));
    }

    public boolean hasTimeReference() {
        return x.hasTimeReference() || y.hasTimeReference() || z.hasTimeReference();
    }

    public boolean hasExtendedMath() {
        return x.hasExtendedMath() || y.hasExtendedMath() || z.hasExtendedMath();
    }
}
