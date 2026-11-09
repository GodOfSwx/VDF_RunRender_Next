package dev.vdfrunrender.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The K channels carry only a transition/correlation id and the owner-only HUD status. No aim,
 * position, tick, charge strength or damage crosses the wire, and both ids stay distinct from every
 * existing playback and gameplay channel.
 */
class ChargedOrbPayloadsTest {
    @Test
    void anInputRoundTripsAsATransitionAndCorrelationIdOnly() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ChargedOrbPayloads.Input.CODEC.encode(buffer,
                    new ChargedOrbPayloads.Input(ChargedOrbPayloads.Action.RELEASE, 7));
            assertEquals(2, buffer.readableBytes(), "one action byte plus one small varint");
            ChargedOrbPayloads.Input decoded = ChargedOrbPayloads.Input.CODEC.decode(buffer);
            assertEquals(ChargedOrbPayloads.Action.RELEASE, decoded.action());
            assertEquals(7, decoded.correlationId());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void everyActionAndALargeCorrelationIdRoundTrip() {
        for (ChargedOrbPayloads.Action action : ChargedOrbPayloads.Action.values()) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ChargedOrbPayloads.Input.CODEC.encode(buffer,
                        new ChargedOrbPayloads.Input(action, 123_456));
                ChargedOrbPayloads.Input decoded = ChargedOrbPayloads.Input.CODEC.decode(buffer);
                assertEquals(action, decoded.action());
                assertEquals(123_456, decoded.correlationId());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void theStatusRoundTripsTheChargeWindowAndNullActionIsRejected() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ChargedOrbPayloads.Status.CODEC.encode(buffer,
                    ChargedOrbPayloads.Status.started(3, 6, 30));
            ChargedOrbPayloads.Status decoded = ChargedOrbPayloads.Status.CODEC.decode(buffer);
            assertEquals(ChargedOrbPayloads.StatusAction.STARTED, decoded.action());
            assertEquals(3, decoded.correlationId());
            assertEquals(6, decoded.minChargeTicks());
            assertEquals(30, decoded.maxChargeTicks());
        } finally {
            buffer.release();
        }
        assertThrows(NullPointerException.class,
                () -> new ChargedOrbPayloads.Input(null, 1));
        assertThrows(NullPointerException.class,
                () -> new ChargedOrbPayloads.Status(null, 1, 0, 0));
    }

    @Test
    void theClearAllStatusUsesTheNegativeSentinelButIsNeverAValidInputId() {
        ChargedOrbPayloads.Status clear = ChargedOrbPayloads.Status.clearAll();
        assertEquals(ChargedOrbPayloads.StatusAction.STOPPED, clear.action());
        assertEquals(ChargedOrbPayloads.Status.CLEAR_ALL, clear.correlationId());
        assertEquals(ChargedOrbPayloads.Status.CLEAR_ALL, ChargedOrbPayloads.Status.stopped(-1).correlationId());

        assertTrue(ChargedOrbPayloads.validInputCorrelationId(1));
        assertFalse(ChargedOrbPayloads.validInputCorrelationId(0), "zero is not a press id either");
        assertFalse(ChargedOrbPayloads.validInputCorrelationId(ChargedOrbPayloads.Status.CLEAR_ALL),
                "the server status sentinel must not reach the client input channel");
        assertThrows(IllegalArgumentException.class,
                () -> new ChargedOrbPayloads.Input(ChargedOrbPayloads.Action.START,
                        ChargedOrbPayloads.Status.CLEAR_ALL));
        assertThrows(IllegalArgumentException.class,
                () -> new ChargedOrbPayloads.Input(ChargedOrbPayloads.Action.CANCEL, 0));
    }

    @Test
    void bothChannelIdentitiesDifferFromEveryExistingPlaybackAndGameplayChannel() {
        assertEquals("vdfrunrender:charged_orb_input", ChargedOrbPayloads.Input.TYPE.id().toString());
        assertEquals("vdfrunrender:charged_orb_status", ChargedOrbPayloads.Status.TYPE.id().toString());
        assertNotEquals(ChargedOrbPayloads.Input.TYPE.id(), ChargedOrbPayloads.Status.TYPE.id());
        assertNotEquals(VfxPayloads.Start.TYPE.id(), ChargedOrbPayloads.Input.TYPE.id());
        assertNotEquals(VfxPayloads.Stop.TYPE.id(), ChargedOrbPayloads.Status.TYPE.id());
        assertNotEquals(VfxPayloads.Control.TYPE.id(), ChargedOrbPayloads.Status.TYPE.id());
        assertNotEquals(SweepPayloads.Input.TYPE.id(), ChargedOrbPayloads.Input.TYPE.id());
        assertNotEquals(ProjectilePayloads.Input.TYPE.id(), ChargedOrbPayloads.Input.TYPE.id());
        assertNotEquals(LaserPayloads.Input.TYPE.id(), ChargedOrbPayloads.Input.TYPE.id());
    }
}
