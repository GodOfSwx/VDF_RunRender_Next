package dev.vdfrunrender.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.function.Supplier;

/**
 * G6-G Phase 3: OpenGL & Blaze3D State Capture and Restoration Contract.
 *
 * Saves and restores all state dimensions across the distortion rendering pass:
 * 1. Active Texture Unit & 2D Bindings (Active Unit + Unit 0).
 * 2. Blaze3D logical shader texture (RenderSystem.getShaderTexture(0)).
 * 3. Color write mask (GL_COLOR_WRITEMASK).
 * 4. Clear color (GL_COLOR_CLEAR_VALUE).
 * 5. Scissor test enable & Scissor box (GL_SCISSOR_TEST, GL_SCISSOR_BOX).
 * 6. Depth test enable, depth write mask & depth func (GL_DEPTH_TEST, GL_DEPTH_WRITEMASK, GL_DEPTH_FUNC).
 * 7. Blend enable & separate blend func (GL_BLEND, GL_BLEND_SRC_RGB, etc.).
 * 8. Shader color / ColorModulator (RenderSystem.getShaderColor()).
 * 9. Draw and Read Framebuffers (GL_DRAW_FRAMEBUFFER_BINDING, GL_READ_FRAMEBUFFER_BINDING).
 * 10. Viewport (GL_VIEWPORT).
 * 11. ModelView stack & Projection matrix (handled in scope helper).
 * 12. GL Shader Program (GL_CURRENT_PROGRAM).
 * 13. Vertex Array Object (GL_VERTEX_ARRAY_BINDING).
 * 14. Array Buffer Binding (GL_ARRAY_BUFFER_BINDING).
 * 15. Blaze3D Logical Shader (RenderSystem.getShader()).
 *
 * Implements zero steady-state heap allocation by reusing mutable SavedRenderState scratch.
 */
public final class DistortionGlState {

    private DistortionGlState() {}

    public static final class SavedRenderState {
        private final ByteBuffer scratchBuffer = ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.nativeOrder());
        private final FloatBuffer scratchFloat = scratchBuffer.asFloatBuffer();
        private final IntBuffer scratchInt = scratchBuffer.asIntBuffer();

        public int activeTexture;
        public int activeUnitTextureBinding;
        public int glTexture0Binding;
        public int logicalShaderTexture0;
        public final boolean[] colorMask = new boolean[4];
        public final float[] clearColor = new float[4];
        public boolean scissorTest;
        public final int[] scissorBox = new int[4];
        public boolean depthTest;
        public boolean depthMask;
        public int depthFunc;
        public boolean blend;
        public int srcRgb;
        public int dstRgb;
        public int srcAlpha;
        public int dstAlpha;
        public final float[] shaderColor = new float[4];
        public int drawFbo;
        public int readFbo;
        public final int[] viewport = new int[4];
        public int glProgram;
        public int vao;
        public int arrayBuffer;
        public ShaderInstance logicalShader;

        private final Supplier<ShaderInstance> logicalShaderSupplier = () -> logicalShader;

        // Record-style accessors to maintain full compatibility with existing tests
        public int activeTexture() { return activeTexture; }
        public int activeUnitTextureBinding() { return activeUnitTextureBinding; }
        public int glTexture0Binding() { return glTexture0Binding; }
        public int logicalShaderTexture0() { return logicalShaderTexture0; }
        public boolean[] colorMask() { return colorMask; }
        public float[] clearColor() { return clearColor; }
        public boolean scissorTest() { return scissorTest; }
        public int[] scissorBox() { return scissorBox; }
        public boolean depthTest() { return depthTest; }
        public boolean depthMask() { return depthMask; }
        public int depthFunc() { return depthFunc; }
        public boolean blend() { return blend; }
        public int srcRgb() { return srcRgb; }
        public int dstRgb() { return dstRgb; }
        public int srcAlpha() { return srcAlpha; }
        public int dstAlpha() { return dstAlpha; }
        public float[] shaderColor() { return shaderColor; }
        public int drawFbo() { return drawFbo; }
        public int readFbo() { return readFbo; }
        public int[] viewport() { return viewport; }
        public int glProgram() { return glProgram; }
        public int vao() { return vao; }
        public int arrayBuffer() { return arrayBuffer; }
        public ShaderInstance logicalShader() { return logicalShader; }
    }

    public static SavedRenderState saveState() {
        SavedRenderState state = new SavedRenderState();
        saveState(state);
        return state;
    }

    private static int queryInt(int pname, SavedRenderState state) {
        state.scratchInt.clear();
        GL11C.glGetIntegerv(pname, state.scratchInt);
        return state.scratchInt.get(0);
    }

    private static boolean queryBoolean(int pname, SavedRenderState state) {
        state.scratchBuffer.clear();
        GL11C.glGetBooleanv(pname, state.scratchBuffer);
        return state.scratchBuffer.get(0) != 0;
    }


    public static void saveState(SavedRenderState state) {
        if (state == null) return;


        // 1. Active Texture Unit and Bindings
        int activeTex = queryInt(GL13C.GL_ACTIVE_TEXTURE, state);
        int activeUnitBinding = queryInt(GL11C.GL_TEXTURE_BINDING_2D, state);

        int glTexture0Binding;
        if (activeTex == GL13C.GL_TEXTURE0) {
            glTexture0Binding = activeUnitBinding;
        } else {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            glTexture0Binding = queryInt(GL11C.GL_TEXTURE_BINDING_2D, state);
            GL13C.glActiveTexture(activeTex);
        }

        state.activeTexture = activeTex;
        state.activeUnitTextureBinding = activeUnitBinding;
        state.glTexture0Binding = glTexture0Binding;
        state.logicalShaderTexture0 = RenderSystem.getShaderTexture(0);

        // 2. Query color mask, clear color, scissor box, and viewport via pre-allocated direct buffers
        state.scratchBuffer.clear();
        GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, state.scratchBuffer);
        state.colorMask[0] = state.scratchBuffer.get(0) != 0;
        state.colorMask[1] = state.scratchBuffer.get(1) != 0;
        state.colorMask[2] = state.scratchBuffer.get(2) != 0;
        state.colorMask[3] = state.scratchBuffer.get(3) != 0;

        state.scratchFloat.clear();
        GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, state.scratchFloat);
        state.clearColor[0] = state.scratchFloat.get(0);
        state.clearColor[1] = state.scratchFloat.get(1);
        state.clearColor[2] = state.scratchFloat.get(2);
        state.clearColor[3] = state.scratchFloat.get(3);

        state.scratchInt.clear();
        GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, state.scratchInt);
        state.scissorBox[0] = state.scratchInt.get(0);
        state.scissorBox[1] = state.scratchInt.get(1);
        state.scissorBox[2] = state.scratchInt.get(2);
        state.scissorBox[3] = state.scratchInt.get(3);

        state.scratchInt.clear();
        GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, state.scratchInt);
        state.viewport[0] = state.scratchInt.get(0);
        state.viewport[1] = state.scratchInt.get(1);
        state.viewport[2] = state.scratchInt.get(2);
        state.viewport[3] = state.scratchInt.get(3);

        // 3. Scissor & Depth
        state.scissorTest = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        state.depthTest = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST);
        state.depthMask = queryBoolean(GL11C.GL_DEPTH_WRITEMASK, state);
        state.depthFunc = queryInt(GL11C.GL_DEPTH_FUNC, state);

        // 4. Blend
        state.blend = GL11C.glIsEnabled(GL11C.GL_BLEND);
        state.srcRgb = queryInt(GL14C.GL_BLEND_SRC_RGB, state);
        state.dstRgb = queryInt(GL14C.GL_BLEND_DST_RGB, state);
        state.srcAlpha = queryInt(GL14C.GL_BLEND_SRC_ALPHA, state);
        state.dstAlpha = queryInt(GL14C.GL_BLEND_DST_ALPHA, state);

        // 5. Shader Color
        float[] sc = RenderSystem.getShaderColor();
        state.shaderColor[0] = sc[0];
        state.shaderColor[1] = sc[1];
        state.shaderColor[2] = sc[2];
        state.shaderColor[3] = sc[3];

        // 6. Framebuffers
        state.drawFbo = queryInt(GL30C.GL_DRAW_FRAMEBUFFER_BINDING, state);
        state.readFbo = queryInt(GL30C.GL_READ_FRAMEBUFFER_BINDING, state);

        // 7. GL Program, VAO, VBO & Blaze3D logical shader
        state.glProgram = queryInt(GL20C.GL_CURRENT_PROGRAM, state);
        state.vao = queryInt(GL30C.GL_VERTEX_ARRAY_BINDING, state);
        state.arrayBuffer = queryInt(GL15C.GL_ARRAY_BUFFER_BINDING, state);
        state.logicalShader = RenderSystem.getShader();
    }


    public static void restoreState(SavedRenderState state) {
        if (state == null) return;

        // 0. Cleanup active shader & reset internal ShaderInstance cache (lastProgramId, lastAppliedShader).
        // MUST execute BEFORE restoring texture bindings (Step 4), because ShaderInstance.clear() unbinds samplers to 0!
        ShaderInstance currentShader = RenderSystem.getShader();
        if (currentShader != null) {
            try {
                currentShader.clear();
            } catch (Throwable ignored) {}
        }

        // 1. Framebuffers & Viewport
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, state.drawFbo);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, state.readFbo);
        GlStateManager._viewport(state.viewport[0], state.viewport[1], state.viewport[2], state.viewport[3]);
        GL11C.glViewport(state.viewport[0], state.viewport[1], state.viewport[2], state.viewport[3]);

        // 2. Color Mask & Clear Color — raw GL mirrors the cache write (see step 5 for why both).
        GlStateManager._colorMask(state.colorMask[0], state.colorMask[1], state.colorMask[2], state.colorMask[3]);
        GL11C.glColorMask(state.colorMask[0], state.colorMask[1], state.colorMask[2], state.colorMask[3]);
        GL11C.glClearColor(state.clearColor[0], state.clearColor[1], state.clearColor[2], state.clearColor[3]);
        GlStateManager._clearColor(state.clearColor[0], state.clearColor[1], state.clearColor[2], state.clearColor[3]);

        // 3. Scissor Test & Box — raw GL mirrors the cache write (see step 5 for why both).
        if (state.scissorTest) {
            GlStateManager._enableScissorTest();
            GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        } else {
            GlStateManager._disableScissorTest();
            GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        }
        GlStateManager._scissorBox(state.scissorBox[0], state.scissorBox[1], state.scissorBox[2], state.scissorBox[3]);
        GL11C.glScissor(state.scissorBox[0], state.scissorBox[1], state.scissorBox[2], state.scissorBox[3]);

        // 4. Texture Units & Bindings (restored AFTER shader cleanup has unbound samplers)
        // _activeTexture has no cache, but _bindTexture does, so the raw bind mirrors it.
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, state.glTexture0Binding);
        GlStateManager._bindTexture(state.glTexture0Binding);

        if (state.activeTexture != GL13C.GL_TEXTURE0) {
            GlStateManager._activeTexture(state.activeTexture);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, state.activeUnitTextureBinding);
            GlStateManager._bindTexture(state.activeUnitTextureBinding);
        }

        GlStateManager._activeTexture(state.activeTexture);
        GL13C.glActiveTexture(state.activeTexture);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, state.activeUnitTextureBinding);
        RenderSystem.setShaderTexture(0, state.logicalShaderTexture0);

        // 5. Depth Test, Write Mask & Depth Func
        //
        // Every setter below is also issued through raw GL, and that is not belt-and-braces.
        // GlStateManager's setters short-circuit when the value matches their cache:
        //
        //     if (wanted != this.cached) { this.cached = wanted; glEnable/glDisable(...); }
        //
        // saveState reads the driver with glIsEnabled/glGetInteger, so the snapshot is what GL holds,
        // but the cache is a separate bookkeeping copy that only these setters maintain. Once the two
        // disagree - which they do after a pass that changed GL behind the cache's back - restoring the
        // snapshot no longer reaches the driver: the cache sees "already on", skips glEnable, and the
        // previous state is not restored at all. Measured on the volume probe: depth test left disabled
        // after two overlapping volume fields rendered.
        //
        // Keeping both calls restores the driver *and* leaves the cache agreeing with it, so the next
        // caller is not misled either. Doing only the raw call would fix this frame and desync the next.

        if (state.depthTest) {
            GlStateManager._enableDepthTest();
            GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        } else {
            GlStateManager._disableDepthTest();
            GL11C.glDisable(GL11C.GL_DEPTH_TEST);
        }
        GlStateManager._depthMask(state.depthMask);
        GL11C.glDepthMask(state.depthMask);
        GlStateManager._depthFunc(state.depthFunc);
        GL11C.glDepthFunc(state.depthFunc);

        // 6. Blend & Blend Func Separate — raw GL for the same cache reason as step 5.
        if (state.blend) {
            GlStateManager._enableBlend();
            GL11C.glEnable(GL11C.GL_BLEND);
        } else {
            GlStateManager._disableBlend();
            GL11C.glDisable(GL11C.GL_BLEND);
        }
        GlStateManager._blendFuncSeparate(state.srcRgb, state.dstRgb, state.srcAlpha, state.dstAlpha);
        GL14C.glBlendFuncSeparate(state.srcRgb, state.dstRgb, state.srcAlpha, state.dstAlpha);

        // 7. Shader Color (ColorModulator)
        RenderSystem.setShaderColor(state.shaderColor[0], state.shaderColor[1], state.shaderColor[2], state.shaderColor[3]);

        // 8. VAO & ARRAY_BUFFER
        GL30C.glBindVertexArray(state.vao);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, state.arrayBuffer);

        // 9. Shader Program & Logical Shader
        GlStateManager._glUseProgram(state.glProgram);
        RenderSystem.setShader(state.logicalShaderSupplier);
    }
}