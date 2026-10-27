package dev.archetype.vfx.core;

import dev.archetype.vfx.core.expression.ExpressionMachine;

/**
 * Reusable zero-allocation stack evaluator for compiled parameter expression programs.
 */
public final class ExpressionEvaluator {
    private ExpressionEvaluator() {}

    public static void evaluateBatch(ScalarProgram program,double[] parameterValues,double[][] clocks,double[] outputs,int offset,int count,BatchExpressionEvaluator.Workspace workspace){BatchExpressionEvaluator.evaluateBatch(program,parameterValues,clocks,outputs,offset,count,workspace);}

    public static double evaluate(ScalarProgram program, double[] parameterValues, double[] stack) {
        return evaluate(program, parameterValues, null, stack);
    }

    public static double evaluate(ScalarProgram program, double[] parameterValues, double[] timeContext, double[] stack) {
        if (program.isConstant()) {
            return program.constantValue();
        }
        return ExpressionMachine.evaluate(program.opcodesInternal(), program.operandsInternal(),
                program.constantsInternal(), parameterValues, timeContext, stack);
    }

    public static void evaluateVector(VectorProgram program, double[] parameterValues, double[] stack, double[] out) {
        evaluateVector(program, parameterValues, null, stack, out, 0);
    }

    public static void evaluateVector(VectorProgram program, double[] parameterValues, double[] stack, double[] out, int offset) {
        evaluateVector(program, parameterValues, null, stack, out, offset);
    }

    public static void evaluateVector(VectorProgram program, double[] parameterValues, double[] timeContext, double[] stack, double[] out) {
        evaluateVector(program, parameterValues, timeContext, stack, out, 0);
    }

    public static void evaluateVector(VectorProgram program, double[] parameterValues, double[] timeContext, double[] stack, double[] out, int offset) {
        ExpressionMachine.evaluateVector(program, parameterValues, timeContext, stack, out, offset);
    }

    public static double floorMod(double a, double b) {
        return ExpressionMachine.floorMod(a, b);
    }
}
