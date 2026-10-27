package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.HashSet;
import java.util.Set;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Load-time macro expansion only; recipes do not introduce another playback runtime. */
final class QuickVdfRecipeAuthoring {
    private static final String[] COLLECTIONS = {"paths", "geometries", "materials", "templates"};
    private QuickVdfRecipeAuthoring() {}

    static JsonObject expand(JsonObject source) {
        if (!source.has("recipes")) return source;
        JsonObject quick = source.deepCopy();
        JsonObject recipes = obj(quick.remove("recipes"));
        require(recipes.size() <= 64, "CORE_QUICK_RECIPE_LIMIT", "quick.recipes", "At most 64 recipes are supported");
        Set<String> namespaces = new HashSet<>();
        if (quick.has("layers")) quick.add("layers", expandLayers(array(quick, "layers"), quick, recipes, namespaces));
        if (quick.has("phases")) {
            for (JsonElement value : array(quick, "phases")) {
                JsonObject phase = obj(value);
                phase.add("layers", expandLayers(array(phase, "layers"), quick, recipes, namespaces));
            }
        }
        return quick;
    }

    private static JsonArray expandLayers(JsonArray layers, JsonObject quick, JsonObject recipes, Set<String> namespaces) {
        JsonArray result = new JsonArray();
        for (JsonElement value : layers) {
            JsonObject invocation = obj(value);
            if(invocation.has("enabled")&&!bool(invocation,"enabled"))continue;
            if (!invocation.has("recipe")) { result.add(invocation.deepCopy()); continue; }
            object(invocation, "quick.recipe", "id", "recipe", "args", "material", "emit", "animate", "offset", "scale", "rotation",
                    "orientation", "offset_space", "activation", "parent", "inherit", "track", "flow", "enabled");
            String id = text(invocation, "id"), recipeId = text(invocation, "recipe");
            require(id.matches("[A-Za-z_][A-Za-z0-9_.-]{0,31}") && namespaces.add(id),
                    "CORE_QUICK_RECIPE_ID", id, "Recipe instance ids must be unique simple identifiers of at most 32 characters");
            require(recipes.has(recipeId), "CORE_QUICK_REFERENCE", recipeId, "Unknown recipe: " + recipeId);
            JsonObject recipe = object(recipes.get(recipeId), recipeId, "parameters", "paths", "geometries",
                    "materials", "templates", "defaults", "layers");
            JsonObject schema = recipe.has("parameters") ? obj(recipe.get("parameters")) : new JsonObject();
            JsonObject supplied = invocation.has("args") ? obj(invocation.get("args")) : new JsonObject();
            JsonObject arguments = arguments(schema, supplied, recipeId);
            JsonObject body = obj(substitute(recipe, arguments, 0));
            JsonObject materialOverride = invocation.has("material")
                    ? obj(substitute(invocation.get("material"), arguments, 0)) : null;
            String prefix = id + "_";
            for (String collection : COLLECTIONS) {
                if (!body.has(collection)) continue;
                require(!(collection.equals("paths") && quick.has("path")),
                        "CORE_QUICK_RECIPE_PATH", id, "Use named quick.paths when recipes define paths");
                JsonObject local = obj(body.get(collection));
                JsonObject target = quick.has(collection) ? obj(quick.get(collection)) : new JsonObject();
                for (var entry : local.entrySet()) {
                    String name = prefix + entry.getKey();
                    require(!target.has(name), "CORE_QUICK_RECIPE_ID", name, "Generated recipe definition conflicts with an existing id");
                    JsonObject definition = obj(entry.getValue()).deepCopy();
                    rewriteReferences(definition, body, prefix);
                    target.add(name, definition);
                }
                quick.add(collection, target);
            }
            JsonArray recipeLayers = array(body, "layers");
            require(!recipeLayers.isEmpty() && recipeLayers.size() <= 128,
                    "CORE_QUICK_RECIPE_LIMIT", recipeId, "Recipes require 1 to 128 layers");
            Set<String> ids = new HashSet<>();
            var invocationMaterials = new java.util.LinkedHashMap<String, String>();
            for (JsonElement item : recipeLayers) {
                JsonObject authored = obj(item);
                require(!authored.has("recipe"), "CORE_QUICK_RECIPE_NESTING", recipeId, "Nested recipe invocations are not supported");
                String localId = text(authored, "id");
                require(localId.matches("[A-Za-z_][A-Za-z0-9_.-]{0,30}") && ids.add(localId),
                        "CORE_QUICK_RECIPE_ID", localId, "Recipe layer ids must be unique simple identifiers of at most 31 characters");
                JsonObject layer = body.has("defaults") ? merge(obj(body.get("defaults")), authored) : authored.deepCopy();
                rewriteReferences(layer, body, prefix);
                layer.addProperty("id", prefix + localId);
                if (invocation.has("emit")) {
                    JsonObject emissionOverride = obj(substitute(invocation.get("emit"), arguments, 0)).deepCopy();
                    rewriteReferences(emissionOverride, body, prefix);
                    JsonObject emission = layer.has("emit") ? obj(layer.get("emit")).deepCopy() : new JsonObject();
                    layer.add("emit", mergeMaterial(emission, emissionOverride, 0));
                }
                if (invocation.has("animate")) {
                    JsonObject animationOverride = obj(substitute(invocation.get("animate"), arguments, 0));
                    JsonObject animations = layer.has("animate") ? obj(layer.get("animate")).deepCopy() : new JsonObject();
                    mergeAnimationOverrides(animations, animationOverride);
                    layer.add("animate", animations);
                }
                if (materialOverride != null && layer.has("material")) {
                    JsonObject target = quick.has("materials") ? obj(quick.get("materials")) : new JsonObject();
                    String baseId;
                    boolean temporaryInline = false;
                    if (layer.get("material").isJsonPrimitive() && layer.getAsJsonPrimitive("material").isString()) {
                        baseId = layer.get("material").getAsString();
                    } else if (layer.get("material").isJsonObject()) {
                        baseId = id + "_" + localId + "_base";
                        require(!target.has(baseId), "CORE_QUICK_RECIPE_ID", baseId, "Generated inline material conflicts with an existing id");
                        JsonObject inline = layer.getAsJsonObject("material").deepCopy();
                        rewriteReferences(inline, body, prefix);
                        inline.remove("id");
                        target.add(baseId, inline);
                        temporaryInline = true;
                    } else {
                        throw new CoreException("CORE_QUICK_MATERIAL", id + ".material", "Recipe layer material must be a named reference or object");
                    }
                    String cloneId = invocationMaterials.get(baseId);
                    if (cloneId == null) {
                        require(target.has(baseId), "CORE_QUICK_REFERENCE", id + ".material", "Unknown recipe base material: " + baseId);
                        cloneId = id + "_m" + invocationMaterials.size();
                        require(!target.has(cloneId), "CORE_QUICK_RECIPE_ID", cloneId, "Generated invocation material conflicts with an existing id");
                        JsonObject clone = applyMaterialOverride(baseId, materialOverride, target, cloneId);
                        if (temporaryInline) target.remove(baseId);
                        target.add(cloneId, clone);
                        invocationMaterials.put(baseId, cloneId);
                    }
                    if (temporaryInline && target.has(baseId)) target.remove(baseId);
                    layer.addProperty("material", cloneId);
                    quick.add("materials", target);
                }
                for (var override : invocation.entrySet()) {
                    String key = override.getKey();
                    if (key.equals("id") || key.equals("recipe") || key.equals("args") || key.equals("material")
                            || key.equals("emit") || key.equals("animate")) continue;
                    require(!layer.has(key), "CORE_QUICK_RECIPE_OVERRIDE", key,
                            "Recipe placement would replace an authored " + key + "; expose an argument instead");
                    layer.add(key, override.getValue().deepCopy());
                }
                result.add(layer);
                require(result.size() <= 128, "CORE_QUICK_RECIPE_LIMIT", id, "Expanded phases support at most 128 layers");
            }
        }
        return result;
    }

    private static void mergeAnimationOverrides(JsonObject target, JsonObject overrides) {
        for (var entry : overrides.entrySet()) {
            String property = animationProperty(entry.getKey());
            for (String existing : new java.util.ArrayList<>(target.keySet()))
                if (animationProperty(existing).equals(property)) target.remove(existing);
            target.add(entry.getKey(), entry.getValue().deepCopy());
        }
    }

    private static String animationProperty(String name) {
        return switch (name) {
            case "fade" -> "material.opacity";
            case "glow" -> "material.emission";
            case "tint" -> "material.color";
            case "grow", "pulse" -> "transform.scale";
            case "spin" -> "transform.rotation";
            case "move" -> "transform.position";
            default -> name;
        };
    }

    private static JsonObject arguments(JsonObject schema, JsonObject supplied, String recipe) {
        require(schema.size() <= 32, "CORE_QUICK_RECIPE_LIMIT", recipe, "At most 32 recipe arguments are supported");
        for (String name : supplied.keySet())
            require(schema.has(name), "CORE_QUICK_RECIPE_ARGUMENT", name, "Unknown recipe argument");
        JsonObject resolved = new JsonObject();
        for (var entry : schema.entrySet()) {
            String name = entry.getKey();
            JsonObject spec = object(entry.getValue(), name, "type", "default", "min", "max", "values",
                    "label", "group", "unit", "step", "role");
            validateDescriptor(spec, name);
            JsonElement value = supplied.has(name) ? supplied.get(name) : spec.get("default");
            require(value != null && !value.isJsonNull(), "CORE_QUICK_RECIPE_ARGUMENT", name, "Missing recipe argument");
            String type = token(spec, "type", "NUMBER", "INTEGER", "COLOR", "VECTOR", "ENUM", "BOOLEAN", "RESOURCE_ID");
            switch (type) {
                case "NUMBER", "INTEGER" -> {
                    double number = finite(value, name);
                    double min = spec.has("min") ? finite(spec.get("min"), name) : -1_000_000;
                    double max = spec.has("max") ? finite(spec.get("max"), name) : 1_000_000;
                    require(min <= max && number >= min && number <= max && (!type.equals("INTEGER") || number == Math.rint(number)),
                            "CORE_QUICK_RECIPE_ARGUMENT", name, "Numeric argument outside its declared range");
                }
                case "COLOR", "VECTOR" -> {
                    require(value.isJsonArray() && value.getAsJsonArray().size() == (type.equals("COLOR") ? 4 : 3),
                            "CORE_QUICK_RECIPE_ARGUMENT", name, "Incorrect vector/color arity");
                    for (JsonElement lane : value.getAsJsonArray()) {
                        double number = finite(lane, name);
                        require(type.equals("COLOR") ? number >= 0 && number <= 1 : Math.abs(number) <= 1_000_000,
                                "CORE_QUICK_RECIPE_ARGUMENT", name, "Vector/color component outside its range");
                    }
                }
                case "ENUM" -> {
                    require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && spec.has("values"),
                            "CORE_QUICK_RECIPE_ARGUMENT", name, "Enum requires a string and declared values");
                    boolean found = false;
                    for (JsonElement option : array(spec, "values")) if (option.equals(value)) found = true;
                    require(found, "CORE_QUICK_RECIPE_ARGUMENT", name, "Unknown enum value");
                }
                case "RESOURCE_ID" -> require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                                && validResourceId(value.getAsString()),
                        "CORE_QUICK_RECIPE_ARGUMENT", name,
                        "Expected a resource id in namespace:path form; URLs, file paths and traversal segments are not allowed");
                default -> require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean(),
                        "CORE_QUICK_RECIPE_ARGUMENT", name, "Boolean argument required");
            }
            resolved.add(name, value.deepCopy());
        }
        return resolved;
    }

    private static void validateDescriptor(JsonObject spec, String name) {
        for (String key : new String[]{"label", "group", "unit", "role"}) if (spec.has(key)) {
            JsonElement value = spec.get(key);
            require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                            && !value.getAsString().isBlank() && value.getAsString().length() <= 64,
                    "CORE_QUICK_RECIPE_ARGUMENT", name + "." + key, "Control metadata must be a non-empty string of at most 64 characters");
        }
        if (spec.has("role")) require(Set.of("COLOR_TEXTURE", "NORMAL_TEXTURE", "MASK_TEXTURE", "FLOW_TEXTURE", "DISTORTION_TEXTURE")
                        .contains(spec.get("role").getAsString()),
                "CORE_QUICK_RECIPE_ARGUMENT", name + ".role", "Unknown material resource role");
        if (spec.has("step")) {
            double step = finite(spec.get("step"), name + ".step");
            require(step > 0, "CORE_QUICK_RECIPE_ARGUMENT", name + ".step", "Control step must be positive");
        }
    }

    private static boolean validResourceId(String id) {
        int separator = id == null ? -1 : id.indexOf(':');
        return separator > 0 && separator == id.lastIndexOf(':') && separator < id.length() - 1
                && id.substring(0, separator).matches("[a-z0-9_.-]+")
                && id.substring(separator + 1).matches("[a-z0-9/._-]+")
                && !id.substring(separator + 1).contains("..") && !id.substring(separator + 1).startsWith("/");
    }

    private static JsonObject applyMaterialOverride(String baseId, JsonObject override, JsonObject materials, String cloneId) {
        object(override, "quick.recipe.material", "extends", "color", "blend", "lighting", "texture", "uv_scroll", "surface", "smoke");
        JsonObject result = resolveMaterial(baseId, materials, new HashSet<>(), 0);
        boolean explicitLegacyTexture = override.has("texture");
        boolean clearLegacyTexture = explicitLegacyTexture && override.get("texture").isJsonNull();
        boolean profileClearsLegacyTexture = false;
        boolean profileClearsSurface = false;
        boolean profileHasColorMap = false;
        if (override.has("extends")) {
            require(override.get("extends").isJsonPrimitive() && override.getAsJsonPrimitive("extends").isString(),
                    "CORE_QUICK_MATERIAL", "quick.recipe.material.extends", "Material profile reference must be a string id");
            String profileId = override.get("extends").getAsString();
            require(materials.has(profileId), "CORE_QUICK_REFERENCE", profileId, "Unknown material profile");
            JsonObject profile = resolveMaterial(profileId, materials, new HashSet<>(), 0);
            profileHasColorMap = hasSurfaceColorMap(profile);
            profileClearsLegacyTexture = inheritanceClears(profileId, materials, "texture");
            profileClearsSurface = inheritanceClears(profileId, materials, "surface");
            result = mergeMaterial(result, profile, 0);
        }
        JsonObject direct = override.deepCopy();
        direct.remove("extends");
        direct.remove("id");
        if (direct.has("surface") && direct.get("surface").isJsonObject()
                && hasSurfaceColorMap(direct.getAsJsonObject("surface"))) {
            profileHasColorMap = true;
        }
        // Apply inherited clear operations to the recipe base before direct fields,
        // so a direct surface object can intentionally start a fresh surface.
        if (profileClearsSurface) result.remove("surface");
        result = mergeMaterial(result, direct, 0);
        clearLegacyTexture |= profileClearsLegacyTexture
                && !(direct.has("texture") && !direct.get("texture").isJsonNull());
        // V4's surface color map is the authored texture source when a material profile
        // supplies one. A legacy top-level texture inherited from the recipe must not
        // silently shadow it. Explicit texture:null is the authoring clear operation.
        if (clearLegacyTexture || !explicitLegacyTexture && profileHasColorMap) result.remove("texture");
        validateAndApplyTextureClears(result);
        result.addProperty("id", cloneId);
        return result;
    }

    private static boolean inheritanceClears(String id, JsonObject materials, String key) {
        Set<String> visited = new HashSet<>();
        String currentId = id;
        while (currentId != null && materials.has(currentId) && visited.add(currentId)) {
            JsonObject current = obj(materials.get(currentId));
            if (current.has(key) && current.get(key).isJsonNull()) return true;
            if (!current.has("extends") || !current.get("extends").isJsonPrimitive()
                    || !current.getAsJsonPrimitive("extends").isString()) return false;
            currentId = current.get("extends").getAsString();
        }
        return false;
    }

    private static boolean hasSurfaceColorMap(JsonObject value) {
        JsonObject surface = value.has("surface") && value.get("surface").isJsonObject()
                ? value.getAsJsonObject("surface") : value;
        if (!surface.has("textures") || !surface.get("textures").isJsonObject()) return false;
        return surface.getAsJsonObject("textures").has("color");
    }

    private static JsonObject resolveMaterial(String id, JsonObject materials, Set<String> visiting, int depth) {
        require(depth < 16, "CORE_QUICK_MATERIAL_DEPTH", id, "Material profile inheritance exceeds 16 levels");
        require(materials.has(id), "CORE_QUICK_REFERENCE", id, "Unknown material profile");
        require(visiting.add(id), "CORE_QUICK_MATERIAL_CYCLE", id, "Material profile inheritance contains a cycle");
        JsonObject authored = obj(materials.get(id));
        JsonObject result = new JsonObject();
        if (authored.has("extends")) {
            require(authored.get("extends").isJsonPrimitive() && authored.getAsJsonPrimitive("extends").isString(),
                    "CORE_QUICK_MATERIAL", id + ".extends", "Material profile reference must be a string id");
            result = resolveMaterial(authored.get("extends").getAsString(), materials, visiting, depth + 1);
        }
        for (var entry : authored.entrySet()) if (!entry.getKey().equals("id") && !entry.getKey().equals("extends"))
            result = mergeMaterial(result, property(entry.getKey(), entry.getValue()), 0);
        visiting.remove(id);
        return result;
    }

    private static JsonObject property(String key, JsonElement value) { JsonObject result = new JsonObject(); result.add(key, value.deepCopy()); return result; }

    private static JsonObject mergeMaterial(JsonObject base, JsonObject override, int depth) {
        require(depth < 16, "CORE_QUICK_MATERIAL_DEPTH", "quick.recipe.material", "Nested material objects exceed 16 levels");
        JsonObject result = base.deepCopy();
        for (var entry : override.entrySet()) {
            JsonElement previous = result.get(entry.getKey());
            if (entry.getValue().isJsonNull()) {
                result.remove(entry.getKey());
                continue;
            }
            result.add(entry.getKey(), previous != null && previous.isJsonObject() && entry.getValue().isJsonObject()
                    ? mergeMaterial(previous.getAsJsonObject(), entry.getValue().getAsJsonObject(), depth + 1)
                    : entry.getValue().deepCopy());
        }
        return result;
    }

    private static void validateAndApplyTextureClears(JsonObject material) {
        if (!material.has("surface") || !material.get("surface").isJsonObject()) return;
        JsonObject surface = material.getAsJsonObject("surface");
        if (!surface.has("textures") || !surface.get("textures").isJsonObject()) return;
        JsonObject textures = surface.getAsJsonObject("textures");
        for (String key : new String[]{"normal", "mask", "flow", "distortion"})
            if (textures.has(key) && textures.get(key).isJsonNull()) textures.remove(key);
        require(!textures.has("color") || !textures.get("color").isJsonNull(), "CORE_QUICK_MATERIAL",
                "quick.recipe.material.surface.textures.color", "The required color texture cannot be cleared");
    }

    private static double finite(JsonElement value, String name) {
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(),
                "CORE_QUICK_RECIPE_ARGUMENT", name, "Finite numeric argument required");
        double result = value.getAsDouble();
        require(Double.isFinite(result), "CORE_QUICK_RECIPE_ARGUMENT", name, "Finite numeric argument required");
        return result;
    }

    private static JsonElement substitute(JsonElement value, JsonObject arguments, int depth) {
        require(depth <= 32, "CORE_QUICK_RECIPE_LIMIT", "recipe", "Recipe nesting exceeds 32 levels");
        if (value.isJsonObject()) {
            JsonObject source = value.getAsJsonObject();
            if (source.has("arg")) {
                require(source.size() == 1 && source.get("arg").isJsonPrimitive()
                                && source.getAsJsonPrimitive("arg").isString() && arguments.has(source.get("arg").getAsString()),
                        "CORE_QUICK_RECIPE_ARGUMENT", "arg", "Argument references must contain one declared argument");
                return arguments.get(source.get("arg").getAsString()).deepCopy();
            }
            JsonObject result = new JsonObject();
            for (var entry : source.entrySet()) result.add(entry.getKey(), substitute(entry.getValue(), arguments, depth + 1));
            return result;
        }
        if (value.isJsonArray()) {
            JsonArray result = new JsonArray();
            for (JsonElement item : value.getAsJsonArray()) result.add(substitute(item, arguments, depth + 1));
            return result;
        }
        return value.deepCopy();
    }

    private static void rewriteReferences(JsonObject object, JsonObject body, String prefix) {
        if(object.has("emit")) {
            JsonObject emit=obj(object.get("emit"));
            if(emit.has("motion")) {
                JsonObject motion=obj(emit.get("motion"));
                if(motion.has("surface"))rewriteReferences(obj(motion.get("surface")),body,prefix);
            }
        }
        if (object.has("parent")) object.addProperty("parent", prefix + text(object, "parent"));
        for (String key : new String[]{"path", "geometry", "material", "template", "extends"}) {
            if (!object.has(key) || !object.get(key).isJsonPrimitive() || !object.getAsJsonPrimitive(key).isString()) continue;
            String name = object.get(key).getAsString();
            String collection = switch (key) { case "path" -> "paths"; case "geometry" -> "geometries";
                case "template" -> "templates"; case "material" -> "materials"; default -> null; };
            if (collection != null ? body.has(collection) && obj(body.get(collection)).has(name)
                    : body.has("templates") && obj(body.get("templates")).has(name) || body.has("materials") && obj(body.get("materials")).has(name))
                object.addProperty(key, prefix + name);
        }
    }

    private static JsonObject merge(JsonObject defaults, JsonObject layer) {
        JsonObject result = defaults.deepCopy();
        for (var entry : layer.entrySet()) {
            JsonElement previous = result.get(entry.getKey());
            result.add(entry.getKey(), previous != null && previous.isJsonObject() && entry.getValue().isJsonObject()
                    ? merge(previous.getAsJsonObject(), entry.getValue().getAsJsonObject()) : entry.getValue().deepCopy());
        }
        return result;
    }
}
