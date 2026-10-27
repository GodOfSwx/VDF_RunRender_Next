package dev.archetype.vfx.core;

import com.google.gson.*;

import java.util.ArrayList;
import java.util.List;

/** Opt-in canonicalization for legacy VDF curve encodings. */
public final class VdfCurveMigration {
    public record Change(String path, String action, String from, String to) {}
    public record Result(String json, List<Change> changes) {
        public Result { changes = List.copyOf(changes); }
    }

    private VdfCurveMigration() {}

    /** Validates both sides and returns canonical CurveSpec JSON plus an auditable change list. */
    public static Result migrate(String source) {
        VdfLoader.load(source);
        JsonElement parsed = VdfLoader.parse(source);
        var changes = new ArrayList<Change>();
        JsonElement canonical = migrateNode(parsed, "$", false, false, changes);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(canonical) + "\n";
        VdfLoader.load(json);
        return new Result(json, changes);
    }

    private static JsonElement migrateNode(JsonElement element, String path, boolean colorCurve,
                                           boolean curveKeyList, List<Change> changes) {
        if (element == null || element.isJsonNull()) return JsonNull.INSTANCE;
        if (element.isJsonArray()) {
            JsonArray values = element.getAsJsonArray();
            if (colorCurve && isRgbaConstant(values)) return values.deepCopy();
            JsonArray migrated = new JsonArray();
            for (int index = 0; index < values.size(); index++) {
                JsonElement value = values.get(index);
                String itemPath = path + "[" + index + "]";
                if (curveKeyList && value.isJsonArray()) {
                    JsonArray pair = value.getAsJsonArray();
                    if (pair.size() != 2)
                        throw new CoreException("CORE_CURVE_MIGRATION", itemPath,
                                "A legacy curve key pair must contain exactly time and value");
                    JsonObject key = new JsonObject();
                    key.add("time", pair.get(0).deepCopy());
                    key.add("value", pair.get(1).deepCopy());
                    changes.add(new Change(itemPath, "PAIR_TO_KEY_OBJECT", "[time, value]", "{time, value}"));
                    migrated.add(migrateNode(key, itemPath, colorCurve, false, changes));
                } else if (colorCurve && value.isJsonObject() && isLegacyColorKey(value.getAsJsonObject())) {
                    JsonObject key = normalizeColorKey(value.getAsJsonObject());
                    changes.add(new Change(itemPath, "COLOR_KEY_TO_VALUE", "color/rgb fields", "value"));
                    migrated.add(migrateNode(key, itemPath, true, false, changes));
                } else {
                    migrated.add(migrateNode(value, itemPath, colorCurve, false, changes));
                }
            }
            return migrated;
        }
        if (!element.isJsonObject()) return element.deepCopy();

        JsonObject object = element.getAsJsonObject();
        boolean hasKeys = object.has("keys"), hasKeyframes = object.has("keyframes");
        if (hasKeys && hasKeyframes)
            throw new CoreException("CORE_CURVE_MIGRATION", path,
                    "Both keys and keyframes are present; resolve the conflict before migrating");

        boolean hasScalarKeys = object.has("scalar_keys"), hasVectorKeys = object.has("vec3_keys");
        if ((hasScalarKeys || hasVectorKeys)
                && (hasKeys || hasKeyframes || hasScalarKeys && hasVectorKeys))
            throw new CoreException("CORE_CURVE_MIGRATION", path,
                    "Conflicting driver key arrays are present; keep exactly one before migrating");

        JsonObject migrated = new JsonObject();
        for (var entry : object.entrySet()) {
            String field = entry.getKey();
            JsonElement value = entry.getValue();
            String canonicalField = field;
            boolean childColorCurve = colorCurve || field.equals("color_over_life");
            boolean childCurveKeys = field.equals("keys") || field.equals("keyframes");

            if (field.equals("keyframes")) {
                canonicalField = "keys";
                changes.add(new Change(path + ".keyframes", "ALIAS_TO_CANONICAL", "keyframes", "keys"));
            } else if (field.equals("scalar_keys") || field.equals("vec3_keys")) {
                canonicalField = "keys";
                changes.add(new Change(path + "." + field, "DRIVER_KEYS_TO_CANONICAL", field, "keys"));
                childCurveKeys = true;
            } else if (OVER_LIFE_CURVE_FIELDS.contains(field)) {
                childCurveKeys = value.isJsonArray() && !isRgbaConstant(value.getAsJsonArray());
            } else if (field.equals("color_over_life")) {
                childCurveKeys = value.isJsonArray() && !isRgbaConstant(value.getAsJsonArray());
            }

            JsonElement child;
            if (childColorCurve && value.isJsonObject() && value.getAsJsonObject().has("keys")) {
                child = migrateNode(value, path + "." + canonicalField, true, false, changes);
            } else {
                child = migrateNode(value, path + "." + canonicalField, childColorCurve,
                        childCurveKeys, changes);
            }
            boolean legacyArrayCurve = (OVER_LIFE_CURVE_FIELDS.contains(field) || field.equals("color_over_life"))
                    && value.isJsonArray()
                    && !(field.equals("color_over_life") && isRgbaConstant(value.getAsJsonArray()));
            if (legacyArrayCurve) {
                JsonObject curveSpec = new JsonObject();
                curveSpec.add("keys", child);
                child = curveSpec;
                changes.add(new Change(path + "." + field, "ARRAY_TO_CURVE_SPEC", "key array", "{keys: [...]}"));
            }
            if (migrated.has(canonicalField))
                throw new CoreException("CORE_CURVE_MIGRATION", path,
                        "Curve aliases produce duplicate canonical keys");
            migrated.add(canonicalField, child);
        }
        return migrated;
    }

    private static final java.util.Set<String> OVER_LIFE_CURVE_FIELDS = java.util.Set.of(
            "size_over_life", "opacity_over_life", "width_over_life");

    private static boolean isRgbaConstant(JsonArray values) {
        return values.size() == 4 && values.get(0).isJsonPrimitive()
                && values.get(0).getAsJsonPrimitive().isNumber()
                && values.get(1).isJsonPrimitive() && values.get(1).getAsJsonPrimitive().isNumber()
                && values.get(2).isJsonPrimitive() && values.get(2).getAsJsonPrimitive().isNumber()
                && values.get(3).isJsonPrimitive() && values.get(3).getAsJsonPrimitive().isNumber();
    }

    private static boolean isLegacyColorKey(JsonObject key) {
        return !key.has("value") && (key.has("color") || key.has("r") || key.has("g") || key.has("b"));
    }

    private static JsonObject normalizeColorKey(JsonObject source) {
        JsonObject result = new JsonObject();
        if (source.has("time")) result.add("time", source.get("time").deepCopy());
        if (source.has("color")) {
            result.add("value", source.get("color").deepCopy());
        } else {
            JsonObject rgba = new JsonObject();
            for (String channel : List.of("r", "g", "b", "a"))
                if (source.has(channel)) rgba.add(channel, source.get(channel).deepCopy());
            result.add("value", rgba);
        }
        return result;
    }
}
