package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises {@link VfxBufferSource} against real native memory through the public
 * {@link ByteBufferBuilder} API. No GL context and no reflection are involved.
 */
class VfxBufferSourceTest {
    private static final int STALE_MARKER = 0x11111111;
    private static final int HEALTHY_MARKER = 0x600DF00D;
    private static final int SECOND_HEALTHY_MARKER = 0x0BADF00D;
    private static final int CONTROL_MARKER = 0x22222222;
    private static final int ORDINARY_MARKER = 0x33333333;

    private static final class TestSource extends VfxBufferSource {
        TestSource(int capacity) {
            super(capacity);
        }

        void putInt(int value) {
            MemoryUtil.memPutInt(sharedBuffer.reserve(Integer.BYTES), value);
        }

        ByteBufferBuilder.Result publish() {
            return sharedBuffer.build();
        }

        /** Returns the first unpublished int, consuming any pending tail through the public API. */
        Integer pendingInt() {
            ByteBufferBuilder.Result pending = sharedBuffer.build();
            if (pending == null) {
                return null;
            }
            try {
                return readInt(pending);
            } finally {
                pending.close();
            }
        }
    }

    /** Ordinary borrowed subclass: it is not a VfxBufferSource and must never be touched. */
    private static final class OrdinaryControl extends MultiBufferSource.BufferSource {
        private final ByteBufferBuilder nativeBuffer;
        int closeCalls;
        int discardCalls;

        OrdinaryControl(int capacity) {
            this(new ByteBufferBuilder(capacity));
        }

        private OrdinaryControl(ByteBufferBuilder nativeBuffer) {
            super(nativeBuffer, new LinkedHashMap<>());
            this.nativeBuffer = nativeBuffer;
        }

        void putInt(int value) {
            MemoryUtil.memPutInt(sharedBuffer.reserve(Integer.BYTES), value);
        }

        ByteBufferBuilder.Result publish() {
            return sharedBuffer.build();
        }

        Integer pendingInt() {
            ByteBufferBuilder.Result pending = sharedBuffer.build();
            if (pending == null) {
                return null;
            }
            try {
                return readInt(pending);
            } finally {
                pending.close();
            }
        }

        void discardPending() {
            discardCalls++;
        }

        void close() {
            closeCalls++;
            nativeBuffer.close();
        }
    }

    private static final class ThrowingRuntimeSource extends VfxBufferSource {
        private final RuntimeException failure;

        ThrowingRuntimeSource(RuntimeException failure) {
            super(1024);
            this.failure = failure;
        }

        @Override
        public void discardPending() {
            throw failure;
        }
    }

    private static final class InjectedCleanupError extends Error {
        private static final long serialVersionUID = 1L;

        InjectedCleanupError(String message) {
            super(message);
        }
    }

    private static final class ThrowingErrorSource extends VfxBufferSource {
        private final Error failure;

        ThrowingErrorSource(Error failure) {
            super(1024);
            this.failure = failure;
        }

        @Override
        public void discardPending() {
            throw failure;
        }
    }

    private static int readInt(ByteBufferBuilder.Result result) {
        ByteBuffer buffer = result.byteBuffer().order(ByteOrder.nativeOrder());
        return buffer.getInt(0);
    }

    @Test
    void discardConsumesUnpublishedRawMarkerAndLeavesExactNextMarker() {
        try (TestSource source = new TestSource(4096)) {
            source.putInt(STALE_MARKER);

            source.discardPending();

            assertNull(source.pendingInt(),
                    "an unpublished raw tail must be consumed; clear/discard alone leaves it behind");
            source.putInt(HEALTHY_MARKER);
            assertEquals(Integer.valueOf(HEALTHY_MARKER), source.pendingInt(),
                    "the next healthy marker must be the exact value, not a stale prefix");

            source.discardPending();
            source.putInt(SECOND_HEALTHY_MARKER);
            assertEquals(Integer.valueOf(SECOND_HEALTHY_MARKER), source.pendingInt(),
                    "repeated discard must not leave the previous marker as a prefix");
        }
    }

    @Test
    void discardInvalidatesPublishedResultAndRemovesUnpublishedTail() {
        try (TestSource source = new TestSource(4096)) {
            source.putInt(STALE_MARKER);
            ByteBufferBuilder.Result published = source.publish();
            assertNotNull(published, "the first marker must be published");
            assertEquals(STALE_MARKER, readInt(published));
            source.putInt(SECOND_HEALTHY_MARKER);

            source.discardPending();

            assertThrows(IllegalStateException.class, published::byteBuffer,
                    "an outstanding published result owned by this source must be invalidated");
            published.close();
            assertNull(source.pendingInt(), "the unpublished tail must be gone");
            source.putInt(HEALTHY_MARKER);
            assertEquals(Integer.valueOf(HEALTHY_MARKER), source.pendingInt(),
                    "a published result must not be inferred clean from builder-map counts");
        }
    }

    @Test
    void independentOwnerAndOrdinaryBorrowedSourceAreUntouched() {
        IllegalStateException primary = new IllegalStateException("primary render failure");
        try (TestSource owned = new TestSource(4096);
             TestSource independent = new TestSource(4096)) {
            independent.putInt(CONTROL_MARKER);
            ByteBufferBuilder.Result independentResult = independent.publish();
            assertNotNull(independentResult);
            assertEquals(CONTROL_MARKER, readInt(independentResult));

            OrdinaryControl ordinary = new OrdinaryControl(4096);
            try {
                ordinary.putInt(ORDINARY_MARKER);
                ByteBufferBuilder.Result ordinaryResult = ordinary.publish();
                assertNotNull(ordinaryResult);
                assertEquals(ORDINARY_MARKER, readInt(ordinaryResult));
                ordinary.putInt(SECOND_HEALTHY_MARKER);   // unpublished tail that nobody may consume

                owned.putInt(STALE_MARKER);
                VfxBufferSource.discardAfterFailure(owned, primary);
                assertNull(owned.pendingInt());

                VfxBufferSource.discardAfterFailure(ordinary, primary);

                assertEquals(0, ordinary.closeCalls,
                        "an ordinary borrowed BufferSource must not be closed");
                assertEquals(0, ordinary.discardCalls,
                        "an ordinary borrowed BufferSource must not be discarded");
                assertEquals(CONTROL_MARKER, readInt(independentResult),
                        "another owner's published native marker must remain unchanged");
                assertEquals(ORDINARY_MARKER, readInt(ordinaryResult),
                        "an ordinary borrowed source's native marker must remain valid");
                assertEquals(Integer.valueOf(SECOND_HEALTHY_MARKER), ordinary.pendingInt(),
                        "an ordinary borrowed source's unpublished tail must remain untouched");
                assertArrayEquals(new Throwable[0], primary.getSuppressed());
                ordinaryResult.close();
            } finally {
                ordinary.close();
            }
            independentResult.close();
        }
    }

    @Test
    void abortFailuresAttachInOrderWithoutWrappingOrSelfSuppression() {
        IllegalStateException primary = new IllegalStateException("primary render failure");
        RuntimeException runtimeFailure = new IllegalArgumentException("cleanup runtime failure");
        InjectedCleanupError cleanupError = new InjectedCleanupError("cleanup error failure");
        IllegalStateException selfFailure = new IllegalStateException("primary must not self-suppress");

        try (ThrowingRuntimeSource runtimeSource = new ThrowingRuntimeSource(runtimeFailure);
             ThrowingErrorSource errorSource = new ThrowingErrorSource(cleanupError);
             ThrowingRuntimeSource selfSource = new ThrowingRuntimeSource(selfFailure)) {
            VfxBufferSource.discardAfterFailure(runtimeSource, primary);
            VfxBufferSource.discardAfterFailure(errorSource, primary);
            assertArrayEquals(new Throwable[]{runtimeFailure, cleanupError}, primary.getSuppressed(),
                    "secondary RuntimeException and Error must attach in encounter order");

            VfxBufferSource.discardAfterFailure(selfSource, selfFailure);
            assertEquals(0, selfFailure.getSuppressed().length,
                    "the original must never be added as its own suppressed failure");
            assertArrayEquals(new Throwable[]{runtimeFailure, cleanupError},
                    primary.getSuppressed(), "the helper must not wrap or replace the original");
        }
    }

    @Test
    void closeIsIdempotentAndRefusesUseAfterwards() {
        assertThrows(IllegalArgumentException.class, () -> new VfxBufferSource(0));
        assertThrows(IllegalArgumentException.class, () -> new VfxBufferSource(-1));

        VfxBufferSource source = new TestSource(1024);
        ((TestSource) source).putInt(STALE_MARKER);
        source.close();
        assertTrue(source.isClosed());
        source.close();
        assertTrue(source.isClosed(), "a second close must remain a safe no-op");
        assertThrows(IllegalStateException.class, source::discardPending);
        // getBuffer refuses before it ever dereferences its argument.
        assertThrows(IllegalStateException.class, () -> source.getBuffer(null));
    }
}
