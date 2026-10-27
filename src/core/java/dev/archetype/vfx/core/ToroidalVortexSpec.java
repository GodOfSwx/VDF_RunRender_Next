package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Bounded artistic toroidal flow. Axis is the normal of the ring plane. */
public record ToroidalVortexSpec(Model.Vec3 center,Model.Vec3 axis,Model.Space space,double radius,double coreRadius,
        double circulation,double translationSpeed,double expansionSpeed,double responseTime,double maxAcceleration) {
    public ToroidalVortexSpec {
        require(center!=null&&axis!=null&&axis.length()>1e-10,"CORE_TOROIDAL","axis","Nonzero axis required");
        require(space==Model.Space.WORLD||space==Model.Space.LOCAL,"CORE_TOROIDAL","space","WORLD or LOCAL required");
        axis=axis.scale(1/axis.length());
        require(Double.isFinite(radius)&&radius>=.01&&radius<=64&&Double.isFinite(coreRadius)&&coreRadius>=.01&&coreRadius<=64,"CORE_TOROIDAL","radius","Radii in [.01,64]");
        for(double v:new double[]{circulation,translationSpeed,expansionSpeed})require(Double.isFinite(v)&&Math.abs(v)<=1000,"CORE_TOROIDAL","speed","Speed magnitude <= 1000");
        require(expansionSpeed>=0&&Double.isFinite(responseTime)&&responseTime>=.001&&responseTime<=10&&Double.isFinite(maxAcceleration)&&maxAcceleration>0&&maxAcceleration<=1000,"CORE_TOROIDAL","response","Positive bounded response and acceleration required");
    }
    public static ToroidalVortexSpec parse(JsonElement value) {
        var o=object(value,"toroidal_vortex","center","axis","space","radius","core_radius","circulation","translation_speed","expansion_speed","response_time","max_acceleration");
        return new ToroidalVortexSpec(o.has("center")?vec(o.get("center")):Model.Vec3.ZERO,o.has("axis")?vec(o.get("axis")):new Model.Vec3(0,1,0),
                o.has("space")?Model.Space.valueOf(token(o,"space","WORLD","LOCAL")):Model.Space.LOCAL,
                o.has("radius")?number(o,"radius",.01,64):2,o.has("core_radius")?number(o,"core_radius",.01,64):1,
                o.has("circulation")?number(o,"circulation",-1000,1000):3,o.has("translation_speed")?number(o,"translation_speed",-1000,1000):0,
                o.has("expansion_speed")?number(o,"expansion_speed",0,1000):0,o.has("response_time")?number(o,"response_time",.001,10):.2,
                o.has("max_acceleration")?number(o,"max_acceleration",.01,1000):32);
    }
}
