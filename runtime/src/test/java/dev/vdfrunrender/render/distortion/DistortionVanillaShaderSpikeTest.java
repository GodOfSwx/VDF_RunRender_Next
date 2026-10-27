package dev.vdfrunrender.render.distortion;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated Vanilla Shader Spike for G6-G DISTORTION_WAVE (Direction B).
 *
 * Verifies:
 * 1. Vanilla Minecraft "position" core shader for depth-gated alpha masking (writes alpha 0.0 without discard).
 * 2. Vanilla Minecraft "position_tex_color" core shader for distortion draw (discards alpha < 0.1, refracts unoccluded background).
 * 3. Exact pixel readback proving:
 *    - Occlusion zone: foreground red pillar untouched, no foreground halo outside pillar.
 *    - Unoccluded zone: checkerboard background refracted (black <-> white inverted).
 *    - Depth test: wave behind foreground rejected, wave in front of background accepted.
 */
@Tag("gl")
public class DistortionVanillaShaderSpikeTest {

    private static long window = 0;
    private static boolean glReady = false;

    private static ResourceProvider vanillaResourceProvider;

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
                window = GLFW.glfwCreateWindow(640, 480, "VanillaShaderSpike", 0, 0);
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
                        System.out.println("[VanillaShaderSpike] Could not set RenderSystem renderThread: " + t.getMessage());
                    }

                    vanillaResourceProvider = createVanillaResourceProvider();
                    resetGlStateManagerDefaults();
                }
            }
        } catch (Throwable t) {
            glReady = false;
        }
    }

    private static final net.minecraft.server.packs.PackResources DUMMY_PACK = (net.minecraft.server.packs.PackResources) java.lang.reflect.Proxy.newProxyInstance(
        net.minecraft.server.packs.PackResources.class.getClassLoader(),
        new Class<?>[]{net.minecraft.server.packs.PackResources.class},
        (proxy, method, args) -> {
            if ("packId".equals(method.getName())) return "minecraft";
            return null;
        }
    );

    private static ResourceProvider createVanillaResourceProvider() {
        return loc -> {
            String path = "assets/" + loc.getNamespace() + "/" + loc.getPath();
            InputStream stream = DistortionVanillaShaderSpikeTest.class.getClassLoader().getResourceAsStream(path);
            if (stream != null) {
                try {
                    byte[] bytes = stream.readAllBytes();
                    return Optional.of(new Resource(DUMMY_PACK, () -> new ByteArrayInputStream(bytes)));
                } catch (IOException ignored) {}
            }

            // Fallback: check moddev client-extra jar if running isolated without complete classpath
            File jarFile = new File("runtime/build/moddev/artifacts/neoforge-21.1.244-client-extra-aka-minecraft-resources.jar");
            if (jarFile.exists()) {
                try (ZipFile zip = new ZipFile(jarFile)) {
                    ZipEntry entry = zip.getEntry(path);
                    if (entry != null) {
                        byte[] bytes = zip.getInputStream(entry).readAllBytes();
                        return Optional.of(new Resource(DUMMY_PACK, () -> new ByteArrayInputStream(bytes)));
                    }
                } catch (IOException ignored) {}
            }
            return Optional.empty();
        };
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

    @Test
    @DisplayName("Vanilla Shaders: Compile and Link position and position_tex_color via ShaderInstance")
    void testVanillaShaderInstanceCompilation() throws Exception {
        assumeGl();

        try (ShaderInstance positionShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance positionTexColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            assertNotNull(positionShader, "Vanilla position shader must load and compile");
            assertTrue(positionShader.getId() > 0, "Vanilla position shader GL program ID must be > 0");
            assertNotNull(positionShader.MODEL_VIEW_MATRIX, "position shader must expose MODEL_VIEW_MATRIX uniform");
            assertNotNull(positionShader.PROJECTION_MATRIX, "position shader must expose PROJECTION_MATRIX uniform");
            assertNotNull(positionShader.COLOR_MODULATOR, "position shader must expose COLOR_MODULATOR uniform");

            assertNotNull(positionTexColorShader, "Vanilla position_tex_color shader must load and compile");
            assertTrue(positionTexColorShader.getId() > 0, "Vanilla position_tex_color shader GL program ID must be > 0");
            assertNotNull(positionTexColorShader.MODEL_VIEW_MATRIX, "position_tex_color shader must expose MODEL_VIEW_MATRIX uniform");
            assertNotNull(positionTexColorShader.PROJECTION_MATRIX, "position_tex_color shader must expose PROJECTION_MATRIX uniform");
            assertNotNull(positionTexColorShader.COLOR_MODULATOR, "position_tex_color shader must expose COLOR_MODULATOR uniform");

            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "Shader compilation must not emit OpenGL errors");
        }
    }

    @Test
    @DisplayName("Vanilla position Shader: Depth-Gated Alpha Mask Writes Alpha 0.0 Without Discard")
    void testVanillaPositionShaderMaskQuadExecution() throws Exception {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget mainTarget = new TextureTarget(w, h, true, false);
        TextureTarget snapshotTarget = new TextureTarget(w, h, true, false);

        try (ShaderInstance positionShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION)) {
            // 1. Setup scene in mainTarget:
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
            int fgVao = GL30C.glGenVertexArrays();
            int fgVbo = GL15C.glGenBuffers();
            GL30C.glBindVertexArray(fgVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, fgVbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, fgVertices, GL15C.GL_STATIC_DRAW);
            GL20C.glEnableVertexAttribArray(0);
            GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);
            GL30C.glBindVertexArray(0);

            Matrix4f identity = new Matrix4f().identity();
            RenderSystem.setShader(() -> positionShader);
            RenderSystem.setShaderColor(1.0f, 0.0f, 0.0f, 1.0f);
            positionShader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, identity, identity, null);
            positionShader.apply();
            GL30C.glBindVertexArray(fgVao);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
            GL30C.glBindVertexArray(0);
            positionShader.clear();
            GL15C.glDeleteBuffers(fgVbo);
            GL30C.glDeleteVertexArrays(fgVao);

            // 2. Setup Full-Viewport Mask Quad at z_mask = 0.65 -> z_ndc = 2 * 0.65 - 1 = 0.30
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
            int maskVao = GL30C.glGenVertexArrays();
            int maskVbo = GL15C.glGenBuffers();
            GL30C.glBindVertexArray(maskVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, maskVbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, maskVertices, GL15C.GL_STATIC_DRAW);
            GL20C.glEnableVertexAttribArray(0);
            GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);
            GL30C.glBindVertexArray(0);

            // 3. Execute Snapshot & Depth-Gated Mask pass using VANILLA position shader
            DistortionGlPassSpike.executeSnapshotAndMask(
                mainTarget, snapshotTarget, zMask, w, h, () -> {
                    // Vanilla position shader with ColorModulator Alpha = 0.0
                    RenderSystem.setShader(() -> positionShader);
                    RenderSystem.setShaderColor(0.0f, 0.0f, 0.0f, 0.0f);
                    positionShader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, identity, identity, null);
                    positionShader.apply();
                    GL30C.glBindVertexArray(maskVao);
                    GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
                    GL30C.glBindVertexArray(0);
                    positionShader.clear();
                }
            );

            GL15C.glDeleteBuffers(maskVbo);
            GL30C.glDeleteVertexArrays(maskVao);

            // 4. Read back snapshotTarget color texture
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, snapshotTarget.frameBufferId);
            ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);

            // Pixel (16, 16) is inside foreground pillar (scene depth 0.55 < z_mask 0.65).
            // Vanilla position shader ran with glDepthFunc(GL_GREATER) and ColorModulator alpha = 0.0.
            // Quad depth (0.65) > scene depth (0.55) -> GL_GREATER PASSES -> Alpha overwritten to 0!
            int idxFg = (16 * w + 16) * 4;
            int rFg = pixels.get(idxFg) & 0xFF;
            int gFg = pixels.get(idxFg + 1) & 0xFF;
            int bFg = pixels.get(idxFg + 2) & 0xFF;
            int aFg = pixels.get(idxFg + 3) & 0xFF;

            assertEquals(255, rFg, "Pillar RGB red channel must be preserved (255)");
            assertEquals(0, gFg, "Pillar RGB green channel must be 0");
            assertEquals(0, bFg, "Pillar RGB blue channel must be 0");
            assertEquals(0, aFg, "Foreground pillar alpha must be strictly overwritten to 0 by vanilla position shader");

            // Pixel (48, 48) is in deep background (scene depth 0.95 > z_mask 0.65).
            // Quad depth (0.65) > scene depth (0.95) -> GL_GREATER FAILS -> Alpha remains 255 (1.0F)!
            int idxBg = (48 * w + 48) * 4;
            int rBg = pixels.get(idxBg) & 0xFF;
            int aBg = pixels.get(idxBg + 3) & 0xFF;

            assertEquals(255, rBg, "Background RGB red channel must be white (255)");
            assertEquals(255, aBg, "Background farther than z_mask must retain normalized alpha 255 (1.0F)");

            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "No OpenGL errors during vanilla position mask pass");
        } finally {
            mainTarget.destroyBuffers();
            snapshotTarget.destroyBuffers();
        }
    }

    @Test
    @DisplayName("Vanilla position + position_tex_color: Actual Refraction & Foreground Halo Discard Verification")
    void testVanillaPositionTexColorActualRefractionAndForegroundHaloDiscard() throws Exception {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget mainTarget = new TextureTarget(w, h, true, false);
        TextureTarget snapshotTarget = new TextureTarget(w, h, true, false);

        try (ShaderInstance positionShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance positionTexColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            Matrix4f identity = new Matrix4f().identity();

            // -------------------------------------------------------------
            // Step 1: Render Test Scene in mainTarget (64x64)
            // - Background at depth 0.95 (NDC z = 2*0.95 - 1 = 0.90):
            //   * X in [0, 31]: Black (0, 0, 0)
            //   * X in [32, 47]: White (1, 1, 1) [Region A: Refraction target]
            //   * X in [48, 63]: Black (0, 0, 0) [Region B: Refraction source]
            // - Foreground Pillar at depth 0.55 (NDC z = 2*0.55 - 1 = 0.10):
            //   * X in [16, 31], Y in [16, 47]: Red (1, 0, 0)
            // -------------------------------------------------------------
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
            GlStateManager._viewport(0, 0, w, h);
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._depthMask(true);
            GlStateManager._enableDepthTest();
            GlStateManager._depthFunc(GL11C.GL_ALWAYS);
            GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f); // Default background is Black
            GlStateManager._clearDepth(0.95);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);

            // Render Background White Patch [32, 47] x [16, 47] at depth 0.95 (z_ndc = 0.90)
            // X: [32, 48] -> NDC x in [0.0, 0.5]; Y: [16, 48] -> NDC y in [-0.5, 0.5]
            float[] bgWhiteVertices = new float[]{
                0.0f, -0.5f, 0.90f,
                0.5f, -0.5f, 0.90f,
                0.5f,  0.5f, 0.90f,
                0.0f, -0.5f, 0.90f,
                0.5f,  0.5f, 0.90f,
                0.0f,  0.5f, 0.90f
            };
            drawPositionMesh(positionShader, bgWhiteVertices, 1.0f, 1.0f, 1.0f, 1.0f, identity);

            // Render Foreground Red Pillar [16, 31] x [16, 47] at depth 0.55 (z_ndc = 0.10)
            // X: [16, 32] -> NDC x in [-0.5, 0.0]; Y: [16, 48] -> NDC y in [-0.5, 0.5]
            float[] fgVertices = new float[]{
               -0.5f, -0.5f, 0.10f,
                0.0f, -0.5f, 0.10f,
                0.0f,  0.5f, 0.10f,
               -0.5f, -0.5f, 0.10f,
                0.0f,  0.5f, 0.10f,
               -0.5f,  0.5f, 0.10f
            };
            drawPositionMesh(positionShader, fgVertices, 1.0f, 0.0f, 0.0f, 1.0f, identity);

            // -------------------------------------------------------------
            // Step 2: Execute Snapshot & Depth-Gated Alpha Mask Pass
            // Threshold z_mask = 0.65 -> z_ndc = 2*0.65 - 1 = 0.30
            // Vanilla position shader writes alpha = 0.0 where depth < z_mask
            // -------------------------------------------------------------
            float zMask = 0.65f;
            float zNdc = 2.0f * zMask - 1.0f; // 0.30
            float[] maskQuadVertices = new float[]{
                -1.0f, -1.0f, zNdc,
                 1.0f, -1.0f, zNdc,
                 1.0f,  1.0f, zNdc,
                -1.0f, -1.0f, zNdc,
                 1.0f,  1.0f, zNdc,
                -1.0f,  1.0f, zNdc
            };

            DistortionGlPassSpike.executeSnapshotAndMask(
                mainTarget, snapshotTarget, zMask, w, h, () -> {
                    drawPositionMesh(positionShader, maskQuadVertices, 0.0f, 0.0f, 0.0f, 0.0f, identity);
                }
            );

            // -------------------------------------------------------------
            // Step 3: Draw Distortion Waves using Vanilla position_tex_color Shader
            // Prepare pipeline: bind mainTarget, ColorModulator=(1,1,1,1), GL_LEQUAL, straight-alpha blend
            // -------------------------------------------------------------
            int[] vp = new int[]{0, 0, w, h};
            DistortionGlPassSpike.prepareDistortionDraw(mainTarget.frameBufferId, vp, snapshotTarget.getColorTextureId());

            // Wave 1: Halo Occlusion Test Wave
            // Covers X in [32, 40], Y in [20, 44] (NDC x in [0.0, 0.25], y in [-0.375, 0.375])
            // Destination pixel (34, 32) is white background.
            // Wave refracts with horizontal shift deltaX = -12 pixels -> samples X = 22 (inside red pillar!).
            // Because pixel (22, 32) has alpha = 0 in snapshot, position_tex_color MUST DISCARD!
            // Mesh depth is 0.70 (z_ndc = 2*0.70 - 1 = 0.40).
            float waveZ = 0.40f;
            float waveDstX0 = 0.0f;  // X = 32
            float waveDstX1 = 0.25f; // X = 40
            float waveDstY0 = -0.375f; // Y = 20
            float waveDstY1 =  0.375f; // Y = 44

            // Refracted UVs: shift left by 12/64 = 0.1875
            float uvShiftLeft = -12.0f / 64.0f;
            float u0Halo = (32.0f / 64.0f) + uvShiftLeft; // 20 / 64 = 0.3125 (inside red pillar [16, 31])
            float u1Halo = (40.0f / 64.0f) + uvShiftLeft; // 28 / 64 = 0.4375 (inside red pillar [16, 31])
            float v0Halo = 20.0f / 64.0f;
            float v1Halo = 44.0f / 64.0f;

            // Vertex format: Position (x,y,z), UV0 (u,v), Color (r,g,b,a)
            float[] haloWaveVertices = new float[]{
                waveDstX0, waveDstY0, waveZ,   u0Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY0, waveZ,   u1Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY1, waveZ,   u1Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX0, waveDstY0, waveZ,   u0Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY1, waveZ,   u1Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX0, waveDstY1, waveZ,   u0Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f
            };
            drawPositionTexColorMesh(positionTexColorShader, haloWaveVertices, identity);

            // Wave 2: Actual Refraction Wave (Unoccluded background)
            // Covers X in [40, 47], Y in [20, 44] (NDC x in [0.25, 0.46875])
            // Destination pixel (44, 32) is initially in the White patch [32, 47].
            // Wave refracts with horizontal shift deltaX = +12 pixels -> samples X = 56 (inside Black patch [48, 63]!).
            // Background at pixel 56 has depth 0.95 > z_mask 0.65 -> alpha is NOT masked (alpha = 1.0).
            // In position_tex_color: alpha >= 0.1 -> DOES NOT DISCARD -> writes Black to destination (44, 32)!
            float wave2DstX0 = 0.25f;    // X = 40
            float wave2DstX1 = 0.46875f; // X = 47
            float uvShiftRight = +12.0f / 64.0f;
            float u0Refract = (40.0f / 64.0f) + uvShiftRight; // 52 / 64 (inside black background [48, 63])
            float u1Refract = (47.0f / 64.0f) + uvShiftRight; // 59 / 64 (inside black background [48, 63])

            float[] refractWaveVertices = new float[]{
                wave2DstX0, waveDstY0, waveZ,   u0Refract, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                wave2DstX1, waveDstY0, waveZ,   u1Refract, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                wave2DstX1, waveDstY1, waveZ,   u1Refract, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                wave2DstX0, waveDstY0, waveZ,   u0Refract, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                wave2DstX1, waveDstY1, waveZ,   u1Refract, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                wave2DstX0, waveDstY1, waveZ,   u0Refract, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f
            };
            drawPositionTexColorMesh(positionTexColorShader, refractWaveVertices, identity);

            // Wave 3: Destination Depth Occlusion Wave
            // Covers X in [16, 31] (NDC x in [-0.5, 0.0]) directly over foreground red pillar.
            // Wave depth is 0.70 (z_ndc = 0.40) which is BEHIND foreground pillar (depth 0.55, z_ndc = 0.10).
            // Destination depth test GL_LEQUAL must reject this wave, keeping red pillar untouched!
            float[] pillarOverWaveVertices = new float[]{
               -0.5f, -0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f,
                0.0f, -0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f,
                0.0f,  0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f,
               -0.5f, -0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f,
                0.0f,  0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f,
               -0.5f,  0.5f, waveZ,   0.5f, 0.5f,   1.0f, 1.0f, 1.0f, 1.0f
            };
            drawPositionTexColorMesh(positionTexColorShader, pillarOverWaveVertices, identity);

            // -------------------------------------------------------------
            // Step 4: Pixel Readback & Assertions
            // -------------------------------------------------------------
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
            ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);

            // Case A (Halo Prevention): Pixel (34, 32)
            // Was White background (255, 255, 255). Wave refracted towards red pillar.
            // Because pillar alpha was masked to 0.0, position_tex_color discarded!
            // Assert pixel (34, 32) remains WHITE (255, 255, 255) with NO RED HALO!
            int idxHalo = (32 * w + 34) * 4;
            int rHalo = pixels.get(idxHalo) & 0xFF;
            int gHalo = pixels.get(idxHalo + 1) & 0xFF;
            int bHalo = pixels.get(idxHalo + 2) & 0xFF;
            assertEquals(255, rHalo, "Pixel (34, 32) red channel must remain white (255)");
            assertEquals(255, gHalo, "Pixel (34, 32) green channel must remain white (255) - NO RED HALO");
            assertEquals(255, bHalo, "Pixel (34, 32) blue channel must remain white (255) - NO RED HALO");

            // Case B (Actual Refraction): Pixel (44, 32)
            // Was White background (255, 255, 255). Wave refracted towards Black patch [48, 63].
            // Because background alpha was NOT masked (1.0), position_tex_color DID NOT DISCARD.
            // Assert pixel (44, 32) is refracted to BLACK (0, 0, 0)!
            int idxRefract = (32 * w + 44) * 4;
            int rRefract = pixels.get(idxRefract) & 0xFF;
            int gRefract = pixels.get(idxRefract + 1) & 0xFF;
            int bRefract = pixels.get(idxRefract + 2) & 0xFF;
            assertEquals(0, rRefract, "Pixel (44, 32) red channel must refract to black (0)");
            assertEquals(0, gRefract, "Pixel (44, 32) green channel must refract to black (0)");
            assertEquals(0, bRefract, "Pixel (44, 32) blue channel must refract to black (0)");

            // Case C (Destination Depth Test): Pixel (24, 32) inside Foreground Pillar
            // Foreground pillar depth 0.55 < Wave depth 0.70. GL_LEQUAL depth test rejected wave!
            // Assert pixel (24, 32) remains RED (255, 0, 0)!
            int idxPillar = (32 * w + 24) * 4;
            int rPillar = pixels.get(idxPillar) & 0xFF;
            int gPillar = pixels.get(idxPillar + 1) & 0xFF;
            int bPillar = pixels.get(idxPillar + 2) & 0xFF;
            assertEquals(255, rPillar, "Foreground pillar red channel must be preserved (255)");
            assertEquals(0, gPillar, "Foreground pillar green channel must remain 0");
            assertEquals(0, bPillar, "Foreground pillar blue channel must remain 0");

            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "No OpenGL errors during full vanilla refraction pipeline");
        } finally {
            mainTarget.destroyBuffers();
            snapshotTarget.destroyBuffers();
        }
    }

    @Test
    @DisplayName("Negative Control: Without Depth-Gated Mask, Red Foreground Halo Is Drawn")
    void testNegativeControlWithoutAlphaMaskProducesForegroundHalo() throws Exception {
        assumeGl();

        int w = 64;
        int h = 64;
        TextureTarget mainTarget = new TextureTarget(w, h, true, false);
        TextureTarget snapshotTarget = new TextureTarget(w, h, true, false);

        try (ShaderInstance positionShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance positionTexColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            Matrix4f identity = new Matrix4f().identity();

            // Render White background + Red foreground pillar
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
            GlStateManager._viewport(0, 0, w, h);
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._depthMask(true);
            GlStateManager._enableDepthTest();
            GlStateManager._depthFunc(GL11C.GL_ALWAYS);
            GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GlStateManager._clearDepth(0.95);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);

            // White Patch [32, 47] x [16, 47]
            float[] bgWhiteVertices = new float[]{
                0.0f, -0.5f, 0.90f,
                0.5f, -0.5f, 0.90f,
                0.5f,  0.5f, 0.90f,
                0.0f, -0.5f, 0.90f,
                0.5f,  0.5f, 0.90f,
                0.0f,  0.5f, 0.90f
            };
            drawPositionMesh(positionShader, bgWhiteVertices, 1.0f, 1.0f, 1.0f, 1.0f, identity);

            // Red Pillar [16, 31] x [16, 47]
            float[] fgVertices = new float[]{
               -0.5f, -0.5f, 0.10f,
                0.0f, -0.5f, 0.10f,
                0.0f,  0.5f, 0.10f,
               -0.5f, -0.5f, 0.10f,
                0.0f,  0.5f, 0.10f,
               -0.5f,  0.5f, 0.10f
            };
            drawPositionMesh(positionShader, fgVertices, 1.0f, 0.0f, 0.0f, 1.0f, identity);

            // NEGATIVE CONTROL: Copy mainTarget to snapshotTarget, normalize alpha to 1.0,
            // BUT OMIT the depth-gated mask quad!
            GlStateManager._disableScissorTest();
            snapshotTarget.copyDepthFrom(mainTarget);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, snapshotTarget.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, mainTarget.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
            GlStateManager._colorMask(false, false, false, true);
            GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT, false);

            // Draw wave refracting towards red pillar
            int[] vp = new int[]{0, 0, w, h};
            DistortionGlPassSpike.prepareDistortionDraw(mainTarget.frameBufferId, vp, snapshotTarget.getColorTextureId());

            float waveZ = 0.40f;
            float waveDstX0 = 0.0f;  // X = 32
            float waveDstX1 = 0.25f; // X = 40
            float waveDstY0 = -0.375f;
            float waveDstY1 =  0.375f;

            float uvShiftLeft = -12.0f / 64.0f;
            float u0Halo = (32.0f / 64.0f) + uvShiftLeft;
            float u1Halo = (40.0f / 64.0f) + uvShiftLeft;
            float v0Halo = 20.0f / 64.0f;
            float v1Halo = 44.0f / 64.0f;

            float[] haloWaveVertices = new float[]{
                waveDstX0, waveDstY0, waveZ,   u0Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY0, waveZ,   u1Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY1, waveZ,   u1Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX0, waveDstY0, waveZ,   u0Halo, v0Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX1, waveDstY1, waveZ,   u1Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f,
                waveDstX0, waveDstY1, waveZ,   u0Halo, v1Halo,   1.0f, 1.0f, 1.0f, 1.0f
            };
            drawPositionTexColorMesh(positionTexColorShader, haloWaveVertices, identity);

            // Read back pixel (34, 32)
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
            ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
            GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);

            int idxHalo = (32 * w + 34) * 4;
            int rHalo = pixels.get(idxHalo) & 0xFF;
            int gHalo = pixels.get(idxHalo + 1) & 0xFF;
            int bHalo = pixels.get(idxHalo + 2) & 0xFF;

            // Without mask, sampled alpha is 1.0 >= 0.1, so position_tex_color does NOT discard!
            // It draws the red pillar color into pixel (34, 32), contaminating the white background!
            assertEquals(255, rHalo, "Without mask, red channel is 255");
            assertEquals(0, gHalo, "Without mask, green channel is 0 (FAIL: Red halo leaked!)");
            assertEquals(0, bHalo, "Without mask, blue channel is 0 (FAIL: Red halo leaked!)");
        } finally {
            mainTarget.destroyBuffers();
            snapshotTarget.destroyBuffers();
        }
    }

    private static void drawPositionMesh(ShaderInstance shader, float[] vertices,
                                        float r, float g, float b, float a,
                                        Matrix4f matrix) {
        int vao = GL30C.glGenVertexArrays();
        int vbo = GL15C.glGenBuffers();
        try {
            GL30C.glBindVertexArray(vao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, vertices, GL15C.GL_STATIC_DRAW);

            int posLoc = GL20C.glGetAttribLocation(shader.getId(), "Position");
            if (posLoc < 0) posLoc = 0;
            GL20C.glEnableVertexAttribArray(posLoc);
            GL20C.glVertexAttribPointer(posLoc, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);

            GL30C.glBindVertexArray(0);

            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderColor(r, g, b, a);
            shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, matrix, matrix, null);
            shader.apply();

            GL30C.glBindVertexArray(vao);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, vertices.length / 3);
            GL30C.glBindVertexArray(0);

            shader.clear();
        } finally {
            GL15C.glDeleteBuffers(vbo);
            GL30C.glDeleteVertexArrays(vao);
        }
    }

    private static void drawPositionTexColorMesh(ShaderInstance shader, float[] vertices,
                                                Matrix4f matrix) {
        int vao = GL30C.glGenVertexArrays();
        int vbo = GL15C.glGenBuffers();
        try {
            GL30C.glBindVertexArray(vao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vbo);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, vertices, GL15C.GL_STATIC_DRAW);

            int stride = 9 * Float.BYTES;
            int posLoc = GL20C.glGetAttribLocation(shader.getId(), "Position");
            if (posLoc < 0) posLoc = 0;
            int uvLoc = GL20C.glGetAttribLocation(shader.getId(), "UV0");
            if (uvLoc < 0) uvLoc = 1;
            int colLoc = GL20C.glGetAttribLocation(shader.getId(), "Color");
            if (colLoc < 0) colLoc = 2;

            GL20C.glEnableVertexAttribArray(posLoc);
            GL20C.glVertexAttribPointer(posLoc, 3, GL11C.GL_FLOAT, false, stride, 0);

            GL20C.glEnableVertexAttribArray(uvLoc);
            GL20C.glVertexAttribPointer(uvLoc, 2, GL11C.GL_FLOAT, false, stride, 3 * Float.BYTES);

            GL20C.glEnableVertexAttribArray(colLoc);
            GL20C.glVertexAttribPointer(colLoc, 4, GL11C.GL_FLOAT, false, stride, 5 * Float.BYTES);

            GL30C.glBindVertexArray(0);

            RenderSystem.setShader(() -> shader);
            shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, matrix, matrix, null);
            shader.apply();

            GL30C.glBindVertexArray(vao);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, vertices.length / 9);
            GL30C.glBindVertexArray(0);

            shader.clear();
        } finally {
            GL15C.glDeleteBuffers(vbo);
            GL30C.glDeleteVertexArrays(vao);
        }
    }
}
