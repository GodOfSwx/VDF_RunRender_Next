package dev.vdfrunrender.runtime;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.api.*;

/** One preparation per launch, then ordinary Core simulation and existing rendering. */
public final class MovingEffects {
    private MovingEffects(){}
    public static Definition prepare(Definition style,MovingEffectRequest request){
        if(style.metadata().effectKind()!=EffectKind.PROJECTILE||!style.components().containsKey("head")||!style.paths().containsKey("flight"))throw new IllegalArgumentException("Moving effect needs a projectile visual with head / flight");
        var doc=JsonParser.parseString(style.toVdfJson()).getAsJsonObject();if(!doc.has("quick"))throw new IllegalArgumentException("Moving effect visual must use Quick VDF");
        var plan=MotionPaths.between(request.distance(),request.motion());
        var params=doc.getAsJsonObject("parameters");params.add("speed",FlightDocuments.parameter(request.speed(),.1,256));params.add("travel_distance",FlightDocuments.parameter(plan.length(),0,32768));
        FlightDocuments.setFlight(doc,plan.path(),new JsonPrimitive(plan.length()/request.speed()));
        boolean smooth=!(request.motion() instanceof FlightMotion.Zigzag z&&!z.smooth());
        var flightGeometry=FlightDocuments.flightGeometries(doc);
        for(var value:doc.getAsJsonObject("quick").getAsJsonObject("geometries").entrySet())if(flightGeometry.contains(value.getKey())&&"RIBBON".equals(value.getValue().getAsJsonObject().get("kind").getAsString()))value.getValue().getAsJsonObject().addProperty("smooth",smooth);
        return VdfLoader.load(doc.toString());
    }
}
