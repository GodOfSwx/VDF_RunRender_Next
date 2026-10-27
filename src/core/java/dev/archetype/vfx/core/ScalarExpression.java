package dev.archetype.vfx.core;

/**
 * Typed AST for scalar parameter expressions.
 */
public sealed interface ScalarExpression permits
        ScalarExpression.Constant,
        ScalarExpression.Parameter,
        ScalarExpression.Add,
        ScalarExpression.Subtract,
        ScalarExpression.Multiply,
        ScalarExpression.Divide,
        ScalarExpression.Negate,
        ScalarExpression.Abs,
        ScalarExpression.Min,
        ScalarExpression.Max,
        ScalarExpression.Clamp,
        ScalarExpression.Remap,
        ScalarExpression.Lerp,
        ScalarExpression.Smoothstep,
        ScalarExpression.Sin,
        ScalarExpression.Cos,
        ScalarExpression.Sqrt,
        ScalarExpression.Pow,
        ScalarExpression.Mod,
        ScalarExpression.Time,
        ScalarExpression.Compare,
        ScalarExpression.Select,
        ScalarExpression.Procedural {

    record Procedural(ProceduralMath.Function function, java.util.List<ScalarExpression> arguments) implements ScalarExpression {
        public Procedural { arguments=java.util.List.copyOf(arguments); if(arguments.size()!=function.arity)throw new IllegalArgumentException("Function arity"); }
    }

    record Constant(double value) implements ScalarExpression {
        public Constant {
            if (!Double.isFinite(value)) {
                throw new CoreException("CORE_EXPR_NON_FINITE", "constant", "Constant expression must be finite: " + value);
            }
        }
    }

    record Parameter(String name, int slotIndex) implements ScalarExpression {
        public Parameter {
            java.util.Objects.requireNonNull(name, "name");
            if (slotIndex < 0) {
                throw new CoreException("CORE_PARAM_INDEX", name, "Parameter slot index cannot be negative");
            }
        }
    }

    record Add(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Subtract(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Multiply(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Divide(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Negate(ScalarExpression operand) implements ScalarExpression {}
    record Abs(ScalarExpression operand) implements ScalarExpression {}
    record Min(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Max(ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Clamp(ScalarExpression value, ScalarExpression min, ScalarExpression max) implements ScalarExpression {}
    record Remap(ScalarExpression value, ScalarExpression inMin, ScalarExpression inMax,
                 ScalarExpression outMin, ScalarExpression outMax, boolean clamp) implements ScalarExpression {}
    record Lerp(ScalarExpression a, ScalarExpression b, ScalarExpression t) implements ScalarExpression {}
    record Smoothstep(ScalarExpression edge0, ScalarExpression edge1, ScalarExpression value) implements ScalarExpression {}
    record Sin(ScalarExpression operand) implements ScalarExpression {
        public Sin { java.util.Objects.requireNonNull(operand, "operand"); }
    }
    record Cos(ScalarExpression operand) implements ScalarExpression {
        public Cos { java.util.Objects.requireNonNull(operand, "operand"); }
    }
    record Sqrt(ScalarExpression operand) implements ScalarExpression {
        public Sqrt { java.util.Objects.requireNonNull(operand, "operand"); }
    }
    record Pow(ScalarExpression base, ScalarExpression exponent) implements ScalarExpression {
        public Pow {
            java.util.Objects.requireNonNull(base, "base");
            java.util.Objects.requireNonNull(exponent, "exponent");
        }
    }
    record Mod(ScalarExpression left, ScalarExpression right) implements ScalarExpression {
        public Mod {
            java.util.Objects.requireNonNull(left, "left");
            java.util.Objects.requireNonNull(right, "right");
        }
    }
    record Time(Model.Clock clock) implements ScalarExpression {
        public Time {
            java.util.Objects.requireNonNull(clock, "clock");
        }
    }
    enum Comparison { LT, LE, GT, GE, EQ }
    record Compare(Comparison comparison, ScalarExpression left, ScalarExpression right) implements ScalarExpression {}
    record Select(ScalarExpression condition, ScalarExpression whenTrue, ScalarExpression whenFalse) implements ScalarExpression {}
}
