package dev.vdfrunrender.runtime;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.client.model.geometry.IGeometryBakingContext;
import net.neoforged.neoforge.client.model.obj.ObjLoader;
import net.neoforged.neoforge.client.model.obj.ObjModel;
import net.neoforged.neoforge.client.textures.UnitTextureAtlasSprite;

import java.util.ArrayList;
import java.util.Set;

/**
 * G6-A production bake (thiết kế bản 5 §A0.2): chạy trong registry
 * APPLY-phase — clear chủ động modelCache+materialCache của ObjLoader
 * (idempotent, bytecode: 2 phép clear) rồi loadModel → bake public →
 * BakedModel.getQuads(null,null,random) → decode.
 *
 * Tính đúng không phụ thuộc thứ tự listener: nguồn resource đã mới từ
 * createReload (thay nguồn TRƯỚC mọi listener); clear chủ động vô hiệu
 * mọi cache cũ còn sót. KHÔNG bake trong render callback.
 *
 * Client-only (Minecraft.getResourceManager qua ObjLoader.manager) —
 * JUnit không gọi được; ranh giới: mọi bằng chứng bake THẬT là client
 * probe, không claim từ logic test.
 */
final class CustomMeshBaker {
    private CustomMeshBaker() {}

    /** Settings subset (bản 5): automaticCulling=false ⇒ mọi quad là
     *  unculled (không mất quad phẳng trục qua direction-cull); các flag
     *  khác theo mặc định NeoForge để quads khớp loader mặc định. */
    /**
     * Bake MỘT resource (gọi sau khi clearCache một lần cho cả batch —
     * review vòng 3 lỗi 4: KHÔNG clear theo từng resource trong hàm này).
     * Preflight đã chạy trong prepare-phase; hàm này chỉ loadModel + bake
     * public + decode. Client-only.
     */
    static CustomMeshResources.CollectedMesh bake(ResourceLocation resource) {
        var loader = ObjLoader.INSTANCE;
        var settings = new ObjModel.ModelSettings(resource, false, false, false, false, null);
        var model = loader.loadModel(settings);
        var baked = model.bake(BAKING_CONTEXT, null, material -> UnitTextureAtlasSprite.INSTANCE,
                IDENTITY_MODEL_STATE, null);
        var quads = new ArrayList<BakedQuad>();
        for (var quad : baked.getQuads(null, null, RandomSource.create())) quads.add(quad);
        if (quads.isEmpty()) throw new IllegalArgumentException(
                "CUSTOM_MESH resource baked to zero quads (OBJ must have faces with materials): " + resource);
        return VdfDefinitionRegistry.decode(quads);
    }

    /** Clear 2 cache của ObjLoader MỘT LẦN cho cả batch bake (apply-phase;
     *  idempotent — đúng hành vi onResourceManagerReload). */
    static void clearLoaderCache() {
        ObjLoader.INSTANCE.onResourceManagerReload(Minecraft.getInstance().getResourceManager());
    }

    /** ModelState identity (không quay/scale model trước khi submit). */
    private static final ModelState IDENTITY_MODEL_STATE = new ModelState() {
        @Override public com.mojang.math.Transformation getRotation() {
            return com.mojang.math.Transformation.identity();
        }
    };

    /** Baking context adapter (bản 5 §A0.1): mọi giá trị trung lập —
     *  getMaterial trả BLOCKS/missing (resolveDirtyMaterial null-safe của
     *  NeoForge áp), root transform identity, mọi component visible. */
    private static final IGeometryBakingContext BAKING_CONTEXT = new IGeometryBakingContext() {
        @Override public String getModelName() { return "runrender:custom_mesh"; }
        @Override public boolean hasMaterial(String name) { return false; }
        @Override public net.minecraft.client.resources.model.Material getMaterial(String name) {
            return new net.minecraft.client.resources.model.Material(
                    net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS,
                    net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
        }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean useBlockLight() { return false; }
        @Override public boolean useAmbientOcclusion() { return false; }
        @Override public ItemTransforms getTransforms() { return ItemTransforms.NO_TRANSFORMS; }
        @Override public com.mojang.math.Transformation getRootTransform() {
            return com.mojang.math.Transformation.identity();
        }
        @Override public ResourceLocation getRenderTypeHint() { return null; }
        @Override public boolean isComponentVisible(String component, boolean fallback) { return true; }
    };
}
