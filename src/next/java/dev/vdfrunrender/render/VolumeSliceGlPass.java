package dev.vdfrunrender.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.function.Supplier;

/**
 * GL spike that submits a prepared volume payload with Minecraft's vanilla
 * {@code position_color} shader. It consumes prepared positions and optical
 * values only; density and integration stay in the CPU batch.
 */
public final class VolumeSliceGlPass implements AutoCloseable {
    private static final int FLOATS_PER_VERTEX = 7;
    private static final int MAX_VERTICES_PER_PASS = VolumeSlicePayload.MAX_VERTICES;
    private static final int MAX_ISSUED_VERTICES = MAX_VERTICES_PER_PASS * 2;

    private final DistortionGlState.SavedRenderState savedGlState = new DistortionGlState.SavedRenderState();
    private final Matrix4f identity = new Matrix4f().identity();
    private final float[] savedModelView = new float[16];
    private final float[] savedProjection = new float[16];
    private final float[] savedColorModulator = new float[4];
    private ShaderInstance activeShader;
    private final Supplier<ShaderInstance> activeShaderSupplier = () -> activeShader;

    // Both optical passes share one bounded upload; layer draws only change offsets.
    private FloatBuffer vertexData = ByteBuffer.allocateDirect(
                    MAX_ISSUED_VERTICES * FLOATS_PER_VERTEX * Float.BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();

    private int vertexArray;
    private int vertexBuffer;
    private int configuredShaderId = -1;
    private int savedBlendEquationRgb;
    private int savedBlendEquationAlpha;
    private int lastIssuedVertices;
    private int lastDrawCalls;
    private int lastBufferUploads;
    private int lastLayers;
    private String lastDiagnostic = "";
    private boolean savedCull;
    private boolean inPass;
    private boolean closed;

    /** Draws using Minecraft's actual vanilla position/color shader. */
    public int render(RenderTarget target, VolumeSlicePayload payload) {
        return render(target, payload, GameRenderer.getPositionColorShader());
    }

    /** Package-private shader seam for isolated GL contract tests. */
    int render(RenderTarget target, VolumeSlicePayload payload, ShaderInstance shader) {
        resetCounts();
        if (closed) throw new IllegalStateException("VolumeSliceGlPass is closed");
        if (inPass) throw new IllegalStateException("VolumeSliceGlPass is not reentrant");
        if (target == null || target.width <= 0 || target.height <= 0
                || payload == null || !payload.valid()) {
            lastDiagnostic = "Target or prepared volume payload is unavailable";
            return 0;
        }
        if (shader == null) {
            lastDiagnostic = "Vanilla position_color shader is unavailable";
            return 0;
        }

        long expectedIssued = 0L;
        int layerCount = payload.layerCount();
        for (int layer = 0; layer < layerCount; layer++) {
            int start = payload.layerStart(layer);
            int count = payload.layerVertexCount(layer);
            if (start < 0 || count < 0 || start > payload.vertexCount() - count) {
                lastDiagnostic = "Prepared layer range is invalid";
                return 0;
            }
            expectedIssued += (long) count * 2L;
            if (expectedIssued > MAX_ISSUED_VERTICES) {
                lastDiagnostic = "Prepared payload exceeds the GL issued-vertex cap";
                return 0;
            }
        }
        if (expectedIssued == 0L) return 0;
        if (expectedIssued != payload.actualIssuedVertices()) {
            lastDiagnostic = "Prepared and per-layer issued-vertex counts differ";
            return 0;
        }
        if (shader.MODEL_VIEW_MATRIX == null || shader.PROJECTION_MATRIX == null
                || shader.COLOR_MODULATOR == null) {
            lastDiagnostic = "Vanilla position_color is missing a required uniform";
            return 0;
        }

        RenderSystem.assertOnRenderThread();
        DistortionGlState.saveState(savedGlState);
        savedCull = GL11C.glIsEnabled(GL11C.GL_CULL_FACE);
        savedBlendEquationRgb = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_RGB);
        savedBlendEquationAlpha = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_ALPHA);
        activeShader = shader;
        inPass = true;
        boolean uniformsCaptured = false;
        Throwable failure = null;
        try {
            // Make the pass shader the logical shader before any operation that
            // can fail, so DistortionGlState's cleanup clears its ShaderInstance
            // cache even when setup or drawing throws.
            RenderSystem.setShader(activeShaderSupplier);
            saveUniform(shader.MODEL_VIEW_MATRIX, savedModelView, "ModelViewMat");
            saveUniform(shader.PROJECTION_MATRIX, savedProjection, "ProjMat");
            saveUniform(shader.COLOR_MODULATOR, savedColorModulator, "ColorModulator");
            uniformsCaptured = true;

            ensureGlObjects(shader);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            shader.MODEL_VIEW_MATRIX.set(identity);
            shader.PROJECTION_MATRIX.set(identity);
            shader.COLOR_MODULATOR.set(1.0f, 1.0f, 1.0f, 1.0f);

            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._viewport(0, 0, target.width, target.height);
            GlStateManager._disableScissorTest();
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._enableDepthTest();
            GlStateManager._depthFunc(GL11C.GL_LEQUAL);
            GlStateManager._depthMask(false);
            GlStateManager._disableCull();
            GlStateManager._enableBlend();
            GL20C.glBlendEquationSeparate(GL14C.GL_FUNC_ADD, GL14C.GL_FUNC_ADD);

            // The shader is applied once and remains bound while blend factors
            // change between attenuation and emission for each far-to-near layer.
            shader.apply();
            uploadVertices(payload);
            for (int layer = layerCount - 1; layer >= 0; layer--) {
                int count = payload.layerVertexCount(layer);
                if (count == 0) continue;
                int start = payload.layerStart(layer);

                GlStateManager._blendFuncSeparate(
                        GL11C.GL_ZERO, GL11C.GL_ONE_MINUS_SRC_ALPHA,
                        GL11C.GL_ZERO, GL11C.GL_ONE);
                GL30C.glBindVertexArray(vertexArray);
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, start, count);
                lastIssuedVertices += count;
                lastDrawCalls++;

                GlStateManager._blendFuncSeparate(
                        GL11C.GL_ONE, GL11C.GL_ONE,
                        GL11C.GL_ZERO, GL11C.GL_ONE);
                GL30C.glBindVertexArray(vertexArray);
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, payload.vertexCount() + start, count);
                lastIssuedVertices += count;
                lastDrawCalls++;
                lastLayers++;
            }
            return lastIssuedVertices;
        } catch (RuntimeException | Error thrown) {
            failure = thrown;
            throw thrown;
        } finally {
            Throwable cleanupFailure = null;
            if (uniformsCaptured) {
                try {
                    shader.MODEL_VIEW_MATRIX.set(savedModelView);
                    shader.PROJECTION_MATRIX.set(savedProjection);
                    shader.COLOR_MODULATOR.set(savedColorModulator);
                    // Re-upload the shader's entry uniforms before restoring the
                    // caller's program, including when an apply/draw fault occurs.
                    shader.apply();
                } catch (Throwable thrown) {
                    cleanupFailure = thrown;
                }
            }
            try {
                if (savedCull) GlStateManager._enableCull();
                else GlStateManager._disableCull();
            } catch (Throwable thrown) {
                cleanupFailure = combine(cleanupFailure, thrown);
            }
            try {
                GL20C.glBlendEquationSeparate(savedBlendEquationRgb, savedBlendEquationAlpha);
            } catch (Throwable thrown) {
                cleanupFailure = combine(cleanupFailure, thrown);
            }
            try {
                DistortionGlState.restoreState(savedGlState);
            } catch (Throwable thrown) {
                cleanupFailure = combine(cleanupFailure, thrown);
            }
            activeShader = null;
            inPass = false;
            if (cleanupFailure != null) {
                if (failure != null) failure.addSuppressed(cleanupFailure);
                else rethrow(cleanupFailure);
            }
        }
    }

    private void ensureGlObjects(ShaderInstance shader) {
        if (vertexArray == 0) vertexArray = GL30C.glGenVertexArrays();
        if (vertexBuffer == 0) vertexBuffer = GL15C.glGenBuffers();
        if (vertexArray == 0 || vertexBuffer == 0) {
            throw new IllegalStateException("Could not allocate volume slice GL buffers");
        }
        if (configuredShaderId == shader.getId()) return;

        int positionLocation = GL20C.glGetAttribLocation(shader.getId(), "Position");
        int colorLocation = GL20C.glGetAttribLocation(shader.getId(), "Color");
        if (positionLocation < 0 || colorLocation < 0) {
            throw new IllegalStateException("Vanilla position_color attributes are unavailable");
        }

        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
        int stride = FLOATS_PER_VERTEX * Float.BYTES;
        GL20C.glEnableVertexAttribArray(positionLocation);
        GL20C.glVertexAttribPointer(positionLocation, 3, GL11C.GL_FLOAT, false, stride, 0L);
        GL20C.glEnableVertexAttribArray(colorLocation);
        GL20C.glVertexAttribPointer(colorLocation, 4, GL11C.GL_FLOAT, false, stride, 3L * Float.BYTES);
        GL30C.glBindVertexArray(0);
        configuredShaderId = shader.getId();
    }

    private void uploadVertices(VolumeSlicePayload payload) {
        if (payload.vertexCount() > MAX_VERTICES_PER_PASS) {
            throw new IllegalArgumentException("Prepared volume batch exceeds the GL staging cap");
        }
        vertexData.clear();
        for (int pass = 0; pass < 2; pass++) {
            for (int vertex = 0; vertex < payload.vertexCount(); vertex++) {
                vertexData.put((float) payload.vertexX(vertex));
                vertexData.put((float) payload.vertexY(vertex));
                vertexData.put((float) payload.vertexZ(vertex));
                if (pass == 1) {
                    vertexData.put(packLdr(payload.emissionR(vertex)));
                    vertexData.put(packLdr(payload.emissionG(vertex)));
                    vertexData.put(packLdr(payload.emissionB(vertex)));
                    vertexData.put(1.0f);
                } else {
                    vertexData.put(0.0f).put(0.0f).put(0.0f);
                    vertexData.put((float) (1.0 - payload.transmittance(vertex)));
                }
            }
        }
        vertexData.flip();
        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, vertexData, GL15C.GL_DYNAMIC_DRAW);
        lastBufferUploads++;
    }

    private static float packLdr(double value) {
        return (float) Math.max(0.0, Math.min(1.0, value));
    }

    private static void saveUniform(Uniform uniform, float[] destination, String name) {
        FloatBuffer values = uniform.getFloatBuffer();
        if (values == null || values.capacity() < destination.length) {
            throw new IllegalStateException("Vanilla position_color uniform has an invalid " + name + " buffer");
        }
        for (int i = 0; i < destination.length; i++) destination[i] = values.get(i);
    }

    private static Throwable combine(Throwable current, Throwable next) {
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }

    private static void rethrow(Throwable thrown) {
        if (thrown instanceof RuntimeException runtime) throw runtime;
        if (thrown instanceof Error error) throw error;
        throw new IllegalStateException(thrown);
    }

    private void resetCounts() {
        lastIssuedVertices = 0;
        lastDrawCalls = 0;
        lastBufferUploads = 0;
        lastLayers = 0;
        lastDiagnostic = "";
    }

    /** Clears frame diagnostics while retaining bounded GL resources for reuse. */
    public void reset() {
        if (inPass) throw new IllegalStateException("Cannot reset a volume pass while it is drawing");
        resetCounts();
    }

    /** Deletes owned GL handles. Safe to call more than once. */
    @Override
    public void close() {
        if (closed) return;
        if (inPass) throw new IllegalStateException("Cannot close a volume pass while it is drawing");
        if (vertexArray != 0 || vertexBuffer != 0) RenderSystem.assertOnRenderThread();
        if (vertexArray != 0) GL30C.glDeleteVertexArrays(vertexArray);
        if (vertexBuffer != 0) GL15C.glDeleteBuffers(vertexBuffer);
        vertexArray = 0;
        vertexBuffer = 0;
        configuredShaderId = -1;
        vertexData = null;
        resetCounts();
        closed = true;
    }

    public int lastIssuedVertices() { return lastIssuedVertices; }
    public int lastDrawCalls() { return lastDrawCalls; }
    public int lastBufferUploads() { return lastBufferUploads; }
    public int lastLayers() { return lastLayers; }
    public String lastDiagnostic() { return lastDiagnostic; }

    int vertexArrayForTest() { return vertexArray; }
    int vertexBufferForTest() { return vertexBuffer; }
}
