package dev.vdfrunrender.render.distortion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * G6-G B4.1 CPU Prototype: Independent logic helper for:
 * 1. Sutherland-Hodgman homogeneous clipping (frustum 6-plane + strict W >= epsilon).
 * 2. Perspective division to NDC with W_shader = 1.0.
 * 3. Full projection differential with angular/UV clamping and viewport edge fade.
 * 4. Conservative z_mask calculation (z_mask = max(z_win)).
 * 5. Snapshot depth-thresholded alpha mask simulation (Full-viewport vs footprint/local negative controls).
 * 6. Destination depth testing (GL_LEQUAL against scene depth at destination pixel).
 * 7. Fixture sampling with straight-alpha blending, effective alpha discard (color.a < 0.1), and no-op discard.
 */
public final class DistortionLogicPrototype {

    private DistortionLogicPrototype() {}

    /**
     * 4D homogeneous vertex before perspective division.
     */
    public static final class ClipVertex {
        public float xc, yc, zc, wc;
        public float dx, dy, dz;     // Optical vector in view space
        public float u0, v0;         // Base screen UV
        public float r, g, b, a;     // Color and opacity
        public float zv;             // View space depth (Wc = -zv)

        public ClipVertex() {}

        public ClipVertex(float xc, float yc, float zc, float wc,
                          float dx, float dy, float dz,
                          float u0, float v0,
                          float r, float g, float b, float a,
                          float zv) {
            this.xc = xc;
            this.yc = yc;
            this.zc = zc;
            this.wc = wc;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
            this.u0 = u0;
            this.v0 = v0;
            this.r = r;
            this.g = g;
            this.b = b;
            this.a = a;
            this.zv = zv;
        }

        public ClipVertex copy() {
            return new ClipVertex(xc, yc, zc, wc, dx, dy, dz, u0, v0, r, g, b, a, zv);
        }
    }

    /**
     * Normalized Device Coordinate (NDC) vertex with W_shader = 1.0.
     */
    public static final class NdcVertex {
        public float xNdc, yNdc, zNdc;
        public float zWin;                   // Window depth in [0, 1]
        public float uBase, vBase;           // Undistorted screen UV in [0, 1]
        public float uDisplaced, vDisplaced; // Displaced screen UV for texture sampling
        public float deltaU, deltaV;         // UV offset before clamping
        public float r, g, b, a;             // Color and alpha (including edge fade)
        public float wShader;                // Homogeneous W submitted to shader, strictly 1.0F
    }

    /**
     * Evaluates signed distance of vertex to a clipping plane.
     * Plane 0: Wc - epsilon >= 0
     * Plane 1: Wc + Xc >= 0 (Left)
     * Plane 2: Wc - Xc >= 0 (Right)
     * Plane 3: Wc + Yc >= 0 (Bottom)
     * Plane 4: Wc - Yc >= 0 (Top)
     * Plane 5: Wc + Zc >= 0 (Near)
     * Plane 6: Wc - Zc >= 0 (Far)
     */
    public static float evalPlane(int planeIndex, ClipVertex v, float epsilon) {
        return switch (planeIndex) {
            case 0 -> v.wc - epsilon;
            case 1 -> v.wc + v.xc;
            case 2 -> v.wc - v.xc;
            case 3 -> v.wc + v.yc;
            case 4 -> v.wc - v.yc;
            case 5 -> v.wc + v.zc;
            case 6 -> v.wc - v.zc;
            default -> throw new IllegalArgumentException("Unknown plane: " + planeIndex);
        };
    }

    /**
     * Linearly interpolates all attributes between two clip vertices.
     */
    public static ClipVertex interpolate(ClipVertex a, ClipVertex b, float t) {
        float invT = 1.0f - t;
        return new ClipVertex(
            invT * a.xc + t * b.xc,
            invT * a.yc + t * b.yc,
            invT * a.zc + t * b.zc,
            invT * a.wc + t * b.wc,
            invT * a.dx + t * b.dx,
            invT * a.dy + t * b.dy,
            invT * a.dz + t * b.dz,
            invT * a.u0 + t * b.u0,
            invT * a.v0 + t * b.v0,
            invT * a.r + t * b.r,
            invT * a.g + t * b.g,
            invT * a.b + t * b.b,
            invT * a.a + t * b.a,
            invT * a.zv + t * b.zv
        );
    }

    /**
     * Clips a polygon against a single half-space plane using Sutherland-Hodgman.
     */
    public static List<ClipVertex> clipPolygonAgainstPlane(List<ClipVertex> poly, int planeIndex, float epsilon) {
        List<ClipVertex> output = new ArrayList<>();
        if (poly.isEmpty()) return output;

        for (int i = 0; i < poly.size(); i++) {
            ClipVertex current = poly.get(i);
            ClipVertex next = poly.get((i + 1) % poly.size());
            float dCur = evalPlane(planeIndex, current, epsilon);
            float dNext = evalPlane(planeIndex, next, epsilon);

            if (dCur >= 0.0f) {
                output.add(current.copy());
                if (dNext < 0.0f) {
                    float t = dCur / (dCur - dNext);
                    output.add(interpolate(current, next, t));
                }
            } else if (dNext >= 0.0f) {
                float t = dCur / (dCur - dNext);
                output.add(interpolate(current, next, t));
            }
        }
        return output;
    }

    /**
     * Clips a polygon sequentially against all 7 bounding planes:
     * strict W >= epsilon and the 6 frustum planes.
     */
    public static List<ClipVertex> clipPolygon(List<ClipVertex> polygon, float epsilon) {
        List<ClipVertex> current = polygon;
        for (int plane = 0; plane < 7; plane++) {
            current = clipPolygonAgainstPlane(current, plane, epsilon);
            if (current.isEmpty()) break;
        }
        return current;
    }

    /**
     * Triangulates a convex polygon into a list of 3-vertex triangle arrays.
     */
    public static List<ClipVertex[]> triangulate(List<ClipVertex> poly) {
        List<ClipVertex[]> triangles = new ArrayList<>();
        if (poly.size() < 3) return triangles;
        ClipVertex v0 = poly.get(0);
        for (int i = 1; i < poly.size() - 1; i++) {
            triangles.add(new ClipVertex[]{v0.copy(), poly.get(i).copy(), poly.get(i + 1).copy()});
        }
        return triangles;
    }

    /**
     * Converts a clipped homogeneous vertex to NDC with full projection differential,
     * angular/hard clamping, viewport edge fade, and W_shader = 1.0F.
     */
    public static NdcVertex toNdc(ClipVertex v, float m00, float m11, float sOpt, float deltaMax, float edgeMargin) {
        if (v.wc <= 0.0f) {
            throw new IllegalStateException("Vertex has non-positive W after clipping: " + v.wc);
        }

        NdcVertex out = new NdcVertex();
        out.xNdc = v.xc / v.wc;
        out.yNdc = v.yc / v.wc;
        out.zNdc = v.zc / v.wc;
        out.zWin = 0.5f * out.zNdc + 0.5f;
        out.uBase = 0.5f + 0.5f * out.xNdc;
        out.vBase = 0.5f + 0.5f * out.yNdc;
        out.wShader = 1.0f; // Triệt tiêu double perspective division

        // Full projection differential:
        // View space shift: delta_pv = sOpt * D
        float dxV = sOpt * v.dx;
        float dyV = sOpt * v.dy;
        float dzV = sOpt * v.dz;

        float deltaU = 0.5f * (m00 * dxV + out.xNdc * dzV) / v.wc;
        float deltaV = 0.5f * (m11 * dyV + out.yNdc * dzV) / v.wc;
        out.deltaU = deltaU;
        out.deltaV = deltaV;

        // Angular clamp
        float clampedDeltaU = Math.clamp(deltaU, -deltaMax, deltaMax);
        float clampedDeltaV = Math.clamp(deltaV, -deltaMax, deltaMax);

        // Hard clamp to [0, 1]
        out.uDisplaced = Math.clamp(out.uBase + clampedDeltaU, 0.0f, 1.0f);
        out.vDisplaced = Math.clamp(out.vBase + clampedDeltaV, 0.0f, 1.0f);

        // Viewport edge fade
        float dEdge = Math.min(Math.min(out.uBase, 1.0f - out.uBase), Math.min(out.vBase, 1.0f - out.vBase));
        float fade = edgeMargin > 0.0f ? Math.clamp(dEdge / edgeMargin, 0.0f, 1.0f) : 1.0f;

        out.r = v.r;
        out.g = v.g;
        out.b = v.b;
        out.a = v.a * fade;

        return out;
    }

    /**
     * Computes conservative z_mask as the maximum window depth of clipped vertices:
     * z_mask = max_{v} z_win(v) in [0, 1].
     */
    public static float computeZMask(List<NdcVertex> vertices) {
        float maxZ = 0.0f;
        for (NdcVertex v : vertices) {
            if (v.zWin > maxZ) {
                maxZ = v.zWin;
            }
        }
        return maxZ;
    }

    // --- Fixture Data Structures for Testing ---

    /**
     * 2D RGBA Image Fixture for testing screen and snapshot color buffers.
     */
    public static final class ImageFixture {
        public final int width;
        public final int height;
        public final float[][][] pixels; // [y][x][0=r, 1=g, 2=b, 3=a]

        public ImageFixture(int width, int height) {
            this.width = width;
            this.height = height;
            this.pixels = new float[height][width][4];
        }

        public void fill(float r, float g, float b, float a) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    pixels[y][x][0] = r;
                    pixels[y][x][1] = g;
                    pixels[y][x][2] = b;
                    pixels[y][x][3] = a;
                }
            }
        }

        public void fillRect(int x0, int y0, int x1, int y1, float r, float g, float b, float a) {
            int startX = Math.clamp(x0, 0, width);
            int endX = Math.clamp(x1, 0, width);
            int startY = Math.clamp(y0, 0, height);
            int endY = Math.clamp(y1, 0, height);
            for (int y = startY; y < endY; y++) {
                for (int x = startX; x < endX; x++) {
                    pixels[y][x][0] = r;
                    pixels[y][x][1] = g;
                    pixels[y][x][2] = b;
                    pixels[y][x][3] = a;
                }
            }
        }

        public void fillCheckerboard(int x0, int y0, int x1, int y1, int tileSize,
                                     float rEven, float gEven, float bEven,
                                     float rOdd, float gOdd, float bOdd) {
            int startX = Math.clamp(x0, 0, width);
            int endX = Math.clamp(x1, 0, width);
            int startY = Math.clamp(y0, 0, height);
            int endY = Math.clamp(y1, 0, height);
            for (int y = startY; y < endY; y++) {
                int j = (y - y0) / tileSize;
                for (int x = startX; x < endX; x++) {
                    int i = (x - x0) / tileSize;
                    boolean even = (i + j) % 2 == 0;
                    pixels[y][x][0] = even ? rEven : rOdd;
                    pixels[y][x][1] = even ? gEven : gOdd;
                    pixels[y][x][2] = even ? bEven : bOdd;
                    pixels[y][x][3] = 1.0f;
                }
            }
        }

        public float[] getPixel(int x, int y) {
            return pixels[y][x];
        }

        public ImageFixture copy() {
            ImageFixture out = new ImageFixture(width, height);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    System.arraycopy(pixels[y][x], 0, out.pixels[y][x], 0, 4);
                }
            }
            return out;
        }
    }

    /**
     * 2D Depth Fixture for window depths in [0, 1].
     */
    public static final class DepthFixture {
        public final int width;
        public final int height;
        public final float[][] depth; // [y][x]

        public DepthFixture(int width, int height) {
            this.width = width;
            this.height = height;
            this.depth = new float[height][width];
        }

        public void fill(float z) {
            for (int y = 0; y < height; y++) {
                Arrays.fill(depth[y], z);
            }
        }

        public void fillRect(int x0, int y0, int x1, int y1, float z) {
            int startX = Math.clamp(x0, 0, width);
            int endX = Math.clamp(x1, 0, width);
            int startY = Math.clamp(y0, 0, height);
            int endY = Math.clamp(y1, 0, height);
            for (int y = startY; y < endY; y++) {
                for (int x = startX; x < endX; x++) {
                    depth[y][x] = z;
                }
            }
        }

        public DepthFixture copy() {
            DepthFixture out = new DepthFixture(width, height);
            for (int y = 0; y < height; y++) {
                System.arraycopy(depth[y], 0, out.depth[y], 0, width);
            }
            return out;
        }
    }

    /**
     * SnapshotTarget fixture simulating color, depth, and normalized alpha attachments.
     */
    public static final class SnapshotTargetFixture {
        public final ImageFixture color;
        public final DepthFixture depth;
        public final float[][] alpha; // [y][x], initialized to 1.0F

        public SnapshotTargetFixture(int width, int height) {
            this.color = new ImageFixture(width, height);
            this.depth = new DepthFixture(width, height);
            this.alpha = new float[height][width];
            resetAlpha();
        }

        public void copyFrom(ImageFixture mainColor, DepthFixture mainDepth) {
            for (int y = 0; y < color.height; y++) {
                for (int x = 0; x < color.width; x++) {
                    System.arraycopy(mainColor.pixels[y][x], 0, color.pixels[y][x], 0, 4);
                    depth.depth[y][x] = mainDepth.depth[y][x];
                }
            }
        }

        public void resetAlpha() {
            for (int y = 0; y < alpha.length; y++) {
                Arrays.fill(alpha[y], 1.0f);
            }
        }
    }

    /**
     * Mode of mask execution.
     */
    public enum MaskMode {
        /** Approved B3: Full-Screen Quad covering entire snapshot viewport */
        FULL_VIEWPORT,
        /** Negative control 1: Mask restricted to wave screen footprint */
        WAVE_FOOTPRINT_OLD,
        /** Negative control 2: Mask uses local wave depth at source instead of conservative z_mask */
        LOCAL_SOURCE_DEPTH_OLD
    }

    /**
     * Simulates the Depth-Thresholded Alpha Mask Pass.
     * Evaluates glDepthFunc(GL_GREATER): overwrites alpha = 0.0F where incoming quad depth > stored scene depth.
     */
    public static void simulateMaskPass(SnapshotTargetFixture snapshot,
                                        float zMask,
                                        int footprintMinX, int footprintMinY,
                                        int footprintMaxX, int footprintMaxY,
                                        MaskMode mode,
                                        DepthFixture localWaveDepth) {
        int w = snapshot.color.width;
        int h = snapshot.color.height;

        switch (mode) {
            case FULL_VIEWPORT -> {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        float sceneZ = snapshot.depth.depth[y][x];
                        if (zMask > sceneZ) {
                            snapshot.alpha[y][x] = 0.0f;
                        }
                    }
                }
            }
            case WAVE_FOOTPRINT_OLD -> {
                int x0 = Math.clamp(footprintMinX, 0, w);
                int y0 = Math.clamp(footprintMinY, 0, h);
                int x1 = Math.clamp(footprintMaxX, 0, w);
                int y1 = Math.clamp(footprintMaxY, 0, h);
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        float sceneZ = snapshot.depth.depth[y][x];
                        if (zMask > sceneZ) {
                            snapshot.alpha[y][x] = 0.0f;
                        }
                    }
                }
            }
            case LOCAL_SOURCE_DEPTH_OLD -> {
                int x0 = Math.clamp(footprintMinX, 0, w);
                int y0 = Math.clamp(footprintMinY, 0, h);
                int x1 = Math.clamp(footprintMaxX, 0, w);
                int y1 = Math.clamp(footprintMaxY, 0, h);
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        float sceneZ = snapshot.depth.depth[y][x];
                        float localZ = localWaveDepth != null ? localWaveDepth.depth[y][x] : zMask;
                        if (localZ > sceneZ) {
                            snapshot.alpha[y][x] = 0.0f;
                        }
                    }
                }
            }
        }
    }

    /**
     * Represents a rasterized quad or mesh region of the wave.
     */
    public record WaveRegion(int minX, int minY, int maxX, int maxY,
                             float deltaU, float deltaV,
                             float waveDepth,
                             float waveAlpha) {}

    /**
     * Simulates the Distortion Draw Pass:
     * 1. Evaluates destination depth test (GL_LEQUAL against scene depth at (x, y)). If wave depth > scene depth, fragment rejected.
     * 2. Samples snapshotTarget using NEAREST with displaced UV (u + deltaU, v + deltaV).
     * 3. Discards when effectiveAlpha (sampleAlpha * waveAlpha) < 0.1F (shader: if (color.a < 0.1) discard;).
     *    IMPORTANT: A discarded fragment leaves outputTarget completely UNCHANGED (no-op discard).
     * 4. Otherwise straight-alpha blends with background using glBlendFuncSeparate:
     *    RGB_out = RGB_src * effectiveAlpha + RGB_dst * (1 - effectiveAlpha)
     *    A_out = effectiveAlpha * 1.0 + A_dst * (1 - effectiveAlpha)
     */
    public static void simulateDrawPass(ImageFixture mainBackground,
                                        DepthFixture mainDepth,
                                        SnapshotTargetFixture snapshot,
                                        ImageFixture outputTarget,
                                        WaveRegion wave,
                                        DepthFixture localWaveDepth) {
        int w = mainBackground.width;
        int h = mainBackground.height;

        int x0 = Math.clamp(wave.minX(), 0, w);
        int y0 = Math.clamp(wave.minY(), 0, h);
        int x1 = Math.clamp(wave.maxX(), 0, w);
        int y1 = Math.clamp(wave.maxY(), 0, h);

        for (int y = y0; y < y1; y++) {
            float vBase = (y + 0.5f) / (float) h;
            float vDisplaced = Math.clamp(vBase + wave.deltaV(), 0.0f, 1.0f);
            int sy = Math.clamp((int) Math.floor(vDisplaced * h), 0, h - 1);

            for (int x = x0; x < x1; x++) {
                // 1. Destination Depth Test: GL_LEQUAL (waveDepth <= sceneDepth strictly, no epsilon)
                float waveDepth = (localWaveDepth != null) ? localWaveDepth.depth[y][x] : wave.waveDepth();
                float sceneDepth = (mainDepth != null) ? mainDepth.depth[y][x] : 1.0f;
                if (waveDepth > sceneDepth) {
                    continue; // Destination pixel is occluded by foreground object -> reject fragment
                }

                // 2. Displaced UV sampling from snapshotTarget
                float uBase = (x + 0.5f) / (float) w;
                float uDisplaced = Math.clamp(uBase + wave.deltaU(), 0.0f, 1.0f);
                int sx = Math.clamp((int) Math.floor(uDisplaced * w), 0, w - 1);

                float sampleAlpha = snapshot.alpha[sy][sx];

                // 3. Shader position_tex_color discard: vec4 color = texture(...) * vertexColor;
                // if (color.a < 0.1) discard;
                float effectiveAlpha = sampleAlpha * wave.waveAlpha();
                if (effectiveAlpha < 0.1f) {
                    // Real hardware discard: do NOT write anything to framebuffer (leaves previous wave / background untouched)
                    continue;
                }

                // 4. Straight-alpha blend equation:
                // glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
                float[] srcColor = snapshot.color.pixels[sy][sx];
                float[] dstColor = outputTarget.pixels[y][x];

                outputTarget.pixels[y][x][0] = srcColor[0] * effectiveAlpha + dstColor[0] * (1.0f - effectiveAlpha);
                outputTarget.pixels[y][x][1] = srcColor[1] * effectiveAlpha + dstColor[1] * (1.0f - effectiveAlpha);
                outputTarget.pixels[y][x][2] = srcColor[2] * effectiveAlpha + dstColor[2] * (1.0f - effectiveAlpha);
                outputTarget.pixels[y][x][3] = Math.clamp(effectiveAlpha * 1.0f + dstColor[3] * (1.0f - effectiveAlpha), 0.0f, 1.0f);
            }
        }
    }
}
