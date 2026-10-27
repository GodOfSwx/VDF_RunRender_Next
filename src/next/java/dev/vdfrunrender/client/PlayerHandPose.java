package dev.vdfrunrender.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Dedicated vanilla player models: evaluates the animated physical wrist without changing visible renderer state. */
public final class PlayerHandPose extends PlayerRenderer {
    private static PlayerHandPose wide,slim;
    private final PoseStack poses=new PoseStack();private final Vector3f hand=new Vector3f();
    private PlayerHandPose(EntityRendererProvider.Context context,boolean small){super(context,small);}
    public static void initialize(EntityRendererProvider.Context context){wide=new PlayerHandPose(context,false);slim=new PlayerHandPose(context,true);}
    public static Vec3 position(AbstractClientPlayer player,HumanoidArm arm,float fraction){
        var renderer=player.getSkin().model()==PlayerSkin.Model.SLIM?slim:wide;
        if(renderer==null)throw new IllegalStateException("Player attachment models are not ready");
        return renderer.sample(player,arm,fraction);
    }
    private Vec3 sample(AbstractClientPlayer player,HumanoidArm arm,float t){
        var model=getModel();model.attackTime=player.getAttackAnim(t);model.riding=player.isPassenger()&&player.getVehicle()!=null&&player.getVehicle().shouldRiderSit();model.young=player.isBaby();model.crouching=player.isCrouching();
        var main=armPose(player,InteractionHand.MAIN_HAND);var off=armPose(player,InteractionHand.OFF_HAND);
        if(main.isTwoHanded())off=player.getOffhandItem().isEmpty()?HumanoidModel.ArmPose.EMPTY:HumanoidModel.ArmPose.ITEM;
        model.rightArmPose=player.getMainArm()==HumanoidArm.RIGHT?main:off;model.leftArmPose=player.getMainArm()==HumanoidArm.RIGHT?off:main;
        float body=Mth.rotLerp(t,player.yBodyRotO,player.yBodyRot),head=Mth.rotLerp(t,player.yHeadRotO,player.yHeadRot),relative=head-body;
        if(model.riding&&player.getVehicle() instanceof LivingEntity mount){body=Mth.rotLerp(t,mount.yBodyRotO,mount.yBodyRot);float delta=Mth.clamp(Mth.wrapDegrees(head-body),-85,85);body=head-delta;if(delta*delta>2500)body+=delta*.2F;relative=head-body;}
        float pitch=Mth.lerp(t,player.xRotO,player.getXRot());
        if(LivingEntityRenderer.isEntityUpsideDown(player)){pitch=-pitch;relative=-relative;}
        float speed=model.riding?0:Math.min(1,player.walkAnimation.speed(t)),walk=model.riding?0:player.walkAnimation.position(t),age=player.tickCount+t;
        if(player.isBaby())walk*=3;
        model.prepareMobModel(player,walk,speed,t);model.setupAnim(player,walk,speed,age,Mth.wrapDegrees(relative),pitch);
        poses.pushPose();
        try{
            var offset=getRenderOffset(player,t);poses.translate(offset.x,offset.y,offset.z);
            if(player.hasPose(Pose.SLEEPING)&&player.getBedOrientation()!=null){var d=player.getBedOrientation();float h=player.getEyeHeight(Pose.STANDING)-.1F;poses.translate(-d.getStepX()*h,0,-d.getStepZ()*h);}
            float size=player.getScale();poses.scale(size,size,size);setupRotations(player,poses,age,body,t,size);poses.scale(-1,-1,1);scale(player,poses,t);poses.translate(0,-1.501F,0);
            model.translateToHand(arm,poses);poses.last().pose().transformPosition(0,.625F,0,hand);
            return new Vec3(Mth.lerp(t,player.xOld,player.getX()),Mth.lerp(t,player.yOld,player.getY()),Mth.lerp(t,player.zOld,player.getZ())).add(hand.x,hand.y,hand.z);
        }finally{poses.popPose();}
    }
    private static HumanoidModel.ArmPose armPose(AbstractClientPlayer player,InteractionHand hand){
        var item=player.getItemInHand(hand);if(item.isEmpty())return HumanoidModel.ArmPose.EMPTY;
        if(player.getUsedItemHand()==hand&&player.getUseItemRemainingTicks()>0){
            var pose=switch(item.getUseAnimation()){
                case BLOCK->HumanoidModel.ArmPose.BLOCK;case BOW->HumanoidModel.ArmPose.BOW_AND_ARROW;case SPEAR->HumanoidModel.ArmPose.THROW_SPEAR;case CROSSBOW->HumanoidModel.ArmPose.CROSSBOW_CHARGE;
                case SPYGLASS->HumanoidModel.ArmPose.SPYGLASS;case TOOT_HORN->HumanoidModel.ArmPose.TOOT_HORN;case BRUSH->HumanoidModel.ArmPose.BRUSH;default->null;};if(pose!=null)return pose;
        }else if(!player.swinging&&item.getItem() instanceof CrossbowItem&&CrossbowItem.isCharged(item))return HumanoidModel.ArmPose.CROSSBOW_HOLD;
        var custom=net.neoforged.neoforge.client.extensions.common.IClientItemExtensions.of(item).getArmPose(player,hand,item);
        return custom==null?HumanoidModel.ArmPose.ITEM:custom;
    }
}
