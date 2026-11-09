package dev.vdfrunrender.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Owner-only K charged-orb HUD status. This is presentation state only: the server sends it after it
 * has accepted a charge, and the client uses local time solely to animate the bar. No damage,
 * position, target or authoritative charge value is carried.
 *
 * <p>{@code correlationId} matches the press that was accepted. A STOP with a negative id means
 * "clear whatever is active" (world loss); any other id must match the current charge, so a delayed
 * status for an older press or world cannot resurrect the bar.
 */
public final class ChargedOrbPayloads {
    public enum Action { START, RELEASE, CANCEL }

    public enum StatusAction { STARTED, STOPPED }

    /**
     * Client input ids are always positive. {@link Status#CLEAR_ALL} is a server-status sentinel and is
     * never a valid press id, so it cannot be smuggled through an input payload.
     */
    public static boolean validInputCorrelationId(int correlationId) {
        return correlationId > 0;
    }

    public record Input(Action action, int correlationId) implements CustomPacketPayload {
        public static final Type<Input> TYPE = new Type<>(ResourceLocation.parse("vdfrunrender:charged_orb_input"));
        public static final StreamCodec<FriendlyByteBuf, Input> CODEC = new StreamCodec<>() {
            @Override public Input decode(FriendlyByteBuf buffer) {
                return new Input(buffer.readEnum(Action.class), buffer.readVarInt());
            }
            @Override public void encode(FriendlyByteBuf buffer, Input payload) {
                buffer.writeEnum(payload.action());
                buffer.writeVarInt(payload.correlationId());
            }
        };

        public Input {
            Objects.requireNonNull(action, "action");
            if (!validInputCorrelationId(correlationId)) {
                throw new IllegalArgumentException("Charged orb input correlation id must be positive");
            }
        }

        @Override public Type<Input> type() { return TYPE; }
    }

    public record Status(StatusAction action, int correlationId, int minChargeTicks, int maxChargeTicks)
            implements CustomPacketPayload {
        /** Clears every bar regardless of correlation id; used for world loss. */
        public static final int CLEAR_ALL = -1;

        public static final Type<Status> TYPE = new Type<>(ResourceLocation.parse("vdfrunrender:charged_orb_status"));
        public static final StreamCodec<FriendlyByteBuf, Status> CODEC = new StreamCodec<>() {
            @Override public Status decode(FriendlyByteBuf buffer) {
                return new Status(buffer.readEnum(StatusAction.class), buffer.readVarInt(),
                        buffer.readVarInt(), buffer.readVarInt());
            }
            @Override public void encode(FriendlyByteBuf buffer, Status payload) {
                buffer.writeEnum(payload.action());
                buffer.writeVarInt(payload.correlationId());
                buffer.writeVarInt(payload.minChargeTicks());
                buffer.writeVarInt(payload.maxChargeTicks());
            }
        };

        public Status {
            Objects.requireNonNull(action, "action");
        }

        public static Status started(int correlationId, int minChargeTicks, int maxChargeTicks) {
            return new Status(StatusAction.STARTED, correlationId, minChargeTicks, maxChargeTicks);
        }

        public static Status stopped(int correlationId) {
            return new Status(StatusAction.STOPPED, correlationId, 0, 0);
        }

        public static Status clearAll() {
            return stopped(CLEAR_ALL);
        }

        @Override public Type<Status> type() { return TYPE; }
    }

    private ChargedOrbPayloads() {}
}
