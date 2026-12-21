package io.github.osik13.mysterypoints;

import java.util.Set;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;

public final class NpcSpeechMovement {
    private static Set<UUID> frozen = Set.of();

    private NpcSpeechMovement() {}

    static void update(Set<UUID> entities) {
        frozen = Set.copyOf(entities);
    }

    public static Vec3d limit(Entity entity, Vec3d movement) {
        if (!(entity.getEntityWorld() instanceof ServerWorld)) {
            return movement;
        }
        if (TalkingVillagers.isStationaryNarrator(entity)) {
            return Vec3d.ZERO;
        }
        return frozen.contains(entity.getUuid()) ? new Vec3d(0, movement.y, 0) : movement;
    }
}
