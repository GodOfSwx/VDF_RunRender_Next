package dev.vdfrunrender.api;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
/** Client-owner-thread playback API for future gameplay, editor and network adapters. */
public final class VfxPlayback {
    private VfxPlayback(){}
    private static void ownerThread(){if(!Minecraft.getInstance().isSameThread())throw new IllegalStateException("Submit playback on the client owner thread");}
    public static EffectHandle play(EffectRequest request){ownerThread();var instance=VdfRuntimeManager.INSTANCE.play(request.effect(),request.origin(),request.direction(),request.parameters(),request.seed());return new Handle(instance);}
    /** Captures both world endpoints once; Core owns flight, arrival, pause and cleanup. */
    public static EffectHandle playMoving(MovingEffectRequest request){ownerThread();return new Handle(VdfRuntimeManager.INSTANCE.playMoving(request));}
    public static EffectHandle playArcProjectile(ArcProjectileRequest request){ownerThread();return new Handle(VdfRuntimeManager.INSTANCE.playArcProjectile(request));}
    public static EffectHandle playProjectile(ProjectileRequest request){ownerThread();return new Handle(VdfRuntimeManager.INSTANCE.playProjectile(request));}
    public static EffectHandle playBetween(BeamRequest request){ownerThread();return new Handle(VdfRuntimeManager.INSTANCE.playBetween(request));}
    public static EffectHandle playBetween(net.minecraft.resources.ResourceLocation effect,net.minecraft.world.phys.Vec3 source,net.minecraft.world.phys.Vec3 target){return playBetween(new BeamRequest(effect,source,target));}
    /** Independent world endpoint, sampled from the same vanilla entity/player model used by attachments. */
    public static AttachmentTarget pointOnEntity(net.minecraft.world.entity.Entity entity,AttachmentPoint point,VdfAttachmentTransform offset){
        ownerThread();return new dev.vdfrunrender.client.EntityAttachmentTarget(entity,offset,entity.getViewYRot(1),point,AttachmentOrientation.KEEP_INITIAL);
    }
    /** Client-only entity anchor. Offsets are relative to eye height; yaw is captured once. */
    public static EffectHandle playAttached(net.minecraft.resources.ResourceLocation effect,net.minecraft.world.entity.Entity target,VdfAttachmentTransform offset,ParticleAttachmentMode mode){
        return playAttached(effect,target,offset,mode,java.util.Map.of(),effect.hashCode());
    }
    public static EffectHandle playAttached(net.minecraft.resources.ResourceLocation effect,net.minecraft.world.entity.Entity target,VdfAttachmentTransform offset,ParticleAttachmentMode mode,java.util.Map<String,Double> parameters,long seed){
        return playAttached(effect,target,offset,AttachmentPoint.BODY,AttachmentOrientation.KEEP_INITIAL,mode,parameters,seed);
    }
    public static EffectHandle playAttached(net.minecraft.resources.ResourceLocation effect,net.minecraft.world.entity.Entity target,VdfAttachmentTransform offset,AttachmentPoint point,AttachmentOrientation orientation,ParticleAttachmentMode mode){
        return playAttached(effect,target,offset,point,orientation,mode,java.util.Map.of(),effect.hashCode());
    }
    public static EffectHandle playAttached(net.minecraft.resources.ResourceLocation effect,net.minecraft.world.entity.Entity target,VdfAttachmentTransform offset,AttachmentPoint point,AttachmentOrientation orientation,ParticleAttachmentMode mode,java.util.Map<String,Double> parameters,long seed){
        ownerThread();float yaw=target.getViewYRot(1);
        var source=new dev.vdfrunrender.client.EntityAttachmentTarget(target,offset,yaw,point,orientation);
        var direction=orientation==AttachmentOrientation.FOLLOW_LOOK?target.getViewVector(1):dev.vdfrunrender.client.VdfPlaybackPlacement.forward(yaw);
        return new Handle(VdfRuntimeManager.INSTANCE.playAttached(effect,source,direction,parameters,seed,mode));
    }
    private record Handle(VdfInstance instance) implements EffectHandle {
        public boolean isAlive(){ownerThread();return !instance.isFinished();}public void stop(){ownerThread();instance.stop();}public void pause(){ownerThread();instance.setPaused(true);}public void resume(){ownerThread();instance.setPaused(false);}public void updateParameters(java.util.Map<String,Double> p){ownerThread();instance.updateParameters(p);}
    }
}
