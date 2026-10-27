package dev.archetype.vfx.core;

import java.util.Objects;

/**
 * Typed AST for 3D vector parameter expressions.
 */
public sealed interface VectorExpression permits
        VectorExpression.Constant,
        VectorExpression.FromScalars,
        VectorExpression.Add,
        VectorExpression.Subtract,
        VectorExpression.Scale,
        VectorExpression.Multiply,
        VectorExpression.Normalize,
        VectorExpression.Lerp {

    record Constant(Model.Vec3 value) implements VectorExpression {
        public Constant {
            Objects.requireNonNull(value, "value");
        }
    }

    record FromScalars(ScalarExpression x, ScalarExpression y, ScalarExpression z) implements VectorExpression {
        public FromScalars {
            Objects.requireNonNull(x, "x");
            Objects.requireNonNull(y, "y");
            Objects.requireNonNull(z, "z");
        }
    }

    record Add(VectorExpression left, VectorExpression right) implements VectorExpression {
        public Add {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Subtract(VectorExpression left, VectorExpression right) implements VectorExpression {
        public Subtract {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Scale(VectorExpression vector, ScalarExpression scalar) implements VectorExpression {
        public Scale {
            Objects.requireNonNull(vector, "vector");
            Objects.requireNonNull(scalar, "scalar");
        }
    }

    record Multiply(VectorExpression left, VectorExpression right) implements VectorExpression {
        public Multiply {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Normalize(VectorExpression vector) implements VectorExpression {
        public Normalize {
            Objects.requireNonNull(vector, "vector");
        }
    }

    record Lerp(VectorExpression a, VectorExpression b, ScalarExpression t) implements VectorExpression {
        public Lerp {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(t, "t");
        }
    }
}
