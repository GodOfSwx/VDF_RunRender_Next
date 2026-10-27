package dev.archetype.vfx.core.expression;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.ScalarProgram;

/** Opcode-major SoA block execution using caller-owned, validated scratch buffers. */
public final class ExpressionBatches {
    public static final int BLOCK_SIZE = 64;

    private static final int BATCH_SUPPORTED_MASK =
            (1 << ScalarProgram.OP_CONST) |
            (1 << ScalarProgram.OP_PARAM) |
            (1 << ScalarProgram.OP_TIME) |
            (1 << ScalarProgram.OP_ADD) |
            (1 << ScalarProgram.OP_SUB) |
            (1 << ScalarProgram.OP_MUL) |
            (1 << ScalarProgram.OP_DIV) |
            (1 << ScalarProgram.OP_NEG) |
            (1 << ScalarProgram.OP_ABS) |
            (1 << ScalarProgram.OP_MIN) |
            (1 << ScalarProgram.OP_MAX) |
            (1 << ScalarProgram.OP_CLAMP) |
            (1 << ScalarProgram.OP_REMAP) |
            (1 << ScalarProgram.OP_REMAP_UNCLAMPED) |
            (1 << ScalarProgram.OP_LERP) |
            (1 << ScalarProgram.OP_SIN) |
            (1 << ScalarProgram.OP_COS) |
            (1 << ScalarProgram.OP_SQRT) |
            (1 << ScalarProgram.OP_LT) |
            (1 << ScalarProgram.OP_LE) |
            (1 << ScalarProgram.OP_GT) |
            (1 << ScalarProgram.OP_GE) |
            (1 << ScalarProgram.OP_EQ) |
            (1 << ScalarProgram.OP_JUMP) |
            (1 << ScalarProgram.OP_JUMP_IF_FALSE);

    private ExpressionBatches() {}

    public static boolean isBatchCompatible(byte[] ops) {
        if (ops == null) return false;
        for (byte op : ops) {
            if (op <= 0 || op >= 32 || ((BATCH_SUPPORTED_MASK & (1 << op)) == 0)) {
                return false;
            }
        }
        return true;
    }

    public static void evaluateBatch(byte[] ops, int[] operands, double[] constants,
            double[] parameters, double[][] clocks, double[] outputs, int offset, int count,
            double[] blocks, double[] scalar, double[] time) {
        evaluateBatch(ops, operands, constants, parameters, clocks, outputs, offset, count, blocks, scalar, time, isBatchCompatible(ops));
    }

    public static void evaluateBatch(byte[] ops, int[] operands, double[] constants,
            double[] parameters, double[][] clocks, double[] outputs, int offset, int count,
            double[] blocks, double[] scalar, double[] time, boolean isBatchCompatible) {
        if (!isBatchCompatible) {
            for (int i = offset; i < offset + count; i++) {
                if (clocks != null) {
                    for (int c = 0; c < clocks.length; c++) time[c] = clocks[c][i];
                }
                outputs[i] = ExpressionMachine.evaluate(ops, operands, constants, parameters, clocks == null ? null : time, scalar);
            }
            return;
        }

        double[] stack = blocks;
        for (int start = offset; start < offset + count; start += BLOCK_SIZE) {
            int lanes = Math.min(BLOCK_SIZE, offset + count - start);
            int sp = 0;
            boolean diverged = false;

            if (lanes == BLOCK_SIZE) {
                for (int pc = 0; pc < ops.length; pc++) {
                    int a = (sp - 2) * BLOCK_SIZE, b = (sp - 1) * BLOCK_SIZE, d = sp * BLOCK_SIZE;
                    switch (ops[pc]) {
                        case ScalarProgram.OP_CONST -> {
                            double v = constants[operands[pc]];
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[d + i] = v;
                            sp++;
                        }
                        case ScalarProgram.OP_PARAM -> {
                            double v = parameters[operands[pc]];
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[d + i] = v;
                            sp++;
                        }
                        case ScalarProgram.OP_TIME -> {
                            if (clocks == null) throw new CoreException("CORE_EXPR_NO_TIME_CONTEXT", "time", "Batch clocks required");
                            System.arraycopy(clocks[operands[pc]], start, stack, d, BLOCK_SIZE);
                            sp++;
                        }
                        case ScalarProgram.OP_ADD -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[a + i] += stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_SUB -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[a + i] -= stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_MUL -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[a + i] *= stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_DIV -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double divisor = stack[b + i];
                                if (Math.abs(divisor) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_DIV_ZERO", "division", "Division by zero or near-zero divisor: " + divisor);
                                }
                                stack[a + i] /= divisor;
                            }
                            sp--;
                        }
                        case ScalarProgram.OP_NEG -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[b + i] = -stack[b + i];
                        }
                        case ScalarProgram.OP_ABS -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[b + i] = Math.abs(stack[b + i]);
                        }
                        case ScalarProgram.OP_MIN -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[a + i] = Math.min(stack[a + i], stack[b + i]);
                            sp--;
                        }
                        case ScalarProgram.OP_MAX -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[a + i] = Math.max(stack[a + i], stack[b + i]);
                            sp--;
                        }
                        case ScalarProgram.OP_CLAMP -> {
                            int vBase = (sp - 3) * BLOCK_SIZE;
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double min = stack[a + i];
                                double max = stack[b + i];
                                if (min > max) {
                                    throw new CoreException("CORE_EXPR_CLAMP_RANGE", "clamp", "Clamp min cannot exceed max: " + min + " > " + max);
                                }
                                stack[vBase + i] = Math.clamp(stack[vBase + i], min, max);
                            }
                            sp -= 2;
                        }
                        case ScalarProgram.OP_LERP -> {
                            int aBase = (sp - 3) * BLOCK_SIZE;
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double aVal = stack[aBase + i];
                                double bVal = stack[a + i];
                                double tVal = stack[b + i];
                                stack[aBase + i] = aVal + (bVal - aVal) * tVal;
                            }
                            sp -= 2;
                        }
                        case ScalarProgram.OP_REMAP -> {
                            int vBase = (sp - 5) * BLOCK_SIZE;
                            int inMinBase = (sp - 4) * BLOCK_SIZE;
                            int inMaxBase = (sp - 3) * BLOCK_SIZE;
                            int outMinBase = a;
                            int outMaxBase = b;
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double inMin = stack[inMinBase + i];
                                double inMax = stack[inMaxBase + i];
                                double range = inMax - inMin;
                                if (Math.abs(range) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                                }
                                double u = Math.clamp((stack[vBase + i] - inMin) / range, 0.0, 1.0);
                                double outMin = stack[outMinBase + i];
                                double outMax = stack[outMaxBase + i];
                                stack[vBase + i] = outMin + u * (outMax - outMin);
                            }
                            sp -= 4;
                        }
                        case ScalarProgram.OP_REMAP_UNCLAMPED -> {
                            int vBase = (sp - 5) * BLOCK_SIZE;
                            int inMinBase = (sp - 4) * BLOCK_SIZE;
                            int inMaxBase = (sp - 3) * BLOCK_SIZE;
                            int outMinBase = a;
                            int outMaxBase = b;
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double inMin = stack[inMinBase + i];
                                double inMax = stack[inMaxBase + i];
                                double range = inMax - inMin;
                                if (Math.abs(range) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                                }
                                double u = (stack[vBase + i] - inMin) / range;
                                double outMin = stack[outMinBase + i];
                                double outMax = stack[outMaxBase + i];
                                stack[vBase + i] = outMin + u * (outMax - outMin);
                            }
                            sp -= 4;
                        }
                        case ScalarProgram.OP_SIN -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[b + i] = Math.sin(stack[b + i]);
                        }
                        case ScalarProgram.OP_COS -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) stack[b + i] = Math.cos(stack[b + i]);
                        }
                        case ScalarProgram.OP_SQRT -> {
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double val = stack[b + i];
                                if (val < 0.0) {
                                    throw new CoreException("CORE_EXPR_SQRT_NEGATIVE", "sqrt", "Cannot take square root of negative number: " + val);
                                }
                                stack[b + i] = Math.sqrt(val);
                            }
                        }
                        case ScalarProgram.OP_LT, ScalarProgram.OP_LE, ScalarProgram.OP_GT, ScalarProgram.OP_GE, ScalarProgram.OP_EQ -> {
                            byte op = ops[pc];
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double aVal = stack[a + i];
                                double bVal = stack[b + i];
                                boolean res = switch (op) {
                                    case ScalarProgram.OP_LT -> aVal < bVal;
                                    case ScalarProgram.OP_LE -> aVal <= bVal;
                                    case ScalarProgram.OP_GT -> aVal > bVal;
                                    case ScalarProgram.OP_GE -> aVal >= bVal;
                                    default -> aVal == bVal;
                                };
                                stack[a + i] = res ? 1.0 : 0.0;
                            }
                            sp--;
                        }
                        case ScalarProgram.OP_JUMP_IF_FALSE -> {
                            boolean allFalse = true;
                            boolean allTrue = true;
                            for (int i = 0; i < BLOCK_SIZE; i++) {
                                double cond = stack[b + i];
                                if (!Double.isFinite(cond)) {
                                    throw new CoreException("CORE_EXPR_NON_FINITE", "select", "Select condition is non-finite: " + cond);
                                }
                                if (cond == 0.0) allTrue = false;
                                else allFalse = false;
                            }
                            sp--;
                            if (allFalse) {
                                pc = operands[pc] - 1;
                            } else if (!allTrue) {
                                for (int i = start; i < start + BLOCK_SIZE; i++) {
                                    if (clocks != null) {
                                        for (int c = 0; c < clocks.length; c++) time[c] = clocks[c][i];
                                    }
                                    outputs[i] = ExpressionMachine.evaluate(ops, operands, constants, parameters, clocks == null ? null : time, scalar);
                                }
                                diverged = true;
                                break;
                            }
                        }
                        case ScalarProgram.OP_JUMP -> pc = operands[pc] - 1;
                        default -> throw new AssertionError("Unsupported batch opcode: " + ops[pc]);
                    }
                    if (diverged) break;
                }
                if (!diverged) {
                    int outBase = (sp - 1) * BLOCK_SIZE;
                    for (int i = 0; i < BLOCK_SIZE; i++) {
                        double v = stack[outBase + i];
                        if (!Double.isFinite(v)) throw new CoreException("CORE_EXPR_NON_FINITE", "result", "Non-finite batch result");
                        outputs[start + i] = v;
                    }
                }
            } else {
                for (int pc = 0; pc < ops.length; pc++) {
                    int a = (sp - 2) * BLOCK_SIZE, b = (sp - 1) * BLOCK_SIZE, d = sp * BLOCK_SIZE;
                    switch (ops[pc]) {
                        case ScalarProgram.OP_CONST -> {
                            double v = constants[operands[pc]];
                            for (int i = 0; i < lanes; i++) stack[d + i] = v;
                            sp++;
                        }
                        case ScalarProgram.OP_PARAM -> {
                            double v = parameters[operands[pc]];
                            for (int i = 0; i < lanes; i++) stack[d + i] = v;
                            sp++;
                        }
                        case ScalarProgram.OP_TIME -> {
                            if (clocks == null) throw new CoreException("CORE_EXPR_NO_TIME_CONTEXT", "time", "Batch clocks required");
                            System.arraycopy(clocks[operands[pc]], start, stack, d, lanes);
                            sp++;
                        }
                        case ScalarProgram.OP_ADD -> {
                            for (int i = 0; i < lanes; i++) stack[a + i] += stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_SUB -> {
                            for (int i = 0; i < lanes; i++) stack[a + i] -= stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_MUL -> {
                            for (int i = 0; i < lanes; i++) stack[a + i] *= stack[b + i];
                            sp--;
                        }
                        case ScalarProgram.OP_DIV -> {
                            for (int i = 0; i < lanes; i++) {
                                double divisor = stack[b + i];
                                if (Math.abs(divisor) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_DIV_ZERO", "division", "Division by zero or near-zero divisor: " + divisor);
                                }
                                stack[a + i] /= divisor;
                            }
                            sp--;
                        }
                        case ScalarProgram.OP_NEG -> {
                            for (int i = 0; i < lanes; i++) stack[b + i] = -stack[b + i];
                        }
                        case ScalarProgram.OP_ABS -> {
                            for (int i = 0; i < lanes; i++) stack[b + i] = Math.abs(stack[b + i]);
                        }
                        case ScalarProgram.OP_MIN -> {
                            for (int i = 0; i < lanes; i++) stack[a + i] = Math.min(stack[a + i], stack[b + i]);
                            sp--;
                        }
                        case ScalarProgram.OP_MAX -> {
                            for (int i = 0; i < lanes; i++) stack[a + i] = Math.max(stack[a + i], stack[b + i]);
                            sp--;
                        }
                        case ScalarProgram.OP_CLAMP -> {
                            int vBase = (sp - 3) * BLOCK_SIZE;
                            for (int i = 0; i < lanes; i++) {
                                double min = stack[a + i];
                                double max = stack[b + i];
                                if (min > max) {
                                    throw new CoreException("CORE_EXPR_CLAMP_RANGE", "clamp", "Clamp min cannot exceed max: " + min + " > " + max);
                                }
                                stack[vBase + i] = Math.clamp(stack[vBase + i], min, max);
                            }
                            sp -= 2;
                        }
                        case ScalarProgram.OP_LERP -> {
                            int aBase = (sp - 3) * BLOCK_SIZE;
                            for (int i = 0; i < lanes; i++) {
                                double aVal = stack[aBase + i];
                                double bVal = stack[a + i];
                                double tVal = stack[b + i];
                                stack[aBase + i] = aVal + (bVal - aVal) * tVal;
                            }
                            sp -= 2;
                        }
                        case ScalarProgram.OP_REMAP -> {
                            int vBase = (sp - 5) * BLOCK_SIZE;
                            int inMinBase = (sp - 4) * BLOCK_SIZE;
                            int inMaxBase = (sp - 3) * BLOCK_SIZE;
                            int outMinBase = a;
                            int outMaxBase = b;
                            for (int i = 0; i < lanes; i++) {
                                double inMin = stack[inMinBase + i];
                                double inMax = stack[inMaxBase + i];
                                double range = inMax - inMin;
                                if (Math.abs(range) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                                }
                                double u = Math.clamp((stack[vBase + i] - inMin) / range, 0.0, 1.0);
                                double outMin = stack[outMinBase + i];
                                double outMax = stack[outMaxBase + i];
                                stack[vBase + i] = outMin + u * (outMax - outMin);
                            }
                            sp -= 4;
                        }
                        case ScalarProgram.OP_REMAP_UNCLAMPED -> {
                            int vBase = (sp - 5) * BLOCK_SIZE;
                            int inMinBase = (sp - 4) * BLOCK_SIZE;
                            int inMaxBase = (sp - 3) * BLOCK_SIZE;
                            int outMinBase = a;
                            int outMaxBase = b;
                            for (int i = 0; i < lanes; i++) {
                                double inMin = stack[inMinBase + i];
                                double inMax = stack[inMaxBase + i];
                                double range = inMax - inMin;
                                if (Math.abs(range) < 1e-12) {
                                    throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                                }
                                double u = (stack[vBase + i] - inMin) / range;
                                double outMin = stack[outMinBase + i];
                                double outMax = stack[outMaxBase + i];
                                stack[vBase + i] = outMin + u * (outMax - outMin);
                            }
                            sp -= 4;
                        }
                        case ScalarProgram.OP_SIN -> {
                            for (int i = 0; i < lanes; i++) stack[b + i] = Math.sin(stack[b + i]);
                        }
                        case ScalarProgram.OP_COS -> {
                            for (int i = 0; i < lanes; i++) stack[b + i] = Math.cos(stack[b + i]);
                        }
                        case ScalarProgram.OP_SQRT -> {
                            for (int i = 0; i < lanes; i++) {
                                double val = stack[b + i];
                                if (val < 0.0) {
                                    throw new CoreException("CORE_EXPR_SQRT_NEGATIVE", "sqrt", "Cannot take square root of negative number: " + val);
                                }
                                stack[b + i] = Math.sqrt(val);
                            }
                        }
                        case ScalarProgram.OP_LT, ScalarProgram.OP_LE, ScalarProgram.OP_GT, ScalarProgram.OP_GE, ScalarProgram.OP_EQ -> {
                            byte op = ops[pc];
                            for (int i = 0; i < lanes; i++) {
                                double aVal = stack[a + i];
                                double bVal = stack[b + i];
                                boolean res = switch (op) {
                                    case ScalarProgram.OP_LT -> aVal < bVal;
                                    case ScalarProgram.OP_LE -> aVal <= bVal;
                                    case ScalarProgram.OP_GT -> aVal > bVal;
                                    case ScalarProgram.OP_GE -> aVal >= bVal;
                                    default -> aVal == bVal;
                                };
                                stack[a + i] = res ? 1.0 : 0.0;
                            }
                            sp--;
                        }
                        case ScalarProgram.OP_JUMP_IF_FALSE -> {
                            boolean allFalse = true;
                            boolean allTrue = true;
                            for (int i = 0; i < lanes; i++) {
                                double cond = stack[b + i];
                                if (!Double.isFinite(cond)) {
                                    throw new CoreException("CORE_EXPR_NON_FINITE", "select", "Select condition is non-finite: " + cond);
                                }
                                if (cond == 0.0) allTrue = false;
                                else allFalse = false;
                            }
                            sp--;
                            if (allFalse) {
                                pc = operands[pc] - 1;
                            } else if (!allTrue) {
                                for (int i = start; i < start + lanes; i++) {
                                    if (clocks != null) {
                                        for (int c = 0; c < clocks.length; c++) time[c] = clocks[c][i];
                                    }
                                    outputs[i] = ExpressionMachine.evaluate(ops, operands, constants, parameters, clocks == null ? null : time, scalar);
                                }
                                diverged = true;
                                break;
                            }
                        }
                        case ScalarProgram.OP_JUMP -> pc = operands[pc] - 1;
                        default -> throw new AssertionError("Unsupported batch opcode: " + ops[pc]);
                    }
                    if (diverged) break;
                }
                if (!diverged) {
                    int outBase = (sp - 1) * BLOCK_SIZE;
                    for (int i = 0; i < lanes; i++) {
                        double v = stack[outBase + i];
                        if (!Double.isFinite(v)) throw new CoreException("CORE_EXPR_NON_FINITE", "result", "Non-finite batch result");
                        outputs[start + i] = v;
                    }
                }
            }
        }
    }
}
