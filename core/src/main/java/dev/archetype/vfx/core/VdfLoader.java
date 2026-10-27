package dev.archetype.vfx.core;

import com.google.gson.*;
import dev.archetype.vfx.core.validation.JsonValidation;
import dev.archetype.vfx.core.definition.DefinitionLoader;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;

/** Public entry point for validated VDF loading and immutable parameter binding. */
public final class VdfLoader {
    private VdfLoader() {}

    public static Definition load(String json) { return load(json,Map.of()); }

    public static Definition bind(Definition definition, Map<String,Double> parameters) { return DefinitionLoader.bind(definition,parameters); }

    public static Definition bindPermissive(Definition definition, Map<String,Double> parameters) { return DefinitionLoader.bindPermissive(definition,parameters); }

    public static Definition load(String json, Map<String,Double> parameters) { return DefinitionLoader.load(json,parameters); }

    public static Definition loadPermissive(String json, Map<String,Double> parameters) { return DefinitionLoader.loadPermissive(json,parameters); }

    static JsonElement parse(String source) { return JsonValidation.parse(source); }

    static JsonObject obj(JsonElement e) { return JsonValidation.obj(e); }

    static JsonObject object(JsonElement e,String path,String... fields) { return JsonValidation.object(e,path,fields); }

    static void exact(JsonObject o,String path,String... fields) { JsonValidation.exact(o,path,fields); }

    static JsonArray array(JsonObject o,String key) { return JsonValidation.array(o,key); }

    static String text(JsonObject o,String key) { return JsonValidation.text(o,key); }

    static String string(JsonElement e,String path) { return JsonValidation.string(e,path); }

    static String token(JsonObject o,String key,String... allowed) { return JsonValidation.token(o,key,allowed); }

    static double numeric(JsonElement v,String path,double min,double max) { return JsonValidation.numeric(v,path,min,max); }

    static double number(JsonObject o,String key,double min,double max) { return JsonValidation.number(o,key,min,max); }

    static double nonnegative(JsonObject o,String key) { return JsonValidation.nonnegative(o,key); }

    static long integer(JsonObject o,String key,long min,long max) { return JsonValidation.integer(o,key,min,max); }

    static boolean bool(JsonObject o,String key) { return JsonValidation.bool(o,key); }

    static Vec3 vec(JsonElement e) { return JsonValidation.vec(e); }

    static List<String> strings(JsonArray a,String path) { return JsonValidation.strings(a,path); }

    static Model.ScalarCurve parseScalarCurve(JsonElement elem, String fieldPath) { return DefinitionLoader.parseScalarCurve(elem,fieldPath); }

    static Model.ColorGradient parseColorGradient(JsonElement elem, String fieldPath) { return DefinitionLoader.parseColorGradient(elem,fieldPath); }

    static void require(boolean condition,String code,String path,String message) { JsonValidation.require(condition,code,path,message); }
}
