package dev.archetype.vfx.core.compute;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Standard memory layout definitions and alignment rules for GPU Compute Shader Storage Buffer Objects (SSBO).
 * <p>
 * Follows the OpenGL / Vulkan {@code std430} layout specification:
 * <ul>
 *   <li>Scalars (float, int): 4 bytes, aligned to 4 bytes.</li>
 *   <li>vec2 / ivec2: 8 bytes, aligned to 8 bytes.</li>
 *   <li>vec3 / vec4: 16 bytes, aligned to 16 bytes (in std430 arrays, vec3 has 16-byte stride).</li>
 *   <li>ivec4: 16 bytes, aligned to 16 bytes.</li>
 *   <li>Structures: aligned to the largest base alignment of their members (typically 16 bytes).</li>
 * </ul>
 */
public final class ComputeBufferLayout {

    public static final int ALIGNMENT_SCALAR = 4;
    public static final int ALIGNMENT_VEC2   = 8;
    public static final int ALIGNMENT_VEC4   = 16;
    public static final int STRIDE_VEC4      = 16;

    private ComputeBufferLayout() {}

    /**
     * Rounds up offset to the required power-of-two alignment.
     */
    public static int align(int offset, int alignment) {
        return (offset + alignment - 1) & ~(alignment - 1);
    }

    /**
     * Allocates a native direct ByteBuffer with native byte order.
     */
    public static ByteBuffer allocateDirectBuffer(int capacityBytes) {
        if (capacityBytes <= 0) {
            throw new IllegalArgumentException("Capacity must be positive: " + capacityBytes);
        }
        return ByteBuffer.allocateDirect(capacityBytes).order(ByteOrder.nativeOrder());
    }

    static void checkCopy(ByteBuffer source, ByteBuffer target, int bytes) {
        if (bytes < 0 || source.limit() < bytes || target.capacity() < bytes || target.isReadOnly()) {
            throw new IllegalArgumentException("Invalid compute buffer range");
        }
    }

    static void copy(ByteBuffer source, ByteBuffer target, int bytes) {
        target.clear();
        // Bulk absolute copy leaves source positions intact and allocates no duplicate views.
        target.put(0, source, 0, bytes);
        target.limit(bytes);
    }
}
