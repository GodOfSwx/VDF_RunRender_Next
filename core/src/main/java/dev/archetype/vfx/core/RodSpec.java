package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import java.util.List;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Narrow 1D rod: particle centerline, compliant bending and material twist directors. */
public record RodSpec(int nodes,double length,double mass,int iterations,double stretchCompliance,double bendCompliance,
        double twistCompliance,double restTwist,double angularInertia,double torque,double damping,Model.Vec3 direction,
        Model.Vec3 acceleration,List<Model.ParticleForceField> forceFields,List<AnalyticalCollider> colliders,
        SoftBodySpec softBody,CosseratSpec cosserat,
        boolean v2, int radialSegments, double radius, int branchDepth, int branchFactor, boolean pin) {
    public RodSpec(int nodes,double length,double mass,int iterations,double stretchCompliance,double bendCompliance,
            double twistCompliance,double restTwist,double angularInertia,double torque,double damping,Model.Vec3 direction,
            Model.Vec3 acceleration,List<Model.ParticleForceField> forceFields,List<AnalyticalCollider> colliders,
            SoftBodySpec softBody,CosseratSpec cosserat) {
        this(nodes,length,mass,iterations,stretchCompliance,bendCompliance,twistCompliance,restTwist,angularInertia,torque,damping,direction,acceleration,forceFields,colliders,softBody,cosserat,false,8,softBody!=null?softBody.thickness():0.04,1,2,true);
    }
    public RodSpec(int nodes,double length,double mass,int iterations,double stretchCompliance,double bendCompliance,
            double twistCompliance,double restTwist,double angularInertia,double torque,double damping,Model.Vec3 direction,
            Model.Vec3 acceleration,List<Model.ParticleForceField> forceFields,List<AnalyticalCollider> colliders) {
        this(nodes,length,mass,iterations,stretchCompliance,bendCompliance,twistCompliance,restTwist,angularInertia,torque,damping,direction,acceleration,forceFields,colliders,SoftBodySpec.DEFAULT,null,false,8,0.04,1,2,true);
    }
    public RodSpec(int nodes,double length,double mass,int iterations,double stretchCompliance,double bendCompliance,
            double twistCompliance,double restTwist,double angularInertia,double torque,double damping,Model.Vec3 direction,
            Model.Vec3 acceleration,List<Model.ParticleForceField> forceFields) {
        this(nodes,length,mass,iterations,stretchCompliance,bendCompliance,twistCompliance,restTwist,angularInertia,torque,damping,direction,acceleration,forceFields,List.of(),SoftBodySpec.DEFAULT,null,false,8,0.04,1,2,true);
    }
    public RodSpec {
        softBody=softBody==null?SoftBodySpec.DEFAULT:softBody;
        if (!v2) {
            require(!softBody.selfCollision()&&!softBody.tearing()&&softBody.tearStrain()==0&&softBody.plasticYield()==0,
                    "CORE_ROD","soft_body","Self-contact and tearing/plasticity belong to cloth; rod accepts thickness, world collision and coupling");
        }
        require(nodes>=2&&nodes<=256&&iterations>=1&&iterations<=32,"CORE_ROD","nodes","2..256 nodes / 1..32 iterations");
        require(Double.isFinite(length)&&length>=.01&&length<=128&&Double.isFinite(mass)&&mass>=.001&&mass<=1000,"CORE_ROD","length","Bounded positive length and mass required");
        for(double v:new double[]{stretchCompliance,bendCompliance,twistCompliance,damping})require(Double.isFinite(v)&&v>=0&&v<=1000,"CORE_ROD","compliance","0..1000 required");
        require(Double.isFinite(restTwist)&&Math.abs(restTwist)<=Math.PI*32&&Double.isFinite(torque)&&Math.abs(torque)<=1000&&Double.isFinite(angularInertia)&&angularInertia>=.001&&angularInertia<=1000,"CORE_ROD","twist","Invalid torsion parameters");
        require(direction!=null&&Double.isFinite(direction.length())&&direction.length()>1e-10&&acceleration!=null,"CORE_ROD","direction","Nonzero rest direction and acceleration required");
        require(Math.abs(acceleration.x())<=4096&&Math.abs(acceleration.y())<=4096&&Math.abs(acceleration.z())<=4096,"CORE_ROD","acceleration","Acceleration components must be within [-4096,4096]");
        direction=direction.scale(1/direction.length());forceFields=List.copyOf(forceFields);
        colliders=List.copyOf(colliders==null?List.of():colliders);
        require(forceFields.size()<=32,"CORE_ROD","force_fields","At most 32 fields");
        require(colliders.size()<=32,"CORE_ROD","colliders","At most 32 colliders");
        require(radialSegments >= 3 && radialSegments <= 32, "CORE_ROD", "radial_segments", "3..32 radial segments");
        require(Double.isFinite(radius) && radius >= 0.0001 && radius <= 10.0, "CORE_ROD", "radius", "Bounded positive radius required");
        require(branchDepth >= 1 && branchDepth <= 8, "CORE_ROD", "branch_depth", "1..8 branch depth");
        require(branchFactor >= 1 && branchFactor <= 8, "CORE_ROD", "branch_factor", "1..8 branch factor");
        if (v2) {
            if (branchDepth > 1) treeNodeCount(branchDepth, branchFactor);
            require(cosserat == null && twistCompliance == 0 && restTwist == 0
                    && torque == 0 && angularInertia == 1,
                    "CORE_ROD", "torsion", "V2 branching rods do not support material torsion or Cosserat tensors; use the legacy ribbon rod solver");
        }
    }
    /** Total declarative tree size, checked before any solver or tube allocation. */
    public static int treeNodeCount(int depth, int factor) {
        require(depth >= 1 && depth <= 8 && factor >= 1 && factor <= 8,
                "CORE_ROD", "branching", "Depth and factor must be within 1..8");
        long nodes = 2, level = 1;
        for (int d = 1; d <= depth; d++) {
            level *= factor;
            nodes += level;
            require(nodes <= 256, "CORE_ROD", "branching", "V2 tree topology is limited to 256 total nodes");
        }
        return (int) nodes;
    }
    /** Column-major proper rotation mapping the canonical -Y centerline to direction. */
    public void restBasisInto(double[] basis) {
        double ux=-direction.x(),uy=-direction.y(),uz=-direction.z();
        double refX=Math.abs(ux)<.9?1:0,refZ=Math.abs(ux)<.9?0:1;
        double dot=refX*ux+refZ*uz;
        double rx=refX-dot*ux,ry=-dot*uy,rz=refZ-dot*uz;
        double length=Math.hypot(Math.hypot(rx,ry),rz);
        rx/=length;ry/=length;rz/=length;
        basis[0]=rx;basis[1]=ry;basis[2]=rz;
        basis[3]=ux;basis[4]=uy;basis[5]=uz;
        basis[6]=ry*uz-rz*uy;basis[7]=rz*ux-rx*uz;basis[8]=rx*uy-ry*ux;
    }
    public static RodSpec parse(JsonElement value) {
        var o=object(value,"rod","nodes","length","mass","iterations","stretch_compliance","bend_compliance","twist_compliance","rest_twist","angular_inertia","torque","damping","direction","acceleration","force_fields","colliders","soft_body","cosserat","v2","radial_segments","radius","branch_depth","branch_factor","pin");
        var fields=dev.archetype.vfx.core.definition.ForceFieldDecoder.parse(o,"rod.force_fields",dev.archetype.vfx.core.definition.ForceFieldDecoder.Policy.MESH);
        var colliders=new java.util.ArrayList<AnalyticalCollider>();
        if(o.has("colliders"))for(var entry:array(o,"colliders")) {
            colliders.add(AnalyticalCollider.parse(obj(entry),"rod.colliders"));
        }
        boolean v2 = o.has("v2") && o.get("v2").getAsBoolean();
        if (v2) {
            for (String unsupported : new String[]{"twist_compliance", "rest_twist", "angular_inertia", "torque", "cosserat"})
                require(!o.has(unsupported), "CORE_ROD", unsupported, "Not supported by V2 branching rods; use the legacy ribbon rod solver");
        }
        int radialSegments = o.has("radial_segments") ? (int) integer(o, "radial_segments", 3, 32) : 8;
        double radius = o.has("radius") ? number(o, "radius", 0.0001, 10.0)
                : (o.has("soft_body") ? SoftBodySpec.parse(o.get("soft_body")).thickness() : 0.04);
        int branchDepth = o.has("branch_depth") ? (int) integer(o, "branch_depth", 1, 8) : 1;
        int branchFactor = o.has("branch_factor") ? (int) integer(o, "branch_factor", 1, 8) : 2;
        boolean pin = !o.has("pin") || o.get("pin").getAsBoolean();

        return new RodSpec(o.has("nodes")?(int)integer(o,"nodes",2,256):32,o.has("length")?number(o,"length",.01,128):4,
                o.has("mass")?number(o,"mass",.001,1000):1,o.has("iterations")?(int)integer(o,"iterations",1,32):12,
                o.has("stretch_compliance")?number(o,"stretch_compliance",0,1000):0,o.has("bend_compliance")?number(o,"bend_compliance",0,1000):.001,
                o.has("twist_compliance")?number(o,"twist_compliance",0,1000):(v2?0:.001),o.has("rest_twist")?number(o,"rest_twist",-Math.PI*32,Math.PI*32):0,
                o.has("angular_inertia")?number(o,"angular_inertia",.001,1000):1,o.has("torque")?number(o,"torque",-1000,1000):0,
                o.has("damping")?number(o,"damping",0,1000):1,o.has("direction")?vec(o.get("direction")):new Model.Vec3(0,-1,0),
                o.has("acceleration")?vec(o.get("acceleration")):new Model.Vec3(0,-9.81,0),fields,colliders,
                o.has("soft_body")?SoftBodySpec.parse(o.get("soft_body")):SoftBodySpec.DEFAULT,o.has("cosserat")?CosseratSpec.parse(o.get("cosserat")):null,
                v2, radialSegments, radius, branchDepth, branchFactor, pin);
    }
}
