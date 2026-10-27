package dev.vdfrunrender.render.distortion;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.render.BasicRenderBackend;
import dev.vdfrunrender.render.DistortionGlState;
import dev.vdfrunrender.render.DistortionRenderPipeline;
import dev.vdfrunrender.render.RenderQuality;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.phys.Vec3;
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
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-G Phase 3 Automated OpenGL Pass Tests:
 * 1. Snapshot Target Lifecycle: lazy creation, resize on viewport change, reset on clear/destroy.
 * 2. Bypass Invariant: no blit or draw when totalFrameVertices == 0.
 * 3. CompareTuple Sorting: deterministic ordering (zSort desc, sequence asc, componentId asc).
 * 4. Full renderPass execution with vanilla shaders:
 *    - Unoccluded refraction.
 *    - Destination depth occlusion (pillar depth < wave depth rejected).
 *    - Foreground halo discard (alpha mask quad writes alpha = 0.0 -> discarded).
 * 5. Complete state restoration under both normal completion and exception injection (including ShaderInstance cache cleanup).
 * 6. Measured steady-state allocation in test fixture (pipeline itself allocates 0 bytes; pass bounded to 64 bytes/frame
 *    due to vanilla Mojang ShaderInstance.apply() iterator).
 */
@Tag("gl")
public class DistortionProductionPassTest {

    private static long window = 0;
    private static boolean glReady = false;
    private static ResourceProvider vanillaResourceProvider;

    private BasicRenderBackend backend;
    private DistortionRenderPipeline pipeline;
    private RenderQuality quality;
    private CoreCompiler.Capabilities testCaps;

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
                window = GLFW.glfwCreateWindow(640, 480, "ProductionPassTest", 0, 0);
                if (window != 0) {
                    GLFW.glfwMakeContextCurrent(window);
                    GL.createCapabilities();
                    glReady = true;

                    try {
                        Field field = RenderSystem.class.getDeclaredField("renderThread");
                        field.setAccessible(true);
                        field.set(null, Thread.currentThread());
                    } catch (Throwable ignored) {}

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
        (proxy, method, args) -> "packId".equals(method.getName()) ? "minecraft" : null
    );

    private static ResourceProvider createVanillaResourceProvider() {
        return loc -> {
            String path = "assets/" + loc.getNamespace() + "/" + loc.getPath();
            InputStream stream = DistortionProductionPassTest.class.getClassLoader().getResourceAsStream(path);
            if (stream != null) {
                try {
                    byte[] bytes = stream.readAllBytes();
                    return Optional.of(new Resource(DUMMY_PACK, () -> new ByteArrayInputStream(bytes)));
                } catch (IOException ignored) {}
            }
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
        if (pipeline != null) {
            pipeline.destroyBuffers();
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
            try { GLFW.glfwDestroyWindow(window); } catch (Throwable ignored) {}
            window = 0;
        }
        try { GLFW.glfwTerminate(); } catch (Throwable ignored) {}
        glReady = false;
    }

    private void assumeGl() {
        org.junit.jupiter.api.Assumptions.assumeTrue(glReady, "OpenGL context must be available");
        testCaps = VdfDefinitionRegistry.capabilities()
                .withGeometryKind("DISTORTION_WAVE")
                .withDistortionVectorBuffer(true);
        backend = new BasicRenderBackend();
        pipeline = backend.distortionPipeline();
        quality = backend.quality();
    }

    private VdfInstance createTestInstance(String compId, long seq, Vec3 pos) {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:instance_%s",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_ring",
                  "kind": "DISTORTION_WAVE",
                  "period": 1.0,
                  "min_radius": 1.0,
                  "max_radius": 5.0,
                  "plane": "HORIZONTAL_GROUND",
                  "max_alpha": 0.8
                }
              ],
              "materials": [{"id": "m_mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "%s",
                  "role": "CORE",
                  "geometry": "g_ring",
                  "material": "m_mat",
                  "scale": [1.0, 1.0, 1.0],
                  "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 2.0},
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["%s"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """.formatted(compId, compId, compId);
        var def = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps);
        var inst = new VdfInstance(def, pos, new Vec3(0, 0, 1), Map.of(), seq);
        inst.tick(0.4);
        inst.sampleComponent(0, 1.0f);
        return inst;
    }

    @Test
    @DisplayName("Snapshot Target Lifecycle: Lazy Creation, Dynamic Resize & Cleanup")
    void testSnapshotTargetLifecycle() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            DistortionRenderPipeline.ShaderProvider shaderProvider = texColor -> texColor ? texColorShader : posShader;

            // 1. Initial state: snapshotTarget is null
            assertNull(pipeline.snapshotTarget(), "Snapshot target must initially be null");

            // 2. Prepare an active wave
            Vec3 eye = new Vec3(0, 5, 0);
            Vec3 pos = new Vec3(0, 0, 10);
            var inst = createTestInstance("ring_1", 101L, pos);

            Matrix4f view = new Matrix4f().lookAt(0, 5, 0, 0, 0, 10, 0, 1, 0);
            Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 1.0f, 0.05f, 100.0f);

            pipeline.beginFrame();
            pipeline.prepare(inst, 0, inst.sample, view, proj, eye);
            assertTrue(pipeline.totalFrameVertices() > 0);

            // 3. Render pass with 64x64 mainTarget -> snapshotTarget created
            TextureTarget target64 = new TextureTarget(64, 64, true, false);
            try {
                pipeline.renderPass(target64, List.of(inst), quality, shaderProvider);
                assertNotNull(pipeline.snapshotTarget(), "Snapshot target must be lazily created on first render pass");
                assertEquals(64, pipeline.snapshotTarget().width);
                assertEquals(64, pipeline.snapshotTarget().height);

                // 4. Next frame: mainTarget resized to 128x96 -> snapshotTarget resized
                pipeline.beginFrame();
                pipeline.prepare(inst, 0, inst.sample, view, proj, eye);

                TextureTarget target128 = new TextureTarget(128, 96, true, false);
                try {
                    pipeline.renderPass(target128, List.of(inst), quality, shaderProvider);
                    assertEquals(128, pipeline.snapshotTarget().width, "Snapshot target must resize to match new width");
                    assertEquals(96, pipeline.snapshotTarget().height, "Snapshot target must resize to match new height");
                } finally {
                    target128.destroyBuffers();
                }
            } finally {
                target64.destroyBuffers();
            }

            // 5. Cleanup / destroyBuffers -> snapshotTarget is destroyed and becomes null
            pipeline.destroyBuffers();
            assertNull(pipeline.snapshotTarget(), "destroyBuffers must destroy snapshot target and set to null");
        }
    }

    @Test
    @DisplayName("Bypass Invariant: When totalFrameVertices == 0, Pass Bypasses Entirely")
    void testBypassInvariantWhenNoWavesActive() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            DistortionRenderPipeline.ShaderProvider shaderProvider = texColor -> texColor ? texColorShader : posShader;

            TextureTarget target = new TextureTarget(64, 64, true, false);
            try {
                pipeline.beginFrame();
                assertEquals(0, pipeline.totalFrameVertices());

                // No waves prepared -> renderPass must immediately return without touching GL state
                pipeline.renderPass(target, List.of(), quality, shaderProvider);

                assertNull(pipeline.snapshotTarget(), "Snapshot target must NOT be created when bypassed");
                assertEquals(0, pipeline.activeWaveCount(), "Active wave count must be 0");
            } finally {
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("Deterministic CompareTuple Sorting: (zSort desc, sequence asc, componentId asc)")
    void testDeterministicCompareTupleSorting() {
        var a = new DistortionRenderPipeline.ActiveWave();
        var b = new DistortionRenderPipeline.ActiveWave();

        // 1. zSort primary: farther wave (higher zSort) comes first
        a.set(null, 0, "c", 10L, 0.8f, 0.9f);
        b.set(null, 0, "c", 10L, 0.5f, 0.9f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Higher zSort must sort before lower zSort");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 2. Same zSort -> sequence secondary (ascending)
        a.set(null, 0, "c", 5L, 0.8f, 0.9f);
        b.set(null, 0, "c", 10L, 0.8f, 0.9f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Lower sequence must sort before higher sequence");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 3. Same zSort and sequence -> componentId tertiary (alphabetical ascending)
        a.set(null, 0, "alpha", 10L, 0.8f, 0.9f);
        b.set(null, 0, "beta", 10L, 0.8f, 0.9f);
        assertTrue(DistortionRenderPipeline.compareWaves(a, b) < 0, "Alphabetical componentId must break ties deterministically");
        assertTrue(DistortionRenderPipeline.compareWaves(b, a) > 0);

        // 4. Exactly equal -> compare returns 0
        a.set(null, 0, "alpha", 10L, 0.8f, 0.9f);
        b.set(null, 0, "alpha", 10L, 0.8f, 0.9f);
        assertEquals(0, DistortionRenderPipeline.compareWaves(a, b));
    }

    @Test
    @DisplayName("State Restoration Contract: All State Dimensions Restored on Normal Completion")
    void testStateRestorationContractNormal() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            DistortionRenderPipeline.ShaderProvider shaderProvider = texColor -> texColor ? texColorShader : posShader;

            Vec3 eye = new Vec3(0, 5, 0);
            Vec3 pos = new Vec3(0, 0, 10);
            var inst = createTestInstance("ring_state", 201L, pos);
            Matrix4f view = new Matrix4f().lookAt(0, 5, 0, 0, 0, 10, 0, 1, 0);
            Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 1.0f, 0.05f, 100.0f);

            pipeline.beginFrame();
            pipeline.prepare(inst, 0, inst.sample, view, proj, eye);

            TextureTarget target = new TextureTarget(64, 64, true, false);
            int canaryVao = GL30C.glGenVertexArrays();
            int canaryVbo = GL15C.glGenBuffers();
            int canaryTex = GL11C.glGenTextures();
            try {
                // Setup distinct custom initial states
                GlStateManager._colorMask(true, false, true, false);
                GlStateManager._clearColor(0.2f, 0.3f, 0.4f, 0.5f);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ONE, GL11C.GL_ZERO);
                GlStateManager._enableDepthTest();
                GlStateManager._depthMask(true);
                GlStateManager._depthFunc(GL11C.GL_GREATER);
                GlStateManager._enableScissorTest();
                GlStateManager._scissorBox(10, 10, 40, 40);
                RenderSystem.setShaderColor(0.25f, 0.5f, 0.75f, 1.0f);

                // Setup non-default canary state for VAO, VBO, texture 0, program, and logical shader
                GL30C.glBindVertexArray(canaryVao);
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, canaryVbo);
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, canaryTex);
                GlStateManager._bindTexture(canaryTex);
                RenderSystem.setShaderTexture(0, canaryTex);
                RenderSystem.setShader(() -> posShader);
                posShader.apply();

                DistortionGlState.SavedRenderState expectedState = DistortionGlState.saveState();
                assertEquals(canaryVao, expectedState.vao(), "Expected state must capture canary VAO");
                assertEquals(canaryVbo, expectedState.arrayBuffer(), "Expected state must capture canary VBO");
                assertEquals(canaryTex, expectedState.glTexture0Binding(), "Expected state must capture canary texture 0");
                assertEquals(canaryTex, expectedState.logicalShaderTexture0(), "Expected state must capture canary logical texture 0");
                assertEquals(posShader.getId(), expectedState.glProgram(), "Expected state must capture canary GL program");
                assertSame(posShader, expectedState.logicalShader(), "Expected state must capture canary logical shader");

                // Execute renderPass
                pipeline.renderPass(target, List.of(inst), quality, shaderProvider);

                DistortionGlState.SavedRenderState actualState = DistortionGlState.saveState();

                // Assert full bit-identical restoration of all state dimensions
                assertEquals(expectedState.vao(), actualState.vao(), "VAO binding must be restored");
                assertEquals(expectedState.arrayBuffer(), actualState.arrayBuffer(), "VBO binding must be restored");
                assertEquals(expectedState.glTexture0Binding(), actualState.glTexture0Binding(), "GL texture 0 binding must be restored");
                assertEquals(canaryTex, actualState.glTexture0Binding(), "Canary texture must remain bound on texture unit 0");
                assertEquals(canaryTex, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), "OpenGL texture 0 binding must be canaryTex");
                assertEquals(canaryTex, actualState.logicalShaderTexture0(), "Logical shader texture 0 must be restored");
                assertEquals(expectedState.glProgram(), actualState.glProgram(), "GL program must be restored");
                assertSame(expectedState.logicalShader(), actualState.logicalShader(), "Logical shader must be restored");

                assertArrayEquals(expectedState.colorMask(), actualState.colorMask(), "Color mask must be restored");
                assertArrayEquals(expectedState.clearColor(), actualState.clearColor(), 1e-5f, "Clear color must be restored");
                assertEquals(expectedState.blend(), actualState.blend(), "Blend enable must be restored");
                assertEquals(expectedState.srcRgb(), actualState.srcRgb(), "Blend srcRgb must be restored");
                assertEquals(expectedState.dstRgb(), actualState.dstRgb(), "Blend dstRgb must be restored");
                assertEquals(expectedState.depthTest(), actualState.depthTest(), "Depth test enable must be restored");
                assertEquals(expectedState.depthMask(), actualState.depthMask(), "Depth mask must be restored");
                assertEquals(expectedState.depthFunc(), actualState.depthFunc(), "Depth func must be restored");
                assertEquals(expectedState.scissorTest(), actualState.scissorTest(), "Scissor test must be restored");
                assertArrayEquals(expectedState.scissorBox(), actualState.scissorBox(), "Scissor box must be restored");
                assertArrayEquals(expectedState.shaderColor(), actualState.shaderColor(), 1e-5f, "Shader color must be restored");
            } finally {
                posShader.clear();
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
                GlStateManager._bindTexture(0);
                GL11C.glDeleteTextures(canaryTex);
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
                GL30C.glBindVertexArray(0);
                GL15C.glDeleteBuffers(canaryVbo);
                GL30C.glDeleteVertexArrays(canaryVao);
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("State Restoration Contract: All State Dimensions Restored on Exception Path (Mid-Pass)")
    void testStateRestorationContractException() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            Vec3 eye = new Vec3(0, 5, 0);
            Vec3 pos = new Vec3(0, 0, 10);
            var inst = createTestInstance("ring_ex", 301L, pos);
            Matrix4f view = new Matrix4f().lookAt(0, 5, 0, 0, 0, 10, 0, 1, 0);
            Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 1.0f, 0.05f, 100.0f);

            pipeline.beginFrame();
            pipeline.prepare(inst, 0, inst.sample, view, proj, eye);

            TextureTarget target = new TextureTarget(64, 64, true, false);
            int canaryVao = GL30C.glGenVertexArrays();
            int canaryVbo = GL15C.glGenBuffers();
            int canaryTex = GL11C.glGenTextures();
            try {
                GlStateManager._colorMask(false, true, false, true);
                GlStateManager._clearColor(0.1f, 0.2f, 0.3f, 0.4f);
                GlStateManager._enableDepthTest();
                GlStateManager._depthMask(true);
                GlStateManager._depthFunc(GL11C.GL_ALWAYS);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(GL11C.GL_ONE, GL11C.GL_ONE, GL11C.GL_ZERO, GL11C.GL_ONE);
                GlStateManager._enableScissorTest();
                GlStateManager._scissorBox(5, 5, 30, 30);
                RenderSystem.setShaderColor(0.1f, 0.3f, 0.5f, 0.7f);

                GL30C.glBindVertexArray(canaryVao);
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, canaryVbo);
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, canaryTex);
                GlStateManager._bindTexture(canaryTex);
                RenderSystem.setShaderTexture(0, canaryTex);
                RenderSystem.setShader(() -> posShader);
                posShader.apply();

                DistortionGlState.SavedRenderState expectedState = DistortionGlState.saveState();
                assertEquals(canaryVao, expectedState.vao());
                assertEquals(canaryVbo, expectedState.arrayBuffer());
                assertEquals(canaryTex, expectedState.glTexture0Binding());
                assertEquals(canaryTex, expectedState.logicalShaderTexture0());
                assertEquals(posShader.getId(), expectedState.glProgram());
                assertSame(posShader, expectedState.logicalShader());

                // Faulty shader provider throwing exception ONCE mid-pass (after buffer and program are bound)
                java.util.concurrent.atomic.AtomicBoolean hasThrown = new java.util.concurrent.atomic.AtomicBoolean(false);
                ShaderInstance faultyTexColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR) {
                    @Override
                    public void apply() {
                        super.apply();
                        if (hasThrown.compareAndSet(false, true)) {
                            throw new RuntimeException("Simulated mid-pass crash after buffer & shader program binding");
                        }
                    }
                };

                DistortionRenderPipeline.ShaderProvider faultyProvider = texColor -> texColor ? faultyTexColorShader : posShader;

                assertThrows(RuntimeException.class, () ->
                    pipeline.renderPass(target, List.of(inst), quality, faultyProvider)
                );

                DistortionGlState.SavedRenderState actualState = DistortionGlState.saveState();

                // Verify finally block restored state despite mid-pass exception
                assertEquals(expectedState.vao(), actualState.vao(), "VAO binding must be restored on exception");
                assertEquals(expectedState.arrayBuffer(), actualState.arrayBuffer(), "VBO binding must be restored on exception");
                assertEquals(expectedState.glTexture0Binding(), actualState.glTexture0Binding(), "GL texture 0 binding must be restored on exception");
                assertEquals(canaryTex, actualState.glTexture0Binding(), "Canary texture must remain bound on texture unit 0 on exception");
                assertEquals(canaryTex, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), "OpenGL texture 0 binding must be canaryTex on exception");
                assertEquals(canaryTex, actualState.logicalShaderTexture0(), "Logical shader texture 0 must be restored on exception");
                assertEquals(expectedState.glProgram(), actualState.glProgram(), "GL program must be restored on exception");
                assertSame(expectedState.logicalShader(), actualState.logicalShader(), "Logical shader must be restored on exception");

                assertArrayEquals(expectedState.colorMask(), actualState.colorMask(), "Color mask must be restored on exception");
                assertArrayEquals(expectedState.clearColor(), actualState.clearColor(), 1e-5f, "Clear color must be restored on exception");
                assertEquals(expectedState.depthTest(), actualState.depthTest(), "Depth test must be restored on exception");
                assertEquals(expectedState.depthMask(), actualState.depthMask(), "Depth mask must be restored on exception");
                assertEquals(expectedState.depthFunc(), actualState.depthFunc(), "Depth func must be restored on exception");
                assertEquals(expectedState.blend(), actualState.blend(), "Blend must be restored on exception");
                assertEquals(expectedState.srcRgb(), actualState.srcRgb(), "Blend srcRgb must be restored on exception");
                assertEquals(expectedState.scissorTest(), actualState.scissorTest(), "Scissor test must be restored on exception");
                assertArrayEquals(expectedState.scissorBox(), actualState.scissorBox(), "Scissor box must be restored on exception");
                assertArrayEquals(expectedState.shaderColor(), actualState.shaderColor(), 1e-5f, "Shader color must be restored on exception");

                // P1 Regression: verify ShaderInstance internal cache (lastProgramId, lastAppliedShader) was cleaned up.
                // Precondition: faultyTexColorShader has a different programId from canary posShader.
                assertNotEquals(expectedState.glProgram(), faultyTexColorShader.getId(),
                        "Faulty shader program ID must differ from canary program ID");
                // Re-applying faultyTexColorShader (now that one-shot exception has passed) must bind its own program, NOT keep canary program.
                faultyTexColorShader.apply();
                assertEquals(faultyTexColorShader.getId(), GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM),
                        "Re-applying shader after mid-pass exception must bind its GL program (ShaderInstance cache must not desync)");
                faultyTexColorShader.clear();

                faultyTexColorShader.close();
            } finally {
                posShader.clear();
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
                GlStateManager._bindTexture(0);
                GL11C.glDeleteTextures(canaryTex);
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
                GL30C.glBindVertexArray(0);
                GL15C.glDeleteBuffers(canaryVbo);
                GL30C.glDeleteVertexArrays(canaryVao);
                target.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("Production Pass: Pixel Readback Proves Refraction, Occlusion, and Halo Discard")
    void testRenderPassRefractionAndOcclusionPixelReadback() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            DistortionRenderPipeline.ShaderProvider shaderProvider = texColor -> texColor ? texColorShader : posShader;

            int w = 64;
            int h = 64;
            TextureTarget mainTarget = new TextureTarget(w, h, true, false);

            try {
                // 1. Setup Test Scene in mainTarget:
                // Background at depth 0.95 (zNdc = 0.90):
                // - Default: Black (0, 0, 0)
                // - Patch X in [32, 47], Y in [16, 47]: White (1, 1, 1)
                GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
                GlStateManager._viewport(0, 0, w, h);
                GlStateManager._colorMask(true, true, true, true);
                GlStateManager._depthMask(true);
                GlStateManager._enableDepthTest();
                GlStateManager._depthFunc(GL11C.GL_ALWAYS);
                GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
                GlStateManager._clearDepth(0.95);
                GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);

                // Draw background white patch [32, 47] x [16, 47] at depth 0.95 (zNdc = 0.90)
                // NDC x in [0.0, 0.5], y in [-0.5, 0.5]
                drawPositionMesh(posShader, new float[]{
                    0.0f, -0.5f, 0.90f,
                    0.5f, -0.5f, 0.90f,
                    0.5f,  0.5f, 0.90f,
                    0.0f, -0.5f, 0.90f,
                    0.5f,  0.5f, 0.90f,
                    0.0f,  0.5f, 0.90f
                }, 1.0f, 1.0f, 1.0f, 1.0f);

                // Draw foreground red pillar [16, 31] x [16, 47] at depth 0.55 (zNdc = 0.10)
                // NDC x in [-0.5, 0.0], y in [-0.5, 0.5]
                drawPositionMesh(posShader, new float[]{
                   -0.5f, -0.5f, 0.10f,
                    0.0f, -0.5f, 0.10f,
                    0.0f,  0.5f, 0.10f,
                   -0.5f, -0.5f, 0.10f,
                    0.0f,  0.5f, 0.10f,
                   -0.5f,  0.5f, 0.10f
                }, 1.0f, 0.0f, 0.0f, 1.0f);

                // 2. Prepare Wave 1: Refraction wave sampling unoccluded black background into white patch
                // Destination: NDC x in [0.25, 0.46875] (X in [40, 47])
                // Refracted UV shift +12px -> samples X = 56 (black background)
                // Depth: 0.70 (zNdc = 0.40)
                var inst = createTestInstance("ring_refract", 401L, new Vec3(0, 0, 10));

                pipeline.beginFrame();
                var state = pipeline.prepareState(inst, 0);
                state.submittedCount = 6;
                state.valid = true;
                state.preparedFrame = pipeline.currentFrame();
                state.zMask = 0.65f; // zNdc = 0.30 (in front of wave 0.40, behind pillar 0.10)
                state.zSort = 0.70f;

                float waveZ = 0.40f;
                float x0 = 0.25f, x1 = 0.46875f;
                float y0 = -0.375f, y1 = 0.375f;
                float u0 = (40.0f + 12.0f) / 64.0f; // 52/64 -> samples black background [48, 63]
                float u1 = (47.0f + 12.0f) / 64.0f; // 59/64
                float v0 = 20.0f / 64.0f, v1 = 44.0f / 64.0f;

                // Vertex 0: (x0, y0)
                setWaveVertex(state.vertices[0], x0, y0, waveZ, u0, v0);
                setWaveVertex(state.vertices[1], x1, y0, waveZ, u1, v0);
                setWaveVertex(state.vertices[2], x1, y1, waveZ, u1, v1);
                setWaveVertex(state.vertices[3], x0, y0, waveZ, u0, v0);
                setWaveVertex(state.vertices[4], x1, y1, waveZ, u1, v1);
                setWaveVertex(state.vertices[5], x0, y1, waveZ, u0, v1);

                // Also inject a Halo wave (sampling red pillar from white background) to test fragment discard
                // Destination X in [32, 40] (NDC [0.0, 0.25]), samples left by 12px -> X in [20, 28] (red pillar)
                var instHalo = createTestInstance("ring_halo", 402L, new Vec3(0, 0, 10));
                var stateHalo = pipeline.prepareState(instHalo, 0);
                stateHalo.submittedCount = 6;
                stateHalo.valid = true;
                stateHalo.preparedFrame = pipeline.currentFrame();
                stateHalo.zMask = 0.65f;
                stateHalo.zSort = 0.70f;

                float xh0 = 0.0f, xh1 = 0.25f;
                float uh0 = (32.0f - 12.0f) / 64.0f; // 20/64 (inside red pillar)
                float uh1 = (40.0f - 12.0f) / 64.0f; // 28/64 (inside red pillar)
                setWaveVertex(stateHalo.vertices[0], xh0, y0, waveZ, uh0, v0);
                setWaveVertex(stateHalo.vertices[1], xh1, y0, waveZ, uh1, v0);
                setWaveVertex(stateHalo.vertices[2], xh1, y1, waveZ, uh1, v1);
                setWaveVertex(stateHalo.vertices[3], xh0, y0, waveZ, uh0, v0);
                setWaveVertex(stateHalo.vertices[4], xh1, y1, waveZ, uh1, v1);
                setWaveVertex(stateHalo.vertices[5], xh0, y1, waveZ, uh0, v1);

                // Also inject Wave 3: True Destination Depth Occlusion wave (Directly covering the red pillar!)
                // Destination: NDC x in [-0.375, -0.125] (X in [20, 28]), Y in [-0.25, 0.25] (Y in [24, 40])
                // Wave depth: 0.70 (zNdc = 0.40) > Pillar depth 0.55 (zNdc = 0.10)
                // Color of wave vertex: White (1, 1, 1, 1)
                var instOccluded = createTestInstance("ring_occluded", 403L, new Vec3(0, 0, 10));
                var stateOccluded = pipeline.prepareState(instOccluded, 0);
                stateOccluded.submittedCount = 6;
                stateOccluded.valid = true;
                stateOccluded.preparedFrame = pipeline.currentFrame();
                stateOccluded.zMask = 0.65f;
                stateOccluded.zSort = 0.70f;

                float xo0 = -0.375f, xo1 = -0.125f;
                float yo0 = -0.25f, yo1 = 0.25f;
                setWaveVertex(stateOccluded.vertices[0], xo0, yo0, waveZ, u0, v0);
                setWaveVertex(stateOccluded.vertices[1], xo1, yo0, waveZ, u1, v0);
                setWaveVertex(stateOccluded.vertices[2], xo1, yo1, waveZ, u1, v1);
                setWaveVertex(stateOccluded.vertices[3], xo0, yo0, waveZ, u0, v0);
                setWaveVertex(stateOccluded.vertices[4], xo1, yo1, waveZ, u1, v1);
                setWaveVertex(stateOccluded.vertices[5], xo0, yo1, waveZ, u0, v1);

                // Run production renderPass with all 3 waves!
                pipeline.renderPass(mainTarget, List.of(inst, instHalo, instOccluded), quality, shaderProvider);
                assertEquals(18, pipeline.lastPassSubmittedVertices(), "Three six-vertex waves must issue 18 vertices");
                assertEquals(3, pipeline.lastPassWaves());
                assertEquals(1, pipeline.lastPassCaptures(), "All waves share one scene capture");

                // 3. Read back pixels from mainTarget
                GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, mainTarget.frameBufferId);
                ByteBuffer pixels = ByteBuffer.allocateDirect(w * h * 4);
                GL11C.glReadPixels(0, 0, w, h, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);

                // Pixel (24, 32): Inside foreground red pillar [16, 31] AND inside Wave 3 destination footprint [20, 28]!
                // Because Wave 3 depth (0.70) > Pillar depth (0.55), GL_LEQUAL depth test rejects wave fragments!
                // Pixel (24, 32) MUST REMAIN strictly 100% Red (255, 0, 0)!
                int idxPillar = (32 * w + 24) * 4;
                int rPillar = pixels.get(idxPillar) & 0xFF;
                int gPillar = pixels.get(idxPillar + 1) & 0xFF;
                int bPillar = pixels.get(idxPillar + 2) & 0xFF;
                assertEquals(255, rPillar, "Foreground pillar red channel must remain 255 under direct wave footprint");
                assertEquals(0, gPillar, "Foreground pillar green channel must remain 0 under direct wave footprint");
                assertEquals(0, bPillar, "Foreground pillar blue channel must remain 0 under direct wave footprint");

                // Pixel (44, 32): Unoccluded refraction region.
                // Initially white (255, 255, 255), wave refracts black background (0, 0, 0) into it!
                int idxRefract = (32 * w + 44) * 4;
                int rRefract = pixels.get(idxRefract) & 0xFF;
                assertEquals(0, rRefract, "Unoccluded wave must refract black background into white patch (expected 0, got " + rRefract + ")");

                // Pixel (34, 32): Halo discard region.
                // Initially white (255, 255, 255). Wave attempted to refract red pillar, but mask set alpha = 0.
                // position_tex_color discarded fragment (color.a < 0.1), so original White (255, 255, 255) is preserved!
                int idxHalo = (32 * w + 34) * 4;
                int rHalo = pixels.get(idxHalo) & 0xFF;
                int gHalo = pixels.get(idxHalo + 1) & 0xFF;
                int bHalo = pixels.get(idxHalo + 2) & 0xFF;
                assertEquals(255, rHalo, "Halo discard must preserve white background (expected 255, got " + rHalo + ")");
                assertEquals(255, gHalo, "Halo discard must preserve white background (expected 255, got " + gHalo + ")");
                assertEquals(255, bHalo, "Halo discard must preserve white background (expected 255, got " + bHalo + ")");

                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError(), "No OpenGL errors during production renderPass execution");
            } finally {
                mainTarget.destroyBuffers();
            }
        }
    }

    @Test
    @DisplayName("Steady-State Allocation: Measured 64 Bytes/Frame Bounded to Vanilla Shader Apply Iterator")
    void testRenderPassSteadyStateAllocation() throws Exception {
        assumeGl();

        try (ShaderInstance posShader = new ShaderInstance(vanillaResourceProvider, "position", DefaultVertexFormat.POSITION);
             ShaderInstance texColorShader = new ShaderInstance(vanillaResourceProvider, "position_tex_color", DefaultVertexFormat.POSITION_TEX_COLOR)) {

            DistortionRenderPipeline.ShaderProvider shaderProvider = texColor -> texColor ? texColorShader : posShader;

            Vec3 eye = new Vec3(0, 5, 0);
            Vec3 pos = new Vec3(0, 0, 10);
            var inst = createTestInstance("ring_alloc", 501L, pos);
            Matrix4f view = new Matrix4f().lookAt(0, 5, 0, 0, 0, 10, 0, 1, 0);
            Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 1.0f, 0.05f, 100.0f);

            TextureTarget target = new TextureTarget(64, 64, true, false);
            List<VdfInstance> effectsList = List.of(inst);
            try {
                // Warm-up: 5 frames to ensure snapshot target and GL buffers are allocated and capacity stabilized
                for (int f = 0; f < 5; f++) {
                    pipeline.beginFrame();
                    pipeline.prepare(inst, 0, inst.sample, view, proj, eye);
                    pipeline.renderPass(target, effectsList, quality, shaderProvider);
                }

                long threadId = Thread.currentThread().threadId();
                com.sun.management.ThreadMXBean mxBean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

                long s0 = mxBean.getThreadAllocatedBytes(threadId);
                DistortionGlState.saveState(pipeline.getSavedGlStateForTest());
                long s1 = mxBean.getThreadAllocatedBytes(threadId);
                DistortionGlState.restoreState(pipeline.getSavedGlStateForTest());

                long cd0 = mxBean.getThreadAllocatedBytes(threadId);
                pipeline.snapshotTarget().copyDepthFrom(target);
                long cd1 = mxBean.getThreadAllocatedBytes(threadId);

                // Run 20 consecutive passes in this fixture
                long b_start = mxBean.getThreadAllocatedBytes(threadId);
                for (int f = 0; f < 20; f++) {
                    pipeline.renderPass(target, effectsList, quality, shaderProvider);
                }
                long b_end = mxBean.getThreadAllocatedBytes(threadId);
                long allocatedBytes = b_end - b_start;

                // Verify pipeline code itself has 0 steady-state allocations:
                assertEquals(0L, s1 - s0, "DistortionGlState.saveState must allocate 0 bytes on heap");
                assertEquals(0L, cd1 - cd0, "snapshotTarget.copyDepthFrom must allocate 0 bytes on heap");

                // Vanilla Minecraft ShaderInstance.apply() contains an enhanced for loop `for (Uniform u : this.uniforms)`
                // which compiles to `this.uniforms.iterator()`, allocating an ArrayList$Itr (32 bytes) per apply() call.
                // In this 1-wave test fixture with 2 shader applications per wave (position mask + tex_color draw),
                // Mojang Blaze3D allocates exactly 64 bytes/frame (measured 1,280 bytes across 20 passes).
                long expectedFixtureAllocatedBytes = 20 * 64L;
                assertEquals(expectedFixtureAllocatedBytes, allocatedBytes,
                        "Steady-state allocation for this fixture is measured and strictly bounded to vanilla Mojang ShaderInstance.apply() iterator "
                                + "(32 bytes * 2 = 64 bytes/frame, exactly " + expectedFixtureAllocatedBytes + " bytes over 20 frames; "
                                + "DistortionRenderPipeline and DistortionGlState allocate exactly 0 bytes)");
            } finally {
                target.destroyBuffers();
            }
        }
    }

    private static void setWaveVertex(DistortionRenderPipeline.NdcVertex v, float x, float y, float z, float u, float vCoord) {
        v.xNdc = x;
        v.yNdc = y;
        v.zNdc = z;
        v.zWin = 0.5f * z + 0.5f;
        v.uDisplaced = u;
        v.vDisplaced = vCoord;
        v.uBase = 0.5f + 0.5f * x;
        v.vBase = 0.5f + 0.5f * y;
        v.r = 1.0f; v.g = 1.0f; v.b = 1.0f; v.a = 1.0f;
    }

    private static void drawPositionMesh(ShaderInstance shader, float[] vertices,
                                         float r, float g, float b, float a) {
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

            Matrix4f identity = new Matrix4f().identity();
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderColor(r, g, b, a);
            shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, identity, identity, null);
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
}
