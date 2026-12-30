package dev.twinstar.api;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.function.BiConsumer;

/** Optional per-mod Play codec. The wire is exactly the payload provided by the author. */
public final class BytesChannel {
    private record Frame(Type<Frame> type, byte[] bytes) implements CustomPacketPayload {}

    private final CustomPacketPayload.Type<Frame> type;
    private final int limit;

    private BytesChannel(Identifier id, int limit) {
        if (limit < 1 || limit > 32767) throw new IllegalArgumentException("Payload limit must be 1..32767");
        this.type = new CustomPacketPayload.Type<>(id);
        this.limit = limit;
    }

    /** Call once during client initialization. Fabric runs the handler on the client thread. */
    public static BytesChannel register(Identifier id, int limit, BiConsumer<byte[], ClientPlayNetworking.Context> handler) {
        Objects.requireNonNull(handler);
        var channel = new BytesChannel(id, limit);
        StreamCodec<FriendlyByteBuf, Frame> codec = StreamCodec.of(
                (out, frame) -> out.writeBytes(frame.bytes()), channel::decode);
        PayloadTypeRegistry.serverboundPlay().register(channel.type, codec);
        PayloadTypeRegistry.clientboundPlay().register(channel.type, codec);
        if (!ClientPlayNetworking.registerGlobalReceiver(channel.type, (frame, ctx) -> {
            if (frame.bytes() != null) handler.accept(frame.bytes(), ctx);
        })) throw new IllegalStateException("Duplicate channel " + id);
        return channel;
    }

    private Frame decode(FriendlyByteBuf in) {
        int size = in.readableBytes();
        if (size > limit) {
            in.skipBytes(size);
            return new Frame(type, null);
        }
        var data = new byte[size];
        in.readBytes(data);
        return new Frame(type, data);
    }

    public boolean canSend() {
        return ClientPlayNetworking.canSend(type);
    }

    /** Call on the client thread. False means no active server has announced this channel. */
    public boolean send(byte[] bytes) {
        if (bytes.length > limit) throw new IllegalArgumentException("Payload exceeds channel limit");
        if (!canSend()) return false;
        ClientPlayNetworking.send(new Frame(type, bytes.clone()));
        return true;
    }
}
