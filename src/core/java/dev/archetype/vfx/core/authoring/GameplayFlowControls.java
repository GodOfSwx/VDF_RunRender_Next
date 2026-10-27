package dev.archetype.vfx.core.authoring;

import com.google.gson.JsonObject;
import dev.archetype.vfx.core.GameplayFlowSpec;

import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Authored parameter expansion belongs to lowering, not the immutable flow specification. */
final class GameplayFlowControls {
    private GameplayFlowControls() { }

    static void addControls(GameplayFlowSpec flow, JsonObject parameters) {
        add(flow,parameters,"speed",flow.speed(),0,4096);
        add(flow,parameters,"spin",flow.orbit().degreesPerSecond(),-23040,23040);
        var pulse=flow.pulse();
        if(pulse==null)return;
        add(flow,parameters,"pulse_speed",pulse.speed(),0,4096);add(flow,parameters,"pulse_width",pulse.width(),.001,4096);
        add(flow,parameters,"pulse_tail",pulse.tail(),.001,4096);add(flow,parameters,"pulse_gain",pulse.gain(),0,8);
        add(flow,parameters,"pulse_r",pulse.color().x(),0,1);add(flow,parameters,"pulse_g",pulse.color().y(),0,1);add(flow,parameters,"pulse_b",pulse.color().z(),0,1);
        add(flow,parameters,"pulse_bulge",pulse.bulge(),0,1);add(flow,parameters,"pulse_uv_warp",pulse.uvWarp(),0,.5);add(flow,parameters,"pulse_opacity_gate",pulse.opacityGate(),0,1);
    }

    private static void add(GameplayFlowSpec flow, JsonObject parameters, String suffix, double value, double min, double max) {
        String name=flow.control(suffix);
        if(flow.controls().containsKey(suffix)) {
            require(parameters.has(name),"CORE_GAMEPLAY_FLOW",name,"Aliased flow control must reference an authored parameter");
            return;
        }
        require(!parameters.has(name),"CORE_GAMEPLAY_FLOW",name,"Flow control conflicts with an authored parameter; declare it under flow.controls to bind it");
        JsonObject p=new JsonObject();p.addProperty("default",value);p.addProperty("min",min);p.addProperty("max",max);p.addProperty("mutability","RUNTIME");
        parameters.add(name,p);
    }
}
