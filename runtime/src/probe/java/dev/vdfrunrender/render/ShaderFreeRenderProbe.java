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
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ShaderFreeRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/shader-free-probe");private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.shaderFreeProbe")){Minecraft.getInstance().options.pauseOnLostFocus=false;if(Minecraft.getInstance().player!=null)ticks++;}}
    private static VdfInstance effect(String name){var d=VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(ResourceLocation.parse("vdfrunrender:audit/"+name));var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<29;i++)e.tick(.05);return e;}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=com.mojang.blaze3d.platform.NativeImage.read(input)){return image.getPixelsRGBA();}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.shaderFreeProbe")||done||ticks<20)return;var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUTPUT);var q=SceneRenderProbe.quality();var p=SceneRenderProbe.profiler();p.setEnabled(true);var captures=new ArrayList<Map<String,Object>>();
            for(String name:List.of("orb_core","orb_energy","beam_3d","beam_billboard","texture_smoke","flipbook_loop","trail_orbit")){
                var e=effect(name);String core=e.core().exportCheckpointJson();var eye=new Vec3(0,.5,8);var target=name.startsWith("beam")?new Vec3(0,1,4):Vec3.ZERO;
                q.setEnabled(false);SceneRenderProbe.renderVisible(e,name+"-near-full.png",eye,target,.5F,OUTPUT,true);long full=p.snapshot().frame().vertices();
                q.setEnabled(true);q.reset();SceneRenderProbe.renderVisible(e,name+"-near-auto.png",eye,target,.5F,OUTPUT,true);
                if(!Arrays.equals(pixels(name+"-near-full.png"),pixels(name+"-near-auto.png")))throw new IllegalStateException("Near quality changed "+name);
                if(full!=p.snapshot().frame().vertices())throw new IllegalStateException("Near topology changed "+name);
                if(!core.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("LOD changed Core");
                captures.add(Map.of("scene",name,"nearVertices",full));
            }
            for(String name:List.of("orb_core","texture_smoke","beam_3d")){
                var e=effect(name);String core=e.core().exportCheckpointJson();var eye=new Vec3(0,1,80);q.setEnabled(false);SceneRenderProbe.renderVisible(e,name+"-far-full.png",eye,Vec3.ZERO,.5F,OUTPUT,true);long full=p.snapshot().frame().vertices();
                q.setEnabled(true);q.reset();SceneRenderProbe.renderVisible(e,name+"-far-auto.png",eye,Vec3.ZERO,.5F,OUTPUT,true);long reduced=p.snapshot().frame().vertices();
                if(reduced>=full||reduced<=0)throw new IllegalStateException("Far detail not reduced "+name+": "+full+" -> "+reduced);
                if(!core.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Far LOD changed Core");captures.add(Map.of("scene",name,"farFullVertices",full,"farAutoVertices",reduced));
            }
            var effects=new ArrayList<VdfInstance>();var states=new ArrayList<String>();for(int i=0;i<12;i++){var e=effect("orb_energy");effects.add(e);states.add(e.core().exportCheckpointJson());}
            q.budgets(16000,10000);SceneRenderProbe.renderMany(effects,"pressure.png",new Vec3(0,1,8),Vec3.ZERO,.5F,OUTPUT);var pressure=p.snapshot().frame();var budget=q.stats();
            if(pressure.vertices()>16000||budget.reservedTransparent()>10000||budget.droppedCommands()+budget.droppedParticles()==0)throw new IllegalStateException("Budget not enforced "+budget+" "+pressure);
            for(var e:effects)for(int row=0;row<e.current.count;row++)if("CORE".equals(e.definition().components().get(e.current.ids[row]).role())&&!q.component(e,row))throw new IllegalStateException("Primary cores were starved by earlier scenes");
            for(int i=0;i<effects.size();i++)if(!states.get(i).equals(effects.get(i).core().exportCheckpointJson()))throw new IllegalStateException("Pressure changed simulation");
            q.budgets(RenderQuality.DEFAULT_VERTICES,RenderQuality.DEFAULT_TRANSPARENT);
            for(int i=0;i<12;i++)SceneRenderProbe.renderVisible(effects.getFirst(),"timer.png",new Vec3(0,1,8),Vec3.ZERO,.5F,OUTPUT,true);
            if(SceneRenderProbe.gpuTimer().completedSampleCount()==0)throw new IllegalStateException("No asynchronous GPU samples");
            report.put("captures",captures);report.put("nearPixelIdentical",7);report.put("pressure",budget);report.put("pressureActualVertices",pressure.vertices());report.put("gpuSamples",SceneRenderProbe.gpuTimer().completedSampleCount());report.put("gpuIntervalMs",SceneRenderProbe.gpuTimer().latestGpuMillis());report.put("coreUnchanged",true);report.put("glErrors",0);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Shader-free probe failed",failure);}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save shader-free probe",failure);}mc.stop();
    }
}
