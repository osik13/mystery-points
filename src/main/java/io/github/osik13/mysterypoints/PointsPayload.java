package io.github.osik13.mysterypoints;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

record PointsPayload(int points) implements CustomPayload {
    static final Id<PointsPayload> ID = new Id<>(Identifier.of("mystery_points", "score"));
    static final PacketCodec<RegistryByteBuf, PointsPayload> CODEC = PacketCodec.of(
        (value, buf) -> buf.writeVarInt(value.points()), buf -> new PointsPayload(buf.readVarInt())
    );

    @Override
    public Id<PointsPayload> getId() {
        return ID;
    }
}
