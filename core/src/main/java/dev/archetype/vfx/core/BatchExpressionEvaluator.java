package dev.archetype.vfx.core;

import dev.archetype.vfx.core.expression.ExpressionBatches;

import java.util.Objects;

/** Opcode-major SoA blocks with specialized full-block vectorization paths. Complex control flow falls back to the scalar VM, preserving lazy branches. */
public final class BatchExpressionEvaluator {
    public static final int BLOCK_SIZE = ExpressionBatches.BLOCK_SIZE;

    public static final class Workspace {
        private final double[] blocks, scalar, time = new double[Model.Clock.values().length];

        public Workspace(int maxStack) {
            if (maxStack < 1 || maxStack > 256) throw new IllegalArgumentException("Stack size 1..256");
            blocks = new double[maxStack * BLOCK_SIZE];
            scalar = new double[maxStack];
        }
    }

    private BatchExpressionEvaluator() { }

    /** Shared parameters; per-lane clocks in enum order. No heap allocation after workspace creation. */
    public static void evaluateBatch(ScalarProgram program, double[] parameters, double[][] clocks, double[] outputs, int offset, int count, Workspace workspace) {
        Objects.checkFromIndexSize(offset, count, outputs.length);
        if (workspace.scalar.length < program.maxStack()) throw new IllegalArgumentException("Insufficient batch stack");
        if (clocks != null) {
            if (clocks.length != workspace.time.length) throw new IllegalArgumentException("Clock layout");
            for (var clock : clocks) Objects.checkFromIndexSize(offset, count, clock.length);
        }
        ExpressionBatches.evaluateBatch(program.opcodesInternal(), program.operandsInternal(), program.constantsInternal(),
                parameters, clocks, outputs, offset, count, workspace.blocks, workspace.scalar, workspace.time, program.isBatchCompatible());
    }
}
