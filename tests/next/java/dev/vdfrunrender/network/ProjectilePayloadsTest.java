package dev.vdfrunrender.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The projectile gameplay channel carries only a FIRE transition. It is a distinct optional
 * channel, so the existing VFX wire types and the sweep input channel are untouched.
 */
class ProjectilePayloadsTest {
    @Test
    void fireRoundTripsInASingleByte() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ProjectilePayloads.Input.CODEC.encode(buffer, new ProjectilePayloads.Input(ProjectilePayloads.Action.FIRE));
            assertEquals(1, buffer.readableBytes(), "no aim, position, tick or damage crosses the wire");
            assertEquals(ProjectilePayloads.Action.FIRE, ProjectilePayloads.Input.CODEC.decode(buffer).action());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void channelIdentityDiffersFromEveryExistingPlaybackAndGameplayChannel() {
        assertEquals("vdfrunrender:projectile_input", ProjectilePayloads.Input.TYPE.id().toString());
        assertNotEquals(VfxPayloads.Start.TYPE.id(), ProjectilePayloads.Input.TYPE.id());
        assertNotEquals(VfxPayloads.Stop.TYPE.id(), ProjectilePayloads.Input.TYPE.id());
        assertNotEquals(VfxPayloads.Control.TYPE.id(), ProjectilePayloads.Input.TYPE.id());
        assertNotEquals(SweepPayloads.Input.TYPE.id(), ProjectilePayloads.Input.TYPE.id());
    }
}
