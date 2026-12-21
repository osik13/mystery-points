package io.github.osik13.mysterypoints;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

record NarrationCaption(int entityId, String text) implements CustomPayload {
    static final Id<NarrationCaption> ID = new Id<>(Identifier.of("mystery_points", "narration_caption"));
    static final PacketCodec<RegistryByteBuf, NarrationCaption> CODEC = PacketCodec.of(
        (value, buf) -> {
            buf.writeVarInt(value.entityId());
            buf.writeString(value.text(), 256);
        },
        buf -> new NarrationCaption(buf.readVarInt(), buf.readString(256))
    );

    @Override
    public Id<NarrationCaption> getId() {
        return ID;
    }
}
