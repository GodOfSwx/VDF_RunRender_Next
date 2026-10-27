package dev.vdfrunrender.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.util.function.Consumer;

/** Owner-thread retained panel pixels. World gizmos and tooltips stay outside this surface. */
final class VdfPanelSurface extends RenderType implements AutoCloseable {
    private static int serial;
    private final ResourceLocation texture=ResourceLocation.fromNamespaceAndPath("vdfrunrender","internal/panel_"+(serial++));
    private final RenderType composite;
    private TextureTarget target;private long lastKey;private boolean valid;private long redraws;
    VdfPanelSurface(){
        super("unused",DefaultVertexFormat.POSITION_TEX,VertexFormat.Mode.QUADS,256,false,false,()->{},()->{});
        var premultiplied=new TransparencyStateShard("rrnext_panel_premultiplied",()->{
            RenderSystem.enableBlend();RenderSystem.blendFuncSeparate(GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
        },()->{RenderSystem.disableBlend();RenderSystem.defaultBlendFunc();});
        composite=create("rrnext_panel_surface",DefaultVertexFormat.POSITION_TEX,VertexFormat.Mode.QUADS,256,false,false,
            CompositeState.builder().setShaderState(new ShaderStateShard(GameRenderer::getPositionTexShader)).setTextureState(new TextureStateShard(texture,false,false)).setTransparencyState(premultiplied).setDepthTestState(NO_DEPTH_TEST).setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    }
    void invalidate(){valid=false;}
    long redrawCount(){return redraws;}
    void update(GuiGraphics owner,long key,Consumer<GuiGraphics> paint){
        var mc=Minecraft.getInstance();int w=mc.getWindow().getWidth(),h=mc.getWindow().getHeight();
        if(target!=null&&(target.width!=w||target.height!=h))close();
        if(valid&&lastKey==key)return;
        owner.flush();
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        if(target==null){
            target=new TextureTarget(w,h,true,false);target.setClearColor(0,0,0,0);var owned=target;
            mc.getTextureManager().register(texture,new AbstractTexture(){
                @Override public int getId(){return owned.getColorTextureId();}
                @Override public void load(ResourceManager resources){}
                @Override public void releaseId(){}
                @Override public void close(){}
            });
        }
        try{
            target.clear(false);target.bindWrite(true);var graphics=new GuiGraphics(mc,mc.renderBuffers().bufferSource());graphics.pose().last().pose().set(owner.pose().last().pose());
            paint.accept(graphics);graphics.flush();lastKey=key;valid=true;redraws++;
        }finally{
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
    void draw(GuiGraphics graphics,int x,int y,int w,int h,int guiWidth,int guiHeight){
        if(!valid)return;var out=graphics.bufferSource().getBuffer(composite);var matrix=graphics.pose().last().pose();
        float u0=(float)x/guiWidth,u1=(float)(x+w)/guiWidth,v0=1F-(float)y/guiHeight,v1=1F-(float)(y+h)/guiHeight;
        out.addVertex(matrix,x,y,0).setUv(u0,v0);out.addVertex(matrix,x,y+h,0).setUv(u0,v1);out.addVertex(matrix,x+w,y+h,0).setUv(u1,v1);out.addVertex(matrix,x+w,y,0).setUv(u1,v0);
    }
    @Override public void close(){if(target!=null){int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);Minecraft.getInstance().getTextureManager().release(texture);target.destroyBuffers();target=null;GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);}valid=false;}
}
