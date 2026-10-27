package dev.archetype.vfx.core.expression;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;

/**
 * Parser, validator, constant folder, and compiler for Scalar and Vector parameter expressions.
 */
public final class ExpressionCompilation {
    public static final int MAX_DEPTH = 32;
    public static final int MAX_INSTRUCTIONS = 256;

    private ExpressionCompilation() {}

    /**
     * Parses a scalar expression from JSON, validates depth and references,
     * applies constant folding and identity optimizations, and compiles to a ScalarProgram.
     */
    public static ScalarProgram compileScalar(JsonElement element, ParameterLayout layout) {
        return compileScalar(element, layout, true);
    }

    public static ScalarProgram compileScalar(JsonElement element, ParameterLayout layout, boolean allowTime) {
        ScalarExpression ast = parseScalar(element, layout, allowTime, 0);
        ScalarExpression optimized = foldConstants(ast);
        return emitProgram(optimized);
    }

    /**
     * Parses a vector expression from JSON and compiles to a VectorProgram.
     */
    public static VectorProgram compileVector(JsonElement element, ParameterLayout layout) {
        return compileVector(element, layout, true);
    }

    public static VectorProgram compileVector(JsonElement element, ParameterLayout layout, boolean allowTime) {
        VectorExpression ast = parseVector(element, layout, allowTime, 0);
        return compileVectorAst(ast);
    }

    public static VectorProgram compileScaleProperty(JsonElement element, ParameterLayout layout) {
        return compileScaleProperty(element, layout, true);
    }

    public static VectorProgram compileScaleProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        if (element == null || element.isJsonNull()) {
            return VectorProgram.constant(new Model.Vec3(1, 1, 1));
        }
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            double s = element.getAsDouble();
            return VectorProgram.constant(new Model.Vec3(s, s, s));
        }
        if (!isVectorExpression(element)) {
            ScalarProgram sProg = compileScalar(element, layout, allowTime);
            return new VectorProgram(sProg, sProg, sProg, false);
        }
        return compileVector(element, layout, allowTime);
    }

    private static boolean isVectorExpression(JsonElement element) {
        if (element == null || (!element.isJsonObject() && !element.isJsonArray())) {
            return false;
        }
        if (element.isJsonArray()) {
            return element.getAsJsonArray().size() == 3;
        }
        JsonObject obj = element.getAsJsonObject();
        if (obj.has("vec3") || obj.has("normalize")) {
            return true;
        }
        if (obj.has("scale")) {
            return obj.get("scale").isJsonObject() && obj.getAsJsonObject("scale").has("vector");
        }
        for (String op : new String[]{"add", "sub", "subtract", "mul", "multiply"}) {
            if (obj.has(op)) {
                JsonElement v = obj.get(op);
                if (v.isJsonArray()) {
                    JsonArray arr = v.getAsJsonArray();
                    if (!arr.isEmpty()) {
                        return isVectorExpression(arr.get(0));
                    }
                }
            }
        }
        if (obj.has("lerp")) {
            JsonElement lo = obj.get("lerp");
            if (lo.isJsonObject() && lo.getAsJsonObject().has("a")) {
                return isVectorExpression(lo.getAsJsonObject().get("a"));
            }
        }
        return false;
    }

    public static VectorProgram compileOffsetProperty(JsonElement element, ParameterLayout layout) {
        return compileOffsetProperty(element, layout, true);
    }

    public static VectorProgram compileOffsetProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        if (element == null || element.isJsonNull()) {
            return VectorProgram.constant(Model.Vec3.ZERO);
        }
        return compileVector(element, layout, allowTime);
    }

    public static VectorProgram compileRotationProperty(JsonElement element, ParameterLayout layout) {
        return compileRotationProperty(element, layout, true);
    }

    public static VectorProgram compileRotationProperty(JsonElement element, ParameterLayout layout, boolean allowTime) {
        if (element == null || element.isJsonNull()) {
            return VectorProgram.constant(Model.Vec3.ZERO);
        }
        return compileVector(element, layout, allowTime);
    }

    public static ScalarProgram compileScalarProperty(JsonElement element, ParameterLayout layout, double defaultValue) {
        return compileScalarProperty(element, layout, defaultValue, true);
    }

    public static ScalarProgram compileScalarProperty(JsonElement element, ParameterLayout layout, double defaultValue, boolean allowTime) {
        if (element == null || element.isJsonNull()) {
            return ScalarProgram.constant(defaultValue);
        }
        return compileScalar(element, layout, allowTime);
    }

    // =========================================================================
    // Scalar Parsing
    // =========================================================================

    public static ScalarExpression parseScalar(JsonElement element, ParameterLayout layout, int depth) {
        return parseScalar(element, layout, true, depth);
    }

    public static ScalarExpression parseScalar(JsonElement element, ParameterLayout layout, boolean allowTime, int depth) {
        if (depth > MAX_DEPTH) {
            throw new CoreException("CORE_JSON_DEPTH", "expression", "Expression JSON nesting limit (32) exceeded");
        }
        if (element == null || element.isJsonNull()) {
            throw new CoreException("CORE_EXPR_SYNTAX", "expression", "Expression element cannot be null");
        }

        // Primitive number: constant
        if (element.isJsonPrimitive()) {
            JsonPrimitive prim = element.getAsJsonPrimitive();
            if (prim.isNumber()) {
                double val = prim.getAsDouble();
                if (!Double.isFinite(val)) {
                    throw new CoreException("CORE_EXPR_NON_FINITE", "constant", "Constant number must be finite: " + val);
                }
                return new ScalarExpression.Constant(val);
            }
            throw new CoreException("CORE_EXPR_SYNTAX", "expression", "Expected numeric constant or expression object");
        }

        if (!element.isJsonObject()) {
            throw new CoreException("CORE_EXPR_SYNTAX", "expression", "Expected JSON object or number for expression");
        }

        JsonObject obj = element.getAsJsonObject();

        // 1. Direct parameter reference: { "parameter": "name" } or legacy syntax
        if (obj.has("parameter")) {
            return parseLegacyOrParameter(obj, layout, allowTime, depth);
        }

        // 2. Explicit constant: { "constant": 1.25 } or { "constant": "PI" } or { "constant": "TAU" }
        if (obj.has("constant")) {
            JsonElement cElem = obj.get("constant");
            if (cElem.isJsonPrimitive()) {
                JsonPrimitive cp = cElem.getAsJsonPrimitive();
                if (cp.isNumber()) {
                    double c = cp.getAsDouble();
                    if (!Double.isFinite(c)) {
                        throw new CoreException("CORE_EXPR_NON_FINITE", "constant", "Constant number must be finite: " + c);
                    }
                    return new ScalarExpression.Constant(c);
                } else if (cp.isString()) {
                    String s = cp.getAsString().trim().toUpperCase(Locale.ROOT);
                    if ("PI".equals(s)) return new ScalarExpression.Constant(Math.PI);
                    if ("TAU".equals(s)) return new ScalarExpression.Constant(2.0 * Math.PI);
                    throw new CoreException("CORE_EXPR_SYNTAX", "constant", "Unrecognized named constant: " + cp.getAsString());
                }
            }
            throw new CoreException("CORE_EXPR_SYNTAX", "constant", "Expected numeric or named constant in 'constant'");
        }

        // 3. Time variable: { "time": "EFFECT_TIME" | "PHASE_TIME" | "ELEMENT_AGE" } or { "clock": ... }
        if (obj.has("time") || obj.has("clock")) {
            if (!allowTime) {
                throw new CoreException("CORE_EXPR_TIME_NOT_ALLOWED", "time",
                        "Time variables (EFFECT_TIME, PHASE_TIME, ELEMENT_AGE) are not allowed in this expression context");
            }
            String key = obj.has("time") ? "time" : "clock";
            String clockName = obj.get(key).getAsString().trim().toUpperCase(Locale.ROOT);
            Model.Clock clock;
            try {
                clock = Model.Clock.valueOf(clockName);
            } catch (IllegalArgumentException e) {
                throw new CoreException("CORE_EXPR_UNKNOWN_CLOCK", clockName,
                        "Unknown clock variable: " + clockName + ". Expected EFFECT_TIME, PHASE_TIME, or ELEMENT_AGE");
            }
            return new ScalarExpression.Time(clock);
        }

        for(var function:ProceduralMath.Function.values()) {
            String name=function.name().toLowerCase(Locale.ROOT);
            if(obj.has(name)) {
                JsonArray values=requireArray(obj,name,function.arity);
                var arguments=new ArrayList<ScalarExpression>();
                for(var value:values)arguments.add(parseScalar(value,layout,allowTime,depth+1));
                return new ScalarExpression.Procedural(function,arguments);
            }
        }

        // 4. Binary & unary operators
        if (obj.has("add")) {
            JsonArray arr = requireArray(obj, "add", 2);
            return new ScalarExpression.Add(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("sub") || obj.has("subtract")) {
            String key = obj.has("sub") ? "sub" : "subtract";
            JsonArray arr = requireArray(obj, key, 2);
            return new ScalarExpression.Subtract(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("mul") || obj.has("multiply")) {
            String key = obj.has("mul") ? "mul" : "multiply";
            JsonArray arr = requireArray(obj, key, 2);
            return new ScalarExpression.Multiply(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("div") || obj.has("divide")) {
            String key = obj.has("div") ? "div" : "divide";
            JsonArray arr = requireArray(obj, key, 2);
            return new ScalarExpression.Divide(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("neg") || obj.has("negate")) {
            String key = obj.has("neg") ? "neg" : "negate";
            return new ScalarExpression.Negate(parseScalar(obj.get(key), layout, allowTime, depth + 1));
        }
        if (obj.has("abs") || obj.has("absolute")) {
            String key = obj.has("abs") ? "abs" : "absolute";
            return new ScalarExpression.Abs(parseScalar(obj.get(key), layout, allowTime, depth + 1));
        }
        if (obj.has("min")) {
            JsonArray arr = requireArray(obj, "min", 2);
            return new ScalarExpression.Min(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("max")) {
            JsonArray arr = requireArray(obj, "max", 2);
            return new ScalarExpression.Max(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("clamp")) {
            JsonElement clampElem = obj.get("clamp");
            if (clampElem.isJsonObject()) {
                JsonObject co = clampElem.getAsJsonObject();
                return new ScalarExpression.Clamp(
                        parseScalar(co.get("value"), layout, allowTime, depth + 1),
                        parseScalar(co.get("min"), layout, allowTime, depth + 1),
                        parseScalar(co.get("max"), layout, allowTime, depth + 1)
                );
            }
            throw new CoreException("CORE_EXPR_SYNTAX", "clamp", "Clamp requires object with 'value', 'min', 'max'");
        }
        if (obj.has("remap")) {
            JsonObject ro = obj.getAsJsonObject("remap");
            ScalarExpression val = parseScalar(ro.get("value"), layout, allowTime, depth + 1);
            ScalarExpression inMin = parseScalar(ro.get("in_min"), layout, allowTime, depth + 1);
            ScalarExpression inMax = parseScalar(ro.get("in_max"), layout, allowTime, depth + 1);
            ScalarExpression outMin = parseScalar(ro.get("out_min"), layout, allowTime, depth + 1);
            ScalarExpression outMax = parseScalar(ro.get("out_max"), layout, allowTime, depth + 1);
            boolean clamp = !ro.has("clamp") || ro.get("clamp").getAsBoolean();
            return new ScalarExpression.Remap(val, inMin, inMax, outMin, outMax, clamp);
        }
        if (obj.has("lerp")) {
            JsonObject lo = obj.getAsJsonObject("lerp");
            ScalarExpression a = parseScalar(lo.get("a"), layout, allowTime, depth + 1);
            ScalarExpression b = parseScalar(lo.get("b"), layout, allowTime, depth + 1);
            ScalarExpression t = parseScalar(lo.get("t"), layout, allowTime, depth + 1);
            return new ScalarExpression.Lerp(a, b, t);
        }
        if (obj.has("smoothstep")) {
            JsonObject so = obj.getAsJsonObject("smoothstep");
            ScalarExpression edge0 = parseScalar(so.get("edge0"), layout, allowTime, depth + 1);
            ScalarExpression edge1 = parseScalar(so.get("edge1"), layout, allowTime, depth + 1);
            ScalarExpression val = parseScalar(so.get("value"), layout, allowTime, depth + 1);
            return new ScalarExpression.Smoothstep(edge0, edge1, val);
        }
        if (obj.has("sin")) {
            return new ScalarExpression.Sin(parseScalar(obj.get("sin"), layout, allowTime, depth + 1));
        }
        if (obj.has("cos")) {
            return new ScalarExpression.Cos(parseScalar(obj.get("cos"), layout, allowTime, depth + 1));
        }
        if (obj.has("sqrt")) {
            return new ScalarExpression.Sqrt(parseScalar(obj.get("sqrt"), layout, allowTime, depth + 1));
        }
        if (obj.has("pow") || obj.has("power")) {
            String key = obj.has("pow") ? "pow" : "power";
            JsonElement pe = obj.get(key);
            if (pe.isJsonArray()) {
                JsonArray arr = pe.getAsJsonArray();
                if (arr.size() != 2) {
                    throw new CoreException("CORE_EXPR_SYNTAX", key, "'" + key + "' array must have 2 elements [base, exponent]");
                }
                return new ScalarExpression.Pow(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
            } else if (pe.isJsonObject()) {
                JsonObject po = pe.getAsJsonObject();
                if (!po.has("base") || !po.has("exponent")) {
                    throw new CoreException("CORE_EXPR_SYNTAX", key, "'" + key + "' object requires 'base' and 'exponent'");
                }
                return new ScalarExpression.Pow(parseScalar(po.get("base"), layout, allowTime, depth + 1), parseScalar(po.get("exponent"), layout, allowTime, depth + 1));
            }
            throw new CoreException("CORE_EXPR_SYNTAX", key, "'" + key + "' requires array or object");
        }
        if (obj.has("mod") || obj.has("modulo")) {
            String key = obj.has("mod") ? "mod" : "modulo";
            JsonArray arr = requireArray(obj, key, 2);
            return new ScalarExpression.Mod(parseScalar(arr.get(0), layout, allowTime, depth + 1), parseScalar(arr.get(1), layout, allowTime, depth + 1));
        }

        for (var cmp : List.of(Map.entry("lt", ScalarExpression.Comparison.LT), Map.entry("le", ScalarExpression.Comparison.LE),
                Map.entry("gt", ScalarExpression.Comparison.GT), Map.entry("ge", ScalarExpression.Comparison.GE), Map.entry("eq", ScalarExpression.Comparison.EQ))) {
            if (obj.has(cmp.getKey())) {
                JsonArray args = requireArray(obj, cmp.getKey(), 2);
                return new ScalarExpression.Compare(cmp.getValue(), parseScalar(args.get(0), layout, allowTime, depth + 1), parseScalar(args.get(1), layout, allowTime, depth + 1));
            }
        }
        if (obj.has("select")) {
            JsonElement selectElement = obj.get("select");
            if (!selectElement.isJsonObject())
                throw new CoreException("CORE_EXPR_SYNTAX", "select", "Select requires an object with condition, true, and false expressions");
            JsonObject s = selectElement.getAsJsonObject();
            if (!s.has("condition") || !s.has("true") || !s.has("false"))
                throw new CoreException("CORE_EXPR_SYNTAX", "select", "Select requires condition, true, and false expressions");
            return new ScalarExpression.Select(parseScalar(s.get("condition"), layout, allowTime, depth + 1),
                    parseScalar(s.get("true"), layout, allowTime, depth + 1), parseScalar(s.get("false"), layout, allowTime, depth + 1));
        }

        throw new CoreException("CORE_EXPR_SYNTAX", "expression", "Unrecognized expression operator in: " + obj);
    }

    /**
     * Translates legacy parameter objects:
     * { "parameter": "name", "factor": 2, "divisor": "speed", "offset": 1, "min": 0, "max": 10, "clamp": [min, max] }
     * into unified ScalarExpression AST.
     */
    private static ScalarExpression parseLegacyOrParameter(JsonObject obj, ParameterLayout layout, boolean allowTime, int depth) {
        String name = obj.get("parameter").getAsString();
        int slot = layout.indexOf(name);
        if (slot < 0) {
            throw new CoreException("CORE_EXPR_UNKNOWN_PARAM", name, "Unknown parameter: " + name);
        }
        ScalarExpression current = new ScalarExpression.Parameter(name, slot);

        if (obj.has("factor")) {
            double f = obj.get("factor").getAsDouble();
            if (f != 1.0) {
                current = new ScalarExpression.Multiply(current, new ScalarExpression.Constant(f));
            }
        }
        if (obj.has("divisor")) {
            JsonElement divElem = obj.get("divisor");
            ScalarExpression divExpr;
            if (divElem.isJsonPrimitive() && divElem.getAsJsonPrimitive().isString()) {
                String divName = divElem.getAsString();
                int divSlot = layout.indexOf(divName);
                if (divSlot < 0) {
                    throw new CoreException("CORE_EXPR_UNKNOWN_PARAM", divName, "Unknown divisor parameter: " + divName);
                }
                divExpr = new ScalarExpression.Parameter(divName, divSlot);
            } else {
                divExpr = parseScalar(divElem, layout, allowTime, depth + 1);
            }
            current = new ScalarExpression.Divide(current, divExpr);
        }
        if (obj.has("offset")) {
            double off = obj.get("offset").getAsDouble();
            if (off != 0.0) {
                current = new ScalarExpression.Add(current, new ScalarExpression.Constant(off));
            }
        }
        if (obj.has("min")) {
            double minVal = obj.get("min").getAsDouble();
            current = new ScalarExpression.Max(current, new ScalarExpression.Constant(minVal));
        }
        if (obj.has("max")) {
            double maxVal = obj.get("max").getAsDouble();
            current = new ScalarExpression.Min(current, new ScalarExpression.Constant(maxVal));
        }
        if (obj.has("clamp")) {
            JsonArray cl = obj.getAsJsonArray("clamp");
            if (cl.size() != 2) {
                throw new CoreException("CORE_EXPR_SYNTAX", "clamp", "Legacy clamp array must have 2 numbers: [min, max]");
            }
            double cMin = cl.get(0).getAsDouble();
            double cMax = cl.get(1).getAsDouble();
            if (cMin > cMax) {
                throw new CoreException("CORE_EXPR_CLAMP_RANGE", "clamp", "Clamp min cannot exceed max: " + cMin + " > " + cMax);
            }
            current = new ScalarExpression.Clamp(current, new ScalarExpression.Constant(cMin), new ScalarExpression.Constant(cMax));
        }
        return current;
    }

    // =========================================================================
    // Vector Parsing
    // =========================================================================

    public static VectorExpression parseVector(JsonElement element, ParameterLayout layout, int depth) {
        return parseVector(element, layout, true, depth);
    }

    public static VectorExpression parseVector(JsonElement element, ParameterLayout layout, boolean allowTime, int depth) {
        if (depth > MAX_DEPTH) {
            throw new CoreException("CORE_JSON_DEPTH", "vector", "Vector expression JSON nesting limit (32) exceeded");
        }
        if (element == null || element.isJsonNull()) {
            throw new CoreException("CORE_EXPR_SYNTAX", "vector", "Vector expression cannot be null");
        }

        // Constant array of 3 numbers: [x, y, z]
        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            if (arr.size() != 3) {
                throw new CoreException("CORE_VEC3", "vector", "Vector expression array must have 3 components");
            }
            // Check if all 3 are plain numbers
            boolean allConst = true;
            for (JsonElement e : arr) {
                if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
                    allConst = false;
                    break;
                }
            }
            if (allConst) {
                return new VectorExpression.Constant(new Model.Vec3(
                        arr.get(0).getAsDouble(), arr.get(1).getAsDouble(), arr.get(2).getAsDouble()
                ));
            }
            // Array of scalar expressions: [exprX, exprY, exprZ]
            return new VectorExpression.FromScalars(
                    parseScalar(arr.get(0), layout, allowTime, depth + 1),
                    parseScalar(arr.get(1), layout, allowTime, depth + 1),
                    parseScalar(arr.get(2), layout, allowTime, depth + 1)
            );
        }

        if (!element.isJsonObject()) {
            throw new CoreException("CORE_EXPR_SYNTAX", "vector", "Expected array or object for vector expression");
        }

        JsonObject obj = element.getAsJsonObject();
        if (obj.has("vec3")) {
            JsonArray arr = requireArray(obj, "vec3", 3);
            return new VectorExpression.FromScalars(
                    parseScalar(arr.get(0), layout, allowTime, depth + 1),
                    parseScalar(arr.get(1), layout, allowTime, depth + 1),
                    parseScalar(arr.get(2), layout, allowTime, depth + 1)
            );
        }
        if (obj.has("add")) {
            JsonArray arr = requireArray(obj, "add", 2);
            return new VectorExpression.Add(parseVector(arr.get(0), layout, allowTime, depth + 1), parseVector(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("sub") || obj.has("subtract")) {
            String key = obj.has("sub") ? "sub" : "subtract";
            JsonArray arr = requireArray(obj, key, 2);
            return new VectorExpression.Subtract(parseVector(arr.get(0), layout, allowTime, depth + 1), parseVector(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("scale")) {
            JsonObject so = obj.getAsJsonObject("scale");
            return new VectorExpression.Scale(
                    parseVector(so.get("vector"), layout, allowTime, depth + 1),
                    parseScalar(so.get("scalar"), layout, allowTime, depth + 1)
            );
        }
        if (obj.has("mul") || obj.has("multiply")) {
            String key = obj.has("mul") ? "mul" : "multiply";
            JsonArray arr = requireArray(obj, key, 2);
            // Could be vector * scalar or vector * vector
            JsonElement second = arr.get(1);
            if (second.isJsonPrimitive() && second.getAsJsonPrimitive().isNumber()) {
                return new VectorExpression.Scale(parseVector(arr.get(0), layout, allowTime, depth + 1), parseScalar(second, layout, allowTime, depth + 1));
            }
            return new VectorExpression.Multiply(parseVector(arr.get(0), layout, allowTime, depth + 1), parseVector(arr.get(1), layout, allowTime, depth + 1));
        }
        if (obj.has("normalize")) {
            return new VectorExpression.Normalize(parseVector(obj.get("normalize"), layout, allowTime, depth + 1));
        }
        if (obj.has("lerp")) {
            JsonObject lo = obj.getAsJsonObject("lerp");
            return new VectorExpression.Lerp(
                    parseVector(lo.get("a"), layout, allowTime, depth + 1),
                    parseVector(lo.get("b"), layout, allowTime, depth + 1),
                    parseScalar(lo.get("t"), layout, allowTime, depth + 1)
            );
        }

        throw new CoreException("CORE_EXPR_SYNTAX", "vector", "Unrecognized vector expression: " + obj);
    }

    private static JsonArray requireArray(JsonObject obj, String key, int expectedSize) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            throw new CoreException("CORE_EXPR_SYNTAX", key, "'" + key + "' must be an array");
        }
        JsonArray arr = obj.getAsJsonArray(key);
        if (arr.size() != expectedSize) {
            throw new CoreException("CORE_EXPR_SYNTAX", key, "'" + key + "' array must have " + expectedSize + " elements, got " + arr.size());
        }
        return arr;
    }

    // =========================================================================
    // Constant Folding & Optimization
    // =========================================================================

    public static ScalarExpression foldConstants(ScalarExpression expr) {
        switch (expr) {
            case ScalarExpression.Procedural p -> {
                var args=p.arguments().stream().map(ExpressionCompilation::foldConstants).toList();
                if(args.stream().allMatch(a->a instanceof ScalarExpression.Constant)) {
                    double a=((ScalarExpression.Constant)args.get(0)).value(),b=((ScalarExpression.Constant)args.get(1)).value();
                    double c=args.size()==3?((ScalarExpression.Constant)args.get(2)).value():0;
                    return new ScalarExpression.Constant(ProceduralMath.evaluate(p.function(),a,b,c));
                }
                return new ScalarExpression.Procedural(p.function(),args);
            }
            case ScalarExpression.Constant c -> {
                return c;
            }
            case ScalarExpression.Parameter p -> {
                return p;
            }

            case ScalarExpression.Add add -> {
                ScalarExpression left = foldConstants(add.left());
                ScalarExpression right = foldConstants(add.right());
                if (left instanceof ScalarExpression.Constant cl && right instanceof ScalarExpression.Constant cr) {
                    return new ScalarExpression.Constant(cl.value() + cr.value());
                }
                // x + 0 -> x
                if (right instanceof ScalarExpression.Constant cr && cr.value() == 0.0) return left;
                // 0 + x -> x
                if (left instanceof ScalarExpression.Constant cl && cl.value() == 0.0) return right;
                return new ScalarExpression.Add(left, right);
            }

            case ScalarExpression.Subtract sub -> {
                ScalarExpression left = foldConstants(sub.left());
                ScalarExpression right = foldConstants(sub.right());
                if (left instanceof ScalarExpression.Constant cl && right instanceof ScalarExpression.Constant cr) {
                    return new ScalarExpression.Constant(cl.value() - cr.value());
                }
                // x - 0 -> x
                if (right instanceof ScalarExpression.Constant cr && cr.value() == 0.0) return left;
                return new ScalarExpression.Subtract(left, right);
            }

            case ScalarExpression.Multiply mul -> {
                ScalarExpression left = foldConstants(mul.left());
                ScalarExpression right = foldConstants(mul.right());
                if (left instanceof ScalarExpression.Constant cl && right instanceof ScalarExpression.Constant cr) {
                    return new ScalarExpression.Constant(cl.value() * cr.value());
                }
                // x * 1 -> x
                if (right instanceof ScalarExpression.Constant cr && cr.value() == 1.0) return left;
                // 1 * x -> x
                if (left instanceof ScalarExpression.Constant cl && cl.value() == 1.0) return right;
                return new ScalarExpression.Multiply(left, right);
            }

            case ScalarExpression.Divide div -> {
                ScalarExpression left = foldConstants(div.left());
                ScalarExpression right = foldConstants(div.right());
                if (right instanceof ScalarExpression.Constant cr) {
                    if (Math.abs(cr.value()) < 1e-12) {
                        throw new CoreException("CORE_EXPR_DIV_ZERO", "division", "Division by zero or near-zero constant: " + cr.value());
                    }
                    if (cr.value() == 1.0) return left;
                    if (left instanceof ScalarExpression.Constant cl) {
                        return new ScalarExpression.Constant(cl.value() / cr.value());
                    }
                }
                return new ScalarExpression.Divide(left, right);
            }

            case ScalarExpression.Negate neg -> {
                ScalarExpression op = foldConstants(neg.operand());
                if (op instanceof ScalarExpression.Constant c) {
                    return new ScalarExpression.Constant(-c.value());
                }
                if (op instanceof ScalarExpression.Negate inner) {
                    return inner.operand(); // -(-x) -> x
                }
                return new ScalarExpression.Negate(op);
            }

            case ScalarExpression.Abs abs -> {
                ScalarExpression op = foldConstants(abs.operand());
                if (op instanceof ScalarExpression.Constant c) {
                    return new ScalarExpression.Constant(Math.abs(c.value()));
                }
                return new ScalarExpression.Abs(op);
            }

            case ScalarExpression.Min min -> {
                ScalarExpression left = foldConstants(min.left());
                ScalarExpression right = foldConstants(min.right());
                if (left instanceof ScalarExpression.Constant cl && right instanceof ScalarExpression.Constant cr) {
                    return new ScalarExpression.Constant(Math.min(cl.value(), cr.value()));
                }
                return new ScalarExpression.Min(left, right);
            }

            case ScalarExpression.Max max -> {
                ScalarExpression left = foldConstants(max.left());
                ScalarExpression right = foldConstants(max.right());
                if (left instanceof ScalarExpression.Constant cl && right instanceof ScalarExpression.Constant cr) {
                    return new ScalarExpression.Constant(Math.max(cl.value(), cr.value()));
                }
                return new ScalarExpression.Max(left, right);
            }

            case ScalarExpression.Clamp clamp -> {
                ScalarExpression val = foldConstants(clamp.value());
                ScalarExpression min = foldConstants(clamp.min());
                ScalarExpression max = foldConstants(clamp.max());
                if (min instanceof ScalarExpression.Constant cmin && max instanceof ScalarExpression.Constant cmax) {
                    if (cmin.value() > cmax.value()) {
                        throw new CoreException("CORE_EXPR_CLAMP_RANGE", "clamp", "Clamp min cannot exceed max: " + cmin.value() + " > " + cmax.value());
                    }
                    if (val instanceof ScalarExpression.Constant cv) {
                        return new ScalarExpression.Constant(Math.clamp(cv.value(), cmin.value(), cmax.value()));
                    }
                }
                return new ScalarExpression.Clamp(val, min, max);
            }

            case ScalarExpression.Remap remap -> {
                ScalarExpression val = foldConstants(remap.value());
                ScalarExpression inMin = foldConstants(remap.inMin());
                ScalarExpression inMax = foldConstants(remap.inMax());
                ScalarExpression outMin = foldConstants(remap.outMin());
                ScalarExpression outMax = foldConstants(remap.outMax());
                if (inMin instanceof ScalarExpression.Constant cInMin && inMax instanceof ScalarExpression.Constant cInMax) {
                    if (Math.abs(cInMax.value() - cInMin.value()) < 1e-12) {
                        throw new CoreException("CORE_EXPR_ZERO_RANGE", "remap", "Remap input range is zero");
                    }
                    if (val instanceof ScalarExpression.Constant cv &&
                            outMin instanceof ScalarExpression.Constant cOutMin &&
                            outMax instanceof ScalarExpression.Constant cOutMax) {
                        double u = (cv.value() - cInMin.value()) / (cInMax.value() - cInMin.value());
                        if (remap.clamp()) u = Math.clamp(u, 0.0, 1.0);
                        return new ScalarExpression.Constant(cOutMin.value() + u * (cOutMax.value() - cOutMin.value()));
                    }
                }
                return new ScalarExpression.Remap(val, inMin, inMax, outMin, outMax, remap.clamp());
            }

            case ScalarExpression.Lerp lerp -> {
                ScalarExpression a = foldConstants(lerp.a());
                ScalarExpression b = foldConstants(lerp.b());
                ScalarExpression t = foldConstants(lerp.t());
                if (t instanceof ScalarExpression.Constant ct) {
                    if (ct.value() == 0.0) return a;
                    if (ct.value() == 1.0) return b;
                    if (a instanceof ScalarExpression.Constant ca && b instanceof ScalarExpression.Constant cb) {
                        return new ScalarExpression.Constant(ca.value() + (cb.value() - ca.value()) * ct.value());
                    }
                }
                return new ScalarExpression.Lerp(a, b, t);
            }

            case ScalarExpression.Smoothstep ss -> {
                ScalarExpression e0 = foldConstants(ss.edge0());
                ScalarExpression e1 = foldConstants(ss.edge1());
                ScalarExpression val = foldConstants(ss.value());
                if (e0 instanceof ScalarExpression.Constant c0 && e1 instanceof ScalarExpression.Constant c1) {
                    if (Math.abs(c1.value() - c0.value()) < 1e-12) {
                        throw new CoreException("CORE_EXPR_ZERO_RANGE", "smoothstep", "Smoothstep edge range is zero");
                    }
                    if (val instanceof ScalarExpression.Constant cv) {
                        double u = Math.clamp((cv.value() - c0.value()) / (c1.value() - c0.value()), 0.0, 1.0);
                        return new ScalarExpression.Constant(u * u * (3.0 - 2.0 * u));
                    }
                }
                return new ScalarExpression.Smoothstep(e0, e1, val);
            }

            case ScalarExpression.Sin sin -> {
                ScalarExpression op = foldConstants(sin.operand());
                if (op instanceof ScalarExpression.Constant c) {
                    return new ScalarExpression.Constant(Math.sin(c.value()));
                }
                return new ScalarExpression.Sin(op);
            }

            case ScalarExpression.Cos cos -> {
                ScalarExpression op = foldConstants(cos.operand());
                if (op instanceof ScalarExpression.Constant c) {
                    return new ScalarExpression.Constant(Math.cos(c.value()));
                }
                return new ScalarExpression.Cos(op);
            }

            case ScalarExpression.Sqrt sqrt -> {
                ScalarExpression op = foldConstants(sqrt.operand());
                if (op instanceof ScalarExpression.Constant c) {
                    if (c.value() < 0.0) {
                        throw new CoreException("CORE_EXPR_SQRT_NEGATIVE", "sqrt", "Cannot take square root of negative number: " + c.value());
                    }
                    return new ScalarExpression.Constant(Math.sqrt(c.value()));
                }
                return new ScalarExpression.Sqrt(op);
            }

            case ScalarExpression.Pow pow -> {
                ScalarExpression base = foldConstants(pow.base());
                ScalarExpression exp = foldConstants(pow.exponent());
                if (base instanceof ScalarExpression.Constant cb && exp instanceof ScalarExpression.Constant ce) {
                    double res = StrictMath.pow(cb.value(), ce.value());
                    if (!Double.isFinite(res)) {
                        throw new CoreException("CORE_EXPR_NON_FINITE", "pow", "Power result is non-finite: base=" + cb.value() + ", exponent=" + ce.value());
                    }
                    return new ScalarExpression.Constant(res);
                }
                if (exp instanceof ScalarExpression.Constant ce && ce.value() == 1.0) {
                    return base;
                }
                return new ScalarExpression.Pow(base, exp);
            }

            case ScalarExpression.Mod mod -> {
                ScalarExpression left = foldConstants(mod.left());
                ScalarExpression right = foldConstants(mod.right());
                if (right instanceof ScalarExpression.Constant cr) {
                    if (Math.abs(cr.value()) < 1e-12) {
                        throw new CoreException("CORE_EXPR_DIV_ZERO", "mod", "Modulo by zero or near-zero divisor: " + cr.value());
                    }
                    if (left instanceof ScalarExpression.Constant cl) {
                        return new ScalarExpression.Constant(ExpressionEvaluator.floorMod(cl.value(), cr.value()));
                    }
                }
                return new ScalarExpression.Mod(left, right);
            }

            case ScalarExpression.Time t -> {
                return t;
            }
            case ScalarExpression.Compare cmp -> {
                ScalarExpression left = foldConstants(cmp.left()), right = foldConstants(cmp.right());
                if (left instanceof ScalarExpression.Constant a && right instanceof ScalarExpression.Constant b)
                    return new ScalarExpression.Constant(compare(cmp.comparison(), a.value(), b.value()) ? 1 : 0);
                return new ScalarExpression.Compare(cmp.comparison(), left, right);
            }
            case ScalarExpression.Select select -> {
                ScalarExpression condition = foldConstants(select.condition());
                if (condition instanceof ScalarExpression.Constant c)
                    return foldConstants(c.value() != 0.0 ? select.whenTrue() : select.whenFalse());
                // Keep branch domain checks at runtime: either branch may be skipped.
                return new ScalarExpression.Select(condition, select.whenTrue(), select.whenFalse());
            }
        }
    }

    private static boolean compare(ScalarExpression.Comparison comparison, double a, double b) {
        return switch (comparison) {
            case LT -> a < b; case LE -> a <= b; case GT -> a > b; case GE -> a >= b; case EQ -> a == b;
        };
    }

    // =========================================================================
    // Program Emission (Bytecode Generation)
    // =========================================================================

    public static ScalarProgram emitProgram(ScalarExpression expr) {
        if (expr instanceof ScalarExpression.Constant c) {
            return ScalarProgram.constant(c.value());
        }
        if (expr instanceof ScalarExpression.Parameter p) {
            return ScalarProgram.parameter(p.slotIndex());
        }
        if (expr instanceof ScalarExpression.Time t) {
            return ScalarProgram.time(t.clock());
        }

        var opcodes = new ArrayList<Byte>();
        var operands = new ArrayList<Integer>();
        var constants = new ArrayList<Double>();
        var constMap = new HashMap<Double, Integer>();

        int[] maxStackHolder = new int[1];
        int[] currentStackHolder = new int[1];

        emitNode(expr, opcodes, operands, constants, constMap, currentStackHolder, maxStackHolder);

        if (opcodes.size() > MAX_INSTRUCTIONS) {
            throw new CoreException("CORE_EXPR_COMPLEXITY", "program",
                    "Expression instruction count (" + opcodes.size() + ") exceeds maximum limit (256)");
        }

        byte[] opArray = new byte[opcodes.size()];
        int[] operandArray = new int[operands.size()];
        for (int i = 0; i < opArray.length; i++) {
            opArray[i] = opcodes.get(i);
            operandArray[i] = operands.get(i);
        }
        double[] constArray = new double[constants.size()];
        for (int i = 0; i < constArray.length; i++) {
            constArray[i] = constants.get(i);
        }

        return new ScalarProgram(opArray, operandArray, constArray, maxStackHolder[0]);
    }

    private static void emitNode(
            ScalarExpression expr,
            List<Byte> opcodes,
            List<Integer> operands,
            List<Double> constants,
            Map<Double, Integer> constMap,
            int[] stack,
            int[] maxStack
    ) {
        if (opcodes.size() >= MAX_INSTRUCTIONS) {
            throw new CoreException("CORE_EXPR_COMPLEXITY", "program",
                    "Expression instruction count exceeds maximum limit (" + MAX_INSTRUCTIONS + ")");
        }
        switch (expr) {
            case ScalarExpression.Procedural p -> {
                for(var arg:p.arguments())emitNode(arg,opcodes,operands,constants,constMap,stack,maxStack);
                opcodes.add(ScalarProgram.OP_PROCEDURAL);operands.add(p.function().ordinal());pop(stack,p.arguments().size()-1);
            }
            case ScalarExpression.Constant c -> {
                int cIdx = constMap.computeIfAbsent(c.value(), v -> {
                    int idx = constants.size();
                    constants.add(v);
                    return idx;
                });
                opcodes.add(ScalarProgram.OP_CONST);
                operands.add(cIdx);
                push(stack, maxStack, 1);
            }
            case ScalarExpression.Parameter p -> {
                opcodes.add(ScalarProgram.OP_PARAM);
                operands.add(p.slotIndex());
                push(stack, maxStack, 1);
            }
            case ScalarExpression.Add add -> {
                emitNode(add.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(add.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_ADD);
                operands.add(0);
                pop(stack, 1); // 2 pops, 1 push = net -1
            }
            case ScalarExpression.Subtract sub -> {
                emitNode(sub.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(sub.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_SUB);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Multiply mul -> {
                emitNode(mul.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(mul.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_MUL);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Divide div -> {
                emitNode(div.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(div.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_DIV);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Negate neg -> {
                emitNode(neg.operand(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_NEG);
                operands.add(0);
                // stack depth unchanged
            }
            case ScalarExpression.Abs abs -> {
                emitNode(abs.operand(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_ABS);
                operands.add(0);
            }
            case ScalarExpression.Min min -> {
                emitNode(min.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(min.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_MIN);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Max max -> {
                emitNode(max.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(max.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_MAX);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Clamp clamp -> {
                emitNode(clamp.value(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(clamp.min(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(clamp.max(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_CLAMP);
                operands.add(0);
                pop(stack, 2); // 3 pops, 1 push = net -2
            }
            case ScalarExpression.Remap remap -> {
                emitNode(remap.value(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(remap.inMin(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(remap.inMax(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(remap.outMin(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(remap.outMax(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(remap.clamp() ? ScalarProgram.OP_REMAP : ScalarProgram.OP_REMAP_UNCLAMPED);
                operands.add(0);
                pop(stack, 4); // 5 pops, 1 push = net -4
            }
            case ScalarExpression.Lerp lerp -> {
                emitNode(lerp.a(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(lerp.b(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(lerp.t(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_LERP);
                operands.add(0);
                pop(stack, 2); // 3 pops, 1 push = net -2
            }
            case ScalarExpression.Smoothstep ss -> {
                emitNode(ss.edge0(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(ss.edge1(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(ss.value(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_SMOOTHSTEP);
                operands.add(0);
                pop(stack, 2);
            }
            case ScalarExpression.Time t -> {
                opcodes.add(ScalarProgram.OP_TIME);
                operands.add(t.clock().ordinal());
                push(stack, maxStack, 1);
            }
            case ScalarExpression.Sin sin -> {
                emitNode(sin.operand(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_SIN);
                operands.add(0);
            }
            case ScalarExpression.Cos cos -> {
                emitNode(cos.operand(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_COS);
                operands.add(0);
            }
            case ScalarExpression.Sqrt sqrt -> {
                emitNode(sqrt.operand(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_SQRT);
                operands.add(0);
            }
            case ScalarExpression.Pow pow -> {
                emitNode(pow.base(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(pow.exponent(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_POW);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Mod mod -> {
                emitNode(mod.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(mod.right(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_MOD);
                operands.add(0);
                pop(stack, 1);
            }
            case ScalarExpression.Compare cmp -> {
                emitNode(cmp.left(), opcodes, operands, constants, constMap, stack, maxStack);
                emitNode(cmp.right(), opcodes, operands, constants, constMap, stack, maxStack);
                byte op = switch (cmp.comparison()) { case LT -> ScalarProgram.OP_LT; case LE -> ScalarProgram.OP_LE; case GT -> ScalarProgram.OP_GT; case GE -> ScalarProgram.OP_GE; case EQ -> ScalarProgram.OP_EQ; };
                opcodes.add(op); operands.add(0); pop(stack, 1);
            }
            case ScalarExpression.Select select -> {
                emitNode(select.condition(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_JUMP_IF_FALSE); operands.add(-1);
                int falseJump = opcodes.size() - 1;
                pop(stack, 1);
                emitNode(select.whenTrue(), opcodes, operands, constants, constMap, stack, maxStack);
                opcodes.add(ScalarProgram.OP_JUMP); operands.add(-1);
                int endJump = opcodes.size() - 1;
                int branchDepth = stack[0];
                operands.set(falseJump, opcodes.size());
                stack[0] = branchDepth - 1;
                emitNode(select.whenFalse(), opcodes, operands, constants, constMap, stack, maxStack);
                operands.set(endJump, opcodes.size());
            }
        }
    }

    private static void push(int[] stack, int[] maxStack, int count) {
        stack[0] += count;
        if (stack[0] > maxStack[0]) {
            maxStack[0] = stack[0];
        }
    }

    private static void pop(int[] stack, int count) {
        stack[0] -= count;
    }

    // =========================================================================
    // Vector Program Compilation
    // =========================================================================

    public static VectorProgram compileVectorAst(VectorExpression ast) {
        boolean normalize = ast instanceof VectorExpression.Normalize;
        if (normalize && containsNormalize(((VectorExpression.Normalize) ast).vector())) {
            throw new CoreException("CORE_EXPR_NORMALIZE_NESTED", "expression",
                    "normalize is only supported at the vector root");
        }
        if (!normalize && containsNormalize(ast)) {
            throw new CoreException("CORE_EXPR_NORMALIZE_NESTED", "expression",
                    "normalize is only supported at the vector root");
        }
        ScalarExpression x = extractComponent(ast, 0);
        ScalarExpression y = extractComponent(ast, 1);
        ScalarExpression z = extractComponent(ast, 2);

        return new VectorProgram(
                emitProgram(foldConstants(x)),
                emitProgram(foldConstants(y)),
                emitProgram(foldConstants(z)),
                normalize
        );
    }

    private static boolean containsNormalize(VectorExpression expr) {
        return switch (expr) {
            case VectorExpression.Normalize n -> true;
            case VectorExpression.Add a -> containsNormalize(a.left()) || containsNormalize(a.right());
            case VectorExpression.Subtract s -> containsNormalize(s.left()) || containsNormalize(s.right());
            case VectorExpression.Scale s -> containsNormalize(s.vector());
            case VectorExpression.Multiply m -> containsNormalize(m.left()) || containsNormalize(m.right());
            case VectorExpression.Lerp l -> containsNormalize(l.a()) || containsNormalize(l.b());
            case VectorExpression.Constant c -> false;
            case VectorExpression.FromScalars f -> false;
        };
    }

    /**
     * Extracts component 0 (X), 1 (Y), or 2 (Z) from a VectorExpression AST as a pure ScalarExpression.
     */
    private static ScalarExpression extractComponent(VectorExpression expr, int comp) {
        return switch (expr) {
            case VectorExpression.Constant c -> new ScalarExpression.Constant(
                    comp == 0 ? c.value().x() : (comp == 1 ? c.value().y() : c.value().z())
            );
            case VectorExpression.FromScalars fs -> comp == 0 ? fs.x() : (comp == 1 ? fs.y() : fs.z());
            case VectorExpression.Add add -> new ScalarExpression.Add(
                    extractComponent(add.left(), comp), extractComponent(add.right(), comp)
            );
            case VectorExpression.Subtract sub -> new ScalarExpression.Subtract(
                    extractComponent(sub.left(), comp), extractComponent(sub.right(), comp)
            );
            case VectorExpression.Scale scale -> new ScalarExpression.Multiply(
                    extractComponent(scale.vector(), comp), scale.scalar()
            );
            case VectorExpression.Multiply mul -> new ScalarExpression.Multiply(
                    extractComponent(mul.left(), comp), extractComponent(mul.right(), comp)
            );
            case VectorExpression.Normalize norm -> extractComponent(norm.vector(), comp);
            case VectorExpression.Lerp lerp -> new ScalarExpression.Lerp(
                    extractComponent(lerp.a(), comp), extractComponent(lerp.b(), comp), lerp.t()
            );
        };
    }
}
