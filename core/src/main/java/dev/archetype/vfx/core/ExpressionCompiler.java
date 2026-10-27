package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import dev.archetype.vfx.core.expression.ExpressionCompilation;

/** Stable public expression API; parsing, folding and bytecode emission live in the expression package. */
public final class ExpressionCompiler {
    public static final int MAX_DEPTH = ExpressionCompilation.MAX_DEPTH;
    public static final int MAX_INSTRUCTIONS = ExpressionCompilation.MAX_INSTRUCTIONS;

    private ExpressionCompiler() {}

    public static ScalarProgram compileScalar(JsonElement element, ParameterLayout layout) {
        return ExpressionCompilation.compileScalar(element, layout);
    }

    public static ScalarProgram compileScalar(JsonElement element, ParameterLayout layout, boolean allowTime) {
        return ExpressionCompilation.compileScalar(element, layout, allowTime);
    }

    public static VectorProgram compileVector(JsonElement element, ParameterLayout layout) {
        return ExpressionCompilation.compileVector(element, layout);
    }

    public static VectorProgram compileVector(JsonElement element, ParameterLayout layout, boolean allowTime) {
        return ExpressionCompilation.compileVector(element, layout, allowTime);
    }

    public static VectorProgram compileScaleProperty(JsonElement element, ParameterLayout layout) {
        return ExpressionCompilation.compileScaleProperty(element, layout);
    }

    public static VectorProgram compileScaleProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        return ExpressionCompilation.compileScaleProperty(element, layout, allowTime);
    }

    public static VectorProgram compileOffsetProperty(JsonElement element, ParameterLayout layout) {
        return ExpressionCompilation.compileOffsetProperty(element, layout);
    }

    public static VectorProgram compileOffsetProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        return ExpressionCompilation.compileOffsetProperty(element, layout, allowTime);
    }

    public static VectorProgram compileRotationProperty(JsonElement element, ParameterLayout layout) {
        return ExpressionCompilation.compileRotationProperty(element, layout);
    }

    public static VectorProgram compileRotationProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        return ExpressionCompilation.compileRotationProperty(element, layout, allowTime);
    }

    public static ScalarProgram compileScalarProperty(JsonElement element, ParameterLayout layout, double defaultValue) {
        return ExpressionCompilation.compileScalarProperty(element, layout, defaultValue);
    }

    public static ScalarProgram compileScalarProperty(JsonElement element, ParameterLayout layout, double defaultValue, boolean allowTime) {
        return ExpressionCompilation.compileScalarProperty(element, layout, defaultValue, allowTime);
    }

    public static ScalarExpression parseScalar(JsonElement element, ParameterLayout layout, int depth) {
        return ExpressionCompilation.parseScalar(element, layout, depth);
    }

    public static ScalarExpression parseScalar(JsonElement element, ParameterLayout layout, boolean allowTime, int depth) {
        return ExpressionCompilation.parseScalar(element, layout, allowTime, depth);
    }

    public static VectorExpression parseVector(JsonElement element, ParameterLayout layout, int depth) {
        return ExpressionCompilation.parseVector(element, layout, depth);
    }

    public static VectorExpression parseVector(JsonElement element, ParameterLayout layout, boolean allowTime, int depth) {
        return ExpressionCompilation.parseVector(element, layout, allowTime, depth);
    }

    public static ScalarExpression foldConstants(ScalarExpression expr) {
        return ExpressionCompilation.foldConstants(expr);
    }

    public static ScalarProgram emitProgram(ScalarExpression expr) {
        return ExpressionCompilation.emitProgram(expr);
    }

    public static VectorProgram compileVectorAst(VectorExpression ast) {
        return ExpressionCompilation.compileVectorAst(ast);
    }
}
