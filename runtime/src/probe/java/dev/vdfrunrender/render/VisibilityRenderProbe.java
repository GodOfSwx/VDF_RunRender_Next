package dev.vdfrunrender.render;

import com.google.gson.*;
import dev.vdfrunrender.VdfRunRenderMod;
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

/** Private real-OpenGL pixel comparisons. Never included in normal launches or the runtime jar. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class VisibilityRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/visibility-probe");
    private static int ticks;private static boolean done;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.visibilityProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    private static int[] pixels(String name)throws Exception{try(var in=Files.newInputStream(OUTPUT.resolve(name));var image=com.mojang.blaze3d.platform.NativeImage.read(in)){return image.getPixelsRGBA();}}
    private static int compare(VdfInstance e,String name,Vec3 eye,Vec3 target,float fraction)throws Exception{
        String state=e.core().exportCheckpointJson();
        int before=SceneRenderProbe.renderVisible(e,name+"-off.png",eye,target,fraction,OUTPUT,false);
        int after=SceneRenderProbe.renderVisible(e,name+"-on.png",eye,target,fraction,OUTPUT,true);
        if(before!=after||!Arrays.equals(pixels(name+"-off.png"),pixels(name+"-on.png")))throw new IllegalStateException("Culling changed visible pixels: "+name);
        if(!state.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Rendering advanced Core: "+name);
        return before;
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.visibilityProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var captures=new ArrayList<Map<String,Object>>();int total=0;
            for(String name:List.of("orb_energy","orb_aura_moving","beam_3d","beam_billboard","beam_points_moving","lightning_strike","force_499_small","texture_smoke","trail_orbit","projectile_arc_sparks","explosion_burst")){
                var d=registry.definitions().get(ResourceLocation.parse("vdfrunrender:audit/"+name));
                var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
                int age=name.equals("explosion_burst")?3:name.equals("lightning_strike")?4:29;
                for(int i=0;i<age;i++)e.tick(.05);e.prepareRender(.37F);if(e.pointBeam!=null)PointBeam.sample(e,.37F,e.pointBeam);
                var bounds=new RenderBounds();bounds.sample(e,.37F);if(bounds.empty)throw new IllegalStateException("Empty probe effect "+name);
                Vec3 center=new Vec3((bounds.minX+bounds.maxX)*.5,(bounds.minY+bounds.maxY)*.5,(bounds.minZ+bounds.maxZ)*.5);
                for(int view=0;view<3;view++){
                    Vec3 eye=view==1?center.add(10,1,0):center.add(0,1,10),target=view==2?center.add(9,0,0):center;
                    int count=compare(e,name+"-"+view,eye,target,.37F);total+=count;
                    captures.add(Map.of("scene",name,"view",view,"pixels",count,"selected",SceneRenderProbe.visibility().stats().drawn()));
                }
            }
            if(total<1000)throw new IllegalStateException("Insufficient visible reference pixels");
            var d=registry.definitions().get(ResourceLocation.parse("vdfrunrender:audit/orb_energy"));
            var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<20;i++)e.tick(.05);
            SceneRenderProbe.renderVisible(e,"distance.png",new Vec3(0,0,300),Vec3.ZERO,1,OUTPUT,true);
            if(SceneRenderProbe.visibility().stats().distance()!=1||SceneRenderProbe.visibility().stats().drawn()!=0)throw new IllegalStateException("Far effect submitted");
            int behind=SceneRenderProbe.renderVisible(e,"behind.png",new Vec3(0,0,10),new Vec3(0,0,20),1,OUTPUT,true);
            if(behind!=0||SceneRenderProbe.visibility().stats().frustum()!=1)throw new IllegalStateException("Behind-camera effect submitted");
            var reference=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<20;i++)reference.tick(.05);
            for(int tick=0;tick<30;tick++){
                e.tick(.05);reference.tick(.05);
                SceneRenderProbe.renderVisible(e,"hidden-running.png",new Vec3(0,0,10),new Vec3(0,0,20),.65F,OUTPUT,true);
            }
            if(!e.core().exportCheckpointJson().equals(reference.core().exportCheckpointJson()))throw new IllegalStateException("Culled effect lost time");
            compare(e,"reentry",new Vec3(0,.5,4),Vec3.ZERO,1);
            e.setPaused(true);compare(e,"paused",new Vec3(0,.5,4),Vec3.ZERO,.1F);
            report.put("captures",captures);report.put("pixelIdenticalComparisons",captures.size()+2);report.put("distanceRejected",true);report.put("frustumRejected",true);report.put("hiddenSimulationMatchesReference",true);report.put("glErrors",0);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Visibility probe failed",failure);}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save visibility probe",failure);}
        VdfRunRenderMod.LOGGER.info("VISIBILITY_PROBE {}",report);mc.stop();
    }
}
