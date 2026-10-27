package dev.vdfrunrender.client;
import dev.vdfrunrender.runtime.AttachmentTarget;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import dev.vdfrunrender.api.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
/** Body or animated physical player wrist; orientation can stay fixed or follow the full look vector. */
public final class EntityAttachmentTarget implements AttachmentTarget {
    private final Entity entity;private final net.minecraft.world.level.Level level;private final java.util.UUID uuid;
    private final VdfAttachmentTransform offset;private final float yaw;
    private final AttachmentPoint point;private final AttachmentOrientation orientation;
    private final double[] basis=new double[9];private final org.joml.Quaterniond rotation=new org.joml.Quaterniond();private final org.joml.Vector3d axis=new org.joml.Vector3d();
    public EntityAttachmentTarget(Entity entity,VdfAttachmentTransform offset,float yaw){this(entity,offset,yaw,AttachmentPoint.BODY,AttachmentOrientation.KEEP_INITIAL);}
    public EntityAttachmentTarget(Entity entity,VdfAttachmentTransform offset,float yaw,AttachmentPoint point,AttachmentOrientation orientation){
        this.entity=java.util.Objects.requireNonNull(entity);this.level=entity.level();this.uuid=entity.getUUID();this.offset=java.util.Objects.requireNonNull(offset);this.yaw=yaw;this.point=java.util.Objects.requireNonNull(point);this.orientation=java.util.Objects.requireNonNull(orientation);
        if(point!=AttachmentPoint.BODY&&!(entity instanceof AbstractClientPlayer))throw new IllegalArgumentException("Hand attachment requires a client player model");
    }
    private boolean valid(){return Minecraft.getInstance().level==level&&!entity.isRemoved()&&entity.isAlive()&&uuid.equals(entity.getUUID())&&level.getEntity(entity.getId())==entity;}
    @Override public Vec3 position(){return position(1);}
    @Override public Vec3 position(float partial){
        if(!valid())return null;
        var anchor=point==AttachmentPoint.BODY?entity.getEyePosition(partial):PlayerHandPose.position((AbstractClientPlayer)entity,point==AttachmentPoint.RIGHT_HAND?HumanoidArm.RIGHT:HumanoidArm.LEFT,partial);
        if(orientation==AttachmentOrientation.KEEP_INITIAL)return VdfPlaybackPlacement.offsetFromPlayerAxes(anchor,yaw,offset);
        // Horizontal right stays stable even when looking vertically; use yaw/pitch rather than a forward-vector cross product.
        double a=Math.toRadians(entity.getViewYRot(partial)),p=Math.toRadians(entity.getViewXRot(partial));
        rotation.rotationYXZ(-a,p,0).transform(axis.set(offset.right(),offset.up(),offset.forward()));return anchor.add(axis.x,axis.y,axis.z);
    }
    @Override public Vec3 direction(){return direction(1);}
    @Override public Vec3 direction(float partial){return orientation==AttachmentOrientation.FOLLOW_LOOK?entity.getViewVector(partial):null;}
    @Override public boolean hasRenderPose(){return true;}
    @Override public java.util.UUID collisionOwner(){return uuid;}
}
