package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import com.google.gson.JsonElement;
import dev.archetype.vfx.core.Model;
import java.util.Map;

/** Definition loading/rebinding gateway; typed decoders and caches remain package-private. */
public final class DefinitionLoader {
    private DefinitionLoader() { }

    public static Model.Definition load(String json, Map<String, Double> parameters) {
        return VdfParameterBinding.loadAuthored(JsonValidation.obj(JsonValidation.parse(json)), parameters);
    }

    public static Model.Definition loadPermissive(String json, Map<String, Double> parameters) {
        return VdfParameterBinding.loadPermissive(json, parameters);
    }

    public static Model.Definition bind(Model.Definition definition, Map<String, Double> parameters) {
        return VdfParameterBinding.bind(definition, parameters);
    }

    public static Model.Definition bindPermissive(Model.Definition definition, Map<String, Double> parameters) {
        return VdfParameterBinding.bindPermissive(definition, parameters);
    }

    public static Model.ScalarCurve parseScalarCurve(JsonElement element, String path) {
        return VdfCurveDecoder.parseScalarCurve(element, path);
    }

    public static Model.ColorGradient parseColorGradient(JsonElement element, String path) {
        return VdfCurveDecoder.parseColorGradient(element, path);
    }
}
