package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Compiles presentation expressions and validates their initial values. */
final class VdfPresentationDecoder {
    private VdfPresentationDecoder() {}
    private static final double[] ZERO_TIME=new double[3];
    static ScalarProgram presentationProgram(JsonElement value, ParameterLayout layout, double fallback) {
        return value==null || value.isJsonPrimitive() ? null : ExpressionCompiler.compileScalarProperty(value,layout,fallback,true);
    }

    static double presentationDefault(JsonElement value, ScalarProgram program, ParameterLayout layout,
            double fallback, double min, double max, String field) {
        double result=program!=null ? ExpressionEvaluator.evaluate(program,layout.defaultValues(),ZERO_TIME,new double[256])
                : value==null ? fallback : numericScalar(value,field);
        boolean legacyUvVector=program==null && (field.startsWith("uv.scale.") || field.startsWith("uv.offset."));
        require(Double.isFinite(result) && (legacyUvVector || result>=min && result<=max),
                "CORE_PRESENTATION_RANGE",field,"Presentation value outside its finite range");
        return result;
    }

    static double numericScalar(JsonElement value,String field) {
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(),"CORE_NUMBER",field,"Expected number or expression");
        return value.getAsDouble();
    }

    static ScalarProgram compileColorChannel(JsonElement elem, String field, ParameterLayout layout, double[] stack) {
        if (elem != null && elem.isJsonObject()) {
            ScalarProgram prog = ExpressionCompiler.compileScalar(elem, layout, true);
            double val = ExpressionEvaluator.evaluate(prog, layout.defaultValues(), ZERO_TIME, stack);
            require(val >= 0 && val <= 1, "CORE_COLOR", field, "Channel must be in [0, 1]");
            return prog;
        }
        double val = numeric(elem, field, 0, 1);
        return ScalarProgram.constant(val);
    }
}
