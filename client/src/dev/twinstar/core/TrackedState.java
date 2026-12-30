package dev.twinstar.core;

import dev.twinstar.api.EntityState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

record TrackedState(int id, UUID uuid, long revision, byte[] data) implements CustomPacketPayload {
    private static final Type<TrackedState> TYPE = new Type<>(Identifier.parse("twinstar:entity_state"));
    private static final StreamCodec<FriendlyByteBuf, TrackedState> CODEC = StreamCodec.of(
            (buf, state) -> state.write(buf), TrackedState::read);

    @Override public Type<TrackedState> type() { return TYPE; }

    private void write(FriendlyByteBuf out) {
        out.writeInt(id);
        out.writeUUID(uuid);
        out.writeLong(revision);
        out.writeBytes(data);
    }

    static TrackedState read(FriendlyByteBuf in) {
        int length = in.readableBytes() - 28;
        Catalog.require(length >= 0 && length <= 32767, "Invalid entity state size");
        int id = in.readInt();
        UUID uuid = in.readUUID();
        long revision = in.readLong();
        Catalog.require(revision > 0, "Invalid entity state revision");
        byte[] bytes = new byte[length];
        in.readBytes(bytes);
        return new TrackedState(id, uuid, revision, bytes);
    }

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, CODEC);
        boolean registered = ClientPlayNetworking.registerGlobalReceiver(TYPE, (state, context) -> {
            var level = context.client().level;
            if (level == null) return;
            var entity = level.getEntity(state.id());
            if (entity instanceof EntityState.Receiver receiver && state.uuid().equals(entity.getUUID())) {
                receiver.twinStarState().accept(state.revision(), state.data());
            }
        });
        Catalog.require(registered, "Duplicate twinstar:entity_state receiver");
    }
}
