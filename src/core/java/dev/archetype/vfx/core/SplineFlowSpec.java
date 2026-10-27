package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Forces act inside a finite tube around a referenced authored path. */
public record SplineFlowSpec(String path,double radius,double attraction,double forward,double swirl,double maxAcceleration,int samples,java.util.List<SplineBranch> branches) {
    public SplineFlowSpec(String path,double radius,double attraction,double forward,double swirl,double maxAcceleration,int samples){this(path,radius,attraction,forward,swirl,maxAcceleration,samples,java.util.List.of());}
    public SplineFlowSpec {
        branches=java.util.List.copyOf(branches==null?java.util.List.of():branches);require(branches.size()<=128,"CORE_SPLINE_GRAPH","branches","At most 128 branches");
        require(path!=null&&!path.isBlank(),"CORE_SPLINE_FLOW","path","Path ID required");
        require(Double.isFinite(radius)&&radius>=.01&&radius<=64,"CORE_SPLINE_FLOW","radius","Expected .01..64");
        for(double value:new double[]{attraction,forward,swirl,maxAcceleration})require(Double.isFinite(value)&&value>=0&&value<=1000,"CORE_SPLINE_FLOW","force","Expected 0..1000");
        require(maxAcceleration>0&&samples>=8&&samples<=256,"CORE_SPLINE_FLOW","samples","Expected 8..256 samples and positive acceleration limit");
    }
    public static SplineFlowSpec parse(JsonElement value) {
        var o=object(value,"geometries.flow_field","path","radius","attraction","forward","swirl","max_acceleration","samples","branches");
        var branches=new java.util.ArrayList<SplineBranch>();
        if(o.has("branches")){require(o.get("branches").isJsonArray(),"CORE_SPLINE_GRAPH","branches","Array required");for(var v:o.getAsJsonArray("branches")){var b=object(v,"flow_field.branches","from","to","weight");branches.add(new SplineBranch(text(b,"from"),text(b,"to"),b.has("weight")?number(b,"weight",.000001,1000):1));}}
        return new SplineFlowSpec(text(o,"path"),o.has("radius")?number(o,"radius",.01,64):2,
                o.has("attraction")?number(o,"attraction",0,1000):4,o.has("forward")?number(o,"forward",0,1000):2,
                o.has("swirl")?number(o,"swirl",0,1000):3,o.has("max_acceleration")?number(o,"max_acceleration",.01,1000):16,
                o.has("samples")?(int)integer(o,"samples",8,256):64,branches);
    }
}
