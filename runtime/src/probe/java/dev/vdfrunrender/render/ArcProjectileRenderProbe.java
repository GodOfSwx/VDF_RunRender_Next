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

/** Private GPU/API arc capture; never runs in the normal client or enters its JAR. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ArcProjectileRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/arc-projectile-probe");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.arcProjectileProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.arcProjectileProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            double duration=ArcProjectileRequest.length(8,3)/8;var captures=new ArrayList<Map<String,Object>>();var eye=new Vec3(6,4,10);var look=new Vec3(0,1.5,4);
            for(String name:List.of("projectile_arc_sparks","projectile_arc_explosion"))for(double time:new double[]{.2,duration*.4,duration*.5,duration*.8,duration+.015,duration+.08,duration+.35,duration+.9,duration+2.5}) {
                String file=name+"-"+String.format(Locale.ROOT,"%.4f",time)+".png";int visible=SceneRenderProbe.render(text(name),file,eye,look,time,OUTPUT);
                if(time<duration+.1&&visible<15)throw new IllegalStateException("Missing arc/impact: "+file+" pixels="+visible);
                if(time==duration+2.5&&visible!=0)throw new IllegalStateException("Unfinished chain: "+file);
                captures.add(Map.of("name",name,"time",time,"pixels",visible));
            }
            var shot=new VdfInstance(FlightDocuments.load(text("projectile_arc_sparks")),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<10;i++)shot.tick(.05);
            if(shot.definition().paths().get("flight").hasDynamicControlPoints())throw new IllegalStateException("Launch path not frozen for Core refinement");
            String checkpoint=shot.core().exportCheckpointJson();int points=shot.ribbons.channels().get(0).storedPoints();var images=new HashSet<Integer>();
            for(int i=0;i<4;i++){String file="arc-partial-"+i+".png";SceneRenderProbe.render(shot,file,eye,look,i/3F,OUTPUT);images.add(Arrays.hashCode(pixels(file)));}
            if(images.size()!=4||!checkpoint.equals(shot.core().exportCheckpointJson())||points!=shot.ribbons.channels().get(0).storedPoints())throw new IllegalStateException("Subtick arc frozen or rendering changes simulation/history");
            int index=0;for(var camera:List.of(new Vec3(-5,3,4),new Vec3(4,7,4),new Vec3(0,2,12))) {
                int visible=SceneRenderProbe.render(shot,"arc-view-"+index+++".png",camera,new Vec3(0,2,4),.5F,OUTPUT);if(visible<15)throw new IllegalStateException("Missing projectile from another view");
            }
            VdfRuntimeManager.INSTANCE.stopAll();double error=0,midpointError=0;var api=new ArrayList<Map<String,Object>>();
            for(double[] config:new double[][]{{4,0},{8,3},{16,6}}) {
                var source=VfxPlayback.pointOnEntity(mc.player,AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY).position(1);
                var target=source.add(-4,3,8);var request=new ArcProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_arc_sparks"),source,target,config[0],config[1],499);
                var handle=VfxPlayback.playArcProjectile(request);var instance=VdfRuntimeManager.INSTANCE.active().get(0);
                VdfRuntimeManager.INSTANCE.tick(request.travelSeconds()*.5);if(!"flight".equals(instance.current.phaseId)||instance.isAttached())throw new IllegalStateException("Flight not detached from source");
                var forward=target.subtract(source).normalize();var up=new Vec3(0,1,0).subtract(forward.scale(forward.y)).normalize();
                var expected=source.add(target.subtract(source).scale(.5)).add(up.scale(request.height()));var actual=head(instance);midpointError=Math.max(midpointError,expected.distanceTo(actual));
                String name="api-height-"+(int)config[1]+".png";int visible=SceneRenderProbe.render(instance,name,source.add(6,5,12),source.add(-2,3,4),1,OUTPUT);if(visible<15)throw new IllegalStateException("API arc invisible");
                handle.pause();double time=instance.core().effectTimeSeconds();VdfRuntimeManager.INSTANCE.tick(5);if(time!=instance.core().effectTimeSeconds())throw new IllegalStateException("Paused arc arrived");handle.resume();
                VdfRuntimeManager.INSTANCE.tick(request.travelSeconds()*.5+.02);if(!"impact".equals(instance.current.phaseId)||instance.current.phaseVisit!=1)throw new IllegalStateException("Arrival not exactly once");
                var anchor=instance.core().snapshot().phaseAnchor();error=Math.max(error,new Vec3(anchor.x(),anchor.y(),anchor.z()).distanceTo(target));
                handle.pause();SceneRenderProbe.render(instance,"paused-a.png",target.add(3,2,4),target,.1F,OUTPUT);SceneRenderProbe.render(instance,"paused-b.png",target.add(3,2,4),target,.9F,OUTPUT);
                if(!Arrays.equals(pixels("paused-a.png"),pixels("paused-b.png")))throw new IllegalStateException("Paused impact changed with fraction");handle.resume();
                api.add(Map.of("speed",config[0],"height",config[1],"pathLength",request.pathLength(),"travelSeconds",request.travelSeconds()));
                VdfRuntimeManager.INSTANCE.tick(3);if(handle.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("Arc arrival particles leaked");
            }
            if(error>1e-6||midpointError>1e-6)throw new IllegalStateException("Arc misses endpoint or midpoint: "+error+" / "+midpointError);
            var cancel=VfxPlayback.playArcProjectile(new ArcProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_arc_explosion"),Vec3.ZERO,new Vec3(0,0,8),8,3));
            VdfRuntimeManager.INSTANCE.tick(.4);VdfRuntimeManager.INSTANCE.stopAll();VdfRuntimeManager.INSTANCE.tick(3);
            if(cancel.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("StopAll left a pending arc impact");
            report.put("definitions",registry.definitions().size());report.put("defaultFlightSeconds",duration);report.put("captures",captures);report.put("distinctArcSubtickImages",images.size());report.put("renderDoesNotAdvanceCoreOrRibbon",true);
            report.put("launchPathFrozenForNativeCoreRefinement",true);report.put("publicApiLaunchFromHand",api);report.put("maximumArrivalAnchorError",error);report.put("maximumMidpointError",midpointError);report.put("arrivalExactlyOnce",true);
            report.put("pauseFreezesFlightAndImpact",true);report.put("stopAllCancelsPendingImpact",true);report.put("lifecycleComplete",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Arc projectile probe failed",failure);}
        finally{VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save arc report",error);}
        VdfRunRenderMod.LOGGER.info("ARC_PROJECTILE_PROBE {}",report);mc.stop();
    }
    private static Vec3 head(VdfInstance e){e.prepareRender(1);for(int row=0;row<e.current.count;row++)if("head".equals(e.current.ids[row])){e.sampleComponent(row,1);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new IllegalStateException("No head");}
    private static String text(String name)throws Exception{return FlightDocuments.resolve(Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}}
}
