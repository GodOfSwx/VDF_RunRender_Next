package dev.archetype.vfx.core.wake;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Pre-allocated, zero-allocation GPU mesh buffer for quadric shockwave domes.
 * Formats vertices into the 16-byte DefaultVertexFormat.POSITION_COLOR layout:
 * - Position: 3 floats (x, y, z) = 12 bytes [offsets 0..11]
 * - Color: 4 unsigned bytes (R, G, B, A) = 4 bytes [offsets 12, 13, 14, 15]
 *
 * Implements:
 * 1. Strict parameter domain, finite float representability, and capacity bounds validation.
 * 2. Exact implicit quadric surface sampling F(x, y, z) = 0.
 * 3. Outward-pointing triangle winding strictly aligned with grad(F).
 * 4. Boundary ring placement ensuring physical rimWidth attribute gradient is 100% invariant to ring tessellation.
 * 5. Reusable borrowed read view exposing only active byte range with isolated writer capacity.
 * 6. Pre-allocated direct buffer with zero heap allocations during mesh regeneration.
 */
public final class QuadricDomeMeshBuffer {

    public static final int BYTES_PER_VERTEX = 16;
    public static final double MAX_SUPPORTED_GEOMETRY_DIMENSION = 10_000.0;

    private final int maxRings;
    private final int maxSectors;
    private final int maxVertices;
    private final int maxTriangles;

    private final ByteBuffer rawBuffer;
    private final ByteBuffer readView;
    private final int[] indices;

    private int currentVertexCount = 0;
    private int currentTriangleCount = 0;

    /**
     * Constructs a QuadricDomeMeshBuffer with pre-allocated native byte buffer and index array.
     *
     * @param maxRings maximum ring count supported (must be >= 2)
     * @param maxSectors maximum sector count supported (must be >= 3)
     */
    public QuadricDomeMeshBuffer(int maxRings, int maxSectors) {
        if (maxRings < 2) {
            throw new IllegalArgumentException("maxRings must be >= 2, got: " + maxRings);
        }
        if (maxSectors < 3) {
            throw new IllegalArgumentException("maxSectors must be >= 3, got: " + maxSectors);
        }

        long vertCountLong = 1L + (long) maxRings * (long) maxSectors;
        long triCountLong = (long) maxSectors + (long) (maxRings - 1) * (long) maxSectors * 2L;

        if (vertCountLong > 1_000_000L || triCountLong > 3_000_000L) {
            throw new IllegalArgumentException("Requested mesh capacity exceeds safe limits");
        }

        this.maxRings = maxRings;
        this.maxSectors = maxSectors;
        this.maxVertices = (int) vertCountLong;
        this.maxTriangles = (int) triCountLong;

        // Pre-allocate direct byte buffer with native byte order
        this.rawBuffer = ByteBuffer.allocateDirect(this.maxVertices * BYTES_PER_VERTEX).order(ByteOrder.nativeOrder());
        this.readView = this.rawBuffer.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
        this.indices = new int[this.maxTriangles * 3];
    }

    /**
     * Generates a quadric dome mesh into the pre-allocated buffer with zero heap allocations.
     *
     * @param rc nose radius of curvature (must be > 0, finite, and <= MAX_SUPPORTED_GEOMETRY_DIMENSION)
     * @param epsilon eccentricity (must be >= 0 and finite)
     * @param length axial length of dome along +Z (must be > 0, finite, and <= MAX_SUPPORTED_GEOMETRY_DIMENSION)
     * @param rimWidth physical width along Z of the bright rim region (in [0, length])
     * @param rings number of rings along Z (must be in [2, maxRings])
     * @param sectors number of radial sectors (must be in [3, maxSectors])
     * @param red red color component in [0, 1]
     * @param green green color component in [0, 1]
     * @param blue blue color component in [0, 1]
     * @param bodyAlpha base alpha of dome body membrane in [0, 1]
     * @param rimAlpha peak alpha of knife-edge outer rim in [0, 1]
     */
    public void generateMesh(double rc, double epsilon, double length, double rimWidth,
                             int rings, int sectors,
                             float red, float green, float blue,
                             float bodyAlpha, float rimAlpha) {
        if (!Double.isFinite(rc) || rc <= 0.0 || rc > MAX_SUPPORTED_GEOMETRY_DIMENSION || !Float.isFinite((float) rc)) {
            throw new IllegalArgumentException("rc must be > 0 and <= " + MAX_SUPPORTED_GEOMETRY_DIMENSION + ", got: " + rc);
        }
        if (!Double.isFinite(epsilon) || epsilon < 0.0) {
            throw new IllegalArgumentException("epsilon must be >= 0 and finite, got: " + epsilon);
        }
        if (!Double.isFinite(length) || length <= 0.0 || length > MAX_SUPPORTED_GEOMETRY_DIMENSION || !Float.isFinite((float) length)) {
            throw new IllegalArgumentException("length must be > 0 and <= " + MAX_SUPPORTED_GEOMETRY_DIMENSION + ", got: " + length);
        }
        if (!Double.isFinite(rimWidth) || rimWidth < 0.0 || rimWidth > length) {
            throw new IllegalArgumentException("rimWidth must be in [0, length], got: " + rimWidth);
        }
        if (rings < 2 || rings > maxRings) {
            throw new IllegalArgumentException("rings must be in [2, " + maxRings + "], got: " + rings);
        }
        if (sectors < 3 || sectors > maxSectors) {
            throw new IllegalArgumentException("sectors must be in [3, " + maxSectors + "], got: " + sectors);
        }

        // Ellipsoid flaring bound check
        if (epsilon < 1.0) {
            double maxL = rc / (1.0 - epsilon * epsilon);
            if (length > maxL + 1e-9) {
                throw new IllegalArgumentException("length " + length + " exceeds max flaring length " + maxL);
            }
        }

        // Validate maximum derived float radius is finite and within range
        double maxRadius = QuadricProfileMath.radiusAt(length, rc, epsilon);
        if (!Double.isFinite(maxRadius) || !Float.isFinite((float) maxRadius) || maxRadius > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("Maximum derived radius exceeds supported float range: " + maxRadius);
        }

        if (!Float.isFinite(red) || !Float.isFinite(green) || !Float.isFinite(blue) ||
            !Float.isFinite(bodyAlpha) || !Float.isFinite(rimAlpha)) {
            throw new IllegalArgumentException("Color parameters must be finite");
        }

        // Reset writer buffer limits to full capacity
        this.rawBuffer.clear();

        byte rByte = (byte) Math.round(clamp01(red) * 255.0f);
        byte gByte = (byte) Math.round(clamp01(green) * 255.0f);
        byte bByte = (byte) Math.round(clamp01(blue) * 255.0f);

        // 1. Apex vertex (index 0) at (0, 0, 0)
        rawBuffer.putFloat(0, 0.0f);
        rawBuffer.putFloat(4, 0.0f);
        rawBuffer.putFloat(8, 0.0f);
        rawBuffer.put(12, rByte);
        rawBuffer.put(13, gByte);
        rawBuffer.put(14, bByte);
        rawBuffer.put(15, (byte) Math.round(clamp01(bodyAlpha) * 255.0f));

        double angleStep = (2.0 * Math.PI) / (double) sectors;

        // Partition rings into body zone [0, zBoundary] and rim zone [zBoundary, length]
        // to guarantee a ring is placed EXACTLY at zBoundary, making rim width invariant to tessellation.
        double zBoundary = length - rimWidth;
        int nRim;
        int nBody;

        if (rimWidth <= 1e-6) {
            nRim = 0;
            nBody = rings;
        } else if (rimWidth >= length - 1e-6) {
            nRim = rings;
            nBody = 0;
        } else {
            double rimRatio = rimWidth / length;
            nRim = (int) Math.round((double) rings * rimRatio);
            if (nRim < 1) nRim = 1;
            if (nRim > rings - 1) nRim = rings - 1;
            nBody = rings - nRim;
        }

        int vertIndex = 1;

        // 2a. Body rings (1 .. nBody)
        for (int i = 1; i <= nBody; i++) {
            double z = ((double) i / (double) nBody) * zBoundary;
            double r = QuadricProfileMath.radiusAt(z, rc, epsilon);
            byte aByte = (byte) Math.round(clamp01(bodyAlpha) * 255.0f);

            for (int j = 0; j < sectors; j++) {
                double theta = (double) j * angleStep;
                float x = (float) (r * Math.cos(theta));
                float y = (float) (r * Math.sin(theta));
                float zF = (float) z;

                int offset = vertIndex * BYTES_PER_VERTEX;
                rawBuffer.putFloat(offset, x);
                rawBuffer.putFloat(offset + 4, y);
                rawBuffer.putFloat(offset + 8, zF);
                rawBuffer.put(offset + 12, rByte);
                rawBuffer.put(offset + 13, gByte);
                rawBuffer.put(offset + 14, bByte);
                rawBuffer.put(offset + 15, aByte);

                vertIndex++;
            }
        }

        // 2b. Rim rings (1 .. nRim)
        for (int k = 1; k <= nRim; k++) {
            double u = (double) k / (double) nRim;
            double z = (nBody == 0) ? (u * length) : (zBoundary + u * rimWidth);
            double r = QuadricProfileMath.radiusAt(z, rc, epsilon);
            float alpha = (float) (bodyAlpha + u * (rimAlpha - bodyAlpha));
            byte aByte = (byte) Math.round(clamp01(alpha) * 255.0f);

            for (int j = 0; j < sectors; j++) {
                double theta = (double) j * angleStep;
                float x = (float) (r * Math.cos(theta));
                float y = (float) (r * Math.sin(theta));
                float zF = (float) z;

                int offset = vertIndex * BYTES_PER_VERTEX;
                rawBuffer.putFloat(offset, x);
                rawBuffer.putFloat(offset + 4, y);
                rawBuffer.putFloat(offset + 8, zF);
                rawBuffer.put(offset + 12, rByte);
                rawBuffer.put(offset + 13, gByte);
                rawBuffer.put(offset + 14, bByte);
                rawBuffer.put(offset + 15, aByte);

                vertIndex++;
            }
        }

        this.currentVertexCount = vertIndex;

        // 3. Triangle Index Generation
        int out = 0;

        // Apex Fan (ring 0 to 1): T_apex = (A, V_{1, j+1}, V_{1, j})
        for (int j = 0; j < sectors; j++) {
            int jNext = (j + 1) % sectors;
            indices[out++] = 0;             // Apex A
            indices[out++] = 1 + jNext;     // V_{1, j+1}
            indices[out++] = 1 + j;         // V_{1, j}
        }

        // Body Quads (ring i to i+1): T1 = (V_{i,j}, V_{i+1,j+1}, V_{i+1,j}), T2 = (V_{i,j}, V_{i,j+1}, V_{i+1,j+1})
        for (int i = 1; i < rings; i++) {
            int ringCurrentOffset = 1 + (i - 1) * sectors;
            int ringNextOffset = 1 + i * sectors;

            for (int j = 0; j < sectors; j++) {
                int jNext = (j + 1) % sectors;

                int v_i_j = ringCurrentOffset + j;
                int v_i_jNext = ringCurrentOffset + jNext;
                int v_iNext_j = ringNextOffset + j;
                int v_iNext_jNext = ringNextOffset + jNext;

                // Triangle 1
                indices[out++] = v_i_j;
                indices[out++] = v_iNext_jNext;
                indices[out++] = v_iNext_j;

                // Triangle 2
                indices[out++] = v_i_j;
                indices[out++] = v_i_jNext;
                indices[out++] = v_iNext_jNext;
            }
        }

        this.currentTriangleCount = out / 3;

        // Update read view to expose strictly active bytes
        int activeBytes = this.currentVertexCount * BYTES_PER_VERTEX;
        this.readView.position(0);
        this.readView.limit(activeBytes);
    }

    private static float clamp01(float val) {
        if (val < 0.0f) return 0.0f;
        if (val > 1.0f) return 1.0f;
        return val;
    }

    /**
     * Returns a borrowed read-only view of the vertex buffer whose position is 0
     * and limit is exactly the active byte range (vertexCount * 16).
     * Reuses a single pre-allocated view with zero heap allocations.
     */
    public ByteBuffer getByteBuffer() {
        int activeBytes = currentVertexCount * BYTES_PER_VERTEX;
        readView.position(0);
        readView.limit(activeBytes);
        return readView;
    }

    public int[] getIndexArray() {
        return indices;
    }

    public int getVertexCount() {
        return currentVertexCount;
    }

    public int getTriangleCount() {
        return currentTriangleCount;
    }

    public int getIndexCount() {
        return currentTriangleCount * 3;
    }

    public int getMaxRings() {
        return maxRings;
    }

    public int getMaxSectors() {
        return maxSectors;
    }

    public int getMaxVertices() {
        return maxVertices;
    }

    public int getMaxTriangles() {
        return maxTriangles;
    }
}
