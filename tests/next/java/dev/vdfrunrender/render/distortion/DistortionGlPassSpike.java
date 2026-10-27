package dev.vdfrunrender.render.distortion;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Isolated OpenGL Render Pass Spike for G6-G DISTORTION_WAVE (Direction B).
 *
 * Encapsulates the complete OpenGL hardware and Blaze3D state contract:
 * 1. State Save & Restore (Oracle 2: 11 state dimensions + ModelView stack canary).
 * 2. Scissor isolation during snapshot blit and alpha clear.
 * 3. Framebuffer blit & neutralizing copyDepthFrom's unbind side-effect.
 * 4. Alpha channel normalization (glClear with glColorMask(false, false, false, true)).
 * 5. Depth-gated alpha masking via Full-Viewport Quad with glDepthFunc(GL_GREATER).
 * 6. Pre-draw ColorModulator reset and destination render state hand-off.
 *
 * NOTE: Prototyping spike only. Kept strictly within runtime/src/test/java.
 */
public final class DistortionGlPassSpike {

    private DistortionGlPassSpike() {}

    /**
     * Immutable snapshot of all 11 OpenGL and Blaze3D state dimensions before distortion pass.
     */
    public record SavedRenderState(
        int activeTexture,
        int activeUnitTextureBinding,
        int glTexture0Binding,
        int logicalShaderTexture0,
        boolean[] colorMask,
        float[] clearColor,
        boolean scissorTest,
        int[] scissorBox,
        boolean depthTest,
        boolean depthMask,
        int depthFunc,
        boolean blend,
        int srcRgb,
        int dstRgb,
        int srcAlpha,
        int dstAlpha,
        float[] shaderColor,
        int drawFbo,
        int readFbo,
        int[] viewport
    ) {}

    /**
     * Captures the full OpenGL and Blaze3D state before starting the distortion pass.
     * Uses strict unit switching order so unit bindings are preserved without corruption.
     */
    public static SavedRenderState saveState() {
        // 1. Active Texture Unit and Bindings
        int activeTex = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        int activeUnitBinding = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);

        int glTexture0Binding;
        if (activeTex == GL13C.GL_TEXTURE0) {
            glTexture0Binding = activeUnitBinding;
        } else {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            glTexture0Binding = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            GL13C.glActiveTexture(activeTex);
        }

        int logicalShaderTexture0 = RenderSystem.getShaderTexture(0);

        // 2. Color Mask & Clear Color
        boolean[] colorMask = new boolean[4];
        float[] clearColor = new float[4];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer bMask = stack.malloc(4);
            GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, bMask);
            colorMask[0] = bMask.get(0) != 0;
            colorMask[1] = bMask.get(1) != 0;
            colorMask[2] = bMask.get(2) != 0;
            colorMask[3] = bMask.get(3) != 0;

            FloatBuffer bColor = stack.mallocFloat(4);
            GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, bColor);
            clearColor[0] = bColor.get(0);
            clearColor[1] = bColor.get(1);
            clearColor[2] = bColor.get(2);
            clearColor[3] = bColor.get(3);
        }

        // 3. Scissor Test & Scissor Box
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        int[] scissorBox = new int[4];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer bScissor = stack.mallocInt(4);
            GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, bScissor);
            bScissor.get(scissorBox);
        }

        // 4. Depth Test, Write Mask & Depth Func
        boolean depthTest = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST);
        boolean depthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
        int depthFunc = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);

        // 5. Blend Enable & Separate Blend Equation
        boolean blend = GL11C.glIsEnabled(GL11C.GL_BLEND);
        int srcRgb = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB);
        int dstRgb = GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB);
        int srcAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA);
        int dstAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA);

        // 6. Shader Color (ColorModulator)
        float[] shaderColor = RenderSystem.getShaderColor().clone();

        // 7. Framebuffer & Viewport
        int drawFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        int readFbo = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int[] viewport = new int[4];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer bVp = stack.mallocInt(4);
            GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, bVp);
            bVp.get(viewport);
        }

        return new SavedRenderState(
            activeTex, activeUnitBinding, glTexture0Binding, logicalShaderTexture0,
            colorMask, clearColor, scissor, scissorBox,
            depthTest, depthMask, depthFunc,
            blend, srcRgb, dstRgb, srcAlpha, dstAlpha,
            shaderColor, drawFbo, readFbo, viewport
        );
    }

    /**
     * Completely restores all 11 OpenGL and Blaze3D state dimensions.
     * Enforces strict order and active texture restoration.
     */
    public static void restoreState(SavedRenderState state) {
        if (state == null) return;

        // 1. Framebuffer & Viewport
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, state.drawFbo());
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, state.readFbo());
        GlStateManager._viewport(state.viewport()[0], state.viewport()[1], state.viewport()[2], state.viewport()[3]);

        // 2. Color Mask & Clear Color
        GlStateManager._colorMask(state.colorMask()[0], state.colorMask()[1], state.colorMask()[2], state.colorMask()[3]);
        GlStateManager._clearColor(state.clearColor()[0], state.clearColor()[1], state.clearColor()[2], state.clearColor()[3]);

        // 3. Scissor Test & Box
        if (state.scissorTest()) {
            GlStateManager._enableScissorTest();
        } else {
            GlStateManager._disableScissorTest();
        }
        GlStateManager._scissorBox(state.scissorBox()[0], state.scissorBox()[1], state.scissorBox()[2], state.scissorBox()[3]);

        // 4. Texture Units & Bindings
        // (a) Restore Texture 0 binding
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(state.glTexture0Binding());

        // (b) If original active unit was not unit 0, restore its binding
        if (state.activeTexture() != GL13C.GL_TEXTURE0) {
            GlStateManager._activeTexture(state.activeTexture());
            GlStateManager._bindTexture(state.activeUnitTextureBinding());
        }

        // (c) Restore active unit
        GlStateManager._activeTexture(state.activeTexture());

        // (d) Restore Blaze3D logical shader texture
        RenderSystem.setShaderTexture(0, state.logicalShaderTexture0());

        // 5. Depth Test, Write Mask & Depth Func
        if (state.depthTest()) {
            GlStateManager._enableDepthTest();
        } else {
            GlStateManager._disableDepthTest();
        }
        GlStateManager._depthMask(state.depthMask());
        GlStateManager._depthFunc(state.depthFunc());

        // 6. Blend & Blend Func Separate
        if (state.blend()) {
            GlStateManager._enableBlend();
        } else {
            GlStateManager._disableBlend();
        }
        GlStateManager._blendFuncSeparate(state.srcRgb(), state.dstRgb(), state.srcAlpha(), state.dstAlpha());

        // 7. Shader Color (ColorModulator)
        RenderSystem.setShaderColor(state.shaderColor()[0], state.shaderColor()[1], state.shaderColor()[2], state.shaderColor()[3]);
    }

    /**
     * Executes the Snapshot, Depth Copy, Alpha Normalization, and Depth-Gated Mask steps:
     * 1. Disables scissor test so the entire buffer is copied and cleared.
     * 2. Copies depth and color from mainTarget to snapshotTarget.
     * 3. Re-binds snapshotTarget draw FBO (neutralizing copyDepthFrom's unbind to 0).
     * 4. Normalizes alpha channel of snapshotTarget to 1.0F via glColorMask + glClear.
     * 5. Sets up depth test GL_GREATER and renders full-viewport quad to mask foreground to alpha 0.0F.
     */
    public static void executeSnapshotAndMask(RenderTarget mainTarget,
                                             RenderTarget snapshotTarget,
                                             float zMask,
                                             int width,
                                             int height,
                                             Runnable maskQuadRenderer) {
        // Step 1: Disable scissor test during copy and clear, and ensure depth mask is enabled for depth blit
        GlStateManager._disableScissorTest();
        GlStateManager._depthMask(true);
        GL11C.glFlush();

        // Step 2: Copy Depth from mainTarget
        // Note: copyDepthFrom calls _glBindFramebuffer(36160, 0) at the end!
        snapshotTarget.copyDepthFrom(mainTarget);

        // Step 3: Re-bind snapshotTarget draw FBO immediately!
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, snapshotTarget.frameBufferId);

        // Step 4: Blit Color from mainTarget to snapshotTarget
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, mainTarget.frameBufferId);
        GlStateManager._glBlitFrameBuffer(
            0, 0, width, height,
            0, 0, width, height,
            GL11C.GL_COLOR_BUFFER_BIT,
            GL11C.GL_NEAREST
        );

        // Step 5: Normalize Alpha channel to 1.0F
        // glColorMask(false, false, false, true) ensures RGB channels are completely protected.
        GlStateManager._colorMask(false, false, false, true);
        GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT, false);

        // Step 6: Depth-Gated Alpha Mask Pass (Full-Viewport Quad)
        snapshotTarget.setFilterMode(GL11C.GL_NEAREST);
        GlStateManager._viewport(0, 0, snapshotTarget.width, snapshotTarget.height);

        // Disable blending so mask quad directly overwrites Alpha = 0.0 without alpha blending
        GlStateManager._disableBlend();

        // Alpha write only; do not modify depth buffer
        GlStateManager._colorMask(false, false, false, true);
        GlStateManager._depthMask(false);
        GlStateManager._enableDepthTest();
        GlStateManager._depthFunc(GL11C.GL_GREATER);

        // Mask color has alpha = 0.0F
        RenderSystem.setShaderColor(0.0f, 0.0f, 0.0f, 0.0f);

        if (maskQuadRenderer != null) {
            maskQuadRenderer.run();
        }
    }

    /**
     * Prepares the Destination Framebuffer and Pipeline state for Distortion Mesh Drawing:
     * 1. Re-binds destination framebuffer and restores viewport.
     * 2. Resets ColorModulator to (1.0, 1.0, 1.0, 1.0).
     * 3. Enables RGB writes (colorMask = true, true, true, true).
     * 4. Configures GL_LEQUAL depth test (depthMask = false).
     * 5. Configures straight-alpha blending.
     * 6. Binds snapshotTarget texture to unit 0 with NEAREST filtering.
     */
    public static void prepareDistortionDraw(int destinationFbo,
                                            int[] destinationViewport,
                                            int snapshotTextureId) {
        // Rebind destination framebuffer & viewport
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, destinationFbo);
        GlStateManager._viewport(destinationViewport[0], destinationViewport[1], destinationViewport[2], destinationViewport[3]);

        // CRITICAL: Reset ColorModulator before draw pass, otherwise distortion renders black/invisible!
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        // Re-enable RGB writes
        GlStateManager._colorMask(true, true, true, true);

        // Destination Depth Test: GL_LEQUAL without depth buffer writes
        GlStateManager._enableDepthTest();
        GlStateManager._depthMask(false);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL);

        // Straight-Alpha Blending
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(
            GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA,
            GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA
        );

        // Bind snapshot texture to Unit 0
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(snapshotTextureId);
        RenderSystem.setShaderTexture(0, snapshotTextureId);
    }

    @FunctionalInterface
    public interface PassAction {
        void execute() throws Exception;
    }

    /**
     * Helper that OWNS the execution scope of a pass:
     * 1. Saves all 11 OpenGL and Blaze3D state dimensions.
     * 2. Backups Blaze3D Projection Matrix via RenderSystem.backupProjectionMatrix().
     * 3. Pushes Blaze3D ModelView Matrix stack via RenderSystem.getModelViewStack().pushMatrix().
     * 4. In try block:
     *    - Sets ModelView to identity for the pass.
     *    - Executes the pass action.
     * 5. In finally block:
     *    - Pops Blaze3D ModelView Matrix stack via RenderSystem.getModelViewStack().popMatrix().
     *    - Restores Blaze3D Projection Matrix via RenderSystem.restoreProjectionMatrix().
     *    - Restores all 11 OpenGL and Blaze3D state dimensions via restoreState(savedState).
     */
    public static void executePassScoped(PassAction action) throws Exception {
        SavedRenderState saved = saveState();
        RenderSystem.backupProjectionMatrix();
        org.joml.Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        try {
            modelView.identity();
            action.execute();
        } finally {
            modelView.popMatrix();
            RenderSystem.restoreProjectionMatrix();
            restoreState(saved);
        }
    }
}
