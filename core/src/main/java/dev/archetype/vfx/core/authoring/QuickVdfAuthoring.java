package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Lowers compact Quick VDF layers and phase composition into the regular VDF v1 document. */
final class QuickVdfAuthoring {
    private static final int MAX_LAYERS = 128;
    private static final int MAX_PHASES = 64;
    private static final int MAX_TOTAL_LAYERS = 512;
    private static final int MAX_MATERIAL_MERGE_DEPTH = 16;
    private static final int MAX_TEMPLATE_INHERITANCE_DEPTH = 16;

    private QuickVdfAuthoring() {}

    private record QuickPhase(String id, JsonArray layers, JsonObject defaults, JsonObject completion,
                              JsonArray sounds, String location) {
        String layerLocation(int index) { return location + ".layers[" + index + "]"; }
    }

    static JsonObject lower(JsonObject authored) {
        return lower(authored, new ArrayList<>());
    }
    static JsonObject lower(JsonObject authored, List<GameplayInputSpec> inputs) {
        return lower(authored,inputs,new ArrayList<>());
    }
    static JsonObject lower(JsonObject authored, List<GameplayInputSpec> inputs, List<GameplayFlowSpec> flows) {
        if (!authored.has("quick")) return authored;
        require(!authored.has("paths") && !authored.has("geometries") && !authored.has("materials")
                        && !authored.has("components") && !authored.has("composition"),
                "CORE_QUICK_CONFLICT", "quick", "Quick authoring cannot be mixed with expanded VDF collections");

        JsonObject quick = object(authored.get("quick"), "quick", "path", "paths", "geometries", "materials",
                "defaults", "templates", "layers", "phases", "transitions", "initial_phase", "recipes", "quality");
        quick = QuickVdfRecipeAuthoring.expand(quick);
        JsonObject output = authored.deepCopy();
        output.remove("quick");

        JsonArray paths = lowerPaths(quick);
        JsonObject geometries = namedDefinitions(quick, "geometries", "CORE_QUICK_GEOMETRY");
        JsonObject materials = namedDefinitions(quick, "materials", "CORE_QUICK_MATERIAL");
        JsonObject templates = resolveTemplates(namedTemplates(quick));
        JsonArray components = new JsonArray();
        JsonArray phases = new JsonArray();
        JsonObject globalDefaults = quick.has("defaults") ? layerDefaults(quick.get("defaults"), "quick.defaults") : new JsonObject();
        List<QuickPhase> quickPhases = normalizePhases(quick, globalDefaults);
        int totalLayers = 0;

        for (QuickPhase quickPhase : quickPhases) {
            JsonArray phaseComponents = new JsonArray();
            JsonArray layers = expandPhaseLayers(quickPhase, templates);
            totalLayers += layers.size();
            require(totalLayers <= MAX_TOTAL_LAYERS, "CORE_QUICK_LIMIT", "quick.phases",
                    "Quick effects support at most 512 layers across all phases");
            for (int i = 0; i < layers.size(); i++) {
                String at = quickPhase.layerLocation(i);
                JsonObject authoredLayer = object(layers.get(i), at, "id", "template", "geometry", "shape", "material", "path", "role",
                        "life", "activation", "emit", "animate", "offset", "scale", "rotation", "orientation", "offset_space", "uv_scroll",
                    "parent", "inherit", "repeat_along_path", "track", "flow");
                JsonObject layer = authoredLayer;
                require(layer.has("id"), "CORE_QUICK_LAYER", at + ".id", "Layer id is required");
                String id = text(layer, "id");
                require(identifier(id), "CORE_QUICK_LAYER", at + ".id", "Layer id must be a simple identifier");
                require(layer.has("geometry") != layer.has("shape"), "CORE_QUICK_LAYER", at,
                        "Specify exactly one of geometry (a named geometry) or shape (an inline geometry object)");
                String geometryId;
                if (layer.has("geometry")) {
                    geometryId = string(layer.get("geometry"), at + ".geometry");
                    require(geometries.has(geometryId), "CORE_QUICK_REFERENCE", at + ".geometry",
                            "Unknown quick geometry: " + geometryId);
                } else {
                    geometryId = id + "_geometry";
                    require(!geometries.has(geometryId), "CORE_QUICK_GEOMETRY", at + ".shape",
                            "Generated geometry id collides with a named geometry");
                    JsonObject shape = obj(layer.get("shape"));
                    require(shape.has("kind"), "CORE_QUICK_GEOMETRY", at + ".shape.kind", "Inline geometry kind is required");
                    geometries.add(geometryId, withId(shape, geometryId));
                }

                String materialId;
                if (layer.has("material")) {
                    JsonElement material = layer.get("material");
                    if (material.isJsonPrimitive() && material.getAsJsonPrimitive().isString()) {
                        materialId = material.getAsString();
                        require(materials.has(materialId), "CORE_QUICK_REFERENCE", at + ".material",
                                "Unknown quick material: " + materialId);
                    } else if (material.isJsonObject()) {
                        materialId = id + "_material";
                        require(!materials.has(materialId), "CORE_QUICK_MATERIAL", at + ".material",
                                "Generated material id collides with a named material");
                        materials.add(materialId, withId(obj(material), materialId));
                    } else {
                        throw new CoreException("CORE_QUICK_MATERIAL", at + ".material",
                                "Material must be a named material or an inline material object");
                    }
                } else {
                    materialId = id + "_material";
                    require(!materials.has(materialId), "CORE_QUICK_MATERIAL", at + ".material",
                            "Generated material id collides with a named material");
                    JsonObject material = withId(defaultMaterial(), materialId);
                    materials.add(materialId, material);
                }
                if (layer.has("uv_scroll")) {
                    JsonObject material = materials.getAsJsonObject(materialId).deepCopy();
                    material.addProperty("id", id + "_scroll_material");
                    JsonArray velocity = normalizeUvScroll(layer.get("uv_scroll"), at + ".uv_scroll");
                    JsonArray legacyVelocity = velocity.deepCopy();
                    legacyVelocity.add(0);
                    material.add("uv_scroll", legacyVelocity);
                    if (materialHasSurface(material, materials)) {
                        JsonObject surface = material.has("surface") ? obj(material.get("surface")).deepCopy() : new JsonObject();
                        JsonObject uv = surface.has("uv") ? obj(surface.get("uv")).deepCopy() : new JsonObject();
                        uv.add("velocity", velocity);
                        surface.add("uv", uv);
                        material.add("surface", surface);
                    }
                    materialId = id + "_scroll_material";
                    require(!materials.has(materialId), "CORE_QUICK_MATERIAL", at + ".uv_scroll", "Generated material id collides with a named material");
                    materials.add(materialId, material);
                }

                JsonObject component = new JsonObject();
                component.addProperty("id", id);
                component.addProperty("role", layer.has("role") ? token(layer, "role", "CORE", "SECONDARY", "DECORATIVE")
                        : (i == 0 ? "CORE" : "SECONDARY"));
                component.addProperty("geometry", geometryId);
                component.addProperty("material", materialId);
                String pathId = layer.has("path") ? string(layer.get("path"), at + ".path") : firstPath(paths);
                component.addProperty("path", pathId);
                component.addProperty("activation_seconds", layer.has("activation")
                        ? numeric(layer.get("activation"), at + ".activation", 0, 3600) : 0);
                JsonObject emit = layer.has("emit") ? lowerEmission(layer.get("emit"), layer, at) : defaultEmission(layer);
                component.add("emission", emit);
                component.add("drivers", layer.has("animate") ? lowerAnimations(layer.get("animate"), at + ".animate", layer.get("life")) : new JsonArray());
                if (layer.has("track")) {
                    require(!layer.has("flow"),"CORE_GAMEPLAY_FLOW",at,"A layer cannot be both a tracked mesh and a particle flow emitter");
                    require(!layer.has("parent")&&!layer.has("repeat_along_path")
                                    && (!layer.has("orientation")||text(layer,"orientation").equals("FIXED")),
                            "CORE_GAMEPLAY_INPUT",at,"Tracked splines require an unparented FIXED frame without path repeats");
                    GameplayInputSpec input = GameplayInputSpec.parse(id, obj(layer.get("track")));
                    lowerTracking(input, geometries, materials, paths, output, component);
                    inputs.add(input);
                }
                if(layer.has("flow")) {
                    GameplayFlowSpec flow=GameplayFlowSpec.parse(id,obj(layer.get("flow")));
                    String parameterKey=output.has("default_parameters")?"default_parameters":"parameters";
                    JsonObject parameters=output.has(parameterKey)?obj(output.get(parameterKey)):new JsonObject();
                    GameplayFlowControls.addControls(flow,parameters);output.add(parameterKey,parameters);flows.add(flow);
                }
                copyIfPresent(layer, component, "offset");
                copyIfPresent(layer, component, "scale");
                copyIfPresent(layer, component, "rotation");
                copyIfPresent(layer, component, "orientation");
                copyIfPresent(layer, component, "offset_space");
                copyIfPresent(layer, component, "parent");
                copyIfPresent(layer, component, "inherit");
                copyIfPresent(layer, component, "repeat_along_path");
                components.add(component);
                phaseComponents.add(new JsonPrimitive(id));
            }
            JsonObject phase = new JsonObject();
            phase.addProperty("id", quickPhase.id());
            phase.add("components", phaseComponents);
            phase.add("completion", quickPhase.completion().deepCopy());
            if (quickPhase.sounds() != null) phase.add("sounds", quickPhase.sounds().deepCopy());
            phases.add(phase);
        }

        output.add("paths", paths);
        output.add("geometries", toArray(geometries));
        output.add("materials", toArray(resolveMaterialInheritance(materials)));
        output.add("components", components);
        JsonObject composition = new JsonObject();
        composition.addProperty("initial_phase", quick.has("initial_phase")
                ? string(quick.get("initial_phase"), "quick.initial_phase") : quickPhases.get(0).id());
        composition.add("phases", phases);
        composition.add("transitions", quick.has("transitions") ? array(quick, "transitions").deepCopy() : new JsonArray());
        output.add("composition", composition);
        QuickVdfQualityAuthoring.apply(quick,output);
        validateInputGraphs(inputs);
        for(var flow:flows) {
            var edges=new HashSet<String>();
            for(var input:inputs)if(flow.graph().equals(input.graph()))edges.add(input.edge());
            require(!edges.isEmpty()&&(flow.weights().isEmpty()||edges.equals(flow.weights().keySet())),
                    "CORE_GAMEPLAY_FLOW",flow.emitter(),"Flow must reference a declared graph; weight keys must match all edges");
        }
        return output;
    }

    private static void lowerTracking(GameplayInputSpec input, JsonObject geometries, JsonObject materials,
                                       JsonArray paths, JsonObject output, JsonObject component) {
        String id=input.component(),shapeId=text(component,"geometry");
        JsonObject shape=geometries.getAsJsonObject(shapeId).deepCopy();
        require(text(shape,"kind").equals("SPLINE_MESH")&&shape.has("control_points"),
                "CORE_GAMEPLAY_INPUT",id,"Tracking requires SPLINE_MESH control points");
        JsonArray original=array(shape,"control_points");
        require(original.size()>=2&&original.size()<=32&&(input.kind()==GameplayInputSpec.Kind.ROUTE||original.size()==4),
                "CORE_GAMEPLAY_INPUT",id,"Beam/graph requires four knots; route supports 2 to 32");
        for(JsonElement value:array(component,"drivers")) {
            require(!text(obj(value),"property").startsWith("transform."),"CORE_GAMEPLAY_INPUT",id,
                    "Tracking owns the mesh transform; animate shape or material properties instead");
        }
        String parameterKey=output.has("default_parameters")?"default_parameters":"parameters";
        JsonObject parameters=output.has(parameterKey)?obj(output.get(parameterKey)):new JsonObject();
        JsonArray points=new JsonArray();
        for(int i=0;i<original.size();i++) {
            JsonArray point=original.get(i).getAsJsonArray();
            require(point.size()==3,"CORE_GAMEPLAY_INPUT",id,"Seed control points require XYZ");
            JsonArray coordinates=new JsonArray();
            for(int axis=0;axis<3;axis++) {
                String name="track_"+id+"_p"+i+"_"+"xyz".charAt(axis);
                double value=numeric(point.get(axis),id+".control_points",-1_000_000,1_000_000);
                addInputParameter(parameters,name,value,-1_000_000,1_000_000);
                JsonObject reference=new JsonObject();reference.addProperty("parameter",name);coordinates.add(reference);
            }
            points.add(coordinates);
        }
        shape.add("control_points",points);
        String trackedShape=id+"_tracking_geometry";
        require(!geometries.has(trackedShape),"CORE_GAMEPLAY_INPUT",id,"Generated tracking geometry conflict");
        shape.addProperty("id",trackedShape);geometries.add(trackedShape,shape);component.addProperty("geometry",trackedShape);
        String pathId=id+"_tracking_anchor";
        for(JsonElement path:paths)require(!text(obj(path),"id").equals(pathId),"CORE_GAMEPLAY_INPUT",id,"Generated tracking path conflict");
        JsonObject path=new JsonObject();path.addProperty("id",pathId);path.addProperty("kind","LINEAR");path.addProperty("space","WORLD");
        path.add("start",vector(0,0,0));path.add("end",vector(0,0,0));paths.add(path);component.addProperty("path",pathId);
        JsonObject frame=new JsonObject();frame.addProperty("space","WORLD");component.add("orientation_frame",frame);
        if(input.kind()==GameplayInputSpec.Kind.GRAPH) {
            if(parameters.has(input.visibilityParameter())) {
                JsonElement authored=parameters.get(input.visibilityParameter());
                require(!authored.isJsonObject()||!authored.getAsJsonObject().has("mutability")
                                ||token(obj(authored),"mutability","RUNTIME","STRUCTURAL").equals("RUNTIME"),
                        "CORE_GAMEPLAY_INPUT",input.visibilityParameter(),"Graph visibility must be a RUNTIME parameter");
            } else addInputParameter(parameters,input.visibilityParameter(),0,0,1);
            String materialId=text(component,"material"),trackedMaterial=id+"_tracking_material";
            require(!materials.has(trackedMaterial),"CORE_GAMEPLAY_INPUT",id,"Generated tracking material conflict");
            JsonObject material=resolveMaterialInheritance(materials).getAsJsonObject(materialId).deepCopy();
            JsonArray color=array(material,"color");color.set(3,multiplyInput(color.get(3),input.visibilityParameter()));
            material.addProperty("id",trackedMaterial);materials.add(trackedMaterial,material);component.addProperty("material",trackedMaterial);
            // Opacity drivers remain numeric VDF curves. The presentation adapter gates
            // the final opacity using this visibility slot after driver evaluation.
        }
        output.add(parameterKey,parameters);
    }
    private static JsonObject multiplyInput(JsonElement value,String parameter) {
        JsonObject reference=new JsonObject();reference.addProperty("parameter",parameter);
        JsonArray factors=new JsonArray();factors.add(value.deepCopy());factors.add(reference);
        JsonObject result=new JsonObject();result.add("mul",factors);return result;
    }
    private static void addInputParameter(JsonObject parameters,String name,double value,double min,double max) {
        require(!parameters.has(name),"CORE_GAMEPLAY_INPUT",name,"Generated tracking parameter conflicts with an authored parameter");
        JsonObject spec=new JsonObject();spec.addProperty("default",value);spec.addProperty("min",min);spec.addProperty("max",max);spec.addProperty("mutability","RUNTIME");
        parameters.add(name,spec);
    }
    private static void validateInputGraphs(List<GameplayInputSpec> inputs) {
        var groups=new java.util.LinkedHashMap<String,List<GameplayInputSpec>>();
        for(var input:inputs)if(input.kind()==GameplayInputSpec.Kind.GRAPH)groups.computeIfAbsent(input.graph(),key->new ArrayList<>()).add(input);
        for(var group:groups.values()){
            String root=group.getFirst().root();
            var edges=new ArrayList<SplineGraphTopology.Edge>();
            for(var input:group){require(root.equals(input.root()),"CORE_GAMEPLAY_INPUT",input.graph(),"All graph branches require the same root");edges.add(new SplineGraphTopology.Edge(input.edge(),input.source(),input.target()));}
            try{new SplineGraphTopology(root,edges);}catch(IllegalArgumentException invalid){throw new CoreException("CORE_GAMEPLAY_INPUT",group.getFirst().graph(),invalid.getMessage());}
        }
    }

    private static JsonArray expandPhaseLayers(QuickPhase phase, JsonObject templates) {
        JsonArray result = new JsonArray();
        for (int i = 0; i < phase.layers().size(); i++) {
            String at = phase.layerLocation(i);
            JsonObject authored = obj(phase.layers().get(i));
            JsonObject layer = phase.defaults().deepCopy();
            if (authored.has("template")) {
                String id = string(authored.get("template"), at + ".template");
                require(templates.has(id), "CORE_QUICK_REFERENCE", at + ".template", "Unknown quick layer template: " + id);
                layer = mergeLayer(layer, templates.getAsJsonObject(id));
            }
            JsonObject overrides = authored.deepCopy();
            overrides.remove("template");
            layer = mergeLayer(layer, overrides);
            if(layer.has("enabled")) {
                boolean enabled=bool(layer,"enabled");layer.remove("enabled");
                if(!enabled)continue;
            }
            for (JsonElement item : QuickVdfPatternAuthoring.expand(layer, at)) result.add(item);
            require(result.size() <= MAX_LAYERS, "CORE_QUICK_LIMIT", at, "Expanded phases support at most 128 layers");
        }
        return result;
    }

    private static List<QuickPhase> normalizePhases(JsonObject quick, JsonObject globalDefaults) {
        boolean hasCompactPhases = quick.has("phases");
        require(!(hasCompactPhases && quick.has("layers")), "CORE_QUICK_CONFLICT", "quick",
                "Specify quick.layers or quick.phases, not both");
        if (!hasCompactPhases) {
            require(!quick.has("transitions") && !quick.has("initial_phase"), "CORE_QUICK_COMPOSITION", "quick",
                    "quick.transitions and quick.initial_phase require quick.phases");
            JsonArray layers = array(quick, "layers");
            require(!layers.isEmpty() && layers.size() <= MAX_LAYERS, "CORE_QUICK_LIMIT", "quick.layers",
                    "Quick effects require 1 to 128 layers");
            return List.of(new QuickPhase("active", layers, globalDefaults, allComponentsCompletion(), null, "quick"));
        }

        JsonArray authoredPhases = array(quick, "phases");
        require(!authoredPhases.isEmpty() && authoredPhases.size() <= MAX_PHASES, "CORE_QUICK_LIMIT", "quick.phases",
                "Quick effects require 1 to 64 phases");
        ArrayList<QuickPhase> result = new ArrayList<>(authoredPhases.size());
        HashSet<String> ids = new HashSet<>();
        for (int i = 0; i < authoredPhases.size(); i++) {
            String location = "quick.phases[" + i + "]";
            JsonObject authored = object(authoredPhases.get(i), location, "id", "layers", "defaults", "completion", "sounds");
            String id = text(authored, "id");
            require(identifier(id), "CORE_QUICK_PHASE", location + ".id", "Phase id must be a simple identifier");
            require(ids.add(id), "CORE_QUICK_PHASE", location + ".id", "Phase ids must be unique");
            JsonArray layers = array(authored, "layers");
            require(layers.size() <= MAX_LAYERS, "CORE_QUICK_LIMIT", location + ".layers",
                    "Each quick phase supports at most 128 layers");
            JsonObject defaults = globalDefaults.deepCopy();
            if (authored.has("defaults")) defaults = mergeLayer(defaults, layerDefaults(authored.get("defaults"), location + ".defaults"));
            JsonObject completion = authored.has("completion")
                    ? obj(authored.get("completion")).deepCopy() : allComponentsCompletion();
            JsonArray sounds = authored.has("sounds") ? array(authored, "sounds").deepCopy() : null;
            result.add(new QuickPhase(id, layers, defaults, completion, sounds, location));
        }
        return List.copyOf(result);
    }

    private static JsonObject layerDefaults(JsonElement value, String location) {
        return object(value, location, "material", "path", "role", "life", "activation", "emit", "animate",
                "offset", "scale", "rotation", "orientation", "offset_space", "uv_scroll", "parent", "inherit",
                "repeat_along_path", "pattern", "track", "flow", "enabled");
    }

    private static JsonObject allComponentsCompletion() {
        JsonObject completion = new JsonObject();
        completion.addProperty("kind", "ALL_COMPONENTS");
        return completion;
    }

    private static JsonArray lowerPaths(JsonObject quick) {
        JsonArray result = new JsonArray();
        if (quick.has("path") && quick.has("paths")) {
            throw new CoreException("CORE_QUICK_PATH", "quick", "Specify path or paths, not both");
        }
        if (quick.has("path")) {
            JsonObject path = obj(quick.get("path"));
            JsonObject copy = path.deepCopy();
            copy.addProperty("id", "quick_path");
            result.add(copy);
        } else if (quick.has("paths")) {
            JsonObject source = obj(quick.get("paths"));
            require(!source.entrySet().isEmpty() && source.size() <= 32, "CORE_QUICK_LIMIT", "quick.paths",
                    "Quick paths require 1 to 32 named paths");
            for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
                require(identifier(entry.getKey()), "CORE_QUICK_PATH", "quick.paths", "Path names must be simple identifiers");
                JsonObject copy = obj(entry.getValue()).deepCopy();
                copy.addProperty("id", entry.getKey());
                result.add(copy);
            }
        } else {
            JsonObject anchor = new JsonObject();
            anchor.addProperty("id", "quick_path");
            anchor.addProperty("kind", "LINEAR");
            anchor.addProperty("space", "LOCAL");
            anchor.add("start", vector(0, 0, 0));
            anchor.add("end", vector(0, 0, 0));
            result.add(anchor);
        }
        return result;
    }

    private static JsonObject namedDefinitions(JsonObject quick, String key, String errorCode) {
        JsonObject result = new JsonObject();
        if (!quick.has(key)) return result;
        JsonObject values = obj(quick.get(key));
        require(values.size() <= 256, "CORE_QUICK_LIMIT", "quick." + key, "At most 256 named definitions are allowed");
        for (Map.Entry<String, JsonElement> entry : values.entrySet()) {
            require(identifier(entry.getKey()), errorCode, "quick." + key, "Definition names must be simple identifiers");
            result.add(entry.getKey(), withId(obj(entry.getValue()), entry.getKey()));
        }
        return result;
    }

    private static JsonObject namedTemplates(JsonObject quick) {
        JsonObject result = new JsonObject();
        if (!quick.has("templates")) return result;
        JsonObject source = obj(quick.get("templates"));
        require(source.size() <= 64, "CORE_QUICK_LIMIT", "quick.templates",
                "At most 64 named layer templates are allowed");
        for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
            require(identifier(entry.getKey()), "CORE_QUICK_LAYER", "quick.templates",
                    "Template names must be simple identifiers");
            JsonObject template = object(entry.getValue(), "quick.templates." + entry.getKey(), "extends", "geometry", "shape",
                    "material", "path", "role", "life", "activation", "emit", "animate", "offset", "scale",
                    "rotation", "orientation", "offset_space", "uv_scroll", "parent", "inherit", "repeat_along_path", "pattern", "track", "flow", "enabled");
            result.add(entry.getKey(), template);
        }
        return result;
    }

    private static JsonObject resolveTemplates(JsonObject source) {
        java.util.HashMap<String, Integer> depths = new java.util.HashMap<>();
        java.util.HashSet<String> visiting = new java.util.HashSet<>();
        for (String id : source.keySet()) validateTemplateDepth(id, source, depths, visiting);
        JsonObject resolved = new JsonObject();
        java.util.HashMap<String, Integer> states = new java.util.HashMap<>();
        for (String id : source.keySet()) resolveTemplate(id, source, resolved, states);
        return resolved;
    }

    private static int validateTemplateDepth(String id, JsonObject source, java.util.Map<String, Integer> depths,
                                             java.util.Set<String> visiting) {
        Integer resolvedDepth = depths.get(id);
        if (resolvedDepth != null) return resolvedDepth;
        String location = "quick.templates." + id;
        require(source.has(id), "CORE_QUICK_REFERENCE", location, "Unknown layer template: " + id);
        require(visiting.add(id), "CORE_QUICK_TEMPLATE_CYCLE", location,
                "Layer template inheritance contains a cycle at " + id);
        JsonObject authored = source.getAsJsonObject(id);
        int depth = 1;
        if (authored.has("extends")) {
            String parent = string(authored.get("extends"), location + ".extends");
            require(source.has(parent), "CORE_QUICK_REFERENCE", location + ".extends",
                    "Unknown base layer template: " + parent);
            depth += validateTemplateDepth(parent, source, depths, visiting);
        }
        require(depth <= MAX_TEMPLATE_INHERITANCE_DEPTH, "CORE_QUICK_TEMPLATE_DEPTH", location,
                "Layer template inheritance exceeds 16 levels");
        visiting.remove(id);
        depths.put(id, depth);
        return depth;
    }

    private static JsonObject resolveTemplate(String id, JsonObject source, JsonObject resolved,
                                              java.util.Map<String, Integer> states) {
        if (resolved.has(id)) return resolved.getAsJsonObject(id);
        String location = "quick.templates." + id;
        int state = states.getOrDefault(id, 0);
        require(state != 1, "CORE_QUICK_TEMPLATE_CYCLE", location,
                "Layer template inheritance contains a cycle at " + id);
        states.put(id, 1);
        JsonObject authored = source.getAsJsonObject(id);
        JsonObject result = new JsonObject();
        if (authored.has("extends")) {
            String parent = string(authored.get("extends"), location + ".extends");
            require(source.has(parent), "CORE_QUICK_REFERENCE", location + ".extends",
                    "Unknown base layer template: " + parent);
            result = resolveTemplate(parent, source, resolved, states).deepCopy();
        }
        JsonObject overrides = authored.deepCopy();
        overrides.remove("extends");
        result = mergeLayer(result, overrides);
        states.put(id, 2);
        resolved.add(id, result);
        return result;
    }

    private static JsonObject withId(JsonObject source, String id) {
        JsonObject result = source.deepCopy();
        result.addProperty("id", id);
        return result;
    }

    private static JsonObject mergeLayer(JsonObject defaults, JsonObject layer) {
        JsonObject result = defaults.deepCopy();
        for (Map.Entry<String, JsonElement> entry : layer.entrySet()) {
            String key = entry.getKey();
            if ((key.equals("emit") || key.equals("animate")) && result.has(key)
                    && result.get(key).isJsonObject() && entry.getValue().isJsonObject()) {
                JsonObject merged = result.getAsJsonObject(key).deepCopy();
                for (Map.Entry<String, JsonElement> nested : entry.getValue().getAsJsonObject().entrySet()) {
                    merged.add(nested.getKey(), nested.getValue().deepCopy());
                }
                result.add(key, merged);
            } else {
                result.add(key, entry.getValue().deepCopy());
            }
        }
        return result;
    }

    private static JsonObject resolveMaterialInheritance(JsonObject source) {
        JsonObject resolved = new JsonObject();
        java.util.HashMap<String, Integer> states = new java.util.HashMap<>();
        for (String id : source.keySet()) resolveMaterial(id, source, resolved, states);
        return resolved;
    }

    private static boolean materialHasSurface(JsonObject material, JsonObject materials) {
        JsonObject current = material;
        java.util.HashSet<String> visited = new java.util.HashSet<>();
        while (true) {
            if (current.has("surface")) return true;
            if (!current.has("extends")) return false;
            String parent = string(current.get("extends"), "quick.materials.extends");
            require(materials.has(parent), "CORE_QUICK_REFERENCE", "quick.materials.extends",
                    "Unknown base material: " + parent);
            if (!visited.add(parent)) return false;
            current = materials.getAsJsonObject(parent);
        }
    }

    private static JsonObject resolveMaterial(String id, JsonObject source, JsonObject resolved,
                                              java.util.Map<String, Integer> states) {
        if (resolved.has(id)) return resolved.getAsJsonObject(id);
        int state = states.getOrDefault(id, 0);
        require(state != 1, "CORE_QUICK_MATERIAL_CYCLE", "quick.materials." + id,
                "Material inheritance contains a cycle at " + id);
        states.put(id, 1);
        JsonObject authored = source.getAsJsonObject(id);
        JsonObject result = new JsonObject();
        if (authored.has("extends")) {
            String parent = string(authored.get("extends"), "quick.materials." + id + ".extends");
            require(source.has(parent), "CORE_QUICK_REFERENCE", "quick.materials." + id + ".extends",
                    "Unknown base material: " + parent);
            result = resolveMaterial(parent, source, resolved, states).deepCopy();
        }
        for (Map.Entry<String, JsonElement> entry : authored.entrySet()) {
            String key = entry.getKey();
            if (key.equals("extends") || key.equals("id")) continue;
            if (entry.getValue().isJsonNull()) {
                result.remove(key);
                continue;
            }
            JsonElement inherited = result.get(key);
            result.add(key, inherited != null && inherited.isJsonObject() && entry.getValue().isJsonObject()
                    ? mergeObjects(inherited.getAsJsonObject(), entry.getValue().getAsJsonObject())
                    : entry.getValue().deepCopy());
        }
        result.addProperty("id", id);
        states.put(id, 2);
        resolved.add(id, result);
        return result;
    }

    private static JsonObject mergeObjects(JsonObject base, JsonObject override) {
        return mergeObjects(base, override, 0);
    }

    private static JsonObject mergeObjects(JsonObject base, JsonObject override, int depth) {
        require(depth < MAX_MATERIAL_MERGE_DEPTH, "CORE_QUICK_MATERIAL_DEPTH", "quick.materials",
                "Nested material objects exceed the supported merge depth");
        JsonObject result = base.deepCopy();
        for (Map.Entry<String, JsonElement> entry : override.entrySet()) {
            if (entry.getValue().isJsonNull()) {
                result.remove(entry.getKey());
                continue;
            }
            JsonElement previous = result.get(entry.getKey());
            result.add(entry.getKey(), previous != null && previous.isJsonObject() && entry.getValue().isJsonObject()
                    ? mergeObjects(previous.getAsJsonObject(), entry.getValue().getAsJsonObject(), depth + 1)
                    : entry.getValue().deepCopy());
        }
        return result;
    }

    private static JsonObject lowerEmission(JsonElement element, JsonObject layer, String location) {
        JsonObject authored = object(element, location + ".emit", "count", "rate", "life", "motion", "particles");
        JsonObject result = new JsonObject();
        if (authored.has("count") && authored.get("count").isJsonObject()) {
            // Resolve the shared parameter form before the strict integer parser and quality cap.
            // Invalid objects still fail in resolveParameters/the executable emission parser.
            copy(authored.get("count"), result, "burst_count");
        } else result.addProperty("burst_count", authored.has("count") ? integer(authored, "count", 0, Integer.MAX_VALUE) : 1);
        if (authored.has("rate")) copy(authored.get("rate"), result, "rate_per_second");
        else result.addProperty("rate_per_second", 0);
        if (authored.has("life")) copy(authored.get("life"), result, "element_lifetime_seconds");
        else if (layer.has("life")) copy(layer.get("life"), result, "element_lifetime_seconds");
        else result.addProperty("element_lifetime_seconds", 1);
        copyIfPresent(authored, result, "motion");
        if (authored.has("particles")) copy(authored.get("particles"), result, "particle_simulation");
        return result;
    }

    private static JsonObject defaultEmission(JsonObject layer) {
        JsonObject result = new JsonObject();
        result.addProperty("burst_count", 1);
        result.addProperty("rate_per_second", 0);
        if (layer.has("life")) copy(layer.get("life"), result, "element_lifetime_seconds");
        else result.addProperty("element_lifetime_seconds", 1);
        return result;
    }

    private static JsonArray lowerAnimations(JsonElement element, String location, JsonElement authoredLife) {
        JsonObject animations = obj(element);
        require(animations.size() <= 64, "CORE_QUICK_LIMIT", location, "At most 64 animated properties are allowed");
        JsonArray result = new JsonArray();
        java.util.HashSet<String> properties = new java.util.HashSet<>();
        double defaultDuration = authoredLife != null && authoredLife.isJsonPrimitive()
                && authoredLife.getAsJsonPrimitive().isNumber() && authoredLife.getAsDouble() > 0
                ? authoredLife.getAsDouble() : 1.0;
        for (Map.Entry<String, JsonElement> entry : animations.entrySet()) {
            String property = entry.getKey();
            if (property.equals("fade") || property.equals("grow") || property.equals("pulse")
                    || property.equals("spin") || property.equals("move")
                    || property.equals("tint") || property.equals("glow")) {
                JsonObject shorthand = lowerAnimationShorthand(property, entry.getValue(), location + "." + property, defaultDuration);
                String target = shorthand.get("property").getAsString();
                require(properties.add(target), "CORE_QUICK_ANIMATION", location + "." + property,
                        "More than one shorthand or driver targets " + target);
                result.add(shorthand);
                continue;
            }
            JsonObject driver = new JsonObject();
            driver.addProperty("property", property);
            require(properties.add(property), "CORE_QUICK_ANIMATION", location + "." + property,
                    "More than one shorthand or driver targets " + property);
            driver.addProperty("clock", "ELEMENT_AGE");
            driver.addProperty("interpolation", "LINEAR");
            JsonElement keys = entry.getValue();
            if (keys.isJsonObject()) {
                JsonObject options = object(keys, location + "." + property, "keys", "clock", "ease");
                require(options.has("keys"), "CORE_QUICK_ANIMATION", location + "." + property, "Animation keys are required");
                driver.add("keys", normalizeKeys(options.get("keys"), location + "." + property + ".keys"));
                if (options.has("clock")) driver.add("clock", options.get("clock").deepCopy());
                if (options.has("ease")) driver.add("interpolation", options.get("ease").deepCopy());
            } else {
                driver.add("keys", normalizeKeys(keys, location + "." + property + ".keys"));
            }
            result.add(driver);
        }
        return result;
    }

    private static JsonObject lowerAnimationShorthand(String name, JsonElement authored, String location, double defaultDuration) {
        JsonObject options;
        if (authored.isJsonObject()) {
            options = switch (name) {
                case "fade" -> object(authored, location, "from", "to", "duration", "delay", "ease", "clock");
                case "grow" -> object(authored, location, "from", "to", "duration", "delay", "ease", "clock");
                case "pulse" -> object(authored, location, "min", "max", "cycles", "duration", "delay", "ease", "clock");
                case "spin" -> object(authored, location, "degrees", "from_degrees", "duration", "delay", "axis", "ease", "clock");
                case "move" -> object(authored, location, "from", "to", "duration", "delay", "ease", "clock");
                case "tint", "glow" -> object(authored, location, "from", "to", "duration", "delay", "ease", "clock");
                default -> throw new IllegalArgumentException("Unknown quick animation shorthand");
            };
        } else {
            require(name.equals("spin") && authored.isJsonPrimitive() && authored.getAsJsonPrimitive().isNumber(),
                    "CORE_QUICK_ANIMATION", location, "Animation shorthand values must be option objects; spin also accepts degrees");
            options = new JsonObject();
            options.add("degrees", authored.deepCopy());
        }
        double duration = options.has("duration") ? numeric(options.get("duration"), location + ".duration", 0.000001, 3600) : defaultDuration;
        double delay = options.has("delay") ? numeric(options.get("delay"), location + ".delay", 0, 3600) : 0;
        require(Double.isFinite(duration) && duration > 0 && duration <= 3600,
                "CORE_QUICK_ANIMATION", location + ".duration", "Shorthand duration must be within (0, 3600]");
        require(delay + duration <= 3600, "CORE_QUICK_ANIMATION", location + ".delay", "Delay plus duration cannot exceed 3600 seconds");
        String clock = options.has("clock") ? string(options.get("clock"), location + ".clock") : "ELEMENT_AGE";
        String ease = options.has("ease") ? string(options.get("ease"), location + ".ease") : "EASE_IN_OUT";
        JsonObject driver = new JsonObject();
        JsonArray keys = new JsonArray();
        switch (name) {
            case "fade" -> {
                driver.addProperty("property", "material.opacity");
                double from = options.has("from") ? numeric(options.get("from"), location + ".from", 0, 1) : 1;
                double to = options.has("to") ? numeric(options.get("to"), location + ".to", 0, 1) : 0;
                keys.add(key(delay, new JsonPrimitive(from)));
                keys.add(key(delay + duration, new JsonPrimitive(to)));
            }
            case "grow" -> {
                driver.addProperty("property", "transform.scale");
                JsonElement from = options.has("from") ? scaleValue(options.get("from"), location + ".from") : vector(0, 0, 0);
                JsonElement to = options.has("to") ? scaleValue(options.get("to"), location + ".to") : vector(1, 1, 1);
                keys.add(key(delay, from));
                keys.add(key(delay + duration, to));
            }
            case "pulse" -> {
                driver.addProperty("property", "transform.scale");
                JsonElement min = options.has("min") ? scaleValue(options.get("min"), location + ".min") : vector(0.9, 0.9, 0.9);
                JsonElement max = options.has("max") ? scaleValue(options.get("max"), location + ".max") : vector(1, 1, 1);
                double cycleValue = options.has("cycles") ? numeric(options.get("cycles"), location + ".cycles", 1, 16) : 1;
                require(Math.rint(cycleValue) == cycleValue, "CORE_QUICK_ANIMATION", location + ".cycles", "Pulse cycles must be an integer from 1 to 16");
                int cycles = (int) cycleValue;
                for (int i = 0; i <= cycles * 2; i++)
                    keys.add(key(delay + duration * i / (cycles * 2.0), i % 2 == 0 ? max : min));
            }
            case "spin" -> {
                driver.addProperty("property", "transform.rotation");
                double from = options.has("from_degrees") ? numeric(options.get("from_degrees"), location + ".from_degrees", -360000, 360000) : 0;
                double to = options.has("degrees") ? numeric(options.get("degrees"), location + ".degrees", -360000, 360000) : 360;
                String axis = options.has("axis") ? string(options.get("axis"), location + ".axis") : "z";
                require(axis.equals("x") || axis.equals("y") || axis.equals("z"), "CORE_QUICK_ANIMATION", location + ".axis", "Spin axis must be x, y or z");
                double[] start = new double[3], end = new double[3];
                int axisIndex = axis.equals("x") ? 0 : axis.equals("y") ? 1 : 2;
                start[axisIndex] = Math.toRadians(from); end[axisIndex] = Math.toRadians(to);
                keys.add(key(delay, vector(start[0], start[1], start[2])));
                keys.add(key(delay + duration, vector(end[0], end[1], end[2])));
            }
            case "move" -> {
                require(options.has("to"), "CORE_QUICK_ANIMATION", location + ".to", "Move shorthand requires a destination vector");
                driver.addProperty("property", "transform.position");
                JsonElement from = options.has("from")
                        ? positionValue(options.get("from"), location + ".from") : vector(0, 0, 0);
                JsonElement to = positionValue(options.get("to"), location + ".to");
                keys.add(key(delay, from));
                keys.add(key(delay + duration, to));
            }
            case "tint" -> {
                require(options.has("from")&&options.has("to"), "CORE_QUICK_ANIMATION", location,
                        "Tint shorthand requires RGB from and to vectors");
                driver.addProperty("property", "material.color");
                keys.add(key(delay, colorValue(options.get("from"), location + ".from")));
                keys.add(key(delay + duration, colorValue(options.get("to"), location + ".to")));
            }
            case "glow" -> {
                require(options.has("to"), "CORE_QUICK_ANIMATION", location + ".to", "Glow shorthand requires a destination emission value");
                driver.addProperty("property", "material.emission");
                double from = options.has("from") ? numeric(options.get("from"), location + ".from", 0, 10_000) : 0;
                double to = numeric(options.get("to"), location + ".to", 0, 10_000);
                keys.add(key(delay, new JsonPrimitive(from)));
                keys.add(key(delay + duration, new JsonPrimitive(to)));
            }
            default -> throw new IllegalArgumentException("Unknown quick animation shorthand");
        }
        driver.addProperty("clock", clock);
        driver.addProperty("interpolation", ease);
        driver.add("keys", keys);
        return driver;
    }

    private static JsonObject key(double time, JsonElement value) {
        JsonObject result = new JsonObject();
        result.addProperty("time", time);
        result.add("value", value.deepCopy());
        return result;
    }

    private static JsonElement scaleValue(JsonElement value, String location) {
        if (value.isJsonArray()) {
            JsonArray source = value.getAsJsonArray();
            require(source.size() == 3, "CORE_QUICK_ANIMATION", location, "Scale vectors require three coordinates");
            for (int i = 0; i < 3; i++) numeric(source.get(i), location + "[" + i + "]", 0, 1_000_000);
            return source.deepCopy();
        }
        double scalar = numeric(value, location, 0, 1_000_000);
        return vector(scalar, scalar, scalar);
    }

    private static JsonElement positionValue(JsonElement value, String location) {
        require(value.isJsonArray(), "CORE_QUICK_ANIMATION", location, "Position values require three coordinates");
        JsonArray source = value.getAsJsonArray();
        require(source.size() == 3, "CORE_QUICK_ANIMATION", location, "Position vectors require three coordinates");
        for (int i = 0; i < 3; i++) numeric(source.get(i), location + "[" + i + "]", -1_000_000, 1_000_000);
        return source.deepCopy();
    }

    private static JsonElement colorValue(JsonElement value, String location) {
        require(value.isJsonArray(), "CORE_QUICK_ANIMATION", location, "Tint values require three RGB coordinates");
        JsonArray source = value.getAsJsonArray();
        require(source.size() == 3, "CORE_QUICK_ANIMATION", location, "Tint vectors require three RGB coordinates");
        for (int i = 0; i < 3; i++) numeric(source.get(i), location + "[" + i + "]", 0, 1);
        return source.deepCopy();
    }

    private static JsonArray normalizeUvScroll(JsonElement value, String location) {
        require(value.isJsonArray(), "CORE_QUICK_MATERIAL", location, "uv_scroll must be [u, v] scroll speeds");
        JsonArray source = value.getAsJsonArray();
        require(source.size() == 2, "CORE_QUICK_MATERIAL", location, "uv_scroll requires [u, v] scroll speeds");
        for (int i = 0; i < source.size(); i++) numeric(source.get(i), location + "[" + i + "]", -1_000_000, 1_000_000);
        return source.deepCopy();
    }

    private static JsonArray normalizeKeys(JsonElement element, String location) {
        require(element.isJsonArray(), "CORE_QUICK_ANIMATION", location, "Animation keys must be an array");
        JsonArray source = element.getAsJsonArray();
        JsonArray result = new JsonArray();
        for (int i = 0; i < source.size(); i++) {
            JsonElement key = source.get(i);
            if (key.isJsonArray()) {
                JsonArray pair = key.getAsJsonArray();
                require(pair.size() == 2, "CORE_QUICK_ANIMATION", location + "[" + i + "]",
                        "Compact keyframes must be [time, value] pairs");
                JsonObject expanded = new JsonObject();
                expanded.add("time", pair.get(0).deepCopy());
                expanded.add("value", pair.get(1).deepCopy());
                result.add(expanded);
            } else {
                result.add(key.deepCopy());
            }
        }
        return result;
    }

    private static JsonObject defaultMaterial() {
        JsonObject material = new JsonObject();
        JsonArray color = new JsonArray();
        color.add(1); color.add(1); color.add(1); color.add(1);
        material.add("color", color);
        material.addProperty("blend", "ADDITIVE");
        material.addProperty("lighting", "FULLBRIGHT");
        return material;
    }

    private static String firstPath(JsonArray paths) { return obj(paths.get(0)).get("id").getAsString(); }
    private static JsonArray toArray(JsonObject values) {
        JsonArray result = new JsonArray();
        for (JsonElement value : values.asMap().values()) result.add(value.deepCopy());
        return result;
    }
    private static JsonArray vector(double x, double y, double z) {
        JsonArray result = new JsonArray(); result.add(x); result.add(y); result.add(z); return result;
    }
    private static boolean identifier(String value) { return value != null && value.matches("[A-Za-z_][A-Za-z0-9_.-]{0,63}"); }
    private static void copyIfPresent(JsonObject from, JsonObject to, String field) {
        if (from.has(field)) copy(from.get(field), to, field);
    }
    private static void copy(JsonElement value, JsonObject to, String field) { to.add(field, value.deepCopy()); }
}
