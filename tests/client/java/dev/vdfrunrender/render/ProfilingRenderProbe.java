package dev.vdfrunrender.render;

import com.google.gson.*;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.client.VdfRunRenderClient;
import dev.vdfrunrender.diagnostics.VfxProfiler;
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

/** Private actual-renderer telemetry/pixel regression. Not a GPU timer or an FPS benchmark. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ProfilingRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/profiling-probe");
    private static int ticks;private static boolean done;
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        if(!Boolean.getBoolean("vdfrunrender.profilingProbe"))return;var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(mc.player!=null){ticks++;if(ticks==1)VdfRunRenderClient.profiler().setEnabled(true);}
    }
    private static int[] pixels(String name)throws Exception{try(var in=Files.newInputStream(OUTPUT.resolve(name));var image=com.mojang.blaze3d.platform.NativeImage.read(in)){return image.getPixelsRGBA();}}
    private static VdfInstance effect(String name,int ticks){var d=VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(ResourceLocation.parse("vdfrunrender:audit/"+name));var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<ticks;i++)e.tick(.05);return e;}
    private static VfxProfiler.Snapshot compare(VdfInstance e,String name,Vec3 eye,Vec3 target)throws Exception{
        String checkpoint=e.core().exportCheckpointJson();var p=SceneRenderProbe.profiler();p.setEnabled(false);
        int off=SceneRenderProbe.renderVisible(e,name+"-off.png",eye,target,.37F,OUTPUT,true);p.setEnabled(true);
        int on=SceneRenderProbe.renderVisible(e,name+"-on.png",eye,target,.37F,OUTPUT,true);
        if(off!=on||!Arrays.equals(pixels(name+"-off.png"),pixels(name+"-on.png")))throw new IllegalStateException("Profiling changed pixels "+name);
        if(!checkpoint.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Profiling changed Core "+name);
        var s=p.snapshot();for(var stage:List.of(VfxProfiler.Stage.PREPARE,VfxProfiler.Stage.SUBMIT,VfxProfiler.Stage.FLUSH,VfxProfiler.Stage.RENDER))if(s.timings().get(stage).samples()!=1)throw new IllegalStateException("Missing frame sample "+stage);
        if(s.frame().failed()||s.frame().active()!=1)throw new IllegalStateException("Invalid frame stats "+name);
        return s;
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.profilingProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var client=VdfRunRenderClient.profiler().snapshot();
            if(client.timings().get(VfxProfiler.Stage.LOCAL_TICK).samples()==0||client.timings().get(VfxProfiler.Stage.NETWORK_TICK).samples()==0||client.timings().get(VfxProfiler.Stage.RENDER).samples()==0)throw new IllegalStateException("Client tick/render events were not instrumented");
            report.put("clientEventSamples",client.timings());
            var captures=new ArrayList<Map<String,Object>>();int visibleTotal=0;
            for(String name:List.of("texture_halo","texture_smoke","flipbook_loop","beam_3d","beam_billboard","beam_points_moving","orb_energy","orb_aura_moving","lightning_strike","trail_orbit","projectile_arc_sparks","explosion_burst")){
                var e=effect(name,name.equals("explosion_burst")?3:name.equals("lightning_strike")?4:29);
                e.prepareRender(.37F);if(e.pointBeam!=null)PointBeam.sample(e,.37F,e.pointBeam);var bounds=new RenderBounds();bounds.sample(e,.37F);
                if(bounds.empty)throw new IllegalStateException("Empty fixture "+name);var center=new Vec3((bounds.minX+bounds.maxX)*.5,(bounds.minY+bounds.maxY)*.5,(bounds.minZ+bounds.maxZ)*.5);
                for(int view=0;view<2;view++){
                    var eye=view==0?center.add(0,1,8):center.add(8,1,0);var s=compare(e,name+"-"+view,eye,center);var f=s.frame();
                    if(f.selected()!=1||f.vertices()==0)throw new IllegalStateException("Missing submitted vertices "+name);
                    if(f.submittedParticles()>f.liveParticles()||f.vertices()<f.submittedParticles()*4)throw new IllegalStateException("Invalid particle accounting "+name);
                    if(name.equals("texture_halo")&&(f.vertices()!=4||f.submittedComponents()!=1||f.submittedParticles()!=0))throw new IllegalStateException("Single quad was not counted exactly");
                    if(name.equals("beam_3d")&&(f.vertices()!=576||f.submittedComponents()!=2))throw new IllegalStateException("Hull vertices were not counted exactly");
                    if(name.equals("flipbook_loop")&&(f.submittedParticles()==0||f.vertices()!=f.submittedParticles()*8))throw new IllegalStateException("Blended flipbook vertices were not counted exactly");
                    if(name.equals("trail_orbit")&&(f.submittedRibbons()==0||f.storedRibbonPoints()==0))throw new IllegalStateException("Ribbon accounting missing");
                    captures.add(Map.of("scene",name,"view",view,"frame",f,"cpu",s.timings()));visibleTotal+=f.vertices();
                }
            }
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);var wire=compare(effect("texture_halo",29),"wire",new Vec3(0,1,5),Vec3.ZERO);
            if(wire.frame().vertices()!=8)throw new IllegalStateException("Wire edges not counted exactly");VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            var p=SceneRenderProbe.profiler();p.reset();var e=effect("orb_energy",29);
            SceneRenderProbe.renderVisible(e,"culled.png",new Vec3(0,0,300),Vec3.ZERO,1,OUTPUT,true);var far=p.snapshot().frame();
            if(far.distanceCulled()!=1||far.vertices()!=0||far.submittedParticles()!=0||far.flushCalls()!=0)throw new IllegalStateException("Culled geometry counted as submitted");
            p.reset();e.setPaused(true);compare(e,"paused",new Vec3(0,1,5),Vec3.ZERO);
            report.put("pixelIdenticalComparisons",captures.size()+2);report.put("captures",captures);report.put("culledFrame",far);report.put("exactQuadHullFlipbookWireCounts",true);report.put("coreUnchanged",true);report.put("glErrors",0);report.put("success",visibleTotal>0);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Profiling probe failed",failure);}
        finally{VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);VdfRunRenderClient.profiler().setEnabled(false);}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save profiling probe",failure);}
        VdfRunRenderMod.LOGGER.info("PROFILING_PROBE success={}",report.get("success"));mc.stop();
    }
}
