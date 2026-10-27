package dev.vdfrunrender.client;

import com.google.gson.GsonBuilder;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import java.nio.file.*;
import java.util.*;

/** Development-only full-frame experiment in a copied world. Does not edit production sources. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class WorldPanelProbe {
    private static final String[] NAMES={"closed_begin","empty_screen","user_sprite_uncached","cached_marker_off","cached_marker_on","prior_sprite_uncached","closed_end"};
    private static final Stats[] STATS=Arrays.stream(NAMES).map(Stats::new).toArray(Stats[]::new);
    private static final Path OUTPUT=Path.of("../runtime/build/reports/world-panel-perf");
    private static final int CAP=128;private static final int[] START=new int[CAP],END=new int[CAP],OWNER=new int[CAP];
    private static int head,tail,pending,phase=-1,querySlot=-1;private static boolean enabled,done,collecting;
    private static long worldStart,phaseStart,frameStart,previousFrame,screenStart;private static Vec3 position;private static float yaw,pitch;
    private static long panelNanos;private static int missedGpu;private static Screen expectedScreen;
    private static class EmptyScreen extends Screen {
        EmptyScreen(){super(Component.literal("Empty screen probe"));}
        @Override public void render(GuiGraphics g,int x,int y,float dt){}
        @Override public void renderBackground(GuiGraphics g,int x,int y,float dt){}
        @Override public boolean isPauseScreen(){return false;}
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        if(!Boolean.getBoolean("vdfrunrender.worldProbe")||done)return;var mc=Minecraft.getInstance();
        if(mc.level==null||mc.player==null)return;
        if(worldStart==0){worldStart=System.nanoTime();mc.options.pauseOnLostFocus=false;VdfRuntimeManager.INSTANCE.stopAll();VdfPlaybackBrowserController.INSTANCE.setMarkerEnabled(false);}
        if(position!=null){mc.player.setPos(position.x,position.y,position.z);mc.player.setDeltaMovement(Vec3.ZERO);mc.player.setYRot(yaw);mc.player.setXRot(pitch);mc.player.getAbilities().flying=true;}
    }
    @SubscribeEvent public static void pre(RenderFrameEvent.Pre e){
        enabled=false;if(!Boolean.getBoolean("vdfrunrender.worldProbe")||done)return;var mc=Minecraft.getInstance();long now=System.nanoTime();
        if(worldStart==0||mc.level==null||mc.player==null||mc.getOverlay()!=null||now-worldStart<20_000_000_000L)return;
        if(phase<0){position=mc.player.position();yaw=mc.player.getYRot();pitch=mc.player.getXRot();for(int i=0;i<CAP;i++){START[i]=GL15.glGenQueries();END[i]=GL15.glGenQueries();}enter(0,now);}
        if(now-phaseStart>=6_000_000_000L){if(phase+1==NAMES.length){finish(mc);return;}enter(phase+1,now);}
        if(mc.screen!=expectedScreen||VdfRuntimeManager.INSTANCE.activeCount()!=0){STATS[phase].excluded++;previousFrame=0;return;}
        enabled=true;collecting=now-phaseStart>=2_000_000_000L;panelNanos=0;
        if(collecting&&previousFrame!=0)STATS[phase].interval(now-previousFrame);previousFrame=collecting?now:0;
        poll();querySlot=-1;
        if(collecting){if(pending<CAP){querySlot=tail;OWNER[tail]=phase;GL33.glQueryCounter(START[tail],GL33.GL_TIMESTAMP);}else missedGpu++;}
        frameStart=System.nanoTime();
    }
    @SubscribeEvent public static void post(RenderFrameEvent.Post e){
        if(!enabled)return;long elapsed=System.nanoTime()-frameStart;
        if(querySlot>=0){GL33.glQueryCounter(END[querySlot],GL33.GL_TIMESTAMP);tail=(tail+1)%CAP;pending++;}
        if(collecting){var mc=Minecraft.getInstance();STATS[phase].cpu(elapsed,panelNanos,mc.isWindowActive(),mc.mouseHandler.isMouseGrabbed());}
        enabled=false;
    }
    @SubscribeEvent public static void screenPre(ScreenEvent.Render.Pre e){if(enabled)screenStart=System.nanoTime();}
    @SubscribeEvent public static void screenPost(ScreenEvent.Render.Post e){if(enabled)panelNanos+=System.nanoTime()-screenStart;}
    private static void enter(int next,long now){
        if(phase>=0)save(false);phase=next;phaseStart=now;previousFrame=0;var mc=Minecraft.getInstance();
        var controller=VdfPlaybackBrowserController.INSTANCE;controller.setMarkerEnabled(phase==4);
        Screen screen=switch(phase){case 0,6->null;case 1->new EmptyScreen();case 2->new UserSpritePanelScreen();case 5->new PriorSpritePanelScreen();default->new VdfEffectBrowserScreen();};
        expectedScreen=screen;VdfRuntimeManager.INSTANCE.stopAll();mc.setScreen(screen);VdfRunRenderMod.LOGGER.info("WORLD_PANEL_PROBE phase {}: {}",phase,NAMES[phase]);
    }
    private static void poll(){
        while(pending>0&&GL15.glGetQueryObjecti(END[head],GL15.GL_QUERY_RESULT_AVAILABLE)!=0){
            long elapsed=GL33.glGetQueryObjectui64(END[head],GL15.GL_QUERY_RESULT)-GL33.glGetQueryObjectui64(START[head],GL15.GL_QUERY_RESULT);
            STATS[OWNER[head]].gpu(elapsed);head=(head+1)%CAP;pending--;
        }
    }
    private static void finish(Minecraft mc){
        org.lwjgl.opengl.GL11.glFinish();poll();for(int i=0;i<CAP;i++){GL15.glDeleteQueries(START[i]);GL15.glDeleteQueries(END[i]);}save(true);visualCheck(mc);done=true;VdfRunRenderMod.LOGGER.info("WORLD_PANEL_PROBE finished: {}",OUTPUT);mc.stop();
    }
    private static void save(boolean complete){
        try{Files.createDirectories(OUTPUT);var mc=Minecraft.getInstance();var data=new LinkedHashMap<String,Object>();data.put("complete",complete);data.put("warmupSeconds",20);data.put("settleSecondsPerPhase",2);data.put("sampleSecondsPerPhase",4);data.put("framebuffer",List.of(mc.getWindow().getWidth(),mc.getWindow().getHeight()));data.put("guiScale",mc.options.guiScale().get());data.put("vsync",mc.options.enableVsync().get());data.put("missedGpuFrames",missedGpu);data.put("phases",Arrays.stream(STATS).filter(s->s.count>0).map(Stats::report).toList());data.put("scope","Copied world, fixed player view, no VFX. FPS from frame intervals includes ticks/present; renderer CPU from frame events; GPU asynchronous timestamp queries. User's original world and current edited sprite untouched.");Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(data));}catch(Exception error){VdfRunRenderMod.LOGGER.error("World probe report failed",error);}
    }
    private static final class Stats {
        final String name;final long[] intervals=new long[25000];int count,intervalCount,gpuCount,active,grabbed,excluded;long cpuTotal,gpuTotal,panelTotal,intervalTotal;
        Stats(String name){this.name=name;}
        void interval(long dt){intervalTotal+=dt;if(intervalCount<intervals.length)intervals[intervalCount]=dt;intervalCount++;}
        void cpu(long dt,long panel,boolean focused,boolean mouse){count++;cpuTotal+=dt;panelTotal+=panel;if(focused)active++;if(mouse)grabbed++;}
        void gpu(long dt){gpuCount++;gpuTotal+=dt;}
        Map<String,Object> report(){var sorted=Arrays.copyOf(intervals,Math.min(intervalCount,intervals.length));Arrays.sort(sorted);var data=new LinkedHashMap<String,Object>();data.put("mode",name);data.put("frames",count);data.put("excludedWrongStateFrames",excluded);data.put("fps",intervalTotal>0?intervalCount*1e9/intervalTotal:0);data.put("frameMeanMs",intervalCount>0?intervalTotal/1e6/intervalCount:0);data.put("frameP95Ms",sorted.length>0?sorted[(int)(sorted.length*.95)]/1e6:0);data.put("rendererCpuMeanMs",cpuTotal/1e6/count);data.put("screenCpuMeanMs",panelTotal/1e6/count);data.put("rendererGpuMeanMs",gpuCount>0?gpuTotal/1e6/gpuCount:0);data.put("windowActivePercent",100.0*active/count);data.put("mouseGrabbedPercent",100.0*grabbed/count);return data;}
    }
    private static void visualCheck(Minecraft mc){
        var before=new UserSpritePanelScreen();var after=new VdfEffectBrowserScreen();var target=new com.mojang.blaze3d.pipeline.TextureTarget(mc.getWindow().getWidth(),mc.getWindow().getHeight(),true,false);target.setClearColor(.13F,.24F,.37F,1F);
        var model=com.mojang.blaze3d.systems.RenderSystem.getModelViewStack();com.mojang.blaze3d.systems.RenderSystem.backupProjectionMatrix();model.pushMatrix();model.translation(0,0,-11000);com.mojang.blaze3d.systems.RenderSystem.applyModelViewMatrix();
        com.mojang.blaze3d.systems.RenderSystem.setProjectionMatrix(new org.joml.Matrix4f().setOrtho(0,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight(),0,1000,21000),com.mojang.blaze3d.vertex.VertexSorting.ORTHOGRAPHIC_Z);
        var rows=new ArrayList<Map<String,Object>>();
        try{
            before.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());after.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            for(var screen:List.of(before,after))for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.EditBox box)box.setFocused(false);
            for(int test=0;test<5;test++){
                String name=switch(test){case 0->"idle";case 1->"hover";case 2->"selection";case 3->"search";default->"reinit";};
                if(test==2){var ids=VdfPlaybackBrowserController.INSTANCE.listAvailableEffects();VdfPlaybackBrowserController.INSTANCE.setLastSelectedEffect(ids.get(ids.size()-1));}
                if(test==3)for(var screen:List.of(before,after))for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.EditBox box)box.setValue("hierarchy");
                if(test==4){before.resize(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());after.resize(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());for(var screen:List.of(before,after))for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.EditBox box)box.setFocused(false);}
                var layout=VdfPlaybackPanelLayout.fit(mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());int mouseX=test==1?layout.controlsX()+10:0,mouseY=test==1?layout.actionsY()+5:0;byte[][] image=new byte[2][];
                for(int mode=0;mode<2;mode++){
                    var screen=mode==0?before:after;
                    for(int repeat=0;repeat<2;repeat++){target.clear(false);target.bindWrite(true);var g=new GuiGraphics(mc,mc.renderBuffers().bufferSource());screen.render(g,mouseX,mouseY,0);g.flush();}
                    org.lwjgl.opengl.GL11.glFinish();image[mode]=pixels(target.width,target.height);saveImage(image[mode],target.width,target.height,name+(mode==0?"-before.png":"-after.png"));
                }
                int different=0,max=0;long error=0;
                for(int at=0;at<image[0].length;at+=4){boolean differs=false;for(int c=0;c<3;c++){int delta=Math.abs((image[0][at+c]&255)-(image[1][at+c]&255));if(delta!=0)differs=true;max=Math.max(max,delta);error+=delta;}if(differs)different++;}
                rows.add(Map.of("case",name,"differentPixels",different,"maxRgbDifference",max,"meanRgbDifference",(double)error/(target.width*target.height*3)));
            }
            Files.writeString(OUTPUT.resolve("visual.json"),new GsonBuilder().setPrettyPrinting().create().toJson(rows));VdfRunRenderMod.LOGGER.info("WORLD_PANEL_VISUAL {}",rows);
        }catch(Exception error){VdfRunRenderMod.LOGGER.error("Panel visual check failed",error);}
        finally{after.removed();before.removed();target.destroyBuffers();model.popMatrix();com.mojang.blaze3d.systems.RenderSystem.applyModelViewMatrix();com.mojang.blaze3d.systems.RenderSystem.restoreProjectionMatrix();mc.getMainRenderTarget().bindWrite(true);}
    }

    private static byte[] pixels(int w,int h){var data=org.lwjgl.system.MemoryUtil.memAlloc(w*h*4);try{org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT,1);org.lwjgl.opengl.GL11.glReadPixels(0,0,w,h,org.lwjgl.opengl.GL11.GL_RGBA,org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE,data);byte[] bytes=new byte[data.capacity()];data.get(bytes);return bytes;}finally{org.lwjgl.system.MemoryUtil.memFree(data);}}
    private static void saveImage(byte[] bytes,int w,int h,String name)throws Exception{var image=new java.awt.image.BufferedImage(w,h,java.awt.image.BufferedImage.TYPE_INT_ARGB);for(int y=0;y<h;y++)for(int x=0;x<w;x++){int p=(y*w+x)*4;int color=((bytes[p+3]&255)<<24)|((bytes[p]&255)<<16)|((bytes[p+1]&255)<<8)|(bytes[p+2]&255);image.setRGB(x,h-1-y,color);}javax.imageio.ImageIO.write(image,"png",OUTPUT.resolve(name).toFile());}
}
