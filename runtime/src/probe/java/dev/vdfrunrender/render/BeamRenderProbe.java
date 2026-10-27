package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.*;
import java.util.*;

/** Opt-in real GPU comparison; isolated title-screen client, with no world or production postprocess. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class BeamRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/beam-probe");
    private static boolean done;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.beamProbe")||done)return;
        var mc=Minecraft.getInstance();
        if(mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
            if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
            report.put("definitions",snapshot.definitions().size());var cases=new ArrayList<Map<String,Object>>();
            var positions=new LinkedHashMap<String,Vec3>();positions.put("side",new Vec3(7,3,4));positions.put("oblique",new Vec3(5,3,-4));positions.put("end",new Vec3(0,1,-6));
            int billboardEnd=0,solidEnd=0;
            for(var angle:positions.entrySet())for(String scene:List.of("beam_billboard","beam_3d")) {
                int pixels=render(scene,angle.getKey(),angle.getValue(),2);
                if(!angle.getKey().equals("end")&&pixels<100)throw new IllegalStateException("Beam invisible: "+scene+"/"+angle.getKey());
                cases.add(Map.of("scene",scene,"view",angle.getKey(),"visiblePixels",pixels));
                if(angle.getKey().equals("end")){if(scene.equals("beam_billboard"))billboardEnd=pixels;else solidEnd=pixels;}
            }
            for(String scene:List.of("beam_billboard","beam_3d")) {
                int pixels=render(scene,"rotated",new Vec3(5,3,-4),6);
                if(pixels<100)throw new IllegalStateException("Rotated beam invisible: "+scene);
                cases.add(Map.of("scene",scene,"view","rotated","visiblePixels",pixels));
            }
            if(solidEnd<=billboardEnd+20)throw new IllegalStateException("Expected 3D end cap to remain visible: "+solidEnd+" vs "+billboardEnd);
            report.put("cases",cases);report.put("endCapDifference",solidEnd-billboardEnd);report.put("success",true);
        } catch(Throwable failure) {report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Beam probe failed",failure);}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write beam probe report",failure);}
        VdfRunRenderMod.LOGGER.info("BEAM_PROBE {}",report);mc.stop();
    }
    private static int render(String scene,String angle,Vec3 position,double age)throws Exception {
        String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+scene+".vdf.json"));
        return SceneRenderProbe.render(json,scene+"-"+angle+".png",position,new Vec3(0,1,4),age,OUTPUT);
    }
}
