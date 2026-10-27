package dev.vdfrunrender.network;

import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Small immutable launch inputs shared by server and client. Contains no simulation or renderer. */
public record EffectSpawn(Kind kind,ResourceLocation effect,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,
                          Vec3 target,double speed,FlightMotion motion,Anchor anchor){
    public enum Kind { FIXED, MOVING, ATTACHED }
    public record Anchor(int entityId,UUID entityUuid,AttachmentPoint point,AttachmentOrientation orientation,
                         ParticleAttachmentMode particles,VdfAttachmentTransform offset,float yaw){
        public Anchor{
            if(entityId<0||entityUuid==null||point==null||orientation==null||particles==null||offset==null||!Float.isFinite(yaw))throw new IllegalArgumentException("Invalid VFX entity anchor");
            for(double n:new double[]{offset.right(),offset.up(),offset.forward()})if(!Double.isFinite(n)||Math.abs(n)>64)throw new IllegalArgumentException("VFX attachment offset must be within 64 blocks");
        }
    }
    public EffectSpawn{
        Objects.requireNonNull(kind);Objects.requireNonNull(effect);position(origin);position(direction);
        if(direction.lengthSqr()<1e-12)throw new IllegalArgumentException("VFX direction must be nonzero");
        parameters=parameters==null?Map.of():Map.copyOf(parameters);
        if(parameters.size()>16)throw new IllegalArgumentException("At most 16 network VFX parameters");
        for(var p:parameters.entrySet())if(p.getKey().isBlank()||p.getKey().length()>64||!Double.isFinite(p.getValue()))throw new IllegalArgumentException("Invalid VFX parameter");
        if(effect.toString().length()>256)throw new IllegalArgumentException("VFX id too long");
        if(kind==Kind.MOVING){position(target);new MovingEffectRequest(effect,origin,target,speed,Objects.requireNonNull(motion),seed);if(!parameters.isEmpty())throw new IllegalArgumentException("Moving VFX uses prepared path parameters");}
        else if(target!=null||motion!=null||speed!=0)throw new IllegalArgumentException("Unexpected flight inputs");
        if((kind==Kind.ATTACHED)!=(anchor!=null))throw new IllegalArgumentException("VFX attachment inputs do not match kind");
    }
    private static void position(Vec3 p){if(p==null||!Double.isFinite(p.x)||!Double.isFinite(p.y)||!Double.isFinite(p.z)||Math.abs(p.x)>3e7||Math.abs(p.y)>3e7||Math.abs(p.z)>3e7)throw new IllegalArgumentException("VFX coordinates must be finite and within world bounds");}
    public static EffectSpawn fixed(EffectRequest r){return new EffectSpawn(Kind.FIXED,r.effect(),r.origin(),r.direction(),r.parameters(),r.seed(),null,0,null,null);}
    public static EffectSpawn moving(MovingEffectRequest r){return new EffectSpawn(Kind.MOVING,r.effect(),r.source(),r.direction(),Map.of(),r.seed(),r.target(),r.speed(),r.motion(),null);}
    public static EffectSpawn attached(EffectRequest r,Anchor a){return new EffectSpawn(Kind.ATTACHED,r.effect(),r.origin(),r.direction(),r.parameters(),r.seed(),null,0,null,a);}
}
