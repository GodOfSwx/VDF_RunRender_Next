package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.platform.NativeImage;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;

/** Private Core flight/arrival and real GPU/API probe, excluded from normal runs and jars. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ProjectileRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/projectile-probe");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.projectileProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.projectileProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var captures=new ArrayList<Map<String,Object>>();var eye=new Vec3(7,3,11);var look=new Vec3(0,.3,4);
            for(String name:List.of("projectile_sparks","projectile_explosion"))for(double time:new double[]{.15,.55,.90,1.015,1.08,1.22,1.45,1.9,2.6,3.5}) {
                String file=name+"-"+time+".png";int visible=SceneRenderProbe.render(text(name),file,eye,look,time,OUTPUT);
                // The flash is almost transparent at 1.22s; require a clear image during flight/early impact only.
                if(time<1.1&&visible<15)throw new IllegalStateException("Missing flight/impact: "+file+" pixels="+visible);
                if(time==3.5&&visible!=0)throw new IllegalStateException("Unfinished chain: "+file);
                captures.add(Map.of("name",name,"time",time,"pixels",visible));
            }
            var shot=new VdfInstance(FlightDocuments.load(text("projectile_sparks")),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<10;i++)shot.tick(.05);
            String checkpoint=shot.core().exportCheckpointJson();int points=shot.ribbons.channels().get(0).storedPoints();var images=new HashSet<Integer>();
            for(int i=0;i<4;i++){String file="flight-partial-"+i+".png";SceneRenderProbe.render(shot,file,eye,look,i/3F,OUTPUT);images.add(Arrays.hashCode(pixels(file)));}
            if(images.size()!=4||!checkpoint.equals(shot.core().exportCheckpointJson())||points!=shot.ribbons.channels().get(0).storedPoints())throw new IllegalStateException("Subtick flight frozen or rendering changes simulation/history");
            int index=0;for(var camera:List.of(new Vec3(-5,2,4),new Vec3(4,6,4),new Vec3(0,0,12))) {
                int visible=SceneRenderProbe.render(shot,"flight-view-"+index+++".png",camera,new Vec3(0,0,4),.5F,OUTPUT);if(visible<15)throw new IllegalStateException("Missing projectile from another view");
            }
            VdfRuntimeManager.INSTANCE.stopAll();double maximumError=0;var durations=new ArrayList<Double>();
            for(double speed:new double[]{2,8,80}) {
                var source=VfxPlayback.pointOnEntity(mc.player,AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY).position(1);
                var target=source.add(-4,3,8);var request=new ProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_sparks"),source,target,speed,499);
                var handle=VfxPlayback.playProjectile(request);var instance=VdfRuntimeManager.INSTANCE.active().get(0);
                VdfRuntimeManager.INSTANCE.tick(request.travelSeconds()*.5);if(!"flight".equals(instance.current.phaseId)||instance.isAttached())throw new IllegalStateException("Flight not detached from source");
                handle.pause();double time=instance.core().effectTimeSeconds();VdfRuntimeManager.INSTANCE.tick(5);if(time!=instance.core().effectTimeSeconds())throw new IllegalStateException("Paused flight arrived");handle.resume();
                VdfRuntimeManager.INSTANCE.tick(request.travelSeconds()*.5+.02);if(!"impact".equals(instance.current.phaseId)||instance.current.phaseVisit!=1)throw new IllegalStateException("Arrival not exactly once");
                var anchor=instance.core().snapshot().phaseAnchor();maximumError=Math.max(maximumError,new Vec3(anchor.x(),anchor.y(),anchor.z()).distanceTo(target));durations.add(request.travelSeconds());
                handle.pause();SceneRenderProbe.render(instance,"paused-a.png",target.add(3,2,4),target,.1F,OUTPUT);SceneRenderProbe.render(instance,"paused-b.png",target.add(3,2,4),target,.9F,OUTPUT);
                if(!Arrays.equals(pixels("paused-a.png"),pixels("paused-b.png")))throw new IllegalStateException("Paused impact changed with fraction");handle.resume();
                VdfRuntimeManager.INSTANCE.tick(3);if(handle.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("Arrival particles leaked");
            }
            if(maximumError>1e-6)throw new IllegalStateException("Impact misses target: "+maximumError);
            var cancel=VfxPlayback.playProjectile(new ProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_explosion"),Vec3.ZERO,new Vec3(0,0,8),8));
            VdfRuntimeManager.INSTANCE.tick(.4);VdfRuntimeManager.INSTANCE.stopAll();VdfRuntimeManager.INSTANCE.tick(3);
            if(cancel.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("StopAll left a pending impact");
            report.put("definitions",registry.definitions().size());report.put("captures",captures);report.put("distinctFlightSubtickImages",images.size());report.put("renderDoesNotAdvanceCoreOrRibbon",true);
            report.put("publicApiLaunchFromHand",true);report.put("travelSecondsForSpeeds2_8_80",durations);report.put("maximumArrivalAnchorError",maximumError);report.put("arrivalExactlyOnce",true);
            report.put("pauseFreezesFlightAndImpact",true);report.put("stopAllCancelsPendingImpact",true);report.put("lifecycleComplete",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Projectile probe failed",failure);}
        finally{VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save projectile report",error);}
        VdfRunRenderMod.LOGGER.info("PROJECTILE_PROBE {}",report);mc.stop();
    }
    private static String text(String name)throws Exception{return FlightDocuments.resolve(Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}}
}
