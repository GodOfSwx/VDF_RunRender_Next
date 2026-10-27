package dev.vdfrunrender.render;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.client.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;

/** Native ribbons in a real client/world, including an animated physical hand and teleport. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class TrailRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/trail-probe");
    private static int ticks;private static boolean done;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.trailProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.trailProbe")||done||ticks<20)return;var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||mc.getOverlay()!=null)return;done=true;
        var report=new LinkedHashMap<String,Object>();RemotePlayer player=null;
        try{
            Files.createDirectories(OUTPUT);String base="../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/";
            String orbit=Files.readString(Path.of(base+"trail_orbit.vdf.json")),hand=Files.readString(Path.of(base+"trail_hand.vdf.json"));
            int front=SceneRenderProbe.render(orbit,"orbit-front.png",new Vec3(0,1,5),Vec3.ZERO,2,OUTPUT);
            int side=SceneRenderProbe.render(orbit,"orbit-side.png",new Vec3(4,1,1),Vec3.ZERO,2,OUTPUT);
            int still=SceneRenderProbe.render(hand,"stationary.png",new Vec3(0,1,5),Vec3.ZERO,2,OUTPUT);
            if(front<500||side<500||still!=0)throw new IllegalStateException("Ribbon images invalid "+front+" "+side+" "+still);
            report.put("orbitFrontPixels",front);report.put("orbitSidePixels",side);report.put("stationaryPixels",still);
            player=new RemotePlayer(mc.level,new GameProfile(new UUID(0,17),"TrailProbe"));player.setId(-2145000000);mc.level.addEntity(player);
            var feet=mc.player.position().add(2,0,0);pose(player,feet,0);
            var target=new EntityAttachmentTarget(player,VdfAttachmentTransform.IDENTITY,0,AttachmentPoint.RIGHT_HAND,AttachmentOrientation.KEEP_INITIAL);
            var effect=new VdfInstance(VdfLoader.load(hand),Objects.requireNonNull(target.position()),new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
            var captures=new ArrayList<Integer>();
            for(int tick=1;tick<=60;tick++){
                pose(player,feet,tick);effect.tick(.05);
                if(tick==30||tick==43||tick==59){int pixels=HandRenderProbe.capture(player,effect,feet.add(3,2,5),feet.add(0,1,0),"hand-"+tick+".png",OUTPUT,.5F);if(pixels<10)throw new IllegalStateException("Hand ribbon invisible "+tick);captures.add(pixels);}
            }
            int before=effect.ribbons.channels().getFirst().storedPoints();String checkpoint=effect.core().exportCheckpointJson();
            for(int i=0;i<3;i++)HandRenderProbe.capture(player,effect,feet.add(3,2,5),feet.add(0,1,0),"fraction-"+i+".png",OUTPUT,i/3F);
            if(before!=effect.ribbons.channels().getFirst().storedPoints()||!checkpoint.equals(effect.core().exportCheckpointJson()))throw new IllegalStateException("Rendering advanced ribbon/Core history");
            report.put("handCapturePixels",captures);report.put("storedPointsPerLayer",before);report.put("renderingDoesNotAdvanceHistory",true);
            player.xOld=player.xo=player.getX();player.yOld=player.yo=player.getY();player.zOld=player.zo=player.getZ();player.setPos(player.position().add(100,0,0));effect.tick(.05);
            int teleported=HandRenderProbe.capture(player,effect,feet.add(103,2,5),feet.add(100,1,0),"teleport.png",OUTPUT,1);
            if(effect.ribbons.channels().getFirst().storedPoints()>1||teleported!=0)throw new IllegalStateException("Teleport drew a ribbon bridge");
            report.put("teleportPixels",teleported);
            player.discard();effect.tick(.05);if(!effect.isFinished()||effect.ribbons.hasTail())throw new IllegalStateException("Removed owner left ribbon alive");report.put("removedOwnerStopsTrail",true);
            var lifecycle=new VdfInstance(VdfLoader.load(orbit),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<120;i++)lifecycle.tick(.1);boolean tail=!lifecycle.isFinished();for(int i=0;i<10;i++)lifecycle.tick(.1);if(!tail||!lifecycle.isFinished())throw new IllegalStateException("Ribbon tail lifecycle invalid");
            report.put("tailOutlivesGraph",true);report.put("lifecycleComplete",true);report.put("definitions",VdfDefinitionRegistry.INSTANCE.snapshot().definitions().size());report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Trail probe failed",failure);}
        finally{if(player!=null&&!player.isRemoved())player.discard();}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Trail report failed",error);}
        VdfRunRenderMod.LOGGER.info("TRAIL_PROBE {}",report);mc.stop();
    }
    private static void pose(RemotePlayer p,Vec3 feet,int tick){
        p.xOld=p.xo=p.getX();p.yOld=p.yo=p.getY();p.zOld=p.zo=p.getZ();p.setPos(feet.add(.3*Math.sin(tick*.12),0,0));if(tick==0){p.xOld=p.xo=p.getX();p.yOld=p.yo=p.getY();p.zOld=p.zo=p.getZ();}
        p.yRotO=p.yBodyRotO=p.yHeadRotO=p.getYRot();float yaw=(float)(25*Math.sin(tick*.04));p.setYRot(yaw);p.yBodyRot=p.yHeadRot=yaw;p.xRotO=0;p.setXRot(0);p.tickCount=tick;
        p.oAttackAnim=tick==0?0:((tick-1)%12)/12F;p.attackAnim=(tick%12)/12F;p.swingingArm=InteractionHand.MAIN_HAND;p.swinging=true;p.walkAnimation.update(.45F,1);
    }
}
