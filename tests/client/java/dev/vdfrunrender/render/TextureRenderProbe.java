package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model.Blend;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.*;
import java.util.*;

/** Opt-in GPU/resource reload check, using only its own title-screen client and private resource pack. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class TextureRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/texture-probe");
    private static final BasicRenderBackend BACKEND=new BasicRenderBackend();
    private static final Map<String,Object> REPORT=new LinkedHashMap<>();
    private static boolean started,ready,done;private static long beginning,revision;
    private static int[] haloBefore;private static Object haloType;private static Throwable reloadFailure;
    private static final ResourceLocation RING=ResourceLocation.parse("vdfrunrender:textures/vfx/ring_soft.png");
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.textureProbe")||done)return;
        var mc=Minecraft.getInstance();if(beginning==0)beginning=System.nanoTime();
        try {
            if(System.nanoTime()-beginning>90_000_000_000L)throw new IllegalStateException("Texture probe timeout");
            if(mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
            if(!started) {
                started=true;mc.options.pauseOnLostFocus=false;Files.createDirectories(OUTPUT);
                var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
                if(!snapshot.errors().isEmpty())throw new IllegalStateException(snapshot.errors().toString());
                REPORT.put("definitions",snapshot.definitions().size());revision=snapshot.revision();
                var cases=new ArrayList<Map<String,Object>>();
                for(String name:List.of("texture_sparks","texture_smoke","texture_halo")) {
                    String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
                    var plain=JsonParser.parseString(json).getAsJsonObject();
                    for(var material:plain.getAsJsonArray("materials"))material.getAsJsonObject().remove("texture");
                    int[] textured=render(json,name+".png"),untextured=render(plain.toString(),name+"-plain.png");
                    int differences=differences(textured,untextured);
                    if(differences<100)throw new IllegalStateException("No visible texture difference: "+name);
                    cases.add(Map.of("effect",name,"differentPixelsFromUntextured",differences));
                    if(name.equals("texture_halo")) {
                        haloBefore=textured;var shades=new HashSet<Integer>();for(int pixel:textured)shades.add(pixel);
                        REPORT.put("haloShades",shades.size());if(shades.size()<64)throw new IllegalStateException("Sprite alpha does not produce soft gradients");
                    }
                    if(name.equals("texture_sparks")) {
                        int warm=0;for(int pixel:textured)if((pixel&255)>((pixel>>>16)&255)+10)warm++;
                        REPORT.put("warmSparkPixels",warm);if(warm<30)throw new IllegalStateException("Particle material tint is missing");
                    }
                }
                REPORT.put("cases",cases);
                haloType=PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                boolean renderTypeReused=haloType==PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                REPORT.put("renderTypeReused",renderTypeReused);
                if(!renderTypeReused)throw new IllegalStateException("PlaybackRenderTypes.material must reuse one RenderType per (blend,texture) until the cache is cleared");
                var pack=Path.of("resourcepacks/texture-probe-reload");Files.createDirectories(pack.resolve("assets/vdfrunrender/textures/vfx"));
                Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"pack_format\":34,\"description\":\"Private texture reload probe\"}}");
                try(var input=Files.newInputStream(Path.of("../runtime/build/resources/main/assets/vdfrunrender/textures/vfx/ring_soft.png"));var image=com.mojang.blaze3d.platform.NativeImage.read(input)) {
                    image.applyToAllPixels(pixel->(pixel&0xff000000)|0x0000ff00);
                    image.writeToFile(pack.resolve("assets/vdfrunrender/textures/vfx/ring_soft.png"));
                }
                var repository=mc.getResourcePackRepository();repository.reload();
                var selected=new ArrayList<>(repository.getSelectedIds());String id="file/texture-probe-reload";
                if(!repository.isAvailable(id))throw new IllegalStateException("Private probe pack unavailable: "+repository.getAvailableIds());
                selected.add(id);repository.setSelected(selected);
                mc.reloadResourcePacks().whenCompleteAsync((unused,failure)->{reloadFailure=failure;ready=true;},mc);
            } else if(ready) {
                if(reloadFailure!=null)throw new IllegalStateException("Resource reload failed",reloadFailure);
                String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/texture_halo.vdf.json"));
                int[] after=render(json,"texture_halo-reloaded.png");int changed=differences(haloBefore,after);
                var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
                if(changed<100||snapshot.revision()<=revision||!snapshot.errors().isEmpty())throw new IllegalStateException("Reload did not update PNG/definitions");
                REPORT.put("reloadChangedPixels",changed);REPORT.put("revisionBefore",revision);REPORT.put("revisionAfter",snapshot.revision());
                boolean renderTypeInvalidated=haloType!=PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                REPORT.put("renderTypeInvalidated",renderTypeInvalidated);
                if(!renderTypeInvalidated)throw new IllegalStateException("clearTextureCache must drop cached textured RenderTypes after a resource reload; the pre-reload RenderType was still returned");
                REPORT.put("errorsAfterReload",snapshot.errors());REPORT.put("success",true);finish(mc);
            }
        } catch(Throwable failure) {
            REPORT.put("success",false);REPORT.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Texture probe failed",failure);finish(mc);
        }
    }
    private static int[] render(String json,String filename)throws Exception {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        var mc=Minecraft.getInstance();var modelView=RenderSystem.getModelViewStack();modelView.pushMatrix();modelView.identity();RenderSystem.applyModelViewMatrix();
        RenderSystem.backupProjectionMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(-2,2,-2,2,-10,10),VertexSorting.ORTHOGRAPHIC_Z);
        var target=new TextureTarget(512,512,true,false);
        try {
            for(int i=0;i<16&&GL11.glGetError()!=GL11.GL_NO_ERROR;i++){}
            RenderSystem.depthMask(true);target.setClearColor(.04F,.06F,.09F,1);target.clear(false);target.bindWrite(true);RenderSystem.setShaderColor(1,1,1,1);
            var effect=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            for(int tick=0;tick<24;tick++)effect.tick(.05);
            BACKEND.render(List.of(effect),new Camera(),1,mc.renderBuffers().bufferSource(),new Matrix4f());
            GL11.glFinish();int error=GL11.glGetError();if(error!=GL11.GL_NO_ERROR)throw new IllegalStateException("OpenGL error "+error+" in "+filename);
            try(var image=Screenshot.takeScreenshot(target)){image.writeToFile(OUTPUT.resolve(filename));return image.getPixelsRGBA();}
        } finally {
            target.destroyBuffers();modelView.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
    private static int differences(int[] before,int[] after){int count=0;for(int i=0;i<before.length;i++)if(before[i]!=after[i])count++;return count;}
    private static void finish(Minecraft mc) {
        done=true;try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(REPORT));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write texture probe report",failure);}
        VdfRunRenderMod.LOGGER.info("TEXTURE_PROBE {}",REPORT);mc.stop();
    }
}
