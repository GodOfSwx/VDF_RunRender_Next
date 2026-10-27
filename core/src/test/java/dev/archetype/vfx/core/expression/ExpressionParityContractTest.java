package dev.archetype.vfx.core.expression;

import dev.archetype.vfx.core.BatchExpressionEvaluator;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ProceduralMath;
import dev.archetype.vfx.core.ScalarProgram;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Contract coverage for the declared scalar bytecode and its batch-compatible subset. */
class ExpressionParityContractTest {
    private static final int OFFSET = 3;
    private static final int MAX_COUNT = 129;
    private static final int CLOCK_CAPACITY = OFFSET + MAX_COUNT + 2;
    private static final int[] LANE_COUNTS = {0, 1, 2, 3, 4, 63, 64, 65, 127, 128, 129};
    private static final double SENTINEL = -9876.5;
    private static final double[] PARAMETERS = {-0.75, 1.5, 2.5};

    private record OpcodeContract(byte opcode, String name, boolean batchCompatible) { }
    private record ProgramCase(String name, ScalarProgram program, Expected expected) { }
    @FunctionalInterface private interface Expected { double valueAt(int lane, double[][] clocks); }

    @Test
    void declaredOpcodeMaskCoversEveryOpcodeAndRejectsUnknownValues() {
        OpcodeContract[] contracts = {
                new OpcodeContract(ScalarProgram.OP_CONST, "CONST", true),
                new OpcodeContract(ScalarProgram.OP_PARAM, "PARAM", true),
                new OpcodeContract(ScalarProgram.OP_ADD, "ADD", true),
                new OpcodeContract(ScalarProgram.OP_SUB, "SUB", true),
                new OpcodeContract(ScalarProgram.OP_MUL, "MUL", true),
                new OpcodeContract(ScalarProgram.OP_DIV, "DIV", true),
                new OpcodeContract(ScalarProgram.OP_NEG, "NEG", true),
                new OpcodeContract(ScalarProgram.OP_ABS, "ABS", true),
                new OpcodeContract(ScalarProgram.OP_MIN, "MIN", true),
                new OpcodeContract(ScalarProgram.OP_MAX, "MAX", true),
                new OpcodeContract(ScalarProgram.OP_CLAMP, "CLAMP", true),
                new OpcodeContract(ScalarProgram.OP_REMAP, "REMAP", true),
                new OpcodeContract(ScalarProgram.OP_REMAP_UNCLAMPED, "REMAP_UNCLAMPED", true),
                new OpcodeContract(ScalarProgram.OP_LERP, "LERP", true),
                new OpcodeContract(ScalarProgram.OP_SMOOTHSTEP, "SMOOTHSTEP", false),
                new OpcodeContract(ScalarProgram.OP_SIN, "SIN", true),
                new OpcodeContract(ScalarProgram.OP_COS, "COS", true),
                new OpcodeContract(ScalarProgram.OP_POW, "POW", false),
                new OpcodeContract(ScalarProgram.OP_SQRT, "SQRT", true),
                new OpcodeContract(ScalarProgram.OP_MOD, "MOD", false),
                new OpcodeContract(ScalarProgram.OP_TIME, "TIME", true),
                new OpcodeContract(ScalarProgram.OP_LT, "LT", true),
                new OpcodeContract(ScalarProgram.OP_LE, "LE", true),
                new OpcodeContract(ScalarProgram.OP_GT, "GT", true),
                new OpcodeContract(ScalarProgram.OP_GE, "GE", true),
                new OpcodeContract(ScalarProgram.OP_EQ, "EQ", true),
                new OpcodeContract(ScalarProgram.OP_JUMP_IF_FALSE, "JUMP_IF_FALSE", true),
                new OpcodeContract(ScalarProgram.OP_JUMP, "JUMP", true),
                new OpcodeContract(ScalarProgram.OP_PROCEDURAL, "PROCEDURAL", false)
        };

        assertEquals(29, contracts.length, "The opcode contract table must stay complete");
        for (int i = 0; i < contracts.length; i++) {
            OpcodeContract contract = contracts[i];
            assertEquals(i + 1, contract.opcode(), "Unexpected opcode ordering for " + contract.name());
            assertEquals(contract.batchCompatible(), ExpressionBatches.isBatchCompatible(new byte[]{contract.opcode()}),
                    contract.name() + " batch support");
        }
        assertFalse(ExpressionBatches.isBatchCompatible(new byte[]{0}));
        assertFalse(ExpressionBatches.isBatchCompatible(new byte[]{30}));
        assertFalse(ExpressionBatches.isBatchCompatible(new byte[]{-1}));
        assertFalse(ExpressionBatches.isBatchCompatible(null));
    }

    @Test
    void eachSupportedOpcodeMatchesScalarAcrossLaneBoundariesAndOffset() {
        double[][] clocks = clocks();
        double[] time = new double[Model.Clock.values().length];
        for (ProgramCase testCase : supportedCases()) {
            assertTrue(testCase.program().isBatchCompatible(), testCase.name() + " should use batch execution");
            BatchExpressionEvaluator.Workspace workspace =
                    new BatchExpressionEvaluator.Workspace(Math.max(1, testCase.program().maxStack()));

            for (int count : LANE_COUNTS) {
                double[] outputs = new double[OFFSET + count + 2];
                java.util.Arrays.fill(outputs, SENTINEL);
                BatchExpressionEvaluator.evaluateBatch(testCase.program(), PARAMETERS, clocks, outputs,
                        OFFSET, count, workspace);

                for (int lane = 0; lane < count; lane++) {
                    int index = OFFSET + lane;
                    copyTimeContext(clocks, index, time);
                    double scalar = ExpressionMachine.evaluate(testCase.program().opcodes(), testCase.program().operands(),
                            testCase.program().constants(), PARAMETERS, time, new double[testCase.program().maxStack()]);
                    double expected = testCase.expected().valueAt(index, clocks);
                    assertEquals(Double.doubleToRawLongBits(scalar), Double.doubleToRawLongBits(outputs[index]),
                            testCase.name() + " scalar/batch raw bits at count=" + count + " lane=" + lane);
                    assertEquals(expected, outputs[index], 1e-12,
                            testCase.name() + " independent expectation at count=" + count + " lane=" + lane);
                }
                assertGuardsUnchanged(outputs, count, testCase.name() + " count=" + count);
            }
        }
    }

    @Test
    void conditionalUniformAndDivergentBlocksPreserveLazyBranchesAndClockIndexing() {
        ScalarProgram select = program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_JUMP_IF_FALSE, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_JUMP, ScalarProgram.OP_CONST},
                new int[]{0, 4, 0, 5, 1}, new double[]{100.0, 200.0}, 1);
        assertTrue(select.isBatchCompatible());

        for (int mode = 0; mode < 3; mode++) {
            double[][] clocks = clocks();
            for (int i = 0; i < CLOCK_CAPACITY; i++) {
                clocks[0][i] = switch (mode) {
                    case 0 -> 1.0;                 // every lane takes true branch
                    case 1 -> 0.0;                 // every lane takes false branch
                    default -> (i & 1) == 0 ? 0.0 : 1.0; // full block diverges; tail stays valid
                };
            }
            double[] outputs = new double[OFFSET + 65 + 2];
            java.util.Arrays.fill(outputs, SENTINEL);
            BatchExpressionEvaluator.evaluateBatch(select, PARAMETERS, clocks, outputs, OFFSET, 65,
                    new BatchExpressionEvaluator.Workspace(select.maxStack()));
            for (int lane = 0; lane < 65; lane++) {
                double expected = clocks[0][OFFSET + lane] == 0.0 ? 200.0 : 100.0;
                assertEquals(Double.doubleToRawLongBits(expected),
                        Double.doubleToRawLongBits(outputs[OFFSET + lane]), "mode=" + mode + " lane=" + lane);
            }
            assertGuardsUnchanged(outputs, 65, "conditional mode=" + mode);
        }

        ScalarProgram lastClock = program(new byte[]{ScalarProgram.OP_TIME},
                new int[]{Model.Clock.values().length - 1}, new double[0], 1);
        assertEquals(Model.Clock.values().length, clocks().length);
        assertBoundaryParity(lastClock, (lane, allClocks) -> allClocks[allClocks.length - 1][lane]);
    }

    @Test
    void nonBatchOpcodesUseScalarFallbackWithMatchingValuesAndIndependentMathOracles() {
        double[][] clocks = clocks();
        ProgramCase smoothstep = new ProgramCase("SMOOTHSTEP", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_TIME,
                        ScalarProgram.OP_SMOOTHSTEP}, new int[]{0, 1, 0, 0},
                new double[]{-1.0, 2.0}, 3), (lane, allClocks) -> {
                    double u = Math.clamp((allClocks[0][lane] + 1.0) / 3.0, 0.0, 1.0);
                    return u * u * (3.0 - 2.0 * u);
                });
        ProgramCase pow = new ProgramCase("POW", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_POW},
                new int[]{0, 1, 0}, new double[]{2.25, 1.5}, 2),
                (lane, allClocks) -> StrictMath.pow(2.25, 1.5));
        ProgramCase mod = new ProgramCase("MOD", program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_CONST, ScalarProgram.OP_MOD},
                new int[]{0, 0, 0}, new double[]{2.5}, 2), (lane, allClocks) -> {
                    double x = allClocks[0][lane];
                    return x - Math.floor(x / 2.5) * 2.5;
                });
        ProgramCase procedural = new ProgramCase("PROCEDURAL", program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_CONST, ScalarProgram.OP_PROCEDURAL},
                new int[]{0, 0, ProceduralMath.Function.NOISE1D.ordinal()}, new double[]{17.0}, 2),
                (lane, allClocks) -> ProceduralMath.evaluate(ProceduralMath.Function.NOISE1D,
                        allClocks[0][lane], 17.0, 0.0));

        for (ProgramCase testCase : List.of(smoothstep, pow, mod, procedural)) {
            assertFalse(testCase.program().isBatchCompatible(), testCase.name() + " must take scalar fallback");
            for (int count : LANE_COUNTS) {
                double[] outputs = new double[OFFSET + count + 2];
                java.util.Arrays.fill(outputs, SENTINEL);
                BatchExpressionEvaluator.evaluateBatch(testCase.program(), PARAMETERS, clocks, outputs,
                        OFFSET, count, new BatchExpressionEvaluator.Workspace(testCase.program().maxStack()));

                for (int lane = 0; lane < count; lane++) {
                    int index = OFFSET + lane;
                    double[] time = new double[Model.Clock.values().length];
                    copyTimeContext(clocks, index, time);
                    double scalar = ExpressionMachine.evaluate(testCase.program().opcodes(), testCase.program().operands(),
                            testCase.program().constants(), PARAMETERS, time, new double[testCase.program().maxStack()]);
                    assertEquals(Double.doubleToRawLongBits(scalar), Double.doubleToRawLongBits(outputs[index]),
                            testCase.name() + " scalar fallback bits at count=" + count + " lane=" + lane);
                    assertEquals(testCase.expected().valueAt(index, clocks), outputs[index], 1e-12,
                            testCase.name() + " independent expectation at count=" + count + " lane=" + lane);
                }
                assertGuardsUnchanged(outputs, count, testCase.name() + " count=" + count);
            }
        }
    }

    @Test
    void scalarAndBatchReportTheSameDomainErrorCodes() {
        assertErrorCode("CORE_EXPR_DIV_ZERO", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_DIV},
                new int[]{0, 1, 0}, new double[]{7.0, 0.0}, 2), null, null);
        assertErrorCode("CORE_EXPR_CLAMP_RANGE", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_CLAMP}, new int[]{0, 1, 2, 0}, new double[]{0.0, 2.0, 1.0}, 3), null, null);
        assertErrorCode("CORE_EXPR_ZERO_RANGE", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_REMAP},
                new int[]{0, 1, 2, 3, 4, 0}, new double[]{1.0, 2.0, 2.0, 0.0, 1.0}, 5), null, null);
        assertErrorCode("CORE_EXPR_SQRT_NEGATIVE", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_SQRT}, new int[]{0, 0}, new double[]{-1.0}, 1), null, null);
        assertErrorCode("CORE_EXPR_NON_FINITE", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_ADD},
                new int[]{0, 1, 0}, new double[]{1e308, 1e308}, 2), null, null);
        assertErrorCode("CORE_EXPR_NO_TIME_CONTEXT", program(
                new byte[]{ScalarProgram.OP_TIME}, new int[]{0}, new double[0], 1), null, null);

        double[][] nonFiniteClock = clocks();
        for (double[] clock : nonFiniteClock) java.util.Arrays.fill(clock, 0.0);
        java.util.Arrays.fill(nonFiniteClock[0], Double.POSITIVE_INFINITY);
        assertErrorCode("CORE_EXPR_NON_FINITE", program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_JUMP_IF_FALSE, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_JUMP, ScalarProgram.OP_CONST},
                new int[]{0, 4, 0, 5, 1}, new double[]{1.0, 2.0}, 1), PARAMETERS, nonFiniteClock);

        assertErrorCode("CORE_EXPR_NON_FINITE", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_POW},
                new int[]{0, 1, 0}, new double[]{-1.0, 0.5}, 2), null, null);
        assertErrorCode("CORE_EXPR_DIV_ZERO", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_MOD},
                new int[]{0, 1, 0}, new double[]{3.0, 0.0}, 2), null, null);
        assertErrorCode("CORE_EXPR_PROCEDURAL", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_PROCEDURAL},
                new int[]{0, 1, ProceduralMath.Function.NOISE1D.ordinal()}, new double[]{0.25, 1.5}, 2), null, null);
    }

    private static List<ProgramCase> supportedCases() {
        List<ProgramCase> cases = new ArrayList<>();
        cases.add(new ProgramCase("CONST", program(new byte[]{ScalarProgram.OP_CONST}, new int[]{0},
                new double[]{3.25}, 1), (lane, clocks) -> 3.25));
        cases.add(new ProgramCase("PARAM", program(new byte[]{ScalarProgram.OP_PARAM}, new int[]{2},
                new double[0], 1), (lane, clocks) -> PARAMETERS[2]));
        cases.add(new ProgramCase("TIME", program(new byte[]{ScalarProgram.OP_TIME}, new int[]{0},
                new double[0], 1), (lane, clocks) -> clocks[0][lane]));
        cases.add(binaryTimeAndParameter("ADD", ScalarProgram.OP_ADD, (x, p) -> x + p, PARAMETERS[0]));
        cases.add(binaryTimeAndParameter("SUB", ScalarProgram.OP_SUB, (x, p) -> x - p, PARAMETERS[0]));
        cases.add(binaryTimeAndParameter("MUL", ScalarProgram.OP_MUL, (x, p) -> x * p, PARAMETERS[0]));
        cases.add(binaryTimeAndParameter("DIV", ScalarProgram.OP_DIV, (x, p) -> x / p, PARAMETERS[0]));
        cases.add(new ProgramCase("NEG", program(new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_NEG},
                new int[]{0, 0}, new double[0], 1), (lane, clocks) -> -clocks[0][lane]));
        cases.add(new ProgramCase("ABS", program(new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_ABS},
                new int[]{0, 0}, new double[0], 1), (lane, clocks) -> Math.abs(clocks[0][lane])));
        cases.add(comparison("MIN", ScalarProgram.OP_MIN, (x, p) -> Math.min(x, p), PARAMETERS[1]));
        cases.add(comparison("MAX", ScalarProgram.OP_MAX, (x, p) -> Math.max(x, p), PARAMETERS[0]));
        cases.add(new ProgramCase("CLAMP", program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_PARAM, ScalarProgram.OP_PARAM, ScalarProgram.OP_CLAMP},
                new int[]{0, 0, 1, 0}, new double[0], 3),
                (lane, clocks) -> Math.clamp(clocks[0][lane], PARAMETERS[0], PARAMETERS[1])));
        cases.add(new ProgramCase("REMAP", remapProgram(ScalarProgram.OP_REMAP), (lane, clocks) -> {
            double u = Math.clamp((clocks[0][lane] + 2.0) / 4.0, 0.0, 1.0);
            return -3.0 + u * 7.0;
        }));
        cases.add(new ProgramCase("REMAP_UNCLAMPED", remapProgram(ScalarProgram.OP_REMAP_UNCLAMPED),
                (lane, clocks) -> -3.0 + ((clocks[0][lane] + 2.0) / 4.0) * 7.0));
        cases.add(new ProgramCase("LERP", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_TIME, ScalarProgram.OP_LERP},
                new int[]{0, 1, 0, 0}, new double[]{-2.0, 6.0}, 3),
                (lane, clocks) -> -2.0 + (6.0 - -2.0) * clocks[0][lane]));
        cases.add(new ProgramCase("SIN", program(new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_SIN},
                new int[]{0, 0}, new double[0], 1), (lane, clocks) -> Math.sin(clocks[0][lane])));
        cases.add(new ProgramCase("COS", program(new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_COS},
                new int[]{0, 0}, new double[0], 1), (lane, clocks) -> Math.cos(clocks[0][lane])));
        cases.add(new ProgramCase("SQRT", program(new byte[]{ScalarProgram.OP_PARAM, ScalarProgram.OP_SQRT},
                new int[]{2, 0}, new double[0], 1), (lane, clocks) -> Math.sqrt(PARAMETERS[2])));
        cases.add(comparison("LT", ScalarProgram.OP_LT, (x, p) -> x < p ? 1.0 : 0.0, 0.0));
        cases.add(comparison("LE", ScalarProgram.OP_LE, (x, p) -> x <= p ? 1.0 : 0.0, 0.0));
        cases.add(comparison("GT", ScalarProgram.OP_GT, (x, p) -> x > p ? 1.0 : 0.0, 0.0));
        cases.add(comparison("GE", ScalarProgram.OP_GE, (x, p) -> x >= p ? 1.0 : 0.0, 0.0));
        cases.add(comparison("EQ", ScalarProgram.OP_EQ, (x, p) -> x == p ? 1.0 : 0.0, 0.0));
        cases.add(new ProgramCase("JUMP", program(
                new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_JUMP, ScalarProgram.OP_CONST},
                new int[]{0, 3, 1}, new double[]{42.0, -99.0}, 1), (lane, clocks) -> 42.0));
        cases.add(new ProgramCase("JUMP_IF_FALSE", program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_JUMP_IF_FALSE, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_JUMP, ScalarProgram.OP_CONST},
                new int[]{0, 4, 0, 5, 1}, new double[]{100.0, 200.0}, 1),
                (lane, clocks) -> clocks[0][lane] == 0.0 ? 200.0 : 100.0));
        assertEquals(25, cases.size(), "Every batch-supported opcode needs a valid executable program");
        return cases;
    }

    private static ProgramCase binaryTimeAndParameter(String name, byte opcode, BinaryExpected expected, double parameter) {
        return new ProgramCase(name, program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_PARAM, opcode}, new int[]{0, 0, 0},
                new double[0], 2), (lane, clocks) -> expected.apply(clocks[0][lane], parameter));
    }

    private static ProgramCase comparison(String name, byte opcode, BinaryExpected expected, double constant) {
        return new ProgramCase(name, program(
                new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_CONST, opcode}, new int[]{0, 0, 0},
                new double[]{constant}, 2), (lane, clocks) -> expected.apply(clocks[0][lane], constant));
    }

    @FunctionalInterface private interface BinaryExpected { double apply(double left, double right); }

    private static ScalarProgram remapProgram(byte opcode) {
        return program(new byte[]{ScalarProgram.OP_TIME, ScalarProgram.OP_CONST, ScalarProgram.OP_CONST,
                        ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, opcode},
                new int[]{0, 0, 1, 2, 3, 0}, new double[]{-2.0, 2.0, -3.0, 4.0}, 5);
    }

    private static void assertBoundaryParity(ScalarProgram program, Expected expected) {
        double[][] clocks = clocks();
        double[] time = new double[Model.Clock.values().length];
        for (int count : LANE_COUNTS) {
            double[] outputs = new double[OFFSET + count + 2];
            java.util.Arrays.fill(outputs, SENTINEL);
            BatchExpressionEvaluator.evaluateBatch(program, PARAMETERS, clocks, outputs, OFFSET, count,
                    new BatchExpressionEvaluator.Workspace(Math.max(1, program.maxStack())));
            for (int lane = 0; lane < count; lane++) {
                int index = OFFSET + lane;
                copyTimeContext(clocks, index, time);
                double scalar = ExpressionMachine.evaluate(program.opcodes(), program.operands(), program.constants(),
                        PARAMETERS, time, new double[program.maxStack()]);
                assertEquals(Double.doubleToRawLongBits(scalar), Double.doubleToRawLongBits(outputs[index]));
                assertEquals(expected.valueAt(index, clocks), outputs[index], 1e-12);
            }
            assertGuardsUnchanged(outputs, count, "boundary program count=" + count);
        }
    }

    private static void assertErrorCode(String expectedCode, ScalarProgram program, double[] parameters, double[][] clocks) {
        double[] actualParameters = parameters == null ? PARAMETERS : parameters;
        double[] time = clocks == null ? null : new double[Model.Clock.values().length];
        if (clocks != null) copyTimeContext(clocks, OFFSET, time);
        CoreException scalar = assertThrows(CoreException.class, () -> ExpressionMachine.evaluate(
                program.opcodes(), program.operands(), program.constants(), actualParameters, time,
                new double[Math.max(1, program.maxStack())]));
        assertEquals(expectedCode, scalar.code(), "scalar error code");

        double[] outputs = new double[OFFSET + 65 + 2];
        CoreException batch = assertThrows(CoreException.class, () -> BatchExpressionEvaluator.evaluateBatch(
                program, actualParameters, clocks, outputs, OFFSET, 65,
                new BatchExpressionEvaluator.Workspace(Math.max(1, program.maxStack()))));
        assertEquals(expectedCode, batch.code(), "batch error code");
    }

    private static void assertGuardsUnchanged(double[] outputs, int count, String message) {
        for (int i = 0; i < OFFSET; i++) assertEquals(SENTINEL, outputs[i], message + " prefix index=" + i);
        for (int i = OFFSET + count; i < outputs.length; i++) {
            assertEquals(SENTINEL, outputs[i], message + " suffix index=" + i);
        }
    }

    private static void copyTimeContext(double[][] clocks, int lane, double[] time) {
        for (int clock = 0; clock < clocks.length; clock++) time[clock] = clocks[clock][lane];
    }

    private static double[][] clocks() {
        double[][] clocks = new double[Model.Clock.values().length][CLOCK_CAPACITY];
        for (int clock = 0; clock < clocks.length; clock++) {
            for (int lane = 0; lane < CLOCK_CAPACITY; lane++) {
                double value = ((lane % 17) - 8) * 0.5;
                clocks[clock][lane] = value + clock * 10.0;
            }
        }
        return clocks;
    }

    private static ScalarProgram program(byte[] ops, int[] operands, double[] constants, int maxStack) {
        return new ScalarProgram(ops, operands, constants, maxStack);
    }
}
