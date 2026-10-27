package dev.vdfrunrender.api;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.Objects;
/** Reuses an effect's visual style and impact, replacing only its flight with a captured A-to-B path. */
public record MovingEffectRequest(ResourceLocation effect,Vec3 source,Vec3 target,double speed,FlightMotion motion,long seed){
    public MovingEffectRequest{new ProjectileRequest(effect,source,target,speed,seed);Objects.requireNonNull(motion,"motion");}
    public MovingEffectRequest(ResourceLocation effect,Vec3 source,Vec3 target,double speed,FlightMotion motion){this(effect,source,target,speed,motion,effect.hashCode());}
    public double distance(){return source.distanceTo(target);}
    public Vec3 direction(){double d=distance();return d==0?new Vec3(0,0,1):target.subtract(source).scale(1/d);}
}
