package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;

/** Private GPU multi-view and real-entity binding checks; never enters a user's world. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class PointBeamRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/point-beam-probe");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.pointBeamProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.pointBeamProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();RemotePlayer player=null;ArmorStand target=null;
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var captures=new ArrayList<Map<String,Object>>();
            for(String name:List.of("beam_points_fixed","beam_points_moving"))for(double time:new double[]{.5,2.0,4.0}) {
                String file=name+"-"+time+".png";
                int pixels=SceneRenderProbe.render(text(name),file,new Vec3(0,1,7),new Vec3(0,.5,2),time,OUTPUT);
                if(pixels<100)throw new IllegalStateException("Beam missing: "+file);captures.add(Map.of("name",name,"time",time,"pixels",pixels));
            }
            var moving=new VdfInstance(VdfLoader.load(text("beam_points_moving")),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);moving.tick(2);moving.tick(.05);
            String checkpoint=moving.core().exportCheckpointJson();var images=new HashSet<Integer>();
            for(int i=0;i<4;i++){String file="partial-"+i+".png";SceneRenderProbe.render(moving,file,new Vec3(0,1,7),new Vec3(0,.5,2),i/3F,OUTPUT);images.add(Arrays.hashCode(pixels(file)));}
            if(images.size()!=4||!checkpoint.equals(moving.core().exportCheckpointJson()))throw new IllegalStateException("Subtick beam frozen or advances Core");
            int index=0;for(var eye:List.of(new Vec3(0,1,7),new Vec3(5,2,1),new Vec3(-4,1,-2))) {
                int pixels=SceneRenderProbe.render(moving,"view-"+index+++".png",eye,new Vec3(0,.5,2),.5F,OUTPUT);if(pixels<30)throw new IllegalStateException("Missing beam from side view");
            }
            VdfRuntimeManager.INSTANCE.stopAll();var feet=mc.player.position().add(2,0,0);
            player=new RemotePlayer(mc.level,new GameProfile(new UUID(0,701),"BeamProbe"));player.setId(-2146000701);mc.level.addEntity(player);place(player,feet,feet,0);
            target=new ArmorStand(mc.level,feet.x+3,feet.y,feet.z+2);target.setId(-2146000702);mc.level.addEntity(target);
            target.xOld=target.xo=target.getX();target.yOld=target.yo=target.getY();target.zOld=target.zo=target.getZ();
            var source=VfxPlayback.pointOnEntity(player,AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY);
            var end=VfxPlayback.pointOnEntity(target,AttachmentPoint.BODY,VdfAttachmentTransform.IDENTITY);
            var handle=VfxPlayback.playBetween(new BeamRequest(ResourceLocation.parse("vdfrunrender:audit/beam_points_fixed"),source,end));
            var effect=VdfRuntimeManager.INSTANCE.active().get(0);effect.tick(.5);double error=0;var handCaptures=new ArrayList<Integer>();
            for(int test=0;test<3;test++) {
                var previous=feet.add(test*.4,0,test*.2);var current=feet.add((test+1)*.4,0,(test+1)*.2);place(player,current,previous,test*35);
                player.oAttackAnim=.1F;player.attackAnim=.35F+test*.1F;player.walkAnimation.update(.6F,1);
                var beforeTarget=target.position();target.setPos(feet.add(3-test*.3,test*.2,2+test*.4));target.xOld=target.xo=beforeTarget.x;target.yOld=target.yo=beforeTarget.y;target.zOld=target.zo=beforeTarget.z;
                effect.tick(.05);effect.prepareRender(.5F);PointBeam.sample(effect,.5F,effect.pointBeam);
                var actualSource=new Vec3(effect.pointBeam.sx,effect.pointBeam.sy,effect.pointBeam.sz);var actualTarget=new Vec3(effect.pointBeam.tx,effect.pointBeam.ty,effect.pointBeam.tz);
                error=Math.max(error,actualSource.distanceTo(source.position(.5F)));error=Math.max(error,actualTarget.distanceTo(end.position(.5F)));
                int added=HandRenderProbe.capture(player,effect,feet.add(5,2.4,6),feet.add(1.5,1,1),"hand-"+test+".png",OUTPUT,.5F);
                if(added<20)throw new IllegalStateException("Entity beam invisible");handCaptures.add(added);
            }
            if(error>1e-6)throw new IllegalStateException("Beam does not meet entity endpoints: "+error);
            effect.setPaused(true);SceneRenderProbe.render(effect,"paused-a.png",feet.add(5,2,6),feet.add(1.5,1,1),.1F,OUTPUT);SceneRenderProbe.render(effect,"paused-b.png",feet.add(5,2,6),feet.add(1.5,1,1),.9F,OUTPUT);
            if(!Arrays.equals(pixels("paused-a.png"),pixels("paused-b.png")))throw new IllegalStateException("Paused beam moved");effect.setPaused(false);
            target.discard();VdfRuntimeManager.INSTANCE.tick(.05);if(handle.isAlive())throw new IllegalStateException("Removed endpoint did not stop beam");
            var ended=new VdfInstance(VdfLoader.load(text("beam_points_fixed")),Vec3.ZERO,new Vec3(0,0,1),Map.of(),1);ended.tick(12.1);if(!ended.isFinished())throw new IllegalStateException("Beam lifetime did not finish");
            report.put("definitions",registry.definitions().size());report.put("captures",captures);report.put("distinctSubtickImages",images.size());report.put("renderDoesNotAdvanceCore",true);
            report.put("entityHandPixels",handCaptures);report.put("maximumEndpointError",error);report.put("lostTargetStopsBeam",true);report.put("pauseFreezesBeam",true);report.put("lifecycleComplete",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Point beam probe failed",failure);}
        finally{VdfRuntimeManager.INSTANCE.stopAll();if(player!=null)player.discard();if(target!=null)target.discard();}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save point beam report",error);}
        VdfRunRenderMod.LOGGER.info("POINT_BEAM_PROBE {}",report);mc.stop();
    }
    private static void place(RemotePlayer player,Vec3 at,Vec3 before,float yaw){player.setPos(at);player.xOld=player.xo=before.x;player.yOld=player.yo=before.y;player.zOld=player.zo=before.z;player.setYRot(yaw);player.yRotO=player.yBodyRot=player.yBodyRotO=player.yHeadRot=player.yHeadRotO=yaw;player.setXRot(0);player.xRotO=0;player.tickCount=41;}
    private static String text(String name)throws Exception{return Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}}
}
