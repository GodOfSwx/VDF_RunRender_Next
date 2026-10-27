package dev.archetype.vfx.core;

import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.*;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Declarative visual routing. Control names are owned by this emitter; distances are world units. */
public record GameplayFlowSpec(String emitter, String graph, Map<String,Double> weights, double speed,
                               SplineGraphSpawnSampler.Distribution distribution, SplineGraphParticleFlow.Orbit orbit,
                               Pulse pulse, Map<String,String> controls) {
    public record Pulse(double speed,double width,double tail,double spacing,double gain,Model.Vec3 color,
                        double bulge,double uvWarp,double opacityGate) {}

    /** Source-compatible constructor for callers using the original generated control names. */
    public GameplayFlowSpec(String emitter,String graph,Map<String,Double> weights,double speed,
                            SplineGraphSpawnSampler.Distribution distribution,SplineGraphParticleFlow.Orbit orbit,Pulse pulse) {
        this(emitter,graph,weights,speed,distribution,orbit,pulse,Map.of());
    }

    public GameplayFlowSpec {
        weights=Map.copyOf(weights);
        controls=Map.copyOf(controls);
    }

    public String control(String suffix){return controls.getOrDefault(suffix,"flow_"+emitter+"_"+suffix);}

    public List<String> controlNames() {
        var names=new ArrayList<String>(pulse==null?2:12);
        names.add(control("speed"));names.add(control("spin"));
        if(pulse!=null)for(String suffix:List.of("pulse_speed","pulse_width","pulse_tail","pulse_gain","pulse_r","pulse_g","pulse_b","pulse_bulge","pulse_uv_warp","pulse_opacity_gate"))
            names.add(control(suffix));
        return List.copyOf(names);
    }

    public static List<GameplayFlowSpec> fromDefinition(Model.Definition definition) {
        var flows=new ArrayList<GameplayFlowSpec>();
        AuthoringPipeline.collectGameplay(JsonParser.parseString(definition.toVdfJson()).getAsJsonObject(),new ArrayList<>(),flows);
        return List.copyOf(flows);
    }

    public static GameplayFlowSpec parse(String emitter,JsonObject declaration) {
        object(declaration,"flow","graph","weights","speed","spin","distribution","orbit","pulse","controls");
        String graph=text(declaration,"graph");
        double speed=value(declaration,"speed",3,0,4096),spin=value(declaration,"spin",0,-23040,23040);
        var distribution=declaration.has("distribution")?SplineGraphSpawnSampler.Distribution.valueOf(
                token(declaration,"distribution","ROOT","LENGTH","SURFACE_AREA")):SplineGraphSpawnSampler.Distribution.ROOT;
        var weights=new LinkedHashMap<String,Double>();
        if(declaration.has("weights"))for(var item:obj(declaration.get("weights")).entrySet()) {
            require(AuthoringPipeline.identifier(item.getKey()),"CORE_GAMEPLAY_FLOW","flow.weights","Weight keys must be simple edge names");
            weights.put(item.getKey(),numeric(item.getValue(),"flow.weights."+item.getKey(),0,1e6));
        }
        JsonObject o=declaration.has("orbit")?object(declaration.get("orbit"),"flow.orbit","radius","phase_degrees","spread_degrees","turns_per_unit","junction_blend"):new JsonObject();
        var orbit=new SplineGraphParticleFlow.Orbit(value(o,"radius",0,0,1024),spin,value(o,"phase_degrees",0,-23040,23040),
                value(o,"spread_degrees",0,0,23040),value(o,"turns_per_unit",0,-1024,1024),value(o,"junction_blend",.25,.001,4096),
                new Model.Vec3(0,0,1),new Model.Vec3(1,0,0));
        Pulse pulse=null;
        if(declaration.has("pulse")) {
            JsonObject p=object(declaration.get("pulse"),"flow.pulse","speed","width","tail","spacing","gain","color","bulge","uv_warp","opacity_gate");
            Model.Vec3 color=p.has("color")?vec(p.get("color")):new Model.Vec3(.2,.7,1);
            require(color.x()>=0&&color.x()<=1&&color.y()>=0&&color.y()<=1&&color.z()>=0&&color.z()<=1,
                    "CORE_GAMEPLAY_FLOW","flow.pulse.color","Pulse color must be RGB in [0,1]");
            pulse=new Pulse(value(p,"speed",6,0,4096),value(p,"width",.6,.001,4096),value(p,"tail",1,.001,4096),
                    value(p,"spacing",4,.05,4096),value(p,"gain",1.5,0,8),color,value(p,"bulge",0,0,1),
                    value(p,"uv_warp",0,0,.5),value(p,"opacity_gate",0,0,1));
        }
        var controls=new LinkedHashMap<String,String>();
        if(declaration.has("controls")) {
            JsonObject authored=object(declaration.get("controls"),"flow.controls","speed","spin","pulse_speed","pulse_width","pulse_tail",
                    "pulse_gain","pulse_r","pulse_g","pulse_b","pulse_bulge","pulse_uv_warp","pulse_opacity_gate");
            for(var entry:authored.entrySet()) {
                String suffix=entry.getKey();
                require(suffix.equals("speed")||suffix.equals("spin")||pulse!=null,
                        "CORE_GAMEPLAY_FLOW","flow.controls."+suffix,"Pulse controls require a pulse declaration");
                String name=string(entry.getValue(),"flow.controls."+suffix);
                require(AuthoringPipeline.identifier(name),"CORE_GAMEPLAY_FLOW","flow.controls."+suffix,"Control names must be simple parameter names");
                controls.put(suffix,name);
            }
        }
        var resolvedNames=new HashSet<String>();
        for(String suffix:List.of("speed","spin"))require(resolvedNames.add(controls.getOrDefault(suffix,"flow_"+emitter+"_"+suffix)),
                "CORE_GAMEPLAY_FLOW","flow.controls","Each flow control must use a distinct parameter");
        if(pulse!=null)for(String suffix:List.of("pulse_speed","pulse_width","pulse_tail","pulse_gain","pulse_r","pulse_g","pulse_b","pulse_bulge","pulse_uv_warp","pulse_opacity_gate"))
            require(resolvedNames.add(controls.getOrDefault(suffix,"flow_"+emitter+"_"+suffix)),
                    "CORE_GAMEPLAY_FLOW","flow.controls","Each flow control must use a distinct parameter");
        return new GameplayFlowSpec(emitter,graph,weights,speed,distribution,orbit,pulse,controls);
    }

    private static double value(JsonObject o,String key,double fallback,double min,double max){
        return o.has(key)?numeric(o.get(key),"flow."+key,min,max):fallback;
    }

}
