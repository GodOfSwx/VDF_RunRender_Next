package dev.vdfrunrender.render.distortion;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milestone B4.2 — Isolated OpenGL Render Pass Spike Test Suite.
 * Tagged "@Tag("gl")" to run exclusively in the hardware/GL gate on target GPU.
 */
@Tag("gl")
public class DistortionGlPassSpikeTest {

    private static long window = 0;
    private static boolean glReady = false;

    @BeforeAll
    static void setupContext() {
        glReady = false;
        try {
            if (GLFW.glfwInit()) {
                GLFW.glfwDefaultWindowHints();
                GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
                GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
                window = GLFW.glfwCreateWindow(640, 480, "DistortionSpike", 0, 0);
                if (window != 0) {
                    GLFW.glfwMakeContextCurrent(window);
                    GL.createCapabilities();
                    glReady = true;

                    // Initialize Blaze3D RenderSystem renderThread
                    try {
                        Field field = RenderSystem.class.getDeclaredField("renderThread");
                        field.setAccessible(true);
                        field.set(null, Thread.currentThread());
                    } catch (Throwable t) {
                        System.out.println("[DistortionSpike] Could not set RenderSystem renderThread: " + t.getMessage());
                    }

                    resetGlStateManagerDefaults();
                }
            }
        } catch (Throwable t) {
            glReady = false;
        }
    }

    private static void invalidateGlStateManagerCache() {
        try {
            for (Field f : GlStateManager.class.getDeclaredFields()) {
                f.setAccessible(true);
                if (f.getName().equals("TEXTURES")) {
                    Object[] textures = (Object[]) f.get(null);
                    for (Object t : textures) {
                        Field bField = t.getClass().getDeclaredField("binding");
                        bField.setAccessible(true);
                        bField.setInt(t, -1);
                    }
                } else if (f.getName().equals("activeTexture")) {
                    f.setInt(null, -1);
                } else if (f.getName().equals("DEPTH")) {
                    Object depth = f.get(null);
                    Field funcField = depth.getClass().getDeclaredField("func");
                    funcField.setAccessible(true);
                    funcField.setInt(depth, -1);
                    Field maskField = depth.getClass().getDeclaredField("mask");
                    maskField.setAccessible(true);
                    maskField.setBoolean(depth, false);
                    Field modeField = depth.getClass().getDeclaredField("mode");
                    modeField.setAccessible(true);
                    Object mode = modeField.get(depth);
                    Field enabledField = mode.getClass().getDeclaredField("enabled");
                    enabledField.setAccessible(true);
                    enabledField.setBoolean(mode, false);
                } else if (f.getName().equals("SCISSOR") || f.getName().equals("CULL")) {
                    Object obj = f.get(null);
                    Field modeField = obj.getClass().getDeclaredField("mode");
                    modeField.setAccessible(true);
                    Object mode = modeField.get(obj);
                    Field enabledField = mode.getClass().getDeclaredField("enabled");
                    enabledField.setAccessible(true);
                    enabledField.setBoolean(mode, false);
                } else if (f.getName().equals("COLOR_MASK")) {
                    Object cm = f.get(null);
                    for (Field bf : cm.getClass().getDeclaredFields()) {
                        if (bf.getType() == boolean.class) {
                            bf.setAccessible(true);
                            bf.setBoolean(cm, false);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void resetGlStateManagerDefaults() {
        invalidateGlStateManagerCache();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.setShaderTexture(0, 0);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 0.0f);
        GlStateManager._clearDepth(1.0);
        GlStateManager._disableScissorTest();
        GlStateManager._enableDepthTest();
        GlStateManager._depthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL);
        GlStateManager._disableBlend();
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(0);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
        GlStateManager._viewport(0, 0, 640, 480);
    }

    @AfterEach
    void cleanBetweenTests() {
        if (glReady) {
            resetGlStateManagerDefaults();
        }
    }

    @AfterAll
    static void tearDownContext() {
        if (glReady) {
            resetGlStateManagerDefaults();
        }
        try {
            Field field = RenderSystem.class.getDeclaredField("renderThread");
            field.setAccessible(true);
            field.set(null, null);
        } catch (Throwable ignored) {}

        if (window != 0) {
            try {
                GLFW.glfwDestroyWindow(window);
            } catch (Throwable ignored) {}
            window = 0;
        }
        try {
            GLFW.glfwTerminate();
        } catch (Throwable ignored) {}
        glReady = false;
    }

    private void assumeGl() {
        org.junit.jupiter.api.Assumptions.assumeTrue(glReady, "OpenGL 4.3 context must be available");
    }

    private static void assertMatrixEquals(Matrix4f expected, Matrix4f actual, float eps, String message) {
        float[] expArr = new float[16];
        float[] actArr = new float[16];
        expected.get(expArr);
        actual.get(actArr);
        for (int i = 0; i < 16; i++) {
            assertEquals(expArr[i], actArr[i], eps, message + " element [" + i + "]");
        }
    }

    @Test
    @DisplayName("Oracle 2: Complete Non-Default State Isolation & ModelView Canary Restoration")
    void testOracle2CompleteNonDefaultStateRestoration() {
        assumeGl();

        // 1. Generate two dummy textures and separate read/draw FBOs
        int texA = GL11C.glGenTextures();
        int texB = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texA);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texB);

        int fboRead = GL30C.glGenFramebuffers();
        int fboDraw = GL30C.glGenFramebuffers();
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, fboRead);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, fboDraw);

        // 2. Set up NON-DEFAULT states across all 11 dimensions
        // (a) Texture Unit & Bindings
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texA);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE3);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texB);
        RenderSystem.setShaderTexture(0, 777); // Logical Blaze3D texture 0

        // (b) Color Mask & Clear Color
        GlStateManager._colorMask(true, true, false, false);
        GlStateManager._clearColor(0.2f, 0.3f, 0.4f, 0.5f);

        // (c) Scissor Test & Box
        GlStateManager._enableScissorTest();
        GlStateManager._scissorBox(10, 20, 100, 200);

        // (d) Depth Test, Write Mask & Depth Func
        GlStateManager._disableDepthTest();
        GlStateManager._depthMask(false);
        GlStateManager._depthFunc(GL11C.GL_GREATER);

        // (e) Blend & Blend Func Separate
        GlStateManager._disableBlend();
        GlStateManager._blendFuncSeparate(GL11C.GL_SRC_COLOR, GL11C.GL_ONE, GL11C.GL_ZERO, GL11C.GL_ONE);

        // (f) Shader Color (ColorModulator)
        RenderSystem.setShaderColor(0.1f, 0.2f, 0.3f, 0.4f);

        // (g) Viewport
        GlStateManager._viewport(15, 25, 300, 400);

        // (h) Non-Default Projection Matrix
        Matrix4f initialProj = new Matrix4f().perspective((float) Math.toRadians(70), 1.33f, 0.05f, 1000.0f);
        RenderSystem.setProjectionMatrix(initialProj, com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);

        // 3. Set up ModelView Canary Stack: M0 -> canaryA -> canaryB
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        Matrix4f m0 = new Matrix4f().translation(0.0f, 0.0f, 23.0f);
        Matrix4f canaryA = new Matrix4f().translation(11.0f, 0.0f, 0.0f);
        Matrix4f canaryB = new Matrix4f().translation(0.0f, 17.0f, 0.0f);

        modelView.set(m0);
        modelView.pushMatrix();
        modelView.set(canaryA);
        modelView.pushMatrix();
        modelView.set(canaryB);
        // Top of stack is now canaryB

        // 4. Execute Pass via Helper's Scoped Wrapper (Helper owns push/pop & backup/restore)
        assertDoesNotThrow(() -> {
            DistortionGlPassSpike.executePassScoped(() -> {
                // Verify ModelView stack inside pass is placed at identity by helper
                assertMatrixEquals(new Matrix4f().identity(), modelView, 1e-6f, "Inside pass ModelView must be identity");

                // Disrupt projection matrix
                RenderSystem.setProjectionMatrix(new Matrix4f().ortho(-1, 1, -1, 1, 0, 1),
                    com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);

                // Disrupt states
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GlStateManager._bindTexture(0);
                RenderSystem.setShaderTexture(0, 9999);
                GlStateManager._colorMask(false, false, false, true);
                GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
                GlStateManager._disableScissorTest();
                GlStateManager._enableDepthTest();
                GlStateManager._depthMask(true);
                GlStateManager._depthFunc(GL11C.GL_LEQUAL);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                GlStateManager._viewport(0, 0, 640, 480);
                GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
                GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, 0);
            });
        });

        // 5. Assert 100% Non-Default State Restoration
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "No OpenGL errors must occur");

        // (a) Read & Draw FBOs (different bindings)
        assertEquals(fboRead, GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING), "Read FBO must be restored to fboRead");
        assertEquals(fboDraw, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), "Draw FBO must be restored to fboDraw");

        // (b) Active Texture Unit & Bindings
        assertEquals(GL13C.GL_TEXTURE3, GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE), "Active texture must be GL_TEXTURE3");
        assertEquals(texB, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), "Active unit 3 binding must remain texB");

        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        assertEquals(texA, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), "Unit 0 binding must remain texA");
        GL13C.glActiveTexture(GL13C.GL_TEXTURE3);

        assertEquals(777, RenderSystem.getShaderTexture(0), "Blaze3D logical shader texture 0 must remain 777");

        // (c) Color Mask & Clear Color
        boolean[] colorMask = new boolean[4];
        float[] clearColor = new float[4];
        try (var s = org.lwjgl.system.MemoryStack.stackPush()) {
            ByteBuffer bM = s.malloc(4);
            GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, bM);
            colorMask[0] = bM.get(0) != 0;
            colorMask[1] = bM.get(1) != 0;
            colorMask[2] = bM.get(2) != 0;
            colorMask[3] = bM.get(3) != 0;

            FloatBuffer bC = s.mallocFloat(4);
            GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, bC);
            clearColor[0] = bC.get(0);
            clearColor[1] = bC.get(1);
            clearColor[2] = bC.get(2);
            clearColor[3] = bC.get(3);
        }
        assertArrayEquals(new boolean[]{true, true, false, false}, colorMask, "Color mask must be restored");
        assertEquals(0.2f, clearColor[0], 1e-4f);
        assertEquals(0.3f, clearColor[1], 1e-4f);
        assertEquals(0.4f, clearColor[2], 1e-4f);
        assertEquals(0.5f, clearColor[3], 1e-4f);

        // (d) Scissor Test & Box
        assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST), "Scissor test must be enabled");
        int[] scissorBox = new int[4];
        GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, scissorBox);
        assertArrayEquals(new int[]{10, 20, 100, 200}, scissorBox, "Scissor box must be restored");

        // (e) Depth Test, Write Mask & Depth Func
        assertFalse(GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), "Depth test must remain disabled");
        assertFalse(GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), "Depth write mask must remain false");
        assertEquals(GL11C.GL_GREATER, GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC), "Depth func must remain GL_GREATER");

        // (f) Blend & Blend Func Separate
        assertFalse(GL11C.glIsEnabled(GL11C.GL_BLEND), "Blend must remain disabled");
        assertEquals(GL11C.GL_SRC_COLOR, GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB));
        assertEquals(GL11C.GL_ONE, GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB));
        assertEquals(GL11C.GL_ZERO, GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA));
        assertEquals(GL11C.GL_ONE, GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA));

        // (g) Shader Color (ColorModulator)
        float[] curShaderColor = RenderSystem.getShaderColor();
        assertEquals(0.1f, curShaderColor[0], 1e-4f);
        assertEquals(0.2f, curShaderColor[1], 1e-4f);
        assertEquals(0.3f, curShaderColor[2], 1e-4f);
        assertEquals(0.4f, curShaderColor[3], 1e-4f);

        // (h) Viewport
        int[] curVp = new int[4];
        GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, curVp);
        assertArrayEquals(new int[]{15, 25, 300, 400}, curVp, "Viewport must be restored");

        // (i) Projection Matrix Restored
        assertMatrixEquals(initialProj, RenderSystem.getProjectionMatrix(), 1e-6f, "Projection matrix must be restored");

        // (j) ModelView Canary Sequence: B -> A -> M0
        assertMatrixEquals(canaryB, modelView, 1e-6f, "Top of stack must be canaryB");
        modelView.popMatrix();
        assertMatrixEquals(canaryA, modelView, 1e-6f, "After 1st pop must be canaryA");
        modelView.popMatrix();
        assertMatrixEquals(m0, modelView, 1e-6f, "After 2nd pop must be m0");

        // Cleanup resources
        GL11C.glDeleteTextures(texA);
        GL11C.glDeleteTextures(texB);
        GL30C.glDeleteFramebuffers(fboRead);
        GL30C.glDeleteFramebuffers(fboDraw);
    }

    @Test
    @DisplayName("Oracle 2b: ModelView and GL State Restoration on Injected Exception via Helper Wrapper")
    void testOracle2ModelViewAndStateRestorationOnException() {
        assumeGl();

        int fboRead = GL30C.glGenFramebuffers();
        int fboDraw = GL30C.glGenFramebuffers();
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, fboRead);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, fboDraw);

        Matrix4f initialProj = new Matrix4f().perspective((float) Math.toRadians(70), 1.33f, 0.05f, 1000.0f);
        RenderSystem.setProjectionMatrix(initialProj, com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);

        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        Matrix4f m0 = new Matrix4f().translation(0.0f, 0.0f, 23.0f);
        Matrix4f canaryA = new Matrix4f().translation(11.0f, 0.0f, 0.0f);
        Matrix4f canaryB = new Matrix4f().translation(0.0f, 17.0f, 0.0f);

        modelView.set(m0);
        modelView.pushMatrix();
        modelView.set(canaryA);
        modelView.pushMatrix();
        modelView.set(canaryB);

        // Call helper wrapper and inject exception from inside action
        assertThrows(RuntimeException.class, () -> {
            DistortionGlPassSpike.executePassScoped(() -> {
                RenderSystem.setProjectionMatrix(new Matrix4f().ortho(-1, 1, -1, 1, 0, 1),
                    com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);
                GlStateManager._colorMask(false, false, false, true);
                RenderSystem.setShaderColor(0.0f, 0.0f, 0.0f, 0.0f);
                GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
                GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, 0);
                throw new RuntimeException("Simulated Mid-Pass Fault");
            });
        });

        // Verify canary sequence despite exception
        assertMatrixEquals(canaryB, modelView, 1e-6f, "Top of stack must be canaryB after exception");
        modelView.popMatrix();
        assertMatrixEquals(canaryA, modelView, 1e-6f, "After 1st pop must be canaryA");
        modelView.popMatrix();
        assertMatrixEquals(m0, modelView, 1e-6f, "After 2nd pop must be m0");

        // Verify projection and FBOs restored
        assertMatrixEquals(initialProj, RenderSystem.getProjectionMatrix(), 1e-6f, "Projection matrix must be restored after exception");
        assertEquals(fboRead, GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING), "Read FBO must be restored");
        assertEquals(fboDraw, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), "Draw FBO must be restored");
        assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "No OpenGL errors must occur");

        GL30C.glDeleteFramebuffers(fboRead);
        GL30C.glDeleteFramebuffers(fboDraw);
    }

    @Test
    @DisplayName("B4.2: Neutralize copyDepthFrom FBO unbind to 0 and re-bind snapshotTarget draw FBO")
    void testCopyDepthFromUnbindNeutralizedAndFboRebound() {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget mainTarget = new TextureTarget(w, h, true, false);
        TextureTarget snapshotTarget = new TextureTarget(w, h, true, false);

        try {
            // Run prepare pass
            DistortionGlPassSpike.executeSnapshotAndMask(
                mainTarget, snapshotTarget, 0.65f, w, h, null
            );

            // Verify Draw FBO is snapshotTarget (NOT 0!)
            int currentDrawFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
            assertEquals(snapshotTarget.frameBufferId, currentDrawFbo,
                "Draw FBO must be snapshotTarget.frameBufferId (neutralizing copyDepthFrom unbind to 0)");
        } finally {
            mainTarget.destroyBuffers();
            snapshotTarget.destroyBuffers();
        }
    }

    @Test
    @DisplayName("B4.2: Alpha Normalization via glColorMask(false, false, false, true) + glClear")
    void testAlphaNormalizationHardwareExecution() {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget target = new TextureTarget(w, h, true, false);

        try {
            // Fill with arbitrary color and alpha = 0.25F
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._viewport(0, 0, w, h);
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._clearColor(0.40f, 0.60f, 0.80f, 0.25f);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT, false);

            // Read back before normalization to confirm alpha is ~0.25 (64)
            ByteBuffer bufBefore = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, bufBefore);
            int alphaBefore = bufBefore.get(3) & 0xFF;
            assertTrue(alphaBefore >= 60 && alphaBefore <= 68, "Alpha before must be ~64 (0.25F), got: " + alphaBefore);

            // Run Alpha Normalization
            GlStateManager._colorMask(false, false, false, true);
            GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT, false);

            // Read back after normalization
            ByteBuffer bufAfter = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, bufAfter);

            for (int i = 0; i < w * h; i++) {
                int r = bufAfter.get(i * 4) & 0xFF;
                int g = bufAfter.get(i * 4 + 1) & 0xFF;
                int b = bufAfter.get(i * 4 + 2) & 0xFF;
                int a = bufAfter.get(i * 4 + 3) & 0xFF;

                // RGB must be unchanged: ~102, ~153, ~204
                assertEquals(102, r, 2, "Red channel must remain unchanged");
                assertEquals(153, g, 2, "Green channel must remain unchanged");
                assertEquals(204, b, 2, "Blue channel must remain unchanged");
                // Alpha must be normalized strictly to 255 (1.0F)
                assertEquals(255, a, "Alpha channel must be normalized to 255 (1.0F)");
            }
        } finally {
            target.destroyBuffers();
        }
    }

    @Test
    @DisplayName("B4.2: GPU Depth-Gated Alpha Masking with glDepthFunc(GL_GREATER)")
    void testDepthGatedAlphaMaskOnGpu() {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget mainTarget = new TextureTarget(w, h, true, false);
        TextureTarget snapshotTarget = new TextureTarget(w, h, true, false);

        int program = 0;
        int fgVao = 0;
        int fgVbo = 0;
        int maskVao = 0;
        int maskVbo = 0;

        try {
            // 1. Create versatile shader with uniform color
            String vsh = "#version 330 core\n" +
                "layout(location = 0) in vec3 aPos;\n" +
                "void main() {\n" +
                "    gl_Position = vec4(aPos, 1.0);\n" +
                "}\n";
            String fsh = "#version 330 core\n" +
                "out vec4 FragColor;\n" +
                "uniform vec4 uColor;\n" +
                "void main() {\n" +
                "    FragColor = uColor;\n" +
                "}\n";

            int vs = GL20C.glCreateShader(GL20C.GL_VERTEX_SHADER);
            GL20C.glShaderSource(vs, vsh);
            GL20C.glCompileShader(vs);
            int fs = GL20C.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
            GL20C.glShaderSource(fs, fsh);
            GL20C.glCompileShader(fs);
            program = GL20C.glCreateProgram();
            GL20C.glAttachShader(program, vs);
            GL20C.glAttachShader(program, fs);
            GL20C.glLinkProgram(program);
            GL20C.glDeleteShader(vs);
            GL20C.glDeleteShader(fs);
            int uColorLoc = GL20C.glGetUniformLocation(program, "uColor");

            // 2. Setup scene in mainTarget:
            // Background at depth 0.95 (window depth) -> clear
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
            GlStateManager._viewport(0, 0, w, h);
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._depthMask(true);
            GlStateManager._enableDepthTest();
            GlStateManager._depthFunc(GL11C.GL_ALWAYS);
            GlStateManager._clearColor(1.0f, 1.0f, 1.0f, 1.0f); // White background
            GlStateManager._clearDepth(0.95);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);

            // Rasterize Foreground pillar at depth 0.55 (window depth -> NDC = 2*0.55 - 1 = 0.10)
            // Color Red (1, 0, 0, 1) covering lower-left quadrant [-1.0, 0.0] x [-1.0, 0.0]
            float[] fgVertices = new float[]{
                -1.0f, -1.0f, 0.10f,
                 0.0f, -1.0f, 0.10f,
                 0.0f,  0.0f, 0.10f,
                -1.0f, -1.0f, 0.10f,
                 0.0f,  0.0f, 0.10f,
                -1.0f,  0.0f, 0.10f
            };
            fgVao = GL30C.glGenVertexArrays();
            fgVbo = GL15C.glGenBuffers();
            GL30C.glBindVertexArray(fgVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, fgVbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, fgVertices, GL15C.GL_STATIC_DRAW);
            GL20C.glEnableVertexAttribArray(0);
            GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);
            GL30C.glBindVertexArray(0);

            GL20C.glUseProgram(program);
            GL20C.glUniform4f(uColorLoc, 1.0f, 0.0f, 0.0f, 1.0f);
            GL30C.glBindVertexArray(fgVao);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
            GL30C.glBindVertexArray(0);
            GL20C.glUseProgram(0);

            // 3. Setup Full-Viewport Mask Quad at z_ndc = 2 * z_mask - 1
            // z_mask = 0.65 -> z_ndc = 2 * 0.65 - 1 = 0.30
            float zMask = 0.65f;
            float zNdc = 2.0f * zMask - 1.0f; // 0.30

            float[] maskVertices = new float[]{
                -1.0f, -1.0f, zNdc,
                 1.0f, -1.0f, zNdc,
                 1.0f,  1.0f, zNdc,
                -1.0f, -1.0f, zNdc,
                 1.0f,  1.0f, zNdc,
                -1.0f,  1.0f, zNdc
            };
            maskVao = GL30C.glGenVertexArrays();
            maskVbo = GL15C.glGenBuffers();
            GL30C.glBindVertexArray(maskVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, maskVbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, maskVertices, GL15C.GL_STATIC_DRAW);
            GL20C.glEnableVertexAttribArray(0);
            GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);
            GL30C.glBindVertexArray(0);

            final int prg = program;
            final int mVao = maskVao;

            // Pre-condition regression check: Enable straight-alpha blend before calling executeSnapshotAndMask.
            // If executeSnapshotAndMask fails to disable blend, alpha 0.0 blended over alpha 1.0 would evaluate:
            // A_out = 0 * 0 + 1 * (1 - 0) = 1.0 (alpha 255), failing the foreground mask!
            GlStateManager._enableBlend();
            GlStateManager._blendFuncSeparate(
                GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA,
                GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA
            );
            assertTrue(GL11C.glIsEnabled(GL11C.GL_BLEND), "Blend must be enabled prior to snapshot/mask pass");

            // 4. Execute Snapshot & Depth-Gated Mask pass
            DistortionGlPassSpike.executeSnapshotAndMask(
                mainTarget, snapshotTarget, zMask, w, h, () -> {
                    GL20C.glUseProgram(prg);
                    GL20C.glUniform4f(uColorLoc, 0.0f, 0.0f, 0.0f, 0.0f); // Alpha = 0.0
                    GL30C.glBindVertexArray(mVao);
                    GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
                    GL30C.glBindVertexArray(0);
                    GL20C.glUseProgram(0);
                }
            );

            // 4. Read back snapshotTarget color texture
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, snapshotTarget.frameBufferId);
            ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);

            // Pixel (16, 16) is inside foreground pillar (scene depth 0.55 < z_mask 0.65).
            // Quad depth (0.65) > scene depth (0.55) -> GL_GREATER PASSES -> Alpha overwritten to 0!
            int idxFg = (16 * w + 16) * 4;
            int rFg = pixels.get(idxFg) & 0xFF;
            int aFg = pixels.get(idxFg + 3) & 0xFF;
            assertEquals(255, rFg, "Pillar RGB red channel must be preserved");
            assertEquals(0, aFg, "Foreground pillar closer than z_mask must have alpha overwritten to 0");

            // Pixel (48, 48) is in deep background (scene depth 0.95 > z_mask 0.65).
            // Quad depth (0.65) > scene depth (0.95) -> GL_GREATER FAILS -> Alpha remains 255 (1.0F)!
            int idxBg = (48 * w + 48) * 4;
            int rBg = pixels.get(idxBg) & 0xFF;
            int aBg = pixels.get(idxBg + 3) & 0xFF;
            assertEquals(255, rBg, "Background RGB red channel must be white (255)");
            assertEquals(255, aBg, "Background farther than z_mask must retain alpha 255 (1.0F)");

        } finally {
            if (program != 0) GL20C.glDeleteProgram(program);
            if (fgVao != 0) GL30C.glDeleteVertexArrays(fgVao);
            if (fgVbo != 0) GL15C.glDeleteBuffers(fgVbo);
            if (maskVao != 0) GL30C.glDeleteVertexArrays(maskVao);
            if (maskVbo != 0) GL15C.glDeleteBuffers(maskVbo);
            mainTarget.destroyBuffers();
            snapshotTarget.destroyBuffers();
        }
    }

    @Test
    @DisplayName("B4.2: ColorModulator Reset to (1, 1, 1, 1) and Distortion Draw Hand-off with Valid OpenGL Resources")
    void testColorModulatorResetPreventsBlackOrInvisibleDraw() {
        assumeGl();

        int realFbo = GL30C.glGenFramebuffers();
        int realTex = GL11C.glGenTextures();

        try {
            // Drain any prior OpenGL errors
            while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {}

            // Simulate mask pass setting alpha = 0.0
            RenderSystem.setShaderColor(0.0f, 0.0f, 0.0f, 0.0f);
            assertEquals(0.0f, RenderSystem.getShaderColor()[3], "Shader color alpha must initially be 0.0");

            // Call prepareDistortionDraw with real allocated OpenGL FBO and texture
            int[] vp = new int[]{0, 0, 640, 480};
            DistortionGlPassSpike.prepareDistortionDraw(realFbo, vp, realTex);

            // Assert NO OpenGL error occurred during state binding
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "prepareDistortionDraw must not produce OpenGL errors (e.g. 1282)");

            // Verify FBO and Texture bindings
            assertEquals(realFbo, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), "Draw FBO must be realFbo");
            assertEquals(realTex, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), "Active unit 0 texture must be realTex");
            assertEquals(realTex, RenderSystem.getShaderTexture(0), "Blaze3D logical shader texture 0 must be realTex");

            // Verify ColorModulator reset strictly to (1, 1, 1, 1)
            float[] color = RenderSystem.getShaderColor();
            assertEquals(1.0f, color[0], 1e-4f, "Red modulator must be 1.0");
            assertEquals(1.0f, color[1], 1e-4f, "Green modulator must be 1.0");
            assertEquals(1.0f, color[2], 1e-4f, "Blue modulator must be 1.0");
            assertEquals(1.0f, color[3], 1e-4f, "Alpha modulator must be 1.0 (preventing black/invisible render)");

            // Verify Blend enabled & Depth test GL_LEQUAL without depth write
            assertTrue(GL11C.glIsEnabled(GL11C.GL_BLEND), "Blend must be enabled for distortion draw");
            assertTrue(GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), "Depth test must be enabled");
            assertFalse(GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), "Depth mask must be false");
            assertEquals(GL11C.GL_LEQUAL, GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC), "Depth func must be GL_LEQUAL");
        } finally {
            GlStateManager._bindTexture(0);
            GL30C.glDeleteFramebuffers(realFbo);
            GL11C.glDeleteTextures(realTex);
        }
    }
}
