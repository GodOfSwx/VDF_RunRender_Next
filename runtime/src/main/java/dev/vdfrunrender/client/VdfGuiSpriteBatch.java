package dev.vdfrunrender.client;

import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.gui.GuiSpriteScaling;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Same atlas and nine-slice layout as vanilla; quads share a VertexConsumer instead of immediate uploads. */
final class VdfGuiSpriteBatch extends RenderType {
    private static final Map<ResourceLocation, RenderType> TYPES = new ConcurrentHashMap<>();

    private VdfGuiSpriteBatch() {
        super("unused", DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 256, false, false, () -> {}, () -> {});
    }

    private static RenderType type(ResourceLocation atlas) {
        return TYPES.computeIfAbsent(atlas, key -> create(
                "rrnext_gui_sprite",
                DefaultVertexFormat.POSITION_TEX_COLOR,
                VertexFormat.Mode.QUADS,
                4096,
                false,
                false,
                CompositeState.builder()
                        .setShaderState(new ShaderStateShard(GameRenderer::getPositionTexColorShader))
                        .setTextureState(new TextureStateShard(key, false, false))
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setCullState(NO_CULL)
                        .setWriteMaskState(COLOR_WRITE)
                        .createCompositeState(false)
        ));
    }

    static void draw(GuiGraphics graphics, ResourceLocation id, int x, int y, int w, int h, float alpha) {
        if (w <= 0 || h <= 0 || alpha <= 0F) return;
        float a = Math.clamp(alpha, 0F, 1F);
        var manager = Minecraft.getInstance().getGuiSprites();
        var sprite = manager.getSprite(id);
        var scaling = manager.getSpriteScaling(sprite);
        var out = graphics.bufferSource().getBuffer(type(sprite.atlasLocation()));
        var pose = graphics.pose().last().pose();

        if (scaling instanceof GuiSpriteScaling.NineSlice n) {
            int bl = n.border().left(), br = n.border().right(), bt = n.border().top(), bb = n.border().bottom();
            int l = bl + br > w ? (int) ((long) w * bl / (bl + br)) : bl;
            int r = bl + br > w ? w - l : br;
            int t = bt + bb > h ? (int) ((long) h * bt / (bt + bb)) : bt;
            int b = bt + bb > h ? h - t : bb;
            int cw = w - l - r, ch = h - t - b;
            int uCenter = bl, vCenter = bt;
            int twCenter = n.width() - bl - br, thCenter = n.height() - bt - bb;

            // 4 Góc
            subQuad(out, pose, sprite, x, y, l, t, 0, 0, l, t, n.width(), n.height(), a);
            subQuad(out, pose, sprite, x + w - r, y, r, t, n.width() - r, 0, r, t, n.width(), n.height(), a);
            subQuad(out, pose, sprite, x, y + h - b, l, b, 0, n.height() - b, l, b, n.width(), n.height(), a);
            subQuad(out, pose, sprite, x + w - r, y + h - b, r, b, n.width() - r, n.height() - b, r, b, n.width(), n.height(), a);

            // 4 Cạnh & Ô trung tâm
            tile(out, pose, sprite, x + l, y, cw, t, uCenter, 0, twCenter, t, n.width(), n.height(), a);
            tile(out, pose, sprite, x + l, y + h - b, cw, b, uCenter, n.height() - b, twCenter, b, n.width(), n.height(), a);
            tile(out, pose, sprite, x, y + t, l, ch, 0, vCenter, l, thCenter, n.width(), n.height(), a);
            tile(out, pose, sprite, x + w - r, y + t, r, ch, n.width() - r, vCenter, r, thCenter, n.width(), n.height(), a);
            tile(out, pose, sprite, x + l, y + t, cw, ch, uCenter, vCenter, twCenter, thCenter, n.width(), n.height(), a);
        } else if (scaling instanceof GuiSpriteScaling.Tile tiled) {
            tile(out, pose, sprite, x, y, w, h, 0, 0, tiled.width(), tiled.height(), tiled.width(), tiled.height(), a);
        } else {
            quad(out, pose, sprite, x, y, w, h, 0F, 0F, 1F, 1F, a);
        }
    }

    private static void tile(VertexConsumer out, Matrix4f pose, TextureAtlasSprite sprite,
                             int x, int y, int w, int h, int u, int v, int tw, int th, int sw, int sh, float alpha) {
        if (w <= 0 || h <= 0 || tw <= 0 || th <= 0) return;
        for (int dy = 0; dy < h; dy += th) {
            for (int dx = 0; dx < w; dx += tw) {
                int cw = Math.min(tw, w - dx), ch = Math.min(th, h - dy);
                subQuad(out, pose, sprite, x + dx, y + dy, cw, ch, u, v, cw, ch, sw, sh, alpha);
            }
        }
    }

    private static void subQuad(VertexConsumer out, Matrix4f pose, TextureAtlasSprite sprite,
                                int x, int y, int w, int h, int u, int v, int uw, int vh, int sw, int sh, float alpha) {
        if (w <= 0 || h <= 0 || sw <= 0 || sh <= 0) return;
        quad(out, pose, sprite, x, y, w, h, (float) u / sw, (float) v / sh, (float) (u + uw) / sw, (float) (v + vh) / sh, alpha);
    }

    private static void quad(VertexConsumer out, Matrix4f pose, TextureAtlasSprite sprite,
                             int x, int y, int w, int h, float u0, float v0, float u1, float v1, float alpha) {
        if (w <= 0 || h <= 0) return;
        float left = sprite.getU(u0), right = sprite.getU(u1), top = sprite.getV(v0), bottom = sprite.getV(v1);
        out.addVertex(pose, x, y, 0).setUv(left, top).setColor(1F, 1F, 1F, alpha);
        out.addVertex(pose, x, y + h, 0).setUv(left, bottom).setColor(1F, 1F, 1F, alpha);
        out.addVertex(pose, x + w, y + h, 0).setUv(right, bottom).setColor(1F, 1F, 1F, alpha);
        out.addVertex(pose, x + w, y, 0).setUv(right, top).setColor(1F, 1F, 1F, alpha);
    }
}