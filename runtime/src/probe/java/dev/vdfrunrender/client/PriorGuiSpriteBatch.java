package dev.vdfrunrender.client;

import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.gui.GuiSpriteScaling;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import java.util.HashMap;
import java.util.Map;

/** Same atlas and nine-slice layout as vanilla; quads share a VertexConsumer instead of immediate uploads. */
final class PriorGuiSpriteBatch extends RenderType {
    private static final Map<ResourceLocation,RenderType> TYPES=new HashMap<>();
    private PriorGuiSpriteBatch(){super("unused",DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,256,false,false,()->{},()->{});}
    private static RenderType type(ResourceLocation atlas){return TYPES.computeIfAbsent(atlas,key->create("rrnext_gui_sprite",DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,4096,false,false,
        CompositeState.builder().setShaderState(new ShaderStateShard(net.minecraft.client.renderer.GameRenderer::getPositionTexColorShader)).setTextureState(new TextureStateShard(key,false,false)).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setDepthTestState(NO_DEPTH_TEST).setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false)));}
    static void draw(GuiGraphics graphics,ResourceLocation id,int x,int y,int w,int h,float alpha){
        var manager=Minecraft.getInstance().getGuiSprites();var sprite=manager.getSprite(id);var scaling=manager.getSpriteScaling(sprite);
        var out=graphics.bufferSource().getBuffer(type(sprite.atlasLocation()));var pose=graphics.pose().last().pose();
        if(scaling instanceof GuiSpriteScaling.NineSlice n){
            int l=Math.min(n.border().left(),w/2),r=Math.min(n.border().right(),w/2),t=Math.min(n.border().top(),h/2),b=Math.min(n.border().bottom(),h/2);
            if(w==n.width()&&h==n.height())tile(out,pose,sprite,x,y,w,h,0,0,w,h,n.width(),n.height(),alpha);
            else if(h==n.height()){
                tile(out,pose,sprite,x,y,l,h,0,0,l,h,n.width(),n.height(),alpha);
                tile(out,pose,sprite,x+l,y,w-l-r,h,l,0,n.width()-l-r,n.height(),n.width(),n.height(),alpha);
                tile(out,pose,sprite,x+w-r,y,r,h,n.width()-r,0,r,h,n.width(),n.height(),alpha);
            }else if(w==n.width()){
                tile(out,pose,sprite,x,y,w,t,0,0,w,t,n.width(),n.height(),alpha);
                tile(out,pose,sprite,x,y+t,w,h-t-b,0,t,n.width(),n.height()-t-b,n.width(),n.height(),alpha);
                tile(out,pose,sprite,x,y+h-b,w,b,0,n.height()-b,w,b,n.width(),n.height(),alpha);
            }else{
                for(int row=0;row<3;row++)for(int col=0;col<3;col++){
                    int dx=col==0?0:col==1?l:w-r,dy=row==0?0:row==1?t:h-b;
                    int dw=col==0?l:col==1?w-l-r:r,dh=row==0?t:row==1?h-t-b:b;
                    int u=col==0?0:col==1?l:n.width()-r,v=row==0?0:row==1?t:n.height()-b;
                    int tw=col==0?l:col==1?n.width()-l-r:r,th=row==0?t:row==1?n.height()-t-b:b;
                    tile(out,pose,sprite,x+dx,y+dy,dw,dh,u,v,tw,th,n.width(),n.height(),alpha);
                }
            }
        }else if(scaling instanceof GuiSpriteScaling.Tile tiled)tile(out,pose,sprite,x,y,w,h,0,0,tiled.width(),tiled.height(),tiled.width(),tiled.height(),alpha);
        else quad(out,pose,sprite,x,y,w,h,0,0,1,1,alpha);
    }
    private static void tile(VertexConsumer out,Matrix4f pose,TextureAtlasSprite sprite,int x,int y,int w,int h,int u,int v,int tw,int th,int sw,int sh,float alpha){
        if(tw<=0||th<=0)return;
        for(int dy=0;dy<h;dy+=th)for(int dx=0;dx<w;dx+=tw){int cw=Math.min(tw,w-dx),ch=Math.min(th,h-dy);
            quad(out,pose,sprite,x+dx,y+dy,cw,ch,(float)u/sw,(float)v/sh,(float)(u+cw)/sw,(float)(v+ch)/sh,alpha);}
    }
    private static void quad(VertexConsumer out,Matrix4f pose,TextureAtlasSprite sprite,int x,int y,int w,int h,float u0,float v0,float u1,float v1,float alpha){
        if(w<=0||h<=0)return;float left=sprite.getU(u0),right=sprite.getU(u1),top=sprite.getV(v0),bottom=sprite.getV(v1);
        out.addVertex(pose,x,y,0).setUv(left,top).setColor(1F,1F,1F,alpha);out.addVertex(pose,x,y+h,0).setUv(left,bottom).setColor(1F,1F,1F,alpha);
        out.addVertex(pose,x+w,y+h,0).setUv(right,bottom).setColor(1F,1F,1F,alpha);out.addVertex(pose,x+w,y,0).setUv(right,top).setColor(1F,1F,1F,alpha);
    }
}
