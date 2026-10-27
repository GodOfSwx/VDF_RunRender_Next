package dev.archetype.vfx.core;

import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Platform-neutral declaration of the context a tracked spline consumes. */
public record GameplayInputSpec(String component, Kind kind, String source, String target, String waypoints,
                                 Model.Vec3 bend, String loss, String graph, String root, String edge,
                                 String visibilityParameter) {
    public enum Kind { BEAM, ROUTE, GRAPH }
    public GameplayInputSpec {
        if(component==null||kind==null||bend==null||loss==null)throw new IllegalArgumentException("Complete gameplay input required");
    }
    public static List<GameplayInputSpec> fromDefinition(Model.Definition definition) {
        var result=new ArrayList<GameplayInputSpec>();
        AuthoringPipeline.collectGameplay(JsonParser.parseString(definition.toVdfJson()).getAsJsonObject(),result,new ArrayList<>());
        return List.copyOf(result);
    }
    public static GameplayInputSpec parse(String component,JsonObject declaration) {
        object(declaration,"track","kind","source","target","waypoints","bend","loss","graph","root","edge","visibility_parameter");
        Kind kind=Kind.valueOf(token(declaration,"kind","BEAM","ROUTE","GRAPH"));
        String source=kind==Kind.ROUTE?null:text(declaration,"source"),target=kind==Kind.ROUTE?null:text(declaration,"target");
        String waypoints=kind==Kind.ROUTE?text(declaration,"waypoints"):null;
        Model.Vec3 bend=declaration.has("bend")?vec(declaration.get("bend")):Model.Vec3.ZERO;
        String loss=declaration.has("loss")?switch(kind){
            case BEAM->token(declaration,"loss","HOLD","STOP");
            case ROUTE->token(declaration,"loss","HOLD","STOP","SKIP_MISSING");
            default->token(declaration,"loss","HOLD","HIDE");
        }:kind==Kind.GRAPH?"HIDE":"HOLD";
        require(kind!=Kind.ROUTE||!declaration.has("source")&&!declaration.has("target")&&!declaration.has("bend"),
                "CORE_GAMEPLAY_INPUT","track","Routes consume waypoints, not endpoint/bend settings");
        require(kind==Kind.GRAPH||!declaration.has("graph")&&!declaration.has("root")&&!declaration.has("edge"),
                "CORE_GAMEPLAY_INPUT","track","Graph metadata requires GRAPH");
        require(kind==Kind.ROUTE||!declaration.has("waypoints"),"CORE_GAMEPLAY_INPUT","track","waypoints requires ROUTE");
        require(kind==Kind.GRAPH||!declaration.has("visibility_parameter"),"CORE_GAMEPLAY_INPUT","track.visibility_parameter","visibility_parameter requires GRAPH");
        String visibility=kind==Kind.GRAPH?(declaration.has("visibility_parameter")?text(declaration,"visibility_parameter"):"track_"+component+"_visible"):null;
        require(kind!=Kind.GRAPH||AuthoringPipeline.identifier(visibility),"CORE_GAMEPLAY_INPUT","track.visibility_parameter","Expected a simple runtime parameter name");
        return new GameplayInputSpec(component,kind,source,target,waypoints,bend,loss,
                kind==Kind.GRAPH?text(declaration,"graph"):null,kind==Kind.GRAPH?text(declaration,"root"):null,
                kind==Kind.GRAPH?text(declaration,"edge"):null,visibility);
    }
}
