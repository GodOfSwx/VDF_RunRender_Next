package dev.vdfrunrender.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The gameplay channel carries only a transition enum; no target, position, tick or damage. */
class SweepPayloadsTest {
    @Test
    void everyActionRoundTripsAndConsumesTheWholeBuffer() {
        for (SweepPayloads.Action action : SweepPayloads.Action.values()) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                SweepPayloads.Input.CODEC.encode(buffer, new SweepPayloads.Input(action));
                assertEquals(1, buffer.readableBytes(), "the payload is a single enum byte");
                assertEquals(action, SweepPayloads.Input.CODEC.decode(buffer).action());
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void channelIdentityIsSeparateFromTheVfxProtocol() {
        assertEquals("vdfrunrender:sweep_input", SweepPayloads.Input.TYPE.id().toString());
        assertTrue(!SweepPayloads.Input.TYPE.id().equals(VfxPayloads.Start.TYPE.id()));
    }
}
