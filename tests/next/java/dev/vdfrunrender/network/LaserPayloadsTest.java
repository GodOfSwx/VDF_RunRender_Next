package dev.vdfrunrender.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The H laser channel carries only a transition enum and stays separate from G/J and VFX. */
class LaserPayloadsTest {
    @Test
    void everyActionRoundTripsAndConsumesTheWholeBuffer() {
        for (LaserPayloads.Action action : LaserPayloads.Action.values()) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                LaserPayloads.Input.CODEC.encode(buffer, new LaserPayloads.Input(action));
                assertEquals(1, buffer.readableBytes(), "the payload is a single enum byte");
                assertEquals(action, LaserPayloads.Input.CODEC.decode(buffer).action());
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void channelIdentityIsSeparateFromTheOtherGameplayAndVfxChannels() {
        assertEquals("vdfrunrender:laser_input", LaserPayloads.Input.TYPE.id().toString());
        assertNotEquals(SweepPayloads.Input.TYPE.id(), LaserPayloads.Input.TYPE.id());
        assertNotEquals(ProjectilePayloads.Input.TYPE.id(), LaserPayloads.Input.TYPE.id());
        assertNotEquals(VfxPayloads.Start.TYPE.id(), LaserPayloads.Input.TYPE.id());
        assertTrue(!LaserPayloads.Input.TYPE.id().getPath().isBlank());
    }
}
