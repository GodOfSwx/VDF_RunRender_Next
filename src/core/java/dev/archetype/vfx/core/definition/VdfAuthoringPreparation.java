package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfParameterResolver.*;

/** Lowers compact authoring and prepares validated parameters and canonical input. */
final class VdfAuthoringPreparation {
    private VdfAuthoringPreparation() {}
    record Prepared(JsonObject root,JsonObject executableAuthored,String authoredJson,EffectMetadata metadata,
                    Map<String,ParameterSpec> parameterSpecs,Map<String,Double> defaultParameters,
                    Set<String> dynamicParameters,ParameterLayout parameterLayout) {}
    static Prepared prepare(JsonObject authored,Map<String,Double> parameters) {
        JsonObject quickLowered=AuthoringPipeline.lowerGameplay(authored);
        require(!(authored.has("parameters") && authored.has("default_parameters")),
                "CORE_PARAMETER_CONFLICT", "parameters", "Cannot declare both 'parameters' and 'default_parameters'");
        String paramKey = quickLowered.has("parameters") ? "parameters" : (quickLowered.has("default_parameters") ? "default_parameters" : null);

        Map<String, Model.ParameterSpec> parameterSpecs = new LinkedHashMap<>();
        Map<String, Double> defaultParameters = new LinkedHashMap<>();
        if (paramKey != null) {
            for (var entry : obj(quickLowered.get(paramKey)).entrySet()) {
                String k = entry.getKey();
                JsonElement v = entry.getValue();
                if (v.isJsonObject()) {
                    JsonObject po = v.getAsJsonObject();
                    exact(po, paramKey + "." + k, "default", "min", "max", "mutability");
                    double defVal = number(po, "default", -Double.MAX_VALUE, Double.MAX_VALUE);
                    double minVal = po.has("min") ? number(po, "min", -Double.MAX_VALUE, Double.MAX_VALUE) : -Double.MAX_VALUE;
                    double maxVal = po.has("max") ? number(po, "max", -Double.MAX_VALUE, Double.MAX_VALUE) : Double.MAX_VALUE;
                    require(minVal <= maxVal, "CORE_PARAMETER", paramKey + "." + k, "Parameter min cannot exceed max");
                    ParameterMutability mutability = po.has("mutability")
                            ? ParameterMutability.valueOf(token(po, "mutability", "RUNTIME", "STRUCTURAL"))
                            : ParameterMutability.RUNTIME;
                    var spec = new Model.ParameterSpec(defVal, minVal, maxVal, mutability);
                    parameterSpecs.put(k, spec);
                    defaultParameters.put(k, spec.defaultValue());
                } else {
                    double val = numeric(v, paramKey + "." + k, -Double.MAX_VALUE, Double.MAX_VALUE);
                    var spec = new Model.ParameterSpec(val, -Double.MAX_VALUE, Double.MAX_VALUE, ParameterMutability.RUNTIME);
                    parameterSpecs.put(k, spec);
                    defaultParameters.put(k, val);
                }
            }
        }
        for(var entry:parameters.entrySet()) {
            require(defaultParameters.containsKey(entry.getKey()),"CORE_PARAMETER","parameters",
                    "Undeclared parameter: "+entry.getKey());
            Double value=entry.getValue();
            require(value!=null&&Double.isFinite(value),"CORE_PARAMETER","parameters","Finite parameter required");
            var spec=parameterSpecs.get(entry.getKey());
            defaultParameters.put(entry.getKey(),spec==null?value:spec.clamp(value));
        }

        var dynamicParameters = new LinkedHashSet<String>();
        JsonObject executableAuthored=AuthoringPipeline.lowerPaths(quickLowered,ParameterLayout.of(parameterSpecs,null,defaultParameters));
        JsonObject root = object(resolveParameters(executableAuthored,defaultParameters,dynamicParameters,parameterSpecs), "$", "vdf_version", "id", "paths", "geometries", "materials", "components", "composition", "metadata");
        if(authored.has("quick"))AuthoringPipeline.capResolvedDetail(authored.getAsJsonObject("quick"),root);
        if(!parameters.isEmpty() && paramKey != null && authored.has(paramKey)) {
            parameters.forEach((name,value) -> {
                JsonElement elem = authored.getAsJsonObject(paramKey).get(name);
                if (elem != null && elem.isJsonObject()) {
                    JsonObject po = elem.getAsJsonObject();
                    exact(po, paramKey + "." + name, "default", "min", "max", "mutability");
                    double minVal = po.has("min") ? number(po, "min", -Double.MAX_VALUE, Double.MAX_VALUE) : -Double.MAX_VALUE;
                    double maxVal = po.has("max") ? number(po, "max", -Double.MAX_VALUE, Double.MAX_VALUE) : Double.MAX_VALUE;
                    po.addProperty("default", Math.clamp(value, minVal, maxVal));
                } else if(elem != null) {
                    authored.getAsJsonObject(paramKey).addProperty(name, value);
                }
            });
        }
        // Null values are Quick VDF inheritance tombstones (for example,
        // surface:null removes an inherited surface). Keep them in the source
        // template so Definition.toVdfJson() and parameter rebinding preserve
        // the same material semantics on a subsequent load.
        String authoredJson=new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(authored)+"\n";
        require(number(root,"vdf_version",1,1)==VDF_VERSION,"CORE_VERSION","$.vdf_version","Unsupported VDF version");
        Model.EffectMetadata metadata = Model.EffectMetadata.EMPTY;
        if (root.has("metadata")) {
            JsonObject m = object(root.get("metadata"), "metadata", "effect_kind", "presentation", "procedural_profile", "channel", "priority", "allow_proximity_mantle");
            Model.EffectKind kind = m.has("effect_kind")
                    ? Model.EffectKind.valueOf(token(m, "effect_kind", "GENERIC", "AURA", "PROJECTILE", "BEAM", "IMPACT"))
                    : Model.EffectKind.GENERIC;
            List<Model.PresentationRole> presList = new ArrayList<>();
            if (m.has("presentation")) {
                var presArray = array(m, "presentation");
                for (JsonElement elem : presArray) {
                    String presToken = string(elem, "metadata.presentation");
                    require(Set.of("DEFAULT", "ENTITY_MANTLE").contains(presToken), "CORE_TOKEN", "metadata.presentation", "Expected DEFAULT or ENTITY_MANTLE");
                    presList.add(Model.PresentationRole.valueOf(presToken));
                }
            }
            String profile = m.has("procedural_profile") ? text(m, "procedural_profile") : null;
            String channel = m.has("channel") ? text(m, "channel") : "PRIMARY_AURA";
            int priority = m.has("priority") ? (int) integer(m, "priority", -1000000, 1000000) : 0;
            boolean allowProximity = m.has("allow_proximity_mantle") && bool(m, "allow_proximity_mantle");
            metadata = new Model.EffectMetadata(kind, presList, profile, channel, priority, allowProximity);
        }

        for (var entry : parameterSpecs.entrySet()) {
            if (entry.getValue().mutability() == ParameterMutability.STRUCTURAL) {
                dynamicParameters.add(entry.getKey());
            }
        }
        ParameterLayout parameterLayout = ParameterLayout.of(parameterSpecs, null, defaultParameters);
        normalize(root);
        return new Prepared(root,executableAuthored,authoredJson,metadata,parameterSpecs,defaultParameters,
                dynamicParameters,parameterLayout);
    }

    static void defaultValue(JsonObject o,String key,String value) { if(!o.has(key))o.addProperty(key,value); }

    static void normalize(JsonObject root) {
        for(var e:array(root,"paths")) defaultValue(obj(e),"space","LOCAL");
        for(var e:array(root,"components")) {
            var c=obj(e);
            if(!c.has("activation_seconds"))c.addProperty("activation_seconds",0);
            if(!c.has("path")||c.get("path").isJsonNull()
                    ||(c.get("path").isJsonPrimitive()&&c.get("path").getAsJsonPrimitive().isString()
                    &&Set.of("","NONE").contains(c.get("path").getAsString()))) c.add("path",JsonNull.INSTANCE);
            var emission=obj(c.get("emission")); if(!emission.has("burst_count"))emission.addProperty("burst_count",1);
            for(var entry:array(c,"drivers")) {
                var d=obj(entry); defaultValue(d,"clock","PHASE_TIME"); defaultValue(d,"interpolation","LINEAR");
                if("transform.scale".equals(text(d,"property"))) {
                    require(!(d.has("scalar_keys")&&d.has("vec3_keys")),"CORE_DRIVER_KEYS","drivers","Choose one scale key array");
                    if(d.has("scalar_keys"))d.add("vec3_keys",d.remove("scalar_keys"));
                    String scaleKeys=d.has("vec3_keys")?"vec3_keys":d.has("keys")?"keys":d.has("keyframes")?"keyframes":null;
                    if(scaleKeys!=null)for(var k:array(d,scaleKeys)) {
                        if(k.isJsonArray()) {
                            var pair=k.getAsJsonArray();
                            if(pair.size()==2&&pair.get(1).isJsonPrimitive()&&pair.get(1).getAsJsonPrimitive().isNumber()) {
                                var scalar=pair.get(1);var vector=new JsonArray();vector.add(scalar);vector.add(scalar);vector.add(scalar);
                                pair.set(1,vector);
                            }
                        } else {
                            var key=obj(k);var v=key.get("value");
                            if(v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isNumber()) {
                                var vector=new JsonArray();vector.add(v);vector.add(v);vector.add(v);key.add("value",vector);
                            }
                        }
                    }
                }
            }
        }
    }
}
