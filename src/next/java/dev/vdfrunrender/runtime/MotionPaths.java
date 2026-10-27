package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.api.*;
import java.util.List;

/** Bounded launch-time authoring. Every result is a native Core path with literal controls. */
public final class MotionPaths {
    private MotionPaths(){}
    public record Plan(JsonObject path,double length){}
    public static Plan between(double range,FlightMotion motion){return build(range,motion,true);}
    public static Plan authored(double range,FlightMotion motion){return build(range,motion,false);}
    private static Plan build(double range,FlightMotion motion,boolean endpoints){
        if(!Double.isFinite(range)||range<0||range>4096)throw new IllegalArgumentException("Flight range must be within 0..4096");
        JsonObject path=JsonParser.parseString("{\"id\":\"flight\",\"space\":\"LOCAL\",\"parameterization\":\"ARC_LENGTH\"}").getAsJsonObject();
        if(range==0&&endpoints)motion=FlightMotion.straight();
        double exact=-1;
        switch(motion){
            case FlightMotion.Straight m->{path.addProperty("kind","LINEAR");path.add("start",point(0,0,0));path.add("end",point(0,0,range));exact=range;}
            case FlightMotion.Arc m->{path.addProperty("kind","CUBIC_BEZIER");var segments=new JsonArray();segments.add(segment(point(0,0,0),point(0,m.height()*4/3,range/3),point(0,m.height()*4/3,2*range/3),point(0,0,range)));path.add("segments",segments);exact=ArcProjectileRequest.length(range,m.height());}
            case FlightMotion.Helix m->{nativeCoil(path,range,m.radius(),m.turns(),false);exact=Math.hypot(2*Math.PI*m.turns()*m.radius(),range);}
            case FlightMotion.Spiral m->{
                if(!endpoints)nativeCoil(path,range,m.radius(),m.turns(),true);
                else {
                    path.addProperty("kind","CUBIC_BEZIER");var segments=new JsonArray();int count=Math.abs(m.turns())*16;
                    for(int i=0;i<count;i++){
                        double t=(double)i/count,u=(double)(i+1)/count,step=(u-t)/3;
                        double[] a=spiral(t,range,m.radius(),m.turns(),false),b=spiral(u,range,m.radius(),m.turns(),false),da=spiral(t,range,m.radius(),m.turns(),true),db=spiral(u,range,m.radius(),m.turns(),true);
                        segments.add(segment(point(a),point(a[0]+step*da[0],a[1]+step*da[1],a[2]+step*da[2]),point(b[0]-step*db[0],b[1]-step*db[1],b[2]-step*db[2]),point(b)));
                    }
                    path.add("segments",segments);
                }
            }
            case FlightMotion.Zigzag m->{
                path.addProperty("kind",m.smooth()?"CATMULL_ROM":"POLYLINE");var points=new JsonArray();points.add(point(0,0,0));double previousX=0,previousZ=0;exact=m.smooth()?-1:0;
                for(int i=1;i<=m.bends()+1;i++){
                    double x=i==m.bends()+1?0:(i%2==1?m.amplitude():-m.amplitude()),z=range*i/(m.bends()+1);
                    points.add(point(x,0,z));if(!m.smooth())exact+=Math.hypot(x-previousX,z-previousZ);previousX=x;previousZ=z;
                }
                path.add("points",points);if(m.smooth()){path.addProperty("tension",0);path.addProperty("alpha",0);}
            }
        }
        if(exact<0)exact=length(nativePath(path));
        return new Plan(path,exact);
    }
    private static void nativeCoil(JsonObject path,double range,double radius,int turns,boolean taper){path.addProperty("kind",taper?"SPIRAL":"HELIX");path.add("center",point(-radius,0,0));path.addProperty("height",range);path.addProperty("axis","Z");path.addProperty("turns",turns);path.addProperty("start_angle",0);if(taper){path.addProperty("start_radius",radius);path.addProperty("end_radius",0);}else path.addProperty("radius",radius);}
    private static double[] spiral(double t,double range,double radius,int turns,boolean derivative){
        double w=2*Math.PI*turns,c=Math.cos(w*t),s=Math.sin(w*t),r=radius*(1-t);
        if(derivative)return new double[]{-radius*(c-1)-r*w*s,-radius*s+r*w*c,range};
        return new double[]{r*(c-1),r*s,range*t};
    }
    public static Model.Path nativePath(JsonObject path){
        var root=JsonParser.parseString("""
            {"vdf_version":1,"id":"path_measure","paths":[],"geometries":[{"id":"g","kind":"CUBE","size":1}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","path":"flight","geometry":"g","material":"m","drivers":[],"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":1}}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """).getAsJsonObject();root.getAsJsonArray("paths").add(path.deepCopy());return VdfLoader.load(root.toString()).paths().get("flight");
    }
    public static double length(Model.Path path){
        // Measure raw t with segment-aligned subdivisions: no corner cutting across polyline joins.
        var raw=List.of("LINEAR","CUBIC_BEZIER").contains(path.kind())?new Model.Path(path.id(),path.kind(),path.space(),path.start(),path.end(),path.segments(),Vec3.ZERO,0,0,0,0,0,"Y",false):path;
        int steps=path.kind().equals("CUBIC_BEZIER")?Math.max(4096,path.segments().size()*512):65536;
        double[] previous=new double[3],next=new double[3];raw.evaluateInto(0,previous);double total=0;
        for(int i=1;i<=steps;i++){raw.evaluateInto((double)i/steps,next);total+=Math.hypot(Math.hypot(next[0]-previous[0],next[1]-previous[1]),next[2]-previous[2]);var swap=previous;previous=next;next=swap;}
        if(!Double.isFinite(total))throw new IllegalArgumentException("Invalid path length");return total;
    }
    public static JsonArray point(double... values){var a=new JsonArray();for(double v:values)a.add(v);return a;}
    private static JsonObject segment(JsonArray a,JsonArray b,JsonArray c,JsonArray d){var o=new JsonObject();o.add("p0",a);o.add("p1",b);o.add("p2",c);o.add("p3",d);return o;}
}
