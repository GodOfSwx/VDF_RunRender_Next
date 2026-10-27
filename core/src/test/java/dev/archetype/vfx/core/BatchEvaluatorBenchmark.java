package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.util.Arrays;
import java.util.Map;

/** Opt-in benchmark; no timing assertions in the test suite and no portable SIMD speed claims. */
public final class BatchEvaluatorBenchmark {
    private static volatile double sink;
    private BatchEvaluatorBenchmark() { }

    private static void benchmarkProfile(String name, ScalarProgram p, int n, int rounds, double[][] clocks, double[] parameters) {
        double[] outputs = new double[n], time = new double[3];
        var workspace = new BatchExpressionEvaluator.Workspace(p.maxStack());
        double[] stack = new double[p.maxStack()];
        long[] scalar = new long[9], batch = new long[9];

        for (int sample = -3; sample < 9; sample++) {
            long start = System.nanoTime();
            for (int r = 0; r < rounds; r++) {
                for (int i = 0; i < n; i++) {
                    time[2] = clocks[2][i];
                    outputs[i] = ExpressionEvaluator.evaluate(p, parameters, time, stack);
                }
            }
            long a = System.nanoTime() - start;
            sink = outputs[n - 1];

            start = System.nanoTime();
            for (int r = 0; r < rounds; r++) {
                ExpressionEvaluator.evaluateBatch(p, parameters, clocks, outputs, 0, n, workspace);
            }
            long b = System.nanoTime() - start;
            sink = outputs[n - 1];

            if (sample >= 0) {
                scalar[sample] = a;
                batch[sample] = b;
            }
        }
        Arrays.sort(scalar);
        Arrays.sort(batch);
        System.out.printf(java.util.Locale.ROOT,
                "%-28s / %,d lanes / %,d rounds: scalar median %.3f ms, batch median %.3f ms, ratio %.2fx. Checksum %.3f%n",
                name, n, rounds, scalar[4] / 1e6, batch[4] / 1e6, (double) scalar[4] / batch[4], sink);
    }

    public static void main(String[] args) {
        int n = 4096, rounds = 500;
        double[][] clocks = new double[3][n];
        for (int i = 0; i < n; i++) clocks[2][i] = i * .001;

        // 1. Arithmetic
        var pArithmetic = ExpressionCompiler.compileScalar(
                JsonParser.parseString("{\"add\":[{\"mul\":[{\"time\":\"ELEMENT_AGE\"},2]},3]}"),
                ParameterLayout.of(Map.of(), null, Map.of()));
        benchmarkProfile("Arithmetic expression", pArithmetic, n, rounds, clocks, new double[0]);

        // 2. Clamp & Lerp
        var pClampLerp = ExpressionCompiler.compileScalar(
                JsonParser.parseString("{\"clamp\":{\"value\":{\"lerp\":{\"a\":10,\"b\":50,\"t\":{\"time\":\"ELEMENT_AGE\"}}},\"min\":15,\"max\":45}}"),
                ParameterLayout.of(Map.of(), null, Map.of()));
        benchmarkProfile("Clamp & Lerp expression", pClampLerp, n, rounds, clocks, new double[0]);

        // 3. Remap
        var pRemap = ExpressionCompiler.compileScalar(
                JsonParser.parseString("{\"remap\":{\"value\":{\"time\":\"ELEMENT_AGE\"},\"in_min\":0,\"in_max\":4,\"out_min\":-100,\"out_max\":100}}"),
                ParameterLayout.of(Map.of(), null, Map.of()));
        benchmarkProfile("Remap expression", pRemap, n, rounds, clocks, new double[0]);

        // 4. Trig (Sin & Cos)
        var pTrig = ExpressionCompiler.compileScalar(
                JsonParser.parseString("{\"add\":[{\"sin\":{\"time\":\"ELEMENT_AGE\"}},{\"cos\":{\"time\":\"ELEMENT_AGE\"}}]}"),
                ParameterLayout.of(Map.of(), null, Map.of()));
        benchmarkProfile("Trig (sin + cos) expression", pTrig, n, rounds, clocks, new double[0]);

        // 5. Conditional (Select / Lazy branch)
        var pCond = ExpressionCompiler.compileScalar(
                JsonParser.parseString("{\"select\":{\"condition\":{\"gt\":[{\"time\":\"ELEMENT_AGE\"},2]},\"true\":99,\"false\":0}}"),
                ParameterLayout.of(Map.of(), null, Map.of()));
        benchmarkProfile("Conditional select expression", pCond, n, rounds, clocks, new double[0]);
    }
}
