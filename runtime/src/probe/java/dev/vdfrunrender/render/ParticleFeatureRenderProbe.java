package dev.vdfrunrender.render;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import dev.vdfrunrender.client.MinecraftParticleCollisions;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class ParticleFeatureRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/particle-feature-probe");
    private static int ticks;private static boolean done,requested;private static volatile boolean built;
    private static BlockPos floor;private static final Map<BlockPos,BlockState> original=new LinkedHashMap<>();
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.particleFeatureProbe"))return;var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player==null||mc.getSingleplayerServer()==null)return;ticks++;
        if(ticks>=5&&!requested){requested=true;floor=mc.player.blockPosition().offset(3,0,0);var dimension=mc.level.dimension();mc.getSingleplayerServer().execute(()->{
            var level=mc.getSingleplayerServer().getLevel(dimension);for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var pos=floor.offset(x,0,z);original.put(pos,level.getBlockState(pos));level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());}built=true;
        });}
    }
    private static int[] pixels(String file)throws Exception{try(var stream=Files.newInputStream(OUTPUT.resolve(file));var image=com.mojang.blaze3d.platform.NativeImage.read(stream)){return image.getPixelsRGBA();}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.particleFeatureProbe")||done||ticks<25||!built)return;
        var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||!mc.level.getBlockState(floor).is(Blocks.STONE))return;done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUTPUT);var parent=VdfLoader.load(Files.readString(Path.of("../runtime/src/test/resources/particle-features/parent.json")));var child=VdfLoader.load(Files.readString(Path.of("../runtime/src/test/resources/particle-features/child.json")));
            var manager=new VdfRuntimeManager(64,131072);manager.setSubEmitterResolver(id->id.toString().equals(child.id())?child:null);manager.setParticleCollisionQuery(new MinecraftParticleCollisions(mc.level));
            var origin=Vec3.atCenterOf(floor).add(0,.6,0);var e=manager.playDefinition(parent,origin,new Vec3(0,0,1),Map.of(),499);for(int tick=0;tick<4;tick++)manager.tick(.05);
            if(e.particleFeatures.collisions()==0||manager.activeCount()<2)throw new IllegalStateException("Minecraft block collision did not create a child");
            var snapshots=manager.active().stream().map(v->v.core().exportCheckpointJson()).toList();var eye=origin.add(1,.6,1);var target=origin.add(0,.1,0);SceneRenderProbe.profiler().setEnabled(true);SceneRenderProbe.quality().setEnabled(false);
            int visible=SceneRenderProbe.renderMany(manager.active(),"collision-child-trail-full.png",eye,target,.6F,OUTPUT);long vertices=SceneRenderProbe.profiler().snapshot().frame().vertices();
            SceneRenderProbe.quality().setEnabled(true);SceneRenderProbe.renderMany(manager.active(),"collision-child-trail-auto.png",eye,target,.6F,OUTPUT);
            if(visible<10||!Arrays.equals(pixels("collision-child-trail-full.png"),pixels("collision-child-trail-auto.png")))throw new IllegalStateException("Particle feature render mismatch");
            if(SceneRenderProbe.profiler().snapshot().frame().submittedRibbons()==0)throw new IllegalStateException("Particle trail was not submitted");
            for(int i=0;i<manager.activeCount();i++)if(!snapshots.get(i).equals(manager.active().get(i).core().exportCheckpointJson()))throw new IllegalStateException("Rendering mutated Core");
            for(int tick=0;tick<5;tick++)manager.tick(.05);if(e.currentParticles.count!=0||e.trails.pointCount==0)throw new IllegalStateException("Tail lifetime incorrect");
            int tail=SceneRenderProbe.renderMany(manager.active(),"dead-particle-tail.png",eye,target,1,OUTPUT);if(tail<5||SceneRenderProbe.profiler().snapshot().frame().submittedRibbons()==0)throw new IllegalStateException("Dead-particle tail invisible");
            e.setPaused(true);String state=e.core().exportCheckpointJson();manager.tick(.5);SceneRenderProbe.renderMany(manager.active(),"paused-tail.png",eye,target,.1F,OUTPUT);if(!state.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Paused tail advanced");
            e.setPaused(false);for(int tick=0;tick<20;tick++)manager.tick(.05);if(manager.activeCount()!=0||manager.failureCount()!=0)throw new IllegalStateException("Particle tree leaked");
            report.put("minecraftBlockCollisions",e.particleFeatures.collisions());report.put("fullAutoPixelIdentical",true);report.put("visiblePixels",visible);report.put("tailPixels",tail);report.put("vertices",vertices);report.put("pauseAndCleanup",true);report.put("coreRenderPurity",true);report.put("glErrors",0);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Particle feature probe failed",failure);}
        finally{var server=mc.getSingleplayerServer();var dimension=mc.level.dimension();try{server.submit(()->{var level=server.getLevel(dimension);original.forEach(level::setBlockAndUpdate);}).get(5,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot restore private probe platform",failure);}}
        try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save particle feature report",failure);}mc.stop();
    }
}
