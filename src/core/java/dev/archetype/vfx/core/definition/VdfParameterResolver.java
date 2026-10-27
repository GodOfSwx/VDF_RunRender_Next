package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Classifies runtime expressions and resolves parameter-dependent authoring fields. */
final class VdfParameterResolver {
    private VdfParameterResolver() {}
    private static final double[] ZERO_TIME=new double[3];
    static boolean isRuntimeExpressionPath(String path,Set<String> geometryExpressionRoots) {
        if (path == null) return false;
        if (path.contains(".paths[") || path.startsWith("$.paths[")) return true;
        if (path.contains(".components[") || path.startsWith("$.components[")) {
            if (path.contains(".scale") || path.contains(".offset") || path.contains(".rotation")
                    || path.contains(".rate_per_second") || path.contains(".element_lifetime_seconds")
                    || path.contains(".emission.motion.dimensions") || path.contains(".emission.motion.drag")
                    || path.contains(".emission.motion.velocity[") || path.contains(".emission.motion.acceleration[")) {
                return true;
            }
        }
        if (path.contains(".materials[") || path.startsWith("$.materials[")) {
            if (path.contains(".opacity") || path.contains(".color") || path.contains(".dissolve.amount")
                    || path.contains(".emission.intensity") || path.contains(".roughness")
                    || path.contains(".normal_strength") || path.contains(".alpha_cutoff")
                    || path.contains(".surface.emission") || path.contains(".surface.uv.scale[")
                    || path.contains(".surface.uv.offset[") || expressionField(path,".surface.uv.rotation")
                    || expressionField(path,".surface.flow.strength") || expressionField(path,".surface.flow.phase")) {
                return true;
            }
        }
        if (path.startsWith("$.geometries[")) {
            int start=path.indexOf("].")+2;
            int end=start;
            while(end<path.length() && path.charAt(end)!='.' && path.charAt(end)!='[')end++;
            return geometryExpressionRoots.contains(path.substring(0,end));
        }
        if (path.contains(".composition.transitions[") || path.startsWith("$.composition.transitions[")
                || path.contains(".transitions[") || path.startsWith("$.transitions[")) {
            if (path.endsWith(".seconds")) {
                return true;
            }
        }
        return false;
    }

    /** Only fields compiled to programs by VdfGeometryDecoder retain runtime slots.
     * Roots include all expression descendants but exclude similarly named raw/nested fields. */
    private static Set<String> geometryExpressionRoots(JsonObject authored) {
        Set<String> roots=new HashSet<>();
        JsonElement values=authored.get("geometries");
        if(values==null || !values.isJsonArray())return roots; // Let the decoder report malformed input.
        int index=0;
        for(JsonElement value:values.getAsJsonArray()) {
            if(value.isJsonObject()) {
                JsonElement kind=value.getAsJsonObject().get("kind");
                if(kind!=null && kind.isJsonPrimitive() && kind.getAsJsonPrimitive().isString()) {
                    String[] fields=switch(kind.getAsString()) {
                        case "BILLBOARD" -> new String[]{"width","height"};
                        case "ANNULUS" -> new String[]{"inner_radius","outer_radius"};
                        case "ARC_BLADE","RING_SHELL" -> new String[]{"centerline_radius","width"};
                        case "DIRECTIONAL_HULL" -> new String[]{"length","radial_scale"};
                        case "SPLINE_MESH" -> new String[]{"control_points","width","depth","twist_degrees",
                                "wave_amplitude","wave_frequency","wave_phase"};
                        case "SPHERE" -> new String[]{"radius"};
                        case "CUBE" -> new String[]{"size"};
                        case "PYRAMID" -> new String[]{"base_size","height"};
                        case "CONE" -> new String[]{"radius","height"};
                        default -> new String[0];
                    };
                    for(String field:fields)roots.add("$.geometries["+index+"]."+field);
                }
            }
            index++;
        }
        return roots;
    }

    static boolean expressionField(String path,String field) {
        int start=path.indexOf(field);
        if(start<0)return false;
        int end=start+field.length();
        return end==path.length() || path.charAt(end)=='.' || path.charAt(end)=='[';
    }

    static boolean hasTimeReference(JsonElement element) {
        if (element == null || element.isJsonNull()) return false;
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("time") || obj.has("clock")) return true;
            for (var entry : obj.entrySet()) {
                if (hasTimeReference(entry.getValue())) return true;
            }
        } else if (element.isJsonArray()) {
            for (JsonElement e : element.getAsJsonArray()) {
                if (hasTimeReference(e)) return true;
            }
        }
        return false;
    }

    static boolean isTimeDisallowedPath(String path) {
        if (path == null) return false;
        return path.contains(".rate_per_second")
                || path.contains(".element_lifetime_seconds")
                || path.endsWith(".seconds")
                || path.contains(".transitions[")
                || path.contains(".geometries[") || path.startsWith("$.geometries[")
                || path.contains(".emission.motion.dimensions") || path.contains(".emission.motion.drag");
    }

    static JsonObject resolveParameters(JsonObject authored,Map<String,Double> supplied,Set<String> dynamicParameters,Map<String, Model.ParameterSpec> specs) {
        Objects.requireNonNull(supplied,"parameters");
        require(!(authored.has("parameters") && authored.has("default_parameters")),
                "CORE_PARAMETER_CONFLICT", "parameters", "Cannot declare both 'parameters' and 'default_parameters'");
        var values=new LinkedHashMap<>(supplied);
        JsonObject copy=authored.deepCopy(); copy.remove("parameters"); copy.remove("default_parameters");
        return substitute(copy,values,dynamicParameters,"$",specs,geometryExpressionRoots(copy)).getAsJsonObject();
    }

    private static JsonElement substitute(JsonElement node,Map<String,Double> values,Set<String> dynamicParameters,String path,Map<String, Model.ParameterSpec> specs,Set<String> geometryExpressionRoots) {
        if(node.isJsonObject()) {
            var o=node.getAsJsonObject();
            if(o.has("parameter")) {
                exact(o,path,"parameter","factor","divisor","offset","min","max","clamp"); String name=text(o,"parameter");
                require(values.containsKey(name),"CORE_PARAMETER",path,"Undeclared parameter: "+name);
                Model.ParameterSpec spec = specs != null ? specs.get(name) : null;
                boolean isStructural = spec != null && spec.mutability() == ParameterMutability.STRUCTURAL;
                boolean evaluateAtLoad = !isRuntimeExpressionPath(path,geometryExpressionRoots) || isStructural;
                if ((isTimeDisallowedPath(path) || isStructural) && hasTimeReference(o)) {
                    throw new CoreException("CORE_EXPR_TIME_NOT_ALLOWED", "time",
                            "Time variables (EFFECT_TIME, PHASE_TIME, ELEMENT_AGE) are not allowed in this expression context");
                }
                double divisor=1;
                if(o.has("divisor")) {
                    JsonElement divElem = o.get("divisor");
                    if (divElem.isJsonPrimitive() && divElem.getAsJsonPrimitive().isString()) {
                        String denominator = divElem.getAsString();
                        if(dynamicParameters!=null) dynamicParameters.add(denominator);
                        require(values.containsKey(denominator),"CORE_PARAMETER",path,"Undeclared divisor: "+denominator);
                        divisor=values.get(denominator);
                        require(divisor>0,"CORE_PARAMETER",path,"Divisor must be positive");
                    } else if (divElem.isJsonPrimitive() && divElem.getAsJsonPrimitive().isNumber()) {
                        divisor = divElem.getAsDouble();
                        require(divisor > 0, "CORE_PARAMETER", path, "Divisor must be positive");
                    } else if (evaluateAtLoad) {
                        ParameterLayout layout = ParameterLayout.of(specs, null, values);
                        ScalarProgram divisorProgram = ExpressionCompiler.compileScalar(divElem, layout, false);
                        double[] expressionStack = new double[Math.max(1, divisorProgram.maxStack())];
                        divisor = ExpressionEvaluator.evaluate(divisorProgram, layout.defaultValues(), ZERO_TIME, expressionStack);
                        require(Double.isFinite(divisor) && divisor > 0, "CORE_PARAMETER", path,
                                "Divisor expression must evaluate to a positive finite number");
                        if (dynamicParameters != null) {
                            byte[] opcodes = divisorProgram.opcodes();
                            int[] operands = divisorProgram.operands();
                            for (int i = 0; i < opcodes.length; i++) {
                                if (opcodes[i] == ScalarProgram.OP_PARAM) {
                                    dynamicParameters.add(layout.slot(operands[i]).name());
                                }
                            }
                        }
                    }
                }
                if (evaluateAtLoad) {
                    if(dynamicParameters!=null) {
                        dynamicParameters.add(name);
                    }
                    double factor=o.has("factor")?number(o,"factor",-Double.MAX_VALUE,Double.MAX_VALUE):1;
                    double value=values.get(name)*factor/divisor;
                    if(o.has("offset")) {
                        value += number(o,"offset",-Double.MAX_VALUE,Double.MAX_VALUE);
                    }
                    if(o.has("min")) {
                        value = Math.max(value, number(o,"min",-Double.MAX_VALUE,Double.MAX_VALUE));
                    }
                    if(o.has("max")) {
                        value = Math.min(value, number(o,"max",-Double.MAX_VALUE,Double.MAX_VALUE));
                    }
                    if(o.has("clamp")) {
                        JsonArray cl = array(o,"clamp");
                        require(cl.size()==2,"CORE_PARAMETER",path,"Clamp must be [min, max]");
                        double cMin = numeric(cl.get(0),path+".clamp[0]",-Double.MAX_VALUE,Double.MAX_VALUE);
                        double cMax = numeric(cl.get(1),path+".clamp[1]",cMin,Double.MAX_VALUE);
                        value = Math.clamp(value, cMin, cMax);
                    }
                    require(Double.isFinite(value),"CORE_PARAMETER",path,"Parameter overflow");
                    return new JsonPrimitive(value);
                } else {
                    return node.deepCopy();
                }
            }
            var result=new JsonObject();
            for(var e:o.entrySet()) result.add(e.getKey(),substitute(e.getValue(),values,dynamicParameters,path+"."+e.getKey(),specs,geometryExpressionRoots));
            return result;
        }
        if(node.isJsonArray()) {
            var result=new JsonArray(); int i=0;
            for(var e:node.getAsJsonArray())result.add(substitute(e,values,dynamicParameters,path+"["+(i++)+"]",specs,geometryExpressionRoots));
            return result;
        }
        return node.deepCopy();
    }
}
