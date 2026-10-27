package dev.vdfrunrender.render;

import dev.archetype.vfx.core.DistortionKinematics;
import dev.archetype.vfx.core.DistortionRingProcedural;
import dev.archetype.vfx.core.DistortionSolverSpec;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ProceduralDistortionMesh;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfInstance;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/**
 * G6-G Phase 2: Distortion Render Pipeline (Mesh generation, 7-plane clipping,
 * differential projection, exact reservation, and bounds calculation).
 *
 * Fully non-allocating in steady-state tick and render loops: scratch buffers
 * are pre-allocated instance fields owned by this pipeline.
 */
public final class DistortionRenderPipeline {

    public static final int MAX_SUBMITTED_VERTICES = 8192;
    public static final float CLIP_EPSILON = 1e-5f;
    public static final float DELTA_MAX = 0.25f;
    public static final float EDGE_MARGIN = 0.05f;

    public static final class ClipVertex {
        public float xc, yc, zc, wc;
        public float dx, dy, dz; // View-space optical displacement vector
        public float r, g, b, a;

        public void set(float xc, float yc, float zc, float wc,
                        float dx, float dy, float dz,
                        float r, float g, float b, float a) {
            this.xc = xc; this.yc = yc; this.zc = zc; this.wc = wc;
            this.dx = dx; this.dy = dy; this.dz = dz;
            this.r = r; this.g = g; this.b = b; this.a = a;
        }

        public void copyFrom(ClipVertex other) {
            set(other.xc, other.yc, other.zc, other.wc,
                other.dx, other.dy, other.dz,
                other.r, other.g, other.b, other.a);
        }
    }

    public static final class NdcVertex {
        public float xNdc, yNdc, zNdc;
        public float zWin;
        public float uBase, vBase;
        public float uDisplaced, vDisplaced;
        public float deltaU, deltaV;
        public float r, g, b, a;
        public float wShader; // Strictly 1.0f

        public void copyFrom(NdcVertex o) {
            this.xNdc = o.xNdc; this.yNdc = o.yNdc; this.zNdc = o.zNdc;
            this.zWin = o.zWin;
            this.uBase = o.uBase; this.vBase = o.vBase;
            this.uDisplaced = o.uDisplaced; this.vDisplaced = o.vDisplaced;
            this.deltaU = o.deltaU; this.deltaV = o.deltaV;
            this.r = o.r; this.g = o.g; this.b = o.b; this.a = o.a;
            this.wShader = o.wShader;
        }
    }

    // Pre-allocated scratch buffers (zero heap allocation in render/prepare loops)
    private final ClipVertex[] polyIn = new ClipVertex[16];
    private final ClipVertex[] polyOut = new ClipVertex[16];
    private final NdcVertex[] fallbackBuffer = new NdcVertex[MAX_SUBMITTED_VERTICES];
    private final ClipVertex[] rawTriangleVertices = new ClipVertex[3];

    // Ring vertex buffers (up to 64 facets: 65 outer + 65 inner = 130 vertices)
    private static final int DEFAULT_RING_FACETS = 32;
    private static final int MAX_RING_FACETS = 64;
    private final double[] ringOuterWorld = new double[(MAX_RING_FACETS + 1) * 3];
    private final double[] ringInnerWorld = new double[(MAX_RING_FACETS + 1) * 3];
    private final double[] ringOuterOpt = new double[(MAX_RING_FACETS + 1) * 3];
    private final double[] ringInnerOpt = new double[(MAX_RING_FACETS + 1) * 3];

    // Scratch math arrays
    private final double[] basis = new double[9];
    private final double[] kinVelocity = new double[3];
    private final double[] kinScratch = new double[3];
    private final double[] scaledPos = new double[3];
    private final double[] scaledOpt = new double[3];
    private final org.joml.Vector4f tempPos4 = new org.joml.Vector4f();
    private final org.joml.Vector4f tempDir4 = new org.joml.Vector4f();

    // Per-instance wave state array (zero heap allocation in steady state, no String keys)
    private final Map<VdfInstance, WavePrepareState[]> prepareStates = new WeakHashMap<>();
    private int totalFrameVertices = 0;
    private long currentFrame = 1L;

    public static final class WavePrepareState {
        public int submittedCount;
        public int vertexOffset;
        public float zMask;
        public float zSort;
        public double minWorldX, minWorldY, minWorldZ;
        public double maxWorldX, maxWorldY, maxWorldZ;
        public boolean valid;
        public long preparedFrame = 0L;

        // Freshness tracking for bounds caching
        public double prepX = Double.NaN, prepY = Double.NaN, prepZ = Double.NaN;
        public double prepAge = Double.NaN;
        public double prepScaleX = Double.NaN, prepScaleY = Double.NaN, prepScaleZ = Double.NaN;
        public final double[] prepBasis = new double[9];

        // LOD Spec cache — avoids per-frame object allocation during stable rendering
        private DistortionSolverSpec.Mach cachedAuthoredMach;
        private int cachedMachTier = -1;
        private DistortionSolverSpec.Mach cachedEffectiveMach;

        // Dedicated vertex buffer per wave — guarantees no overwriting by subsequent waves
        public final NdcVertex[] vertices = new NdcVertex[MAX_SUBMITTED_VERTICES];

        // Instance-owned procedural solver mesh (reused per wave, recreated only if spec changes)
        private ProceduralDistortionMesh solverMesh;
        private DistortionSolverSpec solverSpec;

        public WavePrepareState() {
            for (int i = 0; i < vertices.length; i++) {
                vertices[i] = new NdcVertex();
            }
            Arrays.fill(prepBasis, Double.NaN);
        }

        public void reset() {
            submittedCount = 0;
            vertexOffset = 0;
            zMask = 0.0f;
            zSort = 0.0f;
            minWorldX = minWorldY = minWorldZ = Double.POSITIVE_INFINITY;
            maxWorldX = maxWorldY = maxWorldZ = Double.NEGATIVE_INFINITY;
            valid = false;
            preparedFrame = 0L;
            prepX = prepY = prepZ = Double.NaN;
            prepAge = Double.NaN;
            prepScaleX = prepScaleY = prepScaleZ = Double.NaN;
            Arrays.fill(prepBasis, Double.NaN);
        }

        public DistortionSolverSpec.Mach getEffectiveMachSpec(DistortionSolverSpec.Mach authored, int tier) {
            if (tier <= 0) return authored;
            if (authored == cachedAuthoredMach && tier == cachedMachTier && cachedEffectiveMach != null) {
                return cachedEffectiveMach;
            }
            int facets = Math.clamp(RenderQuality.facets(authored.facets(), tier), 8, 64);
            int rings = Math.clamp(RenderQuality.facets(authored.rings(), tier), 2, 32);
            DistortionSolverSpec.Mach eff = (facets == authored.facets() && rings == authored.rings())
                    ? authored
                    : new DistortionSolverSpec.Mach(authored.soundSpeed(), authored.length(), authored.thickness(), facets, rings);
            cachedAuthoredMach = authored;
            cachedMachTier = tier;
            cachedEffectiveMach = eff;
            return eff;
        }

        public ProceduralDistortionMesh getOrCreateSolverMesh(DistortionSolverSpec spec) {
            if (solverMesh == null || !Objects.equals(solverSpec, spec)) {
                solverMesh = new ProceduralDistortionMesh(spec);
                solverSpec = spec;
            }
            return solverMesh;
        }

        public void includeBounds(double x, double y, double z) {
            minWorldX = Math.min(minWorldX, x);
            minWorldY = Math.min(minWorldY, y);
            minWorldZ = Math.min(minWorldZ, z);
            maxWorldX = Math.max(maxWorldX, x);
            maxWorldY = Math.max(maxWorldY, y);
            maxWorldZ = Math.max(maxWorldZ, z);
        }
    }

    // Active Wave sorting structure (pre-allocated to avoid steady-state heap allocations)
    public static final class ActiveWave {
        public VdfInstance effect;
        public int row;
        public String componentId = "";
        public long sequence;
        public float zSort;
        public float zMask;

        public void set(VdfInstance effect, int row, String componentId, long sequence, float zSort, float zMask) {
            this.effect = effect;
            this.row = row;
            this.componentId = componentId != null ? componentId : "";
            this.sequence = sequence;
            this.zSort = zSort;
            this.zMask = zMask;
        }

        public void clear() {
            effect = null;
            componentId = "";
            row = 0;
            sequence = 0L;
            zSort = 0.0f;
            zMask = 0.0f;
        }
    }

    private ActiveWave[] activeWaves = new ActiveWave[64];
    private int activeWaveCount = 0;

    // Managed snapshot target (lazily created, resized on viewport change, destroyed on cleanup)
    private RenderTarget snapshotTarget = null;

    // Pre-allocated direct NIO buffers for zero-allocation GL uploading
    private final ByteBuffer waveDirectBuffer = ByteBuffer.allocateDirect(MAX_SUBMITTED_VERTICES * 24).order(ByteOrder.nativeOrder());
    private final FloatBuffer maskDirectBuffer = ByteBuffer.allocateDirect(6 * 3 * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final DirectNdcVertexConsumer directConsumer = new DirectNdcVertexConsumer();

    // Persistent GL buffer handles
    private int maskVao = 0;
    private int maskVbo = 0;
    private int waveVao = 0;
    private int waveVbo = 0;
    private int lastPositionShaderId = -1;
    private int lastTexColorShaderId = -1;

    // Pre-allocated scratch for zero-allocation GL state restoration and shader execution
    private final DistortionGlState.SavedRenderState savedGlState = new DistortionGlState.SavedRenderState();
    public DistortionGlState.SavedRenderState getSavedGlStateForTest() { return savedGlState; }
    private final Matrix4f identityMatrix = new Matrix4f().identity();
    private ShaderInstance activePositionShader;
    private ShaderInstance activeTexColorShader;
    private final java.util.function.Supplier<ShaderInstance> positionShaderSupplier = () -> activePositionShader;
    private final java.util.function.Supplier<ShaderInstance> texColorShaderSupplier = () -> activeTexColorShader;
    private int lastSnapshotTextureId = -1;
    private Integer boxedSnapshotTextureId = null;

    // Counts commands actually issued by the latest GL pass; diagnostic reads allocate nothing.
    // These are submission counts, not GPU timing or rasterized-fragment measurements.
    private int lastPassSubmittedVertices, lastPassWaves, lastPassCaptures;
    public int lastPassSubmittedVertices() { return lastPassSubmittedVertices; }
    public int lastPassWaves() { return lastPassWaves; }
    public int lastPassCaptures() { return lastPassCaptures; }
    private void resetPassCounts() { lastPassSubmittedVertices = lastPassWaves = lastPassCaptures = 0; }

    private void bindSnapshotSampler(ShaderInstance texColorShader) {
        int texId = snapshotTarget != null ? snapshotTarget.getColorTextureId() : 0;
        if (texId != lastSnapshotTextureId || boxedSnapshotTextureId == null) {
            lastSnapshotTextureId = texId;
            boxedSnapshotTextureId = texId;
        }
        texColorShader.setSampler("Sampler0", boxedSnapshotTextureId);
    }

    public DistortionRenderPipeline() {
        for (int i = 0; i < polyIn.length; i++) {
            polyIn[i] = new ClipVertex();
            polyOut[i] = new ClipVertex();
        }
        for (int i = 0; i < fallbackBuffer.length; i++) {
            fallbackBuffer[i] = new NdcVertex();
        }
        for (int i = 0; i < 3; i++) {
            rawTriangleVertices[i] = new ClipVertex();
        }
        for (int i = 0; i < activeWaves.length; i++) {
            activeWaves[i] = new ActiveWave();
        }
    }

    public void beginFrame() {
        resetPassCounts();
        currentFrame++;
        totalFrameVertices = 0;
    }

    public long currentFrame() {
        return currentFrame;
    }

    public int totalFrameVertices() {
        return totalFrameVertices;
    }

    public void clear() {
        currentFrame++;
        totalFrameVertices = 0;
        prepareStates.clear();
        destroyBuffers();
    }

    public void destroyBuffers() {
        if (snapshotTarget != null) {
            snapshotTarget.destroyBuffers();
            snapshotTarget = null;
        }
        if (maskVbo != 0) { GL15C.glDeleteBuffers(maskVbo); maskVbo = 0; }
        if (maskVao != 0) { GL30C.glDeleteVertexArrays(maskVao); maskVao = 0; }
        if (waveVbo != 0) { GL15C.glDeleteBuffers(waveVbo); waveVbo = 0; }
        if (waveVao != 0) { GL30C.glDeleteVertexArrays(waveVao); waveVao = 0; }
        lastPositionShaderId = -1;
        lastTexColorShaderId = -1;
    }

    public RenderTarget snapshotTarget() {
        return snapshotTarget;
    }

    public ActiveWave[] activeWaves() {
        return activeWaves;
    }

    public int activeWaveCount() {
        return activeWaveCount;
    }

    public void cleanup(VdfInstance effect) {
        if (effect != null) {
            prepareStates.remove(effect);
        }
    }

    public NdcVertex[] submittedVerticesBuffer() {
        return fallbackBuffer;
    }

    public WavePrepareState getExistingState(VdfInstance effect, int row) {
        if (effect == null || row < 0) return null;
        WavePrepareState[] states = prepareStates.get(effect);
        if (states == null || row >= states.length) return null;
        return states[row];
    }

    public WavePrepareState prepareState(VdfInstance effect, int row) {
        if (effect == null || row < 0) return null;
        WavePrepareState[] states = prepareStates.get(effect);
        if (states == null || row >= states.length) {
            int newCap = Math.max(row + 1, states == null ? 8 : states.length * 2);
            WavePrepareState[] newStates = new WavePrepareState[newCap];
            if (states != null) {
                System.arraycopy(states, 0, newStates, 0, states.length);
            }
            prepareStates.put(effect, newStates);
            states = newStates;
        }
        if (states[row] == null) {
            states[row] = new WavePrepareState();
        }
        return states[row];
    }

    public boolean isPreparedInCurrentFrame(WavePrepareState state) {
        return state != null && state.valid && state.preparedFrame == currentFrame && state.submittedCount > 0;
    }

    public int preparedSubmittedVertices(VdfInstance effect, int row) {
        WavePrepareState state = getExistingState(effect, row);
        return isPreparedInCurrentFrame(state) ? state.submittedCount : 0;
    }

    public NdcVertex[] submittedVertices(VdfInstance effect, int row) {
        WavePrepareState state = getExistingState(effect, row);
        return isPreparedInCurrentFrame(state) ? state.vertices : null;
    }

    /**
     * Applies basis-relative signed scale:
     * A = B * diag(sx, sy, sz) * B^T
     * out = A * v = sx * (v . r) * r + sy * (v . u) * u + sz * (v . f) * f
     */
    public static void applySignedScale(double[] basis, double sx, double sy, double sz,
                                        double vx, double vy, double vz, double[] out) {
        double dotR = basis[0] * vx + basis[1] * vy + basis[2] * vz;
        double dotU = basis[3] * vx + basis[4] * vy + basis[5] * vz;
        double dotF = basis[6] * vx + basis[7] * vy + basis[8] * vz;

        out[0] = sx * dotR * basis[0] + sy * dotU * basis[3] + sz * dotF * basis[6];
        out[1] = sx * dotR * basis[1] + sy * dotU * basis[4] + sz * dotF * basis[7];
        out[2] = sx * dotR * basis[2] + sy * dotU * basis[5] + sz * dotF * basis[8];
    }

    /**
     * Evaluates signed distance of vertex to a clipping plane:
     * Plane 0: Wc - epsilon >= 0
     * Plane 1: Xc + Wc >= 0 (Left)
     * Plane 2: Wc - Xc >= 0 (Right)
     * Plane 3: Yc + Wc >= 0 (Bottom)
     * Plane 4: Wc - Yc >= 0 (Top)
     * Plane 5: Zc + Wc >= 0 (Near plane)
     * Plane 6: Wc - Zc >= 0 (Far plane)
     */
    private static float evalPlane(int plane, ClipVertex v, float epsilon) {
        return switch (plane) {
            case 0 -> v.wc - epsilon;
            case 1 -> v.xc + v.wc;
            case 2 -> v.wc - v.xc;
            case 3 -> v.yc + v.wc;
            case 4 -> v.wc - v.yc;
            case 5 -> v.zc + v.wc;
            case 6 -> v.wc - v.zc;
            default -> 0.0f;
        };
    }

    private static void interpolateVertex(ClipVertex a, ClipVertex b, float t, ClipVertex out) {
        float invT = 1.0f - t;
        out.xc = invT * a.xc + t * b.xc;
        out.yc = invT * a.yc + t * b.yc;
        out.zc = invT * a.zc + t * b.zc;
        out.wc = invT * a.wc + t * b.wc;
        out.dx = invT * a.dx + t * b.dx;
        out.dy = invT * a.dy + t * b.dy;
        out.dz = invT * a.dz + t * b.dz;
        out.r  = invT * a.r  + t * b.r;
        out.g  = invT * a.g  + t * b.g;
        out.b  = invT * a.b  + t * b.b;
        out.a  = invT * a.a  + t * b.a;
    }

    public void prepare(VdfInstance effect, int row, CoreFrameInterpolator.ComponentSample sample,
                        Matrix4f view, Matrix4f projection, Vec3 cameraPosition) {
        prepare(effect, row, sample, view, projection, cameraPosition, 1.0f, 0);
    }

    /**
     * Prepares procedural geometry for a single distortion wave component.
     * Computes exact N_submitted, z_mask, and tight AABB of P'_world.
     * Enforces basis-relative signed scale, TransformAssembler orientation,
     * Core resolved path/kinematics, 7-plane homogeneous clipping, and LOD tier.
     */
    public void prepare(VdfInstance effect, int row, CoreFrameInterpolator.ComponentSample sample,
                        Matrix4f view, Matrix4f projection, Vec3 cameraPosition, float fraction, int tier) {
        WavePrepareState state = prepareState(effect, row);
        if (state == null) return;

        state.reset();

        if (effect == null || sample == null || view == null || projection == null || cameraPosition == null) {
            return;
        }

        if (sample.status != Model.ComponentStatus.ACTIVE) return;
        // Zero-scale compatibility policy
        if (sample.scaleX == 0.0 || sample.scaleY == 0.0 || sample.scaleZ == 0.0) return;
        if (sample.opacity <= 0.0) return;

        var d = effect.definition();
        String compId = sample.id != null ? sample.id : (effect.current != null && effect.current.ids != null && row < effect.current.count ? effect.current.ids[row] : null);
        var component = compId != null ? d.components().get(compId) : null;
        if (component == null) return;
        var geomSpec = d.geometries().get(component.geometry()).spec();
        if (!(geomSpec instanceof Model.DistortionWaveGeometry wave)) return;

        // Assembled basis with component Euler rotation and attachment basis
        TransformAssembler.into(sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, basis);
        effect.transformAttachmentBasis(basis, fraction);

        float m00 = projection.m00();
        float m11 = projection.m11();

        int currentSubmitted = 0;
        float currentZMask = 0.0f;
        boolean overflowed = false;

        if (wave.solver() == null) {
            // Variant A: Expanding Annular Ring
            if (DistortionRingProcedural.isDegenerateSpan(wave.minRadius(), wave.maxRadius())) return;

            double tau = DistortionRingProcedural.phase(sample.age, wave.period());
            double rOuter = DistortionRingProcedural.outerRadius(wave.minRadius(), wave.maxRadius(), tau);
            double rInner = DistortionRingProcedural.innerRadius(wave.minRadius(), wave.maxRadius(), tau);
            if (rOuter - rInner <= 1e-6) return;

            double alpha = DistortionRingProcedural.opticalStrength(wave.maxAlpha(), sample.opacity, tau);
            if (alpha <= 1e-6) return;

            int facets = Math.clamp(RenderQuality.facets(DEFAULT_RING_FACETS, tier), 8, MAX_RING_FACETS);
            // Generate ring vertices
            for (int i = 0; i <= facets; i++) {
                double angle = (2.0 * Math.PI * i) / facets;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);

                double lx, ly, lz;
                if (wave.plane() == Model.DistortionPlane.CAMERA_FACING) {
                    // Spanned by camera right and camera up in world
                    lx = cos * view.m00() + sin * view.m01();
                    ly = cos * view.m10() + sin * view.m11();
                    lz = cos * view.m20() + sin * view.m21();
                } else {
                    // HORIZONTAL_GROUND: local XZ plane in basis
                    lx = cos;
                    ly = 0.0;
                    lz = sin;
                }

                // Apply signed scale
                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                        lx * rOuter, ly * rOuter, lz * rOuter, scaledPos);
                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                        lx * alpha, ly * alpha, lz * alpha, scaledOpt);

                int p = i * 3;
                ringOuterWorld[p] = sample.x + scaledPos[0];
                ringOuterWorld[p + 1] = sample.y + scaledPos[1];
                ringOuterWorld[p + 2] = sample.z + scaledPos[2];
                ringOuterOpt[p] = scaledOpt[0];
                ringOuterOpt[p + 1] = scaledOpt[1];
                ringOuterOpt[p + 2] = scaledOpt[2];

                state.includeBounds(ringOuterWorld[p], ringOuterWorld[p + 1], ringOuterWorld[p + 2]);

                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                        lx * rInner, ly * rInner, lz * rInner, scaledPos);
                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                        lx * alpha, ly * alpha, lz * alpha, scaledOpt);

                ringInnerWorld[p] = sample.x + scaledPos[0];
                ringInnerWorld[p + 1] = sample.y + scaledPos[1];
                ringInnerWorld[p + 2] = sample.z + scaledPos[2];
                ringInnerOpt[p] = scaledOpt[0];
                ringInnerOpt[p + 1] = scaledOpt[1];
                ringInnerOpt[p + 2] = scaledOpt[2];

                state.includeBounds(ringInnerWorld[p], ringInnerWorld[p + 1], ringInnerWorld[p + 2]);
            }

            // Clip annular quads (2 triangles per facet)
            for (int i = 0; i < facets; i++) {
                int p0 = i * 3;
                int p1 = (i + 1) * 3;

                // Triangle 1: Outer(i), Inner(i), Outer(i+1)
                setupClipVertex(rawTriangleVertices[0], ringOuterWorld[p0], ringOuterWorld[p0 + 1], ringOuterWorld[p0 + 2],
                        ringOuterOpt[p0], ringOuterOpt[p0 + 1], ringOuterOpt[p0 + 2], (float) alpha, cameraPosition, view, projection);
                setupClipVertex(rawTriangleVertices[1], ringInnerWorld[p0], ringInnerWorld[p0 + 1], ringInnerWorld[p0 + 2],
                        ringInnerOpt[p0], ringInnerOpt[p0 + 1], ringInnerOpt[p0 + 2], (float) alpha, cameraPosition, view, projection);
                setupClipVertex(rawTriangleVertices[2], ringOuterWorld[p1], ringOuterWorld[p1 + 1], ringOuterWorld[p1 + 2],
                        ringOuterOpt[p1], ringOuterOpt[p1 + 1], ringOuterOpt[p1 + 2], (float) alpha, cameraPosition, view, projection);

                int written1 = clipAndTriangulate(rawTriangleVertices, state.vertices, currentSubmitted, m00, m11);
                if (written1 < 0) { overflowed = true; break; }
                currentSubmitted += written1;

                // Triangle 2: Inner(i), Inner(i+1), Outer(i+1)
                setupClipVertex(rawTriangleVertices[0], ringInnerWorld[p0], ringInnerWorld[p0 + 1], ringInnerWorld[p0 + 2],
                        ringInnerOpt[p0], ringInnerOpt[p0 + 1], ringInnerOpt[p0 + 2], (float) alpha, cameraPosition, view, projection);
                setupClipVertex(rawTriangleVertices[1], ringInnerWorld[p1], ringInnerWorld[p1 + 1], ringInnerWorld[p1 + 2],
                        ringInnerOpt[p1], ringInnerOpt[p1 + 1], ringInnerOpt[p1 + 2], (float) alpha, cameraPosition, view, projection);
                setupClipVertex(rawTriangleVertices[2], ringOuterWorld[p1], ringOuterWorld[p1 + 1], ringOuterWorld[p1 + 2],
                        ringOuterOpt[p1], ringOuterOpt[p1 + 1], ringOuterOpt[p1 + 2], (float) alpha, cameraPosition, view, projection);

                int written2 = clipAndTriangulate(rawTriangleVertices, state.vertices, currentSubmitted, m00, m11);
                if (written2 < 0) { overflowed = true; break; }
                currentSubmitted += written2;
            }

        } else if (wave.solver() instanceof DistortionSolverSpec.Rift riftSpec) {
            // Variant B: Spatial Rift Solver
            double period = wave.period();
            double time = sample.age % period;
            if (time > riftSpec.closeSeconds()) return;

            String pathId = riftSpec.path() != null ? riftSpec.path() : component.path();
            Model.Path centerline = effect.core() != null ? effect.core().resolvedPath(pathId) : null;
            if (centerline == null && pathId != null) {
                centerline = d.paths().get(pathId);
            }
            if (centerline == null) return;

            ProceduralDistortionMesh mesh = state.getOrCreateSolverMesh(riftSpec);
            mesh.update(centerline, time, sample.x, sample.y, sample.z, basis, 0, 0, 0);
            if (!mesh.solverPoseValid() || mesh.vertexCount() == 0) return;

            double[] pos = mesh.positions();
            double[] opt = mesh.opticalVectors();
            int[] indices = mesh.indices();
            int indexCount = mesh.indexCount();
            double alphaScale = wave.maxAlpha() * sample.opacity;

            for (int i = 0; i < mesh.vertexCount(); i++) {
                int p = i * 3;
                double vx = pos[p] - sample.x;
                double vy = pos[p + 1] - sample.y;
                double vz = pos[p + 2] - sample.z;
                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ, vx, vy, vz, scaledPos);
                state.includeBounds(sample.x + scaledPos[0], sample.y + scaledPos[1], sample.z + scaledPos[2]);
            }

            for (int i = 0; i < indexCount; i += 3) {
                for (int j = 0; j < 3; j++) {
                    int idx = indices[i + j];
                    int p = idx * 3;
                    double vx = pos[p] - sample.x;
                    double vy = pos[p + 1] - sample.y;
                    double vz = pos[p + 2] - sample.z;
                    applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ, vx, vy, vz, scaledPos);
                    applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                            opt[p] * alphaScale, opt[p + 1] * alphaScale, opt[p + 2] * alphaScale, scaledOpt);

                    setupClipVertex(rawTriangleVertices[j],
                            sample.x + scaledPos[0], sample.y + scaledPos[1], sample.z + scaledPos[2],
                            scaledOpt[0], scaledOpt[1], scaledOpt[2], (float) alphaScale, cameraPosition, view, projection);
                }

                int written = clipAndTriangulate(rawTriangleVertices, state.vertices, currentSubmitted, m00, m11);
                if (written < 0) { overflowed = true; break; }
                currentSubmitted += written;
            }

        } else if (wave.solver() instanceof DistortionSolverSpec.Mach machSpec) {
            // Variant C: Aerodynamic Mach Shockwave Solver with LOD Spec caching and clamping
            DistortionSolverSpec.Mach effectiveSpec = state.getEffectiveMachSpec(machSpec, tier);

            double bRadius = wave.maxRadius() > wave.minRadius() ? wave.maxRadius() : effectiveSpec.length();
            ProceduralDistortionMesh mesh = state.getOrCreateSolverMesh(effectiveSpec);
            mesh.setBoundingRadius(bRadius);

            String pathId = component.path();
            Model.Path path = effect.core() != null ? (pathId != null ? effect.core().resolvedPath(pathId) : effect.core().resolvedComponentPath(component.id())) : null;
            if (path == null && pathId != null) {
                path = d.paths().get(pathId);
            }
            double lifetime = effect.core() != null ? effect.core().componentLifetimeSeconds(component.id()) : component.emission().elementLifetimeSeconds();
            DistortionKinematics.velocityInto(
                    component, path, sample.progress, sample.age,
                    sample.forwardX, sample.forwardY, sample.forwardZ,
                    lifetime, basis, kinScratch, kinVelocity
            );

            double speed = Math.hypot(Math.hypot(kinVelocity[0], kinVelocity[1]), kinVelocity[2]);
            if (speed < effectiveSpec.soundSpeed() || speed < 1e-6) return;

            double tauMach = DistortionRingProcedural.phase(sample.age, wave.period());
            double pulse = wave.maxAlpha() * sample.opacity * (1.0 - tauMach);
            if (pulse <= 1e-6) return;

            mesh.update(null, sample.age, sample.x, sample.y, sample.z, basis,
                    kinVelocity[0], kinVelocity[1], kinVelocity[2]);
            if (!mesh.solverPoseValid() || mesh.vertexCount() == 0) return;

            double[] pos = mesh.positions();
            double[] opt = mesh.opticalVectors();
            int[] indices = mesh.indices();
            int indexCount = mesh.indexCount();

            for (int i = 0; i < mesh.vertexCount(); i++) {
                int p = i * 3;
                double vx = pos[p] - sample.x;
                double vy = pos[p + 1] - sample.y;
                double vz = pos[p + 2] - sample.z;
                applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ, vx, vy, vz, scaledPos);
                state.includeBounds(sample.x + scaledPos[0], sample.y + scaledPos[1], sample.z + scaledPos[2]);
            }

            for (int i = 0; i < indexCount; i += 3) {
                for (int j = 0; j < 3; j++) {
                    int idx = indices[i + j];
                    int p = idx * 3;
                    double vx = pos[p] - sample.x;
                    double vy = pos[p + 1] - sample.y;
                    double vz = pos[p + 2] - sample.z;
                    applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ, vx, vy, vz, scaledPos);
                    applySignedScale(basis, sample.scaleX, sample.scaleY, sample.scaleZ,
                            opt[p] * pulse, opt[p + 1] * pulse, opt[p + 2] * pulse, scaledOpt);

                    setupClipVertex(rawTriangleVertices[j],
                            sample.x + scaledPos[0], sample.y + scaledPos[1], sample.z + scaledPos[2],
                            scaledOpt[0], scaledOpt[1], scaledOpt[2], (float) pulse, cameraPosition, view, projection);
                }

                int written = clipAndTriangulate(rawTriangleVertices, state.vertices, currentSubmitted, m00, m11);
                if (written < 0) { overflowed = true; break; }
                currentSubmitted += written;
            }
        }

        if (overflowed) {
            state.reset();
            return;
        }

        double zSum = 0;
        for (int i = 0; i < currentSubmitted; i++) {
            currentZMask = Math.max(currentZMask, state.vertices[i].zWin);
            zSum += state.vertices[i].zWin;
        }

        state.submittedCount = currentSubmitted;
        state.zMask = currentZMask;
        state.zSort = (float) (zSum / Math.max(1, currentSubmitted));
        state.valid = currentSubmitted > 0;
        state.preparedFrame = currentFrame;
        state.prepX = sample.x;
        state.prepY = sample.y;
        state.prepZ = sample.z;
        state.prepAge = sample.age;
        state.prepScaleX = sample.scaleX;
        state.prepScaleY = sample.scaleY;
        state.prepScaleZ = sample.scaleZ;
        System.arraycopy(basis, 0, state.prepBasis, 0, 9);
        totalFrameVertices += currentSubmitted;
    }

    private void setupClipVertex(ClipVertex v, double wx, double wy, double wz,
                                 double dxWorld, double dyWorld, double dzWorld, float alpha,
                                 Vec3 cam, Matrix4f view, Matrix4f proj) {
        // Camera-relative double precision translation
        float cx = (float) (wx - cam.x);
        float cy = (float) (wy - cam.y);
        float cz = (float) (wz - cam.z);

        tempPos4.set(cx, cy, cz, 1.0f);
        view.transform(tempPos4); // View space: tempPos4 is (Xv, Yv, Zv, 1.0)

        tempDir4.set((float) dxWorld, (float) dyWorld, (float) dzWorld, 0.0f);
        view.transform(tempDir4); // View space optical dir: (dxV, dyV, dzV, 0.0)

        float dxV = tempDir4.x;
        float dyV = tempDir4.y;
        float dzV = tempDir4.z;

        proj.transform(tempPos4); // Clip space: (Xc, Yc, Zc, Wc)

        v.set(tempPos4.x, tempPos4.y, tempPos4.z, tempPos4.w, dxV, dyV, dzV, 1.0f, 1.0f, 1.0f, alpha);
    }

    /**
     * Clips a triangle against 7 bounding planes and fan-triangulates the resulting polygon.
     * Enforces the pre-write 3(n-2) overflow guard against MAX_SUBMITTED_VERTICES.
     * Returns number of vertices written, or -1 on overflow.
     */
    private int clipAndTriangulate(ClipVertex[] tri, NdcVertex[] targetBuffer, int currentSubmitted, float m00, float m11) {
        int inCount = 3;
        for (int i = 0; i < 3; i++) {
            polyIn[i].copyFrom(tri[i]);
        }

        ClipVertex[] curIn = polyIn;
        ClipVertex[] curOut = polyOut;

        // Clip against 7 planes
        for (int plane = 0; plane < 7; plane++) {
            if (inCount < 3) return 0;
            int outCount = 0;

            for (int i = 0; i < inCount; i++) {
                ClipVertex cur = curIn[i];
                ClipVertex next = curIn[(i + 1) % inCount];
                float dCur = evalPlane(plane, cur, CLIP_EPSILON);
                float dNext = evalPlane(plane, next, CLIP_EPSILON);

                if (dCur >= 0.0f) {
                    curOut[outCount++].copyFrom(cur);
                    if (dNext < 0.0f) {
                        float t = dCur / (dCur - dNext);
                        interpolateVertex(cur, next, t, curOut[outCount++]);
                    }
                } else if (dNext >= 0.0f) {
                    float t = dCur / (dCur - dNext);
                    interpolateVertex(cur, next, t, curOut[outCount++]);
                }
            }

            // Swap
            ClipVertex[] swap = curIn;
            curIn = curOut;
            curOut = swap;
            inCount = outCount;
        }

        if (inCount < 3) return 0;

        int numTriangles = inCount - 2;
        int newVertices = numTriangles * 3;

        // Pre-write overflow guard
        if (currentSubmitted + newVertices > MAX_SUBMITTED_VERTICES) {
            return -1; // Overflow!
        }

        // Fan triangulation
        int written = 0;
        ClipVertex v0 = curIn[0];
        for (int k = 1; k <= numTriangles; k++) {
            ClipVertex v1 = curIn[k];
            ClipVertex v2 = curIn[k + 1];

            writeNdcVertex(targetBuffer[currentSubmitted + written++], v0, m00, m11);
            writeNdcVertex(targetBuffer[currentSubmitted + written++], v1, m00, m11);
            writeNdcVertex(targetBuffer[currentSubmitted + written++], v2, m00, m11);
        }

        return written;
    }

    /**
     * Converts clipped vertex to NDC with analytical projection differential,
     * angular clamping, viewport edge fade, and W_shader = 1.0f.
     */
    private void writeNdcVertex(NdcVertex out, ClipVertex v, float m00, float m11) {
        float invW = 1.0f / v.wc;
        out.xNdc = v.xc * invW;
        out.yNdc = v.yc * invW;
        out.zNdc = v.zc * invW;
        out.zWin = 0.5f * out.zNdc + 0.5f;
        out.uBase = 0.5f + 0.5f * out.xNdc;
        out.vBase = 0.5f + 0.5f * out.yNdc;
        out.wShader = 1.0f; // Strictly 1.0f for position_tex_color

        // Analytical view-projection differential
        float deltaU = 0.5f * (m00 * v.dx + out.xNdc * v.dz) * invW;
        float deltaV = 0.5f * (m11 * v.dy + out.yNdc * v.dz) * invW;
        out.deltaU = deltaU;
        out.deltaV = deltaV;

        float clampedDeltaU = Math.clamp(deltaU, -DELTA_MAX, DELTA_MAX);
        float clampedDeltaV = Math.clamp(deltaV, -DELTA_MAX, DELTA_MAX);

        out.uDisplaced = Math.clamp(out.uBase + clampedDeltaU, 0.0f, 1.0f);
        out.vDisplaced = Math.clamp(out.vBase + clampedDeltaV, 0.0f, 1.0f);

        // Viewport edge fade
        float dEdge = Math.min(Math.min(out.uBase, 1.0f - out.uBase), Math.min(out.vBase, 1.0f - out.vBase));
        float fade = EDGE_MARGIN > 0.0f ? Math.clamp(dEdge / EDGE_MARGIN, 0.0f, 1.0f) : 1.0f;

        out.r = v.r;
        out.g = v.g;
        out.b = v.b;
        out.a = v.a * fade;
    }

    /**
     * Enclosure bounds integration for RenderBounds.
     * Computes tight AABB of P'_world transformed vertices.
     */
    public void boundsInto(RenderBounds bounds, Model.DistortionWaveGeometry wave,
                           CoreFrameInterpolator.ComponentSample s, double[] basis,
                           VdfInstance effect, int row) {
        if (wave.solver() == null) {
            double maxScale = Math.max(Math.abs(s.scaleX), Math.max(Math.abs(s.scaleY), Math.abs(s.scaleZ)));
            double rBound = wave.maxRadius() * maxScale;
            bounds.include(s.x, s.y, s.z, rBound, rBound, rBound);
        } else {
            WavePrepareState state = getExistingState(effect, row);
            boolean fresh = isPreparedInCurrentFrame(state)
                    && !Double.isNaN(state.prepX)
                    && Math.abs(state.prepX - s.x) < 1e-6
                    && Math.abs(state.prepY - s.y) < 1e-6
                    && Math.abs(state.prepZ - s.z) < 1e-6
                    && Math.abs(state.prepAge - s.age) < 1e-6
                    && Math.abs(state.prepScaleX - s.scaleX) < 1e-6
                    && Math.abs(state.prepScaleY - s.scaleY) < 1e-6
                    && Math.abs(state.prepScaleZ - s.scaleZ) < 1e-6
                    && basisEquals(state.prepBasis, basis);

            if (fresh) {
                double cx = (state.minWorldX + state.maxWorldX) * 0.5;
                double cy = (state.minWorldY + state.maxWorldY) * 0.5;
                double cz = (state.minWorldZ + state.maxWorldZ) * 0.5;
                double rx = (state.maxWorldX - state.minWorldX) * 0.5;
                double ry = (state.maxWorldY - state.minWorldY) * 0.5;
                double rz = (state.maxWorldZ - state.minWorldZ) * 0.5;
                bounds.include(cx, cy, cz, rx, ry, rz);
            } else {
                evaluateSolverBoundsInto(bounds, wave, s, basis, effect, row, state);
            }
        }
    }

    private void evaluateSolverBoundsInto(RenderBounds bounds, Model.DistortionWaveGeometry wave,
                                          CoreFrameInterpolator.ComponentSample s, double[] basis,
                                          VdfInstance effect, int row, WavePrepareState state) {
        if (effect == null || s == null) return;
        var d = effect.definition();
        String compId = s.id != null ? s.id : (effect.current != null && effect.current.ids != null && row < effect.current.count ? effect.current.ids[row] : null);
        var component = compId != null ? d.components().get(compId) : null;
        if (component == null) return;

        if (wave.solver() instanceof DistortionSolverSpec.Rift riftSpec) {
            double period = wave.period();
            double time = s.age % period;
            if (time > riftSpec.closeSeconds()) return;

            String pathId = riftSpec.path() != null ? riftSpec.path() : component.path();
            Model.Path centerline = effect.core() != null ? effect.core().resolvedPath(pathId) : null;
            if (centerline == null && pathId != null) {
                centerline = d.paths().get(pathId);
            }
            if (centerline == null) return;

            ProceduralDistortionMesh mesh = state != null ? state.getOrCreateSolverMesh(riftSpec) : new ProceduralDistortionMesh(riftSpec);
            mesh.update(centerline, time, s.x, s.y, s.z, basis, 0, 0, 0);
            if (!mesh.solverPoseValid() || mesh.vertexCount() == 0) return;

            double[] pos = mesh.positions();
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < mesh.vertexCount(); i++) {
                int p = i * 3;
                applySignedScale(basis, s.scaleX, s.scaleY, s.scaleZ, pos[p] - s.x, pos[p + 1] - s.y, pos[p + 2] - s.z, scaledPos);
                double wx = s.x + scaledPos[0];
                double wy = s.y + scaledPos[1];
                double wz = s.z + scaledPos[2];
                minX = Math.min(minX, wx); maxX = Math.max(maxX, wx);
                minY = Math.min(minY, wy); maxY = Math.max(maxY, wy);
                minZ = Math.min(minZ, wz); maxZ = Math.max(maxZ, wz);
            }
            bounds.include((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5,
                    (maxX - minX) * 0.5, (maxY - minY) * 0.5, (maxZ - minZ) * 0.5);

        } else if (wave.solver() instanceof DistortionSolverSpec.Mach machSpec) {
            ProceduralDistortionMesh mesh = state != null ? state.getOrCreateSolverMesh(machSpec) : new ProceduralDistortionMesh(machSpec);
            double bRadius = wave.maxRadius() > wave.minRadius() ? wave.maxRadius() : machSpec.length();
            mesh.setBoundingRadius(bRadius);

            String pathId = component.path();
            Model.Path path = effect.core() != null ? (pathId != null ? effect.core().resolvedPath(pathId) : effect.core().resolvedComponentPath(component.id())) : null;
            if (path == null && pathId != null) {
                path = d.paths().get(pathId);
            }
            double lifetime = effect.core() != null ? effect.core().componentLifetimeSeconds(component.id()) : component.emission().elementLifetimeSeconds();
            DistortionKinematics.velocityInto(
                    component, path, s.progress, s.age,
                    s.forwardX, s.forwardY, s.forwardZ,
                    lifetime, basis, kinScratch, kinVelocity
            );

            double speed = Math.hypot(Math.hypot(kinVelocity[0], kinVelocity[1]), kinVelocity[2]);
            if (speed < machSpec.soundSpeed() || speed < 1e-6) return;

            mesh.update(null, s.age, s.x, s.y, s.z, basis,
                    kinVelocity[0], kinVelocity[1], kinVelocity[2]);
            if (!mesh.solverPoseValid() || mesh.vertexCount() == 0) return;

            double[] pos = mesh.positions();
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < mesh.vertexCount(); i++) {
                int p = i * 3;
                applySignedScale(basis, s.scaleX, s.scaleY, s.scaleZ, pos[p] - s.x, pos[p + 1] - s.y, pos[p + 2] - s.z, scaledPos);
                double wx = s.x + scaledPos[0];
                double wy = s.y + scaledPos[1];
                double wz = s.z + scaledPos[2];
                minX = Math.min(minX, wx); maxX = Math.max(maxX, wx);
                minY = Math.min(minY, wy); maxY = Math.max(maxY, wy);
                minZ = Math.min(minZ, wz); maxZ = Math.max(maxZ, wz);
            }
            bounds.include((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5,
                    (maxX - minX) * 0.5, (maxY - minY) * 0.5, (maxZ - minZ) * 0.5);
        }
    }

    public static boolean basisEquals(double[] a, double[] b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        for (int i = 0; i < 9; i++) {
            if (Double.isNaN(a[i]) || Double.isNaN(b[i])) return false;
            if (Math.abs(a[i] - b[i]) > 1e-6) return false;
        }
        return true;
    }

    /**
     * Production submission bridge.
     * Evaluates admission against RenderQuality: if rejected, emits exactly 0 vertices.
     * If admitted, streams the wave's prepared NdcVertex buffer into VertexConsumer.
     */
    public int submit(VdfInstance effect, int row, RenderQuality quality, VertexConsumer consumer) {
        if (quality != null && !quality.component(effect, row)) {
            return 0;
        }
        WavePrepareState state = getExistingState(effect, row);
        if (!isPreparedInCurrentFrame(state)) {
            return 0;
        }
        if (consumer != null) {
            for (int i = 0; i < state.submittedCount; i++) {
                NdcVertex v = state.vertices[i];
                consumer.addVertex(v.xNdc, v.yNdc, v.zNdc)
                        .setUv(v.uDisplaced, v.vDisplaced)
                        .setColor((int) (v.r * 255), (int) (v.g * 255), (int) (v.b * 255), (int) (v.a * 255));
            }
        }
        return state.submittedCount;
    }

    public final class DirectNdcVertexConsumer implements VertexConsumer {
        private int vertexCount = 0;

        public void reset() {
            vertexCount = 0;
            waveDirectBuffer.clear();
        }

        public int vertexCount() {
            return vertexCount;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            waveDirectBuffer.putFloat(x).putFloat(y).putFloat(z);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            waveDirectBuffer.putFloat(u).putFloat(v);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            waveDirectBuffer.put((byte) r).put((byte) g).put((byte) b).put((byte) a);
            vertexCount++;
            return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @FunctionalInterface
    public interface ShaderProvider {
        ShaderInstance getShader(boolean texColor);

        ShaderProvider DEFAULT = texColor -> texColor
                ? net.minecraft.client.renderer.GameRenderer.getPositionTexColorShader()
                : net.minecraft.client.renderer.GameRenderer.getPositionShader();
    }

    public static int compareWaves(ActiveWave a, ActiveWave b) {
        // Primary: zSort descending (farther waves first)
        int cmpZ = Float.compare(b.zSort, a.zSort);
        if (cmpZ != 0) return cmpZ;
        // Secondary: instanceSequence ascending
        int cmpSeq = Long.compare(a.sequence, b.sequence);
        if (cmpSeq != 0) return cmpSeq;
        // Tertiary: componentId ascending
        return a.componentId.compareTo(b.componentId);
    }

    private void sortActiveWaves() {
        for (int i = 1; i < activeWaveCount; i++) {
            ActiveWave key = activeWaves[i];
            int j = i - 1;
            while (j >= 0 && compareWaves(activeWaves[j], key) > 0) {
                activeWaves[j + 1] = activeWaves[j];
                j--;
            }
            activeWaves[j + 1] = key;
        }
    }

    private void ensureActiveWaveCapacity(int cap) {
        if (cap > activeWaves.length) {
            int newCap = Math.max(cap, activeWaves.length * 2);
            ActiveWave[] newArr = new ActiveWave[newCap];
            System.arraycopy(activeWaves, 0, newArr, 0, activeWaves.length);
            for (int i = activeWaves.length; i < newCap; i++) {
                newArr[i] = new ActiveWave();
            }
            activeWaves = newArr;
        }
    }

    private void applyShaderUniforms(ShaderInstance shader) {
        if (shader.MODEL_VIEW_MATRIX != null) shader.MODEL_VIEW_MATRIX.set(identityMatrix);
        if (shader.PROJECTION_MATRIX != null) shader.PROJECTION_MATRIX.set(identityMatrix);
        if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
    }

    private void ensureGlObjects(ShaderInstance positionShader, ShaderInstance texColorShader) {
        boolean recreateMask = maskVao == 0 || lastPositionShaderId != positionShader.getId();
        if (recreateMask) {
            if (maskVbo == 0) maskVbo = GL15C.glGenBuffers();
            if (maskVao == 0) maskVao = GL30C.glGenVertexArrays();

            GL30C.glBindVertexArray(maskVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, maskVbo);
            int posLoc = GL20C.glGetAttribLocation(positionShader.getId(), "Position");
            if (posLoc < 0) posLoc = 0;
            GL20C.glEnableVertexAttribArray(posLoc);
            GL20C.glVertexAttribPointer(posLoc, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0);
            GL30C.glBindVertexArray(0);
            lastPositionShaderId = positionShader.getId();
        }

        boolean recreateWave = waveVao == 0 || lastTexColorShaderId != texColorShader.getId();
        if (recreateWave) {
            if (waveVbo == 0) waveVbo = GL15C.glGenBuffers();
            if (waveVao == 0) waveVao = GL30C.glGenVertexArrays();

            GL30C.glBindVertexArray(waveVao);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, waveVbo);
            int posLoc = GL20C.glGetAttribLocation(texColorShader.getId(), "Position");
            if (posLoc < 0) posLoc = 0;
            int uvLoc = GL20C.glGetAttribLocation(texColorShader.getId(), "UV0");
            if (uvLoc < 0) uvLoc = 1;
            int colLoc = GL20C.glGetAttribLocation(texColorShader.getId(), "Color");
            if (colLoc < 0) colLoc = 2;
            int stride = 24;

            GL20C.glEnableVertexAttribArray(posLoc);
            GL20C.glVertexAttribPointer(posLoc, 3, GL11C.GL_FLOAT, false, stride, 0);
            GL20C.glEnableVertexAttribArray(uvLoc);
            GL20C.glVertexAttribPointer(uvLoc, 2, GL11C.GL_FLOAT, false, stride, 12);
            GL20C.glEnableVertexAttribArray(colLoc);
            GL20C.glVertexAttribPointer(colLoc, 4, GL11C.GL_UNSIGNED_BYTE, true, stride, 20);
            GL30C.glBindVertexArray(0);
            lastTexColorShaderId = texColorShader.getId();
            texColorShader.setSampler("Sampler0", 0);
        }
    }

    private void uploadMaskQuad(float zNdc) {
        maskDirectBuffer.clear();
        maskDirectBuffer.put(-1.0f).put(-1.0f).put(zNdc);
        maskDirectBuffer.put( 1.0f).put(-1.0f).put(zNdc);
        maskDirectBuffer.put( 1.0f).put( 1.0f).put(zNdc);
        maskDirectBuffer.put(-1.0f).put(-1.0f).put(zNdc);
        maskDirectBuffer.put( 1.0f).put( 1.0f).put(zNdc);
        maskDirectBuffer.put(-1.0f).put( 1.0f).put(zNdc);
        maskDirectBuffer.flip();

        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, maskVbo);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, maskDirectBuffer, GL15C.GL_DYNAMIC_DRAW);
    }

    public void renderPass(RenderTarget mainTarget, List<VdfInstance> effects, RenderQuality quality) {
        renderPass(mainTarget, effects, quality, ShaderProvider.DEFAULT);
    }

    public void renderPass(RenderTarget mainTarget, List<VdfInstance> effects, RenderQuality quality, ShaderProvider shaderProvider) {
        resetPassCounts();
        if (mainTarget == null || mainTarget.width <= 0 || mainTarget.height <= 0) return;
        if (effects == null || effects.isEmpty()) return;

        // 1. Collect admitted active waves prepared in current frame
        activeWaveCount = 0;
        for (int i = 0; i < effects.size(); i++) {
            VdfInstance effect = effects.get(i);
            if (!effect.isPresentationReady()) continue;
            var d = effect.definition();
            if (d == null || effect.current == null) continue;
            for (int row = 0; row < effect.current.count; row++) {
                WavePrepareState state = getExistingState(effect, row);
                if (isPreparedInCurrentFrame(state) && (quality == null || quality.component(effect, row))) {
                    ensureActiveWaveCapacity(activeWaveCount + 1);
                    String compId = effect.current.ids[row];
                    activeWaves[activeWaveCount++].set(effect, row, compId != null ? compId : "",
                            effect.instanceSequence(), state.zSort, state.zMask);
                }
            }
        }

        // Bypass if no admitted waves in frame
        if (activeWaveCount == 0) return;

        // 4. Save entire OpenGL & Blaze3D state contract before any mutations (zero allocation)
        DistortionGlState.saveState(savedGlState);
        RenderSystem.backupProjectionMatrix();
        org.joml.Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();

        try {
            // 2. Sort back-to-front by CompareTuple
            if (activeWaveCount > 1) {
                sortActiveWaves();
            }

            int w = mainTarget.width;
            int h = mainTarget.height;

            // 3. Managed Snapshot Target: Create or resize if dimensions changed
            if (snapshotTarget == null) {
                snapshotTarget = new TextureTarget(w, h, true, net.minecraft.client.Minecraft.ON_OSX);
                snapshotTarget.setFilterMode(GL11C.GL_NEAREST);
            } else if (snapshotTarget.width != w || snapshotTarget.height != h) {
                snapshotTarget.resize(w, h, net.minecraft.client.Minecraft.ON_OSX);
                snapshotTarget.setFilterMode(GL11C.GL_NEAREST);
            }

            ShaderInstance positionShader = shaderProvider != null ? shaderProvider.getShader(false) : null;
            ShaderInstance texColorShader = shaderProvider != null ? shaderProvider.getShader(true) : null;
            if (positionShader == null || texColorShader == null) return;

            this.activePositionShader = positionShader;
            this.activeTexColorShader = texColorShader;

            modelView.identity();
            identityMatrix.identity();

            // Single-capture: disable scissor test and enable depth writes for depth copy
            GlStateManager._disableScissorTest();
            GlStateManager._depthMask(true);

            // Copy depth from mainTarget
            snapshotTarget.copyDepthFrom(mainTarget);

            // Rebind snapshotTarget draw FBO (neutralizes copyDepthFrom's unbinding to 0)
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, snapshotTarget.frameBufferId);

            // Blit color from mainTarget
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, mainTarget.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
            lastPassCaptures = 1;

            // Ensure GL buffers/VAOs exist
            ensureGlObjects(positionShader, texColorShader);

            // Loop each wave: alpha reset -> mask quad -> immediate draw
            for (int k = 0; k < activeWaveCount; k++) {
                ActiveWave wave = activeWaves[k];

                // Step A: Reset Snapshot Alpha channel to 1.0F
                GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, snapshotTarget.frameBufferId);
                GlStateManager._viewport(0, 0, w, h);
                GlStateManager._colorMask(false, false, false, true);
                GlStateManager._clearColor(0.0f, 0.0f, 0.0f, 1.0f);
                GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT, false);

                // Step B: Depth-Gated Alpha Mask Quad at z_mask
                float zNdc = Math.clamp(2.0f * wave.zMask - 1.0f, -1.0f, 1.0f);
                uploadMaskQuad(zNdc);

                GlStateManager._disableBlend();
                GlStateManager._colorMask(false, false, false, true);
                GlStateManager._depthMask(false);
                GlStateManager._enableDepthTest();
                GlStateManager._depthFunc(GL11C.GL_GREATER);

                RenderSystem.setShader(positionShaderSupplier);
                RenderSystem.setShaderColor(0.0f, 0.0f, 0.0f, 0.0f);
                applyShaderUniforms(positionShader);
                positionShader.apply();

                GL30C.glBindVertexArray(maskVao);
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
                GL30C.glBindVertexArray(0);
                positionShader.clear();

                // Step C: Destination Draw onto mainTarget
                GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, mainTarget.frameBufferId);
                GlStateManager._viewport(0, 0, w, h);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                GlStateManager._colorMask(true, true, true, true);
                GlStateManager._enableDepthTest();
                GlStateManager._depthMask(false);
                GlStateManager._depthFunc(GL11C.GL_LEQUAL);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(
                        GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA,
                        GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA
                );

                GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, snapshotTarget.getColorTextureId());
                GlStateManager._bindTexture(snapshotTarget.getColorTextureId());
                RenderSystem.setShaderTexture(0, snapshotTarget.getColorTextureId());

                // Submit vertices using production bridge
                directConsumer.reset();
                int submitted = submit(wave.effect, wave.row, quality, directConsumer);
                if (submitted > 0) {
                    waveDirectBuffer.flip();
                    GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, waveVbo);
                    GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, waveDirectBuffer, GL15C.GL_DYNAMIC_DRAW);

                    RenderSystem.setShader(texColorShaderSupplier);
                    applyShaderUniforms(texColorShader);
                    bindSnapshotSampler(texColorShader);
                    texColorShader.apply();

                    GL30C.glBindVertexArray(waveVao);
                    GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, directConsumer.vertexCount());
                    lastPassSubmittedVertices += directConsumer.vertexCount();
                    lastPassWaves++;
                    GL30C.glBindVertexArray(0);
                    texColorShader.clear();
                }
            }
        } finally {
            modelView.popMatrix();
            RenderSystem.restoreProjectionMatrix();
            DistortionGlState.restoreState(savedGlState);
            this.activePositionShader = null;
            this.activeTexColorShader = null;
            for (int k = 0; k < activeWaveCount; k++) {
                activeWaves[k].clear();
            }
            activeWaveCount = 0;
        }
    }
}
