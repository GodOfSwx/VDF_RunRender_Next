package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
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

/** Isolated visual check of lightning forks, all four shapes, pulse gaps and lifecycle. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class LightningRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/lightning-probe");
    private static boolean done;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.lightningProbe")||done)return;
        var mc=Minecraft.getInstance();var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
        if(mc.getOverlay()!=null||snapshot.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);
            if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
            String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/lightning_strike.vdf.json"));
            var e=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            var hashes=new HashSet<String>();var cases=new ArrayList<Map<String,Object>>();double last=0;
            for(int strike=0;strike<4;strike++) {
                double age=strike*1.8+.1;e.tick(age-last);last=age;
                if(!e.current.phaseId.equals("strike_"+(strike+1)))throw new IllegalStateException("Wrong strike phase: "+e.current.phaseId);
                if(e.current.anchorX!=0||e.current.anchorY!=0||e.current.anchorZ!=0)throw new IllegalStateException("Strike origin drifted");
                String name="lightning_strike-"+(strike+1)+".png";
                int pixels=SceneRenderProbe.render(json,name,new Vec3(5,2,10),new Vec3(0,2,0),age,OUTPUT);
                if(pixels<300)throw new IllegalStateException("Strike invisible: "+strike);
                hashes.add(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(OUTPUT.resolve(name)))));
                cases.add(Map.of("strike",strike+1,"visiblePixels",pixels));
            }
            if(hashes.size()!=4)throw new IllegalStateException("Strike shapes did not change");
            int side=SceneRenderProbe.render(json,"lightning_strike-side.png",new Vec3(10,2,0),new Vec3(0,2,0),.1,OUTPUT);
            if(side<300)throw new IllegalStateException("Side view invisible");
            var placementViews=new ArrayList<Map<String,Object>>();
            for(int yaw:new int[]{0,90,180,270}) {
                double radians=Math.toRadians(yaw);var direction=new Vec3(-Math.sin(radians),0,Math.cos(radians));
                int pixels=SceneRenderProbe.render(json,"lightning_strike-yaw-"+yaw+".png",new Vec3(2,2,6),new Vec3(0,2,0),.1,OUTPUT,direction);
                if(pixels<300)throw new IllegalStateException("Rotated strike invisible: "+yaw);
                placementViews.add(Map.of("yaw",yaw,"visiblePixels",pixels));
            }
            report.put("placementViews",placementViews);
            var before=Path.of("../.tmp/lightning-before-polish/lightning_strike.vdf.json");
            if(Files.exists(before)) {
                SceneRenderProbe.render(Files.readString(before),"lightning_before-yaw-90.png",new Vec3(2,2,6),new Vec3(0,2,0),.1,OUTPUT,new Vec3(-1,0,0));
                report.put("comparisonBeforeSaved",true);
            }
            int dark=SceneRenderProbe.render(json,"lightning_strike-gap.png",new Vec3(5,2,10),new Vec3(0,2,0),1,OUTPUT);
            if(dark!=0)throw new IllegalStateException("Lightning persists between pulses: "+dark);
            e.tick(7.3-last);if(!e.isFinished())throw new IllegalStateException("Lightning lifecycle did not end");
            report.put("definitions",snapshot.definitions().size());report.put("cases",cases);report.put("sidePixels",side);
            report.put("gapPixels",dark);report.put("uniqueStrikeImages",hashes.size());report.put("lifecycleComplete",e.isFinished());report.put("success",true);
        } catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Lightning probe failed",failure);}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write lightning report",failure);}
        VdfRunRenderMod.LOGGER.info("LIGHTNING_PROBE {}",report);mc.stop();
    }
}
