package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model.Definition;
import dev.vdfrunrender.api.*;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** RunRender resource composition only. The result is ordinary Core Quick VDF, never a second simulator. */
public final class FlightDocuments {
    static final FileToIdConverter EFFECT_FILES=new FileToIdConverter("vdf",".vdf.json");
    private FlightDocuments(){}
    @FunctionalInterface public interface Resources {String read(ResourceLocation file);}
    public static String bundled(ResourceLocation file){
        try(var stream=FlightDocuments.class.getResourceAsStream("/assets/"+file.getNamespace()+"/"+file.getPath())){
            if(stream==null)throw new IllegalArgumentException("Missing flight resource: "+file);return new String(stream.readAllBytes(),StandardCharsets.UTF_8);
        }catch(java.io.IOException error){throw new IllegalArgumentException("Cannot read flight resource: "+file,error);}
    }
    public static String resolve(String json){return resolve(json,FlightDocuments::bundled);}
    public static Definition load(String json){return VdfLoader.load(resolve(json));}
    public static String resolve(String json,Resources resources){
        var input=JsonParser.parseString(json).getAsJsonObject();if(!input.has("runrender"))return json;
        VisualTemplates.reference(input);
        var call=input.getAsJsonObject("runrender");exact(call,Set.of("template","motion","impact","tail_seconds","overrides","add_layers"));
        var doc=VisualTemplates.base(call,resources);
        doc.addProperty("id",input.get("id").getAsString());
        if(call.has("impact"))impact(doc,resources.read(effectFile(ResourceLocation.parse(call.get("impact").getAsString()))));
        VisualTemplates.apply(doc,call);
        if(!call.has("motion")){
            if(call.has("tail_seconds"))throw new IllegalArgumentException("tail_seconds requires motion");
            return doc.toString();
        }
        var motion=call.getAsJsonObject("motion");exact(motion,Set.of("kind","range","speed","height","radius","turns","amplitude","bends"));
        String kind=motion.get("kind").getAsString();double range=number(motion,"range",8,0,4096),speed=number(motion,"speed",8,.1,256);
        FlightMotion shape=switch(kind){
            case "LINEAR"->FlightMotion.straight();case "ARC"->FlightMotion.arc(number(motion,"height",3,0,64));
            case "HELIX"->FlightMotion.helix(number(motion,"radius",.75,0,64),integer(motion,"turns",3));
            case "SPIRAL"->FlightMotion.spiral(number(motion,"radius",.75,0,64),integer(motion,"turns",3));
            case "ZIGZAG"->FlightMotion.zigzag(number(motion,"amplitude",.8,0,64),integer(motion,"bends",7));
            case "ZIGZAG_SMOOTH"->FlightMotion.smoothZigzag(number(motion,"amplitude",.8,0,64),integer(motion,"bends",7));
            default->throw new IllegalArgumentException("Unknown flight motion: "+kind);
        };
        var plan=MotionPaths.authored(range,shape);var params=new JsonObject();params.add("speed",parameter(speed,.1,256));
        var metadata=doc.getAsJsonObject("metadata");metadata.remove("procedural_profile");
        JsonObject path=plan.path();JsonElement life;
        if(shape instanceof FlightMotion.Straight||shape instanceof FlightMotion.Arc){
            params.add("range",parameter(range,0,4096));metadata.addProperty("procedural_profile",shape instanceof FlightMotion.Arc?ArcProjectileFlight.PROFILE:ProjectileFlight.PROFILE);
            if(shape instanceof FlightMotion.Arc arc){
                params.add("height",parameter(arc.height(),0,64));params.add("travel_distance",parameter(plan.length(),0,4352));
                var segment=path.getAsJsonArray("segments").get(0).getAsJsonObject();segment.add("p1",array(0,reference("height",4.0/3),reference("range",1.0/3)));segment.add("p2",array(0,reference("height",4.0/3),reference("range",2.0/3)));segment.add("p3",array(0,0,reference("range",1)));
                life=ratio("travel_distance");
            }else{path.add("end",array(0,0,reference("range",1)));life=ratio("range");}
        }else{params.add("travel_distance",parameter(plan.length(),0,32768));life=ratio("travel_distance");}
        if(doc.has("parameters"))for(var entry:doc.getAsJsonObject("parameters").entrySet())if(!Set.of("range","speed","height","travel_distance").contains(entry.getKey()))params.add(entry.getKey(),entry.getValue().deepCopy());
        doc.add("parameters",params);setFlight(doc,path,life);
        double tail=number(call,"tail_seconds",.12,.01,2);
        var flightGeometry=flightGeometries(doc);
        for(var geometry:doc.getAsJsonObject("quick").getAsJsonObject("geometries").entrySet())if(flightGeometry.contains(geometry.getKey())&&"RIBBON".equals(geometry.getValue().getAsJsonObject().get("kind").getAsString())){var g=geometry.getValue().getAsJsonObject();g.addProperty("lifetime",tail);g.addProperty("smooth",!kind.equals("ZIGZAG"));}
        return doc.toString();
    }
    public static ResourceLocation effectFile(ResourceLocation effect){return EFFECT_FILES.idToFile(effect);}
    public static void setFlight(JsonObject doc,JsonObject path,JsonElement life){
        var quick=doc.getAsJsonObject("quick");var copy=path.deepCopy();copy.remove("id");quick.getAsJsonObject("paths").add("flight",copy);
        for(var phase:quick.getAsJsonArray("phases"))if("flight".equals(phase.getAsJsonObject().get("id").getAsString())){
            var p=phase.getAsJsonObject();if(p.has("defaults"))p.getAsJsonObject("defaults").add("life",life.deepCopy());
            for(var layer:p.getAsJsonArray("layers")){var l=layer.getAsJsonObject();l.add("life",life.deepCopy());if(l.has("emit"))l.getAsJsonObject("emit").remove("life");}
        }
    }
    public static Set<String> flightGeometries(JsonObject doc){var ids=new HashSet<String>();for(var value:doc.getAsJsonObject("quick").getAsJsonArray("phases")){var phase=value.getAsJsonObject();if("flight".equals(phase.get("id").getAsString()))for(var l:phase.getAsJsonArray("layers")){var layer=l.getAsJsonObject();if(layer.has("geometry"))ids.add(layer.get("geometry").getAsString());}}return ids;}
    /** Convert an expanded impact resource into Quick layers, preserving IDs and motion/driver semantics. */
    private static void impact(JsonObject doc,String source){
        var effect=JsonParser.parseString(source).getAsJsonObject();if(effect.has("quick")||effect.has("runrender"))throw new IllegalArgumentException("Impact reference must be an expanded Core VDF");
        if(VdfLoader.load(source).phases().size()!=1)throw new IllegalArgumentException("Impact reference must have one phase");var quick=doc.getAsJsonObject("quick");JsonObject phase=null;
        for(var p:quick.getAsJsonArray("phases"))if("impact".equals(p.getAsJsonObject().get("id").getAsString()))phase=p.getAsJsonObject();
        if(phase==null)throw new IllegalArgumentException("Template needs impact phase");
        for(var l:phase.getAsJsonArray("layers")){
            var layer=l.getAsJsonObject();quick.getAsJsonObject("geometries").remove(layer.get("geometry").getAsString());quick.getAsJsonObject("materials").remove(layer.get("material").getAsString());
        }
        for(String collection:new String[]{"paths","geometries","materials"})for(var value:effect.getAsJsonArray(collection)){
            var item=value.getAsJsonObject().deepCopy();String id="impact_"+item.remove("id").getAsString();if(collection.equals("paths"))item.addProperty("space","WORLD");
            if(quick.getAsJsonObject(collection).has(id))throw new IllegalArgumentException("Impact resource conflicts with template: "+id);quick.getAsJsonObject(collection).add(id,item);
        }
        var layers=new JsonArray();for(var value:effect.getAsJsonArray("components")){
            var c=value.getAsJsonObject().deepCopy();for(String field:new String[]{"id","geometry","material","path"})c.addProperty(field,"impact_"+c.get(field).getAsString());layers.add(layer(c));
        }
        phase.add("layers",layers);phase.add("completion",JsonParser.parseString("{\"kind\":\"ALL_COMPONENTS\"}"));
    }
    public static JsonObject layer(JsonObject component){
        var layer=component.deepCopy();var emission=layer.remove("emission").getAsJsonObject();var emit=new JsonObject();
        for(var field:Map.of("burst_count","count","rate_per_second","rate","motion","motion","particle_simulation","particles").entrySet())if(emission.has(field.getKey()))emit.add(field.getValue(),emission.get(field.getKey()).deepCopy());
        layer.add("life",emission.get("element_lifetime_seconds").deepCopy());layer.add("emit",emit);
        if(layer.has("activation_seconds"))layer.add("activation",layer.remove("activation_seconds"));
        var animate=new JsonObject();for(var value:layer.remove("drivers").getAsJsonArray()){
            var driver=value.getAsJsonObject();var options=new JsonObject();options.add("keys",driver.has("keys")?driver.get("keys").deepCopy():driver.get(driver.has("vec3_keys")?"vec3_keys":"scalar_keys").deepCopy());
            if(driver.has("clock"))options.add("clock",driver.get("clock").deepCopy());if(driver.has("interpolation"))options.add("ease",driver.get("interpolation").deepCopy());animate.add(driver.get("property").getAsString(),options);
        }
        if(!animate.isEmpty())layer.add("animate",animate);return layer;
    }
    public static JsonObject parameter(double value,double min,double max){var p=new JsonObject();p.addProperty("default",value);p.addProperty("min",min);p.addProperty("max",max);p.addProperty("mutability","STRUCTURAL");return p;}
    private static JsonElement ratio(String name){var r=new JsonObject();r.addProperty("parameter",name);r.addProperty("divisor","speed");return r;}
    private static JsonElement reference(String name,double scale){var r=new JsonObject();r.addProperty("parameter",name);if(scale==1)return r;var o=new JsonObject();o.add("mul",array(r,scale));return o;}
    private static JsonArray array(Object... values){var a=new JsonArray();for(Object v:values)if(v instanceof JsonElement e)a.add(e);else a.add((Number)v);return a;}
    private static double number(JsonObject object,String name,double fallback,double min,double max){double v=object.has(name)?object.get(name).getAsDouble():fallback;if(!Double.isFinite(v)||v<min||v>max)throw new IllegalArgumentException(name+" must be within "+min+".."+max);return v;}
    private static int integer(JsonObject object,String name,int fallback){double v=object.has(name)?object.get(name).getAsDouble():fallback;if(!Double.isFinite(v)||v!=Math.rint(v)||v<Integer.MIN_VALUE||v>Integer.MAX_VALUE)throw new IllegalArgumentException("Integer required: "+name);return (int)v;}
    private static void exact(JsonObject object,Set<String> allowed){for(String key:object.keySet())if(!allowed.contains(key))throw new IllegalArgumentException("Unknown flight authoring field: "+key);}
}
