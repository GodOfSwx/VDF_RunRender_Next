package dev.vdfrunrender.render;

import com.google.gson.*;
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
import java.util.*;

/** Title-screen captures of a particle/ribbon explosion assembled from existing runtime capabilities. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ExplosionBurstProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/explosion-burst-probe");
    private static final Vec3 EYE=new Vec3(0,1.2,4.5),TARGET=new Vec3(0,.9,0),LIGHT=new Vec3(.43,.47,.52),DARK=new Vec3(.04,.06,.09);
    private static boolean done;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.burstProbe")||done)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/explosion_burst.vdf.json"));
            var captures=new ArrayList<Map<String,Object>>();
            for(double time:new double[]{.04,.10,.18,.32,.55,.9,1.3,1.8}) {
                int lit=capture(effect(json,time),String.format(Locale.ROOT,"light-%.2f.png",time),EYE,1,LIGHT);
                int dark=capture(effect(json,time),String.format(Locale.ROOT,"dark-%.2f.png",time),EYE,1,DARK);
                captures.add(Map.of("time",time,"lightPixels",lit,"darkPixels",dark));
                if(time<1.5&&lit<80)throw new IllegalStateException("Explosion missing at "+time);
            }
            var only=JsonParser.parseString(json).getAsJsonObject();var components=new JsonArray();var ids=new JsonArray();
            for(var item:only.getAsJsonArray("components")){String id=item.getAsJsonObject().get("id").getAsString();if(id.equals("dark_smoke")||id.equals("soft_edge")){components.add(item);ids.add(id);}}
            only.add("components",components);only.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",ids);
            int smoke=capture(effect(only.toString(),.65),"smoke-only.png",EYE,1,LIGHT);if(smoke<300)throw new IllegalStateException("Soft smoke absent");
            var e=effect(json,.35);String state=e.core().exportCheckpointJson();var counts=new TreeMap<String,Integer>();double minZ=1e10,maxZ=-1e10;
            for(int i=0;i<e.currentParticles.count;i++) {
                var p=e.currentParticles;counts.merge(p.componentIds[i],1,Integer::sum);
                if(p.componentIds[i].equals("dark_smoke")){minZ=Math.min(minZ,p.z[i]);maxZ=Math.max(maxZ,p.z[i]);}
            }
            if(counts.getOrDefault("dark_smoke",0)<18||maxZ-minZ<.4)throw new IllegalStateException("Smoke lacks world-space spread");
            if(e.ribbons==null||e.ribbons.channels().size()!=7)throw new IllegalStateException("Missing spark trajectories");
            int history=e.ribbons.channels().stream().mapToInt(c->c.storedPoints()).sum();if(history<14)throw new IllegalStateException("Jet histories absent");
            var hashes=new HashSet<Integer>();int index=0;
            for(var eye:List.of(EYE,new Vec3(4.5,1.2,0),new Vec3(-3,1.7,-3))) {
                String name="view-"+index+++".png";capture(e,name,eye,.5F,LIGHT);hashes.add(Arrays.hashCode(pixels(name)));
            }
            if(hashes.size()!=3||!state.equals(e.core().exportCheckpointJson())||history!=e.ribbons.channels().stream().mapToInt(c->c.storedPoints()).sum())throw new IllegalStateException("Rendering changed history or Core");
            e.setPaused(true);e.tick(.4);capture(e,"paused-a.png",EYE,.1F,LIGHT);capture(e,"paused-b.png",EYE,.9F,LIGHT);
            if(!Arrays.equals(pixels("paused-a.png"),pixels("paused-b.png")))throw new IllegalStateException("Pause does not freeze the effect");
            e.setPaused(false);e.tick(2.2);if(!e.isFinished())throw new IllegalStateException("Explosion tail did not finish");
            int ended=capture(effect(json,2.3),"ended.png",EYE,1,LIGHT);if(ended!=0)throw new IllegalStateException("Residual explosion");
            report.put("definitions",registry.definitions().size());report.put("captures",captures);report.put("particlesAt035",counts);report.put("smokeCenterDepthSpan",maxZ-minZ);
            report.put("smokeOnlyPixels",smoke);report.put("jetHistoryPoints",history);report.put("cameraDoesNotChangeSimulation",true);report.put("pauseFreezesEffect",true);report.put("endedPixels",ended);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Explosion burst probe failed",failure);}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save burst probe",error);}
        VdfRunRenderMod.LOGGER.info("EXPLOSION_BURST_PROBE {}",report);mc.stop();
    }
    private static VdfInstance effect(String json,double time) {
        var e=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
        int ticks=(int)Math.floor(time/.05+1e-9);for(int i=0;i<ticks;i++)e.tick(.05);
        double remainder=time-ticks*.05;if(remainder>1e-9)e.tick(remainder);return e;
    }
    private static int capture(VdfInstance e,String name,Vec3 eye,float fraction,Vec3 background)throws Exception{return SceneRenderProbe.render(e,name,eye,TARGET,fraction,OUTPUT,background);}
    private static int[] pixels(String name)throws Exception{try(var in=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(in)){return image.getPixelsRGBA();}}
}
