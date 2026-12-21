package io.github.osik13.mysterypoints;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

record NarrationLook(BlockPos target) implements CustomPayload {
    static final Id<NarrationLook> ID = new Id<>(Identifier.of("mystery_points", "narration_look"));
    static final PacketCodec<RegistryByteBuf, NarrationLook> CODEC = PacketCodec.of(
        (value, buf) -> buf.writeBlockPos(value.target()), buf -> new NarrationLook(buf.readBlockPos())
    );

    @Override
    public Id<NarrationLook> getId() {
        return ID;
    }
}
