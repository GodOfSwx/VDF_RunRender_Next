package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Immutable parameter rebinding and bounded caches of authored templates and variants. */
final class VdfParameterBinding {
    private VdfParameterBinding() {}
    private static final int MAX_BOUND_VARIANTS=64;
    private static final Map<Definition,JsonObject> PARAMETER_TEMPLATES=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Definition,LinkedHashMap<String,Definition>> BOUND_DEFINITIONS=Collections.synchronizedMap(new WeakHashMap<>());
    static Definition bind(Definition definition, Map<String,Double> parameters) {
        Objects.requireNonNull(definition,"definition");
        if(parameters==null||parameters.isEmpty())return definition;

        // A bound Definition carries the complete effective parameter state in
        // defaultParameters.  Always merge partial updates into that state before
        // deciding whether the authored template must be recompiled.  Without this,
        // binding a structural parameter after a value-only parameter could rebuild
        // from the original template and silently restore the earlier value.
        var effectiveParameters=new LinkedHashMap<>(definition.defaultParameters());
        for(var entry:parameters.entrySet()) {
            require(effectiveParameters.containsKey(entry.getKey()),
                    "CORE_PARAMETER","parameters","Undeclared parameter: "+entry.getKey());
            Double value=entry.getValue();
            require(value!=null&&Double.isFinite(value),
                    "CORE_PARAMETER","parameters","Finite parameter required");
            var spec=definition.parameterSpecs().get(entry.getKey());
            effectiveParameters.put(entry.getKey(),spec==null?value:spec.clamp(value));
        }

        boolean hasDynamic = false;
        for (String paramName : parameters.keySet()) {
            // Presence alone is not a field change. In particular, checkpoint restore
            // supplies unchanged load-bound values alongside changed runtime slots;
            // recompiling would rewrite authored identity for those runtime values.
            if (definition.dynamicParameters().contains(paramName)
                    && Double.compare(effectiveParameters.get(paramName),definition.defaultParameters().get(paramName))!=0) {
                hasDynamic = true;
                break;
            }
        }

        if (!hasDynamic) {
            // Immutable fast path: parameters do not affect VDF structure (paths, geometries, components, etc.)
            var specs = definition.parameterSpecs();
            var defaults = definition.defaultParameters();
            for (String key : effectiveParameters.keySet()) {
                require(specs.containsKey(key) || defaults.containsKey(key),
                        "CORE_PARAMETER", "parameters", "Undeclared parameter: " + key);
            }
            var updatedDefaults = new LinkedHashMap<>(defaults);
            boolean anyChanged = false;
            for (var entry : effectiveParameters.entrySet()) {
                Double val = entry.getValue();
                require(val != null && Double.isFinite(val), "CORE_PARAMETER", "parameters", "Finite parameter required");
                var spec = specs.get(entry.getKey());
                double clamped = spec != null ? spec.clamp(val) : val;
                Double prev = updatedDefaults.put(entry.getKey(), clamped);
                if (prev == null || Double.compare(prev, clamped) != 0) {
                    anyChanged = true;
                }
            }
            if (!anyChanged) return definition;

            Definition bound = new Definition(
                    definition.id(), definition.initialPhase(), definition.executableJson(), definition.toVdfJson(),
                    definition.paths(), definition.geometries(), definition.materials(), definition.components(),
                    definition.phases(), definition.transitions(), definition.metadata(),
                    definition.parameterSpecs(), updatedDefaults, definition.dynamicParameters(),
                    ParameterLayout.of(definition.parameterSpecs(), null, updatedDefaults)
            );
            synchronized(PARAMETER_TEMPLATES) {
                var stored = PARAMETER_TEMPLATES.get(definition);
                if (stored != null) PARAMETER_TEMPLATES.put(bound, stored);
            }
            return bound;
        }

        String key=parameterKey(effectiveParameters);
        synchronized(BOUND_DEFINITIONS) {
            var cache=BOUND_DEFINITIONS.get(definition);
            if(cache!=null&&cache.containsKey(key))return cache.get(key);
        }
        JsonObject template;
        synchronized(PARAMETER_TEMPLATES) {
            var stored=PARAMETER_TEMPLATES.get(definition);
            template=stored==null?obj(parse(definition.toVdfJson())):stored.deepCopy();
        }
        Definition bound=loadAuthored(template,effectiveParameters);
        synchronized(BOUND_DEFINITIONS) {
            var cache=BOUND_DEFINITIONS.computeIfAbsent(definition,ignored->new LinkedHashMap<>(16,.75F,true));
            cache.put(key,bound);
            while(cache.size()>MAX_BOUND_VARIANTS)cache.remove(cache.keySet().iterator().next());
        }
        return bound;
    }

    static Definition bindPermissive(Definition definition, Map<String,Double> parameters) {
        Objects.requireNonNull(definition,"definition");
        if(parameters==null||parameters.isEmpty())return definition;
        var declared=definition.defaultParameters().keySet();
        var filtered=new LinkedHashMap<String,Double>();
        for(var entry:parameters.entrySet()) {
            if(declared.contains(entry.getKey())) {
                filtered.put(entry.getKey(),entry.getValue());
            }
        }
        return bind(definition,filtered);
    }

    static String parameterKey(Map<String,Double> parameters) {
        var names=new ArrayList<>(parameters.keySet());Collections.sort(names);
        var key=new StringBuilder();
        for(var name:names) {
            Double value=parameters.get(name);
            key.append(name.length()).append(':').append(name).append('=')
                    .append(value==null?"null":Double.toHexString(value)).append(';');
        }
        return key.toString();
    }

    static Definition loadPermissive(String json, Map<String,Double> parameters) {
        if(parameters==null||parameters.isEmpty())return loadAuthored(obj(parse(json)),Map.of());
        JsonObject parsed=obj(parse(json));
        JsonObject lowered=AuthoringPipeline.lowerGameplay(parsed);
        String paramKey=lowered.has("parameters")?"parameters":(lowered.has("default_parameters")?"default_parameters":null);
        var filtered=new LinkedHashMap<String,Double>();
        if(paramKey!=null&&lowered.get(paramKey).isJsonObject()) {
            var declaredObj=lowered.getAsJsonObject(paramKey);
            for(var entry:parameters.entrySet()) {
                if(declaredObj.has(entry.getKey())) {
                    filtered.put(entry.getKey(),entry.getValue());
                }
            }
        }
        return loadAuthored(parsed,filtered);
    }

    static Definition loadAuthored(JsonObject authored,Map<String,Double> parameters) {
        var definition=VdfDefinitionDecoder.decode(authored,parameters);
        remember(definition,authored);
        return definition;
    }

    static void remember(Definition definition,JsonObject authored) {
        PARAMETER_TEMPLATES.put(definition,authored.deepCopy());
    }
}
