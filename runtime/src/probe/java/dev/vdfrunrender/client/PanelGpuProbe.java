package dev.vdfrunrender.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.google.gson.GsonBuilder;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.VdfRunRenderMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

/** Opt-in development source set only. No world or UI input: A/B renders the same panel to a private framebuffer. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class PanelGpuProbe {
    private static final int WARMUP=180,SAMPLES=360;
    private static final Path OUTPUT=Path.of("../runtime/build/reports/panel-perf");
    private static TextureTarget target;private static Screen before,after;private static int frame;
    private static final long[][] cpu=new long[2][SAMPLES],gpu=new long[2][SAMPLES],alloc=new long[2][SAMPLES];
    private static final com.sun.management.ThreadMXBean MEMORY=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static boolean done;private static int differences;private static int totalPixels;
    @SubscribeEvent public static void runFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event){
        var mc=Minecraft.getInstance();if(!Boolean.getBoolean("vdfrunrender.panelProbe")||done||mc.screen==null||mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
        for(int i=0;i<WARMUP+SAMPLES&&!done;i++)frame(event);
    }
    private static void frame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event){
        var mc=Minecraft.getInstance();if(done||(mc.screen==null||mc.getOverlay()!=null)||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
        RenderSystem.backupProjectionMatrix();var modelView=RenderSystem.getModelViewStack();modelView.pushMatrix();modelView.translation(0,0,-11000);RenderSystem.applyModelViewMatrix();
        RenderSystem.setProjectionMatrix(new org.joml.Matrix4f().setOrtho(0,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight(),0,1000,21000),com.mojang.blaze3d.vertex.VertexSorting.ORTHOGRAPHIC_Z);
        try{
            if(target==null){
                Files.createDirectories(OUTPUT);target=new TextureTarget(mc.getWindow().getWidth(),mc.getWindow().getHeight(),true,false);target.setClearColor(0,0,0,1);
                before=new BeforePanelScreen();after=new VdfEffectBrowserScreen();before.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());after.init(mc,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
            }
            int index=frame-WARMUP;
            for(int k=0;k<2;k++){
                int mode=(frame+k)%2;target.clear(false);target.bindWrite(true);RenderSystem.disableDepthTest();
                var graphics=new GuiGraphics(mc,mc.renderBuffers().bufferSource());int query=GL15.glGenQueries();
                long allocated=MEMORY.getThreadAllocatedBytes(Thread.currentThread().threadId());GL15.glBeginQuery(GL33.GL_TIME_ELAPSED,query);long start=System.nanoTime();
                (mode==0?before:after).render(graphics,0,0,0);graphics.flush();long elapsed=System.nanoTime()-start;GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
                long bytes=MEMORY.getThreadAllocatedBytes(Thread.currentThread().threadId())-allocated;GL11.glFinish();long gpuTime=GL33.glGetQueryObjectui64(query,GL15.GL_QUERY_RESULT);GL15.glDeleteQueries(query);
                if(index>=0&&index<SAMPLES){cpu[mode][index]=elapsed;gpu[mode][index]=gpuTime;alloc[mode][index]=bytes;}
            }
            if(frame==WARMUP){
                byte[][] images=new byte[2][];
                for(int mode=0;mode<2;mode++){
                    target.clear(false);target.bindWrite(true);var graphics=new GuiGraphics(mc,mc.renderBuffers().bufferSource());(mode==0?before:after).render(graphics,0,0,0);graphics.flush();GL11.glFinish();images[mode]=pixels(target.width,target.height);saveImage(images[mode],target.width,target.height,mode==0?"before.png":"after.png");
                }
                totalPixels=target.width*target.height;for(int i=0;i<images[0].length;i+=4)if(images[0][i]!=images[1][i]||images[0][i+1]!=images[1][i+1]||images[0][i+2]!=images[1][i+2]||images[0][i+3]!=images[1][i+3])differences++;
            }
            frame++;if(frame==WARMUP+SAMPLES){
                var report=new LinkedHashMap<String,Object>();report.put("samples",SAMPLES);report.put("warmup",WARMUP);report.put("width",target.width);report.put("height",target.height);report.put("differentPixels",differences);report.put("totalPixels",totalPixels);
                report.put("before",summary(0));report.put("after",summary(1));report.put("scope","GUI only, 4 entries (1 visible at default window size), no world/VFX/marker; single-frame paint microbenchmark; alternating order, real OpenGL timer queries, default resource pack. Not an in-world FPS benchmark.");
                Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));VdfRunRenderMod.LOGGER.info("PANEL_GPU_PROBE {}",report);done=true;target.destroyBuffers();target=null;if(mc.level==null)mc.stop();
            }
        }catch(Exception error){done=true;VdfRunRenderMod.LOGGER.error("Panel GPU probe failed",error);try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("failure.txt"),error.toString());}catch(Exception ignored){}if(mc.level==null)mc.stop();}
        finally{modelView.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();mc.getMainRenderTarget().bindWrite(true);}
    }
    private static Map<String,Object> summary(int mode){return Map.of("cpuMeanMs",Arrays.stream(cpu[mode]).average().orElse(0)/1e6,"cpuP95Ms",p95(cpu[mode])/1e6,"gpuMeanMs",Arrays.stream(gpu[mode]).average().orElse(0)/1e6,"bytesPerPaint",Arrays.stream(alloc[mode]).average().orElse(0));}
    private static long p95(long[] values){long[] sorted=values.clone();Arrays.sort(sorted);return sorted[(int)(sorted.length*.95)];}
    private static byte[] pixels(int w,int h){var data=MemoryUtil.memAlloc(w*h*4);try{GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1);GL11.glReadPixels(0,0,w,h,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,data);byte[] bytes=new byte[data.capacity()];data.get(bytes);return bytes;}finally{MemoryUtil.memFree(data);}}
    private static void saveImage(byte[] bytes,int w,int h,String name)throws Exception{var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);for(int y=0;y<h;y++)for(int x=0;x<w;x++){int p=(y*w+x)*4;int color=((bytes[p+3]&255)<<24)|((bytes[p]&255)<<16)|((bytes[p+1]&255)<<8)|(bytes[p+2]&255);image.setRGB(x,h-1-y,color);}ImageIO.write(image,"png",OUTPUT.resolve(name).toFile());}
}
