package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;
import dev.archetype.vfx.core.ParameterMutability;
import dev.vdfrunrender.api.ArcProjectileRequest;
import java.util.Map;
import com.google.gson.*;
import dev.archetype.vfx.core.VdfLoader;

/** Launch-time binding only; Core evaluates the arc, interpolation and arrival transition. */
public final class ArcProjectileFlight {
    public static final String PROFILE="runrender:arc_projectile";
    private ArcProjectileFlight(){}
    public static boolean enabled(Definition d){return PROFILE.equals(d.metadata().proceduralProfile());}
    public static void validate(Definition d){
        if(d.metadata().effectKind()!=EffectKind.PROJECTILE)throw new IllegalArgumentException("Arc projectile requires effect_kind PROJECTILE");
        for(String name:new String[]{"range","speed","height","travel_distance"}) {
            var spec=d.parameterSpecs().get(name);
            if(spec==null||spec.mutability()!=ParameterMutability.STRUCTURAL)throw new IllegalArgumentException("Arc projectile requires STRUCTURAL range / speed / height / travel_distance");
        }
        var path=d.paths().get("flight");
        if(path==null||!"CUBIC_BEZIER".equals(path.kind())||path.space()!=Space.LOCAL||!path.arcLength()||path.segments().size()!=1)
            throw new IllegalArgumentException("Arc projectile requires a one-segment LOCAL flight CUBIC_BEZIER with ARC_LENGTH");
    }
    public static Map<String,Double> parameters(Definition d,ArcProjectileRequest request){
        if(!enabled(d))throw new IllegalArgumentException("playArcProjectile requires the arc_projectile profile");
        validate(d);
        var values=Map.of("range",request.distance(),"speed",request.speed(),"height",request.effectiveHeight(),"travel_distance",request.pathLength());
        for(var entry:values.entrySet()) {
            var spec=d.parameterSpecs().get(entry.getKey());
            if(entry.getValue()<spec.min()||entry.getValue()>spec.max())throw new IllegalArgumentException("Arc parameter outside definition range: "+entry.getKey());
        }
        return values;
    }
    /** Launch inputs cannot change, so make the path immutable for Core's native subtick refinement. */
    public static Definition freeze(Definition bound){
        var path=bound.paths().get("flight");
        if(!path.hasDynamicControlPoints())return bound;
        var doc=JsonParser.parseString(bound.toVdfJson()).getAsJsonObject();
        var authoredPaths=new JsonArray();
        if(doc.has("quick"))authoredPaths.add(doc.getAsJsonObject("quick").getAsJsonObject("paths").getAsJsonObject("flight"));
        else authoredPaths=doc.getAsJsonArray("paths");
        for(var item:authoredPaths){
            var authored=item.getAsJsonObject();if(authored.has("id")&&!"flight".equals(authored.get("id").getAsString()))continue;
            var segments=new JsonArray();
            for(var segment:path.segments()){
                var value=new JsonObject();value.add("p0",point(segment.p0()));value.add("p1",point(segment.p1()));value.add("p2",point(segment.p2()));value.add("p3",point(segment.p3()));segments.add(value);
            }
            authored.add("segments",segments);
        }
        return VdfLoader.load(doc.toString());
    }
    private static JsonArray point(Vec3 point){var array=new JsonArray();array.add(point.x());array.add(point.y());array.add(point.z());return array;}
}
