package dev.vdfrunrender.api;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** A visual flight to a captured world point. Speed is in blocks per second. */
public record ProjectileRequest(ResourceLocation effect, Vec3 source, Vec3 target, double speed, long seed) {
    public ProjectileRequest {
        Objects.requireNonNull(effect,"effect");
        finite(source);finite(target);
        if(!Double.isFinite(speed)||speed<.1||speed>256)throw new IllegalArgumentException("Projectile speed must be between 0.1 and 256 blocks/second");
        double distance=source.distanceTo(target);
        if(!Double.isFinite(distance)||distance>4096)throw new IllegalArgumentException("Projectile distance must be at most 4096 blocks");
    }
    public ProjectileRequest(ResourceLocation effect,Vec3 source,Vec3 target,double speed){this(effect,source,target,speed,effect.hashCode());}
    public double distance(){return source.distanceTo(target);}
    public double travelSeconds(){return distance()/speed;}
    public Vec3 direction(){double length=distance();return length==0?new Vec3(0,0,1):target.subtract(source).scale(1/length);}
    private static void finite(Vec3 point){
        if(point==null||!Double.isFinite(point.x)||!Double.isFinite(point.y)||!Double.isFinite(point.z))throw new IllegalArgumentException("Finite projectile endpoints required");
    }
}
