package dev.archetype.vfx.core.expression;

import dev.archetype.vfx.core.*;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Step 3A Regression Suite: Batch Expression Parity, Extended Opcodes & Lazy Branching.
 */
class BatchExpressionExtendedTest {

    private static void assertScalarBatchParity(ScalarProgram program, double[] params, double[][] clocks, int count) {
        double[] scalarOut = new double[count];
        double[] batchOut = new double[count];

        var workspace = new BatchExpressionEvaluator.Workspace(Math.max(8, program.maxStack()));

        // 1. Evaluate Scalar
        double[] timeContext = new double[clocks != null ? clocks.length : 0];
        double[] scalarStack = new double[program.maxStack()];
        for (int i = 0; i < count; i++) {
            if (clocks != null) {
                for (int c = 0; c < clocks.length; c++) timeContext[c] = clocks[c][i];
            }
            scalarOut[i] = ExpressionMachine.evaluate(
                    program.opcodes(), program.operands(), program.constants(),
                    params, clocks == null ? null : timeContext, scalarStack);
        }

        // 2. Evaluate Batch
        BatchExpressionEvaluator.evaluateBatch(program, params, clocks, batchOut, 0, count, workspace);

        // 3. Compare with strict floating point tolerance
        for (int i = 0; i < count; i++) {
            assertEquals(scalarOut[i], batchOut[i], 1e-12, "Lane " + i + " mismatch between scalar and batch");
        }
    }

    @Test
    void testOpDivParityAndDivZeroException() {
        // program: param[0] / time[0]
        byte[] ops = {ScalarProgram.OP_PARAM, ScalarProgram.OP_TIME, ScalarProgram.OP_DIV};
        int[] operands = {0, 0, 0};
        double[] constants = {};
        var program = new ScalarProgram(ops, operands, constants, 2);

        int count = 128;
        double[] params = {100.0};
        double[][] clocks = new double[Model.Clock.values().length][count];
        for (int i = 0; i < count; i++) {
            clocks[0][i] = 1.0 + i * 0.1; // all > 0
        }

        assertScalarBatchParity(program, params, clocks, count);

        // Test Div By Zero throws in batch
        clocks[0][10] = 0.0;
        var workspace = new BatchExpressionEvaluator.Workspace(program.maxStack());
        double[] batchOut = new double[count];
        var ex = assertThrows(CoreException.class, () ->
                BatchExpressionEvaluator.evaluateBatch(program, params, clocks, batchOut, 0, count, workspace));
        assertEquals("CORE_EXPR_DIV_ZERO", ex.code());
    }

    @Test
    void testOpClampParityAndRangeCheck() {
        // program: clamp(time[0], param[0], param[1])
        byte[] ops = {ScalarProgram.OP_TIME, ScalarProgram.OP_PARAM, ScalarProgram.OP_PARAM, ScalarProgram.OP_CLAMP};
        int[] operands = {0, 0, 1, 0};
        double[] constants = {};
        var program = new ScalarProgram(ops, operands, constants, 3);

        int count = 128;
        double[] params = {-5.0, 5.0};
        double[][] clocks = new double[Model.Clock.values().length][count];
        for (int i = 0; i < count; i++) {
            clocks[0][i] = (i - 64) * 0.2; // spans [-12.8, 12.8]
        }

        assertScalarBatchParity(program, params, clocks, count);

        // Degenerate min == max
        params[0] = 3.0;
        params[1] = 3.0;
        assertScalarBatchParity(program, params, clocks, count);

        // Invalid min > max
        params[0] = 10.0;
        params[1] = 2.0;
        var workspace = new BatchExpressionEvaluator.Workspace(program.maxStack());
        double[] batchOut = new double[count];
        var ex = assertThrows(CoreException.class, () ->
                BatchExpressionEvaluator.evaluateBatch(program, params, clocks, batchOut, 0, count, workspace));
        assertEquals("CORE_EXPR_CLAMP_RANGE", ex.code());
    }

    @Test
    void testOpLerpParity() {
        // program: lerp(param[0], param[1], time[0])
        byte[] ops = {ScalarProgram.OP_PARAM, ScalarProgram.OP_PARAM, ScalarProgram.OP_TIME, ScalarProgram.OP_LERP};
        int[] operands = {0, 1, 0, 0};
        double[] constants = {};
        var program = new ScalarProgram(ops, operands, constants, 3);

        int count = 128;
        double[] params = {10.0, 50.0};
        double[][] clocks = new double[Model.Clock.values().length][count];
        for (int i = 0; i < count; i++) {
            clocks[0][i] = -0.5 + (i / 128.0) * 2.0; // [-0.5, 1.5]
        }

        assertScalarBatchParity(program, params, clocks, count);
    }

    @Test
    void testOpRemapParityAndZeroRangeCheck() {
        // program: remap(time[0], const[0], const[1], const[2], const[3])
        byte[] ops = {
                ScalarProgram.OP_TIME,
                ScalarProgram.OP_CONST, ScalarProgram.OP_CONST,
                ScalarProgram.OP_CONST, ScalarProgram.OP_CONST,
                ScalarProgram.OP_REMAP
        };
        int[] operands = {0, 0, 1, 2, 3, 0};
        double[] constants = {0.0, 10.0, -100.0, 100.0};
        var program = new ScalarProgram(ops, operands, constants, 5);

        int count = 128;
        double[] params = {};
        double[][] clocks = new double[Model.Clock.values().length][count];
        for (int i = 0; i < count; i++) {
            clocks[0][i] = -5.0 + i * 0.2;
        }

        assertScalarBatchParity(program, params, clocks, count);

        // Remap unclamped
        byte[] opsUnclamped = ops.clone();
        opsUnclamped[5] = ScalarProgram.OP_REMAP_UNCLAMPED;
        var programUnclamped = new ScalarProgram(opsUnclamped, operands, constants, 5);
        assertScalarBatchParity(programUnclamped, params, clocks, count);

        // Zero range check: inMin == inMax
        double[] badConstants = {5.0, 5.0, -100.0, 100.0};
        var badProgram = new ScalarProgram(ops, operands, badConstants, 5);
        var workspace = new BatchExpressionEvaluator.Workspace(badProgram.maxStack());
        double[] batchOut = new double[count];
        var ex = assertThrows(CoreException.class, () ->
                BatchExpressionEvaluator.evaluateBatch(badProgram, params, clocks, batchOut, 0, count, workspace));
        assertEquals("CORE_EXPR_ZERO_RANGE", ex.code());
    }

    @Test
    void testSinCosSqrtParity() {
        // program: sin(time[0]) + cos(time[0]) + sqrt(param[0])
        byte[] ops = {
                ScalarProgram.OP_TIME, ScalarProgram.OP_SIN,
                ScalarProgram.OP_TIME, ScalarProgram.OP_COS, ScalarProgram.OP_ADD,
                ScalarProgram.OP_PARAM, ScalarProgram.OP_SQRT, ScalarProgram.OP_ADD
        };
        int[] operands = {0, 0, 0, 0, 0, 0, 0, 0};
        double[] constants = {};
        var program = new ScalarProgram(ops, operands, constants, 3);

        int count = 128;
        double[] params = {16.0};
        double[][] clocks = new double[Model.Clock.values().length][count];
        for (int i = 0; i < count; i++) {
            clocks[0][i] = i * 0.1;
        }

        assertScalarBatchParity(program, params, clocks, count);

        // Negative sqrt
        params[0] = -1.0;
        var workspace = new BatchExpressionEvaluator.Workspace(program.maxStack());
        double[] batchOut = new double[count];
        var ex = assertThrows(CoreException.class, () ->
                BatchExpressionEvaluator.evaluateBatch(program, params, clocks, batchOut, 0, count, workspace));
        assertEquals("CORE_EXPR_SQRT_NEGATIVE", ex.code());
    }

    @Test
    void testLazyBranchExecution() {
        // Equivalent to: if (param[0] == 0) return const[0]; else return param[1] / param[0];
        // Bytecode:
        // 0: OP_PARAM 0
        // 1: OP_CONST 0 (0.0)
        // 2: OP_EQ
        // 3: OP_JUMP_IF_FALSE -> 7
        // 4: OP_CONST 1 (999.0)
        // 5: OP_JUMP -> 10
        // 6: (target 7) OP_PARAM 1
        // 7: OP_PARAM 0
        // 8: OP_DIV
        // 9: (target 10) END
        byte[] ops = {
                ScalarProgram.OP_PARAM, ScalarProgram.OP_CONST, ScalarProgram.OP_EQ,
                ScalarProgram.OP_JUMP_IF_FALSE,
                ScalarProgram.OP_CONST,
                ScalarProgram.OP_JUMP,
                ScalarProgram.OP_PARAM, ScalarProgram.OP_PARAM, ScalarProgram.OP_DIV
        };
        int[] operands = {
                0, 0, 0,
                6, // jump to index 6 if false
                1,
                9, // jump to end (9)
                1, 0, 0
        };
        double[] constants = {0.0, 999.0};
        var program = new ScalarProgram(ops, operands, constants, 3);

        int count = 64;
        // Case 1: param[0] = 0.0. Condition is true. Takes THEN branch, returns 999.0.
        // It must NOT execute the ELSE branch (which divides by param[0] = 0)!
        double[] paramsZero = {0.0, 50.0};
        assertDoesNotThrow(() -> assertScalarBatchParity(program, paramsZero, null, count));

        // Case 2: param[0] = 2.0. Condition is false. Takes ELSE branch, returns 50.0 / 2.0 = 25.0.
        double[] paramsNonZero = {2.0, 50.0};
        assertDoesNotThrow(() -> assertScalarBatchParity(program, paramsNonZero, null, count));
    }

    @Test
    void testIsBatchCompatibleCaching() {
        byte[] ops = {ScalarProgram.OP_PARAM, ScalarProgram.OP_CONST, ScalarProgram.OP_ADD};
        int[] operands = {0, 0, 0};
        double[] constants = {42.0};
        var program = new ScalarProgram(ops, operands, constants, 2);

        assertTrue(program.isBatchCompatible(), "Basic arithmetic program must be batch compatible");
        // Verify subsequent call hits cache
        assertTrue(program.isBatchCompatible(), "Cached lookup must return true");

        // Incompatible opcode (e.g. OP_PROCEDURAL)
        byte[] opsIncompat = {ScalarProgram.OP_PROCEDURAL};
        int[] operandsIncompat = {0};
        var programIncompat = new ScalarProgram(opsIncompat, operandsIncompat, new double[0], 1);
        assertFalse(programIncompat.isBatchCompatible(), "Procedural opcode must not be batch compatible");
        assertFalse(programIncompat.isBatchCompatible(), "Cached lookup must return false");
    }

    @Test
    void testBatchCompatCacheReleasesMemoryOnGc() {
        createAndQueryTemporaryPrograms(10_000);

        // Force GC to reclaim weakly referenced programs
        for (int i = 0; i < 5; i++) {
            System.gc();
            try { Thread.sleep(20); } catch (InterruptedException ignored) {}
        }

        int finalSize = ScalarProgram.batchCompatCacheSize();
        assertTrue(finalSize < 1000, "Cache must release GC'd programs; was " + finalSize + " instead of < 1000");
    }

    private void createAndQueryTemporaryPrograms(int count) {
        byte[] ops = {ScalarProgram.OP_PARAM, ScalarProgram.OP_CONST, ScalarProgram.OP_ADD};
        int[] operands = {0, 0, 0};
        double[] constants = {1.0};
        for (int i = 0; i < count; i++) {
            var prog = new ScalarProgram(ops, operands, constants, 2);
            prog.isBatchCompatible();
        }
    }

    @Test
    void testBatchExpressionSteadyStateZeroAllocation() {
        byte[] ops = {
                ScalarProgram.OP_PARAM, ScalarProgram.OP_CONST, ScalarProgram.OP_ADD,
                ScalarProgram.OP_CONST,
                ScalarProgram.OP_CONST,
                ScalarProgram.OP_CLAMP
        };
        int[] operands = {0, 0, 0, 1, 2, 0};
        double[] constants = {10.0, 0.0, 50.0};
        var program = new ScalarProgram(ops, operands, constants, 3);

        int count = 256;
        double[] params = {5.0};
        double[] outputs = new double[count];
        var workspace = new BatchExpressionEvaluator.Workspace(program.maxStack());

        var threadBean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation tracking is unavailable");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();

        // 1. Warm up
        for (int i = 0; i < 2000; i++) {
            BatchExpressionEvaluator.evaluateBatch(program, params, null, outputs, 0, count, workspace);
        }

        // 2. Measure steady-state allocation over 500 iterations
        long before = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 500; i++) {
            BatchExpressionEvaluator.evaluateBatch(program, params, null, outputs, 0, count, workspace);
        }
        long after = threadBean.getThreadAllocatedBytes(threadId);

        assertEquals(0L, after - before, "Steady-state batch expression evaluation must allocate 0 heap bytes");
    }
}
