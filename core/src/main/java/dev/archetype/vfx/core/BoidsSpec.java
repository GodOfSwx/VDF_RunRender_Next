package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Bounded Reynolds steering in world-space units. */
public record BoidsSpec(double neighborRadius,double separationRadius,double separation,double alignment,
                        double cohesion,double maxAcceleration,double maxSpeed,int maxNeighbors) {
    public BoidsSpec {
        positive(neighborRadius,.01,64,"neighbor_radius");positive(separationRadius,0,neighborRadius,"separation_radius");
        positive(separation,0,100,"separation");positive(alignment,0,100,"alignment");positive(cohesion,0,100,"cohesion");
        positive(maxAcceleration,.01,1000,"max_acceleration");positive(maxSpeed,.01,256,"max_speed");
        require(maxNeighbors>=1&&maxNeighbors<=512,"CORE_BOIDS","max_neighbors","Expected 1..512");
    }
    public static BoidsSpec parse(JsonElement value) {
        var o=object(value,"geometries.boids","neighbor_radius","separation_radius","separation","alignment","cohesion","max_acceleration","max_speed","max_neighbors");
        double radius=o.has("neighbor_radius")?number(o,"neighbor_radius",.01,64):2;
        return new BoidsSpec(radius,o.has("separation_radius")?number(o,"separation_radius",0,radius):Math.min(.5,radius),
                o.has("separation")?number(o,"separation",0,100):1,o.has("alignment")?number(o,"alignment",0,100):1,
                o.has("cohesion")?number(o,"cohesion",0,100):1,o.has("max_acceleration")?number(o,"max_acceleration",.01,1000):12,
                o.has("max_speed")?number(o,"max_speed",.01,256):4,o.has("max_neighbors")?(int)integer(o,"max_neighbors",1,512):64);
    }
    private static void positive(double v,double min,double max,String field){require(Double.isFinite(v)&&v>=min&&v<=max,"CORE_BOIDS",field,"Invalid bounded boids value");}
}
