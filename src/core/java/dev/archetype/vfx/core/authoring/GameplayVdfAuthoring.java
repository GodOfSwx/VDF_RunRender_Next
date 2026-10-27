package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonObject;
import java.util.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Parses native gameplay declarations and lowers generated runtime controls out of the executable root. */
final class GameplayVdfAuthoring {
    private GameplayVdfAuthoring() {}
    static boolean identifier(String value){return value!=null&&value.matches("[A-Za-z_][A-Za-z0-9_.-]{0,63}");}

    static JsonObject lower(JsonObject authored) {
        if(authored.has("quick")) {
            require(!authored.has("gameplay"),"CORE_GAMEPLAY_CONFLICT","gameplay","Use either quick track/flow declarations or expanded gameplay declarations");
            return QuickVdfAuthoring.lower(authored);
        }
        if(!authored.has("gameplay"))return authored;

        var inputs=new ArrayList<GameplayInputSpec>();
        var flows=new ArrayList<GameplayFlowSpec>();
        JsonObject output=authored.deepCopy();
        JsonObject gameplay=parse(output.get("gameplay"),inputs,flows);
        validate(inputs,flows);
        if(!flows.isEmpty()) {
            require(!(output.has("parameters")&&output.has("default_parameters")),"CORE_PARAMETER_CONFLICT","parameters",
                    "Cannot declare both 'parameters' and 'default_parameters'");
            String parameterKey=output.has("default_parameters")?"default_parameters":"parameters";
            JsonObject parameters=output.has(parameterKey)?obj(output.get(parameterKey)):new JsonObject();
            for(var flow:flows)GameplayFlowControls.addControls(flow,parameters);
            output.add(parameterKey,parameters);
        }
        output.remove("gameplay");
        return output;
    }

    static void collect(JsonObject authored,List<GameplayInputSpec> inputs,List<GameplayFlowSpec> flows) {
        if(authored.has("quick")) {
            require(!authored.has("gameplay"),"CORE_GAMEPLAY_CONFLICT","gameplay","Use either quick track/flow declarations or expanded gameplay declarations");
            QuickVdfAuthoring.lower(authored,inputs,flows);
        } else if(authored.has("gameplay")) {
            parse(authored.get("gameplay"),inputs,flows);
            validate(inputs,flows);
        }
    }

    private static JsonObject parse(com.google.gson.JsonElement element,List<GameplayInputSpec> inputs,List<GameplayFlowSpec> flows) {
        JsonObject gameplay=object(element,"gameplay","inputs","flows");
        require(gameplay.has("inputs")||gameplay.has("flows"),"CORE_GAMEPLAY_INPUT","gameplay","Declare inputs, flows, or both");
        if(gameplay.has("inputs")) {
            JsonObject declarations=obj(gameplay.get("inputs"));
            require(!declarations.entrySet().isEmpty(),"CORE_GAMEPLAY_INPUT","gameplay.inputs","At least one input is required");
            for(var entry:declarations.entrySet()) {
                require(identifier(entry.getKey()),"CORE_GAMEPLAY_INPUT","gameplay.inputs","Component names must be simple identifiers");
                inputs.add(GameplayInputSpec.parse(entry.getKey(),obj(entry.getValue())));
            }
        }
        if(gameplay.has("flows")) {
            JsonObject declarations=obj(gameplay.get("flows"));
            for(var entry:declarations.entrySet()) {
                require(identifier(entry.getKey()),"CORE_GAMEPLAY_FLOW","gameplay.flows","Emitter names must be simple identifiers");
                flows.add(GameplayFlowSpec.parse(entry.getKey(),obj(entry.getValue())));
            }
        }
        require(!inputs.isEmpty()||!flows.isEmpty(),"CORE_GAMEPLAY_INPUT","gameplay","At least one input or flow declaration is required");
        return gameplay;
    }

    private static void validate(List<GameplayInputSpec> inputs,List<GameplayFlowSpec> flows) {
        var groups=new LinkedHashMap<String,List<GameplayInputSpec>>();
        for(var input:inputs)if(input.kind()==GameplayInputSpec.Kind.GRAPH)
            groups.computeIfAbsent(input.graph(),ignored->new ArrayList<>()).add(input);
        for(var entry:groups.entrySet()) {
            var graph=entry.getValue();String root=graph.getFirst().root();
            var edges=new ArrayList<SplineGraphTopology.Edge>();
            for(var input:graph) {
                require(root.equals(input.root()),"CORE_GAMEPLAY_INPUT",entry.getKey(),"All graph branches require the same root");
                edges.add(new SplineGraphTopology.Edge(input.edge(),input.source(),input.target()));
            }
            try { new SplineGraphTopology(root,edges); }
            catch(IllegalArgumentException invalid) { throw new CoreException("CORE_GAMEPLAY_INPUT",entry.getKey(),invalid.getMessage()); }
        }
        for(var flow:flows) {
            var graph=groups.get(flow.graph());
            require(graph!=null&&!graph.isEmpty(),"CORE_GAMEPLAY_FLOW",flow.emitter(),"Flow must reference a declared graph");
            var edges=new HashSet<String>();for(var input:graph)edges.add(input.edge());
            require(flow.weights().isEmpty()||edges.equals(flow.weights().keySet()),"CORE_GAMEPLAY_FLOW",flow.emitter(),
                    "Weight keys must match all edges in the declared graph");
        }
    }
}
