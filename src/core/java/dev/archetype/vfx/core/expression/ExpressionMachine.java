package dev.archetype.vfx.core.expression;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.ExpressionEvaluator;
import dev.archetype.vfx.core.ProceduralMath;
import dev.archetype.vfx.core.ScalarProgram;
import dev.archetype.vfx.core.VectorProgram;

/** Scalar bytecode VM and vector composition. Callers retain ownership of programs and scratch buffers. */
public final class ExpressionMachine {
    private ExpressionMachine() {}

    /** Receives the program arrays from its owning package without exposing them on ScalarProgram's public API. */
    public static double evaluate(byte[] opcodes, int[] operands, double[] constants,
            double[] parameterValues, double[] timeContext, double[] stack) {
        int sp = 0;

        for (int i = 0; i < opcodes.length;) {
            int pc = i++;
            switch (opcodes[pc]) {
                case ScalarProgram.OP_PROCEDURAL -> {
                    var f=ProceduralMath.function(operands[pc]);
                    double c=f.arity==3?stack[--sp]:0,b=stack[--sp],a=stack[--sp];
                    stack[sp++]=ProceduralMath.evaluate(f,a,b,c);
                }
                case ScalarProgram.OP_CONST -> stack[sp++] = constants[operands[pc]];
                case ScalarProgram.OP_PARAM -> stack[sp++] = parameterValues[operands[pc]];
                case ScalarProgram.OP_TIME -> {
                    if (timeContext == null) {
                        throw new CoreException("CORE_EXPR_NO_TIME_CONTEXT", "time", "Expression references time variable but evaluated outside of temporal context");
                    }
                    stack[sp++] = timeContext[operands[pc]];
                }
                case ScalarProgram.OP_LT, ScalarProgram.OP_LE, ScalarProgram.OP_GT, ScalarProgram.OP_GE, ScalarProgram.OP_EQ -> {
                    double b = stack[--sp], a = stack[--sp];
                    boolean result = switch (opcodes[pc]) {
                        case ScalarProgram.OP_LT -> a < b; case ScalarProgram.OP_LE -> a <= b;
                        case ScalarProgram.OP_GT -> a > b; case ScalarProgram.OP_GE -> a >= b;
                        default -> a == b;
                    };
                    stack[sp++] = result ? 1.0 : 0.0;
                }
                case ScalarProgram.OP_JUMP_IF_FALSE -> {
                    double condition = stack[--sp];
                    if (!Double.isFinite(condition)) {
                        throw new CoreException("CORE_EXPR_NON_FINITE", "select", "Select condition is non-finite: " + condition);
                    }
                    if (condition == 0.0) i = operands[pc];
                }
                case ScalarProgram.OP_JUMP -> i = operands[pc];
                case ScalarProgram.OP_ADD -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = a + b;
                }
                case ScalarProgram.OP_SUB -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = a - b;
                }
                case ScalarProgram.OP_MUL -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = a * b;
                }
                case ScalarProgram.OP_DIV -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    if (Math.abs(b) < 1e-12) {
                        throw new CoreException("CORE_EXPR_DIV_ZERO", "division", "Division by zero or near-zero divisor: " + b);
                    }
                    stack[sp++] = a / b;
                }
                case ScalarProgram.OP_NEG -> stack[sp - 1] = -stack[sp - 1];
                case ScalarProgram.OP_ABS -> stack[sp - 1] = Math.abs(stack[sp - 1]);
                case ScalarProgram.OP_MIN -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = Math.min(a, b);
                }
                case ScalarProgram.OP_MAX -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = Math.max(a, b);
                }
                case ScalarProgram.OP_CLAMP -> {
                    double max = stack[--sp];
                    double min = stack[--sp];
                    double val = stack[--sp];
                    if (min > max) {
                        throw new CoreException("CORE_EXPR_CLAMP_RANGE", "clamp", "Clamp min cannot exceed max: " + min + " > " + max);
                    }
                    stack[sp++] = Math.clamp(val, min, max);
                }
                case ScalarProgram.OP_REMAP -> {
                    double outMax = stack[--sp];
                    double outMin = stack[--sp];
                    double inMax = stack[--sp];
                    double inMin = stack[--sp];
                    double val = stack[--sp];
                    double range = inMax - inMin;
                    if (Math.abs(range) < 1e-12) {
                        throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                    }
                    double u = Math.clamp((val - inMin) / range, 0.0, 1.0);
                    stack[sp++] = outMin + u * (outMax - outMin);
                }
                case ScalarProgram.OP_REMAP_UNCLAMPED -> {
                    double outMax = stack[--sp];
                    double outMin = stack[--sp];
                    double inMax = stack[--sp];
                    double inMin = stack[--sp];
                    double val = stack[--sp];
                    double range = inMax - inMin;
                    if (Math.abs(range) < 1e-12) {
                        throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                    }
                    double u = (val - inMin) / range;
                    stack[sp++] = outMin + u * (outMax - outMin);
                }
                case ScalarProgram.OP_LERP -> {
                    double t = stack[--sp];
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = a + (b - a) * t;
                }
                case ScalarProgram.OP_SMOOTHSTEP -> {
                    double val = stack[--sp];
                    double edge1 = stack[--sp];
                    double edge0 = stack[--sp];
                    double range = edge1 - edge0;
                    if (Math.abs(range) < 1e-12) {
                        throw new CoreException("CORE_EXPR_ZERO_RANGE", "smoothstep", "Smoothstep edge range is zero");
                    }
                    double u = Math.clamp((val - edge0) / range, 0.0, 1.0);
                    stack[sp++] = u * u * (3.0 - 2.0 * u);
                }
                case ScalarProgram.OP_SIN -> stack[sp - 1] = Math.sin(stack[sp - 1]);
                case ScalarProgram.OP_COS -> stack[sp - 1] = Math.cos(stack[sp - 1]);
                case ScalarProgram.OP_SQRT -> {
                    double val = stack[sp - 1];
                    if (val < 0.0) {
                        throw new CoreException("CORE_EXPR_SQRT_NEGATIVE", "sqrt", "Cannot take square root of negative number: " + val);
                    }
                    stack[sp - 1] = Math.sqrt(val);
                }
                case ScalarProgram.OP_POW -> {
                    double exp = stack[--sp];
                    double base = stack[--sp];
                    double res = StrictMath.pow(base, exp);
                    if (!Double.isFinite(res)) {
                        throw new CoreException("CORE_EXPR_NON_FINITE", "pow", "Power result is non-finite: base=" + base + ", exponent=" + exp);
                    }
                    stack[sp++] = res;
                }
                case ScalarProgram.OP_MOD -> {
                    double b = stack[--sp];
                    double a = stack[--sp];
                    stack[sp++] = floorMod(a, b);
                }
                default -> throw new CoreException("CORE_EXPR_OPCODE", "evaluator", "Unknown opcode: " + opcodes[pc]);
            }
        }
        double result = stack[--sp];
        if (!Double.isFinite(result)) {
            throw new CoreException("CORE_EXPR_NON_FINITE", "result", "Expression result is non-finite: " + result);
        }
        return result;
    }

    public static void evaluateVector(VectorProgram program, double[] parameterValues, double[] timeContext, double[] stack, double[] out, int offset) {
        double vx = ExpressionEvaluator.evaluate(program.x(), parameterValues, timeContext, stack);
        double vy = ExpressionEvaluator.evaluate(program.y(), parameterValues, timeContext, stack);
        double vz = ExpressionEvaluator.evaluate(program.z(), parameterValues, timeContext, stack);
        if (program.normalize()) {
            double len = Math.hypot(Math.hypot(vx, vy), vz);
            if (len > 1e-12) {
                vx /= len;
                vy /= len;
                vz /= len;
            } else {
                vx = 0.0;
                vy = 0.0;
                vz = 0.0;
            }
        }
        out[offset] = vx;
        out[offset + 1] = vy;
        out[offset + 2] = vz;
    }

    public static double floorMod(double a, double b) {
        if (Math.abs(b) < 1e-12) {
            throw new CoreException("CORE_EXPR_DIV_ZERO", "mod", "Modulo by zero or near-zero divisor: " + b);
        }
        double r = a % b;
        if (r != 0.0 && ((r < 0) != (b < 0))) {
            r += b;
        }
        return r == 0.0 ? 0.0 : r;
    }
}
