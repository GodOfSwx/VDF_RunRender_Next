package dev.vdfrunrender.api;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Captured endpoints and an arc offset perpendicular to the launch direction, in blocks. */
public record ArcProjectileRequest(ResourceLocation effect,Vec3 source,Vec3 target,double speed,double height,long seed) {
    public ArcProjectileRequest {
        new ProjectileRequest(effect,source,target,speed,seed);
        if(!Double.isFinite(height)||height<0||height>64)throw new IllegalArgumentException("Arc height must be between 0 and 64 blocks");
    }
    public ArcProjectileRequest(ResourceLocation effect,Vec3 source,Vec3 target,double speed,double height){this(effect,source,target,speed,height,effect.hashCode());}
    public double distance(){return source.distanceTo(target);}
    public double effectiveHeight(){return distance()==0?0:height;}
    public double pathLength(){return length(distance(),effectiveHeight());}
    public double travelSeconds(){return pathLength()/speed;}
    public Vec3 direction(){double distance=distance();return distance==0?new Vec3(0,0,1):target.subtract(source).scale(1/distance);}
    /** Integral of |B'(t)| for B(t)=(0,4*h*t*(1-t),range*t), computed once per launch. */
    public static double length(double range,double height){
        if(!Double.isFinite(range)||range<0||range>4096||!Double.isFinite(height)||height<0||height>64)throw new IllegalArgumentException("Arc dimensions must be within range [0,4096], height [0,64]");
        if(height==0)return range;
        if(range==0)return 2*height;
        if(height/range<1e-8)return range;
        double vertical=4*height,hypotenuse=Math.hypot(range,vertical);
        double asinh=Math.log(vertical+hypotenuse)-Math.log(range);
        return .5*(hypotenuse+(range/vertical)*range*asinh);
    }
}
