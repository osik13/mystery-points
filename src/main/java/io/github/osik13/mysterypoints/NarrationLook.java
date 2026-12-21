package io.github.osik13.mysterypoints;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

record NarrationLook(Vec3d target) implements CustomPayload {
    static final Id<NarrationLook> ID = new Id<>(Identifier.of("mystery_points", "narration_look_v2"));
    static final PacketCodec<RegistryByteBuf, NarrationLook> CODEC = PacketCodec.of(
        (value, buf) -> {
            buf.writeDouble(value.target().x);
            buf.writeDouble(value.target().y);
            buf.writeDouble(value.target().z);
        },
        buf -> new NarrationLook(new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble()))
    );

    @Override
    public Id<NarrationLook> getId() {
        return ID;
    }
}
