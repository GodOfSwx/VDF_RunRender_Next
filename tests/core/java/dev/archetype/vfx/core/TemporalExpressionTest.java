package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milestone 1 test suite: Comprehensive validation of mathematical functions,
 * clock variables, domain checks, hierarchical component time evaluation,
 * determinism, and zero-allocation hot path execution.
 */
public class TemporalExpressionTest {

    private ParameterLayout createLayout(Map<String, Model.ParameterSpec> specs, Map<String, Double> defaults) {
        return ParameterLayout.of(specs, null, defaults);
    }

    @Test
    public void testMathOperatorsAndConstants() {
        var layout = createLayout(
                Map.of("x", new Model.ParameterSpec(0.0, -100.0, 100.0, ParameterMutability.RUNTIME),
                       "y", new Model.ParameterSpec(0.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("x", 0.0, "y", 0.0)
        );

        double[] values = new double[]{Math.PI / 6.0, 4.0}; // x = pi/6, y = 4.0
        double[] stack = new double[32];

        // Sin: sin(pi/6) = 0.5
        var sinProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sin\": {\"parameter\": \"x\"}}"), layout);
        assertEquals(0.5, ExpressionEvaluator.evaluate(sinProg, values, stack), 1e-9);

        // Cos: cos(pi/6) = sqrt(3)/2
        var cosProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"cos\": {\"parameter\": \"x\"}}"), layout);
        assertEquals(Math.sqrt(3.0) / 2.0, ExpressionEvaluator.evaluate(cosProg, values, stack), 1e-9);

        // Sqrt: sqrt(4) = 2.0
        var sqrtProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sqrt\": {\"parameter\": \"y\"}}"), layout);
        assertEquals(2.0, ExpressionEvaluator.evaluate(sqrtProg, values, stack), 1e-9);

        // Pow array: pow([4, 1.5]) = 8.0
        var powProg1 = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"pow\": [{\"parameter\": \"y\"}, 1.5]}"), layout);
        assertEquals(8.0, ExpressionEvaluator.evaluate(powProg1, values, stack), 1e-9);

        // Pow object: {"pow": {"base": y, "exponent": 0.5}} = 2.0
        var powProg2 = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"pow\": {\"base\": {\"parameter\": \"y\"}, \"exponent\": 0.5}}"), layout);
        assertEquals(2.0, ExpressionEvaluator.evaluate(powProg2, values, stack), 1e-9);

        // Named constants: PI and TAU
        var piProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"constant\": \"PI\"}"), layout);
        assertTrue(piProg.isConstant());
        assertEquals(Math.PI, piProg.constantValue(), 1e-9);

        var tauProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"constant\": \"TAU\"}"), layout);
        assertTrue(tauProg.isConstant());
        assertEquals(2.0 * Math.PI, tauProg.constantValue(), 1e-9);

        // Floor modulo rules
        var modProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mod\": [{\"parameter\": \"x\"}, {\"parameter\": \"y\"}]}"), layout);
        // mod(7, 3) = 1
        assertEquals(1.0, ExpressionEvaluator.evaluate(modProg, new double[]{7.0, 3.0}, stack), 1e-9);
        // mod(-1, 3) = 2
        assertEquals(2.0, ExpressionEvaluator.evaluate(modProg, new double[]{-1.0, 3.0}, stack), 1e-9);
        // mod(1, -3) = -2
        assertEquals(-2.0, ExpressionEvaluator.evaluate(modProg, new double[]{1.0, -3.0}, stack), 1e-9);
        // mod(-7, -3) = -1
        assertEquals(-1.0, ExpressionEvaluator.evaluate(modProg, new double[]{-7.0, -3.0}, stack), 1e-9);
    }

    @Test
    public void testDomainErrorsAtCompileTime() {
        var layout = createLayout(Map.of(), Map.of());

        // Negative sqrt
        CoreException ex1 = assertThrows(CoreException.class, () ->
                ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sqrt\": -2.0}"), layout));
        assertEquals("CORE_EXPR_SQRT_NEGATIVE", ex1.code());

        // Division by zero in modulo
        CoreException ex2 = assertThrows(CoreException.class, () ->
                ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mod\": [5.0, 0.0]}"), layout));
        assertEquals("CORE_EXPR_DIV_ZERO", ex2.code());

        // Near-zero divisor in modulo
        CoreException ex3 = assertThrows(CoreException.class, () ->
                ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mod\": [5.0, 1e-14]}"), layout));
        assertEquals("CORE_EXPR_DIV_ZERO", ex3.code());

        // Pow resulting in non-finite (e.g. 0 ^ -1)
        CoreException ex4 = assertThrows(CoreException.class, () ->
                ExpressionCompiler.compileScalar(JsonParser.parseString("{\"pow\": [0.0, -1.0]}"), layout));
        assertEquals("CORE_EXPR_NON_FINITE", ex4.code());
    }

    @Test
    public void testDomainErrorsAtRuntime() {
        var layout = createLayout(
                Map.of("a", new Model.ParameterSpec(1.0, -100.0, 100.0, ParameterMutability.RUNTIME),
                       "b", new Model.ParameterSpec(1.0, -100.0, 100.0, ParameterMutability.RUNTIME)),
                Map.of("a", 1.0, "b", 1.0)
        );
        double[] stack = new double[32];

        // Sqrt with negative runtime parameter
        var sqrtProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sqrt\": {\"parameter\": \"a\"}}"), layout);
        CoreException ex1 = assertThrows(CoreException.class, () ->
                ExpressionEvaluator.evaluate(sqrtProg, new double[]{-0.5, 0.0}, stack));
        assertEquals("CORE_EXPR_SQRT_NEGATIVE", ex1.code());

        // Mod with zero runtime divisor
        var modProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mod\": [{\"parameter\": \"a\"}, {\"parameter\": \"b\"}]}"), layout);
        CoreException ex2 = assertThrows(CoreException.class, () ->
                ExpressionEvaluator.evaluate(modProg, new double[]{5.0, 0.0}, stack));
        assertEquals("CORE_EXPR_DIV_ZERO", ex2.code());

        // Pow with non-finite result
        var powProg = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"pow\": [{\"parameter\": \"a\"}, {\"parameter\": \"b\"}]}"), layout);
        CoreException ex3 = assertThrows(CoreException.class, () ->
                ExpressionEvaluator.evaluate(powProg, new double[]{0.0, -2.0}, stack));
        assertEquals("CORE_EXPR_NON_FINITE", ex3.code());
    }

    @Test
    public void testConstantFoldingSafetyRules() {
        var layout = createLayout(
                Map.of("p", new Model.ParameterSpec(5.0, 0.0, 10.0, ParameterMutability.RUNTIME)),
                Map.of("p", 5.0)
        );

        // x * 0 is NOT folded when x is non-constant
        var mulZero = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mul\": [{\"parameter\": \"p\"}, 0.0]}"), layout);
        assertFalse(mulZero.isConstant());
        assertEquals(3, mulZero.opcodes().length);

        // c * 0 IS folded when c is constant
        var constMulZero = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mul\": [5.0, 0.0]}"), layout);
        assertTrue(constMulZero.isConstant());
        assertEquals(0.0, constMulZero.constantValue(), 1e-9);

        // Constant folding of sin, cos, mod
        var foldedSin = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"sin\": 0.0}"), layout);
        assertTrue(foldedSin.isConstant());
        assertEquals(0.0, foldedSin.constantValue(), 1e-9);

        var foldedCos = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"cos\": 0.0}"), layout);
        assertTrue(foldedCos.isConstant());
        assertEquals(1.0, foldedCos.constantValue(), 1e-9);

        var foldedMod = ExpressionCompiler.compileScalar(JsonParser.parseString("{\"mod\": [10.0, 3.0]}"), layout);
        assertTrue(foldedMod.isConstant());
        assertEquals(1.0, foldedMod.constantValue(), 1e-9);
    }

    @Test
    public void testTimeVariableDisallowedContexts() {
        var layout = createLayout(Map.of(), Map.of());

        // Disallowed compileScalar call (allowTime = false)
        CoreException ex1 = assertThrows(CoreException.class, () ->
                ExpressionCompiler.compileScalar(JsonParser.parseString("{\"time\": \"EFFECT_TIME\"}"), layout, false));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", ex1.code());

        // Disallowed in emission.rate_per_second
        String vdfRateTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_rate",
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": { "time": "EFFECT_TIME" },
                      "element_lifetime_seconds": 1.0
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exRate = assertThrows(CoreException.class, () -> VdfLoader.load(vdfRateTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exRate.code());

        // Disallowed in emission.element_lifetime_seconds
        String vdfLifetimeTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_lifetime",
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": 0,
                      "element_lifetime_seconds": { "add": [1.0, { "time": "PHASE_TIME" }] }
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exLife = assertThrows(CoreException.class, () -> VdfLoader.load(vdfLifetimeTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exLife.code());

        // Disallowed in transition trigger seconds
        String vdfTransTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_trans",
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p1",
                    "phases": [
                      { "id": "p1", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } },
                      { "id": "p2", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }
                    ],
                    "transitions": [{
                      "id": "t1", "from": "p1", "to": "p2",
                      "trigger": { "kind": "TIME_REACHED", "seconds": { "time": "ELEMENT_AGE" } }
                    }]
                  }
                }
                """;
        CoreException exTrans = assertThrows(CoreException.class, () -> VdfLoader.load(vdfTransTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exTrans.code());

        // Disallowed in legacy parameter divisor inside rate_per_second
        String vdfRateDivisorTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_rate_divisor",
                  "parameters": { "p": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" } },
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": { "parameter": "p", "divisor": { "time": "EFFECT_TIME" } },
                      "element_lifetime_seconds": 5.0
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exRateDiv = assertThrows(CoreException.class, () -> VdfLoader.load(vdfRateDivisorTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exRateDiv.code());

        // Disallowed in structural parameter divisor inside rate_per_second
        String vdfRateStructuralDivisorTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_rate_structural_divisor",
                  "parameters": { "p": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "STRUCTURAL" } },
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": { "parameter": "p", "divisor": { "time": "EFFECT_TIME" } },
                      "element_lifetime_seconds": 5.0
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exRateStruct = assertThrows(CoreException.class, () -> VdfLoader.load(vdfRateStructuralDivisorTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exRateStruct.code());

        // Structural parameter in scale with temporal divisor (forbidden as structural is evaluated at load time)
        String vdfStructuralScaleTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_structural_scale_time",
                  "parameters": { "p": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "STRUCTURAL" } },
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "scale": { "parameter": "p", "divisor": { "time": "EFFECT_TIME" } },
                    "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exStructScale = assertThrows(CoreException.class, () -> VdfLoader.load(vdfStructuralScaleTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exStructScale.code());

        // Disallowed in deeply nested expression inside element_lifetime_seconds
        String vdfDeepNestedTime = """
                {
                  "vdf_version": 1,
                  "id": "test:forbidden_deep_nested",
                  "parameters": { "p": { "default": 1.0, "min": 0.0, "max": 10.0, "mutability": "RUNTIME" } },
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "activation_seconds": 0,
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": 0,
                      "element_lifetime_seconds": { "add": [1.0, { "mul": [2.0, { "parameter": "p", "divisor": { "time": "PHASE_TIME" } }] }] }
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        CoreException exDeep = assertThrows(CoreException.class, () -> VdfLoader.load(vdfDeepNestedTime));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED", exDeep.code());
    }

    @Test
    public void testParentChildTimeIsolation() {
        // Parent component starts at activation 0.0s
        // Child component starts at activation 1.0s
        // Both use ELEMENT_AGE in offset
        String json = """
                {
                  "vdf_version": 1,
                  "id": "test:parent_child_time",
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [
                    {
                      "id": "parent",
                      "role": "CORE",
                      "geometry": "g",
                      "material": "m",
                      "activation_seconds": 0.0,
                      "offset": { "vec3": [{ "time": "ELEMENT_AGE" }, 0.0, 0.0] },
                      "scale": { "vec3": [{ "add": [1.0, { "time": "ELEMENT_AGE" }] }, 1.0, 1.0] },
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    },
                    {
                      "id": "child",
                      "parent": "parent",
                      "role": "SECONDARY",
                      "geometry": "g",
                      "material": "m",
                      "activation_seconds": 1.0,
                      "offset": { "vec3": [0.0, { "time": "ELEMENT_AGE" }, 0.0] },
                      "scale": { "vec3": [1.0, { "add": [1.0, { "time": "ELEMENT_AGE" }] }, 1.0] },
                      "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                      "drivers": []
                    }
                  ],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["parent", "child"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;

        var def = VdfLoader.load(json);
        var inst = CoreEffectInstance.start(def);
        var fb = inst.newFrameBuffer();

        // Advance 1.5 seconds:
        // phaseTime = 1.5s
        // Parent: activation = 0.0s -> age = 1.5s
        // Child: activation = 1.0s -> age = 0.5s
        inst.advance(1.5);
        inst.snapshotInto(fb);

        assertEquals(2, fb.count);

        int parentIdx = -1, childIdx = -1;
        for (int i = 0; i < fb.count; i++) {
            if ("parent".equals(fb.ids[i])) parentIdx = i;
            if ("child".equals(fb.ids[i])) childIdx = i;
        }
        assertTrue(parentIdx >= 0 && childIdx >= 0);

        // Parent offset X should be parent age = 1.5
        assertEquals(1.5, fb.x[parentIdx], 1e-9);
        assertEquals(0.0, fb.y[parentIdx], 1e-9);
        // Parent scale X should be 1.0 + parent age = 2.5
        assertEquals(2.5, fb.scaleX[parentIdx], 1e-9);

        // Child inherits parent position (1.5) on X and has child age (0.5) on Y
        assertEquals(1.5, fb.x[childIdx], 1e-9);
        assertEquals(0.5, fb.y[childIdx], 1e-9);
        // Child scale Y should be 1.0 + child age = 1.5
        assertEquals(1.5, fb.scaleY[childIdx], 1e-9);
    }

    @Test
    public void testDeterminismStepParity() throws Exception {
        String json = Files.readString(Path.of("examples/temporal_pulse.vdf.json"));
        var def = VdfLoader.load(json);

        // Single step of 0.5s
        var instSingle = CoreEffectInstance.start(def);
        var fbSingle = instSingle.newFrameBuffer();
        instSingle.advance(0.5);
        instSingle.snapshotInto(fbSingle);

        // 50 micro-steps of 0.01s (50 * 0.01 = 0.5s)
        var instMulti = CoreEffectInstance.start(def);
        var fbMulti = instMulti.newFrameBuffer();
        for (int i = 0; i < 50; i++) {
            instMulti.advance(0.01);
        }
        instMulti.snapshotInto(fbMulti);

        assertEquals(fbSingle.count, fbMulti.count);
        for (int i = 0; i < fbSingle.count; i++) {
            assertEquals(fbSingle.ids[i], fbMulti.ids[i]);
            assertEquals(fbSingle.states[i], fbMulti.states[i]);
            assertEquals(fbSingle.age[i], fbMulti.age[i], 1e-9);
            assertEquals(fbSingle.x[i], fbMulti.x[i], 1e-9);
            assertEquals(fbSingle.y[i], fbMulti.y[i], 1e-9);
            assertEquals(fbSingle.z[i], fbMulti.z[i], 1e-9);
            assertEquals(fbSingle.scaleX[i], fbMulti.scaleX[i], 1e-9);
            assertEquals(fbSingle.scaleY[i], fbMulti.scaleY[i], 1e-9);
            assertEquals(fbSingle.scaleZ[i], fbMulti.scaleZ[i], 1e-9);
            assertEquals(fbSingle.colorR[i], fbMulti.colorR[i], 1e-9);
            assertEquals(fbSingle.opacity[i], fbMulti.opacity[i], 1e-9);
            assertEquals(fbSingle.dissolve[i], fbMulti.dissolve[i], 1e-9);
        }
    }

    @Test
    public void testZeroAllocationHotPathWithTemporalExpressions() throws Exception {
        String json = Files.readString(Path.of("examples/temporal_pulse.vdf.json"));
        var raw = JsonParser.parseString(json).getAsJsonObject();
        raw.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds", 100000);
        var def = VdfLoader.load(raw.toString());
        var inst = CoreEffectInstance.start(def);
        var fb = inst.newFrameBuffer();

        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation tracking is unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);

        long id = Thread.currentThread().threadId();

        // Coverage instrumentation can defer optional record type loading until C2 compilation.
        // Establish a bounded steady state; persistent allocations still fail this exact-zero gate.
        int quietBatches=0;
        for(int batch=0;batch<20&&quietBatches<3;batch++) {
            long before=bean.getThreadAllocatedBytes(id);
            for(int i=0;i<50000;i++) { inst.advance(.001);inst.snapshotInto(fb); }
            quietBatches=bean.getThreadAllocatedBytes(id)==before?quietBatches+1:0;
        }
        assertEquals(3,quietBatches,"Temporal evaluation must reach allocation-free steady state");

        long startBytes = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 50000; i++) {
            inst.advance(0.001);
            inst.snapshotInto(fb);
        }
        long allocated = bean.getThreadAllocatedBytes(id) - startBytes;

        assertTrue(startBytes >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, allocated, "advance() + snapshotInto() must have zero heap allocation during steady-state temporal expression evaluation");
    }

    @Test
    public void testModPrecisionAndLargeFiniteInputs() {
        var layout = createLayout(
                Map.of("a", new Model.ParameterSpec(0.0, -1e308, 1e308, ParameterMutability.RUNTIME),
                       "b", new Model.ParameterSpec(1.0, -1.0, 1.0, ParameterMutability.RUNTIME)),
                Map.of("a", 1e308, "b", 1e-12)
        );

        var modProg = ExpressionCompiler.compileScalar(JsonParser.parseString("""
                { "mod": [{ "parameter": "a" }, { "parameter": "b" }] }
                """), layout);

        double[] stack = new double[64];

        // 1. Large positive dividend and small positive divisor: 1e308 % 1e-12
        double res1 = ExpressionEvaluator.evaluate(modProg, new double[]{1e308, 1e-12}, stack);
        assertTrue(Double.isFinite(res1), "Result must be finite");
        assertTrue(res1 >= 0.0 && res1 < 1e-12, "Result must be in [0, 1e-12): " + res1);

        // 2. Large negative dividend and small positive divisor: -1e308 % 1e-12
        double res2 = ExpressionEvaluator.evaluate(modProg, new double[]{-1e308, 1e-12}, stack);
        assertTrue(Double.isFinite(res2), "Result must be finite");
        assertTrue(res2 >= 0.0 && res2 < 1e-12, "Result must be in [0, 1e-12): " + res2);

        // 3. Large positive dividend and small negative divisor: 1e308 % -1e-12
        double res3 = ExpressionEvaluator.evaluate(modProg, new double[]{1e308, -1e-12}, stack);
        assertTrue(Double.isFinite(res3), "Result must be finite");
        assertTrue(res3 <= 0.0 && res3 > -1e-12, "Result must be in (-1e-12, 0]: " + res3);

        // 4. Large negative dividend and small negative divisor: -1e308 % -1e-12
        double res4 = ExpressionEvaluator.evaluate(modProg, new double[]{-1e308, -1e-12}, stack);
        assertTrue(Double.isFinite(res4), "Result must be finite");
        assertTrue(res4 <= 0.0 && res4 > -1e-12, "Result must be in (-1e-12, 0]: " + res4);

        // 5. Constant folding test for 1e308 % 1e-12
        var foldedProg = ExpressionCompiler.compileScalar(JsonParser.parseString("""
                { "mod": [1e308, 1e-12] }
                """), layout);
        assertTrue(foldedProg.isConstant(), "Must be folded to constant");
        double foldedVal = foldedProg.constantValue();
        assertTrue(Double.isFinite(foldedVal), "Folded constant must be finite");
        assertEquals(res1, foldedVal, 1e-20, "Folded constant must match runtime evaluation");
    }

    @Test
    public void testTemporalExpressionRequiresIrV2AndCapabilities() throws Exception {
        // VDF with only sin(EFFECT_TIME) in scale, LINEAR path, and no other v2 feature
        String jsonWithTemporalScale = """
                {
                  "vdf_version": 1,
                  "id": "test:temporal_scale_ir_v2",
                  "paths": [
                    { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
                  ],
                  "geometries": [{ "id": "g0", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m0", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c0", "role": "CORE", "geometry": "g0", "material": "m0", "path": "p0",
                    "activation_seconds": 0,
                    "scale": { "vec3": [{ "add": [1.0, { "sin": { "time": "EFFECT_TIME" } }] }, 1.0, 1.0] },
                    "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 5.0 },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "p",
                    "phases": [{ "id": "p", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;

        Model.Definition def = VdfLoader.load(jsonWithTemporalScale);
        assertNotNull(def);

        // 1. toIrJson must export irVersion 2
        String irJson = CoreCompiler.toIrJson(def);
        var parsedIr = JsonParser.parseString(irJson).getAsJsonObject();
        assertEquals(2, parsedIr.get("irVersion").getAsInt(),
                "VDF with temporal sin() scale expression must mandate IR version 2");

        // 2. analyze against neoforge-runtime-v1 (irVersion: 1) must report ir:v2 UNSUPPORTED and expression:c0:temporal UNSUPPORTED
        var targetV1 = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/neoforge-runtime-v1.capabilities.json")));
        var entriesV1 = CoreCompiler.analyze(def, targetV1);
        boolean hasIrV2Unsupported = entriesV1.stream().anyMatch(e ->
                "ir:v2".equals(e.feature()) && "UNSUPPORTED".equals(e.status()));
        assertTrue(hasIrV2Unsupported, "Must report ir:v2 UNSUPPORTED against IR v1 target");
        boolean hasTemporalUnsupportedV1 = entriesV1.stream().anyMatch(e ->
                "expression:c0:temporal".equals(e.feature()) && "UNSUPPORTED".equals(e.status()));
        assertTrue(hasTemporalUnsupportedV1, "Must report expression:c0:temporal UNSUPPORTED against IR v1 target without temporalExpressions capability");

        // 3. analyze against vdf-runrender-0.4 (irVersion: 2, but temporalExpressions: false)
        // must NOT report ir:v2 UNSUPPORTED, but MUST report expression:c0:temporal UNSUPPORTED
        var targetV04 = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.4.capabilities.json")));
        var entriesV04 = CoreCompiler.analyze(def, targetV04);
        boolean v04HasIrV2 = entriesV04.stream().anyMatch(e -> "ir:v2".equals(e.feature()));
        assertFalse(v04HasIrV2, "vdf-runrender-0.4 declares irVersion 2 so ir:v2 must not be UNSUPPORTED");
        boolean v04HasTemporalUnsupported = entriesV04.stream().anyMatch(e ->
                "expression:c0:temporal".equals(e.feature()) && "UNSUPPORTED".equals(e.status()));
        assertTrue(v04HasTemporalUnsupported, "vdf-runrender-0.4 lacks temporalExpressions capability, so expression:c0:temporal must be UNSUPPORTED");

        // 4. analyze against vdf-runrender-0.5 (irVersion: 2 and temporalExpressions: true) must report neither
        var targetV05 = CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        var entriesV05 = CoreCompiler.analyze(def, targetV05);
        boolean hasIrV2InV05 = entriesV05.stream().anyMatch(e -> "ir:v2".equals(e.feature()));
        assertFalse(hasIrV2InV05, "Must not report ir:v2 error against IR v2 target");
        boolean hasTemporalInV05 = entriesV05.stream().anyMatch(e -> e.feature().startsWith("expression:"));
        assertFalse(hasTemporalInV05, "Must not report expression capability errors against target with temporalExpressions=true");

        // 4. Contrast: VDF with constant scale [1, 1, 1] must retain IR version 1
        String jsonConstantScale = jsonWithTemporalScale.replace(
                "\"scale\": { \"vec3\": [{ \"add\": [1.0, { \"sin\": { \"time\": \"EFFECT_TIME\" } }] }, 1.0, 1.0] },",
                "\"scale\": [1.0, 1.0, 1.0],"
        );
        Model.Definition defConst = VdfLoader.load(jsonConstantScale);
        String irConst = CoreCompiler.toIrJson(defConst);
        var parsedIrConst = JsonParser.parseString(irConst).getAsJsonObject();
        assertEquals(1, parsedIrConst.get("irVersion").getAsInt(),
                "VDF with static constant scale must retain IR version 1");

        var entriesConst = CoreCompiler.analyze(defConst, targetV1);
        boolean constHasIrV2 = entriesConst.stream().anyMatch(e -> "ir:v2".equals(e.feature()));
        assertFalse(constHasIrV2, "Constant scale VDF must not report ir:v2 UNSUPPORTED");

        String foldedMathJson = jsonWithTemporalScale.replace(
                "\"scale\": { \"vec3\": [{ \"add\": [1.0, { \"sin\": { \"time\": \"EFFECT_TIME\" } }] }, 1.0, 1.0] },",
                "\"scale\": { \"vec3\": [{ \"add\": [1.0, { \"sin\": 0.0 }] }, 1.0, 1.0] },"
        );
        Model.Definition defFoldedMath = VdfLoader.load(foldedMathJson);
        String foldedMathIr = CoreCompiler.toIrJson(defFoldedMath);
        assertEquals(2, JsonParser.parseString(foldedMathIr).getAsJsonObject().get("irVersion").getAsInt(),
                "Constant-folded extended math must remain IR v2 while the expression syntax is preserved in IR");
        assertTrue(foldedMathIr.contains("\"sin\""), "Export keeps authored expression syntax");
        assertTrue(CoreCompiler.analyze(defFoldedMath, targetV1).stream()
                        .anyMatch(e -> "expression:extended-math".equals(e.feature()) && "UNSUPPORTED".equals(e.status())),
                "A target without temporalExpressions must reject preserved constant math syntax");
    }

    @Test
    public void testStructuralLegacyDivisorExpressionIsEvaluated() {
        String vdf = """
                {
                  "vdf_version": 1,
                  "id": "test:structural_expression_divisor",
                  "parameters": { "p": { "default": 4.0, "min": 0.0, "max": 10.0, "mutability": "STRUCTURAL" } },
                  "paths": [],
                  "geometries": [{ "id": "g", "kind": "BILLBOARD", "width": 1, "height": 1 }],
                  "materials": [{ "id": "m", "color": [1, 1, 1, 1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }],
                  "components": [{
                    "id": "c", "role": "CORE", "geometry": "g", "material": "m",
                    "emission": {
                      "burst_count": 1,
                      "rate_per_second": { "parameter": "p", "divisor": { "constant": 2.0 } },
                      "element_lifetime_seconds": 5.0
                    },
                    "drivers": []
                  }],
                  "composition": {
                    "initial_phase": "phase",
                    "phases": [{ "id": "phase", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
                    "transitions": []
                  }
                }
                """;
        var definition = VdfLoader.load(vdf);
        var rateProgram = definition.components().get("c").emission().rateProgram();
        assertTrue(rateProgram.isConstant());
        assertEquals(2.0, rateProgram.constantValue(), 1e-9,
                "Structural parameter folding must apply expression-object divisors");
    }
}
