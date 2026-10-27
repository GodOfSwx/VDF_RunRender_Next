package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Projection and tangent advection onto a referenced SDF geometry. */
public record SurfaceFlowSpec(String geometry,Model.Space space,int iterations,double tolerance,double maxStep,double gradientStep,double offset) {
    public SurfaceFlowSpec {
        require(geometry!=null&&!geometry.isBlank()&&(space==Model.Space.LOCAL||space==Model.Space.WORLD),"CORE_SURFACE_FLOW","geometry","SDF ID and LOCAL/WORLD space required");
        require(iterations>=1&&iterations<=16,"CORE_SURFACE_FLOW","iterations","1..16 iterations required");
        require(Double.isFinite(tolerance)&&tolerance>=1e-7&&tolerance<=.1&&Double.isFinite(maxStep)&&maxStep>=.001&&maxStep<=64&&Double.isFinite(gradientStep)&&gradientStep>=1e-6&&gradientStep<=.1&&Double.isFinite(offset)&&Math.abs(offset)<=64,"CORE_SURFACE_FLOW","projection","Invalid projection limits");
    }
    public static SurfaceFlowSpec parse(JsonElement value) {
        var o=object(value,"surface_flow","geometry","space","iterations","tolerance","max_step","gradient_step","offset");
        return new SurfaceFlowSpec(text(o,"geometry"),o.has("space")?Model.Space.valueOf(token(o,"space","LOCAL","WORLD")):Model.Space.LOCAL,
                o.has("iterations")?(int)integer(o,"iterations",1,16):6,o.has("tolerance")?number(o,"tolerance",1e-7,.1):1e-4,
                o.has("max_step")?number(o,"max_step",.001,64):.5,o.has("gradient_step")?number(o,"gradient_step",1e-6,.1):1e-4,
                o.has("offset")?number(o,"offset",-64,64):0);
    }
}
