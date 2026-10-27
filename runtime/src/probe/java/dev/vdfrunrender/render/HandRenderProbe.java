package dev.vdfrunrender.render;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.client.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.*;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.*;
import java.util.*;

/** Compare attachment wrists with a layer inside the real player renderer, then draw player plus VFX. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class HandRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/hand-probe");
    private static final BasicRenderBackend BACKEND=new BasicRenderBackend();
    private static boolean done,checking;private static int ticks;private static Vec3 camera;private static final Matrix4f INVERSE_VIEW=new Matrix4f();
    private static double maximumError;private static int checkedWrists;
    @EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class Install {
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){if(Boolean.getBoolean("vdfrunrender.handProbe"))for(var skin:event.getSkins()){PlayerRenderer renderer=event.getSkin(skin);renderer.addLayer(new WristCheck(renderer));}}
    }
    private static final class WristCheck extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        WristCheck(PlayerRenderer parent){super(parent);}
        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,float walk,float speed,float partial,float age,float yaw,float pitch){
            if(!checking)return;
            for(var arm:HumanoidArm.values()){
                stack.pushPose();getParentModel().translateToHand(arm,stack);var value=stack.last().pose().transformPosition(0,.625F,0,new Vector3f());stack.popPose();
                INVERSE_VIEW.transformPosition(value);var expected=camera.add(value.x,value.y,value.z);
                var actual=PlayerHandPose.position(player,arm,partial);double error=expected.distanceTo(actual);maximumError=Math.max(maximumError,error);checkedWrists++;
                if(error>2e-5)throw new IllegalStateException("Wrist diverges from visible model: "+arm+" "+error+" actual "+actual+" expected "+expected);
            }
        }
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){if(Boolean.getBoolean("vdfrunrender.handProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.handProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||mc.getOverlay()!=null)return;done=true;
        var report=new LinkedHashMap<String,Object>();var players=new ArrayList<RemotePlayer>();
        try{
            Files.createDirectories(OUTPUT);VdfRuntimeManager.INSTANCE.stopAll();var seen=new HashSet<PlayerSkin.Model>();
            for(int id=1;seen.size()<2&&id<100;id++){
                var p=new RemotePlayer(mc.level,new GameProfile(new UUID(0,id),"VfxProbe"));if(!seen.add(p.getSkin().model()))continue;
                p.setId(-2146000000-id);mc.level.addEntity(p);players.add(p);
            }
            if(players.size()!=2)throw new IllegalStateException("Both player model types required");
            var cases=new ArrayList<Map<String,Object>>();
            for(var player:players){
                var feet=mc.player.position().add(2,0,0);player.setPos(feet);player.xOld=player.xo=feet.x;player.yOld=player.yo=feet.y;player.zOld=player.zo=feet.z;
                String skin=player.getSkin().model().toString();
                for(int test=0;test<4;test++){
                    player.setShiftKeyDown(test==2);player.setPose(test==2?Pose.CROUCHING:Pose.STANDING);
                    float yaw=test==1?93:test==2?-179:0,pitch=test==3?-45:0;
                    player.setYRot(yaw);player.yRotO=player.yBodyRot=player.yBodyRotO=player.yHeadRot=player.yHeadRotO=yaw;
                    player.setXRot(pitch);player.xRotO=pitch;player.tickCount=41;
                    player.walkAnimation.update(test==1?.8F:0,1);player.oAttackAnim=test==1?.15F:0;player.attackAnim=test==1?.45F:0;player.swingingArm=net.minecraft.world.InteractionHand.MAIN_HAND;
                    var point=test==2?AttachmentPoint.LEFT_HAND:AttachmentPoint.RIGHT_HAND;
                    var source=new EntityAttachmentTarget(player,VdfAttachmentTransform.IDENTITY,yaw,point,AttachmentOrientation.FOLLOW_LOOK);
                    var origin=Objects.requireNonNull(source.position());var d=VdfLoader.load(Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+(test==3?"beam_hand":"fire_hand")+".vdf.json")));
                    var effect=new VdfInstance(d,origin,player.getViewVector(1),Map.of(),499,source,ParticleAttachmentMode.FOLLOW_TARGET);for(int tick=0;tick<20;tick++)effect.tick(.05);
                    String filename=skin+"-"+test+".png";camera=feet.add(3,2,5);
                    int added=capture(player,effect,camera,feet.add(0,.9,0),filename);
                    if(added<10)throw new IllegalStateException("VFX occluded in sample: "+filename+" "+added);
                    cases.add(Map.of("skin",skin,"case",test,"file",filename,"addedPixels",added));
                }
            }
            var controller=VdfPlaybackBrowserController.INSTANCE;
            controller.stopAll();if(!controller.isFollowing())controller.toggleFollowing();
            var screen=new VdfEffectBrowserScreen();screen.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());var layout=VdfPlaybackPanelLayout.fit(mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            var before=controller.attachmentPoint();screen.mouseClicked(layout.controlsX()+10,layout.handY()+8,0);if(controller.attachmentPoint()==before)throw new IllegalStateException("Point button did not cycle");
            var mode=controller.orientation();screen.mouseClicked(layout.controlsX()+layout.controlsWidth()-10,layout.handY()+8,0);if(controller.orientation()==mode)throw new IllegalStateException("Look button did not toggle");screen.removed();
            controller.setLastSelectedEffect(net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/fire_hand"));controller.play(controller.getLastSelectedEffect());capturePanel(mc,"panel-hands.png");
            report.put("cases",cases);report.put("checkedWrists",checkedWrists);report.put("maximumWristErrorBlocks",maximumError);report.put("panelButtons",true);report.put("definitions",VdfDefinitionRegistry.INSTANCE.snapshot().definitions().size());report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Hand probe failed",failure);}
        finally{checking=false;for(var p:players)p.discard();VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception e){VdfRunRenderMod.LOGGER.error("Hand report failed",e);}
        VdfRunRenderMod.LOGGER.info("HAND_PROBE {}",report);mc.stop();
    }
    private static int capture(AbstractClientPlayer player,VdfInstance effect,Vec3 eye,Vec3 targetPoint,String filename)throws Exception {
        return capture(player,effect,eye,targetPoint,filename,OUTPUT,.5F);
    }
    static int capture(AbstractClientPlayer player,VdfInstance effect,Vec3 eye,Vec3 targetPoint,String filename,Path output,float fraction)throws Exception {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        var mc=Minecraft.getInstance();var mv=RenderSystem.getModelViewStack();mv.pushMatrix();mv.identity();RenderSystem.applyModelViewMatrix();RenderSystem.backupProjectionMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setPerspective((float)Math.toRadians(55),1.5F,.05F,100),VertexSorting.DISTANCE_TO_ORIGIN);
        var target=new TextureTarget(768,512,true,false);
        try{
            var camera=new ProbeCamera(eye,targetPoint);var view=new Matrix4f().rotation(camera.rotation().conjugate(new Quaternionf()));INVERSE_VIEW.set(view).invert();
            target.setClearColor(.04F,.06F,.09F,1);target.clear(false);target.bindWrite(true);RenderSystem.setShaderColor(1,1,1,1);
            PlayerRenderer renderer=(PlayerRenderer)mc.getEntityRenderDispatcher().getRenderer(player);var stack=new PoseStack();stack.mulPose(view);var pos=player.getPosition(fraction);var offset=renderer.getRenderOffset(player,fraction);stack.translate(pos.x-eye.x+offset.x,pos.y-eye.y+offset.y,pos.z-eye.z+offset.z);
            checking=true;renderer.render(player,player.getYRot(),fraction,stack,mc.renderBuffers().bufferSource(),240);checking=false;mc.renderBuffers().bufferSource().endBatch();
            int[] before;try(var image=Screenshot.takeScreenshot(target)){before=image.getPixelsRGBA();}
            BACKEND.render(List.of(effect),camera,fraction,mc.renderBuffers().bufferSource(),view);
            GL11.glFinish();if(GL11.glGetError()!=GL11.GL_NO_ERROR)throw new IllegalStateException("OpenGL error");try(var image=Screenshot.takeScreenshot(target)){int[] after=image.getPixelsRGBA();int changed=0;for(int i=0;i<after.length;i++)if(Math.abs((after[i]&255)-(before[i]&255))+Math.abs(((after[i]>>>8)&255)-((before[i]>>>8)&255))+Math.abs(((after[i]>>>16)&255)-((before[i]>>>16)&255))>12)changed++;image.writeToFile(output.resolve(filename));return changed;}
        }finally{checking=false;target.destroyBuffers();mv.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);}
    }
    private static final class ProbeCamera extends Camera {
        ProbeCamera(Vec3 p,Vec3 target){setPosition(p.x,p.y,p.z);var d=target.subtract(p);setRotation((float)Math.toDegrees(Math.atan2(-d.x,d.z)),(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));}
    }
    private static void capturePanel(Minecraft mc,String name)throws Exception {
        var target=new TextureTarget(mc.getWindow().getWidth(),mc.getWindow().getHeight(),true,false);
        var model=RenderSystem.getModelViewStack();RenderSystem.backupProjectionMatrix();model.pushMatrix();model.translation(0,0,-11000);RenderSystem.applyModelViewMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight(),0,1000,21000),VertexSorting.ORTHOGRAPHIC_Z);
        var screen=new VdfEffectBrowserScreen();
        try{
            screen.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            for(var widget:screen.children())if(widget instanceof net.minecraft.client.gui.components.EditBox box)box.setFocused(false);
            for(int pass=0;pass<2;pass++){target.setClearColor(.04F,.06F,.09F,1);target.clear(false);target.bindWrite(true);var g=new GuiGraphics(mc,mc.renderBuffers().bufferSource());screen.render(g,0,0,0);g.flush();}
            GL11.glFinish();try(var image=Screenshot.takeScreenshot(target)){image.writeToFile(OUTPUT.resolve(name));}
        }finally{screen.removed();target.destroyBuffers();model.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();mc.getMainRenderTarget().bindWrite(true);}
    }
}
