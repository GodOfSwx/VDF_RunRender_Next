package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VolumeDensity;
import org.joml.Matrix4fc;

/**
 * Reusable scalar snapshot for one visible VOLUME_FIELD component.
 * Capture before each frame and do not mutate while a batch is preparing.
 * The batch copies the values it needs and retains no row or transform-array
 * reference after prepare returns.
 */
public final class VolumeSliceInput {
    private long instanceSequence;
    private String componentId;
    private Model.VolumeFieldShape shape;
    private int facets;
    private int steps;
    private double radius, height, noiseScale, absorption, emission, hollow;
    private double baseFalloff, topFalloff, sampleOpacity, colorR, colorG, colorB;
    private double noiseOffsetX, noiseOffsetY, noiseOffsetZ;
    private double originX, originY, originZ;
    // Column-major basis, copied from TransformAssembler's caller-owned buffer.
    private double b00, b10, b20, b01, b11, b21, b02, b12, b22;
    private double scaleX, scaleY, scaleZ;
    private boolean captured, transformValid;
    private String diagnostic;
    private final double[] offsetScratch = new double[3];

    /** Copies geometry, Core sample, seed, and transform scalars into this reusable row. */
    public VolumeSliceInput capture(
            long instanceSequence, String componentId, Model.VolumeFieldGeometry geometry,
            double sampleOpacity, double colorR, double colorG, double colorB,
            long particleRandomSeed, long phaseVisit,
            double originX, double originY, double originZ,
            double[] basis3x3, int basisOffset, double scaleX, double scaleY, double scaleZ
    ) {
        this.captured = true;
        this.instanceSequence = instanceSequence;
        this.componentId = componentId;
        this.sampleOpacity = sampleOpacity;
        this.colorR = colorR;
        this.colorG = colorG;
        this.colorB = colorB;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.scaleX = scaleX;
        this.scaleY = scaleY;
        this.scaleZ = scaleZ;
        this.diagnostic = null;

        if (geometry == null) {
            shape = null;
            facets = steps = 0;
            radius = height = noiseScale = absorption = emission = hollow = 0.0;
            baseFalloff = topFalloff = 0.0;
            diagnostic = "VOLUME_FIELD geometry is required";
        } else {
            shape = geometry.shape();
            facets = geometry.facets();
            steps = geometry.steps();
            radius = geometry.radius();
            height = geometry.height();
            noiseScale = geometry.noiseScale();
            absorption = geometry.absorption();
            emission = geometry.emission();
            hollow = geometry.hollow();
            baseFalloff = geometry.baseFalloff();
            topFalloff = geometry.topFalloff();
            try {
                VolumeSubsetPolicy.validateGeometry(geometry);
            } catch (IllegalArgumentException rejected) {
                diagnostic = rejected.getMessage();
            }
        }

        if (basis3x3 == null) {
            b00 = b11 = b22 = 1.0;
            b10 = b20 = b01 = b21 = b02 = b12 = 0.0;
            transformValid = true;
        } else if (basisOffset >= 0 && basisOffset + 9 <= basis3x3.length) {
            b00 = basis3x3[basisOffset];
            b10 = basis3x3[basisOffset + 1];
            b20 = basis3x3[basisOffset + 2];
            b01 = basis3x3[basisOffset + 3];
            b11 = basis3x3[basisOffset + 4];
            b21 = basis3x3[basisOffset + 5];
            b02 = basis3x3[basisOffset + 6];
            b12 = basis3x3[basisOffset + 7];
            b22 = basis3x3[basisOffset + 8];
            transformValid = true;
        } else {
            b00 = b11 = b22 = 1.0;
            b10 = b20 = b01 = b21 = b02 = b12 = 0.0;
            transformValid = false;
        }

        if (componentId == null) {
            noiseOffsetX = noiseOffsetY = noiseOffsetZ = Double.NaN;
            if (diagnostic == null) diagnostic = "componentId is required";
        } else {
            long seedV = VolumeDensity.deriveSeed(componentId.hashCode(), phaseVisit, particleRandomSeed);
            VolumeDensity.computeOffsets(seedV, offsetScratch, 0);
            noiseOffsetX = offsetScratch[0];
            noiseOffsetY = offsetScratch[1];
            noiseOffsetZ = offsetScratch[2];
        }
        return this;
    }

    boolean captured() { return captured; }
    long instanceSequence() { return instanceSequence; }
    String componentId() { return componentId; }
    Model.VolumeFieldShape shape() { return shape; }
    int facets() { return facets; }
    int steps() { return steps; }
    double radius() { return radius; }
    double height() { return height; }
    double noiseScale() { return noiseScale; }
    double absorption() { return absorption; }
    double emission() { return emission; }
    double hollow() { return hollow; }
    double baseFalloff() { return baseFalloff; }
    double topFalloff() { return topFalloff; }
    double sampleOpacity() { return sampleOpacity; }
    double colorR() { return colorR; }
    double colorG() { return colorG; }
    double colorB() { return colorB; }
    double noiseOffsetX() { return noiseOffsetX; }
    double noiseOffsetY() { return noiseOffsetY; }
    double noiseOffsetZ() { return noiseOffsetZ; }
    double originX() { return originX; }
    double originY() { return originY; }
    double originZ() { return originZ; }
    double b00() { return b00; }
    double b10() { return b10; }
    double b20() { return b20; }
    double b01() { return b01; }
    double b11() { return b11; }
    double b21() { return b21; }
    double b02() { return b02; }
    double b12() { return b12; }
    double b22() { return b22; }
    double scaleX() { return scaleX; }
    double scaleY() { return scaleY; }
    double scaleZ() { return scaleZ; }
    boolean transformValid() { return transformValid; }
    String diagnostic() { return diagnostic; }

    /** Reusable scalar camera snapshot copied from the event's actual matrices. */
    public static final class CameraSnapshot {
        private final double[] view = new double[16];
        private final double[] inverseView = new double[16];
        private final double[] projection = new double[16];
        private final double[] inverseProjection = new double[16];
        private final double[] inverseScratch = new double[32];
        private double cameraX, cameraY, cameraZ, nearPlane, farPlane;
        private int viewportWidth, viewportHeight;
        private boolean valid;
        private String diagnostic = "Camera snapshot has not been captured";

        /**
         * Copies the current camera-relative view orientation and actual perspective
         * projection. Near/far are derived from the finite OpenGL [-1,1] clip mapping.
         */
        public CameraSnapshot capture(
                Matrix4fc viewMatrix, Matrix4fc projectionMatrix,
                double cameraX, double cameraY, double cameraZ,
                int viewportWidth, int viewportHeight
        ) {
            valid = false;
            diagnostic = "Invalid camera snapshot";
            if (viewMatrix == null || projectionMatrix == null
                    || !Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)
                    || viewportWidth <= 0 || viewportHeight <= 0) return this;
            copy(viewMatrix, view);
            copy(projectionMatrix, projection);
            if (!finite(view) || !finite(projection)) return this;
            if (view[3] != 0.0 || view[7] != 0.0 || view[11] != 0.0 || view[15] != 1.0) {
                diagnostic = "View matrix must be affine";
                return this;
            }
            if (!invert(view, inverseView, inverseScratch) || !invert(projection, inverseProjection, inverseScratch)) {
                diagnostic = "View or projection matrix is singular";
                return this;
            }
            // Perspective clip.w is proportional to view-space z and has no constant term.
            if (projection[3] != 0.0 || projection[7] != 0.0 || projection[15] != 0.0 || projection[11] == 0.0) {
                diagnostic = "Projection must be finite perspective";
                return this;
            }
            double nearDenominator = projection[10] + projection[11];
            double farDenominator = projection[10] - projection[11];
            double near = projection[14] / nearDenominator;
            double far = projection[14] / farDenominator;
            if (!Double.isFinite(near) || !Double.isFinite(far) || near <= 0.0 || far <= near) {
                diagnostic = "Projection must have finite positive near/far planes";
                return this;
            }
            this.cameraX = cameraX;
            this.cameraY = cameraY;
            this.cameraZ = cameraZ;
            this.viewportWidth = viewportWidth;
            this.viewportHeight = viewportHeight;
            this.nearPlane = near;
            this.farPlane = far;
            valid = true;
            diagnostic = null;
            return this;
        }

        private static void copy(Matrix4fc matrix, double[] target) {
            target[0] = matrix.m00(); target[1] = matrix.m01(); target[2] = matrix.m02(); target[3] = matrix.m03();
            target[4] = matrix.m10(); target[5] = matrix.m11(); target[6] = matrix.m12(); target[7] = matrix.m13();
            target[8] = matrix.m20(); target[9] = matrix.m21(); target[10] = matrix.m22(); target[11] = matrix.m23();
            target[12] = matrix.m30(); target[13] = matrix.m31(); target[14] = matrix.m32(); target[15] = matrix.m33();
        }

        private static boolean finite(double[] matrix) {
            for (double value : matrix) if (!Double.isFinite(value)) return false;
            return true;
        }

        /** Generic double-precision Gauss-Jordan inversion with zero-pivot singular detection. */
        private static boolean invert(double[] matrix, double[] out, double[] scratch) {
            // Scratch stores the 4x8 augmented matrix in row-major order.
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 4; col++) scratch[row * 8 + col] = matrix[col * 4 + row];
                for (int col = 0; col < 4; col++) scratch[row * 8 + 4 + col] = row == col ? 1.0 : 0.0;
            }
            for (int pivot = 0; pivot < 4; pivot++) {
                int best = pivot;
                double max = Math.abs(scratch[pivot * 8 + pivot]);
                for (int row = pivot + 1; row < 4; row++) {
                    double candidate = Math.abs(scratch[row * 8 + pivot]);
                    if (candidate > max) { max = candidate; best = row; }
                }
                if (max == 0.0 || !Double.isFinite(max)) return false;
                if (best != pivot) {
                    for (int col = 0; col < 8; col++) {
                        double tmp = scratch[pivot * 8 + col];
                        scratch[pivot * 8 + col] = scratch[best * 8 + col];
                        scratch[best * 8 + col] = tmp;
                    }
                }
                double divisor = scratch[pivot * 8 + pivot];
                for (int col = 0; col < 8; col++) scratch[pivot * 8 + col] /= divisor;
                for (int row = 0; row < 4; row++) {
                    if (row == pivot) continue;
                    double factor = scratch[row * 8 + pivot];
                    for (int col = 0; col < 8; col++) scratch[row * 8 + col] -= factor * scratch[pivot * 8 + col];
                }
            }
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 4; col++) {
                    double value = scratch[row * 8 + 4 + col];
                    if (!Double.isFinite(value)) return false;
                    out[col * 4 + row] = value;
                }
            }
            return true;
        }

        boolean valid() { return valid; }
        String diagnostic() { return diagnostic; }
        double matrixView(int index) { return view[index]; }
        double matrixInverseView(int index) { return inverseView[index]; }
        double matrixProjection(int index) { return projection[index]; }
        double matrixInverseProjection(int index) { return inverseProjection[index]; }
        double cameraX() { return cameraX; }
        double cameraY() { return cameraY; }
        double cameraZ() { return cameraZ; }
        double nearPlane() { return nearPlane; }
        double farPlane() { return farPlane; }
        int viewportWidth() { return viewportWidth; }
        int viewportHeight() { return viewportHeight; }
    }
}
