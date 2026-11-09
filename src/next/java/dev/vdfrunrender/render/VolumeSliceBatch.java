package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VolumeDensity;
import dev.archetype.vfx.core.VolumeOptics;

/**
 * CPU-only common-lattice preparation and ordered recording submission for
 * S1 volume fields. One instance owns bounded reusable primitive scratch.
 */
public final class VolumeSliceBatch {
    public enum Visibility { VISIBLE, OUTSIDE_VIEW, INVALID }

    public static final int MAX_ROWS = 16;
    public static final long MAX_DENSITY_EVALUATIONS = 262_144L;
    public static final long MAX_ISSUED_VERTICES = 262_144L;
    public static final long MAX_PREPARED_PAYLOAD_BYTES = 16L * 1024L * 1024L;
    public static final long MAX_PRIMITIVE_SCRATCH_BYTES = 32L * 1024L * 1024L;
    private static final long ADAPTIVE_DENSITY_BUDGET = 16_384L;
    private static final long ADAPTIVE_VERTEX_BUDGET = 32_768L;

    private static final int MAX_COORDINATES = VolumeSlicePayload.MAX_LAYERS;
    private static final int MAX_GRID_NODES = MAX_COORDINATES * MAX_COORDINATES;
    private static final int ROW_SCALAR_COUNT = 30;

    private static final int R_RADIUS = 0;
    private static final int R_HEIGHT = 1;
    private static final int R_HOLLOW = 2;
    private static final int R_OPACITY = 3;
    private static final int R_BASE_FALLOFF = 4;
    private static final int R_TOP_FALLOFF = 5;
    private static final int R_NOISE_SCALE = 6;
    private static final int R_ABSORPTION = 7;
    private static final int R_EMISSION = 8;
    private static final int R_COLOR_R = 9;
    private static final int R_COLOR_G = 10;
    private static final int R_COLOR_B = 11;
    private static final int R_NOISE_X = 12;
    private static final int R_NOISE_Y = 13;
    private static final int R_NOISE_Z = 14;
    private static final int R_ORIGIN_X = 15;
    private static final int R_ORIGIN_Y = 16;
    private static final int R_ORIGIN_Z = 17;
    private static final int R_SCALE_X = 18;
    private static final int R_SCALE_Y = 19;
    private static final int R_SCALE_Z = 20;
    private static final int R_B00 = 21;
    private static final int R_B10 = 22;
    private static final int R_B20 = 23;
    private static final int R_B01 = 24;
    private static final int R_B11 = 25;
    private static final int R_B21 = 26;
    private static final int R_B02 = 27;
    private static final int R_B12 = 28;
    private static final int R_B22 = 29;

    private final VolumeSlicePayload payload;
    private final double[] rowScalars;
    private final int[] rowFacets;
    private final int[] rowSteps;
    private final int[] rowShapes;
    private final long[] rowSequences;
    private final String[] rowIds;
    private final int[] order;
    private final boolean[] rowVisible;
    private final double[] rowRect;
    private final double[] rowDepth;
    private final double[] inverseTransform;
    private final double[] viewCorners;
    private final double[] uNodes;
    private final double[] vNodes;
    private final double[] zNodes;
    private final double[] gridPositions;
    private final double[] gridOptics;
    private final double[] rayDirections;
    private final double[] opticalScratch = new double[4];
    private int activeRows;
    private long actualDensityEvaluations;
    private long plannedDensityEvaluations;
    private boolean classifying;
    private VolumeSlicePayload.Diagnostic classificationDiagnosticCode = VolumeSlicePayload.Diagnostic.NOT_PREPARED;
    private String classificationDiagnostic;

    public VolumeSliceBatch() {
        long payloadBytes = VolumeSlicePayload.MAX_VERTICES * 7L * Double.BYTES
                + VolumeSlicePayload.MAX_LAYERS * 2L * Integer.BYTES;
        long gridBytes = MAX_GRID_NODES * (3L + 4L + 4L) * Double.BYTES;
        long rowBytes = MAX_ROWS * (ROW_SCALAR_COUNT * (long) Double.BYTES
                + 3L * Integer.BYTES + Long.BYTES * 2L + 9L * Double.BYTES
                + 4L * Double.BYTES + 2L * Double.BYTES);
        long coordinateBytes = MAX_COORDINATES * 3L * Double.BYTES;
        long cornerBytes = 8L * 3L * Double.BYTES;
        long scratchBytes = payloadBytes + gridBytes + rowBytes + coordinateBytes + cornerBytes
                + MAX_ROWS * (Integer.BYTES + 2L * Double.BYTES + 1L);
        if (payloadBytes > MAX_PREPARED_PAYLOAD_BYTES || scratchBytes > MAX_PRIMITIVE_SCRATCH_BYTES) {
            throw new IllegalStateException("Volume CPU scratch exceeds its hard byte budget");
        }
        payload = new VolumeSlicePayload();
        rowScalars = new double[MAX_ROWS * ROW_SCALAR_COUNT];
        rowFacets = new int[MAX_ROWS];
        rowSteps = new int[MAX_ROWS];
        rowShapes = new int[MAX_ROWS];
        rowSequences = new long[MAX_ROWS];
        rowIds = new String[MAX_ROWS];
        order = new int[MAX_ROWS];
        rowVisible = new boolean[MAX_ROWS];
        rowRect = new double[MAX_ROWS * 4];
        rowDepth = new double[MAX_ROWS * 2];
        inverseTransform = new double[MAX_ROWS * 9];
        viewCorners = new double[8 * 3];
        uNodes = new double[MAX_COORDINATES];
        vNodes = new double[MAX_COORDINATES];
        zNodes = new double[MAX_COORDINATES];
        gridPositions = new double[MAX_GRID_NODES * 3];
        gridOptics = new double[MAX_GRID_NODES * 4];
        rayDirections = new double[MAX_GRID_NODES * 4];
    }

    public VolumeSlicePayload payload() { return payload; }
    public long actualDensityEvaluations() { return actualDensityEvaluations; }
    public long plannedDensityEvaluations() { return plannedDensityEvaluations; }

    /** Diagnostic code from the most recent {@link #classify} call. */
    public VolumeSlicePayload.Diagnostic classificationDiagnosticCode() { return classificationDiagnosticCode; }

    /** Detailed diagnostic from the most recent invalid classification; null for visible/outside results. */
    public String classificationDiagnostic() { return classificationDiagnostic; }

    /**
     * Classifies one captured row with the same input validation and projected bounds used by {@link #prepare}.
     * Uses this batch's bounded scratch only: it does not retain the input or change the published payload. Scratch
     * and the classification diagnostic are reused by the next call to {@code classify} or {@code prepare}.
     */
    public Visibility classify(VolumeSliceInput input, VolumeSliceInput.CameraSnapshot camera) {
        classificationDiagnosticCode = VolumeSlicePayload.Diagnostic.NONE;
        classificationDiagnostic = null;
        classifying = true;
        activeRows = 0;
        try {
            if (input == null || !input.captured()) {
                invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT,
                        "Volume row must contain a captured scalar snapshot");
                return Visibility.INVALID;
            }
            if (camera == null || !camera.valid()) {
                invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                        camera == null ? "Camera snapshot is required" : camera.diagnostic());
                return Visibility.INVALID;
            }
            if (input.diagnostic() != null) {
                VolumeSlicePayload.Diagnostic code = input.diagnostic().startsWith("VOLUME_FIELD ")
                        ? VolumeSlicePayload.Diagnostic.SUBSET_REJECTED
                        : VolumeSlicePayload.Diagnostic.INVALID_INPUT;
                invalidate(code, input.diagnostic());
                return Visibility.INVALID;
            }
            if (!copyInput(input, 0)) return Visibility.INVALID;
            activeRows = 1;
            order[0] = 0;
            if (!prepareTransformsAndProjection(camera)) return Visibility.INVALID;
            return rowVisible[0] ? Visibility.VISIBLE : Visibility.OUTSIDE_VIEW;
        } catch (ArithmeticException overflow) {
            invalidate(VolumeSlicePayload.Diagnostic.NON_FINITE_SAMPLE,
                    "Volume visibility arithmetic overflowed: " + overflow.getMessage());
            return Visibility.INVALID;
        } catch (IllegalArgumentException invalid) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT, invalid.getMessage());
            return Visibility.INVALID;
        } finally {
            rowIds[0] = null;
            activeRows = 0;
            classifying = false;
        }
    }

    /**
     * Copies row scalars into bounded primitive storage, then prepares a single
     * common UV/depth lattice. The returned payload is reused until next prepare.
     */
    public VolumeSlicePayload prepare(
            VolumeSliceInput[] inputs,
            int rowCount,
            VolumeSliceInput.CameraSnapshot camera
    ) {
        return prepareInternal(inputs, rowCount, camera, false);
    }

    /** Prepares a bounded uniform lattice covering every visible row. */
    public VolumeSlicePayload prepareAdaptive(
            VolumeSliceInput[] inputs, int rowCount, VolumeSliceInput.CameraSnapshot camera
    ) {
        return prepareInternal(inputs, rowCount, camera, true);
    }

    private VolumeSlicePayload prepareInternal(
            VolumeSliceInput[] inputs, int rowCount, VolumeSliceInput.CameraSnapshot camera, boolean adaptive
    ) {
        payload.begin();
        actualDensityEvaluations = 0L;
        plannedDensityEvaluations = 0L;
        activeRows = 0;
        if (inputs == null || rowCount < 0 || rowCount > MAX_ROWS || rowCount > inputs.length) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT, "Volume row count must be within [0, " + MAX_ROWS + "]");
            return payload;
        }
        if (camera == null || !camera.valid()) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                    camera == null ? "Camera snapshot is required" : camera.diagnostic());
            return payload;
        }
        try {
            for (int row = 0; row < rowCount; row++) {
                VolumeSliceInput input = inputs[row];
                if (input == null || !input.captured()) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT,
                            "Every volume row must contain a captured scalar snapshot");
                    return payload;
                }
                if (input.diagnostic() != null) {
                    VolumeSlicePayload.Diagnostic code = input.diagnostic().startsWith("VOLUME_FIELD ")
                            ? VolumeSlicePayload.Diagnostic.SUBSET_REJECTED
                            : VolumeSlicePayload.Diagnostic.INVALID_INPUT;
                    invalidate(code, input.diagnostic());
                    return payload;
                }
                if (!copyInput(input, row)) return payload;
            }
            if (!sortCanonical(rowCount)) return payload;
            activeRows = rowCount;
            if (activeRows == 0) {
                payload.finish();
                return payload;
            }
            if (!prepareTransformsAndProjection(camera)) return payload;

            int uCount, vCount, zCount;
            if (adaptive && activeRows > 0) {
                int uIntervals = adaptiveIntervals(0);
                int vIntervals = adaptiveIntervals(1);
                int zIntervals = adaptiveIntervals(2);
                // Keep small supports represented when their anchors fit the same bounded work budget.
                boolean anchors = adaptiveFits(fillAdaptiveNodes(0, 1, true), fillAdaptiveNodes(1, 1, true),
                        fillAdaptiveNodes(2, 1, true));
                while (true) {
                    uCount = fillAdaptiveNodes(0, uIntervals, anchors);
                    vCount = fillAdaptiveNodes(1, vIntervals, anchors);
                    zCount = fillAdaptiveNodes(2, zIntervals, anchors);
                    if (adaptiveFits(uCount, vCount, zCount)) break;
                    if (uIntervals >= vIntervals && uIntervals >= zIntervals && uIntervals > 1) uIntervals--;
                    else if (vIntervals >= zIntervals && vIntervals > 1) vIntervals--;
                    else if (zIntervals > 1) zIntervals--;
                    else throw new ArithmeticException("Adaptive volume lattice cannot fit the work budget");
                }
            } else {
                uCount = buildCommonNodes(0);
                vCount = buildCommonNodes(1);
                zCount = buildCommonNodes(2);
            }
            if (uCount < 2 || vCount < 2 || zCount < 2) {
                payload.finish();
                return payload;
            }
            long nodes = Math.multiplyExact((long) uCount, (long) vCount);
            long slabCount = zCount - 1L;
            plannedDensityEvaluations = Math.multiplyExact(Math.multiplyExact(nodes, slabCount), activeRows);
            if (plannedDensityEvaluations > MAX_DENSITY_EVALUATIONS) {
                invalidate(VolumeSlicePayload.Diagnostic.DENSITY_WORK_BUDGET,
                        "Prepared common lattice requires " + plannedDensityEvaluations
                                + " density evaluations; limit is " + MAX_DENSITY_EVALUATIONS);
                return payload;
            }
            if (!prepareRays(camera, uCount, vCount)) return payload;

            for (int layer = 0; layer < zCount - 1; layer++) {
                double zLow = zNodes[layer];
                double zHigh = zNodes[layer + 1];
                double depth = zLow + (zHigh - zLow) * 0.5;
                if (!Double.isFinite(depth) || !(zHigh > zLow)) {
                    invalidate(VolumeSlicePayload.Diagnostic.NON_FINITE_SAMPLE,
                            "Common depth lattice contains a non-finite or empty slab");
                    return payload;
                }
                if (!payload.beginLayer()) {
                    invalidate(VolumeSlicePayload.Diagnostic.PAYLOAD_BUDGET,
                            "Prepared layer count exceeds bounded payload capacity");
                    return payload;
                }
                if (!prepareLayer(camera, depth, zHigh - zLow, uCount, vCount)) return payload;
            }
            payload.finish();
            return payload;
        } catch (ArithmeticException overflow) {
            invalidate(VolumeSlicePayload.Diagnostic.NON_FINITE_SAMPLE,
                    "Volume batch arithmetic overflowed: " + overflow.getMessage());
            return payload;
        } catch (IllegalArgumentException invalid) {
            invalidate(VolumeSlicePayload.Diagnostic.OPTICAL_FAILURE, invalid.getMessage());
            return payload;
        } finally {
            for (int i = 0; i < rowCount && i < rowIds.length; i++) rowIds[i] = null;
            activeRows = 0;
        }
    }

    private boolean copyInput(VolumeSliceInput input, int row) {
        if (input.componentId() == null) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT, "componentId is required");
            return false;
        }
        if (!input.transformValid()) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM,
                    "Volume basis snapshot is missing or truncated");
            return false;
        }
        rowVisible[row] = false;
        int base = row * ROW_SCALAR_COUNT;
        rowIds[row] = input.componentId();
        rowSequences[row] = input.instanceSequence();
        rowFacets[row] = input.facets();
        rowSteps[row] = input.steps();
        rowShapes[row] = input.shape() == Model.VolumeFieldShape.SPHERE ? 1
                : input.shape() == Model.VolumeFieldShape.CYLINDER ? 2 : 0;
        rowScalars[base + R_RADIUS] = input.radius();
        rowScalars[base + R_HEIGHT] = input.height();
        rowScalars[base + R_HOLLOW] = input.hollow();
        rowScalars[base + R_OPACITY] = input.sampleOpacity();
        rowScalars[base + R_BASE_FALLOFF] = input.baseFalloff();
        rowScalars[base + R_TOP_FALLOFF] = input.topFalloff();
        rowScalars[base + R_NOISE_SCALE] = input.noiseScale();
        rowScalars[base + R_ABSORPTION] = input.absorption();
        rowScalars[base + R_EMISSION] = input.emission();
        rowScalars[base + R_COLOR_R] = input.colorR();
        rowScalars[base + R_COLOR_G] = input.colorG();
        rowScalars[base + R_COLOR_B] = input.colorB();
        rowScalars[base + R_NOISE_X] = input.noiseOffsetX();
        rowScalars[base + R_NOISE_Y] = input.noiseOffsetY();
        rowScalars[base + R_NOISE_Z] = input.noiseOffsetZ();
        rowScalars[base + R_ORIGIN_X] = input.originX();
        rowScalars[base + R_ORIGIN_Y] = input.originY();
        rowScalars[base + R_ORIGIN_Z] = input.originZ();
        rowScalars[base + R_SCALE_X] = input.scaleX();
        rowScalars[base + R_SCALE_Y] = input.scaleY();
        rowScalars[base + R_SCALE_Z] = input.scaleZ();
        rowScalars[base + R_B00] = input.b00();
        rowScalars[base + R_B10] = input.b10();
        rowScalars[base + R_B20] = input.b20();
        rowScalars[base + R_B01] = input.b01();
        rowScalars[base + R_B11] = input.b11();
        rowScalars[base + R_B21] = input.b21();
        rowScalars[base + R_B02] = input.b02();
        rowScalars[base + R_B12] = input.b12();
        rowScalars[base + R_B22] = input.b22();
        order[row] = row;
        return true;
    }

    private boolean sortCanonical(int count) {
        for (int i = 0; i < count; i++) {
            int key = order[i];
            int j = i;
            while (j > 0 && compareRows(key, order[j - 1]) < 0) {
                order[j] = order[j - 1];
                j--;
            }
            order[j] = key;
        }
        for (int i = 1; i < count; i++) {
            int a = order[i - 1];
            int b = order[i];
            if (rowSequences[a] == rowSequences[b] && rowIds[a].equals(rowIds[b])) {
                invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT,
                        "Duplicate canonical volume key (" + rowSequences[a] + ", " + rowIds[a] + ")");
                return false;
            }
        }
        return true;
    }

    private int compareRows(int a, int b) {
        int sequence = Long.compare(rowSequences[a], rowSequences[b]);
        return sequence != 0 ? sequence : rowIds[a].compareTo(rowIds[b]);
    }

    private boolean prepareTransformsAndProjection(VolumeSliceInput.CameraSnapshot camera) {
        int visibleCount = 0;
        for (int sorted = 0; sorted < activeRows; sorted++) {
            int row = order[sorted];
            int base = row * ROW_SCALAR_COUNT;
            if (rowShapes[row] == 0 || rowFacets[row] < 8 || rowFacets[row] > 64
                    || rowSteps[row] < 8 || rowSteps[row] > 64) {
                invalidate(VolumeSlicePayload.Diagnostic.SUBSET_REJECTED,
                        "S1 supports SPHERE/CYLINDER with facets and steps in [8, 64]");
                return false;
            }
            for (int scalar = 0; scalar < ROW_SCALAR_COUNT; scalar++) {
                if (!Double.isFinite(rowScalars[base + scalar])) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT,
                            "Volume row contains a non-finite scalar");
                    return false;
                }
            }
            if (rowScalars[base + R_RADIUS] < 1.0e-6 || rowScalars[base + R_RADIUS] > 100.0
                    || rowScalars[base + R_HEIGHT] < 1.0e-6 || rowScalars[base + R_HEIGHT] > 200.0
                    || rowScalars[base + R_HOLLOW] < 0.0 || rowScalars[base + R_HOLLOW] > 0.95
                    || rowScalars[base + R_NOISE_SCALE] < 1.0e-6 || rowScalars[base + R_NOISE_SCALE] > 16.0
                    || rowScalars[base + R_ABSORPTION] < 0.0 || rowScalars[base + R_ABSORPTION] > 12.0
                    || rowScalars[base + R_EMISSION] < 0.0 || rowScalars[base + R_EMISSION] > 8.0
                    || rowScalars[base + R_OPACITY] < 0.0 || rowScalars[base + R_OPACITY] > 1.0
                    || rowScalars[base + R_BASE_FALLOFF] != Model.VolumeFieldGeometry.DEFAULT_BASE_FALLOFF
                    || rowScalars[base + R_TOP_FALLOFF] != Model.VolumeFieldGeometry.DEFAULT_TOP_FALLOFF
                    || rowScalars[base + R_COLOR_R] < 0.0
                    || rowScalars[base + R_COLOR_G] < 0.0
                    || rowScalars[base + R_COLOR_B] < 0.0) {
                invalidate(VolumeSlicePayload.Diagnostic.SUBSET_REJECTED,
                        "Volume row violates S1 radius/height/noise/optical/density bounds");
                return false;
            }
            double sx = rowScalars[base + R_SCALE_X];
            double sy = rowScalars[base + R_SCALE_Y];
            double sz = rowScalars[base + R_SCALE_Z];
            if (sx == 0.0 || sy == 0.0 || sz == 0.0) {
                rowVisible[row] = false;
                continue;
            }
            if (!invertTransform(row, base)) return false;
            if (!projectBounds(row, base, camera)) return false;
            if (rowVisible[row]) order[visibleCount++] = row;
        }
        activeRows = visibleCount;
        return true;
    }

    private boolean invertTransform(int row, int base) {
        double a00 = rowScalars[base + R_B00], a01 = rowScalars[base + R_B01], a02 = rowScalars[base + R_B02];
        double a10 = rowScalars[base + R_B10], a11 = rowScalars[base + R_B11], a12 = rowScalars[base + R_B12];
        double a20 = rowScalars[base + R_B20], a21 = rowScalars[base + R_B21], a22 = rowScalars[base + R_B22];
        if (!Double.isFinite(a00) || !Double.isFinite(a01) || !Double.isFinite(a02)
                || !Double.isFinite(a10) || !Double.isFinite(a11) || !Double.isFinite(a12)
                || !Double.isFinite(a20) || !Double.isFinite(a21) || !Double.isFinite(a22)) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM, "Volume basis is non-finite");
            return false;
        }
        double c00 = a11 * a22 - a12 * a21;
        double c01 = a12 * a20 - a10 * a22;
        double c02 = a10 * a21 - a11 * a20;
        double c10 = a02 * a21 - a01 * a22;
        double c11 = a00 * a22 - a02 * a20;
        double c12 = a01 * a20 - a00 * a21;
        double c20 = a01 * a12 - a02 * a11;
        double c21 = a02 * a10 - a00 * a12;
        double c22 = a00 * a11 - a01 * a10;
        double determinant = a00 * c00 + a01 * c01 + a02 * c02;
        if (!Double.isFinite(determinant) || determinant == 0.0) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM, "Volume basis is singular");
            return false;
        }
        double inverseDeterminant = 1.0 / determinant;
        int inverse = row * 9;
        double sx = rowScalars[base + R_SCALE_X];
        double sy = rowScalars[base + R_SCALE_Y];
        double sz = rowScalars[base + R_SCALE_Z];
        // Row-major inverse of B followed by diag(1/scale).
        inverseTransform[inverse] = (c00 * inverseDeterminant) / sx;
        inverseTransform[inverse + 1] = (c10 * inverseDeterminant) / sx;
        inverseTransform[inverse + 2] = (c20 * inverseDeterminant) / sx;
        inverseTransform[inverse + 3] = (c01 * inverseDeterminant) / sy;
        inverseTransform[inverse + 4] = (c11 * inverseDeterminant) / sy;
        inverseTransform[inverse + 5] = (c21 * inverseDeterminant) / sy;
        inverseTransform[inverse + 6] = (c02 * inverseDeterminant) / sz;
        inverseTransform[inverse + 7] = (c12 * inverseDeterminant) / sz;
        inverseTransform[inverse + 8] = (c22 * inverseDeterminant) / sz;
        for (int i = 0; i < 9; i++) {
            if (!Double.isFinite(inverseTransform[inverse + i])) {
                invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM,
                        "Volume inverse transform is not representable");
                return false;
            }
        }
        return true;
    }

    private boolean projectBounds(int row, int base, VolumeSliceInput.CameraSnapshot camera) {
        double minDepth = Double.POSITIVE_INFINITY;
        double maxDepth = Double.NEGATIVE_INFINITY;
        double radius = rowScalars[base + R_RADIUS];
        double halfHeight = rowScalars[base + R_HEIGHT] * 0.5;
        double sx = rowScalars[base + R_SCALE_X];
        double sy = rowScalars[base + R_SCALE_Y];
        double sz = rowScalars[base + R_SCALE_Z];
        double ox = rowScalars[base + R_ORIGIN_X];
        double oy = rowScalars[base + R_ORIGIN_Y];
        double oz = rowScalars[base + R_ORIGIN_Z];
        for (int corner = 0; corner < 8; corner++) {
            double lx = ((corner & 1) == 0 ? -radius : radius) * sx;
            double ly = ((corner & 2) == 0 ? -halfHeight : halfHeight) * sy;
            double lz = ((corner & 4) == 0 ? -radius : radius) * sz;
            double wx = ox + rowScalars[base + R_B00] * lx + rowScalars[base + R_B01] * ly + rowScalars[base + R_B02] * lz;
            double wy = oy + rowScalars[base + R_B10] * lx + rowScalars[base + R_B11] * ly + rowScalars[base + R_B12] * lz;
            double wz = oz + rowScalars[base + R_B20] * lx + rowScalars[base + R_B21] * ly + rowScalars[base + R_B22] * lz;
            double dx = wx - camera.cameraX();
            double dy = wy - camera.cameraY();
            double dz = wz - camera.cameraZ();
            double vx = camera.matrixView(0) * dx + camera.matrixView(4) * dy + camera.matrixView(8) * dz;
            double vy = camera.matrixView(1) * dx + camera.matrixView(5) * dy + camera.matrixView(9) * dz;
            double vz = camera.matrixView(2) * dx + camera.matrixView(6) * dy + camera.matrixView(10) * dz;
            vx += camera.matrixView(12);
            vy += camera.matrixView(13);
            vz += camera.matrixView(14);
            if (!Double.isFinite(vx) || !Double.isFinite(vy) || !Double.isFinite(vz)) {
                invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM,
                        "Projected volume bounds are not finite");
                return false;
            }
            viewCorners[corner * 3] = vx;
            viewCorners[corner * 3 + 1] = vy;
            viewCorners[corner * 3 + 2] = vz;
            double depth = -vz;
            minDepth = Math.min(minDepth, depth);
            maxDepth = Math.max(maxDepth, depth);
        }
        double near = camera.nearPlane();
        double far = camera.farPlane();
        if (maxDepth <= near || minDepth >= far) {
            rowVisible[row] = false;
            return true;
        }
        double zLow = Math.max(minDepth, near);
        double zHigh = Math.min(maxDepth, far);
        if (!(zHigh > zLow)) {
            rowVisible[row] = false;
            return true;
        }
        rowDepth[row * 2] = zLow;
        rowDepth[row * 2 + 1] = zHigh;

        int rect = row * 4;
        double minU = Double.POSITIVE_INFINITY, minV = Double.POSITIVE_INFINITY;
        double maxU = Double.NEGATIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;
        boolean crossesNear = minDepth <= near && maxDepth >= near;
        if (crossesNear) {
            minU = minV = 0.0;
            maxU = maxV = 1.0;
        } else {
            for (int corner = 0; corner < 8; corner++) {
                double depth = -viewCorners[corner * 3 + 2];
                if (depth >= near && depth <= far) {
                    if (projectPoint(
                            viewCorners[corner * 3], viewCorners[corner * 3 + 1],
                            viewCorners[corner * 3 + 2], camera)) {
                        minU = Math.min(minU, projectedU);
                        maxU = Math.max(maxU, projectedU);
                        minV = Math.min(minV, projectedV);
                        maxV = Math.max(maxV, projectedV);
                    }
                }
            }
            for (int corner = 0; corner < 8; corner++) {
                for (int axis = 1; axis <= 4; axis <<= 1) {
                    int other = corner ^ axis;
                    if (other <= corner) continue;
                    double depthA = -viewCorners[corner * 3 + 2];
                    double depthB = -viewCorners[other * 3 + 2];
                    if (depthA != depthB) {
                        double tNear = (near - depthA) / (depthB - depthA);
                        if (tNear > 0.0 && tNear < 1.0) {
                            if (projectPointOnEdge(corner, other, tNear, camera)) {
                                minU = Math.min(minU, projectedU); maxU = Math.max(maxU, projectedU);
                                minV = Math.min(minV, projectedV); maxV = Math.max(maxV, projectedV);
                            }
                        }
                        double tFar = (far - depthA) / (depthB - depthA);
                        if (tFar > 0.0 && tFar < 1.0) {
                            if (projectPointOnEdge(corner, other, tFar, camera)) {
                                minU = Math.min(minU, projectedU); maxU = Math.max(maxU, projectedU);
                                minV = Math.min(minV, projectedV); maxV = Math.max(maxV, projectedV);
                            }
                        }
                    }
                }
            }
        }
        if (minU == Double.POSITIVE_INFINITY) {
            rowVisible[row] = false;
            return true;
        }
        minU = Math.clamp(minU, 0.0, 1.0);
        maxU = Math.clamp(maxU, 0.0, 1.0);
        minV = Math.clamp(minV, 0.0, 1.0);
        maxV = Math.clamp(maxV, 0.0, 1.0);
        if (!(maxU > minU) || !(maxV > minV)) {
            rowVisible[row] = false;
            return true;
        }
        rowRect[rect] = minU;
        rowRect[rect + 1] = maxU;
        rowRect[rect + 2] = minV;
        rowRect[rect + 3] = maxV;
        rowVisible[row] = true;
        return true;
    }

    private double projectedU;
    private double projectedV;

    private boolean projectPoint(double vx, double vy, double vz, VolumeSliceInput.CameraSnapshot camera) {
        double clipX = camera.matrixProjection(0) * vx + camera.matrixProjection(4) * vy
                + camera.matrixProjection(8) * vz + camera.matrixProjection(12);
        double clipY = camera.matrixProjection(1) * vx + camera.matrixProjection(5) * vy
                + camera.matrixProjection(9) * vz + camera.matrixProjection(13);
        double clipW = camera.matrixProjection(3) * vx + camera.matrixProjection(7) * vy
                + camera.matrixProjection(11) * vz + camera.matrixProjection(15);
        if (!(clipW > 0.0) || !Double.isFinite(clipX) || !Double.isFinite(clipY) || !Double.isFinite(clipW)) return false;
        double ndcX = clipX / clipW;
        double ndcY = clipY / clipW;
        if (!Double.isFinite(ndcX) || !Double.isFinite(ndcY)) return false;
        projectedU = (ndcX + 1.0) * 0.5;
        projectedV = (1.0 - ndcY) * 0.5;
        return Double.isFinite(projectedU) && Double.isFinite(projectedV);
    }

    private boolean projectPointOnEdge(int cornerA, int cornerB, double t, VolumeSliceInput.CameraSnapshot camera) {
        double ax = viewCorners[cornerA * 3], ay = viewCorners[cornerA * 3 + 1], az = viewCorners[cornerA * 3 + 2];
        double bx = viewCorners[cornerB * 3], by = viewCorners[cornerB * 3 + 1], bz = viewCorners[cornerB * 3 + 2];
        return projectPoint(ax + (bx - ax) * t, ay + (by - ay) * t, az + (bz - az) * t, camera);
    }

    private int buildCommonNodes(int axis) {
        double[] target = axis == 0 ? uNodes : axis == 1 ? vNodes : zNodes;
        int count = 0;
        for (int sorted = 0; sorted < activeRows; sorted++) {
            int row = order[sorted];
            if (!rowVisible[row]) continue;
            if (axis == 0 || axis == 1) {
                int rect = row * 4;
                double minimum = rowRect[rect + (axis == 0 ? 0 : 2)];
                double maximum = rowRect[rect + (axis == 0 ? 1 : 3)];
                int facets = rowFacets[row];
                for (int i = 0; i <= facets; i++) {
                    double value = i == facets ? maximum : minimum + (maximum - minimum) * ((double) i / facets);
                    count = insertUnique(target, count, value);
                }
            } else {
                double minimum = rowDepth[row * 2];
                double maximum = rowDepth[row * 2 + 1];
                int steps = rowSteps[row];
                for (int i = 0; i <= steps; i++) {
                    double value = i == steps ? maximum : minimum + (maximum - minimum) * ((double) i / steps);
                    count = insertUnique(target, count, value);
                }
            }
        }
        return count;
    }

    private int adaptiveIntervals(int axis) {
        double minimum = Double.POSITIVE_INFINITY, maximum = Double.NEGATIVE_INFINITY;
        double smallestStep = Double.POSITIVE_INFINITY;
        int onlyIntervals = 1;
        for (int sorted = 0; sorted < activeRows; sorted++) {
            int row = order[sorted];
            int rect = row * 4;
            double low = axis == 2 ? rowDepth[row * 2] : rowRect[rect + (axis == 0 ? 0 : 2)];
            double high = axis == 2 ? rowDepth[row * 2 + 1] : rowRect[rect + (axis == 0 ? 1 : 3)];
            int intervals = axis == 2 ? rowSteps[row] : rowFacets[row];
            minimum = Math.min(minimum, low);
            maximum = Math.max(maximum, high);
            smallestStep = Math.min(smallestStep, (high - low) / intervals);
            onlyIntervals = intervals;
        }
        double[] target = axis == 0 ? uNodes : axis == 1 ? vNodes : zNodes;
        target[0] = minimum;
        target[1] = maximum;
        if (activeRows == 1) return onlyIntervals;
        return Math.clamp((int) Math.ceil((maximum - minimum) / smallestStep), 1, 64);
    }

    private boolean adaptiveFits(int u, int v, int z) {
        return (long) u * v * (z - 1) * activeRows <= ADAPTIVE_DENSITY_BUDGET
                && (long) (u - 1) * (v - 1) * (z - 1) * 12 <= ADAPTIVE_VERTEX_BUDGET;
    }

    private int fillAdaptiveNodes(int axis, int intervals, boolean anchors) {
        adaptiveIntervals(axis);
        double[] target = axis == 0 ? uNodes : axis == 1 ? vNodes : zNodes;
        double minimum = target[0], maximum = target[1];
        for (int i = 0; i <= intervals; i++) {
            target[i] = i == intervals ? maximum : minimum + (maximum - minimum) * ((double) i / intervals);
        }
        int count = intervals + 1;
        if (anchors && activeRows > 1) for (int sorted = 0; sorted < activeRows; sorted++) {
            int row = order[sorted], rect = row * 4;
            double low = axis == 2 ? rowDepth[row * 2] : rowRect[rect + (axis == 0 ? 0 : 2)];
            double high = axis == 2 ? rowDepth[row * 2 + 1] : rowRect[rect + (axis == 0 ? 1 : 3)];
            count = insertUnique(target, count, low);
            count = insertUnique(target, count, high);
            if (axis != 2) count = insertUnique(target, count, low + (high - low) * .5);
        }
        return count;
    }

    private static int insertUnique(double[] sorted, int count, double value) {
        int at = 0;
        while (at < count && sorted[at] < value) at++;
        if (at < count && sorted[at] == value) return count;
        if (count >= sorted.length) throw new ArithmeticException("Common volume lattice coordinate capacity exceeded");
        for (int i = count; i > at; i--) sorted[i] = sorted[i - 1];
        sorted[at] = value;
        return count + 1;
    }

    private boolean prepareRays(VolumeSliceInput.CameraSnapshot camera, int uCount, int vCount) {
        double fx = camera.matrixInverseView(0) * 0.0 + camera.matrixInverseView(4) * 0.0
                + camera.matrixInverseView(8) * -1.0;
        double fy = camera.matrixInverseView(1) * 0.0 + camera.matrixInverseView(5) * 0.0
                + camera.matrixInverseView(9) * -1.0;
        double fz = camera.matrixInverseView(2) * 0.0 + camera.matrixInverseView(6) * 0.0
                + camera.matrixInverseView(10) * -1.0;
        double fLength = hypot3(fx, fy, fz);
        if (!(fLength > 0.0) || !Double.isFinite(fLength)) {
            invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA, "Camera forward vector is invalid");
            return false;
        }
        fx /= fLength; fy /= fLength; fz /= fLength;

        int totalNodes = uCount * vCount;
        for (int v = 0; v < vCount; v++) {
            double ndcY = 1.0 - 2.0 * vNodes[v];
            for (int u = 0; u < uCount; u++) {
                double ndcX = 2.0 * uNodes[u] - 1.0;
                double rayX = camera.matrixInverseProjection(0) * ndcX
                        + camera.matrixInverseProjection(4) * ndcY
                        - camera.matrixInverseProjection(8) + camera.matrixInverseProjection(12);
                double rayY = camera.matrixInverseProjection(1) * ndcX
                        + camera.matrixInverseProjection(5) * ndcY
                        - camera.matrixInverseProjection(9) + camera.matrixInverseProjection(13);
                double rayZ = camera.matrixInverseProjection(2) * ndcX
                        + camera.matrixInverseProjection(6) * ndcY
                        - camera.matrixInverseProjection(10) + camera.matrixInverseProjection(14);
                double rayW = camera.matrixInverseProjection(3) * ndcX
                        + camera.matrixInverseProjection(7) * ndcY
                        - camera.matrixInverseProjection(11) + camera.matrixInverseProjection(15);
                if (!Double.isFinite(rayX) || !Double.isFinite(rayY) || !Double.isFinite(rayZ)
                        || !Double.isFinite(rayW) || rayW == 0.0) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                            "Inverse projection produced an invalid perspective ray");
                    return false;
                }
                rayX /= rayW; rayY /= rayW; rayZ /= rayW;
                double worldX = camera.matrixInverseView(0) * rayX
                        + camera.matrixInverseView(4) * rayY + camera.matrixInverseView(8) * rayZ;
                double worldY = camera.matrixInverseView(1) * rayX
                        + camera.matrixInverseView(5) * rayY + camera.matrixInverseView(9) * rayZ;
                double worldZ = camera.matrixInverseView(2) * rayX
                        + camera.matrixInverseView(6) * rayY + camera.matrixInverseView(10) * rayZ;
                double length = hypot3(worldX, worldY, worldZ);
                if (!(length > 0.0) || !Double.isFinite(length)) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                            "Inverse view produced an invalid world ray");
                    return false;
                }
                worldX /= length; worldY /= length; worldZ /= length;
                double cosine = worldX * fx + worldY * fy + worldZ * fz;
                if (!(cosine > 0.0) || !Double.isFinite(cosine)) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                            "Perspective ray is not in front of camera");
                    return false;
                }
                int ray = (v * uCount + u) * 4;
                rayDirections[ray] = worldX;
                rayDirections[ray + 1] = worldY;
                rayDirections[ray + 2] = worldZ;
                rayDirections[ray + 3] = cosine;
            }
        }
        return totalNodes <= MAX_GRID_NODES;
    }

    private boolean prepareLayer(
            VolumeSliceInput.CameraSnapshot camera, double depth, double deltaDepth, int uCount, int vCount
    ) {
        int nodeCount = uCount * vCount;
        for (int v = 0; v < vCount; v++) {
            double ndcY = 1.0 - 2.0 * vNodes[v];
            for (int u = 0; u < uCount; u++) {
                double ndcX = 2.0 * uNodes[u] - 1.0;
                int node = v * uCount + u;
                int ray = node * 4;
                double dx = rayDirections[ray];
                double dy = rayDirections[ray + 1];
                double dz = rayDirections[ray + 2];
                double cosine = rayDirections[ray + 3];
                double length = deltaDepth / cosine;
                double rayScale = depth / cosine;
                if (!(length > 0.0) || !Double.isFinite(length) || !Double.isFinite(rayScale)) {
                    invalidate(VolumeSlicePayload.Diagnostic.NON_FINITE_SAMPLE,
                            "World-space volume segment length is not finite");
                    return false;
                }
                double worldX = camera.cameraX() + camera.matrixInverseView(12) + dx * rayScale;
                double worldY = camera.cameraY() + camera.matrixInverseView(13) + dy * rayScale;
                double worldZ = camera.cameraZ() + camera.matrixInverseView(14) + dz * rayScale;
                double relativeX = worldX - camera.cameraX();
                double relativeY = worldY - camera.cameraY();
                double relativeZ = worldZ - camera.cameraZ();
                double viewX = camera.matrixView(0) * relativeX + camera.matrixView(4) * relativeY
                        + camera.matrixView(8) * relativeZ;
                double viewY = camera.matrixView(1) * relativeX + camera.matrixView(5) * relativeY
                        + camera.matrixView(9) * relativeZ;
                double viewZ = camera.matrixView(2) * relativeX + camera.matrixView(6) * relativeY
                        + camera.matrixView(10) * relativeZ;
                viewX += camera.matrixView(12);
                viewY += camera.matrixView(13);
                viewZ += camera.matrixView(14);
                double clipX = camera.matrixProjection(0) * viewX + camera.matrixProjection(4) * viewY
                        + camera.matrixProjection(8) * viewZ + camera.matrixProjection(12);
                double clipY = camera.matrixProjection(1) * viewX + camera.matrixProjection(5) * viewY
                        + camera.matrixProjection(9) * viewZ + camera.matrixProjection(13);
                double clipZ = camera.matrixProjection(2) * viewX + camera.matrixProjection(6) * viewY
                        + camera.matrixProjection(10) * viewZ + camera.matrixProjection(14);
                double clipW = camera.matrixProjection(3) * viewX + camera.matrixProjection(7) * viewY
                        + camera.matrixProjection(11) * viewZ + camera.matrixProjection(15);
                if (!(clipW > 0.0) || !Double.isFinite(clipX) || !Double.isFinite(clipY)
                        || !Double.isFinite(clipZ) || !Double.isFinite(clipW)) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                            "Prepared slice position cannot be projected");
                    return false;
                }
                int p = node * 3;
                gridPositions[p] = clipX / clipW;
                gridPositions[p + 1] = clipY / clipW;
                gridPositions[p + 2] = clipZ / clipW;
                if (!Double.isFinite(gridPositions[p]) || !Double.isFinite(gridPositions[p + 1])
                        || !Double.isFinite(gridPositions[p + 2])) {
                    invalidate(VolumeSlicePayload.Diagnostic.INVALID_CAMERA,
                            "Prepared slice NDC position is not finite");
                    return false;
                }

                double sigma = 0.0, jR = 0.0, jG = 0.0, jB = 0.0;
                for (int sorted = 0; sorted < activeRows; sorted++) {
                    int row = order[sorted];
                    if (!rowVisible[row]) continue;
                    int rect = row * 4;
                    double depthTolerance = 1.0e-7 * Math.max(1.0, Math.max(Math.abs(rowDepth[row * 2]), Math.abs(rowDepth[row * 2 + 1])));
                    if (uNodes[u] < rowRect[rect] - 1.0e-7 || uNodes[u] > rowRect[rect + 1] + 1.0e-7
                            || vNodes[v] < rowRect[rect + 2] - 1.0e-7 || vNodes[v] > rowRect[rect + 3] + 1.0e-7
                            || depth < rowDepth[row * 2] - depthTolerance || depth > rowDepth[row * 2 + 1] + depthTolerance) continue;
                    int base = row * ROW_SCALAR_COUNT;
                    int inverse = row * 9;
                    double px = worldX - rowScalars[base + R_ORIGIN_X];
                    double py = worldY - rowScalars[base + R_ORIGIN_Y];
                    double pz = worldZ - rowScalars[base + R_ORIGIN_Z];
                    double localX = inverseTransform[inverse] * px + inverseTransform[inverse + 1] * py
                            + inverseTransform[inverse + 2] * pz;
                    double localY = inverseTransform[inverse + 3] * px + inverseTransform[inverse + 4] * py
                            + inverseTransform[inverse + 5] * pz;
                    double localZ = inverseTransform[inverse + 6] * px + inverseTransform[inverse + 7] * py
                            + inverseTransform[inverse + 8] * pz;
                    if (!Double.isFinite(localX) || !Double.isFinite(localY) || !Double.isFinite(localZ)) {
                        invalidate(VolumeSlicePayload.Diagnostic.INVALID_TRANSFORM,
                                "World-to-local volume sample is not representable");
                        return false;
                    }
                    double rho = VolumeDensity.sampleDensity(
                            rowShapes[row] == 1 ? Model.VolumeFieldShape.SPHERE : Model.VolumeFieldShape.CYLINDER,
                            localX, localY, localZ,
                            rowScalars[base + R_RADIUS], rowScalars[base + R_HEIGHT], rowScalars[base + R_HOLLOW],
                            rowScalars[base + R_OPACITY], rowScalars[base + R_BASE_FALLOFF],
                            rowScalars[base + R_TOP_FALLOFF], rowScalars[base + R_NOISE_SCALE],
                            rowScalars[base + R_NOISE_X], rowScalars[base + R_NOISE_Y], rowScalars[base + R_NOISE_Z]);
                    actualDensityEvaluations++;
                    sigma += rowScalars[base + R_ABSORPTION] * rho;
                    jR += rowScalars[base + R_EMISSION] * rho * rowScalars[base + R_COLOR_R];
                    jG += rowScalars[base + R_EMISSION] * rho * rowScalars[base + R_COLOR_G];
                    jB += rowScalars[base + R_EMISSION] * rho * rowScalars[base + R_COLOR_B];
                }
                if (!Double.isFinite(sigma) || !Double.isFinite(jR) || !Double.isFinite(jG) || !Double.isFinite(jB)) {
                    invalidate(VolumeSlicePayload.Diagnostic.NON_FINITE_SAMPLE,
                            "Summed volume coefficients are not finite");
                    return false;
                }
                try {
                    VolumeOptics.integrateRgb(sigma, jR, jG, jB, length, opticalScratch, 0);
                } catch (ArithmeticException | IllegalArgumentException failure) {
                    invalidate(VolumeSlicePayload.Diagnostic.OPTICAL_FAILURE, failure.getMessage());
                    return false;
                }
                int o = node * 4;
                gridOptics[o] = opticalScratch[0];
                gridOptics[o + 1] = opticalScratch[1];
                gridOptics[o + 2] = opticalScratch[2];
                gridOptics[o + 3] = opticalScratch[3];
            }
        }

        for (int v = 0; v < vCount - 1; v++) {
            for (int u = 0; u < uCount - 1; u++) {
                int i0 = v * uCount + u;
                int i1 = i0 + 1;
                int i3 = (v + 1) * uCount + u;
                int i2 = i3 + 1;
                if (isEmpty(i0) && isEmpty(i1) && isEmpty(i2) && isEmpty(i3)) continue;
                if (payload.actualIssuedVertices() > MAX_ISSUED_VERTICES - 12L
                        || !payload.appendCell(i0, i1, i2, i3, gridPositions, gridOptics)) {
                    invalidate(VolumeSlicePayload.Diagnostic.ISSUED_VERTEX_BUDGET,
                            "Prepared volume cells exceed the issued vertex budget");
                    return false;
                }
            }
        }
        return true;
    }

    private boolean isEmpty(int node) {
        int offset = node * 4;
        return gridOptics[offset] == 1.0 && gridOptics[offset + 1] == 0.0
                && gridOptics[offset + 2] == 0.0 && gridOptics[offset + 3] == 0.0;
    }

    /** Emits the exact prepared geometry far-to-near, attenuation then emission for each layer. */
    public long submit(RecordingSink sink) {
        if (sink == null) throw new IllegalArgumentException("Recording sink is required");
        if (!payload.valid()) return 0L;
        long issued = 0L;
        for (int layer = payload.layerCount() - 1; layer >= 0; layer--) {
            int start = payload.layerStart(layer);
            int count = payload.layerVertexCount(layer);
            for (int pass = 0; pass < 2; pass++) {
                Pass passKind = pass == 0 ? Pass.ATTENUATION : Pass.EMISSION;
                for (int vertex = start; vertex < start + count; vertex++) {
                    if (pass == 0) {
                        float alpha = (float) (1.0 - payload.transmittance(vertex));
                        sink.vertex(layer, passKind,
                                payload.vertexX(vertex), payload.vertexY(vertex), payload.vertexZ(vertex),
                                0.0f, 0.0f, 0.0f, alpha);
                    } else {
                        float red = (float) Math.clamp(payload.emissionR(vertex), 0.0, 1.0);
                        float green = (float) Math.clamp(payload.emissionG(vertex), 0.0, 1.0);
                        float blue = (float) Math.clamp(payload.emissionB(vertex), 0.0, 1.0);
                        sink.vertex(layer, passKind,
                                payload.vertexX(vertex), payload.vertexY(vertex), payload.vertexZ(vertex),
                                red, green, blue, 1.0f);
                    }
                    issued++;
                }
            }
        }
        return issued;
    }

    public enum Pass { ATTENUATION, EMISSION }

    @FunctionalInterface
    public interface RecordingSink {
        void vertex(int layer, Pass pass, double x, double y, double z, float red, float green, float blue, float alpha);
    }

    private void invalidate(VolumeSlicePayload.Diagnostic code, String detail) {
        if (classifying) {
            classificationDiagnosticCode = code == null ? VolumeSlicePayload.Diagnostic.INVALID_INPUT : code;
            classificationDiagnostic = detail;
        } else {
            payload.invalidate(code, detail);
        }
    }

    private static double hypot3(double x, double y, double z) {
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        double max = Math.max(ax, Math.max(ay, az));
        if (max == 0.0 || !Double.isFinite(max)) return max;
        double sx = ax / max, sy = ay / max, sz = az / max;
        return max * Math.sqrt(sx * sx + sy * sy + sz * sz);
    }
}
