package io.github.osik13.mysterypoints;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

record NarrationPrompts(List<Integer> entityIds) implements CustomPayload {
    static final int LIMIT = 32;
    static final Id<NarrationPrompts> ID = new Id<>(Identifier.of("mystery_points", "narration_prompts"));
    static final PacketCodec<RegistryByteBuf, NarrationPrompts> CODEC = PacketCodec.tuple(
        PacketCodecs.collection(ArrayList::new, PacketCodecs.VAR_INT, LIMIT),
        NarrationPrompts::entityIds, NarrationPrompts::new
    );

    @Override
    public Id<NarrationPrompts> getId() {
        return ID;
    }
}
