package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Opt-in authoring budgets. Caps detail/counts without changing shape, color or timing. */
final class QuickVdfQualityAuthoring {
    private QuickVdfQualityAuthoring(){}
    static void apply(JsonObject quick,JsonObject lowered){
        if(!quick.has("quality"))return;
        int level=switch(token(quick,"quality","LOW","MEDIUM","HIGH")){case "LOW"->0;case "MEDIUM"->1;default->2;};
        capResolvedDetail(quick,lowered);
        for(var item:lowered.getAsJsonArray("components")){
            var e=item.getAsJsonObject().getAsJsonObject("emission");
            if(e.has("rate_per_second")){
                JsonArray operands=new JsonArray();operands.add(e.get("rate_per_second").deepCopy());operands.add(new int[]{12,128,256}[level]);
                JsonObject min=new JsonObject();min.add("min",operands);e.add("rate_per_second",min);
            }
        }
    }
    /** Also run after STRUCTURAL parameters resolve, so parameterized detail cannot bypass the tier. */
    static void capResolvedDetail(JsonObject quick,JsonObject lowered){
        if(!quick.has("quality"))return;
        int level=switch(token(quick,"quality","LOW","MEDIUM","HIGH")){case "LOW"->0;case "MEDIUM"->1;default->2;};
        for(var item:lowered.getAsJsonArray("geometries")){
            var g=item.getAsJsonObject();String kind=text(g,"kind");
            switch(kind){
                case "SPHERE","CONE"->cap(g,"facets",new int[]{16,32,64}[level]);
                case "ARC_BLADE"->{cap(g,"arc_segments",new int[]{32,64,128}[level]);cap(g,"width_segments",new int[]{2,4,8}[level]);}
                case "RING_SHELL"->{cap(g,"ring_segments",new int[]{32,64,128}[level]);cap(g,"profile_segments",new int[]{4,8,16}[level]);}
                case "SPLINE_MESH"->{cap(g,"subdivisions",new int[]{12,24,32}[level]);cap(g,"section_sides",new int[]{8,12,16}[level]);}
                default->{}
            }
        }
        for(var item:lowered.getAsJsonArray("components")){
            var e=item.getAsJsonObject().getAsJsonObject("emission");cap(e,"burst_count",new int[]{32,128,256}[level]);
            if(e.has("particle_simulation"))cap(e.getAsJsonObject("particle_simulation"),"capacity",new int[]{128,512,2048}[level]);
        }
    }
    private static void cap(JsonObject object,String field,int limit){
        if(object.has(field)&&object.get(field).isJsonPrimitive()&&object.getAsJsonPrimitive(field).isNumber()){
            double value=object.get(field).getAsDouble();
            // Leave invalid fractional/nonfinite values for the strict parser instead of truncating them.
            if(Double.isFinite(value)&&value==Math.rint(value))object.addProperty(field,Math.min(value,limit));
        }
    }
}
