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

/** Private title-screen GPU probe; only stock Minecraft materials, no world or shader assets. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class FlipbookRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/explosion-style-probe");
    private static boolean done;
    private static final Vec3 EYE=new Vec3(0,.15,4),TARGET=Vec3.ZERO;
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.flipbookProbe")||done)return;
        var mc=Minecraft.getInstance();var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
        if(mc.getOverlay()!=null||snapshot.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);
            if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
            String explosion=text("explosion_small"),loop=text("flipbook_loop");
            String previous=Files.readString(Path.of("../.tmp/explosion-style-before/explosion_small.vdf.json"));
            var early=new ArrayList<Map<String,Object>>();
            for(int frame=0;frame<3;frame++) {
                double time=frame/12.0;
                int oldPixels=SceneRenderProbe.render(onlyAtlas(previous),"early-before-"+frame+".png",EYE,TARGET,time,OUTPUT);
                int newPixels=SceneRenderProbe.render(onlyAtlas(explosion),"early-after-"+frame+".png",EYE,TARGET,time,OUTPUT);
                if(newPixels<1000||frame==0&&newPixels<oldPixels*2)throw new IllegalStateException("Early ignition remains too small: "+oldPixels+" -> "+newPixels);
                early.add(Map.of("frame",frame+1,"time",time,"beforePixels",oldPixels,"afterPixels",newPixels));
            }
            report.put("isolatedEarlyFramesAt4Blocks",early);
            SceneRenderProbe.render(explosion,"explosion-close.png",new Vec3(0,.15,2),TARGET,.125,OUTPUT);
            SceneRenderProbe.render(explosion,"explosion-far.png",new Vec3(0,.15,10),TARGET,.125,OUTPUT);
            var captures=new ArrayList<Map<String,Object>>();
            var distinct=new HashSet<Integer>();
            for(double time:new double[]{.025,.125,.3333,.6667,1.0,1.4}) {
                String name="explosion-"+String.format(Locale.ROOT,"%.4f",time)+".png";
                int pixels=SceneRenderProbe.render(explosion,name,EYE,TARGET,time,OUTPUT);
                if(pixels<40)throw new IllegalStateException("Explosion invisible at "+time+": "+pixels);
                captures.add(Map.of("time",time,"pixels",pixels));distinct.add(Arrays.hashCode(pixels(name)));
            }
            if(distinct.size()!=6)throw new IllegalStateException("Atlas animation did not change");
            int side=SceneRenderProbe.render(explosion,"explosion-side.png",new Vec3(4,.15,0),TARGET,.3333,OUTPUT);
            if(side<200)throw new IllegalStateException("Side camera billboard invisible");
            int after=SceneRenderProbe.render(explosion,"explosion-ended.png",EYE,TARGET,1.8,OUTPUT);
            if(after!=0)throw new IllegalStateException("Explosion persists after lifetime");
            int loopPixels=SceneRenderProbe.render(loop,"loop.png",new Vec3(0,.2,5),TARGET,2.35,OUTPUT);
            // A programmatic/old instance may reference a PNG absent from the latest definition snapshot.
            var fallback=com.google.gson.JsonParser.parseString(loop).getAsJsonObject();
            var vanilla=net.minecraft.resources.ResourceLocation.parse("minecraft:textures/particle/flame.png");
            if(mc.getResourceManager().getResource(vanilla).isEmpty())throw new IllegalStateException("Probe vanilla PNG missing");
            fallback.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("texture",vanilla.toString());
            int fallbackPixels=SceneRenderProbe.render(fallback.toString(),"uncatalogued-atlas.png",new Vec3(0,.2,5),TARGET,.35,OUTPUT);
            if(fallbackPixels<10)throw new IllegalStateException("Uncatalogued PNG fallback did not render");
            report.put("uncataloguedAtlasPixels",fallbackPixels);
            var e=new VdfInstance(VdfLoader.load(loop),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            e.tick(.2);e.tick(.05);String checkpoint=e.core().exportCheckpointJson();
            var frames=new HashSet<Integer>();for(int row=0;row<e.currentParticles.count;row++)frames.add(e.currentParticles.flipbookFrame[row]);
            if(frames.size()<2||loopPixels<300)throw new IllegalStateException("Seeded loop demo missing variation");
            var subticks=new HashSet<Integer>();
            for(int i=0;i<5;i++) {
                String name="subtick-"+i+".png";
                SceneRenderProbe.render(e,name,new Vec3(0,.2,5),TARGET,i/4F,OUTPUT);subticks.add(Arrays.hashCode(pixels(name)));
            }
            if(subticks.size()!=5)throw new IllegalStateException("Subtick frame cross-fade is frozen");
            if(!checkpoint.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Rendering advanced simulation");
            e.setPaused(true);String paused=e.core().exportCheckpointJson();e.tick(.5);
            SceneRenderProbe.render(e,"paused-a.png",new Vec3(0,.2,5),TARGET,.1F,OUTPUT);
            SceneRenderProbe.render(e,"paused-b.png",new Vec3(0,.2,5),TARGET,.9F,OUTPUT);
            if(!Arrays.equals(pixels("paused-a.png"),pixels("paused-b.png"))||!paused.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Pause does not freeze animation");
            e.setPaused(false);e.tick(5);if(!e.isFinished())throw new IllegalStateException("Loop particle lifecycle did not finish");
            report.put("definitions",snapshot.definitions().size());report.put("captures",captures);report.put("sidePixels",side);
            report.put("endedPixels",after);report.put("loopPixels",loopPixels);report.put("distinctRandomFrames",frames.size());
            report.put("distinctSubtickImages",subticks.size());report.put("renderDoesNotAdvanceCore",true);report.put("pauseFreezesAnimation",true);
            report.put("lifecycleComplete",true);report.put("success",true);
        } catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Flipbook probe failed",failure);}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save flipbook probe",failure);}
        VdfRunRenderMod.LOGGER.info("FLIPBOOK_PROBE {}",report);mc.stop();
    }
    private static String onlyAtlas(String json) {
        var doc=JsonParser.parseString(json).getAsJsonObject();var components=new JsonArray();
        for(var item:doc.getAsJsonArray("components"))if(item.getAsJsonObject().get("id").getAsString().equals("explosion"))components.add(item);
        doc.add("components",components);var phase=doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject();
        var ids=new JsonArray();ids.add("explosion");phase.add("components",ids);
        var complete=new JsonObject();complete.addProperty("kind","ALL_COMPONENTS");phase.add("completion",complete);
        return doc.toString();
    }
    private static String text(String name)throws Exception{return Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static int[] pixels(String name)throws Exception {
        try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}
    }
}
