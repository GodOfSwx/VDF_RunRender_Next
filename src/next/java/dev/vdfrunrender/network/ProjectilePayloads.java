package dev.vdfrunrender.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Client-to-server explosive-projectile input. Only a transition enum crosses the wire: the server
 * reads the launch level, eye position and view direction itself. Registered separately from the
 * VFX playback protocol and from the sweep input channel.
 */
public final class ProjectilePayloads {
    public enum Action { FIRE }

    public record Input(Action action) implements CustomPacketPayload {
        public static final Type<Input> TYPE = new Type<>(ResourceLocation.parse("vdfrunrender:projectile_input"));
        public static final StreamCodec<FriendlyByteBuf, Input> CODEC = new StreamCodec<>() {
            @Override public Input decode(FriendlyByteBuf buffer) { return new Input(buffer.readEnum(Action.class)); }
            @Override public void encode(FriendlyByteBuf buffer, Input payload) { buffer.writeEnum(payload.action()); }
        };

        public Input {
            Objects.requireNonNull(action, "action");
        }

        @Override public Type<Input> type() { return TYPE; }
    }

    private ProjectilePayloads() {}
}
