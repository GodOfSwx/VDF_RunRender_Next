package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Lowers waypoint authoring to exact cubic segments consumed by existing Core adapters. */
final class WaypointPathAuthoring {
    private WaypointPathAuthoring() {}

    /** Leaves the authored document intact, including its checkpoint fingerprint. */
    static JsonObject lower(JsonObject authored) {
        JsonArray paths=array(authored,"paths");
        JsonObject executable=null;
        for(int index=0;index<paths.size();index++) {
            JsonObject path=obj(paths.get(index));
            JsonElement kind=path.get("kind");
            if(kind==null||!kind.isJsonPrimitive()||!kind.getAsJsonPrimitive().isString())continue;
            if(!kind.getAsString().equals("POLYLINE")&&!kind.getAsString().equals("CATMULL_ROM"))continue;
            if(executable==null)executable=authored.deepCopy();
            executable.getAsJsonArray("paths").set(index,lowerPath(path,"$.paths["+index+"]"));
        }
        return executable==null?authored:executable;
    }

    private static JsonObject lowerPath(JsonObject path,String location) {
        boolean smooth=text(path,"kind").equals("CATMULL_ROM");
        if(smooth)exact(path,location,"id","kind","space","points","closed","frame_mode","tension","alpha","parameterization");
        else exact(path,location,"id","kind","space","points","closed","frame_mode","parameterization");
        text(path,"id");
        JsonArray points=array(path,"points");
        boolean closed=path.has("closed")&&bool(path,"closed");
        int count=points.size(),segments=closed?count:count-1;
        require(count>=(closed?3:2)&&segments<=256,"CORE_PATH_SIZE",location+".points",
                "Waypoint paths require 2 to 257 points when open, or 3 to 256 when closed");
        for(int index=0;index<count;index++) {
            JsonElement point=points.get(index);
            String pointLocation=location+".points["+index+"]";
            require(point.isJsonArray()&&point.getAsJsonArray().size()==3,"CORE_VEC3",pointLocation,
                    "Waypoint must contain three scalar coordinates");
            for(int axis=0;axis<3;axis++) {
                JsonElement coordinate=point.getAsJsonArray().get(axis);
                if(coordinate.isJsonObject())continue; // ExpressionCompiler validates scalar syntax and references.
                numeric(coordinate,pointLocation+"["+axis+"]",-Double.MAX_VALUE,Double.MAX_VALUE);
            }
        }
        double tension=smooth&&path.has("tension")?numeric(path.get("tension"),location+".tension",0,1):0;
        double alpha=smooth&&path.has("alpha")?numeric(path.get("alpha"),location+".alpha",0,1):0;
        double handle=(1-tension)/6;
        JsonArray cubics=new JsonArray();
        for(int index=0;index<segments;index++) {
            JsonArray from=points.get(index).getAsJsonArray();
            JsonArray to=points.get((index+1)%count).getAsJsonArray();
            JsonArray first,second;
            if(!smooth) {
                first=combine(from,2.0/3,to,1.0/3,null,0,location);
                second=combine(from,1.0/3,to,2.0/3,null,0,location);
            } else if(alpha>0) {
                JsonArray previous=!closed&&index==0?combine(from,2,to,-1,null,0,location)
                        :points.get((index-1+count)%count).getAsJsonArray();
                JsonArray following=!closed&&index==segments-1?combine(to,2,from,-1,null,0,location)
                        :points.get((index+2)%count).getAsJsonArray();
                JsonElement d0=interval(previous,from,alpha,location),d1=interval(from,to,alpha,location),d2=interval(to,following,alpha,location);
                first=nonuniformHandle(previous,from,to,d0,d1,(1-tension)/3,true,location);
                second=nonuniformHandle(from,to,following,d1,d2,-(1-tension)/3,false,location);
            } else {
                // Uniform cardinal spline: tangent = (1-tension) * (next-previous) / 2.
                // Open endpoints use extrapolated neighbors, giving one-sided tangents.
                if(!closed&&index==0)first=combine(from,1-2*handle,to,2*handle,null,0,location);
                else first=combine(from,1,to,handle,points.get((index-1+count)%count).getAsJsonArray(),-handle,location);
                if(!closed&&index==segments-1)second=combine(to,1-2*handle,from,2*handle,null,0,location);
                else second=combine(to,1,from,handle,points.get((index+2)%count).getAsJsonArray(),-handle,location);
            }
            JsonObject segment=new JsonObject();
            segment.add("p0",from.deepCopy());segment.add("p1",first);
            segment.add("p2",second);segment.add("p3",to.deepCopy());
            cubics.add(segment);
        }
        JsonObject result=new JsonObject();
        result.add("id",path.get("id").deepCopy());result.addProperty("kind","CUBIC_BEZIER");
        if(path.has("space"))result.add("space",path.get("space").deepCopy());
        if(path.has("parameterization"))result.add("parameterization",path.get("parameterization").deepCopy());
        if(path.has("frame_mode"))result.add("frame_mode",path.get("frame_mode").deepCopy());
        if(closed)result.addProperty("closed",true);
        result.add("segments",cubics);
        return result;
    }

    private static JsonElement interval(JsonArray a,JsonArray b,double alpha,String location) {
        boolean constant=true;for(int j=0;j<3;j++)constant&=a.get(j).isJsonPrimitive()&&b.get(j).isJsonPrimitive();
        if(constant) {
            double distance=Math.hypot(Math.hypot(b.get(0).getAsDouble()-a.get(0).getAsDouble(),b.get(1).getAsDouble()-a.get(1).getAsDouble()),b.get(2).getAsDouble()-a.get(2).getAsDouble());
            return finite(Math.max(1e-6,Math.pow(distance,alpha)),location);
        }
        JsonElement squared=new JsonPrimitive(0);
        for(int j=0;j<3;j++) {
            JsonElement delta=add(b.get(j),scale(a.get(j),-1,location),location);
            squared=add(squared,operation("mul",delta,delta),location);
        }
        return operation("max",operation("pow",squared,new JsonPrimitive(alpha/2)),new JsonPrimitive(1e-6));
    }
    private static JsonArray nonuniformHandle(JsonArray a,JsonArray b,JsonArray c,JsonElement left,JsonElement right,
                                              double factor,boolean first,String location) {
        JsonArray result=new JsonArray();
        JsonElement duration=first?right:left;
        for(int j=0;j<3;j++) {
            JsonElement ab=add(b.get(j),scale(a.get(j),-1,location),location);
            JsonElement ac=add(c.get(j),scale(a.get(j),-1,location),location);
            JsonElement bc=add(c.get(j),scale(b.get(j),-1,location),location);
            JsonElement tangent=add(operation("div",ab,left),scale(operation("div",ac,add(left,right,location)),-1,location),location);
            tangent=add(tangent,operation("div",bc,right),location);
            result.add(add(b.get(j),scale(operation("mul",duration,tangent),factor,location),location));
        }
        return result;
    }

    private static JsonArray combine(JsonArray a,double wa,JsonArray b,double wb,
                                     JsonArray c,double wc,String location) {
        JsonArray vector=new JsonArray();
        for(int axis=0;axis<3;axis++) {
            JsonElement coordinate=add(scale(a.get(axis),wa,location),scale(b.get(axis),wb,location),location);
            if(c!=null)coordinate=add(coordinate,scale(c.get(axis),wc,location),location);
            vector.add(coordinate);
        }
        return vector;
    }

    private static JsonElement scale(JsonElement value,double factor,String location) {
        if(factor==0)return new JsonPrimitive(0);
        if(factor==1)return value.deepCopy();
        if(value.isJsonPrimitive())return finite(value.getAsDouble()*factor,location);
        return operation("mul",value,new JsonPrimitive(factor));
    }
    private static JsonElement add(JsonElement a,JsonElement b,String location) {
        if(a.isJsonPrimitive()&&b.isJsonPrimitive())return finite(a.getAsDouble()+b.getAsDouble(),location);
        if(a.isJsonPrimitive()&&a.getAsDouble()==0)return b;
        if(b.isJsonPrimitive()&&b.getAsDouble()==0)return a;
        return operation("add",a,b);
    }
    private static JsonPrimitive finite(double value,String location) {
        require(Double.isFinite(value),"CORE_PATH_POINT",location+".points","Generated control point overflow");
        return new JsonPrimitive(value);
    }
    private static JsonObject operation(String name,JsonElement a,JsonElement b) {
        JsonArray arguments=new JsonArray();arguments.add(a.deepCopy());arguments.add(b.deepCopy());
        JsonObject result=new JsonObject();result.add(name,arguments);return result;
    }
}
