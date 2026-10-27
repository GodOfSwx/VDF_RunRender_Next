package dev.vdfrunrender.render;
import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import dev.archetype.vfx.core.Model.Blend;
import java.util.*;
/** Independent basic pass registry; future backends can replace these without changing Core or UI. */
public final class PlaybackRenderTypes extends RenderType {
    private PlaybackRenderTypes(){super("unused",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,256,false,false,()->{},()->{});}
    private static final TransparencyStateShard ALPHA_ADDITIVE=new TransparencyStateShard("rrnext_alpha_additive",()->{
        RenderSystem.enableBlend();RenderSystem.blendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
    },()->{RenderSystem.disableBlend();RenderSystem.defaultBlendFunc();});
    public static final RenderType OPAQUE=create("rrnext_opaque",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,4096,false,false,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setCullState(NO_CULL).setWriteMaskState(COLOR_DEPTH_WRITE).createCompositeState(false));
    public static final RenderType ALPHA=create("rrnext_alpha",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,4096,false,true,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    public static final RenderType ADDITIVE=create("rrnext_additive",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,4096,false,false,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setTransparencyState(ALPHA_ADDITIVE).setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    public static final RenderType WIRE=create("rrnext_wire",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.DEBUG_LINES,4096,false,false,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    public static final RenderType WAKE_DOME_ALPHA=create("rrnext_wake_dome_alpha",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.TRIANGLES,4096,false,true,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL).setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    public static final RenderType WAKE_DOME_ADDITIVE=create("rrnext_wake_dome_additive",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.TRIANGLES,4096,false,false,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setTransparencyState(ALPHA_ADDITIVE).setCullState(NO_CULL).setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    private static final Map<Blend,RenderType> ENERGY_COLORS=new EnumMap<>(Blend.class);
    private static final Map<Blend,RenderType> FLUID_SURFACES=new EnumMap<>(Blend.class);
    /** Density surfaces use vanilla POSITION_COLOR with triangle topology and no custom shader. */
    public static RenderType fluidSurface(Blend blend){
        if(blend!=Blend.ALPHA&&blend!=Blend.OPAQUE)throw new IllegalArgumentException("Fluid surfaces require ALPHA or OPAQUE blending");
        return FLUID_SURFACES.computeIfAbsent(blend,value->{
            var state=CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setCullState(CULL)
                .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(value==Blend.OPAQUE?COLOR_DEPTH_WRITE:COLOR_WRITE);
            if(value==Blend.ALPHA)state.setTransparencyState(TRANSLUCENT_TRANSPARENCY);
            return create("rrnext_fluid_surface_"+value.name().toLowerCase(Locale.ROOT),DefaultVertexFormat.POSITION_COLOR,
                VertexFormat.Mode.TRIANGLES,4096,false,value==Blend.ALPHA,state.createCompositeState(false));
        });
    }
    public static RenderType energyColor(Blend blend){return ENERGY_COLORS.computeIfAbsent(blend,value->{
        var state=CompositeState.builder().setShaderState(POSITION_COLOR_SHADER).setCullState(CULL).setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(value==Blend.OPAQUE?COLOR_DEPTH_WRITE:COLOR_WRITE);
        if(value==Blend.ALPHA)state.setTransparencyState(TRANSLUCENT_TRANSPARENCY);else if(value==Blend.ADDITIVE)state.setTransparencyState(ALPHA_ADDITIVE);
        return create("rrnext_energy_"+value.name(),DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,4096,false,value==Blend.ALPHA,state.createCompositeState(false));
    });}
    private static final Map<Blend,Map<ResourceLocation,RenderType>> TEXTURED=new EnumMap<>(Blend.class);
    private static final Map<Blend,Map<ResourceLocation,RenderType>> SPHERE_TEXTURED=new EnumMap<>(Blend.class);
    public static RenderType material(Blend blend,ResourceLocation texture) {
        if(texture==null)return switch(blend){case OPAQUE->OPAQUE;case ALPHA->ALPHA;case ADDITIVE->ADDITIVE;};
        return TEXTURED.computeIfAbsent(blend,ignored->new HashMap<>()).computeIfAbsent(texture,id->textured(blend,id));
    }
    public static RenderType sphereMaterial(Blend blend,ResourceLocation texture) {
        if(texture==null)return material(blend,null);
        return SPHERE_TEXTURED.computeIfAbsent(blend,ignored->new HashMap<>()).computeIfAbsent(texture,id->textured(blend,id,true));
    }
    private static RenderType textured(Blend blend,ResourceLocation texture) {return textured(blend,texture,false);}
    private static RenderType textured(Blend blend,ResourceLocation texture,boolean sphere) {
        var state=CompositeState.builder()
            .setShaderState(new ShaderStateShard(GameRenderer::getRendertypeBeaconBeamShader))
            .setTextureState(new TextureStateShard(texture,true,false))
            .setCullState(sphere?CULL:NO_CULL).setDepthTestState(LEQUAL_DEPTH_TEST)
            .setWriteMaskState(blend==Blend.OPAQUE?COLOR_DEPTH_WRITE:COLOR_WRITE);
        if(blend==Blend.ALPHA)state.setTransparencyState(TRANSLUCENT_TRANSPARENCY);
        else if(blend==Blend.ADDITIVE)state.setTransparencyState(ALPHA_ADDITIVE);
        return create((sphere?"rrnext_sphere_png_":"rrnext_png_")+blend.name().toLowerCase(Locale.ROOT)+"_"+texture,DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
            VertexFormat.Mode.QUADS,4096,false,blend==Blend.ALPHA,state.createCompositeState(false));
    }
    private static final Map<Blend, RenderType> MESH_COLORS_CULL = new EnumMap<>(Blend.class);
    private static final Map<Blend, RenderType> MESH_COLORS_NOCULL = new EnumMap<>(Blend.class);
    private static final Map<Blend, Map<ResourceLocation, RenderType>> MESH_TEXTURED_CULL = new EnumMap<>(Blend.class);
    private static final Map<Blend, Map<ResourceLocation, RenderType>> MESH_TEXTURED_NOCULL = new EnumMap<>(Blend.class);

    /**
     * Dedicated vanilla triangle RenderType for dynamic V2 meshes (cloth, tubular rods).
     * Uses vanilla POSITION_COLOR for untextured and beacon-beam shader for textured meshes.
     */
    public static RenderType dynamicMesh(Blend blend, ResourceLocation texture, boolean cull) {
        if (blend != Blend.OPAQUE && blend != Blend.ADDITIVE) {
            throw new IllegalArgumentException("Dynamic mesh requires OPAQUE or ADDITIVE blending; ALPHA is unsupported for dynamic meshes");
        }
        if (texture == null) {
            Map<Blend, RenderType> cache = cull ? MESH_COLORS_CULL : MESH_COLORS_NOCULL;
            return cache.computeIfAbsent(blend, value -> {
                var state = CompositeState.builder()
                        .setShaderState(POSITION_COLOR_SHADER)
                        .setCullState(cull ? CULL : NO_CULL)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setWriteMaskState(value == Blend.OPAQUE ? COLOR_DEPTH_WRITE : COLOR_WRITE);
                if (value == Blend.ADDITIVE) state.setTransparencyState(ALPHA_ADDITIVE);
                return create("rrnext_mesh_" + (cull ? "cull_" : "nocull_") + value.name().toLowerCase(Locale.ROOT),
                        DefaultVertexFormat.POSITION_COLOR,
                        VertexFormat.Mode.TRIANGLES, 4096, false, false, state.createCompositeState(false));
            });
        }
        Map<Blend, Map<ResourceLocation, RenderType>> outer = cull ? MESH_TEXTURED_CULL : MESH_TEXTURED_NOCULL;
        return outer.computeIfAbsent(blend, ignored -> new HashMap<>()).computeIfAbsent(texture, id -> {
            var state = CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GameRenderer::getRendertypeBeaconBeamShader))
                    .setTextureState(new TextureStateShard(id, true, false))
                    .setCullState(cull ? CULL : NO_CULL)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(blend == Blend.OPAQUE ? COLOR_DEPTH_WRITE : COLOR_WRITE);
            if (blend == Blend.ADDITIVE) state.setTransparencyState(ALPHA_ADDITIVE);
            return create("rrnext_mesh_png_" + (cull ? "cull_" : "nocull_") + blend.name().toLowerCase(Locale.ROOT) + "_" + id,
                    DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                    VertexFormat.Mode.TRIANGLES, 4096, false, false, state.createCompositeState(false));
        });
    }

    /** Render-thread invalidation; uploaded images remain owned by Minecraft's TextureManager. */
    public static void clearTextureCache(){
        TEXTURED.clear();
        SPHERE_TEXTURED.clear();
        MESH_TEXTURED_CULL.clear();
        MESH_TEXTURED_NOCULL.clear();
    }

}
