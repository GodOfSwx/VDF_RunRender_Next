package dev.vdfrunrender.render;

import com.google.gson.*;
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

/** Isolated title-screen aura capture, including a neutral body reference made only for the probe. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class AuraRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/aura-probe");
    private static boolean done;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.auraProbe")||done)return;
        var mc=Minecraft.getInstance();var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
        if(mc.getOverlay()!=null||snapshot.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);
            if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
            String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/aura_flow.vdf.json"));
            var instance=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            for(int tick=0;tick<60;tick++)instance.tick(.05);
            var particles=instance.currentParticles;double minY=1e9,maxY=-1e9,maxRadius=0;int rising=0;
            for(int row=0;row<particles.count;row++) {
                minY=Math.min(minY,particles.y[row]);maxY=Math.max(maxY,particles.y[row]);maxRadius=Math.max(maxRadius,Math.hypot(particles.x[row],particles.z[row]));
                if(particles.velocityY[row]>0)rising++;
                if(!Double.isFinite(particles.x[row]+particles.y[row]+particles.z[row]))throw new IllegalStateException("Non-finite aura particle");
            }
            report.put("definitions",snapshot.definitions().size());report.put("particlesAt3s",particles.count);report.put("risingParticles",rising);
            report.put("minimumY",minY);report.put("maximumY",maxY);report.put("maximumRadius",maxRadius);
            // Soft vapor stays near the torso; require a rising volume at least 1.3 blocks tall.
            if(particles.count<100||rising<particles.count*.85||maxY-minY<1.3||maxRadius<.65)throw new IllegalStateException("Aura lacks rising/spreading volume");
            String reference=withBody(json);var cases=new ArrayList<Map<String,Object>>();
            int early=SceneRenderProbe.render(reference,"aura_flow-start.png",new Vec3(0,.7,5),new Vec3(0,.3,0),.6,OUTPUT);
            cases.add(Map.of("view","start","visiblePixels",early));
            for(var view:List.of(Map.entry("front",new Vec3(0,.7,5)),Map.entry("side",new Vec3(5,.7,0)),Map.entry("back",new Vec3(-3,1,-4)))) {
                int pixels=SceneRenderProbe.render(reference,"aura_flow-"+view.getKey()+".png",view.getValue(),new Vec3(0,.3,0),3,OUTPUT);
                if(pixels<1000)throw new IllegalStateException("Aura invisible: "+view.getKey());
                cases.add(Map.of("view",view.getKey(),"visiblePixels",pixels));
            }
            int bare=SceneRenderProbe.render(json,"aura_flow-only.png",new Vec3(0,.7,5),new Vec3(0,.3,0),3,OUTPUT);
            if(bare<1000)throw new IllegalStateException("Aura itself is invisible");
            report.put("auraOnlyPixels",bare);report.put("cases",cases);report.put("success",true);
        } catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Aura probe failed",failure);}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write aura report",failure);}
        VdfRunRenderMod.LOGGER.info("AURA_PROBE {}",report);mc.stop();
    }
    private static String withBody(String json) {
        var doc=JsonParser.parseString(json).getAsJsonObject();
        doc.getAsJsonArray("paths").add(JsonParser.parseString("""
            {"id":"reference_origin","kind":"LINEAR","space":"LOCAL","start":[0,0,0],"end":[0,0,0]}
            """));
        doc.getAsJsonArray("geometries").add(JsonParser.parseString("""
            {"id":"reference_box","kind":"CUBE","size":1}
            """));
        doc.getAsJsonArray("materials").add(JsonParser.parseString("""
            {"id":"reference_body","color":[0.22,0.25,0.3,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}
            """));
        double[][] boxes={{0,-.1,0,.4,.4,.4},{0,-.7,0,.5,.8,.28},{-.15,-1.32,0,.21,.65,.25},{.15,-1.32,0,.21,.65,.25},{-.37,-.72,0,.18,.76,.24},{.37,-.72,0,.18,.76,.24}};
        var members=doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("components");
        for(int i=0;i<boxes.length;i++) {
            var box=boxes[i];var c=new JsonObject();String id="reference_"+i;
            c.addProperty("id",id);c.addProperty("role","CORE");c.addProperty("geometry","reference_box");c.addProperty("material","reference_body");c.addProperty("path","reference_origin");
            var offset=new JsonArray();var scale=new JsonArray();for(int axis=0;axis<3;axis++){offset.add(box[axis]);scale.add(box[axis+3]);}
            c.add("offset",offset);c.add("scale",scale);c.add("drivers",new JsonArray());c.add("emission",JsonParser.parseString("""
                {"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":12}
                """));
            doc.getAsJsonArray("components").add(c);members.add(id);
        }
        return doc.toString();
    }
}
