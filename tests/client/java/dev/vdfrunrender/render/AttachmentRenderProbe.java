package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.client.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import java.nio.file.*;
import java.util.*;

/** Opt-in probe in the existing private test world; never packaged in the runtime. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class AttachmentRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/attachment-probe");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        if(Boolean.getBoolean("vdfrunrender.attachmentProbe")){Minecraft.getInstance().options.pauseOnLostFocus=false;if(Minecraft.getInstance().player!=null)ticks++;}
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.attachmentProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null||mc.getOverlay()!=null)return;
        done=true;var report=new LinkedHashMap<String,Object>();ArmorStand owner=null;
        try {
            Files.createDirectories(OUTPUT);VdfRuntimeManager.INSTANCE.stopAll();
            var id=ResourceLocation.parse("vdfrunrender:audit/aura_flow");
            var json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/aura_flow.vdf.json"));
            var definition=VdfLoader.load(json);
            owner=new ArmorStand(mc.level,mc.player.getX()+2,mc.player.getY(),mc.player.getZ());owner.setId(-2147000000);owner.setNoGravity(true);mc.level.addEntity(owner);
            var target=new EntityAttachmentTarget(owner,VdfAttachmentTransform.IDENTITY,0);
            var origin=Objects.requireNonNull(target.position());var feet=owner.position();
            var follow=new VdfInstance(definition,origin,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
            var detached=new VdfInstance(definition,origin,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);
            for(int tick=0;tick<60;tick++){
                double x=tick<20?0:(tick-20)*.12;
                double y=tick<20?0:.4*Math.sin((tick-20)*.12);
                owner.setPos(feet.add(x,y,0));follow.tick(.05);detached.tick(.05);
            }
            var last=owner.getEyePosition(1);var camera=origin.add(2,1,8);var focus=origin.add(2,-.4,0);
            int a=SceneRenderProbe.render(follow,"aura-follow.png",camera,focus,1,OUTPUT);
            int b=SceneRenderProbe.render(detached,"aura-detached.png",camera,focus,1,OUTPUT);
            if(a<1000||b<1000)throw new IllegalStateException("Attachment images lack aura");
            double[] point=new double[3];double followMean=0,detachedMean=0;
            for(int row=0;row<follow.currentParticles.count;row++){
                follow.sampleParticlePosition(row,1,point);followMean+=point[0];
                detached.sampleParticlePosition(row,1,point);detachedMean+=point[0];
            }
            followMean/=follow.currentParticles.count;detachedMean/=detached.currentParticles.count;
            if(followMean-detachedMean<.5)throw new IllegalStateException("Detached gas was dragged with owner");
            report.put("followPixels",a);report.put("detachedPixels",b);report.put("followCenterX",followMean-origin.x);report.put("detachedCenterX",detachedMean-origin.x);
            report.put("ownerDisplacement",List.of(last.x-origin.x,last.y-origin.y,last.z-origin.z));report.put("particlesPerMode",follow.currentParticles.count);
            // Actual public entity API and removed-owner cleanup.
            var handle=VfxPlayback.playAttached(id,owner,VdfAttachmentTransform.IDENTITY,ParticleAttachmentMode.FOLLOW_TARGET);
            if(!handle.isAlive())throw new IllegalStateException("API handle was not alive");
            owner.discard();VdfRuntimeManager.INSTANCE.tick(.05);follow.tick(.05);detached.tick(.05);
            if(handle.isAlive()||!follow.isFinished()||!detached.isFinished())throw new IllegalStateException("Removed entity did not stop effects");
            report.put("removedOwnerStopsEffects",true);
            // Exercise controller placement, frozen yaw and both real button actions.
            var controller=VdfPlaybackBrowserController.INSTANCE;controller.setLastSelectedEffect(id);controller.setPlayerModelOffset(0,0,0);
            if(!controller.isFollowing())controller.toggleFollowing();
            if(!controller.play(id))throw new IllegalStateException(controller.getPlaybackError());
            var preview=controller.selectedPreview();
            if(!preview.isAttached()||preview.placementOrigin().distanceTo(mc.player.getEyePosition(1))>1e-6)throw new IllegalStateException("Controller did not attach at eye height");
            float yaw=mc.player.getYRot();mc.player.setYRot(yaw+90);preview.tick(.05);
            if(preview.placementYaw()!=yaw)throw new IllegalStateException("Position-only attachment rotated");mc.player.setYRot(yaw);
            capturePanel(mc,"panel-follow.png");
            var layout=VdfPlaybackPanelLayout.fit(mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            var screen=new VdfEffectBrowserScreen();screen.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            var before=controller.particleMode();screen.mouseClicked(layout.controlsX()+layout.controlsWidth()-10,layout.attachmentY()+8,0);
            if(controller.particleMode()==before)throw new IllegalStateException("Particle mode button did not toggle");
            capturePanel(mc,"panel-detached.png");
            screen.mouseClicked(layout.controlsX()+8,layout.attachmentY()+8,0);
            if(controller.isFollowing()||controller.selectedPreview().isAttached())throw new IllegalStateException("Fixed mode button did not detach preview");
            screen.removed();capturePanel(mc,"panel-fixed.png");report.put("panelButtonsAndPlacement",true);
            report.put("definitions",VdfDefinitionRegistry.INSTANCE.snapshot().definitions().size());report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Attachment probe failed",failure);}
        finally{if(owner!=null&&!owner.isRemoved())owner.discard();VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save attachment probe",failure);}
        VdfRunRenderMod.LOGGER.info("ATTACHMENT_PROBE {}",report);mc.stop();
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
