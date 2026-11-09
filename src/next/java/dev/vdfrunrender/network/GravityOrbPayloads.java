package dev.vdfrunrender.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client intent for the gravity orb. Carries one action and the press correlation id, nothing else:
 * no position, no aim, no charge value.
 *
 * <p>The omission of aim is deliberate and is the whole point of this skill. The server refreshes
 * the aim from the player's live view vector every tick, so a client that could attach a direction
 * to its release packet would be able to teleport the launch direction without turning. A delayed
 * or replayed release therefore cannot aim the orb.
 *
 * <p>{@code correlationId} identifies one press. A release or cancel carrying the id of an older
 * press is a duplicate and does not consume the current charge.
 */
public final class GravityOrbPayloads {
    public enum Action { START, RELEASE, CANCEL }

    /** Input ids are always positive; zero and negatives are rejected before reaching the engine. */
    public static boolean validInputCorrelationId(int correlationId) {
        return correlationId > 0;
    }

    public record Input(Action action, int correlationId) implements CustomPacketPayload {
        public static final Type<Input> TYPE =
                new Type<>(ResourceLocation.parse("vdfrunrender:gravity_orb_input"));
        public static final StreamCodec<FriendlyByteBuf, Input> CODEC = new StreamCodec<>() {
            @Override public Input decode(FriendlyByteBuf buffer) {
                return new Input(buffer.readEnum(Action.class), buffer.readVarInt());
            }
            @Override public void encode(FriendlyByteBuf buffer, Input payload) {
                buffer.writeEnum(payload.action());
                buffer.writeVarInt(payload.correlationId());
            }
        };
        @Override public Type<Input> type() { return TYPE; }
    }

    private GravityOrbPayloads() {}
}
