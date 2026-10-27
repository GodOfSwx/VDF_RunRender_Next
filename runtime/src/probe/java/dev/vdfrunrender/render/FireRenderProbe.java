package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.NativeImage;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Opt-in title-screen fire capture; no worlds, gameplay fire or production postprocess. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class FireRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/fire-probe");
    private static boolean done;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.fireProbe")||done)return;
        var mc=Minecraft.getInstance();var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
        if(mc.getOverlay()!=null||snapshot.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);
            if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
            String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/fire_plume.vdf.json"));
            var e=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            for(int i=0;i<48;i++)e.tick(.05);
            var counts=new TreeMap<String,Integer>();int rising=0;
            for(int i=0;i<e.currentParticles.count;i++) {
                var p=e.currentParticles;counts.merge(p.componentIds[i],1,Integer::sum);
                if(p.velocityY[i]>0)rising++;
                if(!Double.isFinite(p.x[i]+p.y[i]+p.z[i]))throw new IllegalStateException("Non-finite fire particle");
            }
            if(!counts.keySet().equals(Set.of("embers","thin_smoke"))||e.currentParticles.count<20)throw new IllegalStateException("Missing ember/smoke layers: "+counts);
            report.put("particlesAt2_4s",e.currentParticles.count);report.put("particlesByLayer",counts);report.put("risingParticles",rising);
            int continuous=0;
            for(int row=0;row<e.current.count;row++)if(e.definition().components().get(e.current.ids[row]).emission().particleSimulation()==null&&e.current.emitted[row]==1)continuous++;
            if(continuous!=3)throw new IllegalStateException("Missing persistent flames: "+continuous);
            report.put("continuousFlameSheets",continuous);
            var captures=new ArrayList<Map<String,Object>>();
            for(var view:List.of(Map.entry("front",new Vec3(0,.3,4.5)),Map.entry("side",new Vec3(4.5,.3,0)),Map.entry("back",new Vec3(-3,.3,-4)))) {
                int pixels=SceneRenderProbe.render(json,"fire_plume-"+view.getKey()+".png",view.getValue(),new Vec3(0,-.35,0),2.4,OUTPUT);
                if(pixels<500)throw new IllegalStateException("Fire invisible: "+view.getKey());
                captures.add(Map.of("view",view.getKey(),"visiblePixels",pixels));
            }
            var before=Path.of("../.tmp/fire-procedural-before-natural/fire_plume.vdf.json");
            if(Files.exists(before)) {
                SceneRenderProbe.render(Files.readString(before),"fire_before-natural.png",new Vec3(0,.3,4.5),new Vec3(0,-.35,0),2.4,OUTPUT);
                report.put("comparisonBeforeSaved",true);
            }
            SceneRenderProbe.render(json,"fire_plume-start.png",new Vec3(0,.3,4.5),new Vec3(0,-.35,0),.5,OUTPUT);
            SceneRenderProbe.render(json,"fire_plume-later.png",new Vec3(0,.3,4.5),new Vec3(0,-.35,0),3.2,OUTPUT);
            var digest=MessageDigest.getInstance("SHA-256");
            if(Arrays.equals(digest.digest(Files.readAllBytes(OUTPUT.resolve("fire_plume-front.png"))),digest.digest(Files.readAllBytes(OUTPUT.resolve("fire_plume-later.png")))))throw new IllegalStateException("Fire does not move");
            int warm=0,hot=0;
            try(var input=Files.newInputStream(OUTPUT.resolve("fire_plume-front.png"));var image=NativeImage.read(input)) {
                for(int pixel:image.getPixelsRGBA()) {
                    int r=pixel&255,g=(pixel>>>8)&255,b=(pixel>>>16)&255;
                    if(r>g+10&&g>b+5)warm++;
                    if(r>180&&g>150&&b>45)hot++;
                }
            }
            if(warm<300||hot<5)throw new IllegalStateException("Flame lacks orange body/hot core: "+warm+"/"+hot);
            var oldCards=Path.of("../.tmp/fire-before-continuous-flow/fire_plume.vdf.json");
            var currentMotion=motion(json,"flow");report.put("motion60fps",currentMotion);
            if(Files.exists(oldCards))report.put("previousCards60fps",motion(Files.readString(oldCards),"cards"));
            for(int i=0;i<28;i++)e.tick(.5);if(!e.isFinished())throw new IllegalStateException("Fire lifecycle did not end");
            report.put("definitions",snapshot.definitions().size());report.put("captures",captures);report.put("warmPixels",warm);report.put("hotPixels",hot);report.put("lifecycleComplete",true);report.put("success",true);
        } catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Fire probe failed",failure);}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write fire report",failure);}
        VdfRunRenderMod.LOGGER.info("FIRE_PROBE {}",report);mc.stop();
    }
    private static Map<String,Object> motion(String json,String prefix)throws Exception {
        int[] previous=null;double max=0,total=0;int frames=16;
        for(int frame=0;frame<frames;frame++) {
            String name="fire_"+prefix+"-"+String.format("%02d",frame)+".png";
            SceneRenderProbe.render(json,name,new Vec3(0,.3,4.5),new Vec3(0,-.35,0),2.4+frame/60.0,OUTPUT);
            try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)) {
                int[] pixels=image.getPixelsRGBA();
                if(previous!=null) {
                    long difference=0;for(int i=0;i<pixels.length;i++)for(int shift:new int[]{0,8,16})difference+=Math.abs(((pixels[i]>>>shift)&255)-((previous[i]>>>shift)&255));
                    double average=(double)difference/(pixels.length*3);total+=average;max=Math.max(max,average);
                }
                previous=pixels;
            }
        }
        return Map.of("frames",frames,"fps",60,"meanFrameChange",total/(frames-1),"maximumFrameChange",max);
    }

}
