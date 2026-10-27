package dev.archetype.vfx.core.validation;

import dev.archetype.vfx.core.CoreException;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import com.google.gson.stream.*;
import java.io.*;
import java.math.BigDecimal;

/** Strict JSON reading and shared schema primitives, independent of authoring and playback. */
public final class JsonValidation {
    private JsonValidation() {}

    public static JsonElement parse(String source) {
        require(source!=null && source.length()<=4_000_000,"CORE_JSON_SIZE","$","JSON must be at most 4 million characters");
        try(var reader=new JsonReader(new StringReader(source))) {
            reader.setLenient(false); JsonElement value=read(reader,0);
            require(reader.peek()==JsonToken.END_DOCUMENT,"CORE_JSON_SYNTAX","$","Trailing content"); return value;
        } catch(IOException|NumberFormatException e) { throw new CoreException("CORE_JSON_SYNTAX","$",e.getMessage()); }
    }

    public static JsonElement read(JsonReader r,int depth) throws IOException {
        require(depth<=64,"CORE_JSON_DEPTH",r.getPath(),"JSON nesting limit exceeded");
        return switch(r.peek()) {
            case BEGIN_OBJECT -> { var o=new JsonObject(); r.beginObject(); while(r.hasNext()) { String name=r.nextName(); require(!o.has(name),"CORE_DUPLICATE",r.getPath(),"Duplicate JSON key"); o.add(name,read(r,depth+1)); } r.endObject(); yield o; }
            case BEGIN_ARRAY -> { var a=new JsonArray(); r.beginArray(); while(r.hasNext()) a.add(read(r,depth+1)); r.endArray(); yield a; }
            case STRING -> new JsonPrimitive(r.nextString());
            case NUMBER -> { var n=new BigDecimal(r.nextString()); require(Double.isFinite(n.doubleValue()),"CORE_NUMBER",r.getPath(),"Finite number required"); yield new JsonPrimitive(n); }
            case BOOLEAN -> new JsonPrimitive(r.nextBoolean());
            case NULL -> { r.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new CoreException("CORE_JSON_SYNTAX",r.getPath(),"Expected JSON value");
        };
    }

    public static JsonObject obj(JsonElement e) { require(e!=null&&e.isJsonObject(),"CORE_TYPE","$","Object required"); return e.getAsJsonObject(); }

    public static JsonObject object(JsonElement e,String path,String... fields) { var o=obj(e); exact(o,path,fields); return o; }

    public static void exact(JsonObject o,String path,String... fields) {
        var allowed=Set.of(fields); for(var name:o.keySet()) require(allowed.contains(name),"CORE_UNKNOWN_FIELD",path+"."+name,"Unknown field");
    }

    public static JsonArray array(JsonObject o,String key) { var v=o.get(key); require(v!=null&&v.isJsonArray(),"CORE_TYPE",key,"Array required"); return v.getAsJsonArray(); }

    public static String text(JsonObject o,String key) { return string(o.get(key),key); }

    public static String string(JsonElement e,String path) { require(e!=null&&e.isJsonPrimitive()&&e.getAsJsonPrimitive().isString()&&!e.getAsString().isEmpty(),"CORE_TYPE",path,"Nonempty string required"); return e.getAsString(); }

    public static String token(JsonObject o,String key,String... allowed) { String s=text(o,key); require(Set.of(allowed).contains(s),"CORE_TOKEN",key,"Expected one of "+String.join(", ",allowed)); return s; }

    public static double numeric(JsonElement v,String path,double min,double max) { require(v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isNumber(),"CORE_NUMBER",path,"Number required"); double d=v.getAsDouble(); require(Double.isFinite(d)&&d>=min&&d<=max,"CORE_RANGE",path,"Number out of range"); return d; }

    public static double number(JsonObject o,String key,double min,double max) { return numeric(o.get(key),key,min,max); }

    public static double nonnegative(JsonObject o,String key) { return number(o,key,0,Double.MAX_VALUE); }

    public static long integer(JsonObject o,String key,long min,long max) { double n=number(o,key,min,max); require(n==Math.rint(n),"CORE_INTEGER",key,"Integer required"); return (long)n; }

    public static boolean bool(JsonObject o,String key) { var v=o.get(key); require(v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isBoolean(),"CORE_TYPE",key,"Boolean required"); return v.getAsBoolean(); }

    public static Vec2 vec2(JsonElement e) { require(e!=null&&e.isJsonArray()&&e.getAsJsonArray().size()==2,"CORE_VEC2","vector","Two numbers required"); var a=e.getAsJsonArray(); return new Vec2(numeric(a.get(0),"x",-Double.MAX_VALUE,Double.MAX_VALUE),numeric(a.get(1),"y",-Double.MAX_VALUE,Double.MAX_VALUE)); }

    public static Vec3 vec(JsonElement e) { require(e!=null&&e.isJsonArray()&&e.getAsJsonArray().size()==3,"CORE_VEC3","vector","Three numbers required"); var a=e.getAsJsonArray(); return new Vec3(numeric(a.get(0),"x",-Double.MAX_VALUE,Double.MAX_VALUE),numeric(a.get(1),"y",-Double.MAX_VALUE,Double.MAX_VALUE),numeric(a.get(2),"z",-Double.MAX_VALUE,Double.MAX_VALUE)); }

    public static List<String> strings(JsonArray a,String path) { var result=new ArrayList<String>(); var seen=new HashSet<String>(); for(var e:a) { String s=string(e,path); require(seen.add(s),"CORE_DUPLICATE",path,s); result.add(s); } return List.copyOf(result); }

    public static <T> void put(Map<String,T> map,String id,T value) { require(!map.containsKey(id),"CORE_DUPLICATE",id,"Duplicate id"); map.put(id,value); }

    public static void ref(Map<String,?> map,String id,String path) { require(map.containsKey(id),"CORE_REFERENCE",path,"Unknown reference: "+id); }

    public static void require(boolean condition,String code,String path,String message) { if(!condition) throw new CoreException(code,path,message); }
}
