package dev.vdfrunrender.client;

import com.google.gson.GsonBuilder;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.nio.file.*;
import java.util.*;

/** Opt-in real-client regression for the Browser and /vdf play routing. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class BrowserPlaybackRoutingProbe {
    private static final Path OUT=Path.of("../runtime/build/reports/browser-playback-routing-probe");
    private static boolean done;
    private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.browserPlaybackRoutingProbe")||done)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(mc.player==null||mc.level==null||mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
        if(++ticks<20)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        var controller=VdfPlaybackBrowserController.INSTANCE;
        var originalMode=controller.trajectoryMode();
        try{
            Files.createDirectories(OUT);controller.stopAll();
            var started=new ArrayList<String>();
            for(var mode:VdfPlaybackBrowserController.TrajectoryMode.values()){
                controller.setTrajectoryMode(mode);
                for(String name:new String[]{"hollow_purple_channel","hollow_purple_cinematic"}){
                    var id=ResourceLocation.parse("vdfrunrender:audit/"+name);
                    if(!controller.play(id))throw new IllegalStateException(name+": "+controller.getPlaybackError());
                    var effect=controller.selectedPreview();
                    if(effect==null||effect.definition().metadata().proceduralProfile()!=null||effect.airTunnelPlayback!=null)
                        throw new IllegalStateException("Authored Hollow Purple composition was replaced");
                    verifyControls(effect);started.add(mode+":"+name);controller.stopAll();
                }
            }
            controller.setTrajectoryMode(VdfPlaybackBrowserController.TrajectoryMode.FLYBY_CROSS);
            for(String name:new String[]{"aero_sphere","projectile_arc_sparks"}){
                if(!controller.play(ResourceLocation.parse("vdfrunrender:audit/"+name)))
                    throw new IllegalStateException(name+": "+controller.getPlaybackError());
                var effect=controller.selectedPreview();
                if(name.equals("aero_sphere")&&effect.airTunnelPlayback==null)throw new IllegalStateException("Sphere lost air tunnel");
                if(name.equals("projectile_arc_sparks")&&!ArcProjectileFlight.enabled(effect.definition()))throw new IllegalStateException("Arc lost flight profile");
                verifyControls(effect);started.add("FLYBY_CROSS:"+name);controller.stopAll();
            }
            report.put("started",started);report.put("pauseResumeStop",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Browser playback probe failed",failure);}
        finally{controller.stopAll();controller.setTrajectoryMode(originalMode);}
        try{Files.writeString(OUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}
        catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write Browser playback report",failure);}
        mc.stop();
    }
    private static void verifyControls(VdfInstance effect){
        effect.tick(.05);double age=effect.current.effectTime;
        if(!(age>0)||effect.isFinished())throw new IllegalStateException("Playback did not start");
        effect.setPaused(true);effect.tick(.10);
        if(effect.current.effectTime!=age)throw new IllegalStateException("Pause advanced effect clock");
        effect.setPaused(false);effect.tick(.05);
        if(!(effect.current.effectTime>age))throw new IllegalStateException("Resume failed");
        effect.stop();if(!effect.isFinished())throw new IllegalStateException("Stop failed");
    }
}
