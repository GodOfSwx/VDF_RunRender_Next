package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Shared scalar, color and SDF curve decoding and validation. */
final class VdfCurveDecoder {
    private VdfCurveDecoder() {}
    record ParsedSdfVectorCurve(List<VectorKey> keys, Interpolation interpolation) {}
    record ParsedSdfShearCurve(List<SdfShearKey> keys, Interpolation interpolation) {}
    record ParsedSdfScalarCurve(List<ScalarKey> keys, Interpolation interpolation) {}
    record ParsedCurveSpec<T>(List<TimedCurveKey<T>> keys, Interpolation interpolation) {}
    record TimedCurveKey<T>(double time, T value) {}
    record CurveRgba(double r, double g, double b, double a) {}
    private static final int MAX_KEYS_PER_CURVE=4096;
    static List<ScalarKey> splineProfile(JsonObject geometry, String field) {
        JsonArray values = array(geometry, field);
        require(values.size() >= 2 && values.size() <= 64, "CORE_SPLINE_MESH", field, "Profile requires 2 to 64 keys");
        return scalarKeys(values, 0, 4);
    }

    static List<ScalarKey> scalarKeys(JsonArray a,double min,double max) { var result=new ArrayList<ScalarKey>(); double previous=Double.NEGATIVE_INFINITY; for(var e:a) { var k=object(e,"keys","time","value"); double time=number(k,"time",-Double.MAX_VALUE,Double.MAX_VALUE); require(time>previous,"CORE_CURVE_ORDER","keys","Times must increase"); previous=time; result.add(new ScalarKey(time,number(k,"value",min,max))); } require(!result.isEmpty(),"CORE_CURVE_EMPTY","keys","Keys required"); return List.copyOf(result); }

    static Model.ScalarCurve parseScalarCurve(JsonElement elem, String fieldPath) {
        if (elem == null || elem.isJsonNull()) {
            return Model.ScalarCurve.constant(1.0);
        }
        if (elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isNumber()) {
            return Model.ScalarCurve.constant(numeric(elem, fieldPath, -Double.MAX_VALUE, Double.MAX_VALUE));
        }
        if (elem.isJsonArray()) {
            ParsedCurveSpec<Double> parsed = parseCurveKeyArray(elem.getAsJsonArray(), fieldPath,
                    "CORE_CURVE", 1, MAX_KEYS_PER_CURVE, 0.0, 1.0,
                    false, false, true, Interpolation.SMOOTH_STEP,
                    (value, valuePath) -> numeric(value, valuePath, -Double.MAX_VALUE, Double.MAX_VALUE));
            List<ScalarKey> keys = parsed.keys().stream()
                    .map(key -> new ScalarKey(key.time(), key.value())).toList();
            return new Model.ScalarCurve(keys, parsed.interpolation(), null);
        }
        if (elem.isJsonObject()) {
            var obj = elem.getAsJsonObject();
            exact(obj, fieldPath, "constant", "interpolation", "keys", "keyframes");
            validateCurveInterpolationShape(obj);
            if (obj.has("constant")) {
                require(!obj.has("keys") && !obj.has("keyframes") && !obj.has("interpolation"),
                        "CORE_CURVE", fieldPath, "A constant curve cannot also define keys or interpolation");
                return Model.ScalarCurve.constant(number(obj, "constant", -Double.MAX_VALUE, Double.MAX_VALUE));
            }
            ParsedCurveSpec<Double> parsed = parseCurveSpec(obj, fieldPath, "CORE_CURVE",
                    1, MAX_KEYS_PER_CURVE, 0.0, 1.0, false, false, true,
                    Interpolation.SMOOTH_STEP,
                    (value, valuePath) -> numeric(value, valuePath, -Double.MAX_VALUE, Double.MAX_VALUE));
            List<ScalarKey> keys = parsed.keys().stream()
                    .map(key -> new ScalarKey(key.time(), key.value())).toList();
            return new Model.ScalarCurve(keys, parsed.interpolation(), null);
        }
        throw new CoreException("CORE_CURVE", fieldPath, "Expected a scalar constant or curve");
    }

    static Model.Interpolation curveInterpolation(JsonObject obj,Model.Interpolation fallback) {
        if(!obj.has("interpolation"))return fallback;
        return Model.Interpolation.valueOf(token(obj,"interpolation","LINEAR","CONSTANT","EASE_IN","EASE_OUT","EASE_IN_OUT","SMOOTH_STEP"));
    }

    static void validateCurveInterpolationShape(JsonObject obj) {
        if(!obj.has("interpolation"))return;
        boolean hasKeys=obj.has("keys"),hasKeyframes=obj.has("keyframes");
        require(!obj.has("constant")&&(hasKeys^hasKeyframes),"CORE_CURVE_INTERPOLATION","curve.interpolation",
                "Selectable interpolation requires exactly one keys or keyframes array");
    }

    static ParsedSdfVectorCurve parseSdfVectorCurve(JsonObject curve, String field) {
        String fieldPath = "expression." + field;
        ParsedCurveSpec<Vec3> parsed = parseCurveSpec(curve, fieldPath, "CORE_SDF_MESH",
                2, 8, 0.0, 1.0, true, true, false, Interpolation.SMOOTH_STEP,
                (value, valuePath) -> vec(value));
        List<VectorKey> keys = parsed.keys().stream()
                .map(key -> new VectorKey(key.time(), key.value())).toList();
        return new ParsedSdfVectorCurve(keys, parsed.interpolation());
    }

    static ParsedSdfScalarCurve parseSdfScalarCurve(JsonObject curve, String fieldPath,
                                                            double minimum, double maximum) {
        ParsedCurveSpec<Double> parsed = parseCurveSpec(curve, fieldPath, "CORE_SDF_MESH",
                2, 8, 0.0, 1.0, true, true, true, Interpolation.SMOOTH_STEP,
                (value, valuePath) -> numeric(value, valuePath, minimum, maximum));
        List<ScalarKey> keys = parsed.keys().stream()
                .map(key -> new ScalarKey(key.time(), key.value())).toList();
        return new ParsedSdfScalarCurve(keys, parsed.interpolation());
    }

    static <T> ParsedCurveSpec<T> parseCurveSpec(JsonObject curve, String fieldPath,
                                                          String errorCode, int minimumKeys, int maximumKeys,
                                                          double minimumTime, double maximumTime,
                                                          boolean requireEndpoints, boolean requireIncreasing,
                                                          boolean allowLegacyPairs, Interpolation defaultInterpolation,
                                                          java.util.function.BiFunction<JsonElement, String, T> parseValue) {
        exact(curve, errorCode.equals("CORE_SDF_MESH") ? "geometries." + fieldPath : fieldPath,
                "interpolation", "keys", "keyframes");
        validateCurveInterpolationShape(curve);
        require(curve.has("keys") ^ curve.has("keyframes"), errorCode, fieldPath,
                "Animated " + fieldPath + " requires exactly one keys or keyframes array");
        String collection = curve.has("keys") ? "keys" : "keyframes";
        JsonArray values = array(curve, collection);
        return parseCurveKeyArray(values, fieldPath + "." + collection, errorCode,
                minimumKeys, maximumKeys, minimumTime, maximumTime, requireEndpoints,
                requireIncreasing, allowLegacyPairs,
                curve.has("interpolation") ? curveInterpolation(curve, defaultInterpolation) : defaultInterpolation,
                parseValue);
    }

    static <T> ParsedCurveSpec<T> parseCurveKeyArray(JsonArray values, String fieldPath,
                                                              String errorCode, int minimumKeys, int maximumKeys,
                                                              double minimumTime, double maximumTime,
                                                              boolean requireEndpoints, boolean requireIncreasing,
                                                              boolean allowLegacyPairs, Interpolation interpolation,
                                                              java.util.function.BiFunction<JsonElement, String, T> parseValue) {
        require(values.size() >= minimumKeys && values.size() <= maximumKeys, errorCode, fieldPath,
                "Curve requires " + minimumKeys + " to " + maximumKeys + " keys");
        var keys = new ArrayList<TimedCurveKey<T>>(values.size());
        double previous = Double.NEGATIVE_INFINITY;
        String collectionPath = fieldPath;
        for (int index = 0; index < values.size(); index++) {
            JsonElement item = values.get(index);
            String keyPath = collectionPath + "[" + index + "]";
            double time;
            JsonElement keyValue;
            String valuePath;
            if (allowLegacyPairs && item != null && item.isJsonArray()) {
                JsonArray pair = item.getAsJsonArray();
                require(pair.size() == 2, errorCode, keyPath,
                        "Legacy curve keys must contain exactly [time, value]");
                time = numeric(pair.get(0), keyPath + "[0]", minimumTime, maximumTime);
                keyValue = pair.get(1);
                valuePath = keyPath + "[1]";
            } else {
                JsonObject key = object(item, keyPath, "time", "value");
                time = numeric(key.get("time"), keyPath + ".time", minimumTime, maximumTime);
                keyValue = key.get("value");
                valuePath = keyPath + ".value";
            }
            require(!requireIncreasing || time > previous, errorCode, fieldPath,
                    fieldPath + " key times must increase");
            keys.add(new TimedCurveKey<>(time, parseValue.apply(keyValue, valuePath)));
            previous = time;
        }
        if (!requireIncreasing) keys.sort(Comparator.comparingDouble(TimedCurveKey::time));
        if (requireEndpoints) {
            String endpointPath = fieldPath.endsWith(".keys") ? fieldPath.substring(0, fieldPath.length() - 5)
                    : fieldPath.endsWith(".keyframes") ? fieldPath.substring(0, fieldPath.length() - 10) : fieldPath;
            require(keys.getFirst().time() == minimumTime && keys.getLast().time() == maximumTime,
                    errorCode, endpointPath, "Animated " + endpointPath + " keys must begin at "
                            + minimumTime + " and end at " + maximumTime);
        }
        return new ParsedCurveSpec<>(List.copyOf(keys), interpolation);
    }

    static ParsedSdfShearCurve parseSdfShearCurve(JsonObject curve) {
        String fieldPath = "expression.shear";
        ParsedCurveSpec<SdfShearCoefficients> parsed = parseCurveSpec(curve, fieldPath, "CORE_SDF_MESH",
                2, 8, 0.0, 1.0, true, true, false, Interpolation.SMOOTH_STEP,
                (value, valuePath) -> parseSdfShearCoefficients(value));
        List<SdfShearKey> keys = parsed.keys().stream()
                .map(key -> new SdfShearKey(key.time(), key.value())).toList();
        return new ParsedSdfShearCurve(keys, parsed.interpolation());
    }

    static SdfShearCoefficients parseSdfShearCoefficients(JsonElement element) {
        require(element != null && element.isJsonArray(), "CORE_SDF_MESH", "expression.shear",
                "SHEAR values must be six coefficients [xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY]");
        JsonArray coefficients = element.getAsJsonArray();
        require(coefficients.size() == 6, "CORE_SDF_MESH", "expression.shear",
                "SHEAR requires six coefficients [xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY]");
        return new SdfShearCoefficients(
                numeric(coefficients.get(0), "expression.shear", -0.9, 0.9),
                numeric(coefficients.get(1), "expression.shear", -0.9, 0.9),
                numeric(coefficients.get(2), "expression.shear", -0.9, 0.9),
                numeric(coefficients.get(3), "expression.shear", -0.9, 0.9),
                numeric(coefficients.get(4), "expression.shear", -0.9, 0.9),
                numeric(coefficients.get(5), "expression.shear", -0.9, 0.9));
    }

    static Model.ColorGradient parseColorGradient(JsonElement elem, String fieldPath) {
        if (elem == null || elem.isJsonNull()) {
            return Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0);
        }
        if (elem.isJsonArray()) {
            var arr = elem.getAsJsonArray();
            if (arr.size() == 4 && arr.get(0).isJsonPrimitive() && arr.get(0).getAsJsonPrimitive().isNumber()) {
                double r = numeric(arr.get(0), "r", 0.0, 1.0);
                double g = numeric(arr.get(1), "g", 0.0, 1.0);
                double b = numeric(arr.get(2), "b", 0.0, 1.0);
                double a = numeric(arr.get(3), "a", 0.0, 1.0);
                return Model.ColorGradient.constant(r, g, b, a);
            }
            JsonObject curve = new JsonObject();
            curve.add("keys", normalizeColorCurveKeys(arr, fieldPath));
            return parseColorCurveSpec(curve, fieldPath);
        }
        if (elem.isJsonObject()) {
            var obj = elem.getAsJsonObject();
            exact(obj, fieldPath, "constant", "interpolation", "keys", "keyframes");
            validateCurveInterpolationShape(obj);
            if (obj.has("constant")) {
                require(!obj.has("keys") && !obj.has("keyframes") && !obj.has("interpolation"),
                        "CORE_CURVE", fieldPath, "A constant gradient cannot also define keys or interpolation");
                CurveRgba value = parseCurveRgba(obj.get("constant"), fieldPath + ".constant");
                return Model.ColorGradient.constant(value.r(), value.g(), value.b(), value.a());
            }
            require(obj.has("keys") ^ obj.has("keyframes"), "CORE_CURVE", fieldPath,
                    "Animated " + fieldPath + " requires exactly one keys or keyframes array");
            String collection = obj.has("keys") ? "keys" : "keyframes";
            JsonObject normalized = new JsonObject();
            if (obj.has("interpolation")) normalized.add("interpolation", obj.get("interpolation").deepCopy());
            normalized.add("keys", normalizeColorCurveKeys(array(obj, collection), fieldPath + "." + collection));
            return parseColorCurveSpec(normalized, fieldPath);
        }
        throw new CoreException("CORE_CURVE", fieldPath, "Expected an RGBA constant or color curve");
    }

    static JsonArray normalizeColorCurveKeys(JsonArray values, String fieldPath) {
        JsonArray normalized = new JsonArray();
        for (int index = 0; index < values.size(); index++) {
            JsonElement item = values.get(index);
            String keyPath = fieldPath + "[" + index + "]";
            if (item != null && item.isJsonArray()) {
                JsonArray pair = item.getAsJsonArray();
                require(pair.size() == 2, "CORE_CURVE", keyPath,
                        "Legacy gradient keys must contain exactly [time, rgba]");
                normalized.add(pair.deepCopy());
                continue;
            }
            JsonObject key = object(item, keyPath, "time", "value", "color", "r", "g", "b", "a");
            JsonObject canonical = new JsonObject();
            canonical.add("time", key.get("time").deepCopy());
            if (key.has("value")) {
                canonical.add("value", key.get("value").deepCopy());
            } else if (key.has("color")) {
                canonical.add("value", key.get("color").deepCopy());
            } else {
                JsonObject channels = new JsonObject();
                for (String channel : List.of("r", "g", "b", "a"))
                    if (key.has(channel)) channels.add(channel, key.get(channel).deepCopy());
                canonical.add("value", channels);
            }
            normalized.add(canonical);
        }
        return normalized;
    }

    static Model.ColorGradient parseColorCurveSpec(JsonObject curve, String fieldPath) {
        ParsedCurveSpec<CurveRgba> parsed = parseCurveSpec(curve, fieldPath, "CORE_CURVE",
                1, MAX_KEYS_PER_CURVE, 0.0, 1.0, false, false, true, Interpolation.LINEAR,
                (value, valuePath) -> parseCurveRgba(value, valuePath));
        List<Model.GradientKey> keys = parsed.keys().stream()
                .map(key -> new Model.GradientKey(key.time(), key.value().r(), key.value().g(),
                        key.value().b(), key.value().a())).toList();
        return new Model.ColorGradient(keys, parsed.interpolation(), null);
    }

    static CurveRgba parseCurveRgba(JsonElement value, String fieldPath) {
        if (value != null && value.isJsonArray()) {
            JsonArray channels = value.getAsJsonArray();
            require(channels.size() == 4, "CORE_COLOR", fieldPath, "RGBA color requires four channels");
            return new CurveRgba(numeric(channels.get(0), fieldPath + "[0]", 0.0, 1.0),
                    numeric(channels.get(1), fieldPath + "[1]", 0.0, 1.0),
                    numeric(channels.get(2), fieldPath + "[2]", 0.0, 1.0),
                    numeric(channels.get(3), fieldPath + "[3]", 0.0, 1.0));
        }
        JsonObject channels = object(value, fieldPath, "r", "g", "b", "a");
        return new CurveRgba(number(channels, "r", 0.0, 1.0),
                number(channels, "g", 0.0, 1.0), number(channels, "b", 0.0, 1.0),
                channels.has("a") ? number(channels, "a", 0.0, 1.0) : 1.0);
    }
}
