package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ConditionalExpressionTest {
    private final ParameterLayout layout = ParameterLayout.of(
            Map.of("energy", new Model.ParameterSpec(0, 0, 10, ParameterMutability.RUNTIME)), null, Map.of("energy", 0.0));

    private double eval(String json, double energy) {
        var program = ExpressionCompiler.compileScalar(JsonParser.parseString(json), layout);
        return ExpressionEvaluator.evaluate(program, new double[]{energy}, new double[program.maxStack()]);
    }

    @Test void comparisonsUseNormalizedBooleansAndExactEquality() {
        assertEquals(1, eval("{\"lt\":[{\"parameter\":\"energy\"}, 2]}", 1));
        assertEquals(0, eval("{\"ge\":[{\"parameter\":\"energy\"}, 2]}", 1));
        assertEquals(1, eval("{\"eq\":[0.1, 0.1]}", 0));
        assertEquals(0, eval("{\"eq\":[0.1, 0.10000000000000002]}", 0));
    }

    @Test void selectEvaluatesOnlyChosenBranch() {
        String expression = "{\"select\":{\"condition\":{\"gt\":[{\"parameter\":\"energy\"}, 5]},\"true\":{\"div\":[10,0]},\"false\":7}}";
        assertEquals(7, eval(expression, 3));
        var error = assertThrows(CoreException.class, () -> eval(expression, 8));
        assertEquals("CORE_EXPR_DIV_ZERO", error.code());
    }

    @Test void constantConditionDiscardsUnselectedInvalidBranch() {
        assertEquals(9, eval("{\"select\":{\"condition\":1,\"true\":9,\"false\":{\"sqrt\":-1}}}", 0));
    }

    @Test void branchBytecodeHasCorrectStackAndInstructionBounds() {
        var program = ExpressionCompiler.compileScalar(JsonParser.parseString(
                "{\"select\":{\"condition\":{\"lt\":[{\"parameter\":\"energy\"},5]},\"true\":{\"add\":[1,2]},\"false\":{\"mul\":[3,4]}}}"), layout);
        assertTrue(program.maxStack() >= 2);
        assertTrue(program.opcodes().length <= ExpressionCompiler.MAX_INSTRUCTIONS);
        assertEquals(3, ExpressionEvaluator.evaluate(program, new double[]{2}, new double[program.maxStack()]));
        assertEquals(12, ExpressionEvaluator.evaluate(program, new double[]{7}, new double[program.maxStack()]));
    }
}
