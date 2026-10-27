package dev.vdfrunrender.runtime;

import com.google.gson.*;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Resource inheritance at load time; Core still validates and executes the resulting Quick VDF. */
public final class VisualTemplates {
    /** P4: template mapping parity — same game converter mechanism as effect files,
     *  replacing the hand-concatenated "vfx_templates/"+path+".json" mapping. */
    static final FileToIdConverter TEMPLATE_FILES = new FileToIdConverter("vfx_templates", ".json");
    private static final int MAX_DEPTH = 16;
    private static final Set<String> PATCH_FIELDS = Set.of("template", "overrides", "add_layers");
    private static final Set<String> LAYER_FIELDS = Set.of("template", "geometry", "shape", "material", "path",
            "role", "life", "activation", "emit", "animate", "offset", "scale", "rotation", "orientation",
            "offset_space", "uv_scroll", "parent", "inherit", "repeat_along_path", "pattern", "track", "flow", "enabled");
    private VisualTemplates() {}

    /** Maps a template id to its file through the game converter (P4 parity). */
    static ResourceLocation templateFile(ResourceLocation id) { return TEMPLATE_FILES.idToFile(id); }

    public static JsonObject base(JsonObject call, FlightDocuments.Resources resources) {
        return read(ResourceLocation.parse(string(call.get("template"), "runrender.template")), resources, new LinkedHashSet<>());
    }

    private static JsonObject read(ResourceLocation id, FlightDocuments.Resources resources, Set<ResourceLocation> visiting) {
        if (visiting.contains(id)) throw invalid("Template inheritance cycle: " + visiting + " -> " + id);
        if (visiting.size() >= MAX_DEPTH) throw invalid("Template inheritance exceeds 16 resources: " + id);
        visiting.add(id);
        var file = templateFile(id);
        JsonObject source = object(JsonParser.parseString(resources.read(file)), file.toString());
        JsonObject result;
        if (source.has("runrender")) {
            reference(source);
            var call = object(source.get("runrender"), "runrender");
            exact(call, PATCH_FIELDS, "template " + id);
            result = read(ResourceLocation.parse(string(call.get("template"), "runrender.template")), resources, visiting);
            apply(result, call);
        } else {
            if (!source.has("quick")) throw invalid("Visual template must be Core Quick VDF: " + id);
            result = source.deepCopy();
        }
        visiting.remove(id);
        return result;
    }

    public static void reference(JsonObject input) {
        exact(input, Set.of("vdf_version", "id", "runrender"), "reference");
        var version = input.get("vdf_version");
        if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                || version.getAsDouble() != 1) throw invalid("Expected vdf_version 1");
        ResourceLocation.parse(string(input.get("id"), "id"));
        object(input.get("runrender"), "runrender");
    }

    public static void apply(JsonObject document, JsonObject call) {
        if (!call.has("overrides") && !call.has("add_layers")) return;
        var quick = object(document.get("quick"), "quick");
        var phases = new LinkedHashMap<String, JsonArray>();
        if (quick.has("layers")) phases.put("active", array(quick.get("layers"), "quick.layers"));
        else for (var value : array(quick.get("phases"), "quick.phases")) {
            var phase = object(value, "quick.phases[]");
            String id = string(phase.get("id"), "phase.id");
            if (phases.putIfAbsent(id, array(phase.get("layers"), "phase.layers")) != null)
                throw invalid("Duplicate phase: " + id);
        }
        var layers = new LinkedHashMap<String, JsonObject>();
        for (var values : phases.values()) for (var value : values) index(layers, object(value, "layer"));

        // Add first so this same patch can also override the newly introduced IDs.
        if (call.has("add_layers")) for (var entry : object(call.get("add_layers"), "runrender.add_layers").entrySet()) {
            var destination = phases.get(entry.getKey());
            if (destination == null) throw invalid("Unknown phase in add_layers: " + entry.getKey());
            for (var value : array(entry.getValue(), "runrender.add_layers." + entry.getKey())) {
                var layer = object(value, "added layer").deepCopy();
                var allowed = new HashSet<>(LAYER_FIELDS); allowed.add("id");
                exact(layer, allowed, "added layer");
                index(layers, layer); destination.add(layer);
            }
        }
        if (call.has("overrides")) for (var entry : object(call.get("overrides"), "runrender.overrides").entrySet()) {
            var target = layers.get(entry.getKey());
            if (target == null) throw invalid("Unknown layer in overrides: " + entry.getKey());
            var patch = object(entry.getValue(), "runrender.overrides." + entry.getKey());
            exact(patch, LAYER_FIELDS, "override " + entry.getKey());
            if (patch.has("geometry") && patch.has("shape")) throw invalid("Override must choose geometry or shape: " + entry.getKey());
            if (patch.has("shape")) target.remove("geometry");
            if (patch.has("geometry")) target.remove("shape");
            for (var field : patch.entrySet()) {
                if (field.getValue().isJsonNull()) throw invalid("Null layer override is unsupported: " + entry.getKey() + "." + field.getKey());
                String key = field.getKey();
                JsonElement inheritedMaterial = key.equals("material") ? material(quick, target) : null;
                if (key.equals("material") && field.getValue().isJsonObject() && inheritedMaterial != null
                        && !field.getValue().getAsJsonObject().has("extends")) {
                    var material = field.getValue().getAsJsonObject().deepCopy();
                    if (inheritedMaterial.isJsonPrimitive()) material.add("extends", inheritedMaterial.deepCopy());
                    else if (inheritedMaterial.isJsonObject()) {
                        var named = quick.has("materials") ? object(quick.get("materials"), "quick.materials") : new JsonObject();
                        quick.add("materials", named);
                        String base = "rr_base_" + entry.getKey();
                        for (int suffix = 1; named.has(base); suffix++) base = "rr_base_" + entry.getKey() + "_" + suffix;
                        named.add(base, inheritedMaterial.deepCopy());
                        material.addProperty("extends", base);
                    }
                    target.add(key, material);
                } else if ((key.equals("emit") || key.equals("animate")) && target.has(key)
                        && target.get(key).isJsonObject() && field.getValue().isJsonObject()) {
                    var merged = target.getAsJsonObject(key).deepCopy();
                    for (var nested : field.getValue().getAsJsonObject().entrySet()) merged.add(nested.getKey(), nested.getValue().deepCopy());
                    target.add(key, merged);
                } else target.add(key, field.getValue().deepCopy());
            }
        }
    }

    private static JsonElement material(JsonObject quick, JsonObject layer) {
        if (layer.has("material")) return layer.get("material");
        if (layer.has("template")) {
            JsonElement found = templateMaterial(quick, string(layer.get("template"), "layer.template"), new HashSet<>());
            if (found != null) return found;
        }
        if (quick.has("phases")) for (var value : quick.getAsJsonArray("phases")) {
            var phase = value.getAsJsonObject();
            for (var candidate : phase.getAsJsonArray("layers")) if (candidate == layer && phase.has("defaults")
                    && phase.getAsJsonObject("defaults").has("material")) return phase.getAsJsonObject("defaults").get("material");
        }
        return quick.has("defaults") ? quick.getAsJsonObject("defaults").get("material") : null;
    }
    private static JsonElement templateMaterial(JsonObject quick, String id, Set<String> visiting) {
        if (visiting.size() >= MAX_DEPTH || !visiting.add(id)) throw invalid("Invalid layer template inheritance: " + id);
        if (!quick.has("templates") || !quick.getAsJsonObject("templates").has(id)) throw invalid("Unknown layer template: " + id);
        var template = quick.getAsJsonObject("templates").getAsJsonObject(id);
        if (template.has("material")) return template.get("material");
        return template.has("extends") ? templateMaterial(quick, string(template.get("extends"), "template.extends"), visiting) : null;
    }

    private static void index(Map<String, JsonObject> layers, JsonObject layer) {
        String id = string(layer.get("id"), "layer.id");
        if (layers.putIfAbsent(id, layer) != null) throw invalid("Duplicate layer ID: " + id);
    }
    private static JsonObject object(JsonElement value, String at) {
        if (value == null || !value.isJsonObject()) throw invalid("Expected object: " + at);
        return value.getAsJsonObject();
    }
    private static JsonArray array(JsonElement value, String at) {
        if (value == null || !value.isJsonArray()) throw invalid("Expected array: " + at);
        return value.getAsJsonArray();
    }
    private static String string(JsonElement value, String at) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid("Expected string: " + at);
        return value.getAsString();
    }
    private static void exact(JsonObject value, Set<String> allowed, String at) {
        for (String field : value.keySet()) if (!allowed.contains(field)) throw invalid("Unknown field in " + at + ": " + field);
    }
    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }
}
