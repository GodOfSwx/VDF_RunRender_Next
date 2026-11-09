package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

import java.util.LinkedHashMap;

/**
 * Runtime-owned {@link MultiBufferSource.BufferSource} for VFX geometry.
 *
 * <p>It owns exactly one {@link ByteBufferBuilder} and has no fixed per-type buffers, so it never
 * looks up Minecraft's global buffer source and never shares native memory with another owner.
 * Construction performs no GL work. Instances are thread-confined: the caller must confine every
 * method, including {@link #discardPending()} and {@link #close()}, to the render thread.
 *
 * <p>Pending bytes are unpublished raw bytes, not validated geometry: {@code BufferBuilder.build()}
 * is deliberately not used here because it validates missing vertex attributes and may leave the
 * incomplete tail behind. {@link com.mojang.blaze3d.vertex.ByteBufferBuilder#discard()} alone only
 * acts after a result has been published, so raw tail consumption goes through the public
 * {@link com.mojang.blaze3d.vertex.ByteBufferBuilder#build()} and closes that result.
 */
public class VfxBufferSource extends MultiBufferSource.BufferSource implements AutoCloseable {
    private final ByteBufferBuilder ownedNative;
    private boolean closed;

    /**
     * @param capacity initial native capacity in bytes; must be positive
     */
    public VfxBufferSource(int capacity) {
        this(new ByteBufferBuilder(requirePositiveCapacity(capacity)));
    }

    private VfxBufferSource(ByteBufferBuilder ownedNative) {
        super(ownedNative, new LinkedHashMap<>());
        this.ownedNative = ownedNative;
    }

    private static int requirePositiveCapacity(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        return capacity;
    }

    /**
     * Drops this owner's Java builder references and all raw pending bytes without drawing.
     *
     * <p>Any unpublished tail is materialised with
     * {@link com.mojang.blaze3d.vertex.ByteBufferBuilder#build()} and closed,
     * then remaining published results are discarded so their views are invalidated. A
     * {@code build()} result allocation is allowed on this failure path; this is not a
     * zero-allocation cleanup.
     *
     * @throws IllegalStateException if this owner is already closed
     */
    public void discardPending() {
        ensureOpen();
        try {
            ByteBufferBuilder.Result pending = ownedNative.build();
            if (pending != null) {
                pending.close();
            }
            ownedNative.discard();
        } finally {
            startedBuilders.clear();
            lastSharedType = null;
        }
    }

    @Override
    public VertexConsumer getBuffer(RenderType renderType) {
        ensureOpen();
        return super.getBuffer(renderType);
    }

    /**
     * Closes only this owner's native builder. Safe to call more than once; later calls are no-ops.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            ownedNative.close();
        } finally {
            startedBuilders.clear();
            lastSharedType = null;
        }
    }

    boolean isClosed() {
        return closed;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("VfxBufferSource has been closed");
        }
    }

    /**
     * Discards this owner's pending bytes after a render failure and attaches cleanup failures to
     * {@code primary} in encounter order. This method never throws or wraps {@code primary}; the
     * caller is expected to throw the original failure afterwards. A source that is not a
     * {@link VfxBufferSource} is borrowed and is left completely untouched.
     */
    static void discardAfterFailure(MultiBufferSource.BufferSource source, Throwable primary) {
        if (!(source instanceof VfxBufferSource owned)) {
            return;
        }
        try {
            owned.discardPending();
        } catch (RuntimeException | Error cleanupFailure) {
            if (cleanupFailure != primary) {
                primary.addSuppressed(cleanupFailure);
            }
        }
    }
}
