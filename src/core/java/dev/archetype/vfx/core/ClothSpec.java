package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import java.util.List;
import static dev.archetype.vfx.core.VdfLoader.*;

/**
 * 2D XPBD Cloth specification: regular quad/triangle mesh topology,
 * compliant stretch, shear and bending constraints, aerodynamic drag/lift,
 * node pinning and analytical colliders.
 */
public record ClothSpec(
        int gridWidth,
        int gridHeight,
        double width,
        double height,
        double mass,
        int iterations,
        double stretchCompliance,
        double shearCompliance,
        double bendCompliance,
        double damping,
        double drag,
        double lift,
        PinningMode pin,
        Model.Vec3 direction,
        Model.Vec3 acceleration,
        List<Model.ParticleForceField> forceFields,
        List<AnalyticalCollider> colliders,
        SoftBodySpec softBody,
        boolean v2,
        int collisionEventBudget
) {
    public enum PinningMode {
        TOP_EDGE,
        LEFT_EDGE,
        TOP_CORNERS,
        ALL_CORNERS,
        NONE
    }

    public ClothSpec(int gridWidth,int gridHeight,double width,double height,double mass,int iterations,
            double stretchCompliance,double shearCompliance,double bendCompliance,double damping,double drag,double lift,
            PinningMode pin,Model.Vec3 direction,Model.Vec3 acceleration,List<Model.ParticleForceField> fields,List<AnalyticalCollider> colliders,
            SoftBodySpec softBody,boolean v2) {
        this(gridWidth,gridHeight,width,height,mass,iterations,stretchCompliance,shearCompliance,bendCompliance,damping,drag,lift,
                pin,direction,acceleration,fields,colliders,softBody,v2,64);
    }

    public ClothSpec(int gridWidth,int gridHeight,double width,double height,double mass,int iterations,
            double stretchCompliance,double shearCompliance,double bendCompliance,double damping,double drag,double lift,
            PinningMode pin,Model.Vec3 direction,Model.Vec3 acceleration,List<Model.ParticleForceField> fields,List<AnalyticalCollider> colliders) {
        this(gridWidth,gridHeight,width,height,mass,iterations,stretchCompliance,shearCompliance,bendCompliance,damping,drag,lift,pin,direction,acceleration,fields,colliders,SoftBodySpec.DEFAULT,false);
    }

    public ClothSpec(int gridWidth,int gridHeight,double width,double height,double mass,int iterations,
            double stretchCompliance,double shearCompliance,double bendCompliance,double damping,double drag,double lift,
            PinningMode pin,Model.Vec3 direction,Model.Vec3 acceleration,List<Model.ParticleForceField> fields,List<AnalyticalCollider> colliders,SoftBodySpec softBody) {
        this(gridWidth,gridHeight,width,height,mass,iterations,stretchCompliance,shearCompliance,bendCompliance,damping,drag,lift,pin,direction,acceleration,fields,colliders,softBody,false);
    }

    public ClothSpec(
            int gridWidth,
            int gridHeight,
            double width,
            double height,
            double mass,
            int iterations,
            double stretchCompliance,
            double shearCompliance,
            double bendCompliance,
            double damping,
            double drag,
            double lift,
            PinningMode pin,
            Model.Vec3 direction,
            Model.Vec3 acceleration,
            List<Model.ParticleForceField> forceFields
    ) {
        this(gridWidth, gridHeight, width, height, mass, iterations, stretchCompliance, shearCompliance,
                bendCompliance, damping, drag, lift, pin, direction, acceleration, forceFields, List.of());
    }

    public ClothSpec {
        softBody=softBody==null?SoftBodySpec.DEFAULT:softBody;
        require(gridWidth >= 2 && gridWidth <= 64 && gridHeight >= 2 && gridHeight <= 64,
                "CORE_CLOTH", "grid", "Grid dimensions must be within [2, 64]");
        require(iterations >= 1 && iterations <= 32,
                "CORE_CLOTH", "iterations", "Iterations must be within [1, 32]");
        require(collisionEventBudget>=1 && collisionEventBudget<=64,
                "CORE_CLOTH","collision_event_budget","CCD event budget must be within [1, 64]");
        require(Double.isFinite(width) && width >= 0.01 && width <= 128
                        && Double.isFinite(height) && height >= 0.01 && height <= 128
                        && Double.isFinite(mass) && mass >= 0.001 && mass <= 1000,
                "CORE_CLOTH", "dimensions", "Bounded positive dimensions and mass required");
        for (double v : new double[]{stretchCompliance, shearCompliance, bendCompliance, damping})
            require(Double.isFinite(v) && v >= 0 && v <= 1000,
                    "CORE_CLOTH", "compliance", "Compliance and damping must be in [0, 1000]");
        require(Double.isFinite(drag) && drag >= 0 && drag <= 100,
                "CORE_CLOTH", "drag", "Drag must be within [0, 100]");
        require(Double.isFinite(lift) && lift >= 0 && lift <= 100,
                "CORE_CLOTH", "lift", "Lift must be within [0, 100]");
        require(pin != null, "CORE_CLOTH", "pin", "Pinning mode required");
        require(direction != null && Double.isFinite(direction.length()) && direction.length() > 1e-10,
                "CORE_CLOTH", "direction", "Nonzero forward direction required");
        require(acceleration != null && Double.isFinite(acceleration.x()) && Double.isFinite(acceleration.y()) && Double.isFinite(acceleration.z())
                        && Math.abs(acceleration.x()) <= 4096 && Math.abs(acceleration.y()) <= 4096 && Math.abs(acceleration.z()) <= 4096,
                "CORE_CLOTH", "acceleration", "Acceleration components must be within [-4096, 4096]");

        direction = direction.scale(1.0 / direction.length());
        forceFields = List.copyOf(forceFields == null ? List.of() : forceFields);
        colliders = List.copyOf(colliders == null ? List.of() : colliders);
        require(forceFields.size() <= 32, "CORE_CLOTH", "force_fields", "At most 32 force fields");
        require(colliders.size() <= 32, "CORE_CLOTH", "colliders", "At most 32 colliders");
    }

    public PinningMode pinning() {
        return pin;
    }

    public static ClothSpec parse(JsonElement value) {
        var o = object(value, "cloth", "grid_width", "grid_height", "width", "height", "mass", "iterations",
                "stretch_compliance", "shear_compliance", "bend_compliance", "damping", "drag", "lift",
                "pin", "pinning", "direction", "acceleration", "force_fields", "colliders", "soft_body", "v2", "collision_event_budget");

        int gridWidth = o.has("grid_width") ? (int) integer(o, "grid_width", 2, 64) : 16;
        int gridHeight = o.has("grid_height") ? (int) integer(o, "grid_height", 2, 64) : 16;
        double width = o.has("width") ? number(o, "width", 0.01, 128) : 2.0;
        double height = o.has("height") ? number(o, "height", 0.01, 128) : 2.0;
        double mass = o.has("mass") ? number(o, "mass", 0.001, 1000) : 1.0;
        int iterations = o.has("iterations") ? (int) integer(o, "iterations", 1, 32) : 16;
        double stretchCompliance = o.has("stretch_compliance") ? number(o, "stretch_compliance", 0, 1000) : 0.0;
        double shearCompliance = o.has("shear_compliance") ? number(o, "shear_compliance", 0, 1000) : 0.001;
        double bendCompliance = o.has("bend_compliance") ? number(o, "bend_compliance", 0, 1000) : 0.01;
        double damping = o.has("damping") ? number(o, "damping", 0, 1000) : 1.0;
        double drag = o.has("drag") ? number(o, "drag", 0, 100) : 0.5;
        double lift = o.has("lift") ? number(o, "lift", 0, 100) : 0.2;
        PinningMode pin = o.has("pin")
                ? PinningMode.valueOf(token(o, "pin", "TOP_EDGE", "LEFT_EDGE", "TOP_CORNERS", "ALL_CORNERS", "NONE"))
                : o.has("pinning")
                ? PinningMode.valueOf(token(o, "pinning", "TOP_EDGE", "LEFT_EDGE", "TOP_CORNERS", "ALL_CORNERS", "NONE"))
                : PinningMode.TOP_EDGE;
        Model.Vec3 direction = o.has("direction") ? vec(o.get("direction")) : new Model.Vec3(0, 0, 1);
        Model.Vec3 acceleration = o.has("acceleration") ? vec(o.get("acceleration")) : new Model.Vec3(0, -9.81, 0);

        var fields = dev.archetype.vfx.core.definition.ForceFieldDecoder.parse(
                o, "cloth.force_fields", dev.archetype.vfx.core.definition.ForceFieldDecoder.Policy.MESH);

        var colliders = new java.util.ArrayList<AnalyticalCollider>();
        if (o.has("colliders")) for (var entry : array(o, "colliders")) {
            colliders.add(AnalyticalCollider.parse(obj(entry), "cloth.colliders"));
        }

        boolean v2 = o.has("v2") && o.get("v2").getAsBoolean();

        return new ClothSpec(gridWidth, gridHeight, width, height, mass, iterations,
                stretchCompliance, shearCompliance, bendCompliance, damping, drag, lift,
                pin, direction, acceleration, fields, colliders,
                o.has("soft_body") ? SoftBodySpec.parse(o.get("soft_body")) : SoftBodySpec.DEFAULT,
                v2, o.has("collision_event_budget") ? (int)integer(o,"collision_event_budget",1,64) : 64);
    }
}
