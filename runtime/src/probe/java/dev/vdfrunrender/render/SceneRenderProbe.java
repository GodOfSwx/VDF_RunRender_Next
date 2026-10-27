package dev.vdfrunrender.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.Path;
import java.util.*;

/** Private GPU capture utility shared by opt-in probes; not packaged in the runtime. */
final class SceneRenderProbe {
    private static final BasicRenderBackend BACKEND=new BasicRenderBackend();
    static RenderQuality quality(){return BACKEND.quality();}
    static GpuFrameTimer gpuTimer(){return BACKEND.gpuTimer();}
    private static List<VdfInstance> many;
    static int renderMany(List<VdfInstance> effects,String filename,Vec3 position,Vec3 target,float fraction,Path output)throws Exception{
        many=effects;try{return renderVisible(effects.getFirst(),filename,position,target,fraction,output,true);}finally{many=null;}
    }
    static dev.vdfrunrender.diagnostics.VfxProfiler profiler(){return BACKEND.profiler();}
    private static boolean selectVisibility;
    static RenderVisibility visibility(){return BACKEND.visibility();}
    static int renderVisible(VdfInstance effect,String filename,Vec3 position,Vec3 target,float fraction,Path output,boolean enabled)throws Exception{
        BACKEND.visibility().setEnabled(enabled);selectVisibility=true;
        try{return render(effect,filename,position,target,fraction,output);}finally{selectVisibility=false;}
    }
    static int render(String json,String filename,Vec3 position,Vec3 targetPoint,double age,Path output)throws Exception {
        return render(json,filename,position,targetPoint,age,output,new Vec3(0,0,1));
    }
    static int render(String json,String filename,Vec3 position,Vec3 targetPoint,double age,Path output,Vec3 direction)throws Exception {
        var effect=new VdfInstance(dev.vdfrunrender.runtime.FlightDocuments.load(json),Vec3.ZERO,direction,Map.of(),499);
        int wholeTicks=(int)Math.floor(age/.05+1e-9);
        for(int tick=0;tick<wholeTicks;tick++)effect.tick(.05);
        double remainder=age-wholeTicks*.05;float fraction=1;
        if(remainder>1e-9){effect.tick(.05);fraction=(float)(remainder/.05);}
        return render(effect,filename,position,targetPoint,fraction,output);
    }
    static int render(VdfInstance effect,String filename,Vec3 position,Vec3 targetPoint,float fraction,Path output)throws Exception {
        return render(effect,filename,position,targetPoint,fraction,output,new Vec3(.04,.06,.09));
    }
    static int render(VdfInstance effect,String filename,Vec3 position,Vec3 targetPoint,float fraction,Path output,Vec3 clearColor)throws Exception {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        var mc=Minecraft.getInstance();var modelView=RenderSystem.getModelViewStack();modelView.pushMatrix();modelView.identity();RenderSystem.applyModelViewMatrix();
        RenderSystem.backupProjectionMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100),VertexSorting.DISTANCE_TO_ORIGIN);
        var target=new TextureTarget(768,512,true,false);
        try {
            for(int i=0;i<16&&GL11.glGetError()!=GL11.GL_NO_ERROR;i++){}
            RenderSystem.depthMask(true);target.setClearColor((float)clearColor.x,(float)clearColor.y,(float)clearColor.z,1);target.clear(false);target.bindWrite(true);RenderSystem.setShaderColor(1,1,1,1);
            var camera=new ProbeCamera(position,targetPoint);
            var view=new Matrix4f().rotation(camera.rotation().conjugate(new Quaternionf()));
            if(selectVisibility){
                var frustum=new net.minecraft.client.renderer.culling.Frustum(view,new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100));
                frustum.prepare(position.x,position.y,position.z);
                BACKEND.render(many==null?List.of(effect):many,camera,fraction,mc.renderBuffers().bufferSource(),view,frustum,new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100),512);
            }else BACKEND.render(List.of(effect),camera,fraction,mc.renderBuffers().bufferSource(),view);
            GL11.glFinish();int error=GL11.glGetError();if(error!=GL11.GL_NO_ERROR)throw new IllegalStateException("OpenGL error "+error);
            try(var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(output.resolve(filename));int[] pixels=image.getPixelsRGBA();int background=pixels[0],count=0;
                for(int pixel:pixels)if(Math.abs((pixel&255)-(background&255))+Math.abs(((pixel>>>8)&255)-((background>>>8)&255))+Math.abs(((pixel>>>16)&255)-((background>>>16)&255))>12)count++;
                return count;
            }
        } finally {
            target.destroyBuffers();modelView.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
    private static final class ProbeCamera extends Camera {
        ProbeCamera(Vec3 position,Vec3 target){
            setPosition(position.x,position.y,position.z);var d=target.subtract(position);
            setRotation((float)Math.toDegrees(Math.atan2(-d.x,d.z)),(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        }
    }
}
