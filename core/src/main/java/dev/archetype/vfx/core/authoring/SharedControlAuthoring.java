package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Named scalar/vector expressions lowered at load time; no mutable shared runtime clock/state. */
final class SharedControlAuthoring {
    static final int MAX_CONTROLS=64,MAX_CONTROL_NODES=4096,MAX_EXPANDED_NODES=262144;
    private final JsonObject declarations;
    private final Map<String,JsonElement> resolved=new LinkedHashMap<>();
    private final Set<String> resolving=new LinkedHashSet<>();
    private final ParameterLayout layout;
    private int expandedNodes;
    private SharedControlAuthoring(JsonObject declarations,ParameterLayout layout){this.declarations=declarations;this.layout=layout;}

    static JsonObject lower(JsonObject authored,ParameterLayout layout){
        if(!authored.has("controls"))return authored;
        require(authored.get("controls").isJsonObject(),"CORE_CONTROL_SYNTAX","controls","Controls must be an object of named expressions");
        JsonObject declarations=authored.getAsJsonObject("controls");
        require(declarations.size()<=MAX_CONTROLS,"CORE_CONTROL_LIMIT","controls","At most 64 controls are allowed");
        var lowering=new SharedControlAuthoring(declarations,layout);
        for(String name:declarations.keySet()){
            require(name.matches("[A-Za-z_][A-Za-z0-9_.-]{0,63}"),"CORE_CONTROL_SYNTAX","controls","Control names must be identifiers of at most 64 characters");
            lowering.resolve(name);
        }
        JsonObject output=new JsonObject();
        for(var field:authored.entrySet())if(!field.getKey().equals("controls"))
            output.add(field.getKey(),lowering.replace(field.getValue(),"$."+field.getKey(),0,null));
        return output;
    }
    private JsonElement resolve(String name){
        JsonElement previous=resolved.get(name);if(previous!=null)return previous;
        require(declarations.has(name),"CORE_CONTROL_REFERENCE","controls."+name,"Undeclared control: "+name);
        require(resolving.add(name),"CORE_CONTROL_CYCLE","controls."+name,"Cyclic control reference: "+name);
        // Check before recursively following references, including aliases with no JSON nesting.
        require(resolving.size()<=ExpressionCompiler.MAX_DEPTH,"CORE_CONTROL_LIMIT","controls."+name,"Control reference chain exceeds 32");
        JsonElement expanded=replace(declarations.get(name),"controls."+name,0,new int[1]);
        require(!expanded.isJsonNull(),"CORE_CONTROL_SYNTAX","controls."+name,"Control expression cannot be null");
        try{ExpressionCompiler.compileScaleProperty(expanded,layout,true);}
        catch(CoreException failure){throw new CoreException("CORE_CONTROL_EXPRESSION","controls."+name,failure.getMessage());}
        resolving.remove(name);resolved.put(name,expanded);return expanded;
    }
    private JsonElement replace(JsonElement node,String path,int depth,int[] localBudget){
        require(depth<=64,"CORE_CONTROL_LIMIT",path,"Expanded document nesting exceeds 64");
        if(localBudget!=null)require(++localBudget[0]<=MAX_CONTROL_NODES,"CORE_CONTROL_LIMIT",path,"Control expansion exceeds 4096 nodes");
        if(node.isJsonObject()){
            var source=node.getAsJsonObject();
            if(source.has("control")){
                require(source.size()==1 && source.get("control").isJsonPrimitive() && source.getAsJsonPrimitive("control").isString(),
                    "CORE_CONTROL_SYNTAX",path,"Control reference must contain only a string 'control' field");
                String name=source.get("control").getAsString();
                return copyExpression(resolve(name),path,depth,localBudget);
            }
            var copy=new JsonObject();
            for(var field:source.entrySet())copy.add(field.getKey(),replace(field.getValue(),path+"."+field.getKey(),depth+1,localBudget));
            return copy;
        }
        if(node.isJsonArray()){
            var copy=new JsonArray();int i=0;
            for(var child:node.getAsJsonArray())copy.add(replace(child,path+"["+(i++)+"]",depth+1,localBudget));
            return copy;
        }
        return node.deepCopy();
    }
    /** Count before allocating each expanded node, so repeated/DAG references cannot explode memory. */
    private JsonElement copyExpression(JsonElement node,String path,int depth,int[] localBudget){
        require(depth<=64,"CORE_CONTROL_LIMIT",path,"Expanded document nesting exceeds 64");
        require(++expandedNodes<=MAX_EXPANDED_NODES,"CORE_CONTROL_LIMIT",path,"Total control expansion exceeds 262144 nodes");
        if(localBudget!=null)require(++localBudget[0]<=MAX_CONTROL_NODES,"CORE_CONTROL_LIMIT",path,"Control expansion exceeds 4096 nodes");
        if(node.isJsonObject()){
            var copy=new JsonObject();
            for(var field:node.getAsJsonObject().entrySet())copy.add(field.getKey(),copyExpression(field.getValue(),path+"."+field.getKey(),depth+1,localBudget));
            return copy;
        }
        if(node.isJsonArray()){
            var copy=new JsonArray();for(var child:node.getAsJsonArray())copy.add(copyExpression(child,path,depth+1,localBudget));return copy;
        }
        return node.deepCopy();
    }
}
