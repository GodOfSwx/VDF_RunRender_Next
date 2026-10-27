package dev.vdfrunrender.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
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
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/** Pixel-level contract tests for the vanilla position_color volume pass. */
@Tag("gl")
class VolumeSliceGlPassTest {
    private static long window;
    private static boolean glReady;
    private static String glRenderer;
    private static String glVersion;
    private static ResourceProvider vanillaResourceProvider;

    private VolumeSliceGlPass pass;

    private static final net.minecraft.server.packs.PackResources DUMMY_PACK =
            (net.minecraft.server.packs.PackResources) java.lang.reflect.Proxy.newProxyInstance(
                    net.minecraft.server.packs.PackResources.class.getClassLoader(),
                    new Class<?>[]{net.minecraft.server.packs.PackResources.class},
                    (proxy, method, args) -> "packId".equals(method.getName()) ? "minecraft" : null);

    @BeforeAll
    static void createGlContext() {
        glReady = false;
        try {
            if (!GLFW.glfwInit()) return;
            GLFW.glfwDefaultWindowHints();
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
            window = GLFW.glfwCreateWindow(640, 480, "VolumeSliceGlPassTest", 0, 0);
            if (window == 0) return;
            GLFW.glfwMakeContextCurrent(window);
            GL.createCapabilities();
        } catch (Throwable unavailable) {
            if (window != 0L) GLFW.glfwDestroyWindow(window);
            window = 0L;
            GLFW.glfwTerminate();
            glReady = false;
            return;
        }
        glReady = true;
        glRenderer = GL11C.glGetString(GL11C.GL_RENDERER);
        glVersion = GL11C.glGetString(GL11C.GL_VERSION);
        if (glRenderer == null || glVersion == null) {
            throw new IllegalStateException("OpenGL context did not report renderer and version strings");
        }
        System.out.println("[VolumeSliceGlPassTest] GL_RENDERER=" + glRenderer + " GL_VERSION=" + glVersion);
        try {
            Field renderThread = RenderSystem.class.getDeclaredField("renderThread");
            renderThread.setAccessible(true);
            renderThread.set(null, Thread.currentThread());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot initialize RenderSystem for the isolated GL context", failure);
        }
        vanillaResourceProvider = createVanillaResourceProvider();
        resetGlState();
    }

    private static ResourceProvider createVanillaResourceProvider() {
        return location -> {
            String path = "assets/" + location.getNamespace() + "/" + location.getPath();
            InputStream classpath = VolumeSliceGlPassTest.class.getClassLoader().getResourceAsStream(path);
            if (classpath != null) {
                try (classpath) {
                    byte[] bytes = classpath.readAllBytes();
                    return Optional.of(new Resource(DUMMY_PACK, () -> new ByteArrayInputStream(bytes)));
                } catch (IOException ignored) {
                    // Fall through to the pinned client resource jar.
                }
            }
            String projectRoot = System.getProperty("runrender.next.project");
            if (projectRoot == null || projectRoot.isBlank()) {
                throw new IllegalStateException("runrender.next.project must identify the project root for vanilla shader resources");
            }
            File resourcesJar = Path.of(projectRoot).resolve(
                    "runtime/build/moddev/artifacts/neoforge-21.1.244-client-extra-aka-minecraft-resources.jar").toFile();
            if (resourcesJar.exists()) {
                try (ZipFile zip = new ZipFile(resourcesJar)) {
                    ZipEntry entry = zip.getEntry(path);
                    if (entry != null) {
                        byte[] bytes = zip.getInputStream(entry).readAllBytes();
                        return Optional.of(new Resource(DUMMY_PACK, () -> new ByteArrayInputStream(bytes)));
                    }
                } catch (IOException ignored) {
                    return Optional.empty();
                }
            }
            return Optional.empty();
        };
    }

    @BeforeEach
    void createPass() {
        if (glReady) pass = new VolumeSliceGlPass();
    }

    @AfterEach
    void cleanupPass() {
        if (glReady) {
            resetGlState();
            if (pass != null) pass.close();
        }
    }

    @AfterAll
    static void destroyGlContext() {
        if (glReady) resetGlState();
        try {
            Field renderThread = RenderSystem.class.getDeclaredField("renderThread");
            renderThread.setAccessible(true);
            renderThread.set(null, null);
        } catch (Throwable ignored) {
            // Isolated context is still destroyed below.
        }
        if (window != 0L) GLFW.glfwDestroyWindow(window);
        window = 0L;
        GLFW.glfwTerminate();
        glReady = false;
    }

    @Test
    @DisplayName("O1/O11: float Color attenuation and emission match hand-computed pixel values")
    void o1AndO11UseVanillaFloatColorAndPreserveAlpha() throws Exception {
        assumeGl();
        try (ShaderInstance shader = positionColorShader()) {
            TextureTarget target = target(64, 64);
            try {
                setBackground(target, 64, 64, 0.2f, 0.4f, 0.8f, 0.375f);
                assertLinearRgba8Target(target);

                float[] entryColor = {0.25f, 0.5f, 0.75f, 0.8f};
                float[] entryModelView = matrixValues(new Matrix4f().translation(0.25f, -0.5f, 0.75f));
                float[] entryProjection = matrixValues(new Matrix4f().scaling(0.75f, 0.5f, 0.25f));
                RenderSystem.setShader(() -> shader);
                RenderSystem.setShaderColor(entryColor[0], entryColor[1], entryColor[2], entryColor[3]);
                shader.MODEL_VIEW_MATRIX.set(entryModelView);
                shader.PROJECTION_MATRIX.set(entryProjection);
                shader.COLOR_MODULATOR.set(entryColor);
                shader.apply();
                GL20C.glBlendEquationSeparate(GL14C.GL_FUNC_REVERSE_SUBTRACT, GL14C.GL_FUNC_REVERSE_SUBTRACT);
                assertNull(shader.getUniform("FogStart"), "Pinned position_color shader has no fog uniform");
                assertNull(shader.getUniform("FogColor"), "Pinned position_color shader has no fog uniform");

                VolumeSlicePayload payload = payload(
                        new Layer(-0.25f, 0.36787944117144233, 0.25284822353142306,
                                0.25284822353142306, 0.25284822353142306));
                assertEquals(12L, payload.actualIssuedVertices());
                assertEquals(12, pass.render(target, payload, shader));
                assertEquals(12, pass.lastIssuedVertices());
                assertEquals(2, pass.lastDrawCalls(), "Each retained layer issues attenuation then emission");

                // O1: T=exp(-1), E=.2*2*(1-exp(-1)); RGB=T*C+E.
                assertPixel(target, 32, 32,
                        0.3264241117657115, 0.4, 0.5471517764685769, 0.375, 1,
                        "O1 homogeneous optical oracle");
                assertUniformValues(shader.MODEL_VIEW_MATRIX, entryModelView);
                assertUniformValues(shader.PROJECTION_MATRIX, entryProjection);
                assertUniformValues(shader.COLOR_MODULATOR, entryColor);
                assertArrayEquals(entryColor, RenderSystem.getShaderColor(), 1e-6f,
                        "The non-white caller modulator is restored and does not tint optical output");
                assertBlendEquations(GL14C.GL_FUNC_REVERSE_SUBTRACT, GL14C.GL_FUNC_REVERSE_SUBTRACT,
                        "Normal render restores non-add blend equations");

                int colorLocation = GL20C.glGetAttribLocation(shader.getId(), "Color");
                assertTrue(colorLocation >= 0, "Vanilla position_color must expose Color");
                int oldVao = GL30C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
                GL30C.glBindVertexArray(pass.vertexArrayForTest());
                assertEquals(4, GL20C.glGetVertexAttribi(colorLocation, GL20C.GL_VERTEX_ATTRIB_ARRAY_SIZE));
                assertEquals(GL11C.GL_FLOAT, GL20C.glGetVertexAttribi(colorLocation, GL20C.GL_VERTEX_ATTRIB_ARRAY_TYPE));
                assertEquals(GL11C.GL_FALSE, GL20C.glGetVertexAttribi(colorLocation, GL20C.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED));
                GL30C.glBindVertexArray(oldVao);

                // O11 reaches the same sigma/j after CPU overlap combination. This
                // consumer fixture uses those final optical values; CPU tests own
                // the separate proof that intersecting fields sum before integration.
                setBackground(target, 64, 64, 0.2f, 0.4f, 0.8f, 0.375f);
                VolumeSlicePayload overlapPayload = payload(
                        new Layer(-0.25f, 0.36787944117144233, 0.25284822353142306,
                                0.25284822353142306, 0.25284822353142306));
                assertEquals(12, pass.render(target, overlapPayload, shader));
                assertPixel(target, 32, 32,
                        0.3264241117657115, 0.4, 0.5471517764685769, 0.375, 1,
                        "O11 combined overlapping-volume optical oracle");
                assertBlendEquations(GL14C.GL_FUNC_REVERSE_SUBTRACT, GL14C.GL_FUNC_REVERSE_SUBTRACT,
                        "O11 render also restores non-add blend equations");
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            } finally {
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("O3: emission-only remains visible, LDR packing clamps, and empty optics still issue both passes")
    void o3EmissionOnlyAndLdrPacking() throws Exception {
        assumeGl();
        try (ShaderInstance shader = positionColorShader()) {
            TextureTarget target = target(64, 64);
            try {
                setBackground(target, 64, 64, 0.3f, 0.1f, 0.2f, 0.625f);
                VolumeSlicePayload emissionOnly = payload(new Layer(0.0f, 1.0, 0.4, 0.2, 0.0));
                assertEquals(12, pass.render(target, emissionOnly, shader));
                assertPixel(target, 32, 32, 0.7, 0.3, 0.2, 0.625, 1,
                        "sigma=0, j=(.2,.1,0), L=2 gives T=1 and E=(.4,.2,0)");

                setBackground(target, 64, 64, 0.0f, 0.0f, 0.0f, 0.25f);
                VolumeSlicePayload emptyOptics = payload(new Layer(0.0f, 1.0, 0.0, 0.0, 0.0));
                assertEquals(12, pass.render(target, emptyOptics, shader),
                        "S1 issues both draws for each retained cell even when its emission is zero");
                assertEquals(2, pass.lastDrawCalls());
                assertPixel(target, 32, 32, 0.0, 0.0, 0.0, 0.25, 1, "empty optical result");

                setBackground(target, 64, 64, 0.0f, 0.0f, 0.0f, 0.25f);
                VolumeSlicePayload largeEmission = payload(new Layer(0.0f, 0.0, 80.0, 4.0, 1.0));
                assertEquals(12, pass.render(target, largeEmission, shader));
                assertPixel(target, 32, 32, 1.0, 1.0, 1.0, 0.25, 1,
                        "finite emitted values are clamped only while packing to the LDR target");
            } finally {
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("O13: each layer draws far-to-near, attenuation then emission")
    void o13LayerOrderingIsOpticallyObservable() throws Exception {
        assumeGl();
        try (ShaderInstance shader = positionColorShader()) {
            TextureTarget target = target(64, 64);
            try {
                setBackground(target, 64, 64, 0.0f, 0.0f, 0.0f, 0.5f);
                // Payload storage is near-to-far. Layer 1 must draw first, then
                // layer 0. Reversing this order yields .6 instead of .35.
                VolumeSlicePayload payload = payload(
                        new Layer(-0.5f, 0.5, 0.1, 0.1, 0.1),
                        new Layer(0.5f, 1.0, 0.5, 0.5, 0.5));
                assertEquals(24, pass.render(target, payload, shader));
                assertEquals(24, pass.lastIssuedVertices());
                assertEquals(4, pass.lastDrawCalls());
                assertEquals(2, pass.lastLayers());
                assertPixel(target, 32, 32, 0.35, 0.35, 0.35, 0.5, 1,
                        "far emission is attenuated by the near layer");
            } finally {
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("Occluder between slabs rejects the far layer and admits the near layer")
    void occluderBetweenLayersUsesDepthLequalWithoutDepthWrites() throws Exception {
        assumeGl();
        try (ShaderInstance shader = positionColorShader()) {
            TextureTarget target = target(64, 64);
            try {
                setBackground(target, 64, 64, 0.0f, 0.0f, 0.0f, 1.0f);
                // A red depth-writing patch at window depth .5 lies between the
                // far layer (.75) and near layer (.25).
                GlStateManager._enableScissorTest();
                GlStateManager._scissorBox(24, 16, 16, 32);
                GlStateManager._clearColor(1.0f, 0.0f, 0.0f, 1.0f);
                GlStateManager._clearDepth(0.5);
                GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);
                GlStateManager._disableScissorTest();

                VolumeSlicePayload payload = payload(
                        new Layer(-0.5f, 0.5, 0.1, 0.1, 0.1),
                        new Layer(0.5f, 1.0, 0.5, 0.5, 0.5));
                assertEquals(24, pass.render(target, payload, shader));
                assertPixel(target, 32, 32, 0.6, 0.1, 0.1, 1.0, 1,
                        "occluder rejects far layer; near layer remains in front");
                assertPixel(target, 12, 32, 0.35, 0.35, 0.35, 1.0, 1,
                        "unoccluded pixel receives both layers");
                assertDepth(target, 32, 32, 0.5f,
                        "volume slices preserve the occluder's depth because depth writes are disabled");
                assertDepth(target, 12, 32, 1.0f,
                        "unoccluded volume slices do not write depth");
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            } finally {
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("Fault restores GL, Blaze3D, shader uniforms and cache; reset, resize and close clean up")
    void faultRestorationAndResourceLifecycle() throws Exception {
        assumeGl();
        TextureTarget target = target(64, 64);
        TextureTarget canaryTarget = target(40, 36);
        int canaryVao = GL30C.glGenVertexArrays();
        int canaryVbo = GL15C.glGenBuffers();
        try (ShaderInstance canaryShader = positionColorShader();
             ShaderInstance faultyShader = new ShaderInstance(vanillaResourceProvider,
                     "position_color", DefaultVertexFormat.POSITION_COLOR) {
                 private final AtomicBoolean shouldThrow = new AtomicBoolean(true);
                 @Override public void apply() {
                     super.apply();
                     if (shouldThrow.getAndSet(false)) {
                         throw new IllegalStateException("injected after vanilla shader apply");
                     }
                 }
             }) {
            setBackground(target, 64, 64, 0.0f, 0.0f, 0.0f, 0.5f);
            VolumeSlicePayload payload = payload(new Layer(0.0f, 0.5, 0.2, 0.1, 0.05));

            GlStateManager._colorMask(true, false, true, false);
            GlStateManager._clearColor(0.2f, 0.3f, 0.4f, 0.5f);
            GlStateManager._enableBlend();
            GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE,
                    GL11C.GL_ONE, GL11C.GL_ZERO);
            GlStateManager._enableDepthTest();
            GlStateManager._depthMask(true);
            GlStateManager._depthFunc(GL11C.GL_GREATER);
            GlStateManager._enableScissorTest();
            GlStateManager._scissorBox(7, 8, 19, 20);
            GlStateManager._enableCull();
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, canaryTarget.frameBufferId);
            GlStateManager._viewport(3, 4, 27, 25);
            GL30C.glBindVertexArray(canaryVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, canaryVbo);
            float[] canaryColor = {0.2f, 0.4f, 0.6f, 0.8f};
            float[] canaryModelView = matrixValues(new Matrix4f().translation(-0.25f, 0.5f, -0.75f));
            float[] canaryProjection = matrixValues(new Matrix4f().scaling(0.25f, 0.5f, 0.75f));
            RenderSystem.setShaderColor(canaryColor[0], canaryColor[1], canaryColor[2], canaryColor[3]);
            RenderSystem.setShader(() -> canaryShader);
            GL20C.glBlendEquationSeparate(GL14C.GL_FUNC_REVERSE_SUBTRACT, GL14C.GL_FUNC_SUBTRACT);
            canaryShader.MODEL_VIEW_MATRIX.set(canaryModelView);
            canaryShader.PROJECTION_MATRIX.set(canaryProjection);
            canaryShader.COLOR_MODULATOR.set(canaryColor);
            canaryShader.apply();
            DistortionGlState.SavedRenderState expected = DistortionGlState.saveState();

            assertThrows(IllegalStateException.class, () -> pass.render(target, payload, faultyShader));
            assertEquals(0, pass.lastIssuedVertices(), "A fault before the first draw issues no vertices");
            DistortionGlState.SavedRenderState actual = DistortionGlState.saveState();
            assertEquals(expected.drawFbo(), actual.drawFbo());
            assertEquals(expected.readFbo(), actual.readFbo());
            assertArrayEquals(expected.viewport(), actual.viewport());
            assertArrayEquals(expected.colorMask(), actual.colorMask());
            assertArrayEquals(expected.clearColor(), actual.clearColor(), 1e-6f);
            assertEquals(expected.blend(), actual.blend());
            assertEquals(expected.srcRgb(), actual.srcRgb());
            assertEquals(expected.dstRgb(), actual.dstRgb());
            assertEquals(expected.srcAlpha(), actual.srcAlpha());
            assertEquals(expected.dstAlpha(), actual.dstAlpha());
            assertBlendEquations(GL14C.GL_FUNC_REVERSE_SUBTRACT, GL14C.GL_FUNC_SUBTRACT,
                    "Fault path restores independent RGB and alpha blend equations");
            assertEquals(expected.depthTest(), actual.depthTest());
            assertEquals(expected.depthMask(), actual.depthMask());
            assertEquals(expected.depthFunc(), actual.depthFunc());
            assertEquals(expected.scissorTest(), actual.scissorTest());
            assertArrayEquals(expected.scissorBox(), actual.scissorBox());
            assertEquals(expected.vao(), actual.vao());
            assertEquals(expected.arrayBuffer(), actual.arrayBuffer());
            assertEquals(expected.glProgram(), actual.glProgram());
            assertSame(canaryShader, actual.logicalShader());
            assertTrue(GL11C.glIsEnabled(GL11C.GL_CULL_FACE), "Cull enable is restored separately from DistortionGlState");
            assertArrayEquals(canaryColor, actual.shaderColor(), 1e-6f);
            assertUniformValues(canaryShader.MODEL_VIEW_MATRIX, canaryModelView);
            assertUniformValues(canaryShader.PROJECTION_MATRIX, canaryProjection);
            assertUniformValues(canaryShader.COLOR_MODULATOR, canaryColor);

            faultyShader.apply();
            assertEquals(faultyShader.getId(), GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM),
                    "A new vanilla shader apply after fault must rebind its program");
            faultyShader.clear();

            // The same pass instance remains usable after the exception.
            assertEquals(12, pass.render(target, payload, canaryShader));
            int vao = pass.vertexArrayForTest();
            int vbo = pass.vertexBufferForTest();
            assertTrue(vao != 0 && vbo != 0);
            VolumeSlicePayload invalid = new VolumeSlicePayload();
            invalid.begin();
            invalid.invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT, "fixture invalidation");
            assertEquals(0, pass.render(target, invalid, canaryShader));
            assertEquals(0, pass.lastIssuedVertices(), "Invalid payload cannot leave the prior issued count visible");
            assertEquals(0, pass.lastDrawCalls());
            pass.reset();
            assertEquals(0, pass.lastIssuedVertices());
            assertTrue(GL30C.glIsVertexArray(vao), "Reset retains reusable VAO capacity");
            assertTrue(GL15C.glIsBuffer(vbo), "Reset retains reusable VBO capacity");

            target.resize(80, 48, false);
            setBackground(target, 80, 48, 0.0f, 0.0f, 0.0f, 0.5f);
            assertEquals(12, pass.render(target, payload, canaryShader),
                    "The pass uses the resized target dimensions and viewport");
            assertPixel(target, 40, 24, 0.2, 0.1, 0.05, 0.5, 1,
                    "resized target receives the same prepared NDC payload");

            pass.close();
            assertFalse(GL30C.glIsVertexArray(vao), "Close deletes the owned VAO");
            assertFalse(GL15C.glIsBuffer(vbo), "Close deletes the owned VBO");
        } finally {
            GL30C.glBindVertexArray(0);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
            GL30C.glDeleteVertexArrays(canaryVao);
            GL15C.glDeleteBuffers(canaryVbo);
            target.destroyBuffers();
            canaryTarget.destroyBuffers();
        }
    }

    private static ShaderInstance positionColorShader() throws IOException {
        return new ShaderInstance(vanillaResourceProvider, "position_color", DefaultVertexFormat.POSITION_COLOR);
    }

    private static TextureTarget target(int width, int height) {
        return new TextureTarget(width, height, true, false);
    }

    private static void setBackground(TextureTarget target, int width, int height,
                                      float r, float g, float b, float a) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0, 0, width, height);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._depthMask(true);
        GlStateManager._enableDepthTest();
        GlStateManager._depthFunc(GL11C.GL_ALWAYS);
        GlStateManager._disableBlend();
        GlStateManager._disableScissorTest();
        GlStateManager._disableCull();
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._clearColor(r, g, b, a);
        GlStateManager._clearDepth(1.0);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL);
    }

    private static void assertLinearRgba8Target(TextureTarget target) {
        assertFalse(GL11C.glIsEnabled(GL30C.GL_FRAMEBUFFER_SRGB),
                "Pixel oracle uses the current linear working RGB with framebuffer sRGB disabled");
        int activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        int oldTexture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        GlStateManager._bindTexture(target.getColorTextureId());
        int internalFormat = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
        GlStateManager._bindTexture(oldTexture);
        GlStateManager._activeTexture(activeTexture);
        assertEquals(GL11C.GL_RGBA8, internalFormat, "TextureTarget pixel oracle is measured on RGBA8");
    }

    private static VolumeSlicePayload payload(Layer... layers) {
        VolumeSlicePayload result = new VolumeSlicePayload();
        result.begin();
        for (Layer layer : layers) {
            assertTrue(result.beginLayer());
            double[] positions = {
                    -1.0, -1.0, layer.z,
                     1.0, -1.0, layer.z,
                     1.0,  1.0, layer.z,
                    -1.0,  1.0, layer.z
            };
            double[] optics = {
                    layer.transmittance, layer.emissionR, layer.emissionG, layer.emissionB,
                    layer.transmittance, layer.emissionR, layer.emissionG, layer.emissionB,
                    layer.transmittance, layer.emissionR, layer.emissionG, layer.emissionB,
                    layer.transmittance, layer.emissionR, layer.emissionG, layer.emissionB
            };
            assertTrue(result.appendCell(0, 1, 2, 3, positions, optics));
        }
        result.finish();
        return result;
    }

    private static void assertPixel(TextureTarget target, int x, int y,
                                    double expectedR, double expectedG, double expectedB, double expectedA,
                                    int tolerance, String message) {
        int width = target.width;
        int height = target.height;
        ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GL11C.glReadPixels(0, 0, width, height, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
        int index = (y * width + x) * 4;
        assertEquals((int) Math.round(expectedR * 255.0), pixels.get(index) & 0xff, tolerance, message + " red");
        assertEquals((int) Math.round(expectedG * 255.0), pixels.get(index + 1) & 0xff, tolerance, message + " green");
        assertEquals((int) Math.round(expectedB * 255.0), pixels.get(index + 2) & 0xff, tolerance, message + " blue");
        assertEquals((int) Math.round(expectedA * 255.0), pixels.get(index + 3) & 0xff, tolerance, message + " alpha");
    }

    private static void assertDepth(TextureTarget target, int x, int y, float expected, String message) {
        FloatBuffer depth = ByteBuffer.allocateDirect(target.width * target.height * Float.BYTES)
                .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GL11C.glReadPixels(0, 0, target.width, target.height,
                GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, depth);
        assertEquals(expected, depth.get(y * target.width + x), 1.0e-6f, message);
    }

    private static void assertBlendEquations(int rgb, int alpha, String message) {
        assertEquals(rgb, GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_RGB), message + " RGB");
        assertEquals(alpha, GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_ALPHA), message + " alpha");
    }

    private static float[] matrixValues(Matrix4f matrix) {
        return matrix.get(new float[16]);
    }

    private static void assertUniformValues(Uniform uniform, float[] expected) {
        FloatBuffer values = uniform.getFloatBuffer();
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], values.get(i), 1e-6f, uniform.getName() + " uniform value " + i);
        }
    }

    private static void resetGlState() {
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
        GlStateManager._disableCull();
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(0);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
        GlStateManager._viewport(0, 0, 640, 480);
    }

    private void assumeGl() {
        Assumptions.assumeTrue(glReady, "OpenGL 4.3 context must be available");
    }

    private record Layer(float z, double transmittance, double emissionR, double emissionG, double emissionB) {}
}
