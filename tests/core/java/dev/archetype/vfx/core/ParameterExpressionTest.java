package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milestone 4: Comprehensive validation of Compiled Parameter Expression System.
 * Tests AST parsing, constant folding, algebraic simplification, bytecode generation,
 * zero-allocation execution, limit enforcement, and atomic update & rollback semantics.
 */
public class ParameterExpressionTest {

    private ParameterLayout createLayout(Map<String, Model.ParameterSpec> specs, Map<String, Double> defaults) {
        return ParameterLayout.of(specs, null, defaults);
    }

    @Test
    public void testBasicMathOpcodes() {
        var layout = createLayout(
                Map.of("a", new Model.ParameterSpec(10.0, -100.0, 100.0, ParameterMutability.RUNTIME),
                       "b", new Model.ParameterSpec(3.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("a", 10.0, "b", 3.0)
        );

        double[] values = new double[]{10.0, 3.0};
        double[] stack = new double[32];

        // Add: {"add": [{"parameter":"a"}, {"parameter":"b"}]}
        var addProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"add\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(13.0, ExpressionEvaluator.evaluate(addProg, values, stack), 1e-9);

        // Subtract: {"sub": [{"parameter":"a"}, {"parameter":"b"}]}
        var subProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sub\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(7.0, ExpressionEvaluator.evaluate(subProg, values, stack), 1e-9);

        // Multiply: {"mul": [{"parameter":"a"}, {"parameter":"b"}]}
        var mulProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mul\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(30.0, ExpressionEvaluator.evaluate(mulProg, values, stack), 1e-9);

        // Divide: {"div": [{"parameter":"a"}, {"parameter":"b"}]}
        var divProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"div\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(10.0 / 3.0, ExpressionEvaluator.evaluate(divProg, values, stack), 1e-9);

        // Min & Max: {"min": [a, b]}, {"max": [a, b]}
        var minProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"min\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(3.0, ExpressionEvaluator.evaluate(minProg, values, stack), 1e-9);
        var maxProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"max\":[{\"parameter\":\"a\"},{\"parameter\":\"b\"}]}"), layout);
        assertEquals(10.0, ExpressionEvaluator.evaluate(maxProg, values, stack), 1e-9);

        // Unary: Negate, Abs
        var negProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"neg\":{\"parameter\":\"a\"}}"), layout);
        assertEquals(-10.0, ExpressionEvaluator.evaluate(negProg, values, stack), 1e-9);

        var absProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"abs\":{\"neg\":{\"parameter\":\"a\"}}}"), layout);
        assertEquals(10.0, ExpressionEvaluator.evaluate(absProg, values, stack), 1e-9);
    }

    @Test
    public void testClampEvaluationAndValidation() {
        var layout = createLayout(
                Map.of("val", new Model.ParameterSpec(5.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("val", 5.0)
        );
        double[] stack = new double[32];

        // Valid clamp: {"clamp": {"value": {"parameter":"val"}, "min": 0.0, "max": 10.0}}
        var clampProg = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"clamp\":{\"value\":{\"parameter\":\"val\"},\"min\":0.0,\"max\":10.0}}"), layout);
        assertEquals(5.0, ExpressionEvaluator.evaluate(clampProg, new double[]{5.0}, stack), 1e-9);
        assertEquals(0.0, ExpressionEvaluator.evaluate(clampProg, new double[]{-5.0}, stack), 1e-9);
        assertEquals(10.0, ExpressionEvaluator.evaluate(clampProg, new double[]{15.0}, stack), 1e-9);

        // Inverted clamp bounds rejected at parse time
        var invalidClamp = JsonParser.parseString(
                "{\"clamp\":{\"value\":{\"parameter\":\"val\"},\"min\":10.0,\"max\":0.0}}");
        CoreException ex = assertThrows(CoreException.class, () -> ExpressionCompiler.compileScalar(invalidClamp, layout));
        assertEquals("CORE_EXPR_CLAMP_RANGE", ex.code());
    }

    @Test
    public void testRemapEvaluationAndValidation() {
        var layout = createLayout(
                Map.of("t", new Model.ParameterSpec(5.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("t", 5.0)
        );
        double[] stack = new double[32];

        // Remap [0, 10] -> [100, 200] with clamp=true
        var remapClamped = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"remap\":{\"value\":{\"parameter\":\"t\"},\"in_min\":0.0,\"in_max\":10.0,\"out_min\":100.0,\"out_max\":200.0,\"clamp\":true}}"), layout);
        assertEquals(150.0, ExpressionEvaluator.evaluate(remapClamped, new double[]{5.0}, stack), 1e-9);
        assertEquals(100.0, ExpressionEvaluator.evaluate(remapClamped, new double[]{-5.0}, stack), 1e-9);
        assertEquals(200.0, ExpressionEvaluator.evaluate(remapClamped, new double[]{15.0}, stack), 1e-9);

        // Remap with clamp=false (extrapolation)
        var remapUnclamped = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"remap\":{\"value\":{\"parameter\":\"t\"},\"in_min\":0.0,\"in_max\":10.0,\"out_min\":100.0,\"out_max\":200.0,\"clamp\":false}}"), layout);
        assertEquals(50.0, ExpressionEvaluator.evaluate(remapUnclamped, new double[]{-5.0}, stack), 1e-9);
        assertEquals(250.0, ExpressionEvaluator.evaluate(remapUnclamped, new double[]{15.0}, stack), 1e-9);

        // Zero in range (in_min == in_max) rejected
        var zeroRange = JsonParser.parseString(
                "{\"remap\":{\"value\":{\"parameter\":\"t\"},\"in_min\":5.0,\"in_max\":5.0,\"out_min\":0.0,\"out_max\":1.0}}");
        CoreException ex = assertThrows(CoreException.class, () -> ExpressionCompiler.compileScalar(zeroRange, layout));
        assertEquals("CORE_EXPR_ZERO_RANGE", ex.code());
    }

    @Test
    public void testLerpUnclamped() {
        var layout = createLayout(
                Map.of("t", new Model.ParameterSpec(0.5, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("t", 0.5)
        );
        double[] stack = new double[32];

        var lerpProg = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"lerp\":{\"a\":10.0,\"b\":20.0,\"t\":{\"parameter\":\"t\"}}}"), layout);

        assertEquals(15.0, ExpressionEvaluator.evaluate(lerpProg, new double[]{0.5}, stack), 1e-9);
        assertEquals(10.0, ExpressionEvaluator.evaluate(lerpProg, new double[]{0.0}, stack), 1e-9);
        assertEquals(20.0, ExpressionEvaluator.evaluate(lerpProg, new double[]{1.0}, stack), 1e-9);
        // Extrapolation beyond [0, 1]
        assertEquals(30.0, ExpressionEvaluator.evaluate(lerpProg, new double[]{2.0}, stack), 1e-9);
        assertEquals(0.0, ExpressionEvaluator.evaluate(lerpProg, new double[]{-1.0}, stack), 1e-9);
    }

    @Test
    public void testSmoothstepEvaluationAndValidation() {
        var layout = createLayout(
                Map.of("x", new Model.ParameterSpec(0.5, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("x", 0.5)
        );
        double[] stack = new double[32];

        var ssProg = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"smoothstep\":{\"edge0\":0.0,\"edge1\":1.0,\"value\":{\"parameter\":\"x\"}}}"), layout);

        // Outside edges clamp to 0 and 1
        assertEquals(0.0, ExpressionEvaluator.evaluate(ssProg, new double[]{-0.5}, stack), 1e-9);
        assertEquals(1.0, ExpressionEvaluator.evaluate(ssProg, new double[]{1.5}, stack), 1e-9);
        // Halfway smoothstep is exactly 0.5 (3 * 0.25 - 2 * 0.125 = 0.5)
        assertEquals(0.5, ExpressionEvaluator.evaluate(ssProg, new double[]{0.5}, stack), 1e-9);

        // Equal edges rejected
        var equalEdges = JsonParser.parseString(
                "{\"smoothstep\":{\"edge0\":1.0,\"edge1\":1.0,\"value\":{\"parameter\":\"x\"}}}");
        CoreException ex = assertThrows(CoreException.class, () -> ExpressionCompiler.compileScalar(equalEdges, layout));
        assertEquals("CORE_EXPR_ZERO_RANGE", ex.code());
    }

    @Test
    public void testDivisionByZero() {
        var layout = createLayout(
                Map.of("div", new Model.ParameterSpec(1.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("div", 1.0)
        );

        // Constant division by zero caught at compile time
        var constDivZero = JsonParser.parseString("{\"div\":[10.0, 0.0]}");
        CoreException exCompile = assertThrows(CoreException.class, () -> ExpressionCompiler.compileScalar(constDivZero, layout));
        assertEquals("CORE_EXPR_DIV_ZERO", exCompile.code());

        // Dynamic division by zero caught at runtime evaluation
        var dynDivZero = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"div\":[10.0, {\"parameter\":\"div\"}]}"), layout);
        CoreException exRuntime = assertThrows(CoreException.class, () ->
                ExpressionEvaluator.evaluate(dynDivZero, new double[]{0.0}, new double[16]));
        assertEquals("CORE_EXPR_DIV_ZERO", exRuntime.code());
    }

    @Test
    public void testConstantFoldingAndAlgebraicSimplifications() {
        var layout = createLayout(
                Map.of("p", new Model.ParameterSpec(4.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("p", 4.0)
        );

        // Constant folding: (2 + 3) * 4 -> Constant(20.0) -> single OP_CONST instruction
        var foldedProg = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"mul\":[{\"add\":[2.0, 3.0]}, 4.0]}"), layout);
        assertEquals(1, foldedProg.opcodes().length);
        assertEquals(ScalarProgram.OP_CONST, foldedProg.opcodes()[0]);
        assertEquals(20.0, foldedProg.constants()[foldedProg.operands()[0]], 1e-9);

        // Algebraic: p + 0 -> p
        var addZero = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"add\":[{\"parameter\":\"p\"}, 0.0]}"), layout);
        assertEquals(1, addZero.opcodes().length);
        assertEquals(ScalarProgram.OP_PARAM, addZero.opcodes()[0]);

        // Algebraic: p * 1 -> p
        var mulOne = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"mul\":[{\"parameter\":\"p\"}, 1.0]}"), layout);
        assertEquals(1, mulOne.opcodes().length);
        assertEquals(ScalarProgram.OP_PARAM, mulOne.opcodes()[0]);

        // Non-constant x * 0 is NOT folded to 0 to preserve runtime domain validation of x
        var mulZero = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"mul\":[{\"parameter\":\"p\"}, 0.0]}"), layout);
        assertEquals(3, mulZero.opcodes().length);
        assertEquals(ScalarProgram.OP_PARAM, mulZero.opcodes()[0]);
        assertEquals(ScalarProgram.OP_CONST, mulZero.opcodes()[1]);
        assertEquals(ScalarProgram.OP_MUL, mulZero.opcodes()[2]);
        assertEquals(0.0, ExpressionEvaluator.evaluate(mulZero, new double[]{5.0}, new double[16]), 1e-9);

        // Constant x * 0 IS folded
        var constMulZero = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"mul\":[5.0, 0.0]}"), layout);
        assertEquals(1, constMulZero.opcodes().length);
        assertEquals(ScalarProgram.OP_CONST, constMulZero.opcodes()[0]);
        assertEquals(0.0, constMulZero.constants()[constMulZero.operands()[0]], 1e-9);
    }

    @Test
    public void testDepthLimitEnforcement() {
        var layout = createLayout(Map.of("x", new Model.ParameterSpec(1.0, 0, 100, ParameterMutability.RUNTIME)), Map.of("x", 1.0));

        // Build a nested expression tree exceeding 32 levels of depth
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 35; i++) {
            sb.append("{\"neg\":");
        }
        sb.append("{\"parameter\":\"x\"}");
        for (int i = 0; i < 35; i++) {
            sb.append("}");
        }

        var deepJson = JsonParser.parseString(sb.toString());
        CoreException ex = assertThrows(CoreException.class, () -> ExpressionCompiler.compileScalar(deepJson, layout));
        assertEquals("CORE_JSON_DEPTH", ex.code());
    }

    @Test
    public void testVectorProgramEvaluationAndNormalization() {
        var layout = createLayout(
                Map.of("vx", new Model.ParameterSpec(3.0, -10.0, 10.0, ParameterMutability.RUNTIME),
                       "vz", new Model.ParameterSpec(4.0, -10.0, 10.0, ParameterMutability.RUNTIME)),
                Map.of("vx", 3.0, "vz", 4.0)
        );

        double[] values = new double[layout.size()];
        values[layout.indexOf("vx")] = 3.0;
        values[layout.indexOf("vz")] = 4.0;
        double[] stack = new double[32];
        double[] outVec = new double[3];

        // Construct vector [vx, 0, vz] normalized
        var vecJson = JsonParser.parseString(
                "{\"normalize\":[{\"parameter\":\"vx\"},0.0,{\"parameter\":\"vz\"}]}");
        var vecProg = ExpressionCompiler.compileVector(vecJson, layout);
        ExpressionEvaluator.evaluateVector(vecProg, values, stack, outVec);

        assertEquals(0.6, outVec[0], 1e-6);
        assertEquals(0.0, outVec[1], 1e-6);
        assertEquals(0.8, outVec[2], 1e-6);
        assertEquals(1.0, Math.hypot(Math.hypot(outVec[0], outVec[1]), outVec[2]), 1e-6);

        // Normalizing zero vector produces zero without NaN
        ExpressionEvaluator.evaluateVector(vecProg, new double[]{0.0, 0.0}, stack, outVec);
        assertEquals(0.0, outVec[0], 1e-9);
        assertEquals(0.0, outVec[1], 1e-9);
        assertEquals(0.0, outVec[2], 1e-9);
        assertFalse(Double.isNaN(outVec[0]));
    }

    @Test
    public void testAtomicUpdateAndRollback() throws Exception {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "atomic_test",
                  "parameters": {
                    "radius": { "default": 5.0, "min": 1.0, "max": 20.0, "mutability": "RUNTIME" },
                    "color_boost": { "default": 1.0, "min": 0.0, "max": 5.0, "mutability": "RUNTIME" },
                    "hull_sides": { "default": 16.0, "min": 8.0, "max": 32.0, "mutability": "STRUCTURAL" }
                  },
                  "paths": [],
                  "geometries": [
                    { "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }
                  ],
                  "materials": [
                    { "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
                  ],
                  "components": [
                    {
                      "id": "core_comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": [],
                      "scale": [ { "parameter": "radius" }, 1.0, 1.0 ]
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [
                      { "id": "main", "components": ["core_comp"], "completion": { "kind": "ALL_COMPONENTS" } }
                    ],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);

        assertEquals(5.0, inst.parameter("radius", 0.0), 1e-6);
        assertEquals(1.0, inst.parameter("color_boost", 0.0), 1e-6);
        assertEquals(16.0, inst.parameter("hull_sides", 0.0), 1e-6);
        long initialVersion = inst.parameterVersion();

        // 1. Success case: Update RUNTIME parameters
        inst.updateParameters(Map.of("radius", 10.0, "color_boost", 2.5));
        assertEquals(10.0, inst.parameter("radius", 0.0), 1e-6);
        assertEquals(2.5, inst.parameter("color_boost", 0.0), 1e-6);
        assertEquals(initialVersion + 1, inst.parameterVersion());
        // Definition remains identical instance
        assertSame(def, inst.definition());

        // 2. Rollback case: Undeclared parameter in map
        assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("radius", 15.0, "non_existent", 99.0)));
        // radius must be rolled back to 10.0, NOT 15.0!
        assertEquals(10.0, inst.parameter("radius", 0.0), 1e-6);
        assertEquals(initialVersion + 1, inst.parameterVersion());

        // 3. Rollback case: NaN in map
        assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("radius", Double.NaN)));
        assertEquals(10.0, inst.parameter("radius", 0.0), 1e-6);
        assertEquals(initialVersion + 1, inst.parameterVersion());

        // 4. Rollback case: Updating a STRUCTURAL parameter without rebuild must throw CORE_PARAMETER_REBUILD_REQUIRED
        CoreException structEx = assertThrows(CoreException.class, () ->
                inst.updateParameters(Map.of("hull_sides", 24.0)));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED", structEx.code());
        assertEquals(16.0, inst.parameter("hull_sides", 0.0), 1e-6);
        assertEquals(initialVersion + 1, inst.parameterVersion());

        // 5. Clamping semantics: ParameterSlot clamps within [min, max]
        inst.updateParameters(Map.of("radius", 100.0)); // max is 20.0
        assertEquals(20.0, inst.parameter("radius", 0.0), 1e-6);

        inst.updateParameters(Map.of("radius", -50.0)); // min is 1.0
        assertEquals(1.0, inst.parameter("radius", 0.0), 1e-6);
    }

    @Test
    public void testLegacyParameterTranslation() {
        var layout = createLayout(
                Map.of("scale", new Model.ParameterSpec(2.0, 0.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("scale", 2.0)
        );

        // Legacy: { "parameter": "scale", "factor": 3, "offset": 4, "clamp": [5, 20] }
        var legacyJson = JsonParser.parseString(
                "{\"parameter\":\"scale\",\"factor\":3.0,\"offset\":4.0,\"clamp\":[5.0, 20.0]}");
        var prog = ExpressionCompiler.compileScalar(legacyJson, layout);

        double[] stack = new double[32];
        // 2.0 * 3.0 + 4.0 = 10.0 (within clamp [5, 20])
        assertEquals(10.0, ExpressionEvaluator.evaluate(prog, new double[]{2.0}, stack), 1e-9);

        // 0.1 * 3.0 + 4.0 = 4.3 -> clamped to min 5.0
        assertEquals(5.0, ExpressionEvaluator.evaluate(prog, new double[]{0.1}, stack), 1e-9);

        // 10.0 * 3.0 + 4.0 = 34.0 -> clamped to max 20.0
        assertEquals(20.0, ExpressionEvaluator.evaluate(prog, new double[]{10.0}, stack), 1e-9);
    }

    @Test
    public void testEmptyParametersRestartPhase() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "restart_test",
                  "parameters": {
                    "spd": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "burst_comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0.2,
                      "emission": { "burst_count": 5, "rate_per_second": 0, "element_lifetime_seconds": 2.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["burst_comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);
        // Before activation (0.1s < 0.2s): CREATED, burst not fired
        var s1 = inst.update(0.1);
        assertEquals(0, s1.components().get(0).emittedCount());

        // Past activation (0.3s >= 0.2s): ACTIVE, burst fired
        var s2 = inst.update(0.2);
        assertEquals(5, s2.components().get(0).emittedCount());
        assertEquals(0, inst.phaseVisit());

        // Call updateParameters with empty map and RESTART_PHASE: clocks reset, phaseVisit increments
        inst.updateParameters(Map.of(), CoreEffectInstance.ParameterUpdatePolicy.RESTART_PHASE);
        assertEquals(1, inst.phaseVisit());

        // Back to start of phase (0.05s < 0.2s): CREATED again, burst pending
        var s3 = inst.update(0.05);
        assertEquals(0, s3.components().get(0).emittedCount());
        assertEquals(0.05, s3.phaseTimeSeconds(), 1e-6);

        // Advance past activation (0.25s >= 0.2s): burst re-fired!
        var s4 = inst.update(0.2);
        assertEquals(5, s4.components().get(0).emittedCount());
    }

    @Test
    public void testParentInheritanceDynamicScaleRotation() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "parent_inheritance_test",
                  "parameters": {
                    "p_scale": { "default": 1.0, "min": 0.1, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "parent_comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "scale": [ { "parameter": "p_scale" }, { "parameter": "p_scale" }, { "parameter": "p_scale" } ],
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    },
                    {
                      "id": "child_comp",
                      "parent": "parent_comp",
                      "inherit": ["POSITION", "SCALE", "ROTATION"],
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "scale": [ 2.0, 2.0, 2.0 ],
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["parent_comp", "child_comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);

        // Initial update with p_scale = 1.0 -> child scale = 2.0 * 1.0 = 2.0
        var s1 = inst.update(0.1);
        int childIdx = 1;
        assertEquals(2.0, s1.components().get(childIdx).properties().scale().x(), 1e-6);

        // Update parameter p_scale to 3.0 -> child scale = 2.0 * 3.0 = 6.0
        inst.updateParameters(Map.of("p_scale", 3.0));
        var s2 = inst.update(0.1);
        assertEquals(6.0, s2.components().get(childIdx).properties().scale().x(), 1e-6);
        assertEquals(6.0, s2.components().get(childIdx).properties().scale().y(), 1e-6);
        assertEquals(6.0, s2.components().get(childIdx).properties().scale().z(), 1e-6);
    }

    @Test
    public void testDomainValidationNegativeScale() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "scale_domain_test",
                  "parameters": {
                    "scale_val": { "default": 1.0, "min": -10.0, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "scale": [ { "parameter": "scale_val" }, 1.0, 1.0 ],
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);
        inst.update(0.1);

        // A negative runtime scale is rejected before the parameter update is committed.
        CoreException ex = assertThrows(CoreException.class, () -> inst.updateParameters(Map.of("scale_val", -2.0)));
        assertEquals("CORE_RANGE", ex.code());
        assertEquals(1.0, inst.parameter("scale_val", 0.0), 1e-6);
    }

    @Test
    public void testDomainValidationInvalidOpacityDissolve() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "opacity_dissolve_domain_test",
                  "parameters": {
                    "alpha_val": { "default": 0.5, "min": -5.0, "max": 5.0, "mutability": "RUNTIME" },
                    "dissolve_val": { "default": 0.2, "min": -5.0, "max": 5.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [
                    {
                      "id": "mat",
                      "color": [1, 1, 1, { "parameter": "alpha_val" }],
                      "blend": "ALPHA",
                      "lighting": "FULLBRIGHT",
                      "surface": {
                        "emission": 1.0,
                        "fresnel": { "enabled": false, "power": 0, "intensity": 0 },
                        "noise": { "enabled": false, "scale": 1, "strength": 0, "speed": 0, "seed": 0 },
                        "dissolve": { "amount": { "parameter": "dissolve_val" }, "softness": 0, "edge_width": 0, "edge_intensity": 0 }
                      }
                    }
                  ],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());

        // Alpha > 1.0 fails atomically
        var inst1 = CoreEffectInstance.start(def);
        CoreException ex1 = assertThrows(CoreException.class, () -> inst1.updateParameters(Map.of("alpha_val", 1.5)));
        assertEquals("CORE_RANGE", ex1.code());
        assertEquals(0.5, inst1.parameter("alpha_val", 0.0), 1e-6);

        // Alpha < 0.0 fails
        var inst2 = CoreEffectInstance.start(def);
        CoreException ex2 = assertThrows(CoreException.class, () -> inst2.updateParameters(Map.of("alpha_val", -0.2)));
        assertEquals("CORE_RANGE", ex2.code());
        assertEquals(0.5, inst2.parameter("alpha_val", 0.0), 1e-6);

        // Dissolve > 1.0 fails
        var inst3 = CoreEffectInstance.start(def);
        CoreException ex3 = assertThrows(CoreException.class, () -> inst3.updateParameters(Map.of("dissolve_val", 1.2)));
        assertEquals("CORE_RANGE", ex3.code());
        assertEquals(0.2, inst3.parameter("dissolve_val", 0.0), 1e-6);

        // Dissolve < 0.0 fails
        var inst4 = CoreEffectInstance.start(def);
        CoreException ex4 = assertThrows(CoreException.class, () -> inst4.updateParameters(Map.of("dissolve_val", -0.1)));
        assertEquals("CORE_RANGE", ex4.code());
        assertEquals(0.2, inst4.parameter("dissolve_val", 0.0), 1e-6);
    }

    @Test
    public void testDomainValidationNegativeRateLifetime() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "rate_lifetime_domain_test",
                  "parameters": {
                    "rate_val": { "default": 10.0, "min": -50.0, "max": 50.0, "mutability": "RUNTIME" },
                    "life_val": { "default": 2.0, "min": -50.0, "max": 50.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": {
                        "burst_count": 0,
                        "rate_per_second": { "parameter": "rate_val" },
                        "element_lifetime_seconds": { "parameter": "life_val" }
                      },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());

        // Negative rate in updateParameters triggers CORE_RANGE during emission rebase or advance
        var inst1 = CoreEffectInstance.start(def);
        inst1.update(0.1);
        CoreException ex1 = assertThrows(CoreException.class, () -> inst1.updateParameters(Map.of("rate_val", -5.0)));
        assertEquals("CORE_RANGE", ex1.code());

        // Negative lifetime in updateParameters triggers CORE_RANGE during duration rebase or advance
        var inst2 = CoreEffectInstance.start(def);
        inst2.update(0.1);
        CoreException ex2 = assertThrows(CoreException.class, () -> inst2.updateParameters(Map.of("life_val", -1.0)));
        assertEquals("CORE_RANGE", ex2.code());
    }

    @Test
    public void testMaterialDynamicExpressions() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "mat_expr_test",
                  "parameters": {
                    "red": { "default": 0.2, "min": 0.0, "max": 1.0, "mutability": "RUNTIME" },
                    "em": { "default": 1.5, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" },
                    "dis": { "default": 0.1, "min": 0.0, "max": 1.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [
                    {
                      "id": "mat",
                      "color": [ { "parameter": "red" }, 0.5, 0.7, 1.0 ],
                      "blend": "ALPHA",
                      "lighting": "FULLBRIGHT",
                      "surface": {
                        "emission": { "parameter": "em" },
                        "fresnel": { "enabled": false, "power": 0, "intensity": 0 },
                        "noise": { "enabled": false, "scale": 1, "strength": 0, "speed": 0, "seed": 0 },
                        "dissolve": { "amount": { "parameter": "dis" }, "softness": 0, "edge_width": 0, "edge_intensity": 0 }
                      }
                    }
                  ],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);

        var s1 = inst.update(0.1);
        assertEquals(0.2, s1.components().get(0).properties().color().x(), 1e-6);
        assertEquals(0.5, s1.components().get(0).properties().color().y(), 1e-6);
        assertEquals(0.7, s1.components().get(0).properties().color().z(), 1e-6);
        assertEquals(1.5, s1.components().get(0).properties().emission(), 1e-6);
        assertEquals(0.1, s1.components().get(0).properties().dissolve(), 1e-6);

        // Update material parameters dynamically
        inst.updateParameters(Map.of("red", 0.9, "em", 4.0, "dis", 0.75));
        var s2 = inst.update(0.1);
        assertEquals(0.9, s2.components().get(0).properties().color().x(), 1e-6);
        assertEquals(4.0, s2.components().get(0).properties().emission(), 1e-6);
        assertEquals(0.75, s2.components().get(0).properties().dissolve(), 1e-6);
    }

    @Test
    public void testParameterValuesEncapsulation() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "encapsulation_test",
                  "parameters": {
                    "val": { "default": 42.0, "min": 0.0, "max": 100.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);

        assertEquals(42.0, inst.parameter(0), 1e-6);
        assertEquals(42.0, inst.parameter("val", 0.0), 1e-6);

        // Mutating the returned array must NOT affect internal state
        double[] arrayCopy = inst.parameterValues();
        assertEquals(42.0, arrayCopy[0], 1e-6);
        arrayCopy[0] = -9999.0;

        assertEquals(42.0, inst.parameter(0), 1e-6);
        assertEquals(42.0, inst.parameterValues()[0], 1e-6);

        assertThrows(IndexOutOfBoundsException.class, () -> inst.parameter(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> inst.parameter(99));
    }

    @Test
    public void testDynamicColorRangeValidation() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "color_range_test",
                  "parameters": {
                    "red": { "default": 0.5, "min": -5.0, "max": 5.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [ { "parameter": "red" }, 1, 1, 1 ], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        var inst1 = CoreEffectInstance.start(def);
        inst1.update(0.1);

        // Invalid material values are rejected before committing the parameter update.
        CoreException ex1 = assertThrows(CoreException.class, () -> inst1.updateParameters(Map.of("red", 1.5)));
        assertEquals("CORE_RANGE", ex1.code());
        assertEquals(0.5, inst1.parameter("red", 0.0), 1e-6);

        // Negative material values also leave the active parameter state unchanged.
        var inst2 = CoreEffectInstance.start(def);
        inst2.update(0.1);
        CoreException ex2 = assertThrows(CoreException.class, () -> inst2.updateParameters(Map.of("red", -0.2)));
        assertEquals("CORE_RANGE", ex2.code());
        assertEquals(0.5, inst2.parameter("red", 0.0), 1e-6);
    }

    @Test
    public void testNullParametersInStart() {
        var doc = JsonParser.parseString("""
                {
                  "vdf_version": 1,
                  "id": "null_params_test",
                  "parameters": {
                    "p": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" }
                  },
                  "paths": [],
                  "geometries": [{ "id": "ring", "kind": "ANNULUS", "inner_radius": 1, "outer_radius": 2 }],
                  "materials": [{ "id": "mat", "color": [1, 1, 1, 1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "comp",
                      "role": "CORE",
                      "geometry": "ring",
                      "material": "mat",
                      "activation_seconds": 0,
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "main",
                    "phases": [{ "id": "main", "components": ["comp"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """).getAsJsonObject();

        var def = VdfLoader.load(doc.toString());
        // Must not throw NPE when parameters map is null
        var inst1 = CoreEffectInstance.start(def, (Map<String, Double>) null);
        assertNotNull(inst1);
        assertEquals(1.0, inst1.parameter("p", 0.0), 1e-6);

        var inst2 = CoreEffectInstance.start(def, Model.Vec3.ZERO, (Map<String, Double>) null);
        assertNotNull(inst2);

        // VdfLoader.bind with null also succeeds
        var bound = VdfLoader.bind(def, null);
        assertSame(def, bound);
    }
}
