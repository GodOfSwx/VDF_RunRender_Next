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

/** Private paired GPU captures of the refactor and public unified A/B playback. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class SharedFlightRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/shared-flight-probe");
    private static final List<String> PRESETS=List.of("projectile_sparks","projectile_explosion","projectile_arc_sparks","projectile_arc_explosion","motion_spiral","motion_helix","motion_zigzag","motion_zigzag_smooth");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){if(Boolean.getBoolean("vdfrunrender.sharedFlightProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.sharedFlightProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());var pairs=new ArrayList<Map<String,Object>>();int maximumDifference=0;
            for(String name:PRESETS){
                String before=Files.readString(Path.of("../runtime/src/test/resources/flight-baseline/"+name+".vdf.json"));String after=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
                var d=FlightDocuments.load(after);var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);double duration=e.core().componentLifetimeSeconds("head");
                for(double time:new double[]{.5,duration+.08}){
                    String prefix=name+"-"+String.format(Locale.ROOT,"%.4f",time);var eye=new Vec3(5,3,10);var target=new Vec3(-.3,0,4);
                    int visible=SceneRenderProbe.render(after,prefix+"-after.png",eye,target,time,OUTPUT);SceneRenderProbe.render(before,prefix+"-before.png",eye,target,time,OUTPUT);
                    int[] a=pixels(prefix+"-before.png"),b=pixels(prefix+"-after.png");int changed=0;for(int i=0;i<a.length;i++)if(a[i]!=b[i])changed++;
                    maximumDifference=Math.max(maximumDifference,changed);if(changed>Math.max(32,visible*.01))throw new IllegalStateException("Refactor changes visual: "+prefix+" "+changed+" pixels");
                    pairs.add(Map.of("name",name,"time",time,"afterVisiblePixels",visible,"changedPixels",changed));
                }
            }
            VdfRuntimeManager.INSTANCE.stopAll();double endpointError=0;var api=new ArrayList<Map<String,Object>>();
            var kinds=List.of(FlightMotion.straight(),FlightMotion.arc(3),FlightMotion.helix(.75,3),FlightMotion.spiral(.75,3),FlightMotion.zigzag(.8,7),FlightMotion.smoothZigzag(.8,7));
            for(boolean explosion:new boolean[]{false,true})for(int kind=0;kind<kinds.size();kind++){
                var from=VfxPlayback.pointOnEntity(mc.player,AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY).position(1);var to=from.add(-4,3,8);
                var style=ResourceLocation.parse("vdfrunrender:audit/projectile_"+(explosion?"explosion":"sparks"));var request=new MovingEffectRequest(style,from,to,8,kinds.get(kind),499);
                var handle=VfxPlayback.playMoving(request);var effect=VdfRuntimeManager.INSTANCE.active().get(0);double duration=effect.core().componentLifetimeSeconds("head");
                if(head(effect,1).distanceTo(from)>1e-7||effect.isAttached()||effect.core().resolvedPath("flight").hasDynamicControlPoints())throw new IllegalStateException("Invalid prepared launch");
                for(int i=0;i<(int)(duration*.5/.05);i++)VdfRuntimeManager.INSTANCE.tick(.05);
                String prefix="api-"+(explosion?"explosion":"sparks")+"-"+kind;
                int visible=SceneRenderProbe.render(effect,prefix+"-flight.png",from.add(5,3,11),from.add(-2,1,4),.5F,OUTPUT);if(visible<15)throw new IllegalStateException("Unified path invisible");
                String checkpoint=effect.core().exportCheckpointJson();int count=effect.ribbons.channels().get(0).storedPoints();
                SceneRenderProbe.render(effect,prefix+"-partial-a.png",from.add(5,3,11),from.add(-2,1,4),.1F,OUTPUT);SceneRenderProbe.render(effect,prefix+"-partial-b.png",from.add(5,3,11),from.add(-2,1,4),.9F,OUTPUT);
                if(!checkpoint.equals(effect.core().exportCheckpointJson())||count!=effect.ribbons.channels().get(0).storedPoints())throw new IllegalStateException("Render mutates simulation/history");
                handle.pause();double time=effect.core().effectTimeSeconds();VdfRuntimeManager.INSTANCE.tick(5);if(time!=effect.core().effectTimeSeconds())throw new IllegalStateException("Paused flight arrived");handle.resume();
                VdfRuntimeManager.INSTANCE.tick(duration-effect.core().effectTimeSeconds()+.08);if(!"impact".equals(effect.current.phaseId)||effect.current.phaseVisit!=1)throw new IllegalStateException("Missing single arrival");
                var anchor=effect.core().snapshot().phaseAnchor();endpointError=Math.max(endpointError,new Vec3(anchor.x(),anchor.y(),anchor.z()).distanceTo(to));
                int impact=SceneRenderProbe.render(effect,prefix+"-impact.png",to.add(3,2,4),to,1,OUTPUT);if(impact<15)throw new IllegalStateException("Impact invisible");
                handle.pause();SceneRenderProbe.render(effect,prefix+"-paused-a.png",to.add(3,2,4),to,.1F,OUTPUT);SceneRenderProbe.render(effect,prefix+"-paused-b.png",to.add(3,2,4),to,.9F,OUTPUT);
                if(!Arrays.equals(pixels(prefix+"-paused-a.png"),pixels(prefix+"-paused-b.png")))throw new IllegalStateException("Paused impact changed");handle.resume();
                VdfRuntimeManager.INSTANCE.tick(3);if(handle.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("Lifetime leaked");
                api.add(Map.of("explosion",explosion,"motion",kinds.get(kind).toString(),"flightSeconds",duration,"flightPixels",visible,"impactPixels",impact));
            }
            if(endpointError>1e-6)throw new IllegalStateException("A/B endpoint error "+endpointError);
            var cancel=VfxPlayback.playMoving(new MovingEffectRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_sparks"),Vec3.ZERO,new Vec3(0,0,8),8,FlightMotion.spiral(.75,3)));
            VdfRuntimeManager.INSTANCE.tick(.2);VdfRuntimeManager.INSTANCE.stopAll();VdfRuntimeManager.INSTANCE.tick(10);if(cancel.isAlive()||VdfRuntimeManager.INSTANCE.activeCount()!=0)throw new IllegalStateException("StopAll leaves pending arrival");
            report.put("definitions",registry.definitions().size());report.put("beforeAfterPairs",pairs);report.put("maximumChangedPixels",maximumDifference);report.put("publicUnifiedApi",api);report.put("maximumEndpointError",endpointError);report.put("renderDoesNotAdvanceCoreOrRibbon",true);report.put("pauseAndStopAll",true);report.put("lifecycleComplete",true);report.put("success",true);
        }catch(Throwable error){report.put("success",false);report.put("failure",error.toString());VdfRunRenderMod.LOGGER.error("Shared flight probe failed",error);}
        finally{VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save shared flight report",error);}
        VdfRunRenderMod.LOGGER.info("SHARED_FLIGHT_PROBE {}",report);mc.stop();
    }
    private static Vec3 head(VdfInstance e,float f){e.prepareRender(f);for(int row=0;row<e.current.count;row++)if("head".equals(e.current.ids[row])){e.sampleComponent(row,f);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new IllegalStateException("No head");}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}}
}
