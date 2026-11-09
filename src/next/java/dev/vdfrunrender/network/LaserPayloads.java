package dev.vdfrunrender.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Client-to-server H-laser input. Only a transition enum crosses the wire: no origin, direction,
 * tick, charge, damage or target is reported by the client. Registered as its own optional channel
 * so the existing G/J actions and the VFX playback protocol are untouched.
 */
public final class LaserPayloads {
    public enum Action { START, RELEASE, CANCEL }

    public record Input(Action action) implements CustomPacketPayload {
        public static final Type<Input> TYPE = new Type<>(ResourceLocation.parse("vdfrunrender:laser_input"));
        public static final StreamCodec<FriendlyByteBuf, Input> CODEC = new StreamCodec<>() {
            @Override public Input decode(FriendlyByteBuf buffer) { return new Input(buffer.readEnum(Action.class)); }
            @Override public void encode(FriendlyByteBuf buffer, Input payload) { buffer.writeEnum(payload.action()); }
        };

        public Input {
            Objects.requireNonNull(action, "action");
        }

        @Override public Type<Input> type() { return TYPE; }
    }

    private LaserPayloads() {}
}
