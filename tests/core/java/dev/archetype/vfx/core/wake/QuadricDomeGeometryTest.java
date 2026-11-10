package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Gate B Test Suite: QuadricDomeGeometry & 16-Byte POSITION_COLOR Mesh Generation.
 * Enforces:
 * 1. Strict parameter domain and capacity bounds validation.
 * 2. Independent implicit surface verification F(x,y,z) ≈ 0 for sphere, paraboloid, and hyperboloid.
 * 3. Triangle non-degeneracy (area > 0), valid index bounds, and face normal alignment with grad(F).
 * 4. Exact 16-byte layout and byte-level RGBA order (offsets 12=R, 13=G, 14=B, 15=A).
 * 5. Physical rimWidth attribute gradient invariant to ring tessellation.
 * 6. Zero heap allocations during hot-path mesh generation on pre-allocated buffers.
 */
public class QuadricDomeGeometryTest {

    @Test
    @DisplayName("Parameter domain validation: rejects non-finite, negative, or flaring-exceeding lengths")
    void testParameterDomainValidation() {
        var buffer = new QuadricDomeMeshBuffer(16, 32);

        // rc <= 0, non-finite
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(0.0, 1.0, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(-1.0, 1.0, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(Double.NaN, 1.0, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));

        // epsilon < 0, non-finite
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, -0.5, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, Double.POSITIVE_INFINITY, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));

        // length <= 0, non-finite
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 0.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, -2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));

        // rimWidth < 0 or rimWidth > length
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 2.0, -0.1, 8, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 2.0, 2.5, 8, 16, 1, 1, 1, 0.2f, 1.0f));

        // rings < 2, sectors < 3
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 2.0, 0.4, 1, 16, 1, 1, 1, 0.2f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 2.0, 0.4, 8, 2, 1, 1, 1, 0.2f, 1.0f));

        // Ellipsoid (epsilon < 1): length > Rc / (1 - eps^2) must be rejected
        double rc = 1.5;
        double eps = 0.5; // L_max = 1.5 / (1 - 0.25) = 2.0
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(rc, eps, 2.5, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f));

        // Capacity overflow check: requesting rings/sectors beyond pre-allocated capacity
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(rc, 1.0, 2.0, 0.4, 32, 64, 1, 1, 1, 0.2f, 1.0f));
    }

    @Test
    @DisplayName("Implicit quadric surface F(x,y,z) ≈ 0 holds for sphere, paraboloid, and hyperboloid")
    void testImplicitQuadricSurfaceVerification() {
        var buffer = new QuadricDomeMeshBuffer(16, 32);

        // Test Sphere (eps=0), Paraboloid (eps=1), Hyperboloid (eps=1.5)
        double[][] configs = {
                {1.5, 0.0, 1.2},   // Sphere
                {1.2, 1.0, 2.5},   // Paraboloid
                {1.0, 1.5, 3.0}    // Hyperboloid
        };

        for (double[] cfg : configs) {
            double rc = cfg[0];
            double eps = cfg[1];
            double len = cfg[2];

            buffer.generateMesh(rc, eps, len, 0.3, 8, 16, 1.0f, 1.0f, 1.0f, 0.2f, 1.0f);
            int vertCount = buffer.getVertexCount();
            ByteBuffer bb = buffer.getByteBuffer();

            for (int v = 0; v < vertCount; v++) {
                int offset = v * 16;
                float x = bb.getFloat(offset);
                float y = bb.getFloat(offset + 4);
                float z = bb.getFloat(offset + 8);

                // Quadric implicit function: F(x, y, z) = x^2 + y^2 - 2 * Rc * z + (1 - eps^2) * z^2
                double fVal = x * x + y * y - 2.0 * rc * z + (1.0 - eps * eps) * z * z;
                assertEquals(0.0, fVal, 1e-4, "Vertex (" + x + "," + y + "," + z + ") must satisfy F=0 within tolerance");
            }
        }
    }

    @Test
    @DisplayName("Triangle topology: valid index bounds, non-zero area, and face normals strictly aligned with grad(F)")
    void testTriangleTopologyAndWinding() {
        var buffer = new QuadricDomeMeshBuffer(16, 32);
        double rc = 1.2;
        double eps = 1.0;
        double length = 2.0;
        int rings = 6;
        int sectors = 12;

        buffer.generateMesh(rc, eps, length, 0.4, rings, sectors, 1.0f, 1.0f, 1.0f, 0.2f, 1.0f);

        int vertCount = buffer.getVertexCount();
        int triCount = buffer.getTriangleCount();
        int[] indices = buffer.getIndexArray();
        ByteBuffer bb = buffer.getByteBuffer();

        assertEquals(1 + rings * sectors, vertCount);
        assertEquals(sectors + (rings - 1) * sectors * 2, triCount);

        double[] normalScratch = new double[3];

        for (int t = 0; t < triCount; t++) {
            int i0 = indices[t * 3];
            int i1 = indices[t * 3 + 1];
            int i2 = indices[t * 3 + 2];

            // 1. Index bounds check
            assertTrue(i0 >= 0 && i0 < vertCount, "Index i0 out of bounds");
            assertTrue(i1 >= 0 && i1 < vertCount, "Index i1 out of bounds");
            assertTrue(i2 >= 0 && i2 < vertCount, "Index i2 out of bounds");

            // 2. Vertex coordinates
            float x0 = bb.getFloat(i0 * 16), y0 = bb.getFloat(i0 * 16 + 4), z0 = bb.getFloat(i0 * 16 + 8);
            float x1 = bb.getFloat(i1 * 16), y1 = bb.getFloat(i1 * 16 + 4), z1 = bb.getFloat(i1 * 16 + 8);
            float x2 = bb.getFloat(i2 * 16), y2 = bb.getFloat(i2 * 16 + 4), z2 = bb.getFloat(i2 * 16 + 8);

            // Edge vectors
            double e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
            double e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;

            // Face normal via cross product: N = e1 x e2
            double nx = e1y * e2z - e1z * e2y;
            double ny = e1z * e2x - e1x * e2z;
            double nz = e1x * e2y - e1y * e2x;

            // 3. Triangle non-degeneracy
            double areaTwice = Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertTrue(areaTwice > 1e-6, "Triangle " + t + " must be non-degenerate with area > 0");

            // 4. Centroid
            double cx = (x0 + x1 + x2) / 3.0;
            double cy = (y0 + y1 + y2) / 3.0;
            double cz = (z0 + z1 + z2) / 3.0;

            // Analytical implicit gradient at centroid
            QuadricProfileMath.calculateNormal(cx, cy, cz, rc, eps, normalScratch);

            // 5. Winding alignment: Face normal must point in the same outward hemisphere as grad(F)
            double dot = nx * normalScratch[0] + ny * normalScratch[1] + nz * normalScratch[2];
            assertTrue(dot > 0.0, "Face normal of triangle " + t + " must align with grad(F), dot: " + dot);
        }
    }

    @Test
    @DisplayName("Exact 16-byte layout: Position (float3 at 0..11) and RGBA bytes (offsets 12=R, 13=G, 14=B, 15=A)")
    void testExactByteLayoutAndEndianness() {
        var buffer = new QuadricDomeMeshBuffer(8, 16);
        float r = 0.8f, g = 0.4f, b = 0.2f, bodyAlpha = 0.15f, rimAlpha = 0.95f;

        buffer.generateMesh(1.5, 1.0, 2.0, 0.4, 4, 8, r, g, b, bodyAlpha, rimAlpha);

        ByteBuffer bb = buffer.getByteBuffer();
        int vertCount = buffer.getVertexCount();

        // Check Apex vertex (index 0)
        assertEquals(0.0f, bb.getFloat(0), 1e-6f);
        assertEquals(0.0f, bb.getFloat(4), 1e-6f);
        assertEquals(0.0f, bb.getFloat(8), 1e-6f);

        // Check color bytes at Apex (offsets 12, 13, 14, 15)
        int apexR = Byte.toUnsignedInt(bb.get(12));
        int apexG = Byte.toUnsignedInt(bb.get(13));
        int apexB = Byte.toUnsignedInt(bb.get(14));
        int apexA = Byte.toUnsignedInt(bb.get(15));

        assertEquals(Math.round(r * 255.0f), apexR);
        assertEquals(Math.round(g * 255.0f), apexG);
        assertEquals(Math.round(b * 255.0f), apexB);
        assertEquals(Math.round(bodyAlpha * 255.0f), apexA);

        // Check Rim vertex at last ring
        int lastVert = vertCount - 1;
        int rimOffset = lastVert * 16;
        int rimR = Byte.toUnsignedInt(bb.get(rimOffset + 12));
        int rimG = Byte.toUnsignedInt(bb.get(rimOffset + 13));
        int rimB = Byte.toUnsignedInt(bb.get(rimOffset + 14));
        int rimA = Byte.toUnsignedInt(bb.get(rimOffset + 15));

        assertEquals(Math.round(r * 255.0f), rimR);
        assertEquals(Math.round(g * 255.0f), rimG);
        assertEquals(Math.round(b * 255.0f), rimB);
        assertEquals(Math.round(rimAlpha * 255.0f), rimA);
    }

    @Test
    @DisplayName("Rim width tessellation invariance: physical rim region width is consistent across ring counts")
    void testRimWidthTessellationInvariance() {
        var bufferLow = new QuadricDomeMeshBuffer(16, 16);
        var bufferHigh = new QuadricDomeMeshBuffer(16, 16);

        double length = 2.0;
        double rimWidth = 0.5; // Rim region occupies z in [1.5, 2.0]
        float bodyAlpha = 0.1f;
        float rimAlpha = 1.0f;

        // 4 rings vs 12 rings
        bufferLow.generateMesh(1.5, 1.0, length, rimWidth, 4, 8, 1, 1, 1, bodyAlpha, rimAlpha);
        bufferHigh.generateMesh(1.5, 1.0, length, rimWidth, 12, 8, 1, 1, 1, bodyAlpha, rimAlpha);

        // In both buffers:
        // Any vertex with z < (length - rimWidth) must have alpha close to bodyAlpha
        // Any vertex at z = length must have alpha equal to rimAlpha
        ByteBuffer bbLow = bufferLow.getByteBuffer();
        for (int v = 0; v < bufferLow.getVertexCount(); v++) {
            float z = bbLow.getFloat(v * 16 + 8);
            float a = Byte.toUnsignedInt(bbLow.get(v * 16 + 15)) / 255.0f;
            if (z < (length - rimWidth) - 1e-3) {
                assertEquals(bodyAlpha, a, 0.05f, "Vertex at z=" + z + " before rim zone must have body alpha");
            } else if (Math.abs(z - length) < 1e-3) {
                assertEquals(rimAlpha, a, 0.05f, "Vertex at rim edge must have rim alpha");
            }
        }

        ByteBuffer bbHigh = bufferHigh.getByteBuffer();
        for (int v = 0; v < bufferHigh.getVertexCount(); v++) {
            float z = bbHigh.getFloat(v * 16 + 8);
            float a = Byte.toUnsignedInt(bbHigh.get(v * 16 + 15)) / 255.0f;
            if (z < (length - rimWidth) - 1e-3) {
                assertEquals(bodyAlpha, a, 0.05f, "Vertex at z=" + z + " before rim zone must have body alpha");
            } else if (Math.abs(z - length) < 1e-3) {
                assertEquals(rimAlpha, a, 0.05f, "Vertex at rim edge must have rim alpha");
            }
        }
    }

    @Test
    @DisplayName("Non-aligned rim width tessellation invariance: body alpha remains exact across different ring tessellations")
    void testNonAlignedRimWidthTessellationInvariance() {
        var low = new QuadricDomeMeshBuffer(16, 32);
        var high = new QuadricDomeMeshBuffer(16, 32);
        double length = 2.0;
        double rimWidth = 0.3; // Boundary at z = 1.7
        float bodyAlpha = 0.1f;
        float rimAlpha = 1.0f;

        low.generateMesh(1.5, 1.0, length, rimWidth, 4, 8, 1, 1, 1, bodyAlpha, rimAlpha);
        high.generateMesh(1.5, 1.0, length, rimWidth, 12, 8, 1, 1, 1, bodyAlpha, rimAlpha);

        // All vertices in body zone (z <= 1.7) must have alpha equal to bodyAlpha
        ByteBuffer lowBuf = low.getByteBuffer();
        for (int v = 0; v < low.getVertexCount(); v++) {
            float z = lowBuf.getFloat(v * 16 + 8);
            float a = Byte.toUnsignedInt(lowBuf.get(v * 16 + 15)) / 255.0f;
            if (z <= (float) (length - rimWidth) + 1e-5f) {
                assertEquals(bodyAlpha, a, 0.01f, "Low-res vertex at z=" + z + " must have bodyAlpha");
            }
        }

        ByteBuffer highBuf = high.getByteBuffer();
        for (int v = 0; v < high.getVertexCount(); v++) {
            float z = highBuf.getFloat(v * 16 + 8);
            float a = Byte.toUnsignedInt(highBuf.get(v * 16 + 15)) / 255.0f;
            if (z <= (float) (length - rimWidth) + 1e-5f) {
                assertEquals(bodyAlpha, a, 0.01f, "High-res vertex at z=" + z + " must have bodyAlpha");
            }
        }
    }

    @Test
    @DisplayName("Active buffer limits and regeneration after external limit modification")
    void testActiveBufferLimitsAndRegenerationIsolation() {
        var buffer = new QuadricDomeMeshBuffer(16, 32);
        buffer.generateMesh(1.5, 1.0, 2.0, 0.3, 4, 8, 1, 1, 1, 0.1f, 1.0f);

        int activeBytes = buffer.getVertexCount() * QuadricDomeMeshBuffer.BYTES_PER_VERTEX;
        ByteBuffer readView = buffer.getByteBuffer();

        assertEquals(0, readView.position());
        assertEquals(activeBytes, readView.limit());
        assertEquals(activeBytes, readView.remaining());

        // Simulate consumer or render pipeline setting limit on the buffer
        readView.limit(activeBytes);

        // Next generation with higher ring/sector counts must succeed without IndexOutOfBoundsException
        assertDoesNotThrow(() -> buffer.generateMesh(1.5, 1.0, 2.0, 0.3, 8, 16, 1, 1, 1, 0.1f, 1.0f));
        int nextActiveBytes = buffer.getVertexCount() * QuadricDomeMeshBuffer.BYTES_PER_VERTEX;
        assertTrue(nextActiveBytes > activeBytes);
        assertEquals(nextActiveBytes, buffer.getByteBuffer().remaining());
    }

    @Test
    @DisplayName("Float range validation: rejects extreme finite dimensions exceeding float32 representability")
    void testFloatRangeValidation() {
        var buffer = new QuadricDomeMeshBuffer(8, 16);

        // Extreme length (e.g. 1e40)
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 1e40, 0.3, 4, 8, 1, 1, 1, 0.1f, 1.0f));

        // Dimension > MAX_SUPPORTED_GEOMETRY_DIMENSION
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(20_000.0, 1.0, 2.0, 0.3, 4, 8, 1, 1, 1, 0.1f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> buffer.generateMesh(1.0, 1.0, 20_000.0, 0.3, 4, 8, 1, 1, 1, 0.1f, 1.0f));
    }

    @Test
    @DisplayName("Zero-allocation in mesh generation hot path on pre-allocated buffer")
    void testZeroAllocationInMeshGenerationHotPath() {
        var buffer = new QuadricDomeMeshBuffer(16, 32);

        // Warm up coordinator buffers and JIT in steady state
        for (int i = 0; i < 20_000; i++) {
            buffer.generateMesh(1.5, 1.0, 2.0, 0.4, 8, 16, 1.0f, 0.8f, 0.5f, 0.15f, 0.95f);
        }

        ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        if (!(mxBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();

        for (int i = 0; i < 1000; i++) {
            buffer.generateMesh(1.5, 1.0, 2.0, 0.4, 8, 16, 1.0f, 0.8f, 0.5f, 0.15f, 0.95f);
        }

        long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(beforeBytes >= 0L, "Allocation counter returned no reading");
        long allocated = afterBytes - beforeBytes;

        assertEquals(0L, allocated, "Mesh generation on pre-allocated buffer must allocate 0 bytes, but allocated: " + allocated);
    }
}
